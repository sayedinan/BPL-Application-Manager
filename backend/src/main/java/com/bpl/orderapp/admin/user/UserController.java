package com.bpl.orderapp.admin.user;

import com.bpl.orderapp.admin.accountDeletion.AccountDeletionGuard;
import com.bpl.orderapp.admin.application.ApplicationRepository;
import com.bpl.orderapp.admin.audit.AuditWriter;
import com.bpl.orderapp.admin.common.AdminCeilingException;
import com.bpl.orderapp.admin.common.DuplicateNameException;
import com.bpl.orderapp.admin.common.InvalidCredentialsException;
import com.bpl.orderapp.admin.common.NotFoundException;
import com.bpl.orderapp.admin.user.dto.CreateUserRequest;
import com.bpl.orderapp.admin.user.dto.CreateUserResponse;
import com.bpl.orderapp.admin.user.dto.ResetPasswordResponse;
import com.bpl.orderapp.admin.user.dto.UpdateUserRequest;
import com.bpl.orderapp.admin.websocket.LiveSocketRegistry;
import com.bpl.orderapp.admin.websocket.WebSocketConnection;
import com.bpl.orderapp.admin.websocket.WebSocketConnectionRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * The user endpoints: list, create, change, delete and reset a password.
 *
 * <p>For Admins and Sys.Admins, checked with {@code @PreAuthorize} on each method (not with
 * {@code Rbac}). Only a Sys.Admin may create or manage Admin and Sys.Admin accounts.
 *
 * <p>Every change happens in this order: save it and commit, end the sessions it makes wrong, then write
 * the audit entry. The audit and the sessions use their own database transactions, and SQLite allows one
 * writer, so neither may run inside an open one. A failed audit write is logged and does not fail the
 * request.
 *
 * <p>A temporary password is returned once, in the response. Only its hash is stored, and it is never
 * logged or audited.
 */
@RestController
@RequestMapping("/api/v1/users")
public class UserController {

    private static final Logger log = LoggerFactory.getLogger(UserController.class);

    private final FindByIndexNameSessionRepository<?> sessionRepository;
    private final AuditWriter auditWriter;
    private final BCryptPasswordEncoder encoder;
    private final UserRepository userRepository;
    private final ApplicationRepository applicationRepository;
    private final UserApplicationAssignmentRepository assignmentRepository;
    private final WebSocketConnectionRepository connectionRepository;
    private final UserUpdateService userUpdateService;
    private final LiveSocketRegistry liveSockets;

    public UserController(
            FindByIndexNameSessionRepository<?> sessionRepository,
            BCryptPasswordEncoder encoder,
            AuditWriter auditWriter,
            UserRepository userRepository,
            ApplicationRepository applicationRepository,
            UserApplicationAssignmentRepository assignmentRepository,
            WebSocketConnectionRepository connectionRepository,
            UserUpdateService userUpdateService,
            LiveSocketRegistry liveSockets) {
        this.liveSockets = liveSockets;
        this.userUpdateService = userUpdateService;
        this.connectionRepository = connectionRepository;
        this.sessionRepository = sessionRepository;
        this.encoder = encoder;
        this.auditWriter = auditWriter;
        this.userRepository = userRepository;
        this.applicationRepository = applicationRepository;
        this.assignmentRepository = assignmentRepository;
    }

    @GetMapping
    @PreAuthorize("hasRole('ADMIN') or hasRole('SYS_ADMIN')")
    public ResponseEntity<List<UserListRow>> listUsers() {
        List<User> users = userRepository.findAll(Sort.by("username"));
        // Read once for the whole list rather than twice per user.
        Map<UUID, List<Long>> assignments = assignmentRepository.findAll().stream()
                .collect(Collectors.groupingBy(
                        a -> a.getId().userId(),
                        Collectors.mapping(a -> a.getId().applicationId(), Collectors.toList())));
        Set<String> connected = connectionRepository.findAll().stream()
                .map(WebSocketConnection::getUsername)
                .collect(Collectors.toSet());
        return ResponseEntity.ok(users.stream()
                .map(user -> UserListRow.of(
                        user,
                        assignments.getOrDefault(user.getId(), List.of()),
                        connected.contains(user.getUsername())))
                .toList());
    }

    @PostMapping
    @PreAuthorize("hasRole('ADMIN') or hasRole('SYS_ADMIN')")
    public ResponseEntity<CreateUserResponse> createUser(
            @Valid @RequestBody CreateUserRequest req, HttpServletRequest httpRequest) {
        return create(req, httpRequest);
    }

