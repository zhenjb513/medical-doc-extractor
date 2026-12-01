package com.hospital.extractor.controller;

import com.hospital.extractor.config.GlobalExceptionHandler;
import com.hospital.extractor.dto.ExtractionFailureCode;
import com.hospital.extractor.entity.Document;
import com.hospital.extractor.repository.EvaluationResultRepository;
import com.hospital.extractor.service.DocumentService;
import com.hospital.extractor.service.EvaluationService;
import com.hospital.extractor.service.ExtractionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Map;
import java.util.Optional;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 错误响应的两件事：HTTP 状态要说真话，异常原文不能流到前端。
 * 用 standalone MockMvc，不起 Spring 上下文、不连库、不调模型。
 */
class GlobalErrorHandlingTest {

    private DocumentService documentService;
    private ExtractionService extractionService;
    private EvaluationService evaluationService;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        documentService = Mockito.mock(DocumentService.class);
        extractionService = Mockito.mock(ExtractionService.class);
        evaluationService = Mockito.mock(EvaluationService.class);

        DocumentController documentController = new DocumentController();
        ReflectionTestUtils.setField(documentController, "documentService", documentService);

        ExtractionController extractionController = new ExtractionController();
        ReflectionTestUtils.setField(extractionController, "extractionService", extractionService);
        ReflectionTestUtils.setField(extractionController, "documentService", documentService);
        // @Value 在 standalone MockMvc 里不生效，手动给成 application.yml 的默认值
        ReflectionTestUtils.setField(extractionController, "batchMaxSize", 20);

        EvaluationController evaluationController = new EvaluationController();
        ReflectionTestUtils.setField(evaluationController, "evaluationService", evaluationService);
        ReflectionTestUtils.setField(evaluationController, "evaluationResultRepository",
                Mockito.mock(EvaluationResultRepository.class));

        mvc = MockMvcBuilders.standaloneSetup(documentController, extractionController, evaluationController)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    private static MockMultipartFile pdf() {
        return new MockMultipartFile("file", "出院小结-张三.pdf", "application/pdf", new byte[]{1});
    }

