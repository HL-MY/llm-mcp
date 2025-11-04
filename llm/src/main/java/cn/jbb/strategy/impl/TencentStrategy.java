package cn.jbb.strategy.impl;

import cn.jbb.core.LlmRequest;
import cn.jbb.core.LlmResponse;
import cn.jbb.core.LlmVendor;
import cn.jbb.exception.LlmException;
import cn.jbb.strategy.LlmStrategy;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tencentcloudapi.common.exception.TencentCloudSDKException;
import com.tencentcloudapi.hunyuan.v20230901.HunyuanClient;
import com.tencentcloudapi.hunyuan.v20230901.models.ChatCompletionsRequest;
import com.tencentcloudapi.hunyuan.v20230901.models.ChatCompletionsResponse;
import com.tencentcloudapi.hunyuan.v20230901.models.Choice;
import com.tencentcloudapi.hunyuan.v20230901.models.Message;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * 腾讯混元 策略实现
 *
 * @author hull
 * @since 2025/10/23
 */
@Component
@ConditionalOnBean(HunyuanClient.class)
public class TencentStrategy implements LlmStrategy {

    private final HunyuanClient client;
    private final ObjectMapper objectMapper;

    public TencentStrategy(HunyuanClient client, ObjectMapper objectMapper) {
        this.client = client;
        this.objectMapper = objectMapper;
    }

    @Override
    public LlmVendor getVendorName() {
        return LlmVendor.TENCENT;
    }

    @Override
    public LlmResponse chatCompletion(LlmRequest request) {
        try {
            // 1. 转换请求
            ChatCompletionsRequest sdkRequest = convertToSdkRequest(request);

            // 2. 执行调用
            ChatCompletionsResponse sdkResponse = client.ChatCompletions(sdkRequest);

            // 3. 转换响应
            String rawResponse = objectMapper.writeValueAsString(sdkResponse);
            return convertToLlmResponse(sdkResponse, rawResponse);

        } catch (TencentCloudSDKException | JsonProcessingException e) {
            throw new LlmException("调用腾讯混元 API 时出错: " + e.getMessage(), e);
        }
    }

    /**
     * 将统一 LlmRequest 转换为腾讯 SDK 请求
     */
    private ChatCompletionsRequest convertToSdkRequest(LlmRequest request) {
        ChatCompletionsRequest sdkRequest = new ChatCompletionsRequest();
        sdkRequest.setModel(request.getModel());
        sdkRequest.setStream(false); // 本服务不支持流式

        // 转换 Messages (核心)
        // LlmRequest 中的 List<Message> -> 腾讯 SDK 的 Message[]
        Message[] sdkMessages = request.getMessages().stream()
                .map(m -> {
                    Message sdkMsg = new Message();
                    sdkMsg.setRole(m.getRole());
                    sdkMsg.setContent(m.getContent());
                    return sdkMsg;
                })
                .toArray(Message[]::new);

        sdkRequest.setMessages(sdkMessages);

        // 设置可选参数
        if (request.getTemperature() != null) {
            sdkRequest.setTemperature(request.getTemperature().floatValue());
        }
        if (request.getOptions() != null && request.getOptions().get("top_p") instanceof Number) {
            sdkRequest.setTopP(((Number) request.getOptions().get("top_p")).floatValue());
        }

        return sdkRequest;
    }

    /**
     * 将腾讯 SDK 响应转换为统一 LlmResponse
     */
    private LlmResponse convertToLlmResponse(ChatCompletionsResponse sdkResponse, String rawResponse) {
        if (sdkResponse.getChoices() == new Choice[0]) {
            throw new LlmException("腾讯 API 未返回有效Choices. RequestId: " + sdkResponse.getRequestId());
        }

        Choice choice = sdkResponse.getChoices()[0];
        Message sdkMessage = choice.getMessage();

        if (sdkMessage == null) {
            throw new LlmException("腾讯 API 返回的Choice中缺少Message. RequestId: " + sdkResponse.getRequestId());
        }

        LlmResponse.Message message = LlmResponse.Message.builder()
                .role(sdkMessage.getRole())
                .content(sdkMessage.getContent())
                .build();

        // 腾讯的 Usage 在响应体顶层
        LlmResponse.Usage usage = Optional.ofNullable(sdkResponse.getUsage())
                .map(u -> LlmResponse.Usage.builder()
                        .promptTokens(u.getPromptTokens())
                        .completionTokens(u.getCompletionTokens())
                        .totalTokens(u.getTotalTokens())
                        .build())
                .orElse(LlmResponse.Usage.builder().build());

        return LlmResponse.builder()
                .id(sdkResponse.getRequestId())
                .message(message)
                .finishReason(LlmStrategy.mapFinishReason(choice.getFinishReason())) // 复用接口的默认方法
                .usage(usage)
                .rawResponse(rawResponse)
                .build();
    }
}