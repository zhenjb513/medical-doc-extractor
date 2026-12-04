<style>p, li, td, th, blockquote, ol, ul { font-size: 17px; line-height: 1.75; } pre { font-size: 15px; } td, th { padding: 6px 12px; }</style>

# 医疗文档智能结构化抽取系统

> 基于 Spring AI + 大语言模型的医疗文档信息抽取系统，支持出院小结、检验报告、门诊病历、手术记录等多种医疗文档的自动结构化抽取，输出标准 JSON 格式并提供字段级准确率自动评估。

---

## 项目定位

医疗行业存在大量非结构化文档（出院小结、检验报告、门诊病历、手术记录等），人工录入效率低、成本高。本系统基于大语言模型（LLM），自动从医疗文档中提取结构化信息（诊断、用药、检验值、手术等），输出标准 JSON 格式，并与标准答案（Ground Truth）对比自动评估抽取准确率。抽取结果附一个整体置信度（按非空字段占比算出的 0-1 小数）；逐字段置信度打分和低分标红都还没实现。

## 核心特性

- 📄 **多格式文档解析**：PDF / Word（docx + HTML格式doc） / 图片（PNG/JPG） / 纯文本，自动检测扫描件并触发 OCR
- 🔍 **智能 OCR**：Tesseract 中英文混合识别（chi_sim+eng），图片预处理，质量评估，超时控制
- 🧠 **大模型信息抽取**：基于 Spring AI 的结构化输出，分类型抽取 Prompt 模板，结果附整体置信度（非空字段占比）
- 💾 **持久化存储**：MySQL + JPA，抽取历史记录，结果查询
- 📊 **准确率自动评估**：与 Ground Truth 对比，自动计算召回率 / 精确率 / F1 / 数值准确率 / 异常识别准确率
- 🖥️ **可视化前端页面**：医疗风格 Web 界面，支持批量上传、抽取结果查看、评估报告展示
- 🔌 **REST API + Swagger**：完整的 RESTful 接口，Swagger UI 在线调试

---

## 系统架构图

```mermaid
%%{init: {'theme':'base', 'themeVariables': { 'fontSize': '16px', 'fontFamily': 'Microsoft YaHei, SimHei, sans-serif', 'primaryColor': '#f0f7ff', 'primaryTextColor': '#263238', 'primaryBorderColor': '#607d8b', 'lineColor': '#546e7a' }, 'flowchart': { 'curve': 'basis', 'nodeSpacing': 40, 'rankSpacing': 50, 'useMaxWidth': true, 'htmlLabels': true }}}%%
graph TB
    subgraph 用户层
        A[医疗风格Web前端]
        B[REST API / Swagger]
    end

    subgraph 应用层 Spring Boot 3.5
        C[文档上传 Controller]
        D[抽取 Controller]
        E[评估 Controller]
        F[文档解析服务]
        G[OCR 服务]
        H[Prompt 模板服务]
        I[抽取服务]
        J[评估服务]
        K[数据持久层 JPA]
    end

    subgraph AI层 Spring AI 1.1
        L[阿里云百炼 DashScope]
        M[qwen-plus 大模型]
        N[结构化输出约束]
    end

    subgraph 数据层
        O[(MySQL 8.0<br/>medical_extractor)]
        P[文件存储 uploads/]
        Q[标准答案库 ground_truth/]
    end

    A -->|上传文档/触发抽取| C
    A -->|查看抽取结果| D
    A -->|查看评估报告| E
    B --> C
    B --> D
    B --> E

    C -->|文件保存| P
    C -->|解析文本| F
    D -->|触发抽取| F
    F --> G
    F --> H
    H --> I
    I --> L
    E --> J
    J -->|读取标准答案| Q
    J -->|读取抽取结果| K

    L --> M
    M --> N

    I -->|保存抽取结果| K
    K --> O

    classDef layerUser fill:#e3f2fd,stroke:#607d8b,stroke-width:1.5px,color:#263238
    classDef layerApp fill:#f3e5f5,stroke:#7b1fa2,stroke-width:1.5px,color:#263238
    classDef layerAI fill:#e8f5e9,stroke:#388e3c,stroke-width:1.5px,color:#263238
    classDef layerData fill:#fff3e0,stroke:#f57c00,stroke-width:1.5px,color:#263238

    class A,B layerUser
    class C,D,E,F,G,H,I,J,K layerApp
    class L,M,N layerAI
    class O,P,Q layerData

    linkStyle default stroke-width:2px,stroke:#546e7a,color:#37474f
```

