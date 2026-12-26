
package com.krikbuzz.service;

import com.krikbuzz.entity.Match;
import com.krikbuzz.repository.MatchRepository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicBoolean;

@Component
public class CricketSimulator {

    private static final Logger log =
            LoggerFactory.getLogger(CricketSimulator.class);

    private static final String DEMO_MATCH_ID = "demo";

    private final BallService ballService;
    private final MatchRepository matchRepository;

    private final AtomicBoolean simulationRunning =
            new AtomicBoolean(false);

    @org.springframework.beans.factory.annotation.Value("${krikbuzz.simulator.enabled:true}")
    private boolean simulatorEnabled;

    public CricketSimulator(
            BallService ballService,
            MatchRepository matchRepository) {

        this.ballService = ballService;
        this.matchRepository = matchRepository;
    }

    @Scheduled(fixedRate = 3000, initialDelay = 1000)
    public void simulateMatch() {

        // Only the designated primary backend should generate demo balls.
        if (!simulatorEnabled) {
            return;
        }

        // Prevent overlapping simulation calls.
        if (!simulationRunning.compareAndSet(false, true)) {
            return;
        }

        try {
            Match match = matchRepository
                    .findById(DEMO_MATCH_ID)
                    .orElse(null);

            if (match == null) {
                log.warn("Demo match not found. Simulation skipped.");
                return;
            }

            if (!"LIVE".equalsIgnoreCase(match.getStatus())) {
                return;
            }

            ballService.generateBall(DEMO_MATCH_ID);

        } catch (Exception e) {

            log.error("Demo match simulation failed", e);

        } finally {

            simulationRunning.set(false);
        }
    }
}
