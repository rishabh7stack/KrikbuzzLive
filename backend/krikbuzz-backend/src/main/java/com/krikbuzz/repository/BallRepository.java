
package com.krikbuzz.repository;

import com.krikbuzz.entity.Ball;
import com.krikbuzz.entity.Ball.CommentaryStatus;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface BallRepository extends JpaRepository<Ball, Long> {

    List<Ball> findByMatchIdAndSeqGreaterThanOrderBySeqAsc(
            String matchId, Long seq
    );

    List<Ball> findByMatchIdOrderBySeqAsc(String matchId);

    List<Ball> findByMatchIdAndMatchCycleAndInningsOrderBySeqAsc(
            String matchId, Integer matchCycle, Integer innings
    );

    Optional<Ball> findFirstByMatchIdOrderBySeqDesc(
            String matchId
    );

    Optional<Ball> findFirstByMatchIdAndMatchCycleOrderBySeqDesc(
            String matchId,
            Integer matchCycle
    );

    long countByMatchId(String matchId);

    List<Ball> findTop20ByCommentaryStatusOrderBySeqAsc(
            CommentaryStatus status
    );

    long countByMatchIdAndMatchCycleAndInnings(
            String matchId,
            Integer matchCycle,
            Integer innings
    );

    long countByMatchIdAndMatchCycleAndInningsAndLegalDeliveryTrue(
            String matchId,
            Integer matchCycle,
            Integer innings
    );

    long countByMatchIdAndMatchCycleAndInningsAndWicketTrue(
            String matchId,
            Integer matchCycle,
            Integer innings
    );

    List<Ball> findTop20ByMatchIdAndCommentaryStatusOrderBySeqAsc(
            String matchId, CommentaryStatus status
    );

    long countByCommentaryStatus(CommentaryStatus status);

    List<Ball> findByCommentaryStatus(CommentaryStatus status);

    // Lock selected rows while claiming a commentary batch.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT b FROM Ball b WHERE b.id IN :ids")
    List<Ball> findAllByIdForUpdate(@Param("ids") List<Long> ids);
}
