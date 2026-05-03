package org.example.service;

import io.milvus.client.MilvusServiceClient;
import io.milvus.grpc.MutationResult;
import io.milvus.param.R;
import io.milvus.param.RpcStatus;
import io.milvus.param.collection.LoadCollectionParam;
import io.milvus.param.dml.DeleteParam;
import io.milvus.param.dml.InsertParam;
import lombok.Getter;
import lombok.Setter;
import org.example.constant.MilvusConstants;
import org.example.dto.DocumentChunk;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.util.*;
import java.util.regex.Pattern;

/**
 * 向量索引服务
 * 负责读取文件、生成向量、存储到 Milvus
 */
@Service
public class VectorIndexService {

    private static final Logger logger = LoggerFactory.getLogger(VectorIndexService.class);

    @Autowired
    private MilvusServiceClient milvusClient;

    @Autowired
    private VectorEmbeddingService embeddingService;

    @Autowired
    private DocumentChunkService chunkService;

    @Value("${file.upload.path}")
    private String uploadPath;

    @Value("${document.chunk.child-max-size:320}")
    private int childMaxSize;

    @Value("${document.chunk.child-overlap:60}")
    private int childOverlap;

    @Value("${document.chunk.context-window:180}")
    private int contextWindow;

    /**
     * 索引指定目录下的所有文件
     * 
     * @param directoryPath 目录路径（可选，默认使用配置的上传目录）
     * @return 索引结果  这里可以优化：定时重建目录下所有文件的索引
     */
    public IndexingResult indexDirectory(String directoryPath) {
        IndexingResult result = new IndexingResult();
        result.setStartTime(LocalDateTime.now());

        try {
            // 使用指定目录或默认上传目录
            String targetPath = (directoryPath != null && !directoryPath.trim().isEmpty()) 
                    ? directoryPath : uploadPath;
                    
            Path dirPath = Paths.get(targetPath).normalize();
            File directory = dirPath.toFile();
            
            if (!directory.exists() || !directory.isDirectory()) {
                throw new IllegalArgumentException("目录不存在或不是有效目录: " + targetPath);
            }

            result.setDirectoryPath(directory.getAbsolutePath());

            // 获取所有支持的文件
            File[] files = directory.listFiles((dir, name) -> 
                name.endsWith(".txt") || name.endsWith(".md")
            );

            if (files == null || files.length == 0) {
                logger.warn("目录中没有找到支持的文件: {}", targetPath);
                result.setTotalFiles(0);
                result.setSuccess(true);
                result.setEndTime(LocalDateTime.now());
                return result;
            }

            result.setTotalFiles(files.length);
            logger.info("开始索引目录: {}, 找到 {} 个文件", targetPath, files.length);

            // 遍历并索引每个文件
            for (File file : files) {
                try {
                    indexSingleFile(file.getAbsolutePath());
                    result.incrementSuccessCount();
                    logger.info("✓ 文件索引成功: {}", file.getName());
                } catch (Exception e) {
                    result.incrementFailCount();
                    result.addFailedFile(file.getAbsolutePath(), e.getMessage());
                    logger.error("✗ 文件索引失败: {}", file.getName(), e);
                }
            }

            result.setSuccess(result.getFailCount() == 0);
            result.setEndTime(LocalDateTime.now());

            logger.info("目录索引完成: 总数={}, 成功={}, 失败={}", 
                result.getTotalFiles(), result.getSuccessCount(), result.getFailCount());

            return result;

        } catch (Exception e) {
            logger.error("索引目录失败", e);
            result.setSuccess(false);
            result.setErrorMessage(e.getMessage());
            result.setEndTime(LocalDateTime.now());
            return result;
        }
    }

