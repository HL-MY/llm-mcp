package cn.jbb.strategy.impl;


import cn.jbb.core.LlmRequest;
import cn.jbb.core.LlmResponse;
import cn.jbb.core.LlmVendor;
import cn.jbb.exception.LlmException;
import cn.jbb.strategy.LlmStrategy;
import com.alibaba.dashscope.aigc.generation.Generation;
import com.alibaba.dashscope.aigc.generation.GenerationParam;
import com.alibaba.dashscope.aigc.generation.GenerationResult;
import com.alibaba.dashscope.common.Message;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.stereotype.Component;
import org.springframework.util.CollectionUtils;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * 阿里通义千问 策略实现
 *
 * @author hull
 * @since 2025/10/17
 */
@Component
@ConditionalOnBean(Generation.class)
public class AlibabaTongyiStrategy implements LlmStrategy {

    private final ObjectMapper objectMapper;
    private final Generation generation; // 1. 修改：持有 Generation 实例

    /**
     * 2. 修改：构造函数接收 Generation 实例
     */
    public AlibabaTongyiStrategy(ObjectMapper objectMapper, Generation generation) {
        this.objectMapper = objectMapper;
        this.generation = generation; // 3. 修改：赋值
    }

    @Override
    public LlmVendor getVendorName() {
        return LlmVendor.ALIBABA;
    }

    @Override
    public LlmResponse chatCompletion(LlmRequest request) {
        try {
            GenerationParam sdkRequest = convertToSdkRequest(request);
            // 4. 修改：使用注入的 generation 实例
            GenerationResult sdkResult = generation.call(sdkRequest);
            return convertToLlmResponse(sdkResult);
        } catch (Exception e) {
            throw new LlmException("调用阿里通义千问API时出错: " + e.getMessage(), e);
        }
    }

    private GenerationParam convertToSdkRequest(LlmRequest request) {
        List<Message> sdkMessages = request.getMessages().stream()
                .map(msg -> Message.builder()
                        .role(msg.getRole())
                        .content(msg.getContent())
                        .build())
                .collect(Collectors.toList());

        Map<String, Object> parameters = new HashMap<>();
        if (request.getTemperature() != null) {
            parameters.put("temperature", request.getTemperature().floatValue());
        }
        if (request.getMaxTokens() != null) {
            parameters.put("max_tokens", request.getMaxTokens());
        }
        if (request.getOptions() != null) {
            // 处理 top_p
            Object topP = request.getOptions().get("top_p");
            if (topP instanceof Number) {
                parameters.put("top_p", ((Number) topP).floatValue());
            }
            // 处理 seed
            Object seed = request.getOptions().get("seed");
            if (seed instanceof Integer) {
                parameters.put("seed", seed);
            }
        }
        parameters.put("enable_thinking", false);

        return GenerationParam.builder()
                .model(request.getModel())
                .messages(sdkMessages)
                .resultFormat(GenerationParam.ResultFormat.MESSAGE)
                .parameters(parameters)
                .build();
    }

    private LlmResponse convertToLlmResponse(GenerationResult sdkResult) throws JsonProcessingException {
        String rawResponse = objectMapper.writeValueAsString(sdkResult);

        if (sdkResult.getOutput() == null || CollectionUtils.isEmpty(sdkResult.getOutput().getChoices())) {
            throw new LlmException("阿里通义千问API未返回有效内容（Output或Choices为空）。RequestId: " + sdkResult.getRequestId());
        }

        com.alibaba.dashscope.aigc.generation.GenerationOutput.Choice choice = sdkResult.getOutput().getChoices().get(0);
        Message sdkMessage = choice.getMessage();

        if (sdkMessage == null) {
            throw new LlmException("阿里通义千问API返回的Choice中缺少Message内容。RequestId: " + sdkResult.getRequestId());
        }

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

        return LlmResponse.builder()
                .id(sdkResult.getRequestId())
                .message(message)
                .finishReason(LlmStrategy.mapFinishReason(choice.getFinishReason())) // 使用接口的默认方法
                .usage(usage)
                .rawResponse(rawResponse)
                .build();
    }
}