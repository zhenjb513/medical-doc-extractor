# 医疗文档智能结构化抽取系统 - API接口文档

> 基础路径：`http://localhost:8081`
> Swagger UI：`http://localhost:8081/swagger-ui.html` ｜ OpenAPI JSON：`http://localhost:8081/api-docs`
> 注意：springdoc 的默认路径 `/v3/api-docs` 在本项目**返回 404** —— `application.yml` 把 `springdoc.api-docs.path` 改成了 `/api-docs`，UI 的入口 `/swagger-ui.html` 会 302 跳到 `/swagger-ui/index.html`。
> 所有接口统一返回格式：`ApiResponse<T>`

---

## 一、统一响应格式

```json
{
  "code": 200,
  "message": "success",
  "data": {},
  "timestamp": 1713123456789
}
```

| 字段 | 类型 | 说明 |
|---|---|---|
| code | int | 响应码：200成功，其他失败 |
| message | String | 响应消息 |
| data | T | 响应数据（泛型） |
| timestamp | long | 响应时间戳 |

> HTTP 状态码与 `code` 同值（失败时不再一律返回 200）。
> 例外：请求本身没到控制器（请求体不是合法 JSON、路径参数不是数字、部件名不对……）时，
> 由 Spring MVC 返回 RFC 7807 的 `{"type","title","status","detail","instance"}`，状态码也是 4xx。

---

## 二、文档管理接口

### 2.1 上传文档

- **URL**：`POST /api/document/upload`
- **Content-Type**：`multipart/form-data`
- **参数**：

| 参数 | 类型 | 必填 | 说明 |
|---|---|---|---|
| file | File | 是 | 上传的文档文件（支持PDF/Word/图片/文本，最大50MB） |

- **成功响应**：

```json
{
  "code": 200,
  "message": "上传成功",
  "data": {
    "id": 1,
    "fileName": "出院小结-心内科-张三.txt",
    "fileType": "TEXT",
    "fileSize": 3546,
    "filePath": "D:/AI/medical-doc-extractor/uploads/abcd1234_出院小结-心内科-张三.txt",
    "pageCount": 0,
    "docCategory": null,
    "extractStatus": "PENDING",
    "extractResult": null,
    "confidenceScore": null,
    "errorMessage": null,
    "createdAt": "2026-09-14T10:00:00",
    "updatedAt": "2026-09-14T10:00:00"
  },
  "timestamp": 1713123456789
}
```

- **cURL示例**：

```bash
curl -X POST "http://localhost:8081/api/document/upload" \
  -F "file=@出院小结-心内科-张三.txt"
```

---

### 2.2 文档列表

- **URL**：`GET /api/document/list`
- **参数**：

| 参数 | 类型 | 必填 | 默认值 | 说明 |
|---|---|---|---|---|
| page | int | 否 | 0 | 页码（从0开始） |
| size | int | 否 | 10 | 每页数量 |
| extractStatus | String | 否 | - | 抽取状态筛选（PENDING/PROCESSING/COMPLETED/FAILED） |
| docCategory | String | 否 | - | 文档类型筛选（DISCHARGE_SUMMARY/LAB_REPORT/OUTPATIENT_RECORD） |

- **成功响应**：

```json
{
  "code": 200,
  "message": "success",
  "data": {
    "content": [
      {
        "id": 1,
        "fileName": "出院小结-心内科-张三.txt",
        "fileType": "TEXT",
        "fileSize": 3546,
        "filePath": "...",
        "pageCount": 0,
        "docCategory": "DISCHARGE_SUMMARY",
        "extractStatus": "COMPLETED",
        "extractResult": { "...": "..." },
        "confidenceScore": 0.9234,
        "errorMessage": null,
        "createdAt": "2026-09-14T10:00:00",
        "updatedAt": "2026-09-14T10:05:00"
      }
    ],
    "totalElements": 6,
    "totalPages": 1,
    "currentPage": 0,
    "pageSize": 10
  },
  "timestamp": 1713123456789
}
```

- **请求示例**：

```bash
# 查询所有已完成的出院小结
curl "http://localhost:8081/api/document/list?page=0&size=10&extractStatus=COMPLETED&docCategory=DISCHARGE_SUMMARY"
```

