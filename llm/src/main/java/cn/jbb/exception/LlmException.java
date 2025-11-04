package cn.jbb.exception;

/**
 * LLM模块自定义运行时异常
 *
 * @author hull
 * @since 2025/10/17
 */
public class LlmException extends RuntimeException {

    public LlmException(String message) {
        super(message);
    }

    public LlmException(String message, Throwable cause) {
        super(message, cause);
    }
}