    /**
     * 索引单个文件
     * 
     * @param filePath 文件路径
     * @throws Exception 索引失败时抛出异常
     */
    public ChunkingBenefitReport indexSingleFile(String filePath) throws Exception {
        Path path = Paths.get(filePath).normalize();
        File file = path.toFile();
        
        if (!file.exists() || !file.isFile()) {
            throw new IllegalArgumentException("文件不存在: " + filePath);
        }

        logger.info("开始索引文件: {}", path);

        // 1. 读取文件内容
        String content = Files.readString(path);
        logger.info("读取文件: {}, 内容长度: {} 字符", path, content.length());

        // 2. 删除该文件的旧数据（如果存在）
        deleteExistingData(path.toString());

        // 3. 文档分片：先构造父块，再生成子块索引单元
        List<DocumentChunk> parentChunks = chunkService.chunkDocument(content, path.toString());
        ParentChildChunkResult chunkResult = buildParentChildChunks(parentChunks);
        List<IndexedChunkUnit> indexedChunks = chunkResult.getIndexedChunks();
        logger.info(
            "父子切片完成: file={}, parentChunks={}, childChunks={}, avgChildLength={}",
            filePath, chunkResult.getParentChunkCount(), indexedChunks.size(), String.format("%.1f", chunkResult.getAvgChildLength())
        );

        ChunkingBenefitReport benefitReport = evaluateChunkingBenefit(content, chunkResult);
        logger.info(
            "切片收益对比: file={}, fixedRisk={}% -> parentChildRisk={}%, fixedLowQuality={}% -> parentChildLowQuality={}%," +
                " riskDelta={}%, lowQualityDelta={}%",
            filePath,
            String.format("%.2f", benefitReport.getFixedCutRiskRate()),
            String.format("%.2f", benefitReport.getParentChildRiskRate()),
            String.format("%.2f", benefitReport.getFixedLowQualityRate()),
            String.format("%.2f", benefitReport.getParentChildLowQualityRate()),
            String.format("%.2f", benefitReport.getRiskRateDelta()),
            String.format("%.2f", benefitReport.getLowQualityRateDelta())
        );

        // 4. 为每个子分片生成向量并插入 Milvus
        for (int i = 0; i < indexedChunks.size(); i++) {
            IndexedChunkUnit indexedChunk = indexedChunks.get(i);
            DocumentChunk chunk = indexedChunk.getChunk();
            
            try {
                // 生成向量
                List<Float> vector = embeddingService.generateEmbedding(chunk.getContent());

                // 构建元数据（包含文件信息）
                Map<String, Object> metadata = buildMetadata(path.toString(), indexedChunk, indexedChunks.size(), chunkResult.getParentChunkCount());

                // 插入到 Milvus
                insertToMilvus(chunk.getContent(), vector, metadata, chunk.getChunkIndex());
                
                logger.info("✓ 分片 {}/{} 索引成功", i + 1, indexedChunks.size());

            } catch (Exception e) {
                logger.error("✗ 分片 {}/{} 索引失败", i + 1, indexedChunks.size(), e);
                throw new RuntimeException("分片索引失败: " + e.getMessage(), e);
            }
        }

        logger.info("文件索引完成: {}, 共 {} 个子分片", filePath, indexedChunks.size());
        return benefitReport;
    }

    /**
     * 删除文件的旧数据（根据 metadata._source）
     */
    private void deleteExistingData(String filePath) {
        try {
            // 使用统一的路径分隔符（正斜杠）用于Milvus存储，避免表达式解析错误
            // 将系统路径转换为统一格式
            Path path = Paths.get(filePath).normalize();
            String normalizedPath = path.toString().replace(File.separator, "/");
            
            // 构建删除表达式：metadata["_source"] == "xxx"
            String expr = String.format("metadata[\"_source\"] == \"%s\"", normalizedPath);
            
            logger.info("准备删除旧数据，路径: {}, 表达式: {}", normalizedPath, expr);

            // 确保 collection 已加载（删除操作需要集合已加载）
            R<RpcStatus> loadResponse = milvusClient.loadCollection(
                LoadCollectionParam.newBuilder()
                    .withCollectionName(MilvusConstants.MILVUS_COLLECTION_NAME)
                    .build()
            );

            // 状态码 65535 表示集合已经加载，这不是错误
            if (loadResponse.getStatus() != 0 && loadResponse.getStatus() != 65535) {
                logger.warn("加载 collection 失败: {}", loadResponse.getMessage());
                return;
            }

            DeleteParam deleteParam = DeleteParam.newBuilder()
                    .withCollectionName(MilvusConstants.MILVUS_COLLECTION_NAME)
                    .withExpr(expr)
                    .build();

            R<MutationResult> response = milvusClient.delete(deleteParam);

            if (response.getStatus() != 0) {
                logger.warn("删除旧数据时出现警告: {}", response.getMessage());
            } else {
                long deletedCount = response.getData().getDeleteCnt();
                logger.info("✓ 已删除文件的旧数据: {}, 删除记录数: {}", normalizedPath, deletedCount);
            }

        } catch (Exception e) {
            logger.warn("删除旧数据失败（可能是首次索引）: {}", e.getMessage());
        }
    }

