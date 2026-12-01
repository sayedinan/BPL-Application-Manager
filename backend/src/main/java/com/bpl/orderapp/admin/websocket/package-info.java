/**
 * The live connection between the server and the browser: STOMP over a WebSocket at {@code /ws},
 * signed in with the session cookie.
 *
 * <p>Topics: {@code /topic/application-logs/{id}}, {@code /topic/audit-log},
 * {@code /topic/application-health/{id}} and {@code /topic/application-status/{id}}. Who may follow
 * which one is decided in {@code TopicAccess}, and the limits on connections (per user, per
 * application, in total) are enforced in {@code WebSocketAccessInterceptor}. {@code BrowserClosedLogout}
 * signs out people who closed the browser. {@code WebSocketBroadcast} sends the messages. The
 * messages themselves come from the {@code log}, {@code audit}, {@code health} and {@code status}
 * packages.
 */
package com.bpl.orderapp.admin.websocket;
