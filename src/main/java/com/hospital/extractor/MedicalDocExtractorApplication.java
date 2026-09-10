package com.hospital.extractor;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableAsync;

/**
 * 医疗文档智能结构化抽取系统
 *
 * 核心功能：
 * 1. 文档解析（PDF/Word/图片）
 * 2. OCR识别（Tesseract）
 * 3. 大模型信息抽取（结构化JSON输出）
 * 4. 结果存储（MySQL）
 * 5. 抽取准确率评估（与Ground Truth对比）
 *
 * @author medical-doc-extractor
 */
@SpringBootApplication
@EnableAsync
public class MedicalDocExtractorApplication {

    public static void main(String[] args) {
        SpringApplication.run(MedicalDocExtractorApplication.class, args);
        System.out.println("========================================");
        System.out.println("  医疗文档智能结构化抽取系统启动成功");
        System.out.println("  访问地址: http://localhost:8091");
        System.out.println("  接口文档: http://localhost:8091/swagger-ui.html");
        System.out.println("========================================");
    }
}
