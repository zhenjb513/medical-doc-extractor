# 医疗文档智能结构化抽取系统 - API接口文档

> 基础路径：`http://localhost:8081`
> Swagger UI：`http://localhost:8081/swagger-ui.html`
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
| 409 | 409 | 文档正在处理中，不能重复触发 |
| 413 | 413 | 上传文件超过大小限制 |
| 500 | 500 | 服务器内部错误（`message` 只给一句通用提示，堆栈在服务端日志） |

- 400 里凡是「服务层自己写的校验文案」会原样回显（如 `不支持的文件类型: x.exe`）；
  未预期异常的原文不外泄，避免把服务器路径、SQL、病历内容带到响应里。
- 之前所有失败都是 HTTP 200 + 响应体 `code`，网关和 `curl -f` 看不出失败；现在两者一致。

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
   POST /api/extraction/batch

4. 运行批量评估
   POST /api/evaluation/batch

5. 查看分组汇总报告
   GET /api/evaluation/summary
```

---

## 十、注意事项

1. **文件大小限制**：单文件最大 50MB（可在 `application.yml` 中修改）
2. **文本预览**：解析接口只返回前 500 字符预览，完整文本请用 `/text` 接口
3. **自动文档分类**：解析后系统会基于关键词自动识别文档类型，可在抽取前手动调整
4. **OCR依赖**：使用图片或扫描PDF时需要安装 Tesseract OCR 并配置中文语言包
5. **大模型调用**：抽取功能依赖阿里云百炼 DashScope API Key，请确保网络通畅