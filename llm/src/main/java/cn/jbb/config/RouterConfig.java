package cn.jbb.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Data
@Configuration
@ConfigurationProperties(prefix = "llm.router")
public class RouterConfig {
    private boolean enabled;
    private String model; // 这里会读取到 "qwen-turbo"
}