package cn.jbb.exception;

import cn.jbb.common.R;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.stream.Collectors;

/**
 * 全局异常处理器
 * 拦截所有 Controller 抛出的异常，转为统一 JSON 格式
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    /**
     * 处理我们自定义的 LlmException
     * 根据消息内容将异常分类，映射到不同的 HTTP 状态码
     */
    @ExceptionHandler(LlmException.class)
    public R<Void> handleLlmException(LlmException e) {
        String message = e.getMessage();
        log.error("LLM 业务异常: {}", message);

        // --- 1. LLM 客户端/配置错误 (400 Bad Request) ---
        // 检查：API Key/Endpoint 配置错误, 请求参数校验失败, 超过 Token 限制, 模型不存在
        // 对应：用户输入或系统配置的错误
        if (message.contains("未配置") || message.contains("不支持") || message.contains("Endpoint 为空") ||
                message.contains("参数错误") || message.contains("token") || message.contains("超限") ||
                message.contains("长度") || message.contains("模型不存在")) {

            return R.error(400, "LLM 配置或参数错误: " + message);
        }

        // --- 2. 安全/权限错误 (403 Forbidden / 401 Unauthorized) ---
        // 检查：内容安全违规, API Key 鉴权失败, 权限不足, 拒绝访问
        // 对应：模型因安全策略拒绝，或因鉴权失败
        if (message.contains("拒绝") || message.contains("安全") || message.contains("敏感") ||
                message.contains("鉴权失败") || message.contains("权限不足") || message.contains("API Key")) {

            // 针对用户询问敏感/违法内容导致的拒绝，或 API 密钥/权限问题
            return R.error(403, "LLM 访问权限或安全拒绝: " + message);
        }

        // --- 3. LLM 厂商流控 (429 Too Many Requests) ---
        // 检查：频率限制, 达到上限 (允许客户端重试，但需等待)
        if (message.contains("频率") || message.contains("流控") || message.contains("上限")) {
            return R.error(429, "LLM 厂商流控限制: " + message);
        }

        // --- 4. 默认内部错误 (500 Internal Server Error) ---
        else {
            // 默认返回 500 (例如：网络错误, 超时, SDK 内部解析错误, 未知错误)
            return R.error(500, "LLM 服务内部或未知错误: " + message);
        }
    }

    /**
     * 处理参数校验异常 (@Valid 失败)
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST) // 返回 HTTP 400
    public R<Void> handleValidationException(MethodArgumentNotValidException e) {
        BindingResult bindingResult = e.getBindingResult();
        String msg = bindingResult.getFieldErrors().stream()
                .map(error -> error.getField() + ": " + error.getDefaultMessage())
                .collect(Collectors.joining(", "));
        log.warn("参数校验失败: {}", msg);
        return R.error(400, "参数校验失败: " + msg);
    }

    /**
     * 处理所有未知的兜底异常
     */
    @ExceptionHandler(Exception.class)
    @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
    public R<Void> handleException(Exception e) {
        log.error("系统未知异常", e);
        return R.error(500, "系统繁忙，请稍后重试");
    }
}