package com.hospital.extractor.dto;

/**
 * 抽取状态枚举
 */
public enum ExtractionStatus {

    PENDING("待处理"),
    PROCESSING("处理中"),
    COMPLETED("已完成"),
    FAILED("失败");

    private final String description;

    ExtractionStatus(String description) {
        this.description = description;
    }

    public String getDescription() {
        return description;
    }
}
