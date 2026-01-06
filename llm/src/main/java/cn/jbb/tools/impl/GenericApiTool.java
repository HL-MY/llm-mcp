package cn.jbb.tools.impl;

import cn.jbb.config.AuthConfig;
import cn.jbb.config.LlmProperties;
import cn.jbb.exception.LlmException;
import cn.jbb.tools.ApiMetadata;
import cn.jbb.tools.ToolDefinition;
import cn.jbb.tools.ToolStrategy;
import cn.jbb.utils.HmacSignUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import okhttp3.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.util.DigestUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * 【核心通用工具】：动态 API 路由器和执行器 (已集成条件 Redis 缓存)。
 * 负责根据 ApiMetadata 执行所有类型的外部 API 调用，并动态处理多种鉴权方式。
 */
public class GenericApiTool implements ToolStrategy {

    private static final Logger log = LoggerFactory.getLogger(GenericApiTool.class);
    private static final MediaType JSON_TYPE = MediaType.get("application/json; charset=utf-8");

    private final ApiMetadata metadata;
    private final OkHttpClient okHttpClient;
    private final ObjectMapper objectMapper;

    private final String appCode;
    private final String thirdPartyApiKey;

    private final String sharedSecret;

    private final Long signatureTtl;

    // 【新增】：Redis 客户端
    private final StringRedisTemplate redisTemplate;

    // 【修改】：构造函数注入 LlmProperties 和 RedisTemplate
    public GenericApiTool(ApiMetadata metadata, OkHttpClient okHttpClient,
                          ObjectMapper objectMapper, LlmProperties properties,
                          StringRedisTemplate redisTemplate, AuthConfig authConfig) { // 【新增参数】
        this.metadata = metadata;
        this.okHttpClient = okHttpClient;
        this.objectMapper = objectMapper;

        // 获取所有 Keys
        this.appCode = properties.getMarket().getAppCode();
        this.thirdPartyApiKey = properties.getThirdParty() != null && properties.getThirdParty().getApiKey() != null
                ? properties.getThirdParty().getApiKey() : "";

        this.redisTemplate = redisTemplate; // 初始化 Redis 客户端

        this.sharedSecret = authConfig.getSharedSecret();
        this.signatureTtl = authConfig.getSignatureTtl();
    }

    @Override
    public String getToolName() {
        return this.metadata.getName();
    }

    @Override
    public ToolDefinition getToolDefinition() {
        // 将 ApiMetadata 转换为 LLM 需要的 ToolDefinition
        return ToolDefinition.builder()
                .toolName(metadata.getName())
                .description(metadata.getDescription())
                .properties(metadata.getProperties())
                .required(metadata.getRequired())
                .build();
    }

