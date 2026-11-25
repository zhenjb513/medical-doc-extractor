package com.hospital.extractor.service;

import com.hospital.extractor.entity.Document;
import com.hospital.extractor.entity.EvaluationResult;
import com.hospital.extractor.repository.DocumentRepository;
import com.hospital.extractor.repository.EvaluationResultRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 一轮评估必须共用一个 eval_batch_id。原来每评一份文档就现生成一个 UUID，
 * 7 份文档产生 7 个批次，批次字段等于没有：既按批次查不回一轮结果，
 * 也没人能把"这批数字"和某次运行对上。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class EvaluationBatchIdTest {

    @Mock
    private DocumentRepository documentRepository;

    @Mock
    private EvaluationResultRepository evaluationResultRepository;

    @Mock
    private GroundTruthLoader groundTruthLoader;

    @InjectMocks
    private EvaluationService service;

    private static Map<String, Object> payload() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("document_type", "出院小结");
        m.put("patient_name", "张三");
        m.put("admission_date", "2024-03-01");
        return m;
    }

    private static Document doc(long id, String fileName) {
        Document d = new Document();
        d.setId(id);
        d.setFileName(fileName);
        d.setFileType("JSON");
        d.setDocCategory("出院小结");
        d.setExtractStatus("COMPLETED");
        d.setExtractResult(payload());
        return d;
    }

    private void givenTwoCompletedDocs() {
        Document a = doc(1L, "出院小结-张三-肺炎.json");
        Document b = doc(2L, "出院小结-李四-胃炎.json");
        when(documentRepository.findByExtractStatus("COMPLETED")).thenReturn(List.of(a, b));
        when(documentRepository.findById(1L)).thenReturn(Optional.of(a));
        when(documentRepository.findById(2L)).thenReturn(Optional.of(b));
        when(groundTruthLoader.loadByFileName(any())).thenReturn(payload());
        when(evaluationResultRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    @DisplayName("批量评估：整轮一个批次ID，落库的每条都带着它")
    void batchSharesOneId() {
        givenTwoCompletedDocs();

        EvaluationService.BatchReport report = service.evaluateAll();

        assertEquals(2, report.getEvaluatedDocuments());
        String batchId = report.getEvalBatchId();
        assertNotNull(batchId);
        assertEquals(8, batchId.length());

        ArgumentCaptor<EvaluationResult> saved = ArgumentCaptor.forClass(EvaluationResult.class);
        verify(evaluationResultRepository, times(2)).save(saved.capture());
        for (EvaluationResult r : saved.getAllValues()) {
            assertEquals(batchId, r.getEvalBatchId());
        }
        for (EvaluationResult r : report.getDetails()) {
            assertEquals(batchId, r.getEvalBatchId());
        }
    }

    @Test
    @DisplayName("单独评估一份文档：自己成一批，不会蹭到别的批次")
    void singleEvaluationGetsItsOwnBatch() {
        givenTwoCompletedDocs();

        EvaluationResult first = service.evaluateSingle(1L);
        EvaluationResult second = service.evaluateSingle(2L);

        assertNotNull(first.getEvalBatchId());
        assertNotNull(second.getEvalBatchId());
        assertNotEquals(first.getEvalBatchId(), second.getEvalBatchId());
    }
}
