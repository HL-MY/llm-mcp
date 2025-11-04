package cn.jbb.core;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * 统一的大语言模型响应对象 (DTO)
 *
 * @author hull
 * @since 2025/10/17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LlmResponse implements Serializable {
    private static final long serialVersionUID = 1L;

    private String id;
    private Message message;
    private FinishReason finishReason;
    private Usage usage;
    private String rawResponse;

    public enum FinishReason {
        STOP, TOOL_CALLS, LENGTH, ERROR
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Message implements Serializable {
        private static final long serialVersionUID = 1L;
        private String role;
        private String content;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Usage implements Serializable {
        private static final long serialVersionUID = 1L;
        private Long promptTokens;
        private Long completionTokens;
        private Long totalTokens;
    }
}