---

### 2.3 文档详情

- **URL**：`GET /api/document/{id}`
- **参数**：

| 参数 | 类型 | 必填 | 说明 |
|---|---|---|---|
| id | Long | 是 | 文档ID（路径参数） |

- **成功响应**：

```json
{
  "code": 200,
  "message": "success",
  "data": {
    "id": 1,
    "fileName": "出院小结-心内科-张三.txt",
    "fileType": "TEXT",
    "fileSize": 3546,
    "filePath": "...",
    "pageCount": 1,
    "docCategory": "DISCHARGE_SUMMARY",
    "extractStatus": "COMPLETED",
    "extractResult": { "...": "..." },
    "confidenceScore": 0.9234,
    "errorMessage": null,
    "createdAt": "2026-09-14T10:00:00",
    "updatedAt": "2026-09-14T10:05:00"
  },
  "timestamp": 1713123456789
}
```

- **失败响应（文档不存在）**：

```json
{
  "code": 404,
  "message": "文档不存在",
  "data": null,
  "timestamp": 1713123456789
}
```

---

### 2.4 删除文档

- **URL**：`DELETE /api/document/{id}`
- **参数**：

| 参数 | 类型 | 必填 | 说明 |
|---|---|---|---|
| id | Long | 是 | 文档ID（路径参数） |

- **成功响应**：

```json
{
  "code": 200,
  "message": "删除成功",
  "data": "文档ID: 1",
  "timestamp": 1713123456789
}
```

- **说明**：删除文档会删掉上传的文件和 `document` 表里的这一行。关联的抽取历史、评估结果是否一并清除，取决于建表方式：
  - 用 `sql/01-create-tables.sql` 建的表带外键 `ON DELETE CASCADE`，数据库会自动级联清掉；
  - 靠 JPA `ddl-auto: update` 自动建表则没有外键，`extraction_history`、`evaluation_result` 里对应 `document_id` 的行会留下来 —— 应用代码只删了 `document` 行，没有显式删这两张表。这只在表由 Hibernate 首次创建时成立；如果先用脚本建好，`update` 只做增量，不会把外键删掉。

---

### 2.5 解析文档（提取文本）

- **URL**：`POST /api/document/{id}/parse`
- **参数**：

| 参数 | 类型 | 必填 | 说明 |
|---|---|---|---|
| id | Long | 是 | 文档ID（路径参数） |

- **成功响应**：

```json
{
  "code": 200,
  "message": "解析成功",
  "data": {
    "success": true,
    "errorMessage": null,
    "fileType": "TEXT",
    "pageCount": 1,
    "ocrUsed": false,
    "textCoverage": 1.0,
    "textQuality": "GOOD",
    "cjkRatio": 0.72,
    "durationMs": 45,
    "textLength": 3546,
    "textPreview": "姓名：张三\n性别：男\n年龄：62岁\n..."
  },
  "timestamp": 1713123456789
}
```

- **响应字段说明**：

| 字段 | 类型 | 说明 |
|---|---|---|
| success | boolean | 解析是否成功 |
| errorMessage | String | 错误信息（失败时） |
| fileType | String | 文件类型（PDF/WORD/IMAGE/TEXT） |
| pageCount | int | 页数 |
| ocrUsed | boolean | 是否使用了OCR识别 |
| textCoverage | double | 文字覆盖率（PDF场景，低于阈值触发OCR） |
| textQuality | String | 文本质量（GOOD/FAIR/POOR/GARBLED/EMPTY） |
| cjkRatio | double | 中文字符占比 |
| durationMs | long | 解析耗时（毫秒） |
| textLength | int | 文本总长度 |
| textPreview | String | 文本预览（前500字符） |

---

### 2.6 获取文档完整文本

- **URL**：`GET /api/document/{id}/text`
- **参数**：

| 参数 | 类型 | 必填 | 说明 |
|---|---|---|---|
| id | Long | 是 | 文档ID（路径参数） |

- **成功响应**：

```json
{
  "code": 200,
  "message": "success",
  "data": "这里是文档完整的文本内容...",
  "timestamp": 1713123456789
}
```

---

## 三、文档类型枚举值

### DocumentCategory（文档分类）

