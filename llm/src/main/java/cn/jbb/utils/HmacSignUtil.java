package cn.jbb.utils;

import org.apache.commons.codec.digest.HmacUtils;
import org.springframework.util.StringUtils;

public final class HmacSignUtil {

    public static final String HEADER_TIMESTAMP = "X-Internal-Timestamp";
    public static final String HEADER_NONCE = "X-Internal-Nonce";
    public static final String HEADER_SIGNATURE = "X-Internal-Signature";

    /**
     * 生成要签名的字符串
     * 格式: requestPath + ":" + timestamp + ":" + nonce
     */
    private static String buildStringToSign(String path, String timestamp, String nonce) {
        return path + ":" + timestamp + ":" + nonce;
    }

    /**
     * 生成签名 (供 Gateway 使用)
     * @param secret 共享密钥
     * @param path 请求路径
     * @param timestamp 时间戳
     * @param nonce 随机数
     * @return 签名
     */
    public static String generateSign(String secret, String path, String timestamp, String nonce) {
        String stringToSign = buildStringToSign(path, timestamp, nonce);
        return new HmacUtils("HmacSHA256", secret).hmacHex(stringToSign);
    }

    /**
     * 验证签名 (供下游服务使用)
     * @param secret 共享密钥
     * @param path 请求路径
     * @param timestampStr 请求头中的时间戳
     * @param nonce 请求头中的随机数
     * @param signature 请求头中的签名
     * @param ttl 签名有效时间（毫秒）
     * @return 是否验证通过
     */
    public static boolean verifySign(String secret, String path, String timestampStr, String nonce, String signature, long ttl) {
        // 1. 基础校验，确保所有参数都存在
        if (!StringUtils.hasText(timestampStr) || !StringUtils.hasText(nonce) || !StringUtils.hasText(signature)) {
            return false;
        }

        // 2. 时间戳校验，防止重放攻击
        try {
            long requestTimestamp = Long.parseLong(timestampStr);
            long currentTimestamp = System.currentTimeMillis();
            if (Math.abs(currentTimestamp - requestTimestamp) > ttl) {
                // 时间戳与当前时间差距过大，视为无效
                return false;
            }
        } catch (NumberFormatException e) {
            return false; // 时间戳格式错误
        }

        // 3. 验签
        String expectedSignature = generateSign(secret, path, timestampStr, nonce);
        return expectedSignature.equals(signature);
    }
}
