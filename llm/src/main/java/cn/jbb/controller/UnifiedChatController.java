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

import java.util.Arrays;
import java.util.Collections;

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
}