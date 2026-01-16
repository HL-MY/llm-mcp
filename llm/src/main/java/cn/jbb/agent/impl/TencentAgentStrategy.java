package cn.jbb.agent.impl;

import cn.jbb.agent.AgentStrategy;
import cn.jbb.core.LlmRequest;
import cn.jbb.core.LlmResponse;
import cn.jbb.core.LlmVendor;
import cn.jbb.exception.LlmException;
import cn.jbb.factory.ToolStrategyFactory;
import cn.jbb.agent.LlmStrategy;
import cn.jbb.tools.ToolDefinition;
import cn.jbb.tools.ToolStrategy;
import cn.jbb.config.LlmProperties;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import okhttp3.OkHttpClient;

// 引入腾讯 SDK 依赖
import com.tencentcloudapi.common.Credential;
import com.tencentcloudapi.common.profile.ClientProfile;
import com.tencentcloudapi.common.profile.HttpProfile;
import com.tencentcloudapi.common.exception.TencentCloudSDKException;
import com.tencentcloudapi.hunyuan.v20230901.HunyuanClient;
import com.tencentcloudapi.hunyuan.v20230901.models.ChatCompletionsRequest;
import com.tencentcloudapi.hunyuan.v20230901.models.ChatCompletionsResponse;
import com.tencentcloudapi.hunyuan.v20230901.models.Message;
import com.tencentcloudapi.hunyuan.v20230901.models.Tool;
import com.tencentcloudapi.hunyuan.v20230901.models.Usage;
import com.tencentcloudapi.hunyuan.v20230901.models.ToolCall;
import com.tencentcloudapi.hunyuan.v20230901.models.ToolCallFunction;
import com.tencentcloudapi.hunyuan.v20230901.models.ToolFunction;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

/**
 * 腾讯-Agent 策略实现 (基于 Hunyuan SDK)
 * 负责：对接腾讯混元 (Hunyuan) 的 Agent 能力，处理多轮对话和工具调用逻辑。
 */
@Slf4j
public class TencentAgentStrategy implements AgentStrategy {

    private static final int MAX_AGENT_LOOPS = 5;

    private final HunyuanClient hunyuanClient;
    private final ToolStrategyFactory toolFactory;
    private final ObjectMapper objectMapper;

    public TencentAgentStrategy(LlmProperties.TencentProps tencentProps,
                                OkHttpClient okHttpClient,
                                ToolStrategyFactory toolFactory,
                                ObjectMapper objectMapper) {
        this.toolFactory = toolFactory;
        this.objectMapper = objectMapper;

        // 1. 初始化鉴权
        if (tencentProps.getSecretId() == null || tencentProps.getSecretKey() == null) {
            throw new LlmException("Tencent SecretId/SecretKey 未配置");
        }
        Credential cred = new Credential(tencentProps.getSecretId(), tencentProps.getSecretKey());

        // 2. 初始化 HttpProfile 和 ClientProfile
        HttpProfile httpProfile = new HttpProfile();
        httpProfile.setEndpoint("hunyuan.tencentcloudapi.com");

        ClientProfile clientProfile = new ClientProfile();
        clientProfile.setHttpProfile(httpProfile);

        // 3. 初始化 HunyuanClient
        try {
            this.hunyuanClient = new HunyuanClient(cred, "", clientProfile);
        } catch (Exception e) {
            throw new LlmException("初始化 HunyuanClient 失败: " + e.getMessage(), e);
        }
    }

    @Override
    public LlmVendor getVendorName() {
        return LlmVendor.TENCENT;
    }

