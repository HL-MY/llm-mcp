package cn.jbb.strategy.impl;


import cn.jbb.core.LlmRequest;
import cn.jbb.core.LlmResponse;
import cn.jbb.core.LlmVendor;
import cn.jbb.exception.LlmException;
import cn.jbb.strategy.LlmStrategy;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.volcengine.ark.runtime.model.completion.chat.ChatCompletionRequest;
import com.volcengine.ark.runtime.model.completion.chat.ChatCompletionResult;
import com.volcengine.ark.runtime.model.completion.chat.ChatMessage;
import com.volcengine.ark.runtime.model.completion.chat.ChatMessageRole;
import com.volcengine.ark.runtime.service.ArkService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * 字节豆包 策略实现
 *
 * @author hull
 * @since 2025/10/17
 */
@Component
@ConditionalOnBean(ArkService.class)
public class DoubaoStrategy implements LlmStrategy {

    private final ArkService arkService;
    private final ObjectMapper objectMapper;

    /**
     * 1. 修改：构造函数直接接收 ArkService
     * LlmConfiguration 中的 @ConditionalOnBean 保证了 arkService 实例一定存在
     */
    public DoubaoStrategy(ArkService arkService, ObjectMapper objectMapper) {
        this.arkService = arkService;
        this.objectMapper = objectMapper;
    }

    @Override
    public LlmVendor getVendorName() {
        return LlmVendor.DOUBAO;
    }

    @Override
    public LlmResponse chatCompletion(LlmRequest request) {
        ChatCompletionRequest sdkRequest = convertToSdkRequest(request);
        try {
            ChatCompletionResult sdkResponse = arkService.createChatCompletion(sdkRequest);
            return convertToLlmResponse(sdkResponse);
        } catch (Exception e) {
            throw new LlmException("调用豆包（方舟）API时出错: " + e.getMessage(), e);
        }
    }

    private ChatCompletionRequest convertToSdkRequest(LlmRequest request) {
        List<ChatMessage> sdkMessages = request.getMessages().stream()
                .map(m -> ChatMessage.builder()
                        .role(ChatMessageRole.valueOf(m.getRole().toUpperCase()))
                        .content(m.getContent())
                        .build())
                .collect(Collectors.toList());

        ChatCompletionRequest.Builder builder = ChatCompletionRequest.builder()
                .model(request.getModel()) // 注意: 这应是方舟平台的模型端点ID, 例如 "ep-..."
                .messages(sdkMessages);

        if (request.getTemperature() != null) {
            builder.temperature(request.getTemperature());
        }
        if (request.getMaxTokens() != null) {
            builder.maxTokens(request.getMaxTokens());
        }
        if (request.getOptions() != null && request.getOptions().get("top_p") instanceof Number) {
            builder.topP(((Number) request.getOptions().get("top_p")).doubleValue());
        }

        return builder.build();
    }

    private LlmResponse convertToLlmResponse(ChatCompletionResult sdkResponse) throws JsonProcessingException {
        String rawResponse = objectMapper.writeValueAsString(sdkResponse);

        if (sdkResponse.getChoices() == null || sdkResponse.getChoices().isEmpty()) {
            throw new LlmException("豆包（方舟）API未返回有效选择项。RequestId: " + sdkResponse.getId());
        }

        com.volcengine.ark.runtime.model.completion.chat.ChatCompletionChoice choice = sdkResponse.getChoices().get(0);

        if (choice.getMessage() == null) {
            throw new LlmException("豆包（方舟）API返回的选择项中缺少消息体。RequestId: " + sdkResponse.getId());
        }

        LlmResponse.Message message = LlmResponse.Message.builder()
                .role(choice.getMessage().getRole().value())
                .content(choice.getMessage().getContent().toString())
                .build();

        LlmResponse.Usage usage = Optional.ofNullable(sdkResponse.getUsage())
                .map(u -> LlmResponse.Usage.builder()
                        .promptTokens(u.getPromptTokens())
                        .completionTokens(u.getCompletionTokens())
                        .totalTokens(u.getTotalTokens())
                        .build())
                .orElse(LlmResponse.Usage.builder().build());

        return LlmResponse.builder()
                .id(sdkResponse.getId())
                .message(message)
                .finishReason(LlmStrategy.mapFinishReason(choice.getFinishReason())) // 使用接口的默认方法
                .usage(usage)
                .rawResponse(rawResponse)
                .build();
    }
}