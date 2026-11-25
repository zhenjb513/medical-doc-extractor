package com.hospital.extractor.repository;

import com.hospital.extractor.entity.EvaluationResult;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * 评估结果数据访问接口
 */
@Repository
public interface EvaluationResultRepository extends JpaRepository<EvaluationResult, Long> {

    /**
     * 按批次ID查询评估结果
     */
    List<EvaluationResult> findByEvalBatchIdOrderByCreatedAtDesc(String evalBatchId);

    /**
     * 最后落库的那条评估记录，用来把"最新批次"解析成批次ID
     */
    EvaluationResult findFirstByOrderByCreatedAtDescIdDesc();

    /**
     * 库里一共有多少个批次，用于说明汇总数字是不是混了历代评估
     */
    @Query("SELECT COUNT(DISTINCT e.evalBatchId) FROM EvaluationResult e")
    long countEvalBatches();

    /**
     * 按文档ID查询评估结果
     */
    List<EvaluationResult> findByDocumentIdOrderByCreatedAtDesc(Long documentId);

    /**
     * 删除文档时清掉它的评估结果，理由同 ExtractionHistoryRepository.deleteByDocumentId
     */
    void deleteByDocumentId(Long documentId);

    /**
     * 查询所有批次ID（去重，按时间倒序）
     */
    @Query("SELECT DISTINCT e.evalBatchId FROM EvaluationResult e ORDER BY e.createdAt DESC")
    List<String> findDistinctBatchIds();

    /**
     * 按批次统计平均指标
     */
    @Query("SELECT AVG(e.fieldRecall), AVG(e.fieldPrecision), AVG(e.f1Score), " +
           "AVG(e.numericAccuracy), AVG(e.abnormalAccuracy), COUNT(e) " +
           "FROM EvaluationResult e WHERE e.evalBatchId = :batchId")
    List<Object[]> calculateBatchAverages(@Param("batchId") String batchId);

    /**
     * 按文档类型统计平均指标
     */
    @Query("SELECT e.docCategory, AVG(e.f1Score), COUNT(e) " +
           "FROM EvaluationResult e WHERE e.evalBatchId = :batchId " +
           "GROUP BY e.docCategory")
    List<Object[]> calculateCategoryAverages(@Param("batchId") String batchId);
}