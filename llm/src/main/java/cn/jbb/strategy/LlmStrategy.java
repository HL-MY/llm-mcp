package cn.jbb.strategy;

import cn.jbb.core.LlmRequest;
import cn.jbb.core.LlmResponse;
import cn.jbb.core.LlmVendor;

/**
 * LLM厂商策略接口
 *
 * @author hull
 * @since 2025/10/17
 */
public interface LlmStrategy {
    /**
     * 获取厂商的唯一标识符。"
     */
    LlmVendor getVendorName();

    /**
     * 执行聊天补全的核心方法。
     */
    LlmResponse chatCompletion(LlmRequest request);

    /**
     * 提供一个默认的结束原因映射方法，消除实现类中的重复代码。
     */
    static LlmResponse.FinishReason mapFinishReason(String reason) {
        if (reason == null) {
            return LlmResponse.FinishReason.STOP;
        }

        switch (reason) {
            case "stop":
                return LlmResponse.FinishReason.STOP;
            case "length":
                return LlmResponse.FinishReason.LENGTH;
            case "tool_calls":
                return LlmResponse.FinishReason.TOOL_CALLS;
            default:
                // 默认返回STOP，保证健壮性
                return LlmResponse.FinishReason.STOP;
        }
    }
}