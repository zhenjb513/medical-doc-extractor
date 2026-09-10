package com.hospital.extractor.service;

import com.hospital.extractor.dto.DocumentCategory;
import org.springframework.stereotype.Service;

/**
 * Prompt模板服务
 * 管理信息抽取的各种Prompt模板
 */
@Service
public class PromptTemplateService {

    /**
     * 通用抽取Prompt模板
     */
    private static final String GENERAL_EXTRACTION_TEMPLATE = """
            你是一个专业的医疗文档信息抽取专家。请从以下医疗文档中提取结构化信息，并以JSON格式输出。

            【文档类型】：%s
            【文档内容】：
            %s

            【抽取要求】：
            1. 严格按照指定的JSON Schema输出，不要添加额外字段
            2. 只提取文档中明确出现的信息，不要推测或编造
            3. 文档中没有的字段，设置为null或空数组
            4. 日期格式统一为YYYY-MM-DD
            5. 数值保留原始单位
            6. 诊断、用药等列表型字段，完整提取所有条目
            7. 不要输出任何解释性文字，只输出JSON

            【输出格式】：
            请直接输出JSON，不要输出Markdown格式或其他任何文字。
            """;

    /**
     * 出院小结抽取Prompt模板
     */
    private static final String DISCHARGE_SUMMARY_TEMPLATE = """
            你是一个专业的医疗文档信息抽取专家。请从以下出院小结中提取结构化信息，并以JSON格式输出。

            【文档内容】：
            %s

            【需要提取的字段】：
            {
              "patient_info": {
                "name": "姓名",
                "gender": "性别",
                "age": "年龄（整数）",
                "hospitalization_no": "住院号",
                "department": "科室",
                "bed_no": "床号",
                "admission_date": "入院日期（YYYY-MM-DD）",
                "discharge_date": "出院日期（YYYY-MM-DD）",
                "hospital_days": "住院天数（整数）"
              },
              "chief_complaint": "主诉",
              "admission_diagnosis": ["入院诊断1", "入院诊断2"],
              "discharge_diagnosis": ["出院诊断1", "出院诊断2"],
              "key_examinations": {
                "关键检查项目1": "检查结果",
                "关键检查项目2": "检查结果"
              },
              "procedures": [
                {
                  "name": "手术/操作名称",
                  "date": "日期（YYYY-MM-DD）",
                  "description": "关键描述"
                }
              ],
              "discharge_medications": [
                {
                  "name": "药品名称",
                  "dosage": "剂量",
                  "frequency": "频次",
                  "duration": "疗程"
                }
              ],
              "follow_up": "随访安排"
            }

            【抽取要求】：
            1. 严格按照上述JSON结构输出，不要添加或删除字段
            2. 只提取文档中明确出现的信息，不要推测或编造
            3. 文档中没有的字段，设置为null或空数组[]
            4. 入院诊断和出院诊断要分别提取，注意区分
            5. 用药清单要完整提取所有药品，包括名称、剂量、频次、疗程
            6. 日期格式统一为YYYY-MM-DD
            7. 不要输出任何解释性文字，只输出JSON

            请直接输出JSON。
            """;

    /**
     * 检验报告抽取Prompt模板
     */
    private static final String LAB_REPORT_TEMPLATE = """
            你是一个专业的医疗文档信息抽取专家。请从以下检验报告中提取结构化信息，并以JSON格式输出。

            【文档内容】：
            %s

            【需要提取的字段】：
            {
              "patient_info": {
                "name": "姓名",
                "gender": "性别",
                "age": "年龄（整数）",
                "department": "科室",
                "hospitalization_no": "住院号（如有）"
              },
              "report_type": "报告类型（如：血常规、生化全项等）",
              "sample_info": {
                "sample_type": "样本类型",
                "collection_time": "采样时间（YYYY-MM-DD HH:mm）",
                "report_time": "报告时间（YYYY-MM-DD HH:mm）"
              },
              "instrument": "检验仪器（如有）",
              "results": [
                {
                  "item_name": "检验项目名称",
                  "value": "结果值",
                  "unit": "单位",
                  "reference_range": "参考范围",
                  "abnormal": "是否异常（true/false）",
                  "abnormal_direction": "异常方向（↑升高/↓降低/空字符串表示正常）"
                }
              ],
              "abnormal_items": ["异常项目1", "异常项目2"],
              "summary": "结果摘要或异常提示（如有）"
            }

            【抽取要求】：
            1. 严格按照上述JSON结构输出，不要添加或删除字段
            2. 每个检验项目都要提取，包括项目名称、结果值、单位、参考范围
            3. 正确识别异常标志：↑表示升高，↓表示降低
            4. 异常项目要汇总到abnormal_items列表中
            5. 注意区分不同子类的检验项目（肝功、肾功、血脂等），但都放在results数组中
            6. 文档中没有的字段，设置为null或空数组[]
            7. 不要输出任何解释性文字，只输出JSON

            请直接输出JSON。
            """;

