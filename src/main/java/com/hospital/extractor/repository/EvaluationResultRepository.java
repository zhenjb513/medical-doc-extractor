package com.hospital.extractor.repository;

import com.hospital.extractor.entity.EvaluationResult;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * 评估结果数据访问接口
 * <p>
 * 汇总平均一律在 Java 侧算（{@code EvaluationService.summarize}），不要在这里加 {@code AVG()} 聚合查询：
 * 那套算法要跳过「这项没评」的 NULL 并记录每项由几份文档贡献，SQL 聚合给不出 {@code metricSampleCount}。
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
}
