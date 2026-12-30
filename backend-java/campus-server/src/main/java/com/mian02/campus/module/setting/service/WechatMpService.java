package com.mian02.campus.module.setting.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mian02.campus.infra.crypto.CryptoService;
import com.mian02.campus.module.system.entity.SystemSetting;
import com.mian02.campus.module.system.mapper.SystemSettingMapper;
import com.mian02.campus.module.system.service.ProjectPaths;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.File;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 微信小程序部署服务（对应 Python app/services/wechat_mp_service.py）：
 * 凭据校验（cgi-bin/token）→ 生成 web-view 壳小程序工程 → 调用 miniprogram-ci 上传代码。
 * 敏感值（AppSecret / 代码上传密钥）加密存储、接口脱敏返回。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WechatMpService {

    private static final String WECHAT_TOKEN_URL = "https://api.weixin.qq.com/cgi-bin/token";
    public static final String DEFAULT_VERSION = "1.0.0";

    private static final Map<Integer, String> ERROR_HINTS = new LinkedHashMap<>();

    static {
        ERROR_HINTS.put(40013, "AppID 无效，请核对小程序 AppID");
        ERROR_HINTS.put(40125, "AppSecret 无效，请在小程序后台「开发管理 → 开发设置」重置后填写");
        ERROR_HINTS.put(40164, "调用来源 IP 不在白名单，请把后端出口 IP 加入小程序后台 IP 白名单（否则代码上传也会失败）");
        ERROR_HINTS.put(41002, "缺少 AppID");
        ERROR_HINTS.put(45009, "接口调用频率超限，请稍后重试");
    }

    private static final String INDEX_WXML =
            "<!-- 由后端自动生成：全屏 web-view 承载移动端 H5 -->\n"
                    + "<web-view src=\"{{url}}\" bindmessage=\"onMessage\"></web-view>\n";

    private final SystemSettingMapper settingMapper;
    private final CryptoService cryptoService;
    private final ObjectMapper objectMapper;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    // ==================== 配置读取 ====================

    private String readRaw(String key) {
        SystemSetting row = settingMapper.selectOne(new LambdaQueryWrapper<SystemSetting>()
                .eq(SystemSetting::getKey, key).last("LIMIT 1"));
        return row == null || row.getValue() == null ? "" : row.getValue();
    }

    private String readSecret(String key) {
        String raw = readRaw(key);
        if (raw.isEmpty()) {
            return "";
        }
        return cryptoService.decryptValue(raw);
    }

    public Map<String, String> loadConfig() {
        Map<String, String> cfg = new LinkedHashMap<>();
        cfg.put("appid", readRaw("wechat_mp_appid").trim());
        cfg.put("appsecret", readSecret("wechat_mp_appsecret").trim());
        cfg.put("h5_url", readRaw("wechat_mp_h5_url").trim());
        cfg.put("upload_key", readSecret("wechat_mp_upload_key").trim());
        return cfg;
    }

    // ==================== 工具 ====================

    private static String fmtInt(Object value) {
        return value == null ? "None" : String.valueOf(value);
    }

    public static String friendlyError(Object errcode, String errmsg) {
        String msg = errmsg == null ? "" : errmsg;
        if (errcode != null) {
            int code = errcode instanceof Number n ? n.intValue() : parseCode(errcode);
            if (ERROR_HINTS.containsKey(code)) {
                return (ERROR_HINTS.get(code) + "（errcode=" + fmtInt(errcode) + ", " + msg + "）").strip();
            }
            if (code != 0) {
                return "微信接口返回错误：" + msg + "（errcode=" + fmtInt(errcode) + "）";
            }
        }
        return msg.isEmpty() ? "未知错误" : msg;
    }

    private static int parseCode(Object errcode) {
        try {
            return Integer.parseInt(String.valueOf(errcode).trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    // ==================== ① 凭据校验 ====================

    public Map<String, Object> verifyCredentials(String appid, String appsecret) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (appid == null) {
            appid = "";
        }
        if (appsecret == null) {
            appsecret = "";
        }
        if (appid.isEmpty() || appsecret.isEmpty()) {
            out.put("ok", false);
            out.put("errcode", null);
            out.put("errmsg", "AppID 或 AppSecret 未填写");
            out.put("hint", "请填写小程序 AppID 与 AppSecret");
            out.put("expires_in", 0);
            return out;
        }
        JsonNode data;
        try {
            String url = WECHAT_TOKEN_URL + "?grant_type=client_credential"
                    + "&appid=" + URLEncoder.encode(appid, StandardCharsets.UTF_8)
                    + "&secret=" + URLEncoder.encode(appsecret, StandardCharsets.UTF_8);
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(10)).GET().build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            data = objectMapper.readTree(response.body() == null ? "" : response.body());
        } catch (Exception exc) {
            log.warn("校验微信小程序凭据失败：{}", exc.getMessage());
            out.put("ok", false);
            out.put("errcode", null);
            out.put("errmsg", "请求微信接口失败：" + exc.getMessage());
            out.put("hint", "请检查后端网络能否访问 api.weixin.qq.com");
            out.put("expires_in", 0);
            return out;
        }
        String token = data != null && data.hasNonNull("access_token") ? data.get("access_token").asText() : "";
        if (!token.isEmpty()) {
            long expiresIn = 7200;
            if (data.has("expires_in") && !data.get("expires_in").isNull()) {
                expiresIn = data.get("expires_in").asLong(7200);
            }
            out.put("ok", true);
            out.put("errcode", 0);
            out.put("errmsg", "ok");
            out.put("hint", "AppID 与 AppSecret 有效，链路已打通");
            out.put("expires_in", expiresIn);
            return out;
        }
        Object errcode = data != null && data.has("errcode") && !data.get("errcode").isNull()
                ? objectMapper.convertValue(data.get("errcode"), Object.class) : null;
        String errmsg = data != null && data.hasNonNull("errmsg") ? data.get("errmsg").asText() : null;
        out.put("ok", false);
        out.put("errcode", errcode);
        out.put("errmsg", errmsg);
        out.put("hint", friendlyError(errcode, errmsg));
        out.put("expires_in", 0);
        return out;
    }

    // ==================== ② 生成小程序工程 ====================

    public static Path projectDir() {
        return ProjectPaths.wechatMpProjectDir();
    }

    private static String jsString(String value) {
        return "'" + value.replace("\\", "\\\\").replace("'", "\\'") + "'";
    }

    public Map<String, Object> buildProject(String appid, String h5Url) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (appid == null || appid.isEmpty()) {
            out.put("ok", false);
            out.put("message", "缺少 AppID，无法生成工程");
            return out;
        }
        if (h5Url == null || h5Url.isEmpty()) {
            out.put("ok", false);
            out.put("message", "缺少移动端 H5 站点地址，web-view 无法承载");
            return out;
        }
        String projectName = "smart-campus";
        Path projectDir = projectDir();
        Path pagesDir = projectDir.resolve("pages").resolve("index");
        try {
            Files.createDirectories(pagesDir);
            Files.writeString(projectDir.resolve("app.json"),
                    "{\n"
                            + "  \"pages\": [\"pages/index/index\"],\n"
                            + "  \"window\": {\n"
                            + "    \"navigationBarTitleText\": \"智慧校园\",\n"
                            + "    \"navigationStyle\": \"custom\",\n"
                            + "    \"enablePullDownRefresh\": false\n"
                            + "  },\n"
                            + "  \"sitemapLocation\": \"sitemap.json\"\n"
                            + "}\n", StandardCharsets.UTF_8);
            Files.writeString(projectDir.resolve("app.js"), "App({});\n", StandardCharsets.UTF_8);
            Files.writeString(projectDir.resolve("app.wxss"), "page { height: 100%; }\n", StandardCharsets.UTF_8);
            Files.writeString(projectDir.resolve("sitemap.json"),
                    "{\n  \"desc\": \"关于本文件的更多信息，请参考文档 https://developers.weixin.qq.com/miniprogram/dev/framework/sitemap.html\",\n"
                            + "  \"rules\": [{ \"action\": \"allow\", \"page\": \"*\" }]\n}\n", StandardCharsets.UTF_8);
            Files.writeString(projectDir.resolve("project.config.json"),
                    "{\n"
                            + "  \"appid\": \"" + appid + "\",\n"
                            + "  \"projectname\": \"" + projectName + "\",\n"
                            + "  \"compileType\": \"miniprogram\",\n"
                            + "  \"miniprogramRoot\": \"./\",\n"
                            + "  \"libVersion\": \"3.5.0\",\n"
                            + "  \"setting\": {\n"
                            + "    \"urlCheck\": false,\n"
                            + "    \"es6\": true,\n"
                            + "    \"minified\": true,\n"
                            + "    \"postcss\": true\n"
                            + "  }\n"
                            + "}\n", StandardCharsets.UTF_8);
            Files.writeString(projectDir.resolve("project.private.config.json"),
                    "{\n  \"projectname\": \"" + projectName + "\",\n  \"setting\": { \"compileHotReLoad\": true }\n}\n",
                    StandardCharsets.UTF_8);
            Files.writeString(pagesDir.resolve("index.wxml"), INDEX_WXML, StandardCharsets.UTF_8);
            Files.writeString(pagesDir.resolve("index.js"),
                    "Page({\n"
                            + "  data: {\n"
                            + "    url: " + jsString(h5Url) + ",\n"
                            + "  },\n"
                            + "  onLoad() {},\n"
                            + "  onMessage() {},\n"
                            + "});\n", StandardCharsets.UTF_8);
            Files.writeString(pagesDir.resolve("index.json"), "{ \"usingComponents\": {} }\n", StandardCharsets.UTF_8);
            Files.writeString(pagesDir.resolve("index.wxss"), "web-view { width: 100%; height: 100vh; }\n",
                    StandardCharsets.UTF_8);
        } catch (Exception e) {
            out.put("ok", false);
            out.put("message", "生成小程序工程失败：" + e.getMessage());
            return out;
        }
        List<String> files;
        try (Stream<Path> walk = Files.walk(projectDir)) {
            files = walk.filter(Files::isRegularFile)
                    .map(p -> projectDir.relativize(p).toString().replace("\\", "/"))
                    .sorted()
                    .collect(Collectors.toList());
        } catch (Exception e) {
            files = new ArrayList<>();
        }
        out.put("ok", true);
        out.put("message", "已生成小程序工程（" + files.size() + " 个文件）");
        out.put("dir", projectDir.toString());
        out.put("files", files);
        return out;
    }

    // ==================== ③ 上传代码（miniprogram-ci） ====================

    public static String findExecutable(String name) {
        String pathEnv = System.getenv("PATH");
        if (pathEnv == null) {
            return null;
        }
        String[] candidates = {name, name + ".cmd", name + ".exe", name + ".bat"};
        for (String dir : pathEnv.split(File.pathSeparator)) {
            if (dir == null || dir.isBlank()) {
                continue;
            }
            for (String candidate : candidates) {
                try {
                    Path p = Path.of(dir.trim(), candidate);
                    if (Files.isRegularFile(p) && Files.isExecutable(p)) {
                        return p.toString();
                    }
                } catch (Exception ignored) {
                    // 非法 PATH 项跳过
                }
            }
        }
        return null;
    }

    public Map<String, Object> uploadCode(String appid, String uploadKey, String version, String desc) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (uploadKey == null || uploadKey.isEmpty()) {
            out.put("ok", false);
            out.put("skipped", true);
            out.put("message", "未配置「代码上传密钥」，无法自动上传；工程已生成，可手动导入微信开发者工具上传");
            return out;
        }
        Path projectDir = projectDir();
        if (!Files.exists(projectDir)) {
            out.put("ok", false);
            out.put("skipped", true);
            out.put("message", "小程序工程尚未生成，请先执行「生成工程」");
            return out;
        }
        String npx = findExecutable("npx");
        if (npx == null) {
            out.put("ok", false);
            out.put("skipped", true);
            out.put("message", "后端未安装 Node.js/npm，无法运行 miniprogram-ci；工程已生成，请在本地用微信开发者工具上传");
            return out;
        }
        Path keyPath = projectDir.resolve("private." + appid + ".key");
        try {
            Files.writeString(keyPath, uploadKey, StandardCharsets.UTF_8);
        } catch (Exception e) {
            out.put("ok", false);
            out.put("skipped", false);
            out.put("message", "写入上传密钥失败：" + e.getMessage());
            out.put("output", "");
            return out;
        }
        List<String> cmd = List.of(
                npx, "--yes", "miniprogram-ci", "upload",
                "--pp", projectDir.toString(),
                "--pkp", keyPath.toString(),
                "--appid", appid,
                "--uv", version,
                "--ud", desc,
                "--robot", "1");
        try {
            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.redirectErrorStream(true);
            Process process = pb.start();
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            boolean finished = process.waitFor(300, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                out.put("ok", false);
                out.put("skipped", false);
                out.put("message", "上传超时（>300s），请检查网络或后端出口 IP 白名单");
                out.put("output", output);
                return out;
            }
            String tail = output.length() > 2000 ? output.substring(output.length() - 2000) : output;
            if (process.exitValue() == 0) {
                out.put("ok", true);
                out.put("message", "代码上传成功，已生成体验版（请在小程序后台设置为体验版）");
                out.put("output", tail);
                return out;
            }
            out.put("ok", false);
            out.put("skipped", false);
            out.put("message", "代码上传失败，请查看日志");
            out.put("output", tail);
            return out;
        } catch (Exception e) {
            out.put("ok", false);
            out.put("skipped", false);
            out.put("message", "执行上传命令失败：" + e.getMessage());
            out.put("output", "");
            return out;
        }
    }

    // ==================== 配置状态 / 部署链路 ====================

    public Map<String, Object> configStatus() {
        Map<String, String> cfg = loadConfig();
        boolean projectGenerated = Files.exists(projectDir());
        String generatedAt = null;
        if (projectGenerated) {
            try {
                Instant instant = Files.getLastModifiedTime(projectDir()).toInstant();
                LocalDateTime ldt = LocalDateTime.ofInstant(instant, ZoneId.systemDefault());
                generatedAt = ldt.format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss"));
                int micros = ldt.getNano() / 1000;
                if (micros != 0) {
                    generatedAt += "." + String.format("%06d", micros);
                }
            } catch (Exception ignored) {
                generatedAt = null;
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("appid_configured", !cfg.get("appid").isEmpty());
        out.put("appsecret_configured", !cfg.get("appsecret").isEmpty());
        out.put("h5_url_configured", !cfg.get("h5_url").isEmpty());
        out.put("upload_key_configured", !cfg.get("upload_key").isEmpty());
        out.put("h5_url", cfg.get("h5_url"));
        out.put("appid", cfg.get("appid"));
        out.put("node_available", findExecutable("npx") != null);
        out.put("project_generated", projectGenerated);
        out.put("generated_at", generatedAt);
        return out;
    }

    public Map<String, Object> deploy(String version, String desc, boolean upload) {
        Map<String, String> cfg = loadConfig();
        List<Map<String, Object>> steps = new ArrayList<>();

        List<String> missing = new ArrayList<>();
        if (cfg.get("appid").isEmpty()) {
            missing.add("AppID");
        }
        if (cfg.get("appsecret").isEmpty()) {
            missing.add("AppSecret");
        }
        if (cfg.get("h5_url").isEmpty()) {
            missing.add("移动端 H5 站点地址");
        }
        if (!missing.isEmpty()) {
            Map<String, Object> step = new LinkedHashMap<>();
            step.put("key", "config");
            step.put("title", "读取配置");
            step.put("status", "failed");
            step.put("message", "缺少必填配置：" + String.join("、", missing));
            steps.add(step);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("ok", false);
            out.put("steps", steps);
            return out;
        }
        Map<String, Object> configStep = new LinkedHashMap<>();
        configStep.put("key", "config");
        configStep.put("title", "读取配置");
        configStep.put("status", "ok");
        configStep.put("message", "AppID=" + cfg.get("appid") + "，H5=" + cfg.get("h5_url"));
        steps.add(configStep);

        Map<String, Object> verifyResult = verifyCredentials(cfg.get("appid"), cfg.get("appsecret"));
        boolean verifyOk = Boolean.TRUE.equals(verifyResult.get("ok"));
        Map<String, Object> verifyStep = new LinkedHashMap<>();
        verifyStep.put("key", "verify");
        verifyStep.put("title", "校验 AppID / AppSecret");
        verifyStep.put("status", verifyOk ? "ok" : "failed");
        verifyStep.put("message", verifyResult.get("hint"));
        steps.add(verifyStep);
        if (!verifyOk) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("ok", false);
            out.put("steps", steps);
            return out;
        }

        Map<String, Object> buildResult = buildProject(cfg.get("appid"), cfg.get("h5_url"));
        boolean buildOk = Boolean.TRUE.equals(buildResult.get("ok"));
        Map<String, Object> buildStep = new LinkedHashMap<>();
        buildStep.put("key", "build");
        buildStep.put("title", "生成小程序工程");
        buildStep.put("status", buildOk ? "ok" : "failed");
        buildStep.put("message", buildResult.get("message"));
        steps.add(buildStep);
        if (!buildOk) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("ok", false);
            out.put("steps", steps);
            return out;
        }

        if (!upload) {
            Map<String, Object> uploadStep = new LinkedHashMap<>();
            uploadStep.put("key", "upload");
            uploadStep.put("title", "上传代码");
            uploadStep.put("status", "pending");
            uploadStep.put("message", "已按请求跳过上传；工程已生成，可手动导入微信开发者工具");
            steps.add(uploadStep);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("ok", true);
            out.put("steps", steps);
            return out;
        }

        String ver = (version == null ? "" : version.trim());
        if (ver.isEmpty()) {
            ver = DEFAULT_VERSION;
        }
        String description = (desc == null ? "" : desc.trim());
        if (description.isEmpty()) {
            description = "管理端一键部署";
        }
        Map<String, Object> uploadResult = uploadCode(cfg.get("appid"), cfg.get("upload_key"), ver, description);
        boolean uploadOk = Boolean.TRUE.equals(uploadResult.get("ok"));
        boolean skipped = Boolean.TRUE.equals(uploadResult.get("skipped"));
        Map<String, Object> uploadStep = new LinkedHashMap<>();
        uploadStep.put("key", "upload");
        uploadStep.put("title", "上传代码（miniprogram-ci）");
        uploadStep.put("status", uploadOk ? "ok" : (skipped ? "pending" : "failed"));
        uploadStep.put("message", uploadResult.get("message"));
        uploadStep.put("output", uploadResult.getOrDefault("output", ""));
        steps.add(uploadStep);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", uploadOk);
        out.put("steps", steps);
        return out;
    }
}
