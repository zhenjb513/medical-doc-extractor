package com.hospital.extractor.entity;

import com.hospital.extractor.dto.DocumentCategory;
import com.hospital.extractor.dto.ExtractionStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.persistence.*;
import lombok.Data;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Map;

/**
 * 文档实体
 * 存储上传的医疗文档元数据和抽取结果
 */
@Data
@Entity
@Table(name = "document", indexes = {
        @Index(name = "idx_extract_status", columnList = "extract_status"),
        @Index(name = "idx_doc_category", columnList = "doc_category"),
        @Index(name = "idx_created_at", columnList = "created_at")
})
public class Document {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 文件名 */
    @Column(name = "file_name", nullable = false, length = 255)
    private String fileName;

    /** 文件类型：PDF / WORD / IMAGE / TEXT */
    @Column(name = "file_type", nullable = false, length = 50)
    private String fileType;

    /** 文件大小（字节） */
    @Column(name = "file_size", nullable = false)
    private Long fileSize;

    /** 文件存储路径 */
    @Column(name = "file_path", nullable = false, length = 500)
    private String filePath;

    /** 页数 */
    @Column(name = "page_count")
    private Integer pageCount = 0;

    /** 文档分类：DISCHARGE_SUMMARY / LAB_REPORT / OUTPATIENT_RECORD / UNKNOWN */
    @Column(name = "doc_category", length = 50)
    @Schema(implementation = DocumentCategory.class)
    private String docCategory;

    /** 抽取状态：PENDING / PROCESSING / COMPLETED / FAILED */
    @Column(name = "extract_status", nullable = false, length = 20)
    @Schema(implementation = ExtractionStatus.class)
    private String extractStatus = "PENDING";

    /** 抽取结果（JSON） */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "extract_result", columnDefinition = "json")
    private Map<String, Object> extractResult;

    /** 整体置信度（0-1） */
    @Column(name = "confidence_score", precision = 5, scale = 4)
    private BigDecimal confidenceScore;

    /** 错误信息 */
    @Column(name = "error_message", columnDefinition = "text")
    private String errorMessage;

    /** 创建时间 */
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    /** 更新时间 */
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt = LocalDateTime.now();

    @PreUpdate
    public void preUpdate() {
        this.updatedAt = LocalDateTime.now();
    }
}