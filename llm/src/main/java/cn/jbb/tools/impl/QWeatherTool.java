package cn.jbb.tools.impl;

import cn.jbb.config.LlmProperties;
import cn.jbb.tools.ToolDefinition;
import cn.jbb.tools.ToolStrategy;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 综合天气工具
 * <p>
 * 优化历史：
 * 1. @Component 自动注册
 * 2. 统一使用 Jackson 处理 JSON
 * 3. 引入 Caffeine 本地缓存，防止内存溢出
 */
@Component
@ConditionalOnProperty(prefix = "llm.qweather", name = "api-key")
public class QWeatherTool implements ToolStrategy {

    private static final Logger log = LoggerFactory.getLogger(QWeatherTool.class);
    public static final String TOOL_NAME = "WeatherTool";

    private final OkHttpClient okHttpClient;
    private final ObjectMapper objectMapper;
    private final LlmProperties.QweatherProps qweatherProps;
    private final String apiKey;
    private final ToolDefinition toolDefinition;

    private final Cache<String, String> cityIdCache = Caffeine.newBuilder()
            .maximumSize(1000)
            .expireAfterWrite(30, TimeUnit.DAYS)
            .build();

    public QWeatherTool(OkHttpClient okHttpClient,
                        ObjectMapper objectMapper,
                        LlmProperties properties) {
        this.okHttpClient = okHttpClient;
        this.objectMapper = objectMapper;
        this.qweatherProps = properties.getQweather();
        this.apiKey = qweatherProps.getApiKey();
        this.toolDefinition = buildToolDefinition();

        if (this.apiKey == null || this.apiKey.isBlank()) {
            throw new IllegalStateException("llm.qweather.api-key 未在配置中设置");
        }
    }

    @Override
    public String getToolName() {
        return TOOL_NAME;
    }

    @Override
    public ToolDefinition getToolDefinition() {
        return this.toolDefinition;
    }

    private ToolDefinition buildToolDefinition() {
        ObjectNode properties = objectMapper.createObjectNode();

        // 1a. 城市
        ObjectNode cityParam = objectMapper.createObjectNode();
        cityParam.put("type", "string");
        cityParam.put("description", "需要查询天气的城市名称, 例如 '北京', '上海'");
        properties.set("city", cityParam);

        // 1b. 预报类型
        ObjectNode forecastParam = objectMapper.createObjectNode();
        forecastParam.put("type", "string");
        forecastParam.put("description", "查询的类型。 'now' 表示实时天气, '3d' 表示未来3天预报。");

        ArrayNode enums = objectMapper.createArrayNode();
        enums.add("now").add("3d");
        forecastParam.set("enum", enums);

        properties.set("forecast_type", forecastParam);

        return ToolDefinition.builder()
                .toolName(TOOL_NAME)
                .description("获取指定城市的实时天气或未来3天天气预报。")
                .properties(properties)
                .required(List.of("city"))
                .build();
    }

    @Override
    public String execute(JsonNode arguments) {
        if (!arguments.has("city")) {
            return "{\"error\": \"参数 'city' 不能为空\"}";
        }
        String city = arguments.get("city").asText();

        String forecastType = "now";
        if (arguments.has("forecast_type") && !arguments.get("forecast_type").isNull()) {
            forecastType = arguments.get("forecast_type").asText();
        }

        log.debug("WeatherTool 执行: {}, 类型: {}", city, forecastType);

        try {
            String cityId = getCityId(city);
            if (cityId == null) {
                return "{\"error\": \"找不到城市: " + city + "\"}";
            }

            if ("3d".equals(forecastType)) {
                return getWeatherForecast(cityId, "3d");
            } else {
                return getWeatherData(cityId);
            }

        } catch (Exception e) {
            log.error("WeatherTool 执行异常", e);
            return "{\"error\": \"内部异常: " + e.getMessage() + "\"}";
        }
    }

    private String getCityId(String city) throws IOException {
        // 修改点：使用 Caffeine 获取缓存
        String cachedId = cityIdCache.getIfPresent(city);
        if (cachedId != null) {
            log.debug("城市ID缓存命中: {} -> {}", city, cachedId);
            return cachedId;
        }

        String encodedCity = URLEncoder.encode(city, StandardCharsets.UTF_8);
        String url = String.format("%s/geo/v2/city/lookup?location=%s&key=%s",
                qweatherProps.getApiHost(), encodedCity, this.apiKey);

        Request request = new Request.Builder().url(url).get().build();
        try (Response response = okHttpClient.newCall(request).execute()) {
            if (!response.isSuccessful() || response.body() == null) return null;

            JsonNode root = objectMapper.readTree(response.body().string());
            if ("200".equals(root.path("code").asText())) {
                JsonNode location = root.path("location");
                if (location.isArray() && !location.isEmpty()) {
                    String id = location.get(0).path("id").asText();
                    // 修改点：写入 Caffeine 缓存
                    cityIdCache.put(city, id);
                    return id;
                }
            }
            return null;
        }
    }

    private String getWeatherData(String cityId) throws IOException {
        String url = String.format("%s/v7/weather/now?location=%s&key=%s",
                qweatherProps.getApiHost(), cityId, this.apiKey);

        Request request = new Request.Builder().url(url).get().build();
        try (Response response = okHttpClient.newCall(request).execute()) {
            if (!response.isSuccessful() || response.body() == null) return "{\"error\": \"API Error\"}";

            JsonNode root = objectMapper.readTree(response.body().string());
            if ("200".equals(root.path("code").asText())) {
                JsonNode now = root.path("now");

                ObjectNode result = objectMapper.createObjectNode();
                result.put("temp", now.path("temp").asText());
                result.put("text", now.path("text").asText());
                result.put("windDir", now.path("windDir").asText());
                result.put("humidity", now.path("humidity").asText());

                return objectMapper.writeValueAsString(result);
            }
            return "{\"error\": \"API 业务错误: " + root.path("code").asText() + "\"}";
        }
    }

    private String getWeatherForecast(String cityId, String days) throws IOException {
        String url = String.format("%s/v7/weather/%s?location=%s&key=%s",
                qweatherProps.getApiHost(), days, cityId, this.apiKey);

        Request request = new Request.Builder().url(url).get().build();
        try (Response response = okHttpClient.newCall(request).execute()) {
            if (!response.isSuccessful() || response.body() == null) return "{\"error\": \"API Error\"}";

            JsonNode root = objectMapper.readTree(response.body().string());
            if ("200".equals(root.path("code").asText())) {
                JsonNode daily = root.path("daily");
                if (daily.isArray()) {
                    ArrayNode results = objectMapper.createArrayNode();
                    for (JsonNode day : daily) {
                        ObjectNode node = objectMapper.createObjectNode();
                        node.put("fxDate", day.path("fxDate").asText());
                        node.put("tempMax", day.path("tempMax").asText());
                        node.put("tempMin", day.path("tempMin").asText());
                        node.put("textDay", day.path("textDay").asText());
                        results.add(node);
                    }
                    return objectMapper.writeValueAsString(results);
                }
                return "[]";
            }
            return "{\"error\": \"API 业务错误\"}";
        }
    }
}