package com.hospital.extractor.config;

import com.hospital.extractor.repository.DocumentRepository;
import com.hospital.extractor.repository.EvaluationResultRepository;
import com.hospital.extractor.repository.ExtractionHistoryRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.stream.Stream;

@Slf4j
@Component
public class ResetOnStartupRunner implements ApplicationRunner {

    @Value("${app.reset-on-startup:false}")
    private boolean resetOnStartup;

    @Value("${app.upload-path}")
    private String uploadPath;

    @Autowired
    private DocumentRepository documentRepository;

    @Autowired
    private EvaluationResultRepository evaluationResultRepository;

    @Autowired
    private ExtractionHistoryRepository extractionHistoryRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Override
    public void run(ApplicationArguments args) {
        if (!resetOnStartup) {
            log.info("app.reset-on-startup=false，跳过启动清理");
            return;
        }

        log.warn("============ 启动清理开始 ============");

        clearDatabase();
        resetAutoIncrement();
        clearUploadDirectory();

        log.warn("============ 启动清理完成 ============");
    }

    private void clearDatabase() {
        try {
            long evalCount = evaluationResultRepository.count();
            long historyCount = extractionHistoryRepository.count();
            long docCount = documentRepository.count();

            evaluationResultRepository.deleteAllInBatch();
            extractionHistoryRepository.deleteAllInBatch();
            documentRepository.deleteAllInBatch();

            evaluationResultRepository.flush();
            extractionHistoryRepository.flush();
            documentRepository.flush();

            log.warn("已清空数据库：Document({})、ExtractionHistory({})、EvaluationResult({})",
                    docCount, historyCount, evalCount);
        } catch (Exception e) {
            log.error("清空数据库失败", e);
        }
    }

    private void resetAutoIncrement() {
        try {
            jdbcTemplate.execute("ALTER TABLE document AUTO_INCREMENT = 1");
            jdbcTemplate.execute("ALTER TABLE extraction_history AUTO_INCREMENT = 1");
            jdbcTemplate.execute("ALTER TABLE evaluation_result AUTO_INCREMENT = 1");
            log.warn("已重置三张表的自增ID计数器");
        } catch (Exception e) {
            log.error("重置自增ID失败（不影响数据完整性）", e);
        }
    }

    private void clearUploadDirectory() {
        Path path = Paths.get(uploadPath);
        if (!Files.exists(path)) {
            log.warn("上传目录不存在，跳过文件清理: {}", uploadPath);
            return;
        }

        try (Stream<Path> entries = Files.list(path)) {
            entries.forEach(entry -> deleteRecursively(entry));
            log.warn("已清空上传目录: {}", uploadPath);
        } catch (IOException e) {
            log.error("清空上传目录失败: {}", uploadPath, e);
        }
    }

    private void deleteRecursively(Path path) {
        try {
            if (Files.isDirectory(path)) {
                try (Stream<Path> children = Files.list(path)) {
                    children.forEach(this::deleteRecursively);
                }
            }
            Files.delete(path);
        } catch (IOException e) {
            log.error("删除失败: {}", path, e);
        }
    }
}