package com.krikbuzz.controller;

import com.krikbuzz.entity.Ball;
import com.krikbuzz.repository.BallRepository;
import com.krikbuzz.service.BallService;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/matches")
public class BallController {

    private final BallRepository ballRepository;
    private final BallService ballService;

    public BallController(
            BallRepository ballRepository,
            BallService ballService) {

        this.ballRepository = ballRepository;
        this.ballService = ballService;
    }

    // Get balls after a particular sequence number
    @GetMapping("/{id}/balls")
    public Map<String, Object> getBalls(
            @PathVariable String id,
            @RequestParam(defaultValue = "0") Long since) {

        List<Ball> balls = ballRepository
                .findByMatchIdAndSeqGreaterThanOrderBySeqAsc(id, since);

        return Map.of("balls", balls);
    }

    // Get the latest sequence number
    @GetMapping("/{id}/balls/latest-seq")
    public Map<String, Object> getLatestSequence(
            @PathVariable String id) {

        long latestSeq = ballRepository
                .findFirstByMatchIdOrderBySeqDesc(id)
                .map(Ball::getSeq)
                .orElse(0L);

        return Map.of("latestSeq", latestSeq);
    }

    // Manually simulate one ball (ADMIN only through SecurityConfig)
    @PostMapping("/{id}/simulate")
    public ResponseEntity<Map<String, Object>> simulateBall(
            @PathVariable String id) {

        Ball ball = ballService.generateBall(id);

        return ResponseEntity.ok(
                Map.of(
                        "message", "Ball simulated successfully",
                        "ball", ball
                )
        );
    }
}
