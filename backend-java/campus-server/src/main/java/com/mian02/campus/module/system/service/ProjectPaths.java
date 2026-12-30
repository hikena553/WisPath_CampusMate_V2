package com.mian02.campus.module.system.service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 项目目录解析：与 Python 侧按 __file__ 相对定位保持一致。
 * 本地 java -jar 由 backend-java/scripts/run-local.sh 启动（cwd=backend-java），
 * 因此从 cwd 逐级向上查找同时包含 backend/ 与 backend-java/ 的仓库根目录。
 */
public final class ProjectPaths {

    private ProjectPaths() {
    }

    public static Path repoRoot() {
        Path dir = Paths.get("").toAbsolutePath();
        for (int i = 0; i < 5 && dir != null; i++) {
            if (Files.isDirectory(dir.resolve("backend")) && Files.isDirectory(dir.resolve("backend-java"))) {
                return dir;
            }
            dir = dir.getParent();
        }
        Path parent = Paths.get("").toAbsolutePath().getParent();
        return parent == null ? Paths.get("").toAbsolutePath() : parent;
    }

    /** 仓库根 backup/ 目录（对应 Python _backup_dir）。 */
    public static Path backupDir() {
        Path d = repoRoot().resolve("backup");
        try {
            Files.createDirectories(d);
        } catch (Exception ignored) {
            // 目录创建失败留给后续 IO 报错
        }
        return d;
    }

    /** backend/logs/app.log（对应 Python admin/system.py::_log_path）。 */
    public static Path appLogFile() {
        return repoRoot().resolve("backend").resolve("logs").resolve("app.log");
    }

    /** backend/wechat_mp_build/project（对应 Python wechat_mp_service.PROJECT_DIR）。 */
    public static Path wechatMpProjectDir() {
        return repoRoot().resolve("backend").resolve("wechat_mp_build").resolve("project");
    }

    /** 解析 backend/.env（只做 KEY=VALUE 的基础解析，去首尾引号，忽略注释）。 */
    public static Map<String, String> dotEnv() {
        Map<String, String> out = new LinkedHashMap<>();
        Path file = repoRoot().resolve("backend").resolve(".env");
        if (!Files.isRegularFile(file)) {
            return out;
        }
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String trimmed = line.strip();
                if (trimmed.isEmpty() || trimmed.startsWith("#") || !trimmed.contains("=")) {
                    continue;
                }
                int idx = trimmed.indexOf('=');
                String key = trimmed.substring(0, idx).strip();
                String value = trimmed.substring(idx + 1).strip();
                if (value.length() >= 2 && ((value.startsWith("\"") && value.endsWith("\""))
                        || (value.startsWith("'") && value.endsWith("'")))) {
                    value = value.substring(1, value.length() - 1);
                }
                out.put(key, value);
            }
        } catch (IOException ignored) {
            // .env 不可读时返回已解析部分
        }
        return out;
    }

    /** 运行时环境变量优先，其次 backend/.env（对齐 Python pydantic-settings 优先级）。 */
    public static String envOrDotEnv(String key) {
        String value = System.getenv(key);
        if (value != null && !value.isEmpty()) {
            return value;
        }
        String dot = dotEnv().get(key);
        return dot == null ? "" : dot;
    }

    /** Python settings.DATABASE_URL：环境变量优先，回退 backend/.env。 */
    public static String databaseUrl() {
        return envOrDotEnv("DATABASE_URL");
    }
}
