package cn.jbb.agent;

import cn.jbb.core.LlmRequest;
import cn.jbb.core.LlmResponse;
import cn.jbb.core.LlmVendor;

import java.util.List;

/**
 * Agent 接口
 */
public interface AgentStrategy {
    /**
     * 获取模型名称映射
     */
    LlmVendor getVendorName();
    
    /**
     * 执行 Agent 调用
     */
    LlmResponse chatWithTools(LlmRequest request, List<String> toolNames);
}