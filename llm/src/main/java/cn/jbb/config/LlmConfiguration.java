package cn.jbb.config;

import cn.jbb.agent.AgentStrategy;
import cn.jbb.agent.impl.AlibabaAgentStrategy;
import cn.jbb.factory.AgentStrategyFactory;
import cn.jbb.factory.LlmStrategyFactory;
import cn.jbb.factory.ToolStrategyFactory;
import cn.jbb.service.AgentService;
import cn.jbb.service.LlmService;
import cn.jbb.strategy.LlmStrategy;
import cn.jbb.tools.ToolDefinition;
import cn.jbb.tools.ToolStrategy;
import cn.jbb.tools.impl.GenericApiTool;
import cn.jbb.tools.impl.QWeatherTool;
import com.alibaba.dashscope.aigc.generation.Generation;
import com.alibaba.dashscope.utils.Constants;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.tencentcloudapi.common.Credential;
import com.tencentcloudapi.common.profile.ClientProfile;
import com.tencentcloudapi.common.profile.HttpProfile;
import com.tencentcloudapi.hunyuan.v20230901.HunyuanClient;
import com.volcengine.ark.runtime.service.ArkService;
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

    // --- 1. 基础客户端 (最先创建) ---

    @Bean
    @ConditionalOnProperty(prefix = "llm.alibaba", name = "api-key")
    public Generation alibabaGenerationClient() {
        log.info("Creating Alibaba Generation client...");
        return new Generation();
    }

    @Bean
    @ConditionalOnProperty(prefix = "llm.doubao", name = "api-key")
    public ArkService arkService() {
        log.info("Creating Doubao (Ark) client...");
        return ArkService.builder()
                .apiKey(properties.getDoubao().getApiKey())
                .baseUrl(properties.getDoubao().getEndpoint())
                .build();
    }

    @Bean
    @ConditionalOnProperty(prefix = "llm.tencent", name = "secret-id")
    public HunyuanClient hunyuanClient() {
        log.info("Creating Tencent Hunyuan client...");
        LlmProperties.TencentProps props = properties.getTencent();
        Credential cred = new Credential(props.getSecretId(), props.getSecretKey());
        HttpProfile httpProfile = new HttpProfile();
        httpProfile.setEndpoint(props.getEndpoint());
        ClientProfile clientProfile = new ClientProfile();
        clientProfile.setHttpProfile(httpProfile);
        return new HunyuanClient(cred, "", clientProfile);
    }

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

    // --- 2. 核心服务与工厂 (依赖 SDK 和策略) ---

    @Bean
    public LlmStrategyFactory llmStrategyFactory(List<LlmStrategy> strategies) {
        log.info("Creating LlmStrategyFactory with {} strategies.", strategies.size());
        if (log.isDebugEnabled()) {
            strategies.forEach(s -> log.debug("Found LlmStrategy: {}", s.getClass().getName()));
        }
        return new LlmStrategyFactory(strategies);
    }

    @Bean
    public LlmService llmService(LlmStrategyFactory factory, ObjectMapper objectMapper) {
        return new LlmService(factory, objectMapper);
    }

    // --- 3. Agent 智能网关的 Bean (增加依赖) ---

    @Bean
    public ToolStrategyFactory toolStrategyFactory(List<ToolStrategy> strategies,
                                                   LlmProperties properties,
                                                   OkHttpClient okHttpClient,
                                                   ObjectMapper objectMapper) {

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

    @Bean
    @DependsOn("toolStrategyFactory")
    public AgentStrategyFactory agentStrategyFactory(List<AgentStrategy> strategies) {
        log.info("Creating AgentStrategyFactory with {} strategies.", strategies.size());
        if (strategies.isEmpty()) {
            log.warn("Warning: No AgentStrategy Beans were found. Agent functionality will be disabled.");
        } else {
            strategies.forEach(s -> log.info("Found AgentStrategy: {}", s.getClass().getName()));
        }
        return new AgentStrategyFactory(strategies);
    }

    @Bean
    public AgentService agentService(AgentStrategyFactory factory, ObjectMapper objectMapper) {
        return new AgentService(factory, objectMapper);
    }

    // --- 4. Agent 和 Tool 策略实现 (作为 Bean 创建) ---

    @Bean
    @ConditionalOnProperty(prefix = "llm.alibaba", name = "api-key")
    @ConditionalOnBean({OkHttpClient.class, ToolStrategyFactory.class, Generation.class})
    public AgentStrategy alibabaAgentStrategy(OkHttpClient okHttpClient,
                                              ToolStrategyFactory toolFactory,
                                              ObjectMapper objectMapper,
                                              Generation generation) {

        log.info("Creating AlibabaAgentStrategy bean (Conditions met: ApiKey, OkHttpClient, ToolFactory, Generation)");
        return new AlibabaAgentStrategy(okHttpClient, toolFactory, objectMapper, generation);
    }

    // --- 天气工具缓存 ---
    @Bean("cityIdCache")
    public Map<String, String> cityIdCache() {
        // 创建一个线程安全的 Map 作为缓存
        return new ConcurrentHashMap<>();
    }

    /**
     * Bean 名称改为 weatherTool
     */
    @Bean("weatherTool") // <-- Bean 名称
    @ConditionalOnProperty(prefix = "llm.qweather", name = "api-key")
    @ConditionalOnBean({OkHttpClient.class, Map.class}) // <-- 修复：使用类类型而不是字符串
    public ToolStrategy weatherTool(OkHttpClient okHttpClient,
                                    ObjectMapper objectMapper,
                                    LlmProperties properties,
                                    Map<String, String> cityIdCache) { // 注入缓存
        log.info("Creating QWeatherTool bean (Conditions met: ApiKey, OkHttpClient, CityCache)");
        // 将缓存传递给工具
        return new QWeatherTool(okHttpClient, objectMapper, properties, cityIdCache);
    }
}