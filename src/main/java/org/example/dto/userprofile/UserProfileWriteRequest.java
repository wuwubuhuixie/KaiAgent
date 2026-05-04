package org.example.dto.userprofile;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * PUT /api/user-profile 请求体（显式更新，全量覆盖可写字段）。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class UserProfileWriteRequest {

    private String displayName;
    private String responseStyle;
    private String languagePreference;
    private List<String> domainHints;
    @JsonProperty("defaultUseKnowledgeBase")
    @JsonAlias("default_use_knowledge_base")
    private Boolean defaultUseKnowledgeBase;
    private String notes;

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

    public List<String> getDomainHints() {
        return domainHints;
    }

    public void setDomainHints(List<String> domainHints) {
        this.domainHints = domainHints;
    }

    public Boolean getDefaultUseKnowledgeBase() {
        return defaultUseKnowledgeBase;
    }

    public void setDefaultUseKnowledgeBase(Boolean defaultUseKnowledgeBase) {
        this.defaultUseKnowledgeBase = defaultUseKnowledgeBase;
    }

    public String getNotes() {
        return notes;
    }

    public void setNotes(String notes) {
        this.notes = notes;
    }
}
