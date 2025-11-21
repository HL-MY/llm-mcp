package cn.jbb.agent.impl;

import cn.jbb.agent.AgentStrategy;
import cn.jbb.core.LlmRequest;
import cn.jbb.core.LlmResponse;
import cn.jbb.core.LlmVendor;
import cn.jbb.core.dto.OpenAiApiDto;
import cn.jbb.exception.LlmException;
import cn.jbb.factory.ToolStrategyFactory;
import cn.jbb.strategy.LlmStrategy;
import cn.jbb.tools.ToolDefinition;
import cn.jbb.tools.ToolStrategy;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import okhttp3.*;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * 通用 OpenAI 协议 Agent 策略
 * 实现原生 Function Calling 循环
 * (已优化：Jackson + 并行工具调用)
 */
@Slf4j
public class OpenAiAgentStrategy implements AgentStrategy {

    private static final MediaType JSON_TYPE = MediaType.get("application/json; charset=utf-8");

    private final LlmVendor vendor;
    private final String apiUrl;
    private final String apiKey;

    private final OkHttpClient okHttpClient;
    private final ObjectMapper objectMapper;
    private final ToolStrategyFactory toolFactory;

    public OpenAiAgentStrategy(LlmVendor vendor,
                               String apiUrl,
                               String apiKey,
                               OkHttpClient okHttpClient,
                               ObjectMapper objectMapper,
                               ToolStrategyFactory toolFactory) {
        this.vendor = vendor;
        this.apiUrl = apiUrl;
        this.apiKey = apiKey;
        this.okHttpClient = okHttpClient.newBuilder()
                .readTimeout(60, TimeUnit.SECONDS)
                .build();
        this.objectMapper = objectMapper;
        this.toolFactory = toolFactory;
    }

    @Override
    public LlmVendor getVendorName() {
        return this.vendor;
    }

    @Override
    public LlmResponse chatWithTools(LlmRequest request, List<String> toolNames) {
        log.info("[{}] Agent 启动, 模型: {}, 工具数: {}", vendor, request.getModel(), toolNames == null ? 0 : toolNames.size());

        // 1. 准备 Request 上下文
        List<OpenAiApiDto.Message> conversation = request.getMessages().stream()
                .map(m -> OpenAiApiDto.Message.builder().role(m.getRole()).content(m.getContent()).build())
                .collect(Collectors.toList());

        // 2. 准备工具定义 (Schema)
        List<OpenAiApiDto.Tool> sdkTools = null;
        if (toolNames != null && !toolNames.isEmpty()) {
            List<ToolDefinition> tools = toolFactory.getSpecificToolDefinitions(toolNames);
            sdkTools = tools.stream().map(this::convertTool).collect(Collectors.toList());
        }

        // 3. 执行思考循环 (最大 5 次)
        int maxLoops = 5;
        LlmResponse finalResponse = null;

        for (int i = 0; i < maxLoops; i++) {
            log.debug("[{}] 第 {} 轮思考...", vendor, i + 1);

            // 发起 HTTP 调用
            OpenAiApiDto.Response apiResp = callOpenAiApi(request.getModel(), conversation, sdkTools, request.getTemperature());

            if (apiResp.getChoices() == null || apiResp.getChoices().isEmpty()) {
                throw new LlmException("大模型未返回有效 Choice");
            }

            OpenAiApiDto.Choice choice = apiResp.getChoices().get(0);
            OpenAiApiDto.Message responseMsg = choice.getMessage();

            // 将模型的回复追加到历史记录中
            conversation.add(responseMsg);

            // 判断是否结束: 如果 finish_reason 不是 tool_calls，说明模型已经给出了最终文本
            boolean isToolCall = "tool_calls".equals(choice.getFinishReason()) ||
                    (responseMsg.getToolCalls() != null && !responseMsg.getToolCalls().isEmpty());

            if (!isToolCall) {
                finalResponse = convertToLlmResponse(apiResp);
                break;
            }

            // --- 并行处理工具调用 ---
            List<OpenAiApiDto.ToolCall> toolCalls = responseMsg.getToolCalls();
            log.info("[{}] 模型请求执行 {} 个工具", vendor, toolCalls.size());

            List<CompletableFuture<OpenAiApiDto.Message>> futures = toolCalls.stream()
                    .map(toolCall -> CompletableFuture.supplyAsync(() -> {
                        String callId = toolCall.getId();
                        String funcName = toolCall.getFunction().getName();
                        String funcArgs = toolCall.getFunction().getArguments();
                        String toolResult;

                        log.debug("线程[{}] 执行工具: {}", Thread.currentThread().getName(), funcName);

                        try {
                            // 1. 找到工具
                            ToolStrategy tool = toolFactory.getStrategy(funcName);

                            // 2. 执行工具
                            JsonNode argsJson = objectMapper.readTree(funcArgs);
                            toolResult = tool.execute(argsJson);

                        } catch (Exception e) {
                            log.error("工具执行失败", e);
                            toolResult = "{\"error\": \"" + e.getMessage() + "\"}";
                        }

                        // 3. 构建 Tool 类型的消息
                        return OpenAiApiDto.Message.builder()
                                .role("tool")
                                .toolCallId(callId)
                                .content(toolResult)
                                .build();
                    }))
                    .collect(Collectors.toList());

            // 阻塞等待所有工具执行完成
            CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();

            // 按顺序收集结果回填给模型
            for (CompletableFuture<OpenAiApiDto.Message> future : futures) {
                conversation.add(future.join());
            }

            // 循环继续 -> 带着工具结果，再次请求模型进行总结
        }

        if (finalResponse == null) {
            throw new LlmException("Agent 循环次数超限 (" + maxLoops + ")，未能获得最终结果");
        }

        return finalResponse;
    }

