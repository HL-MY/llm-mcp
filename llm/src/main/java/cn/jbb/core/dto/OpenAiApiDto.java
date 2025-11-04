package cn.jbb.core.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 兼容 OpenAI API 规范的通用 DTO
 * (用于 Kimi, Zhipu, Baidu, Meituan 等)
 *
 * @author hull
 * @since 2025/10/23
 */
public class OpenAiApiDto {

    // --- 请求 DTO ---
    // (Request 类通常不需要修改，因为它主要用于序列化)
    @Data
    @Builder
    @NoArgsConstructor // 加上无参构造
    @AllArgsConstructor // 加上全参构造，确保 @Builder 正常
    public static class Request {
        private String model;
        private List<Message> messages;
        private Double temperature;
        @JsonProperty("max_tokens")
        private Integer maxTokens;
        @JsonProperty("top_p")
        private Double topP;
    }

    // --- 响应 DTO ---
    @Data
    @NoArgsConstructor // 4. 添加：用于 Jackson 反序列化
    @JsonIgnoreProperties(ignoreUnknown = true) // 5. 添加：忽略 API 返回的多余字段
    public static class Response {
        private String id;
        private List<Choice> choices;
        private Usage usage;
    }

    // --- 公共内部类 ---
    @Data
    @Builder // (保留 @Builder 用于 Request)
    @NoArgsConstructor // 6. 添加：【关键】解决 "no Creators" 错误
    @AllArgsConstructor // 7. 添加：确保 @Builder 能和 @NoArgsConstructor 共存
    @JsonIgnoreProperties(ignoreUnknown = true) // 8. 添加：忽略 message 里的 "tool_calls" 等多余字段
    public static class Message {
        private String role;
        private String content;
    }

    @Data
    @NoArgsConstructor // 9. 添加：用于 Jackson 反序列化
    @JsonIgnoreProperties(ignoreUnknown = true) // 10. 添加：忽略 API 返回的多余字段
    public static class Choice {
        private Message message;
        @JsonProperty("finish_reason")
        private String finishReason;
    }

    @Data
    @NoArgsConstructor // 11. 添加：用于 Jackson 反序列化
    @JsonIgnoreProperties(ignoreUnknown = true) // 12. 添加：忽略 API 返回的多余字段
    public static class Usage {
        @JsonProperty("prompt_tokens")
        private Long promptTokens;
        @JsonProperty("completion_tokens")
        private Long completionTokens;
        @JsonProperty("total_tokens")
        private Long totalTokens;
    }
}