---

## 核心处理流程

```mermaid
%%{init: {'theme':'base', 'themeVariables': { 'fontSize': '16px', 'fontFamily': 'Microsoft YaHei, SimHei, sans-serif', 'primaryColor': '#f0f7ff', 'primaryTextColor': '#263238', 'primaryBorderColor': '#607d8b', 'lineColor': '#546e7a' }, 'flowchart': { 'curve': 'basis', 'nodeSpacing': 40, 'rankSpacing': 55, 'useMaxWidth': true, 'htmlLabels': true }}}%%
flowchart TB
    A[上传文档] --> B{文件格式}
    B -->|PDF| C[PDFBox<br/>文本提取]
    B -->|Word| D[POI<br/>HTML解析]
    B -->|PNG/JPG| E[Tesseract<br/>OCR]
    B -->|TXT| F[多编码检测]
    
    C --> G{扫描件?}
    G -->|是| E
    G -->|否| H[文档类型<br/>自动识别]
    
    D --> H
    E --> H
    F --> H
    
    H --> I{文档类型}
    I -->|出院小结| J1[出院小结<br/>Prompt]
    I -->|检验报告| J2[检验报告<br/>Prompt]
    I -->|门诊病历| J3[门诊病历<br/>Prompt]
    I -->|手术记录| J4[手术记录<br/>Prompt]
    
    J1 --> K[调用大模型<br/>抽取]
    J2 --> K
    J3 --> K
    J4 --> K
    
    K --> L[JSON<br/>结构化输出]
    L --> M[存储到<br/>MySQL]
    M --> N[前端<br/>展示结果]
    
    O[标准答案库<br/>标注数据] --> P[批量评估]
    M --> P
    P --> Q[F1/召回率<br/>精确率]

    classDef process fill:#f0f7ff,stroke:#607d8b,stroke-width:1.5px,color:#263238
    classDef decision fill:#fff8e6,stroke:#bcaaa4,stroke-width:1.5px,color:#263238
    classDef terminal fill:#f1f8f4,stroke:#81c784,stroke-width:1.5px,color:#263238
    classDef ai fill:#f5f0ff,stroke:#ba68c8,stroke-width:1.5px,color:#263238

    class A,C,D,E,F,H,J1,J2,J3,J4,L,N,O process
    class B,G,I decision
    class M,P,Q terminal
    class K ai

    linkStyle default stroke-width:2px,stroke:#546e7a,color:#37474f
```

---

## 技术栈

| 类别 | 技术 | 版本 |
|---|---|---|
| 后端框架 | Spring Boot | 3.5.10 |
| AI 框架 | Spring AI | 1.1.2 |
| 大模型 | 阿里云百炼 DashScope · qwen-plus | — |
| 数据库 | MySQL | 8.0+ |
| ORM | Spring Data JPA + Hibernate | — |
| PDF 解析 | Apache PDFBox | 3.0.2 |
| Word 解析 | Apache POI + HTML解析 | 5.2.5 |
| OCR | Tesseract OCR | 5.4+ |
| JSON 处理 | Jackson | — |
| API 文档 | springdoc-openapi (Swagger UI) | 2.9.1 |
| 构建工具 | Maven | 3.9+（仓库自带 `mvnw`，不装 Maven 也能跑） |
| 运行环境 | JDK | 17+ |

---

## 支持的文档类型

| 文档类型 | 主要抽取字段 |
|---|---|
| **出院小结** | 患者信息、主诉、入院诊断、出院诊断、关键检查、手术/操作、出院用药、随访安排 |
| **检验报告** | 患者信息、样本信息、检验项目列表（数值 / 单位 / 参考范围 / 异常标志）、异常汇总 |
| **门诊病历** | 患者信息、主诉、现病史、既往史、个人史、家族史、体格检查、辅助检查、初步诊断、治疗方案 |
| **手术记录** | 患者信息、术前诊断、术后诊断、手术名称、麻醉方式、手术过程、术中发现、术后注意事项 |

