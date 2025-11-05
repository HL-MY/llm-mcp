package cn.jbb; // 包名保持一致

// 导入您截图中存在的类
import com.alibaba.dashscope.app.Application; //
import com.alibaba.dashscope.app.ApplicationParam; //
import com.alibaba.dashscope.app.ApplicationResult; //
import com.alibaba.dashscope.common.ResultCallback; //
import com.alibaba.dashscope.exception.ApiException; //
import com.alibaba.dashscope.exception.NoApiKeyException; //

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

// (移除了 import static com.alibaba.dashscope.common.DashScopeClient.builder;)

/**
 * 阿里官方 Dashscope SDK (使用 Application) 调用测试类。
 * * 修正版 V3：根据 2.12.0 JAR 包截图 (image_29a5e3.png, image_29a262.png)
 * * 1. 使用 client.init(apiKey)
 * * 2. 使用 ApiException
 */
public class McpSdkTest_Application_V3 {

    // --- 1. 配置您的测试参数 (与原文件一致) ---
    private static final String MCP_API_KEY = "sk-6f56c65f2bb846aabfde8dbdf8ab946d";
    private static final String APP_ID = "bailian_web_search";
    private static final String QUERY = "广州今天天气怎么样";

    public static void main(String[] args) throws NoApiKeyException, InterruptedException {
        // NoApiKeyException 存在于您的截图中
        System.out.println("--- 官方 SDK Application 测试开始 (V3 - 终极修正版) ---");
        System.out.println("使用 Key: " + MCP_API_KEY.substring(0, 10) + "...");
        System.out.println("使用 App ID: " + APP_ID);

        // 1. 创建并初始化客户端
        Application client = new Application(); //

        // *** 关键修正 V3.1 ***
        // 移除了不存在的 DashScopeClient.builder()
        // 改为直接传入 API Key
        client.init(MCP_API_KEY);

        // 2. 构建请求参数
        Map<String, Object> inputs = new HashMap<>();
        inputs.put("query", QUERY);
        inputs.put("count", 3);

        // 3. 构建 Application 请求
        // ApplicationParam 存在于您的截图中
        ApplicationParam request = ApplicationParam.builder()
                .appId(APP_ID)
                .inputs(inputs)
                .build();

        // 4. 发起流式调用 (异步)
        CountDownLatch latch = new CountDownLatch(1);
        System.out.println("发送请求: " + QUERY);
        System.out.println("--- 阿里服务器流式响应 (SDK) ---");

        // ResultCallback 和 ApplicationResult 均存在
        client.streamCall(request, new ResultCallback<ApplicationResult>() {

            @Override
            public void onSuccess(ApplicationResult result) {
                String content = result.getOutput().getText();
                if (content != null) {
                    System.out.print(content); // 使用 print 拼接流式输出
                }
            }

            @Override
            // *** 关键修正 V3.2 ***
            // 使用您截图中存在的 ApiException
            public void onFailure(ApiException e) {
                System.err.println("\n---");
                System.err.println("测试异常 (ApiException): " + e.getMessage());
                e.printStackTrace();
                latch.countDown();
            }

            @Override
            public void onComplete() {
                System.out.println("\n---");
                System.out.println("测试成功! 流式响应接收完毕。");
                latch.countDown();
            }
        });

        // 5. 等待异步调用完成
        boolean finished = latch.await(120, TimeUnit.SECONDS);

        if (!finished) {
            System.err.println("测试失败: 等待响应超时 (120s)。");
        }

        // 6. (可选) 关闭客户端
        client.close();
    }
}