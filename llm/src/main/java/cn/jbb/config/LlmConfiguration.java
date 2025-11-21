package cn.jbb.config;

import cn.jbb.agent.AgentStrategy;
import cn.jbb.agent.impl.AlibabaAgentStrategy;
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
 * Agent 配置类
 *
 * @author jay
 */
@Configuration
@EnableConfigurationProperties(LlmProperties.class)
public class LlmConfiguration {

    private static final Logger log = LoggerFactory.getLogger(LlmConfiguration.class);
    private final LlmProperties properties;

    public LlmConfiguration(LlmProperties properties) {
        this.properties = properties;
    }

    @PostConstruct
    public void initAlibabaApiKey() {
        LlmProperties.AlibabaProps alibabaProps = properties.getAlibaba();
        if (alibabaProps != null && alibabaProps.getApiKey() != null) {
            Constants.apiKey = alibabaProps.getApiKey();
        }
    }

    // --- 1. 基础客户端 ---

    @Bean
    @ConditionalOnProperty(prefix = "llm.alibaba", name = "api-key")
    public Generation alibabaGenerationClient() {
        log.info("正在创建阿里巴巴AI代理策略实例...");
        return new Generation();
    }

    @Bean
    public OkHttpClient okHttpClient() {
        //添加中文的日志输出
        log.info("配置并创建大模型专用的 OkHttpClient...");

        // 1. 优化连接池
        // maxIdleConnections: 最大空闲连接数
        // keepAliveDuration: 连接保持存活时间
        ConnectionPool connectionPool = new ConnectionPool(50, 5, TimeUnit.MINUTES);

        // 2. 优化调度器 (Dispatcher)
        Dispatcher dispatcher = new Dispatcher();
        // maxRequests: 整个进程的最大并发请求数
        dispatcher.setMaxRequests(200);
        // maxRequestsPerHost: 单个域名的最大并发数
        dispatcher.setMaxRequestsPerHost(50);

        // 报错没影响，只是idea报错，不影响使用
        return new OkHttpClient.Builder()
                .connectionPool(connectionPool) // 注入连接池
                .dispatcher(dispatcher)         // 注入调度器
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(120, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                // 建议开启重试，防止网络抖动导致任务失败
                .retryOnConnectionFailure(true)
                .build();
    }

    @Bean
    public ObjectMapper objectMapper() {
        return new ObjectMapper();
    }

    // --- 2. 核心服务与工厂 ---

    /**
     * 工具策略工厂
     * 自动收集所有 @Component 注册的 ToolStrategy
     */
    @Bean
    public ToolStrategyFactory toolStrategyFactory(List<ToolStrategy> strategies) {
        log.info("ToolStrategyFactory 初始化完成，已加载 {} 个工具: {}",
                strategies.size(),
                strategies.stream().map(ToolStrategy::getToolName).toList());
        return new ToolStrategyFactory(strategies);
    }

    @Bean
    @DependsOn("toolStrategyFactory")
    public AgentStrategyFactory agentStrategyFactory(List<AgentStrategy> strategies,
                                                     LlmProperties properties,
                                                     OkHttpClient okHttpClient,
                                                     ObjectMapper objectMapper,
                                                     ToolStrategyFactory toolFactory) {
        log.info("工具策略工厂初始化完成，已加载 {} 个工具: ", strategies.size());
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
        log.info("正在创建阿里巴巴AI代理策略实例...");
        return new AlibabaAgentStrategy(okHttpClient, toolFactory, objectMapper, generation);
    }

}