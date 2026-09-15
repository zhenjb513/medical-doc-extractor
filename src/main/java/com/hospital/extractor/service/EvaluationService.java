package com.hospital.extractor.service;

import com.hospital.extractor.entity.Document;
import com.hospital.extractor.entity.EvaluationResult;
import com.hospital.extractor.repository.DocumentRepository;
import com.hospital.extractor.repository.EvaluationResultRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 评估服务
 * 对比抽取结果与标准答案，计算多维度评估指标
 * 支持按文件格式、文档类型分组统计
 */
@Slf4j
@Service
public class EvaluationService {

    @Autowired
    private DocumentRepository documentRepository;

    @Autowired
    private EvaluationResultRepository evaluationResultRepository;

    @Autowired
    private GroundTruthLoader groundTruthLoader;

    /**
     * 评估单个文档
     *
     * @param documentId 文档ID
     * @return 评估结果
     */
    public EvaluationResult evaluateSingle(Long documentId) {
        Optional<Document> docOpt = documentRepository.findById(documentId);
        if (docOpt.isEmpty()) {
            log.error("文档不存在: {}", documentId);
            return null;
        }

        Document document = docOpt.get();

        // 检查是否已抽取完成
        if (!"COMPLETED".equals(document.getExtractStatus())) {
            log.warn("文档未完成抽取，无法评估: {}, 状态: {}", documentId, document.getExtractStatus());
            return null;
        }

        // 加载ground truth
        Map<String, Object> groundTruth = groundTruthLoader.loadByFileName(document.getFileName());
        if (groundTruth == null) {
            log.warn("未找到ground truth: {}", document.getFileName());
            return null;
        }

        // 获取抽取结果
        Map<String, Object> extractedResult = document.getExtractResult();
        if (extractedResult == null) {
            log.warn("抽取结果为空: {}", documentId);
            return null;
        }

        // 计算评估指标
        Metrics metrics = calculateMetrics(extractedResult, groundTruth);

        // 保存评估结果
        EvaluationResult result = new EvaluationResult();
        result.setEvalBatchId(UUID.randomUUID().toString().substring(0, 8));
        result.setDocumentId(documentId);
        result.setDocumentName(document.getFileName());
        result.setDocCategory(document.getDocCategory());
        result.setFieldRecall(BigDecimal.valueOf(metrics.fieldRecall));
        result.setFieldPrecision(BigDecimal.valueOf(metrics.fieldPrecision));
        result.setF1Score(BigDecimal.valueOf(metrics.f1Score));
        result.setNumericAccuracy(BigDecimal.valueOf(metrics.numericAccuracy));
        result.setAbnormalAccuracy(BigDecimal.valueOf(metrics.abnormalAccuracy));
        result.setDiagnosisMatchRate(BigDecimal.valueOf(metrics.diagnosisMatchRate));
        result.setMedicationMatchRate(BigDecimal.valueOf(metrics.medicationMatchRate));
        result.setTotalFields(metrics.totalFields);
        result.setMatchedFields(metrics.matchedFields);
        result.setErrorFields(metrics.errorFields);
        result.setCreatedAt(LocalDateTime.now());

        evaluationResultRepository.save(result);
        log.info("评估完成: {}, 召回率: {}, 精确率: {}, F1: {}",
                document.getFileName(), metrics.fieldRecall, metrics.fieldPrecision, metrics.f1Score);

        return result;
    }

    /**
     * 批量评估所有已抽取完成的文档
     *
     * @return 批量评估报告
     */
    public BatchReport evaluateAll() {
        List<Document> completedDocs = documentRepository.findByExtractStatus("COMPLETED");
        log.info("开始批量评估，共 {} 份已完成抽取的文档", completedDocs.size());

        List<EvaluationResult> results = new ArrayList<>();
        int successCount = 0;
        int skipCount = 0;

        for (Document doc : completedDocs) {
            EvaluationResult result = evaluateSingle(doc.getId());
            if (result != null) {
                results.add(result);
                successCount++;
            } else {
                skipCount++;
            }
        }

        // 生成汇总报告
        BatchReport report = new BatchReport();
        report.setTotalDocuments(completedDocs.size());
        report.setEvaluatedDocuments(successCount);
        report.setSkippedDocuments(skipCount);
        report.setOverallMetrics(calculateAverageMetrics(results));
        report.setGroupByFileFormat(groupByFileFormat(results, completedDocs));
        report.setGroupByDocType(groupByDocType(results));
        report.setCrossGroup(crossGroup(results, completedDocs));
        report.setDetails(results);

        log.info("批量评估完成: 评估{}份, 跳过{}份", successCount, skipCount);
        return report;
    }

