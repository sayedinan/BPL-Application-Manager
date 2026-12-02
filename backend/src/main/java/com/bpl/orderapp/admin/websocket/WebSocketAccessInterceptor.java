package com.bpl.orderapp.admin.websocket;

import com.bpl.orderapp.admin.audit.AuditWriter;
import com.bpl.orderapp.admin.common.Role;
import com.bpl.orderapp.admin.log.LogViewerEvent;
import com.bpl.orderapp.admin.user.UserApplicationAssignmentRepository;
import com.bpl.orderapp.admin.user.UserRepository;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;

/**
 * Checks every STOMP message a browser sends over the live connection, and counts connections.
 *
 * <p>It refuses commands the app does not use (a client must never publish onto a topic), applies the
 * connection limits (SPEC section 5.4) and asks {@link TopicAccess} about each subscription. Viewers of
 * application logs are stored so that log polling runs only while someone is watching. When a user's
 * last connection drops, {@link BrowserClosedLogout} takes over.
 *
 * <p>Counts are held in memory (one backend instance). Rows left from before a restart are deleted at
 * startup.
 */
@Component
public class WebSocketAccessInterceptor implements ChannelInterceptor {

    private static final Logger log = LoggerFactory.getLogger(WebSocketAccessInterceptor.class);
    private final TopicAccess topicAccess;
    private final BrowserClosedLogout browserClosedLogout;
    private final WebSocketConnectionRepository connectionRepository;
    private final WebSocketSubscriptionRepository subscriptionRepository;
    private final AtomicInteger globalConnections = new AtomicInteger(0);
    private final ConcurrentHashMap<String, AtomicInteger> perUserConnections = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, String> sessionUsers = new ConcurrentHashMap<>();

    // SPEC §5.4
    @org.springframework.beans.factory.annotation.Value("${websocket.max-per-user:10}")
    private int maxPerUser = 10;

    @org.springframework.beans.factory.annotation.Value("${websocket.max-per-application:50}")
    private int maxPerApplication = 50;

    @org.springframework.beans.factory.annotation.Value("${websocket.max-global:500}")
    private int maxGlobal = 500;

    private final ApplicationEventPublisher events;

    public WebSocketAccessInterceptor(
            FindByIndexNameSessionRepository<?> sessionRepository,
            AuditWriter auditWriter,
            ApplicationEventPublisher events,
            UserRepository userRepository,
            UserApplicationAssignmentRepository assignmentRepository,
            WebSocketConnectionRepository connectionRepository,
            WebSocketSubscriptionRepository subscriptionRepository) {
        this.connectionRepository = connectionRepository;
        this.subscriptionRepository = subscriptionRepository;
        this.events = events;
        this.topicAccess = new TopicAccess(userRepository, assignmentRepository);
        this.browserClosedLogout =
                new BrowserClosedLogout(sessionRepository, userRepository, auditWriter, this::isConnected);
    }

