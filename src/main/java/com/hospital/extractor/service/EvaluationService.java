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
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 评估服务
 * 对比抽取结果与标准答案，计算多维度评估指标
 * 支持按文件格式、文档类型分组统计
 */
@Slf4j
@Service
public class EvaluationService {

    // ===== 匹配判定口径（规则链条见 textMatch 方法注释）=====
    /** 实体名近似阈值：剥掉剂量/括注后仍不等时，字符二元组相似度要到这个数才算同一个东西 */
    private static final double ENTITY_SIMILARITY_THRESHOLD = 0.85;
    /** 宽松通道里的覆盖率下限：字字都到位时，相邻两字片段至少覆盖到这个比例 */
    private static final double TEXT_COVERAGE_THRESHOLD = 0.55;
    /** 覆盖率这条路要设的门槛：短的一方太短（人名、药名）或长短悬殊，就不许靠"被包含"蒙对 */
    private static final int COVERAGE_MIN_LENGTH = 4;
    private static final double COVERAGE_MIN_RATIO = 0.5;
    /** 剂量写法：数字紧挨单位，如 120mg、1.5g、4粒、25μg */
    private static final Pattern DOSE_PATTERN = Pattern.compile(
            "\\d+(?:\\.\\d+)?\\s*(?:mg|μg|ug|mcg|ml|iu|g|片|粒|支|袋|次)",
            Pattern.CASE_INSENSITIVE);
    /** 括注：（术前30分钟静滴）、(0.25g×12粒) 这类补充说明 */
    private static final Pattern BRACKET_PATTERN = Pattern.compile("\\([^)]*\\)|（[^）]*）");
    /** 剂型后缀：剥掉后"丙泊酚注射液"和"丙泊酚"是同一个药，"阿莫西林"和"阿莫西林克拉维酸钾"仍然不是 */
    private static final Pattern FORM_PATTERN = Pattern.compile(
            "(?:注射用|注射液|氯化钠注射液|葡萄糖注射液|缓释胶囊|缓释片|控释片|肠溶胶囊|肠溶片|分散片|"
                    + "软胶囊|硬胶囊|胶囊|片剂|颗粒剂|口服液|合剂|乳膏|软膏|贴剂|胶囊剂|片|颗粒)$");
    /** 字符串开头的数字，用于"1型/2型""6.2/6.25"这种分型或数值差异 */
    private static final Pattern LEADING_NUMBER_PATTERN = Pattern.compile("^([-+]?\\d+(?:\\.\\d+)?)");
    /** 串里出现的数字（化验值、时间、剂量） */
    private static final Pattern NUMBER_PATTERN = Pattern.compile("\\d+(?:\\.\\d+)?");
    /** 阴阳性与升降标记：这些是硬事实，写反了不能靠"大部分字都对"过关 */
    private static final Pattern FACT_MARKER_PATTERN = Pattern.compile("阳性|阴性|↑|↓|\\([+-＋－]\\)");
    /**
     * 分级/分度/分期：NYHA III级、Ⅱ度烧伤、高血压2级、心功能四级。
     * 罗马数字没有阿拉伯数字，躲得过数字校验；"II"又是"III"的子串，躲得过逐字包含，
     * 所以单独把"数值+级/度/期"抠出来比。
     */
    private static final Pattern GRADE_PATTERN = Pattern.compile(
            "(\\d+|[ⅠⅡⅢⅣⅤⅥⅦⅧⅨⅩ]|[IVXLC]+|[一二三四五六七八九十]+)([级度期])", Pattern.CASE_INSENSITIVE);
    /** 分级数值的不同写法折成同一个数，免得"II级"和"2级"被判成分级不同 */
    private static final Map<String, Integer> GRADE_VALUES = Map.ofEntries(
            Map.entry("I", 1), Map.entry("II", 2), Map.entry("III", 3), Map.entry("IV", 4),
            Map.entry("V", 5), Map.entry("VI", 6), Map.entry("VII", 7), Map.entry("VIII", 8),
            Map.entry("IX", 9), Map.entry("X", 10),
            Map.entry("Ⅰ", 1), Map.entry("Ⅱ", 2), Map.entry("Ⅲ", 3), Map.entry("Ⅳ", 4),
            Map.entry("Ⅴ", 5), Map.entry("Ⅵ", 6), Map.entry("Ⅶ", 7), Map.entry("Ⅷ", 8),
            Map.entry("Ⅸ", 9), Map.entry("Ⅹ", 10),
            Map.entry("一", 1), Map.entry("二", 2), Map.entry("三", 3), Map.entry("四", 4),
            Map.entry("五", 5), Map.entry("六", 6), Map.entry("七", 7), Map.entry("八", 8),
            Map.entry("九", 9), Map.entry("十", 10));

