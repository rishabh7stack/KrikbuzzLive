
package com.krikbuzz.service;

import com.krikbuzz.entity.Ball;
import com.krikbuzz.entity.Prediction;
import com.krikbuzz.repository.BallRepository;
import com.krikbuzz.repository.PredictionRepository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;

import java.util.List;

@Service
public class PredictionService {

    private static final Logger log =
            LoggerFactory.getLogger(PredictionService.class);

    private static final int MAX_OVERS = 20;
    private static final int MAX_WICKETS = 10;

    private static final List<String> BUCKETS =
            List.of("0-5", "6-10", "11+");

    private final PredictionRepository predictionRepository;
    private final BallRepository ballRepository;

    public PredictionService(
            PredictionRepository predictionRepository,
            BallRepository ballRepository) {

        this.predictionRepository = predictionRepository;
        this.ballRepository = ballRepository;
    }

    private int getCurrentCycle(String matchId) {

        return ballRepository
                .findFirstByMatchIdOrderBySeqDesc(matchId)
                .map(Ball::getMatchCycle)
                .orElse(1);
    }

    private int countLegalBalls(List<Ball> balls) {

        return (int) balls.stream()
                .filter(Ball::isLegalDelivery)
                .count();
    }

    private int countWickets(List<Ball> balls) {

        return (int) balls.stream()
                .filter(Ball::isWicket)
                .count();
    }

    @Transactional
    public Prediction createPrediction(
            Long userId,
            String matchId,
            Integer innings,
            Integer over,
            String bucket) {

        if (userId == null || matchId == null || matchId.isBlank()) {
            throw new IllegalArgumentException(
                    "Invalid user or match"
            );
        }

        if (innings == null || innings < 1 || innings > 2) {
            throw new IllegalArgumentException("Invalid innings");
        }

        if (over == null || over < 0 || over >= MAX_OVERS) {
            throw new IllegalArgumentException("Invalid over");
        }

        if (bucket == null || !BUCKETS.contains(bucket)) {
            throw new IllegalArgumentException(
                    "Invalid prediction bucket"
            );
        }

        int currentCycle = getCurrentCycle(matchId);

        List<Ball> firstInningsBalls =
                ballRepository
                        .findByMatchIdAndMatchCycleAndInningsOrderBySeqAsc(
                                matchId, currentCycle, 1
                        );

        List<Ball> secondInningsBalls =
                ballRepository
                        .findByMatchIdAndMatchCycleAndInningsOrderBySeqAsc(
                                matchId, currentCycle, 2
                        );

        int currentInnings;

        if (!secondInningsBalls.isEmpty()) {

            currentInnings = 2;

        } else {

            int firstLegalBalls =
                    countLegalBalls(firstInningsBalls);

            int firstWickets =
                    countWickets(firstInningsBalls);

            boolean firstInningsComplete =
                    firstLegalBalls >= MAX_OVERS * 6
                            || firstWickets >= MAX_WICKETS;

            currentInnings = firstInningsComplete ? 2 : 1;
        }

        if (innings != currentInnings) {
            throw new IllegalArgumentException(
                    "Prediction allowed only for the current innings: "
                            + currentInnings
            );
        }

        List<Ball> currentInningsBalls =
                currentInnings == 1
                        ? firstInningsBalls
                        : secondInningsBalls;

        int legalBalls = countLegalBalls(currentInningsBalls);
        int wickets = countWickets(currentInningsBalls);

        if (legalBalls >= MAX_OVERS * 6
                || wickets >= MAX_WICKETS) {

            throw new IllegalArgumentException(
                    "Current innings is already complete"
            );
        }

        // Only the next unstarted over can be predicted.
        int nextEligibleOver = (legalBalls + 5) / 6;

        if (over != nextEligibleOver) {
            throw new IllegalArgumentException(
                    "Only the next eligible over can be predicted: "
                            + nextEligibleOver
            );
        }

        boolean alreadyPredicted =
                predictionRepository
                        .existsByUserIdAndMatchIdAndMatchCycleAndInningsAndOverNumber(
                                userId,
                                matchId,
                                currentCycle,
                                innings,
                                over
                        );

        if (alreadyPredicted) {
            throw new IllegalArgumentException(
                    "You have already predicted for this over"
            );
        }

        Prediction prediction = new Prediction();

        prediction.setUserId(userId);
        prediction.setMatchId(matchId);
        prediction.setMatchCycle(currentCycle);
        prediction.setInnings(innings);
        prediction.setOverNumber(over);
        prediction.setBucket(bucket);
        prediction.setPoints(0);
        prediction.setScored(false);

        return predictionRepository.saveAndFlush(prediction);
    }

    private String getBucket(int runs) {

        if (runs <= 5) {
            return "0-5";
        }

        if (runs <= 10) {
            return "6-10";
        }

        return "11+";
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void scoreOver(
            String matchId,
            Integer matchCycle,
            Integer innings,
            Integer over) {

        List<Ball> inningsBalls =
                ballRepository
                        .findByMatchIdAndMatchCycleAndInningsOrderBySeqAsc(
                                matchId, matchCycle, innings
                        );

        List<Ball> overBalls = inningsBalls.stream()
                .filter(ball -> ball.getOverNumber().equals(over))
                .toList();

        long legalDeliveries = overBalls.stream()
                .filter(Ball::isLegalDelivery)
                .count();

        int inningsLegalBalls = countLegalBalls(inningsBalls);
        int inningsWickets = countWickets(inningsBalls);

        boolean inningsComplete =
                inningsLegalBalls >= MAX_OVERS * 6
                        || inningsWickets >= MAX_WICKETS;

        // Score a normal completed over or the final
        // incomplete over when the innings ends.
        if (legalDeliveries < 6 && !inningsComplete) {
            return;
        }

        int totalRuns = overBalls.stream()
                .mapToInt(Ball::getRuns)
                .sum();

        String actualBucket = getBucket(totalRuns);

        List<Prediction> predictions =
                predictionRepository
                        .findByMatchIdAndMatchCycleAndInnings(
                                matchId, matchCycle, innings
                        );

        int updatedCount = 0;

        for (Prediction prediction : predictions) {

            if (!prediction.getOverNumber().equals(over)
                    || prediction.isScored()) {
                continue;
            }

            prediction.setPoints(
                    calculatePoints(
                            prediction.getBucket(),
                            actualBucket
                    )
            );

            prediction.setScored(true);
            updatedCount++;
        }

        if (updatedCount > 0) {

            predictionRepository.saveAllAndFlush(predictions);

            log.info(
                    "Scored {} predictions for match={}, cycle={}, innings={}, over={}",
                    updatedCount,
                    matchId,
                    matchCycle,
                    innings,
                    over
            );
        }
    }

    private int calculatePoints(
            String predicted,
            String actual) {

        if (predicted.equals(actual)) {
            return 10;
        }

        int difference = Math.abs(
                BUCKETS.indexOf(predicted)
                        - BUCKETS.indexOf(actual)
        );

        return difference == 1 ? 3 : 0;
    }
}