---

## 评估结果

> 基于多格式测试文档（PDF / Word / PNG-OCR，覆盖4种文档类型）

### 整体结果

| 指标 | 数值 |
|---|---|
| **综合 F1 值** | **71.7%** |
| 字段召回率 | 76.0% |
| 字段精确率 | 68.7% |
| 数值准确率 | **98.0%** |
| 诊断匹配率 | **92.9%** |
| 用药匹配率 | **100%** |

### 按格式分组

| 格式 | 样本数 | F1 值 | 说明 |
|---|---|---|---|
| **PDF** | 4 | **78.0%** | 标准PDF解析 |
| **Word（HTML）** | 1 | **70.6%** | 支持HTML格式doc解析 |
| **PNG（OCR）** | 2 | **59.7%** | Tesseract中英文混合识别 |

### 按文档类型分组

| 文档类型 | 样本数 | F1 值 |
|---|---|---|
| 手术记录 | 2 | **82.4%** |
| 门诊病历 | 1 | **81.8%** |
| 出院小结 | 2 | **70.6%** |
| 检验报告 | 2 | **57.1%** |

> 注：纯文本（TXT）基准测试 F1 值为 79.4%，数值/诊断/用药准确率均为100%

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
├── sim_data/                       # 模拟测试文档（纯文本，14份）
│   ├── 出院小结-心内科-张三.txt
│   ├── 出院小结-呼吸科-李四.txt
│   ├── 出院小结-普外科-王五.txt
│   ├── 出院小结-呼吸科-刘梅.txt
│   ├── 出院小结-消化科-王建国.txt
│   ├── 出院小结-神经内科-赵强.txt
│   ├── 检验报告-血常规-张三.txt
│   ├── 检验报告-生化全项-李四.txt
│   ├── 检验报告-内分泌-李红.txt
│   ├── 检验报告-肾内科-孙丽.txt
│   ├── 门诊病历-赵六.txt
│   ├── 门诊病历-妇科-陈晓燕.txt
│   ├── 手术记录-腹腔镜胆囊切除术-王五.txt
│   └── 手术记录-骨科-张伟.txt
├── ground_truth/                   # 标准答案 JSON（用于评估，14份）
│   ├── 出院小结-心内科-张三.json
│   ├── 出院小结-呼吸科-李四.json
│   ├── 出院小结-普外科-王五.json
│   ├── 出院小结-呼吸科-刘梅.json
│   ├── 出院小结-消化科-王建国.json
│   ├── 出院小结-神经内科-赵强.json
│   ├── 检验报告-血常规-张三.json
│   ├── 检验报告-生化全项-李四.json
│   ├── 检验报告-内分泌-李红.json
│   ├── 检验报告-肾内科-孙丽.json
│   ├── 门诊病历-赵六.json
│   ├── 门诊病历-妇科-陈晓燕.json
│   ├── 手术记录-腹腔镜胆囊切除术-王五.json
│   └── 手术记录-骨科-张伟.json
├── test_docs/                      # 多格式测试文档（7份：4 PDF / 1 .doc / 2 PNG，覆盖4种文档类型）
│   ├── 出院小结-心内科-张三.pdf
│   ├── 出院小结-心内科-张三.doc    # 扩展名 .doc，内容其实是 HTML（解析器按内容嗅探）
│   ├── 检验报告-血常规-张三.pdf
│   ├── 检验报告-血常规-张三.png
│   ├── 手术记录-腹腔镜胆囊切除术-王五.pdf
│   ├── 手术记录-腹腔镜胆囊切除术-王五.png
│   └── 门诊病历-赵六.pdf
├── sql/
│   └── 01-create-tables.sql        # 建表脚本
├── src/main/java/com/hospital/extractor/
│   ├── MedicalDocExtractorApplication.java   # 启动类
│   ├── controller/                # REST 控制器
│   │   ├── DocumentController.java
│   │   ├── ExtractionController.java
│   │   └── EvaluationController.java
│   ├── service/                   # 业务逻辑层
│   │   ├── DocumentParserService.java       # 文档解析（PDF/Word/HTML/OCR）
│   │   ├── DocumentService.java             # 文档管理
│   │   ├── ExtractionService.java           # ★ 核心：大模型信息抽取
│   │   ├── EvaluationService.java           # ★ 核心：准确率评估
│   │   ├── GroundTruthLoader.java           # 标准答案加载
│   │   ├── OcrService.java                  # OCR 识别（Tesseract）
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
│   ├── static/
│   │   └── index.html             # 医疗风格前端页面
│   ├── application.yml            # 主配置，密钥只留环境变量占位符
│   └── application-local.example.yml  # 本地密钥模板；复制为 application-local.yml 使用（该文件不入库）
└── pom.xml
```

---

## 快速开始

### 1. 环境要求

| 软件 | 最低版本 | 备注 |
|---|---|---|
| JDK | 17+ | 推荐 21 |
| Maven | 3.9+ | **可以不装**：仓库自带 Maven Wrapper，`./mvnw`（Windows 用 `mvnw.cmd`）首次运行自动下载 3.9.16 |
| MySQL | 8.0+ | 数据库名：medical_extractor |
| Tesseract OCR | 5.3+ | 需 `chi_sim`（简体中文）语言包；不在 PATH 时用 `TESSERACT_PATH` 指定可执行文件 |
| 阿里云百炼 DashScope API Key | — | [控制台申请](https://bailian.console.aliyun.com/) |

### 2. 数据库准备

```sql
CREATE DATABASE IF NOT EXISTS medical_extractor
  DEFAULT CHARACTER SET utf8mb4
  DEFAULT COLLATE utf8mb4_unicode_ci;
