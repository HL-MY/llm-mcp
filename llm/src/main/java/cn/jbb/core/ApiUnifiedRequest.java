package cn.jbb.core;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.io.Serializable;
import java.util.List;

/**
 * 统一网关的请求体 (Agent Request DTO)
 * 封装了所有LLM调用所需的输入参数。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ApiUnifiedRequest implements Serializable { // 注意: 此类建议重命名为 ApiUnifiedRequest
    private static final long serialVersionUID = 1L;

    /**
     * 厂商标识：指定本次请求应由哪个大模型厂商处理
     */
    @NotNull(message = "厂商标识不能为空")
    private LlmVendor vendor;

    /**
     * 大模型请求核心内容：包括模型名称、对话历史等
     */
    @NotNull(message = "请求内容不能为空")
    @Valid
    private LlmRequest request;

    /**
     * 本次调用允许 Agent 使用的工具列表 (例如 ["NewToolName1"])
     */
    private List<String> tools;
}