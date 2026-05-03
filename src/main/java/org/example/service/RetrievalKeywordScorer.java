package org.example.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.text.BreakIterator;
import java.util.*;

/**
 * 轻量关键词打分：在候选池上做 BM25 近似，用于与向量路互补（长尾词、文件名命中）。
 */
final class RetrievalKeywordScorer {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private RetrievalKeywordScorer() {
    }

    static Map<String, Double> scoreById(Collection<VectorSearchService.SearchResult> candidates,
                                         Collection<String> queryTexts) {
        Set<String> terms = new LinkedHashSet<>();
        for (String q : queryTexts) {
            terms.addAll(tokenize(q));
        }
        if (terms.isEmpty()) {
            return Collections.emptyMap();
        }

        int N = Math.max(1, candidates.size());
        Map<String, Integer> df = new HashMap<>();
        List<DocStats> docs = new ArrayList<>();

        for (VectorSearchService.SearchResult r : candidates) {
            String id = r.getId();
            if (id == null) {
                continue;
            }
            String body = Optional.ofNullable(r.getContent()).orElse("");
            String meta = Optional.ofNullable(r.getMetadata()).orElse("");
            String fileName = extractFileName(meta);
            String combined = body + "\n" + fileName;
            Map<String, Integer> tf = termFreq(combined, terms);
            for (String t : tf.keySet()) {
                df.merge(t, 1, Integer::sum);
            }
            int len = Math.max(1, combined.length());
            docs.add(new DocStats(id, tf, len, fileName));
        }

        Map<String, Double> scores = new HashMap<>();
        for (DocStats d : docs) {
            double sum = 0.0;
            double k1 = 1.2;
            double b = 0.75;
            double avgdl = docs.stream().mapToInt(x -> x.length).average().orElse(100.0);

            for (String t : terms) {
                int f = d.tf.getOrDefault(t, 0);
                if (f == 0) {
                    continue;
                }
                int nti = df.getOrDefault(t, 0);
                double idf = Math.log(1.0 + (N - nti + 0.5) / (nti + 0.5));
                double denom = f + k1 * (1 - b + b * d.length / avgdl);
                sum += idf * (f * (k1 + 1)) / denom;
            }
            if (!d.fileName.isEmpty()) {
                for (String t : terms) {
                    if (t.length() >= 2 && d.fileName.contains(t)) {
                        sum += 0.35;
                    }
                }
            }
            scores.put(d.id, sum);
        }
        return scores;
    }

    private static String extractFileName(String metadataJson) {
        try {
            JsonNode root = MAPPER.readTree(metadataJson);
            JsonNode fn = root.get("_file_name");
            if (fn != null && fn.isTextual()) {
                return fn.asText();
            }
        } catch (Exception ignored) {
        }
        return "";
    }

    private static Map<String, Integer> termFreq(String text, Set<String> vocab) {
        Map<String, Integer> tf = new HashMap<>();
        for (String t : tokenize(text)) {
            if (vocab.contains(t)) {
                tf.merge(t, 1, Integer::sum);
            }
        }
        return tf;
    }

    static Set<String> tokenize(String text) {
        if (text == null || text.isBlank()) {
            return Set.of();
        }
        Set<String> out = new LinkedHashSet<>();
        BreakIterator it = BreakIterator.getWordInstance(Locale.CHINA);
        it.setText(text);
        int start = it.first();
        for (int end = it.next(); end != BreakIterator.DONE; start = end, end = it.next()) {
            if (end > start) {
                String w = text.substring(start, end).trim().toLowerCase(Locale.ROOT);
                if (w.length() >= 2 && w.chars().anyMatch(Character::isLetterOrDigit)) {
                    out.add(w);
                }
            }
        }
        String compact = text.replaceAll("\\s+", "");
        for (int i = 0; i + 1 < compact.length(); i++) {
            char a = compact.charAt(i);
            char b = compact.charAt(i + 1);
            if (Character.UnicodeScript.of(a) == Character.UnicodeScript.HAN
                    && Character.UnicodeScript.of(b) == Character.UnicodeScript.HAN) {
                out.add(("" + a + b).toLowerCase(Locale.ROOT));
            }
        }
        return out;
    }

    private record DocStats(String id, Map<String, Integer> tf, int length, String fileName) {
    }
}
