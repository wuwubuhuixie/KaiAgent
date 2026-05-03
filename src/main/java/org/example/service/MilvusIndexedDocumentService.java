package org.example.service;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.milvus.client.MilvusServiceClient;
import io.milvus.grpc.QueryResults;
import io.milvus.param.R;
import io.milvus.param.RpcStatus;
import io.milvus.param.collection.LoadCollectionParam;
import io.milvus.param.dml.QueryParam;
import io.milvus.response.QueryResultsWrapper;
import org.example.constant.MilvusConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * 列出 Milvus 中已索引的文档（按 metadata._source 聚合）。
 */
@Service
public class MilvusIndexedDocumentService {

    private static final Logger logger = LoggerFactory.getLogger(MilvusIndexedDocumentService.class);

    private static final long QUERY_LIMIT = 16_384L;

    @Autowired
    private MilvusServiceClient milvusClient;

    private final Gson gson = new Gson();

    /**
     * 查询当前 collection 中所有向量的 metadata，按 _source 去重并统计每个文件的向量条数。
     */
    public IndexedDocumentsSummary listIndexedDocuments() {
        R<RpcStatus> loadResponse = milvusClient.loadCollection(
                LoadCollectionParam.newBuilder()
                        .withCollectionName(MilvusConstants.MILVUS_COLLECTION_NAME)
                        .build()
        );
        if (loadResponse.getStatus() != 0 && loadResponse.getStatus() != 65535) {
            throw new IllegalStateException("加载 collection 失败: " + loadResponse.getMessage());
        }

        QueryParam queryParam = QueryParam.newBuilder()
                .withCollectionName(MilvusConstants.MILVUS_COLLECTION_NAME)
                .withExpr("metadata is not null")
                .withOutFields(Collections.singletonList("metadata"))
                .withLimit(QUERY_LIMIT)
                .build();

        R<QueryResults> response = milvusClient.query(queryParam);
        if (response.getStatus() != 0) {
            throw new IllegalStateException("查询 Milvus 失败: " + response.getMessage());
        }

        QueryResults data = response.getData();
        if (data == null) {
            return new IndexedDocumentsSummary(Collections.emptyList(), 0, false, QUERY_LIMIT);
        }

        QueryResultsWrapper wrapper = new QueryResultsWrapper(data);
        List<QueryResultsWrapper.RowRecord> rows = wrapper.getRowRecords();
        Map<String, Integer> sourceToCount = new LinkedHashMap<>();
        for (QueryResultsWrapper.RowRecord row : rows) {
            String source = extractSource(row);
            if (source == null || source.isEmpty()) {
                continue;
            }
            sourceToCount.merge(source, 1, Integer::sum);
        }

        List<IndexedDocumentRow> documents = new ArrayList<>();
        for (Map.Entry<String, Integer> e : sourceToCount.entrySet()) {
            documents.add(new IndexedDocumentRow(e.getKey(), fileNameFromSource(e.getKey()), e.getValue()));
        }
        documents.sort(Comparator.comparing(IndexedDocumentRow::sourcePath));

        boolean truncated = rows.size() >= QUERY_LIMIT;
        if (truncated) {
            logger.warn("indexed-documents 查询达到 limit={}，聚合可能不完整", QUERY_LIMIT);
        }

        return new IndexedDocumentsSummary(documents, rows.size(), truncated, QUERY_LIMIT);
    }

    private String extractSource(QueryResultsWrapper.RowRecord row) {
        Object raw = row.get("metadata");
        if (raw == null) {
            return null;
        }
        if (raw instanceof JsonObject) {
            JsonElement el = ((JsonObject) raw).get("_source");
            return el != null && el.isJsonPrimitive() ? el.getAsString() : null;
        }
        if (raw instanceof Map<?, ?> map) {
            Object v = map.get("_source");
            return v != null ? v.toString() : null;
        }
        try {
            JsonObject obj = gson.fromJson(raw.toString(), JsonObject.class);
            JsonElement el = obj.get("_source");
            return el != null && el.isJsonPrimitive() ? el.getAsString() : null;
        } catch (Exception e) {
            logger.debug("解析 metadata 失败: {}", e.getMessage());
            return null;
        }
    }

    private static String fileNameFromSource(String sourcePath) {
        if (sourcePath == null || sourcePath.isEmpty()) {
            return "";
        }
        int slash = Math.max(sourcePath.lastIndexOf('/'), sourcePath.lastIndexOf('\\'));
        return slash >= 0 ? sourcePath.substring(slash + 1) : sourcePath;
    }

    public record IndexedDocumentRow(String sourcePath, String fileName, int vectorChunks) {}

    public record IndexedDocumentsSummary(
            List<IndexedDocumentRow> documents,
            int totalRowsScanned,
            boolean truncated,
            long queryLimit
    ) {}
}
