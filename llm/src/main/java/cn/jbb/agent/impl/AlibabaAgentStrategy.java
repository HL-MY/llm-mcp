package cn.jbb.agent.impl;

import cn.jbb.agent.AgentStrategy;
import cn.jbb.core.LlmRequest;
import cn.jbb.core.LlmResponse;
import cn.jbb.core.LlmVendor;
import cn.jbb.exception.LlmException;
import cn.jbb.factory.ToolStrategyFactory;
import cn.jbb.strategy.LlmStrategy;
import cn.jbb.tools.ToolDefinition;
import cn.jbb.tools.ToolStrategy;
import com.alibaba.dashscope.aigc.generation.Generation;
import com.alibaba.dashscope.aigc.generation.GenerationParam;
import com.alibaba.dashscope.aigc.generation.GenerationResult;
import com.alibaba.dashscope.common.Message;
import com.alibaba.dashscope.common.Role;
import com.alibaba.dashscope.tools.*;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import lombok.AllArgsConstructor;
import lombok.Data;
import okhttp3.OkHttpClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.util.CollectionUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

/**
 * Agent 策略实现: 阿里 Qwen Agent
 * <p>
 * 优化点：
 * 1. 统一使用 Jackson 处理 JSON，移除业务层 Gson 依赖。
 * 2. 实现 Tool 并行执行 (Parallel Tool Execution)，提升多工具调用时的性能。
 */
public class AlibabaAgentStrategy implements AgentStrategy {

    private static final Logger log = LoggerFactory.getLogger(AlibabaAgentStrategy.class);

    // 总结阶段的最大重试次数 (应对模型偶尔返回空内容的情况)
    private static final int MAX_SUMMARIZATION_RETRY = 2;

    private final OkHttpClient okHttpClient;
    private final ToolStrategyFactory toolFactory;
    private final ObjectMapper objectMapper;
    private final Generation generation;

    public AlibabaAgentStrategy(OkHttpClient okHttpClient,
                                ToolStrategyFactory toolFactory,
                                ObjectMapper objectMapper,
                                Generation generation) {
        this.okHttpClient = okHttpClient;
        this.toolFactory = toolFactory;
        this.objectMapper = objectMapper;
        this.generation = generation;
    }

    @Override
    public LlmVendor getVendorName() {
        return LlmVendor.ALIBABA;
    }

    @Override
    public LlmResponse chatWithTools(LlmRequest request, List<String> toolNames) {
        log.debug("Alibaba Agent 开始处理, 工具数: {}", toolNames != null ? toolNames.size() : 0);

        // 1. 准备工具定义
        List<ToolDefinition> neutralTools = toolFactory.getSpecificToolDefinitions(toolNames);
        List<ToolBase> alibabaTools = convertToAlibabaTools(neutralTools);

        // 2. 准备对话历史
        List<Message> history = convertToSdkMessages(request);

        // === 第一步：调用大模型进行规划 (Planning) ===
        GenerationParam param1 = GenerationParam.builder()
                .model(request.getModel())
                .messages(history)
                .tools(alibabaTools)
                .resultFormat(GenerationParam.ResultFormat.MESSAGE)
                .build();

        GenerationResult result1 = callQwenWithSdk(param1);
        Message firstResponse = result1.getOutput().getChoices().get(0).getMessage();
        history.add(firstResponse);

        // 如果模型没有发起工具调用，直接返回结果
        if (firstResponse.getToolCalls() == null || firstResponse.getToolCalls().isEmpty()) {
            return convertToLlmResponse(result1, null);
        }

        log.info("Qwen 决定调用 {} 个工具 (开始并行执行)", firstResponse.getToolCalls().size());

        // 获取用户最后的问题，用于智能过滤上下文
        String lastUserQuery = getLastUserQuery(request);

        // === 第二步：并行执行工具 (Parallel Execution) ===
        List<CompletableFuture<ToolExecutionResult>> futures = firstResponse.getToolCalls().stream()
                .filter(toolCall -> toolCall instanceof ToolCallFunction)
                .map(toolCallBase -> {
                    ToolCallFunction toolCall = (ToolCallFunction) toolCallBase;
                    // 将每个工具调用包装成一个异步任务
                    return CompletableFuture.supplyAsync(() -> executeSingleTool(toolCall, lastUserQuery));
                })
                .collect(Collectors.toList());

        // 阻塞等待所有工具执行完成 (耗时取决于最慢的那个工具)
        CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();

        // 收集执行结果
        List<LlmResponse.ToolCallLog> toolCallLogs = new ArrayList<>();
        for (CompletableFuture<ToolExecutionResult> future : futures) {
            try {
                ToolExecutionResult result = future.join();
                if (result != null) {
                    toolCallLogs.add(result.getToolCallLog());
                    history.add(result.getToolMessage());
                }
            } catch (Exception e) {
                log.error("获取并发工具结果时发生异常", e);
            }
        }

        // === 第三步：将工具结果回传给模型进行总结 (Summarization) ===
        GenerationParam param2 = GenerationParam.builder()
                .model(request.getModel())
                .messages(history)
                .tools(alibabaTools)
                .resultFormat(GenerationParam.ResultFormat.MESSAGE)
                .build();

        GenerationResult finalResult = null;
        // 增加简单的重试机制，防止模型在收到大量工具结果后偶尔“罢工”返回空
        for (int attempt = 1; attempt <= MAX_SUMMARIZATION_RETRY; attempt++) {
            finalResult = callQwenWithSdk(param2);
            LlmResponse resp = convertToLlmResponse(finalResult, toolCallLogs);

            boolean isStrike = (resp.getMessage().getContent() == null || resp.getMessage().getContent().isEmpty())
                    && resp.getFinishReason() == LlmResponse.FinishReason.STOP;

            if (!isStrike) {
                break; // 结果正常，跳出重试
            }

            if (attempt < MAX_SUMMARIZATION_RETRY) {
                log.warn("Agent 总结返回为空，正在进行第 {} 次重试...", attempt);
                try { Thread.sleep(500); } catch (InterruptedException ignored) {}
            }
        }

        return convertToLlmResponse(finalResult, toolCallLogs);
    }

