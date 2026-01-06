package cn.jbb.config;

import cn.jbb.tools.ApiMetadata;
import cn.jbb.tools.ToolStrategy;
import cn.jbb.tools.impl.GenericApiTool;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import okhttp3.OkHttpClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.data.redis.core.StringRedisTemplate; // 【新增】

import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 工具动态注册配置类
 * 负责：从集中配置文件中读取所有 API 元数据，并为每个 API 动态注册一个 GenericApiTool Bean。
 */
@Configuration
public class ToolRegistrationConfig {

    private static final Logger log = LoggerFactory.getLogger(ToolRegistrationConfig.class);
    private static final String METADATA_FILE = "api-metadata.json";

    private final ObjectMapper objectMapper;
    private final LlmProperties properties;
    private final OkHttpClient okHttpClient;
    // 【新增】：Redis Template 依赖
    private final StringRedisTemplate redisTemplate;
    private final AuthConfig authConfig;

    // 【修正构造函数】：注入 StringRedisTemplate
    public ToolRegistrationConfig(ObjectMapper objectMapper, LlmProperties properties, OkHttpClient okHttpClient, StringRedisTemplate redisTemplate, AuthConfig authConfig) {
        this.objectMapper = objectMapper;
        this.properties = properties;
        this.okHttpClient = okHttpClient;
        this.redisTemplate = redisTemplate;
        this.authConfig = authConfig;
    }

    /**
     * 动态创建所有 ToolStrategy 实例，由 ToolStrategyFactory 自动收集。
     */
    @Bean
    public List<ToolStrategy> dynamicallyRegisteredTools() {
        try {
            List<ApiMetadata> allApis = loadAllMarketApisFromJson();

            log.info("ToolRegistrationConfig 成功加载 {} 个 API 元数据。", allApis.size());

            // 为每个 API 元数据创建一个 GenericApiTool 实例并注册为 Bean
            return allApis.stream()
                    .map(metadata ->
                            new GenericApiTool(
                                    metadata,
                                    okHttpClient,
                                    objectMapper,
                                    properties,
                                    redisTemplate, // 【新增】：传递 RedisTemplate
                                    authConfig
                            )
                    )
                    .collect(Collectors.toList());

        } catch (Exception e) {
            log.error("动态注册工具失败，请检查 {} 文件配置", METADATA_FILE, e);
            return Collections.emptyList();
        }
    }

    /**
     * 从 resources 目录下读取并解析 API 元数据 JSON 文件。
     */
    private List<ApiMetadata> loadAllMarketApisFromJson() throws IOException {
        Resource resource = new ClassPathResource(METADATA_FILE);
        if (!resource.exists()) {
            log.warn("未找到 API 元数据文件：{}，跳过动态工具注册。", METADATA_FILE);
            return Collections.emptyList();
        }

        return objectMapper.readValue(resource.getInputStream(), new TypeReference<List<ApiMetadata>>() {});
    }
}