    /**
     * 构建元数据（包含文件信息）
     */
    private Map<String, Object> buildMetadata(String filePath, IndexedChunkUnit indexedChunk, int totalChunks, int totalParents) {
        Map<String, Object> metadata = new HashMap<>();
        DocumentChunk chunk = indexedChunk.getChunk();
        
        // 标准化路径：使用统一的路径分隔符（正斜杠）用于存储，确保跨平台一致性
        Path path = Paths.get(filePath).normalize();
        String normalizedPath = path.toString().replace(File.separator, "/");
        
        // 文件信息
        Path fileName = path.getFileName();
        String fileNameStr = fileName != null ? fileName.toString() : "";
        String extension = "";
        int dotIndex = fileNameStr.lastIndexOf('.');
        if (dotIndex > 0) {
            extension = fileNameStr.substring(dotIndex);
        }
        
        metadata.put("_source", normalizedPath);
        metadata.put("_extension", extension);
        metadata.put("_file_name", fileNameStr);
        
        // 分片信息
        metadata.put("chunkIndex", chunk.getChunkIndex());
        metadata.put("totalChunks", totalChunks);
        metadata.put("chunkType", "child");
        metadata.put("parentChunkIndex", indexedChunk.getParentChunkIndex());
        metadata.put("totalParents", totalParents);
        metadata.put("hasParentContext", indexedChunk.isHasParentContext());
        metadata.put("rawChildLength", indexedChunk.getRawContentLength());
        
        // 标题信息
        if (chunk.getTitle() != null && !chunk.getTitle().isEmpty()) {
            metadata.put("title", chunk.getTitle());
        }
        
        return metadata;
    }

    private ParentChildChunkResult buildParentChildChunks(List<DocumentChunk> parentChunks) {
        List<IndexedChunkUnit> indexedChunks = new ArrayList<>();
        if (parentChunks == null || parentChunks.isEmpty()) {
            return new ParentChildChunkResult(indexedChunks, 0, 0.0, 0.0);
        }

        int childIndex = 0;
        int rawLengthTotal = 0;
        int lowQualityCount = 0;

        for (int parentIdx = 0; parentIdx < parentChunks.size(); parentIdx++) {
            DocumentChunk parent = parentChunks.get(parentIdx);
            String parentContent = normalizeText(parent.getContent());
            if (parentContent.isEmpty()) {
                continue;
            }

            List<ChildSlice> childSlices = splitParentToChildren(parentContent);
            for (ChildSlice slice : childSlices) {
                String rawChild = slice.getContent();
                String enrichedChild = enrichWithParentContext(parent, parentContent, slice.getStart(), slice.getEnd());
                DocumentChunk childChunk = new DocumentChunk(
                    enrichedChild,
                    parent.getStartIndex() + slice.getStart(),
                    parent.getStartIndex() + slice.getEnd(),
                    childIndex++
                );
                childChunk.setTitle(parent.getTitle());

                rawLengthTotal += rawChild.length();
                if (isLowQualityChunk(rawChild)) {
                    lowQualityCount++;
                }

                indexedChunks.add(new IndexedChunkUnit(
                    childChunk,
                    parentIdx,
                    rawChild.length(),
                    true
                ));
            }
        }

        double avgChildLength = indexedChunks.isEmpty() ? 0.0 : (double) rawLengthTotal / indexedChunks.size();
        double lowQualityRate = indexedChunks.isEmpty() ? 0.0 : (double) lowQualityCount * 100.0 / indexedChunks.size();

        return new ParentChildChunkResult(indexedChunks, parentChunks.size(), avgChildLength, lowQualityRate);
    }