    /**
     * 执行单个工具的逻辑 (线程安全，供并行流调用)
     */
    private ToolExecutionResult executeSingleTool(ToolCallFunction toolCall, String lastUserQuery) {
        String toolName = toolCall.getFunction().getName();
        String requestArgs = toolCall.getFunction().getArguments();
        String toolResultJson;
        String logPrefix = "[" + Thread.currentThread().getName() + "]";

        log.debug("{} 开始执行工具: {}", logPrefix, toolName);

        try {
            ToolStrategy tool = toolFactory.getStrategy(toolName);
            // 使用 Jackson 解析参数字符串
            JsonNode argsNode = objectMapper.readTree(requestArgs);
            toolResultJson = tool.execute(argsNode);
        } catch (Exception e) {
            log.error("{} Tool [{}] 执行失败: {}", logPrefix, toolName, e.getMessage());
            toolResultJson = "{\"error\": \"工具执行失败: " + e.getMessage() + "\"}";
        }

        // 智能过滤 (针对天气等特定场景优化 Token)
        String finalToolResult = toolResultJson;
        if ("WeatherTool".equals(toolName) && requestArgs.contains("3d")) {
            finalToolResult = filterWeatherForecast(toolResultJson, lastUserQuery);
        }

        // 构建调用日志 (用于前端展示 MCP 过程)
        LlmResponse.ToolCallLog logEntry = LlmResponse.ToolCallLog.builder()
                .toolName(toolName)
                .requestArgs(requestArgs)
                .result(finalToolResult)
                .build();

        // 构建回传给模型的消息
        Message toolMessage = Message.builder()
                .role(Role.TOOL.getValue())
                .toolCallId(toolCall.getId())
                .content(finalToolResult)
                .build();

        return new ToolExecutionResult(logEntry, toolMessage);
    }

    /**
     * 智能过滤天气预报数据 (使用 Jackson)
     * 防止一次性返回过多无关日期的数据浪费 Token
     */
    private String filterWeatherForecast(String jsonResult, String userQuery) {
        try {
            if (jsonResult == null || jsonResult.contains("{\"error\"")) return jsonResult;

            JsonNode root = objectMapper.readTree(jsonResult);
            if (!root.isArray() || root.isEmpty()) return jsonResult;

            int targetIndex = -1;
            if (userQuery.contains("明天") && !userQuery.contains("后天")) targetIndex = 1;
            else if (userQuery.contains("后天")) targetIndex = 2;
            else if (userQuery.contains("今天")) targetIndex = 0;

            if (targetIndex != -1 && root.size() > targetIndex) {
                JsonNode targetData = root.get(targetIndex);
                // 将单条数据重新包装为数组返回，保持格式一致性
                ArrayNode newArray = objectMapper.createArrayNode();
                newArray.add(targetData);
                return objectMapper.writeValueAsString(newArray);
            }
            return jsonResult;
        } catch (Exception e) {
            log.warn("智能过滤解析失败，降级返回原始数据", e);
            return jsonResult;
        }
    }

