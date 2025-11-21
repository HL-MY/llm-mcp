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

    // 注入这堆东西，是为了给 OpenAiAgentStrategy 供货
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
        // 2. 优先查找是否有原生的 Bean (比如阿里)
        if (nativeStrategyMap.containsKey(vendor)) {
            return nativeStrategyMap.get(vendor);
        }

        // 3. 如果没有原生 Bean，检查是否是支持 OpenAI 协议的厂商
        // 如果是，现场 new 一个通用的 Agent 实例返回
        return createGenericOpenAiStrategy(vendor);
    }

    private AgentStrategy createGenericOpenAiStrategy(LlmVendor vendor) {
        String apiKey = null;
        String endpoint = null;

        // 根据厂商枚举，从配置类里取值
        switch (vendor) {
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
            // 可以在这里继续加...
            default:
                throw new LlmException("未找到厂商 [" + vendor + "] 的 Agent 实现，且该厂商未配置通用 OpenAI 支持。");
        }

        if (apiKey == null || apiKey.isEmpty()) {
            throw new LlmException("厂商 [" + vendor + "] 的 API Key 未配置，无法创建 Agent。");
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