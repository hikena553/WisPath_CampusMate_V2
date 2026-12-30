package com.mian02.campus.module.system.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.crypto.CryptoService;
import com.mian02.campus.module.content.entity.ExternalFeedItem;
import com.mian02.campus.module.content.entity.FeedSource;
import com.mian02.campus.module.content.mapper.ExternalFeedItemMapper;
import com.mian02.campus.module.content.mapper.FeedSourceMapper;
import com.mian02.campus.module.knowledge.service.KnowledgeService;
import com.mian02.campus.module.system.entity.AdminAuditLog;
import com.mian02.campus.module.system.entity.SystemSetting;
import com.mian02.campus.module.system.mapper.AdminAuditLogMapper;
import com.mian02.campus.module.system.mapper.SystemSettingMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.management.ManagementFactory;
import java.net.URLDecoder;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * 管理端系统监控与运维（对应 Python app/api/admin/system.py + wechat_mp_service 之外的 system 部分）：
 * - 项目基底监控总览（服务/数据库/后台任务/外部数据/集成配置/功能模块）
 * - 维护动作（外部资讯抓取 / 重建知识库向量索引）
 * - 后端 JSON 日志尾部读取与过滤
 * - mysqldump 全量备份、列表、下载、删除（写 admin_audit_logs）
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminSystemService {

    private static final String APP_VERSION = "0.2.0";
    private static final DateTimeFormatter ISO_SECONDS = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
    private static final List<String> MONITOR_TABLES = List.of(
            "users", "documents", "document_chunks", "knowledge_base",
            "feed_sources", "external_feed_items", "conversations", "conversation_messages",
            "ai_dialog_summaries", "notifications", "feedback");

    /** Python api.registry.ROUTERS 的路由清单快照（prefix / tags / route_count，按 prefix 排序）。 */
    private static final String[][] MODULES = {
            {"/api", "upload", "2"},
            {"/api", "files", "2"},
            {"/api", "announcement", "18"},
            {"/api", "学习资源", "5"},
            {"/api", "AI 导师配置", "6"},
            {"/api", "academic-warning", "10"},
            {"/api", "retake", "5"},
            {"/api", "external-platform", "9"},
            {"/api/academic", "academic", "7"},
            {"/api/academic", "成绩分析", "2"},
            {"/api/academic", "curriculum", "2"},
            {"/api/admin", "admin", "105"},
            {"/api/admin", "组织架构管理", "13"},
            {"/api/agent", "agent", "8"},
            {"/api/agent", "conversations", "8"},
            {"/api/approval", "统一审批", "5"},
            {"/api/auth", "auth", "22"},
            {"/api/badges", "badges", "6"},
            {"/api/butler", "小绵管家", "3"},
            {"/api/campus", "campus", "17"},
            {"/api/care-center", "care-center", "13"},
            {"/api/care-center/ai", "AI关怀", "3"},
            {"/api/care-center/export", "关怀导出", "5"},
            {"/api/care-center/psychology", "心理关怀台账", "3"},
            {"/api/care-records", "care-records", "5"},
            {"/api/community", "交流社区", "21"},
            {"/api/crisis", "crisis", "13"},
            {"/api/emotions", "情绪", "6"},
            {"/api/feedbacks", "反馈管理", "8"},
            {"/api/feeds", "外部资讯", "7"},
            {"/api/groups", "groups", "19"},
            {"/api/growth", "growth", "12"},
            {"/api/guardians", "guardians", "16"},
            {"/api/help-requests", "help-requests", "6"},
            {"/api/knowledge", "knowledge", "1"},
            {"/api/leave", "leave", "10"},
            {"/api/lost-found", "失物招领", "7"},
            {"/api/materials", "材料档案", "4"},
            {"/api/messages", "messages", "11"},
            {"/api/ml", "ml-training", "5"},
            {"/api/notifications", "通知管理", "5"},
            {"/api/peer-surveys", "peer-surveys", "13"},
            {"/api/plan", "学习计划", "32"},
            {"/api/portfolio", "我的作品集", "16"},
            {"/api/proactive", "主动触达", "5"},
            {"/api/profile", "profile", "8"},
            {"/api/realtime", "实时推送", "1"},
            {"/api/resources", "资源中心", "7"},
            {"/api/service", "service", "5"},
            {"/api/settings", "系统设置", "7"},
            {"/api/settings/branding", "品牌设计", "2"},
            {"/api/settings/wechat-mp", "微信小程序", "3"},
            {"/api/social", "社交", "11"},
            {"/api/student/care", "care-student", "6"},
            {"/api/study-room", "自习室", "2"},
            {"/api/teacher", "teacher", "11"},
            {"/api/teacher-ai", "teacher-ai", "1"},
            {"/api/teacher-tasks", "teacher-tasks", "6"},
            {"/api/voice", "voice", "1"},
    };

    private final DataSource dataSource;
    private final SystemSettingMapper settingMapper;
    private final AdminAuditLogMapper auditMapper;
    private final FeedSourceMapper feedSourceMapper;
    private final ExternalFeedItemMapper feedItemMapper;
    private final KnowledgeService knowledgeService;
    private final FeedIngestService feedIngestService;
    private final CryptoService cryptoService;

    @Value("${campus.external.env:development}")
    private String appEnv;

    @Value("${campus.ai.llm-api-key:}")
    private String envLlmApiKey;

    @Value("${campus.system.python-version:3.13.9}")
    private String pythonVersion;

    @Value("${campus.system.platform:Windows 11}")
    private String platformName;

    /** 进程启动时间（模块加载时初始化，对齐 Python system.py 的 _START_TS）。 */
    private final long startedAtMs = ManagementFactory.getRuntimeMXBean().getStartTime();

    // ==================== 时间工具 ====================

    private static String isoDateTime(LocalDateTime dt) {
        if (dt == null) {
            return null;
        }
        String base = dt.format(ISO_SECONDS);
        int micros = dt.getNano() / 1000;
        if (micros != 0) {
            base += "." + String.format("%06d", micros);
        }
        return base;
    }

    private static String isoInstantUtc(Instant instant) {
        LocalDateTime ldt = LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
        String base = ldt.format(ISO_SECONDS);
        int micros = ldt.getNano() / 1000;
        if (micros != 0) {
            base += "." + String.format("%06d", micros);
        }
        return base + "+00:00";
    }

    private static double round2(double value) {
        return new java.math.BigDecimal(String.valueOf(value))
                .setScale(2, java.math.RoundingMode.HALF_EVEN).doubleValue();
    }

    private static String settingValue(String key) {
        // 占位：实例方法内直接查表，避免静态上下文访问注入字段
        return null;
    }

    // ==================== 总览 ====================

    private String rawSetting(String key) {
        SystemSetting row = settingMapper.selectOne(new LambdaQueryWrapper<SystemSetting>()
                .eq(SystemSetting::getKey, key).last("LIMIT 1"));
        return row == null || row.getValue() == null ? "" : row.getValue();
    }

    private String readLogLevelSetting() {
        try {
            String val = ProjectPaths.envOrDotEnv("LOG_LEVEL").strip();
            return val.isEmpty() ? "INFO" : val;
        } catch (Exception e) {
            return "INFO";
        }
    }

    private Map<String, Object> dbStatus() {
        Map<String, Object> out = new LinkedHashMap<>();
        boolean reachable = false;
        Map<String, Long> counts = new LinkedHashMap<>();
        try (Connection conn = dataSource.getConnection()) {
            try (PreparedStatement ps = conn.prepareStatement("SELECT 1")) {
                ps.execute();
                reachable = true;
            } catch (Exception ignored) {
                reachable = false;
            }
            if (reachable) {
                for (String table : MONITOR_TABLES) {
                    try (PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM `" + table + "`");
                         ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) {
                            counts.put(table, rs.getLong(1));
                        }
                    } catch (Exception ignored) {
                        // 单表统计失败不影响整体监控（例如 feedback 表不存在）
                    }
                }
            }
        } catch (Exception e) {
            log.warn("系统监控：数据库不可达 {}", e.getMessage());
        }
        String dbUrl = ProjectPaths.databaseUrl();
        String target = dbUrl.contains("@") ? dbUrl.substring(dbUrl.lastIndexOf('@') + 1) : dbUrl;
        out.put("reachable", reachable);
        out.put("dialect", "mysql");
        out.put("target", target);
        out.put("table_counts", counts);
        return out;
    }

    private List<Map<String, Object>> backgroundTasks() {
        List<Map<String, Object>> out = new ArrayList<>();
        out.add(task("外部资讯抓取", 1800, "定时抓取论文/开源榜/智能体榜/权威要闻并入库"));
        out.add(task("心情印象刷新", 1800, "定时刷新学生心情印象数据"));
        out.add(task("AI 主动触达", 1800, "扫描全体学生，命中规则即落库站内通知"));
        out.add(task("学习预警 pipeline", 3600, "每小时检查，按「每日一次」执行学习预警"));
        out.add(task("学业预警扫描", 3600, "每日兜底扫描成绩，按台账去重；成绩导入/改分时也会即时触发"));
        return out;
    }

    private static Map<String, Object> task(String name, int interval, String desc) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("interval_seconds", interval);
        m.put("desc", desc);
        return m;
    }

    private Map<String, Object> feedStatus() {
        Map<String, Object> out = new LinkedHashMap<>();
        long total = feedSourceMapper.selectCount(null);
        long enabled = feedSourceMapper.selectCount(new LambdaQueryWrapper<FeedSource>()
                .eq(FeedSource::getEnabled, true));
        long items = feedItemMapper.selectCount(null);
        TreeMap<String, Integer> typeCounts = new TreeMap<>();
        List<Object> types = feedItemMapper.selectObjs(new QueryWrapper<ExternalFeedItem>()
                .select("source_type"));
        for (Object t : types) {
            if (t == null) {
                continue;
            }
            typeCounts.merge(String.valueOf(t), 1, Integer::sum);
        }
        LocalDateTime latest = null;
        List<Object> maxima = feedItemMapper.selectObjs(new QueryWrapper<ExternalFeedItem>()
                .select("MAX(created_at)"));
        if (!maxima.isEmpty() && maxima.get(0) instanceof LocalDateTime dt) {
            latest = dt;
        } else if (!maxima.isEmpty() && maxima.get(0) != null) {
            try {
                latest = LocalDateTime.parse(String.valueOf(maxima.get(0)).replace(' ', 'T'));
            } catch (Exception ignored) {
                latest = null;
            }
        }
        out.put("source_total", (int) total);
        out.put("source_enabled", (int) enabled);
        out.put("item_total", (int) items);
        Map<String, Object> tc = new LinkedHashMap<>();
        typeCounts.forEach(tc::put);
        out.put("type_counts", tc);
        out.put("last_ingested_at", isoDateTime(latest));
        return out;
    }

    private Map<String, Object> integrations() {
        String dbKey = rawSetting("llm_api_key");
        if (dbKey != null && !dbKey.isEmpty()) {
            dbKey = cryptoService.decryptValue(dbKey);
        }
        String apiKey = dbKey == null ? "" : dbKey.strip();
        if (apiKey.isEmpty()) {
            apiKey = envLlmApiKey == null ? "" : envLlmApiKey.strip();
        }
        if (apiKey.isEmpty()) {
            apiKey = ProjectPaths.envOrDotEnv("LLM_API_KEY").strip();
        }
        Map<String, Object> embedding = knowledgeService.getEmbeddingConfig();
        boolean embeddingConfigured = Boolean.TRUE.equals(embedding.get("configured"));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("llm_configured", !apiKey.isEmpty());
        out.put("embedding_configured", embeddingConfigured);
        out.put("embedding_model", embeddingConfigured ? embedding.get("model") : null);
        out.put("github_token_set", !ProjectPaths.envOrDotEnv("GITHUB_TOKEN").strip().isEmpty());
        out.put("gitee_token_set", !ProjectPaths.envOrDotEnv("GITEE_TOKEN").strip().isEmpty());
        out.put("sentry_configured", !ProjectPaths.envOrDotEnv("SENTRY_DSN").strip().isEmpty());
        return out;
    }

    private List<Map<String, Object>> modules() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (String[] row : MODULES) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("prefix", row[0]);
            m.put("tags", new ArrayList<>(Arrays.asList(row[1].split(",", -1))));
            m.put("route_count", Integer.parseInt(row[2]));
            out.add(m);
        }
        return out;
    }

    public Map<String, Object> overview() {
        Instant now = Instant.now();
        long uptime = Math.max(0, (System.currentTimeMillis() - startedAtMs) / 1000);

        Map<String, Object> service = new LinkedHashMap<>();
        service.put("status", "ok");
        service.put("version", APP_VERSION);
        service.put("env", appEnv == null || appEnv.isEmpty() ? "development" : appEnv);
        service.put("log_level", readLogLevelSetting());
        service.put("python", pythonVersion);
        service.put("platform", platformName);
        service.put("uptime_seconds", (int) uptime);
        service.put("started_at", isoInstantUtc(Instant.ofEpochMilli(startedAtMs)));
        service.put("server_time", isoInstantUtc(now));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("service", service);
        out.put("database", dbStatus());
        out.put("background_tasks", backgroundTasks());
        out.put("feeds", feedStatus());
        out.put("knowledge", knowledgeService.getIndexStatus());
        out.put("integrations", integrations());
        out.put("modules", modules());
        return out;
    }

    // ==================== 维护动作 ====================

    public Map<String, Object> maintenance(String actionRaw) {
        if (actionRaw == null) {
            throw BizException.unprocessable("请求参数校验失败");
        }
        String action = actionRaw.strip();
        if ("refresh_feeds".equals(action)) {
            Map<String, Object> stats = feedIngestService.ingestAll(null);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("action", action);
            out.put("ok", true);
            out.put("result", stats);
            return out;
        }
        if ("reindex_knowledge".equals(action)) {
            Map<String, Object> result = knowledgeService.buildEmbeddingsForMissing(16, null);
            Object error = result.get("error");
            boolean ok = error == null || String.valueOf(error).isEmpty();
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("action", action);
            out.put("ok", ok);
            out.put("result", result);
            return out;
        }
        throw BizException.badRequest("不支持的维护动作");
    }

    // ==================== 运行日志 ====================

    public Map<String, Object> readLogs(Integer linesParam, String level, String q) {
        Path path = ProjectPaths.appLogFile();
        Map<String, Object> out = new LinkedHashMap<>();
        if (!Files.isRegularFile(path)) {
            out.put("lines", List.of());
            out.put("path", path.toString());
            out.put("exists", false);
            return out;
        }
        int raw = linesParam == null || linesParam == 0 ? 200 : linesParam;
        int n = Math.max(10, Math.min(raw, 2000));
        Deque<String> tail = new ArrayDeque<>();
        CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE);
        try (InputStream in = Files.newInputStream(path);
             BufferedReader br = new BufferedReader(new InputStreamReader(in, decoder))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (tail.size() == n) {
                    tail.removeFirst();
                }
                tail.addLast(line);
            }
        } catch (Exception e) {
            log.warn("读取运行日志失败: {}", e.getMessage());
        }
        String lv = level == null ? "" : level.strip().toUpperCase(Locale.ROOT);
        String kw = q == null ? "" : q.strip().toLowerCase(Locale.ROOT);
        List<String> filtered = new ArrayList<>();
        for (String line : tail) {
            if (!lv.isEmpty() && !line.toUpperCase(Locale.ROOT).contains(lv)) {
                continue;
            }
            if (!kw.isEmpty() && !line.toLowerCase(Locale.ROOT).contains(kw)) {
                continue;
            }
            filtered.add(line);
        }
        out.put("lines", filtered);
        out.put("path", path.toString());
        out.put("exists", true);
        out.put("total", tail.size());
        return out;
    }

    // ==================== 数据备份 ====================

    private record DbUrl(String scheme, String host, int port, String user, String password, String dbname) {
    }

    private static String percentDecode(String raw) {
        if (raw == null) {
            return "";
        }
        java.io.ByteArrayOutputStream buf = new java.io.ByteArrayOutputStream();
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            if (ch == '%' && i + 2 < raw.length()) {
                int hi = Character.digit(raw.charAt(i + 1), 16);
                int lo = Character.digit(raw.charAt(i + 2), 16);
                if (hi >= 0 && lo >= 0) {
                    buf.write((hi << 4) | lo);
                    i += 2;
                    continue;
                }
            }
            byte[] bytes = String.valueOf(ch).getBytes(StandardCharsets.UTF_8);
            buf.write(bytes, 0, bytes.length);
        }
        return buf.toString(StandardCharsets.UTF_8);
    }

    private static DbUrl parseDbUrl(String url) {
        if (url == null) {
            return new DbUrl("", "127.0.0.1", 3306, "", "", "");
        }
        int sep = url.indexOf("://");
        String scheme = sep >= 0 ? url.substring(0, sep) : "";
        String rest = sep >= 0 ? url.substring(sep + 3) : url;
        int at = rest.lastIndexOf('@');
        String authority = at >= 0 ? rest.substring(0, at) : "";
        String hostAndPath = at >= 0 ? rest.substring(at + 1) : rest;
        int slash = hostAndPath.indexOf('/');
        String hostPort = slash >= 0 ? hostAndPath.substring(0, slash) : hostAndPath;
        String pathAndQuery = slash >= 0 ? hostAndPath.substring(slash + 1) : "";
        int qIdx = pathAndQuery.indexOf('?');
        String dbname = (qIdx >= 0 ? pathAndQuery.substring(0, qIdx) : pathAndQuery).replaceAll("^/+", "");
        String user = "";
        String password = "";
        int colon = authority.indexOf(':');
        if (colon >= 0) {
            user = percentDecode(authority.substring(0, colon));
            password = percentDecode(authority.substring(colon + 1));
        } else {
            user = percentDecode(authority);
        }
        String host = hostPort.isEmpty() ? "127.0.0.1" : hostPort;
        int port = 3306;
        int hpColon = hostPort.lastIndexOf(':');
        if (hpColon >= 0 && !hostPort.endsWith("]")) {
            try {
                int p = Integer.parseInt(hostPort.substring(hpColon + 1));
                if (p > 0) {
                    port = p;
                    host = hostPort.substring(0, hpColon);
                }
            } catch (NumberFormatException ignored) {
                host = hostPort;
            }
        }
        if (host.isEmpty()) {
            host = "127.0.0.1";
        }
        return new DbUrl(scheme, host, port, user, password, dbname);
    }

    private static String findMysqldump() {
        String pathEnv = System.getenv("PATH");
        if (pathEnv == null) {
            return null;
        }
        for (String dir : pathEnv.split(java.io.File.pathSeparator)) {
            if (dir == null || dir.isBlank()) {
                continue;
            }
            for (String candidate : List.of("mysqldump", "mysqldump.exe", "mysqldump.cmd", "mysqldump.bat")) {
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

    private void audit(int adminId, String action, String target, String detailJson) {
        AdminAuditLog logRow = new AdminAuditLog();
        logRow.setAdminId(adminId);
        logRow.setAction(action);
        logRow.setTarget(target);
        logRow.setDetailJson(detailJson);
        auditMapper.insert(logRow);
    }

    public Map<String, Object> createBackup(int adminId) {
        DbUrl db = parseDbUrl(ProjectPaths.databaseUrl());
        String dump = findMysqldump();
        if (dump == null) {
            throw new BizException(500, "mysqldump 不可用，无法执行数据库备份");
        }
        if (!"mysql".equals(db.scheme()) && !"mysql+pymysql".equals(db.scheme())) {
            throw BizException.badRequest("当前数据库不是 MySQL，暂不支持在线备份");
        }
        Path backupDir = ProjectPaths.backupDir();
        String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"));
        Path out = backupDir.resolve(db.dbname() + "_manual_" + stamp + ".sql");
        Path cnf = null;
        try {
            cnf = Files.createTempFile("mysql_backup_", ".cnf");
            String content = "[client]\n"
                    + "host=" + db.host() + "\n"
                    + "port=" + db.port() + "\n"
                    + "user=" + db.user() + "\n"
                    + "password=" + db.password() + "\n";
            Files.writeString(cnf, content, StandardCharsets.UTF_8);
            List<String> cmd = List.of(
                    dump,
                    "--defaults-extra-file=" + cnf,
                    "--single-transaction",
                    "--quick",
                    "--routines",
                    "--triggers",
                    "--set-gtid-purged=OFF",
                    "--default-character-set=utf8mb4",
                    db.dbname());
            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.redirectOutput(out.toFile());
            pb.redirectErrorStream(false);
            Process proc = pb.start();
            byte[] errBytes = proc.getErrorStream().readAllBytes();
            int code = proc.waitFor();
            if (code != 0) {
                try {
                    Files.deleteIfExists(out);
                } catch (Exception ignored) {
                    // 清理失败不掩盖原始错误
                }
                String err = new String(errBytes, StandardCharsets.UTF_8);
                if (err.length() > 500) {
                    err = err.substring(0, 500);
                }
                throw new BizException(500, err);
            }
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            try {
                Files.deleteIfExists(out);
            } catch (Exception ignored) {
                // 忽略清理异常
            }
            throw new BizException(500, "执行数据库备份失败：" + e.getMessage());
        } finally {
            if (cnf != null) {
                try {
                    Files.deleteIfExists(cnf);
                } catch (Exception ignored) {
                    // 忽略临时文件清理异常
                }
            }
        }
        double sizeMb;
        try {
            sizeMb = round2(Files.size(out) / 1024.0 / 1024.0);
        } catch (Exception e) {
            sizeMb = 0.0;
        }
        audit(adminId, "system.backup", out.getFileName().toString(), "{\"size_mb\": " + sizeMb + "}");
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("name", out.getFileName().toString());
        result.put("size_mb", sizeMb);
        return result;
    }

    public List<Map<String, Object>> listBackups() {
        Path dir = ProjectPaths.backupDir();
        List<Path> files = new ArrayList<>();
        try (Stream<Path> stream = Files.list(dir)) {
            stream.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".sql"))
                    .forEach(files::add);
        } catch (Exception ignored) {
            // 目录不可读按空列表
        }
        files.sort(Comparator.comparingLong((Path p) -> {
            try {
                return Files.getLastModifiedTime(p).toMillis();
            } catch (Exception e) {
                return 0L;
            }
        }).reversed());
        List<Map<String, Object>> out = new ArrayList<>();
        for (int i = 0; i < files.size() && i < 50; i++) {
            Path p = files.get(i);
            try {
                long bytes = Files.size(p);
                Instant mtime = Files.getLastModifiedTime(p).toInstant();
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("name", p.getFileName().toString());
                m.put("size_mb", round2(bytes / 1024.0 / 1024.0));
                m.put("created_at", LocalDateTime.ofInstant(mtime, ZoneId.systemDefault())
                        .truncatedTo(ChronoUnit.SECONDS).format(ISO_SECONDS));
                out.add(m);
            } catch (Exception ignored) {
                // 单个文件读取失败跳过
            }
        }
        return out;
    }

    private Path safeBackupPath(String name) {
        if (name == null || name.isEmpty() || name.contains("/") || name.contains("\\")
                || !name.endsWith(".sql")) {
            throw BizException.badRequest("备份文件名不合法");
        }
        Path p = ProjectPaths.backupDir().resolve(name);
        if (!Files.isRegularFile(p)) {
            throw BizException.notFound("备份文件不存在");
        }
        return p;
    }

    public Path downloadBackup(String name) {
        return safeBackupPath(name);
    }

    public Map<String, Object> deleteBackup(String name, int adminId) {
        Path p = safeBackupPath(name);
        try {
            Files.delete(p);
        } catch (Exception e) {
            throw new BizException(500, "删除备份文件失败：" + e.getMessage());
        }
        audit(adminId, "system.backup_delete", name, "{}");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        return out;
    }

    public Resource backupResource(Path path) {
        return new FileSystemResource(path);
    }
}
