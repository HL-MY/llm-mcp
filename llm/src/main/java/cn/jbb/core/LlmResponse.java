package cn.jbb.core;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import java.io.Serializable;
import java.util.List;

/**
 * 统一的大语言模型响应对象 (DTO)
 * 封装 LLM 返回的核心消息、用量、工具调用日志及全链路计时。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LlmResponse implements Serializable {
    private static final long serialVersionUID = 1L;

    /** LLM API 返回的唯一 ID */
    private String id;
    /** 模型的最终回复消息 */
    private Message message;
    /** 模型的结束原因 (如 STOP, TOOL_CALLS, LENGTH) */
    private FinishReason finishReason;
    /** token 使用情况 */
    private Usage usage;

    /** 本次 Agent 调用过程中发生的所有工具调用日志 */
    private List<ToolCallLog> toolCallLogs;

    /** 原始 API 响应的完整 JSON 字符串 */
    private String rawResponse;

    /** LLM 总调用时间 (多次调用合计，毫秒) */
    private Long llmCallTimeMs;
    /** MCP 工具总执行时间 (多次调用合计，毫秒) */
    private Long mcpCallTimeMs;

    /**
     * 模型结束对话的原因枚举
     */
    public enum FinishReason {
        STOP, TOOL_CALLS, LENGTH, ERROR
    }

    /**
     * 对话消息结构
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Message implements Serializable {
        private static final long serialVersionUID = 1L;
        private String role;
        private String content;
    }

    /**
     * Token 用量统计
     */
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
     * 内部类, 用于存放单次工具调用的日志
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ToolCallLog implements Serializable {
        private static final long serialVersionUID = 1L;
        /** 调用的工具名 */
        private String toolName;
        /** LLM 传给工具的参数 (JSON 字符串) */
        private String requestArgs;
        /** 工具返回的结果 (JSON 字符串) */
        private String result;
        /** 单次工具执行耗时 (毫秒) */
        private Long executionTimeMs;
    }
}