```

推荐直接跑建表脚本，表结构、索引、外键都由它定义：

```bash
mysql -u root -p < sql/01-create-tables.sql
```

> 不跑脚本也能启动：JPA `ddl-auto: update` 会自动建表，但实体里没有关联映射，
> 建出来的表**没有外键**，因此没有数据库层级联删除。两种路径的差别见脚本开头注释。

### 3. 配置密钥（两条路，选一条）

`application.yml` 里**不放明文密钥**，只留环境变量占位符：

```yaml
spring:
  profiles:
    active: ${SPRING_PROFILES_ACTIVE:local}   # 默认加载 application-local.yml
  datasource:
    username: ${DB_USERNAME:root}
    password: ${DB_PASSWORD:}                 # 空值 = 连库就失败，不会带着假密码往下跑
  ai:
    dashscope:
      api-key: ${DASHSCOPE_API_KEY:}          # 空值 = 启动即报错，不会等到抽取时才收到 401
```

**A. 环境变量**（推荐给拿到仓库就想跑的人）

```bash
export DB_PASSWORD=你的MySQL密码
export DASHSCOPE_API_KEY=sk-你的密钥
./mvnw spring-boot:run
```

Windows PowerShell 写法：`$env:DB_PASSWORD="你的MySQL密码"`。

**B. 本地配置文件**（本机开发最省事）

```bash
cp src/main/resources/application-local.example.yml src/main/resources/application-local.yml
# 然后编辑 application-local.yml，填入真实值
```

`application-local.yml` 已被 `.gitignore` 忽略（规则 `**/application-local.yml`），不会进仓库；仓库里只提交它的模板 `application-local.example.yml`。`application.yml` 默认已激活 `local` profile，复制完就能跑，不需要额外启动参数；CI/容器里用 `SPRING_PROFILES_ACTIVE` 覆盖即可。

生效优先级：**环境变量 > `application-local.yml` > `application.yml`**。

> OCR 与存储路径全部走环境变量占位：`APP_UPLOAD_PATH`（默认 `uploads`，相对应用工作目录，目录不存在会自动创建）、`TESSERACT_PATH`（留空则按 PATH 找 `tesseract`）、`TESSDATA_DIR`（留空则用 Tesseract 自带 tessdata 目录）。本机安装路径写在 `application-local.yml`，不要写进主配置。

### 4. 启动应用

```bash
./mvnw spring-boot:run
```

> 装过 Maven 3.9+ 的人用 `mvn` 完全等价。用 `./mvnw` 只是为了不依赖本机 Maven 版本；
> Windows PowerShell 里写 `./mvnw.cmd spring-boot:run` 或直接 `mvnw.cmd spring-boot:run`。

启动成功后：

| 访问入口 | URL |
|---|---|
| **前端页面（推荐）** | http://localhost:8081 |
| Swagger UI（接口调试） | http://localhost:8081/swagger-ui.html |
| OpenAPI JSON | http://localhost:8081/api-docs |

### 5. 跑测试

```bash
./mvnw test
```

测试**不需要数据库、不需要 API Key、不产生任何调用费用**：`src/test` 下 11 个文件（其中 `EvalFixtures` 是共享的样本构造器，本身不含用例）
没有一个用 `@SpringBootTest`，全靠 Mockito 和手工构造对象，所以把 `DB_PASSWORD`、`DASHSCOPE_API_KEY` 留空也能跑完
（实测：`./mvnw -B -ntp test` → `Tests run: 97, Failures: 0, Errors: 0, Skipped: 0`，BUILD SUCCESS，6 秒）。

用例钉的是**评估口径**，不是「能跑通」：

| 测试类 | 钉住什么 |
|---|---|
| `EvaluationMetricsTest`（4 个 `@Nested`，13 条） | 「没得评」不等于 0 分、精确率的分母怎么算、写错必须看得见、批量汇总跳过 NULL 并记录每项由几份文档贡献 |
| `TextMatchRulesTest`（30 条参数化） | 文本匹配规则：换说法算对、时间错算错、半截诊断不算认出、剂量全省不扣分 |
| `ExtractionFailureClassificationTest`（17 条） | 厂商报错 → `failureCode` 与 HTTP 状态的映射；错误正文、原始堆栈、服务器路径一律进不了库 |
| `GlobalErrorHandlingTest`（12 条） | 异常兜底的对外形状：状态码真的同步（400/404/413），原始异常文本不外泄，批量里一份抛异常整批照常返回 |
| `DocumentUploadSafetyTest`（8 条） | 文件名穿越、Windows 非法字符、超长截断；不支持的扩展名在写盘之前就拒绝 |
| `DocumentParserDpiTest`（2 条） | 扫描件 PDF 的渲染分辨率跟着 `app.ocr.dpi` 走，不是写死的 300（和传给 tesseract 的 `--dpi` 必须同一个值） |
| `DocumentDeleteCleanupTest`（5 条） | 先清子记录再删主记录，库里的引用清掉之后才动磁盘原件 |
| `EvaluationSummaryBatchTest`（5 条） | 汇总默认只算最新批次，`batch=all` 才混算历代并标出来；空库不报任何平均 |
| `EvaluationBatchIdTest`（2 条）/ `EvaluationInputImmutabilityTest`（3 条） | 整轮批量共用一个批次 ID；评估不会往入参里塞字段 |

改 `EvaluationService` 的算法只要动了这些口径，`./mvnw test` 就会红——这是本项目对「数字能不能信」的防线。

### 6. CI

`.github/workflows/ci.yml`：push / PR 时在 `ubuntu-latest` 上跑 JDK 17 + `./mvnw -B -ntp test`，
装的是 Temurin JDK（pom 里 `java.version=17`），不配数据库、不配密钥——上面那 11 个测试文件
全是桩，所以 CI 不会碰到 MySQL，也不会产生任何模型调用费用。
真跑一次抽取（要 `DASHSCOPE_API_KEY` + MySQL）属于人工验收，故意没放进 CI。
同一个文件里还有第二个任务 `docker-image`：不跑测试，只在 runner 自带的 docker 上 `docker build` 根目录的
`Dockerfile` 并打印镜像大小。这条是给 Dockerfile 本身兜底的——开发机上没装 docker，镜像能不能构建出来
只有这里第一次真跑。

### 7. 用 Docker 跑（可选）

仓库根有 `Dockerfile`，两段式：`maven:3.9.16-eclipse-temurin-17` 里打包，运行阶段换成 `eclipse-temurin:17-jre`
并装上 `tesseract-ocr` 和中文语言包。OCR 是通过命令行调 tesseract 的（`OcrService` 里 `ProcessBuilder`），
镜像里不装它的话图片/扫描件只会解析出空文本。

```bash
docker build -t extractor .

