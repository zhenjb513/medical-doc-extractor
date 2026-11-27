package com.hospital.extractor.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hospital.extractor.dto.ExtractionFailureCode;
import com.hospital.extractor.entity.Document;
import com.hospital.extractor.entity.ExtractionHistory;
import com.hospital.extractor.repository.DocumentRepository;
import com.hospital.extractor.repository.ExtractionHistoryRepository;
import com.hospital.extractor.service.DocumentParserService.ParseResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.retry.NonTransientAiException;
import org.springframework.ai.retry.TransientAiException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestClientException;

import java.io.File;
import java.net.SocketTimeoutException;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;

/**
 * 抽取失败分类的守门测试。
 * <p>
 * 每种异常形状不是编的，是用本机假服务器驱动真实 spring-ai-alibaba SDK 量出来的
 * （见 .p1/fail-probe-server.py + FailProbe.java，不联网）：
 * <ul>
 *   <li>HTTP 4xx → {@code NonTransientAiException}，消息形如 "400 - {json}"，SDK 原样搬 body、也不重试；
 *       整段 body 一律不入库（厂商响应体属于不可控内容，官方排障文档自己也要求脱敏）</li>
 *   <li>HTTP 5xx → {@code TransientAiException}，消息形如 "500 - &lt;html&gt;"，SDK 按 2s/10s/50s/180s 重试到 10 次</li>
 *   <li>读超时 → {@code RestClientException} 套 {@code SocketTimeoutException: Read timed out}，实测卡满 180 秒</li>
 *   <li>HTTP 200 但响应里没有 choices → 不抛异常，content() 直接是 null</li>
 * </ul>
 * 官方按 HTTP 状态分组的错误码清单见 https://help.aliyun.com/zh/model-studio/error-code ，
 * {@code documentedProviderCodesStillClassify} 那条就是拿这张表里的真实码来对账的。
 * 全程 Mockito，不连库、不调模型、不碰真实文件。
 */
class ExtractionFailureClassificationTest {

    /**
     * 按最坏情况造的样子：官方样例（content-security 页）只给固定文案 + 文档链接 + request_id，
     * 这里额外塞一段病历原文进去，验的是「万一厂商真回显，也休想进库」。
     */
    private static final String MODEL_ERROR =
            "400 - {\"code\":\"DataInspectionFailed\","
                    + "\"message\":\"Output data may contain inappropriate content. Input: 主诉上腹痛3天\","
                    + "\"request_id\":\"8f31c0de\"}";

    private static final String ABSOLUTE_PATH =
            "D:\\AI\\medical-doc-extractor\\uploads\\3f2a_出院小结-心内科-张三.pdf";

    private static final String CASE_TEXT = "出院小结\n主诉：上腹痛3天\n诊断：急性胃肠炎";

    private ChatClient chatClient;
    private ChatClient.ChatClientRequestSpec spec;
    private ChatClient.CallResponseSpec callSpec;
    private JsonValidationService jsonValidation;
    private DocumentParserService parser;
    private ParseResult parsed;
    private Document document;
    private ExtractionHistoryRepository historyRepository;
    private ExtractionService service;

    @BeforeEach
    void setUp() {
        chatClient = Mockito.mock(ChatClient.class);
        spec = Mockito.mock(ChatClient.ChatClientRequestSpec.class);
        callSpec = Mockito.mock(ChatClient.CallResponseSpec.class);
        Mockito.when(chatClient.prompt()).thenReturn(spec);
        Mockito.when(spec.user(anyString())).thenReturn(spec);
        Mockito.when(spec.call()).thenReturn(callSpec);

        parser = Mockito.mock(DocumentParserService.class);
        parsed = new ParseResult();
        parsed.setSuccess(true);
        parsed.setFileType("PDF");
        parsed.setPageCount(2);
        parsed.setOcrUsed(false);
        parsed.setTextQuality("GOOD");
        parsed.setText(CASE_TEXT);
        Mockito.when(parser.parse(any(File.class))).thenReturn(parsed);

        PromptTemplateService prompts = Mockito.mock(PromptTemplateService.class);
        Mockito.when(prompts.getExtractionPrompt(any(), anyString())).thenReturn("完整提示词");
        Mockito.when(prompts.getRetryPrompt(any(), any(), any())).thenReturn("重试提示词");

        jsonValidation = Mockito.mock(JsonValidationService.class);

        DocumentRepository documents = Mockito.mock(DocumentRepository.class);
        document = new Document();
        document.setId(7L);
        document.setFileName("出院小结-心内科-张三.pdf");
        document.setFilePath(ABSOLUTE_PATH);
        document.setDocCategory("DISCHARGE_SUMMARY");
        Mockito.when(documents.findById(7L)).thenReturn(Optional.of(document));

        historyRepository = Mockito.mock(ExtractionHistoryRepository.class);
        service = new ExtractionService();
        ReflectionTestUtils.setField(service, "chatClient", chatClient);
        ReflectionTestUtils.setField(service, "promptTemplateService", prompts);
        ReflectionTestUtils.setField(service, "jsonValidationService", jsonValidation);
        ReflectionTestUtils.setField(service, "documentParserService", parser);
        ReflectionTestUtils.setField(service, "documentRepository", documents);
        ReflectionTestUtils.setField(service, "extractionHistoryRepository", historyRepository);
        ReflectionTestUtils.setField(service, "maxRetry", 2);
        ReflectionTestUtils.setField(service, "timeoutSeconds", 120);
    }

