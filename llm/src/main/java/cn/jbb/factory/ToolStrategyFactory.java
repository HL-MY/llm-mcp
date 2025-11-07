package cn.jbb.factory;

import cn.jbb.exception.LlmException;
import cn.jbb.tools.ToolStrategy;
// 【新增】: 导入中立定义
import cn.jbb.tools.ToolDefinition;
// 【删除】: 移除阿里 SDK
// import com.alibaba.dashscope.tools.ToolBase;
// import org.springframework.stereotype.Component; // (已改为 @Bean)

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * "工具" 策略工厂 (已解耦)
 * (此类由 LlmConfiguration 中的 @Bean 方法创建)
 *
 * @author hull
 * @since 2025/11/04
 */
public class ToolStrategyFactory {

    // K: toolName (String), V: 对应的策略实现 (ToolStrategy)
    private final Map<String, ToolStrategy> strategyMap;

    /**
     * 构造函数由Spring调用，自动注入所有 ToolStrategy 类型的Bean
     * (例如 QWeatherTool)
     */
    public ToolStrategyFactory(List<ToolStrategy> strategies) {
        this.strategyMap = strategies.stream()
                .collect(Collectors.toMap(ToolStrategy::getToolName, Function.identity()));
    }

    /**
     * 根据工具名称, 获取工具的 "执行" 策略
     */
    public ToolStrategy getStrategy(String toolName) {
        ToolStrategy strategy = strategyMap.get(toolName);
        if (strategy == null) {
            // 当 Agent 试图调用一个未注册的工具时，抛出异常
            throw new LlmException("未找到或不支持的 Tool: " + toolName + ". 当前支持的工具: " + strategyMap.keySet());
        }
        return strategy;
    }

    /**
     * 【修改】: 根据工具名称列表, 获取 *中立的* "定义" 列表
     * (此方法供 AgentStrategy 调用, 用于将定义"翻译"给LLM)
     *
     * @param toolNames API 调用者指定的工具列表 (例如 ["QWeatherTool"])
     * @return 中立的 ToolDefinition 列表
     */
    public List<ToolDefinition> getSpecificToolDefinitions(List<String> toolNames) {
        if (toolNames == null || toolNames.isEmpty()) {
            return Collections.emptyList();
        }

        return toolNames.stream()
                // 1. 过滤掉未注册的工具
                .filter(strategyMap::containsKey)
                // 2. 获取工具策略
                .map(this::getStrategy)
                // 3. 提取中立的定义
                .map(ToolStrategy::getToolDefinition)
                .collect(Collectors.toList());
    }
}