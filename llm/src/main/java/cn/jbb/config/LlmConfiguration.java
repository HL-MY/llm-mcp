package cn.jbb.config;

import cn.jbb.factory.LlmStrategyFactory; //
import cn.jbb.service.LlmService; //
import cn.jbb.strategy.LlmStrategy; //
import com.alibaba.dashscope.aigc.generation.Generation; //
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

import javax.annotation.PostConstruct; // 1. 【新增】导入 PostConstruct
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * LLM 自动配置类 (已修正)
 */
@Configuration
@EnableConfigurationProperties(LlmProperties.class) //
public class LlmConfiguration {

    // 2. 【新增】注入 LlmProperties 字段
    private final LlmProperties properties; //

    // 3. 【新增】使用构造函数注入
    public LlmConfiguration(LlmProperties properties) {
        this.properties = properties;
    }

    /**
     * 【新增】: 在所有 Bean 初始化之前，先设置全局 APIKey
     * 这样所有阿里 SDK Bean 都能获取到
     */
    @PostConstruct
    public void initAlibabaApiKey() {
        LlmProperties.AlibabaProps alibabaProps = properties.getAlibaba(); //
        if (alibabaProps != null && alibabaProps.getApiKey() != null) { //
            Constants.apiKey = alibabaProps.getApiKey(); //
        }
    }

    /**
     * 阿里通义千问 (Qwen)
     * 【修改】: 移除参数，因为它现在从 @PostConstruct 获取 apiKey
     */
    @Bean
    @ConditionalOnProperty(prefix = "llm.alibaba", name = "api-key")
    public Generation alibabaGenerationClient() {
        // Constants.apiKey 已在 @PostConstruct 中设置
        return new Generation(); //
    }

    // --- 以下是你现有的 Bean，保持不变 ---

    @Bean
    @ConditionalOnProperty(prefix = "llm.doubao", name = "api-key") //
    public ArkService arkService() {
        return ArkService.builder()
                .apiKey(properties.getDoubao().getApiKey()) //
                .baseUrl(properties.getDoubao().getEndpoint()) //
                .build();
    }

    @Bean
    @ConditionalOnProperty(prefix = "llm.tencent", name = "secret-id") //
    public HunyuanClient hunyuanClient() {
        LlmProperties.TencentProps props = properties.getTencent(); //
        Credential cred = new Credential(props.getSecretId(), props.getSecretKey()); //
        HttpProfile httpProfile = new HttpProfile();
        httpProfile.setEndpoint(props.getEndpoint()); //
        ClientProfile clientProfile = new ClientProfile();
        clientProfile.setHttpProfile(httpProfile);
        return new HunyuanClient(cred, "", clientProfile); //
    }

    @Bean
    public OkHttpClient okHttpClient() { //
        return new OkHttpClient.Builder()
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(120, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .build();
    }

    @Bean
    public LlmStrategyFactory llmStrategyFactory(List<LlmStrategy> strategies) { //
        return new LlmStrategyFactory(strategies); //
    }

    @Bean
    public LlmService llmService(LlmStrategyFactory factory, ObjectMapper objectMapper) { //
        return new LlmService(factory, objectMapper); //
    }
}