    /**
     * 门诊病历抽取Prompt模板
     */
    private static final String OUTPATIENT_RECORD_TEMPLATE = """
            你是一个专业的医疗文档信息抽取专家。请从以下门诊病历中提取结构化信息，并以JSON格式输出。

            【文档内容】：
            %s

            【需要提取的字段】：
            {
              "patient_info": {
                "name": "姓名",
                "gender": "性别",
                "age": "年龄（整数）",
                "department": "就诊科室",
                "visit_time": "就诊时间（YYYY-MM-DD HH:mm）",
                "doctor": "就诊医生（如有）"
              },
              "chief_complaint": "主诉",
              "present_illness": "现病史",
              "past_history": "既往史",
              "personal_history": "个人史",
              "menstrual_obstetric_history": "月经婚育史（如有）",
              "family_history": "家族史",
              "physical_examination": "体格检查（完整描述）",
              "auxiliary_examinations": [
                {
                  "item": "检查项目",
                  "date": "检查日期（YYYY-MM-DD）",
                  "result": "检查结果"
                }
              ],
              "preliminary_diagnosis": ["初步诊断1", "初步诊断2"],
              "treatment": {
                "medications": [
                  {
                    "name": "药品名称",
                    "dosage": "剂量",
                    "frequency": "频次",
                    "timing": "服用时间（餐前/餐后等）",
                    "duration": "疗程",
                    "purpose": "用药目的（如有）"
                  }
                ],
                "lifestyle_advice": ["生活方式建议1", "生活方式建议2"],
                "follow_up": ["复诊安排1", "复诊安排2"]
              }
            }

            【抽取要求】：
            1. 严格按照上述JSON结构输出，不要添加或删除字段
            2. 只提取文档中明确出现的信息，不要推测或编造
            3. 文档中没有的字段，设置为null或空数组[]
            4. 初步诊断要完整提取所有诊断条目
            5. 用药清单要完整提取所有药品，包括名称、剂量、频次、疗程
            6. 辅助检查要提取检查项目、日期、结果
            7. 日期格式统一为YYYY-MM-DD
            8. 不要输出任何解释性文字，只输出JSON

            请直接输出JSON。
            """;

    /**
     * 置信度评估Prompt模板
     */
    private static final String CONFIDENCE_EVALUATION_TEMPLATE = """
            请对以下医疗文档抽取结果的每个字段进行置信度评估。

            【评估标准】：
            - 0.9-1.0：文档中明确出现，信息完整清晰
            - 0.7-0.89：文档中出现但表述不够清晰，或需要简单推断
            - 0.5-0.69：文档中信息不完整，需要较多推断
            - <0.5：文档中没有明确信息，可能是推测或null

            【抽取结果】：
            %s

            【原始文档】：
            %s

            【输出要求】：
            请输出JSON格式，每个字段对应一个置信度评分（0-1的小数）。
            对于嵌套对象，逐层输出置信度。
            对于数组，输出整体置信度和每个元素的置信度。
            不要输出任何解释性文字，只输出JSON。

            请直接输出JSON。
            """;

    /**
     * 文档类型识别Prompt
     */
    private static final String DOCUMENT_TYPE_DETECTION_TEMPLATE = """
            请判断以下医疗文档属于哪种类型，并只输出类型名称。

            【可选类型】：
            - DISCHARGE_SUMMARY（出院小结/出院记录）
            - LAB_REPORT（检验报告/化验报告）
            - OUTPATIENT_RECORD（门诊病历/门诊记录）
            - UNKNOWN（其他/无法判断）

            【文档内容】：
            %s

            【判断依据】：
            - 出院小结：包含入院诊断、出院诊断、住院号、入院日期、出院日期、出院医嘱等
            - 检验报告：包含检验项目、结果值、单位、参考范围、异常标志（↑↓）等
            - 门诊病历：包含主诉、现病史、初步诊断、处理意见、复诊安排等

            请只输出类型名称（DISCHARGE_SUMMARY / LAB_REPORT / OUTPATIENT_RECORD / UNKNOWN），不要输出任何其他文字。
            """;

    /**
     * 获取通用抽取Prompt
     */
    public String getGeneralExtractionPrompt(DocumentCategory category, String documentText) {
        return String.format(GENERAL_EXTRACTION_TEMPLATE, category.getDescription(), documentText);
    }

    /**
     * 根据文档类型获取对应的抽取Prompt
     */
    public String getExtractionPrompt(DocumentCategory category, String documentText) {
        return switch (category) {
            case DISCHARGE_SUMMARY -> String.format(DISCHARGE_SUMMARY_TEMPLATE, documentText);
            case LAB_REPORT -> String.format(LAB_REPORT_TEMPLATE, documentText);
            case OUTPATIENT_RECORD -> String.format(OUTPATIENT_RECORD_TEMPLATE, documentText);
            case UNKNOWN -> String.format(GENERAL_EXTRACTION_TEMPLATE, "未知类型", documentText);
        };
    }

    /**
     * 获取置信度评估Prompt
     */
    public String getConfidenceEvaluationPrompt(String extractionResult, String documentText) {
        return String.format(CONFIDENCE_EVALUATION_TEMPLATE, extractionResult, documentText);
    }

    /**
     * 获取文档类型识别Prompt
     */
    public String getDocumentTypeDetectionPrompt(String documentText) {
        return String.format(DOCUMENT_TYPE_DETECTION_TEMPLATE, documentText);
    }

    /**
     * 获取JSON解析失败时的重试Prompt（强调格式要求）
     */
    public String getRetryPrompt(DocumentCategory category, String documentText, String previousOutput) {
        String basePrompt = getExtractionPrompt(category, documentText);
        return basePrompt + "\n\n【重要提醒】：\n" +
                "上一次输出的JSON格式不正确，请严格按照要求输出纯JSON格式。\n" +
                "不要输出Markdown代码块标记（```json或```）。\n" +
                "不要输出任何解释性文字。\n" +
                "只输出完整的JSON对象。\n\n" +
                "上一次的错误输出：\n" + previousOutput;
    }
}
