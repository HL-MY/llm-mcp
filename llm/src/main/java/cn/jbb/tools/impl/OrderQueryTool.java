package cn.jbb.tools.impl;

import cn.jbb.tools.ToolDefinition;
import cn.jbb.tools.ToolStrategy;
import com.google.gson.JsonObject;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 【方式二实现】：专用 Java 类定义的工具
 * 这是一个查询订单的工具，它不再依赖 YAML 配置，而是直接写在代码里。
 */
@Slf4j
@Component // <--- 【关键点 1】: 加上这个注解，Spring 启动时会自动把它加入工具箱
public class OrderQueryTool implements ToolStrategy {

    // 定义工具的唯一名称，LLM 会根据这个名字来调用
    public static final String TOOL_NAME = "OrderQueryTool";

    @Override
    public String getToolName() {
        return TOOL_NAME;
    }

    /**
     * 【关键点 2】: 在 Java 代码里定义工具的 "说明书" (Schema)
     * 相比 YAML 字符串，这里利用 Gson 对象构建，不容易出错，结构更清晰。
     */
    @Override
    public ToolDefinition getToolDefinition() {
        // 1. 定义参数列表
        JsonObject properties = new JsonObject();

        // 参数 A: 订单号 (必填)
        JsonObject orderIdParam = new JsonObject();
        orderIdParam.addProperty("type", "string");
        orderIdParam.addProperty("description", "需要查询的订单编号，例如: ORDER_20250101");
        properties.add("orderId", orderIdParam);

        // 参数 B: 是否查询详情 (选填)
        JsonObject detailParam = new JsonObject();
        detailParam.addProperty("type", "boolean");
        detailParam.addProperty("description", "是否需要返回详细的商品列表，默认为 false");
        properties.add("includeItems", detailParam);

        // 2. 构建定义对象
        return ToolDefinition.builder()
                .toolName(TOOL_NAME)
                .description("根据订单号查询订单的状态、金额和发货信息。") // 给 LLM 看的描述
                .properties(properties)
                .build();
    }

    /**
     * 【关键点 3】: 真正的执行逻辑
     * 这里是纯 Java 代码，你可以写任何逻辑：查数据库、调 HTTP、写日志、if-else 判断等。
     */
    @Override
    public String execute(JsonObject arguments) {
        log.info("收到 LLM 的调用请求，工具: {}, 参数: {}", TOOL_NAME, arguments);

        // 1. 获取参数 (安全起见，最好做非空判断)
        if (!arguments.has("orderId")) {
            return "{\"error\": \"订单号不能为空\"}";
        }
        String orderId = arguments.get("orderId").getAsString();

        // 处理可选参数
        boolean includeItems = false;
        if (arguments.has("includeItems") && !arguments.get("includeItems").isJsonNull()) {
            includeItems = arguments.get("includeItems").getAsBoolean();
        }

        // 2. 执行业务逻辑 (这里模拟查库或调接口)
        // 真实场景中，你可以注入 Service，比如: orderService.query(orderId)
        String resultJson = mockQueryDatabase(orderId, includeItems);

        log.info("工具执行完成，返回结果: {}", resultJson);
        return resultJson;
    }

    /**
     * 模拟业务查询逻辑
     */
    private String mockQueryDatabase(String orderId, boolean includeItems) {
        // 简单的模拟逻辑
        if ("ORDER_ERROR".equals(orderId)) {
            return "{\"status\": \"FAILED\", \"message\": \"订单不存在\"}";
        }

        // 构建返回的 JSON
        JsonObject result = new JsonObject();
        result.addProperty("orderId", orderId);
        result.addProperty("status", "SHIPPED"); // 已发货
        result.addProperty("amount", "299.00");
        result.addProperty("logistics", "顺丰速运 SF12345678");

        if (includeItems) {
            result.addProperty("items", "[iPhone 15 Case, USB-C Cable]");
        }

        return result.toString();
    }
}