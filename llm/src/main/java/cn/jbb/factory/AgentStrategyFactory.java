package cn.jbb.factory;

import cn.jbb.agent.AgentStrategy;
import cn.jbb.core.LlmVendor; // (复用)
import cn.jbb.exception.LlmException; // (复用)
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * "Agent" 策略工厂
 * (镜像 LlmStrategyFactory)
 *
 * @author hull
 * @since 2025/11/04
 */

public class AgentStrategyFactory {

    private final Map<LlmVendor, AgentStrategy> strategyMap;

    public AgentStrategyFactory(List<AgentStrategy> strategies) {
        System.out.println("Injected AgentStrategy count: " + strategies.size());
        strategies.forEach(s -> System.out.println("Found AgentStrategy: " + s.getClass().getName()));
        this.strategyMap = strategies.stream()
                .collect(Collectors.toMap(AgentStrategy::getVendorName, Function.identity()));
    }

    public AgentStrategy getStrategy(LlmVendor vendor) {
        AgentStrategy strategy = strategyMap.get(vendor);
        if (strategy == null) {
            throw new LlmException("未找到或不支持的 Agent 厂商: " + vendor + ". 当前支持的 Agent: " + strategyMap.keySet());
        }
        return strategy;
    }
}