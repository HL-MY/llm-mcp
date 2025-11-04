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
 * 美团 策略实现
 *
 * @author hull
 * @since 2025/10/23
 */

@Component
@ConditionalOnProperty(prefix = "llm.meituan", name = "api-key")
public class MeituanStrategy implements LlmStrategy {

    private final OkHttpClient okHttpClient;
    private final ObjectMapper objectMapper;
    private final LlmProperties.MeituanProps meituanProps;

    public static final MediaType JSON = MediaType.get("application/json; charset=utf-8");

    public MeituanStrategy(OkHttpClient okHttpClient, ObjectMapper objectMapper, LlmProperties properties) {
        this.okHttpClient = okHttpClient;
        this.objectMapper = objectMapper;
        this.meituanProps = properties.getMeituan();
    }

    @Override
    public LlmVendor getVendorName() {
        return LlmVendor.MEITUAN;
    }

    @Override
    public LlmResponse chatCompletion(LlmRequest request) {
        try {
            // 1. 转换 (复用 OpenAiApiDto)
            OpenAiApiDto.Request sdkRequest = convertToSdkRequest(request);
            String jsonBody = objectMapper.writeValueAsString(sdkRequest);

            // 2. 构建 OkHttp 请求
            RequestBody body = RequestBody.create(jsonBody, JSON);
            Request httpRequest = new Request.Builder()
                    .url(meituanProps.getEndpoint() + "/chat/completions") // 4. URL 修改
                    .header("Authorization", "Bearer " + meituanProps.getApiKey()) // 5. Key 修改
                    .post(body)
                    .build();

            try (Response response = okHttpClient.newCall(httpRequest).execute()) {
                String responseBody = response.body().string();

                if (!response.isSuccessful()) {
                    throw new LlmException("调用美团 API 失败: " + response.code() + " - " + responseBody);
                }

                OpenAiApiDto.Response sdkResponse = objectMapper.readValue(responseBody, OpenAiApiDto.Response.class);
                return convertToLlmResponse(sdkResponse, responseBody);
            }

        } catch (IOException e) {
            throw new LlmException("调用美团 API 时发生IO异常: " + e.getMessage(), e);
        }
    }

    /**
     * 将统一 LlmRequest 转换为 OpenAI 兼容请求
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

            // 【新增】检查值是否合法
            if (topP <= 0.0) {
                topP = null; // 如果是 0.0 或更小，重置为 null，以符合美团 API 要求
            }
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
     * 将 OpenAI 兼容响应转换为统一 LlmResponse
     */
    private LlmResponse convertToLlmResponse(OpenAiApiDto.Response sdkResponse, String rawResponse) {
        if (sdkResponse.getChoices() == null || sdkResponse.getChoices().isEmpty()) {
            throw new LlmException("美团 API 未返回有效Choices. RequestId: " + sdkResponse.getId());
        }

        OpenAiApiDto.Choice choice = sdkResponse.getChoices().get(0);
        OpenAiApiDto.Message sdkMessage = choice.getMessage();

        if (sdkMessage == null) {
            throw new LlmException("美团 API 返回的Choice中缺少Message. RequestId: " + sdkResponse.getId());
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
                .orElse(LlmResponse.Usage.builder().build());

        return LlmResponse.builder()
                .id(sdkResponse.getId())
                .message(message)
                .finishReason(LlmStrategy.mapFinishReason(choice.getFinishReason()))
                .usage(usage)
                .rawResponse(rawResponse)
                .build();
    }
}