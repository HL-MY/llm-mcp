package cn.jbb.config;

import cn.jbb.agent.AgentStrategy;
import cn.jbb.agent.impl.AlibabaAgentStrategy; // 【新增】: 导入实现类
import cn.jbb.factory.AgentStrategyFactory;
import cn.jbb.factory.LlmStrategyFactory;
import cn.jbb.factory.ToolStrategyFactory;
import cn.jbb.service.AgentService;
import cn.jbb.service.LlmService;
import cn.jbb.strategy.LlmStrategy;
import cn.jbb.tools.ToolStrategy;
import com.alibaba.dashscope.aigc.generation.Generation;
import com.alibaba.dashscope.utils.Constants;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tencentcloudapi.common.Credential;
import com.tencentcloudapi.common.profile.ClientProfile;
import com.tencentcloudapi.common.profile.HttpProfile;
import com.tencentcloudapi.hunyuan.v20230901.HunyuanClient;
import com.volcengine.ark.runtime.service.ArkService;
import okhttp3.OkHttpClient;
import org.slf4j.Logger; // 【新增】: 导入 Logger
import org.slf4j.LoggerFactory; // 【新增】: 导入 LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean; // 【新增】: 导入 ConditionalOnBean
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;

import jakarta.annotation.PostConstruct;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * LLM 自动配置类 (已修正 Bean 创建顺序)
 */
@Configuration
@EnableConfigurationProperties(LlmProperties.class)
public class LlmConfiguration {

    // 【新增】: 统一使用 Logger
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

    // --- 1. SDK 客户端 (最先创建) ---

    @Bean
    @ConditionalOnProperty(prefix = "llm.alibaba", name = "api-key")
    public Generation alibabaGenerationClient() {
        log.info("Creating Alibaba Generation client..."); // 【修正】: 使用 log.info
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

    // --- 2. 核心服务与工厂 (依赖 SDK 和策略) ---

    // (LLM 直通网关)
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

    /**
     * 【第 1 步】: 创建 ToolStrategyFactory
     */
    @Bean
    public ToolStrategyFactory toolStrategyFactory(List<ToolStrategy> strategies) {
        log.info("Creating ToolStrategyFactory with {} strategies.", strategies.size()); // 【修正】: 使用 log.info
        if (log.isDebugEnabled()) { // 【修正】: 使用 log.debug
            strategies.forEach(s -> log.debug("Found ToolStrategy: {}", s.getClass().getName()));
        }
        return new ToolStrategyFactory(strategies);
    }

    /**
     * 【第 2 步】: 创建 AgentStrategyFactory
     * (使用 @DependsOn 确保 ToolStrategyFactory 先创建，以便 alibabaAgentStrategy Bean 能被创建)
     */
    @Bean
    @DependsOn("toolStrategyFactory")
    public AgentStrategyFactory agentStrategyFactory(List<AgentStrategy> strategies) {
        // 此时，Spring 会正确地找到 alibabaAgentStrategy 并注入
        log.info("Creating AgentStrategyFactory with {} strategies.", strategies.size());
        if (strategies.isEmpty()) {
            log.warn("Warning: No AgentStrategy Beans were found. Agent functionality will be disabled.");
        } else {
            strategies.forEach(s -> log.info("Found AgentStrategy: {}", s.getClass().getName()));
        }
        return new AgentStrategyFactory(strategies);
    }

    /**
     * 【第 3 步】: 创建 AgentService
     */
    @Bean
    public AgentService agentService(AgentStrategyFactory factory, ObjectMapper objectMapper) {
        return new AgentService(factory, objectMapper);
    }

    /**
     * 【第 4 步】: 【关键修复】将 AgentStrategy 的创建从 @Component 移到 @Bean
     * 解决 @ConditionalOnBean(ToolStrategyFactory.class) 在 @Component 扫描时
     * 早于 ToolStrategyFactory @Bean 创建而导致 AlibabaAgentStrategy 无法加载的问题。
     */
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
    
    /**
     * 添加 ObjectMapper Bean，确保在需要的地方可以注入
     */
    @Bean
    public ObjectMapper objectMapper() {
        return new ObjectMapper();
    }
}