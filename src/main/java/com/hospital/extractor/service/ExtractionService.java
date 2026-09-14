package com.hospital.extractor.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.hospital.extractor.dto.DocumentCategory;
import com.hospital.extractor.dto.ExtractionStatus;
import com.hospital.extractor.entity.Document;
import com.hospital.extractor.entity.ExtractionHistory;
import com.hospital.extractor.repository.DocumentRepository;
import com.hospital.extractor.repository.ExtractionHistoryRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.File;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Optional;

/**
 * 信息抽取核心服务
 * 基于大模型，从医疗文档文本中提取结构化信息
 */
@Slf4j
@Service
public class ExtractionService {

    @Autowired
    private ChatClient chatClient;

    @Autowired
    private PromptTemplateService promptTemplateService;

    @Autowired
    private JsonValidationService jsonValidationService;

    @Autowired
    private DocumentParserService documentParserService;

    @Autowired
    private DocumentRepository documentRepository;

    @Autowired
    private ExtractionHistoryRepository extractionHistoryRepository;

    /**
     * 最大重试次数
     */
    @Value("${app.extraction.max-retry:2}")
    private int maxRetry;

    /**
     * 抽取超时时间（秒）
     */
    @Value("${app.extraction.timeout:120}")
    private int timeoutSeconds;

    /**
     * 对文档进行信息抽取
     *
     * @param documentId 文档ID
     * @return 抽取结果
     */
    public ExtractionResult extract(Long documentId) {
        log.info("开始信息抽取, 文档ID: {}", documentId);

        // 1. 获取文档
        Optional<Document> docOpt = documentRepository.findById(documentId);
        if (docOpt.isEmpty()) {
            log.error("文档不存在: {}", documentId);
            return ExtractionResult.failed("文档不存在");
        }
        Document document = docOpt.get();

        // 2. 更新状态为处理中
        document.setExtractStatus(ExtractionStatus.PROCESSING.name());
        document.setUpdatedAt(LocalDateTime.now());
        documentRepository.save(document);

        long startTime = System.currentTimeMillis();
        String originalText = null;
        String prompt = null;
        String modelOutput = null;
        JsonNode extractedJson = null;
        int retryCount = 0;
        String errorMessage = null;

        try {
            // 3. 解析文档获取文本（如果还没解析）
            originalText = getDocumentText(document);
            if (originalText == null || originalText.trim().isEmpty()) {
                throw new Exception("文档文本为空，无法进行信息抽取");
            }
            log.info("文档文本长度: {} 字符", originalText.length());

            // 4. 识别文档类型
            DocumentCategory category = DocumentCategory.UNKNOWN;
            if (document.getDocCategory() != null) {
                category = DocumentCategory.valueOf(document.getDocCategory());
            }
            if (category == DocumentCategory.UNKNOWN) {
                category = DocumentCategory.detectFromText(originalText);
                document.setDocCategory(category.name());
                log.info("自动识别文档类型: {}", category.getDescription());
            }

            // 5. 构建Prompt
            prompt = promptTemplateService.getExtractionPrompt(category, originalText);

            // 6. 调用大模型抽取（带重试）
            for (int attempt = 0; attempt <= maxRetry; attempt++) {
                retryCount = attempt;
                log.info("第{}次调用大模型进行信息抽取", attempt + 1);

                String currentPrompt = (attempt == 0) ? prompt :
                        promptTemplateService.getRetryPrompt(category, originalText, modelOutput);

                modelOutput = callLargeModel(currentPrompt);

                // 7. 解析JSON
                extractedJson = jsonValidationService.extractAndParse(modelOutput);

                if (extractedJson != null) {
                    log.info("第{}次抽取成功，JSON解析成功", attempt + 1);
                    break;
                } else {
                    log.warn("第{}次抽取失败，JSON解析失败", attempt + 1);
                    if (attempt < maxRetry) {
                        log.info("准备重试...");
                    }
                }
            }

            if (extractedJson == null) {
                throw new Exception("多次重试后JSON解析仍然失败");
            }

            // 8. 转换为Map保存
            Map<String, Object> resultMap = jsonValidationService.toMap(extractedJson);

            // 9. 保存抽取结果到文档
            document.setExtractResult(resultMap);
            document.setExtractStatus(ExtractionStatus.COMPLETED.name());
            document.setConfidenceScore(calculateConfidence(extractedJson));
            document.setErrorMessage(null);
            document.setUpdatedAt(LocalDateTime.now());
            documentRepository.save(document);

            long duration = System.currentTimeMillis() - startTime;
            log.info("信息抽取完成, 耗时{}ms, 重试{}次", duration, retryCount);

            // 10. 保存抽取历史
            saveExtractionHistory(documentId, originalText, prompt, modelOutput,
                    resultMap, duration, retryCount, true, null);

            return ExtractionResult.success(resultMap, duration, retryCount);

        } catch (Exception e) {
            log.error("信息抽取异常: {}", e.getMessage(), e);
            errorMessage = e.getMessage();

            // 更新文档状态为失败
            document.setExtractStatus(ExtractionStatus.FAILED.name());
            document.setErrorMessage(errorMessage);
            document.setUpdatedAt(LocalDateTime.now());
            documentRepository.save(document);

            long duration = System.currentTimeMillis() - startTime;

            // 保存抽取历史
            saveExtractionHistory(documentId, originalText, prompt, modelOutput,
                    null, duration, retryCount, false, errorMessage);

            return ExtractionResult.failed(errorMessage);
        }
    }

