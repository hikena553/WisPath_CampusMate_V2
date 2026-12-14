package com.mian02.campus.module.auth.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.security.ExternalProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * 短信验证码服务（复刻 Python app/services/sms_service.py）：
 * - 验证码与冷却改用 Redis（多实例共享；原 Python 为进程内存）
 * - 未配置服务商：非 production 返回 debug_code 便于本地联调，生产拒绝（503）
 * - 接入阿里云（RPC 签名 HMAC-SHA1）与腾讯云（TC3-HMAC-SHA256）
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SmsService {

    private static final int MAX_ATTEMPTS = 5;
    private static final SecureRandom RANDOM = new SecureRandom();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    private final StringRedisTemplate redis;
    private final ExternalProperties props;
    private final ObjectMapper objectMapper;

    public record IssuedCode(String provider, boolean configured, String debugCode, int expiresIn, int cooldown) {
    }

    public String providerName() {
        return props.getSmsProvider() == null ? "" : props.getSmsProvider().trim().toLowerCase();
    }

    public boolean isConfigured() {
        String name = providerName();
        if ("aliyun".equals(name)) {
            return allNotBlank(props.getAliyunSmsAccessKeyId(), props.getAliyunSmsAccessKeySecret(),
                    props.getAliyunSmsSignName(), props.getAliyunSmsTemplateCode());
        }
        if ("tencent".equals(name)) {
            return allNotBlank(props.getTencentSmsSecretId(), props.getTencentSmsSecretKey(),
                    props.getTencentSmsAppId(), props.getTencentSmsSignName(), props.getTencentSmsTemplateId());
        }
        return false;
    }

    public IssuedCode issueCode(String phone, String purpose) {
        int cooldown = Math.max(30, props.getSmsCodeCooldownSeconds());
        int ttl = Math.max(60, props.getSmsCodeTtlSeconds());
        String codeKey = codeKey(phone, purpose);
        String cooldownKey = cooldownKey(phone, purpose);

        Long remaining = redis.getExpire(cooldownKey, TimeUnit.SECONDS);
        if (remaining != null && remaining > 0) {
            throw BizException.tooManyRequests("请 " + Math.max(1, remaining) + " 秒后再获取验证码");
        }

        String code = String.format("%06d", RANDOM.nextInt(1_000_000));
        redis.opsForValue().set(codeKey, code, Duration.ofSeconds(ttl));
        redis.delete(attemptKey(phone, purpose));
        redis.opsForValue().set(cooldownKey, "1", Duration.ofSeconds(cooldown));

        if (!isConfigured()) {
            if (!"production".equalsIgnoreCase(props.getEnv() == null ? "" : props.getEnv().trim())) {
                return new IssuedCode("debug", false, code, ttl, cooldown);
            }
            redis.delete(codeKey);
            redis.delete(cooldownKey);
            throw new BizException(503, "短信服务未配置，暂时无法使用手机号验证码登录");
        }

        try {
            if ("aliyun".equals(providerName())) {
                sendAliyun(phone, code);
            } else {
                sendTencent(phone, code);
            }
        } catch (Exception e) {
            redis.delete(codeKey);
            redis.delete(cooldownKey);
            log.warn("短信发送失败 provider={} phone={}: {}", providerName(), maskPhone(phone), e.getMessage());
            throw new BizException(502, "短信发送失败：" + e.getMessage());
        }
        return new IssuedCode(providerName(), true, null, ttl, cooldown);
    }

    public void verifyCode(String phone, String purpose, String code) {
        String key = codeKey(phone, purpose);
        String stored = redis.opsForValue().get(key);
        if (stored == null) {
            throw BizException.badRequest("验证码已过期，请重新获取");
        }
        String entered = code == null ? "" : code.trim();
        if (!stored.equals(entered)) {
            String attemptKey = attemptKey(phone, purpose);
            Long attempts = redis.opsForValue().increment(attemptKey);
            redis.expire(attemptKey, Duration.ofSeconds(Math.max(60, props.getSmsCodeTtlSeconds())));
            if (attempts != null && attempts >= MAX_ATTEMPTS) {
                redis.delete(key);
                redis.delete(attemptKey);
                throw BizException.badRequest("验证码错误次数过多，请重新获取");
            }
            throw BizException.badRequest("验证码不正确");
        }
        redis.delete(key);
        redis.delete(attemptKey(phone, purpose));
    }

    // ==================== 阿里云短信 ====================

    private void sendAliyun(String phone, String code) throws Exception {
        TreeMap<String, String> params = new TreeMap<>();
        params.put("AccessKeyId", props.getAliyunSmsAccessKeyId());
        params.put("Action", "SendSms");
        params.put("Format", "JSON");
        params.put("PhoneNumbers", phone);
        params.put("RegionId", "cn-hangzhou");
        params.put("SignName", props.getAliyunSmsSignName());
        params.put("SignatureMethod", "HMAC-SHA1");
        params.put("SignatureNonce", UUID.randomUUID().toString().replace("-", ""));
        params.put("SignatureVersion", "1.0");
        params.put("TemplateCode", props.getAliyunSmsTemplateCode());
        params.put("TemplateParam", "{\"code\":\"" + code + "\"}");
        params.put("Timestamp", DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'")
                .withZone(ZoneOffset.UTC).format(Instant.now()));
        params.put("Version", "2017-05-25");

        String canonical = params.entrySet().stream()
                .map(e -> percentEncode(e.getKey()) + "=" + percentEncode(e.getValue()))
                .collect(Collectors.joining("&"));
        String stringToSign = "GET&%2F&" + percentEncode(canonical);
        Mac mac = Mac.getInstance("HmacSHA1");
        mac.init(new SecretKeySpec((props.getAliyunSmsAccessKeySecret() + "&").getBytes(StandardCharsets.UTF_8), "HmacSHA1"));
        String signature = Base64.getEncoder().encodeToString(mac.doFinal(stringToSign.getBytes(StandardCharsets.UTF_8)));
        String query = canonical + "&Signature=" + percentEncode(signature);

        HttpRequest req = HttpRequest.newBuilder(URI.create("https://dysmsapi.aliyuncs.com/?" + query))
                .timeout(Duration.ofSeconds(10)).GET().build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        JsonNode data = objectMapper.readTree(resp.body());
        if (!"OK".equals(data.path("Code").asText())) {
            throw new RuntimeException(data.path("Message").asText(data.path("Code").asText("阿里云返回异常")));
        }
    }

    private static String percentEncode(String value) {
        try {
            return URLEncoder.encode(value, StandardCharsets.UTF_8)
                    .replace("+", "%20").replace("*", "%2A").replace("%7E", "~");
        } catch (Exception e) {
            return value;
        }
    }

    // ==================== 腾讯云短信（TC3-HMAC-SHA256） ====================

    private void sendTencent(String phone, String code) throws Exception {
        String host = "sms.tencentcloudapi.com";
        String payload = objectMapper.writeValueAsString(Map.of(
                "PhoneNumberSet", List.of("+86" + phone),
                "SmsSdkAppId", props.getTencentSmsAppId(),
                "SignName", props.getTencentSmsSignName(),
                "TemplateId", props.getTencentSmsTemplateId(),
                "TemplateParamSet", List.of(code)
        ));
        long timestamp = Instant.now().getEpochSecond();
        String date = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneOffset.UTC)
                .format(Instant.ofEpochSecond(timestamp));
        String contentType = "application/json; charset=utf-8";
        String canonicalHeaders = "content-type:" + contentType + "\nhost:" + host + "\n";
        String signedHeaders = "content-type;host";
        String hashedPayload = sha256Hex(payload);
        String canonicalRequest = "POST\n/\n\n" + canonicalHeaders + "\n" + signedHeaders + "\n" + hashedPayload;
        String credentialScope = date + "/sms/tc3_request";
        String stringToSign = "TC3-HMAC-SHA256\n" + timestamp + "\n" + credentialScope + "\n" + sha256Hex(canonicalRequest);
        byte[] secretDate = hmacSha256(("TC3" + props.getTencentSmsSecretKey()).getBytes(StandardCharsets.UTF_8), date);
        byte[] secretService = hmacSha256(secretDate, "sms");
        byte[] secretSigning = hmacSha256(secretService, "tc3_request");
        String signature = hex(hmacSha256(secretSigning, stringToSign));

        String authorization = "TC3-HMAC-SHA256 Credential=" + props.getTencentSmsSecretId() + "/" + credentialScope
                + ", SignedHeaders=" + signedHeaders + ", Signature=" + signature;
        HttpRequest req = HttpRequest.newBuilder(URI.create("https://" + host + "/"))
                .timeout(Duration.ofSeconds(10))
                .header("Authorization", authorization)
                .header("Content-Type", contentType)
                .header("X-TC-Action", "SendSms")
                .header("X-TC-Version", "2021-01-11")
                .header("X-TC-Timestamp", String.valueOf(timestamp))
                .header("X-TC-Region", props.getTencentSmsRegion())
                .POST(HttpRequest.BodyPublishers.ofString(payload))
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        JsonNode data = objectMapper.readTree(resp.body()).path("Response");
        if (data.has("Error")) {
            throw new RuntimeException(data.path("Error").path("Message").asText(data.path("Error").path("Code").asText()));
        }
        JsonNode statuses = data.path("SendStatusSet");
        if (!statuses.isArray() || statuses.isEmpty() || !"Ok".equals(statuses.get(0).path("Code").asText())) {
            String msg = statuses.isArray() && !statuses.isEmpty() ? statuses.get(0).path("Message").asText("") : "";
            throw new RuntimeException(msg.isEmpty() ? "腾讯云返回异常" : msg);
        }
    }

    // ==================== 内部工具 ====================

    private static String codeKey(String phone, String purpose) {
        return "sms:code:" + purpose + ":" + phone;
    }

    private static String cooldownKey(String phone, String purpose) {
        return "sms:cooldown:" + purpose + ":" + phone;
    }

    private static String attemptKey(String phone, String purpose) {
        return "sms:attempts:" + purpose + ":" + phone;
    }

    private static boolean allNotBlank(String... values) {
        for (String v : values) {
            if (v == null || v.isBlank()) {
                return false;
            }
        }
        return true;
    }

    private static String sha256Hex(String text) throws Exception {
        return hex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    }

    private static byte[] hmacSha256(byte[] key, String msg) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(msg.getBytes(StandardCharsets.UTF_8));
    }

    private static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    private static String maskPhone(String phone) {
        if (phone == null || phone.length() < 7) {
            return "***";
        }
        return phone.substring(0, 3) + "****" + phone.substring(phone.length() - 4);
    }
}
