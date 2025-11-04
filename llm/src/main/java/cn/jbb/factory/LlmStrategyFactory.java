package cn.jbb.factory;


import cn.jbb.core.LlmVendor;
import cn.jbb.exception.LlmException;
import cn.jbb.strategy.LlmStrategy;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * LLM策略工厂
 *
 * @author hull
 * @since 2025/10/17
 */
public class LlmStrategyFactory {
    private final Map<LlmVendor, LlmStrategy> strategyMap;

    /**
     * 构造函数由Spring调用，自动注入所有 LlmStrategy 类型的Bean
     */
    public LlmStrategyFactory(List<LlmStrategy> strategies) {
        this.strategyMap = strategies.stream()
                .collect(Collectors.toMap(LlmStrategy::getVendorName, Function.identity()));
    }

    public LlmStrategy getStrategy(LlmVendor vendor) {
        LlmStrategy strategy = strategyMap.get(vendor);
        if (strategy == null) {
            throw new LlmException("未找到或不支持的LLM厂商: " + vendor + ". 当前支持的厂商: " + strategyMap.keySet());
        }
        return strategy;
    }
}