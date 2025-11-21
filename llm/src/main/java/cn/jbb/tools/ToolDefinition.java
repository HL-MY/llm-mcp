package cn.jbb.tools;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.Builder;
import lombok.Data;

import java.util.List;

@Data
@Builder
public class ToolDefinition {
    /**
     * 工具名称
     */
    private String toolName;

    /**
     * 工具描述
     */
    private String description;

    /**
     * 输入参数定义
     */
    private JsonNode properties;

    /**
     * 必填参数
     */
    private List<String> required;
}