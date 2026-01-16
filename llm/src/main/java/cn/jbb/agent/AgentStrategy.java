package cn.jbb.agent;

import cn.jbb.core.LlmRequest;
import cn.jbb.core.LlmResponse;
import cn.jbb.core.LlmVendor;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;

/**
 * Agent 策略接口
 * 不同厂商的 LLM 实现需遵循此规范。
 */
public interface AgentStrategy {
    /**
     * 获取当前策略对应的厂商标识
     * @return 厂商类型
     */
    LlmVendor getVendorName();

    /**
     * 执行带工具调用的聊天逻辑 (多轮思考循环)
     * @param request 请求参数
     * @param toolNames 可使用的工具列表
     * @return 最终响应
     */
    LlmResponse chatWithTools(LlmRequest request, List<String> toolNames);

    /**
     * 执行带工具调用的流式聊天逻辑
     * @param request 请求参数
     * @param toolNames 可使用的工具列表
     * @param emitter SSE 发射器
     */
    void streamChat(LlmRequest request, List<String> toolNames, SseEmitter emitter);
}
