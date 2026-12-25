
package com.krikbuzz;

import com.krikbuzz.ai.GeminiService;
import com.krikbuzz.ai.GeminiService.GeminiRateLimitException;
import com.krikbuzz.entity.Ball;
import com.krikbuzz.entity.Ball.CommentaryStatus;
import com.krikbuzz.handler.CricketWebSocketHandler;
import com.krikbuzz.repository.BallRepository;
import com.krikbuzz.service.BallCommentaryService;
import com.krikbuzz.service.CommentaryQueueTransactionService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class BallCommentaryServiceTest {

    @Mock
    private GeminiService geminiService;

    @Mock
    private BallRepository ballRepository;

    @Mock
    private CricketWebSocketHandler webSocketHandler;

    @Mock
    private CommentaryQueueTransactionService transactionService;

    @InjectMocks
    private BallCommentaryService commentaryService;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(
                commentaryService,
                "commentaryEnabled",
                true
        );

        ReflectionTestUtils.setField(
                commentaryService,
                "minimumPendingBalls",
                20
        );

        lenient().when(geminiService.isCoolingDown())
                .thenReturn(false);
    }

    private Ball createBall(long id) {
        Ball ball = mock(Ball.class);

        lenient().when(ball.getId()).thenReturn(id);

        lenient().when(ball.getCommentaryStatus())
                .thenReturn(CommentaryStatus.PROCESSING);

        return ball;
    }

    @Test
    void shouldRecoverPendingCommentaryOnStartup() {
        commentaryService.recoverPendingCommentary();

        verify(transactionService).recoverProcessingBalls();
    }

    @Test
    void shouldNotProcessWhenGeminiIsCoolingDown() {
        when(geminiService.isCoolingDown()).thenReturn(true);
        when(geminiService.getRemainingCooldownMs())
                .thenReturn(60_000L);

        commentaryService.processPendingCommentary();

        verify(geminiService).isCoolingDown();
        verify(geminiService).getRemainingCooldownMs();

        verifyNoInteractions(ballRepository);

        verify(transactionService, never())
                .markBatchProcessing(anyList());

        verifyNoInteractions(webSocketHandler);
    }

    @Test
    void shouldNotProcessWhenPendingCountIsBelowMinimum() {
        when(ballRepository.countByCommentaryStatus(
                CommentaryStatus.PENDING
        )).thenReturn(10L);

        commentaryService.processPendingCommentary();

        verify(geminiService).isCoolingDown();

        verify(ballRepository).countByCommentaryStatus(
                CommentaryStatus.PENDING
        );

        verify(ballRepository, never())
                .findTop20ByCommentaryStatusOrderBySeqAsc(any());

        verify(geminiService, never())
                .generateBallCommentaries(anyList());
    }

    @Test
    void shouldGenerateAndSaveCommentarySuccessfully() {
        Ball ball = createBall(1L);

        when(ballRepository.countByCommentaryStatus(
                CommentaryStatus.PENDING
        )).thenReturn(20L);

        when(ballRepository.findTop20ByCommentaryStatusOrderBySeqAsc(
                CommentaryStatus.PENDING
        )).thenReturn(List.of(ball));

        when(transactionService.markBatchProcessing(List.of(1L)))
                .thenReturn(List.of(ball));

        when(geminiService.generateBallCommentaries(List.of(ball)))
                .thenReturn(Map.of(1L, "  Excellent boundary!  "));

        when(transactionService.saveCompleted(
                1L,
                "Excellent boundary!"
        )).thenReturn(ball);

        commentaryService.processPendingCommentary();

        verify(transactionService).saveCompleted(
                1L,
                "Excellent boundary!"
        );

        verify(webSocketHandler).broadcastCommentary(ball);

        verify(transactionService, never())
                .handleFailure(1L);

        verify(transactionService, never())
                .releaseBatch(anyList());
    }

    @Test
    void shouldHandleMissingCommentary() {
        Ball ball = createBall(2L);

        when(ballRepository.countByCommentaryStatus(
                CommentaryStatus.PENDING
        )).thenReturn(20L);

        when(ballRepository.findTop20ByCommentaryStatusOrderBySeqAsc(
                CommentaryStatus.PENDING
        )).thenReturn(List.of(ball));

        when(transactionService.markBatchProcessing(List.of(2L)))
                .thenReturn(List.of(ball));

        when(geminiService.generateBallCommentaries(List.of(ball)))
                .thenReturn(Map.of());

        commentaryService.processPendingCommentary();

        verify(transactionService).handleFailure(2L);

        verify(transactionService, never())
                .saveCompleted(anyLong(), anyString());

        verifyNoInteractions(webSocketHandler);
    }

    @Test
    void shouldHandleGeminiFailure() {
        Ball ball1 = createBall(3L);
        Ball ball2 = createBall(4L);

        when(ballRepository.countByCommentaryStatus(
                CommentaryStatus.PENDING
        )).thenReturn(20L);

        when(ballRepository.findTop20ByCommentaryStatusOrderBySeqAsc(
                CommentaryStatus.PENDING
        )).thenReturn(List.of(ball1, ball2));

        when(transactionService.markBatchProcessing(List.of(3L, 4L)))
                .thenReturn(List.of(ball1, ball2));

        when(geminiService.generateBallCommentaries(
                List.of(ball1, ball2)
        )).thenThrow(new RuntimeException("Gemini unavailable"));

        commentaryService.processPendingCommentary();

        verify(transactionService).handleFailure(3L);
        verify(transactionService).handleFailure(4L);

        verify(transactionService, never())
                .releaseBatch(anyList());

        verifyNoInteractions(webSocketHandler);
    }

    @Test
    void shouldReleaseBatchWithoutIncreasingAttemptsOnRateLimit() {
        Ball ball1 = createBall(7L);
        Ball ball2 = createBall(8L);

        when(ballRepository.countByCommentaryStatus(
                CommentaryStatus.PENDING
        )).thenReturn(20L);

        when(ballRepository.findTop20ByCommentaryStatusOrderBySeqAsc(
                CommentaryStatus.PENDING
        )).thenReturn(List.of(ball1, ball2));

        when(transactionService.markBatchProcessing(List.of(7L, 8L)))
                .thenReturn(List.of(ball1, ball2));

        when(geminiService.generateBallCommentaries(
                List.of(ball1, ball2)
        )).thenThrow(
                new GeminiRateLimitException("Quota exhausted", null)
        );

        commentaryService.processPendingCommentary();

        verify(transactionService).releaseBatch(List.of(7L, 8L));

        verify(transactionService, never())
                .handleFailure(anyLong());

        verify(transactionService, never())
                .saveCompleted(anyLong(), anyString());

        verifyNoInteractions(webSocketHandler);
    }

    @Test
    void shouldStopWhenBatchClaimFails() {
        Ball ball = createBall(5L);

        when(ballRepository.countByCommentaryStatus(
                CommentaryStatus.PENDING
        )).thenReturn(20L);

        when(ballRepository.findTop20ByCommentaryStatusOrderBySeqAsc(
                CommentaryStatus.PENDING
        )).thenReturn(List.of(ball));

        when(transactionService.markBatchProcessing(List.of(5L)))
                .thenThrow(new RuntimeException("Claim failed"));

        commentaryService.processPendingCommentary();

        verify(geminiService).isCoolingDown();

        verify(geminiService, never())
                .generateBallCommentaries(anyList());

        verify(transactionService, never())
                .handleFailure(anyLong());

        verifyNoInteractions(webSocketHandler);
    }

    @Test
    void shouldHandleEmptyClaimedBatch() {
        Ball ball = createBall(6L);

        when(ballRepository.countByCommentaryStatus(
                CommentaryStatus.PENDING
        )).thenReturn(20L);

        when(ballRepository.findTop20ByCommentaryStatusOrderBySeqAsc(
                CommentaryStatus.PENDING
        )).thenReturn(List.of(ball));

        when(transactionService.markBatchProcessing(List.of(6L)))
                .thenReturn(List.of());

        commentaryService.processPendingCommentary();

        verify(geminiService).isCoolingDown();

        verify(geminiService, never())
                .generateBallCommentaries(anyList());

        verifyNoInteractions(webSocketHandler);
    }
}