    /**
     * 将中立的 ToolDefinition 转换为阿里 SDK 的 ToolBase 对象
     * 注意：阿里 SDK 内部强依赖 Gson 的 JsonObject 作为 Schema 描述
     */
    private List<ToolBase> convertToAlibabaTools(List<ToolDefinition> neutralTools) {
        if (neutralTools == null) return Collections.emptyList();

        return neutralTools.stream().map(tool -> {
            try {
                // 将 Jackson 的 JsonNode 转换为 JSON 字符串
                String jsonSchema = tool.getProperties().toString();

                // 使用 SDK 内部依赖的 Gson 解析为 com.google.gson.JsonObject
                // 这是适配 SDK 必须的一步，不代表业务逻辑依赖 Gson
                com.google.gson.JsonObject gsonProps = com.google.gson.JsonParser.parseString(jsonSchema).getAsJsonObject();

                FunctionDefinition func = FunctionDefinition.builder()
                        .name(tool.getToolName())
                        .description(tool.getDescription())
                        .parameters(gsonProps)
                        .build();

                return (ToolBase) ToolFunction.builder()
                        .function(func)
                        .build();
            } catch (Exception e) {
                log.error("转换工具定义失败: " + tool.getToolName(), e);
                return null;
            }
        }).filter(java.util.Objects::nonNull).collect(Collectors.toList());
    }

    // --- 辅助方法 ---

    private GenerationResult callQwenWithSdk(GenerationParam param) {
        try {
            return generation.call(param);
        } catch (Exception e) {
            throw new LlmException("Agent 调用阿里 Qwen API 时出错: " + e.getMessage(), e);
        }
    }

    private List<Message> convertToSdkMessages(LlmRequest request) {
        return request.getMessages().stream()
                .filter(msg -> msg.getRole() != null && !msg.getRole().isEmpty() &&
                        msg.getContent() != null && !msg.getContent().isEmpty())
                .map(msg -> Message.builder()
                        .role(msg.getRole())
                        .content(msg.getContent())
                        .build())
                .collect(Collectors.toList());
    }

    private String getLastUserQuery(LlmRequest request) {
        return request.getMessages().stream()
                .filter(msg -> "user".equals(msg.getRole()))
                .reduce((first, second) -> second)
                .map(LlmRequest.Message::getContent)
                .orElse("");
    }

    private LlmResponse convertToLlmResponse(GenerationResult sdkResult, List<LlmResponse.ToolCallLog> toolCallLogs) {
        try {
            String rawResponse = objectMapper.writeValueAsString(sdkResult);

            if (sdkResult.getOutput() == null || CollectionUtils.isEmpty(sdkResult.getOutput().getChoices())) {
                throw new LlmException("阿里 Agent API未返回有效内容。RequestId: " + sdkResult.getRequestId());
            }

            var choice = sdkResult.getOutput().getChoices().get(0);
            Message sdkMessage = choice.getMessage();

            // 处理内容为空的特殊情况
            if (sdkMessage == null) {
                return LlmResponse.builder()
                        .id(sdkResult.getRequestId())
                        .message(LlmResponse.Message.builder().role(Role.ASSISTANT.getValue()).content("").build())
                        .finishReason(LlmStrategy.mapFinishReason(choice.getFinishReason()))
                        .usage(LlmResponse.Usage.builder().build())
                        .toolCallLogs(toolCallLogs)
                        .rawResponse(rawResponse)
                        .build();
            }

            String content = sdkMessage.getContent() == null ? "" : sdkMessage.getContent();

            LlmResponse.Usage usage = Optional.ofNullable(sdkResult.getUsage())
                    .map(u -> LlmResponse.Usage.builder()
                            .promptTokens(Long.valueOf(u.getInputTokens()))
                            .completionTokens(Long.valueOf(u.getOutputTokens()))
                            .totalTokens(Long.valueOf(u.getInputTokens() + u.getOutputTokens()))
                            .build())
                    .orElse(LlmResponse.Usage.builder().build());

            return LlmResponse.builder()
                    .id(sdkResult.getRequestId())
                    .message(LlmResponse.Message.builder().role(sdkMessage.getRole()).content(content).build())
                    .finishReason(LlmStrategy.mapFinishReason(choice.getFinishReason()))
                    .usage(usage)
                    .toolCallLogs(toolCallLogs)
                    .rawResponse(rawResponse)
                    .build();
        } catch (JsonProcessingException e) {
            throw new LlmException("序列化阿里 Agent 响应时出错: " + e.getMessage(), e);
        }
    }

    // --- 内部类：封装并行执行结果 ---
    @Data
    @AllArgsConstructor
    private static class ToolExecutionResult {
        private LlmResponse.ToolCallLog toolCallLog;
        private Message toolMessage;
    }
}