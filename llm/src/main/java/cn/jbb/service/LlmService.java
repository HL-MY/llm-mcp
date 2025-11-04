package cn.jbb.service;


import cn.jbb.core.LlmRequest;
import cn.jbb.core.LlmResponse;
import cn.jbb.core.LlmVendor;
import cn.jbb.exception.LlmException;
import cn.jbb.factory.LlmStrategyFactory;
import cn.jbb.strategy.LlmStrategy;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;

/**
 * LLM统一服务入口
 *
 * @author hull
 * @since 2025/10/17
 */
@Slf4j
public class LlmService {
    private final LlmStrategyFactory factory;
    private final ObjectMapper objectMapper; // 2. 注入 ObjectMapper

    /**
     * 3. 修改构造函数，接收 ObjectMapper
     */
    public LlmService(LlmStrategyFactory factory, ObjectMapper objectMapper) {
        this.factory = factory;
        this.objectMapper = objectMapper;
    }

    public LlmResponse chat(LlmVendor vendor, LlmRequest request) {
        long startTime = System.currentTimeMillis();
        // 4. INFO 日志用于追踪
        log.info("LLM请求开始. Vendor: [{}], Model: [{}]", vendor, request.getModel());

        // 5. 使用 DEBUG 级别打印结构化的完整请求（包含模型参数）
        if (log.isDebugEnabled()) {
            try {
                // 这将序列化 LlmRequest 对象，包括 model, messages, temperature, options 等所有字段
                log.debug("LLM完整请求 (JSON): {}", objectMapper.writeValueAsString(request));
            } catch (JsonProcessingException e) {
                log.warn("序列化 LlmRequest 为JSON时失败: {}", request.toString(), e); // 降级为 toString()
            }
        }

        try {
            LlmStrategy strategy = factory.getStrategy(vendor);
            LlmResponse response = strategy.chatCompletion(request);
            long duration = System.currentTimeMillis() - startTime;

            log.info("LLM请求成功. Vendor: [{}], Model: [{}], RequestId: [{}], Duration: [{}ms]",
                    vendor, request.getModel(), response.getId(), duration);

            // 6. 保留 INFO 日志用于快速查看回答和Usage
            if (response.getMessage() != null) {
                log.info("LLM响应内容: {}", response.getMessage().getContent());
            }
            log.info("LLM响应Usage: {}", response.getUsage());


            // 7. 使用 DEBUG 级别打印结构化的完整响应
            if (log.isDebugEnabled()) {
                try {
                    // 这将序列化 LlmResponse 对象，包括 id, message, usage, rawResponse 等
                    log.debug("LLM完整响应 (JSON): {}", objectMapper.writeValueAsString(response));
                } catch (JsonProcessingException e) {
                    log.warn("序列化 LlmResponse 为JSON时失败: {}", response.toString(), e); // 降级为 toString()
                }
            }

            return response;
        } catch (LlmException e) {
            // 8. 在异常日志中结构化地记录请求
            log.error("LLM业务逻辑异常. Vendor: [{}], Model: [{}], Error: {}", vendor, request.getModel(), e.getMessage());
            try {
                log.error("LLM异常请求 (JSON): {}", objectMapper.writeValueAsString(request), e);
            } catch (JsonProcessingException jsonE) {
                log.error("序列化失败的LLM异常请求: {}", request.toString(), jsonE);
            }
            throw e;
        } catch (Exception e) {
            long duration = System.currentTimeMillis() - startTime;
            // 9. 在未知错误日志中结构化地记录请求
            log.error("LLM请求发生未知错误. Vendor: [{}], Model: [{}], Duration: [{}ms]", vendor, request.getModel(), duration);
            try {
                log.error("LLM未知错误-请求 (JSON): {}", objectMapper.writeValueAsString(request), e);
            } catch (JsonProcessingException jsonE) {
                log.error("序列化失败的LLM未知错误-请求: {}", request.toString(), jsonE);
            }
            throw new LlmException("调用LLM服务时发生未知错误: " + e.getMessage(), e);
        }
    }
}