package com.hospital.extractor.controller;

import com.hospital.extractor.dto.ApiResponse;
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
            return ApiResponse.error("评估失败：文档未抽取完成或未找到ground truth");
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
     * 获取评估汇总统计（按格式分组、按类型分组）
     * GET /api/evaluation/summary
     */
    @GetMapping("/summary")
    public ApiResponse<Map<String, Object>> getSummary() {
        log.info("获取评估汇总统计");

        List<EvaluationResult> allResults = evaluationResultRepository.findAll();

        Map<String, Object> summary = new HashMap<>();
        summary.put("totalEvaluations", allResults.size());

        if (allResults.isEmpty()) {
            return ApiResponse.success(summary);
        }

        // 计算整体平均
        summary.put("avgFieldRecall", allResults.stream().mapToDouble(r -> r.getFieldRecall() != null ? r.getFieldRecall().doubleValue() : 0).average().orElse(0));
        summary.put("avgFieldPrecision", allResults.stream().mapToDouble(r -> r.getFieldPrecision() != null ? r.getFieldPrecision().doubleValue() : 0).average().orElse(0));
        summary.put("avgF1Score", allResults.stream().mapToDouble(r -> r.getF1Score() != null ? r.getF1Score().doubleValue() : 0).average().orElse(0));
        summary.put("avgNumericAccuracy", allResults.stream().mapToDouble(r -> r.getNumericAccuracy() != null ? r.getNumericAccuracy().doubleValue() : 0).average().orElse(0));
        summary.put("avgAbnormalAccuracy", allResults.stream().mapToDouble(r -> r.getAbnormalAccuracy() != null ? r.getAbnormalAccuracy().doubleValue() : 0).average().orElse(0));
        summary.put("avgDiagnosisMatchRate", allResults.stream().mapToDouble(r -> r.getDiagnosisMatchRate() != null ? r.getDiagnosisMatchRate().doubleValue() : 0).average().orElse(0));
        summary.put("avgMedicationMatchRate", allResults.stream().mapToDouble(r -> r.getMedicationMatchRate() != null ? r.getMedicationMatchRate().doubleValue() : 0).average().orElse(0));

        // 按文档类型分组
        Map<String, List<EvaluationResult>> byType = allResults.stream()
                .filter(r -> r.getDocCategory() != null)
                .collect(java.util.stream.Collectors.groupingBy(EvaluationResult::getDocCategory));

        Map<String, Map<String, Object>> typeStats = new HashMap<>();
        for (Map.Entry<String, List<EvaluationResult>> entry : byType.entrySet()) {
            Map<String, Object> stats = new HashMap<>();
            stats.put("sampleCount", entry.getValue().size());
            stats.put("avgF1", entry.getValue().stream().mapToDouble(r -> r.getF1Score() != null ? r.getF1Score().doubleValue() : 0).average().orElse(0));
            stats.put("avgRecall", entry.getValue().stream().mapToDouble(r -> r.getFieldRecall() != null ? r.getFieldRecall().doubleValue() : 0).average().orElse(0));
            stats.put("avgPrecision", entry.getValue().stream().mapToDouble(r -> r.getFieldPrecision() != null ? r.getFieldPrecision().doubleValue() : 0).average().orElse(0));
            typeStats.put(entry.getKey(), stats);
        }
        summary.put("byDocType", typeStats);

        return ApiResponse.success(summary);
    }
}