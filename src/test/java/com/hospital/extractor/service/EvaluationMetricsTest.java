package com.hospital.extractor.service;

import com.hospital.extractor.entity.EvaluationResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.hospital.extractor.service.EvalFixtures.copy;
import static com.hospital.extractor.service.EvalFixtures.load;
import static com.hospital.extractor.service.EvalFixtures.metrics;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 评测指标本身的口径：什么算"没得评"（null，落库 NULL），精确率的分母到底数哪些字段，
 * 以及"错了要看得见、合法简写别冤枉"。这三件事出错都是看板数字好看但假，所以钉成测试。
 */
class EvaluationMetricsTest {

    static final double EPS = 0.0001;
    static final String LAB = "检验报告-血常规-张三.json";
    static final String OUTPATIENT = "门诊病历-赵六.json";
    static final String SURGERY = "手术记录-腹腔镜胆囊切除术-王五.json";

    /** 和 evaluateSingle 落库前那段一一对应，用来喂 summarize */
    private static EvaluationResult asResult(String name, EvaluationService.Metrics m) {
        EvaluationResult r = new EvaluationResult();
        r.setDocumentName(name);
        r.setFieldRecall(decimal(m.fieldRecall));
        r.setFieldPrecision(decimal(m.fieldPrecision));
        r.setF1Score(decimal(m.f1Score));
        r.setNumericAccuracy(decimal(m.numericAccuracy));
        r.setAbnormalAccuracy(decimal(m.abnormalAccuracy));
        r.setDiagnosisMatchRate(decimal(m.diagnosisMatchRate));
        r.setMedicationMatchRate(decimal(m.medicationMatchRate));
        return r;
    }

    private static BigDecimal decimal(Double value) {
        return value == null ? null : BigDecimal.valueOf(value);
    }

