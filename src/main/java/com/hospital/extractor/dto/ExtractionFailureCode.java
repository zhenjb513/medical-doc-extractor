package com.hospital.extractor.dto;

/**
 * 抽取失败原因分类。
 * <p>
 * 加这个之前，{@code document.error_message} 存的是 {@code e.getMessage()} 原样，也就是大模型厂商那句
 * 错误原文。先用本机假服务器驱动真实 SDK 量过（不联网），再拿故意写错的密钥打真实端点复核（网关在鉴权
 * 阶段就拒、模型没跑，不产生费用）：HTTP 4xx 一律包成
 * {@code NonTransientAiException: "<状态码> - <整个响应体>"}，SDK 不做二次加工，body 里有什么就带什么；
 * 401 那类更糟——响应体直接被丢掉，只剩 {@code "401 - "}，等于存了句没用的话。真实 401 的响应体
 * （{@code {"code":"InvalidApiKey","message":"Invalid API-key provided.","request_id":"..."}}）是
 * curl 能抓到、SDK 抓不到的，所以 {@code PROVIDER_REJECTED} 这条的可用信息只有状态码。
 * <p>
 * 阿里官方样例里 {@code DataInspectionFailed} 的 message 是固定文案 + 文档链接 + {@code request_id}，
 * 没有把病历原文写进去（「厂商会回显输入内容」是我加严的假设，未证实）；但官方自己的排障要求是
 * 「收集 HTTP 状态码、错误码、错误消息、Request ID，并对请求与响应中的业务数据脱敏」，
 * 说明响应体属于不可控内容，而本服务的文档接口又没有鉴权。所以按最坏情况处理：整段 body 一律不入库，
 * 只留三样能统计又不会串味的东西——类别码、HTTP 状态、厂商错误码（枚举串，不是自由文本）。
 * <p>
 * 排查用的完整堆栈仍在服务端日志里（{@code log.error(..., e)}），只是不再进数据库。
 */
public enum ExtractionFailureCode {

    /** 解析完一个能用字都没有：扫描版 PDF + OCR 没装/没识别出来，最常见的踩坑点 */
    NO_TEXT("没解析出文字", 422, "确认文件不是纯图片；若走 OCR，检查 tesseract 和 chi_sim 语言包是否可用"),

    /** 文档记录状态或类型本身不对，比如库里 doc_category 被手工改成枚举里没有的值 */
    BAD_DOCUMENT_STATE("文档状态或类型不可用", 409, "重新解析该文档，或修正 document.doc_category"),

    /** 厂商明确拒绝这次请求（鉴权失败、额度、内容审核、输入超长），属于配置或数据问题，不是网络抖动 */
    PROVIDER_REJECTED("模型服务拒绝请求", 422, "看 http：401 查密钥（这类没有 providerCode，SDK 把响应体丢了）、403 查欠费或权限、404 查模型名、429 改小并发"),

    /** 连不上、超时、5xx —— 这类 SDK 自己会按 2s/10s/50s/180s 退避重试到 10 次，所以耗时会是分钟级 */
    PROVIDER_UNAVAILABLE("模型服务不可达或返回错误", 503, "看 ms 判断是不是重试到超时；确认出网和 base-url 配置"),

    /** HTTP 200 但响应体读不出结构（不是 JSON，或字段形状变了），和厂商明确拒绝不是一回事 */
    PROVIDER_BAD_RESPONSE("模型服务响应无法解析", 502, "看模型版本与 base-url 是否指向了预期的服务"),

    /** 模型回话了，但拿不出一个 JSON 对象：空响应、散文、代码块、被截断都算 */
    MODEL_OUTPUT_UNUSABLE("模型输出无法解析成 JSON", 502, "看 outputNull/outputChars，true 说明响应里没有 choices"),

    /** 结果写库这一步失败，跟模型无关 */
    STORAGE_FAILED("结果落库失败", 500, "检查数据库连接与字段长度"),

    /** 兜底，说明分类没覆盖到，需要回来补一类 */
    UNEXPECTED("未分类的异常", 500, "看服务端日志堆栈，并把这种异常补进分类");

    private final String description;

    /** 前端/调用方拿到的 HTTP 状态，和响应体里的 code 同值 */
    private final int httpStatus;

    /** 一句可执行的下一步，不写"请联系管理员"这种没法用的话 */
    private final String hint;

    ExtractionFailureCode(String description, int httpStatus, String hint) {
        this.description = description;
        this.httpStatus = httpStatus;
        this.hint = hint;
    }

    public String getDescription() {
        return description;
    }

    public int getHttpStatus() {
        return httpStatus;
    }

    public String getHint() {
        return hint;
    }

    /**
     * 从厂商异常消息里抠出 HTTP 状态。实测格式是 "401 - "、"429 - {..."、"500 - <html>..."，
     * 状态码是 RFC 数字不是病历内容，可以安全外发。抠不出来返回 -1。
     */
    public static int httpStatusOf(String message) {
        if (message == null || message.length() < 4 || message.charAt(3) != ' ') {
            return -1;
        }
        String head = message.substring(0, 3);
        for (int i = 0; i < 3; i++) {
            if (head.charAt(i) < '0' || head.charAt(i) > '9') {
                return -1;
            }
        }
        return Integer.parseInt(head);
    }

    /**
     * 只认厂商错误码那个字段，其余响应体一律不带出去（理由见类注释）。
     * 官方错误码长这样：{@code InvalidApiKey}、{@code Throttling.RateQuota}、{@code data_inspection_failed}，
     * 所以字符集限字母数字点横杠下划线、最长 48；中文片段一律不当成码。
     * 类别表见 https://help.aliyun.com/zh/model-studio/error-code 。
     */
    public static String providerCodeOf(String message) {
        if (message == null) {
            return null;
        }
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("\"code\"\\s*:\\s*\"([A-Za-z0-9._-]{1,48})\"").matcher(message);
        return m.find() ? m.group(1) : null;
    }
}
