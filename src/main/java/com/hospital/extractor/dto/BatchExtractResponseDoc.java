package com.hospital.extractor.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/**
 * 只给 OpenAPI 文档用的响应形状，运行时的 {@code BatchExtractResponseDoc} 从没被 new 出来过。
 * <p>
 * 批量接口实际返回 {@code ApiResponse<Map<String, Object>>}，springdoc 推不出 Map 里的键，
 * 改之前 {@code /api-docs} 里 {@code data} 是一个空 object，{@code failureCode} 出现 0 次，
 * 调用方从文档上看不出「整批 200、失败原因看每条的类别码」这个约定。
 * <p>
 * {@code failureCode} 这里刻意写成 {@link ExtractionFailureCode} 枚举而不是 String：取值清单由
 * springdoc 从枚举展开，枚举里加一类文档自动跟上，不会出现两份会互相脱节的清单。
 */
@Data
public class BatchExtractResponseDoc {

    @Schema(description = "批次级状态码。整批成功或部分失败都是 200；只有参数问题（空列表、超过上限）才是 400")
    private int code;

    @Schema(description = "批次级说明", example = "批量抽取完成")
    private String message;

    private BatchData data;

    @Schema(description = "服务端时间戳（毫秒）")
    private long timestamp;

    @Data
    public static class BatchData {

        @Schema(description = "本次提交的文档份数")
        private int totalCount;

        @Schema(description = "抽取成功的份数")
        private int successCount;

        @Schema(description = "抽取失败的份数，逐条原因看 results[] 里的 failureCode")
        private int failedCount;

        @Schema(description = "每份文档的结果，顺序与提交的 documentIds 一致")
        private List<BatchItem> results;
    }

    @Data
    public static class BatchItem {

        @Schema(description = "文档ID")
        private Long documentId;

        @Schema(description = "这一份是否抽取成功。整批 200 时靠这个字段区分成败")
        private boolean success;

        @Schema(description = "这一份的耗时（毫秒）。走异常兜底的那条不带这个键")
        private Long durationMs;

        @Schema(description = "重试次数，模型输出解析不了才会重试。走异常兜底的那条不带这个键")
        private Integer retryCount;

        @Schema(description = "失败说明，成功时为 null。只含类别与上下文，不含厂商错误原文或服务器路径")
        private String errorMessage;

        @Schema(description = "失败类别码，成功时为 null。每项对应的 HTTP 状态和建议见该枚举")
        private ExtractionFailureCode failureCode;
    }
}
