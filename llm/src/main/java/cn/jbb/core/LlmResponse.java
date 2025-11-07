package cn.jbb.core;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.util.List; // 【新增】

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

    // 【新增】: 工具调用日志
    private List<ToolCallLog> toolCallLogs;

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

    /**
     * 【新增】: 内部类, 用于存放单次工具调用的日志
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ToolCallLog implements Serializable {
        private static final long serialVersionUID = 1L;
        private String toolName; // 调用的工具名 (例如 "WeatherTool")
        private String requestArgs; // LLM 传给工具的参数 (JSON 字符串)
        private String result; // 工具返回的结果 (JSON 字符串)
    }
}