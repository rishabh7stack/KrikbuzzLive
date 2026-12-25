
package com.krikbuzz;

import com.krikbuzz.entity.Ball;
import com.krikbuzz.entity.ChatMessage;
import com.krikbuzz.handler.CricketWebSocketHandler;
import com.krikbuzz.repository.BallRepository;

import tools.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.net.URI;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CricketWebSocketHandlerTest {

    @Mock
    private BallRepository ballRepository;

    @Mock
    private ObjectMapper objectMapper;

    @Mock
    private WebSocketSession session;

    private CricketWebSocketHandler handler;

    @BeforeEach
    void setUp() throws Exception {
        handler = new CricketWebSocketHandler(
                ballRepository,
                objectMapper
        );

        lenient().when(session.getId()).thenReturn("session-1");
        lenient().when(session.isOpen()).thenReturn(true);

        lenient().when(objectMapper.writeValueAsString(any()))
                .thenReturn("{\"type\":\"test\"}");
    }

    private Ball createBall(long seq) {
        Ball ball = mock(Ball.class);

        lenient().when(ball.getMatchId()).thenReturn("demo");
        lenient().when(ball.getSeq()).thenReturn(seq);

        return ball;
    }

    private void connect(String uri) throws Exception {
        when(session.getUri()).thenReturn(URI.create(uri));
        handler.afterConnectionEstablished(session);
    }

    @Test
    void shouldReplayMissedBallsOnConnection() throws Exception {
        Ball ball1 = createBall(11);
        Ball ball2 = createBall(12);

        when(ballRepository
                .findByMatchIdAndSeqGreaterThanOrderBySeqAsc("demo", 10L))
                .thenReturn(List.of(ball1, ball2));

        connect("ws://localhost:8080/ws?matchId=demo&since=10");

        verify(ballRepository)
                .findByMatchIdAndSeqGreaterThanOrderBySeqAsc("demo", 10L);

        verify(session, times(2)).sendMessage(any(TextMessage.class));
    }

    @Test
    void shouldUseZeroAsDefaultSinceValue() throws Exception {
        when(ballRepository
                .findByMatchIdAndSeqGreaterThanOrderBySeqAsc("demo", 0L))
                .thenReturn(List.of());

        connect("ws://localhost:8080/ws?matchId=demo");

        verify(ballRepository)
                .findByMatchIdAndSeqGreaterThanOrderBySeqAsc("demo", 0L);
    }

    @Test
    void shouldCloseConnectionWhenMatchIdIsMissing() throws Exception {
        connect("ws://localhost:8080/ws?since=0");

        verify(session).close(eq(CloseStatus.BAD_DATA));
        verifyNoInteractions(ballRepository);
    }

    @Test
    void shouldCloseConnectionWhenSinceIsNegative() throws Exception {
        connect("ws://localhost:8080/ws?matchId=demo&since=-1");

        verify(session).close(eq(CloseStatus.BAD_DATA));
        verifyNoInteractions(ballRepository);
    }

    @Test
    void shouldBroadcastBallToConnectedSession() throws Exception {
        when(ballRepository
                .findByMatchIdAndSeqGreaterThanOrderBySeqAsc("demo", 0L))
                .thenReturn(List.of());

        connect("ws://localhost:8080/ws?matchId=demo&since=0");

        reset(session);
        when(session.getId()).thenReturn("session-1");
        when(session.isOpen()).thenReturn(true);

        handler.broadcastBall(createBall(1));

        verify(session).sendMessage(any(TextMessage.class));
    }

    @Test
    void shouldBroadcastCommentaryToConnectedSession() throws Exception {
        when(ballRepository
                .findByMatchIdAndSeqGreaterThanOrderBySeqAsc("demo", 0L))
                .thenReturn(List.of());

        connect("ws://localhost:8080/ws?matchId=demo&since=0");

        reset(session);
        when(session.getId()).thenReturn("session-1");
        when(session.isOpen()).thenReturn(true);

        Ball ball = createBall(1);
        when(ball.getCommentary()).thenReturn("Excellent boundary!");

        handler.broadcastCommentary(ball);

        verify(session).sendMessage(any(TextMessage.class));
    }

    @Test
    void shouldBroadcastChatToConnectedSession() throws Exception {
        when(ballRepository
                .findByMatchIdAndSeqGreaterThanOrderBySeqAsc("demo", 0L))
                .thenReturn(List.of());

        connect("ws://localhost:8080/ws?matchId=demo&since=0");

        reset(session);
        when(session.getId()).thenReturn("session-1");
        when(session.isOpen()).thenReturn(true);

        ChatMessage message = new ChatMessage();
        message.setMatchId("demo");
        message.setUserId(1L);
        message.setText("Hello everyone!");

        handler.broadcastChat(message, "Rishabh");

        verify(session).sendMessage(any(TextMessage.class));
    }

    @Test
    void shouldNotSendMessageToClosedSession() throws Exception {
        when(ballRepository
                .findByMatchIdAndSeqGreaterThanOrderBySeqAsc("demo", 0L))
                .thenReturn(List.of());

        connect("ws://localhost:8080/ws?matchId=demo&since=0");

        when(session.isOpen()).thenReturn(false);

        handler.broadcastBall(createBall(1));

        verify(session, never()).sendMessage(any(TextMessage.class));
    }
}
