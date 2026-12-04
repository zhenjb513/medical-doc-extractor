package com.hospital.extractor.entity;

import com.hospital.extractor.dto.DocumentCategory;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.persistence.*;
import lombok.Data;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 评估结果实体
 * 记录每次评估的详细指标
 */
@Data
@Entity
@Table(name = "evaluation_result", indexes = {
        @Index(name = "idx_eval_batch_id", columnList = "eval_batch_id"),
        @Index(name = "idx_document_id", columnList = "document_id"),
        @Index(name = "idx_doc_category", columnList = "doc_category")
})
public class EvaluationResult {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 评估批次ID */
    @Column(name = "eval_batch_id", nullable = false, length = 64)
    private String evalBatchId;

    /** 文档ID */
    @Column(name = "document_id", nullable = false)
    private Long documentId;

    /** 文档名称（冗余） */
    @Column(name = "document_name", length = 255)
    private String documentName;

    /** 文档类型 */
    @Column(name = "doc_category", length = 50)
    @Schema(implementation = DocumentCategory.class)
    private String docCategory;

    /** 字段召回率 */
    @Column(name = "field_recall", precision = 5, scale = 4)
    private BigDecimal fieldRecall;

    /** 字段精确率 */
    @Column(name = "field_precision", precision = 5, scale = 4)
    private BigDecimal fieldPrecision;

    /** F1值 */
    @Column(name = "f1_score", precision = 5, scale = 4)
    private BigDecimal f1Score;

    /** 数值准确率 */
    @Column(name = "numeric_accuracy", precision = 5, scale = 4)
    private BigDecimal numericAccuracy;

    /** 异常识别准确率 */
    @Column(name = "abnormal_accuracy", precision = 5, scale = 4)
    private BigDecimal abnormalAccuracy;

    /** 诊断匹配率 */
    @Column(name = "diagnosis_match_rate", precision = 5, scale = 4)
    private BigDecimal diagnosisMatchRate;

    /** 用药匹配率 */
    @Column(name = "medication_match_rate", precision = 5, scale = 4)
    private BigDecimal medicationMatchRate;

    /** 总字段数 */
    @Column(name = "total_fields")
    private Integer totalFields;

    /** 匹配字段数 */
    @Column(name = "matched_fields")
    private Integer matchedFields;

    /** 错误字段列表（JSON） */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "error_fields", columnDefinition = "json")
    private List<String> errorFields;

    /** 创建时间 */
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt = LocalDateTime.now();
}