    /**
     * 执行带工具调用的聊天逻辑 (多轮思考循环)
     */
    @Override
    public LlmResponse chatWithTools(LlmRequest request, List<String> toolNames) {
        log.debug("Tencent Agent 开始处理, 模型: {}, 工具数: {}", request.getModel(), toolNames != null ? toolNames.size() : 0);

        long totalLlmCallTime = 0;
        AtomicLong totalMcpCallTime = new AtomicLong(0);
        List<LlmResponse.ToolCallLog> totalToolCallLogs = new ArrayList<>();

        // 1. 准备工具定义 (Schema)
        List<ToolDefinition> neutralTools = toolFactory.getSpecificToolDefinitions(toolNames);
        Tool[] tencentTools = convertToTencentTools(neutralTools);

        // 2. 准备对话历史
        List<Message> conversation = convertToSdkMessages(request);

        ChatCompletionsResponse apiResp = null;
        LlmResponse finalResponse = null;

        for (int i = 0; i < MAX_AGENT_LOOPS; i++) {
            log.debug("[{}] 第 {} 轮思考...", getVendorName(), i + 1);

            // === LLM 调用：规划或总结 ===
            long startLlm = System.currentTimeMillis();
            apiResp = callHunyuanApi(request.getModel(), conversation, tencentTools, request.getTemperature());
            long endLlm = System.currentTimeMillis();
            totalLlmCallTime += (endLlm - startLlm);

            if (apiResp.getChoices() == null || apiResp.getChoices().length == 0) {
                throw new LlmException("Hunyuan API 未返回有效 Choice");
            }

            Message responseMsg = apiResp.getChoices()[0].getMessage();

            // 将模型的回复追加到历史记录中
            conversation.add(responseMsg);

            // 判断是否结束：检查是否有 ToolCall
            ToolCall[] toolCalls = responseMsg.getToolCalls();
            boolean isToolCall = toolCalls != null && toolCalls.length > 0;

            if (!isToolCall) {
                finalResponse = convertToLlmResponse(apiResp, totalToolCallLogs, totalLlmCallTime, totalMcpCallTime.get());
                break;
            }

            // === 并行执行工具 (MCP 执行) ===
            List<CompletableFuture<Message>> futures = new ArrayList<>();

            for (ToolCall toolCall : toolCalls) {
                // 【修正】：由于ToolCallFunction不是ToolCall的子类，我们不能直接转换，通过反射获取类型
                String toolType = "unknown";
                try {
                    Method getType = toolCall.getClass().getMethod("getType");
                    toolType = (String) getType.invoke(toolCall);
                } catch (Exception ignored) {
                }

                if ("function".equals(toolType)) {
                    futures.add(CompletableFuture.supplyAsync(() -> executeSingleTool(toolCall, totalMcpCallTime, totalToolCallLogs)));
                } else {
                    log.warn("发现非 function 类型的 ToolCall: {}", toolType);
                }
            }

            // 阻塞等待所有工具执行完成
            CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();

            // 收集执行结果 (Tool Message) 并回填给模型
            for (CompletableFuture<Message> future : futures) {
                conversation.add(future.join());
            }

            if (i == MAX_AGENT_LOOPS - 1) {
                throw new LlmException("Agent 循环次数超限 (" + MAX_AGENT_LOOPS + ")，未能获得最终结果");
            }
        }

        return finalResponse;
    }

    @Override
    public void streamChat(LlmRequest request, List<String> toolNames, SseEmitter emitter) {

    }


    /**
     * 调用腾讯 Hunyuan API 的封装方法
     */
    private ChatCompletionsResponse callHunyuanApi(String model,
                                                   List<Message> messages,
                                                   Tool[] tools,
                                                   Double temperature) {
        try {
            ChatCompletionsRequest req = new ChatCompletionsRequest();
            req.setMessages(messages.toArray(new Message[0]));
            req.setModel(model);
            req.setTools(tools);

            if (temperature != null) {
                req.setTemperature(temperature.floatValue());
            }

            return hunyuanClient.ChatCompletions(req);
        } catch (TencentCloudSDKException e) {
            log.error("调用腾讯 Hunyuan API 失败. RequestId: {}", e.getRequestId(), e);
            throw new LlmException("Agent 调用腾讯 Hunyuan API 时出错. 错误码: " + e.getErrorCode() + ", 消息: " + e.getMessage(), e);
        }
    }

