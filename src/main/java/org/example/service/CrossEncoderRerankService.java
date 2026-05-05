package org.example.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * 使用 DashScope Text Rerank（交叉编码器）对候选文档做精排。
 * 失败时抛异常，由调用方回退到 RRF 排序。
 */
@Service
public class CrossEncoderRerankService {

    private static final Logger logger = LoggerFactory.getLogger(CrossEncoderRerankService.class);

    private static final MediaType JSON = MediaType.parse("application/json");

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Value("${dashscope.api.key:}")
    private String apiKey;

    @Value("${rag.retrieval.rerank-model:gte-rerank-v2}")
    private String rerankModel;

    @Value("${rag.retrieval.rerank-timeout-seconds:15}")
    private int timeoutSeconds;

    private OkHttpClient httpClient;

    @jakarta.annotation.PostConstruct
    void init() {
        this.httpClient = new OkHttpClient.Builder()
                .connectTimeout(Duration.ofSeconds(timeoutSeconds))
                .readTimeout(Duration.ofSeconds(timeoutSeconds))
                .build();
    }

    public List<ScoredIndex> rerank(String query, List<String> documents, int topN) throws Exception {
        if (query == null || query.isBlank() || documents == null || documents.isEmpty()) {
            return List.of();
        }
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException("dashscope.api.key 为空，无法执行交叉编码器重排");
        }
        int effectiveTopN = Math.max(1, Math.min(topN, documents.size()));

        String payload = buildRequestPayload(query, documents, effectiveTopN);
        Request request = new Request.Builder()
                .url("https://dashscope.aliyuncs.com/api/v1/services/rerank/text-rerank/text-rerank")
                .addHeader("Authorization", "Bearer " + apiKey)
                .addHeader("Content-Type", "application/json")
                .post(RequestBody.create(payload, JSON))
                .build();

        try (Response response = httpClient.newCall(request).execute()) {
            if (!response.isSuccessful()) {
                throw new IllegalStateException("DashScope Rerank HTTP失败: " + response.code());
            }
            String body = response.body() != null ? response.body().string() : "";
            return parseResults(body);
        }
    }

    private String buildRequestPayload(String query, List<String> documents, int topN) throws Exception {
        JsonNode root = objectMapper.createObjectNode()
                .put("model", rerankModel);
        ((com.fasterxml.jackson.databind.node.ObjectNode) root).set("input",
                objectMapper.createObjectNode()
                        .put("query", query)
                        .set("documents", objectMapper.valueToTree(documents)));
        ((com.fasterxml.jackson.databind.node.ObjectNode) root).set("parameters",
                objectMapper.createObjectNode()
                        .put("top_n", topN)
                        .put("return_documents", false));
        return objectMapper.writeValueAsString(root);
    }

    private List<ScoredIndex> parseResults(String body) throws Exception {
        JsonNode root = objectMapper.readTree(body);
        JsonNode output = root.path("output");
        JsonNode results = output.path("results");
        if (!results.isArray()) {
            throw new IllegalStateException("DashScope Rerank 响应无 output.results");
        }
        List<ScoredIndex> out = new ArrayList<>();
        for (JsonNode item : results) {
            int index = item.path("index").asInt(-1);
            double score = item.path("relevance_score").asDouble(0.0);
            if (index >= 0) {
                out.add(new ScoredIndex(index, score));
            }
        }
        logger.info("交叉编码器重排完成: 返回 {} 条", out.size());
        return out;
    }

    public record ScoredIndex(int index, double score) {}
}