docker run -p 8081:8081 \
  -e SPRING_DATASOURCE_URL="jdbc:mysql://host.docker.internal:3306/medical_extractor?useUnicode=true&characterEncoding=utf8&useSSL=false&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true" \
  -e DB_PASSWORD=你的MySQL密码 \
  -e DASHSCOPE_API_KEY=sk-你的密钥 \
  -v extractor-uploads:/app/uploads \
  extractor
```

然后浏览器开 `http://localhost:8081`。前端页面是打进 jar 的（`BOOT-INF/classes/static/index.html`，本机 `package` 产物里已确认存在），
所以容器里跑起来看到的东西和裸跑 `./mvnw spring-boot:run` 是同一套。

三个坑：

- **容器里的 `localhost` 指容器自己**，所以 `application.yml` 里那个连本机 MySQL 的默认 URL 不能直接用，
  得用 `SPRING_DATASOURCE_URL` 整个覆盖掉（MySQL 在宿主机就写 `host.docker.internal`；Linux 上这个域名默认不存在，
  要加 `--add-host=host.docker.internal:host-gateway`，否则就换成宿主机内网 IP）。
  环境变量优先于配置文件这条是实测过的：把变量指成一个不存在的库名，MySQL 服务端报错时把那个库名原样回显了出来。
