package cn.jbb.tools;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.Data;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 单个 MCP API 的配置元数据。
 * 用于驱动 GenericApiTool 动态执行。
 */
@Data
public class ApiMetadata {
    /** 必须与 ToolDefinition 中的 toolName 匹配 */
    private String name;
    /** LLM 使用的工具描述 */
    private String description;

    // --- LLM Schema (用于生成 ToolDefinition) ---
    /** 参数定义 (JSON Schema properties 格式) */
    private JsonNode properties;
    /** 必填参数列表 */
    private Set<String> required;

    // --- API 执行配置 (用于 GenericApiTool) ---
    /** API 调用的 Host (例如: https://ali-weather.showapi.com) */
    private String host;
    /** API 调用的 Path (例如: /day15) */
    private String path;
    /** HTTP 方法 (GET/POST) */
    private String method = "GET";
    /** API 需要的鉴权类型 (例如: APPCODE, None) */
    private String authType;
    /** 结果裁剪路径 (使用 JSON Path 格式，用于提取核心数据) */
    private String resultPath;
    /** 参数名映射 (可选：将 LLM 参数名映射为 API 参数名) */
    private Map<String, String> paramMapping;
    // 【新增】：缓存配置 (秒)。0 或 null 表示禁用缓存，必须实时查询。
    private Integer cacheExpirySeconds;
}