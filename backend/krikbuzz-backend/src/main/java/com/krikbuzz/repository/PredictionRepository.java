
package com.krikbuzz.repository;

import com.krikbuzz.entity.Prediction;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface PredictionRepository
        extends JpaRepository<Prediction, Long> {

    List<Prediction> findByMatchId(String matchId);

    List<Prediction> findByMatchIdAndMatchCycleAndInnings(
            String matchId,
            Integer matchCycle,
            Integer innings
    );

    boolean existsByUserIdAndMatchIdAndMatchCycleAndInningsAndOverNumber(
            Long userId,
            String matchId,
            Integer matchCycle,
            Integer innings,
            Integer overNumber
    );

    Optional<Prediction> findByUserIdAndMatchIdAndMatchCycleAndInningsAndOverNumber(
            Long userId,
            String matchId,
            Integer matchCycle,
            Integer innings,
            Integer overNumber
    );
}
