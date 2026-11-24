package com.hospital.extractor.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.stream.Stream;

import static com.hospital.extractor.service.EvalFixtures.sameMeaning;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 「答得像不像」的判定表：每行都是临床上先想清楚该不该算对，再写成断言。
 * 改判定口径必须同时改这张表，不然就是无声的口径漂移。
 */
class TextMatchRulesTest {

    static Stream<Arguments> cases() {
        return Stream.of(
                // ===== 临床上算错，必须判否 =====
                Arguments.of("不同病别", "急性胆囊炎", "急性阑尾炎", false),
                Arguments.of("疝气类型写错", "腹股沟直疝", "腹股沟斜疝", false),
                Arguments.of("长句里只换一个关键字", "右侧腹股沟直疝", "右侧腹股沟斜疝", false),
                Arguments.of("糖尿病分型写错", "1型糖尿病", "2型糖尿病", false),
                Arguments.of("分型写反", "2型糖尿病", "1型糖尿病", false),
                Arguments.of("心功能分级写错", "心功能NYHA III级", "心功能NYHA II级", false),
                Arguments.of("烧伤分度写错", "浅III度烧伤", "浅II度烧伤", false),
                Arguments.of("剂量写错", "丙泊酚200mg", "丙泊酚120mg", false),
                Arguments.of("剂量单位分开写也是错", "布地奈德 200μg", "布地奈德 600μg", false),
                Arguments.of("同一单位换个数值", "血红蛋白138g/L", "血红蛋白125g/L", false),
                Arguments.of("化验值多写一位", "6.25", "6.2", false),
                Arguments.of("多个数值漏一个", "白细胞6.5×10^9/L", "白细胞6.5×10^9/L，血红蛋白125g/L", false),
                Arguments.of("主诉时间写错", "反复上腹部隐痛3月，加重3周", "反复上腹部隐痛3月，加重1周", false),
                Arguments.of("体征阴阳性写反", "Murphy征（+），无反跳痛", "Murphy征（-），无反跳痛", false),
                Arguments.of("复方药只写单成分", "阿莫西林", "阿莫西林克拉维酸钾", false),
                Arguments.of("相关但不是同一个病", "高血压性心脏病", "高血压", false),
                Arguments.of("人名近似", "张三丰", "张三", false),
                Arguments.of("姓名混进一串人里", "张三李四王五赵六", "李四", false),

                // ===== 临床上算对，必须判是 =====
                Arguments.of("只是多几个空格", "2 型 糖 尿 病", "2型糖尿病", true),
                Arguments.of("全角半角括号", "十二指肠球部溃疡(A1期)", "十二指肠球部溃疡（A1期）", true),
                Arguments.of("同成分不同剂型", "阿莫西林胶囊", "阿莫西林", true),
                Arguments.of("省略剂量与括注", "头孢呋辛钠", "头孢呋辛钠1.5g（术前30分钟静滴）", true),
                Arguments.of("复方拆开写但成分都在", "阿莫西林 0.625g 克拉维酸钾 0.125g", "阿莫西林克拉维酸钾", true),
                Arguments.of("分级只是写法不同", "心功能2级", "心功能II级", true),
                Arguments.of("主诉换个说法、数字都在", "上腹部隐痛反复发作3个月，近1周加重", "反复上腹部隐痛3月，加重1周", true),
                Arguments.of("结论换个说法、字都在", "血常规各项基本正常", "血常规基本正常", true),
                Arguments.of("摘要写得更长但内容一致",
                        "血常规各项基本正常，仅血小板分布宽度轻度降低，无明显临床意义",
                        "血常规基本正常，仅血小板分布宽度轻度降低", true),
                Arguments.of("短结论扩写、长度还般配", "未见异常组织", "未见异常", true),

                // ===== 已知的偏严项：宁可判错，也不放过硬事实靠"被包含"蒙对 =====
                // 标准答案只有 4 个字、抽取结果写了一长串时，长度比不到 0.5，覆盖率通道不受理
                Arguments.of("偏严：4字对10字", "未见异常，黏膜未见异常", "未见异常", false),
                Arguments.of("偏严：病理结论扩写太多", "未见异常组织细胞形态", "未见异常", false));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    @DisplayName("判定表逐条核对")
    void decisionTable(String caseName, String extracted, String groundTruth, boolean expected) {
        assertEquals(expected, sameMeaning(extracted, groundTruth),
                () -> "『" + caseName + "』判定不符：标准答案=" + groundTruth + "，抽取结果=" + extracted);
    }
}
