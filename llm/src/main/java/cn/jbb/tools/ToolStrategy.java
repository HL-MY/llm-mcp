package cn.jbb.tools;

// 【重要】: 导入阿里 SDK 中的 Tool 类
import com.alibaba.dashscope.tools.ToolBase;
import com.google.gson.JsonObject;

/**
 * "工具" 策略接口 (例如 MCP, 数据库查询等)
 * 这是你对 "MCP服务" 的抽象
 *
 * @author hull
 * @since 2025/11/04
 */
public interface ToolStrategy {
    /**
     * 工具的唯一名称 (例如 "WebSearch", "DatabaseQuery")
     */
    String getToolName();

    /**
     * 工具的定义 (给 LLM 看的)
     */
    ToolBase getToolDefinition();

    /**
     * 执行工具
     * @param arguments LLM 给你的 JSON 参数
     * @return 工具执行结果 (字符串)
     */
    String execute(JsonObject arguments);
}