    private List<ChildSlice> splitParentToChildren(String parentContent) {
        List<ChildSlice> slices = new ArrayList<>();
        int contentLength = parentContent.length();
        int start = 0;
        int safeChildSize = Math.max(childMaxSize, 80);
        int safeOverlap = Math.max(0, Math.min(childOverlap, safeChildSize - 1));

        while (start < contentLength) {
            int hardEnd = Math.min(start + safeChildSize, contentLength);
            int end = hardEnd;

            if (hardEnd < contentLength) {
                int bestEnd = findBestSplitEnd(parentContent, start, hardEnd);
                if (bestEnd > start) {
                    end = bestEnd;
                }
            }

            if (end <= start) {
                end = Math.min(start + safeChildSize, contentLength);
            }

            String child = parentContent.substring(start, end).trim();
            if (!child.isEmpty()) {
                slices.add(new ChildSlice(start, end, child));
            }

            if (end >= contentLength) {
                break;
            }

            int nextStart = Math.max(0, end - safeOverlap);
            if (nextStart <= start) {
                nextStart = end;
            }
            start = nextStart;
        }
        return slices;
    }

    private int findBestSplitEnd(String text, int start, int hardEnd) {
        int minSearch = Math.max(start + (int) (childMaxSize * 0.6), start + 1);
        int best = -1;
        for (int i = hardEnd - 1; i >= minSearch; i--) {
            char c = text.charAt(i);
            if (c == '。' || c == '！' || c == '？' || c == '.' || c == '!' || c == '?' || c == ';' || c == '；') {
                best = i + 1;
                break;
            }
        }
        return best;
    }

    private String enrichWithParentContext(DocumentChunk parent, String parentText, int childStart, int childEnd) {
        String childText = parentText.substring(childStart, childEnd).trim();
        int left = Math.max(0, childStart - Math.max(0, contextWindow));
        int right = Math.min(parentText.length(), childEnd + Math.max(0, contextWindow));
        String localContext = parentText.substring(left, right).trim();

        StringBuilder builder = new StringBuilder();
        if (parent.getTitle() != null && !parent.getTitle().trim().isEmpty()) {
            builder.append("标题: ").append(parent.getTitle().trim()).append("\n\n");
        }
        builder.append("上下文: ").append(localContext).append("\n\n");
        builder.append("命中片段: ").append(childText);
        return builder.toString();
    }

    private ChunkingBenefitReport evaluateChunkingBenefit(String content, ParentChildChunkResult parentChildResult) {
        List<String> fixedChunks = splitFixedChunks(content);
        double fixedRiskRate = calculateCutRiskRate(fixedChunks);
        double parentChildRiskRate = calculateCutRiskRate(extractRawChildTexts(parentChildResult.getIndexedChunks()));
        double fixedLowQualityRate = calculateLowQualityRate(fixedChunks);
        double parentChildLowQualityRate = parentChildResult.getLowQualityRate();

        return new ChunkingBenefitReport(
            fixedRiskRate,
            parentChildRiskRate,
            fixedLowQualityRate,
            parentChildLowQualityRate
        );
    }

    private List<String> splitFixedChunks(String content) {
        List<String> chunks = new ArrayList<>();
        if (content == null || content.trim().isEmpty()) {
            return chunks;
        }
        String normalized = normalizeText(content);
        int safeChildSize = Math.max(childMaxSize, 80);
        int safeOverlap = Math.max(0, Math.min(childOverlap, safeChildSize - 1));
        int start = 0;

        while (start < normalized.length()) {
            int end = Math.min(start + safeChildSize, normalized.length());
            String chunk = normalized.substring(start, end).trim();
            if (!chunk.isEmpty()) {
                chunks.add(chunk);
            }
            if (end >= normalized.length()) {
                break;
            }
            int nextStart = Math.max(0, end - safeOverlap);
            if (nextStart <= start) {
                nextStart = end;
            }
            start = nextStart;
        }
        return chunks;
    }

