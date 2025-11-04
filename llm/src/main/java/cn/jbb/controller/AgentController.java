package cn.jbb.controller;

import cn.jbb.core.ApiAgentRequest; // (使用新 DTO)
import cn.jbb.core.LlmResponse; // (复用)
import cn.jbb.service.AgentService; // (使用新 Service)
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

// (javax.validation -> jakarta.validation SB3 修正)
import jakarta.validation.Valid;

/**
 * Agent 统一 API 入口
 * (镜像 LlmController)
 *
 * @author hull
 * @since 2025/11/04
 */
@RestController
@RequestMapping("/api/v1/agent") // 【注意】: 新的 API 根路径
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
    public LlmResponse chat(@Valid @RequestBody ApiAgentRequest apiRequest) { // (使用新 DTO)
        // (LlmController 中的非空校验已由 @Valid 代替)

        // 调用核心 Agent 服务
        return agentService.chat(
                apiRequest.getVendor(),
                apiRequest.getRequest(),
                apiRequest.getTools() // 【关键】: 传入工具列表
        );
    }
}