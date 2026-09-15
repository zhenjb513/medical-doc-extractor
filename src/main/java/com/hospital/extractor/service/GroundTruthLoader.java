package com.hospital.extractor.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.File;
import java.util.HashMap;
import java.util.Map;

/**
 * 标准答案加载服务
 * 从ground_truth目录加载JSON格式的标准答案
 */
@Slf4j
@Service
public class GroundTruthLoader {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Value("${app.ground-truth-path:D:/AI/medical-doc-extractor/ground_truth}")
    private String groundTruthPath;

    /**
     * 缓存已加载的ground truth
     * key: 文件名（不含扩展名）
     */
    private Map<String, Map<String, Object>> groundTruthCache = new HashMap<>();

    /**
     * 根据文件名加载ground truth
     *
     * @param fileName 文档文件名（如"出院小结-心内科-张三.pdf"）
     * @return ground truth Map，找不到返回null
     */
    public Map<String, Object> loadByFileName(String fileName) {
        if (fileName == null || fileName.isEmpty()) {
            return null;
        }

        // 去掉扩展名，匹配ground_truth中的文件名
        String baseName = fileName.replaceFirst("\\.[^.]+$", "");

        // 从缓存获取
        if (groundTruthCache.containsKey(baseName)) {
            log.info("从缓存获取ground truth: {}", baseName);
            return groundTruthCache.get(baseName);
        }

        // 从文件加载
        File file = new File(groundTruthPath, baseName + ".json");
        if (!file.exists()) {
            log.warn("ground truth文件不存在: {}", file.getAbsolutePath());
            return null;
        }

        try {
            Map<String, Object> groundTruth = objectMapper.readValue(file,
                    new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {});
            groundTruthCache.put(baseName, groundTruth);
            log.info("加载ground truth成功: {}, 字段数: {}", baseName, groundTruth.size());
            return groundTruth;
        } catch (Exception e) {
            log.error("加载ground truth失败: {}, 错误: {}", baseName, e.getMessage());
            return null;
        }
    }

    /**
     * 列出所有可用的ground truth
     */
    public Map<String, String> listAllGroundTruth() {
        Map<String, String> result = new HashMap<>();

        File dir = new File(groundTruthPath);
        if (!dir.exists() || !dir.isDirectory()) {
            log.warn("ground truth目录不存在: {}", groundTruthPath);
            return result;
        }

        File[] files = dir.listFiles((d, name) -> name.endsWith(".json"));
        if (files == null) {
            return result;
        }

        for (File file : files) {
            String baseName = file.getName().replaceFirst("\\.json$", "");
            result.put(baseName, file.getAbsolutePath());
        }

        log.info("共找到 {} 个ground truth文件", result.size());
        return result;
    }

    /**
     * 清除缓存
     */
    public void clearCache() {
        groundTruthCache.clear();
        log.info("ground truth缓存已清除");
    }
}
