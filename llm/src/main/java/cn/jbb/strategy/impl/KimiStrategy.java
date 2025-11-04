package cn.jbb.strategy.impl;

import cn.jbb.config.LlmProperties;
import cn.jbb.core.LlmRequest;
import cn.jbb.core.LlmResponse;
import cn.jbb.core.LlmVendor;
import cn.jbb.core.dto.OpenAiApiDto;
import cn.jbb.exception.LlmException;
import cn.jbb.strategy.LlmStrategy;
import com.fasterxml.jackson.databind.ObjectMapper;
import okhttp3.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Kimi 策略实现
 *
 * @author hull
 * @since 2025/10/23
 */
@Component
@ConditionalOnProperty(prefix = "llm.kimi", name = "api-key")
public class KimiStrategy implements LlmStrategy {

    private final OkHttpClient okHttpClient;
    private final ObjectMapper objectMapper;
    private final LlmProperties.KimiProps kimiProps;

    public static final MediaType JSON = MediaType.get("application/json; charset=utf-8");

    public KimiStrategy(OkHttpClient okHttpClient, ObjectMapper objectMapper, LlmProperties properties) {
        this.okHttpClient = okHttpClient;
        this.objectMapper = objectMapper;
        this.kimiProps = properties.getKimi();
    }

    @Override
    public LlmVendor getVendorName() {
        return LlmVendor.KIMI;
    }

    @Override
    public LlmResponse chatCompletion(LlmRequest request) {
        try {
            // 1. 转换统一请求为 Kimi API 请求
            OpenAiApiDto.Request sdkRequest = convertToSdkRequest(request);
            String jsonBody = objectMapper.writeValueAsString(sdkRequest);

            // 2. 构建 OkHttp 请求
            RequestBody body = RequestBody.create(jsonBody, JSON);
            Request httpRequest = new Request.Builder()
                    .url(kimiProps.getEndpoint() + "/chat/completions") // 从配置中获取 URL
                    .header("Authorization", "Bearer " + kimiProps.getApiKey()) // 从配置中获取 Key
                    .post(body)
                    .build();

            // 3. 执行调用
            try (Response response = okHttpClient.newCall(httpRequest).execute()) {
                // 注意：.string() 只能调用一次
                String responseBody = response.body().string();

                if (!response.isSuccessful()) {
                    throw new LlmException("调用Kimi API失败: " + response.code() + " - " + responseBody);
                }

                // 4. 转换 Kimi API 响应为统一响应
                OpenAiApiDto.Response sdkResponse = objectMapper.readValue(responseBody, OpenAiApiDto.Response.class);
                return convertToLlmResponse(sdkResponse, responseBody);
            }

        } catch (IOException e) {
            throw new LlmException("调用Kimi API时发生IO异常: " + e.getMessage(), e);
        }
    }

    /**
     * 将统一 LlmRequest 转换为 Kimi SDK 请求
     */
    private OpenAiApiDto.Request convertToSdkRequest(LlmRequest request) {
        List<OpenAiApiDto.Message> sdkMessages = request.getMessages().stream()
                .map(m -> OpenAiApiDto.Message.builder()
                        .role(m.getRole())
                        .content(m.getContent())
                        .build())
                .collect(Collectors.toList());

        Double topP = null;
        if (request.getOptions() != null && request.getOptions().get("top_p") instanceof Number) {
            topP = ((Number) request.getOptions().get("top_p")).doubleValue();
        }

        return OpenAiApiDto.Request.builder()
                .model(request.getModel())
                .messages(sdkMessages)
                .temperature(request.getTemperature())
                .maxTokens(request.getMaxTokens())
                .topP(topP)
                .build();
    }

    /**
     * 将 Kimi SDK 响应转换为统一 LlmResponse
     */
    private LlmResponse convertToLlmResponse(OpenAiApiDto.Response sdkResponse, String rawResponse) {
        if (sdkResponse.getChoices() == null || sdkResponse.getChoices().isEmpty()) {
            throw new LlmException("Kimi API未返回有效Choices. RequestId: " + sdkResponse.getId());
        }

        OpenAiApiDto.Choice choice = sdkResponse.getChoices().get(0);
        OpenAiApiDto.Message sdkMessage = choice.getMessage();

        if (sdkMessage == null) {
            throw new LlmException("Kimi API返回的Choice中缺少Message. RequestId: " + sdkResponse.getId());
        }

        LlmResponse.Message message = LlmResponse.Message.builder()
                .role(sdkMessage.getRole())
                .content(sdkMessage.getContent())
                .build();

        LlmResponse.Usage usage = Optional.ofNullable(sdkResponse.getUsage())
                .map(u -> LlmResponse.Usage.builder()
                        .promptTokens(u.getPromptTokens())
                        .completionTokens(u.getCompletionTokens())
                        .totalTokens(u.getTotalTokens())
                        .build())
                .orElse(LlmResponse.Usage.builder().build()); // 如果 Kimi 未返回 usage，则提供一个空对象

        return LlmResponse.builder()
                .id(sdkResponse.getId())
                .message(message)
                .finishReason(LlmStrategy.mapFinishReason(choice.getFinishReason())) // 复用接口的默认方法
                .usage(usage)
                .rawResponse(rawResponse)
                .build();
    }
}