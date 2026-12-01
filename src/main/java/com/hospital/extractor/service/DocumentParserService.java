package com.hospital.extractor.service;

import lombok.extern.slf4j.Slf4j;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 文档解析服务
 * 支持PDF、Word、图片、文本等多种格式的医疗文档解析
 * 自动检测扫描件并触发OCR识别
 */
@Slf4j
@Service
public class DocumentParserService {

    @Autowired
    private OcrService ocrService;

    /**
     * 文字覆盖率阈值：低于此值认为是扫描件，触发OCR
     */
    @Value("${app.extraction.text-coverage-threshold:0.05}")
    private double textCoverageThreshold;

    /**
     * 解析文档，返回提取的文本内容
     *
     * @param file 文档文件
     * @return 解析结果（包含文本、页数、是否使用OCR、文本质量）
     */
    public ParseResult parse(File file) {
        if (file == null || !file.exists()) {
            log.error("文件不存在");
            return ParseResult.failed("文件不存在");
        }

        String fileName = file.getName().toLowerCase();
        String fileType = detectFileType(fileName);

        log.info("开始解析文档: {}, 类型: {}", file.getName(), fileType);
        long startTime = System.currentTimeMillis();

        try {
            ParseResult result = switch (fileType) {
                case "PDF" -> parsePdf(file);
                case "WORD" -> parseWord(file);
                case "IMAGE" -> parseImage(file);
                case "TEXT" -> parseText(file);
                default -> ParseResult.failed("不支持的文件类型: " + fileType);
            };

            long duration = System.currentTimeMillis() - startTime;
            result.setDurationMs(duration);
            log.info("文档解析完成: {}, 耗时{}ms, 文本长度{}字符, 使用OCR: {}",
                    file.getName(), duration,
                    result.getText() == null ? 0 : result.getText().length(), result.isOcrUsed());

            return result;

        } catch (Exception e) {
            log.error("文档解析异常: {}", e.getMessage(), e);
            return ParseResult.failed("解析异常: " + e.getMessage());
        }
    }

    /**
     * 解析PDF文档
     * 策略：先尝试标准文本提取，如果文字覆盖率低（扫描件），则逐页OCR
     */
    private ParseResult parsePdf(File file) throws IOException {
        ParseResult result = new ParseResult();
        result.setFileType("PDF");

        try (PDDocument document = Loader.loadPDF(file)) {
            int pageCount = document.getNumberOfPages();
            result.setPageCount(pageCount);
            log.info("PDF页数: {}", pageCount);

            // 第一步：尝试标准文本提取
            PDFTextStripper stripper = new PDFTextStripper();
            String standardText = stripper.getText(document);
            log.info("标准文本提取长度: {} 字符", standardText.length());

            // 评估文字覆盖率
            double textCoverage = calculateTextCoverage(standardText, pageCount);
            log.info("文字覆盖率: {}（阈值: {}）", String.format("%.2f%%", textCoverage * 100), String.format("%.2f%%", textCoverageThreshold * 100));

            if (textCoverage >= textCoverageThreshold) {
                // 文字覆盖率足够，使用标准文本
                log.info("文字覆盖率足够，使用标准文本提取结果");
                result.setText(standardText);
                result.setOcrUsed(false);
                result.setTextCoverage(textCoverage);
            } else {
                // 文字覆盖率低，判定为扫描件，逐页OCR
                int renderDpi = ocrService.getDpi();
                log.info("文字覆盖率低，判定为扫描件，开始逐页OCR，渲染分辨率 {} DPI", renderDpi);
                result.setOcrUsed(true);
                result.setTextCoverage(textCoverage);

                StringBuilder ocrText = new StringBuilder();
                PDFRenderer renderer = new PDFRenderer(document);

                for (int i = 0; i < pageCount; i++) {
                    log.info("开始OCR识别第{}/{}页", i + 1, pageCount);

                    // 渲染分辨率与 tesseract 的 --dpi 是同一个配置值，两者不一致等于告诉引擎一个假的分辨率
                    BufferedImage image = renderer.renderImageWithDPI(i, renderDpi);
                    Path tempImagePath = null;

                    try {
                        // 保存为临时图片文件
                        tempImagePath = Files.createTempFile("pdf_page_" + (i + 1) + "_", ".png");
                        ImageIO.write(image, "png", tempImagePath.toFile());

                        // OCR识别
                        String pageText = ocrService.recognizePdfPage(tempImagePath.toFile(), i);
                        if (pageText != null && !pageText.isEmpty()) {
                            ocrText.append("=== 第").append(i + 1).append("页 ===\n");
                            ocrText.append(pageText).append("\n\n");
                        }

                    } finally {
                        // 清理临时文件
                        if (tempImagePath != null) {
                            Files.deleteIfExists(tempImagePath);
                        }
                    }
                }

                result.setText(ocrText.toString());
            }

            // 评估文本质量
            OcrService.OcrQuality quality = ocrService.evaluateQuality(result.getText());
            result.setTextQuality(quality.getQuality());
            result.setCjkRatio(quality.getCjkRatio());

            result.setSuccess(true);
            return result;
        }
    }