    @Autowired
    private DocumentRepository documentRepository;

    @Autowired
    private EvaluationResultRepository evaluationResultRepository;

    @Autowired
    private GroundTruthLoader groundTruthLoader;

    /**
     * 评估单个文档。单独调用时这次评估自成一批。
     *
     * @param documentId 文档ID
     * @return 评估结果
     */
    public EvaluationResult evaluateSingle(Long documentId) {
        return evaluateSingle(documentId, newBatchId());
    }

    /**
     * 按给定批次ID评估。批量评估时整轮共用一个ID，否则一轮 N 份文档就产生 N 个批次，
     * eval_batch_id 谁也对不上，"这一轮的结果"无从查起。
     */
    EvaluationResult evaluateSingle(Long documentId, String evalBatchId) {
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
        result.setEvalBatchId(evalBatchId);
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
        String batchId = newBatchId();
        log.info("开始批量评估，批次ID: {}，共 {} 份已完成抽取的文档", batchId, completedDocs.size());

        List<EvaluationResult> results = new ArrayList<>();
        int successCount = 0;
        int skipCount = 0;

        for (Document doc : completedDocs) {
            EvaluationResult result = evaluateSingle(doc.getId(), batchId);
            if (result != null) {
                results.add(result);
                successCount++;
            } else {
                skipCount++;
            }
        }

        // 生成汇总报告
        BatchReport report = new BatchReport();
        report.setEvalBatchId(batchId);
        report.setTotalDocuments(completedDocs.size());
        report.setEvaluatedDocuments(successCount);
        report.setSkippedDocuments(skipCount);
        report.setOverallMetrics(calculateAverageMetrics(results));
        report.setGroupByFileFormat(groupByFileFormat(results, completedDocs));
        report.setGroupByDocType(groupByDocType(results));
        report.setCrossGroup(crossGroup(results, completedDocs));
        report.setDetails(results);

        log.info("批量评估完成: 批次{}: 评估{}份, 跳过{}份", batchId, successCount, skipCount);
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

    /** 一轮评估一个批次ID（沿用原来的 8 位长度，不另起格式） */
    static String newBatchId() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    /**
     * 计算单个文档的评估指标。包内可见是为了单元测试能直接喂两份 JSON 比对，不用起 Spring 上下文。
     */
    Metrics calculateMetrics(Map<String, Object> extracted, Map<String, Object> groundTruth) {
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

            // 字符串一律走 textMatch 的顺序判定链（见该方法注释）
            return textMatch(gtStr, extStr);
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

        // List比较：标准答案里每个"有内容"的条目都要能在抽取结果里找到
        if (extValue instanceof List && gtValue instanceof List) {
            List<Object> extList = (List<Object>) extValue;
            List<Object> gtList = (List<Object>) gtValue;

            // 把所有抽取内容拼成一个大字符串，兜住"模型把几条合并成一段写"的情况
            String allExt = extList.stream()
                    .map(Object::toString)
                    .reduce("", (a, b) -> a + " " + b);

            for (Object gtItem : gtList) {
                if (!isInformative(gtItem)) {
                    continue;   // 空条目不带信息，不对它提要求
                }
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
                    // 去掉括号内容后再试一次
                    String gtSimple = gtStr.replaceAll("（.*?）", "").replaceAll("\\(.*?\\)", "").trim();
                    found = containsAsToken(allExt, gtStr)
                            || (!gtSimple.isEmpty() && containsAsToken(allExt, gtSimple));
                }
                // 原来 matched >= gtSize*0.7：一份14项的检验单写错1项也算这个字段全对，
                // 数值/异常标志的对错已经交给 numericAccuracy 等指标单独说了
                if (!found) {
                    return false;
                }
            }
            return true;
        }

        // 默认用toString比较
        return extValue.toString().trim().equals(gtValue.toString().trim());
    }

