# 医疗文档智能结构化抽取系统

> 基于 Spring AI + 大语言模型的医疗文档信息抽取系统，支持出院小结、检验报告、门诊病历等多种医疗文档的自动结构化抽取，输出标准 JSON 格式并提供字段级置信度评估。

---

## 项目定位

医疗行业存在大量非结构化文档（出院小结、检验报告、门诊病历、手术记录等），人工录入效率低、成本高。本系统基于大语言模型（LLM），自动从医疗文档中提取结构化信息（诊断、用药、检验值、手术等），输出标准 JSON 格式，支持字段级置信度评估和抽取准确率自动评估。

## 核心特性

- 📄 **多格式文档解析**：PDF / Word / 图片 / 纯文本，自动检测扫描件并触发 OCR
- 🔍 **智能 OCR**：Tesseract 中英文混合识别，图片预处理，质量评估，超时控制
- 🧠 **大模型信息抽取**：基于 Spring AI 的结构化输出，分类型抽取 Prompt 模板，字段级置信度评估
- 💾 **持久化存储**：MySQL + JPA，抽取历史记录，结果查询
- 📊 **准确率评估**：与 Ground Truth 对比，自动计算召回率 / 精确率 / F1 / 数值准确率 / 异常识别准确率
- 🔌 **REST API + Swagger**：完整的 RESTful 接口，Swagger UI 在线调试

---

## 技术栈

| 类别 | 技术 | 版本 |
|---|---|---|
| 后端框架 | Spring Boot | 3.5.10 |
| AI 框架 | Spring AI | 1.1.2 |
| AI 框架扩展 | Spring AI Alibaba | 1.1.2.3 |
| 大模型 | 阿里云百炼 DashScope · qwen-plus | — |
| 数据库 | MySQL | 8.0+ |
| ORM | Spring Data JPA + Hibernate | — |
| PDF 解析 | Apache PDFBox | 3.0.2 |
| Word 解析 | Apache POI | 5.2.5 |
| OCR | Tesseract OCR | 5.3+ |
| JSON 处理 | Jackson | — |
| API 文档 | springdoc-openapi (Swagger UI) | 2.9.1 |
| 构建工具 | Maven | 3.9+ |
| 运行环境 | JDK | 17+ |

---

## 支持的文档类型

| 文档类型 | 主要抽取字段 |
|---|---|
| **出院小结** | 患者信息、入院诊断、出院诊断、手术记录、用药清单、关键检查、随访安排 |
| **检验报告** | 患者信息、检验项目列表（数值 / 单位 / 参考范围 / 异常标志）、异常汇总 |
| **门诊病历** | 患者信息、主诉、现病史、既往史、体格检查、辅助检查、初步诊断、用药、复诊安排 |

---

## 目录结构

```
medical-doc-extractor/
├── docs/                           # 项目设计文档
│   ├── 01-需求分析.md
│   ├── 02-系统设计.md
│   ├── 03-API接口文档.md
│   ├── 04-代码结构说明.md
│   └── 模拟数据说明.md
├── sim_data/                       # 模拟测试文档（txt）
│   ├── 出院小结-心内科-张三.txt
│   ├── 出院小结-呼吸科-李四.txt
│   ├── 出院小结-普外科-王五.txt
│   ├── 检验报告-血常规-张三.txt
│   ├── 检验报告-生化全项-李四.txt
│   └── 门诊病历-赵六.txt
├── ground_truth/                   # 标准答案 JSON（用于评估）
│   ├── 出院小结-心内科-张三.json
│   ├── 出院小结-呼吸科-李四.json
│   ├── 出院小结-普外科-王五.json
│   ├── 检验报告-血常规-张三.json
│   ├── 检验报告-生化全项-李四.json
│   └── 门诊病历-赵六.json
├── sql/
│   └── 01-create-tables.sql        # 建表脚本（可选，JPA ddl-auto=update 可自动生成）
├── src/main/java/com/hospital/extractor/
│   ├── MedicalDocExtractorApplication.java   # 启动类
│   ├── controller/                # REST 控制器
│   │   ├── DocumentController.java
│   │   └── ExtractionController.java
│   ├── service/                   # 业务逻辑层
│   │   ├── DocumentParserService.java       # 文档解析（PDF/Word/OCR）
│   │   ├── DocumentService.java             # 文档管理
│   │   ├── ExtractionService.java           # ★ 核心：大模型信息抽取
│   │   ├── OcrService.java                  # OCR 识别
│   │   ├── PromptTemplateService.java       # 抽取 Prompt 模板
│   │   └── JsonValidationService.java       # JSON 结构校验
│   ├── entity/                    # JPA 实体
│   │   ├── Document.java
│   │   ├── ExtractionHistory.java
│   │   └── EvaluationResult.java
│   ├── repository/                # Spring Data JPA Repository
│   ├── config/                    # 配置类
│   └── dto/                       # 数据传输对象
├── src/main/resources/
│   └── application.yml
└── pom.xml
```

