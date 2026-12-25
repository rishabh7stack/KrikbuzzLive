
package com.krikbuzz;

import com.krikbuzz.entity.Ball;
import com.krikbuzz.entity.Ball.CommentaryStatus;
import com.krikbuzz.repository.BallRepository;
import com.krikbuzz.service.CommentaryQueueTransactionService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CommentaryQueueTransactionServiceTest {

    @Mock
    private BallRepository ballRepository;

    @InjectMocks
    private CommentaryQueueTransactionService transactionService;

    private Ball ball;

    @BeforeEach
    void setUp() {
        ball = mock(Ball.class);
        lenient().when(ball.getId()).thenReturn(1L);
    }

    @Test
    void shouldRecoverProcessingBalls() {

        when(ballRepository.findByCommentaryStatus(
                CommentaryStatus.PROCESSING
        )).thenReturn(List.of(ball));

        transactionService.recoverProcessingBalls();

        verify(ball).setCommentaryStatus(CommentaryStatus.PENDING);
        verify(ball).setCommentaryUpdatedAt(any());
        verify(ballRepository).saveAll(List.of(ball));
    }

    @Test
    void shouldMarkPendingBallsAsProcessingWithoutIncreasingAttempts() {

        when(ballRepository.findAllById(List.of(1L)))
                .thenReturn(List.of(ball));

        when(ball.getCommentaryStatus())
                .thenReturn(CommentaryStatus.PENDING);

        when(ball.getCommentaryAttempts()).thenReturn(0);

        when(ballRepository.saveAll(List.of(ball)))
                .thenReturn(List.of(ball));

        List<Ball> result =
                transactionService.markBatchProcessing(List.of(1L));

        assertEquals(1, result.size());

        verify(ball).setCommentaryStatus(CommentaryStatus.PROCESSING);
        verify(ball).setCommentaryUpdatedAt(any());

        verify(ball, never()).setCommentaryAttempts(anyInt());
    }

    @Test
    void shouldRejectBallThatIsNotPending() {

        when(ballRepository.findAllById(List.of(1L)))
                .thenReturn(List.of(ball));

        when(ball.getCommentaryStatus())
                .thenReturn(CommentaryStatus.COMPLETED);

        assertThrows(
                IllegalStateException.class,
                () -> transactionService.markBatchProcessing(List.of(1L))
        );

        verify(ballRepository, never()).saveAll(anyList());
    }

    @Test
    void shouldSaveCompletedCommentary() {

        when(ballRepository.findById(1L))
                .thenReturn(Optional.of(ball));

        when(ball.getCommentaryStatus())
                .thenReturn(CommentaryStatus.PROCESSING);

        when(ballRepository.save(ball)).thenReturn(ball);

        Ball result = transactionService.saveCompleted(
                1L,
                "Excellent shot!"
        );

        assertNotNull(result);

        verify(ball).setCommentary("Excellent shot!");
        verify(ball).setCommentaryStatus(CommentaryStatus.COMPLETED);
        verify(ball).setCommentaryUpdatedAt(any());
        verify(ballRepository).save(ball);
    }

    @Test
    void shouldMarkFailedBallAsPendingWhenAttemptsBelowThree() {

        when(ballRepository.findById(1L))
                .thenReturn(Optional.of(ball));

        when(ball.getCommentaryStatus())
                .thenReturn(CommentaryStatus.PROCESSING);

        when(ball.getCommentaryAttempts()).thenReturn(1);

        transactionService.handleFailure(1L);

        verify(ball).setCommentaryAttempts(2);
        verify(ball).setCommentaryStatus(CommentaryStatus.PENDING);
        verify(ball).setCommentaryUpdatedAt(any());
        verify(ballRepository).save(ball);
    }

    @Test
    void shouldMarkFailedBallAsFailedAfterThreeAttempts() {

        when(ballRepository.findById(1L))
                .thenReturn(Optional.of(ball));

        when(ball.getCommentaryStatus())
                .thenReturn(CommentaryStatus.PROCESSING);

        when(ball.getCommentaryAttempts()).thenReturn(2);

        transactionService.handleFailure(1L);

        verify(ball).setCommentaryAttempts(3);
        verify(ball).setCommentaryStatus(CommentaryStatus.FAILED);
        verify(ball).setCommentaryUpdatedAt(any());
        verify(ballRepository).save(ball);
    }

    @Test
    void shouldReleaseBatchWithoutIncreasingAttempts() {

        when(ballRepository.findAllById(List.of(1L)))
                .thenReturn(List.of(ball));

        when(ball.getCommentaryStatus())
                .thenReturn(CommentaryStatus.PROCESSING);

        transactionService.releaseBatch(List.of(1L));

        verify(ball).setCommentaryStatus(CommentaryStatus.PENDING);
        verify(ball).setCommentaryUpdatedAt(any());

        verify(ball, never()).setCommentaryAttempts(anyInt());

        verify(ballRepository).saveAll(List.of(ball));
    }

    @Test
    void shouldRetryFailedCommentary() {

        when(ballRepository.findByCommentaryStatus(
                CommentaryStatus.FAILED
        )).thenReturn(List.of(ball));

        int result = transactionService.retryFailedCommentary();

        assertEquals(1, result);

        verify(ball).setCommentaryStatus(CommentaryStatus.PENDING);
        verify(ball).setCommentaryAttempts(0);
        verify(ball).setCommentaryUpdatedAt(any());

        verify(ballRepository).saveAll(List.of(ball));
    }

    @Test
    void shouldIgnoreFailureWhenBallIsNotProcessing() {

        when(ballRepository.findById(1L))
                .thenReturn(Optional.of(ball));

        when(ball.getCommentaryStatus())
                .thenReturn(CommentaryStatus.COMPLETED);

        transactionService.handleFailure(1L);

        verify(ball, never()).setCommentaryAttempts(anyInt());
        verify(ball, never()).setCommentaryStatus(any());
        verify(ballRepository, never()).save(ball);
    }
}
