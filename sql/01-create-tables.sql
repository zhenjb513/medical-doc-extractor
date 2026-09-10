-- ============================================================
-- 医疗文档智能结构化抽取系统 - 数据库建表脚本
-- 数据库：MySQL 8.0+
-- 字符集：utf8mb4
-- ============================================================

-- 创建数据库
CREATE DATABASE IF NOT EXISTS medical_extractor
  DEFAULT CHARACTER SET utf8mb4
  DEFAULT COLLATE utf8mb4_unicode_ci;

USE medical_extractor;

-- ============================================================
-- 1. 文档表（document）
-- 存储上传的医疗文档元数据和抽取结果
-- ============================================================
DROP TABLE IF EXISTS document;
CREATE TABLE document (
    id                  BIGINT          NOT NULL AUTO_INCREMENT  COMMENT '主键ID',
    file_name           VARCHAR(255)    NOT NULL                 COMMENT '文件名',
    file_type           VARCHAR(50)     NOT NULL                 COMMENT '文件类型：PDF/WORD/IMAGE/TEXT',
    file_size           BIGINT          NOT NULL                 COMMENT '文件大小（字节）',
    file_path           VARCHAR(500)    NOT NULL                 COMMENT '文件存储路径',
    page_count          INT             NOT NULL DEFAULT 0       COMMENT '页数',
    doc_category        VARCHAR(50)     DEFAULT NULL             COMMENT '文档分类：DISCHARGE_SUMMARY/LAB_REPORT/OUTPATIENT_RECORD/UNKNOWN',
    extract_status      VARCHAR(20)     NOT NULL DEFAULT 'PENDING' COMMENT '抽取状态：PENDING/PROCESSING/COMPLETED/FAILED',
    extract_result      JSON            DEFAULT NULL             COMMENT '抽取结果（JSON）',
    confidence_score    DECIMAL(5,4)    DEFAULT NULL             COMMENT '整体置信度（0-1）',
    error_message       TEXT            DEFAULT NULL             COMMENT '错误信息',
    created_at          DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at          DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    INDEX idx_extract_status (extract_status),
    INDEX idx_doc_category (doc_category),
    INDEX idx_created_at (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='文档表';

-- ============================================================
-- 2. 抽取历史表（extraction_history）
-- 记录每次抽取的完整过程（原始文本、Prompt、模型输出、解析结果）
-- ============================================================
DROP TABLE IF EXISTS extraction_history;
CREATE TABLE extraction_history (
    id                  BIGINT          NOT NULL AUTO_INCREMENT  COMMENT '主键ID',
    document_id         BIGINT          NOT NULL                 COMMENT '文档ID',
    original_text       LONGTEXT        DEFAULT NULL             COMMENT '原始文本（解析/OCR后的文本）',
    prompt              LONGTEXT        DEFAULT NULL             COMMENT '发送给大模型的Prompt',
    model_output        LONGTEXT        DEFAULT NULL             COMMENT '大模型原始输出',
    extract_result      JSON            DEFAULT NULL             COMMENT '解析后的抽取结果（JSON）',
    duration_ms         BIGINT          DEFAULT NULL             COMMENT '抽取耗时（毫秒）',
    retry_count         INT             NOT NULL DEFAULT 0       COMMENT '重试次数',
    success             TINYINT(1)      NOT NULL DEFAULT 1       COMMENT '是否成功：1成功/0失败',
    error_message       TEXT            DEFAULT NULL             COMMENT '错误信息',
    created_at          DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    INDEX idx_document_id (document_id),
    INDEX idx_created_at (created_at),
    CONSTRAINT fk_extraction_history_document FOREIGN KEY (document_id) REFERENCES document(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='抽取历史表';

-- ============================================================
-- 3. 评估结果表（evaluation_result）
-- 记录每次评估的详细指标
-- ============================================================
DROP TABLE IF EXISTS evaluation_result;
CREATE TABLE evaluation_result (
    id                      BIGINT          NOT NULL AUTO_INCREMENT  COMMENT '主键ID',
    eval_batch_id           VARCHAR(64)     NOT NULL                 COMMENT '评估批次ID',
    document_id             BIGINT          NOT NULL                 COMMENT '文档ID',
    document_name           VARCHAR(255)    DEFAULT NULL             COMMENT '文档名称（冗余）',
    doc_category            VARCHAR(50)     DEFAULT NULL             COMMENT '文档类型',
    field_recall            DECIMAL(5,4)    DEFAULT NULL             COMMENT '字段召回率',
    field_precision         DECIMAL(5,4)    DEFAULT NULL             COMMENT '字段精确率',
    f1_score                DECIMAL(5,4)    DEFAULT NULL             COMMENT 'F1值',
    numeric_accuracy        DECIMAL(5,4)    DEFAULT NULL             COMMENT '数值准确率',
    abnormal_accuracy       DECIMAL(5,4)    DEFAULT NULL             COMMENT '异常识别准确率',
    diagnosis_match_rate    DECIMAL(5,4)    DEFAULT NULL             COMMENT '诊断匹配率',
    medication_match_rate   DECIMAL(5,4)    DEFAULT NULL             COMMENT '用药匹配率',
    total_fields            INT             DEFAULT NULL             COMMENT '总字段数',
    matched_fields          INT             DEFAULT NULL             COMMENT '匹配字段数',
    error_fields            JSON            DEFAULT NULL             COMMENT '错误字段列表（JSON数组）',
    created_at              DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    INDEX idx_eval_batch_id (eval_batch_id),
    INDEX idx_document_id (document_id),
    INDEX idx_doc_category (doc_category),
    CONSTRAINT fk_evaluation_result_document FOREIGN KEY (document_id) REFERENCES document(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='评估结果表';

-- ============================================================
-- 4. 初始化数据（可选）
-- ============================================================

-- 插入测试文档（可选，用于快速验证）
-- INSERT INTO document (file_name, file_type, file_size, file_path, page_count, doc_category, extract_status)
-- VALUES
-- ('出院小结-心内科-张三.txt', 'TEXT', 3546, 'D:/AI/medical-doc-extractor/sim_data/出院小结-心内科-张三.txt', 1, 'DISCHARGE_SUMMARY', 'PENDING'),
-- ('出院小结-呼吸科-李四.txt', 'TEXT', 3844, 'D:/AI/medical-doc-extractor/sim_data/出院小结-呼吸科-李四.txt', 1, 'DISCHARGE_SUMMARY', 'PENDING'),
-- ('出院小结-普外科-王五.txt', 'TEXT', 4806, 'D:/AI/medical-doc-extractor/sim_data/出院小结-普外科-王五.txt', 1, 'DISCHARGE_SUMMARY', 'PENDING'),
-- ('检验报告-血常规-张三.txt', 'TEXT', 3271, 'D:/AI/medical-doc-extractor/sim_data/检验报告-血常规-张三.txt', 1, 'LAB_REPORT', 'PENDING'),
-- ('检验报告-生化全项-李四.txt', 'TEXT', 7747, 'D:/AI/medical-doc-extractor/sim_data/检验报告-生化全项-李四.txt', 1, 'LAB_REPORT', 'PENDING'),
-- ('门诊病历-赵六.txt', 'TEXT', 5247, 'D:/AI/medical-doc-extractor/sim_data/门诊病历-赵六.txt', 1, 'OUTPATIENT_RECORD', 'PENDING');

-- ============================================================
-- 5. 查询验证
-- ============================================================

-- 查看所有表
-- SHOW TABLES;

-- 查看表结构
-- DESC document;
-- DESC extraction_history;
-- DESC evaluation_result;

-- 查看文档统计
-- SELECT extract_status, COUNT(*) FROM document GROUP BY extract_status;
-- SELECT doc_category, COUNT(*) FROM document GROUP BY doc_category;