    /** 抓出真正写进 document.error_message 的那一句 */
    private String runAndCaptureError() {
        ExtractionService.ExtractionResult result = service.extract(7L);
        assertThat(result.isSuccess()).isFalse();
        assertThat(document.getExtractStatus()).isEqualTo("FAILED");
        assertThat(document.getErrorMessage()).isEqualTo(result.getErrorMessage());
        return result.getErrorMessage();
    }

    private void modelThrows(Throwable e) {
        // 用 doThrow 而不是 when().thenThrow()：后者会真调一次 content()，循环里重复打桩时会被上一次的桩抛出来
        Mockito.doThrow(e).when(callSpec).content();
    }

    /** 类别码那一行既没有病历，也没有厂商那句原文里的任何片段 */
    private void assertNoFreeTextFromVendor(String record) {
        assertThat(record)
                .doesNotContain("上腹痛")
                .doesNotContain("急性胃肠炎")
                .doesNotContain("inappropriate")
                .doesNotContain("request_id")
                .doesNotContain("dashscope")
                .doesNotContain("uploads")
                .doesNotContain("<html>");
    }

    @Test
    @DisplayName("厂商 4xx 拒绝：只留 HTTP 状态和错误码，就算它回显病历也进不了库")
    void providerRejectionKeepsOnlyStatusAndCode() {
        modelThrows(new NonTransientAiException(MODEL_ERROR));

        String record = runAndCaptureError();

        assertThat(record).startsWith("PROVIDER_REJECTED: ")
                .contains("http=400")
                .contains("providerCode=DataInspectionFailed")
                .contains("doc=7").contains("stage=model").contains("attempts=1")
                .contains("src=PDF ocr=false quality=GOOD pages=2")
                .contains("textChars=" + CASE_TEXT.length())
                .contains("type=DISCHARGE_SUMMARY")
                .contains("ex=NonTransientAiException");
        assertNoFreeTextFromVendor(record);
        assertThat(document.getErrorMessage()).isEqualTo(record);
    }

    @Test
    @DisplayName("401 时厂商 body 是空的：照样归到拒绝，并说清是 401")
    void providerAuthFailureStillClassifies() {
        modelThrows(new NonTransientAiException("401 - "));

        String record = runAndCaptureError();

        // 实测 NonTransientAiException 的消息对 401 只有 "401 - "，厂商那句 InvalidApiKey 根本没进来，
        // 所以分类不能依赖 body，只能靠状态码。假服务器量过一次之后，又拿故意写错的密钥打过真实端点，
        // 交进 catch 的仍然是 "401 - "（厂商的 body 只有 curl 抓得到）
        assertThat(record).startsWith("PROVIDER_REJECTED: ").contains("http=401")
                .doesNotContain("providerCode=");
    }

    @Test
    @DisplayName("5xx：SDK 自己重试过，归到服务不可达而不是拒绝")
    void providerServerErrorIsUnavailableNotRejected() {
        modelThrows(new TransientAiException("500 - <html><body>502 Bad Gateway</body></html>"));

        String record = runAndCaptureError();

        assertThat(record).startsWith("PROVIDER_UNAVAILABLE: ")
                .contains("ex=TransientAiException")
                .doesNotContain("http=");
        assertNoFreeTextFromVendor(record);
    }

    /**
     * 和阿里官方错误码表对账（https://help.aliyun.com/zh/model-studio/error-code 按 HTTP 状态分组）。
     * 关键在于 SDK 只看状态码段位：4xx 全进 {@code NonTransientAiException}，所以「内容审核」之外
     * 的欠费、模型名错、限流、乃至 430 这种非标准码，都必须归到同一类并且留得下厂商那个码。
     */
    @Test
    @DisplayName("官方 4xx 码对账：欠费/模型不存在/限流/430 都算拒绝，且抠得出错误码")
    void documentedRejectionCodesStillClassify() {
        String[][] official = {
                {"403", "Arrearage", "Access denied, make sure your account is in good standing."},
                {"404", "ModelNotFound", "Model not exist."},
                {"429", "Throttling.RateQuota", "Requests capacity limit exceeded."},
                {"430", "Audio.DecoderError", "Decoder error."},
        };
        for (String[] row : official) {
            modelThrows(new NonTransientAiException(row[0] + " - {\"code\":\"" + row[1]
                    + "\",\"message\":\"" + row[2]
                    + "\",\"request_id\":\"f4109865-bcb5-9e4d-8fa9-000000000000\"}"));

            String record = runAndCaptureError();

            assertThat(record).as(row[1]).startsWith("PROVIDER_REJECTED: ")
                    .contains("http=" + row[0])
                    .contains("providerCode=" + row[1])
                    .doesNotContain("good standing");
            assertNoFreeTextFromVendor(record);
        }
    }