    /**
     * 计算单个文档的评估指标
     */
    private Metrics calculateMetrics(Map<String, Object> extracted, Map<String, Object> groundTruth) {
        Metrics metrics = new Metrics();
        List<String> errorFields = new ArrayList<>();

        // 1. 字段级评估：比较顶层字段
        int totalFields = 0;
        int matchedFields = 0;

        for (Map.Entry<String, Object> gtEntry : groundTruth.entrySet()) {
            String key = gtEntry.getKey();
            Object gtValue = gtEntry.getValue();

            // 跳过document_type字段（元数据）
            if ("document_type".equals(key)) continue;

            totalFields++;

            Object extValue = extracted.get(key);
            if (extValue == null) {
                errorFields.add(key + ": 缺失");
                continue;
            }

            // 比较字段值
            if (compareValue(extValue, gtValue)) {
                matchedFields++;
            } else {
                errorFields.add(key + ": 不匹配");
            }
        }

        metrics.totalFields = totalFields;
        metrics.matchedFields = matchedFields;
        metrics.fieldRecall = totalFields > 0 ? (double) matchedFields / totalFields : 0;
        metrics.fieldPrecision = calculatePrecision(extracted, groundTruth);
        metrics.f1Score = calculateF1(metrics.fieldRecall, metrics.fieldPrecision);

        // 2. 数值准确率：比较数值型字段（检验报告中的数值）
        metrics.numericAccuracy = calculateNumericAccuracy(extracted, groundTruth);

        // 3. 异常识别准确率：比较异常标志
        metrics.abnormalAccuracy = calculateAbnormalAccuracy(extracted, groundTruth);

        // 4. 诊断匹配率：比较诊断列表
        metrics.diagnosisMatchRate = calculateDiagnosisMatchRate(extracted, groundTruth);

        // 5. 用药匹配率：比较用药列表
        metrics.medicationMatchRate = calculateMedicationMatchRate(extracted, groundTruth);

        metrics.errorFields = errorFields;
        return metrics;
    }

    /**
     * 比较两个值是否匹配
     */
    @SuppressWarnings("unchecked")
    private boolean compareValue(Object extValue, Object gtValue) {
        if (extValue == null && gtValue == null) return true;
        if (extValue == null || gtValue == null) return false;

        // 字符串比较（去除空白）
        if (extValue instanceof String && gtValue instanceof String) {
            return ((String) extValue).trim().equals(((String) gtValue).trim());
        }

        // 数字比较
        if (extValue instanceof Number && gtValue instanceof Number) {
            return Double.compare(((Number) extValue).doubleValue(), ((Number) gtValue).doubleValue()) == 0;
        }

        // Map比较（递归）
        if (extValue instanceof Map && gtValue instanceof Map) {
            Map<String, Object> extMap = (Map<String, Object>) extValue;
            Map<String, Object> gtMap = (Map<String, Object>) gtValue;
            int total = gtMap.size();
            int matched = 0;
            for (Map.Entry<String, Object> entry : gtMap.entrySet()) {
                if (compareValue(extMap.get(entry.getKey()), entry.getValue())) {
                    matched++;
                }
            }
            return matched >= total * 0.8; // 80%子字段匹配即认为匹配
        }

        // List比较
        if (extValue instanceof List && gtValue instanceof List) {
            List<Object> extList = (List<Object>) extValue;
            List<Object> gtList = (List<Object>) gtValue;
            int gtSize = gtList.size();
            int matched = 0;
            for (Object gtItem : gtList) {
                for (Object extItem : extList) {
                    if (compareValue(extItem, gtItem)) {
                        matched++;
                        break;
                    }
                }
            }
            return matched >= gtSize * 0.8; // 80%匹配率
        }

        // 默认用toString比较
        return extValue.toString().trim().equals(gtValue.toString().trim());
    }