- **镜像里没有 `application-local.yml`**（它被 `.gitignore` 忽略，本来也不该进镜像），所以数据库密码和模型密钥
  只能靠环境变量传。`DASHSCOPE_API_KEY` 留空会在启动阶段直接失败，不会拖到抽取时才收到一个含义不明的 401。
- **上传的原件默认落在容器内的 `/app/uploads`**，不挂卷的话容器一删文件就没了（数据库记录跟着库走，不受影响）。
  评测用的标准答案目录是 `/app/ground_truth`（`APP_GROUND_TRUTH_PATH`），仓库里的 `ground_truth/` 没有 COPY 进镜像，
  要跑评测得自己挂进去或用 `-e APP_GROUND_TRUTH_PATH=` 指到别处。

镜像构建**本机跑不了**：这台机器没有 docker 命令行，也连不上 Docker Hub，所以这一段由 CI 的 `docker-image` 任务兜底。
两个基础镜像 tag 确实存在、运行阶段确实是 apt 系底座、`tesseract-ocr` 加中文语言包装得上——这三点已经由 CI 真跑通过。
**没验的是容器里的功能**：镜像起起来之后连库、OCR 认中文、跑一次真实抽取都还没实测，属于人工验收范畴。

---

## 前端页面功能

访问 http://localhost:8081 可以看到医疗风格的 Web 界面，包含三个标签页：

1. **文档管理**：批量上传医疗文档，查看解析状态
2. **抽取结果**：查看每份文档的结构化抽取结果（JSON）
3. **评估报告**：按文档类型分组展示准确率评估结果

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
| GET | `/{documentId}/result` | 获取抽取结果（含整体置信度，即非空字段占比） |
| GET | `/{documentId}/status` | 获取抽取状态 |
| GET | `/{documentId}/history` | 获取该文档的抽取历史 |
| POST | `/batch` | 批量抽取，请求体 `{"documentIds": [1, 2, 3]}`（请求线程内**同步串行**，一次最多 `app.extraction.batch-max-size` 份，默认 20，超出回 400） |

