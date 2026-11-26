package com.hospital.extractor.config;

import com.hospital.extractor.dto.ApiResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * 统一接住控制器没处理的异常，并让 HTTP 状态码和响应体里的 code 说的是同一件事。
 *
 * 加这个之前：全仓没有任何 @ControllerAdvice，控制器把异常包成 ApiResponse.error(...) 返回，
 * HTTP 状态永远是 200 —— 外层监控、curl -f、网关看什么都像成功；而 upload 那句
 * "上传失败: " + e.getMessage() 还会把原始异常文本（可能带绝对路径、模型返回的病历内容）直接回给前端。
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler implements ResponseBodyAdvice<Object> {

    /**
     * 只处理控制器声明返回 ApiResponse 的方法，Swagger、静态资源那些不碰。
     */
    @Override
    public boolean supports(MethodParameter returnType, Class<? extends HttpMessageConverter<?>> converterType) {
        return ApiResponse.class.isAssignableFrom(returnType.getParameterType());
    }

    /**
     * 控制器里已经写好的 error(404,…)、error(409,…) 只改了响应体，这里把 HTTP 状态补成一致的，
     * 免得逐个方法改成 ResponseEntity（十几个端点全要动签名）。
     * ServerHttpResponse 没有读当前状态的方法，但也不需要：这些端点返回 ApiResponse 时状态必然是 200，
     * 所以只要响应体自带 4xx/5xx，就把状态改成同一个值。
     */
    @Override
    public Object beforeBodyWrite(Object body, MethodParameter returnType, MediaType selectedContentType,
                                 Class<? extends HttpMessageConverter<?>> selectedConverterType,
                                 ServerHttpRequest request, ServerHttpResponse response) {
        if (body instanceof ApiResponse<?> api) {
            HttpStatus status = HttpStatus.resolve(api.getCode());
            if (status != null && status.isError()) {
                response.setStatusCode(status);
            }
        }
        return body;
    }

    /**
     * IllegalArgumentException 是服务层自己抛的输入校验（空文件、不支持的格式、非法文件名），
     * 文案是写给人看的，可以原样回；这类不是故障，不打栈。
     */
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiResponse<Void>> onBadRequest(IllegalArgumentException e) {
        log.warn("请求被拒绝: {}", e.getMessage());
        return ResponseEntity.badRequest().body(ApiResponse.error(400, e.getMessage()));
    }

    /**
     * 父类 ResponseEntityExceptionHandler 已经管着 Spring MVC 自己那批请求级异常
     * （请求体不是合法 JSON、缺参数、方法不对……），继承它而不是只写 Exception 兜底，
     * 是为了让这些照常回 4xx —— 否则它们会被下面的 500 吞掉，客户端参数写错却报「服务内部错误」。
     * 上传超限也在父类清单里，所以这里是覆写而不是新加一个 @ExceptionHandler（同类里映射同一异常会启动报错）。
     */
    @Override
    protected ResponseEntity<Object> handleMaxUploadSizeExceededException(
            MaxUploadSizeExceededException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        log.warn("上传超过限制: 上限 {} 字节", ex.getMaxUploadSize());
        return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE)
                .body(ApiResponse.error(413, "文件超过上传大小限制"));
    }

    /**
     * 上传请求本身不像 multipart（Content-Type 不对、没带部件），是客户端用法错误。
     * 这条只有真进程测得出来：standalone MockMvc 没有真的 multipart 解析器，抛的是另一类异常。
     */
    @ExceptionHandler(MultipartException.class)
    public ResponseEntity<ApiResponse<Void>> onBadMultipartRequest(MultipartException e) {
        log.warn("上传请求不合法: {}", e.getMessage());
        return ResponseEntity.badRequest()
                .body(ApiResponse.error(400, "上传请求必须是 multipart/form-data，且带上名为 file 的部件"));
    }

    /**
     * 其余异常一律只回一句通用提示，完整堆栈留在服务端日志里 —— 响应里不能出现 e.getMessage()，
     * 里面可能有服务器路径、SQL、或大模型返回的病历原文。
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> onUnexpected(Exception e) {
        log.error("未预期的异常，已向前端回通用提示", e);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponse.error(500, "服务内部错误，详细原因见服务端日志"));
    }
}