    /**
     * 【核心执行逻辑】：通用 HTTP 调用、条件缓存和结果处理
     * 【修改】：增强错误信息透传
     */
    @Override
    public String execute(JsonNode arguments) {
        log.info("[{}] Tool 执行：Host={}, Path={}", metadata.getName(), metadata.getHost(), metadata.getPath());

        // 1. 【条件缓存检查】：根据配置判断是否启用缓存
        final boolean isCacheEnabled = metadata.getCacheExpirySeconds() != null && metadata.getCacheExpirySeconds() > 0;
        final String cacheKey = isCacheEnabled ? generateCacheKey(arguments) : null;

        if (isCacheEnabled) {
            String cachedResult = redisTemplate.opsForValue().get(cacheKey);
            if (cachedResult != null) {
                log.info("[{}] 缓存命中，有效期: {}s", metadata.getName(), metadata.getCacheExpirySeconds());
                return cachedResult;
            }
        }

        // --- 缓存未命中，执行 API 调用 ---
        try {
            // 2. 参数准备和映射
            Map<String, String> params = argumentsToMap(arguments);

            // 3. 构造请求 URL
            HttpUrl.Builder urlBuilder = HttpUrl.parse(metadata.getHost() + metadata.getPath()).newBuilder();
            params.forEach(urlBuilder::addQueryParameter);
            String url = urlBuilder.build().toString();

            // 4. 构造请求头，并根据 AuthType 动态鉴权
            Request.Builder requestBuilder = new Request.Builder().url(url);
            String authType = metadata.getAuthType() != null ? metadata.getAuthType().toUpperCase() : "NONE";

            switch (authType) {
                case "APPCODE":
                    if (this.appCode == null || this.appCode.isEmpty()) {
                        throw new LlmException("APPCODE 未配置，无法调用工具: " + metadata.getName());
                    }
                    requestBuilder.header("Authorization", "APPCODE " + this.appCode);
                    break;
                case "BEARER_TOKEN":
                    if (this.thirdPartyApiKey == null || this.thirdPartyApiKey.isEmpty()) {
                        throw new LlmException("第三方 API Key (BEARER) 未配置，无法调用工具: " + metadata.getName());
                    }
                    requestBuilder.header("Authorization", "Bearer " + this.thirdPartyApiKey);
                    break;
                case "X_API_KEY":
                    if (this.thirdPartyApiKey == null || this.thirdPartyApiKey.isEmpty()) {
                        throw new LlmException("第三方 API Key (X-API-Key) 未配置，无法调用工具: " + metadata.getName());
                    }
                    requestBuilder.header("X-API-Key", this.thirdPartyApiKey);
                    break;
                case "SIGNATURE":
                    if (this.sharedSecret == null || this.sharedSecret.isEmpty() || this.signatureTtl == null) {
                        throw new LlmException("免鉴权密钥和有效期未配置，无法调用工具: " + metadata.getName());
                    }
                    long l = System.currentTimeMillis();
                    String nonce = UUID.randomUUID().toString();
                    String s = HmacSignUtil.generateSign(sharedSecret, metadata.getPath(), String.valueOf(l), nonce);
                    requestBuilder.header(HmacSignUtil.HEADER_SIGNATURE, s);
                    requestBuilder.header(HmacSignUtil.HEADER_NONCE, nonce);
                    requestBuilder.header(HmacSignUtil.HEADER_TIMESTAMP, String.valueOf(l));
                    break;
                case "NONE":
                default:
                    break;
            }

            // 5. 处理 GET/POST
            if ("POST".equalsIgnoreCase(metadata.getMethod())) {
                RequestBody body = RequestBody.create(objectMapper.writeValueAsString(params), JSON_TYPE);
                requestBuilder.post(body);
            } else {
                requestBuilder.get();
            }

            // 6. 执行 API 调用并处理结果
            try (Response response = okHttpClient.newCall(requestBuilder.build()).execute()) {
                // 确保读取 body，无论成功与否
                String rawBody = response.body() != null ? response.body().string() : "";

                if (!response.isSuccessful()) {
                    // API 返回非 2xx 状态码
                    log.error("[{}] API 调用失败，HTTP Code: {}，原始响应体：{}", metadata.getName(), response.code(), rawBody);

                    // 返回包含 HTTP 状态码和原始体内容的 JSON 错误给 LLM
                    return String.format("{\"error\": \"API调用失败\", \"tool\": \"%s\", \"http_code\": %d, \"raw_response\": %s}",
                            metadata.getName(), response.code(), rawBody);
                }

                String finalResult = extractAndTrimResult(rawBody);

                // 7. 【条件缓存写入】：只有在启用缓存且调用成功时才写入
                if (isCacheEnabled) {
                    redisTemplate.opsForValue().set(cacheKey, finalResult, metadata.getCacheExpirySeconds(), TimeUnit.SECONDS);
                    log.info("[{}] API 调用成功，数据已写入缓存，有效期: {}s。", metadata.getName(), metadata.getCacheExpirySeconds());
                }

                return finalResult;

            } catch (IOException e) {
                throw new LlmException("网络或IO错误: " + e.getMessage());
            }

        } catch (Exception e) {
            log.error("[{}] 通用工具执行失败", metadata.getName(), e);
            // 兜底错误处理
            String safeMessage = e.getMessage() != null ? e.getMessage().replace("\"", "'") : "Unknown Error";
            return String.format("{\"error\": \"工具执行系统错误\", \"tool\": \"%s\", \"details\": \"%s\"}",
                    metadata.getName(), safeMessage);
        }
    }

    /**
     * 根据工具名和参数生成稳定的缓存 Key
     */
    private String generateCacheKey(JsonNode arguments) {
        String baseKey = metadata.getName() + ":" + arguments.toString();
        // 使用 MD5 确保 Key 长度固定且唯一
        return "mcp:cache:" + DigestUtils.md5DigestAsHex(baseKey.getBytes(StandardCharsets.UTF_8));
    }

    private Map<String, String> argumentsToMap(JsonNode arguments) {
        Map<String, String> paramMap = new HashMap<>();
        arguments.fields().forEachRemaining(entry -> {
            String llmParamName = entry.getKey();
            String apiParamName = llmParamName;

            // 应用参数映射，将 LLM 参数名转换为 API 参数名
            if (metadata.getParamMapping() != null && metadata.getParamMapping().containsKey(llmParamName)) {
                apiParamName = metadata.getParamMapping().get(llmParamName);
            }
            paramMap.put(apiParamName, entry.getValue().asText());
        });
        return paramMap;
    }

    private String extractAndTrimResult(String rawBody) throws IOException {
        JsonNode root = objectMapper.readTree(rawBody);

        if (metadata.getResultPath() == null || metadata.getResultPath().isEmpty()) {
            return rawBody;
        }

        String[] pathSegments = metadata.getResultPath().split("\\.");
        JsonNode currentNode = root;

        for (String segment : pathSegments) {
            if (currentNode.has(segment)) {
                currentNode = currentNode.get(segment);
            } else {
                log.warn("[{}] 结果裁剪失败，路径 {} 不存在", metadata.getName(), metadata.getResultPath());
                return rawBody;
            }
        }

        return currentNode.toString();
    }
}