| 枚举值 | 说明 |
|---|---|
| DISCHARGE_SUMMARY | 出院小结 |
| LAB_REPORT | 检验报告 |
| OUTPATIENT_RECORD | 门诊病历 |
| UNKNOWN | 未知类型 |

### ExtractionStatus（抽取状态）

| 枚举值 | 说明 |
|---|---|
| PENDING | 待处理 |
| PROCESSING | 处理中 |
| COMPLETED | 已完成 |
| FAILED | 失败 |

### 支持的文件类型

| 类型 | 扩展名 |
|---|---|
| PDF | .pdf |
| WORD | .doc, .docx |
| IMAGE | .jpg, .jpeg, .png, .bmp, .tiff, .tif |
| TEXT | .txt, .md |

---

## 四、出院小结抽取结果示例

```json
{
  "patient_info": {
    "name": "张三",
    "gender": "男",
    "age": 62,
    "hospitalization_no": "ZY20260901001",
    "department": "心血管内科",
    "bed_no": "12床",
    "admission_date": "2026-09-01",
    "discharge_date": "2026-09-08",
    "hospital_days": 7
  },
  "chief_complaint": "反复胸闷胸痛3年，加重1周",
  "admission_diagnosis": [
    "冠心病",
    "不稳定型心绞痛",
    "高血压病3级",
    "2型糖尿病"
  ],
  "discharge_diagnosis": [
    "冠心病",
    "不稳定型心绞痛",
    "高血压病3级",
    "2型糖尿病",
    "冠状动脉粥样硬化性心脏病"
  ],
  "key_examinations": {
    "心电图": "窦性心律，ST-T改变",
    "心肌酶": "CK-MB 正常",
    "血脂": "TC 6.2mmol/L, LDL-C 4.1mmol/L",
    "冠脉造影": "前降支中段狭窄75%"
  },
  "procedures": [
    {
      "name": "冠状动脉造影+PCI术",
      "date": "2026-09-03",
      "description": "前降支中段植入支架1枚"
    }
  ],
  "discharge_medications": [
    {
      "name": "阿司匹林肠溶片",
      "dosage": "100mg",
      "frequency": "每日一次",
      "duration": "长期"
    },
    {
      "name": "氯吡格雷片",
      "dosage": "75mg",
      "frequency": "每日一次",
      "duration": "12个月"
    }
  ],
  "follow_up": "出院后1个月心内科门诊复查，定期监测血压血糖"
}
```

---

## 五、检验报告抽取结果示例

```json
{
  "patient_info": {
    "name": "张三",
    "gender": "男",
    "age": 62,
    "department": "心血管内科"
  },
  "report_type": "血常规",
  "sample_info": {
    "sample_type": "静脉血",
    "collection_time": "2026-09-02 08:30",
    "report_time": "2026-09-02 09:15"
  },
  "instrument": "Sysmex XE-9000",
  "results": [
    {
      "item_name": "白细胞计数",
      "value": "6.8",
      "unit": "10^9/L",
      "reference_range": "4.0-10.0",
      "abnormal": false,
      "abnormal_direction": ""
    },
    {
      "item_name": "红细胞计数",
      "value": "4.12",
      "unit": "10^12/L",
      "reference_range": "4.0-5.5",
      "abnormal": false,
      "abnormal_direction": ""
    },
    {
      "item_name": "血红蛋白",
      "value": "132",
      "unit": "g/L",
      "reference_range": "120-160",
      "abnormal": false,
      "abnormal_direction": ""
    },
    {
      "item_name": "血小板计数",
      "value": "225",
      "unit": "10^9/L",
      "reference_range": "100-300",
      "abnormal": false,
      "abnormal_direction": ""
    }
  ],
  "abnormal_items": [],
  "summary": "各项指标基本正常"
}
```

---

## 六、门诊病历抽取结果示例

