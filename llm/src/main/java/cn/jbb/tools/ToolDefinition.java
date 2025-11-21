package cn.jbb.tools;

import com.google.gson.JsonObject;
import lombok.Builder;
import lombok.Data;

import java.util.List;

/**
 * 供应商中立的工具定义 (POJO)
 */
@Data
@Builder
public class ToolDefinition {
    /**
     * 工具的唯一名称
     */
    private String toolName;

    /**
     * 工具的描述
     */
    private String description;

    /**
     * 工具的参数定义
     */
    private JsonObject properties;

    /**
     * 【新增】必填参数列表
     * 例如: ["city"]
     */
    private List<String> required;
}