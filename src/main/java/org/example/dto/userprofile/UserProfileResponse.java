package org.example.dto.userprofile;

import java.time.Instant;
import java.util.List;

/**
 * API 返回：用户画像（跨会话）。
 */
public record UserProfileResponse(
        String userId,
        String displayName,
        String responseStyle,
        String languagePreference,
        List<String> domainHints,
        boolean defaultUseKnowledgeBase,
        String notes,
        Instant createdAt,
        Instant updatedAt
) {
}
