package cn.jbb.tools.impl;

import cn.jbb.tools.ToolDefinition;
import cn.jbb.tools.ToolStrategy;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import okhttp3.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.Map;

/**
 * 通用 API 工具适配器 (增强版)
 * 它可以适配任何基于 HTTP 的 MCP 服务或 REST API
 * 支持自定义 Method (GET/POST) 和 Headers (用于鉴权)
 */
public class GenericApiTool implements ToolStrategy {

    private static final Logger log = LoggerFactory.getLogger(GenericApiTool.class);
    private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");

    private final String toolName;
    private final ToolDefinition toolDefinition;
    private final String targetApiUrl; // 目标 API 地址
    private final String method;       // 请求方法 (GET/POST)
    private final Map<String, String> headers; // 请求头 (如 Authorization)
    private final OkHttpClient okHttpClient;

    /**
     * 全参构造函数
     */
    public GenericApiTool(String toolName,
                          ToolDefinition toolDefinition,
                          String targetApiUrl,
                          String method,
                          Map<String, String> headers,
                          OkHttpClient okHttpClient) {
        this.toolName = toolName;
        this.toolDefinition = toolDefinition;
        this.targetApiUrl = targetApiUrl;
        // 如果没配 method，默认走 POST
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
        log.info("通用工具 [{}] 开始调用外部 API: {}, Method: {}", toolName, targetApiUrl, method);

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
            HttpUrl httpUrl = HttpUrl.parse(targetApiUrl);
            if (httpUrl == null) {
                return "{\"error\": \"配置的 API URL 无效: " + targetApiUrl + "\"}";
            }

            HttpUrl.Builder urlBuilder = httpUrl.newBuilder();

            // 遍历 arguments，只处理基本类型 (String, Number, Boolean)
            // 复杂嵌套对象在 GET 请求中通常无法直接映射，这里选择跳过或需要特殊处理
            if (arguments != null) {
                for (String key : arguments.keySet()) {
                    JsonElement element = arguments.get(key);
                    if (element != null && !element.isJsonNull() && !element.isJsonObject() && !element.isJsonArray()) {
                        urlBuilder.addQueryParameter(key, element.getAsString());
                    }
                }
            }
            HttpUrl finalUrl = urlBuilder.build();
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