
package com.krikbuzz.service;

import com.krikbuzz.entity.Ball;
import com.krikbuzz.repository.BallRepository;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class ScoreService {

    private final BallRepository ballRepository;

    public ScoreService(BallRepository ballRepository) {
        this.ballRepository = ballRepository;
    }

    public Map<String, Object> getScore(String matchId, Integer innings) {

        int currentCycle = ballRepository
                .findFirstByMatchIdOrderBySeqDesc(matchId)
                .map(Ball::getMatchCycle)
                .orElse(1);

        List<Ball> balls = ballRepository
                .findByMatchIdAndMatchCycleAndInningsOrderBySeqAsc(
                        matchId, currentCycle, innings
                );

        int runs = 0;
        int wickets = 0;
        int legalBalls = 0;

        for (Ball ball : balls) {

            runs += ball.getRuns();

            if (ball.isWicket() && wickets < 10) {
                wickets++;
            }

            if (ball.isLegalDelivery()) {
                legalBalls++;
            }
        }

        int overs = legalBalls / 6;
        int ballsInOver = legalBalls % 6;

        double runRate = legalBalls == 0
                ? 0.0
                : (runs * 6.0) / legalBalls;

        Map<String, Object> score = new HashMap<>();

        score.put("runs", runs);
        score.put("wickets", wickets);
        score.put("overs", overs + "." + ballsInOver);
        score.put("runRate", Math.round(runRate * 100.0) / 100.0);
        score.put("legalBalls", legalBalls);
        score.put("matchCycle", currentCycle);

        return score;
    }
}