    /**
     * 底层 HTTP 调用逻辑
     */
    private OpenAiApiDto.Response callOpenAiApi(String model,
                                                List<OpenAiApiDto.Message> messages,
                                                List<OpenAiApiDto.Tool> tools,
                                                Double temperature) {
        try {
            OpenAiApiDto.Request apiReq = OpenAiApiDto.Request.builder()
                    .model(model)
                    .messages(messages)
                    .tools(tools)
                    .toolChoice(tools != null && !tools.isEmpty() ? "auto" : null)
                    .temperature(temperature)
                    .build();

            String jsonBody = objectMapper.writeValueAsString(apiReq);

            String fullUrl = apiUrl;
            if (fullUrl == null) {
                throw new LlmException("API Endpoint 为空");
            }
            if (!fullUrl.startsWith("http")) {
                fullUrl = "https://" + fullUrl;
            }
            if (!fullUrl.endsWith("/chat/completions")) {
                if (fullUrl.endsWith("/")) {
                    fullUrl = fullUrl + "chat/completions";
                } else {
                    fullUrl = fullUrl + "/chat/completions";
                }
            }

            Request httpRequest = new Request.Builder()
                    .url(fullUrl)
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", "application/json")
                    .post(RequestBody.create(jsonBody, JSON_TYPE))
                    .build();

            try (Response response = okHttpClient.newCall(httpRequest).execute()) {
                String bodyStr = response.body().string();
                if (!response.isSuccessful()) {
                    log.error("厂商 API 调用失败. Code: {}, Body: {}", response.code(), bodyStr);
                    throw new LlmException("厂商 API 报错: " + bodyStr);
                }
                return objectMapper.readValue(bodyStr, OpenAiApiDto.Response.class);
            }

        } catch (IOException e) {
            throw new LlmException("调用大模型网络异常: " + e.getMessage(), e);
        }
    }

    /**
     * 转换工具定义: ToolDefinition (内部) -> OpenAiApiDto.Tool (API)
     */
    private OpenAiApiDto.Tool convertTool(ToolDefinition def) {
        JsonNode rawProperties = def.getProperties();

        ObjectNode parametersWrapper = objectMapper.createObjectNode();
        parametersWrapper.put("type", "object");
        parametersWrapper.set("properties", rawProperties);

        ArrayNode requiredArray = parametersWrapper.putArray("required");
        if (def.getRequired() != null && !def.getRequired().isEmpty()) {
            for (String req : def.getRequired()) {
                requiredArray.add(req);
            }
        }

        return OpenAiApiDto.Tool.builder()
                .type("function")
                .function(OpenAiApiDto.Function.builder()
                        .name(def.getToolName())
                        .description(def.getDescription())
                        .parameters(parametersWrapper)
                        .build())
                .build();
    }

    private LlmResponse convertToLlmResponse(OpenAiApiDto.Response resp) {
        OpenAiApiDto.Choice choice = resp.getChoices().get(0);
        OpenAiApiDto.Usage u = resp.getUsage();

        LlmResponse.Usage usage = (u != null) ? LlmResponse.Usage.builder()
                .promptTokens(u.getPromptTokens())
                .completionTokens(u.getCompletionTokens())
                .totalTokens(u.getTotalTokens())
                .build() : LlmResponse.Usage.builder().build();

        return LlmResponse.builder()
                .id(resp.getId())
                .message(LlmResponse.Message.builder()
                        .role(choice.getMessage().getRole())
                        .content(choice.getMessage().getContent())
                        .build())
                .finishReason(LlmStrategy.mapFinishReason(choice.getFinishReason()))
                .usage(usage)
                .build();
    }
}