    /**
     * 解析Word文档（.docx）
     * 支持真正的docx格式，以及HTML格式的doc文件
     */
    private ParseResult parseWord(File file) throws IOException {
        ParseResult result = new ParseResult();
        result.setFileType("WORD");
        result.setOcrUsed(false);

        // 先读取文件内容，检测是否是HTML格式
        byte[] fileBytes = Files.readAllBytes(file.toPath());
        String content = new String(fileBytes, StandardCharsets.UTF_8);

        // 检测是否是HTML格式（很多doc文件实际上是HTML导出的）
        if (isHtmlContent(content)) {
            log.info("检测到HTML格式的doc文件，使用HTML解析");
            String text = extractTextFromHtml(content);
            result.setText(text);
            result.setPageCount(1);
            result.setTextCoverage(1.0);
            result.setTextQuality("GOOD");
            result.setSuccess(true);
            log.info("HTML解析完成，文本长度: {} 字符", text.length());
            return result;
        }

        // 真正的docx格式，用POI解析
        try (FileInputStream fis = new FileInputStream(file);
             XWPFDocument document = new XWPFDocument(fis)) {

            StringBuilder text = new StringBuilder();

            // 提取段落
            for (XWPFParagraph paragraph : document.getParagraphs()) {
                String paragraphText = paragraph.getText();
                if (paragraphText != null && !paragraphText.trim().isEmpty()) {
                    text.append(paragraphText.trim()).append("\n");
                }
            }

            // 提取表格
            for (XWPFTable table : document.getTables()) {
                text.append("\n=== 表格 ===\n");
                for (XWPFTableRow row : table.getRows()) {
                    StringBuilder rowText = new StringBuilder();
                    for (XWPFTableCell cell : row.getTableCells()) {
                        String cellText = cell.getText();
                        if (cellText != null) {
                            rowText.append(cellText.trim()).append("\t");
                        }
                    }
                    text.append(rowText.toString().trim()).append("\n");
                }
                text.append("=== 表格结束 ===\n");
            }

            result.setText(text.toString());
            result.setPageCount(1); // Word文档页数难以精确获取，默认1
            result.setTextCoverage(1.0); // Word文档通常是可编辑文本
            result.setTextQuality("GOOD");
            result.setSuccess(true);

            log.info("Word(docx)解析完成，文本长度: {} 字符", result.getText().length());
            return result;
        }
    }

    /**
     * 检测内容是否是HTML格式
     */
    private boolean isHtmlContent(String content) {
        if (content == null || content.isEmpty()) {
            return false;
        }
        String lowerContent = content.toLowerCase().trim();
        return lowerContent.startsWith("<!doctype html") ||
               lowerContent.startsWith("<html") ||
               lowerContent.contains("<table") ||
               lowerContent.contains("<body");
    }