    /** 官方 5xx 那一段（InternalError / ServiceUnavailable）是另一种性质：请求方没做错，等服务端就好 */
    @Test
    @DisplayName("官方 5xx 码对账：503 ServiceUnavailable 归服务不可达，不抠厂商码")
    void documentedServerErrorCodesAreUnavailable() {
        modelThrows(new TransientAiException(
                "503 - {\"code\":\"ServiceUnavailable\",\"message\":\"Too many requests.\",\"request_id\":\"a1b2\"}"));

        String record = runAndCaptureError();

        assertThat(record).startsWith("PROVIDER_UNAVAILABLE: ")
                .doesNotContain("providerCode=")
                .doesNotContain("http=")
                .doesNotContain("Too many");
    }

    @Test
    @DisplayName("读超时（实测会卡满 180 秒）：走 IOException 那条分支，归服务不可达")
    void readTimeoutIsProviderUnavailable() {
        modelThrows(new RestClientException(
                "Error while extracting response for type [...]", new SocketTimeoutException("Read timed out")));

        String record = runAndCaptureError();

        // 记的是最里层那个异常类（外层永远是我们自己的 RuntimeException，记它等于没说）
        assertThat(record).startsWith("PROVIDER_UNAVAILABLE: ").contains("ex=SocketTimeoutException");
    }

    @Test
    @DisplayName("200 但响应体不是可解析结构：和厂商明确拒绝分开")
    void unparseableBodyIsBadResponse() {
        // 夹一段带 "code" 的 body 片段：非拒绝类不许把响应体里的字符串当成厂商错误码写进库
        modelThrows(new RestClientException(
                "Error while extracting response for type [ChatCompletion] and content type [application/json]",
                new IllegalStateException(
                        "JSON parse error near: {\"code\":\"Throttling.RateQuota\",\"request_id\":\"9f2c1e\"}")));

        String record = runAndCaptureError();

        assertThat(record).startsWith("PROVIDER_BAD_RESPONSE: ")
                .doesNotContain("providerCode=")
                .doesNotContain("Throttling");
        assertNoFreeTextFromVendor(record);
    }

    @Test
    @DisplayName("模型回话了但解析不出 JSON：重试次数进上下文，输出内容不进库")
    void unusableModelOutputRecordsShapeNotContent() {
        Mockito.when(callSpec.content()).thenReturn("抱歉，我无法从这段文字中抽取字段。患者主诉上腹痛3天。");
        Mockito.when(jsonValidation.extractAndParse(any())).thenReturn(null);

        String record = runAndCaptureError();

        assertThat(record).startsWith("MODEL_OUTPUT_UNUSABLE: ")
                .contains("attempts=3")           // maxRetry=2 ⇒ 一共试 3 次
                .contains("outputNull=false")
                .contains("outputChars=");
        assertNoFreeTextFromVendor(record);
    }

    @Test
    @DisplayName("content() 是 null（响应里没有 choices）也算输出不可用")
    void nullContentIsAlsoUnusableOutput() {
        Mockito.when(callSpec.content()).thenReturn(null);
        Mockito.when(jsonValidation.extractAndParse(any())).thenReturn(null);

        String record = runAndCaptureError();

        assertThat(record).startsWith("MODEL_OUTPUT_UNUSABLE: ").contains("outputNull=true");
    }

    @Test
    @DisplayName("解析一个字都没拿到：类别是 NO_TEXT，并且说清走没走 OCR")
    void emptyParseResultIsNoText() {
        parsed.setText("");
        parsed.setOcrUsed(true);
        parsed.setTextQuality("EMPTY");
        parsed.setFileType("PDF");

        String record = runAndCaptureError();

        // 这是原来最难查的一种：OCR 没出字，旧版只留一句"文档文本为空"，看不出是不是扫描件的问题
        assertThat(record).startsWith("NO_TEXT: ")
                .contains("stage=load")
                .contains("src=PDF ocr=true quality=EMPTY")
                .contains("textChars=0")
                // 还没打到模型，就不该出现「试过几次」这种字样
                .doesNotContain("attempts=");
        assertNoFreeTextFromVendor(record);
    }

