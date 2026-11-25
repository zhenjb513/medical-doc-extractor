package com.hospital.extractor.repository;

import com.hospital.extractor.entity.ExtractionHistory;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * 抽取历史数据访问接口
 */
@Repository
public interface ExtractionHistoryRepository extends JpaRepository<ExtractionHistory, Long> {

    /**
     * 按文档ID查询抽取历史（按时间倒序）
     */
    List<ExtractionHistory> findByDocumentIdOrderByCreatedAtDesc(Long documentId);

    /**
     * 按文档ID查询最近一次成功的抽取记录
     */
    ExtractionHistory findFirstByDocumentIdAndSuccessTrueOrderByCreatedAtDesc(Long documentId);

    /**
     * 统计文档的抽取次数
     */
    long countByDocumentId(Long documentId);

    /**
     * 删除文档时清掉它的全部抽取历史。
     * 表之间没有 JPA 关系，只有 sql/01-create-tables.sql 里的外键会级联；
     * 表若是 Hibernate ddl-auto 建出来的，不显式删就留下孤儿行。
     */
    void deleteByDocumentId(Long documentId);
}
