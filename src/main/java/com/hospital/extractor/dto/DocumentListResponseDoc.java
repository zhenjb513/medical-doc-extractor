package com.hospital.extractor.dto;

import com.hospital.extractor.entity.Document;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/**
 * 只给 OpenAPI 文档用的响应形状，运行时的 {@code DocumentListResponseDoc} 从没被 new 出来过——
 * 接口实际返回的还是 {@code ApiResponse<Map<String, Object>>}，那份 Map 一字未动。
 * <p>
 * 加它的原因是 springdoc 推不出 Map 里的键：改之前 {@code GET /api/document/list} 在
 * {@code /api-docs} 里 {@code data} 是个空 object，调用方看不出分页字段叫什么、也看不出
 * {@code content} 里装的就是 {@code Document}。
 * <p>
 * {@code content} 直接引 {@link Document}，不重抄一份字段：实体上加过
 * {@code @Schema(implementation = ...)} 的 {@code docCategory}、{@code extractStatus}
 * 会自动带出取值清单，文档只有一份真相。
 */
@Data
public class DocumentListResponseDoc {

    @Schema(description = "响应码，恒 200（查不到数据是空列表，不是错误）", example = "200")
    private int code;

    @Schema(description = "说明文字", example = "success")
    private String message;

    private PageData data;

    @Schema(description = "服务端时间戳（毫秒）")
    private long timestamp;

    @Data
    public static class PageData {

        @Schema(description = "当前页的文档，按 id 顺序（无显式排序时由数据库决定）")
        private List<Document> content;

        @Schema(description = "符合筛选条件的文档总数（跨所有页）")
        private long totalElements;

        @Schema(description = "总页数，等于 ceil(totalElements / pageSize)")
        private int totalPages;

        @Schema(description = "当前页码，从 0 开始")
        private int currentPage;

        @Schema(description = "每页条数，即请求里的 size")
        private int pageSize;
    }
}
