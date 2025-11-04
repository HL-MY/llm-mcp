package cn.jbb.factory;

import cn.jbb.exception.LlmException; //
import cn.jbb.tools.ToolStrategy; //
// 【修正 1】: 导入 ToolBase
import com.alibaba.dashscope.tools.ToolBase;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * "工具" 策略工厂 (已修正)
 *
 * @author hull
 * @since 2025/11/04
 */
@Component
public class ToolStrategyFactory {

    private final Map<String, ToolStrategy> strategyMap;

    public ToolStrategyFactory(List<ToolStrategy> strategies) {
        this.strategyMap = strategies.stream()
                .collect(Collectors.toMap(ToolStrategy::getToolName, Function.identity()));
    }

    public ToolStrategy getStrategy(String toolName) {
        ToolStrategy strategy = strategyMap.get(toolName);
        if (strategy == null) {
            throw new LlmException("未找到或不支持的 Tool: " + toolName + ". 当前支持的工具: " + strategyMap.keySet());
        }
        return strategy;
    }

    /**
     * 【修正 2】: 返回 List<ToolBase>
     */
    public List<ToolBase> getSpecificToolDefinitions(List<String> toolNames) {
        if (toolNames == null || toolNames.isEmpty()) {
            return Collections.emptyList();
        }
        return toolNames.stream()
                .map(this::getStrategy)
                .map(ToolStrategy::getToolDefinition) // 现在返回的是 ToolBase
                .collect(Collectors.toList());
    }
}