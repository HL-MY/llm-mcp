package cn.jbb.tools;

import com.google.gson.JsonObject;
import lombok.Builder;
import lombok.Data;

/**
 * 【新增】: 供应商中立的工具定义 (POJO)
 * 替代 com.alibaba.dashscope.tools.ToolBase
 * * @author Gemini
 * @since 2025/11/07
 */
@Data
@Builder
public class ToolDefinition {
    /**
     * 工具的唯一名称 (例如 "QWeatherTool")
     */
    private String toolName;

    /**
     * 工具的描述 (给 LLM 看的)
     */
    private String description;

    /**
     * 工具的参数定义, 采用 OpenAPI/JSON Schema 规范中的 "properties" 部分。
     * * 示例:
     * {
     * "city": {
     * "type": "string",
     * "description": "城市名"
     * }
     * }
     *
     * (我们复用 Gson 的 JsonObject 来简化操作, 因为它与 JSON Schema 兼容)
     */
    private JsonObject properties;
}