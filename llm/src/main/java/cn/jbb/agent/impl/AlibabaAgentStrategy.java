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
import com.alibaba.dashscope.aigc.generation.Generation;
import com.alibaba.dashscope.aigc.generation.GenerationOutput;
import com.alibaba.dashscope.aigc.generation.GenerationParam;
import com.alibaba.dashscope.aigc.generation.GenerationResult;
import com.alibaba.dashscope.common.Message;
import com.alibaba.dashscope.common.Role;
import com.alibaba.dashscope.tools.*;
import com.alibaba.dashscope.utils.JsonUtils;
import com.alibaba.nacos.shaded.com.google.common.base.Objects;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.reactivex.Flowable;
import lombok.AllArgsConstructor;
import lombok.Data;
import okhttp3.OkHttpClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.util.CollectionUtils;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

/**
 * 阿里-Agent 策略实现
 * 负责：对接阿里云通义千问 (Qwen) 的 Agent 能力，处理多轮对话和工具调用逻辑。
 */
public class AlibabaAgentStrategy implements AgentStrategy {

    private static final Logger log = LoggerFactory.getLogger(AlibabaAgentStrategy.class);

    // 总结阶段的最大重试次数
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

    /**
     * 执行带工具调用的聊天逻辑
     */
    @Override
    public LlmResponse chatWithTools(LlmRequest request, List<String> toolNames) {
        log.debug("Alibaba Agent 开始处理, 模型: {}, 工具数: {}", request.getModel(), toolNames != null ? toolNames.size() : 0);
        log.info("Alibaba Agent chatWithTools 开始处理, request信息：{}",JsonUtils.toJson(request));
        long totalLlmCallTime = 0; // 累计 LLM 调用时间
        AtomicLong totalMcpCallTime = new AtomicLong(0); // 累计 MCP 工具执行时间

        // 1. 准备工具定义 (Schema)
        List<ToolDefinition> neutralTools = toolFactory.getSpecificToolDefinitions(toolNames);
        List<ToolBase> alibabaTools = convertToAlibabaTools(neutralTools);

        // 2. 准备对话历史
        List<Message> history = convertToSdkMessages(request);

        // === 第一步：调用大模型进行规划 (Planning) ===
        long startLlm1 = System.currentTimeMillis();
        GenerationParam param1 = GenerationParam.builder()
                .model(request.getModel())
                .messages(history)
                .tools(alibabaTools)
                .resultFormat(GenerationParam.ResultFormat.MESSAGE)
                .build();
        if (!CollectionUtils.isEmpty(param1.getMessages())){
            log.info("-----用户输入-----：{}", JsonUtils.toJson(param1.getMessages().get(param1.getMessages().size() - 1)));
        }
        GenerationResult result1 = callQwenWithSdk(param1);
        long endLlm1 = System.currentTimeMillis();
        totalLlmCallTime += (endLlm1 - startLlm1); // 累加 LLM 耗时

        Message firstResponse = result1.getOutput().getChoices().get(0).getMessage();
        history.add(firstResponse);

        // 如果模型没有发起工具调用，直接返回结果
        if (firstResponse.getToolCalls() == null || firstResponse.getToolCalls().isEmpty()) {
            return convertToLlmResponse(result1, null, totalLlmCallTime, 0L);
        }

        log.info("Qwen 决定调用 {} 个工具 (开始并行执行)", firstResponse.getToolCalls().size());

        // === 第二步：并行执行工具 (Parallel Execution) ===
        List<CompletableFuture<ToolExecutionResult>> futures = firstResponse.getToolCalls().stream()
                .filter(toolCall -> toolCall instanceof ToolCallFunction)
                .map(toolCallBase -> {
                    ToolCallFunction toolCall = (ToolCallFunction) toolCallBase;
                    // 将每个工具调用包装成一个异步任务，传入计时器
                    return CompletableFuture.supplyAsync(() -> executeSingleTool(toolCall, totalMcpCallTime));
                })
                .collect(Collectors.toList());

        // 阻塞等待所有工具执行完成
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

        long mcpCallTime = totalMcpCallTime.get(); // 获取累计的 MCP 执行时间

        // === 第三步：将工具结果回传给模型进行总结 (Summarization) ===
        GenerationParam param2 = GenerationParam.builder()
                .model(request.getModel())
                .messages(history)
                .tools(alibabaTools)
                .resultFormat(GenerationParam.ResultFormat.MESSAGE)
                .build();

        GenerationResult finalResult = null;

        // 增加简单的重试机制
        for (int attempt = 1; attempt <= MAX_SUMMARIZATION_RETRY; attempt++) {
            long startLlm2 = System.currentTimeMillis();
            finalResult = callQwenWithSdk(param2);
            long endLlm2 = System.currentTimeMillis();
            totalLlmCallTime += (endLlm2 - startLlm2); // 累加 LLM 耗时

            // 使用本地方法简化响应构建，以便于检查空内容
            LlmResponse simpleResp = convertToLlmResponse(finalResult, toolCallLogs, totalLlmCallTime, mcpCallTime);

            boolean isStrike = (simpleResp.getMessage().getContent() == null || simpleResp.getMessage().getContent().isEmpty())
                    && simpleResp.getFinishReason() == LlmResponse.FinishReason.STOP;

            if (!isStrike) {
                break; // 结果正常，跳出重试
            }

            if (attempt < MAX_SUMMARIZATION_RETRY) {
                log.warn("Agent 总结返回为空，正在进行第 {} 次重试...", attempt);
                try { Thread.sleep(500); } catch (InterruptedException ignored) {}
            }
        }

        return convertToLlmResponse(finalResult, toolCallLogs, totalLlmCallTime, mcpCallTime);
    }

