package cn.jbb.tools.impl;

import cn.jbb.config.LlmProperties;
import cn.jbb.tools.ToolDefinition;
import cn.jbb.tools.ToolStrategy;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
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
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 综合天气工具
 * 改造：使用 @Component 自动注册，并内置缓存
 */
@Component
@ConditionalOnProperty(prefix = "llm.qweather", name = "api-key") // 只有配置了Key才加载
public class QWeatherTool implements ToolStrategy {

    private static final Logger log = LoggerFactory.getLogger(QWeatherTool.class);
    public static final String TOOL_NAME = "WeatherTool";

    private final OkHttpClient okHttpClient;
    private final ObjectMapper objectMapper;
    private final LlmProperties.QweatherProps qweatherProps;
    private final String apiKey;
    private final ToolDefinition toolDefinition;
    private final Gson gson = new Gson();

    // 缓存直接在内部自行管理，不再需要外部 Bean
    private final Map<String, String> cityIdCache = new ConcurrentHashMap<>();

    // Spring 会自动注入这些组件
    public QWeatherTool(OkHttpClient okHttpClient,
                        ObjectMapper objectMapper,
                        LlmProperties properties) {
        this.okHttpClient = okHttpClient;
        this.objectMapper = objectMapper;
        this.qweatherProps = properties.getQweather();
        this.apiKey = qweatherProps.getApiKey();
        this.toolDefinition = buildToolDefinition();

        // 简单的参数校验
        if (this.apiKey == null || this.apiKey.isBlank()) {
            throw new IllegalStateException("llm.qweather.api-key 未在配置中设置");
        }
        if (this.qweatherProps.getApiHost() == null) {
            throw new IllegalStateException("llm.qweather.api-host 未在配置中设置");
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
        JsonObject properties = new JsonObject();

        // 1a. 城市
        JsonObject cityParam = new JsonObject();
        cityParam.addProperty("type", "string");
        cityParam.addProperty("description", "需要查询天气的城市名称, 例如 '北京', '上海'");
        properties.add("city", cityParam);

        // 1b. 预报类型
        JsonObject forecastParam = new JsonObject();
        forecastParam.addProperty("type", "string");
        forecastParam.addProperty("description", "查询的类型。 'now' 表示实时天气, '3d' 表示未来3天预报。");
        forecastParam.add("enum", gson.toJsonTree(List.of("now", "3d")).getAsJsonArray());
        properties.add("forecast_type", forecastParam);

        return ToolDefinition.builder()
                .toolName(TOOL_NAME)
                .description("获取指定城市的实时天气或未来3天天气预报。")
                .properties(properties)
                .required(List.of("city"))
                .build();
    }

    @Override
    public String execute(JsonObject arguments) {
        if (!arguments.has("city")) {
            return "{\"error\": \"参数 'city' 不能为空\"}";
        }
        String city = arguments.get("city").getAsString();

        String forecastType = "now";
        if (arguments.has("forecast_type") && !arguments.get("forecast_type").isJsonNull()) {
            forecastType = arguments.get("forecast_type").getAsString();
        }

        log.debug("WeatherTool 执行: {}, 类型: {}", city, forecastType);

        try {
            String cityId = getCityId(city);
            if (cityId == null) {
                log.warn("Tool [WeatherTool] 无法找到城市ID: {}", city);
                return "{\"error\": \"找不到城市: " + city + "\"}";
            }

            if ("3d".equals(forecastType)) {
                return getWeatherForecast(cityId, "3d");
            } else {
                return getWeatherData(cityId);
            }

        } catch (Exception e) {
            log.error("Tool [WeatherTool] 调用异常: {}", e.getMessage(), e);
            return "{\"error\": \"调用天气API时发生内部异常: " + e.getMessage() + "\"}";
        }
    }

    private String getCityId(String city) throws IOException {
        // 1. 检查本地缓存
        String cachedId = this.cityIdCache.get(city);
        if (cachedId != null) {
            return cachedId;
        }

        String encodedCity = URLEncoder.encode(city, StandardCharsets.UTF_8);
        String url = String.format("%s/geo/v2/city/lookup?location=%s&key=%s",
                qweatherProps.getApiHost(), encodedCity, this.apiKey);

        Request request = new Request.Builder().url(url).get().build();

        try (Response response = okHttpClient.newCall(request).execute()) {
            if (!response.isSuccessful() || response.body() == null) {
                throw new IOException("GeoAPI 请求失败: " + response.code());
            }
            JsonNode root = objectMapper.readTree(response.body().string());
            if ("200".equals(root.path("code").asText())) {
                JsonNode locations = root.path("location");
                if (locations.isArray() && !locations.isEmpty()) {
                    String id = locations.get(0).path("id").asText(null);
                    if (id != null) {
                        this.cityIdCache.put(city, id); // 写入缓存
                        return id;
                    }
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
            if (!response.isSuccessful() || response.body() == null) throw new IOException("API Error");
            String responseBody = response.body().string();
            JsonNode root = objectMapper.readTree(responseBody);
            if ("200".equals(root.path("code").asText())) {
                JsonNode now = root.path("now");
                JsonObject result = new JsonObject();
                result.addProperty("temp", now.path("temp").asText());
                result.addProperty("text", now.path("text").asText());
                result.addProperty("windDir", now.path("windDir").asText());
                result.addProperty("humidity", now.path("humidity").asText());
                return gson.toJson(result);
            }
            return "{\"error\": \"获取实时天气失败\"}";
        }
    }

    private String getWeatherForecast(String cityId, String days) throws IOException {
        String url = String.format("%s/v7/weather/%s?location=%s&key=%s",
                qweatherProps.getApiHost(), days, cityId, this.apiKey);
        Request request = new Request.Builder().url(url).get().build();
        try (Response response = okHttpClient.newCall(request).execute()) {
            if (!response.isSuccessful() || response.body() == null) throw new IOException("API Error");
            String responseBody = response.body().string();
            JsonNode root = objectMapper.readTree(responseBody);
            if ("200".equals(root.path("code").asText())) {
                JsonNode daily = root.path("daily");
                if (daily.isArray()) {
                    JsonObject[] results = new JsonObject[daily.size()];
                    for (int i = 0; i < daily.size(); i++) {
                        JsonNode day = daily.get(i);
                        JsonObject result = new JsonObject();
                        result.addProperty("fxDate", day.path("fxDate").asText());
                        result.addProperty("tempMax", day.path("tempMax").asText());
                        result.addProperty("tempMin", day.path("tempMin").asText());
                        result.addProperty("textDay", day.path("textDay").asText());
                        results[i] = result;
                    }
                    return gson.toJson(results);
                }
                return "[]";
            }
            return "{\"error\": \"获取天气预报失败\"}";
        }
    }
}