package cn.jbb.core;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import javax.validation.Valid; // (javax -> jakarta) SB3 修正
import javax.validation.constraints.NotNull; // (javax -> jakarta) SB3 修正
import java.io.Serializable;
import java.util.List;

/**
 * 统一 Agent API 的请求体
 * (镜像 ApiChatRequest)
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ApiAgentRequest implements Serializable {
    private static final long serialVersionUID = 1L;

    @NotNull(message = "厂商标识不能为空")
    private LlmVendor vendor; // (复用)

    @NotNull(message = "请求内容不能为空")
    @Valid
    private LlmRequest request; // (复用)

    /**
     * 【核心】: 本次调用允许 Agent 使用的工具列表
     * (传入工具的唯一名称，例如: ["WebSearch"])
     * 如果不传或传空列表，则不启用任何工具，实现 "正常对话"。
     */
    private List<String> tools;
}