    private static List<File> groundTruthFiles() {
        return Arrays.stream(new File("ground_truth").listFiles())
                .filter(f -> f.getName().endsWith(".json")).toList();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> child(Map<String, Object> map, String key) {
        return (Map<String, Object>) map.get(key);
    }

    @Nested
    class NothingToScore {

        @Test
        @DisplayName("检验报告没有诊断和用药：这两项是没得评，不是满分")
        void labReportHasNoDiagnosis() throws Exception {
            Map<String, Object> gt = load(LAB);
            EvaluationService.Metrics m = metrics(copy(gt), gt);
            assertNull(m.diagnosisMatchRate);
            assertNull(m.medicationMatchRate);
            assertEquals(1.0, m.numericAccuracy, EPS);
            assertEquals(1.0, m.abnormalAccuracy, EPS);
        }

        @Test
        @DisplayName("门诊病历没有检验数值：数值准确率是没得评")
        void outpatientHasNoNumbers() throws Exception {
            Map<String, Object> gt = load(OUTPATIENT);
            EvaluationService.Metrics m = metrics(copy(gt), gt);
            assertNull(m.numericAccuracy);
            assertNull(m.abnormalAccuracy);
            assertEquals(1.0, m.diagnosisMatchRate, EPS);
            assertEquals(1.0, m.medicationMatchRate, EPS);
        }

        @Test
        @DisplayName("抽取结果只有 document_type：没得比，不该报 0 分")
        void onlyMetadata() {
            Map<String, Object> gt = Map.of("document_type", "LAB_REPORT", "chief_complaint", "腹痛3天");
            Map<String, Object> ext = Map.of("document_type", "LAB_REPORT");
            EvaluationService.Metrics m = metrics(ext, gt);
            assertNull(m.fieldPrecision);
            assertNull(m.f1Score);
            assertEquals(0.0, m.fieldRecall, EPS);   // 该抽的没抽到，召回是真 0
        }
    }

    @Nested
    class PrecisionDenominator {

        @Test
        @DisplayName("14 份标准答案照抄，精确率都是 100%：document_type 不重复扣分")
        void perfectCopyIsFullMark() throws Exception {
            for (File file : groundTruthFiles()) {
                Map<String, Object> gt = load(file.getName());
                EvaluationService.Metrics m = metrics(copy(gt), gt);
                assertEquals(1.0, m.fieldPrecision, EPS, () -> file.getName() + " 照抄不该扣分");
                assertEquals(1.0, m.fieldRecall, EPS);
                assertTrue(m.errorFields.isEmpty(), file.getName() + " 不该报错：" + m.errorFields);
                // 有得评的细项也必须满分，否则说明判定规则在冤枉正确输出
                if (m.numericAccuracy != null) {
                    assertEquals(1.0, m.numericAccuracy, EPS, file.getName() + " 数值准确率不该降级");
                }
                if (m.abnormalAccuracy != null) {
                    assertEquals(1.0, m.abnormalAccuracy, EPS, file.getName() + " 异常识别不该降级");
                }
                if (m.diagnosisMatchRate != null) {
                    assertEquals(1.0, m.diagnosisMatchRate, EPS, file.getName() + " 诊断匹配不该降级");
                }
                if (m.medicationMatchRate != null) {
                    assertEquals(1.0, m.medicationMatchRate, EPS, file.getName() + " 用药匹配不该降级");
                }
            }
        }

        @Test
        @DisplayName("多编一个标准答案里没有的字段：只扣这一项")
        void hallucinatedFieldCountsOnce() throws Exception {
            Map<String, Object> gt = load(LAB);
            Map<String, Object> ext = copy(gt);
            ext.put("made_up_field", "模型编的");
            int comparable = gt.size() - 1;   // document_type 两边都不参与
            EvaluationService.Metrics m = metrics(ext, gt);
            assertEquals(comparable, m.totalFields);
            assertEquals(comparable, m.matchedFields);
            assertEquals(comparable / (double) (comparable + 1), m.fieldPrecision, EPS);
        }

        @Test
        @DisplayName("文书类型认错不影响精确率：它从来没进过分子")
        void wrongDocumentTypeIsIgnored() throws Exception {
            Map<String, Object> gt = load(LAB);
            Map<String, Object> ext = copy(gt);
            ext.put("document_type", "DISCHARGE_SUMMARY");
            assertEquals(1.0, metrics(ext, gt).fieldPrecision, EPS);
        }

        @Test
        @DisplayName("只吐 document_type 加一个编造字段：实打实 0 分")
        void onlyHallucinatedField() throws Exception {
            Map<String, Object> gt = load(LAB);
            Map<String, Object> ext = new LinkedHashMap<>();
            ext.put("document_type", "LAB_REPORT");
            ext.put("only_one", "x");
            assertEquals(0.0, metrics(ext, gt).fieldPrecision, EPS);
        }
    }

    @Nested
    class ErrorsMustBeVisible {

        @Test
        @DisplayName("14 项检验单写错 1 项：字段级要报出来，不再靠 70% 阈值蒙过去")
        void singleWrongValueIsVisible() throws Exception {
            Map<String, Object> gt = load(LAB);
            Map<String, Object> ext = copy(gt);
            Map<String, Object> wbc = new LinkedHashMap<>(child(child(ext, "results"), "WBC"));
            wbc.put("value", "999");
            child(ext, "results").put("WBC", wbc);

            EvaluationService.Metrics m = metrics(ext, gt);
            assertTrue(m.errorFields.contains("results: 不匹配"), "错项要进错误字段：" + m.errorFields);
            assertEquals(6 / 7.0, m.fieldRecall, EPS);
            assertEquals(13 / 14.0, m.numericAccuracy, EPS);
        }

        @Test
        @DisplayName("诊断只写半截：不算认出这条诊断")
        void halfDiagnosisMissed() throws Exception {
            Map<String, Object> gt = load(OUTPATIENT);
            Map<String, Object> ext = copy(gt);
            ext.put("preliminary_diagnosis",
                    List.of("十二指肠球部溃疡（A1期）", "幽门螺杆菌", "慢性非萎缩性胃炎伴糜烂"));
            EvaluationService.Metrics m = metrics(ext, gt);
            assertEquals(2 / 3.0, m.diagnosisMatchRate, EPS);
            assertTrue(m.errorFields.contains("preliminary_diagnosis: 不匹配"), m.errorFields.toString());
        }

        @Test
        @DisplayName("主诉换个说法但数字都在：算对；时间写错：算错")
        void complaintRewording() throws Exception {
            Map<String, Object> gt = load(OUTPATIENT);

            Map<String, Object> reworded = copy(gt);
            reworded.put("chief_complaint", "上腹部隐痛反复发作3个月，近1周加重");
            assertTrue(metrics(reworded, gt).errorFields.isEmpty(), "换个说法不该扣分");

            Map<String, Object> wrongWeek = copy(gt);
            wrongWeek.put("chief_complaint", "反复上腹部隐痛3月，加重3周");
            EvaluationService.Metrics m = metrics(wrongWeek, gt);
            assertTrue(m.errorFields.contains("chief_complaint: 不匹配"), "时间写错必须看见：" + m.errorFields);
        }

        @Test
        @DisplayName("术中用药只写药名、剂量全省：药还是那些药，不扣分")
        void doseOmittedStillCounts() throws Exception {
            Map<String, Object> gt = load(SURGERY);
            Map<String, Object> ext = copy(gt);
            Map<String, Object> meds = new LinkedHashMap<>(child(ext, "intraoperative_medications"));
            meds.put("induction", "丙泊酚、舒芬太尼、罗库溴铵");
            ext.put("intraoperative_medications", meds);
            EvaluationService.Metrics m = metrics(ext, gt);
            assertEquals(1.0, m.medicationMatchRate, EPS);
            assertEquals(1.0, m.fieldRecall, EPS);
        }
    }

    @Nested
    class GroupAverage {

        @Test
        @DisplayName("分组平均跳过没得评的样本，并说明每个指标实际数了几份")
        @SuppressWarnings("unchecked")
        void nullsExcludedFromAverage() throws Exception {
            Map<String, Object> lab = load(LAB);
            Map<String, Object> clinic = load(OUTPATIENT);
            Map<String, Object> wrongClinic = copy(clinic);
            List<String> diagnoses = new ArrayList<>((List<String>) wrongClinic.get("preliminary_diagnosis"));
            diagnoses.set(1, "急性胃肠炎");
            wrongClinic.put("preliminary_diagnosis", diagnoses);
            wrongClinic.remove("chief_complaint");

            EvaluationService svc = new EvaluationService();
            List<EvaluationResult> batch = List.of(
                    asResult(LAB, svc.calculateMetrics(copy(lab), lab)),
                    asResult(OUTPATIENT, svc.calculateMetrics(copy(clinic), clinic)),
                    asResult("写错一条诊断、还漏了主诉的门诊病历", svc.calculateMetrics(wrongClinic, clinic)));

            EvaluationService.GroupMetrics gm = svc.summarize(batch);
            // 数值准确率只有检验报告有，平均数就是它自己，样本数 1
            assertEquals(1.0, gm.getAvgNumericAccuracy(), EPS);
            assertEquals(1, gm.getMetricSampleCount().get("numericAccuracy"));
            // 诊断匹配率两份门诊病历参与：一份 1.0、一份 2/3
            assertEquals((1.0 + 2 / 3.0) / 2, gm.getAvgDiagnosisMatchRate(), EPS);
            assertEquals(2, gm.getMetricSampleCount().get("diagnosisMatchRate"));
            assertEquals(3, gm.getMetricSampleCount().get("fieldRecall"));
        }

        @Test
        @DisplayName("整批都没得评：平均是没得评，不是 0")
        void allNullStaysNull() throws Exception {
            Map<String, Object> lab = load(LAB);
            EvaluationService.GroupMetrics gm = new EvaluationService()
                    .summarize(List.of(asResult(LAB, metrics(copy(lab), lab))));
            assertNull(gm.getAvgDiagnosisMatchRate());
            assertEquals(0, gm.getMetricSampleCount().get("diagnosisMatchRate"));
        }
    }
}