### 准确率评估 `/api/evaluation`

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/{documentId}/evaluate` | 单份文档评估 |
| POST | `/batch` | 批量评估 |
| GET | `/history` | 评估历史列表 |
| GET | `/document/{documentId}` | 按文档查询评估结果 |
| GET | `/summary` | 按文档类型/格式分组汇总评估结果 |

> 所有接口统一返回格式：`{ "code": 200, "message": "...", "data": {...} }`

---

## 核心工作流程

```
文档上传 → 文档解析(PDF/Word/HTML/OCR) → 文本质量评估 → 
Prompt模板匹配(按文档类型) → 大模型结构化抽取 → 
JSON校验 + 整体置信度计算（非空字段占比） → 结果持久化 → 
(可选) Ground Truth 对比评估 → 生成准确率报告
```

---

## 评估指标说明

| 指标 | 说明 |
|---|---|
| **字段召回率** | 标准答案中存在的字段，大模型成功抽取到的比例（漏了多少）。分母是顶层字段数，嵌套结构整块算 1 个 |
| **字段精确率** | 大模型输出的字段中，正确的比例（多输出了多少错误字段）。同样按顶层字段数 |
| **F1 值** | 召回率与精确率的调和平均，综合衡量抽取质量 |
| **数值准确率** | 检验报告中数值型字段（如白细胞、血红蛋白）的抽取准确率。这条是**逐个检验项**比的，分母 = 标准答案里的项目数，抽取结果里缺的项按不对计 |
| **异常识别准确率** | 检验报告中异常项目（↑/↓）识别的准确率 |
| **诊断匹配率** | 诊断名称（如冠心病、高血压）的匹配率 |
| **用药匹配率** | 药品名称的匹配率 |

---

## 常见问题

**Q: 启动时报 `Communications link failure`？**
A: 先确认数据库密码到底传进来没有。`application.yml` 里是 `password: ${DB_PASSWORD:}`，既没设环境变量、也没有 `application-local.yml` 时它是**空串**，报错就是这个。按第 3 节任选一条配好。其余排查：MySQL 是否启动、端口是否为 3306、用户名是否正确。

**Q: 启动时报 `DashScope API key must be set`？**
A: 这是故意让它在这里失败的——`spring.ai.dashscope.api-key` 空值时 Spring AI 的自动配置会在启动阶段直接抛错，不会拖到第一次抽取才收到含义不明的 401。按第 3 节配好密钥即可。

**Q: 密钥配了像没生效？**
A: 看启动日志开头那一行 `The following 1 profile is active: "local"`。没有它说明 profile 没激活（常见原因是 `SPRING_PROFILES_ACTIVE` 把它覆盖成了别的值）。注意优先级是 环境变量 > `application-local.yml` > `application.yml`，同名的环境变量会赢。另外别再往 `application.yml` 里写真实密钥——那个文件要提交进仓库。

**Q: OCR 报 `Tesseract不可用（命令：tesseract）`？**
A: 说明 `tesseract` 不在 PATH 里。装 Tesseract OCR 5.3+，然后要么把安装目录加进 PATH，要么在 `application-local.yml` 里写 `app.ocr.tesseract-path`（或设环境变量 `TESSERACT_PATH`）指到 `tesseract.exe`。

**Q: OCR 识别中文乱码或为空？**
A: 先看日志里有没有 `OCR语言包缺失 [chi_sim]` 这条 ERROR——系统会用 `tesseract --list-langs --tessdata-dir <目录>` 主动探测。有这条就说明 `chi_sim.traineddata` 不在当前 tessdata 目录里：确认语言包位置，然后把 `app.ocr.tessdata-dir`（或 `TESSDATA_DIR`）指到那个目录。
注意这个坑：缺语言包时 Tesseract 的**退出码依然是 0**，只是把中文识别成拉丁字母，所以光看退出码会把它当成成功。

**Q: Word 文档解析为空？**
A: 本系统支持 `.docx`（真正的 Word 格式）和 HTML 格式的 `.doc` 文件。如果是旧版二进制 `.doc` 格式，请先转换为 `.docx` 或 HTML 格式。

**Q: 如何切换其他大模型？**
A: 修改 `spring.ai.dashscope.chat.options.model`，如需切换其他厂商（如豆包、文心一言等），引入对应 Spring AI starter 并替换配置即可。

**Q: 评估结果如何计算的？**
A: 系统加载 `ground_truth/` 目录下的标准答案 JSON，与大模型抽取结果**按标准答案的顶层字段逐个**对比，计算召回率、精确率、F1 等指标。一个顶层字段底下的嵌套结构是整块判定的——全对才算这一个字段对（`EvaluationService.calculateMetrics`）。检验报告里几十个检验项全挤在一个 `results` 键下，所以在召回率里只算 1 个字段；逐项的数值对不对另有「数值准确率」单独统计。支持字段名模糊匹配、字符串相似度匹配、子串匹配等多种匹配策略。

---

## 免责声明

本项目仅供医疗文档智能结构化抽取技术的研发、测试和演示使用。所有测试数据均为模拟数据，不包含任何真实患者信息，不得用于任何临床诊断或医疗决策。