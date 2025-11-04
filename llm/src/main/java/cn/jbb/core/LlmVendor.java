package cn.jbb.core;

/**
 * 大语言模型厂商枚举
 *
 * @author hull
 * @since 2025/10/17 18:06
 */
public enum LlmVendor {
    ALIBABA("alibaba"),
    DOUBAO("doubao"),
    KIMI("kimi"),
    BAIDU("baidu"),
    MEITUAN("meituan"),
    DEEPSEEK("deepseek"),
    TENCENT("tencent"),
    ZHIPU("zhipuai");


    private final String value;

    LlmVendor(String value) {
        this.value = value;
    }

    public String getValue() {
        return value;
    }
}
