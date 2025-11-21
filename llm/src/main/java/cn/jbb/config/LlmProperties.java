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

    // 通用工具列表配置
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
        // 修改：添加协议头，使用百度千帆的 Base URL
        private String endpoint = "https://qianfan.baidubce.com/v2";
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
        // 修改：添加协议头，防止 OkHttp 报错
        private String endpoint = "https://api.hunyuan.cloud.tencent.com/v1";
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
        private String method = "POST";
        private Map<String, String> headers;
        private String parametersJson;
    }

    @Data
    public static class AuthProps {
        private boolean enabled = false;
        private String apiKey;
        private List<String> ipWhitelist = new ArrayList<>();
    }
}