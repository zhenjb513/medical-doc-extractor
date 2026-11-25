package com.hospital.extractor.service;

import com.hospital.extractor.dto.DocumentCategory;
import com.hospital.extractor.dto.ExtractionStatus;
import com.hospital.extractor.entity.Document;
import com.hospital.extractor.repository.DocumentRepository;
import com.hospital.extractor.repository.EvaluationResultRepository;
import com.hospital.extractor.repository.ExtractionHistoryRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 文档服务
 * 处理文档上传、存储、元数据提取、文档CRUD
 */
@Slf4j
@Service
public class DocumentService {

    @Autowired
    private DocumentRepository documentRepository;

    @Autowired
    private ExtractionHistoryRepository extractionHistoryRepository;

    @Autowired
    private EvaluationResultRepository evaluationResultRepository;

    @Autowired
    private DocumentParserService documentParserService;

    @Value("${app.upload-path:uploads}")
    private String uploadPath;

    /**
     * 上传文档
     *
     * @param file 上传的文件
     * @return 保存后的文档实体
     */
    public Document upload(MultipartFile file) throws IOException {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("上传文件不能为空");
        }

        String safeFileName = sanitizeFileName(file.getOriginalFilename());
        String fileType = detectFileType(safeFileName);
        if ("UNKNOWN".equals(fileType)) {
            throw new IllegalArgumentException("不支持的文件类型: " + safeFileName
                    + "；支持 pdf、doc/docx、png/jpg/jpeg/bmp/tiff、txt/md");
        }
        log.info("开始上传文档: {}", safeFileName);

        // 确保上传目录存在
        Path uploadDir = Path.of(uploadPath).toAbsolutePath().normalize();
        if (!Files.exists(uploadDir)) {
            Files.createDirectories(uploadDir);
        }

        // 生成唯一文件名，避免重名
        String uniqueFileName = UUID.randomUUID().toString().substring(0, 8) + "_" + safeFileName;
        Path targetPath = uploadDir.resolve(uniqueFileName).normalize();
        if (!targetPath.startsWith(uploadDir)) {
            throw new IllegalArgumentException("非法的文件名: " + file.getOriginalFilename());
        }

        // 保存文件
        Files.copy(file.getInputStream(), targetPath, StandardCopyOption.REPLACE_EXISTING);
        log.info("文件已保存: {}", targetPath);

        // 创建文档实体
        Document document = new Document();
        document.setFileName(safeFileName);
        document.setFileType(fileType);
        document.setFileSize(file.getSize());
        document.setFilePath(targetPath.toString());
        document.setPageCount(0);
        document.setExtractStatus(ExtractionStatus.PENDING.name());
        document.setCreatedAt(LocalDateTime.now());
        document.setUpdatedAt(LocalDateTime.now());

        // 保存到数据库
        document = documentRepository.save(document);
        log.info("文档已保存到数据库, ID: {}", document.getId());

