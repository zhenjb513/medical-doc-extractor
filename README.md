# 医疗文档智能结构化抽取系统

> 基于Spring AI + 大模型的医疗文档信息抽取系统，支持出院小结、检验报告、门诊病历等多种医疗文档的自动结构化抽取。

## 项目定位

医疗行业存在大量非结构化文档（出院小结、检验报告、门诊病历、手术记录等），人工录入效率低、成本高。本系统基于大语言模型（LLM），自动从医疗文档中提取结构化信息（诊断、用药、检验值、手术等），输出标准JSON格式，支持字段级置信度评估和抽取准确率自动评估。

## 与mkbAI的区别

| 维度 | mkbAI | medical-doc-extractor |
|---|---|---|
| 核心技术 | RAG检索问答 | 信息抽取（结构化输出） |
| 输入 | 用户问题 | 医疗文档 |
| 输出 | 自然语言答案 | 结构化JSON |
| 关键技术 | 向量检索、引用溯源 | JSON Schema、Function Calling、置信度评估 |

两个项目技术栈互补，共同体现医疗AI应用的完整能力。

## 技术栈

- **后端框架**：Spring Boot 3.4.0
- **AI框架**：Spring AI 1.0.0-M6
- **大模型**：智谱GLM-4-Flash
- **数据库**：MySQL 8.0（存储抽取结果）
- **PDF解析**：Apache PDFBox 3.0.2
- **Word解析**：Apache POI 5.2.5
- **OCR**：Tesseract OCR 5.3+
- **构建工具**：Maven 3.9+
- **运行环境**：JDK 17+

## 功能模块

| 模块 | 核心能力 |
|---|---|
| 📄 **文档解析** | 支持PDF/Word/图片/文本格式，自动检测扫描件并触发OCR |
| 🔍 **OCR识别** | Tesseract中英文混合识别，图片预处理，质量评估，超时控制 |
| 🧠 **信息抽取（核心）** | 大模型结构化输出，分类型抽取模板，字段级置信度评估，低置信度标红 |
| 💾 **结果存储** | MySQL持久化，抽取历史记录，结果查询与导出 |
| 📊 **准确率评估** | 与Ground Truth对比，自动计算召回率/精确率/F1/数值准确率/异常识别准确率 |
| 🔌 **REST API** | 文档上传、抽取、查询、批量处理、评估、系统诊断 |

## 支持的文档类型

| 文档类型 | 抽取字段 |
|---|---|
| **出院小结** | 患者信息、入院诊断、出院诊断、手术记录、用药清单、关键检查、随访安排 |
| **检验报告** | 患者信息、检验项目列表（数值/单位/参考范围/异常标志）、异常汇总 |
| **门诊病历** | 患者信息、主诉、现病史、既往史、体格检查、辅助检查、初步诊断、用药、复诊安排 |

## 目录结构

```
medical-doc-extractor/
├── docs/                        # 项目文档
│   ├── 01-需求分析.md
│   ├── 02-系统设计.md
│   ├── 03-测试记录.md
│   └── 04-POC验证报告.md
├── sim_data/                    # 模拟测试文档
│   ├── 出院小结-心内科-张三.txt
│   ├── 出院小结-呼吸科-李四.txt
│   ├── 出院小结-普外科-王五.txt
│   ├── 检验报告-血常规-张三.txt
│   ├── 检验报告-生化全项-李四.txt
│   └── 门诊病历-赵六.txt
├── ground_truth/                # 标准答案（用于评估）
│   ├── 出院小结-心内科-张三.json
│   ├── 出院小结-呼吸科-李四.json
│   ├── 出院小结-普外科-王五.json
│   ├── 检验报告-血常规-张三.json
│   ├── 检验报告-生化全项-李四.json
│   └── 门诊病历-赵六.json
├── src/main/java/com/hospital/extractor/
│   ├── MedicalDocExtractorApplication.java
│   ├── controller/              # 控制器
│   ├── service/                 # 业务逻辑
│   ├── entity/                  # 实体类
│   ├── repository/              # 数据访问
│   ├── config/                  # 配置类
│   └── dto/                     # 数据传输对象
├── src/main/resources/
│   └── application.yml
└── pom.xml
```

## 快速开始

### 1. 环境要求

| 软件 | 最低版本 |
|---|---|
| JDK | 17+ |
| Maven | 3.9+ |
| MySQL | 8.0+ |
| Tesseract OCR | 5.3+（需安装chi_sim语言包） |

### 2. 数据库初始化

```sql
CREATE DATABASE IF NOT EXISTS medical_extractor
  DEFAULT CHARACTER SET utf8mb4
  DEFAULT COLLATE utf8mb4_unicode_ci;
```

### 3. 配置修改

编辑 `src/main/resources/application.yml`：

```yaml
spring:
  datasource:
    url: jdbc:mysql://localhost:3306/medical_extractor?...
    username: root
    password: your-password

  ai:
    zhipuai:
      api-key: your-zhipu-api-key

app:
  ocr:
    tesseract-path: C:/Program Files/Tesseract-OCR/tesseract.exe
    tessdata-dir: C:/Program Files/Tesseract-OCR/tessdata
```

### 4. 启动应用

```bash
mvn spring-boot:run -Dfile.encoding=UTF-8
```

启动成功后访问：http://localhost:8091

## API接口

| 接口 | 方法 | 说明 |
|---|---|---|
| /api/document/upload | POST | 上传文档 |
| /api/document/list | GET | 文档列表 |
| /api/document/{id} | GET | 文档详情 |
| /api/document/{id}/extract | POST | 触发信息抽取 |
| /api/document/{id}/result | GET | 获取抽取结果 |
| /api/extraction/batch | POST | 批量抽取 |
| /api/evaluation/run | POST | 运行评估 |
| /api/evaluation/report | GET | 获取评估报告 |
| /api/system/diag | GET | 系统诊断 |

## 评估指标

| 指标 | 说明 | 目标值 |
|---|---|---|
| 字段召回率 | 抽取到的字段数/总字段数 | ≥85% |
| 字段精确率 | 正确字段数/抽取字段数 | ≥85% |
| F1值 | 召回率和精确率的调和平均 | ≥85% |
| 数值准确率 | 数值型字段的抽取准确率 | ≥90% |
| 异常识别准确率 | 检验报告异常项目识别准确率 | ≥90% |

## 项目阶段

| 阶段 | 内容 | 状态 |
|---|---|---|
| 阶段1 | 项目初始化 + 需求分析 | ⏳ 进行中 |
| 阶段2 | 系统设计（模块、数据库、抽取模板） | 待开始 |
| 阶段3 | 文档解析 + OCR识别模块 | 待开始 |
| 阶段4 | 信息抽取核心模块（大模型结构化输出） | 待开始 |
| 阶段5 | 结果存储 + API接口 | 待开始 |
| 阶段6 | 评估模块 + 测试验证 + POC报告 | 待开始 |

## 免责声明

本项目仅供医疗文档智能结构化抽取技术的研发、测试和演示使用，所有测试数据均为模拟数据，不包含任何真实患者信息，不得用于任何临床诊断或医疗决策。
