package com.hospital.extractor.controller;

import com.hospital.extractor.dto.ApiResponse;
import com.hospital.extractor.dto.BatchExtractResponseDoc;
import com.hospital.extractor.dto.ExtractionFailureCode;
import com.hospital.extractor.dto.ExtractionResultResponseDoc;
import com.hospital.extractor.dto.ExtractionStatusResponseDoc;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import com.hospital.extractor.entity.Document;
import com.hospital.extractor.entity.ExtractionHistory;
import com.hospital.extractor.repository.ExtractionHistoryRepository;
import com.hospital.extractor.service.DocumentService;
import com.hospital.extractor.service.ExtractionService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 信息抽取控制器
 * 提供触发抽取、获取结果、抽取历史等API接口
 */
@Slf4j
@RestController
@RequestMapping("/api/extraction")
public class ExtractionController {

    @Autowired
    private ExtractionService extractionService;

    @Autowired
    private DocumentService documentService;

    @Autowired
    private ExtractionHistoryRepository extractionHistoryRepository;

    /**
     * 批量抽取的份数上限。
     * <p>
     * 抽取在请求线程里一份接一份同步做，既没有总超时也没有取消手段，份数直接决定这个请求要占住线程多久
     * （厂商 5xx 时 SDK 自己会退避重试到 10 次，单份就能耗到分钟级）。所以上限是为了让单次请求的耗时
     * 和失败面可控，调用方需要分批提交——前端 index.html 的「批量抽取」就是按同样的批大小切片逐个发的。
     */
    @Value("${app.extraction.batch-max-size:20}")
    private int batchMaxSize;

    /**
     * 触发信息抽取
     * POST /api/extraction/{documentId}/extract
     */
    @PostMapping("/{documentId}/extract")
    public ApiResponse<Map<String, Object>> extract(@PathVariable Long documentId) {
        log.info("触发信息抽取, 文档ID: {}", documentId);

        // 检查文档是否存在
        Optional<Document> docOpt = documentService.getById(documentId);
        if (docOpt.isEmpty()) {
            return ApiResponse.error(404, "文档不存在");
        }

        // 检查文档是否正在处理
        Document document = docOpt.get();
        if ("PROCESSING".equals(document.getExtractStatus())) {
            return ApiResponse.error(409, "文档正在处理中，请稍后再试");
        }

        // 执行抽取
        ExtractionService.ExtractionResult result = extractionService.extract(documentId);

        if (result.isSuccess()) {
            Map<String, Object> response = new HashMap<>();
            response.put("success", true);
            response.put("durationMs", result.getDurationMs());
            response.put("retryCount", result.getRetryCount());
            response.put("result", result.getResult());
            return ApiResponse.success("抽取成功", response);
        } else {
            // errorMessage 现在是「类别码 + 上下文」，里面没有厂商原文也没有路径，所以可以直接回；
            // HTTP 状态跟着类别走，不再一律 500：文档没字是 422，模型侧不可达是 503。
            ExtractionFailureCode code = result.getFailureCode();
            return ApiResponse.error(code.getHttpStatus(), result.getErrorMessage());
        }
    }

    /**
     * 获取抽取结果
     * GET /api/extraction/{documentId}/result
     */
    // io.swagger 那个 ApiResponse 和本项目的 ApiResponse 重名，所以只能写全限定名
    @Operation(summary = "获取抽取结果",
            responses = {
                    @io.swagger.v3.oas.annotations.responses.ApiResponse(
                            responseCode = "200",
                            content = @Content(schema = @Schema(implementation = ExtractionResultResponseDoc.class))),
                    @io.swagger.v3.oas.annotations.responses.ApiResponse(
                            responseCode = "404",
                            description = "文档不存在：data 为 null，message 是「文档不存在」")
            })
    @GetMapping("/{documentId}/result")
    public ApiResponse<Map<String, Object>> getResult(@PathVariable Long documentId) {
        log.info("获取抽取结果, 文档ID: {}", documentId);

        Optional<Document> docOpt = documentService.getById(documentId);
        if (docOpt.isEmpty()) {
            return ApiResponse.error(404, "文档不存在");
        }

        Document document = docOpt.get();
        Map<String, Object> result = new HashMap<>();
        result.put("documentId", document.getId());
        result.put("fileName", document.getFileName());
        result.put("docCategory", document.getDocCategory());
        result.put("extractStatus", document.getExtractStatus());
        result.put("confidenceScore", document.getConfidenceScore());
        result.put("errorMessage", document.getErrorMessage());
        result.put("extractResult", document.getExtractResult());

        return ApiResponse.success(result);
    }

