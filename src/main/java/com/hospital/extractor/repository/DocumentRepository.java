package com.hospital.extractor.repository;

import com.hospital.extractor.entity.Document;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * 文档数据访问接口
 */
@Repository
public interface DocumentRepository extends JpaRepository<Document, Long> {

    /**
     * 按抽取状态查询
     */
    List<Document> findByExtractStatus(String extractStatus);

    /**
     * 按文档分类查询
     */
    List<Document> findByDocCategory(String docCategory);

    /**
     * 分页查询（支持状态和分类筛选）
     */
    @Query("SELECT d FROM Document d WHERE " +
           "(:extractStatus IS NULL OR d.extractStatus = :extractStatus) AND " +
           "(:docCategory IS NULL OR d.docCategory = :docCategory) " +
           "ORDER BY d.createdAt DESC")
    Page<Document> findByConditions(@Param("extractStatus") String extractStatus,
                                     @Param("docCategory") String docCategory,
                                     Pageable pageable);

    /**
     * 统计各状态文档数量
     */
    @Query("SELECT d.extractStatus, COUNT(d) FROM Document d GROUP BY d.extractStatus")
    List<Object[]> countByStatus();

    /**
     * 统计各类型文档数量
     */
    @Query("SELECT d.docCategory, COUNT(d) FROM Document d GROUP BY d.docCategory")
    List<Object[]> countByCategory();
}