    @PostMapping("/create-admin")
    @PreAuthorize("hasRole('SYS_ADMIN')")
    public ResponseEntity<CreateUserResponse> createAdmin(
            @Valid @RequestBody CreateUserRequest req, HttpServletRequest httpRequest) {
        if (!"ADMIN".equals(req.role()) && !"SYS_ADMIN".equals(req.role())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "role must be ADMIN or SYS_ADMIN");
        }
        return create(req, httpRequest);
    }

    private ResponseEntity<CreateUserResponse> create(CreateUserRequest req, HttpServletRequest httpRequest) {
        Actor actor = currentActor();
        String username = req.username();
        String role = req.role();
        if (!"USER".equals(role) && !actor.isSysAdmin()) {
            throw new AdminCeilingException();
        }
        UserUpdateService.requireValidNewUsername(username);
        if (userRepository.existsByUsernameIgnoreCase(username)) {
            throw new DuplicateNameException(username);
        }
        String temporaryPassword = TemporaryPassword.generate();
        User newUser = new User();
        newUser.setUsername(username);
        newUser.setFullName(req.fullName().trim());
        newUser.setPasswordHash(encoder.encode(temporaryPassword));
        newUser.setRole(role);
        newUser.setEmail(req.email());
        newUser.setPhoneNumber(req.phoneNumber());
        newUser.setMustChangePassword(true);
        // Admin/Sys.Admin see all applications, so assignments are stored for USER only.
        UUID newId = userUpdateService.create(newUser, "USER".equals(role) ? req.assignedApplicationIds() : null);
        log.info("Created user '{}' (id={}, role={})", username, newId, role);
        try {
            audit(
                    "ADMIN".equals(role) ? "CREATE_ADMIN" : "CREATE_USER",
                    actor,
                    newId,
                    Map.of(
                            "username",
                            username,
                            "fullName",
                            req.fullName().trim(),
                            "role",
                            role,
                            "email",
                            req.email(),
                            "phoneNumber",
                            req.phoneNumber() == null ? "" : req.phoneNumber(),
                            "assignedApplicationIds",
                            req.assignedApplicationIds() == null ? List.of() : req.assignedApplicationIds()),
                    httpRequest);
        } catch (Exception auditEx) {
            log.warn("Audit write failed for CREATE_USER/CREATE_ADMIN (user id={})", newId, auditEx);
        }
        return ResponseEntity.ok(new CreateUserResponse(newId, username, role, temporaryPassword));
    }

    /** Deletes every live session whose principal is {@code username}. No-op for null. */
    private void revokeSessions(String username) {
        if (username == null) return;
        new ArrayList<>(sessionRepository.findByPrincipalName(username).keySet())
                .forEach(sessionRepository::deleteById);
        liveSockets.closeForUser(username);
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN') or hasRole('SYS_ADMIN')")
    public ResponseEntity<Void> deleteUser(@PathVariable UUID id, HttpServletRequest httpRequest) {
        Actor actor = currentActor();
        UUID callerId = userRepository
                .findByUsername(actor.username())
                .orElseThrow(InvalidCredentialsException::new)
                .getId();
        AccountDeletionGuard.assertCanDelete(callerId, id);
        User deleted = userUpdateService.delete(id, actor.isSysAdmin());
        String deletedUsername = deleted.getUsername();

        // Kill live sessions so a deleted user's cookie can't authenticate as a
        // new user later created with the same username.
        revokeSessions(deletedUsername);

        try {
            audit(
                    "DELETE_USER",
                    actor,
                    id,
                    Map.of("username", deletedUsername == null ? "" : deletedUsername, "role", deleted.getRole()),
                    httpRequest);
        } catch (Exception auditEx) {
            log.warn("Audit write failed for DELETE_USER (user id={})", id, auditEx);
        }

        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/reset-password")
    @PreAuthorize("hasRole('ADMIN') or hasRole('SYS_ADMIN')")
    public ResponseEntity<ResetPasswordResponse> resetPassword(
            @PathVariable("id") UUID id, HttpServletRequest httpRequest) {
        Actor actor = currentActor();
        User user = userRepository.findById(id).orElseThrow(() -> {
            log.info("Reset-password rejected: user id={} not found", id);
            return new NotFoundException();
        });
        String username = user.getUsername();

        // Whoever resets a password receives the temporary one and could sign in as that account.
        UserUpdateService.requireMayManage(user.getRole(), actor.isSysAdmin());

        // Resetting one's own password is allowed. The new password must be changed at the next sign-in,
        // and both columns are saved by one UPDATE.
        String temporaryPassword = TemporaryPassword.generate();
        user.setPasswordHash(encoder.encode(temporaryPassword));
        user.setMustChangePassword(true);
        userRepository.save(user);

        // Sign the user out everywhere: a "remember me" session would otherwise keep
        // working for up to 30 days on the password that was just reset.
        revokeSessions(username);
        log.info("Reset-password succeeded for user '{}' (id={})", username, id);

        try {
            audit("RESET_PASSWORD", actor, id, Map.of("username", username), httpRequest);
        } catch (Exception auditEx) {
            log.warn("Audit write failed for RESET_PASSWORD (user id={})", id, auditEx);
        }

        return ResponseEntity.ok(new ResetPasswordResponse(temporaryPassword));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN') or hasRole('SYS_ADMIN')")
    // Deliberately not @Transactional: see the order described on the class.
    public ResponseEntity<Void> updateUser(
            @PathVariable UUID id, @Valid @RequestBody UpdateUserRequest req, HttpServletRequest httpRequest) {
        Actor actor = currentActor();

        UserUpdateService.Result result = userUpdateService.update(id, req, actor.isSysAdmin());
        // Must run after the update has committed.
        revokeSessions(result.usernameToRevoke());
        // New assignments do not sign the user out, but the live stream must be re-checked.
        liveSockets.closeForUser(result.usernameToDisconnect());

        try {
            // An update that changes nothing gets no audit entry.
            if (!result.auditDetail().isEmpty()) {
                audit("UPDATE_USER", actor, id, result.auditDetail(), httpRequest);
            }
        } catch (Exception auditEx) {
            log.warn("Audit write failed for UPDATE_USER (user id={})", id, auditEx);
        }

        return ResponseEntity.ok().build();
    }

    /** Who is making the request, taken from the session. */
    private record Actor(String username, boolean isSysAdmin) {
        String role() {
            return isSysAdmin ? "SYS_ADMIN" : "ADMIN";
        }
    }

    private static Actor currentActor() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        boolean isSysAdmin =
                auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_SYS_ADMIN"));
        return new Actor(auth.getName(), isSysAdmin);
    }

    private void audit(
            String action, Actor actor, UUID targetUserId, Map<String, Object> detail, HttpServletRequest request) {
        auditWriter.write(action, actor.username(), actor.role(), null, null, targetUserId, detail, "SUCCESS", request);
    }
}
