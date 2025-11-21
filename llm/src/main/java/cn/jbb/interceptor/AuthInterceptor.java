package cn.jbb.interceptor;

import cn.jbb.config.LlmProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/**
 * 安全拦截器
 * 负责校验 API Key 和 IP 白名单
 */
@Slf4j
@Component
public class AuthInterceptor implements HandlerInterceptor {

    private static final String HEADER_AUTH = "Authorization";
    private static final String AUTH_PREFIX = "Bearer ";

    private final LlmProperties properties;
    private final ObjectMapper objectMapper;

    public AuthInterceptor(LlmProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        LlmProperties.AuthProps authConfig = properties.getAuth();

        // 1. 如果鉴权没开启，直接放行
        if (!authConfig.isEnabled()) {
            return true;
        }

        // 2. IP 白名单校验
        String clientIp = getClientIp(request);
        if (authConfig.getIpWhitelist() != null && !authConfig.getIpWhitelist().isEmpty()) {
            if (!authConfig.getIpWhitelist().contains(clientIp)) {
                log.warn("IP 拒绝访问: {}", clientIp);
                writeError(response, 403, "Access Denied: IP not allowed (" + clientIp + ")");
                return false;
            }
        }

        // 3. API Key 校验
        String authHeader = request.getHeader(HEADER_AUTH);
        // 校验格式: Authorization: Bearer sk-xxxxxx
        if (authHeader == null || !authHeader.startsWith(AUTH_PREFIX)) {
            writeError(response, 401, "Unauthorized: Missing or invalid Authorization header");
            return false;
        }

        String token = authHeader.substring(AUTH_PREFIX.length()).trim();
        if (!token.equals(authConfig.getApiKey())) {
            log.warn("API Key 校验失败. IP: {}, Token: {}", clientIp, token);
            writeError(response, 401, "Unauthorized: Invalid API Key");
            return false;
        }

        // 校验通过
        return true;
    }

    /**
     * 获取客户端真实 IP (考虑 Nginx 反向代理的情况)
     */
    private String getClientIp(HttpServletRequest request) {
        String ip = request.getHeader("X-Forwarded-For");
        if (ip == null || ip.isEmpty() || "unknown".equalsIgnoreCase(ip)) {
            ip = request.getHeader("X-Real-IP");
        }
        if (ip == null || ip.isEmpty() || "unknown".equalsIgnoreCase(ip)) {
            ip = request.getRemoteAddr();
        }
        // 多个代理IP的情况下，第一个是真实IP
        if (ip != null && ip.contains(",")) {
            ip = ip.split(",")[0].trim();
        }
        // 本地开发时 0:0:0:0:0:0:0:1 转为 127.0.0.1
        if ("0:0:0:0:0:0:0:1".equals(ip)) {
            ip = "127.0.0.1";
        }
        return ip;
    }

    /**
     * 输出 JSON 错误响应
     */
    private void writeError(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        Map<String, Object> result = new HashMap<>();
        result.put("code", status);
        result.put("message", message);
        response.getWriter().write(objectMapper.writeValueAsString(result));
    }
}