    @Test
    @DisplayName("解析直接失败：不把 parseResult 的原始错误带进库（可能含服务器路径）")
    void parseFailureDoesNotCarryParserMessage() {
        ParseResult failed = ParseResult.failed("解析异常: " + ABSOLUTE_PATH);
        Mockito.when(parser.parse(any(File.class))).thenReturn(failed);

        String record = runAndCaptureError();

        assertThat(record).startsWith("NO_TEXT: ").doesNotContain("3f2a").doesNotContain("uploads");
    }

    @Test
    @DisplayName("没有 message 的异常：旧版会存成「调用大模型失败: null」，现在至少知道是哪一类")
    void exceptionWithoutMessageStillClassifies() {
        modelThrows(new NullPointerException());

        String record = runAndCaptureError();

        assertThat(record).startsWith("UNEXPECTED: ").contains("ex=NullPointerException");
        assertThat(record).doesNotContain("null |");
    }

    @Test
    @DisplayName("抽取历史里失败行存的也是同一句分类，全文照旧（那是给人排障用的，设计如此）")
    void historyRowStoresSameRecord() {
        modelThrows(new NonTransientAiException(MODEL_ERROR));
        service.extract(7L);

        ArgumentCaptor<ExtractionHistory> captor = ArgumentCaptor.forClass(ExtractionHistory.class);
        Mockito.verify(historyRepository).save(captor.capture());
        ExtractionHistory row = captor.getValue();

        assertThat(row.getErrorMessage()).isEqualTo(document.getErrorMessage());
        assertNoFreeTextFromVendor(row.getErrorMessage());
        // originalText / prompt 仍然整份存在库里，这是有意保留的，不是这次改动要处理的范围
        assertThat(row.getOriginalText()).contains("上腹痛3天");
        assertThat(row.getPrompt()).isEqualTo("完整提示词");
    }

    @Test
    @DisplayName("整条实体序列化：errorMessage 干净了，但 filePath 仍然会带出去（已知的遗留）")
    void entitySerializationIsCleanExceptFilePath() throws Exception {
        modelThrows(new NonTransientAiException(MODEL_ERROR));
        service.extract(7L);

        String json = new ObjectMapper().findAndRegisterModules().writeValueAsString(document);

        assertThat(json).contains("\"errorMessage\"").contains("PROVIDER_REJECTED")
                .doesNotContain("上腹痛3天");
        // GET /api/document/{id} 和 /list 直接返回整条 Document，filePath 没有被任何一处挡掉。
        // 文件名本身带患者姓名，这条属于「实体序列化范围」那个待办，不在本次改动里。
        assertThat(json).contains("3f2a_出院小结-心内科-张三.pdf");
    }

    @Test
    @DisplayName("类别码到 HTTP 状态的映射由枚举带着，控制器不再一律 500")
    void everyCodeHasAHttpStatus() {
        for (ExtractionFailureCode code : ExtractionFailureCode.values()) {
            assertThat(code.getHttpStatus()).as(code.name()).isBetween(400, 599);
            assertThat(code.getHint()).as(code.name()).isNotBlank();
        }
    }

    @Test
    @DisplayName("从消息里抠状态码：只认开头的三位数字，别的一律 -1")
    void httpStatusExtractionIsStrict() {
        assertThat(ExtractionFailureCode.httpStatusOf("401 - ")).isEqualTo(401);
        assertThat(ExtractionFailureCode.httpStatusOf("429 - {\"a\":1}")).isEqualTo(429);
        assertThat(ExtractionFailureCode.httpStatusOf("Read timed out")).isEqualTo(-1);
        assertThat(ExtractionFailureCode.httpStatusOf("40- bad")).isEqualTo(-1);
        assertThat(ExtractionFailureCode.httpStatusOf(null)).isEqualTo(-1);
        assertThat(ExtractionFailureCode.httpStatusOf("4")).isEqualTo(-1);
    }

    @Test
    @DisplayName("抠厂商错误码：只收字母数字点横杠且限长，不会把中文病历当码带出来")
    void providerCodeExtractionIsConstrained() {
        assertThat(ExtractionFailureCode.providerCodeOf(MODEL_ERROR)).isEqualTo("DataInspectionFailed");
        assertThat(ExtractionFailureCode.providerCodeOf("{\"code\":\"Throttling.RateQuota\"}"))
                .isEqualTo("Throttling.RateQuota");
        assertThat(ExtractionFailureCode.providerCodeOf("{\"code\":\"主诉上腹痛3天\"}")).isNull();
        assertThat(ExtractionFailureCode.providerCodeOf("{\"message\":\"no code field\"}")).isNull();
        assertThat(ExtractionFailureCode.providerCodeOf(null)).isNull();
    }
}
