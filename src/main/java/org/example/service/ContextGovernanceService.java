package org.example.service;

import org.example.config.KaiAgentProperties;
import org.example.context.AssembledPrompt;
import org.example.domain.userprofile.ContextMetricEntity;
import org.example.domain.userprofile.UserProfileEntity;
import org.example.repository.ContextMetricRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 组装 system 提示：基础说明 + 用户画像 + 对话历史 + 收尾句，并按 jtokkit token 预算裁剪；可选写入指标表。
 */
@Service
public class ContextGovernanceService {

    private static final Logger logger = LoggerFactory.getLogger(ContextGovernanceService.class);

    private final UserProfileService userProfileService;
    private final TokenEstimateService tokenEstimateService;
    private final KaiAgentProperties kaiAgentProperties;
    private final ContextMetricRepository contextMetricRepository;

    @Autowired
    public ContextGovernanceService(
            UserProfileService userProfileService,
            TokenEstimateService tokenEstimateService,
            KaiAgentProperties kaiAgentProperties,
            ContextMetricRepository contextMetricRepository) {
        this.userProfileService = userProfileService;
        this.tokenEstimateService = tokenEstimateService;
        this.kaiAgentProperties = kaiAgentProperties;
        this.contextMetricRepository = contextMetricRepository;
    }

    public AssembledPrompt assembleSystemPrompt(
            String baseInstructions,
            List<Map<String, String>> history,
            String sessionId,
            String route) {

        String userId = kaiAgentProperties.getDefaultUserId();
        UserProfileEntity profile = userProfileService.getOrCreate(userId);
        String profileBlock = userProfileService.formatProfilePromptBlock(profile);
        String closing = "请基于以上对话历史，回答用户的新问题。\n";

        List<Map<String, String>> working = new ArrayList<>(history != null ? history : List.of());
        int droppedPairs = 0;
        int budget = kaiAgentProperties.getContext().getMaxInjectTokens();

        String base = baseInstructions == null ? "" : baseInstructions;
        String historyStr = renderHistory(working);
        String full = concatParts(base, profileBlock, historyStr, closing);
        int baseTokens = tokenEstimateService.countTokens(base);
        int profileTokens = tokenEstimateService.countTokens(profileBlock);
        int historyTokens = tokenEstimateService.countTokens(historyStr);
        int tokenBefore = tokenEstimateService.countTokens(full);

        while (tokenEstimateService.countTokens(full) > budget && working.size() >= 2) {
            working.remove(0);
            working.remove(0);
            droppedPairs++;
            historyStr = renderHistory(working);
            full = concatParts(base, profileBlock, historyStr, closing);
        }

        int[] noteLimits = {800, 400, 200, 80, 0};
        for (int lim : noteLimits) {
            if (tokenEstimateService.countTokens(full) <= budget) {
                break;
            }
            profileBlock = userProfileService.formatProfilePromptBlockWithNotesTruncated(profile, lim);
            full = concatParts(base, profileBlock, historyStr, closing);
        }

        int guard = 0;
        while (tokenEstimateService.countTokens(full) > budget && historyStr.length() > 120 && guard++ < 12) {
            int keep = Math.max(120, historyStr.length() * 2 / 3);
            historyStr = "[历史已压缩]\n" + tail(historyStr, keep);
            full = concatParts(base, profileBlock, historyStr, closing);
        }

        guard = 0;
        while (tokenEstimateService.countTokens(full) > budget && base.length() > 120 && guard++ < 20) {
            int cut = Math.max(120, base.length() - 500);
            base = base.substring(0, cut) + "\n…\n[系统说明已截断]\n";
            full = concatParts(base, profileBlock, historyStr, closing);
        }

        int tokenAfter = tokenEstimateService.countTokens(full);
        persistMetric(sessionId, route, tokenBefore, tokenAfter, droppedPairs);
        logger.info(
                "上下文治理 route={} session={} tokenBefore={} tokenAfter={} droppedPairs={} baseTokens={} profileTokens={} historyTokens={}",
                route,
                sessionId,
                tokenBefore,
                tokenAfter,
                droppedPairs,
                baseTokens,
                profileTokens,
                historyTokens);
        logger.debug("上下文最终 systemPrompt（route={} session={}）:\n{}", route, sessionId, full);

        return new AssembledPrompt(full, tokenBefore, tokenAfter, droppedPairs);
    }

    private void persistMetric(String sessionId, String route, int before, int after, int droppedPairs) {
        if (!kaiAgentProperties.getContext().isMetricEnabled()) {
            return;
        }
        try {
            ContextMetricEntity m = new ContextMetricEntity();
            m.setSessionId(sessionId);
            m.setRoute(route);
            m.setTokenBefore(before);
            m.setTokenAfter(after);
            m.setDroppedPairs(droppedPairs);
            contextMetricRepository.save(m);
        } catch (Exception ex) {
            logger.warn("写入 kai_context_metric 失败: {}", ex.getMessage());
        }
    }

    private static String concatParts(String base, String profileBlock, String historyStr, String closing) {
        return base + profileBlock + historyStr + closing;
    }

    private static String renderHistory(List<Map<String, String>> messageHistory) {
        if (messageHistory == null || messageHistory.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("--- 对话历史 ---\n");
        for (Map<String, String> msg : messageHistory) {
            String role = msg.get("role");
            String content = msg.get("content");
            if ("user".equals(role)) {
                sb.append("用户: ").append(content == null ? "" : content).append('\n');
            } else if ("assistant".equals(role)) {
                sb.append("助手: ").append(content == null ? "" : content).append('\n');
            }
        }
        sb.append("--- 对话历史结束 ---\n\n");
        return sb.toString();
    }

    private static String tail(String s, int maxChars) {
        if (s == null || s.length() <= maxChars) {
            return s;
        }
        return s.substring(s.length() - maxChars);
    }
}
