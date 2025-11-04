package cn.jbb.controller;


import cn.jbb.core.ApiChatRequest;
import cn.jbb.core.LlmResponse;
import cn.jbb.service.LlmService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * LLM 统一 API 入口
 *
 * @author hull
 * @since 2025/10/21
 */
@RestController
@RequestMapping("/api/v1/llm")
public class LlmController {

    private final LlmService llmService;

    public LlmController(LlmService llmService) {
        this.llmService = llmService;
    }

    /**
     * 统一聊天补全接口
     *
     * @param apiRequest 包含厂商 (vendor) 和请求体 (request)
     * @return 统一的LLM响应
     */
    @PostMapping("/chat")
    public LlmResponse chat(@RequestBody ApiChatRequest apiRequest) {
        // 校验逻辑可以放在这里，或者使用 @Valid
        if (apiRequest.getVendor() == null || apiRequest.getRequest() == null) {
            throw new IllegalArgumentException("厂商(vendor)和请求(request)不能为空");
        }

        // 调用核心服务，Controller本身不关心策略选择
        return llmService.chat(apiRequest.getVendor(), apiRequest.getRequest());
    }

}
