package com.hospital.extractor.service;

import com.hospital.extractor.entity.Document;
import com.hospital.extractor.repository.DocumentRepository;
import com.hospital.extractor.repository.EvaluationResultRepository;
import com.hospital.extractor.repository.ExtractionHistoryRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.InOrder;
import org.mockito.Mockito;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.only;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 删一份文档要把它带出来的抽取历史和评估结果一起带走。
 * 表之间没有配 JPA 关系，光靠 documentRepository.delete 能不能清干净，
 * 完全取决于建表 SQL 里那条外键有没有 ON DELETE CASCADE —— 所以服务层必须自己删。
 */
class DocumentDeleteCleanupTest {

    private final DocumentRepository documents = mock(DocumentRepository.class);
    private final ExtractionHistoryRepository histories = mock(ExtractionHistoryRepository.class);
    private final EvaluationResultRepository evaluations = mock(EvaluationResultRepository.class);

    private DocumentService service() {
        DocumentService service = new DocumentService();
        ReflectionTestUtils.setField(service, "documentRepository", documents);
        ReflectionTestUtils.setField(service, "extractionHistoryRepository", histories);
        ReflectionTestUtils.setField(service, "evaluationResultRepository", evaluations);
        return service;
    }

    private Document existingDoc(String filePath) {
        Document document = new Document();
        document.setId(7L);
        document.setFileName("入院记录.pdf");
        document.setFilePath(filePath);
        when(documents.findById(7L)).thenReturn(Optional.of(document));
        return document;
    }

    @Test
    @DisplayName("先清子记录，再删主记录")
    void childrenDeletedBeforeDocument() {
        Document document = existingDoc("uploads/ab12cd34_入院记录.pdf");

        assertTrue(service().delete(7L));

        InOrder order = inOrder(histories, evaluations, documents);
        order.verify(histories).deleteByDocumentId(7L);
        order.verify(evaluations).deleteByDocumentId(7L);
        order.verify(documents).delete(document);
    }

    @Test
    @DisplayName("只清这一份文档的子记录")
    void onlyThisDocumentIsTargeted() {
        existingDoc("uploads/ab12cd34_入院记录.pdf");

        service().delete(7L);

        verify(histories, times(1)).deleteByDocumentId(7L);
        verify(evaluations, times(1)).deleteByDocumentId(7L);
        verify(histories, only()).deleteByDocumentId(anyLong());
        verify(evaluations, only()).deleteByDocumentId(anyLong());
        verify(documents, times(1)).delete(any(Document.class));
    }

    @Test
    @DisplayName("库里的引用清掉之后才动磁盘上的原件")
    void fileRemovedAfterRowsAreGone(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("ab12cd34_入院记录.pdf");
        Files.write(file, new byte[]{1, 2, 3});
        existingDoc(file.toString());
        // 删主记录那一刻文件必须还在，否则就是先动了磁盘、后清库
        Mockito.doAnswer(inv -> {
            assertTrue(Files.exists(file), "文件在库记录之前就被删掉了");
            return null;
        }).when(documents).delete(any(Document.class));

        assertTrue(service().delete(7L));

        assertFalse(Files.exists(file), "文档记录删了，原件还留在磁盘上");
        verify(documents).delete(any(Document.class));
    }

    /**
     * 用一个删不掉的 paths 当原件（非空目录，Windows 和 Linux 上都删不掉）：
     * 文件删失败只是磁盘上留个没人引用的原件，不该把异常抛给调用方、更不该回滚已经清掉的记录。
     */
    @Test
    @DisplayName("原件删不掉时删除照常完成，异常不外抛")
    void stubbornFileDoesNotBreakDelete(@TempDir Path dir) throws IOException {
        Path busy = dir.resolve("busy-dir");
        Files.createDirectory(busy);
        Files.write(busy.resolve("inner.pdf"), new byte[]{9});
        existingDoc(busy.toString());

        assertTrue(service().delete(7L));

        assertTrue(Files.exists(busy), "预置的删不掉的目录被删掉了，这条用例的前提没成立");
        verify(documents).delete(any(Document.class));
    }

    @Test
    @DisplayName("文档不存在就什么都不动")
    void missingDocumentTouchesNothing(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("still-here.pdf");
        Files.write(file, new byte[]{5});
        when(documents.findById(99L)).thenReturn(Optional.empty());

        assertFalse(service().delete(99L));

        assertTrue(Files.exists(file));
        verifyNoInteractions(histories, evaluations);
        verify(documents, never()).delete(any(Document.class));
    }
}