    /**
     * 计算精确率
     */
    private double calculatePrecision(Map<String, Object> extracted, Map<String, Object> groundTruth) {
        int extFields = extracted.size();
        int matchedFields = 0;

        for (Map.Entry<String, Object> extEntry : extracted.entrySet()) {
            String key = extEntry.getKey();
            if ("document_type".equals(key)) continue;

            if (groundTruth.containsKey(key)) {
                if (compareValue(extEntry.getValue(), groundTruth.get(key))) {
                    matchedFields++;
                }
            }
        }

        return extFields > 0 ? (double) matchedFields / extFields : 0;
    }

    /**
     * 计算F1值
     */
    private double calculateF1(double recall, double precision) {
        if (recall + precision == 0) return 0;
        return 2 * recall * precision / (recall + precision);
    }

    /**
     * 计算数值准确率
     * 比较检验报告中的数值型结果
     */
    @SuppressWarnings("unchecked")
    private double calculateNumericAccuracy(Map<String, Object> extracted, Map<String, Object> groundTruth) {
        // 查找检验项目列表
        List<Map<String, Object>> extItems = findLabItems(extracted);
        List<Map<String, Object>> gtItems = findLabItems(groundTruth);

        if (gtItems.isEmpty()) {
            return 1.0; // 没有数值字段，默认100%
        }

        int matched = 0;
        for (Map<String, Object> gtItem : gtItems) {
            String itemName = (String) gtItem.get("itemName");
            String gtValue = (String) gtItem.get("result");

            for (Map<String, Object> extItem : extItems) {
                String extName = (String) extItem.get("itemName");
                if (itemName != null && itemName.equals(extName)) {
                    String extValue = (String) extItem.get("result");
                    if (extractNumber(extValue).equals(extractNumber(gtValue))) {
                        matched++;
                    }
                    break;
                }
            }
        }

        return (double) matched / gtItems.size();
    }

    /**
     * 计算异常识别准确率
     */
    @SuppressWarnings("unchecked")
    private double calculateAbnormalAccuracy(Map<String, Object> extracted, Map<String, Object> groundTruth) {
        List<Map<String, Object>> extItems = findLabItems(extracted);
        List<Map<String, Object>> gtItems = findLabItems(groundTruth);

        if (gtItems.isEmpty()) {
            return 1.0;
        }

        int matched = 0;
        int total = 0;

        for (Map<String, Object> gtItem : gtItems) {
            String itemName = (String) gtItem.get("itemName");
            String gtFlag = (String) gtItem.get("flag");
            boolean gtAbnormal = gtFlag != null && (gtFlag.contains("↑") || gtFlag.contains("↓") || "H".equals(gtFlag) || "L".equals(gtFlag));

            for (Map<String, Object> extItem : extItems) {
                String extName = (String) extItem.get("itemName");
                if (itemName != null && itemName.equals(extName)) {
                    total++;
                    String extFlag = (String) extItem.get("flag");
                    boolean extAbnormal = extFlag != null && (extFlag.contains("↑") || extFlag.contains("↓") || "H".equals(extFlag) || "L".equals(extFlag));
                    if (gtAbnormal == extAbnormal) {
                        matched++;
                    }
                    break;
                }
            }
        }

        return total > 0 ? (double) matched / total : 1.0;
    }

    /**
     * 计算诊断匹配率
     */
    private double calculateDiagnosisMatchRate(Map<String, Object> extracted, Map<String, Object> groundTruth) {
        List<String> gtDiagnosis = getDiagnosisList(groundTruth);
        List<String> extDiagnosis = getDiagnosisList(extracted);

        if (gtDiagnosis.isEmpty()) {
            return 1.0;
        }

        int matched = 0;
        for (String gtDiag : gtDiagnosis) {
            for (String extDiag : extDiagnosis) {
                if (fuzzyMatch(gtDiag, extDiag)) {
                    matched++;
                    break;
                }
            }
        }

        return (double) matched / gtDiagnosis.size();
    }