    /**
     * 比较两个Map：标准答案里每个"有内容"的子字段都要对上才算这个字段对
     * 原来是 70% 子字段命中就返回 true，等于允许 1/3 的子字段写错或漏掉
     */
    private boolean compareMap(Map<String, Object> extMap, Map<String, Object> gtMap) {
        // 构建模糊匹配映射
        Map<String, String> fuzzyKeyMap = buildFuzzyKeyMap(extMap.keySet());
        for (Map.Entry<String, Object> entry : gtMap.entrySet()) {
            if (!isInformative(entry.getValue())) {
                continue;   // 标准答案这一项本来就空，不对它提要求
            }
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

            if (extVal == null || !compareValue(extVal, entry.getValue())) {
                return false;
            }
        }
        return true;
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
     * 字符串相似度：字符二元组（bigram）的 Dice 系数
     * 原来按"同位置字符是否相同"打分，急性阑尾炎/急性胆囊炎 会因"急性…炎"三个字
     * 位置撞对而得 0.6，刚好过旧的 0.6 阈值被判成同一个诊断。
     * Dice 看的是"相邻两字组成的片段重合多少"，与字序错位无关：
     *   急性阑尾炎 vs 急性胆囊炎 = 0.25，腹股沟斜疝 vs 腹股沟直疝 = 0.50，
     *   1型糖尿病 vs 2型糖尿病 = 0.75，都低于 0.85 的实体名阈值。
     */
    private double calculateSimilarity(String str1, String str2) {
        if (str1 == null || str2 == null) return 0;
        String a = normalizeText(str1);
        String b = normalizeText(str2);
        if (a.isEmpty() || b.isEmpty()) return a.equals(b) ? 1.0 : 0.0;
        if (a.equals(b)) return 1.0;

        Set<String> ba = bigrams(a), bb = bigrams(b);
        int common = 0;
        for (String g : ba) {
            if (bb.contains(g)) common++;
        }
        return 2.0 * common / (ba.size() + bb.size());
    }

    /**
     * 两个字符串算不算"写的是同一件事"。方向有意义：gtStr 是标准答案，extStr 是抽取结果。
     * 规则按顺序卡，前面的硬条款判负就直接结束，不给相似度蒙过去的机会：
     * 1) 归一化后一模一样 → 对
     * 2) 两边开头都是数字且数字不同 → 错（1型≠2型糖尿病、6.2≠6.25、3天≠6天）
     * 3) 两边都写了剂量且剂量不同 → 错（丙泊酚120mg≠丙泊酚200mg）
     * 4) 剥掉括注/剂量/剂型后缀后核心名相同 → 对（头孢呋辛钠1.5g（术前30分钟静滴）＝头孢呋辛钠1.5g，
     *    阿莫西林＝阿莫西林胶囊；只写半截的"阿莫西林"对不上"阿莫西林克拉维酸钾"）
     * 5) 事实校验：标准答案里的数字（化验值、时间、剂量）、阴阳性/升降标记，以及分级
     *    （NYHA III级、Ⅱ度烧伤、高血压2级，罗马/汉字/阿拉伯写法先折成同一个数），
     *    抽取结果里必须都在；少一个就直接判错，不进相似度通道
     * 6) 剥掉分级写法后两边一模一样 → 对（"心功能II级"＝"心功能2级"＝"心功能二级"）
     * 7) 字符二元组相似度 ≥ 0.85 → 对（只放过错一个字、多一个空格这类差别）
     * 8) 长度般配、不算短词条，且标准答案里的字在抽取结果里一个都没缺时，
     *    按字符信息覆盖率 ≥ 0.55 判（模型把话说长、换个说法的情形）；缺一个字就直接否，
     *    "斜疝→直疝"这种单字替换进不了这条
     */
    private boolean textMatch(String gtStr, String extStr) {
        String gt = normalizeText(gtStr), ext = normalizeText(extStr);
        if (gt.isEmpty() || ext.isEmpty()) return false;
        if (gt.equals(ext)) return true;

        Double gn = leadingNumber(gt), en = leadingNumber(ext);
        if (gn != null && en != null && Double.compare(gn, en) != 0) return false;

        Set<String> gd = doses(gt), ed = doses(ext);
        if (!gd.isEmpty() && !ed.isEmpty() && !gd.equals(ed)) return false;

        String gc = coreOf(gt), ec = coreOf(ext);
        if (!gc.isEmpty() && gc.equals(ec)) return true;

        if (!coversAll(numberTokens(gt), numberTokens(ext))) return false;
        if (!coversAll(factMarkers(gt), factMarkers(ext))) return false;
        if (!coversAll(gradeTokens(gt), gradeTokens(ext))) return false;
        // 分级写法不同（II级 / 2级 / 二级）不算两个级别：把分级片段换成同一个占位符后一模一样就放行
        if (gradeSkeleton(gt).equals(gradeSkeleton(ext))) return true;

        if (calculateSimilarity(gt, ext) >= ENTITY_SIMILARITY_THRESHOLD) return true;

        int min = Math.min(gt.length(), ext.length()), max = Math.max(gt.length(), ext.length());
        if (min < COVERAGE_MIN_LENGTH || min < max * COVERAGE_MIN_RATIO) return false;
        // 允许"把话说长、换个说法"，但不允许把其中某个字换掉：
        // 右侧腹股沟斜疝 ≠ 右侧腹股沟直疝，覆盖率再高也不算对
        if (!containsAllChars(gt, ext)) return false;
        return coverage(gt, ext) >= TEXT_COVERAGE_THRESHOLD;
    }

    /** 标准答案里的每个字（标点和空白不计）是否都出现在抽取结果里 */
    private boolean containsAllChars(String gt, String ext) {
        String g = gt.replaceAll("[\\p{Punct}　]", "");
        for (int i = 0; i < g.length(); i++) {
            if (ext.indexOf(g.charAt(i)) < 0) return false;
        }
        return true;
    }

    /** 标准答案里出现的数字（化验值、时间、剂量），抽取结果必须一个都不少 */
    private List<String> numberTokens(String s) {
        List<String> out = new ArrayList<>();
        Matcher m = NUMBER_PATTERN.matcher(s);
        while (m.find()) {
            out.add(m.group());
        }
        return out;
    }

    /**
     * 抠出"分级/分度/分期"（NYHA III级、Ⅱ度烧伤、高血压2级），先把罗马数字和汉字数字
     * 折成阿拉伯数字再比，这样 II级 与 2级 算同一个级别、II级 与 III级 算两个级别。
     */
    private List<String> gradeTokens(String s) {
        List<String> out = new ArrayList<>();
        Matcher m = GRADE_PATTERN.matcher(s);
        while (m.find()) {
            Integer v = GRADE_VALUES.get(m.group(1).toUpperCase(Locale.ROOT));
            out.add((v == null ? m.group(1) : String.valueOf(v)) + m.group(2));
        }
        return out;
    }

    /** 把分级片段换成占位符，剩下的一模一样就说明只差"级"的写法 */
    private String gradeSkeleton(String s) {
        return GRADE_PATTERN.matcher(s).replaceAll("#");
    }

    /** 阴阳性、上下箭头这类"硬事实"标记 */
    private List<String> factMarkers(String s) {
        List<String> out = new ArrayList<>();
        Matcher m = FACT_MARKER_PATTERN.matcher(s);
        while (m.find()) {
            out.add(m.group());
        }
        return out;
    }

    /** want 里每个值都得在 have 里出现同样多次（have 多出来不算错，那是精确率管的事） */
    private boolean coversAll(List<String> want, List<String> have) {
        List<String> rest = new ArrayList<>(have);
        for (String w : want) {
            if (!rest.remove(w)) return false;
        }
        return true;
    }

    /** 标准答案的字符二元组有多少出现在抽取结果里（1＝该写的都写到了） */
    private double coverage(String gt, String ext) {
        Set<String> gtBits = bigrams(gt);
        if (gtBits.isEmpty()) return 0;
        Set<String> extBits = bigrams(ext);
        int covered = 0;
        for (String g : gtBits) {
            if (extBits.contains(g)) covered++;
        }
        return (double) covered / gtBits.size();
    }

    /** 这条标准答案是否带信息：null、空串、空集合都算"没这道题" */
    private boolean isInformative(Object value) {
        if (value == null) return false;
        if (value instanceof String) return !((String) value).trim().isEmpty();
        if (value instanceof Collection) return !((Collection<?>) value).isEmpty();
        if (value instanceof Map) return !((Map<?, ?>) value).isEmpty();
        return true;
    }

    /** 归一化：去空白，全角括号/逗号统一成半角，比较时不再被排版差异绊倒 */
    private String normalizeText(String s) {
        if (s == null) return "";
        return s.replaceAll("\\s+", "")
                .replace('（', '(').replace('）', ')')
                .replace('，', ',').replace('、', ',').replace('；', ';');
    }

    /** 剥掉括注、剂量、剂型后缀后的"核心名"，用于同一个药/术式带不同写法的情况 */
    private String coreOf(String s) {
        Matcher br = BRACKET_PATTERN.matcher(s);
        StringBuilder kept = new StringBuilder();
        while (br.find()) {
            // （-）、（阳性）这类带事实标记的括注本身就是内容，不能当补充说明剥掉
            br.appendReplacement(kept, Matcher.quoteReplacement(
                    FACT_MARKER_PATTERN.matcher(br.group()).find() ? br.group() : ""));
        }
        br.appendTail(kept);
        String t = DOSE_PATTERN.matcher(kept).replaceAll("");
        t = FORM_PATTERN.matcher(t).replaceAll("");
        return t.replaceAll("[,,.;。]", "");
    }

    /**
     * needle 是否作为一个独立词条出现在 hay 里（前后必须是分隔符或串首串尾）
     * 兜住"模型把多条诊断写进一句话"的写法，同时挡住"高血压"命中"高血压性心脏病"、
     * "阿莫西林"命中"阿莫西林克拉维酸钾"这类只对了半截的情况
     */
    private boolean containsAsToken(String hay, String needle) {
        if (hay == null || needle == null || needle.isEmpty()) return false;
        String h = normalizeText(hay), n = normalizeText(needle);
        int from = 0;
        while (true) {
            int at = h.indexOf(n, from);
            if (at < 0) return false;
            char before = at == 0 ? ' ' : h.charAt(at - 1);
            int end = at + n.length();
            char after = end == h.length() ? ' ' : h.charAt(end);
            if (!isWordChar(before) && !isWordChar(after)) return true;
            from = at + 1;
        }
    }

    /** 中文、字母、数字算"连着写"的字符，其余都算分隔符 */
    private boolean isWordChar(char c) {
        return Character.isLetterOrDigit(c);
    }

    /** 抽出所有"数字+单位"的剂量片段，两边都写了才拿来比 */
    private Set<String> doses(String s) {
        Set<String> out = new HashSet<>();
        Matcher m = DOSE_PATTERN.matcher(s.toLowerCase());
        while (m.find()) {
            out.add(m.group().replaceAll("\\s+", ""));
        }
        return out;
    }

    /** 字符串开头的数字（1型糖尿病的 1、6.2 的 6.2），没有则返回 null */
    private Double leadingNumber(String s) {
        Matcher m = LEADING_NUMBER_PATTERN.matcher(s);
        if (!m.find()) return null;
        try {
            return Double.parseDouble(m.group(1));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 相邻两字组成的片段集合；长度 1 的串退化成单字 */
    private Set<String> bigrams(String s) {
        Set<String> out = new HashSet<>();
        if (s.length() < 2) {
            if (!s.isEmpty()) out.add(s);
            return out;
        }
        for (int i = 0; i + 1 < s.length(); i++) {
            out.add(s.substring(i, i + 2));
        }
        return out;
    }

    /**
     * 计算精确率：抽取结果里参与比较的字段中，有多少是标准答案里就有的
     * 分母只数参与比较的字段——document_type 在上面两个循环里都被跳过、根本不判定，
     * 算进分母会让"照抄标准答案"也到不了 100%
     */
    private Double calculatePrecision(Map<String, Object> extracted, Map<String, Object> groundTruth) {
        int extFields = 0;
        int matchedFields = 0;

        Map<String, String> fuzzyKeyMap = buildFuzzyKeyMap(groundTruth.keySet());

        for (Map.Entry<String, Object> extEntry : extracted.entrySet()) {
            String key = extEntry.getKey();
            if ("document_type".equals(key)) continue;
            extFields++;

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
            // 先逐个诊断按实体名口径比
            for (String extDiag : extDiagnosis) {
                if (textMatch(gtDiag, extDiag)) {
                    found = true;
                    break;
                }
            }
            // 没单独对上，再看是否被写进了某一句里（必须成词出现）
            if (!found) {
                String gtSimple = gtDiag.replaceAll("（.*?）", "").replaceAll("\\(.*?\\)", "").trim();
                found = containsAsToken(allExtracted, gtDiag)
                        || (!gtSimple.isEmpty() && containsAsToken(allExtracted, gtSimple));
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
                if (textMatch(gtName, extName)) {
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
                    // 项目名是本方法临时造的，必须写在副本上：传进来的 map 要么是 Document.extractResult
                    // 那个活的 LinkedHashMap（托管状态下改它就是改待写回的数据），要么是 GroundTruthLoader
                    // 缓存里的同一个实例，直接 put 等于把内部键种进源数据
                    Map<String, Object> copy = new LinkedHashMap<>(item);
                    copy.put("itemName", entry.getKey());
                    items.add(copy);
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

    /** 包内可见：单元测试直接读这几个指标，不用反射 */
    static class Metrics {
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
        /** 整轮共用的批次ID，配合 GET /api/evaluation/batch/{batchId} 把这一轮捞回来 */
        private String evalBatchId;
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