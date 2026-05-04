package org.example.domain.userprofile;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "kai_user_profile")
public class UserProfileEntity {

    @Id
    @Column(name = "user_id", length = 64, nullable = false)
    private String userId;

    @Column(name = "display_name", length = 128)
    private String displayName;

    @Column(name = "response_style", length = 32, nullable = false)
    private String responseStyle = "balanced";

    @Column(name = "language_preference", length = 16, nullable = false)
    private String languagePreference = "auto";

    @Column(name = "domain_hints_json", length = 2000, nullable = false)
    private String domainHintsJson = "[]";

    @Column(name = "default_use_kb", nullable = false)
    private boolean defaultUseKnowledgeBase = true;

    @Column(name = "notes", columnDefinition = "TEXT")
    private String notes;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (createdAt == null) {
            createdAt = now;
        }
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    public String getUserId() {
        return userId;
    }

    public void setUserId(String userId) {
        this.userId = userId;
    }

    public String getDisplayName() {
        return displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    public String getResponseStyle() {
        return responseStyle;
    }

    public void setResponseStyle(String responseStyle) {
        this.responseStyle = responseStyle;
    }

    public String getLanguagePreference() {
        return languagePreference;
    }

    public void setLanguagePreference(String languagePreference) {
        this.languagePreference = languagePreference;
    }

    public String getDomainHintsJson() {
        return domainHintsJson;
    }

    public void setDomainHintsJson(String domainHintsJson) {
        this.domainHintsJson = domainHintsJson;
    }

    public boolean isDefaultUseKnowledgeBase() {
        return defaultUseKnowledgeBase;
    }

    public void setDefaultUseKnowledgeBase(boolean defaultUseKnowledgeBase) {
        this.defaultUseKnowledgeBase = defaultUseKnowledgeBase;
    }

    public String getNotes() {
        return notes;
    }

    public void setNotes(String notes) {
        this.notes = notes;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
