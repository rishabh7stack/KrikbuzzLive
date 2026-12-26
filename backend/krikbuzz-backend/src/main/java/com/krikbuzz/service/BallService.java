
package com.krikbuzz.service;

import com.krikbuzz.entity.Ball;
import com.krikbuzz.entity.Ball.CommentaryStatus;
import com.krikbuzz.handler.CricketWebSocketHandler;
import com.krikbuzz.repository.BallRepository;
import com.krikbuzz.repository.MatchRepository;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.concurrent.ThreadLocalRandom;

@Service
public class BallService {

    private static final int MAX_OVERS = 20;
    private static final int MAX_WICKETS = 10;

    private final BallRepository ballRepository;
    private final MatchRepository matchRepository;
    private final CricketWebSocketHandler webSocketHandler;
    private final PredictionService predictionService;

    public BallService(
            BallRepository ballRepository,
            MatchRepository matchRepository,
            CricketWebSocketHandler webSocketHandler,
            PredictionService predictionService) {

        this.ballRepository = ballRepository;
        this.matchRepository = matchRepository;
        this.webSocketHandler = webSocketHandler;
        this.predictionService = predictionService;
    }

    @Transactional
    public Ball generateBall(String matchId) {

        // Serialize generation across backend instances sharing the same database.
        // The row lock remains held until this transaction commits.
        matchRepository.findByIdForUpdate(matchId)
                .orElseThrow(() -> new IllegalStateException("Match not found: " + matchId));

        // Fetch only the latest ball instead of loading full history.
        Ball latestBall = ballRepository
                .findFirstByMatchIdOrderBySeqDesc(matchId)
                .orElse(null);

        long nextSeq = latestBall == null
                ? 1L
                : latestBall.getSeq() + 1L;

        int currentCycle = latestBall == null
                ? 1
                : latestBall.getMatchCycle();

        // Preserve legacy demo history handling.
        if (currentCycle == 1) {

            long oldLegalBalls =
                    ballRepository
                            .countByMatchIdAndMatchCycleAndInningsAndLegalDeliveryTrue(
                                    matchId, 1, 1
                            );

            if (oldLegalBalls > MAX_OVERS * 6L) {
                currentCycle = 2;
            }
        }

        // Determine whether second innings has started.
        long secondInningsBallCount =
                ballRepository.countByMatchIdAndMatchCycleAndInnings(
                        matchId, currentCycle, 2
                );

        int innings = secondInningsBallCount > 0 ? 2 : 1;

        // Read only aggregate counts for the current innings.
        int legalBalls = (int)
                ballRepository
                        .countByMatchIdAndMatchCycleAndInningsAndLegalDeliveryTrue(
                                matchId, currentCycle, innings
                        );

        int wickets = (int)
                ballRepository
                        .countByMatchIdAndMatchCycleAndInningsAndWicketTrue(
                                matchId, currentCycle, innings
                        );

        // Check whether the current innings has finished.
        if (legalBalls >= MAX_OVERS * 6
                || wickets >= MAX_WICKETS) {

            if (innings == 1) {

                innings = 2;
                legalBalls = 0;
                wickets = 0;

            } else {

                currentCycle++;
                innings = 1;
                legalBalls = 0;
                wickets = 0;
            }
        }

        int overNumber = legalBalls / 6;
        int ballNumber = (legalBalls % 6) + 1;

        // Generate random cricket outcome.
        int[] outcomes = {
                0, 1, 1, 2, 2, 3,
                4, 4, 6, 0, 1, 0
        };

        int runs = outcomes[
                ThreadLocalRandom.current().nextInt(outcomes.length)
                ];

        boolean wicket =
                wickets < MAX_WICKETS
                        && ThreadLocalRandom.current().nextInt(10) == 0;

        if (wicket) {
            runs = 0;
        }

        Ball ball = new Ball();

        ball.setMatchId(matchId);
        ball.setSeq(nextSeq);
        ball.setMatchCycle(currentCycle);
        ball.setInnings(innings);
        ball.setOverNumber(overNumber);
        ball.setBallNumber(ballNumber);
        ball.setRuns(runs);
        ball.setWicket(wicket);
        ball.setLegalDelivery(true);

        // Immediate fallback commentary.
        ball.setCommentary(createCommentary(runs, wicket));

        // AI commentary is processed asynchronously.
        ball.setCommentaryStatus(CommentaryStatus.PENDING);
        ball.setCommentaryAttempts(0);
        ball.setCommentaryUpdatedAt(LocalDateTime.now());

        Ball savedBall = ballRepository.save(ball);

        // Determine whether this ball completes the over
        // or ends the innings.
        boolean inningsEndsWithThisBall =
                (wicket && wickets + 1 >= MAX_WICKETS)
                        || (legalBalls + 1 >= MAX_OVERS * 6);

        // Broadcast immediately after commit.
        TransactionSynchronizationManager.registerSynchronization(
                new TransactionSynchronization() {

                    @Override
                    public void afterCommit() {
                        webSocketHandler.broadcastBall(savedBall);
                    }
                }
        );

        // Score prediction after the over or innings finishes.
        if (ballNumber == 6 || inningsEndsWithThisBall) {

            int completedOver = overNumber;

            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {

                        @Override
                        public void afterCommit() {

                            try {
                                predictionService.scoreOver(
                                        matchId,
                                        savedBall.getMatchCycle(),
                                        savedBall.getInnings(),
                                        completedOver
                                );

                            } catch (Exception e) {
                                org.slf4j.LoggerFactory
                                        .getLogger(BallService.class)
                                        .error(
                                                "Prediction scoring failed for match={}, seq={}",
                                                matchId,
                                                savedBall.getSeq(),
                                                e
                                        );
                            }
                        }
                    }
            );
        }

        return savedBall;
    }

    private String createCommentary(int runs, boolean wicket) {

        if (wicket) {
            return "OUT! The batter has been dismissed!";
        }

        if (runs == 6) {
            return "SIX! What a massive hit!";
        }

        if (runs == 4) {
            return "FOUR! Beautiful boundary!";
        }

        if (runs == 0) {
            return "Dot ball! Excellent bowling.";
        }

        return runs + " run(s) taken by the batting side.";
    }
}