    private List<String> extractRawChildTexts(List<IndexedChunkUnit> indexedChunks) {
        List<String> chunks = new ArrayList<>();
        for (IndexedChunkUnit indexedChunk : indexedChunks) {
            String content = indexedChunk.getChunk().getContent();
            int markerIndex = content.lastIndexOf("命中片段:");
            if (markerIndex >= 0) {
                chunks.add(content.substring(markerIndex + "命中片段:".length()).trim());
            }
        }
        return chunks;
    }

    private double calculateCutRiskRate(List<String> chunks) {
        if (chunks == null || chunks.isEmpty()) {
            return 0.0;
        }
        int riskyCount = 0;
        for (String chunk : chunks) {
            if (isLikelyCutChunk(chunk)) {
                riskyCount++;
            }
        }
        return riskyCount * 100.0 / chunks.size();
    }

    private double calculateLowQualityRate(List<String> chunks) {
        if (chunks == null || chunks.isEmpty()) {
            return 0.0;
        }
        int lowQualityCount = 0;
        for (String chunk : chunks) {
            if (isLowQualityChunk(chunk)) {
                lowQualityCount++;
            }
        }
        return lowQualityCount * 100.0 / chunks.size();
    }

    private boolean isLikelyCutChunk(String chunk) {
        String normalized = normalizeText(chunk);
        if (normalized.isEmpty()) {
            return true;
        }
        if (normalized.length() < Math.max(40, (int) (childMaxSize * 0.5))) {
            return false;
        }
        char last = normalized.charAt(normalized.length() - 1);
        return !(last == '。' || last == '！' || last == '？' || last == '.' || last == '!' || last == '?' || last == ';' || last == '；' || last == ':');
    }

    private boolean isLowQualityChunk(String chunk) {
        String normalized = normalizeText(chunk);
        if (normalized.isEmpty()) {
            return true;
        }
        int validCount = 0;
        for (char c : normalized.toCharArray()) {
            if (Character.isLetterOrDigit(c) || isCjkCharacter(c)) {
                validCount++;
            }
        }
        double ratio = (double) validCount / normalized.length();
        return normalized.length() < 20 || ratio < 0.45;
    }

    private boolean isCjkCharacter(char c) {
        Character.UnicodeBlock block = Character.UnicodeBlock.of(c);
        return block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS
            || block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A
            || block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_B
            || block == Character.UnicodeBlock.CJK_COMPATIBILITY_IDEOGRAPHS;
    }

    private String normalizeText(String text) {
        if (text == null) {
            return "";
        }
        return Pattern.compile("[\\t\\r]+").matcher(text).replaceAll(" ").trim();
    }

    /**
     * 插入向量到 Milvus
     */
    private void insertToMilvus(String content, List<Float> vector, 
                                Map<String, Object> metadata, int chunkIndex) throws Exception {
        try {
            // 确保 collection 已加载
            R<RpcStatus> loadResponse = milvusClient.loadCollection(
                LoadCollectionParam.newBuilder()
                    .withCollectionName(MilvusConstants.MILVUS_COLLECTION_NAME)
                    .build()
            );

            if (loadResponse.getStatus() != 0 && loadResponse.getStatus() != 65535) {
                throw new RuntimeException("加载 collection 失败: " + loadResponse.getMessage());
            }

            // 生成唯一 ID（使用 _source + 分片索引）
            String source = (String) metadata.get("_source");
            String id = UUID.nameUUIDFromBytes((source + "_" + chunkIndex).getBytes()).toString();

            // 构建字段数据
            List<InsertParam.Field> fields = new ArrayList<>();
            
            // ID 字段
            fields.add(new InsertParam.Field("id", Collections.singletonList(id)));
            
            // content 字段
            fields.add(new InsertParam.Field("content", Collections.singletonList(content)));
            
            // vector 字段
            fields.add(new InsertParam.Field("vector", Collections.singletonList(vector)));
            
            // metadata 字段（JSON 对象）
            com.google.gson.Gson gson = new com.google.gson.Gson();
            com.google.gson.JsonObject metadataJson = gson.toJsonTree(metadata).getAsJsonObject();
            fields.add(new InsertParam.Field("metadata", Collections.singletonList(metadataJson)));

            // 构建插入参数
            InsertParam insertParam = InsertParam.newBuilder()
                    .withCollectionName(MilvusConstants.MILVUS_COLLECTION_NAME)
                    .withFields(fields)
                    .build();

            // 执行插入
            R<MutationResult> insertResponse = milvusClient.insert(insertParam);

            if (insertResponse.getStatus() != 0) {
                throw new RuntimeException("插入向量失败: " + insertResponse.getMessage());
            }

            logger.debug("向量插入成功: id={}, source={}, chunk={}", id, source, chunkIndex);

        } catch (Exception e) {
            logger.error("插入向量到 Milvus 失败", e);
            throw e;
        }
    }

