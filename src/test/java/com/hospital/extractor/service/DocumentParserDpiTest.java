package com.hospital.extractor.service;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;
import org.springframework.test.util.ReflectionTestUtils;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;

/**
 * 扫描件 PDF 的渲染分辨率必须跟着 app.ocr.dpi 走。
 *
 * 以前 renderImageWithDPI 里写死 300，而传给 tesseract 的 --dpi 读同一个配置：改配置只改到
 * 「告诉引擎的分辨率」，真实像素仍按 300 渲染，等于给了个假数字，引擎按错的字号做版面分析。
 * 桩里的 OcrService 只负责报自己的 dpi，并在收到临时 PNG 时量一下像素宽度，
 * 于是「配多少就渲染多少」被钉住——回到写死 300 就红。
 */
class DocumentParserDpiTest {

    private static final double A4_WIDTH_PT = 595.0;

    /** 造一张 A4 大小、没有任何文字的 PDF：文字覆盖率必为 0，一定落进 OCR 分支 */
    private static File blankA4Pdf(Path dir) throws IOException {
        File pdf = dir.resolve("scan.pdf").toFile();
        try (PDDocument doc = new PDDocument()) {
            doc.addPage(new PDPage(new PDRectangle(595f, 842f)));
            doc.save(pdf);
        }
        return pdf;
    }

    /** 按给定 dpi 解析一次，返回 OCR 收到的每页图片像素宽度 */
    private static List<Integer> parsedWidths(Path dir, int dpi) throws IOException {
        List<Integer> widths = new ArrayList<>();
        OcrService ocr = Mockito.mock(OcrService.class);
        Mockito.when(ocr.getDpi()).thenReturn(dpi);
        Mockito.when(ocr.recognizePdfPage(any(File.class), anyInt())).thenAnswer(inv -> {
            BufferedImage img = ImageIO.read(inv.getArgument(0, File.class));
            widths.add(img.getWidth());
            return "";
        });
        Mockito.when(ocr.evaluateQuality(any())).thenReturn(new OcrService.OcrQuality());

        DocumentParserService parser = new DocumentParserService();
        ReflectionTestUtils.setField(parser, "ocrService", ocr);
        ReflectionTestUtils.setField(parser, "textCoverageThreshold", 0.05d);

        DocumentParserService.ParseResult result = parser.parse(blankA4Pdf(dir));
        assertTrue(result.isSuccess(), "解析失败: " + result.getErrorMessage());
        assertTrue(result.isOcrUsed(), "没有文字层的 PDF 应走 OCR 分支，否则根本测不到渲染分辨率");
        assertEquals(1, widths.size(), "一页 PDF 应该只渲染一次，实际 " + widths.size() + " 次");
        return widths;
    }

    @Test
    @DisplayName("dpi 配 150 就按 150 DPI 渲染，而不是写死的 300")
    void renderDpiFollowsConfig(@TempDir Path dir) throws IOException {
        int width = parsedWidths(dir, 150).get(0);
        // 72pt = 1 英寸，所以 595pt 宽在 150 DPI 下约 1240px；写死 300 会是 2480px
        int expected = (int) Math.round(A4_WIDTH_PT * 150 / 72);
        assertTrue(Math.abs(width - expected) <= 3, "150 DPI 应渲染出约 " + expected + "px 宽，实际 " + width);
    }

    @Test
    @DisplayName("dpi 配 72 就是原尺寸，说明这个值真在生效")
    void renderDpiIsNotAConstant(@TempDir Path dir) throws IOException {
        int width = parsedWidths(dir, 72).get(0);
        assertTrue(Math.abs(width - A4_WIDTH_PT) <= 3, "72 DPI 应渲染出约 595px 宽，实际 " + width);
    }
}
