package cn.jbb.config;

import cn.jbb.agent.AgentStrategy;
import cn.jbb.agent.impl.AlibabaAgentStrategy;
import cn.jbb.factory.AgentStrategyFactory;
import cn.jbb.factory.ToolStrategyFactory;
import cn.jbb.service.AgentService;
import cn.jbb.tools.ToolDefinition;
import cn.jbb.tools.ToolStrategy;
import cn.jbb.tools.impl.GenericApiTool;
import cn.jbb.tools.impl.QWeatherTool;
import com.alibaba.dashscope.aigc.generation.Generation;
import com.alibaba.dashscope.utils.Constants;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import okhttp3.OkHttpClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;

import jakarta.annotation.PostConstruct;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * LLM 自动配置类
 * 负责根据配置动态创建所有服务、工厂和策略 Bean
 */
@Configuration
@EnableConfigurationProperties(LlmProperties.class)
public class LlmConfiguration {

    private static final Logger log = LoggerFactory.getLogger(LlmConfiguration.class);

    private final LlmProperties properties;

    public LlmConfiguration(LlmProperties properties) {
        this.properties = properties;
    }

    /**
     * 初始化阿里API Key到SDK的全局常量中
     */
    @PostConstruct
    public void initAlibabaApiKey() {
        LlmProperties.AlibabaProps alibabaProps = properties.getAlibaba();
        if (alibabaProps != null && alibabaProps.getApiKey() != null) {
            Constants.apiKey = alibabaProps.getApiKey();
        }
    }

    // --- 1. 基础客户端 (只保留阿里和通用HTTP客户端) ---

    @Bean
    @ConditionalOnProperty(prefix = "llm.alibaba", name = "api-key")
    public Generation alibabaGenerationClient() {
        log.info("Creating Alibaba Generation client...");
        return new Generation();
    }

    // 已删除：arkService (豆包), hunyuanClient (腾讯) —— 现在都走通用 HTTP 协议

    @Bean
    public OkHttpClient okHttpClient() {
        log.info("Creating global OkHttpClient...");
        return new OkHttpClient.Builder()
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(120, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .build();
    }

    @Bean
    public ObjectMapper objectMapper() {
        return new ObjectMapper();
    }

    // --- 2. 核心服务与工厂 ---

    // 已删除：llmStrategyFactory (旧策略工厂)

    /**
     * 工具策略工厂
     * 负责加载原生工具 (Bean) 和 通用配置工具 (YAML)
     */
    @Bean
    public ToolStrategyFactory toolStrategyFactory(List<ToolStrategy> strategies,
                                                   LlmProperties properties,
                                                   OkHttpClient okHttpClient) {

        // 1. 先把已有的 Bean (如 QWeatherTool) 加进去
        List<ToolStrategy> allStrategies = new ArrayList<>(strategies);

        // 2. 动态加载配置文件里的通用工具
        if (properties.getTools() != null) {
            Gson gson = new Gson(); // 用 Gson 解析 Schema 字符串

            for (LlmProperties.GenericToolConfig config : properties.getTools()) {
                try {
                    // 构建 ToolDefinition
                    JsonObject props = gson.fromJson(config.getParametersJson(), JsonObject.class);
                    ToolDefinition def = ToolDefinition.builder()
                            .toolName(config.getName())
                            .description(config.getDescription())
                            .properties(props)
                            .build();

                    // 创建通用工具实例
                    GenericApiTool genericTool = new GenericApiTool(
                            config.getName(),
                            def,
                            config.getApiUrl(),
                            config.getMethod(),
                            config.getHeaders(),
                            okHttpClient
                    );

                    allStrategies.add(genericTool);
                    log.info("已加载通用 API 工具: [{}] -> {}", config.getName(), config.getApiUrl());

                } catch (Exception e) {
                    log.error("加载工具 [{}] 失败: {}", config.getName(), e.getMessage());
                }
            }
        }

        return new ToolStrategyFactory(allStrategies);
    }

    /**
     * Agent 策略工厂
     * 【修改点】：注入 properties, okHttpClient 等依赖，适配新构造函数
     */
    @Bean
    @DependsOn("toolStrategyFactory")
    public AgentStrategyFactory agentStrategyFactory(List<AgentStrategy> strategies,
                                                     LlmProperties properties,
                                                     OkHttpClient okHttpClient,
                                                     ObjectMapper objectMapper,
                                                     ToolStrategyFactory toolFactory) {
        log.info("Creating AgentStrategyFactory with {} native strategies.", strategies.size());
        // 使用新构造函数，将依赖传给工厂，以便它能现场 new 出 OpenAiAgentStrategy
        return new AgentStrategyFactory(strategies, properties, okHttpClient, objectMapper, toolFactory);
    }

    @Bean
    public AgentService agentService(AgentStrategyFactory factory) {
        return new AgentService(factory);
    }

    // --- 3. 策略实现 Bean ---

    @Bean
    @ConditionalOnProperty(prefix = "llm.alibaba", name = "api-key")
    @ConditionalOnBean({OkHttpClient.class, ToolStrategyFactory.class, Generation.class})
    public AgentStrategy alibabaAgentStrategy(OkHttpClient okHttpClient,
                                              ToolStrategyFactory toolFactory,
                                              ObjectMapper objectMapper,
                                              Generation generation) {
        log.info("Creating AlibabaAgentStrategy bean...");
        return new AlibabaAgentStrategy(okHttpClient, toolFactory, objectMapper, generation);
    }

    // --- 4. 天气工具配置 ---

    @Bean("cityIdCache")
    public Map<String, String> cityIdCache() {
        return new ConcurrentHashMap<>();
    }

    @Bean("weatherTool")
    @ConditionalOnProperty(prefix = "llm.qweather", name = "api-key")
    @ConditionalOnBean({OkHttpClient.class, Map.class})
    public ToolStrategy weatherTool(OkHttpClient okHttpClient,
                                    ObjectMapper objectMapper,
                                    LlmProperties properties,
                                    Map<String, String> cityIdCache) {
        log.info("Creating QWeatherTool bean...");
        return new QWeatherTool(okHttpClient, objectMapper, properties, cityIdCache);
    }
}