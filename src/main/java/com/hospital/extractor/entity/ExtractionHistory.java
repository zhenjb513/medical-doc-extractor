package com.hospital.extractor.entity;

import jakarta.persistence.*;
import lombok.Data;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 抽取历史实体
 * 记录每次抽取的完整过程（原始文本、Prompt、模型输出、解析结果）
 */
@Data
@Entity
@Table(name = "extraction_history", indexes = {
        @Index(name = "idx_document_id", columnList = "document_id"),
        @Index(name = "idx_created_at", columnList = "created_at")
})
public class ExtractionHistory {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 文档ID */
    @Column(name = "document_id", nullable = false)
    private Long documentId;

    /** 原始文本（解析/OCR后的文本） */
    @Column(name = "original_text", columnDefinition = "longtext")
    private String originalText;

    /** 发送给大模型的Prompt */
    @Column(name = "prompt", columnDefinition = "longtext")
    private String prompt;

    /** 大模型原始输出 */
    @Column(name = "model_output", columnDefinition = "longtext")
    private String modelOutput;

    /** 解析后的抽取结果（JSON） */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "extract_result", columnDefinition = "json")
    private Map<String, Object> extractResult;

    /** 抽取耗时（毫秒） */
    @Column(name = "duration_ms")
    private Long durationMs;

    /** 重试次数 */
    @Column(name = "retry_count")
    private Integer retryCount = 0;

    /** 是否成功 */
    @Column(name = "success")
    private Boolean success = true;

    /** 错误信息 */
    @Column(name = "error_message", columnDefinition = "text")
    private String errorMessage;

    /** 创建时间 */
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt = LocalDateTime.now();
}
