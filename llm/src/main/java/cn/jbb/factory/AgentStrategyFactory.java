package cn.jbb.factory;

import cn.jbb.agent.AgentStrategy;
import cn.jbb.agent.impl.OpenAiAgentStrategy;
import cn.jbb.config.LlmProperties;
import cn.jbb.core.LlmVendor;
import cn.jbb.exception.LlmException;
import com.fasterxml.jackson.databind.ObjectMapper;
import okhttp3.OkHttpClient;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Agent 策略工厂
 * 负责：根据厂商标识返回对应的 AgentStrategy 实现。
 * 优先返回原生实现，否则尝试创建通用的 OpenAI 兼容策略。
 */
@Component
public class AgentStrategyFactory {

    private final Map<LlmVendor, AgentStrategy> nativeStrategyMap;

    // 依赖注入，用于创建通用 Agent
    private final LlmProperties properties;
    private final OkHttpClient okHttpClient;
    private final ObjectMapper objectMapper;
    private final ToolStrategyFactory toolFactory;

    public AgentStrategyFactory(List<AgentStrategy> strategies,
                                LlmProperties properties,
                                OkHttpClient okHttpClient,
                                ObjectMapper objectMapper,
                                ToolStrategyFactory toolFactory) {
        this.properties = properties;
        this.okHttpClient = okHttpClient;
        this.objectMapper = objectMapper;
        this.toolFactory = toolFactory;

        // 1. 收集所有原生实现的 Bean (如 AlibabaAgentStrategy)
        this.nativeStrategyMap = strategies.stream()
                .collect(Collectors.toMap(AgentStrategy::getVendorName, Function.identity()));
    }

    /**
     * 根据厂商标识获取 Agent 策略实现
     * 优先查找原生实现，找不到则创建通用策略。
     */
    public AgentStrategy getStrategy(LlmVendor vendor) {
        // 2. 优先查找是否有原生的实现类
        if (nativeStrategyMap.containsKey(vendor)) {
            return nativeStrategyMap.get(vendor);
        }

        // 3. 如果没有原生实现，创建通用的 OpenAI 兼容策略
        return createGenericOpenAiStrategy(vendor);
    }

    /**
     * 创建一个通用的 OpenAI 兼容 Agent 策略实例
     */
    private AgentStrategy createGenericOpenAiStrategy(LlmVendor vendor) {
        String apiKey = null;
        String endpoint = null;

        // 根据厂商枚举，从配置类里获取 Key 和 Endpoint
        switch (vendor) {
            case ALIBABA:
                apiKey = properties.getAlibaba().getApiKey();
                break;
            case DEEPSEEK:
                apiKey = properties.getDeepseek().getApiKey();
                endpoint = properties.getDeepseek().getEndpoint();
                break;
            case KIMI:
                apiKey = properties.getKimi().getApiKey();
                endpoint = properties.getKimi().getEndpoint();
                break;
            case ZHIPU:
                apiKey = properties.getZhipu().getApiKey();
                endpoint = properties.getZhipu().getEndpoint();
                break;
            case MEITUAN:
                apiKey = properties.getMeituan().getApiKey();
                endpoint = properties.getMeituan().getEndpoint();
                break;
            case DOUBAO:
                apiKey = properties.getDoubao().getApiKey();
                endpoint = properties.getDoubao().getEndpoint();
                break;
            case BAIDU:
                apiKey = properties.getBaidu().getApiKey();
                endpoint = properties.getBaidu().getEndpoint();
                break;
            case TENCENT:
                // 腾讯认证方式特殊，不支持通用 OpenAI 接口
                throw new LlmException("厂商 [" + vendor + "] 需要原生 Agent 实现，不支持通用 OpenAI 兼容接口。");
            default:
                throw new LlmException("未找到厂商 [" + vendor + "] 的 Agent 实现，且该厂商未配置通用 OpenAI 支持。");
        }

        if (apiKey == null || apiKey.isEmpty()) {
            throw new LlmException("厂商 [" + vendor + "] 的 API Key 未配置，无法创建 Agent。");
        }

        if (endpoint == null || endpoint.isEmpty()) {
            if (vendor != LlmVendor.ALIBABA) {
                throw new LlmException("厂商 [" + vendor + "] 的 Endpoint 未配置");
            }
        }

        // 返回一个全新的通用 Agent
        return new OpenAiAgentStrategy(
                vendor,
                endpoint,
                apiKey,
                okHttpClient,
                objectMapper,
                toolFactory
        );
    }
}