    /**
     * 从HTML内容中提取纯文本
     */
    private String extractTextFromHtml(String html) {
        if (html == null || html.isEmpty()) {
            return "";
        }

        // 移除script和style标签
        String text = html.replaceAll("(?is)<script[^>]*>.*?</script>", "");
        text = text.replaceAll("(?is)<style[^>]*>.*?</style>", "");

        // 将<br>和<p>标签转换为换行
        text = text.replaceAll("(?i)<br\\s*/?>", "\n");
        text = text.replaceAll("(?i)<p[^>]*>", "\n");
        text = text.replaceAll("(?i)</p>", "\n");

        // 将表格行转换为换行
        text = text.replaceAll("(?i)<tr[^>]*>", "\n");
        text = text.replaceAll("(?i)</tr>", "\n");

        // 将表格单元格用制表符分隔
        text = text.replaceAll("(?i)<td[^>]*>", "\t");
        text = text.replaceAll("(?i)<th[^>]*>", "\t");

        // 移除所有其他HTML标签
        text = text.replaceAll("<[^>]+>", "");

        // 解码HTML实体
        text = text.replace("&nbsp;", " ")
                   .replace("&amp;", "&")
                   .replace("&lt;", "<")
                   .replace("&gt;", ">")
                   .replace("&quot;", "\"")
                   .replace("&#39;", "'");

        // 清理多余空行和空格
        String[] lines = text.split("\n");
        StringBuilder result = new StringBuilder();
        for (String line : lines) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty()) {
                result.append(trimmed).append("\n");
            }
        }

        return result.toString().trim();
    }

    /**
     * 解析图片文档（直接OCR）
     */
    private ParseResult parseImage(File file) {
        ParseResult result = new ParseResult();
        result.setFileType("IMAGE");
        result.setPageCount(1);
        result.setOcrUsed(true);

        log.info("图片文档，直接进行OCR识别");
        String text = ocrService.recognizeImage(file);

        result.setText(text);
        result.setTextCoverage(text.isEmpty() ? 0 : 1.0);

        // 评估文本质量
        OcrService.OcrQuality quality = ocrService.evaluateQuality(text);
        result.setTextQuality(quality.getQuality());
        result.setCjkRatio(quality.getCjkRatio());

        result.setSuccess(!text.isEmpty());
        if (text.isEmpty()) {
            result.setErrorMessage("OCR识别结果为空");
        }

        return result;
    }

    /**
     * 解析纯文本文档
     */
    private ParseResult parseText(File file) throws IOException {
        ParseResult result = new ParseResult();
        result.setFileType("TEXT");
        result.setPageCount(1);
        result.setOcrUsed(false);
        result.setTextCoverage(1.0);
        result.setTextQuality("GOOD");

        // 尝试多种编码读取
        String text = readFileWithEncodingDetection(file);
        result.setText(text);
        result.setSuccess(true);

        log.info("文本文件解析完成，文本长度: {} 字符", text.length());
        return result;
    }

    /**
     * 检测文件类型
     */
    private String detectFileType(String fileName) {
        if (fileName.endsWith(".pdf")) {
            return "PDF";
        } else if (fileName.endsWith(".doc") || fileName.endsWith(".docx")) {
            return "WORD";
        } else if (fileName.endsWith(".jpg") || fileName.endsWith(".jpeg") ||
                fileName.endsWith(".png") || fileName.endsWith(".bmp") ||
                fileName.endsWith(".tiff") || fileName.endsWith(".tif")) {
            return "IMAGE";
        } else if (fileName.endsWith(".txt") || fileName.endsWith(".md")) {
            return "TEXT";
        }
        return "UNKNOWN";
    }

    /**
     * 计算PDF文字覆盖率
     * 简单估算：每页平均字符数
     */
    private double calculateTextCoverage(String text, int pageCount) {
        if (text == null || text.isEmpty() || pageCount <= 0) {
            return 0;
        }
        // 每页平均字符数，正常PDF每页至少有几百字符
        double avgCharsPerPage = (double) text.length() / pageCount;
        // 假设每页至少需要50个字符才算有文字（阈值可调整）
        return Math.min(avgCharsPerPage / 500.0, 1.0); // 归一化到0-1
    }

    /**
     * 带编码检测的文件读取
     * 尝试UTF-8、GBK、GB2312等编码
     */
    private String readFileWithEncodingDetection(File file) throws IOException {
        byte[] bytes = Files.readAllBytes(file.toPath());

        // 尝试UTF-8
        try {
            String text = new String(bytes, StandardCharsets.UTF_8);
            // 检查是否包含大量替换字符（乱码）
            long replacementCount = text.chars().filter(c -> c == 0xFFFD).count();
            if (replacementCount < bytes.length * 0.01) {
                return text;
            }
        } catch (Exception ignored) {}

        // 尝试GBK
        try {
            return new String(bytes, "GBK");
        } catch (Exception ignored) {}

        // 尝试GB2312
        try {
            return new String(bytes, "GB2312");
        } catch (Exception ignored) {}

        // 最后使用系统默认编码
        return new String(bytes, StandardCharsets.UTF_8);
    }

    /**
     * 文档解析结果
     */
    @lombok.Data
    public static class ParseResult {
        private boolean success;
        private String errorMessage;
        private String fileType;
        private int pageCount;
        private String text;
        private boolean ocrUsed;          // 是否使用了OCR
        private double textCoverage;       // 文字覆盖率（0-1）
        private String textQuality;        // GOOD/FAIR/POOR/GARBLED/EMPTY
        private double cjkRatio;           // 中文字符占比
        private long durationMs;           // 解析耗时（毫秒）

        public static ParseResult failed(String errorMessage) {
            ParseResult result = new ParseResult();
            result.setSuccess(false);
            result.setErrorMessage(errorMessage);
            // text 留 null 的话，parse() 里那行"文本长度"日志会先抛 NPE，
            // 真正的失败原因（比如"不支持的文件类型"）就被"解析异常: null"顶掉
            result.setText("");
            return result;
        }
    }
}