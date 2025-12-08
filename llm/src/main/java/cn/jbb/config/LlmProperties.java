package cn.jbb.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * Agent 配置属性
 * 用于加载各大模型的 API Key 和 Endpoint 配置。
 */
@Data
@ConfigurationProperties(prefix = "llm")
public class LlmProperties {

    private AlibabaProps alibaba = new AlibabaProps();
    private DoubaoProps doubao = new DoubaoProps();
    private KimiProps kimi = new KimiProps();
    private ZhipuProps zhipu = new ZhipuProps();
    private BaiduProps baidu = new BaiduProps();
    private MeituanProps meituan = new MeituanProps();
    private DeepseekProps deepseek = new DeepseekProps();
    private TencentProps tencent = new TencentProps();

    // 阿里巴巴市场 API 专用配置，用于通用工具路由
    private AlibabaMarketProps market = new AlibabaMarketProps();
    // 通用第三方 API 配置 (用于非阿里市场的密钥)
    private ThirdPartyApiProps thirdParty = new ThirdPartyApiProps();

    private AuthProps auth = new AuthProps();

    /** 阿里巴巴 (阿里云 Qwen) 配置 */
    @Data
    public static class AlibabaProps {
        private String apiKey;
    }

    /** 豆包 (字节跳动) 配置 - 兼容 OpenAI */
    @Data
    public static class DoubaoProps {
        private String apiKey;
        private String endpoint = "https://ark.cn-beijing.volces.com/api/v3";
    }

    /** Kimi (月之暗面) 配置 - 兼容 OpenAI */
    @Data
    public static class KimiProps {
        private String apiKey;
        private String endpoint = "https://api.moonshot.cn/v1";
    }

    /** 智谱 (GLM) 配置 - 兼容 OpenAI */
    @Data
    public static class ZhipuProps {
        private String apiKey;
        private String endpoint = "https://open.bigmodel.cn/api/paas/v4";
    }

    /** 百度 (千帆) 配置 - 兼容 OpenAI */
    @Data
    public static class BaiduProps {
        private String apiKey;
        private String endpoint = "https://qianfan.baidubce.com/v2";
    }

    /** 美团 (OpenAI 兼容) 配置 */
    @Data
    public static class MeituanProps {
        private String apiKey;
        private String endpoint = "https://api.longcat.chat/openai/v1";
    }

    /** DeepSeek 配置 - 兼容 OpenAI */
    @Data
    public static class DeepseekProps {
        private String apiKey;
        private String endpoint = "https://api.deepseek.com";
    }

    /** 腾讯 (混元) 配置 */
    @Data
    public static class TencentProps {
        private String secretId;
        private String secretKey;
        private String endpoint = "https://api.hunyuan.cloud.tencent.com/v1";
    }

    /** 【新增】：阿里巴巴市场 API 配置 (用于 APPCODE 鉴权) */
    @Data
    public static class AlibabaMarketProps {
        // 用于调用阿里市场的 API 鉴权码
        private String appCode;
    }

    @Data
    public static class ThirdPartyApiProps {
        // 用于调用非阿里市场的通用 Bearer Token 或 X-API-Key
        private String apiKey;
    }

    /** API 鉴权配置 */
    @Data
    public static class AuthProps {
        /** 是否开启鉴权 */
        private boolean enabled = false;
        /** 内部使用的 API Key */
        private String apiKey;
        /** IP 白名单列表 */
        private List<String> ipWhitelist = new ArrayList<>();
    }
}