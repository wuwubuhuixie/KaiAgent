package org.example.agent.tool;

import org.example.config.KaiAgentProperties;
import org.example.service.UserProfileService;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 允许模型将可持久偏好合并写入 MySQL（需在系统提示中引导，且 kaiagent.user-profile.llm-write-enabled=true）。
 */
@Component
public class UserProfileTools {

    public static final String TOOL_MERGE_USER_PROFILE = "mergeUserProfile";

    private final UserProfileService userProfileService;
    private final KaiAgentProperties kaiAgentProperties;

    @Autowired
    public UserProfileTools(UserProfileService userProfileService, KaiAgentProperties kaiAgentProperties) {
        this.userProfileService = userProfileService;
        this.kaiAgentProperties = kaiAgentProperties;
    }

    @Tool(description = "Merge updates into the persisted local user profile in MySQL. "
            + "Pass a JSON object; omitted keys are unchanged. "
            + "Allowed keys: displayName (string), responseStyle (concise|balanced|detailed), "
            + "languagePreference (zh|en|auto), domainHints (JSON array of strings), "
            + "defaultUseKnowledgeBase (boolean), notes (string). "
            + "Preferences must not override factual content from knowledge retrieval.")
    public String mergeUserProfile(
            @ToolParam(description = "JSON object with fields to merge, e.g. {\"responseStyle\":\"concise\",\"notes\":\"...\"}")
            String patchJson) {
        return userProfileService.mergeFromJson(kaiAgentProperties.getDefaultUserId(), patchJson);
    }
}
