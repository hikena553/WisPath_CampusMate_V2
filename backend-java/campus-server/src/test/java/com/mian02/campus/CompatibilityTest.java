package com.mian02.campus;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mian02.campus.infra.crypto.CryptoService;
import com.mian02.campus.infra.security.JwtTokenProvider;
import com.mian02.campus.infra.security.SecurityProperties;
import io.jsonwebtoken.Claims;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Python ↔ Java 互通测试。
 * 依赖：
 *   1) 环境变量 SECRET_KEY（与 backend/.env 一致）
 *   2) tools/contract/gen_compat_fixtures.py 生成的 target/test-fixtures/compat.json
 * 任一缺失则跳过（不影响普通构建）。
 */
class CompatibilityTest {

    private static String secret;
    private static ObjectMapper mapper = new ObjectMapper();
    private static JsonNode fx;
    private static Path fixDir = Path.of("target/test-fixtures");

    @BeforeAll
    static void loadFixtures() throws Exception {
        secret = System.getenv("SECRET_KEY");
        Path fxFile = fixDir.resolve("compat.json");
        assumeTrue(secret != null && !secret.isBlank(), "SECRET_KEY 未设置，跳过互通测试");
        assumeTrue(Files.exists(fxFile), "缺少互通夹具，先运行 tools/contract/gen_compat_fixtures.py");
        fx = mapper.readTree(Files.readString(fxFile));
    }

    private static SecurityProperties props() {
        SecurityProperties p = new SecurityProperties();
        p.setSecretKey(secret);
        return p;
    }

    @Test
    void decryptsPythonFernetToken() {
        CryptoService crypto = new CryptoService(props());
        String cipher = fx.get("fernet_token").asText();
        assertTrue(crypto.isEncrypted(cipher));
        assertEquals(fx.get("fernet_plaintext").asText(), crypto.decryptValue(cipher));
    }

    @Test
    void encryptsTokenForPythonToDecrypt() throws Exception {
        CryptoService crypto = new CryptoService(props());
        String encrypted = crypto.encryptValue(fx.get("fernet_plaintext").asText());
        assertTrue(encrypted.startsWith("enc:v1:"));
        // 往返自检
        assertEquals(fx.get("fernet_plaintext").asText(), crypto.decryptValue(encrypted));
        Files.createDirectories(fixDir);
        Files.writeString(fixDir.resolve("java-fernet.txt"), encrypted);
    }

    @Test
    void parsesPythonSignedJwt() {
        JwtTokenProvider provider = new JwtTokenProvider(props());
        Claims claims = provider.parseOrNull(fx.get("jwt").asText());
        assertNotNull(claims);
        assertEquals("1", claims.getSubject());
        assertEquals("student", claims.get("role", String.class));
        assertEquals("abcdefgh", claims.get("ph", String.class));
        assertNotNull(claims.getId());
        assertNotNull(claims.getExpiration());
    }

    @Test
    void generatesJwtForPythonToVerify() throws Exception {
        JwtTokenProvider provider = new JwtTokenProvider(props());
        String token = provider.createAccessToken(42L, "admin", "12345678");
        Claims claims = provider.parseOrNull(token);
        assertNotNull(claims);
        assertEquals("42", claims.getSubject());
        assertEquals("admin", claims.get("role", String.class));
        Files.createDirectories(fixDir);
        Files.writeString(fixDir.resolve("java-jwt.txt"), token);
    }

    @Test
    void verifiesPythonBcryptHash() {
        PasswordEncoder encoder = new BCryptPasswordEncoder(BCryptPasswordEncoder.BCryptVersion.$2B);
        assertTrue(encoder.matches(fx.get("bcrypt_plain").asText(), fx.get("bcrypt_hash").asText()));
    }
}
