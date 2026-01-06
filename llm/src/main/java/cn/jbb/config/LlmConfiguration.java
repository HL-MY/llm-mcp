package cn.jbb.config;

import cn.jbb.agent.AgentStrategy;
import cn.jbb.agent.impl.AlibabaAgentStrategy;
import cn.jbb.agent.impl.TencentAgentStrategy;
import cn.jbb.factory.AgentStrategyFactory;
import cn.jbb.factory.ToolStrategyFactory;
import cn.jbb.service.AgentService;
import cn.jbb.tools.ToolStrategy;
import com.alibaba.dashscope.aigc.generation.Generation;
import com.alibaba.dashscope.utils.Constants;
import com.fasterxml.jackson.databind.ObjectMapper;
import okhttp3.OkHttpClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;
import okhttp3.ConnectionPool;
import okhttp3.Dispatcher;
import jakarta.annotation.PostConstruct;

import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Agent 核心配置类
 * 负责：初始化 LLM 客户端、HttpClient、工具工厂和 Agent 策略工厂。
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
     * PostConstruct hook：初始化阿里云通义千问 SDK 的全局 API Key。
     */
    @PostConstruct
    public void initAlibabaApiKey() {
        LlmProperties.AlibabaProps alibabaProps = properties.getAlibaba();
        if (alibabaProps != null && alibabaProps.getApiKey() != null) {
            Constants.apiKey = alibabaProps.getApiKey();
        }
    }

    // --- 1. 基础客户端 ---

    /**
     * 创建阿里云 Qwen 的 Generation 客户端实例。
     * 仅在配置了 llm.alibaba.api-key 时创建。
     */
    @Bean
    @ConditionalOnProperty(prefix = "llm.alibaba", name = "api-key")
    public Generation alibabaGenerationClient() {
        return new Generation(); // 移除日志
    }

    /**
     * 配置并创建大模型专用的 OkHttpClient。
     * 优化了连接池、调度器和超时时间，适用于高并发长连接的LLM调用。
     */
    @Bean
    public OkHttpClient okHttpClient() {
        log.info("配置并创建大模型专用的 OkHttpClient...");

        // 配置连接池 (最大空闲连接50个，存活5分钟)
        ConnectionPool connectionPool = new ConnectionPool(50, 5, TimeUnit.MINUTES);

        // 配置调度器 (最大并发请求200，单域名并发50)
        Dispatcher dispatcher = new Dispatcher();
        dispatcher.setMaxRequests(200);
        dispatcher.setMaxRequestsPerHost(50);

        //noinspection KotlinInternalInJava
        return new OkHttpClient.Builder()
                .connectionPool(connectionPool) // 注入连接池
                .dispatcher(dispatcher)         // 注入调度器
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(120, TimeUnit.SECONDS) // 延长读取超时时间以适应LLM响应
                .writeTimeout(30, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true) // 开启重试
                .build();
    }

    /**
     * 提供一个全局的 Jackson ObjectMapper Bean
     */
    @Bean
    public ObjectMapper objectMapper() {
        return new ObjectMapper();
    }

    // --- 2. 核心服务与工厂 ---

    /**
     * 工具策略工厂：自动收集所有 ToolStrategy 实现，供 Agent 调用。
     */
    @Bean
    public ToolStrategyFactory toolStrategyFactory(List<ToolStrategy> strategies) {
        log.info("ToolStrategyFactory 初始化完成，已加载 {} 个工具: {}",
                strategies.size(),
                strategies.stream().map(ToolStrategy::getToolName).toList());
        return new ToolStrategyFactory(strategies);
    }

    /**
     * Agent 策略工厂：收集所有 AgentStrategy 实现，并负责按需创建通用 Agent。
     */
    @Bean
    @DependsOn("toolStrategyFactory")
    public AgentStrategyFactory agentStrategyFactory(List<AgentStrategy> strategies,
                                                     LlmProperties properties,
                                                     OkHttpClient okHttpClient,
                                                     ObjectMapper objectMapper,
                                                     ToolStrategyFactory toolFactory) {
        return new AgentStrategyFactory(strategies, properties, okHttpClient, objectMapper, toolFactory);
    }

    /**
     * Agent 核心服务 Bean：负责调度和全链路追踪。
     */
    @Bean
    public AgentService agentService(AgentStrategyFactory factory,
                                     ToolStrategyFactory toolFactory,
                                     LlmProperties llmProperties,
                                     RouterConfig routerConfig,
                                     ObjectMapper objectMapper) {
        return new AgentService(factory,toolFactory,llmProperties,routerConfig,objectMapper);
    }

    // --- 3. 策略实现 Bean ---

    /**
     * 阿里巴巴原生 Agent 策略实现 Bean。
     * 仅在配置和所需依赖都存在时创建。
     */
    @Bean
    @ConditionalOnProperty(prefix = "llm.alibaba", name = "api-key")
    @ConditionalOnBean({OkHttpClient.class, ToolStrategyFactory.class, Generation.class})
    public AgentStrategy alibabaAgentStrategy(OkHttpClient okHttpClient,
                                              ToolStrategyFactory toolFactory,
                                              ObjectMapper objectMapper,
                                              Generation generation) {
        // 保留最终的策略创建日志
        log.info("正在创建阿里巴巴AI代理策略实例...");
        return new AlibabaAgentStrategy(okHttpClient, toolFactory, objectMapper, generation);
    }

    /**
     * 腾讯原生 Agent 策略实现 Bean。
     * 仅在配置了 SecretId/SecretKey 时创建。
     */
    @Bean
    @ConditionalOnProperty(prefix = "llm.tencent", name = {"secret-id", "secret-key"})
    @ConditionalOnBean({OkHttpClient.class, ToolStrategyFactory.class})
    public AgentStrategy tencentAgentStrategy(LlmProperties properties,
                                              OkHttpClient okHttpClient,
                                              ToolStrategyFactory toolFactory,
                                              ObjectMapper objectMapper) {
        log.info("正在创建腾讯混元AI代理策略实例...");
        return new TencentAgentStrategy(
                properties.getTencent(),
                okHttpClient,
                toolFactory,
                objectMapper
        );
    }
}