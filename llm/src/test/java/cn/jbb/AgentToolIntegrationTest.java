package cn.jbb;

import cn.jbb.core.ApiAgentRequest;
import cn.jbb.core.LlmRequest;
import cn.jbb.core.LlmResponse;
import cn.jbb.core.LlmVendor;
import cn.jbb.service.AgentService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 【新增】: Agent 与 Tool (MCP) 集成测试
 *
 * 此测试会加载完整的 Spring Boot 上下文，
 * 并真实调用 AgentService 来验证 Tool Calling 流程。
 *
 * 【重要】: 运行此测试前, 请确保 `application.yml` (或 `dev` profile)
 * 中已正确配置 `llm.alibaba.api-key` 和 `llm.qweather.api-key`。
 */
@SpringBootTest // 启动完整的 Spring Boot 应用
@ActiveProfiles("dev") // 确保加载 dev 配置 (包含 qweather.api-key)
public class AgentToolIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(AgentToolIntegrationTest.class);

    @Autowired
    private AgentService agentService;

    @Test
    @DisplayName("测试 Agent 调用 QWeatherTool (天气MCP)")
    void testAgentWithWeatherTool() {
        log.info("--- 1. 开始 Agent + QWeatherTool 集成测试 ---");

        // 1. 构建 LLM 请求
        LlmRequest llmRequest = LlmRequest.builder()
                .model("qwen-turbo") // 使用阿里的模型
                .message(LlmRequest.Message.builder()
                        .role("user")
                        .content("北京今天的天气怎么样？") // 提问
                        .build())
                .temperature(0.0)
                .build();

        // 2. 构建 Agent API 请求 (核心)
        ApiAgentRequest agentRequest = new ApiAgentRequest(
                LlmVendor.ALIBABA,  // 厂商: 阿里
                llmRequest,         // LLM请求
                List.of("QWeatherTool") // 【关键】: 指定使用天气工具
        );

        // 3. 调用 Agent 服务
        LlmResponse response = null;
        try {
            response = agentService.chat(
                    agentRequest.getVendor(),
                    agentRequest.getRequest(),
                    agentRequest.getTools()
            );
        } catch (Exception e) {
            log.error("Agent 服务调用失败: {}", e.getMessage(), e);
            fail("Agent 服务在测试中抛出异常", e);
        }


        // 4. 断言结果
        assertNotNull(response, "Agent 响应不应为 null");
        assertNotNull(response.getMessage(), "响应中的 Message 不应为 null");
        assertNotNull(response.getMessage().getContent(), "响应内容不应为 null");

        String content = response.getMessage().getContent();
        log.info("--- 2. Agent 最终响应 ---");
        log.info(content);

        // 5. 验证内容
        // 期望LLM在拿到天气JSON后，能总结出 "温度" 或 "天气" 相关的词
        boolean containsWeatherInfo = content.contains("温度") || content.contains("°C") ||
                content.contains("天气") || content.contains("风");

        assertTrue(containsWeatherInfo, "响应内容应包含天气信息 (如 '温度', '°C' 等)");
        assertEquals(LlmResponse.FinishReason.STOP, response.getFinishReason(), "Agent 应正常结束 (STOP)");

        log.info("--- 3. Agent + QWeatherTool 集成测试通过 ---");
    }

    @Test
    @DisplayName("测试 Agent 不带工具 (纯聊天)")
    void testAgentWithoutTools() {
        log.info("--- 1. 开始 Agent (无工具) 纯聊天测试 ---");

        LlmRequest llmRequest = LlmRequest.builder()
                .model("qwen-turbo")
                .message(LlmRequest.Message.builder()
                        .role("user")
                        .content("你好，你是谁？")
                        .build())
                .build();

        // 【关键】: tools 列表为空
        ApiAgentRequest agentRequest = new ApiAgentRequest(
                LlmVendor.ALIBABA,
                llmRequest,
                List.of()
        );

        LlmResponse response = agentService.chat(
                agentRequest.getVendor(),
                agentRequest.getRequest(),
                agentRequest.getTools()
        );

        assertNotNull(response, "Agent 响应不应为 null");
        assertNotNull(response.getMessage(), "响应中的 Message 不应为 null");
        assertNotNull(response.getMessage().getContent(), "响应内容不应为 null");

        String content = response.getMessage().getContent();
        log.info("--- 2. Agent 纯聊天响应 ---");
        log.info(content);

        assertTrue(content.length() > 5, "纯聊天应有回复内容");

        log.info("--- 3. Agent (无工具) 纯聊天测试通过 ---");
    }
}