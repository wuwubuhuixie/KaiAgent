package org.example.service;

import com.alibaba.dashscope.aigc.generation.Generation;
import com.alibaba.dashscope.aigc.generation.GenerationParam;
import com.alibaba.dashscope.aigc.generation.GenerationResult;
import com.alibaba.dashscope.common.Message;
import com.alibaba.dashscope.common.Role;
import com.alibaba.dashscope.utils.Constants;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import jakarta.annotation.PostConstruct;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 查询改写与子问题分解：产出多条短检索查询，提升多文档、多角度召回。
 */
@Service
public class QueryRewriteService {

    private static final Logger logger = LoggerFactory.getLogger(QueryRewriteService.class);

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Value("${dashscope.api.key}")
    private String apiKey;

    @Value("${rag.retrieval.rewrite-enabled:true}")
    private boolean rewriteEnabled;

    @Value("${rag.retrieval.rewrite-model:qwen-turbo}")
    private String rewriteModel;

    @Value("${rag.retrieval.max-sub-queries:5}")
    private int maxSubQueries;

    private Generation generation;

    @PostConstruct
    void init() {
        Constants.apiKey = apiKey;
        generation = new Generation();
    }

    /**
     * 返回用于检索的查询列表，首条始终尽量保留原问题。
     */
    public List<String> expandForRetrieval(String userQuestion) {
        List<String> merged = new ArrayList<>();
        merged.add(userQuestion.trim());
        String strategy = "heuristic-only";

        if (rewriteEnabled) {
            try {
                List<String> fromLlm = rewriteWithLlm(userQuestion);
                merged.addAll(fromLlm);
                strategy = "llm-rewrite";
            } catch (Exception e) {
                logger.warn("LLM 查询改写失败，使用启发式补充: {}", e.getMessage());
                merged.addAll(heuristicVariants(userQuestion));
                strategy = "llm-failed-heuristic-fallback";
            }
        } else {
            merged.addAll(heuristicVariants(userQuestion));
        }

        List<String> finalQueries = dedupeCap(merged, maxSubQueries);
        logger.info("查询改写完成 strategy={}, original='{}', finalQueries={}", strategy, userQuestion, finalQueries);
        return finalQueries;
    }

    private List<String> rewriteWithLlm(String question) throws Exception {
        String sys = """
                你是检索查询规划助手。用户问题可能复杂或口语化，请分解为若干条简短的中文检索查询（每条不超过40字），
                从不同角度覆盖用户意图（定义、原因、步骤、风险、对比、同义词替换等）。
                只输出一行合法 JSON，格式：{"queries":["...","..."]}，queries 数组长度 2-4，不要 markdown。""";
        GenerationParam param = GenerationParam.builder()
                .apiKey(apiKey)
                .model(rewriteModel)
                .resultFormat("message")
                .incrementalOutput(false)
                .messages(List.of(
                        Message.builder().role(Role.SYSTEM.getValue()).content(sys).build(),
                        Message.builder().role(Role.USER.getValue()).content(question).build()
                ))
                .build();

        GenerationResult result = generation.call(param);
        if (result.getOutput() == null || result.getOutput().getChoices() == null
                || result.getOutput().getChoices().isEmpty()) {
            return List.of();
        }
        String content = result.getOutput().getChoices().get(0).getMessage().getContent();
        if (content == null) {
            return List.of();
        }
        String json = content.trim();
        int start = json.indexOf('{');
        int end = json.lastIndexOf('}');
        if (start >= 0 && end > start) {
            json = json.substring(start, end + 1);
        }
        JsonNode root = objectMapper.readTree(json);
        JsonNode arr = root.get("queries");
        if (arr == null || !arr.isArray()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (JsonNode n : arr) {
            if (n.isTextual()) {
                String s = n.asText().trim();
                if (!s.isEmpty()) {
                    out.add(s);
                }
            }
        }
        return out;
    }

    private List<String> heuristicVariants(String q) {
        List<String> v = new ArrayList<>();
        String c = q.replaceAll("\\s+", "");
        if (c.contains("问穿") || c.contains("问倒") || c.contains("怼穿")) {
            v.add("简历面试 深挖 追问 薄弱点 风险点");
            v.add("面试官可能质疑的经历与数据");
        }
        if (c.contains("简历")) {
            v.add("工作经历 项目细节 与简历不一致");
        }
        if (c.contains("复盘")) {
            v.add("面试复盘 改进点 回答不足");
        }
        if (c.length() > 20) {
            v.add(c.substring(0, Math.min(24, c.length())));
        }
        return v;
    }

    private static List<String> dedupeCap(List<String> raw, int cap) {
        Set<String> seen = new LinkedHashSet<>();
        List<String> out = new ArrayList<>();
        for (String s : raw) {
            if (s == null) {
                continue;
            }
            String t = s.trim();
            if (t.isEmpty()) {
                continue;
            }
            String key = t.toLowerCase(Locale.ROOT);
            if (seen.contains(key)) {
                continue;
            }
            if (out.size() >= cap) {
                break;
            }
            seen.add(key);
            out.add(t);
        }
        return out;
    }
}
