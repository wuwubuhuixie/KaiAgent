package org.example.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.example.config.KaiAgentProperties;
import org.example.domain.userprofile.UserProfileEntity;
import org.example.dto.userprofile.UserProfileResponse;
import org.example.dto.userprofile.UserProfileWriteRequest;
import org.example.repository.UserProfileRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * 跨会话用户画像：MySQL 持久化、提示词片段格式化、模型/接口合并写入。
 */
@Service
public class UserProfileService {

    private static final Logger logger = LoggerFactory.getLogger(UserProfileService.class);

    private static final List<String> ALLOWED_STYLE = List.of("concise", "balanced", "detailed");
    private static final List<String> ALLOWED_LANG = List.of("zh", "en", "auto");

    private final UserProfileRepository repository;
    private final KaiAgentProperties kaiAgentProperties;
    private final ObjectMapper objectMapper;

    @Autowired
    public UserProfileService(
            UserProfileRepository repository,
            KaiAgentProperties kaiAgentProperties,
            ObjectMapper objectMapper) {
        this.repository = repository;
        this.kaiAgentProperties = kaiAgentProperties;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public UserProfileEntity getOrCreate(String userId) {
        return repository.findById(userId).orElseGet(() -> {
            UserProfileEntity e = new UserProfileEntity();
            e.setUserId(userId);
            return repository.save(e);
        });
    }

    public UserProfileResponse toResponse(UserProfileEntity e) {
        List<String> hints = parseDomainHints(e.getDomainHintsJson());
        return new UserProfileResponse(
                e.getUserId(),
                e.getDisplayName(),
                e.getResponseStyle(),
                e.getLanguagePreference(),
                hints,
                e.isDefaultUseKnowledgeBase(),
                e.getNotes(),
                e.getCreatedAt(),
                e.getUpdatedAt());
    }

    @Transactional(readOnly = true)
    public UserProfileResponse getDefaultProfile() {
        return toResponse(getOrCreate(kaiAgentProperties.getDefaultUserId()));
    }

    /**
     * 供系统提示词注入；与事实检索解耦，明确为「偏好」。
     */
    public String formatProfilePromptBlock(UserProfileEntity profile) {
        StringBuilder sb = new StringBuilder();
        sb.append("--- 用户长期偏好（MySQL 持久化，勿与知识库事实混淆）---\n");
        if (profile.getDisplayName() != null && !profile.getDisplayName().isBlank()) {
            sb.append("称呼/展示名: ").append(profile.getDisplayName().trim()).append('\n');
        }
        sb.append("回复风格: ").append(profile.getResponseStyle()).append("（concise=简洁 balanced=均衡 detailed=详尽）\n");
        sb.append("语言偏好: ").append(profile.getLanguagePreference()).append('\n');
        sb.append("是否倾向先查知识库: ").append(profile.isDefaultUseKnowledgeBase() ? "是" : "否").append('\n');
        List<String> hints = parseDomainHints(profile.getDomainHintsJson());
        if (!hints.isEmpty()) {
            sb.append("领域/背景提示: ").append(String.join("、", hints)).append('\n');
        }
        if (profile.getNotes() != null && !profile.getNotes().isBlank()) {
            sb.append("补充说明:\n").append(profile.getNotes().trim()).append('\n');
        }
        sb.append("--- 用户长期偏好结束 ---\n\n");
        return sb.toString();
    }

    /**
     * 为注入做「仅截断 notes」的副本，不修改数据库。
     */
    public String formatProfilePromptBlockWithNotesTruncated(UserProfileEntity profile, int maxNotesChars) {
        if (maxNotesChars <= 0 || profile.getNotes() == null || profile.getNotes().length() <= maxNotesChars) {
            return formatProfilePromptBlock(profile);
        }
        UserProfileEntity copy = shallowCopyForPrompt(profile);
        copy.setNotes(profile.getNotes().substring(0, maxNotesChars) + "…");
        return formatProfilePromptBlock(copy);
    }

    private static UserProfileEntity shallowCopyForPrompt(UserProfileEntity src) {
        UserProfileEntity c = new UserProfileEntity();
        c.setUserId(src.getUserId());
        c.setDisplayName(src.getDisplayName());
        c.setResponseStyle(src.getResponseStyle());
        c.setLanguagePreference(src.getLanguagePreference());
        c.setDomainHintsJson(src.getDomainHintsJson());
        c.setDefaultUseKnowledgeBase(src.isDefaultUseKnowledgeBase());
        c.setNotes(src.getNotes());
        return c;
    }

    @Transactional
    public UserProfileResponse replaceFromRequest(UserProfileWriteRequest req) {
        if (req == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        UserProfileEntity e = getOrCreate(kaiAgentProperties.getDefaultUserId());
        if (req.getDisplayName() != null) {
            e.setDisplayName(trimTo(req.getDisplayName(), 128));
        }
        if (req.getResponseStyle() != null && !req.getResponseStyle().isBlank()) {
            e.setResponseStyle(validateStyle(req.getResponseStyle()));
        }
        if (req.getLanguagePreference() != null && !req.getLanguagePreference().isBlank()) {
            e.setLanguagePreference(validateLang(req.getLanguagePreference()));
        }
        if (req.getDomainHints() != null) {
            try {
                e.setDomainHintsJson(objectMapper.writeValueAsString(req.getDomainHints()));
            } catch (Exception ex) {
                throw new IllegalArgumentException("domainHints 序列化失败", ex);
            }
        }
        if (req.getDefaultUseKnowledgeBase() != null) {
            e.setDefaultUseKnowledgeBase(req.getDefaultUseKnowledgeBase());
        }
        if (req.getNotes() != null) {
            e.setNotes(trimTo(req.getNotes(), kaiAgentProperties.getUserProfile().getNotesMaxChars()));
        }
        return toResponse(repository.save(e));
    }

    /**
     * 模型通过工具传入 JSON；仅更新出现的字段（PATCH 语义）。
     */
    @Transactional
    public String mergeFromJson(String userId, String patchJson) {
        if (patchJson == null || patchJson.isBlank()) {
            return "{\"ok\":false,\"message\":\"patchJson 为空\"}";
        }
        JsonNode root;
        try {
            root = objectMapper.readTree(patchJson.trim());
        } catch (Exception ex) {
            return "{\"ok\":false,\"message\":\"JSON 解析失败: " + escapeJson(ex.getMessage()) + "\"}";
        }
        if (!root.isObject()) {
            return "{\"ok\":false,\"message\":\"根节点必须是 JSON 对象\"}";
        }
        UserProfileEntity e = getOrCreate(userId);
        boolean touched = false;
        if (root.hasNonNull("displayName")) {
            e.setDisplayName(trimTo(root.get("displayName").asText(), 128));
            touched = true;
        }
        if (root.hasNonNull("responseStyle")) {
            e.setResponseStyle(validateStyle(root.get("responseStyle").asText()));
            touched = true;
        }
        if (root.hasNonNull("languagePreference")) {
            e.setLanguagePreference(validateLang(root.get("languagePreference").asText()));
            touched = true;
        }
        if (root.has("domainHints") && !root.get("domainHints").isNull()) {
            e.setDomainHintsJson(serializeDomainHintsNode(root.get("domainHints")));
            touched = true;
        }
        if (root.has("defaultUseKnowledgeBase") && !root.get("defaultUseKnowledgeBase").isNull()) {
            e.setDefaultUseKnowledgeBase(root.get("defaultUseKnowledgeBase").asBoolean());
            touched = true;
        }
        if (root.hasNonNull("notes")) {
            e.setNotes(trimTo(root.get("notes").asText(), kaiAgentProperties.getUserProfile().getNotesMaxChars()));
            touched = true;
        }
        if (!touched) {
            return "{\"ok\":false,\"message\":\"未提供任何可识别字段\"}";
        }
        repository.save(e);
        logger.info("用户画像已合并更新 userId={}", userId);
        return "{\"ok\":true,\"message\":\"用户画像已更新\"}";
    }

    private String validateStyle(String raw) {
        String s = raw.trim().toLowerCase(Locale.ROOT);
        if (ALLOWED_STYLE.contains(s)) {
            return s;
        }
        return "balanced";
    }

    private String validateLang(String raw) {
        String s = raw.trim().toLowerCase(Locale.ROOT);
        if (ALLOWED_LANG.contains(s)) {
            return s;
        }
        return "auto";
    }

    private String serializeDomainHintsNode(JsonNode node) {
        try {
            if (node.isArray()) {
                List<String> list = new ArrayList<>();
                for (JsonNode n : node) {
                    if (n.isTextual()) {
                        list.add(trimTo(n.asText(), 128));
                    }
                }
                return objectMapper.writeValueAsString(list);
            }
            if (node.isTextual()) {
                List<String> parsed = objectMapper.readValue(node.asText(), new TypeReference<>() {});
                return objectMapper.writeValueAsString(parsed);
            }
        } catch (Exception ex) {
            throw new IllegalArgumentException("domainHints 格式应为 JSON 数组或数组 JSON 字符串", ex);
        }
        throw new IllegalArgumentException("domainHints 格式无效");
    }

    private List<String> parseDomainHints(String json) {
        if (json == null || json.isBlank()) {
            return Collections.emptyList();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    private static String trimTo(String s, int max) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.length() <= max ? t : t.substring(0, max);
    }

    private static String escapeJson(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\') {
                b.append('\\');
                b.append('\\');
            } else if (c == '"') {
                b.append('\\');
                b.append('"');
            } else if (c == '\n') {
                b.append(' ');
            } else {
                b.append(c);
            }
        }
        return b.toString();
    }
}
