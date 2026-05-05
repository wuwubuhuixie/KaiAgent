package org.example.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.stream.Collectors;

/**
 * 混合召回：多查询向量 + 关键词 BM25 近似，RRF 融合后按来源去偏截断，提升多文档覆盖与首答质量。
 */
@Service
public class HybridRetrievalService {

    private static final Logger logger = LoggerFactory.getLogger(HybridRetrievalService.class);

    private final VectorSearchService vectorSearchService;
    private final VectorEmbeddingService embeddingService;
    private final QueryRewriteService queryRewriteService;
    private final CrossEncoderRerankService crossEncoderRerankService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Value("${rag.retrieval.vector-candidates-per-query:24}")
    private int vectorCandidatesPerQuery;

    @Value("${rag.retrieval.rrf-k:60}")
    private int rrfK;

    @Value("${rag.retrieval.max-chunks-per-source:2}")
    private int maxChunksPerSource;

    @Value("${rag.retrieval.rerank-enabled:true}")
    private boolean rerankEnabled;

    @Value("${rag.retrieval.rerank-candidate-pool:30}")
    private int rerankCandidatePool;

    @Autowired
    public HybridRetrievalService(
            VectorSearchService vectorSearchService,
            VectorEmbeddingService embeddingService,
            QueryRewriteService queryRewriteService,
            CrossEncoderRerankService crossEncoderRerankService) {
        this.vectorSearchService = vectorSearchService;
        this.embeddingService = embeddingService;
        this.queryRewriteService = queryRewriteService;
        this.crossEncoderRerankService = crossEncoderRerankService;
    }

    /**
     * @param userQuestion 用户原问题
     * @param finalTopK    送入生成的最终条数（与 rag.top-k 一致）
     */
    public List<VectorSearchService.SearchResult> retrieve(String userQuestion, int finalTopK) {
        List<String> subQueries = queryRewriteService.expandForRetrieval(userQuestion);
        if (subQueries.isEmpty()) {
            return Collections.emptyList();
        }
        logger.info("混合召回子查询数: {}, 子查询: {}", subQueries.size(), subQueries);

        List<List<Float>> vectors = embeddingService.generateEmbeddings(subQueries);
        if (vectors.size() != subQueries.size()) {
            logger.warn("批量向量数量与子查询不一致，回退逐条检索");
            vectors = new ArrayList<>();
            for (String q : subQueries) {
                vectors.add(embeddingService.generateQueryVector(q));
            }
        }

        Map<String, VectorSearchService.SearchResult> byId = new LinkedHashMap<>();
        List<List<String>> rankedLists = new ArrayList<>();

        for (int qi = 0; qi < subQueries.size(); qi++) {
            List<Float> v = vectors.get(qi);
            List<VectorSearchService.SearchResult> hits =
                    vectorSearchService.searchWithQueryVector(v, vectorCandidatesPerQuery);
            List<String> ids = new ArrayList<>();
            for (VectorSearchService.SearchResult h : hits) {
                if (h.getId() == null) {
                    continue;
                }
                byId.putIfAbsent(h.getId(), h);
                ids.add(h.getId());
            }
            rankedLists.add(ids);
        }

        Map<String, Double> kw = RetrievalKeywordScorer.scoreById(byId.values(), subQueries);
        List<String> kwOrder = kw.entrySet().stream()
                .sorted(Map.Entry.<String, Double>comparingByValue().reversed())
                .map(Map.Entry::getKey)
                .collect(Collectors.toList());
        rankedLists.add(kwOrder);

        Map<String, Double> rrf = rrfMerge(rankedLists, rrfK);

        List<VectorSearchService.SearchResult> ordered = byId.values().stream()
                .sorted(Comparator.comparingDouble((VectorSearchService.SearchResult r) ->
                        rrf.getOrDefault(r.getId(), 0.0)).reversed())
                .collect(Collectors.toList());

        List<VectorSearchService.SearchResult> reranked = maybeCrossEncoderRerank(userQuestion, ordered);
        List<VectorSearchService.SearchResult> diversified =
                diversifyBySource(reranked, finalTopK, maxChunksPerSource);

        for (VectorSearchService.SearchResult r : diversified) {
            if (!rerankEnabled || r.getFusionScore() == 0.0) {
                r.setFusionScore(rrf.getOrDefault(r.getId(), 0.0));
            }
        }
        logger.info("混合召回输出 {} 条（候选池 {}）", diversified.size(), byId.size());
        return diversified;
    }