    /**
     * 获取抽取历史
     * GET /api/extraction/{documentId}/history
     */
    @GetMapping("/{documentId}/history")
    public ApiResponse<List<Map<String, Object>>> getHistory(@PathVariable Long documentId) {
        log.info("获取抽取历史, 文档ID: {}", documentId);

        List<ExtractionHistory> histories = extractionHistoryRepository
                .findByDocumentIdOrderByCreatedAtDesc(documentId);

        // 转换为简化的Map（不返回完整的文本和Prompt，避免过大）
        List<Map<String, Object>> historyList = histories.stream().map(h -> {
            Map<String, Object> item = new HashMap<>();
            item.put("id", h.getId());
            item.put("documentId", h.getDocumentId());
            item.put("success", h.getSuccess());
            item.put("durationMs", h.getDurationMs());
            item.put("retryCount", h.getRetryCount());
            item.put("errorMessage", h.getErrorMessage());
            item.put("createdAt", h.getCreatedAt());
            // 文本预览（前200字符）
            if (h.getOriginalText() != null && h.getOriginalText().length() > 200) {
                item.put("originalTextPreview", h.getOriginalText().substring(0, 200) + "...");
            } else {
                item.put("originalTextPreview", h.getOriginalText());
            }
            // 模型输出预览（前200字符）
            if (h.getModelOutput() != null && h.getModelOutput().length() > 200) {
                item.put("modelOutputPreview", h.getModelOutput().substring(0, 200) + "...");
            } else {
                item.put("modelOutputPreview", h.getModelOutput());
            }
            // 抽取结果（完整返回，因为是结构化JSON）
            item.put("extractResult", h.getExtractResult());
            return item;
        }).toList();

        return ApiResponse.success(historyList);
    }

    /**
     * 批量抽取
     * POST /api/extraction/batch
     * Body: {"documentIds": [1, 2, 3]}
     */
    // io.swagger 那个 ApiResponse 和本项目的 ApiResponse 重名，所以这两处只能写全限定名
    @Operation(summary = "批量抽取",
            description = "整批恒返回 200（部分失败是正常结果），逐条看 data.results[].success 与 failureCode；"
                    + "份数超过 app.extraction.batch-max-size 上限时整批直接 400，不做部分抽取。",
            responses = @io.swagger.v3.oas.annotations.responses.ApiResponse(
                    responseCode = "200",
                    content = @Content(schema = @Schema(implementation = BatchExtractResponseDoc.class))))
    @PostMapping("/batch")
    public ApiResponse<Map<String, Object>> batchExtract(@RequestBody Map<String, List<Long>> request) {
        List<Long> documentIds = request.get("documentIds");
        if (documentIds == null || documentIds.isEmpty()) {
            return ApiResponse.error(400, "文档ID列表不能为空");
        }
        if (documentIds.size() > batchMaxSize) {
            return ApiResponse.error(400, "批量抽取一次最多 " + batchMaxSize + " 份，本次传了 " + documentIds.size()
                    + " 份；抽取是同步串行的，请分批提交（上限可用 app.extraction.batch-max-size 调整）");
        }

        log.info("批量抽取, 文档数量: {}", documentIds.size());

        int successCount = 0;
        int failedCount = 0;
        List<Map<String, Object>> results = new java.util.ArrayList<>();

        for (Long documentId : documentIds) {
            try {
                ExtractionService.ExtractionResult result = extractionService.extract(documentId);
                Map<String, Object> item = new HashMap<>();
                item.put("documentId", documentId);
                item.put("success", result.isSuccess());
                item.put("durationMs", result.getDurationMs());
                item.put("retryCount", result.getRetryCount());
                item.put("errorMessage", result.getErrorMessage());
                if (result.getFailureCode() != null) {
                    // 批量接口整体还是 200（部分失败是正常结果），但每条带上类别码，前端能按类分组
                    item.put("failureCode", result.getFailureCode().name());
                }
                results.add(item);

                if (result.isSuccess()) {
                    successCount++;
                } else {
                    failedCount++;
                }
            } catch (Exception e) {
                // 一份失败不影响其余，但异常原文可能带服务器路径或模型返回的病历内容，只进日志不进响应
                log.error("批量抽取异常, 文档ID: {}", documentId, e);
                Map<String, Object> item = new HashMap<>();
                item.put("documentId", documentId);
                item.put("success", false);
                item.put("errorMessage", "抽取异常，详细原因见服务端日志（" + e.getClass().getSimpleName() + "）");
                item.put("failureCode", ExtractionFailureCode.UNEXPECTED.name());
                results.add(item);
                failedCount++;
            }
        }

        Map<String, Object> response = new HashMap<>();
        response.put("totalCount", documentIds.size());
        response.put("successCount", successCount);
        response.put("failedCount", failedCount);
        response.put("results", results);

        return ApiResponse.success("批量抽取完成", response);
    }

    /**
     * 获取抽取状态
     * GET /api/extraction/{documentId}/status
     */
    @Operation(summary = "获取抽取状态",
            description = "只给轮询用：状态看 data.extractStatus，抽取结果本身不在这个接口里，走 GET /api/extraction/{documentId}/result。",
            responses = {
                    @io.swagger.v3.oas.annotations.responses.ApiResponse(
                            responseCode = "200",
                            content = @Content(schema = @Schema(implementation = ExtractionStatusResponseDoc.class))),
                    @io.swagger.v3.oas.annotations.responses.ApiResponse(
                            responseCode = "404",
                            description = "文档不存在：data 为 null，message 是「文档不存在」")
            })
    @GetMapping("/{documentId}/status")
    public ApiResponse<Map<String, Object>> getStatus(@PathVariable Long documentId) {
        Optional<Document> docOpt = documentService.getById(documentId);
        if (docOpt.isEmpty()) {
            return ApiResponse.error(404, "文档不存在");
        }

        Document document = docOpt.get();
        Map<String, Object> status = new HashMap<>();
        status.put("documentId", document.getId());
        status.put("fileName", document.getFileName());
        status.put("extractStatus", document.getExtractStatus());
        status.put("confidenceScore", document.getConfidenceScore());
        status.put("errorMessage", document.getErrorMessage());
        status.put("updatedAt", document.getUpdatedAt());

        return ApiResponse.success(status);
    }
}
