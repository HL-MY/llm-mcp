package cn.jbb.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * LLM 配置属性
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
    private QweatherProps qweather = new QweatherProps();

    // 在 LlmProperties 类中新增
    private List<GenericToolConfig> tools = new ArrayList<>();

    private AuthProps auth = new AuthProps();


    @Data
    public static class AlibabaProps {
        private String apiKey;
    }

    @Data
    public static class DoubaoProps {
        private String apiKey;
        private String endpoint = "https://ark.cn-beijing.volces.com/api/v3";
    }

    @Data
    public static class KimiProps {
        private String apiKey;
        private String endpoint = "https://api.moonshot.cn/v1";
    }

    @Data
    public static class ZhipuProps {
        private String apiKey;
        private String endpoint = "https://open.bigmodel.cn/api/paas/v4";
    }

    @Data
    public static class BaiduProps {
        private String apiKey;
        private String endpoint = "https://qianfan.baidubce.com/v2/chat";
    }

    @Data
    public static class MeituanProps {
        private String apiKey;
        private String endpoint = "https://api.longcat.chat/openai/v1";
    }
    @Data
    public static class DeepseekProps {
        private String apiKey;
        private String endpoint = "https://api.deepseek.com";
    }

    @Data
    public static class TencentProps {
        private String secretId;
        private String secretKey;
        private String endpoint = "hunyuan.tencentcloudapi.com";
    }


    @Data
    public static class QweatherProps {
        private String apiKey;
        private String apiHost;
    }

    @Data
    public static class GenericToolConfig {
        private String name;
        private String description;
        private String apiUrl;
        private String method = "POST"; // 默认为 POST，支持配置 "GET"
        private Map<String, String> headers; // 支持配置 header，如 Authorization
        private String parametersJson;
    }

    @Data
    public static class AuthProps {
        /**
         * 是否开启鉴权 (默认关闭，方便本地调试)
         */
        private boolean enabled = false;

        /**
         * 系统颁发的 API Key (客户端必须在 Header 中携带)
         * 建议格式: sk-xxxxxxxx
         */
        private String apiKey;

        /**
         * IP 白名单列表
         * 如果列表为空，则不限制 IP
         */
        private List<String> ipWhitelist = new ArrayList<>();
    }
}