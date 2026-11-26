package com.hospital.extractor.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hospital.extractor.entity.Document;
import com.hospital.extractor.entity.ExtractionHistory;
import com.hospital.extractor.repository.DocumentRepository;
import com.hospital.extractor.repository.ExtractionHistoryRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.File;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;

/**
 * 取证，不是守门：这三组断言写的是「失败现在是怎么被记下来的」，不是「应该怎么记」。
 * <p>
 * 现状是 ExtractionService 的 catch 把 e.getMessage() 原样写进 document.error_message 和
 * extraction_history.error_message，而查询接口是整条实体序列化回前端的 —— 于是模型厂商那句错误原文
 * （可能带请求 ID、配额措辞、甚至回显的病历片段）和服务器绝对路径会长期留在库里、每次查都带出去。
 * <p>
 * 如果以后改成入库前脱敏，本文件前三条断言要反过来（断言「不含」），别当成回归失败直接删掉。
 * 全程 Mockito，不连库、不调模型、不碰真实文件。
 */
class ExtractionFailureTraceTest {

    /** 故意写成厂商真实会回的样子：带 URL、带 request_id、带一句病历片段 */
    private static final String MODEL_ERROR =
            "400 Client Error: {\"code\":\"DataInspectionFailed\","
                    + "\"message\":\"Input data may contain inappropriate content: 主诉上腹痛3天\"},"
                    + " url=https://dashscope.aliyuncs.com/api/v1/services/aigc/text-generation/generation,"
                    + " request_id=8f31c0de";

    private static final String ABSOLUTE_PATH =
            "D:\\AI\\medical-doc-extractor\\uploads\\3f2a_出院小结-心内科-张三.pdf";

    private ChatClient chatClient;
    private ChatClient.ChatClientRequestSpec spec;
    private Document document;
    private ExtractionHistoryRepository extractionHistoryRepository;
    private ExtractionService service;

    @BeforeEach
    void setUp() {
        chatClient = Mockito.mock(ChatClient.class);
        spec = Mockito.mock(ChatClient.ChatClientRequestSpec.class);
        Mockito.when(chatClient.prompt()).thenReturn(spec);
        Mockito.when(spec.user(anyString())).thenReturn(spec);

        DocumentParserService parser = Mockito.mock(DocumentParserService.class);
        DocumentParserService.ParseResult parsed = new DocumentParserService.ParseResult();
        parsed.setSuccess(true);
        parsed.setText("出院小结\n主诉：上腹痛3天\n诊断：急性胃肠炎");
        Mockito.when(parser.parse(any(File.class))).thenReturn(parsed);

        PromptTemplateService prompts = Mockito.mock(PromptTemplateService.class);
        Mockito.when(prompts.getExtractionPrompt(any(), anyString())).thenReturn("完整提示词");

        DocumentRepository documents = Mockito.mock(DocumentRepository.class);
        document = new Document();
        document.setId(1L);
        document.setFileName("出院小结-心内科-张三.pdf");
        document.setFilePath(ABSOLUTE_PATH);
        document.setDocCategory("DISCHARGE_SUMMARY");
        Mockito.when(documents.findById(1L)).thenReturn(Optional.of(document));

        extractionHistoryRepository = Mockito.mock(ExtractionHistoryRepository.class);
        service = new ExtractionService();
        ReflectionTestUtils.setField(service, "chatClient", chatClient);
        ReflectionTestUtils.setField(service, "promptTemplateService", prompts);
        ReflectionTestUtils.setField(service, "jsonValidationService", Mockito.mock(JsonValidationService.class));
        ReflectionTestUtils.setField(service, "documentParserService", parser);
        ReflectionTestUtils.setField(service, "documentRepository", documents);
        ReflectionTestUtils.setField(service, "extractionHistoryRepository", extractionHistoryRepository);
        ReflectionTestUtils.setField(service, "maxRetry", 2);
        ReflectionTestUtils.setField(service, "timeoutSeconds", 120);
    }

    private void modelFailsWith(Throwable e) {
        Mockito.when(spec.call()).thenThrow(e);
    }

    @Test
    @DisplayName("厂商那句错误原文，一字不改进了 document.error_message")
    void rawModelErrorMessageIsPersisted() {
        modelFailsWith(new IllegalStateException(MODEL_ERROR));

        ExtractionService.ExtractionResult result = service.extract(1L);

        assertThat(result.isSuccess()).isFalse();
        assertThat(document.getExtractStatus()).isEqualTo("FAILED");
        assertThat(document.getErrorMessage())
                .isEqualTo("调用大模型失败: " + MODEL_ERROR)
                .contains("上腹痛3天")
                .contains("request_id=8f31c0de");
    }

    @Test
    @DisplayName("同一份原文还另存了一份进抽取历史，连病历全文和完整提示词一起")
    void historyRowKeepsTheSameTextPlusTheWholeCase() {
        modelFailsWith(new IllegalStateException(MODEL_ERROR));

        service.extract(1L);

        ArgumentCaptor<ExtractionHistory> captor = ArgumentCaptor.forClass(ExtractionHistory.class);
        Mockito.verify(extractionHistoryRepository).save(captor.capture());
        ExtractionHistory row = captor.getValue();

        assertThat(row.getErrorMessage()).isEqualTo("调用大模型失败: " + MODEL_ERROR);
        // 这两条不是漏洞，是设计如此（给人排障用的），但要说清库里存了全文，不然「病历会不会外泄」没法回答
        assertThat(row.getOriginalText()).contains("上腹痛3天");
        assertThat(row.getPrompt()).isEqualTo("完整提示词");
    }

    @Test
    @DisplayName("整条实体序列化：没人主动 put，errorMessage 和 filePath 也照样出去")
    void entitySerializationCarriesTheTraceOut() throws Exception {
        modelFailsWith(new IllegalStateException(MODEL_ERROR));
        service.extract(1L);

        // 接口是直接返回 Document 对象的（GET /api/document/{id}、/list），没有任何 @JsonIgnore
        String json = new ObjectMapper().findAndRegisterModules().writeValueAsString(document);

        assertThat(json).contains("\"errorMessage\"")
                .contains("上腹痛3天")
                // 顺带出去的还有服务器绝对路径
                .contains("3f2a_出院小结-心内科-张三.pdf");
    }

    @Test
    @DisplayName("反过来那条也成立：无消息的异常进库后等于「失败了但查不出原因」")
    void exceptionWithoutMessageLeavesAnUnusableTrace() {
        modelFailsWith(new NullPointerException());

        service.extract(1L);

        // NPE 的 getMessage() 是 null，包装之后就成了一句没用的话，堆栈只在日志里
        assertThat(document.getErrorMessage()).isEqualTo("调用大模型失败: null");
        assertThat(document.getExtractStatus()).isEqualTo("FAILED");
    }
}
