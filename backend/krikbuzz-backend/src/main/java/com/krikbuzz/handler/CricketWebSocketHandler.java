
package com.krikbuzz.handler;

import com.krikbuzz.entity.Ball;
import com.krikbuzz.entity.ChatMessage;
import com.krikbuzz.repository.BallRepository;
import tools.jackson.databind.ObjectMapper;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class CricketWebSocketHandler extends TextWebSocketHandler {

    private static final Logger log =
            LoggerFactory.getLogger(CricketWebSocketHandler.class);

    private static final int SEND_TIME_LIMIT_MS = 2000;
    private static final int SEND_BUFFER_LIMIT_BYTES = 512 * 1024;

    private final BallRepository ballRepository;
    private final ObjectMapper objectMapper;

    private final Map<String, Set<WebSocketSession>> sessions =
            new ConcurrentHashMap<>();

    private final Map<String, String> sessionMatchIds =
            new ConcurrentHashMap<>();

    private final Map<String, Object> matchLocks =
            new ConcurrentHashMap<>();

    public CricketWebSocketHandler(
            BallRepository ballRepository,
            ObjectMapper objectMapper) {

        this.ballRepository = ballRepository;
        this.objectMapper = objectMapper;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session)
            throws Exception {

        String matchId = getQueryParam(session, "matchId");

        if (matchId == null || matchId.isBlank()) {
            session.close(CloseStatus.BAD_DATA);
            return;
        }

        long since;

        try {
            since = Long.parseLong(
                    getQueryParam(session, "since", "0")
            );

            if (since < 0) {
                session.close(CloseStatus.BAD_DATA);
                return;
            }

        } catch (NumberFormatException e) {
            session.close(CloseStatus.BAD_DATA);
            return;
        }

        WebSocketSession safeSession =
                new ConcurrentWebSocketSessionDecorator(
                        session,
                        SEND_TIME_LIMIT_MS,
                        SEND_BUFFER_LIMIT_BYTES
                );

        Object lock = matchLocks.computeIfAbsent(
                matchId,
                key -> new Object()
        );

        synchronized (lock) {

            sessions.computeIfAbsent(
                    matchId,
                    key -> ConcurrentHashMap.newKeySet()
            ).add(safeSession);

            sessionMatchIds.put(
                    safeSession.getId(),
                    matchId
            );

            try {

                var missedBalls =
                        ballRepository
                                .findByMatchIdAndSeqGreaterThanOrderBySeqAsc(
                                        matchId,
                                        since
                                );

                for (Ball ball : missedBalls) {

                    if (!sendBall(safeSession, ball)) {
                        removeSession(safeSession);
                        break;
                    }
                }

            } catch (Exception e) {

                log.error(
                        "Failed to replay missed balls for match {}",
                        matchId,
                        e
                );

                removeSession(safeSession);

                if (session.isOpen()) {
                    session.close(CloseStatus.SERVER_ERROR);
                }
            }
        }
    }

    // Broadcast every live ball to all connected fans.
    public void broadcastBall(Ball ball) {

        if (ball == null || ball.getMatchId() == null) {
            return;
        }

        String matchId = ball.getMatchId();

        Map<String, Object> payload = Map.of(
                "type", "ball",
                "seq", ball.getSeq(),
                "ball", ball
        );

        broadcastToMatch(matchId, payload);
    }

    // Broadcast AI commentary.
    public void broadcastCommentary(Ball ball) {

        if (ball == null || ball.getMatchId() == null) {
            return;
        }

        Map<String, Object> payload = Map.of(
                "type", "commentary",
                "seq", ball.getSeq(),
                "commentary",
                ball.getCommentary() == null
                        ? ""
                        : ball.getCommentary()
        );

        broadcastToMatch(ball.getMatchId(), payload);
    }

    // Broadcast fan chat.
    public void broadcastChat(ChatMessage message, String name) {

        if (message == null || message.getMatchId() == null) {
            return;
        }

        Map<String, Object> payload = new LinkedHashMap<>();

        payload.put("type", "chat");
        payload.put("id", message.getId());
        payload.put("matchId", message.getMatchId());
        payload.put("userId", message.getUserId());
        payload.put("name", name);
        payload.put("text", message.getText());

        payload.put(
                "createdAt",
                message.getCreatedAt() == null
                        ? null
                        : message.getCreatedAt().toString()
        );

        broadcastToMatch(message.getMatchId(), payload);
    }

    // Serialize once, then send the same JSON to every connected session.
    private void broadcastToMatch(
            String matchId,
            Map<String, Object> payload) {

        Object lock = matchLocks.computeIfAbsent(
                matchId,
                key -> new Object()
        );

        synchronized (lock) {

            Set<WebSocketSession> matchSessions =
                    sessions.get(matchId);

            if (matchSessions == null || matchSessions.isEmpty()) {
                return;
            }

            final String json;

            try {
                json = objectMapper.writeValueAsString(payload);

            } catch (Exception e) {

                log.error(
                        "Could not serialize WebSocket payload for match {}",
                        matchId,
                        e
                );

                return;
            }

            for (WebSocketSession session : matchSessions) {

                if (!sendPayloadJson(session, json)) {
                    removeSession(session);
                }
            }
        }
    }

    private boolean sendBall(
            WebSocketSession session,
            Ball ball) {

        Map<String, Object> payload = Map.of(
                "type", "ball",
                "seq", ball.getSeq(),
                "ball", ball
        );

        return sendPayload(session, payload);
    }

    private boolean sendPayload(
            WebSocketSession session,
            Map<String, Object> payload) {

        try {

            String json = objectMapper.writeValueAsString(payload);

            return sendPayloadJson(session, json);

        } catch (Exception e) {

            log.warn(
                    "Could not serialize payload for session {}: {}",
                    session.getId(),
                    e.getMessage()
            );

            return false;
        }
    }

    private boolean sendPayloadJson(
            WebSocketSession session,
            String json) {

        if (!session.isOpen()) {
            return false;
        }

        try {

            session.sendMessage(new TextMessage(json));

            return session.isOpen();

        } catch (Exception e) {

            log.warn(
                    "WebSocket send failed for session {}: {}",
                    session.getId(),
                    e.getMessage()
            );

            return false;
        }
    }

    private String getQueryParam(
            WebSocketSession session,
            String key) {

        return getQueryParam(session, key, null);
    }

    private String getQueryParam(
            WebSocketSession session,
            String key,
            String defaultValue) {

        if (session.getUri() == null) {
            return defaultValue;
        }

        String query = session.getUri().getRawQuery();

        if (query == null) {
            return defaultValue;
        }

        for (String pair : query.split("&")) {

            String[] parts = pair.split("=", 2);

            String paramName = URLDecoder.decode(
                    parts[0],
                    StandardCharsets.UTF_8
            );

            if (paramName.equals(key)) {

                if (parts.length < 2) {
                    return "";
                }

                return URLDecoder.decode(
                        parts[1],
                        StandardCharsets.UTF_8
                );
            }
        }

        return defaultValue;
    }

    private void removeSession(WebSocketSession session) {

        String matchId =
                sessionMatchIds.remove(session.getId());

        if (matchId == null) {
            return;
        }

        Set<WebSocketSession> matchSessions =
                sessions.get(matchId);

        if (matchSessions != null) {

            matchSessions.remove(session);

            if (matchSessions.isEmpty()) {
                sessions.remove(matchId, matchSessions);
            }
        }
    }

    @Override
    public void afterConnectionClosed(
            WebSocketSession session,
            CloseStatus status) {

        removeSession(session);
    }
}
