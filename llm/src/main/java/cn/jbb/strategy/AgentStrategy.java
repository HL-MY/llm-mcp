package cn.jbb.strategy;

import cn.jbb.core.LlmRequest; //
import cn.jbb.core.LlmResponse; //
import cn.jbb.core.LlmVendor; //

import java.util.List;

/**
 * "Agent" 策略接口
 * 负责编排 LLM 和 Tool
 *
 * @author hull
 * @since 2025/11/04
 */
public interface AgentStrategy { //
    /**
     * Agent 厂商的唯一标识符
     */
    LlmVendor getVendorName();

    /**
     * 执行 Agent 聊天 (带工具)
     * @param request 用户的原始请求
     * @param toolNames API 调用者指定的工具列表
     */
    LlmResponse chatWithTools(LlmRequest request, List<String> toolNames);
}
