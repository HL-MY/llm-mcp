package cn.jbb;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import okhttp3.*; //

import java.io.IOException;
import java.util.concurrent.TimeUnit;

/**
 * 独立的 MCP (WebSearch) 调用测试类。
 * * 如何运行:
 * 1. 确保 pom.xml 中有 okhttp3 和 gson 依赖。
 * 2. 在 IDE 中右键点击此类 -> Run 'McpManualTest.main()'。
 * 3. 查看控制台输出。
 */
public class McpManualTest {

    // --- 1. 配置您的测试参数 ---

    // 【关键】: 使用您专用的 MCP Key
    private static final String MCP_API_KEY = "sk-6f56c65f2bb846aabfde8dbdf8ab946d";

    // 【关键】: API 终结点
    private static final String MCP_ENDPOINT = "https://dashscope.aliyuncs.com/api/v1/mcps/WebSearch/sse";

    // 【关键】: MCP 模型 ID
    private static final String MCP_MODEL_ID = "bailian_web_search";

    // 要查询的问题
    private static final String QUERY = "广州今天天气怎么样";

    // --- 2. (无需修改) ---

    public static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
    private static final Gson gson = new Gson();

    public static void main(String[] args) {
        System.out.println("--- 独立 MCP 测试开始 ---");
        System.out.println("目标 URL: " + MCP_ENDPOINT);
        System.out.println("使用 Key: " + MCP_API_KEY.substring(0, 10) + "...");

        // 1. 创建客户端
        OkHttpClient client = new OkHttpClient.Builder()
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(120, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .build();

        // 2. 构建请求体 (使用我们最终确定的正确结构)
        JsonObject parametersJson = new JsonObject();
        parametersJson.addProperty("query", QUERY);
        parametersJson.addProperty("count", 3);

        JsonObject bodyJson = new JsonObject();
        bodyJson.addProperty("model", MCP_MODEL_ID);
        bodyJson.add("parameters", parametersJson);
        bodyJson.addProperty("stream", true);

        String jsonBody = gson.toJson(bodyJson);
        System.out.println("发送 JSON Body: " + jsonBody);

        // 3. 构建请求
        RequestBody body = RequestBody.create(jsonBody, JSON);
        Request httpRequest = new Request.Builder()
                .url(MCP_ENDPOINT)
                .header("Authorization", "Bearer " + MCP_API_KEY)
                .header("Accept", "text/event-stream")
                .post(body)
                .build();

        // 4. 发起调用
        try (Response response = client.newCall(httpRequest).execute()) {

            System.out.println("HTTP 状态码: " + response.code());

            String rawBodyString = response.body() != null ? response.body().string() : null;

            System.out.println("--- 阿里服务器原始响应 (Raw Body) ---");
            System.out.println("--START--");
            if (rawBodyString == null || rawBodyString.isEmpty()) {
                System.out.println("(响应体为空)");
            } else {
                System.out.println(rawBodyString);
            }
            System.out.println("--END--");

            if (!response.isSuccessful()) {
                System.err.println("测试失败: HTTP " + response.code());
                return;
            }
            if (rawBodyString == null || rawBodyString.isEmpty()) {
                System.err.println("测试失败: HTTP 200 但响应体为空 (请检查阿里控制台 MCP 服务是否开通)");
                return;
            }

            // 5. 检查是否收到了 'data:'
            if (rawBodyString.contains("data:")) {
                System.out.println("---");
                System.out.println("测试成功! 响应体中包含 'data:' 标记。");
            } else {
                System.err.println("---");
                System.err.println("测试失败! 响应体中未找到 'data:' 标记。 (返回了非预期的 JSON)");
            }

        } catch (IOException e) {
            System.err.println("测试异常 (IOException): " + e.getMessage());
            e.printStackTrace();
        }
    }
}