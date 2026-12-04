package com.hospital.extractor.controller;

import com.hospital.extractor.dto.ApiResponse;
import com.hospital.extractor.dto.DocumentCategory;
import com.hospital.extractor.dto.DocumentListResponseDoc;
import com.hospital.extractor.dto.ExtractionStatus;
import com.hospital.extractor.entity.Document;
import com.hospital.extractor.service.DocumentParserService;
import com.hospital.extractor.service.DocumentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * 文档管理控制器
 * 提供文档上传、列表、详情、删除、解析等API接口
 */
@Slf4j
@RestController
@RequestMapping("/api/document")
public class DocumentController {

    @Autowired
    private DocumentService documentService;

    /**
     * 上传文档
     * POST /api/document/upload
     */
    @PostMapping("/upload")
    public ApiResponse<Document> upload(@RequestParam("file") MultipartFile file) throws IOException {
        log.info("收到文档上传请求: {}", file.getOriginalFilename());
        Document document = documentService.upload(file);
        return ApiResponse.success("上传成功", document);
    }

    /**
     * 文档列表（分页）
     * GET /api/document/list?page=0&size=10&extractStatus=PENDING&docCategory=DISCHARGE_SUMMARY
     */
    @Operation(summary = "文档列表（分页）",
            responses = @io.swagger.v3.oas.annotations.responses.ApiResponse(
                    responseCode = "200",
                    content = @Content(schema = @Schema(implementation = DocumentListResponseDoc.class))))
    @GetMapping("/list")
    public ApiResponse<Map<String, Object>> list(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size,
            @Parameter(description = "按抽取状态筛选，留空=不限", schema = @Schema(implementation = ExtractionStatus.class))
            @RequestParam(required = false) String extractStatus,
            @Parameter(description = "按文档类型筛选，留空=不限", schema = @Schema(implementation = DocumentCategory.class))
            @RequestParam(required = false) String docCategory) {

        log.info("查询文档列表: page={}, size={}, extractStatus={}, docCategory={}",
                page, size, extractStatus, docCategory);

        Page<Document> documentPage = documentService.list(page, size, extractStatus, docCategory);

        Map<String, Object> result = new HashMap<>();
        result.put("content", documentPage.getContent());
        result.put("totalElements", documentPage.getTotalElements());
        result.put("totalPages", documentPage.getTotalPages());
        result.put("currentPage", documentPage.getNumber());
        result.put("pageSize", documentPage.getSize());

        return ApiResponse.success(result);
    }

    /**
     * 文档详情
     * GET /api/document/{id}
     */
    @GetMapping("/{id}")
    public ApiResponse<Document> getById(@PathVariable Long id) {
        log.info("查询文档详情: {}", id);
        Optional<Document> docOpt = documentService.getById(id);
        if (docOpt.isEmpty()) {
            return ApiResponse.error(404, "文档不存在");
        }
        return ApiResponse.success(docOpt.get());
    }

    /**
     * 删除文档
     * DELETE /api/document/{id}
     */
    @DeleteMapping("/{id}")
    public ApiResponse<String> delete(@PathVariable Long id) {
        log.info("删除文档: {}", id);
        boolean success = documentService.delete(id);
        if (success) {
            return ApiResponse.success("删除成功", "文档ID: " + id);
        } else {
            return ApiResponse.error(404, "文档不存在");
        }
    }

    /**
     * 解析文档（提取文本）
     * POST /api/document/{id}/parse
     */
    @PostMapping("/{id}/parse")
    public ApiResponse<Map<String, Object>> parse(@PathVariable Long id) {
        log.info("解析文档: {}", id);

        Optional<Document> docOpt = documentService.getById(id);
        if (docOpt.isEmpty()) {
            return ApiResponse.error(404, "文档不存在");
        }

        DocumentParserService.ParseResult parseResult = documentService.parseDocument(id);

        Map<String, Object> result = new HashMap<>();
        result.put("success", parseResult.isSuccess());
        result.put("errorMessage", parseResult.getErrorMessage());
        result.put("fileType", parseResult.getFileType());
        result.put("pageCount", parseResult.getPageCount());
        result.put("ocrUsed", parseResult.isOcrUsed());
        result.put("textCoverage", parseResult.getTextCoverage());
        result.put("textQuality", parseResult.getTextQuality());
        result.put("cjkRatio", parseResult.getCjkRatio());
        result.put("durationMs", parseResult.getDurationMs());
        result.put("textLength", parseResult.getText() != null ? parseResult.getText().length() : 0);
        // 不返回完整文本（可能很长），只返回前500字符预览
        if (parseResult.getText() != null && parseResult.getText().length() > 500) {
            result.put("textPreview", parseResult.getText().substring(0, 500) + "...");
        } else {
            result.put("textPreview", parseResult.getText());
        }

        if (parseResult.isSuccess()) {
            return ApiResponse.success("解析成功", result);
        } else {
            return ApiResponse.error("解析失败: " + parseResult.getErrorMessage(), result);
        }
    }

    /**
     * 获取文档解析后的完整文本
     * GET /api/document/{id}/text
     */
    @GetMapping("/{id}/text")
    public ApiResponse<String> getText(@PathVariable Long id) {
        log.info("获取文档文本: {}", id);
        // 这里简化处理，实际应该从抽取历史中获取
        Optional<Document> docOpt = documentService.getById(id);
        if (docOpt.isEmpty()) {
            return ApiResponse.error(404, "文档不存在");
        }
        // 重新解析获取文本
        DocumentParserService.ParseResult parseResult = documentService.parseDocument(id);
        if (parseResult.isSuccess()) {
            return ApiResponse.success(parseResult.getText());
        } else {
            return ApiResponse.error("获取文本失败: " + parseResult.getErrorMessage());
        }
    }
}
