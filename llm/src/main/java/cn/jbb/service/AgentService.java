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
 * Agent 智能对话服务 ("总调度室")
 * 负责：收到请求 -> 找到厂商实现类 -> 执行对话/工具调用 -> 记录全链路日志和成本。
 */
@Slf4j
public class AgentService {
    private final AgentStrategyFactory factory;

    // 【新增】: 假设成本（例如：某主流模型每 1000 Tokens 估算 0.01 CNY）
    private static final double COST_PER_1K_TOKENS = 0.01;

    public AgentService(AgentStrategyFactory factory) {
        this.factory = factory;
    }

    /**
     * 核心聊天方法，处理 Agent 逻辑和全链路追踪。
     * @param vendor LLM 厂商标识
     * @param request LLM 请求内容
     * @param toolNames 允许使用的工具列表
     * @return 统一的 LlmResponse，包含计时信息。
     */
    public LlmResponse chat(LlmVendor vendor, LlmRequest request, List<String> toolNames) {
        long startTotalTime = System.currentTimeMillis(); // 记录总请求开始时间

        try {
            // 1. 获取厂商策略实现类
            AgentStrategy implementation = factory.getStrategy(vendor);

            // 2. 执行 Agent 逻辑
            LlmResponse response = implementation.chatWithTools(request, toolNames);

            long endTotalTime = System.currentTimeMillis();
            long totalDuration = endTotalTime - startTotalTime; // 全链路耗时

            // 提取 LLM 和 MCP 时间，默认 0L
            Long llmTime = response.getLlmCallTimeMs() != null ? response.getLlmCallTimeMs() : 0L;
            Long mcpTime = response.getMcpCallTimeMs() != null ? response.getMcpCallTimeMs() : 0L;

            // 【新增】: 成本监控 - 计算 Token 消耗和估算成本
            Long totalTokens = response.getUsage() != null ? response.getUsage().getTotalTokens() : 0L;
            double estimatedCost = (totalTokens / 1000.0) * COST_PER_1K_TOKENS;


            // 记录全链路追踪日志
            String logMsg = String.format("Agent 调用完成. 厂商: [%s], 模型: [%s]. " +
                            "全链路总耗时: %dms (LLM调用: %dms, MCP执行: %dms). " +
                            "Token消耗: %d, 估算成本: %.4f CNY",
                    vendor,
                    request.getModel(),
                    totalDuration,
                    llmTime,
                    mcpTime,
                    totalTokens,
                    estimatedCost);

            log.info(logMsg);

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