        return document;
    }

    /**
     * 解析文档（提取文本）
     *
     * @param documentId 文档ID
     * @return 解析结果
     */
    public DocumentParserService.ParseResult parseDocument(Long documentId) {
        Optional<Document> docOpt = documentRepository.findById(documentId);
        if (docOpt.isEmpty()) {
            log.error("文档不存在: {}", documentId);
            return DocumentParserService.ParseResult.failed("文档不存在");
        }

        Document document = docOpt.get();
        log.info("开始解析文档: {} (ID: {})", document.getFileName(), documentId);

        // 更新状态为处理中
        document.setExtractStatus(ExtractionStatus.PROCESSING.name());
        document.setUpdatedAt(LocalDateTime.now());
        documentRepository.save(document);

        // 解析文档
        File file = new File(document.getFilePath());
        DocumentParserService.ParseResult parseResult = documentParserService.parse(file);

        // 更新文档信息
        document.setPageCount(parseResult.getPageCount());

        // 自动识别文档类型
        if (parseResult.isSuccess() && parseResult.getText() != null && !parseResult.getText().isEmpty()) {
            DocumentCategory category = DocumentCategory.detectFromText(parseResult.getText());
            document.setDocCategory(category.name());
            log.info("自动识别文档类型: {}", category.getDescription());
        }

        document.setExtractStatus(ExtractionStatus.PENDING.name()); // 解析完成，等待信息抽取
        document.setUpdatedAt(LocalDateTime.now());
        documentRepository.save(document);

        return parseResult;
    }

    /**
     * 获取文档列表（分页）
     */
    public Page<Document> list(int page, int size, String extractStatus, String docCategory) {
        Pageable pageable = PageRequest.of(page, size);
        return documentRepository.findByConditions(extractStatus, docCategory, pageable);
    }

    /**
     * 获取文档详情
     */
    public Optional<Document> getById(Long id) {
        return documentRepository.findById(id);
    }

    /**
     * 删除文档：先清子记录、再删主记录，最后删磁盘上的原件。
     *
     * 三张表之间没有配 JPA 关系，唯一的自动级联是 sql/01-create-tables.sql 里的
     * FOREIGN KEY ... ON DELETE CASCADE。表要是由 Hibernate ddl-auto 建出来的（没有那些外键），
     * 不显式删就会留下一堆指向空气的抽取历史和评估结果。
     */
    @Transactional
    public boolean delete(Long id) {
        Optional<Document> docOpt = documentRepository.findById(id);
        if (docOpt.isEmpty()) {
            return false;
        }

        Document document = docOpt.get();

        extractionHistoryRepository.deleteByDocumentId(id);
        evaluationResultRepository.deleteByDocumentId(id);
        documentRepository.delete(document);
        log.info("已删除文档记录及其抽取历史、评估结果: {}", id);

        // 库里的引用清掉之后再动文件：文件万一删不掉，至少有地方能看到路径手工清理，
        // 而不是留下一条指向不存在文件的文档记录
        try {
            Files.deleteIfExists(Path.of(document.getFilePath()));
            log.info("已删除文件: {}", document.getFilePath());
        } catch (IOException e) {
            log.warn("文档记录已删除，但文件没删掉，需要手工清理: {}（{}）",
                    document.getFilePath(), e.getMessage());
        }

        return true;
    }

    /**
     * 获取所有文档
     */
    public List<Document> getAll() {
        return documentRepository.findAll();
    }

    /**
     * 按状态获取文档
     */
    public List<Document> getByStatus(String status) {
        return documentRepository.findByExtractStatus(status);
    }

    /**
     * 更新文档抽取状态
     */
    public Document updateStatus(Long id, ExtractionStatus status) {
        Optional<Document> docOpt = documentRepository.findById(id);
        if (docOpt.isEmpty()) {
            return null;
        }
        Document document = docOpt.get();
        document.setExtractStatus(status.name());
        document.setUpdatedAt(LocalDateTime.now());
        return documentRepository.save(document);
    }

    /**
     * 客户端给的文件名可以带路径分隔（`../../x.html`、`C:\\temp\\x.doc`），直接拼进保存路径就能写到
     * 上传目录外面。这里只取最后一段、去掉上跳和 Windows 不允许的字符；中文名照常保留，
     * 因为 test_docs 和 ground_truth 都靠这个名字对得上。
     */
    static String sanitizeFileName(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("文件名为空，无法保存");
        }
        String unixStyle = raw.replace('\\', '/');
        String name = unixStyle.substring(unixStyle.lastIndexOf('/') + 1);
        name = name.replaceAll("[\\x00-\\x1F<>:\"|?*]", "_");
        while (name.contains("..")) {
            name = name.replace("..", "");
        }
        name = name.trim();
        if (name.isEmpty() || ".".equals(name)) {
            throw new IllegalArgumentException("文件名清洗后没有留下可用名称: " + raw);
        }
        return name.length() > 150 ? name.substring(0, 150) : name;
    }

    /** 检测文件类型 */
    private String detectFileType(String fileName) {
        String lower = fileName.toLowerCase();
        if (lower.endsWith(".pdf")) return "PDF";
        if (lower.endsWith(".doc") || lower.endsWith(".docx")) return "WORD";
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg") ||
                lower.endsWith(".png") || lower.endsWith(".bmp") ||
                lower.endsWith(".tiff") || lower.endsWith(".tif")) return "IMAGE";
        if (lower.endsWith(".txt") || lower.endsWith(".md")) return "TEXT";
        return "UNKNOWN";
    }
}
