package com.hospital.extractor.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * 单元测试的取数入口：直接读 ground_truth/*.json，走 EvaluationService 的真实比较路径。
 * 不连数据库、不调大模型，所以 mvn test 离线也能跑。
 */
final class EvalFixtures {

    static final ObjectMapper OM = new ObjectMapper();

    private EvalFixtures() {
    }

    static Map<String, Object> load(String fileName) throws Exception {
        return OM.readValue(Files.readString(Path.of("ground_truth").resolve(fileName)),
                new TypeReference<>() {
                });
    }

    /** 深拷贝，改字段不会串到别的用例 */
    static Map<String, Object> copy(Map<String, Object> src) throws Exception {
        return OM.readValue(OM.writeValueAsString(src), new TypeReference<>() {
        });
    }

    static EvaluationService.Metrics metrics(Map<String, Object> extracted, Map<String, Object> groundTruth) {
        return new EvaluationService().calculateMetrics(extracted, groundTruth);
    }

    /** 这两个写法在评测里算不算同一件事（走线上那份字段级判定链） */
    static boolean sameMeaning(String extracted, String groundTruth) {
        return metrics(Map.of("value", extracted), Map.of("value", groundTruth)).matchedFields == 1;
    }
}