    @Test
    @DisplayName("服务层自己抛的校验文案可以回前端，状态是 400")
    void validationMessageSurvives() throws Exception {
        Mockito.when(documentService.upload(any(MultipartFile.class)))
                .thenThrow(new IllegalArgumentException("不支持的文件类型: x.exe"));

        mvc.perform(multipart("/api/document/upload").file(pdf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message", containsString("不支持的文件类型")));
    }

    @Test
    @DisplayName("IOException 的原文不外泄，只留通用提示")
    void unexpectedFailureStaysServerSide() throws Exception {
        // 异常文本故意写成「一看就不该给客户端」的样子
        Mockito.when(documentService.upload(any(MultipartFile.class)))
                .thenThrow(new IOException("D:\\AI\\uploads\\3f2a_出院小结.pdf 被占用"));

        mvc.perform(multipart("/api/document/upload").file(pdf()))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message", not(containsString("uploads"))))
                .andExpect(jsonPath("$.message", not(containsString("出院小结"))));
    }

    @Test
    @DisplayName("控制器写死的 error(404,…) 也会真的回 404，不再是 200")
    void bodyCodeAndHttpStatusAgree() throws Exception {
        Mockito.when(documentService.getById(9L)).thenReturn(Optional.empty());

        mvc.perform(get("/api/document/9"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(404));
    }

    @Test
    @DisplayName("正常返回仍是 200，没被状态同步误伤")
    void successPathUnaffected() throws Exception {
        Document doc = new Document();
        doc.setId(7L);
        doc.setFileName("出院小结-心内科-张三.pdf");
        Mockito.when(documentService.getById(7L)).thenReturn(Optional.of(doc));

        mvc.perform(get("/api/document/7"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.fileName").value("出院小结-心内科-张三.pdf"));
    }

    @Test
    @DisplayName("批量抽取里一份抛异常：整批照常返回，但异常原文不进响应")
    void batchItemFailureIsReportedWithoutRawText() throws Exception {
        Mockito.when(extractionService.extract(1L))
                .thenThrow(new IllegalStateException("模型输出无法解析: {\"chiefComplaint\":\"上腹痛3天\"}"));
        Mockito.when(extractionService.extract(2L)).thenReturn(
                ExtractionService.ExtractionResult.success(Map.of("diagnosis", "冠心病"), 120L, 0));

        mvc.perform(post("/api/extraction/batch")
                        .contentType("application/json")
                        .content("{\"documentIds\":[1,2]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalCount").value(2))
                .andExpect(jsonPath("$.data.successCount").value(1))
                .andExpect(jsonPath("$.data.failedCount").value(1))
                .andExpect(jsonPath("$.data.results[0].success").value(false))
                .andExpect(jsonPath("$.data.results[0].errorMessage", containsString("IllegalStateException")))
                .andExpect(jsonPath("$.data.results[0].errorMessage", not(containsString("上腹痛"))))
                .andExpect(jsonPath("$.data.results[1].success").value(true));
    }

    @Test
    @DisplayName("抽取失败的 HTTP 状态跟着分类走：文档没字 422，模型侧不可达 503")
    void extractFailureStatusFollowsCode() throws Exception {
        Document doc = new Document();
        doc.setId(7L);
        doc.setExtractStatus("FAILED");
        Mockito.when(documentService.getById(7L)).thenReturn(Optional.of(doc));

        Mockito.when(extractionService.extract(7L)).thenReturn(
                ExtractionService.ExtractionResult.failed(ExtractionFailureCode.NO_TEXT,
                        "NO_TEXT: 文档没有可用文字 | doc=7 stage=load ms=3"));
        mvc.perform(post("/api/extraction/7/extract"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value(422));

        Mockito.when(extractionService.extract(7L)).thenReturn(
                ExtractionService.ExtractionResult.failed(ExtractionFailureCode.PROVIDER_UNAVAILABLE,
                        "PROVIDER_UNAVAILABLE: 模型侧不可达 | doc=7 stage=model ms=180041 attempts=1 ex=SocketTimeoutException"));
        mvc.perform(post("/api/extraction/7/extract"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value(503));
    }

    @Test
    @DisplayName("批量抽取按分类返回：整批 200，但每条带 failureCode 供前端分组")
    void batchItemCarriesFailureCode() throws Exception {
        Mockito.when(extractionService.extract(3L)).thenReturn(
                ExtractionService.ExtractionResult.failed(ExtractionFailureCode.PROVIDER_REJECTED,
                        "PROVIDER_REJECTED: 模型侧拒绝请求 | doc=3 stage=model ms=900 attempts=1 http=400 providerCode=DataInspectionFailed",
                        900L, 0));

        mvc.perform(post("/api/extraction/batch")
                        .contentType("application/json")
                        .content("{\"documentIds\":[3]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.results[0].success").value(false))
                .andExpect(jsonPath("$.data.results[0].failureCode").value("PROVIDER_REJECTED"))
                .andExpect(jsonPath("$.data.results[0].errorMessage", not(containsString("上腹痛"))));
    }

    @Test
    @DisplayName("批量参数为空是客户端错误，不再默认 500 装成服务端故障")
    void emptyBatchIsClientError() throws Exception {
        mvc.perform(post("/api/extraction/batch")
                        .contentType("application/json")
                        .content("{\"documentIds\":[]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));

        Mockito.verifyNoInteractions(extractionService);
    }

    @Test
    @DisplayName("批量份数超上限直接 400，一份都不抽；正好卡在上限照常放行")
    void oversizedBatchIsRejectedBeforeAnyExtraction() throws Exception {
        // 上限存在的理由：抽取在请求线程里同步串行、没有总超时也不能取消，一个请求的份数就是它占住线程的时长
        String ids21 = java.util.stream.IntStream.rangeClosed(1, 21)
                .mapToObj(String::valueOf).collect(java.util.stream.Collectors.joining(","));
        mvc.perform(post("/api/extraction/batch")
                        .contentType("application/json")
                        .content("{\"documentIds\":[" + ids21 + "]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message", containsString("一次最多 20 份")));

        Mockito.verifyNoInteractions(extractionService);

        // 边界：正好 20 份必须放行，否则「上限」实际变成了「少一份」
        String ids20 = java.util.stream.IntStream.rangeClosed(1, 20)
                .mapToObj(String::valueOf).collect(java.util.stream.Collectors.joining(","));
        Mockito.when(extractionService.extract(any(Long.class))).thenReturn(
                ExtractionService.ExtractionResult.success(Map.of("k", "v"), 10L, 0));
        mvc.perform(post("/api/extraction/batch")
                        .contentType("application/json")
                        .content("{\"documentIds\":[" + ids20 + "]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalCount").value(20))
                .andExpect(jsonPath("$.data.successCount").value(20));
    }

    @Test
    @DisplayName("上传超限回 413，响应体仍是同一套结构")
    void oversizedUploadIsTooLarge() throws Exception {
        Mockito.when(documentService.upload(any(MultipartFile.class)))
                .thenThrow(new MaxUploadSizeExceededException(52428800L));

        mvc.perform(multipart("/api/document/upload").file(pdf()))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.code").value(413))
                .andExpect(jsonPath("$.message", containsString("上传大小限制")));
    }

    @Test
    @DisplayName("请求体本身写坏时仍是 4xx，没被兜底的 500 吞掉")
    void springOwnRequestErrorsKeepTheirStatus() throws Exception {
        // 非法 JSON：这个异常发生在进控制器方法之前，全靠继承 ResponseEntityExceptionHandler 才不被 Exception 兜底吃掉
        mvc.perform(post("/api/extraction/batch")
                        .contentType("application/json")
                        .content("{\"documentIds\":[,]"))
                .andExpect(status().isBadRequest());

        // 缺 file 部件：同理，400 而不是 500
        mvc.perform(multipart("/api/document/upload"))
                .andExpect(status().isBadRequest());

        Mockito.verifyNoInteractions(extractionService);
    }

    @Test
    @DisplayName("评测不出结果回 400：是这份文档评测不了，不是服务坏了")
    void unEvaluatableDocumentIsClientError() throws Exception {
        Mockito.when(evaluationService.evaluateSingle(3L)).thenReturn(null);

        mvc.perform(post("/api/evaluation/3/evaluate"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message", containsString("未抽取完成")));
    }
}