    private List<VectorSearchService.SearchResult> maybeCrossEncoderRerank(
            String userQuestion,
            List<VectorSearchService.SearchResult> ordered) {
        if (!rerankEnabled || ordered.isEmpty()) {
            return ordered;
        }
        int pool = Math.max(1, Math.min(rerankCandidatePool, ordered.size()));
        List<VectorSearchService.SearchResult> candidates = new ArrayList<>(ordered.subList(0, pool));
        List<String> docs = candidates.stream()
                .map(VectorSearchService.SearchResult::getContent)
                .map(s -> s == null ? "" : s)
                .collect(Collectors.toList());
        try {
            List<CrossEncoderRerankService.ScoredIndex> scores =
                    crossEncoderRerankService.rerank(userQuestion, docs, docs.size());
            if (scores.isEmpty()) {
                return ordered;
            }
            List<VectorSearchService.SearchResult> head = new ArrayList<>();
            Set<Integer> used = new HashSet<>();
            for (CrossEncoderRerankService.ScoredIndex s : scores) {
                int idx = s.index();
                if (idx < 0 || idx >= candidates.size() || used.contains(idx)) {
                    continue;
                }
                used.add(idx);
                VectorSearchService.SearchResult r = candidates.get(idx);
                r.setFusionScore(s.score());
                head.add(r);
            }
            for (int i = 0; i < candidates.size(); i++) {
                if (!used.contains(i)) {
                    head.add(candidates.get(i));
                }
            }
            if (ordered.size() > pool) {
                head.addAll(ordered.subList(pool, ordered.size()));
            }
            logger.info("交叉编码器重排生效: pool={}, returned={}", pool, scores.size());
            return head;
        } catch (Exception ex) {
            logger.warn("交叉编码器重排失败，回退 RRF: {}", ex.getMessage());
            return ordered;
        }
    }

    private static Map<String, Double> rrfMerge(List<List<String>> rankedLists, int k) {
        Map<String, Double> scores = new HashMap<>();
        for (List<String> list : rankedLists) {
            int rank = 1;
            for (String id : list) {
                scores.merge(id, 1.0 / (k + rank), Double::sum);
                rank++;
            }
        }
        return scores;
    }

    private List<VectorSearchService.SearchResult> diversifyBySource(
            List<VectorSearchService.SearchResult> ordered,
            int finalTopK,
            int maxPerSource) {

        List<VectorSearchService.SearchResult> first = new ArrayList<>();
        Map<String, Integer> perSource = new HashMap<>();
        Set<String> pickedIds = new LinkedHashSet<>();

        for (VectorSearchService.SearchResult r : ordered) {
            if (first.size() >= finalTopK) {
                break;
            }
            String src = sourceKey(r);
            if (perSource.getOrDefault(src, 0) >= maxPerSource) {
                continue;
            }
            first.add(r);
            pickedIds.add(r.getId());
            perSource.merge(src, 1, Integer::sum);
        }

        for (VectorSearchService.SearchResult r : ordered) {
            if (first.size() >= finalTopK) {
                break;
            }
            if (pickedIds.contains(r.getId())) {
                continue;
            }
            first.add(r);
            pickedIds.add(r.getId());
        }
        return first;
    }

    private String sourceKey(VectorSearchService.SearchResult r) {
        String meta = r.getMetadata();
        if (meta == null) {
            return "";
        }
        try {
            JsonNode n = objectMapper.readTree(meta);
            JsonNode s = n.get("_source");
            if (s != null && s.isTextual()) {
                return s.asText();
            }
        } catch (Exception ignored) {
        }
        return meta;
    }
}