    /**
     * 计算用药匹配率
     */
    @SuppressWarnings("unchecked")
    private double calculateMedicationMatchRate(Map<String, Object> extracted, Map<String, Object> groundTruth) {
        List<Map<String, Object>> gtMeds = getMedicationList(groundTruth);
        List<Map<String, Object>> extMeds = getMedicationList(extracted);

        if (gtMeds.isEmpty()) {
            return 1.0;
        }

        int matched = 0;
        for (Map<String, Object> gtMed : gtMeds) {
            String gtName = (String) gtMed.get("name");
            for (Map<String, Object> extMed : extMeds) {
                String extName = (String) extMed.get("name");
                if (gtName != null && fuzzyMatch(gtName, extName)) {
                    matched++;
                    break;
                }
            }
        }

        return (double) matched / gtMeds.size();
    }

    // ========== 辅助方法 ==========

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> findLabItems(Map<String, Object> data) {
        // 尝试从不同字段名查找检验项目列表
        String[] possibleKeys = {"labItems", "testItems", "items", "labResults", "results"};
        for (String key : possibleKeys) {
            Object value = data.get(key);
            if (value instanceof List) {
                return (List<Map<String, Object>>) value;
            }
        }
        return Collections.emptyList();
    }

    @SuppressWarnings("unchecked")
    private List<String> getDiagnosisList(Map<String, Object> data) {
        String[] possibleKeys = {"admission_diagnosis", "discharge_diagnosis", "diagnosis", "preoperative_diagnosis", "postoperative_diagnosis"};
        List<String> result = new ArrayList<>();
        for (String key : possibleKeys) {
            Object value = data.get(key);
            if (value instanceof List) {
                for (Object item : (List<Object>) value) {
                    result.add(item.toString());
                }
            }
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> getMedicationList(Map<String, Object> data) {
        String[] possibleKeys = {"discharge_medications", "medications", "medicationList", "intraoperative_medications"};
        for (String key : possibleKeys) {
            Object value = data.get(key);
            if (value instanceof List) {
                return (List<Map<String, Object>>) value;
            }
        }
        return Collections.emptyList();
    }

    private String extractNumber(String value) {
        if (value == null) return "";
        // 提取数字部分
        return value.replaceAll("[^0-9.\\-]", "");
    }

    private boolean fuzzyMatch(String s1, String s2) {
        if (s1 == null || s2 == null) return false;
        s1 = s1.replaceAll("\\s+", "");
        s2 = s2.replaceAll("\\s+", "");
        return s1.contains(s2) || s2.contains(s1);
    }

    // ========== 分组统计 ==========

    /**
     * 按文件格式分组统计
     */
    private Map<String, GroupMetrics> groupByFileFormat(List<EvaluationResult> results, List<Document> docs) {
        Map<String, List<EvaluationResult>> byFormat = new HashMap<>();

        for (EvaluationResult r : results) {
            Document doc = docs.stream().filter(d -> d.getId().equals(r.getDocumentId())).findFirst().orElse(null);
            if (doc != null) {
                String format = doc.getFileType();
                byFormat.computeIfAbsent(format, k -> new ArrayList<>()).add(r);
            }
        }

        Map<String, GroupMetrics> result = new HashMap<>();
        for (Map.Entry<String, List<EvaluationResult>> entry : byFormat.entrySet()) {
            result.put(entry.getKey(), calculateGroupMetrics(entry.getValue()));
        }
        return result;
    }

    /**
     * 按文档类型分组统计
     */
    private Map<String, GroupMetrics> groupByDocType(List<EvaluationResult> results) {
        Map<String, List<EvaluationResult>> byType = results.stream()
                .filter(r -> r.getDocCategory() != null)
                .collect(Collectors.groupingBy(EvaluationResult::getDocCategory));

        Map<String, GroupMetrics> result = new HashMap<>();
        for (Map.Entry<String, List<EvaluationResult>> entry : byType.entrySet()) {
            result.put(entry.getKey(), calculateGroupMetrics(entry.getValue()));
        }
        return result;
    }

    /**
     * 交叉分组统计（格式 × 文档类型）
     */
    private Map<String, GroupMetrics> crossGroup(List<EvaluationResult> results, List<Document> docs) {
        Map<String, List<EvaluationResult>> cross = new HashMap<>();

        for (EvaluationResult r : results) {
            Document doc = docs.stream().filter(d -> d.getId().equals(r.getDocumentId())).findFirst().orElse(null);
            if (doc != null && r.getDocCategory() != null) {
                String key = doc.getFileType() + " × " + r.getDocCategory();
                cross.computeIfAbsent(key, k -> new ArrayList<>()).add(r);
            }
        }

        Map<String, GroupMetrics> result = new HashMap<>();
        for (Map.Entry<String, List<EvaluationResult>> entry : cross.entrySet()) {
            result.put(entry.getKey(), calculateGroupMetrics(entry.getValue()));
        }
        return result;
    }

    /**
     * 计算整体平均指标
     */
    private GroupMetrics calculateAverageMetrics(List<EvaluationResult> results) {
        return calculateGroupMetrics(results);
    }

    /**
     * 计算一组文档的平均指标
     */
    private GroupMetrics calculateGroupMetrics(List<EvaluationResult> results) {
        GroupMetrics gm = new GroupMetrics();
        gm.sampleCount = results.size();

        if (results.isEmpty()) return gm;

        gm.avgFieldRecall = results.stream().mapToDouble(r -> r.getFieldRecall() != null ? r.getFieldRecall().doubleValue() : 0).average().orElse(0);
        gm.avgFieldPrecision = results.stream().mapToDouble(r -> r.getFieldPrecision() != null ? r.getFieldPrecision().doubleValue() : 0).average().orElse(0);
        gm.avgF1Score = results.stream().mapToDouble(r -> r.getF1Score() != null ? r.getF1Score().doubleValue() : 0).average().orElse(0);
        gm.avgNumericAccuracy = results.stream().mapToDouble(r -> r.getNumericAccuracy() != null ? r.getNumericAccuracy().doubleValue() : 0).average().orElse(0);
        gm.avgAbnormalAccuracy = results.stream().mapToDouble(r -> r.getAbnormalAccuracy() != null ? r.getAbnormalAccuracy().doubleValue() : 0).average().orElse(0);
        gm.avgDiagnosisMatchRate = results.stream().mapToDouble(r -> r.getDiagnosisMatchRate() != null ? r.getDiagnosisMatchRate().doubleValue() : 0).average().orElse(0);
        gm.avgMedicationMatchRate = results.stream().mapToDouble(r -> r.getMedicationMatchRate() != null ? r.getMedicationMatchRate().doubleValue() : 0).average().orElse(0);

        return gm;
    }

    // ========== 内部类 ==========

    private static class Metrics {
        double fieldRecall;
        double fieldPrecision;
        double f1Score;
        double numericAccuracy;
        double abnormalAccuracy;
        double diagnosisMatchRate;
        double medicationMatchRate;
        int totalFields;
        int matchedFields;
        List<String> errorFields;
    }

    @lombok.Data
    public static class GroupMetrics {
        private int sampleCount;
        private double avgFieldRecall;
        private double avgFieldPrecision;
        private double avgF1Score;
        private double avgNumericAccuracy;
        private double avgAbnormalAccuracy;
        private double avgDiagnosisMatchRate;
        private double avgMedicationMatchRate;
    }

    @lombok.Data
    public static class BatchReport {
        private int totalDocuments;
        private int evaluatedDocuments;
        private int skippedDocuments;
        private GroupMetrics overallMetrics;
        private Map<String, GroupMetrics> groupByFileFormat;
        private Map<String, GroupMetrics> groupByDocType;
        private Map<String, GroupMetrics> crossGroup;
        private List<EvaluationResult> details;
    }
}