---

## 快速开始

### 1. 环境要求

| 软件 | 最低版本 | 备注 |
|---|---|---|
| JDK | 17+ | 推荐 21 |
| Maven | 3.9+ | — |
| MySQL | 8.0+ | — |
| Tesseract OCR | 5.3+ | 需安装 `chi_sim`（简体中文）语言包 |
| 阿里云 DashScope API Key | — | [控制台申请](https://bailian.console.aliyun.com/) |

### 2. 数据库准备

```sql
CREATE DATABASE IF NOT EXISTS medical_extractor
  DEFAULT CHARACTER SET utf8mb4
  DEFAULT COLLATE utf8mb4_unicode_ci;
```

> 也可直接使用已有的库（如 `demoAI`），JPA `ddl-auto: update` 会自动建表。

### 3. 修改配置

编辑 `src/main/resources/application.yml`：

```yaml
spring:
  datasource:
    url: jdbc:mysql://localhost:3306/medical_extractor?useUnicode=true&characterEncoding=utf8&useSSL=false&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true
    username: root
    password: your-password

  ai:
    dashscope:
      api-key: your-dashscope-api-key
      chat:
        options:
          model: qwen-plus
          temperature: 0.1

app:
  ocr:
    tesseract-path: C:/Program Files/Tesseract-OCR/tesseract.exe
    tessdata-dir: C:/Program Files/Tesseract-OCR/tessdata
```

### 4. 启动应用

```bash
mvn spring-boot:run -Dfile.encoding=UTF-8
```

启动成功后：

| 访问入口 | URL |
|---|---|
| 应用根地址 | http://localhost:8091 |
| **Swagger UI（推荐调试）** | http://localhost:8091/swagger-ui.html |
| OpenAPI JSON | http://localhost:8091/api-docs |

---

## API 接口一览

### 文档管理 `/api/document`

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/upload` | 上传文档（multipart/form-data，字段名 `file`） |
| GET | `/list` | 文档列表（分页，支持按 `extractStatus` / `docCategory` 过滤） |
| GET | `/{id}` | 文档详情 |
| DELETE | `/{id}` | 删除文档 |
| POST | `/{id}/parse` | 解析文档（提取文本，含 OCR 自动触发） |
| GET | `/{id}/text` | 获取文档解析后的完整文本 |

### 信息抽取 `/api/extraction`

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/{documentId}/extract` | 触发单次信息抽取 |
| GET | `/{documentId}/result` | 获取抽取结果（含置信度） |
| GET | `/{documentId}/status` | 获取抽取状态 |
| GET | `/{documentId}/history` | 获取该文档的抽取历史 |
| POST | `/batch` | 批量抽取，请求体 `{"documentIds": [1, 2, 3]}` |

> 所有接口统一返回格式：`{ "code": 200, "message": "...", "data": {...} }`（参见 `ApiResponse.java`）。

---

## 核心工作流程

```
文档上传 → 文档解析(PDF/Word/OCR) → 文本质量评估 → 
Prompt模板匹配(按文档类型) → 大模型结构化抽取 → 
JSON校验 + 置信度计算 → 结果持久化 → (可选) Ground Truth 评估
```

---

## 评估指标（与 Ground Truth 对比）

| 指标 | 说明 | 目标值 |
|---|---|---|
| 字段召回率 | 抽取到的字段数 / Ground Truth 总字段数 | ≥ 85% |
| 字段精确率 | 正确字段数 / 抽取字段数 | ≥ 85% |
| F1 值 | 召回率与精确率的调和平均 | ≥ 85% |
| 数值准确率 | 数值型字段（如检验值）的抽取准确率 | ≥ 90% |
| 异常识别准确率 | 检验报告中异常项目（↑/↓）识别准确率 | ≥ 90% |

---

## 常见问题

**Q: 启动时报 `Communications link failure`？**
A: 检查 MySQL 是否启动、端口是否为 3306、用户名密码是否正确。

**Q: 启动时报 `Invalid API key`？**
A: 确认 `spring.ai.dashscope.api-key` 已填入有效的阿里云百炼 API Key。

**Q: OCR 报 `tesseract not found`？**
A: 安装 Tesseract OCR 5.3+，并在 `application.yml` 中配置正确的 `tesseract-path` 和 `tessdata-dir`。Windows 下默认安装路径通常为 `C:/Program Files/Tesseract-OCR/`。

**Q: 如何切换其他大模型？**
A: 修改 `spring.ai.dashscope.chat.options.model`，可选 `qwen-turbo`、`qwen-max` 等（需 DashScope 支持）。如需切换智谱、OpenAI 等，引入对应 Spring AI starter 并替换配置即可。

---

## 免责声明

本项目仅供医疗文档智能结构化抽取技术的研发、测试和演示使用。所有测试数据均为模拟数据，不包含任何真实患者信息，不得用于任何临床诊断或医疗决策。