```json
{
  "patient_info": {
    "name": "赵六",
    "gender": "女",
    "age": 35,
    "department": "消化内科门诊",
    "visit_time": "2026-09-10 14:30",
    "doctor": "李医生"
  },
  "chief_complaint": "反复上腹痛3月，加重1周",
  "present_illness": "患者3月前无明显诱因出现上腹痛...",
  "past_history": "无高血压、糖尿病史",
  "personal_history": "无烟酒嗜好",
  "menstrual_obstetric_history": "月经规律，已婚已育",
  "family_history": "父母健在，否认家族遗传病史",
  "physical_examination": "腹平软，上腹部轻压痛，无反跳痛...",
  "auxiliary_examinations": [
    {
      "item": "胃镜",
      "date": "2026-09-05",
      "result": "十二指肠球部溃疡（A1期）"
    },
    {
      "item": "C13呼气试验",
      "date": "2026-09-08",
      "result": "阳性（DOB=15.2‰）"
    }
  ],
  "preliminary_diagnosis": [
    "十二指肠球部溃疡",
    "幽门螺杆菌感染"
  ],
  "treatment": {
    "medications": [
      {
        "name": "奥美拉唑肠溶胶囊",
        "dosage": "20mg",
        "frequency": "每日两次",
        "timing": "餐前",
        "duration": "14天",
        "purpose": "抑制胃酸"
      },
      {
        "name": "阿莫西林胶囊",
        "dosage": "1g",
        "frequency": "每日两次",
        "timing": "餐后",
        "duration": "14天",
        "purpose": "抗幽门螺杆菌"
      }
    ],
    "lifestyle_advice": [
      "清淡饮食，避免辛辣刺激",
      "规律作息，避免熬夜",
      "戒烟酒"
    ],
    "follow_up": [
      "服药14天后停药",
      "停药4周后复查C13呼气试验",
      "如有不适及时就诊"
    ]
  }
}
```

---

---

## 七、准确率评估接口

### 7.1 单份文档评估

- **URL**：`POST /api/evaluation/{documentId}/evaluate`
- **说明**：对指定文档的抽取结果进行评估，与ground_truth标准答案对比

### 7.2 批量评估

- **URL**：`POST /api/evaluation/batch`
- **请求体**：`json
{"documentIds": [1, 2, 3, 4, 5, 6, 7]}
`

### 7.3 评估历史

- **URL**：`GET /api/evaluation/history`
- **说明**：查询所有评估批次历史

### 7.4 按文档查询评估结果

- **URL**：`GET /api/evaluation/document/{documentId}`
- **说明**：查询指定文档的所有评估记录

### 7.5 按批次查询评估结果

- **URL**：`GET /api/evaluation/batch/{batchId}`
- **说明**：查询指定批次的所有文档评估结果

### 7.6 分组汇总

- **URL**：`GET /api/evaluation/summary`
- **说明**：按文档类型分组汇总评估指标（召回率、精确率、F1等）

---

## 八、错误码说明

| HTTP状态码 | code | 说明 |
|---|---|---|
| 200 | 200 | 成功 |
| 400 | 400 | 请求有问题：参数为空、文件类型不支持、文档还没抽取完成…… |
| 404 | 404 | 资源不存在（文档未找到） |
| 409 | 409 | 文档正在处理中，不能重复触发；或文档状态/类型本身不可用 |
| 413 | 413 | 上传文件超过大小限制 |
| 422 | 422 | 文档或请求本身的问题：解析不出文字、模型明确拒绝这段内容 |
| 502 | 502 | 上游（模型服务）响应不可用：响应读不出结构、模型回话但解析不出 JSON |
| 503 | 503 | 模型服务不可达或返回 5xx |
| 500 | 500 | 服务器内部错误（`message` 只给一句通用提示，堆栈在服务端日志） |

- 400 里凡是「服务层自己写的校验文案」会原样回显（如 `不支持的文件类型: x.exe`）；
  未预期异常的原文不外泄，避免把服务器路径、SQL、病历内容带到响应里。
- 之前所有失败都是 HTTP 200 + 响应体 `code`，网关和 `curl -f` 看不出失败；现在两者一致。

### 8.1 抽取失败分类

抽取失败时，`POST /api/extraction/{id}/extract` 的 `message`、以及 `document.error_message` /
`extraction_history.error_message` 存的是同一句「类别码 + 上下文」，形如：

```
PROVIDER_REJECTED: 模型服务拒绝请求 | doc=7 stage=model ms=1 attempts=1 http=400 providerCode=DataInspectionFailed src=PDF ocr=false quality=GOOD pages=2 textChars=22 type=DISCHARGE_SUMMARY ex=NonTransientAiException
```

