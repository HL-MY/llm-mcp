package cn.jbb.service;

import cn.jbb.agent.AgentStrategy;
import cn.jbb.core.LlmRequest;
import cn.jbb.core.LlmResponse;
import cn.jbb.core.LlmVendor;
import cn.jbb.exception.LlmException;
import cn.jbb.factory.AgentStrategyFactory;
import lombok.extern.slf4j.Slf4j;

import java.util.List;

/**
 * Agent 智能对话服务
 * <p>
 * 这是整个系统的“总调度室”。
 * 它的核心工作是：收到请求 -> 找到对应的大模型厂商（如阿里、腾讯） -> 让那个厂商去执行对话或调用工具。
 */
@Slf4j
public class AgentService {
    private final AgentStrategyFactory factory;

    public AgentService(AgentStrategyFactory factory) {
        this.factory = factory;
    }

    /**
     * 接收来自 Controller 的调用
     */
    public LlmResponse chat(LlmVendor vendor, LlmRequest request, List<String> toolNames) {
        try {
            // 1. 找人干活：根据传入的厂商名字，从工厂里拿出专门对接那个厂商的实现类
            AgentStrategy implementation = factory.getStrategy(vendor);

            // 2. 开始执行：让这个实现类去和云端大模型交互
            LlmResponse response = implementation.chatWithTools(request, toolNames);

            if (response.getMessage() != null) {
                log.info("Agent 响应内容: {}", response.getMessage().getContent());
            }
            return response;

        } catch (LlmException e) {
            log.error("Agent 业务异常. 厂商: [{}], 模型: [{}], 错误信息: {}", vendor, request.getModel(), e.getMessage());
            throw e;
        } catch (Exception e) {
            log.error("Agent 系统未知错误", e);
            throw new LlmException("调用 Agent 服务时发生未知错误: " + e.getMessage(), e);
        }
    }
}