    /**
     * 索引结果类
     */
    @Getter
    public static class IndexingResult {
        @Setter
        private boolean success;
        @Setter
        private String directoryPath;
        @Setter
        private int totalFiles;
        private int successCount;
        private int failCount;
        @Setter
        private LocalDateTime startTime;
        @Setter
        private LocalDateTime endTime;
        @Setter
        private String errorMessage;
        private Map<String, String> failedFiles = new HashMap<>();

        public void incrementSuccessCount() {
            this.successCount++;
        }

        public void incrementFailCount() {
            this.failCount++;
        }

        public long getDurationMs() {
            if (startTime != null && endTime != null) {
                return java.time.Duration.between(startTime, endTime).toMillis();
            }
            return 0;
        }

        public void addFailedFile(String filePath, String error) {
            this.failedFiles.put(filePath, error);
        }
    }

    @Getter
    private static class ParentChildChunkResult {
        private final List<IndexedChunkUnit> indexedChunks;
        private final int parentChunkCount;
        private final double avgChildLength;
        private final double lowQualityRate;

        ParentChildChunkResult(List<IndexedChunkUnit> indexedChunks, int parentChunkCount, double avgChildLength, double lowQualityRate) {
            this.indexedChunks = indexedChunks;
            this.parentChunkCount = parentChunkCount;
            this.avgChildLength = avgChildLength;
            this.lowQualityRate = lowQualityRate;
        }
    }

    @Getter
    private static class IndexedChunkUnit {
        private final DocumentChunk chunk;
        private final int parentChunkIndex;
        private final int rawContentLength;
        private final boolean hasParentContext;

        IndexedChunkUnit(DocumentChunk chunk, int parentChunkIndex, int rawContentLength, boolean hasParentContext) {
            this.chunk = chunk;
            this.parentChunkIndex = parentChunkIndex;
            this.rawContentLength = rawContentLength;
            this.hasParentContext = hasParentContext;
        }
    }

    @Getter
    private static class ChildSlice {
        private final int start;
        private final int end;
        private final String content;

        ChildSlice(int start, int end, String content) {
            this.start = start;
            this.end = end;
            this.content = content;
        }
    }

    @Getter
    public static class ChunkingBenefitReport {
        private final double fixedCutRiskRate;
        private final double parentChildRiskRate;
        private final double fixedLowQualityRate;
        private final double parentChildLowQualityRate;
        private final double riskRateDelta;
        private final double lowQualityRateDelta;

        ChunkingBenefitReport(double fixedCutRiskRate, double parentChildRiskRate,
                              double fixedLowQualityRate, double parentChildLowQualityRate) {
            this.fixedCutRiskRate = fixedCutRiskRate;
            this.parentChildRiskRate = parentChildRiskRate;
            this.fixedLowQualityRate = fixedLowQualityRate;
            this.parentChildLowQualityRate = parentChildLowQualityRate;
            this.riskRateDelta = fixedCutRiskRate - parentChildRiskRate;
            this.lowQualityRateDelta = fixedLowQualityRate - parentChildLowQualityRate;
        }
    }
}
