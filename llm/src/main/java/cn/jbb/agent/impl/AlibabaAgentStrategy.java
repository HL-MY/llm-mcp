package cn.jbb.agent.impl;

import cn.jbb.agent.AgentStrategy;
import cn.jbb.core.LlmRequest; //
import cn.jbb.core.LlmResponse; //
import cn.jbb.core.LlmVendor; //
import cn.jbb.exception.LlmException; //
import cn.jbb.factory.ToolStrategyFactory; //
import cn.jbb.strategy.LlmStrategy; //
import cn.jbb.tools.ToolStrategy; //
import com.alibaba.dashscope.aigc.generation.Generation; //
import com.alibaba.dashscope.aigc.generation.GenerationParam;
import com.alibaba.dashscope.aigc.generation.GenerationResult;
import com.alibaba.dashscope.common.Message;
import com.alibaba.dashscope.common.Role;
// 【修正 1】: 导入 ToolBase, ToolCallBase, ToolCallFunction
import com.alibaba.dashscope.tools.ToolBase;
import com.alibaba.dashscope.tools.ToolCallBase;
import com.alibaba.dashscope.tools.ToolCallFunction;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.stereotype.Component;
import org.springframework.util.CollectionUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Agent 策略实现 1: 阿里 Agent
 * (已修正所有 SDK 2.18.2 的 Tool/ToolCall 错误)
 *
 * @author hull
 * @since 2025/11/04
 */
@Component
@ConditionalOnBean({Generation.class, ToolStrategyFactory.class})
public class AlibabaAgentStrategy implements AgentStrategy {

    private static final Logger log = LoggerFactory.getLogger(AlibabaAgentStrategy.class);

    private final Generation generationClient;
    private final ToolStrategyFactory toolFactory;
    private final ObjectMapper objectMapper;
    private final Gson gson = new Gson();

    @Autowired
    public AlibabaAgentStrategy(Generation generationClient, ToolStrategyFactory toolFactory, ObjectMapper objectMapper) {
        if (generationClient == null) {
            throw new IllegalStateException("Generation client is required");
        }
        if (toolFactory == null) {
            throw new IllegalStateException("ToolStrategyFactory is required");
        }
        this.generationClient = generationClient;
        this.toolFactory = toolFactory;
        this.objectMapper = objectMapper;
    }

    @Override
    public LlmVendor getVendorName() {
        return LlmVendor.ALIBABA; //
    }

    @Override
    public LlmResponse chatWithTools(LlmRequest request, List<String> toolNames) {
        log.debug("Alibaba Agent 开始处理... 允许的工具: {}", toolNames);

        // === 1. 【修正 2】: 按需获取工具 (现在返回 List<ToolBase>) ===
        List<ToolBase> availableTools = toolFactory.getSpecificToolDefinitions(toolNames);

        if (availableTools.isEmpty()) {
            log.debug("本次调用未指定工具，将执行正常对话。");
        }

        // === 2. 构建第1轮请求：让 Qwen 规划 ===
        List<Message> history = convertToSdkMessages(request);

        GenerationParam param1 = GenerationParam.builder()
                .model(request.getModel())
                .messages(history)
                // 【修正 3】: 传入 List<ToolBase>，编译通过
                .tools(availableTools)
                .resultFormat(GenerationParam.ResultFormat.MESSAGE)
                .build();

        log.debug("Agent 第一次调用 Qwen (规划)... Model: {}", request.getModel());
        GenerationResult result1 = callQwen(param1);
        Message firstResponse = result1.getOutput().getChoices().get(0).getMessage();
        history.add(firstResponse);

        // === 3. 检查 Qwen 是否决定调用工具 ===
        if (firstResponse.getToolCalls() == null || firstResponse.getToolCalls().isEmpty()) {
            log.debug("Qwen 无需工具，直接回答。");
            return convertToLlmResponse(result1);
        }

        log.debug("Qwen 决定调用 {} 个工具...", firstResponse.getToolCalls().size());

        // === 4. Qwen 决定调用工具 (串行) ===
        // 【修正 4】: getToolCalls() 返回的是 List<ToolCallBase>
        for (ToolCallBase toolCallBase : firstResponse.getToolCalls()) {

            // 【修正 5】: 强转为 ToolCallFunction 才能获取 'function'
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
                    .toolCallId(toolCall.getId()) // (getId() 在 ToolCallBase 中)
                    .content(toolResult)
                    .build();
            history.add(toolMessage);
        }

        // === 7. 构建第2轮请求：把所有工具结果给 Qwen 总结 ===
        GenerationParam param2 = GenerationParam.builder()
                .model(request.getModel())
                .messages(history)
                // 【修正 6】: 传入 List<ToolBase>，编译通过
                .tools(availableTools)
                .resultFormat(GenerationParam.ResultFormat.MESSAGE)
                .build();

        log.debug("Agent 第二次调用 Qwen (总结)...");
        GenerationResult finalResult = callQwen(param2);

        // === 8. 返回最终答案 ===
        return convertToLlmResponse(finalResult);
    }

    // --- 辅助方法 (无需修改) ---

    private GenerationResult callQwen(GenerationParam param) {
        try {
            return generationClient.call(param);
        } catch (Exception e) {
            throw new LlmException("Agent 调用阿里 Qwen API 时出错: " + e.getMessage(), e);
        }
    }

    private List<Message> convertToSdkMessages(LlmRequest request) { //
        return request.getMessages().stream()
                .map(msg -> Message.builder()
                        .role(msg.getRole())
                        .content(msg.getContent())
                        .build())
                .collect(Collectors.toList());
    }

    private LlmResponse convertToLlmResponse(GenerationResult sdkResult) { //
        try {
            String rawResponse = objectMapper.writeValueAsString(sdkResult);

            if (sdkResult.getOutput() == null || CollectionUtils.isEmpty(sdkResult.getOutput().getChoices())) {
                throw new LlmException("阿里 Agent API未返回有效内容。RequestId: " + sdkResult.getRequestId());
            }

            com.alibaba.dashscope.aigc.generation.GenerationOutput.Choice choice = sdkResult.getOutput().getChoices().get(0);
            Message sdkMessage = choice.getMessage();

            LlmResponse.Message message = LlmResponse.Message.builder() //
                    .role(sdkMessage.getRole())
                    .content(sdkMessage.getContent())
                    .build();

            LlmResponse.Usage usage = Optional.ofNullable(sdkResult.getUsage()) //
                    .map(u -> LlmResponse.Usage.builder()
                            .promptTokens(Long.valueOf(u.getInputTokens()))
                            .completionTokens(Long.valueOf(u.getOutputTokens()))
                            .totalTokens(Long.valueOf(u.getInputTokens() + u.getOutputTokens()))
                            .build())
                    .orElse(LlmResponse.Usage.builder().build());

            LlmResponse.FinishReason reason = LlmStrategy.mapFinishReason(choice.getFinishReason());

            return LlmResponse.builder() //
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