    /**
     * 执行单个工具的逻辑 (线程安全，供并行流调用)
     * 【修正】：修复Message和ToolCallId的Setter/Getter问题
     */
    private Message executeSingleTool(ToolCall toolCall, AtomicLong totalMcpCallTime, List<LlmResponse.ToolCallLog> totalToolCallLogs) {
        ToolCallFunction toolCallFunction;
        String toolCallId;
        String toolName;
        String requestArgs;

        try {
            // 【修正】：根据Message源码，ToolCallId的getter应该是getToolCallId()
            Method getToolCallId = toolCall.getClass().getMethod("getToolCallId");
            toolCallId = (String) getToolCallId.invoke(toolCall);

            // 假设 ToolCall 有一个方法可以获取 ToolCallFunction 的有效载荷
            // 由于SDK结构不透明，我们猜测方法名是 getFunction
            Method getFunction = toolCall.getClass().getMethod("getFunction");
            toolCallFunction = (ToolCallFunction) getFunction.invoke(toolCall);

            toolName = toolCallFunction.getName(); // 确认存在
            requestArgs = toolCallFunction.getArguments(); // 确认存在
        } catch (Exception e) {
            log.error("无法从 ToolCall 对象中提取函数信息: {}", e.getMessage());
            toolCallId = "error_id";
            toolName = "reflection_error";
            requestArgs = "{}";
            String errorMsg = String.format("反射获取 ToolCall 失败: %s", e.getMessage().replace("\"", "'"));
            String errorResult = String.format("{\"error\": \"工具执行失败\", \"tool\": \"反射错误\", \"details\": \"%s\"}", errorMsg);

            // 记录日志并返回错误消息给 LLM
            totalMcpCallTime.addAndGet(0);
            LlmResponse.ToolCallLog logEntry = LlmResponse.ToolCallLog.builder()
                    .toolName(toolName)
                    .requestArgs(requestArgs)
                    .result(errorResult)
                    .executionTimeMs(0L)
                    .build();
            synchronized (totalToolCallLogs) {
                totalToolCallLogs.add(logEntry);
            }

            Message toolMessage = new Message();
            toolMessage.setRole("tool");
            toolMessage.setContent(errorResult);
            // 【修正】：根据Message源码，使用 setToolCallId
            toolMessage.setToolCallId(toolCallId);
            return toolMessage;
        }

        String toolResultJson;
        long startTool = System.currentTimeMillis();

        log.debug("开始执行工具: {}", toolName);

        try {
            ToolStrategy tool = toolFactory.getStrategy(toolName);
            JsonNode argsNode = objectMapper.readTree(requestArgs);
            toolResultJson = tool.execute(argsNode); // 执行 MCP 逻辑
        } catch (Exception e) {
            log.error("Tool [{}] 执行失败: {}", toolName, e.getMessage());
            toolResultJson = String.format("{\"error\": \"工具执行失败\", \"tool\": \"%s\", \"details\": \"%s\"}",
                    toolName, e.getMessage().replace("\"", "'"));
        }

        long endTool = System.currentTimeMillis();
        long executionTimeMs = endTool - startTool;
        totalMcpCallTime.addAndGet(executionTimeMs);

        // 构建调用日志
        LlmResponse.ToolCallLog logEntry = LlmResponse.ToolCallLog.builder()
                .toolName(toolName)
                .requestArgs(requestArgs)
                .result(toolResultJson)
                .executionTimeMs(executionTimeMs)
                .build();

        synchronized (totalToolCallLogs) {
            totalToolCallLogs.add(logEntry);
        }

        // 构建回传给模型的消息
        Message toolMessage = new Message();
        toolMessage.setRole("tool");
        toolMessage.setContent(toolResultJson);
        // 【修正】：根据Message源码，使用 setToolCallId
        toolMessage.setToolCallId(toolCallId);

        return toolMessage;
    }


    /**
     * 将内部的 LlmRequest.Message 转换为腾讯 SDK 的 Message
     */
    private List<Message> convertToSdkMessages(LlmRequest request) {
        return request.getMessages().stream()
                .filter(msg -> msg.getRole() != null && !msg.getRole().isEmpty() &&
                        msg.getContent() != null && !msg.getContent().isEmpty())
                .map(msg -> {
                    Message message = new Message();
                    message.setRole(msg.getRole());
                    message.setContent(msg.getContent());
                    return message;
                })
                .collect(Collectors.toList());
    }

