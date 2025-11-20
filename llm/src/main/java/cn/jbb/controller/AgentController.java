package cn.jbb.controller;

import cn.jbb.core.ApiAgentRequest;
import cn.jbb.core.LlmResponse;
import cn.jbb.service.AgentService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Agent 统一 API 入口
 */
@RestController
@RequestMapping("/api/v1/agent")
public class AgentController {

    private final AgentService agentService;

    @Autowired
    public AgentController(AgentService agentService) {
        this.agentService = agentService;
    }

    /**
     * 统一 Agent 聊天补全接口 (带工具)
     */
    @PostMapping("/chat")
    public LlmResponse chat(@Valid @RequestBody ApiAgentRequest apiRequest) {
        // 调用核心 Agent 服务
        return agentService.chat(
                apiRequest.getVendor(),
                apiRequest.getRequest(),
                apiRequest.getTools() // 【关键】: 传入工具列表
        );
    }
}