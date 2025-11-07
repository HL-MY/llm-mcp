package cn.jbb;

import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.context.SpringBootTest;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Spring AI 与 MCP 客户端的集成测试
 * <p>
 * 这个测试类会加载完整的 Spring Boot 应用上下文，
 * 包括 application.yml 中的所有 'spring.ai...' 配置。
 */
@SpringBootTest
public class McpManualTest {

    private static final Logger log = LoggerFactory.getLogger(McpManualTest.class);

    /**
     * 测试1：验证基本应用上下文加载
     */
    @Test
    void testContextLoads() {
        log.info("--- 1. 应用上下文加载测试通过 ---");
    }
}