package com.mian02.campus.module.system.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.crypto.CryptoService;
import com.mian02.campus.infra.crypto.KingoDes;
import com.mian02.campus.module.academic.entity.ClassGroup;
import com.mian02.campus.module.academic.entity.Course;
import com.mian02.campus.module.academic.mapper.ClassGroupMapper;
import com.mian02.campus.module.academic.mapper.CourseMapper;
import com.mian02.campus.module.system.entity.SystemSetting;
import com.mian02.campus.module.system.mapper.SystemSettingMapper;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 喜鹊儿（青果教务 KINGOSOFT）课表同步（对应 Python app/api/admin/xique.py + services/xqe_sync.py）：
 * - 配置读写（密码保存 md5 后再 Fernet 加密，出参仅返回 password_set）；
 * - 登录协议：CAS 登录 + 动态度密钥 DES 加密参数 + 课表 HTML 解析（jsoup）；
 * - 落库：按学号定位学生 -> 班级，按「同班+同学期+同名+同星期+同起始节」幂等写 courses。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class XiqueService {

    private static final Pattern SESSION_ID_RE = Pattern.compile("var\\s+_sessionid\\s*=\\s*\"([A-F0-9]+)\"");
    private static final Pattern WEEK_RANGE_RE = Pattern.compile("(\\d+)\\s*[-~至到－]\\s*(\\d+)\\s*周");
    private static final Pattern WEEK_SINGLE_RE = Pattern.compile("(?<![-\\d])(\\d+)\\s*周");
    private static final Pattern PERIOD_RANGE_RE = Pattern.compile("(\\d+)\\s*[-~至到－]\\s*(\\d+)\\s*节");
    private static final Pattern PERIOD_SINGLE_RE = Pattern.compile("(?<![-\\d])(\\d+)\\s*节");
    private static final Pattern BRACKET_DIGIT_RE = Pattern.compile("\\[\\s*\\d");

    private static final String[] WEEKDAYS_CN = {"周一", "周二", "周三", "周四", "周五", "周六", "周日"};

    private final SystemSettingMapper settingMapper;
    private final UserMapper userMapper;
    private final ClassGroupMapper classGroupMapper;
    private final CourseMapper courseMapper;
    private final CryptoService cryptoService;
    private final ObjectMapper objectMapper;

    // ==================== 异常 ====================

    public static class XqeLoginException extends RuntimeException {
        public XqeLoginException(String message) {
            super(message);
        }
    }

    public static class XqeNetworkException extends RuntimeException {
        public XqeNetworkException(String message) {
            super(message);
        }
    }

    public static class XqeParseException extends RuntimeException {
        public XqeParseException(String message) {
            super(message);
        }
    }

    // ==================== 工具 ====================

    public static String md5Hex(String text) {
        try {
            MessageDigest md5 = MessageDigest.getInstance("MD5");
            byte[] bytes = md5.digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(32);
            for (byte b : bytes) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static String xqToSemester(int schoolYear, int term) {
        int xq = term == 0 ? 1 : 2;
        return schoolYear + "-" + (schoolYear + 1) + "-" + xq;
    }

    private String rawSetting(String key, String dft) {
        SystemSetting row = settingMapper.selectOne(new LambdaQueryWrapper<SystemSetting>()
                .eq(SystemSetting::getKey, key).last("LIMIT 1"));
        if (row == null || row.getValue() == null || row.getValue().isEmpty()) {
            return dft;
        }
        return row.getValue();
    }

    private void setSetting(String key, String value) {
        SystemSetting row = settingMapper.selectOne(new LambdaQueryWrapper<SystemSetting>()
                .eq(SystemSetting::getKey, key).last("LIMIT 1"));
        if (row != null) {
            row.setValue(value);
            row.setUpdatedAt(java.time.LocalDateTime.now());
            settingMapper.updateById(row);
        } else {
            SystemSetting fresh = new SystemSetting();
            fresh.setKey(key);
            fresh.setValue(value);
            settingMapper.insert(fresh);
        }
    }

    private static int parseIntSafe(String raw, int dft) {
        try {
            return Integer.parseInt((raw == null || raw.isBlank() ? "0" : raw.trim()));
        } catch (NumberFormatException e) {
            return dft;
        }
    }

    // ==================== 配置读写 ====================

    public Map<String, Object> getConfig() {
        String rootUrl = rawSetting("xqe_root_url", "");
        String username = rawSetting("xqe_username", "");
        String password = rawSetting("xqe_password", "");
        int schoolYear = parseIntSafe(rawSetting("xqe_school_year", "0"), 0);
        int term = parseIntSafe(rawSetting("xqe_term", "0"), 0);
        String semester = "";
        if (schoolYear != 0) {
            try {
                semester = xqToSemester(schoolYear, term);
            } catch (Exception e) {
                semester = "";
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("configured", !rootUrl.isEmpty() && !username.isEmpty() && !password.isEmpty());
        out.put("root_url", rootUrl);
        out.put("username", username);
        out.put("password_set", !password.isEmpty());
        out.put("school_year", schoolYear);
        out.put("term", term);
        out.put("semester", semester);
        out.put("hint", rootUrl.isEmpty() ? "请填写教务系统根地址，如 https://jwgl.mycc.edu.cn" : "");
        return out;
    }

    @Transactional
    public Map<String, Object> saveConfig(String rootUrlRaw, String usernameRaw, String password,
                                          Integer schoolYearRaw, Integer termRaw) {
        String rootUrl = (rootUrlRaw == null ? "" : rootUrlRaw).trim();
        rootUrl = rootUrl.replaceAll("/+$", "");
        if (!rootUrl.startsWith("http://") && !rootUrl.startsWith("https://")) {
            throw BizException.badRequest("教务地址需以 http:// 或 https:// 开头");
        }
        String username = (usernameRaw == null ? "" : usernameRaw).trim();
        if (username.isEmpty()) {
            throw BizException.badRequest("学号不能为空");
        }
        setSetting("xqe_root_url", rootUrl);
        setSetting("xqe_username", username);
        if (password != null && !password.isEmpty()) {
            // 只保存 md5(明文) 的密文，用于青果二次 MD5 登录协议
            setSetting("xqe_password", cryptoService.encryptValue(md5Hex(password)));
        }
        int schoolYear = schoolYearRaw == null ? 0 : schoolYearRaw;
        if (schoolYear >= 2000) {
            setSetting("xqe_school_year", String.valueOf(schoolYear));
        }
        int term = termRaw == null ? 0 : termRaw;
        if (term == 0 || term == 1) {
            setSetting("xqe_term", String.valueOf(term));
        }
        return getConfig();
    }

    // ==================== 同步 ====================

    public record SyncResult(int total, int created, int updated, int skipped,
                             String semester, String className, String studentName) {
    }

    private record ParsedCourse(int weekday, String title, String teacher, int weekStart,
                                int weekEnd, int startPeriod, int endPeriod, String location) {
    }

    @Transactional
    public Map<String, Object> sync(String rootUrlRaw, String usernameRaw, String password,
                                    Integer schoolYearRaw, Integer termRaw) {
        String rootUrl = (rootUrlRaw == null ? "" : rootUrlRaw).trim().replaceAll("/+$", "");
        if (rootUrl.isEmpty()) {
            rootUrl = rawSetting("xqe_root_url", "");
        }
        String username = (usernameRaw == null ? "" : usernameRaw).trim();
        if (username.isEmpty()) {
            username = rawSetting("xqe_username", "");
        }
        Integer term = (termRaw != null && (termRaw == 0 || termRaw == 1)) ? termRaw : null;
        if (term == null) {
            term = parseIntSafe(rawSetting("xqe_term", "0"), 0);
        }
        int schoolYear = schoolYearRaw == null ? 0 : schoolYearRaw;
        if (schoolYear == 0) {
            schoolYear = parseIntSafe(rawSetting("xqe_school_year", "0"), 0);
        }
        if (rootUrl.isEmpty()) {
            throw BizException.badRequest("尚未配置教务地址，请先在「喜鹊儿同步」中保存配置");
        }
        if (username.isEmpty()) {
            throw BizException.badRequest("尚未配置学号，请先在「喜鹊儿同步」中保存配置");
        }
        if (schoolYear < 2000) {
            throw BizException.badRequest("学年（起始年份）未配置或无效，请先保存配置");
        }
        String onceMd5;
        if (password != null && !password.isEmpty()) {
            onceMd5 = md5Hex(password);
        } else {
            String stored = rawSetting("xqe_password", "");
            if (stored.isEmpty()) {
                throw BizException.badRequest("尚未配置密码，请先在「喜鹊儿同步」中保存配置");
            }
            String decrypted = cryptoService.decryptValue(stored);
            if (decrypted.contains("****")) {
                throw BizException.badRequest("密码已脱敏未保存，请重新输入密码");
            }
            onceMd5 = decrypted;
        }

        SyncResult result = syncTimetable(rootUrl, username, onceMd5, schoolYear, term);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("success", true);
        out.put("message", "同步完成：学生 " + result.studentName() + "（" + result.className() + "），"
                + "学期 " + result.semester() + "，共 " + result.total() + " 条课程，"
                + "新增 " + result.created() + " 条，更新 " + result.updated() + " 条，跳过 " + result.skipped() + " 条");
        out.put("semester", result.semester());
        out.put("class_name", result.className());
        out.put("total", result.total());
        out.put("created", result.created());
        out.put("updated", result.updated());
        out.put("skipped", result.skipped());
        return out;
    }

    private SyncResult syncTimetable(String rootUrl, String username, String onceMd5Password,
                                     int schoolYear, int term) {
        String semester = xqToSemester(schoolYear, term);

        User user = userMapper.selectOne(new LambdaQueryWrapper<User>()
                .eq(User::getUsername, username).last("LIMIT 1"));
        if (user == null) {
            throw new XqeLoginException("系统中不存在学号「" + username + "」对应的用户，请先在学生管理中创建");
        }
        if (user.getClassGroupId() == null) {
            throw new XqeLoginException("学生「" + user.getName() + "」未关联班级，无法确定课表归属班级");
        }
        ClassGroup cg = classGroupMapper.selectById(user.getClassGroupId());
        if (cg == null) {
            throw new XqeLoginException("学生关联的班级不存在，请重新设置");
        }
        String className = cg.getName();
        String studentName = user.getName();

        XqeClient client = new XqeClient(rootUrl);
        client.login(username, onceMd5Password);
        String html = client.getTimetable(schoolYear, term, username);
        List<ParsedCourse> parsed = parseCourseSchedule(html);
        if (parsed.isEmpty()) {
            throw new XqeParseException("课表解析结果为空（可能该学期无课表）");
        }

        int total = 0;
        int created = 0;
        int updated = 0;
        int skipped = 0;
        for (ParsedCourse item : parsed) {
            total++;
            Course dup = courseMapper.selectOne(new LambdaQueryWrapper<Course>()
                    .eq(Course::getClassGroupId, cg.getId())
                    .eq(Course::getSemester, semester)
                    .eq(Course::getName, item.title())
                    .eq(Course::getDayOfWeek, item.weekday())
                    .eq(Course::getStartPeriod, item.startPeriod())
                    .last("LIMIT 1"));
            if (dup != null) {
                boolean changed = !strEq(dup.getTeacher(), item.teacher())
                        || !strEq(dup.getLocation(), item.location())
                        || !intEq(dup.getEndPeriod(), item.endPeriod())
                        || !intEq(dup.getWeekStart(), item.weekStart())
                        || !intEq(dup.getWeekEnd(), item.weekEnd());
                if (changed) {
                    dup.setTeacher(item.teacher());
                    dup.setTeacherId(null);
                    dup.setLocation(item.location());
                    dup.setEndPeriod(item.endPeriod());
                    dup.setWeekStart(item.weekStart());
                    dup.setWeekEnd(item.weekEnd());
                    dup.setUpdatedAt(java.time.LocalDateTime.now());
                    courseMapper.updateById(dup);
                    updated++;
                } else {
                    skipped++;
                }
                continue;
            }
            Course fresh = new Course();
            fresh.setClassGroupId(cg.getId());
            fresh.setSemester(semester);
            fresh.setName(item.title());
            fresh.setTeacher(item.teacher());
            fresh.setTeacherId(null);
            fresh.setLocation(item.location());
            fresh.setDayOfWeek(item.weekday());
            fresh.setStartPeriod(item.startPeriod());
            fresh.setEndPeriod(item.endPeriod());
            fresh.setWeekStart(item.weekStart());
            fresh.setWeekEnd(item.weekEnd());
            fresh.setCredit(null);
            courseMapper.insert(fresh);
            created++;
        }
        return new SyncResult(total, created, updated, skipped, semester, className, studentName);
    }

    private static boolean strEq(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }

    private static boolean intEq(Integer a, Integer b) {
        return a == null ? b == null : a.equals(b);
    }

    // ==================== 喜鹊儿客户端 ====================

    private static class XqeClient {
        private static final long REQUEST_INTERVAL_MS = 200;

        private final String baseUrl;
        private final HttpClient http;
        private final Map<String, String> cookies = new LinkedHashMap<>();
        private long lastRequestAt = 0;
        private String sessionId = "";

        XqeClient(String baseUrl) {
            this.baseUrl = baseUrl.replaceAll("/+$", "");
            this.http = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(8))
                    .followRedirects(HttpClient.Redirect.NORMAL)
                    .build();
        }

        private void throttle() {
            long gap = REQUEST_INTERVAL_MS - (System.currentTimeMillis() - lastRequestAt);
            if (gap > 0) {
                try {
                    Thread.sleep(gap);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            lastRequestAt = System.currentTimeMillis();
        }

        private String cookieHeader() {
            if (cookies.isEmpty()) {
                return "";
            }
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<String, String> e : cookies.entrySet()) {
                if (sb.length() > 0) {
                    sb.append("; ");
                }
                sb.append(e.getKey()).append("=").append(e.getValue());
            }
            return sb.toString();
        }

        private void collectCookies(HttpResponse<?> response) {
            for (String header : response.headers().allValues("set-cookie")) {
                int semi = header.indexOf(';');
                String pair = semi >= 0 ? header.substring(0, semi) : header;
                int eq = pair.indexOf('=');
                if (eq > 0) {
                    cookies.put(pair.substring(0, eq).trim(), pair.substring(eq + 1).trim());
                }
            }
        }

        private HttpResponse<String> doGet(String url, Map<String, String> extraHeaders, boolean initialLogin) {
            throttle();
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(8))
                    .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                            + "(KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36")
                    .GET();
            String cookie = cookieHeader();
            if (!cookie.isEmpty()) {
                builder.header("Cookie", cookie);
            }
            if (extraHeaders != null) {
                for (Map.Entry<String, String> e : extraHeaders.entrySet()) {
                    builder.header(e.getKey(), e.getValue());
                }
            }
            try {
                HttpResponse<String> response = http.send(builder.build(),
                        HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                collectCookies(response);
                return response;
            } catch (Exception e) {
                if (initialLogin) {
                    throw new XqeNetworkException("无法访问教务登录页: " + e.getMessage());
                }
                throw new XqeNetworkException("请求失败: " + e.getMessage());
            }
        }

        private HttpResponse<String> doPost(String url, String body, Map<String, String> extraHeaders) {
            throttle();
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(8))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(body == null ? "" : body, StandardCharsets.UTF_8));
            String cookie = cookieHeader();
            if (!cookie.isEmpty()) {
                builder.header("Cookie", cookie);
            }
            if (extraHeaders != null) {
                for (Map.Entry<String, String> e : extraHeaders.entrySet()) {
                    if (!"Cookie".equalsIgnoreCase(e.getKey())) {
                        builder.header(e.getKey(), e.getValue());
                    }
                }
            }
            try {
                HttpResponse<String> response = http.send(builder.build(),
                        HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                collectCookies(response);
                return response;
            } catch (Exception e) {
                throw new XqeNetworkException("请求失败: " + e.getMessage());
            }
        }

        void login(String username, String onceMd5Password) {
            HttpResponse<String> loginPage = doGet(baseUrl + "/cas/login.action", null, true);
            Matcher matcher = SESSION_ID_RE.matcher(loginPage.body() == null ? "" : loginPage.body());
            if (!matcher.find()) {
                throw new XqeLoginException("登录页未返回 _sessionid，请确认教务地址正确（需为青果教务系统）");
            }
            sessionId = matcher.group(1);
            String jsessionid = cookies.getOrDefault("JSESSIONID", "");

            String deskey = doGet(baseUrl + "/frame/homepage?method=getTempDeskey", null, false)
                    .body();
            deskey = deskey == null ? "" : deskey.trim();
            if (deskey.isEmpty()) {
                throw new XqeLoginException("获取 DES 密钥失败");
            }
            String nowtime = doGet(baseUrl + "/frame/homepage?method=getTempNowtime", null, false)
                    .body();
            nowtime = nowtime == null ? "" : nowtime.trim();
            if (nowtime.isEmpty()) {
                throw new XqeLoginException("获取服务器时间失败");
            }

            String paramsU = Base64.getEncoder().encodeToString(
                    (username + ";;" + sessionId).getBytes(StandardCharsets.UTF_8));
            String paramsP = md5Hex(onceMd5Password + md5Hex(""));
            String paramsV1 = "_u=" + paramsU + "&_p=" + paramsP
                    + "&randnumber=&isPasswordPolicy=1&txt_mm_expression=14&txt_mm_length=15"
                    + "&txt_mm_userzh=0&hid_flag=1&hidlag=1&hid_dxyzm=";
            String token = md5Hex(md5Hex(paramsV1) + md5Hex(nowtime));
            String payload = "params=" + KingoDes.encrypt(paramsV1, deskey)
                    + "&token=" + token + "&timestamp=" + nowtime
                    + "&deskey=" + deskey + "&ssessionid=" + sessionId;

            Map<String, String> headers = new LinkedHashMap<>();
            headers.put("Referer", baseUrl + "/cas/login.action");
            if (!jsessionid.isEmpty()) {
                headers.put("Cookie", "JSESSIONID=" + jsessionid);
            }
            HttpResponse<String> loginResp = doPost(baseUrl + "/cas/logon.action", payload, headers);
            JsonNode data;
            try {
                data = new ObjectMapper().readTree(loginResp.body() == null ? "" : loginResp.body());
            } catch (Exception e) {
                throw new XqeLoginException("登录响应异常（非 JSON），请检查教务地址或账号密码");
            }
            if (data == null || !data.isObject()) {
                throw new XqeLoginException("登录响应异常（非 JSON），请检查教务地址或账号密码");
            }
            String status = data.path("status").asText("");
            if (!"200".equals(status)) {
                String msg = data.hasNonNull("msg") && !data.get("msg").asText().isEmpty()
                        ? data.get("msg").asText()
                        : (data.hasNonNull("message") && !data.get("message").asText().isEmpty()
                        ? data.get("message").asText() : "登录失败");
                throw new XqeLoginException("登录失败：" + msg);
            }
        }

        String getTimetable(int schoolYear, int term, String userCode) {
            String raw = "xn=" + schoolYear + "&xq=" + term + "&xh=" + userCode;
            String encoded = Base64.getEncoder().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
            String url = baseUrl + "/student/wsxk.xskcb10319.jsp?params=" + encoded;
            Map<String, String> headers = new LinkedHashMap<>();
            headers.put("Referer", baseUrl + "/student/xkjg.wdkb.jsp?menucode=S20301");
            String body = doGet(url, headers, false).body();
            body = body == null ? "" : body;
            if (body.contains("未登录")) {
                throw new XqeLoginException("会话已失效，请重新登录");
            }
            String head = body.length() > 500 ? body.substring(0, 500) : body;
            if (head.toLowerCase().contains("login")) {
                throw new XqeLoginException("会话已失效，请重新登录");
            }
            return body;
        }
    }

    // ==================== 课表 HTML 解析 ====================

    private static boolean hasRange(String text, Pattern rangeRe, Pattern singleRe) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        if (rangeRe.matcher(text).find()) {
            return true;
        }
        return singleRe.matcher(text).find();
    }

    /** 返回 [min, max]；无匹配则 null。 */
    private static int[] parseRanges(String text, Pattern rangeRe, Pattern singleRe) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        List<Integer> values = new ArrayList<>();
        Matcher m = rangeRe.matcher(text);
        while (m.find()) {
            values.add(Integer.parseInt(m.group(1)));
            values.add(Integer.parseInt(m.group(2)));
        }
        if (values.isEmpty()) {
            Matcher s = singleRe.matcher(text);
            while (s.find()) {
                values.add(Integer.parseInt(s.group(1)));
            }
        }
        if (values.isEmpty()) {
            return null;
        }
        int min = values.get(0);
        int max = values.get(0);
        for (int v : values) {
            min = Math.min(min, v);
            max = Math.max(max, v);
        }
        return new int[]{min, max};
    }

    private static String textNoSpace(Element el) {
        StringBuilder sb = new StringBuilder();
        collectTextNodes(el, sb, false);
        return sb.toString();
    }

    private static void collectTextNodes(Node node, StringBuilder sb, boolean withSeparator) {
        List<String> parts = new ArrayList<>();
        List<Node> stack = new ArrayList<>(node.childNodes());
        // 深度优先按文档顺序收集文本节点
        collectList(node, parts);
        if (withSeparator) {
            sb.append(String.join("|", parts));
        } else {
            for (String p : parts) {
                sb.append(p.trim());
            }
        }
    }

    private static void collectList(Node node, List<String> out) {
        for (Node child : node.childNodes()) {
            if (child instanceof TextNode tn) {
                out.add(tn.text());
            } else if (child instanceof Element) {
                collectList(child, out);
            }
        }
    }

    static List<ParsedCourse> parseCourseSchedule(String html) {
        List<ParsedCourse> courses = new ArrayList<>();
        Document doc = Jsoup.parse(html == null ? "" : html);
        Element table = doc.selectFirst("table#mytable");
        if (table == null) {
            throw new XqeParseException("课表页面未找到 table#mytable，可能学期无课表或页面结构变化");
        }
        for (Element row : table.getElementsByTag("tr")) {
            List<Element> tdsAll = new ArrayList<>();
            for (Element child : row.children()) {
                if ("td".equals(child.tagName())) {
                    tdsAll.add(child);
                }
            }
            if (tdsAll.isEmpty()) {
                continue;
            }
            String rowText = row.text().replace(" ", "");
            boolean isHeader = false;
            if (rowText.length() < 40) {
                for (String day : WEEKDAYS_CN) {
                    if (rowText.contains(day)) {
                        isHeader = true;
                        break;
                    }
                }
            }
            if (isHeader) {
                continue;
            }
            List<Element> cells = new ArrayList<>();
            for (Element td : tdsAll) {
                if (!td.classNames().contains("td1")) {
                    cells.add(td);
                }
            }
            if (cells.size() > 7) {
                cells = cells.subList(0, 7);
            }
            if (cells.isEmpty()) {
                continue;
            }
            for (int dayIdx = 0; dayIdx < cells.size(); dayIdx++) {
                Element cell = cells.get(dayIdx);
                for (Element div : cell.children()) {
                    if (!"div".equals(div.tagName())) {
                        continue;
                    }
                    String style = div.attr("style").replace(" ", "");
                    if (!style.contains("padding-bottom:5px;clear:both;") && !style.contains("clear:both")) {
                        continue;
                    }
                    Element titleFont = null;
                    for (Element font : div.getElementsByTag("font")) {
                        String fstyle = font.attr("style").replace(" ", "");
                        if (fstyle.contains("font-weight:bolder")) {
                            titleFont = font;
                            break;
                        }
                    }
                    if (titleFont == null) {
                        continue;
                    }
                    String title = titleFont.text().trim();
                    if (title.isEmpty()) {
                        continue;
                    }
                    List<String> texts = new ArrayList<>();
                    collectList(div, texts);
                    String[] rawLines = String.join("|", texts).split("\\|", -1);
                    List<String> lines = new ArrayList<>();
                    for (String l : rawLines) {
                        String t = l.trim();
                        if (!t.isEmpty()) {
                            lines.add(t);
                        }
                    }
                    String teacher = "";
                    String weekText = "";
                    String location = "";
                    for (String line : lines) {
                        if (line.contains("教师")) {
                            teacher = line.replace("教师:", "").replace("教师：", "").trim();
                        } else if ((line.contains("周") && line.contains("节"))
                                || BRACKET_DIGIT_RE.matcher(line).find()) {
                            weekText = line;
                        } else if (line.contains("节") && line.contains("周")) {
                            weekText = line;
                        }
                    }
                    for (int li = lines.size() - 1; li >= 0; li--) {
                        String line = lines.get(li);
                        if (!line.contains("周") && !line.contains("节")
                                && !line.contains("教师") && !line.equals(title)) {
                            location = line;
                            break;
                        }
                    }
                    int[] week = parseRanges(weekText, WEEK_RANGE_RE, WEEK_SINGLE_RE);
                    int weekStart = week == null ? 1 : week[0];
                    int weekEnd = week == null ? 1 : week[1];
                    int[] period = parseRanges(weekText.isEmpty() ? weekText : weekText,
                            PERIOD_RANGE_RE, PERIOD_SINGLE_RE);
                    int startPeriod = period == null ? 1 : period[0];
                    int endPeriod = period == null ? 2 : period[1];
                    courses.add(new ParsedCourse(
                            dayIdx + 1,
                            title,
                            teacher.isEmpty() ? "未知" : teacher,
                            weekStart, weekEnd,
                            startPeriod, endPeriod,
                            location.isEmpty() ? "待定" : location));
                }
            }
        }
        return courses;
    }
}
