package com.hospital.extractor.dto;

/**
 * 文档类型枚举
 */
public enum DocumentCategory {

    DISCHARGE_SUMMARY("出院小结"),
    LAB_REPORT("检验报告"),
    OUTPATIENT_RECORD("门诊病历"),
    UNKNOWN("未知");

    private final String description;

    DocumentCategory(String description) {
        this.description = description;
    }

    public String getDescription() {
        return description;
    }

    /**
     * 根据描述获取枚举
     */
    public static DocumentCategory fromDescription(String description) {
        if (description == null) {
            return UNKNOWN;
        }
        for (DocumentCategory category : values()) {
            if (category.description.equals(description) || category.name().equalsIgnoreCase(description)) {
                return category;
            }
        }
        return UNKNOWN;
    }

    /**
     * 根据文本内容自动识别文档类型（基于关键词）
     */
    public static DocumentCategory detectFromText(String text) {
        if (text == null || text.isEmpty()) {
            return UNKNOWN;
        }

        // 出院小结关键词
        int dischargeScore = 0;
        if (text.contains("出院小结") || text.contains("出院记录")) dischargeScore += 3;
        if (text.contains("入院诊断") || text.contains("出院诊断")) dischargeScore += 2;
        if (text.contains("住院号") || text.contains("入院日期") || text.contains("出院日期")) dischargeScore += 1;
        if (text.contains("出院医嘱") || text.contains("诊疗经过")) dischargeScore += 2;

        // 检验报告关键词
        int labScore = 0;
        if (text.contains("检验报告") || text.contains("检验报告单") || text.contains("化验报告")) labScore += 3;
        if (text.contains("参考范围") || text.contains("参考值")) labScore += 2;
        if (text.contains("白细胞") || text.contains("红细胞") || text.contains("血红蛋白") || text.contains("血小板")) labScore += 1;
        if (text.contains("谷丙转氨酶") || text.contains("总胆固醇") || text.contains("甘油三酯")) labScore += 1;
        if (text.contains("↑") || text.contains("↓")) labScore += 1;

        // 门诊病历关键词
        int outpatientScore = 0;
        if (text.contains("门诊病历") || text.contains("门诊记录")) outpatientScore += 3;
        if (text.contains("就诊卡号") || text.contains("就诊时间")) outpatientScore += 2;
        if (text.contains("主诉") && text.contains("现病史") && text.contains("初步诊断")) outpatientScore += 2;
        if (text.contains("处理意见") || text.contains("复诊")) outpatientScore += 1;

        // 返回得分最高的类型
        int maxScore = Math.max(dischargeScore, Math.max(labScore, outpatientScore));
        if (maxScore < 2) {
            return UNKNOWN;
        }
        if (dischargeScore == maxScore) return DISCHARGE_SUMMARY;
        if (labScore == maxScore) return LAB_REPORT;
        return OUTPATIENT_RECORD;
    }
}
