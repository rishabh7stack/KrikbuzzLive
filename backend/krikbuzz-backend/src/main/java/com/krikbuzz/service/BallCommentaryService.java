
package com.krikbuzz.service;

import com.krikbuzz.ai.GeminiService;
import com.krikbuzz.ai.GeminiService.GeminiRateLimitException;
import com.krikbuzz.entity.Ball;
import com.krikbuzz.entity.Ball.CommentaryStatus;
import com.krikbuzz.handler.CricketWebSocketHandler;
import com.krikbuzz.repository.BallRepository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

@Service
public class BallCommentaryService {

    private static final Logger log =
            LoggerFactory.getLogger(BallCommentaryService.class);

    private final GeminiService geminiService;
    private final BallRepository ballRepository;
    private final CricketWebSocketHandler webSocketHandler;
    private final CommentaryQueueTransactionService transactionService;

    private final AtomicBoolean workerBusy = new AtomicBoolean(false);

    @Value("${app.gemini.commentary-enabled:true}")
    private boolean commentaryEnabled;

    @Value("${app.gemini.commentary-min-pending:20}")
    private int minimumPendingBalls;

    public BallCommentaryService(
            GeminiService geminiService,
            BallRepository ballRepository,
            CricketWebSocketHandler webSocketHandler,
            CommentaryQueueTransactionService transactionService) {

        this.geminiService = geminiService;
        this.ballRepository = ballRepository;
        this.webSocketHandler = webSocketHandler;
        this.transactionService = transactionService;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void recoverPendingCommentary() {

        try {
            transactionService.recoverProcessingBalls();
            log.info("Pending commentary recovery completed.");

        } catch (Exception e) {
            log.error(
                    "Could not recover pending commentary: {}",
                    e.getMessage(),
                    e
            );
        }
    }

    @Scheduled(
            initialDelayString = "${app.gemini.commentary-interval-ms:7200000}",
            fixedDelayString = "${app.gemini.commentary-interval-ms:7200000}"
    )
    public void processPendingCommentary() {

        if (!commentaryEnabled) {
            return;
        }

        if (!workerBusy.compareAndSet(false, true)) {
            return;
        }

        try {

            // Do not claim database records while Gemini is cooling down.
            if (geminiService.isCoolingDown()) {
                log.info(
                        "Gemini commentary worker paused. Remaining cooldown={} ms",
                        geminiService.getRemainingCooldownMs()
                );
                return;
            }

            long pendingCount =
                    ballRepository.countByCommentaryStatus(
                            CommentaryStatus.PENDING
                    );

            if (pendingCount < minimumPendingBalls) {
                log.debug(
                        "Commentary queue waiting: pending={}, required={}",
                        pendingCount,
                        minimumPendingBalls
                );
                return;
            }

            List<Ball> pendingBalls =
                    ballRepository.findTop20ByCommentaryStatusOrderBySeqAsc(
                            CommentaryStatus.PENDING
                    );

            if (pendingBalls.isEmpty()) {
                return;
            }

            processBatch(pendingBalls);

        } catch (Exception e) {

            log.error(
                    "Commentary worker error: {}",
                    e.getMessage(),
                    e
            );

        } finally {
            workerBusy.set(false);
        }
    }

    private void processBatch(List<Ball> pendingBalls) {

        List<Long> ballIds = pendingBalls.stream()
                .map(Ball::getId)
                .toList();

        List<Ball> claimedBalls;

        try {
            claimedBalls =
                    transactionService.markBatchProcessing(ballIds);

        } catch (Exception claimError) {

            log.warn(
                    "Could not claim commentary batch: {}",
                    claimError.getMessage()
            );

            return;
        }

        List<Ball> processingBalls = claimedBalls.stream()
                .filter(ball ->
                        ball.getCommentaryStatus()
                                == CommentaryStatus.PROCESSING
                )
                .toList();

        if (processingBalls.isEmpty()) {
            log.info("No eligible balls in the claimed batch.");
            return;
        }

        List<Long> processingIds = processingBalls.stream()
                .map(Ball::getId)
                .toList();

        try {

            log.info(
                    "Starting AI commentary batch. Size={}",
                    processingBalls.size()
            );

            Map<Long, String> commentaries =
                    geminiService.generateBallCommentaries(processingBalls);

            for (Ball ball : processingBalls) {

                Long ballId = ball.getId();
                String commentary = commentaries.get(ballId);

                if (commentary == null || commentary.isBlank()) {

                    log.warn(
                            "Missing AI commentary for ballId={}",
                            ballId
                    );

                    handleBallFailure(ballId);
                    continue;
                }

                Ball completedBall;

                try {
                    completedBall =
                            transactionService.saveCompleted(
                                    ballId,
                                    commentary.trim()
                            );

                } catch (Exception saveError) {

                    log.error(
                            "Could not save commentary for ballId={}",
                            ballId,
                            saveError
                    );

                    handleBallFailure(ballId);
                    continue;
                }

                try {
                    webSocketHandler.broadcastCommentary(completedBall);

                } catch (Exception broadcastError) {

                    log.error(
                            "Commentary saved but WebSocket broadcast failed for ballId={}",
                            ballId,
                            broadcastError
                    );
                }
            }

            log.info(
                    "AI commentary batch finished. Requested={}",
                    processingBalls.size()
            );

        } catch (GeminiRateLimitException rateLimitError) {

            log.warn(
                    "Gemini quota reached. Releasing {} balls without increasing attempts.",
                    processingIds.size()
            );

            try {
                transactionService.releaseBatch(processingIds);
            } catch (Exception releaseError) {
                log.error(
                        "Could not release rate-limited commentary batch.",
                        releaseError
                );
            }

        } catch (Exception geminiError) {

            log.error(
                    "AI commentary generation failed: {}",
                    geminiError.getMessage(),
                    geminiError
            );

            // Only genuine processing failures consume retry attempts.
            for (Long ballId : processingIds) {
                handleBallFailure(ballId);
            }
        }
    }

    private void handleBallFailure(Long ballId) {

        try {
            transactionService.handleFailure(ballId);

        } catch (Exception persistenceError) {

            log.error(
                    "Could not update commentary failure status for ballId={}",
                    ballId,
                    persistenceError
            );
        }
    }
}
