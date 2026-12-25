
package com.krikbuzz.controller;

import com.krikbuzz.entity.AppUser;
import com.krikbuzz.entity.Prediction;
import com.krikbuzz.repository.PredictionRepository;
import com.krikbuzz.repository.UserRepository;

import org.springframework.web.bind.annotation.*;

import java.util.*;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/matches/{matchId}/leaderboard")
public class LeaderboardController {

    private final PredictionRepository predictionRepository;
    private final UserRepository userRepository;

    public LeaderboardController(
            PredictionRepository predictionRepository,
            UserRepository userRepository) {

        this.predictionRepository = predictionRepository;
        this.userRepository = userRepository;
    }

    private record PlayerStats(
            Long userId,
            String name,
            int points,
            int totalPredictions,
            int scoredPredictions,
            int correctPredictions
    ) {
        double accuracy() {
            if (scoredPredictions == 0) return 0.0;

            return Math.round(
                    (correctPredictions * 10000.0) / scoredPredictions
            ) / 100.0;
        }
    }

    @GetMapping
    public List<Map<String, Object>> getLeaderboard(
            @PathVariable String matchId) {

        List<Prediction> predictions =
                predictionRepository.findByMatchId(matchId);

        // Group predictions by user.
        Map<Long, List<Prediction>> grouped =
                predictions.stream().collect(
                        Collectors.groupingBy(Prediction::getUserId)
                );

        // Fetch all users in one database query.
        List<Long> userIds = new ArrayList<>(grouped.keySet());

        Map<Long, AppUser> users =
                userRepository.findAllById(userIds)
                        .stream()
                        .collect(Collectors.toMap(
                                AppUser::getId,
                                user -> user
                        ));

        List<PlayerStats> players = new ArrayList<>();

        for (Map.Entry<Long, List<Prediction>> entry
                : grouped.entrySet()) {

            Long userId = entry.getKey();
            List<Prediction> userPredictions = entry.getValue();

            int totalPredictions = userPredictions.size();

            List<Prediction> scored = userPredictions.stream()
                    .filter(Prediction::isScored)
                    .toList();

            int scoredPredictions = scored.size();

            int points = scored.stream()
                    .mapToInt(p -> p.getPoints() == null
                            ? 0 : p.getPoints())
                    .sum();

            int correctPredictions = (int) scored.stream()
                    .filter(p -> Integer.valueOf(10).equals(p.getPoints()))
                    .count();

            AppUser user = users.get(userId);

            String name = user != null
                    ? user.getName()
                    : "Unknown User";

            players.add(new PlayerStats(
                    userId,
                    name,
                    points,
                    totalPredictions,
                    scoredPredictions,
                    correctPredictions
            ));
        }

        // Ranking: points, correct predictions, accuracy.
        players.sort(
                Comparator.comparingInt(PlayerStats::points)
                        .reversed()
                        .thenComparing(
                                Comparator.comparingInt(
                                        PlayerStats::correctPredictions
                                ).reversed()
                        )
                        .thenComparing(
                                Comparator.comparingDouble(
                                        PlayerStats::accuracy
                                ).reversed()
                        )
                        .thenComparing(PlayerStats::name)
        );

        List<Map<String, Object>> leaderboard = new ArrayList<>();

        int rank = 1;

        for (PlayerStats player : players) {

            Map<String, Object> row = new LinkedHashMap<>();

            row.put("rank", rank++);
            row.put("userId", player.userId());
            row.put("name", player.name());
            row.put("points", player.points());
            row.put("totalPredictions", player.totalPredictions());
            row.put("scoredPredictions", player.scoredPredictions());
            row.put("correctPredictions", player.correctPredictions());
            row.put("accuracy", player.accuracy());

            leaderboard.add(row);
        }

        return leaderboard;
    }
}
