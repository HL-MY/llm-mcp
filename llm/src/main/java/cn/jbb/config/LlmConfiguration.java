package cn.jbb.config;

import cn.jbb.agent.AgentStrategy;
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
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
// 【新增】: 导入 DependsOn 来强制指定加载顺序
import org.springframework.context.annotation.DependsOn;

import jakarta.annotation.PostConstruct; // 【修正】: 导入 jakarta.annotation.PostConstruct
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * LLM 自动配置类 (已修正 Bean 创建顺序)
 */
@Configuration
@EnableConfigurationProperties(LlmProperties.class) //
public class LlmConfiguration {

    private final LlmProperties properties;

    public LlmConfiguration(LlmProperties properties) {
        this.properties = properties;
    }

    @PostConstruct
    public void initAlibabaApiKey() {
        LlmProperties.AlibabaProps alibabaProps = properties.getAlibaba(); //
        if (alibabaProps != null && alibabaProps.getApiKey() != null) { //
            Constants.apiKey = alibabaProps.getApiKey(); //
        }
    }

    // --- 1. SDK 客户端 (最先创建) ---
    // (这部分 4 个 Bean 保持不变)
    @Bean
    @ConditionalOnProperty(prefix = "llm.alibaba", name = "api-key")
    public Generation alibabaGenerationClient() {
        System.out.println("Creating Alibaba Generation client");
        return new Generation();
    }

    @Bean
    @ConditionalOnProperty(prefix = "llm.doubao", name = "api-key")
    public ArkService arkService() {
        return ArkService.builder()
                .apiKey(properties.getDoubao().getApiKey()) //
                .baseUrl(properties.getDoubao().getEndpoint()) //
                .build();
    }

    @Bean
    @ConditionalOnProperty(prefix = "llm.tencent", name = "secret-id")
    public HunyuanClient hunyuanClient() {
        LlmProperties.TencentProps props = properties.getTencent(); //
        Credential cred = new Credential(props.getSecretId(), props.getSecretKey()); //
        HttpProfile httpProfile = new HttpProfile();
        httpProfile.setEndpoint(props.getEndpoint()); //
        ClientProfile clientProfile = new ClientProfile();
        clientProfile.setHttpProfile(httpProfile);
        return new HunyuanClient(cred, "", clientProfile);
    }

    @Bean
    public OkHttpClient okHttpClient() {
        return new OkHttpClient.Builder()
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(120, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .build();
    }

    // --- 2. 核心服务与工厂 (依赖 SDK 和策略) ---

    // (你已有的 LLM 直通网关)
    @Bean
    public LlmStrategyFactory llmStrategyFactory(List<LlmStrategy> strategies) {
        return new LlmStrategyFactory(strategies); //
    }

    @Bean
    public LlmService llmService(LlmStrategyFactory factory, ObjectMapper objectMapper) {
        return new LlmService(factory, objectMapper); //
    }

    // --- 3. 【修正】: Agent 智能网关的 Bean (增加依赖) ---

    /**
     * 【第 1 步】: 创建 ToolStrategyFactory
     * (这个 Bean 必须先于 AlibabaAgentStrategy 和 AgentStrategyFactory 创建)
     */
    @Bean
    public ToolStrategyFactory toolStrategyFactory(List<ToolStrategy> strategies) {
        System.out.println("Creating ToolStrategyFactory with " + strategies.size() + " strategies");
        strategies.forEach(s -> System.out.println("ToolStrategy: " + s.getClass().getName()));
        return new ToolStrategyFactory(strategies); //
    }

    /**
     * 【第 2 步】: 创建 AgentStrategyFactory
     * 【关键修正】: 添加 @DependsOn("toolStrategyFactory")。
     * 这会强制 Spring 必须先创建 toolStrategyFactory Bean，
     * 这就保证了 AlibabaAgentStrategy 的 @ConditionalOnBean(ToolStrategyFactory.class) 条件
     * 在 Spring 检查 AgentStrategy 列表时 100% 已经满足。
     */
    @Bean
    @DependsOn("toolStrategyFactory")
    public AgentStrategyFactory agentStrategyFactory(List<AgentStrategy> strategies) {
        // 此时，Spring 会正确地找到 AlibabaAgentStrategy 并注入
        return new AgentStrategyFactory(strategies); //
    }

    /**
     * 【第 3 步】: 创建 AgentService
     */
    @Bean
    public AgentService agentService(AgentStrategyFactory factory, ObjectMapper objectMapper) {
        return new AgentService(factory, objectMapper); //
    }
}