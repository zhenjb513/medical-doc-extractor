package com.hospital.extractor.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.util.Map;

/**
 * 只给 OpenAPI 文档用的响应形状，运行时从没被 new 出来过——接口实际返回的还是
 * {@code ApiResponse<Map<String, Object>>}，那份 Map 一字未动。
 * <p>
 * 加它的原因是 springdoc 推不出 Map 里的键：改之前 {@code GET /api/extraction/{documentId}/result}
 * 在 {@code /api-docs} 里 {@code data} 是个空 object，{@code docCategory}、{@code extractStatus}
 * 这些键一次都不出现，调用方从文档上看不出返回了什么。
 * <p>
 * {@code docCategory} 与 {@code extractStatus} 刻意写成枚举而不是 String：取值清单由 springdoc
 * 从枚举展开，枚举加值文档自动跟上，不会出现两份会互相脱节的清单。
 */
@Data
public class ExtractionResultResponseDoc {

    @Schema(description = "响应码：查到是 200，文档不存在是 404", example = "200")
    private int code;

    @Schema(description = "说明文字", example = "success")
    private String message;

    private ResultData data;

    @Schema(description = "服务端时间戳（毫秒）")
    private long timestamp;

    @Data
    public static class ResultData {

        @Schema(description = "文档ID")
        private Long documentId;

        @Schema(description = "上传时的文件名（保存时已剥掉路径分隔与非法字符）")
        private String fileName;

        @Schema(description = "文档类型；还没解析过文档时为 null")
        private DocumentCategory docCategory;

        @Schema(description = "当前抽取状态")
        private ExtractionStatus extractStatus;

        @Schema(description = "整体置信度：非空字段占抽取字段总数的比例，4 位小数。只有抽取成功时才写入，否则为 null")
        private BigDecimal confidenceScore;

        @Schema(description = "失败说明，成功时为 null")
        private String errorMessage;

        @Schema(description = "结构化抽取结果，字段随文档类型而变；未抽取时为 null")
        private Map<String, Object> extractResult;
    }
}
