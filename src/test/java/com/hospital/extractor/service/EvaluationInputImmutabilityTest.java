package com.hospital.extractor.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * 评估不许改写喂进去的两份 JSON。
 *
 * 历史上 findLabItems 会往「results 里每个项目」直接 put("itemName", 缩写键名)，而这两个入参都不是临时对象：
 * 一份是 Document.extractResult（@JdbcTypeCode(SqlTypes.JSON)，实体加载后就是那个活的 LinkedHashMap），
 * 另一份是 GroundTruthLoader 缓存里的同一个实例（loadByFileName 命中缓存就直接 return）。
 * 现在它只做只读索引、不写任何键；这三条留着当哨兵：谁再往源数据里塞字段，键集合一变就红。
 */
class EvaluationInputImmutabilityTest {

    private static final String LAB = "检验报告-血常规-张三.json";

    /** results 下面每个项目当前有哪些键 */
    @SuppressWarnings("unchecked")
    private static TreeSet<String> keysOfFirstItem(Map<String, Object> doc) {
        Object results = doc.get("results");
        assertNotNull(results, "这份标准答案里没有 results，用例测不到就地改写的问题");
        Map<String, Object> items = (Map<String, Object>) results;
        Map<String, Object> first = (Map<String, Object>) items.values().iterator().next();
        return new TreeSet<>(first.keySet());
    }

    @Test
    @DisplayName("评估不会往标准答案的项目里塞 itemName")
    void groundTruthIsNotRewritten() throws Exception {
        Map<String, Object> groundTruth = EvalFixtures.load(LAB);
        Map<String, Object> extracted = EvalFixtures.load(LAB);
        TreeSet<String> before = keysOfFirstItem(groundTruth);

        new EvaluationService().calculateMetrics(extracted, groundTruth);

        assertEquals(before, keysOfFirstItem(groundTruth),
                "标准答案被评估过程就地改写了，缓存里那份也跟着变了");
    }

    @Test
    @DisplayName("评估不会往抽取结果的项目里塞 itemName")
    void extractedResultIsNotRewritten() throws Exception {
        Map<String, Object> groundTruth = EvalFixtures.load(LAB);
        Map<String, Object> extracted = EvalFixtures.load(LAB);
        TreeSet<String> before = keysOfFirstItem(extracted);

        new EvaluationService().calculateMetrics(extracted, groundTruth);

        assertEquals(before, keysOfFirstItem(extracted),
                "Document.extractResult 那个 map 被改写了，托管状态下可能连带写回数据库");
    }

    @Test
    @DisplayName("同一份数据连评两次，键和数字都不许多出来")
    void repeatedEvaluationStaysIdempotent() throws Exception {
        Map<String, Object> groundTruth = EvalFixtures.load(LAB);
        Map<String, Object> extracted = EvalFixtures.load(LAB);

        EvaluationService svc = new EvaluationService();
        EvaluationService.Metrics first = svc.calculateMetrics(extracted, groundTruth);
        assertFalse(keysOfFirstItem(groundTruth).contains("itemName"), "标准答案里凭空多了 itemName");
        assertFalse(keysOfFirstItem(extracted).contains("itemName"), "抽取结果里凭空多了 itemName");

        TreeSet<String> gtKeys = keysOfFirstItem(groundTruth);
        EvaluationService.Metrics second = svc.calculateMetrics(extracted, groundTruth);

        assertEquals(gtKeys, keysOfFirstItem(groundTruth), "第二次评估又往同一份缓存里加东西");
        assertEquals(first.numericAccuracy, second.numericAccuracy, "第二次评的数值准确率变了，说明第一次改了输入");
        assertEquals(first.abnormalAccuracy, second.abnormalAccuracy, "第二次评的异常识别准确率变了");
        assertEquals(first.fieldRecall, second.fieldRecall, "第二次评的召回率变了");
    }
}
