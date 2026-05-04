package org.example.domain.userprofile;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "kai_context_metric")
public class ContextMetricEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "session_id", length = 128)
    private String sessionId;

    @Column(name = "route", length = 32, nullable = false)
    private String route;

    @Column(name = "token_before", nullable = false)
    private int tokenBefore;

    @Column(name = "token_after", nullable = false)
    private int tokenAfter;

    @Column(name = "dropped_pairs", nullable = false)
    private int droppedPairs;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }

    public Long getId() {
        return id;
    }

    public String getSessionId() {
        return sessionId;
    }

    public void setSessionId(String sessionId) {
        this.sessionId = sessionId;
    }

    public String getRoute() {
        return route;
    }

    public void setRoute(String route) {
        this.route = route;
    }

    public int getTokenBefore() {
        return tokenBefore;
    }

    public void setTokenBefore(int tokenBefore) {
        this.tokenBefore = tokenBefore;
    }

    public int getTokenAfter() {
        return tokenAfter;
    }

    public void setTokenAfter(int tokenAfter) {
        this.tokenAfter = tokenAfter;
    }

    public int getDroppedPairs() {
        return droppedPairs;
    }

    public void setDroppedPairs(int droppedPairs) {
        this.droppedPairs = droppedPairs;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
}
