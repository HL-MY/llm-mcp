package cn.jbb.tools.impl;

import cn.jbb.exception.LlmException;
import cn.jbb.tools.ToolStrategy;
import com.alibaba.dashscope.tools.FunctionDefinition;
import com.alibaba.dashscope.tools.ToolBase;
import com.alibaba.dashscope.tools.ToolFunction;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import okhttp3.*;

import com.google.gson.JsonObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

/**
 * 工具实现 1: 阿里 Qwen 的 WebSearch (MCP)
 * 通过调用智能体API来使用MCP功能
 *
 * @author hull
 * @since 2025/11/04
 */
@Component
@ConditionalOnBean(OkHttpClient.class)
public class QwenWebSearchTool implements ToolStrategy {

    private static final Logger log = LoggerFactory.getLogger(QwenWebSearchTool.class);
    public static final String TOOL_NAME = "WebSearch";
    
    // MCP智能体API端点 - 使用实际的智能体ID
    private static final String MCP_AGENT_ENDPOINT = "https://dashscope.aliyuncs.com/api/v1/agents/4759e4aac7fc4a8ba9c4c6df230cb3e6/chat/completions";
    
    private final OkHttpClient okHttpClient;
    private final ObjectMapper objectMapper;
    private final ToolBase toolDefinition;

    @Autowired
    public QwenWebSearchTool(OkHttpClient okHttpClient, ObjectMapper objectMapper) {
        // 创建专用的OkHttpClient，支持长时间连接
        this.okHttpClient = okHttpClient.newBuilder()
                .readTimeout(60, TimeUnit.SECONDS)
                .build();
        this.objectMapper = objectMapper;
        this.toolDefinition = buildToolDefinition();
    }

    @Override
    public String getToolName() {
        return TOOL_NAME;
    }

    @Override
    public ToolBase getToolDefinition() {
        return this.toolDefinition;
    }

    @Override
    public String execute(JsonObject arguments) {
        String query = arguments.get("query").getAsString();
        log.debug("Tool [WebSearch] 正在执行, query: {}", query);

        try {
            // 构建请求体
            JsonObject requestBody = new JsonObject();
            requestBody.addProperty("model", "qwen-turbo");
            
            // 构建消息内容
            JsonObject message = new JsonObject();
            message.addProperty("role", "user");
            message.addProperty("content", query);
            
            // 创建消息数组
            com.google.gson.JsonArray messages = new com.google.gson.JsonArray();
            messages.add(message);
            requestBody.add("input", messages); // 使用input而不是messages
            
            // 获取API密钥
            String apiKey = System.getenv("DASHSCOPE_API_KEY");
            if (apiKey == null || apiKey.isEmpty()) {
                throw new LlmException("DASHSCOPE_API_KEY 环境变量未设置");
            }
            
            // 创建请求
            Request request = new Request.Builder()
                    .url(MCP_AGENT_ENDPOINT)
                    .addHeader("Authorization", "Bearer " + apiKey)
                    .addHeader("Content-Type", "application/json")
                    .post(RequestBody.create(requestBody.toString(), MediaType.parse("application/json")))
                    .build();

            // 执行请求
            try (Response response = okHttpClient.newCall(request).execute()) {
                if (response.isSuccessful() && response.body() != null) {
                    String responseBody = response.body().string();
                    log.debug("Tool [WebSearch] 执行完毕, result (截断): {}", 
                            responseBody.substring(0, Math.min(responseBody.length(), 100)));
                    
                    // 尝试解析JSON响应
                    try {
                        JsonNode jsonNode = objectMapper.readTree(responseBody);
                        if (jsonNode.has("output")) {
                            JsonNode outputNode = jsonNode.get("output");
                            if (outputNode.isTextual()) {
                                return outputNode.asText();
                            } else if (outputNode.has("text")) {
                                return outputNode.get("text").asText();
                            } else {
                                return outputNode.toString();
                            }
                        }
                        return responseBody;
                    } catch (Exception e) {
                        // 如果不是有效的JSON，直接返回响应体
                        log.debug("响应不是有效的JSON格式，直接返回响应体");
                        return responseBody;
                    }
                } else {
                    String errorBody = response.body() != null ? response.body().string() : "无错误详情";
                    log.error("Tool [WebSearch] 调用失败, code: {}, message: {}, body: {}", 
                            response.code(), response.message(), errorBody);
                    return "搜索服务调用失败: " + response.code() + " " + response.message() + ", details: " + errorBody;
                }
            }
        } catch (Exception e) {
            log.error("Tool [WebSearch] 调用异常: {}", e.getMessage(), e);
            throw new LlmException("Tool [WebSearch] 执行异常: " + e.getMessage(), e);
        }
    }

    private ToolBase buildToolDefinition() {
        JsonObject properties = new JsonObject();
        properties.addProperty("query", "用于搜索的关键词或问题");

        FunctionDefinition webSearchFunction = FunctionDefinition.builder()
                .name(TOOL_NAME)
                .description("基于通义实验室 Text-Embedding 的 Web 搜索工具")
                .parameters(properties)
                .build();

        return ToolFunction.builder()
                .function(webSearchFunction)
                .build();
    }
}