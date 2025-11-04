package cn.jbb.core;

import lombok.*;

import java.io.Serializable;
import java.util.List;
import java.util.Map;

/**
 * 统一的大语言模型请求对象 (DTO)
 *
 * @author hull
 * @since 2025/10/17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LlmRequest implements Serializable {
    private static final long serialVersionUID = 1L;

    private String model;
    @Singular("message")
    private List<Message> messages;
    private Double temperature;
    private Integer maxTokens;
    private Map<String, Object> options;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Message implements Serializable {
        private static final long serialVersionUID = 1L;
        private String role;
        private String content;
    }
}