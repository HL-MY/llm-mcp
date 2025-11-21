package cn.jbb.tools.impl;

import cn.jbb.tools.ToolDefinition;
import cn.jbb.tools.ToolStrategy; // 必须导入这个正确的包
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import okhttp3.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.Map;

/**
 * 通用 API 工具适配器
 */
public class GenericApiTool implements ToolStrategy { // 确保实现了接口

    private static final Logger log = LoggerFactory.getLogger(GenericApiTool.class);
    private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");

    private final String toolName;
    private final ToolDefinition toolDefinition;
    private final String targetApiUrl;
    private final String method;
    private final Map<String, String> headers;
    private final OkHttpClient okHttpClient;

    public GenericApiTool(String toolName,
                          ToolDefinition toolDefinition,
                          String targetApiUrl,
                          String method,
                          Map<String, String> headers,
                          OkHttpClient okHttpClient) {
        this.toolName = toolName;
        this.toolDefinition = toolDefinition;
        this.targetApiUrl = targetApiUrl;
        this.method = (method != null && !method.isBlank()) ? method.toUpperCase() : "POST";
        this.headers = headers;
        this.okHttpClient = okHttpClient;
    }

    @Override
    public String getToolName() {
        return this.toolName;
    }

    @Override
    public ToolDefinition getToolDefinition() {
        return this.toolDefinition;
    }

    @Override
    public String execute(JsonObject arguments) {
        log.info("调用外部 API: {}, Method: {}", targetApiUrl, method);

         Request.Builder requestBuilder = new Request.Builder();

        // --- 1. 处理 Headers (鉴权关键) ---
        if (this.headers != null && !this.headers.isEmpty()) {
            this.headers.forEach((k, v) -> {
                if (k != null && v != null) {
                    requestBuilder.addHeader(k, v);
                }
            });
        }

        // --- 2. 处理 Method 和 参数 ---
        if ("GET".equals(this.method)) {
            // === GET 请求逻辑 ===
            // 将参数拼接到 URL 后面 (例如 ?city=Beijing&lang=zh)
            String finalUrl = targetApiUrl;
            
            // 遍历 arguments，只处理基本类型 (String, Number, Boolean)
            if (arguments != null && !arguments.entrySet().isEmpty()) {
                StringBuilder urlBuilder = new StringBuilder(targetApiUrl);
                boolean hasQuery = targetApiUrl.contains("?");
                
                for (Map.Entry<String, JsonElement> entry : arguments.entrySet()) {
                    String key = entry.getKey();
                    JsonElement element = entry.getValue();
                    
                    if (element != null && !element.isJsonNull() && !element.isJsonObject() && !element.isJsonArray()) {
                        urlBuilder.append(hasQuery ? "&" : "?");
                        urlBuilder.append(key).append("=").append(element.getAsString());
                        hasQuery = true;
                    }
                }
                finalUrl = urlBuilder.toString();
            }
            
            requestBuilder.url(finalUrl);
            requestBuilder.get();

        } else {
            // === POST 请求逻辑 (默认) ===
            requestBuilder.url(targetApiUrl);
            String jsonBody = (arguments != null) ? arguments.toString() : "{}";
            RequestBody body = RequestBody.create(JSON, jsonBody);
            requestBuilder.post(body);
        }

        // --- 3. 执行请求 ---
        try (Response response = okHttpClient.newCall(requestBuilder.build()).execute()) {
            if (response.body() != null) {
                String result = response.body().string();
                // 如果状态码不是 2xx，也可以选择在这里记录 warn 日志
                if (!response.isSuccessful()) {
                    log.warn("通用工具 [{}] 调用返回非 200 状态码: {}", toolName, response.code());
                } else {
                    log.info("通用工具 [{}] 调用成功", toolName);
                }
                // 无论成功失败，都把结果原样给 LLM，让 LLM 自己判断
                return result;
            } else {
                return "{\"error\": \"外部 API 返回空内容, HTTP Code: " + response.code() + "\"}";
            }
        } catch (IOException e) {
            log.error("通用工具 [{}] 网络调用失败: {}", toolName, e.getMessage());
            return "{\"error\": \"调用外部服务失败: " + e.getMessage() + "\"}";
        }
    }
}