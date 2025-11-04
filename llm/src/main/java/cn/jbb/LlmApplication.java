package cn.jbb;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.client.discovery.EnableDiscoveryClient; // 【新增】

/**
 * LLM 服务启动类
 *
 * @author hull
 * @since 2025/10/21
 */
@SpringBootApplication
@EnableDiscoveryClient
public class LlmApplication {

    public static void main(String[] args) {
        SpringApplication.run(LlmApplication.class, args);
        System.out.println(
                "vLLM 服务启动成功"
        );
    }
}