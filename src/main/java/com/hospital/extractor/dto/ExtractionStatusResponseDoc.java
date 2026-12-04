package com.hospital.extractor.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 只给 OpenAPI 文档用的响应形状，运行时的 {@code ExtractionStatusResponseDoc} 从没被 new 出来过——
 * 接口实际返回的还是 {@code ApiResponse<Map<String, Object>>}，那份 Map 一字未动。
 * <p>
 * 加它的原因是 springdoc 推不出 Map 里的键：改之前 {@code GET /api/extraction/{documentId}/status}
 * 在 {@code /api-docs} 里 {@code data} 是个空 object，调用方看不出轮询该读哪个字段。
 * <p>
 * 和 {@link ExtractionResultResponseDoc} 的差别只有一处：这个接口不返回 {@code extractResult}，
 * 想拿抽取出来的字段得走 {@code /result}。两个类型都刻意写成枚举而不是 String，取值清单由
 * springdoc 从枚举展开，不会出现两份会互相脱节的清单。
 */
@Data
public class ExtractionStatusResponseDoc {

    @Schema(description = "响应码：查到是 200，文档不存在是 404", example = "200")
    private int code;

    @Schema(description = "说明文字", example = "success")
    private String message;

    private StatusData data;

    @Schema(description = "服务端时间戳（毫秒）")
    private long timestamp;

    @Data
    public static class StatusData {

        @Schema(description = "文档ID")
        private Long documentId;

        @Schema(description = "上传时的文件名")
        private String fileName;

        @Schema(description = "当前抽取状态，前端轮询就读这一个键")
        private ExtractionStatus extractStatus;

        @Schema(description = "整体置信度：非空字段占抽取字段总数的比例，4 位小数。只有抽取成功时才写入，否则为 null")
        private BigDecimal confidenceScore;

        @Schema(description = "失败说明，成功或未抽取时为 null")
        private String errorMessage;

        @Schema(description = "最后一次状态变更时间")
        private LocalDateTime updatedAt;
    }
}
