package cn.jbb.core;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.io.Serializable;
import java.util.List;

/**
 * Agent 的请求体
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ApiAgentRequest implements Serializable {
    private static final long serialVersionUID = 1L;

    @NotNull(message = "厂商标识不能为空")
    private LlmVendor vendor;

    @NotNull(message = "请求内容不能为空")
    @Valid
    private LlmRequest request;

    /**
     * 本次调用允许 Agent 使用的工具列表
     */
    private List<String> tools;
}