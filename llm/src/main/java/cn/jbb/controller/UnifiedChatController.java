package cn.jbb.controller;

import cn.jbb.common.R;
import cn.jbb.core.ApiUnifiedRequest;
import cn.jbb.core.LlmRequest;
import cn.jbb.core.LlmResponse;
import cn.jbb.service.AgentService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.CompletableFuture;

/**
 * 统一智能对话入口
 * 接收所有 LLM Agent 请求，分发给 AgentService 处理。
 */
@RestController
@RequestMapping("/api/v1/chat")
public class UnifiedChatController {

    private final AgentService agentService;

    @Autowired
    public UnifiedChatController(AgentService agentService) {
        this.agentService = agentService;
    }

    /**
     * 统一对话接口
     * 接收包含厂商、模型、消息和工具列表的请求，调用 Agent 服务执行。
     * @param apiRequest 统一的 Agent 请求 DTO (ApiAgentRequest)
     * @return 统一的响应体 R<LlmResponse>
     */
    @PostMapping("/completions")
    public R<LlmResponse> chat(@Valid @RequestBody ApiUnifiedRequest apiRequest) {
        // 确保工具列表非空
        if (apiRequest.getTools() == null) {
            apiRequest.setTools(Collections.emptyList());
        }

        // 调用核心服务执行 Agent 逻辑
        LlmResponse response = agentService.chat(
                apiRequest.getVendor(),
                apiRequest.getRequest(),
                apiRequest.getTools()
        );
        return R.success(response);
    }


    @PostMapping("/conversation")
    public LlmResponse conversation(@Valid @RequestBody ApiUnifiedRequest apiRequest) {
        // 工具
//        apiRequest.setTools(Arrays.asList("MarketWeatherTool", "OilPriceTool", "GoldPriceTool", "NewsTool", "ExchangeRateTool", "TimezoneTool", "StockInfoTool", "DoctorScheduleInfoTool", "DeptFloorInfoTool"));

        // 确保工具列表非空
        if (apiRequest.getTools() == null) {
            apiRequest.setTools(Collections.emptyList());
        }

        // 调用核心服务执行 Agent 逻辑
        LlmResponse response = agentService.chatNew(
                apiRequest.getVendor(),
                apiRequest.getRequest(),
                apiRequest.getTools()
        );
        return response;
    }

    /**
     * 流式输出
     * 改造返回类型为 SseEmitter
     */
    @PostMapping("/stream/conversation")
    public SseEmitter streamConversation(@Valid @RequestBody ApiUnifiedRequest apiRequest) {
        // 1. 创建 Emitter
        // 0L 表示无限超时。300000L (5分钟)
        System.out.println("enter /stream/conversation");
        SseEmitter emitter = new SseEmitter(0L);

        // 确保工具列表非空
        if (apiRequest.getTools() == null) {
            apiRequest.setTools(Collections.emptyList());
        }

        // 2. 异步执行业务逻辑，释放 Servlet 容器线程
        CompletableFuture.runAsync(() -> {
            try {
                // 调用 Service 层新的流式处理逻辑
                agentService.chatStream(
                        apiRequest.getVendor(),
                        apiRequest.getRequest(),
                        apiRequest.getTools(),
                        emitter
                );
            } catch (Exception e) {
                // 发生未捕获异常时，通过 SSE 发送错误事件，通知下游 Java 客户端
                try {
                    emitter.send(SseEmitter.event()
                            .name("error")
                            .data("Server Error: " + e.getMessage()));
                    emitter.completeWithError(e);
                } catch (Exception ex) {
                    // ignore if emitter is already closed
                }
            }
        });
        return emitter;
    }
}