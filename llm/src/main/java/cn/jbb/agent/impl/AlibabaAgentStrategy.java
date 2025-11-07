package cn.jbb.agent.impl;

import cn.jbb.agent.AgentStrategy;
import cn.jbb.core.LlmRequest;
import cn.jbb.core.LlmResponse;
import cn.jbb.core.LlmVendor;
import cn.jbb.exception.LlmException;
import cn.jbb.factory.ToolStrategyFactory;
import cn.jbb.strategy.LlmStrategy;
import cn.jbb.tools.ToolStrategy;
import cn.jbb.tools.ToolDefinition;
import com.alibaba.dashscope.aigc.generation.Generation;
import com.alibaba.dashscope.aigc.generation.GenerationParam;
import com.alibaba.dashscope.aigc.generation.GenerationResult;
import com.alibaba.dashscope.common.Message;
import com.alibaba.dashscope.common.Role;
import com.alibaba.dashscope.tools.FunctionDefinition;
import com.alibaba.dashscope.tools.ToolBase;
import com.alibaba.dashscope.tools.ToolCallBase;
import com.alibaba.dashscope.tools.ToolCallFunction;
import com.alibaba.dashscope.tools.ToolFunction;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.gson.Gson;
import com.google.gson.JsonElement; // 【优化 1】: 导入
import com.google.gson.JsonObject; // 【优化 1】: 导入
import okhttp3.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.util.CollectionUtils;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * Agent 策略实现 1: 阿里 Agent (已解耦并实现翻译官模式)
 * (此类由 LlmConfiguration 中的 @Bean 方法创建)
 */
public class AlibabaAgentStrategy implements AgentStrategy {

    private static final Logger log = LoggerFactory.getLogger(AlibabaAgentStrategy.class);

    // 【优化 2】: 定义重试次数
    private static final int MAX_SUMMARIZATION_RETRY = 2; // 总共尝试2次 (1次 + 1次重试)

    private final OkHttpClient okHttpClient;
    private final ToolStrategyFactory toolFactory;
    private final ObjectMapper objectMapper;
    private final Gson gson = new Gson();
    private final Generation generation;

