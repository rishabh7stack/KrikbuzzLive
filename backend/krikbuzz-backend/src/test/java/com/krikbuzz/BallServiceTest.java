
package com.krikbuzz;

import com.krikbuzz.entity.Ball;
import com.krikbuzz.entity.Ball.CommentaryStatus;
import com.krikbuzz.handler.CricketWebSocketHandler;
import com.krikbuzz.repository.BallRepository;
import com.krikbuzz.service.BallService;
import com.krikbuzz.service.PredictionService;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class BallServiceTest {

    @Mock
    private BallRepository ballRepository;

    @Mock
    private CricketWebSocketHandler webSocketHandler;

    @Mock
    private PredictionService predictionService;

    @InjectMocks
    private BallService ballService;

    @BeforeEach
    void setUp() {
        TransactionSynchronizationManager.initSynchronization();
    }

    @AfterEach
    void tearDown() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    private Ball createBall(Long seq, Integer cycle) {
        Ball ball = new Ball();
        ball.setMatchId("demo");
        ball.setSeq(seq);
        ball.setMatchCycle(cycle);
        ball.setInnings(1);
        ball.setOverNumber(0);
        ball.setBallNumber(1);
        ball.setRuns(1);
        ball.setWicket(false);
        ball.setLegalDelivery(true);
        return ball;
    }

    @Test
    void generateBallShouldCreateFirstBall() {

        when(ballRepository.findFirstByMatchIdOrderBySeqDesc("demo"))
                .thenReturn(Optional.empty());

        when(ballRepository.save(any(Ball.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        Ball result = ballService.generateBall("demo");

        assertNotNull(result);
        assertEquals("demo", result.getMatchId());
        assertEquals(1L, result.getSeq());
        assertEquals(1, result.getMatchCycle());
        assertEquals(1, result.getInnings());
        assertEquals(0, result.getOverNumber());
        assertEquals(1, result.getBallNumber());

        assertTrue(result.isLegalDelivery());
        assertTrue(result.getRuns() >= 0);
        assertTrue(result.getRuns() <= 6);
        assertEquals(CommentaryStatus.PENDING,
                result.getCommentaryStatus());

        assertNotNull(result.getCommentary());
        assertEquals(0, result.getCommentaryAttempts());

        verify(ballRepository).save(any(Ball.class));
    }

    @Test
    void generateBallShouldIncrementSequence() {

        Ball previousBall = createBall(41L, 1);

        when(ballRepository.findFirstByMatchIdOrderBySeqDesc("demo"))
                .thenReturn(Optional.of(previousBall));

        when(ballRepository.save(any(Ball.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        Ball result = ballService.generateBall("demo");

        assertEquals(42L, result.getSeq());
        assertEquals(1, result.getMatchCycle());
        assertEquals(1, result.getInnings());

        verify(ballRepository).save(any(Ball.class));
    }

    @Test
    void generateBallShouldStartSecondInningsAfter20Overs() {

        Ball previousBall = createBall(120L, 1);

        when(ballRepository.findFirstByMatchIdOrderBySeqDesc("demo"))
                .thenReturn(Optional.of(previousBall));

        when(ballRepository
                .countByMatchIdAndMatchCycleAndInningsAndLegalDeliveryTrue(
                        "demo", 1, 1))
                .thenReturn(120L);

        when(ballRepository.save(any(Ball.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        Ball result = ballService.generateBall("demo");

        assertEquals(121L, result.getSeq());
        assertEquals(1, result.getMatchCycle());
        assertEquals(2, result.getInnings());
        assertEquals(0, result.getOverNumber());
        assertEquals(1, result.getBallNumber());

        verify(ballRepository).save(any(Ball.class));
    }

    @Test
    void generateBallShouldStartNewCycleAfterBothInningsComplete() {

        Ball previousBall = createBall(240L, 2);

        when(ballRepository.findFirstByMatchIdOrderBySeqDesc("demo"))
                .thenReturn(Optional.of(previousBall));

        when(ballRepository.countByMatchIdAndMatchCycleAndInnings(
                "demo", 2, 2))
                .thenReturn(1L);

        when(ballRepository
                .countByMatchIdAndMatchCycleAndInningsAndLegalDeliveryTrue(
                        "demo", 2, 2))
                .thenReturn(120L);

        when(ballRepository.save(any(Ball.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        Ball result = ballService.generateBall("demo");

        assertEquals(241L, result.getSeq());
        assertEquals(3, result.getMatchCycle());
        assertEquals(1, result.getInnings());
        assertEquals(0, result.getOverNumber());
        assertEquals(1, result.getBallNumber());

        verify(ballRepository).save(any(Ball.class));
    }
}