（这条是守门测试里真实落库的那一行，数值来自桩数据；`|` 前面是给人看的类别，后面全是可统计的字段。）

类别码一共 8 个（定义在 `dto/ExtractionFailureCode.java`，每个自带建议的 HTTP 状态和排查动作）：

| 类别 | 含义 | HTTP |
|---|---|---|
| `NO_TEXT` | 解析完一个能用字都没有（扫描版 PDF + OCR 没出字最常见） | 422 |
| `BAD_DOCUMENT_STATE` | 文档不存在，或库里 `doc_category` 不是合法枚举 | 409 |
| `PROVIDER_REJECTED` | 厂商明确拒绝这一次请求（401/400/429） | 422 |
| `PROVIDER_UNAVAILABLE` | 连不上、读超时、5xx | 503 |
| `PROVIDER_BAD_RESPONSE` | HTTP 200 但响应体读不出结构 | 502 |
| `MODEL_OUTPUT_UNUSABLE` | 模型回话了，但重试完仍解析不出 JSON | 502 |
| `STORAGE_FAILED` | 结果落库失败 | 500 |
| `UNEXPECTED` | 兜底，说明分类没覆盖到 | 500 |

这么分类是按真实测出来的异常形状定的（用本机假服务器驱动厂商 SDK，见 `docs/04` 的说明）：
HTTP 4xx 抛 `NonTransientAiException`、5xx 抛 `TransientAiException`（SDK 自己会按 2s/10s/50s/180s
退避重试到 10 次）、读超时是 `SocketTimeoutException`、200 但没有 `choices` 时 `content()` 直接是 null。

**厂商返回的错误正文一律不入库**。实测到的是 SDK 会把整个响应体原样搬进异常消息（4xx 那类是
`"400 - {…整个 body…}"`），而 401 那类更把 body 整个丢掉、只剩 `"401 - "`——也就是说响应体既不可控
也不可靠。这条在真实端点上复核过：故意用写错的密钥打一次（网关在鉴权阶段就拒、模型没跑，不产生费用），
`curl -i` 抓到厂商确实回了 `{"code":"InvalidApiKey","message":"Invalid API-key provided.","request_id":"…"}`，
但 SDK 交给我们 `catch` 的仍然只有 `"401 - "`，所以 401 这一档能用的信息只有状态码。阿里官方样例里
`DataInspectionFailed` 的 `message` 是固定文案加一个文档链接，**没有**回显被拦内容；「厂商可能把业务数据
写进 message」是按最坏情况做的假设（官方排障章节自己也要求「对日志、请求与响应中的业务数据脱敏」），
真实 401 那次没有回显输入，但它是空 body，既不能证实也不能推翻这个假设。要查具体原因看服务端日志的完整
堆栈；`ex` 字段给的是最里层异常类名，`providerCode` 只取厂商错误码那一个字段（限字母、数字、`.` `_` `-`，
最长 48 字符）。

#### 和官方错误码表的对应关系

