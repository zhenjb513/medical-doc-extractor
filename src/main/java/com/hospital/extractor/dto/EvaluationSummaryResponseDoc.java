package com.hospital.extractor.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.Map;

/**
 * 只给 OpenAPI 文档用的响应形状，运行时的 {@code EvaluationSummaryResponseDoc} 从没被 new 出来过——
 * 接口实际返回的还是 {@code ApiResponse<Map<String, Object>>}，那份 Map 一字未动。
 * <p>
 * 加它的原因是 springdoc 推不出 Map 里的键：改之前 {@code GET /api/evaluation/summary} 在
 * {@code /api-docs} 里 {@code data} 是个空 object，{@code avgF1Score} 一次都不出现，
 * 而 README 引用评估数字时点名的正是这几个键。
 * <p>
 * 数字口径以 {@code EvaluationService.summarize} 为准：某项在这批文档上全为 null 时返回 null
 * （表示「这项没评」），不会被当成 0 拉低平均；{@code metricSampleCount} 用来说明每个平均数
 * 由几份文档贡献。
 */
@Data
public class EvaluationSummaryResponseDoc {

    @Schema(description = "响应码，恒 200（没有评估记录也是 200，靠 totalEvaluations=0 表达）", example = "200")
    private int code;

    @Schema(description = "说明文字", example = "success")
    private String message;

    private SummaryData data;

    @Schema(description = "服务端时间戳（毫秒）")
    private long timestamp;

    @Data
    public static class SummaryData {

        @Schema(description = "统计范围：latest=最新一轮，batch=指定的那一批，all=库里所有批次混算（混算的数字不对外引用）",
                example = "latest", allowableValues = {"latest", "batch", "all"})
        private String scope;

        @Schema(description = "本轮评估批次ID，可用它去 /api/evaluation/batch/{batchId} 捞明细。scope=all 时为 null")
        private String evalBatchId;

        @Schema(description = "库里一共有过多少个评估批次，用来看这个汇总是否混了历代结果")
        private long batchCount;

        @Schema(description = "本次纳入统计的评估记录条数。为 0 时下面所有平均值都不出现")
        private int totalEvaluations;

        @Schema(description = "字段召回率平均，0-1。这批记录里该项全为 null 时返回 null（表示没评，不是 0）")
        private Double avgFieldRecall;

        @Schema(description = "字段精确率平均，0-1。取值规则同 avgFieldRecall")
        private Double avgFieldPrecision;

        @Schema(description = "F1 平均，0-1。取值规则同 avgFieldRecall")
        private Double avgF1Score;

        @Schema(description = "数值字段准确率平均，0-1。取值规则同 avgFieldRecall")
        private Double avgNumericAccuracy;

        @Schema(description = "异常标记准确率平均，0-1。取值规则同 avgFieldRecall")
        private Double avgAbnormalAccuracy;

        @Schema(description = "诊断匹配率平均，0-1。取值规则同 avgFieldRecall")
        private Double avgDiagnosisMatchRate;

        @Schema(description = "用药匹配率平均，0-1。取值规则同 avgFieldRecall")
        private Double avgMedicationMatchRate;

        @Schema(description = "每个平均数实际由几条记录贡献，键名与上面的指标同名。用来区分「7 条都在评这项」和「7 条里只有 2 条有这项」")
        private Map<String, Integer> metricSampleCount;

        @Schema(description = "按文档类型分组的小计，键是 docCategory 的取值，值里只有样本数和四个平均")
        private Map<String, TypeStats> byDocType;
    }

    @Data
    public static class TypeStats {

        @Schema(description = "这一类文档的条数")
        private int sampleCount;

        @Schema(description = "这一类的 F1 平均，全为 null 时返回 null")
        private Double avgF1;

        @Schema(description = "这一类的字段召回率平均，全为 null 时返回 null")
        private Double avgRecall;

        @Schema(description = "这一类的字段精确率平均，全为 null 时返回 null")
        private Double avgPrecision;

        @Schema(description = "这一类里每个平均数由几条记录贡献，键名同指标名")
        private Map<String, Integer> metricSampleCount;
    }
}
