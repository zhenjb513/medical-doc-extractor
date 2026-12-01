package com.hospital.extractor.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * OCR识别服务
 * 基于Tesseract OCR，支持中英文混合识别
 */
@Slf4j
@Service
public class OcrService {

    // 留空表示按 PATH 找 tesseract；机器相关路径放 application-local.yml，不进主配置
    @Value("${app.ocr.tesseract-path:}")
    private String tesseractPath;

    // 留空表示用 Tesseract 自己的默认 tessdata 目录
    @Value("${app.ocr.tessdata-dir:}")
    private String tessdataDir;

    @Value("${app.ocr.language:chi_sim+eng}")
    private String language;

    @Value("${app.ocr.dpi:300}")
    private int dpi;

    @Value("${app.ocr.page-timeout-seconds:120}")
    private int pageTimeoutSeconds;

    /**
     * 生效的 OCR 分辨率（app.ocr.dpi）。PDF 页的渲染分辨率必须与它取同一个值，
     * 所以 {@code DocumentParserService} 从这里读，不再自己 @Value 一遍这个键。
     */
    public int getDpi() {
        return dpi;
    }

    private String tesseractCommand() {
        return (tesseractPath == null || tesseractPath.isBlank()) ? "tesseract" : tesseractPath;
    }

    /**
     * 检查Tesseract是否可用
     */
    public boolean isAvailable() {
        try {
            ProcessBuilder pb = new ProcessBuilder(tesseractCommand(), "--version");
            Process process = pb.start();
            boolean finished = process.waitFor(5, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                return false;
            }
            // 读取输出版本信息
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) {
                log.info("Tesseract版本: {}", line);
            }
            return process.exitValue() == 0;
        } catch (Exception e) {
            log.error("Tesseract不可用（命令：{}）: {}", tesseractCommand(), e.getMessage());
            return false;
        }
    }

    /**
     * 用 tesseract --list-langs 探测配置的语种是否真的能加载。
     * 必须显式检查：语种缺失时 Tesseract 的退出码依然是 0，只把中文识别成拉丁字母乱码，
     * 光看退出码会把这种失败当成成功。
     */
    public List<String> missingLanguages() {
        List<String> missing = new ArrayList<>();
        List<String> command = new ArrayList<>();
        command.add(tesseractCommand());
        command.add("--list-langs");
        if (tessdataDir != null && !tessdataDir.isBlank()) {
            command.add("--tessdata-dir");
            command.add(tessdataDir);
        }
        try {
            Process process = new ProcessBuilder(command).start();
            boolean finished = process.waitFor(10, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                log.warn("探测语言包超时，跳过语言可用性检查");
                return missing;
            }
            String out = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            Set<String> available = new HashSet<>();
            for (String line : out.split("\\R")) {
                String lang = line.trim();
                if (!lang.isEmpty() && !lang.startsWith("List of available")) {
                    available.add(lang);
                }
            }
            for (String wanted : language.split("\\+")) {
                String lang = wanted.trim();
                if (!lang.isEmpty() && !available.contains(lang)) {
                    missing.add(lang);
                }
            }
            if (!missing.isEmpty()) {
                log.error("OCR语言包缺失 {}（tessdata目录：{}，实际可用：{}）。" +
                                "请确认 app.ocr.tessdata-dir / TESSDATA_DIR 指向含 {}.traineddata 的目录",
                        missing,
                        (tessdataDir == null || tessdataDir.isBlank()) ? "Tesseract默认" : tessdataDir,
                        available,
                        missing.get(0));
            }
        } catch (Exception e) {
            log.warn("探测语言包失败: {}", e.getMessage());
        }
        return missing;
    }

    /**
     * 对图片文件进行OCR识别
     *
     * @param imageFile 图片文件
     * @return OCR识别的文本
     */
    public String recognizeImage(File imageFile) {
        if (!isAvailable()) {
            log.error("Tesseract不可用，无法进行OCR识别");
            return "";
        }

        missingLanguages();

        if (imageFile == null || !imageFile.exists()) {
            log.error("图片文件不存在");
            return "";
        }

        Path tempOutputPath = null;
        try {
            // 创建临时输出文件（Tesseract会自动添加.txt后缀）
            tempOutputPath = Files.createTempFile("ocr_output_", "");
            String outputBase = tempOutputPath.toString();

            // 构建Tesseract命令
            ProcessBuilder pb = new ProcessBuilder(
                    tesseractCommand(),
                    imageFile.getAbsolutePath(),
                    outputBase,
                    "-l", language
            );
            if (tessdataDir != null && !tessdataDir.isBlank()) {
                pb.command().addAll(List.of("--tessdata-dir", tessdataDir));
            }
            pb.command().addAll(List.of("--dpi", String.valueOf(dpi)));

            pb.redirectErrorStream(true);
            log.info("执行OCR命令: {}", String.join(" ", pb.command()));

            Process process = pb.start();

            // 读取输出（用于调试）
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) {
                log.debug("OCR输出: {}", line);
            }

            // 等待进程完成，设置超时
            boolean finished = process.waitFor(pageTimeoutSeconds, TimeUnit.SECONDS);
            if (!finished) {
                log.error("OCR识别超时（{}秒），强制终止", pageTimeoutSeconds);
                process.destroyForcibly();
                return "";
            }

            if (process.exitValue() != 0) {
                log.error("OCR识别失败，退出码: {}", process.exitValue());
                return "";
            }

            // 读取OCR输出文本
            File outputFile = new File(outputBase + ".txt");
            if (!outputFile.exists()) {
                log.error("OCR输出文件不存在: {}", outputFile.getAbsolutePath());
                return "";
            }

            String result = Files.readString(outputFile.toPath(), StandardCharsets.UTF_8);
            log.info("OCR识别完成，文本长度: {} 字符", result.length());

            // 后处理：清理多余空行
            result = postProcess(result);

            return result;

        } catch (Exception e) {
            log.error("OCR识别异常: {}", e.getMessage(), e);
            return "";
        } finally {
            // 清理临时文件
            if (tempOutputPath != null) {
                try {
                    Files.deleteIfExists(tempOutputPath);
                    Files.deleteIfExists(Path.of(tempOutputPath + ".txt"));
                } catch (IOException e) {
                    log.warn("清理临时文件失败: {}", e.getMessage());
                }
            }
        }
    }

    /**
     * 对PDF的某一页进行OCR识别
     * 需要先将PDF页渲染为图片，再进行OCR
     * 这里简化处理：接收渲染后的图片文件
     *
     * @param imageFile PDF页渲染后的图片
     * @param pageIndex 页码（从0开始）
     * @return OCR识别的文本
     */
    public String recognizePdfPage(File imageFile, int pageIndex) {
        log.info("开始OCR识别第{}页", pageIndex + 1);
        long startTime = System.currentTimeMillis();

        String result = recognizeImage(imageFile);

        long duration = System.currentTimeMillis() - startTime;
        log.info("第{}页OCR完成，耗时{}ms，文本长度{}字符", pageIndex + 1, duration, result.length());

        return result;
    }

    /**
     * OCR文本后处理
     * 清理多余空行、合并被打断的行
     */
    private String postProcess(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }

        // 替换Windows换行符
        text = text.replace("\r\n", "\n").replace("\r", "\n");

        // 移除行首尾空白
        String[] lines = text.split("\n");
        StringBuilder result = new StringBuilder();
        int emptyLineCount = 0;

        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                emptyLineCount++;
                // 最多保留一个空行
                if (emptyLineCount <= 1) {
                    result.append("\n");
                }
            } else {
                emptyLineCount = 0;
                result.append(trimmed).append("\n");
            }
        }

        return result.toString().trim();
    }

    /**
     * 评估OCR文本质量
     * 计算中文字符占比、乱码字符占比
     */
    public OcrQuality evaluateQuality(String text) {
        OcrQuality quality = new OcrQuality();

        if (text == null || text.isEmpty()) {
            quality.setTextLength(0);
            quality.setCjkRatio(0.0);
            quality.setReplacementCharRatio(0.0);
            quality.setControlCharRatio(0.0);
            quality.setQuality("EMPTY");
            return quality;
        }

        int totalChars = text.length();
        int cjkChars = 0;
        int replacementChars = 0;
        int controlChars = 0;

        for (char c : text.toCharArray()) {
            // CJK统一汉字范围
            if ((c >= 0x4E00 && c <= 0x9FFF) ||
                    (c >= 0x3400 && c <= 0x4DBF) ||
                    (c >= 0x20000 && c <= 0x2A6DF)) {
                cjkChars++;
            }
            // 替换字符（U+FFFD，通常表示乱码）
            if (c == 0xFFFD) {
                replacementChars++;
            }
            // 控制字符（除了换行、制表符）
            if (c < 0x20 && c != '\n' && c != '\t' && c != '\r') {
                controlChars++;
            }
        }

        quality.setTextLength(totalChars);
        quality.setCjkRatio((double) cjkChars / totalChars);
        quality.setReplacementCharRatio((double) replacementChars / totalChars);
        quality.setControlCharRatio((double) controlChars / totalChars);

        // 质量判断
        if (cjkChars < 10) {
            quality.setQuality("POOR"); // 中文太少，可能OCR失败
        } else if (quality.getReplacementCharRatio() > 0.01) {
            quality.setQuality("GARBLED"); // 乱码过多
        } else if (quality.getCjkRatio() > 0.15) {
            quality.setQuality("GOOD"); // 中文占比正常
        } else {
            quality.setQuality("FAIR"); // 一般
        }

        return quality;
    }

    /**
     * OCR质量评估结果
     */
    @lombok.Data
    public static class OcrQuality {
        private int textLength;
        private double cjkRatio;           // 中文字符占比
        private double replacementCharRatio; // 替换字符（乱码）占比
        private double controlCharRatio;     // 控制字符占比
        private String quality;               // GOOD/FAIR/POOR/GARBLED/EMPTY
    }
}
