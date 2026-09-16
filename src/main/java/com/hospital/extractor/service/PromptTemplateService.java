package com.hospital.extractor.service;

import com.hospital.extractor.dto.DocumentCategory;
import org.springframework.stereotype.Service;

@Service
public class PromptTemplateService {

    private static final String GENERAL_EXTRACTION_TEMPLATE = """
            你是一个专业的医疗文档信息抽取专家。请从以下医疗文档中提取结构化信息，并以JSON格式输出。

            【文档类型】：%s
            【文档内容】：
            %s

            【输出格式】：
            严格按照以下JSON结构输出，不要添加或删除字段：
            {
              "patient_info": {
                "name": "姓名",
                "gender": "性别",
                "age": "年龄（整数）",
                "department": "科室",
                "hospitalization_no": "住院号（如有）"
              },
              "key_findings": "文档中的关键发现或核心内容摘要",
              "primary_diagnosis": ["主要诊断1", "主要诊断2"],
              "treatments": ["治疗/处理措施1", "治疗/处理措施2"],
              "summary": "文档整体摘要（如有）"
            }

            【抽取要求】：
            1. 严格按照上述JSON结构输出，不要添加或删除字段
            2. 只提取文档中明确出现的信息，不要推测或编造
            3. 文档中没有的字段，设置为null或空数组[]
            4. 日期格式统一为YYYY-MM-DD
            5. 不要输出任何解释性文字，只输出JSON

            请直接输出JSON。
            """;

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
                "ethnicity": "民族（如有）",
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
                "blood_routine": {
                  "wbc": "白细胞值及单位",
                  "neutrophil_percent": "中性粒细胞百分比",
                  "hemoglobin": "血红蛋白值及单位",
                  "platelet": "血小板值及单位"
                },
                "liver_function": {
                  "alt": "谷丙转氨酶值及单位",
                  "ast": "谷草转氨酶值及单位",
                  "total_bilirubin": "总胆红素值及单位",
                  "direct_bilirubin": "直接胆红素值及单位",
                  "albumin": "白蛋白值及单位"
                },
                "amylase": "淀粉酶值及单位（如有）",
                "crp": "C反应蛋白值及单位（如有）",
                "abdominal_ultrasound": "腹部超声结果（如有）",
                "abdominal_ct": "腹部CT结果（如有）",
                "pathology": "病理结果（如有）"
              },
              "physical_exam": {
                "temperature": "体温",
                "pulse": "脉搏",
                "respiration": "呼吸",
                "blood_pressure": "血压",
                "abdominal": "腹部体征"
              },
              "procedures": [
                {
                  "name": "手术/操作名称",
                  "date": "日期（YYYY-MM-DD）",
                  "anesthesia": "麻醉方式",
                  "findings": "术中发现",
                  "blood_loss": "出血量",
                  "transfusion": "输血情况"
                }
              ],
              "discharge_medications": [
                {
                  "name": "药品名称",
                  "dosage": "剂量",
                  "frequency": "频次",
                  "duration": "疗程或说明"
                }
              ],
              "wound_healing": "伤口愈合情况（如有）",
              "follow_up": "随访安排"
            }

            【抽取要求】：
            1. 严格按照上述JSON结构输出，不要添加或删除字段
            2. 只提取文档中明确出现的信息，不要推测或编造
            3. 文档中没有的字段，设置为null或空数组[]
            4. blood_routine和liver_function内的子字段按实际检查结果填写
            5. 用药清单要完整提取所有药品，包括名称、剂量、频次、疗程
            6. 日期格式统一为YYYY-MM-DD
            7. 不要输出任何解释性文字，只输出JSON

            请直接输出JSON。
            """;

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
              "sample_info": {
                "sample_type": "样本类型",
                "collection_time": "采样时间（YYYY-MM-DD HH:mm）",
                "report_time": "报告时间（YYYY-MM-DD HH:mm）"
              },
              "instrument": "检验仪器（如有）",
              "report_type": "报告类型（如：血常规、生化全项等）",
              "results": {
                "liver_function": {
                  "项目英文缩写": {"value": "结果值", "unit": "单位", "reference": "参考范围", "abnormal": true/false},
                  "其他项目": {...}
                },
                "renal_function": {
                  "...": {...}
                },
                "blood_lipids": {
                  "...": {...}
                },
                "electrolytes": {
                  "...": {...}
                },
                "其他功能分组": {
                  "...": {...}
                }
              },
              "abnormal_items": [
                {"item": "异常项目名称", "value": "结果值", "reference": "参考范围", "direction": "↑/↓", "note": "备注（如有）"}
              ],
              "summary": "结果摘要或异常提示（如有）"
            }

            【抽取要求】：
            1. 严格按照上述JSON结构输出，不要添加或删除字段
            2. results按功能分组（如liver_function肝功、renal_function肾功等），每组内是项目缩写作为key
            3. 每个项目对象包含value（结果值）、unit（单位）、reference（参考范围）、abnormal（是否异常true/false）
            4. 异常标志↑表示升高，↓表示降低，填入direction字段
            5. 所有异常项目汇总到abnormal_items数组中，每项包含item、value、reference、direction、note
            6. 文档中没有的功能分组不要输出，没有的字段设为null或空数组[]
            7. 不要输出任何解释性文字，只输出JSON

            请直接输出JSON。
            """;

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
                "ethnicity": "民族（如有）",
                "card_no": "就诊卡号（如有）",
                "occupation": "职业（如有）",
                "marital_status": "婚姻状况（如有）",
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
              "physical_examination": {
                "temperature": "体温",
                "pulse": "脉搏",
                "respiration": "呼吸",
                "blood_pressure": "血压",
                "abdomen": "腹部体征",
                "其他体征": "按实际内容补充"
              },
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
                    "timing": "服用时间（餐前/餐后等，如有）",
                    "duration": "疗程",
                    "purpose": "用药目的（如有）"
                  }
                ],
                "regimen_note": "治疗方案备注（如有）",
                "lifestyle_advice": ["生活方式建议1", "生活方式建议2"],
                "follow_up": ["复诊安排1", "复诊安排2"]
              }
            }

            【抽取要求】：
            1. 严格按照上述JSON结构输出，不要添加或删除字段
            2. 只提取文档中明确出现的信息，不要推测或编造
            3. 文档中没有的字段，设置为null或空数组[]
            4. physical_examination必须是对象，按文档中实际体征项目填入子字段
            5. 初步诊断要完整提取所有诊断条目
            6. 用药清单要完整提取所有药品
            7. 日期格式统一为YYYY-MM-DD
            8. 不要输出任何解释性文字，只输出JSON

            请直接输出JSON。
            """;

    private static final String SURGERY_RECORD_TEMPLATE = """
            你是一个专业的医疗文档信息抽取专家。请从以下手术记录中提取结构化信息，并以JSON格式输出。

            【文档内容】：
            %s

            【需要提取的字段】：
            {
              "patient_info": {
                "name": "姓名",
                "gender": "性别",
                "age": "年龄（整数）",
                "ethnicity": "民族（如有）",
                "hospitalization_no": "住院号",
                "department": "科室",
                "bed_no": "床号"
              },
              "preoperative_diagnosis": ["术前诊断1", "术前诊断2"],
              "postoperative_diagnosis": ["术后诊断1", "术后诊断2"],
              "surgery_name": "手术名称",
              "surgery_date": "手术日期（YYYY-MM-DD）",
              "surgery_duration": "手术时间/时长",
              "anesthesia": "麻醉方式",
              "surgeon": "主刀医生",
              "assistants": ["助手1", "助手2"],
              "anesthesiologist": "麻醉医生",
              "nurse": "巡回/器械护士（如有）",
              "surgery_process": [
                "手术步骤1",
                "手术步骤2"
              ],
              "intraoperative_findings": {
                "ascites": "腹腔积液情况（如有）",
                "liver": "肝脏情况（如有）",
                "gallbladder": "胆囊情况（如有，腹部手术）",
                "gallstones": "结石情况（如有）",
                "common_bile_duct": "胆总管情况（如有）",
                "triangle": "胆囊三角情况（如有）"
              },
              "intraoperative_medications": {
                "induction": "麻醉诱导用药",
                "maintenance": "麻醉维持用药",
                "fluid": "输液",
                "antibiotic": "抗生素（如有）"
              },
              "blood_loss": "出血量",
              "blood_transfusion": "输血情况",
              "postoperative_notes": [
                "术后注意事项1",
                "术后注意事项2"
              ]
            }

            【抽取要求】：
            1. 严格按照上述JSON结构输出，不要添加或删除字段
            2. 只提取文档中明确出现的信息，不要推测或编造
            3. 文档中没有的字段，设置为null或空数组[]
            4. surgery_process按顺序逐步描述手术步骤
            5. intraoperative_findings按实际手术部位填写相关子字段，没有的设为null
            6. 日期格式统一为YYYY-MM-DD
            7. 不要输出任何解释性文字，只输出JSON

            请直接输出JSON。
            """;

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

    private static final String DOCUMENT_TYPE_DETECTION_TEMPLATE = """
            请判断以下医疗文档属于哪种类型，并只输出类型名称。

            【可选类型】：
            - DISCHARGE_SUMMARY（出院小结/出院记录）
            - LAB_REPORT（检验报告/化验报告）
            - OUTPATIENT_RECORD（门诊病历/门诊记录）
            - SURGERY_RECORD（手术记录）
            - UNKNOWN（其他/无法判断）

            【文档内容】：
            %s

            【判断依据】：
            - 出院小结：包含入院诊断、出院诊断、住院号、入院日期、出院日期、出院医嘱等
            - 检验报告：包含检验项目、结果值、单位、参考范围、异常标志（↑↓）等
            - 门诊病历：包含主诉、现病史、初步诊断、处理意见、复诊安排等
            - 手术记录：包含术前诊断、术后诊断、手术名称、麻醉方式、术者、术中情况等

            请只输出类型名称（DISCHARGE_SUMMARY / LAB_REPORT / OUTPATIENT_RECORD / SURGERY_RECORD / UNKNOWN），不要输出任何其他文字。
            """;

    public String getGeneralExtractionPrompt(DocumentCategory category, String documentText) {
        return String.format(GENERAL_EXTRACTION_TEMPLATE, category.getDescription(), documentText);
    }

    public String getExtractionPrompt(DocumentCategory category, String documentText) {
        return switch (category) {
            case DISCHARGE_SUMMARY -> String.format(DISCHARGE_SUMMARY_TEMPLATE, documentText);
            case LAB_REPORT -> String.format(LAB_REPORT_TEMPLATE, documentText);
            case OUTPATIENT_RECORD -> String.format(OUTPATIENT_RECORD_TEMPLATE, documentText);
            case SURGERY_RECORD -> String.format(SURGERY_RECORD_TEMPLATE, documentText);
            case UNKNOWN -> String.format(GENERAL_EXTRACTION_TEMPLATE, "未知类型", documentText);
        };
    }

    public String getConfidenceEvaluationPrompt(String extractionResult, String documentText) {
        return String.format(CONFIDENCE_EVALUATION_TEMPLATE, extractionResult, documentText);
    }

    public String getDocumentTypeDetectionPrompt(String documentText) {
        return String.format(DOCUMENT_TYPE_DETECTION_TEMPLATE, documentText);
    }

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