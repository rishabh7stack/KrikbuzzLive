
package com.krikbuzz.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(
        name = "predictions",
        uniqueConstraints = {
                @UniqueConstraint(
                        name = "uk_prediction_user_over",
                        columnNames = {
                                "user_id",
                                "match_id",
                                "match_cycle",
                                "innings",
                                "over_number"
                        }
                )
        }
)
public class Prediction {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "match_id", nullable = false)
    private String matchId;

    @Column(name = "match_cycle", nullable = false)
    private Integer matchCycle = 1;

    @Column(nullable = false)
    private Integer innings;

    @Column(name = "over_number", nullable = false)
    private Integer overNumber;

    @Column(nullable = false)
    private String bucket;

    @Column(nullable = false)
    private Integer points = 0;

    @Column(nullable = false)
    private boolean scored = false;

    @Column(nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    public Prediction() {
    }

    public Long getId() {
        return id;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public String getMatchId() {
        return matchId;
    }

    public void setMatchId(String matchId) {
        this.matchId = matchId;
    }

    public Integer getMatchCycle() {
        return matchCycle;
    }

    public void setMatchCycle(Integer matchCycle) {
        this.matchCycle = matchCycle;
    }

    public Integer getInnings() {
        return innings;
    }

    public void setInnings(Integer innings) {
        this.innings = innings;
    }

    public Integer getOverNumber() {
        return overNumber;
    }

    public void setOverNumber(Integer overNumber) {
        this.overNumber = overNumber;
    }

    public String getBucket() {
        return bucket;
    }

    public void setBucket(String bucket) {
        this.bucket = bucket;
    }

    public Integer getPoints() {
        return points;
    }

    public void setPoints(Integer points) {
        this.points = points;
    }

    public boolean isScored() {
        return scored;
    }

    public void setScored(boolean scored) {
        this.scored = scored;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }
}