    @Override
    public void streamChat(LlmRequest request, List<String> toolNames, SseEmitter emitter) {
        log.debug("Alibaba Agent 开始处理, 模型: {}, 工具数: {}", request.getModel(), toolNames != null ? toolNames.size() : 0);
        log.info("Alibaba Agent streamChat 开始处理, request信息：{}",JsonUtils.toJson(request));
        // 1. 准备工具 (如果 toolNames 不为空，说明可能需要 Function Calling，
        // 但在 Router 模式下，通常这里传进来是空的，除非走兜底逻辑)
        List<ToolDefinition> neutralTools = toolFactory.getSpecificToolDefinitions(toolNames);
        List<ToolBase> alibabaTools = convertToAlibabaTools(neutralTools);

        // 2. 准备消息历史
        List<Message> history = convertToSdkMessages(request);

        // 3. 构建请求参数
        // 注意设置 incrementalOutput(true) 以获取增量输出
        GenerationParam.GenerationParamBuilder paramBuilder = GenerationParam.builder()
                .model(request.getModel())
                .messages(history)
                .resultFormat(GenerationParam.ResultFormat.MESSAGE)
                .incrementalOutput(true); // 关键：开启增量输出

        if (alibabaTools != null && !alibabaTools.isEmpty()) {
            paramBuilder.tools(alibabaTools);
        }

        GenerationParam param = paramBuilder.build();

        try {
            // 4. 调用流式接口
            Flowable<GenerationResult> resultFlowable = generation.streamCall(param);

            // 5. 订阅流式结果 (阻塞式订阅，因为我们是在 Service 的异步线程中运行的)
            resultFlowable.blockingForEach(chunk -> {
                // 获取当前帧的内容
                List<GenerationOutput.Choice> choices = chunk.getOutput().getChoices();
                if (choices != null && !choices.isEmpty()) {
                    Message message = choices.get(0).getMessage();
                    String finishReason = choices.get(0).getFinishReason();
                    String content = message.getContent();
//                    log.info("choices: {}", JsonUtils.toJson(choices));

                    // 发送文本内容
                    if (content != null && !content.isEmpty()) {
                        try {
                            // 发送标准 message 事件
                            emitter.send(content);

                            // 更标准的 JSON 结构给 Java 后端，可以使用:
                            // emitter.send(SseEmitter.event().name("message").data("{\"content\": \"" + content + "\"}"));
                        } catch (Exception e) {
                            log.error("SSE 发送失败", e);
                            // 可以在这里选择是否中断流
                        }
                    }
//                    else if(Objects.equal(finishReason,"stop")){
//                        log.info("匹配到结束标记：{}",finishReason);
//                        // 发送一个结束标记
//                        try {
//                            // 发送结束标记，供下游/前端识别
//                            emitter.send("|。|finish");
//                        } catch (IOException e) {
//                            log.error("发送结束标记失败: {}", e.getMessage());
//                        }
//                    }

                    // TODO: 如果在流式过程中模型尝试调用工具 (FinishReason=tool_calls)，
                    // （暂停流->执行工具->继续流）。
                }
            });

            // 6. 结束流
            emitter.complete();
            log.info("Alibaba Agent streamChat 完成");
        } catch (Exception e) {
            log.error("Alibaba streamCall 异常", e);
            try {
                emitter.send(SseEmitter.event().name("error").data("Stream Error: " + e.getMessage()));
                emitter.completeWithError(e);
            } catch (IOException ex) {
                // ignore
            }
        }
    }

