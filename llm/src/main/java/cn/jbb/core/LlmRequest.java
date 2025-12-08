package cn.jbb.core;

import lombok.*;
import java.io.Serializable;
import java.util.List;
import java.util.Map;

/**
 * 统一的大语言模型请求对象 (DTO)
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LlmRequest implements Serializable {
    private static final long serialVersionUID = 1L;

    private String model; // 使用的模型名称
    @Singular("message")
    private List<Message> messages; // 对话历史消息列表
    private Double temperature; // 控制输出随机性的参数
    private Integer maxTokens; // 最大生成token数
    private Map<String, Object> options; // 其他可选配置项

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Message implements Serializable {
        private static final long serialVersionUID = 1L;
        private String role; // 角色（user/system/assistant）
        private String content; // 消息内容
    }
}
