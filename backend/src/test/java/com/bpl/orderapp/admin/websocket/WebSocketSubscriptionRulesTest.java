package com.bpl.orderapp.admin.websocket;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bpl.orderapp.admin.audit.AuditWriter;
import com.bpl.orderapp.admin.log.LogViewerEvent;
import com.bpl.orderapp.admin.user.User;
import com.bpl.orderapp.admin.user.UserApplicationAssignmentRepository;
import com.bpl.orderapp.admin.user.UserRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.test.util.ReflectionTestUtils;

/** Who may follow which live topic, and the limits on connections. */
@SuppressWarnings("unchecked")
class WebSocketSubscriptionRulesTest {

    private static final long ASSIGNED = 7L;
    private static final long OTHER = 8L;

    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final UserRepository users = mock(UserRepository.class);
    private final UserApplicationAssignmentRepository assignments = mock(UserApplicationAssignmentRepository.class);
    private final WebSocketConnectionRepository connections = mock(WebSocketConnectionRepository.class);
    private final WebSocketSubscriptionRepository subscriptions = mock(WebSocketSubscriptionRepository.class);
    private final WebSocketAccessInterceptor interceptor = new WebSocketAccessInterceptor(
            mock(FindByIndexNameSessionRepository.class),
            mock(AuditWriter.class),
            events,
            users,
            assignments,
            connections,
            subscriptions);

    @BeforeEach
    void setUp() {
        addUser("sys", "SYS_ADMIN");
        addUser("boss", "ADMIN");
        UUID plainId = addUser("plain", "USER");
        when(assignments.findApplicationIdsByUserId(plainId)).thenReturn(List.of(ASSIGNED));
    }

    private UUID addUser(String name, String role) {
        UUID id = UUID.randomUUID();
        User user = new User();
        ReflectionTestUtils.setField(user, "id", id);
        user.setUsername(name);
        user.setRole(role);
        when(users.findByUsername(name)).thenReturn(Optional.of(user));
        return id;
    }

    private static StompHeaderAccessor frame(StompCommand command, String user, String session, String destination) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(command);
        accessor.setSessionId(session);
        accessor.setSubscriptionId("sub-0");
        if (user != null) accessor.setUser(() -> user);
        if (destination != null) accessor.setDestination(destination);
        return accessor;
    }

    private void subscribe(String user, String destination) {
        interceptor.handleSubscribe(frame(StompCommand.SUBSCRIBE, user, "s1", destination));
    }

    private void assertRefused(String user, String destination, String reason) {
        assertThatThrownBy(() -> subscribe(user, destination))
                .as("%s on %s", user, destination)
                .isInstanceOf(MessageDeliveryException.class)
                .hasMessage(reason);
    }

    private void assertAllowed(String user, String destination) {
        assertThatCode(() -> subscribe(user, destination))
                .as("%s on %s", user, destination)
                .doesNotThrowAnyException();
    }

    @Test
    void onlyAdminsFollowTheAuditLog() {
        assertAllowed("sys", "/topic/audit-log");
        assertAllowed("boss", "/topic/audit-log");
        assertRefused("plain", "/topic/audit-log", "Not authorized for audit log");
    }

    @Test
    void aUserFollowsOnlyTheLogsOfAssignedApplications() {
        assertAllowed("plain", "/topic/application-logs/" + ASSIGNED);
        verify(events).publishEvent(new LogViewerEvent(ASSIGNED, true));

        assertRefused("plain", "/topic/application-logs/" + OTHER, "Not authorized for this application's logs");
        assertAllowed("boss", "/topic/application-logs/" + OTHER);
        assertAllowed("sys", "/topic/application-logs/" + OTHER);
    }

    @Test
    void aUserSeesHealthAndStatusOnlyOfAssignedApplications() {
        for (String topic : List.of("/topic/application-health/", "/topic/application-status/")) {
            assertAllowed("plain", topic + ASSIGNED);
            assertRefused("plain", topic + OTHER, "Not authorized for this application");
            assertAllowed("boss", topic + OTHER);
            assertRefused("plain", topic + "seven", "Invalid application id");
        }
        verifyNoInteractions(subscriptions, events);
    }

    @Test
    void anythingElseIsRefused() {
        assertRefused("sys", "/topic/application-logs/abc", "Invalid application id");
        assertRefused("sys", "/topic/other", "Unknown topic: /topic/other");
        assertRefused("sys", null, "Missing destination");
        assertRefused("ghost", "/topic/audit-log", "User not found or deleted");
        assertRefused(null, "/topic/audit-log", "No authenticated principal");
    }

    @Test
    void oneConnectionCannotCountTwiceForTheSameLog() {
        when(subscriptions.existsBySessionIdAndTopicKey("s1", "7")).thenReturn(true);

        assertRefused("sys", "/topic/application-logs/7", "Already subscribed to this application's logs");
        verify(subscriptions, never()).save(any());
    }

    /** "007" and "+7" are application 7: they must not get a separate count, or slip past the limits. */
    @Test
    void anotherSpellingOfTheNumberIsTheSameLog() {
        when(subscriptions.existsBySessionIdAndTopicKey("s1", "7")).thenReturn(true);

        assertRefused("sys", "/topic/application-logs/007", "Already subscribed to this application's logs");
        assertRefused("sys", "/topic/application-logs/+7", "Already subscribed to this application's logs");
    }

    @Test
    void eachApplicationLogHasALimitOfFiftyViewers() {
        when(subscriptions.countByTopicKey("7")).thenReturn(49L, 50L);

        assertAllowed("sys", "/topic/application-logs/7");
        assertRefused("sys", "/topic/application-logs/7", "Per-application subscriber limit reached");
    }

    private void connect(String user, String session) {
        interceptor.handleConnect(frame(StompCommand.CONNECT, user, session, null));
    }

    @Test
    void oneUserMayHaveTenConnectionsAndClosingOneFreesItsPlace() {
        for (int i = 0; i < 10; i++) connect("sys", "s" + i);

        assertThatThrownBy(() -> connect("sys", "extra")).hasMessage("Per-user connection limit reached");
        connect("boss", "boss-1");

        when(connections.deleteAllBySession("s0")).thenReturn(1);
        interceptor.cleanupSession("s0");

        assertThatCode(() -> connect("sys", "extra")).doesNotThrowAnyException();
    }

    @Test
    void thereIsALimitOnAllConnectionsTogether() {
        for (int i = 0; i < 500; i++) connect("user" + i, "s" + i);

        assertThatThrownBy(() -> connect("late", "late-1")).hasMessage("Global connection limit reached");
    }

    @Test
    void leavingTellsTheLogPollerWhichViewersLeft() {
        when(subscriptions.findTopicKeys("s1", "sub-0")).thenReturn(List.of("7"));
        when(subscriptions.findTopicKeysBySession("s2")).thenReturn(List.of("audit-log", "8"));

        interceptor.handleUnsubscribe(frame(StompCommand.UNSUBSCRIBE, "sys", "s1", null));
        interceptor.cleanupSession("s2");

        verify(subscriptions).deleteAllBySubscription("s1", "sub-0");
        verify(subscriptions).deleteAllBySession("s2");
        verify(events).publishEvent(new LogViewerEvent(7L, false));
        verify(events).publishEvent(new LogViewerEvent(8L, false));
        org.mockito.Mockito.verifyNoMoreInteractions(events);
    }
}