    /**
     * 获取文档文本（如果文档还没解析，先解析）
     */
    private String getDocumentText(Document document) {
        // 检查文档是否已经有解析后的文本（从抽取历史中获取最新的）
        ExtractionHistory latestHistory = extractionHistoryRepository
                .findFirstByDocumentIdAndSuccessTrueOrderByCreatedAtDesc(document.getId());
        if (latestHistory != null && latestHistory.getOriginalText() != null
                && !latestHistory.getOriginalText().isEmpty()) {
            log.info("从抽取历史中获取文档文本");
            return latestHistory.getOriginalText();
        }

        // 否则重新解析文档
        log.info("重新解析文档获取文本");
        File file = new File(document.getFilePath());
        DocumentParserService.ParseResult parseResult = documentParserService.parse(file);

        if (parseResult.isSuccess()) {
            // 更新文档页数
            if (parseResult.getPageCount() > 0) {
                document.setPageCount(parseResult.getPageCount());
            }
            return parseResult.getText();
        } else {
            log.error("文档解析失败: {}", parseResult.getErrorMessage());
            return null;
        }
    }

    /**
     * 调用大模型
     */
    private String callLargeModel(String prompt) {
        try {
            String response = chatClient.prompt()
                    .user(prompt)
                    .call()
                    .content();
            return response;
        } catch (Exception e) {
            log.error("调用大模型失败: {}", e.getMessage());
            throw new RuntimeException("调用大模型失败: " + e.getMessage(), e);
        }
    }

    /**
     * 计算整体置信度
     * 简单估算：基于非空字段比例
     */
    private BigDecimal calculateConfidence(JsonNode jsonNode) {
        if (jsonNode == null || !jsonNode.isObject()) {
            return BigDecimal.ZERO;
        }

        int totalFields = 0;
        int nonEmptyFields = 0;

        java.util.Iterator<Map.Entry<String, JsonNode>> fields = jsonNode.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> entry = fields.next();
            totalFields++;
            JsonNode value = entry.getValue();
            if (value != null && !value.isNull()) {
                if (value.isTextual() && !value.asText().trim().isEmpty()) {
                    nonEmptyFields++;
                } else if (value.isArray() && value.size() > 0) {
                    nonEmptyFields++;
                } else if (value.isObject() && value.size() > 0) {
                    nonEmptyFields++;
                } else if (value.isNumber() || value.isBoolean()) {
                    nonEmptyFields++;
                }
            }
        }

        if (totalFields == 0) {
            return BigDecimal.ZERO;
        }

        return BigDecimal.valueOf(nonEmptyFields)
                .divide(BigDecimal.valueOf(totalFields), 4, RoundingMode.HALF_UP);
    }

    /**
     * 保存抽取历史
     */
    private void saveExtractionHistory(Long documentId, String originalText, String prompt,
                                        String modelOutput, Map<String, Object> extractResult,
                                        long durationMs, int retryCount, boolean success, String errorMessage) {
        try {
            ExtractionHistory history = new ExtractionHistory();
            history.setDocumentId(documentId);
            history.setOriginalText(originalText);
            history.setPrompt(prompt);
            history.setModelOutput(modelOutput);
            history.setExtractResult(extractResult);
            history.setDurationMs(durationMs);
            history.setRetryCount(retryCount);
            history.setSuccess(success);
            history.setErrorMessage(errorMessage);
            history.setCreatedAt(LocalDateTime.now());
            extractionHistoryRepository.save(history);
            log.info("抽取历史已保存, ID: {}", history.getId());
        } catch (Exception e) {
            log.error("保存抽取历史失败: {}", e.getMessage());
        }
    }

    /**
     * 获取文档抽取结果
     */
    public Map<String, Object> getResult(Long documentId) {
        Optional<Document> docOpt = documentRepository.findById(documentId);
        if (docOpt.isEmpty()) {
            return null;
        }
        return docOpt.get().getExtractResult();
    }

    /**
     * 抽取结果
     */
    @lombok.Data
    public static class ExtractionResult {
        private boolean success;
        private String errorMessage;
        private Map<String, Object> result;
        private long durationMs;
        private int retryCount;

        public static ExtractionResult success(Map<String, Object> result, long durationMs, int retryCount) {
            ExtractionResult r = new ExtractionResult();
            r.setSuccess(true);
            r.setResult(result);
            r.setDurationMs(durationMs);
            r.setRetryCount(retryCount);
            return r;
        }

        public static ExtractionResult failed(String errorMessage) {
            ExtractionResult r = new ExtractionResult();
            r.setSuccess(false);
            r.setErrorMessage(errorMessage);
            return r;
        }
    }
}