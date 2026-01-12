package cn.jbb.core.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

import java.util.List;

/**
 * @author MrLf
 * @date 2026/1/5 11:23
 * @desc
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class RouterResult {
    // 意图分析
    private String intent;
    // 决定调用的工具名称 (如果不调用则为 null)
    private String toolName;
    // 工具参数 (JSON 字符串)
    private String toolArgs;
    // 思考过程 (可选)
    private String reasoning;


    private List<ToolCall> toolCalls; // 修改为列表

    @Data
    public static class ToolCall {
        private String toolName;
        private String toolArgs;
    }

    // 辅助方法判断是否有工具调用
    public boolean hasToolCalls() {
        return toolCalls != null && !toolCalls.isEmpty();
    }

//    public boolean hasToolCall() {
//        return toolName != null && !toolName.isEmpty() && !"null".equalsIgnoreCase(toolName);
//    }
}