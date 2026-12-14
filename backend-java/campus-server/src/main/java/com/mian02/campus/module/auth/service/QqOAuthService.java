package com.mian02.campus.module.auth.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mian02.campus.infra.security.ExternalProperties;
import com.mian02.campus.infra.security.JwtTokenProvider;
import io.jsonwebtoken.Claims;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * QQ 互联 OAuth 服务（复刻 Python app/services/qq_oauth_service.py）。
 * JWT state/ticket 与 Python 共用 SECRET_KEY 与 purpose 约定，两端可互认。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class QqOAuthService {

    private static final String AUTHORIZE_URL = "https://graph.qq.com/oauth2.0/authorize";
    private static final String TOKEN_URL = "https://graph.qq.com/oauth2.0/token";
    private static final String ME_URL = "https://graph.qq.com/oauth2.0/me";
    private static final String USER_INFO_URL = "https://graph.qq.com/user/get_user_info";
    private static final long STATE_TTL = 600;
    private static final long TICKET_TTL = 300;
    private static final long REGISTER_TICKET_TTL = 900;

    private final ExternalProperties props;
    private final JwtTokenProvider tokenProvider;
    private final ObjectMapper objectMapper;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    public boolean isConfigured() {
        return !isBlank(props.getQqAppId()) && !isBlank(props.getQqAppKey());
    }

    public String buildState(String mode, Long userId) {
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("purpose", "qq_oauth_state");
        claims.put("mode", mode);
        if (userId != null) {
            claims.put("uid", userId);
        }
        return tokenProvider.createCustomToken(claims, STATE_TTL);
    }

    public Claims decodeState(String state) {
        return tokenProvider.parseWithPurpose(state, "qq_oauth_state");
    }

    public String buildAuthorizeUrl(String mode, String redirectUri, Long userId) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("response_type", "code");
        params.put("client_id", props.getQqAppId());
        params.put("redirect_uri", redirectUri);
        params.put("state", buildState(mode, userId));
        params.put("scope", "get_user_info");
        String query = params.entrySet().stream()
                .map(e -> urlEncode(e.getKey()) + "=" + urlEncode(e.getValue()))
                .collect(Collectors.joining("&"));
        return AUTHORIZE_URL + "?" + query;
    }

    public String[] exchangeCode(String code, String redirectUri) {
        try {
            String query = "grant_type=authorization_code&client_id=" + urlEncode(props.getQqAppId())
                    + "&client_secret=" + urlEncode(props.getQqAppKey())
                    + "&code=" + urlEncode(code) + "&redirect_uri=" + urlEncode(redirectUri) + "&fmt=json";
            String text = get(TOKEN_URL + "?" + query);
            JsonNode tokenData;
            try {
                tokenData = objectMapper.readTree(text);
            } catch (Exception e) {
                tokenData = objectMapper.createObjectNode();
                for (String part : text.split("&")) {
                    int idx = part.indexOf('=');
                    if (idx > 0) {
                        ((com.fasterxml.jackson.databind.node.ObjectNode) tokenData)
                                .put(part.substring(0, idx), part.substring(idx + 1));
                    }
                }
            }
            String accessToken = tokenData.path("access_token").asText("");
            if (accessToken.isEmpty()) {
                throw new RuntimeException(tokenData.path("error_description").asText("QQ 授权失败：未获取到 access_token"));
            }
            String meText = get(ME_URL + "?access_token=" + urlEncode(accessToken) + "&fmt=json");
            JsonNode meData;
            try {
                meData = objectMapper.readTree(meText);
            } catch (Exception e) {
                int start = meText.indexOf('{');
                int end = meText.lastIndexOf('}');
                if (start < 0 || end < 0) {
                    throw new RuntimeException("QQ 授权失败：openid 解析失败");
                }
                meData = objectMapper.readTree(meText.substring(start, end + 1));
            }
            String openid = meData.path("openid").asText("");
            if (openid.isEmpty()) {
                throw new RuntimeException("QQ 授权失败：未获取到 openid");
            }
            return new String[]{accessToken, openid};
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("QQ 授权失败：" + e.getMessage(), e);
        }
    }

    public String fetchNickname(String accessToken, String openid) {
        try {
            String query = "access_token=" + urlEncode(accessToken)
                    + "&oauth_consumer_key=" + urlEncode(props.getQqAppId())
                    + "&openid=" + urlEncode(openid) + "&fmt=json";
            JsonNode data = objectMapper.readTree(get(USER_INFO_URL + "?" + query));
            if (data.path("ret").asInt(-1) == 0) {
                String nick = data.path("nickname").asText("").trim();
                return nick.isEmpty() ? null : nick;
            }
            log.warn("[QQ] 昵称获取失败: {}", data);
        } catch (Exception e) {
            log.warn("[QQ] 昵称获取异常: {}", e.getMessage());
        }
        return null;
    }

    public String createLoginTicket(int userId, String passwordHash) {
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("purpose", "qq_login_ticket");
        claims.put("sub", String.valueOf(userId));
        claims.put("ph", passwordHash == null ? "" : passwordHash.substring(0, Math.min(8, passwordHash.length())));
        return tokenProvider.createCustomToken(claims, TICKET_TTL);
    }

    public Claims decodeLoginTicket(String ticket) {
        return tokenProvider.parseWithPurpose(ticket, "qq_login_ticket");
    }

    public String createRegisterTicket(String openid, String nickname) {
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("purpose", "qq_register_ticket");
        claims.put("openid", openid);
        claims.put("nickname", nickname);
        return tokenProvider.createCustomToken(claims, REGISTER_TICKET_TTL);
    }

    public Claims decodeRegisterTicket(String ticket) {
        return tokenProvider.parseWithPurpose(ticket, "qq_register_ticket");
    }

    private String get(String url) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10)).GET().build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        return resp.body() == null ? "" : resp.body().trim();
    }

    private static String urlEncode(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
