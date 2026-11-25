package com.hospital.extractor.controller;

import com.hospital.extractor.dto.ApiResponse;
import com.hospital.extractor.entity.EvaluationResult;
import com.hospital.extractor.repository.EvaluationResultRepository;
import com.hospital.extractor.service.EvaluationService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.when;

/**
 * 看板上的平均数必须说清是「哪一轮评估」算出来的。原来 /summary 直接 findAll()，
 * 历代批次混在一起，重跑一次数字就变且看不出变了什么。这里钉住三件事：
 * 默认只看最新批次、混算要显式 batch=all、查不存在的批次不会被当成全量。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class EvaluationSummaryBatchTest {

    @Mock
    private EvaluationResultRepository repository;

    /** 求平均是真代码（含 N/A 不参与平均的口径），不能用替身顶掉 */
    @Spy
    private EvaluationService evaluationService = new EvaluationService();

    @InjectMocks
    private EvaluationController controller;

    private static EvaluationResult row(String batchId, String docType, double f1, int minutesAgo) {
        EvaluationResult r = new EvaluationResult();
        r.setEvalBatchId(batchId);
        r.setDocCategory(docType);
        r.setF1Score(BigDecimal.valueOf(f1));
        r.setCreatedAt(LocalDateTime.now().minusMinutes(minutesAgo));
        return r;
    }

    private static Map<String, Object> data(ApiResponse<Map<String, Object>> resp) {
        return resp.getData();
    }

    @Test
    @DisplayName("默认只算最新批次，历代批次不混进来")
    void defaultsToLatestBatch() {
        EvaluationResult latest = row("b2", "出院小结", 0.25, 0);
        when(repository.findFirstByOrderByCreatedAtDescIdDesc()).thenReturn(latest);
        when(repository.findByEvalBatchIdOrderByCreatedAtDesc("b2")).thenReturn(List.of(latest));
        when(repository.findAll()).thenReturn(List.of(
                latest, row("b1", "出院小结", 0.5, 60), row("b1", "检验报告", 1.0, 60)));
        when(repository.countEvalBatches()).thenReturn(2L);

        Map<String, Object> summary = data(controller.getSummary(null));

        assertEquals("latest", summary.get("scope"));
        assertEquals("b2", summary.get("evalBatchId"));
        assertEquals(2L, summary.get("batchCount"));
        assertEquals(1, summary.get("totalEvaluations"));
        assertEquals(0.25, (Double) summary.get("avgF1Score"), 1e-9);
    }

    @Test
    @DisplayName("指定批次就按指定批次算")
    void specifiedBatch() {
        List<EvaluationResult> b1 = List.of(
                row("b1", "出院小结", 0.5, 60), row("b1", "检验报告", 1.0, 60));
        when(repository.findByEvalBatchIdOrderByCreatedAtDesc("b1")).thenReturn(b1);
        when(repository.countEvalBatches()).thenReturn(2L);

        Map<String, Object> summary = data(controller.getSummary("b1"));

        assertEquals("batch", summary.get("scope"));
        assertEquals("b1", summary.get("evalBatchId"));
        assertEquals(2, summary.get("totalEvaluations"));
        assertEquals(0.75, (Double) summary.get("avgF1Score"), 1e-9);
    }

    @Test
    @DisplayName("batch=all 才混算历代，且明确标出来")
    void allBatchesAreOptIn() {
        when(repository.findAll()).thenReturn(List.of(
                row("b2", "出院小结", 0.25, 0),
                row("b1", "出院小结", 0.5, 60), row("b1", "检验报告", 1.0, 60)));
        when(repository.countEvalBatches()).thenReturn(2L);

        Map<String, Object> summary = data(controller.getSummary("all"));

        assertEquals("all", summary.get("scope"));
        assertNull(summary.get("evalBatchId"));
        assertEquals(3, summary.get("totalEvaluations"));
        assertEquals((0.25 + 0.5 + 1.0) / 3, (Double) summary.get("avgF1Score"), 1e-9);
    }

    @Test
    @DisplayName("查不存在的批次返回空结果，不会退回全量")
    void unknownBatchIsEmpty() {
        when(repository.findByEvalBatchIdOrderByCreatedAtDesc("zzzzzzzz")).thenReturn(List.of());
        // 把全量喂满，才看得出"查不到就退回 findAll"这种写法有没有混进来
        when(repository.findAll()).thenReturn(List.of(
                row("b2", "出院小结", 0.25, 0), row("b1", "出院小结", 0.5, 60)));
        when(repository.countEvalBatches()).thenReturn(2L);

        Map<String, Object> summary = data(controller.getSummary("zzzzzzzz"));

        assertEquals("batch", summary.get("scope"));
        assertEquals("zzzzzzzz", summary.get("evalBatchId"));
        assertEquals(0, summary.get("totalEvaluations"));
        assertNull(summary.get("avgF1Score"));
    }

    @Test
    @DisplayName("库是空的：批次数为 0，不报任何平均")
    void emptyDatabase() {
        when(repository.findFirstByOrderByCreatedAtDescIdDesc()).thenReturn(null);
        when(repository.countEvalBatches()).thenReturn(0L);

        Map<String, Object> summary = data(controller.getSummary(null));

        assertEquals("latest", summary.get("scope"));
        assertNull(summary.get("evalBatchId"));
        assertEquals(0L, summary.get("batchCount"));
        assertEquals(0, summary.get("totalEvaluations"));
        assertNull(summary.get("avgF1Score"));
    }
}