    /**
     * 执行单个工具的逻辑 (线程安全，供并行流调用)
     */
    private ToolExecutionResult executeSingleTool(ToolCallFunction toolCall, AtomicLong totalMcpCallTime) {
        String toolName = toolCall.getFunction().getName();
        String requestArgs = toolCall.getFunction().getArguments();
        String toolResultJson;

        long startTool = System.currentTimeMillis(); // 计时开始

        log.debug("开始执行工具: {}", toolName);

        try {
            ToolStrategy tool = toolFactory.getStrategy(toolName);
            // 使用 Jackson 解析参数字符串
            JsonNode argsNode = objectMapper.readTree(requestArgs);
            toolResultJson = tool.execute(argsNode); // 执行 MCP 逻辑
        } catch (Exception e) {
            log.error("Tool [{}] 执行失败: {}", toolName, e.getMessage());
            toolResultJson = "{\"error\": \"工具执行失败: " + e.getMessage() + "\"}";
        }

        long endTool = System.currentTimeMillis();
        long executionTimeMs = endTool - startTool;
        totalMcpCallTime.addAndGet(executionTimeMs); // 累加 MCP 执行时间

        // 构建调用日志
        LlmResponse.ToolCallLog logEntry = LlmResponse.ToolCallLog.builder()
                .toolName(toolName)
                .requestArgs(requestArgs)
                .result(toolResultJson)
                .executionTimeMs(executionTimeMs) // 记录单次执行耗时
                .build();

        // 构建回传给模型的消息
        Message toolMessage = Message.builder()
                .role(Role.TOOL.getValue())
                .toolCallId(toolCall.getId())
                .content(toolResultJson)
                .build();

        return new ToolExecutionResult(logEntry, toolMessage);
    }

    // 移除了 filterWeatherForecast 方法和 getLastUserQuery 方法

    /**
     * 将中立的 ToolDefinition 转换为阿里 SDK 的 ToolBase 对象
     */
    private List<ToolBase> convertToAlibabaTools(List<ToolDefinition> neutralTools) {
        if (neutralTools == null) return Collections.emptyList();

        return neutralTools.stream().map(tool -> {
            try {
                // 将 Jackson 的 JsonNode 转换为 Gson 的 JsonObject (适配 SDK 内部依赖)
                String jsonSchema = tool.getProperties().toString();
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

    /**
     * 调用 Qwen SDK 的封装方法
     */
    private GenerationResult callQwenWithSdk(GenerationParam param) {
        try {
            return generation.call(param);
        } catch (Exception e) {
            throw new LlmException("Agent 调用阿里 Qwen API 时出错: " + e.getMessage(), e);
        }
    }
    private Flowable<GenerationResult> callQwenStreamWithSdk(GenerationParam param) {
        try {
            return generation.streamCall(param);
        } catch (Exception e) {
            throw new LlmException("Agent 调用阿里 Qwen API 时出错: " + e.getMessage(), e);
        }
    }

    /**
     * 将内部的 LlmRequest.Message 转换为阿里 SDK 的 Message
     */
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

    /**
     * 将阿里 SDK 结果转换为统一的 LlmResponse DTO (包含计时参数)
     */
    private LlmResponse convertToLlmResponse(GenerationResult sdkResult,
                                             List<LlmResponse.ToolCallLog> toolCallLogs,
                                             long llmCallTimeMs,
                                             long mcpCallTimeMs) {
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
                        .llmCallTimeMs(llmCallTimeMs)
                        .mcpCallTimeMs(mcpCallTimeMs)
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
                    .llmCallTimeMs(llmCallTimeMs)
                    .mcpCallTimeMs(mcpCallTimeMs)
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