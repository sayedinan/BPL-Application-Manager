package com.watchtower.admin.auth;

import com.watchtower.admin.websocket.LiveSocketRegistry;
import java.util.ArrayList;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.stereotype.Component;

/** Ends every session and live socket of a user. */
@Component
public class SessionRevoker {

    private final FindByIndexNameSessionRepository<?> sessionRepository;
    private final LiveSocketRegistry liveSockets;

    public SessionRevoker(FindByIndexNameSessionRepository<?> sessionRepository, LiveSocketRegistry liveSockets) {
        this.sessionRepository = sessionRepository;
        this.liveSockets = liveSockets;
    }

    /** Deletes every live session whose principal is {@code username}. No-op for null. */
    public void revoke(String username) {
        if (username == null) return;
        new ArrayList<>(sessionRepository.findByPrincipalName(username).keySet())
                .forEach(sessionRepository::deleteById);
        liveSockets.closeForUser(username);
    }
}
