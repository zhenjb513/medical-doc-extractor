package com.hospital.extractor.controller;

import com.hospital.extractor.dto.ApiResponse;
import com.hospital.extractor.dto.EvaluationSummaryResponseDoc;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import com.hospital.extractor.entity.EvaluationResult;
import com.hospital.extractor.repository.EvaluationResultRepository;
import com.hospital.extractor.service.EvaluationService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 评估控制器
 * 提供单文档评估、批量评估、分组统计等API接口
 */
@Slf4j
@RestController
@RequestMapping("/api/evaluation")
public class EvaluationController {

    @Autowired
    private EvaluationService evaluationService;

    @Autowired
    private EvaluationResultRepository evaluationResultRepository;

    /**
     * 评估单个文档
     * POST /api/evaluation/{documentId}/evaluate
     */
    @PostMapping("/{documentId}/evaluate")
    public ApiResponse<EvaluationResult> evaluateSingle(@PathVariable Long documentId) {
        log.info("评估单个文档, 文档ID: {}", documentId);

        EvaluationResult result = evaluationService.evaluateSingle(documentId);
        if (result == null) {
            // 请求已受理、只是这份文档当前评测不了（未抽取成功/缺标准答案），所以给 4xx 而不是 500
            return ApiResponse.error(400, "评估失败：文档未抽取完成或未找到ground truth");
        }

        return ApiResponse.success("评估成功", result);
    }

    /**
     * 批量评估所有已完成抽取的文档
     * POST /api/evaluation/batch
     */
    @PostMapping("/batch")
    public ApiResponse<EvaluationService.BatchReport> evaluateBatch() {
        log.info("开始批量评估");

        EvaluationService.BatchReport report = evaluationService.evaluateAll();

        return ApiResponse.success("批量评估完成", report);
    }

