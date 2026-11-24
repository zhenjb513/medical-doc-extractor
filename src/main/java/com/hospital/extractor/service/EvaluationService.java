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
import java.util.function.Function;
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
        result.setFieldRecall(toDecimal(metrics.fieldRecall));
        result.setFieldPrecision(toDecimal(metrics.fieldPrecision));
        result.setF1Score(toDecimal(metrics.f1Score));
        result.setNumericAccuracy(toDecimal(metrics.numericAccuracy));
        result.setAbnormalAccuracy(toDecimal(metrics.abnormalAccuracy));
        result.setDiagnosisMatchRate(toDecimal(metrics.diagnosisMatchRate));
        result.setMedicationMatchRate(toDecimal(metrics.medicationMatchRate));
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
     * 一组评估结果的平均指标。
     * 给 /api/evaluation/summary 用，口径和批量报告里的 overallMetrics 完全一致，
     * 免得两处各写一套平均（原来控制器那份把 N/A 当 0 算）。
     */
    public GroupMetrics summarize(List<EvaluationResult> results) {
        return calculateGroupMetrics(results);
    }

    /**
     * 计算单个文档的评估指标
     */
    private Metrics calculateMetrics(Map<String, Object> extracted, Map<String, Object> groundTruth) {
        Metrics metrics = new Metrics();
        List<String> errorFields = new ArrayList<>();

        // 构建模糊匹配的key映射
        Map<String, String> fuzzyKeyMap = buildFuzzyKeyMap(extracted.keySet());

        // 1. 字段级评估：比较顶层字段
        int totalFields = 0;
        int matchedFields = 0;

        for (Map.Entry<String, Object> gtEntry : groundTruth.entrySet()) {
            String key = gtEntry.getKey();
            Object gtValue = gtEntry.getValue();

            // 跳过document_type字段（元数据）
            if ("document_type".equals(key)) continue;

            totalFields++;

            // 先精确匹配，找不到再模糊匹配
            Object extValue = extracted.get(key);
            if (extValue == null) {
                String fuzzyKey = fuzzyKeyMap.get(normalizeKey(key));
                if (fuzzyKey != null) {
                    extValue = extracted.get(fuzzyKey);
                }
            }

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
        metrics.fieldRecall = totalFields > 0 ? (double) matchedFields / totalFields : null;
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
            String extStr = ((String) extValue).trim();
            String gtStr = ((String) gtValue).trim();

            // 检查是否是@{key=value; key=value}格式的字符串Map
            if (extStr.startsWith("@{") && gtStr.startsWith("{")) {
                // 尝试解析字符串Map
                Map<String, Object> extMap = parseStringMap(extStr);
                Map<String, Object> gtMap = parseStringMap(gtStr);
                if (!extMap.isEmpty() && !gtMap.isEmpty()) {
                    return compareMap(extMap, gtMap);
                }
            }

            // 所有字符串都使用相似度匹配，60%以上即认为匹配
            return calculateSimilarity(extStr, gtStr) >= 0.6;
        }

        // 如果extValue是字符串形式的Map，而gtValue是Map，尝试解析
        if (extValue instanceof String && gtValue instanceof Map) {
            String extStr = ((String) extValue).trim();
            if (extStr.startsWith("@{") || extStr.startsWith("{")) {
                Map<String, Object> extMap = parseStringMap(extStr);
                if (!extMap.isEmpty()) {
                    return compareMap(extMap, (Map<String, Object>) gtValue);
                }
            }
        }

        // 数字比较
        if (extValue instanceof Number && gtValue instanceof Number) {
            return Double.compare(((Number) extValue).doubleValue(), ((Number) gtValue).doubleValue()) == 0;
        }

        // Map比较（递归）
        if (extValue instanceof Map && gtValue instanceof Map) {
            return compareMap((Map<String, Object>) extValue, (Map<String, Object>) gtValue);
        }

        // List比较
        if (extValue instanceof List && gtValue instanceof List) {
            List<Object> extList = (List<Object>) extValue;
            List<Object> gtList = (List<Object>) gtValue;
            int gtSize = gtList.size();
            int matched = 0;

            // 把所有extList元素合并成一个大字符串，用于宽松匹配
            String allExt = extList.stream()
                    .map(Object::toString)
                    .reduce("", (a, b) -> a + " " + b);

            for (Object gtItem : gtList) {
                boolean found = false;
                // 先逐个元素精确/模糊匹配
                for (Object extItem : extList) {
                    if (compareValue(extItem, gtItem)) {
                        found = true;
                        break;
                    }
                }
                // 如果没匹配到，检查是否被合并到某个元素中
                if (!found) {
                    String gtStr = gtItem.toString().trim();
                    // 检查是否是子串
                    if (allExt.contains(gtStr)) {
                        found = true;
                    } else {
                        // 去掉括号内容后再匹配
                        String gtSimple = gtStr.replaceAll("（.*?）", "").replaceAll("\\(.*?\\)", "").trim();
                        if (!gtSimple.isEmpty() && allExt.contains(gtSimple)) {
                            found = true;
                        }
                    }
                }
                if (found) matched++;
            }
            return matched >= gtSize * 0.7; // 70%匹配率
        }

        // 默认用toString比较
        return extValue.toString().trim().equals(gtValue.toString().trim());
    }

    /**
     * 比较两个Map，80%子字段匹配即认为匹配
     */
    private boolean compareMap(Map<String, Object> extMap, Map<String, Object> gtMap) {
        int total = gtMap.size();
        int matched = 0;
        // 构建模糊匹配映射
        Map<String, String> fuzzyKeyMap = buildFuzzyKeyMap(extMap.keySet());
        for (Map.Entry<String, Object> entry : gtMap.entrySet()) {
            String key = entry.getKey();
            // 先精确匹配
            Object extVal = extMap.get(key);
            if (extVal == null) {
                // 模糊匹配
                String fuzzyKey = fuzzyKeyMap.get(normalizeKey(key));
                if (fuzzyKey != null) {
                    extVal = extMap.get(fuzzyKey);
                }
            }

            // 如果extVal是空字符串，视为空值
            if (extVal instanceof String && ((String) extVal).trim().isEmpty()) {
                extVal = null;
            }

            // 如果gtVal是List而extVal是String，尝试把String按换行分割成List
            if (entry.getValue() instanceof List && extVal instanceof String) {
                String strVal = (String) extVal;
                if (!strVal.trim().isEmpty()) {
                    String[] parts = strVal.split("[\\n\\r]+");
                    java.util.List<String> strList = new java.util.ArrayList<>();
                    for (String part : parts) {
                        if (!part.trim().isEmpty()) {
                            strList.add(part.trim());
                        }
                    }
                    if (!strList.isEmpty()) {
                        extVal = strList;
                    }
                }
            }

            if (extVal != null && compareValue(extVal, entry.getValue())) {
                matched++;
            }
        }
        return matched >= total * 0.7;
    }

    /**
     * 解析字符串形式的Map（@{key=value; key=value} 或 {key=value; key=value}）
     */
    private Map<String, Object> parseStringMap(String str) {
        Map<String, Object> map = new HashMap<>();
        if (str == null || str.isEmpty()) return map;

        // 去掉首尾的@{和}或{和}
        String content = str.trim();
        if (content.startsWith("@{") || content.startsWith("{")) {
            content = content.substring(1);
        }
        // 去掉开头的@
        if (content.startsWith("@")) content = content.substring(1);
        if (content.endsWith("}")) content = content.substring(0, content.length() - 1);

        // 按分号分割
        String[] pairs = content.split(";");
        for (String pair : pairs) {
            pair = pair.trim();
            if (pair.isEmpty()) continue;
            int eqIndex = pair.indexOf('=');
            if (eqIndex > 0) {
                String key = pair.substring(0, eqIndex).trim();
                String value = pair.substring(eqIndex + 1).trim();
                map.put(key, value);
            }
        }
        return map;
    }

    /**
     * 计算两个字符串的相似度（基于包含关系）
     * 70%以上字符重合即认为相似
     */
    private double calculateSimilarity(String str1, String str2) {
        if (str1 == null || str2 == null) return 0;
        if (str1.equals(str2)) return 1.0;

        // 检查是否互相包含
        if (str1.contains(str2) || str2.contains(str1)) {
            // 较短的字符串被较长的包含，相似度 = 较短长度/较长长度
            int minLen = Math.min(str1.length(), str2.length());
            int maxLen = Math.max(str1.length(), str2.length());
            return (double) minLen / maxLen;
        }

        // 计算共同字符数
        int common = 0;
        int minLen = Math.min(str1.length(), str2.length());
        int maxLen = Math.max(str1.length(), str2.length());

        // 简单的字符级相似度
        for (int i = 0; i < minLen; i++) {
            if (i < str1.length() && i < str2.length() && str1.charAt(i) == str2.charAt(i)) {
                common++;
            }
        }

        // 同时检查子串包含
        for (int len = Math.min(20, minLen); len >= 5; len--) {
            for (int i = 0; i <= str1.length() - len; i++) {
                String sub = str1.substring(i, i + len);
                if (str2.contains(sub)) {
                    common += len / 2;
                    break;
                }
            }
        }

        return (double) common / maxLen;
    }

    /**
     * 计算精确率
     */
    private Double calculatePrecision(Map<String, Object> extracted, Map<String, Object> groundTruth) {
        int extFields = extracted.size();
        int matchedFields = 0;

        Map<String, String> fuzzyKeyMap = buildFuzzyKeyMap(groundTruth.keySet());

        for (Map.Entry<String, Object> extEntry : extracted.entrySet()) {
            String key = extEntry.getKey();
            if ("document_type".equals(key)) continue;

            // 先精确匹配，找不到再模糊匹配
            Object gtValue = groundTruth.get(key);
            if (gtValue == null) {
                String fuzzyKey = fuzzyKeyMap.get(normalizeKey(key));
                if (fuzzyKey != null) {
                    gtValue = groundTruth.get(fuzzyKey);
                }
            }

            if (gtValue != null) {
                if (compareValue(extEntry.getValue(), gtValue)) {
                    matchedFields++;
                }
            }
        }

        return extFields > 0 ? (double) matchedFields / extFields : null;
    }

    /**
     * 计算F1值
     */
    private Double calculateF1(Double recall, Double precision) {
        if (recall == null || precision == null) return null;
        if (recall + precision == 0) return 0.0;
        return 2 * recall * precision / (recall + precision);
    }

    /**
     * 计算数值准确率
     * 比较检验报告中的数值型结果
     */
    @SuppressWarnings("unchecked")
    private Double calculateNumericAccuracy(Map<String, Object> extracted, Map<String, Object> groundTruth) {
        // 查找检验项目列表
        List<Map<String, Object>> extItems = findLabItems(extracted);
        List<Map<String, Object>> gtItems = findLabItems(groundTruth);

        if (gtItems.isEmpty()) {
            // 标准答案里没有检验项目 = 这项没评，不是满分。
            // 门诊病历/手术记录/出院小结都是这种情况，原来一律给 1.0 再摊进总平均
            return null;
        }

        // 构建项目名到项目的映射（规范化key）
        Map<String, Map<String, Object>> extItemMap = new HashMap<>();
        for (Map<String, Object> item : extItems) {
            String name = (String) item.get("itemName");
            if (name != null) {
                extItemMap.put(normalizeKey(name), item);
            }
        }

        int matched = 0;
        for (Map<String, Object> gtItem : gtItems) {
            String itemName = String.valueOf(gtItem.get("itemName"));
            String gtValue = String.valueOf(gtItem.get("value"));

            if (itemName == null || gtValue == null) continue;

            Map<String, Object> extItem = extItemMap.get(normalizeKey(itemName));
            if (extItem != null) {
                String extValue = String.valueOf(extItem.get("value"));
                if (extValue != null && extractNumber(extValue).equals(extractNumber(gtValue))) {
                    matched++;
                }
            }
        }

        return (double) matched / gtItems.size();
    }

    /**
     * 计算异常识别准确率
     */
    @SuppressWarnings("unchecked")
    private Double calculateAbnormalAccuracy(Map<String, Object> extracted, Map<String, Object> groundTruth) {
        List<Map<String, Object>> extItems = findLabItems(extracted);
        List<Map<String, Object>> gtItems = findLabItems(groundTruth);

        if (gtItems.isEmpty()) {
            return null;
        }

        // 构建项目名到项目的映射（规范化key）
        Map<String, Map<String, Object>> extItemMap = new HashMap<>();
        for (Map<String, Object> item : extItems) {
            String name = (String) item.get("itemName");
            if (name != null) {
                extItemMap.put(normalizeKey(name), item);
            }
        }

        int matched = 0;
        int total = 0;

        for (Map<String, Object> gtItem : gtItems) {
            String itemName = (String) gtItem.get("itemName");
            if (itemName == null) continue;

            // ground truth中的异常标志：abnormal布尔值 或 direction字符串
            Object gtAbnormalObj = gtItem.get("abnormal");
            boolean gtAbnormal = false;
            if (gtAbnormalObj instanceof Boolean) {
                gtAbnormal = (Boolean) gtAbnormalObj;
            } else {
                String direction = (String) gtItem.get("direction");
                gtAbnormal = direction != null && (direction.contains("↑") || direction.contains("↓"));
            }

            Map<String, Object> extItem = extItemMap.get(normalizeKey(itemName));
            if (extItem != null) {
                total++;
                Object extAbnormalObj = extItem.get("abnormal");
                boolean extAbnormal = false;
                if (extAbnormalObj instanceof Boolean) {
                    extAbnormal = (Boolean) extAbnormalObj;
                } else {
                    String direction = (String) extItem.get("direction");
                    extAbnormal = direction != null && (direction.contains("↑") || direction.contains("↓"));
                }
                if (gtAbnormal == extAbnormal) {
                    matched++;
                }
            }
        }

        // total=0 说明抽取结果里一个项目名都没对上，异常标志无从比对 → N/A（不是满分）
        return total > 0 ? (double) matched / total : null;
    }

    /**
     * 计算诊断匹配率
     */
    private Double calculateDiagnosisMatchRate(Map<String, Object> extracted, Map<String, Object> groundTruth) {
        List<String> gtDiagnosis = getDiagnosisList(groundTruth);
        List<String> extDiagnosis = getDiagnosisList(extracted);

        if (gtDiagnosis.isEmpty()) {
            // 这份文档的标准答案里确实没有诊断（如检验报告）→ N/A
            return null;
        }

        // 把所有大模型输出的诊断合并成一个大字符串，用于宽松匹配
        String allExtracted = String.join(" ", extDiagnosis);

        int matched = 0;
        for (String gtDiag : gtDiagnosis) {
            boolean found = false;
            // 先精确/模糊匹配单个元素
            for (String extDiag : extDiagnosis) {
                if (fuzzyMatch(gtDiag, extDiag)) {
                    found = true;
                    break;
                }
            }
            // 如果单个元素没匹配到，检查是否被合并到某个元素中
            if (!found) {
                // 检查ground_truth的诊断是否是大模型输出的子串
                if (allExtracted.contains(gtDiag)) {
                    found = true;
                } else {
                    // 去掉括号内容后再匹配
                    String gtSimple = gtDiag.replaceAll("（.*?）", "").replaceAll("\\(.*?\\)", "").trim();
                    if (!gtSimple.isEmpty() && allExtracted.contains(gtSimple)) {
                        found = true;
                    }
                }
            }
            if (found) matched++;
        }

        return (double) matched / gtDiagnosis.size();
    }

    /**
     * 计算用药匹配率
     */
    private Double calculateMedicationMatchRate(Map<String, Object> extracted, Map<String, Object> groundTruth) {
        List<String> gtMeds = getMedicationList(groundTruth);
        List<String> extMeds = getMedicationList(extracted);

        if (gtMeds.isEmpty()) {
            return null;
        }

        int matched = 0;
        for (String gtName : gtMeds) {
            for (String extName : extMeds) {
                if (fuzzyMatch(gtName, extName)) {
                    matched++;
                    break;
                }
            }
        }

        return (double) matched / gtMeds.size();
    }

    // ========== 辅助方法 ==========

    /** N/A 落成数据库里的 NULL；列本身可空（见 sql/01-create-tables.sql） */
    private BigDecimal toDecimal(Double value) {
        return value == null ? null : BigDecimal.valueOf(value);
    }

    /**
     * 规范化字段名：去除下划线、连字符，转小写
     */
    private String normalizeKey(String key) {
        if (key == null) return "";
        return key.toLowerCase()
                .replace("_", "")
                .replace("-", "")
                .replace(" ", "");
    }

    /**
     * 构建模糊匹配的key映射
     * key: 规范化后的key，value: 原始key
     */
    private Map<String, String> buildFuzzyKeyMap(java.util.Set<String> keys) {
        Map<String, String> map = new HashMap<>();
        for (String key : keys) {
            map.put(normalizeKey(key), key);
        }
        return map;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> findLabItems(Map<String, Object> data) {
        // 从results字段获取检验项目（平铺结构：key是项目缩写，value是结果对象）
        Object resultsObj = data.get("results");
        if (resultsObj instanceof Map) {
            Map<String, Object> resultsMap = (Map<String, Object>) resultsObj;
            List<Map<String, Object>> items = new ArrayList<>();
            for (Map.Entry<String, Object> entry : resultsMap.entrySet()) {
                if (entry.getValue() instanceof Map) {
                    Map<String, Object> item = (Map<String, Object>) entry.getValue();
                    // 添加项目名称
                    item.put("itemName", entry.getKey());
                    items.add(item);
                }
            }
            return items;
        }

        // 兼容旧结构：如果是数组形式
        String[] possibleKeys = {"labItems", "testItems", "items", "labResults"};
        for (String key : possibleKeys) {
            Object value = data.get(key);
            if (value instanceof List) {
                return (List<Map<String, Object>>) value;
            }
        }
        return Collections.emptyList();
    }

    /**
     * 取诊断名列表。
     * 门诊病历用的键是 preliminary_diagnosis，不在原来的候选名单里，
     * 于是整份门诊病历的诊断匹配率都是「GT 里没诊断」→ 满分，实际上一条都没比。
     */
    private List<String> getDiagnosisList(Map<String, Object> data) {
        String[] possibleKeys = {"admission_diagnosis", "discharge_diagnosis", "preliminary_diagnosis",
                "diagnosis", "preoperative_diagnosis", "postoperative_diagnosis"};
        List<String> result = new ArrayList<>();
        for (String key : possibleKeys) {
            collectNames(findByNormalizedKey(data, key), result);
        }
        return result;
    }

    /**
     * 取药品名列表。只比药品名，剂量不参与（沿用原口径）。
     * 三种真实结构：
     *   出院小结 discharge_medications = 顶层对象数组；
     *   门诊病历 medications = 嵌在 treatment 对象里；
     *   手术记录 intraoperative_medications = {induction:"丙泊酚120mg、舒芬太尼25μg…"}，
     *   一个子键的值里塞了多个药，所以字符串还要按顿号/分号拆。
     */
    private List<String> getMedicationList(Map<String, Object> data) {
        String[] possibleKeys = {"discharge_medications", "medications", "medicationList",
                "intraoperative_medications"};
        List<String> result = new ArrayList<>();
        for (String key : possibleKeys) {
            collectNames(findByNormalizedKey(data, key), result);
        }
        return result;
    }

    /** 按键名找值：先找顶层，找不到再往下钻一层对象（treatment.medications 这种） */
    @SuppressWarnings("unchecked")
    private Object findByNormalizedKey(Map<String, Object> data, String key) {
        String want = normalizeKey(key);
        Object hit = searchKeyLevel(data, want);
        if (hit != null) {
            return hit;
        }
        for (Object value : data.values()) {
            if (value instanceof Map) {
                hit = searchKeyLevel((Map<String, Object>) value, want);
                if (hit != null) {
                    return hit;
                }
            }
        }
        return null;
    }

    private Object searchKeyLevel(Map<String, Object> level, String normalizedKey) {
        for (Map.Entry<String, Object> entry : level.entrySet()) {
            if (normalizeKey(entry.getKey()).equals(normalizedKey) && entry.getValue() != null) {
                return entry.getValue();
            }
        }
        return null;
    }

    /** 把 字符串 / 数组 / 对象数组(name字段) / 对象(子键的值) 统一摊平成名字列表 */
    @SuppressWarnings("unchecked")
    private void collectNames(Object value, List<String> sink) {
        if (value == null) {
            return;
        }
        if (value instanceof String str) {
            splitIntoNames(str, sink);
        } else if (value instanceof List<?> list) {
            for (Object item : list) {
                collectNames(item, sink);
            }
        } else if (value instanceof Map<?, ?> map) {
            Object name = map.get("name");
            if (name instanceof String nameStr && !nameStr.isBlank()) {
                sink.add(nameStr.trim());
            } else {
                for (Object subValue : map.values()) {
                    collectNames(subValue, sink);
                }
            }
        } else {
            splitIntoNames(String.valueOf(value), sink);
        }
    }

    private void splitIntoNames(String text, List<String> sink) {
        if (text == null) {
            return;
        }
        for (String part : text.split("[、；;\\n\\r]+")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                sink.add(trimmed);
            }
        }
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
     * 每个指标只在该组里"真的评到了"的样本上求平均：标准答案里没这类字段时指标是 null
     * （见各 calculate* 方法里的 N/A 分支），既不算满分也不摊进平均值里。
     * metricSampleCount 记录每个数字由几份文档贡献，避免"6 份文档的平均"被当成"6 份都在评这项"。
     */
    private GroupMetrics calculateGroupMetrics(List<EvaluationResult> results) {
        GroupMetrics gm = new GroupMetrics();
        gm.sampleCount = results.size();

        gm.avgFieldRecall = averageOf(results, EvaluationResult::getFieldRecall, gm, "fieldRecall");
        gm.avgFieldPrecision = averageOf(results, EvaluationResult::getFieldPrecision, gm, "fieldPrecision");
        gm.avgF1Score = averageOf(results, EvaluationResult::getF1Score, gm, "f1Score");
        gm.avgNumericAccuracy = averageOf(results, EvaluationResult::getNumericAccuracy, gm, "numericAccuracy");
        gm.avgAbnormalAccuracy = averageOf(results, EvaluationResult::getAbnormalAccuracy, gm, "abnormalAccuracy");
        gm.avgDiagnosisMatchRate = averageOf(results, EvaluationResult::getDiagnosisMatchRate, gm, "diagnosisMatchRate");
        gm.avgMedicationMatchRate = averageOf(results, EvaluationResult::getMedicationMatchRate, gm, "medicationMatchRate");

        return gm;
    }

    /** 只平均非 null 的指标；一个都没有时返回 null（=这项在本组没有可评的样本） */
    private Double averageOf(List<EvaluationResult> results,
                             Function<EvaluationResult, BigDecimal> getter,
                             GroupMetrics gm, String metricName) {
        DoubleSummaryStatistics stats = results.stream()
                .map(getter)
                .filter(Objects::nonNull)
                .mapToDouble(BigDecimal::doubleValue)
                .summaryStatistics();
        gm.metricSampleCount.put(metricName, (int) stats.getCount());
        return stats.getCount() == 0 ? null : stats.getAverage();
    }

    // ========== 内部类 ==========

    private static class Metrics {
        // 包装类型：null 表示这份文档没有这类字段可评（N/A），不是 0 也不是满分
        Double fieldRecall;
        Double fieldPrecision;
        Double f1Score;
        Double numericAccuracy;
        Double abnormalAccuracy;
        Double diagnosisMatchRate;
        Double medicationMatchRate;
        int totalFields;
        int matchedFields;
        List<String> errorFields;
    }

    @lombok.Data
    public static class GroupMetrics {
        private int sampleCount;
        private Double avgFieldRecall;
        private Double avgFieldPrecision;
        private Double avgF1Score;
        private Double avgNumericAccuracy;
        private Double avgAbnormalAccuracy;
        private Double avgDiagnosisMatchRate;
        private Double avgMedicationMatchRate;
        /** 每个指标实际参与平均的文档数，键名与上面的指标一一对应 */
        private Map<String, Integer> metricSampleCount = new LinkedHashMap<>();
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