package cn.jbb.tools.impl;

import cn.jbb.config.LlmProperties;
import cn.jbb.exception.LlmException;
import cn.jbb.tools.ToolStrategy;
import cn.jbb.tools.ToolDefinition;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map; // 【优化 3】: 导入 Map

/**
 * 【升级】: 综合天气工具 (原 QWeatherTool)
 * - 支持 "实时天气" (now)
 * - 支持 "3天预报" (3d)
 *
 * (此类由 LlmConfiguration 中的 @Bean 方法创建)
 */
public class QWeatherTool implements ToolStrategy {

    private static final Logger log = LoggerFactory.getLogger(QWeatherTool.class);

    public static final String TOOL_NAME = "WeatherTool";

    private final OkHttpClient okHttpClient;
    private final ObjectMapper objectMapper;
    private final LlmProperties.QweatherProps qweatherProps;
    private final String apiKey;
    private final ToolDefinition toolDefinition;
    private final Gson gson = new Gson();

    // 【优化 3】: 城市ID缓存字段
    private final Map<String, String> cityIdCache;

    public QWeatherTool(OkHttpClient okHttpClient,
                        ObjectMapper objectMapper,
                        LlmProperties properties,
                        Map<String, String> cityIdCache) { // 【优化 3】: 接收缓存
        this.okHttpClient = okHttpClient;
        this.objectMapper = objectMapper;
        this.qweatherProps = properties.getQweather();
        this.apiKey = qweatherProps.getApiKey();
        this.toolDefinition = buildToolDefinition();
        this.cityIdCache = cityIdCache; // 【优化 3】: 存储缓存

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

    /**
     * 【升级】: 构建工具定义
     * (此方法不变)
     */
    private ToolDefinition buildToolDefinition() {
        // 1. 定义参数
        JsonObject properties = new JsonObject();

        // 1a. 城市 (必需)
        JsonObject cityParam = new JsonObject();
        cityParam.addProperty("type", "string");
        cityParam.addProperty("description", "需要查询天气的城市名称, 例如 '北京', '上海'");
        properties.add("city", cityParam);

        // 1b. 预报类型 (可选)
        JsonObject forecastParam = new JsonObject();
        forecastParam.addProperty("type", "string");
        forecastParam.addProperty("description", "查询的类型。 'now' 表示实时天气, '3d' 表示未来3天预报。");
        // 1c. 限制 LLM 只能从这两个值中选择
        forecastParam.add("enum", gson.toJsonTree(List.of("now", "3d")).getAsJsonArray());
        properties.add("forecast_type", forecastParam);

        // 2. 构建并返回中立定义
        return ToolDefinition.builder()
                .toolName(TOOL_NAME)
                .description("获取指定城市的实时天气或未来3天天气预报。") // 描述也更新
                .properties(properties)
                .build();
    }

    /**
     * 【升级】: 核心 execute 方法
     * (此方法不变)
     */
    @Override
    public String execute(JsonObject arguments) {

        // 1. 获取 "city" 参数 (必需)
        if (!arguments.has("city")) {
            return "{\"error\": \"参数 'city' 不能为空\"}";
        }
        String city = arguments.get("city").getAsString();

        // 2. 获取 "forecast_type" (可选, 默认为 "now")
        String forecastType = "now";
        if (arguments.has("forecast_type") && !arguments.get("forecast_type").isJsonNull()) {
            forecastType = arguments.get("forecast_type").getAsString();
        }

        log.debug("Tool [WeatherTool] GATT: {}, city: {}, type: {}", TOOL_NAME, city, forecastType);

        try {
            // 3. (不变) 先获取 City ID
            String cityId = getCityId(city);
            if (cityId == null) {
                log.warn("Tool [WeatherTool] 无法找到城市ID: {}", city);
                return "{\"error\": \"找不到城市: " + city + "\"}";
            }
            log.debug("Tool [WeatherTool] 找到 City ID: {}", cityId);

            // 4. 【核心逻辑】: 根据类型调用不同的 API
            if ("3d".equals(forecastType)) {
                log.debug("Tool [WeatherTool] 执行3天预报查询...");
                return getWeatherForecast(cityId, "3d");
            } else {
                log.debug("Tool [WeatherTool] 执行实时天气查询...");
                return getWeatherData(cityId);
            }

        } catch (Exception e) {
            log.error("Tool [WeatherTool] 调用异常: {}", e.getMessage(), e);
            return "{\"error\": \"调用天气API时发生内部异常: " + e.getMessage() + "\"}";
        }
    }

    /**
     * 内部方法：调用和风天气 "城市搜索" API
     * (【优化 3】: 增加缓存逻辑)
     */
    private String getCityId(String city) throws IOException {

        // 【优化 3】: 1. 检查缓存
        String cachedId = this.cityIdCache.get(city);
        if (cachedId != null) {
            log.debug("Tool [WeatherTool] 缓存命中, City ID: {}", cachedId);
            return cachedId;
        }

        String encodedCity = URLEncoder.encode(city, StandardCharsets.UTF_8);
        String url = String.format("%s/geo/v2/city/lookup?location=%s&key=%s",
                qweatherProps.getApiHost(), encodedCity, this.apiKey);

        log.debug("GeoAPI 请求 URL: {}", url);

        Request request = new Request.Builder().url(url).get().build();

        try (Response response = okHttpClient.newCall(request).execute()) {
            if (!response.isSuccessful() || response.body() == null) {
                log.error("GeoAPI 请求失败, HTTP Code: {}", response.code());
                throw new IOException("GeoAPI 请求失败: " + response.code());
            }

            JsonNode root = objectMapper.readTree(response.body().string());
            if ("200".equals(root.path("code").asText())) {
                JsonNode locations = root.path("location");
                if (locations.isArray() && !locations.isEmpty()) {
                    String id = locations.get(0).path("id").asText(null);
                    if (id != null) {
                        // 【优化 3】: 2. 存入缓存
                        log.debug("Tool [WeatherTool] API 查询成功, 存入缓存: {} -> {}", city, id);
                        this.cityIdCache.put(city, id);
                        return id;
                    }
                }
            }
            log.warn("GeoAPI 业务错误: code={}, city={}", root.path("code").asText(), city);
            return null;
        }
    }

    /**
     * 内部方法：调用和风天气 "实时天气" API
     * (此方法不变)
     */
    private String getWeatherData(String cityId) throws IOException {
        String url = String.format("%s/v7/weather/now?location=%s&key=%s",
                qweatherProps.getApiHost(), cityId, this.apiKey);

        log.debug("WeatherAPI (now) 请求 URL: {}", url);

        Request request = new Request.Builder().url(url).get().build();

        try (Response response = okHttpClient.newCall(request).execute()) {
            if (!response.isSuccessful() || response.body() == null) {
                log.error("WeatherAPI(now) 请求失败, HTTP Code: {}", response.code());
                throw new IOException("WeatherAPI(now) 请求失败: " + response.code());
            }

            String responseBody = response.body().string();
            JsonNode root = objectMapper.readTree(responseBody);

            if ("200".equals(root.path("code").asText())) {
                // 只返回关键信息给LLM
                JsonNode now = root.path("now");
                JsonObject result = new JsonObject();
                result.addProperty("temp", now.path("temp").asText());
                result.addProperty("text", now.path("text").asText());
                result.addProperty("windDir", now.path("windDir").asText());
                result.addProperty("windScale", now.path("windScale").asText());
                result.addProperty("humidity", now.path("humidity").asText());
                return gson.toJson(result);
            } else {
                log.warn("WeatherAPI(now) 业务错误: code={}", root.path("code").asText());
                return "{\"error\": \"获取实时天气失败\", \"qweather_code\": \"" + root.path("code").asText() + "\"}";
            }
        }
    }

    /**
     * 【新增】: 内部方法：调用和风天气 "N天预报" API
     * (此方法不变)
     */
    private String getWeatherForecast(String cityId, String days) throws IOException {
        String url = String.format("%s/v7/weather/%s?location=%s&key=%s",
                qweatherProps.getApiHost(), days, cityId, this.apiKey);

        log.debug("WeatherAPI ({}) 请求 URL: {}", days, url);

        Request request = new Request.Builder().url(url).get().build();

        try (Response response = okHttpClient.newCall(request).execute()) {
            if (!response.isSuccessful() || response.body() == null) {
                log.error("WeatherAPI({}) 请求失败, HTTP Code: {}", days, response.code());
                throw new IOException("WeatherAPI(" + days + ") 请求失败: " + response.code());
            }

            String responseBody = response.body().string();
            JsonNode root = objectMapper.readTree(responseBody);

            if ("200".equals(root.path("code").asText())) {
                // 预报API返回的是 "daily" 数组, 我们只提取关键信息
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
                        result.addProperty("textNight", day.path("textNight").asText());
                        result.addProperty("windDirDay", day.path("windDirDay").asText());
                        result.addProperty("windScaleDay", day.path("windScaleDay").asText());
                        results[i] = result;
                    }
                    return gson.toJson(results);
                }
                return "[]";
            } else {
                log.warn("WeatherAPI({}) 业务错误: code={}", days, root.path("code").asText());
                return "{\"error\": \"获取天气预报失败\", \"qweather_code\": \"" + root.path("code").asText() + "\"}";
            }
        }
    }
}