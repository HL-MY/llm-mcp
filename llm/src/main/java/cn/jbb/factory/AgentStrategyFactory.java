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

@Component
public class AgentStrategyFactory {

    // 存储 Spring 容器中已有的原生 Bean (如 AlibabaAgentStrategy)
    private final Map<LlmVendor, AgentStrategy> nativeStrategyMap;

    // 注入依赖，用于创建通用 Agent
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

        // 1. 收集所有原生实现的 Bean
        this.nativeStrategyMap = strategies.stream()
                .collect(Collectors.toMap(AgentStrategy::getVendorName, Function.identity()));
    }

    public AgentStrategy getStrategy(LlmVendor vendor) {
        // 2. 优先查找是否有原生的 Bean (比如 AlibabaAgentStrategy)
        if (nativeStrategyMap.containsKey(vendor)) {
            return nativeStrategyMap.get(vendor);
        }

        // 3. 如果没有原生 Bean，创建通用的 OpenAI 策略
        return createGenericOpenAiStrategy(vendor);
    }

    private AgentStrategy createGenericOpenAiStrategy(LlmVendor vendor) {
        String apiKey = null;
        String endpoint = null;

        // 根据厂商枚举，从配置类里取值
        switch (vendor) {
            case ALIBABA:
                // 理论上阿里应该走原生，但如果原生Bean未加载，这里作为兜底
                apiKey = properties.getAlibaba().getApiKey();
                // 阿里通常没有统一的 openai endpoint 配置在 properties 里，这里留空或需要额外配置
                // 如果你的 yaml 里有 endpoint 可以加，这里暂且置空，依靠 factory 逻辑 fallback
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
                // 腾讯混元在 properties 里是 secretId/secretKey
                // 如果使用 OpenAI 兼容接口，通常是用 Key 作为 Bearer Token
                apiKey = properties.getTencent().getSecretKey();
                endpoint = properties.getTencent().getEndpoint();
                break;
            default:
                throw new LlmException("未找到厂商 [" + vendor + "] 的 Agent 实现，且该厂商未配置通用 OpenAI 支持。");
        }

        if (apiKey == null || apiKey.isEmpty()) {
            throw new LlmException("厂商 [" + vendor + "] 的 API Key 未配置，无法创建 Agent。");
        }

        // 确保 Endpoint 也不为空
        if (endpoint == null || endpoint.isEmpty()) {
            // 针对 ALIBABA 这种可能没有 endpoint 的特殊情况做个容错，或者抛出异常
            if (vendor != LlmVendor.ALIBABA) {
                throw new LlmException("厂商 [" + vendor + "] 的 Endpoint 未配置");
            }
        }

        // 返回一个全新的、配置好的通用 Agent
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