    /**
     * 获取评估历史记录
     * GET /api/evaluation/history?page=0&size=10
     */
    @GetMapping("/history")
    public ApiResponse<Map<String, Object>> getHistory(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {

        log.info("查询评估历史: page={}, size={}", page, size);

        org.springframework.data.domain.Pageable pageable =
                org.springframework.data.domain.PageRequest.of(page, size);
        org.springframework.data.domain.Page<EvaluationResult> pageResult =
                evaluationResultRepository.findAll(pageable);

        Map<String, Object> result = new HashMap<>();
        result.put("content", pageResult.getContent());
        result.put("totalElements", pageResult.getTotalElements());
        result.put("totalPages", pageResult.getTotalPages());

        return ApiResponse.success(result);
    }

    /**
     * 按文档ID查询评估结果
     * GET /api/evaluation/document/{documentId}
     */
    @GetMapping("/document/{documentId}")
    public ApiResponse<List<EvaluationResult>> getByDocumentId(@PathVariable Long documentId) {
        log.info("查询文档评估结果, 文档ID: {}", documentId);

        List<EvaluationResult> results = evaluationResultRepository
                .findByDocumentIdOrderByCreatedAtDesc(documentId);

        return ApiResponse.success(results);
    }

    /**
     * 按批次ID查询评估结果
     * GET /api/evaluation/batch/{batchId}
     */
    @GetMapping("/batch/{batchId}")
    public ApiResponse<List<EvaluationResult>> getByBatchId(@PathVariable String batchId) {
        log.info("查询批次评估结果, 批次ID: {}", batchId);

        List<EvaluationResult> results = evaluationResultRepository
                .findByEvalBatchIdOrderByCreatedAtDesc(batchId);

        return ApiResponse.success(results);
    }

    /**
     * 获取评估汇总统计（整体平均 + 按文档类型分组）
     * GET /api/evaluation/summary            默认：最新一轮评估
     * GET /api/evaluation/summary?batch=xxx  指定批次
     * GET /api/evaluation/summary?batch=all  库里所有批次混算——数字不再对应任何一次完整评估，
     *                                        要对外引用就别用这条
     */
    // io.swagger 那个 ApiResponse 和本项目的 ApiResponse 重名，所以只能写全限定名
    @Operation(summary = "评估汇总",
            description = "三个口径：不带 batch=最新一轮；batch=xxx=指定批次；batch=all=所有批次混算，"
                    + "混算的数字不再对应任何一次完整评估，别对外引用。没有评估记录时仍是 200，只有 scope/evalBatchId/batchCount/totalEvaluations 四个键。",
            responses = @io.swagger.v3.oas.annotations.responses.ApiResponse(
                    responseCode = "200",
                    content = @Content(schema = @Schema(implementation = EvaluationSummaryResponseDoc.class))))
    @GetMapping("/summary")
    public ApiResponse<Map<String, Object>> getSummary(
            @RequestParam(value = "batch", required = false) String batch) {

        String scope;
        String batchId;
        List<EvaluationResult> results;

        if ("all".equalsIgnoreCase(batch)) {
            scope = "all";
            batchId = null;
            results = evaluationResultRepository.findAll();
        } else if (batch != null && !batch.isBlank()) {
            scope = "batch";
            batchId = batch.trim();
            results = evaluationResultRepository.findByEvalBatchIdOrderByCreatedAtDesc(batchId);
        } else {
            scope = "latest";
            EvaluationResult newest = evaluationResultRepository.findFirstByOrderByCreatedAtDescIdDesc();
            batchId = newest == null ? null : newest.getEvalBatchId();
            results = batchId == null ? List.of()
                    : evaluationResultRepository.findByEvalBatchIdOrderByCreatedAtDesc(batchId);
        }

        log.info("获取评估汇总统计: scope={}, batch={}, 命中 {} 条", scope, batchId, results.size());

        Map<String, Object> summary = new HashMap<>();
        summary.put("scope", scope);
        summary.put("evalBatchId", batchId);
        summary.put("batchCount", evaluationResultRepository.countEvalBatches());
        summary.put("totalEvaluations", results.size());

        if (results.isEmpty()) {
            return ApiResponse.success(summary);
        }

        // 整体平均走 EvaluationService.summarize：某项在这份文档上没评（库里是 NULL）
        // 就不参与平均，也不再被当成 0 拉低总数
        EvaluationService.GroupMetrics overall = evaluationService.summarize(results);
        summary.put("avgFieldRecall", overall.getAvgFieldRecall());
        summary.put("avgFieldPrecision", overall.getAvgFieldPrecision());
        summary.put("avgF1Score", overall.getAvgF1Score());
        summary.put("avgNumericAccuracy", overall.getAvgNumericAccuracy());
        summary.put("avgAbnormalAccuracy", overall.getAvgAbnormalAccuracy());
        summary.put("avgDiagnosisMatchRate", overall.getAvgDiagnosisMatchRate());
        summary.put("avgMedicationMatchRate", overall.getAvgMedicationMatchRate());
        // 每个平均数由几份文档贡献，避免"7 份文档的平均"被读成"7 份都在评这项"
        summary.put("metricSampleCount", overall.getMetricSampleCount());

        // 按文档类型分组
        Map<String, List<EvaluationResult>> byType = results.stream()
                .filter(r -> r.getDocCategory() != null)
                .collect(java.util.stream.Collectors.groupingBy(EvaluationResult::getDocCategory));

        Map<String, Map<String, Object>> typeStats = new HashMap<>();
        for (Map.Entry<String, List<EvaluationResult>> entry : byType.entrySet()) {
            EvaluationService.GroupMetrics group = evaluationService.summarize(entry.getValue());
            Map<String, Object> stats = new HashMap<>();
            stats.put("sampleCount", entry.getValue().size());
            stats.put("avgF1", group.getAvgF1Score());
            stats.put("avgRecall", group.getAvgFieldRecall());
            stats.put("avgPrecision", group.getAvgFieldPrecision());
            stats.put("metricSampleCount", group.getMetricSampleCount());
            typeStats.put(entry.getKey(), stats);
        }
        summary.put("byDocType", typeStats);

        return ApiResponse.success(summary);
    }
}