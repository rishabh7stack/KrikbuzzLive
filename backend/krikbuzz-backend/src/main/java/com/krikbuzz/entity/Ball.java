
package com.krikbuzz.entity;

import jakarta.persistence.*;

import java.time.LocalDateTime;

@Entity
@Table(
        name = "balls",
        uniqueConstraints = {
                @UniqueConstraint(columnNames = {"match_id", "seq"})
        },
        indexes = {
                @Index(
                        name = "idx_ball_commentary_queue",
                        columnList = "commentary_status, created_at"
                )
        }
)
public class Ball {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "match_id", nullable = false)
    private String matchId;

    @Column(nullable = false)
    private Long seq;

    @Column(nullable = false)
    private Integer innings;

    @Column(nullable = false)
    private Integer matchCycle = 1;

    @Column(nullable = false)
    private Integer overNumber;

    @Column(nullable = false)
    private Integer ballNumber;

    @Column(nullable = false)
    private Integer runs;

    @Column(nullable = false)
    private boolean wicket;

    @Column(nullable = false)
    private boolean legalDelivery;

    private String commentary;

    @Enumerated(EnumType.STRING)
    @Column(name = "commentary_status", nullable = false)
    private CommentaryStatus commentaryStatus = CommentaryStatus.PENDING;

    @Column(name = "commentary_attempts", nullable = false)
    private Integer commentaryAttempts = 0;

    @Column(name = "commentary_updated_at")
    private LocalDateTime commentaryUpdatedAt;

    @Column(name = "created_at")
    private LocalDateTime createdAt = LocalDateTime.now();

    public enum CommentaryStatus {
        PENDING,
        PROCESSING,
        COMPLETED,
        FAILED
    }

    public Ball() {
    }

    public Long getId() {
        return id;
    }

    public String getMatchId() {
        return matchId;
    }

    public void setMatchId(String matchId) {
        this.matchId = matchId;
    }

    public Long getSeq() {
        return seq;
    }

    public void setSeq(Long seq) {
        this.seq = seq;
    }

    public Integer getInnings() {
        return innings;
    }

    public void setInnings(Integer innings) {
        this.innings = innings;
    }

    public Integer getMatchCycle() {
        return matchCycle;
    }

    public void setMatchCycle(Integer matchCycle) {
        this.matchCycle = matchCycle;
    }

    public Integer getOverNumber() {
        return overNumber;
    }

    public void setOverNumber(Integer overNumber) {
        this.overNumber = overNumber;
    }

    public Integer getBallNumber() {
        return ballNumber;
    }

    public void setBallNumber(Integer ballNumber) {
        this.ballNumber = ballNumber;
    }

    public Integer getRuns() {
        return runs;
    }

    public void setRuns(Integer runs) {
        this.runs = runs;
    }

    public boolean isWicket() {
        return wicket;
    }

    public void setWicket(boolean wicket) {
        this.wicket = wicket;
    }

    public boolean isLegalDelivery() {
        return legalDelivery;
    }

    public void setLegalDelivery(boolean legalDelivery) {
        this.legalDelivery = legalDelivery;
    }

    public String getCommentary() {
        return commentary;
    }

    public void setCommentary(String commentary) {
        this.commentary = commentary;
    }

    public CommentaryStatus getCommentaryStatus() {
        return commentaryStatus;
    }

    public void setCommentaryStatus(CommentaryStatus commentaryStatus) {
        this.commentaryStatus = commentaryStatus;
    }

    public Integer getCommentaryAttempts() {
        return commentaryAttempts;
    }

    public void setCommentaryAttempts(Integer commentaryAttempts) {
        this.commentaryAttempts = commentaryAttempts;
    }

    public LocalDateTime getCommentaryUpdatedAt() {
        return commentaryUpdatedAt;
    }

    public void setCommentaryUpdatedAt(LocalDateTime commentaryUpdatedAt) {
        this.commentaryUpdatedAt = commentaryUpdatedAt;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }
}
