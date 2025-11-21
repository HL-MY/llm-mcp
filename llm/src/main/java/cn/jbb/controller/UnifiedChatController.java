package cn.jbb.controller;

import cn.jbb.common.R;
import cn.jbb.core.ApiAgentRequest; // 建议重命名为 ApiUnifiedRequest
import cn.jbb.core.LlmResponse;
import cn.jbb.service.AgentService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Collections;

/**
 * 统一智能对话入口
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
     */
    @PostMapping("/completions")
    public R<LlmResponse> chat(@Valid @RequestBody ApiAgentRequest apiRequest) {
        if (apiRequest.getTools() == null) {
            apiRequest.setTools(Collections.emptyList());
        }
        // 直接调用 AgentService，它能处理所有情况
        LlmResponse response = agentService.chat(
                apiRequest.getVendor(),
                apiRequest.getRequest(),
                apiRequest.getTools()
        );
        return R.success(response);
    }
}