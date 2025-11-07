package cn.jbb.agent.impl;

import cn.jbb.agent.AgentStrategy;
import cn.jbb.core.LlmRequest;
import cn.jbb.core.LlmResponse;
import cn.jbb.core.LlmVendor;
import cn.jbb.exception.LlmException;
import cn.jbb.factory.ToolStrategyFactory;
import cn.jbb.strategy.LlmStrategy;
import cn.jbb.tools.ToolStrategy;
import com.alibaba.dashscope.aigc.generation.Generation;
import com.alibaba.dashscope.aigc.generation.GenerationParam;
import com.alibaba.dashscope.aigc.generation.GenerationResult;
import com.alibaba.dashscope.common.Message;
import com.alibaba.dashscope.common.Role;
import com.alibaba.dashscope.tools.ToolBase;
import com.alibaba.dashscope.tools.ToolCallBase;
import com.alibaba.dashscope.tools.ToolCallFunction;
import com.alibaba.dashscope.utils.JsonUtils;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import okhttp3.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
// 移除了 @Autowired
// 移除了 @ConditionalOnBean
// 移除了 @Component
import org.springframework.util.CollectionUtils;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * Agent 策略实现 1: 阿里 Agent
 * (已修正所有 SDK 2.18.2 的 Tool/ToolCall 错误)
 * (已移除 @Component 和 @ConditionalOnBean 注解，交由 LlmConfiguration 管理)
 *
 * @author hull
 * @since 2025/11/04
 */
// 【修复 1】: 移除 @Component
// 【修复 2】: 移除 @ConditionalOnBean
public class AlibabaAgentStrategy implements AgentStrategy {

    private static final Logger log = LoggerFactory.getLogger(AlibabaAgentStrategy.class);
    
    // 阿里云DashScope API端点
    private static final String DASHSCOPE_API_ENDPOINT = "https://dashscope.aliyuncs.com/api/v1/services/aigc/text-generation/generation";

    private final OkHttpClient okHttpClient;
    private final ToolStrategyFactory toolFactory;
    private final ObjectMapper objectMapper;
    private final Gson gson = new Gson();
    private final Generation generation; // 添加Generation实例

    // 【修复 3】: 移除 @Autowired
    public AlibabaAgentStrategy(OkHttpClient okHttpClient, ToolStrategyFactory toolFactory, ObjectMapper objectMapper, Generation generation) {
        if (okHttpClient == null) {
            throw new IllegalStateException("OkHttpClient is required");
        }
        if (toolFactory == null) {
            throw new IllegalStateException("ToolStrategyFactory is required");
        }
        this.okHttpClient = okHttpClient.newBuilder()
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(120, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .build();
        this.toolFactory = toolFactory;
        this.objectMapper = objectMapper;
        this.generation = generation; // 初始化Generation实例
    }

    @Override
    public LlmVendor getVendorName() {
        return LlmVendor.ALIBABA;
    }

    @Override
    public LlmResponse chatWithTools(LlmRequest request, List<String> toolNames) {
        log.debug("Alibaba Agent 开始处理... 允许的工具: {}", toolNames);

        // === 1. 按需获取工具 (现在返回 List<ToolBase>) ===
        List<ToolBase> availableTools = toolFactory.getSpecificToolDefinitions(toolNames);

        if (availableTools.isEmpty()) {
            log.debug("本次调用未指定工具，将执行正常对话。");
        }

        // === 2. 构建第1轮请求：让 Qwen 规划 ===
        List<Message> history = convertToSdkMessages(request);

        GenerationParam param1 = GenerationParam.builder()
                .model(request.getModel())
                .messages(history)
                .tools(availableTools)
                .resultFormat(GenerationParam.ResultFormat.MESSAGE)
                .build();

        log.debug("Agent 第一次调用 Qwen (规划)... Model: {}", request.getModel());
        GenerationResult result1 = callQwenWithSdk(param1); // 使用SDK方式调用
        Message firstResponse = result1.getOutput().getChoices().get(0).getMessage();
        history.add(firstResponse);

        // === 3. 检查 Qwen 是否决定调用工具 ===
        if (firstResponse.getToolCalls() == null || firstResponse.getToolCalls().isEmpty()) {
            log.debug("Qwen 无需工具，直接回答。");
            return convertToLlmResponse(result1);
        }

        log.debug("Qwen 决定调用 {} 个工具...", firstResponse.getToolCalls().size());

        // === 4. Qwen 决定调用工具 (串行) ===
        for (ToolCallBase toolCallBase : firstResponse.getToolCalls()) {

            if (!(toolCallBase instanceof ToolCallFunction)) {
                log.warn("跳过不支持的 ToolCall 类型: {}", toolCallBase.getClass().getName());
                continue;
            }
            ToolCallFunction toolCall = (ToolCallFunction) toolCallBase;

            String toolName = toolCall.getFunction().getName();
            log.debug("Qwen 请求调用工具: {}", toolName);

            // === 5. 【调用工具层】 ===
            ToolStrategy tool = toolFactory.getStrategy(toolName);
            JsonObject arguments = gson.fromJson(toolCall.getFunction().getArguments(), JsonObject.class);
            String toolResult = tool.execute(arguments);

            // === 6. 构建工具结果消息 ===
            Message toolMessage = Message.builder()
                    .role(Role.TOOL.getValue())
                    .toolCallId(toolCall.getId())
                    .content(toolResult)
                    .build();
            history.add(toolMessage);
        }

        // === 7. 构建第2轮请求：把所有工具结果给 Qwen 总结 ===
        GenerationParam param2 = GenerationParam.builder()
                .model(request.getModel())
                .messages(history)
                .tools(availableTools)
                .resultFormat(GenerationParam.ResultFormat.MESSAGE)
                .build();

        log.debug("Agent 第二次调用 Qwen (总结)...");
        GenerationResult finalResult = callQwenWithSdk(param2); // 使用SDK方式调用

        // === 8. 返回最终答案 ===
        return convertToLlmResponse(finalResult);
    }

    // --- 辅助方法 (无需修改) ---

    // 使用SDK方式调用Qwen，避免Gson和Jackson的兼容性问题
    private GenerationResult callQwenWithSdk(GenerationParam param) {
        try {
            return generation.call(param);
        } catch (Exception e) {
            throw new LlmException("Agent 调用阿里 Qwen API 时出错: " + e.getMessage(), e);
        }
    }

    private List<Message> convertToSdkMessages(LlmRequest request) {
        return request.getMessages().stream()
                .map(msg -> Message.builder()
                        .role(msg.getRole())
                        .content(msg.getContent())
                        .build())
                .collect(Collectors.toList());
    }

    private LlmResponse convertToLlmResponse(GenerationResult sdkResult) {
        try {
            String rawResponse = objectMapper.writeValueAsString(sdkResult);

            if (sdkResult.getOutput() == null || CollectionUtils.isEmpty(sdkResult.getOutput().getChoices())) {
                throw new LlmException("阿里 Agent API未返回有效内容。RequestId: " + sdkResult.getRequestId());
            }

            com.alibaba.dashscope.aigc.generation.GenerationOutput.Choice choice = sdkResult.getOutput().getChoices().get(0);
            Message sdkMessage = choice.getMessage();

            LlmResponse.Message message = LlmResponse.Message.builder()
                    .role(sdkMessage.getRole())
                    .content(sdkMessage.getContent())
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
                    .rawResponse(rawResponse)
                    .build();
        } catch (JsonProcessingException e) {
            throw new LlmException("序列化阿里 Agent 响应时出错: " + e.getMessage(), e);
        }
    }
}