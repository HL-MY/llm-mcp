package cn.jbb.core;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.io.Serializable;

/**
 * @author hull
 * @since 2025/10/21
 * 统一聊天API的请求体
 * 封装了厂商和实际请求
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ApiChatRequest implements Serializable {
    private static final long serialVersionUID = 1L;

    @NotNull(message = "厂商标识不能为空")
    private LlmVendor vendor;

    @NotNull(message = "请求内容不能为空")
    @Valid
    private LlmRequest request;
}
