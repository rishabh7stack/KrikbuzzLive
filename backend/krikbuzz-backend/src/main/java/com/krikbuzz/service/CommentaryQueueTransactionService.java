
package com.krikbuzz.service;

import com.krikbuzz.entity.Ball;
import com.krikbuzz.entity.Ball.CommentaryStatus;
import com.krikbuzz.repository.BallRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

@Service
public class CommentaryQueueTransactionService {

    private final BallRepository ballRepository;

    private static final int MAX_ATTEMPTS = 3;

    public CommentaryQueueTransactionService(
            BallRepository ballRepository) {
        this.ballRepository = ballRepository;
    }

    @Transactional
    public void recoverProcessingBalls() {

        List<Ball> balls =
                ballRepository.findByCommentaryStatus(
                        CommentaryStatus.PROCESSING
                );

        for (Ball ball : balls) {
            ball.setCommentaryStatus(CommentaryStatus.PENDING);
            ball.setCommentaryUpdatedAt(LocalDateTime.now());
        }

        ballRepository.saveAll(balls);
    }

    @Transactional
    public List<Ball> markBatchProcessing(List<Long> ballIds) {

        List<Ball> claimedBalls = ballRepository.findAllById(ballIds);

        if (claimedBalls.size() != ballIds.size()) {
            throw new IllegalStateException(
                    "Some commentary queue records could not be found."
            );
        }

        for (Ball ball : claimedBalls) {

            if (ball.getCommentaryStatus() != CommentaryStatus.PENDING) {
                throw new IllegalStateException(
                        "Ball " + ball.getId() + " is not pending."
                );
            }

            int attempts = ball.getCommentaryAttempts() == null
                    ? 0
                    : ball.getCommentaryAttempts();

            if (attempts >= MAX_ATTEMPTS) {
                ball.setCommentaryStatus(CommentaryStatus.FAILED);
            } else {
                ball.setCommentaryStatus(CommentaryStatus.PROCESSING);
            }

            ball.setCommentaryUpdatedAt(LocalDateTime.now());
        }

        return ballRepository.saveAll(claimedBalls);
    }

    @Transactional
    public void releaseBatch(List<Long> ballIds) {

        if (ballIds == null || ballIds.isEmpty()) {
            return;
        }

        List<Ball> balls = ballRepository.findAllById(ballIds);

        for (Ball ball : balls) {
            if (ball.getCommentaryStatus() == CommentaryStatus.PROCESSING) {
                ball.setCommentaryStatus(CommentaryStatus.PENDING);
                ball.setCommentaryUpdatedAt(LocalDateTime.now());
            }
        }

        ballRepository.saveAll(balls);
    }

    @Transactional
    public Ball saveCompleted(Long ballId, String commentary) {

        if (commentary == null || commentary.isBlank()) {
            throw new IllegalArgumentException(
                    "Commentary cannot be empty."
            );
        }

        Ball ball = ballRepository.findById(ballId)
                .orElseThrow(() ->
                        new IllegalStateException(
                                "Ball not found: " + ballId
                        )
                );

        if (ball.getCommentaryStatus() != CommentaryStatus.PROCESSING) {
            throw new IllegalStateException(
                    "Ball is not being processed: " + ballId
            );
        }

        ball.setCommentary(commentary.trim());
        ball.setCommentaryStatus(CommentaryStatus.COMPLETED);
        ball.setCommentaryUpdatedAt(LocalDateTime.now());

        return ballRepository.save(ball);
    }

    @Transactional
    public void handleFailure(Long ballId) {

        Ball ball = ballRepository.findById(ballId)
                .orElseThrow(() ->
                        new IllegalStateException(
                                "Ball not found: " + ballId
                        )
                );

        if (ball.getCommentaryStatus() != CommentaryStatus.PROCESSING) {
            return;
        }

        int attempts = ball.getCommentaryAttempts() == null
                ? 0
                : ball.getCommentaryAttempts();

        attempts++;

        ball.setCommentaryAttempts(attempts);

        if (attempts >= MAX_ATTEMPTS) {
            ball.setCommentaryStatus(CommentaryStatus.FAILED);
        } else {
            ball.setCommentaryStatus(CommentaryStatus.PENDING);
        }

        ball.setCommentaryUpdatedAt(LocalDateTime.now());

        ballRepository.save(ball);
    }

    @Transactional
    public int retryFailedCommentary() {

        List<Ball> failedBalls =
                ballRepository.findByCommentaryStatus(
                        CommentaryStatus.FAILED
                );

        for (Ball ball : failedBalls) {
            ball.setCommentaryStatus(CommentaryStatus.PENDING);
            ball.setCommentaryAttempts(0);
            ball.setCommentaryUpdatedAt(LocalDateTime.now());
        }

        ballRepository.saveAll(failedBalls);

        return failedBalls.size();
    }
}