    public AlibabaAgentStrategy(OkHttpClient okHttpClient,
                                ToolStrategyFactory toolFactory,
                                ObjectMapper objectMapper,
                                Generation generation) {

        if (okHttpClient == null) throw new IllegalStateException("OkHttpClient is required");
        if (toolFactory == null) throw new IllegalStateException("ToolStrategyFactory is required");
        if (objectMapper == null) throw new IllegalStateException("ObjectMapper is required");
        if (generation == null) throw new IllegalStateException("Generation is required");

        this.okHttpClient = okHttpClient.newBuilder()
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(120, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .build();
        this.toolFactory = toolFactory;
        this.objectMapper = objectMapper;
        this.generation = generation;
    }

    @Override
    public LlmVendor getVendorName() {
        return LlmVendor.ALIBABA;
    }

    /**
     * 【核心】: 编排 LLM 和 Tool 的聊天
     */
    @Override
    public LlmResponse chatWithTools(LlmRequest request, List<String> toolNames) {
        log.debug("Alibaba Agent 开始处理... 允许的工具: {}", toolNames);

        List<ToolDefinition> neutralTools = toolFactory.getSpecificToolDefinitions(toolNames);
        List<ToolBase> alibabaTools = convertToAlibabaTools(neutralTools);

        if (alibabaTools.isEmpty()) {
            log.debug("本次调用未指定工具，将执行正常对话。");
        }

        // history 中已包含来自前端的 "规划+总结" System 提示
        List<Message> history = convertToSdkMessages(request);

        GenerationParam param1 = GenerationParam.builder()
                .model(request.getModel())
                .messages(history)
                .tools(alibabaTools)
                .resultFormat(GenerationParam.ResultFormat.MESSAGE)
                .build();

        log.debug("Agent 第一次调用 Qwen (规划)... Model: {}", request.getModel());
        GenerationResult result1 = callQwenWithSdk(param1);
        Message firstResponse = result1.getOutput().getChoices().get(0).getMessage();
        history.add(firstResponse);

        // === 4. 检查 Qwen 是否决定调用工具 ===
        if (firstResponse.getToolCalls() == null || firstResponse.getToolCalls().isEmpty()) {
            log.debug("Qwen 无需工具，直接回答。");
            return convertToLlmResponse(result1, null);
        }

        log.debug("Qwen 决定调用 {} 个工具...", firstResponse.getToolCalls().size());

        // 【优化 1】: 获取最后一句用户提问, 用于辅助智能过滤
        String lastUserQuery = getLastUserQuery(request);

        List<LlmResponse.ToolCallLog> toolCallLogs = new ArrayList<>();

        // === 5. Qwen 决定调用工具 (串行) ===
        for (ToolCallBase toolCallBase : firstResponse.getToolCalls()) {

            if (!(toolCallBase instanceof ToolCallFunction)) {
                log.warn("跳过不支持的 ToolCall 类型: {}", toolCallBase.getClass().getName());
                continue;
            }
            ToolCallFunction toolCall = (ToolCallFunction) toolCallBase;

            String toolName = toolCall.getFunction().getName();
            String requestArgs = toolCall.getFunction().getArguments();
            String toolResultJson;

            log.debug("Qwen 请求调用工具: {}", toolName);

            try {
                ToolStrategy tool = toolFactory.getStrategy(toolName);
                JsonObject arguments = gson.fromJson(requestArgs, JsonObject.class);
                toolResultJson = tool.execute(arguments);

            } catch (Exception e) {
                log.error("Tool [{}] 执行失败: {}", toolName, e.getMessage(), e);
                toolResultJson = "{\"error\": \"工具执行失败\", \"message\": \"" + e.getMessage() + "\"}";
            }

            // 【优化 1】: "智能 MCP" - 在 Java 端过滤数据, 防止 LLM 答错
            String finalToolResult;
            if ("WeatherTool".equals(toolName) && requestArgs.contains("3d")) {
                log.debug("智能 MCP: 检测到 WeatherTool (3d) 调用, 尝试根据用户查询 [{}] 过滤数据...", lastUserQuery);
                finalToolResult = filterWeatherForecast(toolResultJson, lastUserQuery);
            } else {
                finalToolResult = toolResultJson;
            }

            toolCallLogs.add(LlmResponse.ToolCallLog.builder()
                    .toolName(toolName)
                    .requestArgs(requestArgs)
                    .result(finalToolResult) // <-- 【优化 1】: 使用过滤后的结果
                    .build());

            Message toolMessage = Message.builder()
                    .role(Role.TOOL.getValue())
                    .toolCallId(toolCall.getId())
                    .content(finalToolResult) // <-- 【优化 1】: 使用过滤后的结果
                    .build();
            history.add(toolMessage);
        }

        // ... (移除动态注入的 System 提示的代码不变) ...

        // === 7. 构建第2轮请求：把所有工具结果给 Qwen 总结 ===
        GenerationParam param2 = GenerationParam.builder()
                .model(request.getModel())
                .messages(history)
                .tools(alibabaTools)
                .resultFormat(GenerationParam.ResultFormat.MESSAGE)
                .build();

        log.debug("Agent 第二次调用 Qwen (总结)...");

        // 【优化 2】: 实现"罢工"自动重试
        LlmResponse finalResponse = null;
        GenerationResult finalResult = null;

        for (int attempt = 1; attempt <= MAX_SUMMARIZATION_RETRY; attempt++) {
            finalResult = callQwenWithSdk(param2);
            finalResponse = convertToLlmResponse(finalResult, toolCallLogs);

            // 检查是否"罢工" (内容为空, 且不是因为工具调用而停止)
            boolean isStrike = (finalResponse.getMessage() == null ||
                    finalResponse.getMessage().getContent() == null ||
                    finalResponse.getMessage().getContent().isEmpty()) &&
                    finalResponse.getFinishReason() == LlmResponse.FinishReason.STOP;

            if (isStrike && attempt < MAX_SUMMARIZATION_RETRY) {
                log.warn("Agent 'strike' (empty content) detected on summarization. Attempt {}/{}. Retrying...",
                        attempt, MAX_SUMMARIZATION_RETRY);
                try {
                    // 等待 500ms 再重试
                    Thread.sleep(500);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            } else {
                // 成功, 或达到最大重试次数, 跳出循环
                break;
            }
        }

        // === 8. 返回最终答案，并附上 "工具日志" ===
        return finalResponse;
    }

    // --- 【优化 1】: 新增辅助方法 ---

    /**
     * 获取最后一次用户提问
     */
    private String getLastUserQuery(LlmRequest request) {
        return request.getMessages().stream()
                // 【修复 1】: "user" 应该是一个字符串字面量, 而不是静态常量
                .filter(msg -> "user".equals(msg.getRole()))
                // 寻找最后一个 (reduce)
                .reduce((first, second) -> second)
                .map(LlmRequest.Message::getContent)
                .orElse("");
    }

    /**
     * 【优化 1】: "智能 MCP" 核心
     * 过滤3天天气预报, 只返回 LLM 需要的数据
     */
    private String filterWeatherForecast(String jsonResult, String userQuery) {
        try {
            // 1. 如果工具返回错误, 直接透传
            if (jsonResult == null || jsonResult.contains("{\"error\"")) {
                log.warn("智能 MCP: 工具返回错误, 跳过过滤.");
                return jsonResult;
            }

            JsonElement root = gson.fromJson(jsonResult, JsonElement.class);
            if (!root.isJsonArray() || root.getAsJsonArray().isEmpty()) {
                log.warn("智能 MCP: 工具返回非数组或空数组, 跳过过滤.");
                return jsonResult;
            }

            // 2. 检查用户查询意图
            // 注意: "明天" 必须在 "后天" 之前检查
            int targetIndex = -1;
            if (userQuery.contains("明天") && !userQuery.contains("后天")) {
                targetIndex = 1; // "明天" 对应数组索引 1
                log.debug("智能 MCP: 检测到关键词 '明天', 目标索引 1");
            } else if (userQuery.contains("后天")) {
                targetIndex = 2; // "后天" 对应数组索引 2
                log.debug("智能 MCP: 检测到关键词 '后天', 目标索引 2");
            } else if (userQuery.contains("今天")) {
                targetIndex = 0; // "今天" 对应数组索引 0
                log.debug("智能 MCP: 检测到关键词 '今天', 目标索引 0");
            }

            // 3. 如果没匹配到 (比如用户只说 "查3天预报"), 返回完整数组
            if (targetIndex == -1) {
                log.debug("智能 MCP: 未检测到特定日期关键词, 返回完整数组.");
                return jsonResult;
            }

            // 4. 提取特定索引的数据
            if (root.getAsJsonArray().size() > targetIndex) {
                JsonObject targetData = root.getAsJsonArray().get(targetIndex).getAsJsonObject();
                String filteredJson = gson.toJson(targetData);
                log.info("智能 MCP: 成功过滤数据! 原始: {}... , 过滤后: {}", jsonResult.substring(0, 20), filteredJson);
                // 【重要】: 把单条数据也包装成数组, 否则 LLM 可能会混淆
                // return filteredJson;
                return "[" + filteredJson + "]"; // 返回 [ { "fxDate": "..." } ]
            } else {
                log.warn("智能 MCP: 目标索引 {} 超出数组范围, 返回完整数组.", targetIndex);
                return jsonResult;
            }

        } catch (Exception e) {
            log.error("智能 MCP: 过滤天气数据时发生异常: {}", e.getMessage(), e);
            // 发生异常时, 返回原始数据, 保证流程继续
            return jsonResult;
        }
    }


    // --- 辅助方法 (无修改) ---

    private List<ToolBase> convertToAlibabaTools(List<ToolDefinition> neutralTools) {
        if (neutralTools == null || neutralTools.isEmpty()) {
            return Collections.emptyList();
        }

        return neutralTools.stream()
                .map(neutralTool -> {
                    FunctionDefinition funcDef = FunctionDefinition.builder()
                            .name(neutralTool.getToolName())
                            .description(neutralTool.getDescription())
                            .parameters(neutralTool.getProperties())
                            .build();

                    return (ToolBase) ToolFunction.builder()
                            .function(funcDef)
                            .build();
                })
                .collect(Collectors.toList());
    }

    private GenerationResult callQwenWithSdk(GenerationParam param) {
        try {
            return generation.call(param);
        } catch (Exception e) {
            // 【修改】: 捕获SDK异常
            throw new LlmException("Agent 调用阿里 Qwen API 时出错: " + e.getMessage(), e);
        }
    }

    private List<Message> convertToSdkMessages(LlmRequest request) {
        // 【健壮性】: 过滤掉空的或无效的 Message
        return request.getMessages().stream()
                .filter(msg -> msg.getRole() != null && !msg.getRole().isEmpty() &&
                        msg.getContent() != null && !msg.getContent().isEmpty())
                .map(msg -> Message.builder()
                        .role(msg.getRole())
                        .content(msg.getContent())
                        .build())
                .collect(Collectors.toList());
    }

    private LlmResponse convertToLlmResponse(GenerationResult sdkResult, List<LlmResponse.ToolCallLog> toolCallLogs) {
        try {
            String rawResponse = objectMapper.writeValueAsString(sdkResult);

            if (sdkResult.getOutput() == null || CollectionUtils.isEmpty(sdkResult.getOutput().getChoices())) {
                throw new LlmException("阿里 Agent API未返回有效内容。RequestId: " + sdkResult.getRequestId());
            }

            com.alibaba.dashscope.aigc.generation.GenerationOutput.Choice choice = sdkResult.getOutput().getChoices().get(0);
            Message sdkMessage = choice.getMessage();

            // 【健 prowess】: 阿里可能返回空的 message（例如内容审核）
            if (sdkMessage == null) {
                log.warn("阿里 Agent API 返回了空的 Message。 FinishReason: {}", choice.getFinishReason());
                LlmResponse.Message emptyMessage = LlmResponse.Message.builder()
                        .role(Role.ASSISTANT.getValue())
                        // 【优化 2】: 此处不应返回 "过滤", 而是返回空, 由上层判断是否重试
                        .content("")
                        .build();

                return LlmResponse.builder()
                        .id(sdkResult.getRequestId())
                        .message(emptyMessage)
                        .finishReason(LlmStrategy.mapFinishReason(choice.getFinishReason()))
                        .usage(LlmResponse.Usage.builder().build())
                        .toolCallLogs(toolCallLogs)
                        .rawResponse(rawResponse)
                        .build();
            }

            // 确保即使 content 为空也返回有效消息，但不干扰工具调用场景
            String content = sdkMessage.getContent();
            if (content == null) {
                content = "";
            }

            LlmResponse.Message message = LlmResponse.Message.builder()
                    .role(sdkMessage.getRole())
                    .content(content)
                    .build();

            LlmResponse.Usage usage = Optional.ofNullable(sdkResult.getUsage())
                    .map(u -> LlmResponse.Usage.builder()
                            .promptTokens(Long.valueOf(u.getInputTokens()))
                            .completionTokens(Long.valueOf(u.getOutputTokens()))
                            .totalTokens(Long.valueOf(u.getInputTokens() + u.getOutputTokens()))
                            .build())
                    .orElse(LlmResponse.Usage.builder().build());

            LlmResponse.FinishReason reason = LlmStrategy.mapFinishReason(choice.getFinishReason());

            return LlmResponse.builder()
                    .id(sdkResult.getRequestId())
                    .message(message)
                    .finishReason(reason)
                    .usage(usage)
                    .toolCallLogs(toolCallLogs)
                    .rawResponse(rawResponse)
                    .build();
        } catch (JsonProcessingException e) {
            throw new LlmException("序列化阿里 Agent 响应时出错: " + e.getMessage(), e);
        }
    }
}