package cn.jbb.tools;

import cn.jbb.tools.ToolDefinition;
import com.google.gson.JsonObject;

/**
 * "工具" 策略接口 (已解耦)
 * 这是你对 "MCP服务" 的抽象
 */
public interface ToolStrategy {
    /**
     * 工具的唯一名称 (例如 "QWeatherTool", "DatabaseQuery")
     */
    String getToolName();

    /**
     * 返回中立的工具定义
     * @return 一个中立的 ToolDefinition 对象
     */
    ToolDefinition getToolDefinition();

    /**
     * 执行工具
     * @param arguments LLM 给你的 JSON 参数 (例如 {"city": "北京"})
     * @return 工具执行结果 (一个 JSON 字符串)
     */
    String execute(JsonObject arguments);
}