package com.hospital.extractor.service;

import com.hospital.extractor.entity.Document;
import com.hospital.extractor.repository.DocumentRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 上传落盘的两条底线：文件名不能把文件带出上传目录，不支持的格式要在写盘之前就挡掉。
 * 这两条一旦破，代价是往服务器上任意路径写文件，以及库里堆一批永远解析不了的记录。
 */
class DocumentUploadSafetyTest {

    private static final byte[] BODY = "placeholder".getBytes(StandardCharsets.UTF_8);

    private DocumentService serviceWith(Path dir) {
        DocumentService service = new DocumentService();
        ReflectionTestUtils.setField(service, "uploadPath", dir.toString());
        DocumentRepository repository = mock(DocumentRepository.class);
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        ReflectionTestUtils.setField(service, "documentRepository", repository);
        return service;
    }

    private static List<Path> listAll(Path dir) throws IOException {
        try (Stream<Path> s = Files.list(dir)) {
            return s.toList();
        }
    }

    @Test
    @DisplayName("中文名照常保留，测试文档靠它对上 ground truth")
    void keepsChineseFileNames() {
        assertEquals("出院小结-张三-肺炎.json", DocumentService.sanitizeFileName("出院小结-张三-肺炎.json"));
        assertEquals("入院记录_心内科.pdf", DocumentService.sanitizeFileName("入院记录_心内科.pdf"));
    }

    @Test
    @DisplayName("穿越写法只留最后一段")
    void stripsPathTraversal() {
        assertEquals("evil.html", DocumentService.sanitizeFileName("../../evil.html"));
        assertEquals("evil.html", DocumentService.sanitizeFileName("..\\..\\evil.html"));
        assertEquals("evil.txt", DocumentService.sanitizeFileName("a/../../evil.txt"));
        assertEquals("passwd", DocumentService.sanitizeFileName("/etc/passwd"));
        assertEquals("x.doc", DocumentService.sanitizeFileName("C:/Windows/temp/x.doc"));
    }

    @Test
    @DisplayName("Windows 非法字符和上跳片段被去掉，全非法时报错")
    void stripsIllegalChars() {
        assertEquals("报告_b_.pdf", DocumentService.sanitizeFileName("报告<b>.pdf"));
        assertEquals("b_c.txt", DocumentService.sanitizeFileName("a/b:c.txt"));
        assertThrows(IllegalArgumentException.class, () -> DocumentService.sanitizeFileName(".."));
        assertThrows(IllegalArgumentException.class, () -> DocumentService.sanitizeFileName("  "));
        assertThrows(IllegalArgumentException.class, () -> DocumentService.sanitizeFileName(null));
    }

    @Test
    @DisplayName("超长名字截断，不留空串")
    void capsLength() {
        assertEquals(150, DocumentService.sanitizeFileName("x".repeat(400) + ".txt").length());
    }

    @Test
    @DisplayName("带穿越的文件名只会落在上传目录里")
    void uploadStaysInsideUploadDir(@TempDir Path dir) throws IOException {
        DocumentService service = serviceWith(dir);

        Document saved = service.upload(new MockMultipartFile("file", "../../escaped.pdf", null, BODY));

        // 先验“有没有跑出去”，再验名字：跑出去是事故，名字不对只是显示问题
        assertFalse(Files.exists(dir.getParent().resolve("escaped.pdf")), "文件被写到了上传目录之外");
        assertTrue(Path.of(saved.getFilePath()).normalize().startsWith(dir),
                "落盘路径不在上传目录内: " + saved.getFilePath());
        List<Path> written = listAll(dir);
        assertEquals(1, written.size(), "上传目录里应该只有这一个文件");
        assertTrue(written.get(0).getFileName().toString().endsWith("_escaped.pdf"));
        assertEquals("escaped.pdf", saved.getFileName());
        assertEquals("PDF", saved.getFileType());
    }

    /**
     * 上面那条 "../../escaped.pdf" 其实跳不出去：随机前缀和紧跟的 ".." 会被 normalize 当成一对抵消
     * （实测见 .p1/PathProbe.java）。这里改成 "a/../../evil.pdf"，把清洗和兜底守卫同时拆掉时，
     * 文件会真的落到上传目录外面，这条才咬得住。
     */
    @Test
    @DisplayName("多层上跳的载荷出不了上传目录")
    void deepTraversalCannotEscape(@TempDir Path dir) throws IOException {
        Path uploadDir = Files.createDirectories(dir.resolve("uploads"));
        DocumentService service = serviceWith(uploadDir);

        Document saved = service.upload(new MockMultipartFile("file", "a/../../evil.pdf", null, BODY));

        assertFalse(Files.exists(dir.resolve("evil.pdf")), "文件被写到了上传目录之外");
        assertTrue(Path.of(saved.getFilePath()).normalize().startsWith(uploadDir),
                "落盘路径不在上传目录内: " + saved.getFilePath());
        List<Path> written = listAll(uploadDir);
        assertEquals(1, written.size(), "上传目录里应该只有这一个文件");
        assertTrue(written.get(0).getFileName().toString().endsWith("_evil.pdf"));
        assertEquals("evil.pdf", saved.getFileName());
    }

    @Test
    @DisplayName("不支持的扩展名在写盘之前就拒绝，上传目录里不留残件")    void rejectsUnsupportedBeforeWriting(@TempDir Path dir) throws IOException {
        DocumentService service = serviceWith(dir);

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> service.upload(new MockMultipartFile("file", "setup.exe", null, BODY)));

        assertTrue(e.getMessage().contains("不支持的文件类型"), e.getMessage());
        assertTrue(e.getMessage().contains("pdf"), e.getMessage());
        assertEquals(0, listAll(dir).size(), "拒绝之前不该留下任何文件");
    }

    @Test
    @DisplayName("老记录里的未知类型走解析时，报的是原因不是 NPE")
    void unsupportedTypeKeepsItsReason(@TempDir Path dir) throws IOException {
        Path odd = dir.resolve("legacy.xyz");
        Files.write(odd, BODY);

        DocumentParserService.ParseResult result = new DocumentParserService().parse(odd.toFile());

        assertFalse(result.isSuccess());
        assertTrue(result.getErrorMessage().contains("不支持的文件类型"),
                "实际报的是: " + result.getErrorMessage());
        assertEquals("", result.getText());
    }
}
