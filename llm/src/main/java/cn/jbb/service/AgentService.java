package cn.jbb.service;

import cn.jbb.agent.AgentStrategy;
import cn.jbb.core.LlmRequest;
import cn.jbb.core.LlmResponse;
import cn.jbb.core.LlmVendor;
import cn.jbb.exception.LlmException;
import cn.jbb.factory.AgentStrategyFactory;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;

import java.util.List;

/**
 * Agent 统一服务入口
 */
@Slf4j
public class AgentService {
    private final AgentStrategyFactory factory;
    private final ObjectMapper objectMapper;

    public AgentService(AgentStrategyFactory factory, ObjectMapper objectMapper) {
        this.factory = factory;
        this.objectMapper = objectMapper;
    }

    /**
     * 接收来自 Controller 的调用
     */
    public LlmResponse chat(LlmVendor vendor, LlmRequest request, List<String> toolNames) {
        long startTime = System.currentTimeMillis();
        log.info("Agent 请求开始. Vendor: [{}], Model: [{}], Tools: {}", vendor, request.getModel(), toolNames);

        if (log.isDebugEnabled()) {
            try {
                log.debug("Agent 完整请求 (JSON): {}", objectMapper.writeValueAsString(request));
            } catch (JsonProcessingException e) {
                log.warn("序列化 LlmRequest 为JSON时失败: {}", request.toString(), e);
            }
        }

        try {
            AgentStrategy strategy = factory.getStrategy(vendor);

                LlmResponse response = strategy.chatWithTools(request, toolNames);

            long duration = System.currentTimeMillis() - startTime;

            log.info("Agent 请求成功. Vendor: [{}], Model: [{}], RequestId: [{}], Duration: [{}ms]",
                    vendor, request.getModel(), response.getId(), duration);
            if (response.getMessage() != null) {
                log.info("Agent 响应内容: {}", response.getMessage().getContent());
            }

            return response;
        } catch (LlmException e) {
            log.error("Agent 业务逻辑异常. Vendor: [{}], Model: [{}], Error: {}", vendor, request.getModel(), e.getMessage());
            try {
                log.error("Agent 异常请求 (JSON): {}", objectMapper.writeValueAsString(request), e);
            } catch (JsonProcessingException jsonE) {
                log.error("序列化失败的 Agent 异常请求: {}", request.toString(), jsonE);
            }
            throw e;
        } catch (Exception e) {
            long duration = System.currentTimeMillis() - startTime;
            log.error("Agent 请求发生未知错误. Vendor: [{}], Model: [{}], Duration: [{}ms]", vendor, request.getModel(), duration);
            try {
                log.error("Agent 未知错误-请求 (JSON): {}", objectMapper.writeValueAsString(request), e);
            } catch (JsonProcessingException jsonE) {
                log.error("序列化失败的 Agent 未知错误-请求: {}", request.toString(), jsonE);
            }
            throw new LlmException("调用 Agent 服务时发生未知错误: " + e.getMessage(), e);
        }
    }
}