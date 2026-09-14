package com.hospital.extractor.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * JSON校验和修复服务
 * 处理大模型输出中的各种JSON格式问题
 */
@Slf4j
@Service
public class JsonValidationService {

    private final ObjectMapper objectMapper = new ObjectMapper()
            .enable(SerializationFeature.INDENT_OUTPUT);

    /**
     * 从大模型输出中提取并解析JSON
     * 处理各种格式问题：Markdown代码块、多余文字、尾逗号等
     *
     * @param modelOutput 大模型原始输出
     * @return 解析后的JsonNode，解析失败返回null
     */
    public JsonNode extractAndParse(String modelOutput) {
        if (modelOutput == null || modelOutput.trim().isEmpty()) {
            log.warn("大模型输出为空");
            return null;
        }

        // 第一步：尝试直接解析
        JsonNode result = tryParse(modelOutput);
        if (result != null) {
            log.info("直接解析JSON成功");
            return result;
        }

        // 第二步：提取Markdown代码块中的JSON
        String jsonFromCodeBlock = extractFromCodeBlock(modelOutput);
        if (jsonFromCodeBlock != null) {
            result = tryParse(jsonFromCodeBlock);
            if (result != null) {
                log.info("从Markdown代码块提取JSON成功");
                return result;
            }
        }

        // 第三步：提取第一个{到最后一个}之间的内容
        String jsonFromBraces = extractFromBraces(modelOutput);
        if (jsonFromBraces != null) {
            result = tryParse(jsonFromBraces);
            if (result != null) {
                log.info("从花括号提取JSON成功");
                return result;
            }
            // 尝试修复后再解析
            String fixedJson = fixCommonIssues(jsonFromBraces);
            result = tryParse(fixedJson);
            if (result != null) {
                log.info("修复后解析JSON成功");
                return result;
            }
        }

        log.error("无法从大模型输出中提取JSON");
        log.error("大模型输出前500字符: {}", modelOutput.length() > 500 ? modelOutput.substring(0, 500) : modelOutput);
        return null;
    }

    /**
     * 尝试解析JSON字符串
     */
    private JsonNode tryParse(String jsonString) {
        try {
            return objectMapper.readTree(jsonString);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 从Markdown代码块中提取JSON
     * 处理 ```json ... ``` 或 ``` ... ``` 格式
     */
    private String extractFromCodeBlock(String text) {
        // 匹配 ```json ... ```
        Pattern jsonPattern = Pattern.compile("```json\\s*([\\s\\S]*?)```", Pattern.CASE_INSENSITIVE);
        Matcher jsonMatcher = jsonPattern.matcher(text);
        if (jsonMatcher.find()) {
            return jsonMatcher.group(1).trim();
        }

        // 匹配 ``` ... ```（取第一个代码块）
        Pattern codePattern = Pattern.compile("```\\s*([\\s\\S]*?)```");
        Matcher codeMatcher = codePattern.matcher(text);
        if (codeMatcher.find()) {
            String content = codeMatcher.group(1).trim();
            // 检查是否是JSON（以{或[开头）
            if (content.startsWith("{") || content.startsWith("[")) {
                return content;
            }
        }

        return null;
    }

    /**
     * 从第一个{到最后一个}之间提取内容
     */
    private String extractFromBraces(String text) {
        int firstBrace = text.indexOf('{');
        int lastBrace = text.lastIndexOf('}');

        if (firstBrace >= 0 && lastBrace > firstBrace) {
            return text.substring(firstBrace, lastBrace + 1);
        }

        // 尝试方括号（数组）
        int firstBracket = text.indexOf('[');
        int lastBracket = text.lastIndexOf(']');
        if (firstBracket >= 0 && lastBracket > firstBracket) {
            return text.substring(firstBracket, lastBracket + 1);
        }

        return null;
    }

    /**
     * 修复常见的JSON格式问题
     */
    private String fixCommonIssues(String json) {
        if (json == null || json.isEmpty()) {
            return json;
        }

        String fixed = json;

        // 1. 移除尾逗号（}或]前的逗号）
        fixed = fixed.replaceAll(",\\s*([}\\]])", "$1");

        // 2. 替换单引号为双引号（简单处理，可能影响字符串内容中的单引号）
        // 只替换键名和值周围的单引号，这里做简单处理
        // fixed = fixed.replaceAll("'([^']*)'", "\"$1\"");

        // 3. 修复未加引号的键名（如 {name: "xxx"} → {"name": "xxx"}）
        fixed = fixUnquotedKeys(fixed);

        // 4. 移除控制字符（除了换行、制表符）
        fixed = fixed.replaceAll("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F]", "");

        // 5. 修复换行符（字符串内的真实换行需要转义）
        // 这个比较复杂，暂时跳过

        return fixed;
    }

    /**
     * 修复未加引号的键名
     * 匹配 {key: 或 ,key: 形式，替换为 {"key":
     */
    private String fixUnquotedKeys(String json) {
        // 匹配未加引号的键名：{ 或 , 后面跟字母/下划线/数字，然后是冒号
        Pattern pattern = Pattern.compile("([{,])\\s*([a-zA-Z_][a-zA-Z0-9_]*)\\s*:");
        Matcher matcher = pattern.matcher(json);

        StringBuffer sb = new StringBuffer();
        while (matcher.find()) {
            String prefix = matcher.group(1);
            String key = matcher.group(2);
            // 排除一些可能是值的情况（如 true:, false:, null:）
            if (!key.equals("true") && !key.equals("false") && !key.equals("null")) {
                matcher.appendReplacement(sb, prefix + "\"" + key + "\":");
            }
        }
        matcher.appendTail(sb);

        return sb.toString();
    }

    /**
     * 校验JSON是否包含必需的顶层字段
     *
     * @param jsonNode 解析后的JSON
     * @param requiredFields 必需字段列表
     * @return 缺失的字段列表
     */
    public java.util.List<String> validateRequiredFields(JsonNode jsonNode, String... requiredFields) {
        java.util.List<String> missingFields = new java.util.ArrayList<>();

        if (jsonNode == null || !jsonNode.isObject()) {
            for (String field : requiredFields) {
                missingFields.add(field);
            }
            return missingFields;
        }

        for (String field : requiredFields) {
            if (!jsonNode.has(field) || jsonNode.get(field).isNull()) {
                missingFields.add(field);
            }
        }

        return missingFields;
    }

    /**
     * 将JsonNode转换为格式化的JSON字符串
     */
    public String toPrettyString(JsonNode jsonNode) {
        try {
            return objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(jsonNode);
        } catch (Exception e) {
            return jsonNode != null ? jsonNode.toString() : "null";
        }
    }

    /**
     * 将JSON字符串转换为Map
     */
    public java.util.Map<String, Object> toMap(String jsonString) {
        try {
            return objectMapper.readValue(jsonString, new com.fasterxml.jackson.core.type.TypeReference<java.util.Map<String, Object>>() {});
        } catch (Exception e) {
            log.error("JSON转Map失败: {}", e.getMessage());
            return new java.util.HashMap<>();
        }
    }

    /**
     * 将JsonNode转换为Map
     */
    public java.util.Map<String, Object> toMap(JsonNode jsonNode) {
        if (jsonNode == null) {
            return new java.util.HashMap<>();
        }
        return objectMapper.convertValue(jsonNode, new com.fasterxml.jackson.core.type.TypeReference<java.util.Map<String, Object>>() {});
    }
}
