package com.hospital.extractor.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.hospital.extractor.dto.DocumentCategory;
import com.hospital.extractor.dto.ExtractionFailureCode;
import com.hospital.extractor.dto.ExtractionStatus;
import com.hospital.extractor.entity.Document;
import com.hospital.extractor.entity.ExtractionHistory;
import com.hospital.extractor.repository.DocumentRepository;
import com.hospital.extractor.repository.ExtractionHistoryRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.retry.NonTransientAiException;
import org.springframework.ai.retry.TransientAiException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;

import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Optional;

/**
 * 信息抽取核心服务
 * 基于大模型，从医疗文档文本中提取结构化信息
 * <p>
 * 失败时不往外抛，而是返回 {@link ExtractionResult}，并把「类别码 + 上下文」写进
 * {@code document.error_message} 和 {@code extraction_history.error_message}；完整堆栈只进日志。
 * 类别见 {@link ExtractionFailureCode}。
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
            return ExtractionResult.failed(ExtractionFailureCode.BAD_DOCUMENT_STATE, "文档不存在: " + documentId);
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
        // 下面三个是给失败分类用的上下文，声明在 try 外面才在 catch 里看得见
        DocumentCategory category = DocumentCategory.UNKNOWN;
        DocumentParserService.ParseResult parsed = null;
        String stage = "load";

        try {
            // 3. 解析文档获取文本（如果还没解析）
            parsed = getDocumentParseResult(document);
            originalText = parsed == null ? null : parsed.getText();
            if (originalText == null || originalText.trim().isEmpty()) {
                throw new ExtractionFailureException(ExtractionFailureCode.NO_TEXT, "文档解析后没有可用文字");
            }
            log.info("文档文本长度: {} 字符", originalText.length());

            // 4. 识别文档类型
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
            stage = "model";
            // 注意：这里只对「模型回话了但 JSON 解析不出来」重试。callLargeModel 抛异常会直接跳出循环，
            // 这是有意的——厂商 SDK 对 5xx 和连不上已经自己退避重试到 10 次（实测 2s/10s/50s/180s），
            // 应用层再乘 (maxRetry+1) 只会把一次失败从几分钟拖到十几分钟，不会提高成功率。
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
                throw new ExtractionFailureException(ExtractionFailureCode.MODEL_OUTPUT_UNUSABLE,
                        "重试 " + (retryCount + 1) + " 次后模型输出仍解析不出 JSON");
            }

            // 8. 转换为Map保存
            stage = "save";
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
            long duration = System.currentTimeMillis() - startTime;
            ExtractionFailureCode code = e instanceof ExtractionFailureException typed
                    ? typed.getCode() : classify(e);
            errorMessage = failureRecord(code, e, document, category, parsed, originalText,
                    modelOutput, retryCount, duration, stage);

            // 分类结论进数据库，完整堆栈只进日志：厂商那句 e.getMessage() 可能带病历原文（实测见过）
            log.error("信息抽取失败, 文档ID: {}, 分类: {}", documentId, code.name(), e);

            // 更新文档状态为失败
            document.setExtractStatus(ExtractionStatus.FAILED.name());
            document.setErrorMessage(errorMessage);
            document.setUpdatedAt(LocalDateTime.now());
            documentRepository.save(document);

            // 保存抽取历史
            saveExtractionHistory(documentId, originalText, prompt, modelOutput,
                    null, duration, retryCount, false, errorMessage);

            return ExtractionResult.failed(code, errorMessage, duration, retryCount);
        }
    }

    /**
     * 获取文档解析结果（如果还没解析就现解析）。
     * 返回整个 ParseResult 而不是只有文本，是为了失败记录里能说清「没拿到字」到底是哪种没拿到：
     * 走没走 OCR、文本质量被判成什么、文字是从历史缓存来的还是现解析的。
     */
    private DocumentParserService.ParseResult getDocumentParseResult(Document document) {
        ExtractionHistory latestHistory = extractionHistoryRepository
                .findFirstByDocumentIdAndSuccessTrueOrderByCreatedAtDesc(document.getId());
        if (latestHistory != null && latestHistory.getOriginalText() != null
                && !latestHistory.getOriginalText().isEmpty()) {
            log.info("从抽取历史中获取文档文本");
            DocumentParserService.ParseResult reused = new DocumentParserService.ParseResult();
            reused.setSuccess(true);
            reused.setFileType("CACHE");
            reused.setText(latestHistory.getOriginalText());
            return reused;
        }

        log.info("重新解析文档获取文本");
        File file = new File(document.getFilePath());
        DocumentParserService.ParseResult parseResult = documentParserService.parse(file);

        if (parseResult.isSuccess()) {
            // 更新文档页数
            if (parseResult.getPageCount() > 0) {
                document.setPageCount(parseResult.getPageCount());
            }
            return parseResult;
        }
        // 解析失败时不把 parseResult.getErrorMessage() 往外带：那句可能是「解析异常: + 原始异常」，
        // 里面会有服务器绝对路径。这里只留能安全入库的几个字段，完整原因在 DocumentParserService 的日志里。
        log.error("文档解析失败: {}", parseResult.getErrorMessage());
        parseResult.setText(null);
        return parseResult;
    }

    /**
     * 把异常归到一类。整条 cause 链按优先级扫，不是走到哪算哪：
     * callLargeModel 会把真异常包成 RuntimeException，而 ResourceAccessException 本身又是 RestClientException
     * 的子类——先匹配到泛化的那条就会把「读超时」误判成「响应读不出」，实测踩过。
     * 每一档对应本机假服务器实测到的形状：4xx → NonTransientAiException（SDK 不重试）；
     * 5xx → TransientAiException（SDK 重试到 10 次）；断流/读超时 → RestClientException 套 SocketTimeoutException；
     * 200 但 body 不是 JSON → RestClientException 套 JsonParseException。
     */
    private ExtractionFailureCode classify(Throwable e) {
        java.util.List<Throwable> chain = causeChain(e);
        for (Throwable c : chain) {
            if (c instanceof ExtractionFailureException typed) {
                return typed.getCode();
            }
        }
        for (Throwable c : chain) {
            if (c instanceof NonTransientAiException) {
                return ExtractionFailureCode.PROVIDER_REJECTED;
            }
        }
        for (Throwable c : chain) {
            if (c instanceof TransientAiException || c instanceof ResourceAccessException
                    || c instanceof IOException) {
                return ExtractionFailureCode.PROVIDER_UNAVAILABLE;
            }
        }
        for (Throwable c : chain) {
            if (c instanceof DataAccessException) {
                return ExtractionFailureCode.STORAGE_FAILED;
            }
        }
        for (Throwable c : chain) {
            if (c instanceof RestClientException) {
                return ExtractionFailureCode.PROVIDER_BAD_RESPONSE;
            }
        }
        return ExtractionFailureCode.UNEXPECTED;
    }

    private java.util.List<Throwable> causeChain(Throwable e) {
        java.util.List<Throwable> chain = new java.util.ArrayList<>(4);
        for (Throwable c = e, prev = null; c != null && c != prev && chain.size() < 8; prev = c, c = c.getCause()) {
            chain.add(c);
        }
        return chain;
    }

    /**
     * 入库的那一句：类别码 + 上下文，全部是数字、枚举名、布尔，没有任何自由文本。
     * 之前这里存 e.getMessage()。实测 SDK 会把 4xx 的整个响应体搬进那句消息（"400 - {…body…}"），
     * 里面有没有病历原文没有证据（官方样例只有固定文案 + 文档链接），但响应体长度和内容都不受我们控制，
     * 而这份数据会长期留在库里、又随整条实体序列化回前端，所以一律只留可统计字段。
     */
    private String failureRecord(ExtractionFailureCode code, Throwable e, Document document,
                                 DocumentCategory category, DocumentParserService.ParseResult parsed,
                                 String originalText, String modelOutput, int retries, long durationMs,
                                 String stage) {
        // 状态码和厂商错误码要在整条链上找，不能只取最里层：厂商异常有时会再套一层
        // RestClientResponseException（那句是 "400 Bad Request: [...]"），格式不一样，只认开头是三位数字的那条
        int http = -1;
        String providerCode = null;
        if (code == ExtractionFailureCode.PROVIDER_REJECTED
                || code == ExtractionFailureCode.PROVIDER_BAD_RESPONSE) {
            for (Throwable c : causeChain(e)) {
                if (http < 0) {
                    http = ExtractionFailureCode.httpStatusOf(c.getMessage());
                }
                if (providerCode == null && c.getMessage() != null) {
                    providerCode = ExtractionFailureCode.providerCodeOf(c.getMessage());
                }
            }
            if (code != ExtractionFailureCode.PROVIDER_REJECTED) {
                providerCode = null;   // 非拒绝类不报厂商码，避免把响应体里的字符串当错误码带进库
            }
        }

        StringBuilder sb = new StringBuilder(code.name())
                .append(": ").append(code.getDescription())
                .append(" | doc=").append(document.getId())
                .append(" stage=").append(stage)
                .append(" ms=").append(durationMs);
        // attempts 只在真打到模型之后才有意义：解析阶段就失败还写 attempts=1，等于骗人说模型试过一次
        if (!"load".equals(stage)) {
            sb.append(" attempts=").append(retries + 1);
        }
        if (http > 0) {
            sb.append(" http=").append(http);
        }
        if (providerCode != null) {
            sb.append(" providerCode=").append(providerCode);
        }
        if (parsed != null) {
            sb.append(" src=").append(parsed.getFileType())
                    .append(" ocr=").append(parsed.isOcrUsed())
                    .append(" quality=").append(parsed.getTextQuality())
                    .append(" pages=").append(parsed.getPageCount());
        }
        sb.append(" textChars=").append(originalText == null ? 0 : originalText.length())
                .append(" type=").append(category.name());
        if (code == ExtractionFailureCode.MODEL_OUTPUT_UNUSABLE) {
            // 不回显输出内容，只说它长什么样：null 说明响应里压根没有 choices
            sb.append(" outputNull=").append(modelOutput == null)
                    .append(" outputChars=").append(modelOutput == null ? 0 : modelOutput.length());
        }
        java.util.List<Throwable> chain = causeChain(e);
        // 记最里层那个异常类：callLargeModel 统一包成 RuntimeException，记外层等于什么都没说
        sb.append(" ex=").append(chain.get(chain.size() - 1).getClass().getSimpleName());
        return sb.toString();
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
            // 这里不打日志：外层 catch 会连堆栈一起打，厂商那句原文只该出现在日志里。
            // 抛出时也不拼 e.getMessage()，理由见 ExtractionFailureCode。
            throw new RuntimeException("调用大模型失败", e);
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
        /** 失败分类；成功时为 null。控制器据此决定 HTTP 状态和要不要再往下试 */
        private ExtractionFailureCode failureCode;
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

        public static ExtractionResult failed(ExtractionFailureCode code, String message) {
            return failed(code, message, 0L, 0);
        }

        public static ExtractionResult failed(ExtractionFailureCode code, String message,
                                             long durationMs, int retryCount) {
            ExtractionResult r = new ExtractionResult();
            r.setSuccess(false);
            r.setFailureCode(code);
            r.setErrorMessage(message);
            r.setDurationMs(durationMs);
            r.setRetryCount(retryCount);
            return r;
        }
    }

    /**
     * 服务层自己判定出来的失败（不是从异常里分类出来的），带上已知的类别，
     * 免得靠异常文案反过来匹配——文案会改，类别不该跟着文案走。
     */
    private static class ExtractionFailureException extends RuntimeException {
        private final ExtractionFailureCode code;

        ExtractionFailureException(ExtractionFailureCode code, String message) {
            super(message);
            this.code = code;
        }

        ExtractionFailureCode getCode() {
            return code;
        }
    }
}