[阿里云百炼错误码文档](https://help.aliyun.com/zh/model-studio/error-code)按 HTTP 状态码分组列了一两百个
错误码。因为 SDK 只按状态码段位决定抛哪个异常，本项目是**按段位分类、把具体码留在 `providerCode` 里**，
而不是拿码字符串去分类：

| 官方分组 | 代表错误码 | SDK 抛的异常 | 本项目的类别 |
|---|---|---|---|
| 400 | `InvalidParameter`、`DataInspectionFailed`、`Arrearage`、`BadRequest.TooLarge` | `NonTransientAiException` | `PROVIDER_REJECTED` |
| 401 | `InvalidApiKey`、`UNAUTHORIZED` | 同上，但**响应体被 SDK 丢掉**，`providerCode` 会是空（真实端点已复核） | `PROVIDER_REJECTED` |
| 403 | `AccessDenied`、`Model.AccessDenied`、`AccountOverdue` | `NonTransientAiException` | `PROVIDER_REJECTED` |
| 404 | `ModelNotFound`、`WorkSpaceNotFound` | `NonTransientAiException` | `PROVIDER_REJECTED` |
| 405 / 409 / 413 / 415 / 430 | `Conflict`、`RequestEntityTooLarge`、`Audio.DecoderError` | `NonTransientAiException` | `PROVIDER_REJECTED` |
| 429 | `Throttling`、`Throttling.RateQuota`、`QUOTA_EXCEEDED` | `NonTransientAiException`（SDK 不会替 4xx 退避） | `PROVIDER_REJECTED` |
| 500 / 502 / 503 / 504 | `InternalError`、`SystemError`、`ServiceUnavailable`、`ModelUnavailable`、`GatewayTimeout.InputDownload` | `TransientAiException`，SDK 重试到 10 次 | `PROVIDER_UNAVAILABLE` |
| 没有 HTTP 响应 | 官方单列一类「SDK、连接与其他错误」：`APIConnectionError`、`NetworkError`、客户端超时 | `ResourceAccessException` / `IOException` | `PROVIDER_UNAVAILABLE` |

三点要说清楚的：

- 同一个码会出现在不同状态段（官方表里 `Throttling.AllocationQuota` 在 400 和 429 下各出现一次），
  所以按段位分类才不会分错；具体是哪个码看 `providerCode`，但 401 那一档它注定是空的，只能按
  `http=401` 判断（密钥错/失效）。
- 官方建议的重试是「4xx（限流除外）不重试、429 按 `Retry-After` 或 1s/2s/4s、504 最多 2 次、
  其他 5xx 最多 3 次」，但 SDK 1.1.2 实际写死的是最多 10 次、间隔最长 180 秒。所以
  `PROVIDER_UNAVAILABLE` 这一类的 `ms=` 出现分钟级是正常的，不是卡死。
- **有一类分不开**：官方 200 分组下有 `BailianGateway.Workspace.NotAuthorised` 这种「HTTP 200 但语义是
  拒绝」的错误。SDK 不抛异常、`content()` 返回 null，本项目只能记成 `MODEL_OUTPUT_UNUSABLE`
  （靠 `outputNull=true` 能看出不是模型在胡答）。要区分它得改成读 `ChatResponse` 的元数据，暂未做；
  这段时间看服务端日志，或按官方说法去「模型监控」页用 Request ID 查。

另外 `request_id` 目前**没有**入库：异常路径上它藏在被丢弃的 body 文本里，而成功/空响应路径上
`ChatClient.content()` 已经把它剥掉了。排查时从服务端日志取。

---

## 九、常用调用流程

### 8.1 完整抽取流程

```
1. 上传文档
   POST /api/document/upload → 返回文档ID

2. 解析文档（可选，会自动触发）
   POST /api/document/{id}/parse → 返回解析结果

3. 触发抽取
   POST /api/extraction/{id}/extract → 触发大模型抽取

4. 查看结果
   GET /api/document/{id} → 查看包含抽取结果的文档详情
```

### 8.2 批量处理流程

```
1. 上传所有文档
2. 查询文档列表确认状态
   GET /api/document/list?size=100

3. 触发批量抽取
   POST /api/extraction/batch        Body: {"documentIds": [1, 2, 3]}

4. 运行批量评估
   POST /api/evaluation/batch

5. 查看分组汇总报告
   GET /api/evaluation/summary
```

> 批量抽取是**同步串行**的：服务端在同一个请求线程里一份接一份调用模型，没有任务表也不能取消，N 份的耗时约等于 N 次调用相加（厂商 5xx 时 SDK 自己会退避重试到 10 次，单份就能耗到分钟级）。因此一次最多 `app.extraction.batch-max-size` 份（默认 **20**），超出直接回 `400` 且一份都不抽，响应 `message` 里会写明上限；需要更多就自己切片分批发。前端页面的「批量触发抽取」已经按 20 切片逐个发。

---

## 十、注意事项

1. **文件大小限制**：单文件最大 50MB（可在 `application.yml` 中修改）
2. **文本预览**：解析接口只返回前 500 字符预览，完整文本请用 `/text` 接口
3. **自动文档分类**：解析后系统会基于关键词自动识别文档类型，可在抽取前手动调整
4. **OCR依赖**：使用图片或扫描PDF时需要安装 Tesseract OCR 并配置中文语言包
5. **大模型调用**：抽取功能依赖阿里云百炼 DashScope API Key，请确保网络通畅