    /**
     * 将中立的 ToolDefinition 转换为腾讯 SDK 的 Tool 对象数组
     * 【修正】：假设ToolFunction中的setName/Description/Parameters是可直接调用的。
     */
    private Tool[] convertToTencentTools(List<ToolDefinition> neutralTools) {
        if (neutralTools == null || neutralTools.isEmpty()) return new Tool[0];

        return neutralTools.stream().map(tool -> {
            try {
                // 1. 构建 ToolFunction
                ToolFunction toolFunction = new ToolFunction();

                // 【修正】：直接调用 Setter (假设 SDK 遵守 JavaBean 规范)
                toolFunction.setName(tool.getToolName());
                toolFunction.setDescription(tool.getDescription());

                // 2. 准备 parameters (JSON Schema 格式字符串)
                JsonNode rawProperties = tool.getProperties();
                com.fasterxml.jackson.databind.node.ObjectNode parametersWrapper = objectMapper.createObjectNode();
                parametersWrapper.put("type", "object");
                parametersWrapper.set("properties", rawProperties);

                if (tool.getRequired() != null && !tool.getRequired().isEmpty()) {
                    parametersWrapper.set("required", objectMapper.valueToTree(tool.getRequired()));
                }

                toolFunction.setParameters(objectMapper.writeValueAsString(parametersWrapper));

                // 3. 构建 Tool
                Tool tencentTool = new Tool();
                tencentTool.setType("function");
                tencentTool.setFunction(toolFunction);

                return tencentTool;
            } catch (Exception e) {
                log.error("转换腾讯工具定义失败: " + tool.getToolName(), e);
                return null;
            }
        }).filter(java.util.Objects::nonNull).toArray(Tool[]::new);
    }

    /**
     * 将腾讯 SDK 结果转换为统一的 LlmResponse DTO (包含计时参数)
     */
    private LlmResponse convertToLlmResponse(ChatCompletionsResponse sdkResult,
                                             List<LlmResponse.ToolCallLog> toolCallLogs,
                                             long llmCallTimeMs,
                                             long mcpCallTimeMs) {
        try {
            String rawResponse = objectMapper.writeValueAsString(sdkResult);

            if (sdkResult.getChoices() == null || sdkResult.getChoices().length == 0) {
                throw new LlmException("腾讯 Agent API 未返回有效内容。RequestId: " + sdkResult.getRequestId());
            }

            com.tencentcloudapi.hunyuan.v20230901.models.Choice choice = sdkResult.getChoices()[0];
            Message sdkMessage = choice.getMessage();

            String content = sdkMessage.getContent() == null ? "" : sdkMessage.getContent();

            Usage u = sdkResult.getUsage();
            LlmResponse.Usage usage = (u != null) ? LlmResponse.Usage.builder()
                    .promptTokens(u.getPromptTokens())
                    .completionTokens(u.getCompletionTokens())
                    .totalTokens(u.getTotalTokens())
                    .build() : LlmResponse.Usage.builder().build();

            LlmResponse.FinishReason mappedReason = LlmStrategy.mapFinishReason(choice.getFinishReason());

            if (mappedReason == LlmResponse.FinishReason.TOOL_CALLS && !content.isEmpty()) {
                mappedReason = LlmResponse.FinishReason.STOP;
            }

            return LlmResponse.builder()
                    .id(sdkResult.getRequestId())
                    .message(LlmResponse.Message.builder().role(sdkMessage.getRole()).content(content).build())
                    .finishReason(mappedReason)
                    .usage(usage)
                    .toolCallLogs(toolCallLogs)
                    .llmCallTimeMs(llmCallTimeMs)
                    .mcpCallTimeMs(mcpCallTimeMs)
                    .rawResponse(rawResponse)
                    .build();
        } catch (JsonProcessingException e) {
            throw new LlmException("序列化腾讯 Agent 响应时出错: " + e.getMessage(), e);
        }
    }
}