    @jakarta.annotation.PostConstruct
    public void clearStaleStateOnStartup() {
        long subs = subscriptionRepository.count();
        long conns = connectionRepository.count();
        subscriptionRepository.deleteAllInBatch();
        connectionRepository.deleteAllInBatch();
        if (subs > 0 || conns > 0) {
            log.info(
                    "Cleared {} stale websocket_subscriptions and {} stale websocket_connections rows on startup",
                    subs,
                    conns);
        }
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null || accessor.getCommand() == null) return message;
        switch (accessor.getCommand()) {
            case CONNECT, STOMP -> handleConnect(accessor);
            case SUBSCRIBE -> handleSubscribe(accessor);
            case DISCONNECT -> cleanupSession(accessor.getSessionId());
            case UNSUBSCRIBE -> handleUnsubscribe(accessor);
            case SEND -> {
                // Clients may only SEND to application destinations (/app).
                // Anything else would let a client publish straight onto
                // broker topics (/topic/...) and forge logs/status/audit events.
                String dest = accessor.getDestination();
                if (dest == null || !dest.startsWith("/app/")) {
                    throw new MessageDeliveryException("SEND to this destination is not allowed");
                }
            }
            case ACK, NACK -> {}
            // Everything else is refused. The broker treats a client's MESSAGE frame like
            // SEND, so letting it through would let anyone publish to any topic.
            default -> throw new MessageDeliveryException("This STOMP command is not allowed");
        }
        return message;
    }

    // synchronized: the limit checks and the counting that follows must not interleave.
    synchronized void handleConnect(StompHeaderAccessor accessor) {
        String username = requireUsername(accessor);
        String sessionId = accessor.getSessionId();
        if (globalConnections.get() >= maxGlobal) throw new MessageDeliveryException("Global connection limit reached");
        AtomicInteger userCount = perUserConnections.computeIfAbsent(username, k -> new AtomicInteger(0));
        if (userCount.get() >= maxPerUser) throw new MessageDeliveryException("Per-user connection limit reached");
        globalConnections.incrementAndGet();
        userCount.incrementAndGet();
        sessionUsers.put(sessionId, username);
        browserClosedLogout.reconnected(username);
        connectionRepository.save(new WebSocketConnection(sessionId, username));
    }

    // synchronized: the limit checks and the counting that follows must not interleave.
    synchronized void handleSubscribe(StompHeaderAccessor accessor) {
        String username = requireUsername(accessor);
        String destination = accessor.getDestination();
        String sessionId = accessor.getSessionId();
        String subscriptionId = accessor.getSubscriptionId();
        if (destination == null) throw new MessageDeliveryException("Missing destination");
        Role role = topicAccess.roleOf(username);
        if ("/topic/audit-log".equals(destination)) {
            topicAccess.requireAuditLog(role);
            subscriptionRepository.save(new WebSocketSubscription(sessionId, subscriptionId, "audit-log"));
            return;
        }
        if (destination.startsWith("/topic/application-logs/")) {
            String idPart = destination.substring("/topic/application-logs/".length());
            Long applicationId = TopicAccess.applicationId(idPart);
            // Counted under the number itself: "007" and "+7" are application 7 as well.
            String topicKey = applicationId.toString();
            topicAccess.requireLogs(applicationId, role, username);
            // Each connection counts once, so nobody can use up the limit by subscribing repeatedly.
            if (subscriptionRepository.existsBySessionIdAndTopicKey(sessionId, topicKey)) {
                throw new MessageDeliveryException("Already subscribed to this application's logs");
            }
            long appCount = subscriptionRepository.countByTopicKey(topicKey);
            if (appCount >= maxPerApplication)
                throw new MessageDeliveryException("Per-application subscriber limit reached");
            subscriptionRepository.save(new WebSocketSubscription(sessionId, subscriptionId, topicKey));
            events.publishEvent(new LogViewerEvent(applicationId, true));
            return;
        }
        if (destination.startsWith("/topic/application-health/")) {
            Long applicationId =
                    TopicAccess.applicationId(destination.substring("/topic/application-health/".length()));
            topicAccess.requireApplicationUpdates(applicationId, role, username);
            // Not tracked in websocket_subscriptions: nothing depends on whether anyone is listening.
            return;
        }
        if (destination.startsWith("/topic/application-status/")) {
            Long applicationId =
                    TopicAccess.applicationId(destination.substring("/topic/application-status/".length()));
            topicAccess.requireApplicationUpdates(applicationId, role, username);
            return;
        }
        throw new MessageDeliveryException("Unknown topic: " + destination);
    }

    void handleUnsubscribe(StompHeaderAccessor accessor) {
        List<String> keys = subscriptionRepository.findTopicKeys(accessor.getSessionId(), accessor.getSubscriptionId());
        subscriptionRepository.deleteAllBySubscription(accessor.getSessionId(), accessor.getSubscriptionId());
        publishViewersLeft(keys);
    }

    void cleanupSession(String sessionId) {
        if (sessionId == null) return;
        List<String> keys = subscriptionRepository.findTopicKeysBySession(sessionId);
        subscriptionRepository.deleteAllBySession(sessionId);
        publishViewersLeft(keys);
        int deleted = connectionRepository.deleteAllBySession(sessionId);
        String username = sessionUsers.remove(sessionId);
        if (deleted > 0) {
            globalConnections.updateAndGet(v -> Math.max(0, v - 1));
            if (username != null) {
                AtomicInteger userCount = perUserConnections.get(username);
                if (userCount != null) {
                    int remaining = userCount.updateAndGet(v -> Math.max(0, v - 1));
                    if (remaining == 0) browserClosedLogout.lastConnectionDropped(username, java.time.Instant.now());
                }
            }
        }
    }

    @EventListener
    public void onSessionDisconnect(SessionDisconnectEvent event) {
        cleanupSession(event.getSessionId());
    }

    private boolean isConnected(String username) {
        AtomicInteger current = perUserConnections.get(username);
        return current != null && current.get() > 0;
    }

    private void publishViewersLeft(List<String> topicKeys) {
        for (String key : topicKeys) {
            try {
                events.publishEvent(new LogViewerEvent(Long.valueOf(key), false));
            } catch (NumberFormatException ignored) {
                // "audit-log" and other non-application topics
            }
        }
    }

    private String requireUsername(StompHeaderAccessor accessor) {
        if (accessor.getUser() == null || accessor.getUser().getName() == null)
            throw new MessageDeliveryException("No authenticated principal");
        return accessor.getUser().getName();
    }
}
