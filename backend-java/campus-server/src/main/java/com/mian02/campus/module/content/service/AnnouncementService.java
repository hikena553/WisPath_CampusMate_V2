package com.mian02.campus.module.content.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.mian02.campus.common.exception.BizException;
import com.mian02.campus.infra.storage.FileStorageService;
import com.mian02.campus.module.academic.entity.ClassGroup;
import com.mian02.campus.module.academic.mapper.ClassGroupMapper;
import com.mian02.campus.module.content.entity.AnnouncementRead;
import com.mian02.campus.module.content.entity.TeacherAnnouncement;
import com.mian02.campus.module.content.mapper.AnnouncementReadMapper;
import com.mian02.campus.module.content.mapper.TeacherAnnouncementMapper;
import com.mian02.campus.module.message.entity.Notification;
import com.mian02.campus.module.message.mapper.NotificationMapper;
import com.mian02.campus.module.message.service.NotificationService;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * 公告（复刻 Python app/api/announcement.py 的 14 个公告端点）。
 *
 * <p>教师端下线后「教师公告」实际由管理员发布，因此 teacher_id 一律是操作人（管理员）id：
 * 管理员公告对全体学生可见，历史教师公告仍按学生 tutor_id 可见。发布范围 class_group_id 为空
 * 表示全体学生，否则只发往指定班级；阅读统计按公告自身的投递范围计算应读人数。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AnnouncementService {

    private static final Set<String> URGENCIES = Set.of("normal", "important", "urgent");
    private static final String TYPE_ANNOUNCEMENT = "ANNOUNCEMENT";
    private static final String NOTICE_LINK = "/student/campus?tab=notice";
    private static final String ATTACHMENT_URL_PREFIX = "/api/files/announcements/";
    private static final int MAX_LIST = 50;

    private final TeacherAnnouncementMapper announcementMapper;
    private final AnnouncementReadMapper announcementReadMapper;
    private final UserMapper userMapper;
    private final ClassGroupMapper classGroupMapper;
    private final NotificationMapper notificationMapper;
    private final NotificationService notificationService;
    private final FileStorageService storage;

    // ==================== 权限与用户 ====================

    private User requireUser(long userId) {
        User user = userMapper.selectById(userId);
        if (user == null) {
            throw BizException.unauthorized("用户不存在");
        }
        return user;
    }

    private static boolean isAdmin(User user) {
        return user != null && "ADMIN".equalsIgnoreCase(user.getRole());
    }

    private static boolean isStudent(User user) {
        return user != null && "STUDENT".equalsIgnoreCase(user.getRole());
    }

    private static void requireAdmin(User user) {
        if (!isAdmin(user)) {
            throw BizException.forbidden("仅管理员可操作");
        }
    }

    private static void requireStudent(User user) {
        if (!isStudent(user)) {
            throw BizException.forbidden("仅学生可访问");
        }
    }

    // ==================== 教师端列表 ====================

    /** 发布公告时可选的目标班级：列全校有学生的班级并带人数（管理员可向任意班级发布）。 */
    public List<Map<String, Object>> listClasses(long userId) {
        requireAdmin(requireUser(userId));
        List<Map<String, Object>> rows = userMapper.selectMaps(new QueryWrapper<User>()
                .select("class_group_id AS cid", "COUNT(id) AS cnt")
                .eq("role", "STUDENT")
                .isNotNull("class_group_id")
                .groupBy("class_group_id"));
        if (rows.isEmpty()) {
            return List.of();
        }
        Set<Integer> ids = rows.stream().map(r -> intVal(r.get("cid"))).collect(Collectors.toSet());
        Map<Integer, String> names = classNames(ids);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            int cid = intVal(row.get("cid"));
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", cid);
            m.put("name", names.getOrDefault(cid, "班级" + cid));
            m.put("student_count", intVal(row.get("cnt")));
            out.add(m);
        }
        out.sort(Comparator.comparing(m -> String.valueOf(m.get("name"))));
        return out;
    }

    /** 最近 50 条公告（不分状态），带作者名与阅读统计。 */
    public List<Map<String, Object>> listTeacherAnnouncements(long userId) {
        requireAdmin(requireUser(userId));
        List<TeacherAnnouncement> items = announcementMapper.selectList(
                new LambdaQueryWrapper<TeacherAnnouncement>()
                        .orderByDesc(TeacherAnnouncement::getCreatedAt)
                        .last("LIMIT " + MAX_LIST));
        return toOutList(items);
    }

    /** 分页列表：status 只接受 published / withdrawn，其余视为不过滤。 */
    public Map<String, Object> page(long userId, String status, int page, int pageSize) {
        requireAdmin(requireUser(userId));
        if (page < 1) {
            throw BizException.unprocessable("page 必须大于等于 1");
        }
        if (pageSize < 1 || pageSize > 100) {
            throw BizException.unprocessable("page_size 需在 1-100 之间");
        }
        LambdaQueryWrapper<TeacherAnnouncement> query = new LambdaQueryWrapper<>();
        if ("published".equals(status) || "withdrawn".equals(status)) {
            query.eq(TeacherAnnouncement::getStatus, status);
        }
        long total = announcementMapper.selectCount(query);
        List<TeacherAnnouncement> items = announcementMapper.selectList(query
                .orderByDesc(TeacherAnnouncement::getCreatedAt)
                .last("LIMIT " + pageSize + " OFFSET " + ((page - 1) * pageSize)));

        Map<String, Object> counts = new LinkedHashMap<>();
        counts.put("all", 0);
        counts.put("published", 0);
        counts.put("withdrawn", 0);
        int all = 0;
        for (Map<String, Object> row : announcementMapper.selectMaps(new QueryWrapper<TeacherAnnouncement>()
                .select("status AS st", "COUNT(id) AS cnt").groupBy("status"))) {
            Object st = row.get("st");
            int cnt = intVal(row.get("cnt"));
            if (st != null) {
                counts.put(String.valueOf(st), cnt);
            }
            all += cnt;
        }
        counts.put("all", all);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", toOutList(items));
        out.put("total", (int) total);
        out.put("page", page);
        out.put("page_size", pageSize);
        out.put("counts", counts);
        return out;
    }

    // ==================== 发布 / 编辑 / 撤回 ====================

    public Map<String, Object> create(long userId, String title, String content, String urgency,
                                      Integer classGroupId, MultipartFile file) {
        User user = requireUser(userId);
        requireAdmin(user);
        String urg = normalizeUrgency(urgency);
        Integer targetClass = resolveClassScope(user.getId(), classGroupId);
        String attachmentUrl = (file != null && !file.isEmpty()) ? storeAttachment(file) : null;

        TeacherAnnouncement item = new TeacherAnnouncement();
        item.setTeacherId(user.getId());
        item.setTitle(title);
        item.setContent(content);
        item.setUrgency(urg.toUpperCase(Locale.ROOT));
        item.setAttachmentUrl(attachmentUrl);
        item.setClassGroupId(targetClass);
        item.setStatus("published");
        announcementMapper.insert(item);

        TeacherAnnouncement saved = announcementMapper.selectById(item.getId());
        sendAnnouncementNotifications(user.getId(), saved);
        return toOut(saved, user.getName());
    }

    /** 编辑公告：标题、正文、紧急程度、范围，可选替换附件；发布中的公告会重发通知。 */
    public Map<String, Object> update(long userId, int announcementId, String title, String content,
                                      String urgency, Integer classGroupId, MultipartFile file) {
        User user = requireUser(userId);
        requireAdmin(user);
        TeacherAnnouncement item = announcementMapper.selectById(announcementId);
        if (item == null) {
            throw BizException.notFound("公告不存在");
        }
        if (title == null || title.strip().isEmpty() || content == null || content.strip().isEmpty()) {
            throw BizException.badRequest("公告标题和内容不能为空");
        }
        String urg = normalizeUrgency(urgency);
        Integer targetClass = resolveClassScope(user.getId(), classGroupId);

        item.setTitle(title.strip());
        item.setContent(content.strip());
        item.setUrgency(urg.toUpperCase(Locale.ROOT));
        item.setClassGroupId(targetClass);
        if (file != null && !file.isEmpty()) {
            item.setAttachmentUrl(storeAttachment(file));
        }
        announcementMapper.updateById(item);
        TeacherAnnouncement saved = announcementMapper.selectById(announcementId);

        deleteAnnouncementNotifications(announcementId);
        if (saved.getStatus() == null || "published".equals(saved.getStatus())) {
            sendAnnouncementNotifications(user.getId(), saved);
        }
        return toOut(saved, user.getName());
    }

    /** 撤回公告：学生端立即不可见，保留记录与阅读统计，可重新发布。 */
    public Map<String, Object> withdraw(long userId, int announcementId) {
        User user = requireUser(userId);
        requireAdmin(user);
        TeacherAnnouncement item = announcementMapper.selectById(announcementId);
        if (item == null) {
            throw BizException.notFound("公告不存在");
        }
        item.setStatus("withdrawn");
        announcementMapper.updateById(item);
        deleteAnnouncementNotifications(announcementId);
        return toOut(announcementMapper.selectById(announcementId), user.getName());
    }

    /** 重新发布已撤回公告：恢复学生端可见并重发通知。 */
    public Map<String, Object> republish(long userId, int announcementId) {
        User user = requireUser(userId);
        requireAdmin(user);
        TeacherAnnouncement item = announcementMapper.selectById(announcementId);
        if (item == null) {
            throw BizException.notFound("公告不存在");
        }
        item.setStatus("published");
        announcementMapper.updateById(item);
        TeacherAnnouncement saved = announcementMapper.selectById(announcementId);
        deleteAnnouncementNotifications(announcementId);
        sendAnnouncementNotifications(user.getId(), saved);
        return toOut(saved, user.getName());
    }

    public Map<String, Object> delete(long userId, int announcementId) {
        requireAdmin(requireUser(userId));
        TeacherAnnouncement item = announcementMapper.selectById(announcementId);
        if (item == null) {
            throw BizException.notFound("公告不存在");
        }
        deleteAnnouncementNotifications(announcementId);
        announcementReadMapper.delete(new LambdaQueryWrapper<AnnouncementRead>()
                .eq(AnnouncementRead::getAnnouncementId, announcementId));
        announcementMapper.deleteById(announcementId);
        return ok(null, null);
    }

    // ==================== 触达与提醒 ====================

    /** 公告触达回执：基于 announcement_reads 真实统计「已读 / 应读 / 触达率」。 */
    public Map<String, Object> reach(long userId) {
        requireAdmin(requireUser(userId));
        List<TeacherAnnouncement> items = announcementMapper.selectList(
                new LambdaQueryWrapper<TeacherAnnouncement>()
                        .orderByDesc(TeacherAnnouncement::getCreatedAt)
                        .last("LIMIT " + MAX_LIST));
        Map<Integer, int[]> stats = readStats(items);
        List<Map<String, Object>> outItems = new ArrayList<>();
        int sumTotal = 0;
        int sumRead = 0;
        for (TeacherAnnouncement a : items) {
            int[] s = stats.getOrDefault(a.getId(), new int[]{0, 0, 0});
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("announcement_id", a.getId());
            m.put("title", a.getTitle());
            m.put("urgency", lower(a.getUrgency(), "normal"));
            m.put("total", s[1]);
            m.put("read", s[0]);
            m.put("rate", s[2]);
            outItems.add(m);
            sumTotal += s[1];
            sumRead += s[0];
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", outItems);
        out.put("total", sumTotal);
        out.put("read", sumRead);
        out.put("rate", sumTotal > 0 ? pyRound(sumRead * 100.0 / sumTotal) : 0);
        return out;
    }

    /** 对最近公告中仍未读的学生补发站内提醒（真实写通知）。 */
    public Map<String, Object> remind(long userId) {
        User user = requireUser(userId);
        requireAdmin(user);
        List<TeacherAnnouncement> items = announcementMapper.selectList(
                new LambdaQueryWrapper<TeacherAnnouncement>()
                        .eq(TeacherAnnouncement::getStatus, "published")
                        .orderByDesc(TeacherAnnouncement::getCreatedAt)
                        .last("LIMIT " + MAX_LIST));
        if (items.isEmpty()) {
            return ok("reminded", 0);
        }
        Map<Integer, List<Integer>> scopeCache = new HashMap<>();
        int reminded = 0;
        for (TeacherAnnouncement a : items) {
            List<Integer> targetIds = scopeCache.computeIfAbsent(a.getClassGroupId(),
                    cid -> targetStudentIds(user.getId(), cid));
            if (targetIds.isEmpty()) {
                continue;
            }
            Set<Integer> readIds = new HashSet<>();
            for (AnnouncementRead r : announcementReadMapper.selectList(
                    new LambdaQueryWrapper<AnnouncementRead>()
                            .eq(AnnouncementRead::getAnnouncementId, a.getId())
                            .select(AnnouncementRead::getStudentId))) {
                readIds.add(r.getStudentId());
            }
            List<Integer> unreadIds = targetIds.stream().filter(id -> !readIds.contains(id)).toList();
            if (unreadIds.isEmpty()) {
                continue;
            }
            try {
                notificationService.sendBatchNotifications(unreadIds, "【提醒】" + a.getTitle(),
                        truncate(a.getContent(), 200), TYPE_ANNOUNCEMENT, NOTICE_LINK, a.getId(),
                        user.getId(), a.getUrgency());
                reminded += unreadIds.size();
            } catch (Exception e) {
                log.error("补发公告提醒失败 announcement_id={}", a.getId(), e);
            }
        }
        return ok("reminded", reminded);
    }

    // ==================== 学生端 ====================

    public List<Map<String, Object>> listStudentAnnouncements(long userId, boolean unreadOnly) {
        User user = requireUser(userId);
        requireStudent(user);
        String tutorName = "管理员";
        if (user.getTutorId() != null) {
            User tutor = userMapper.selectById(user.getTutorId());
            if (tutor != null) {
                tutorName = tutor.getName() == null ? "" : tutor.getName();
            }
        }

        LambdaQueryWrapper<TeacherAnnouncement> query = new LambdaQueryWrapper<>();
        applyStudentVisible(query, user);
        applyClassScope(query, user.getClassGroupId());
        if (unreadOnly) {
            List<Integer> readIds = readAnnouncementIds(user.getId());
            if (!readIds.isEmpty()) {
                query.notIn(TeacherAnnouncement::getId, readIds);
            }
        }
        List<TeacherAnnouncement> items = announcementMapper.selectList(
                query.orderByDesc(TeacherAnnouncement::getCreatedAt));
        Map<Integer, String> names = classNames(items.stream()
                .map(TeacherAnnouncement::getClassGroupId).collect(Collectors.toSet()));
        Set<Integer> readSet = new HashSet<>(readAnnouncementIds(user.getId()));

        List<Map<String, Object>> result = new ArrayList<>();
        for (TeacherAnnouncement a : items) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", a.getId());
            m.put("teacher_id", a.getTeacherId());
            m.put("teacher_name", tutorName);
            m.put("title", a.getTitle());
            m.put("content", a.getContent());
            m.put("urgency", lower(a.getUrgency(), "normal"));
            m.put("attachment_url", a.getAttachmentUrl());
            m.put("class_group_id", a.getClassGroupId());
            m.put("class_name", a.getClassGroupId() == null ? ""
                    : names.getOrDefault(a.getClassGroupId(), ""));
            // 学生端不展示阅读统计，但 Python 的 AnnouncementOut 带默认值，需对齐字段
            m.put("status", "published");
            m.put("read_count", 0);
            m.put("target_count", 0);
            m.put("read_rate", 0);
            m.put("is_read", readSet.contains(a.getId()));
            m.put("created_at", a.getCreatedAt());
            result.add(m);
        }
        return result;
    }

    public Map<String, Object> unreadCount(long userId) {
        User user = requireUser(userId);
        requireStudent(user);
        LambdaQueryWrapper<TeacherAnnouncement> query = new LambdaQueryWrapper<>();
        applyStudentVisible(query, user);
        applyClassScope(query, user.getClassGroupId());
        List<Integer> readIds = readAnnouncementIds(user.getId());
        if (!readIds.isEmpty()) {
            query.notIn(TeacherAnnouncement::getId, readIds);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("count", (int) (long) announcementMapper.selectCount(query));
        return out;
    }

    /** 标记已读：只能标记「确实发给自己」的公告，口径与列表/未读数保持一致。 */
    public Map<String, Object> markRead(long userId, int announcementId) {
        User user = requireUser(userId);
        requireStudent(user);
        LambdaQueryWrapper<TeacherAnnouncement> query = new LambdaQueryWrapper<>();
        applyStudentVisible(query, user);
        query.eq(TeacherAnnouncement::getId, announcementId);
        TeacherAnnouncement ann = announcementMapper.selectOne(query);
        if (ann == null) {
            throw BizException.notFound("公告不存在");
        }
        if (ann.getClassGroupId() != null && !ann.getClassGroupId().equals(user.getClassGroupId())) {
            throw BizException.forbidden("无权查看该公告");
        }
        long existing = announcementReadMapper.selectCount(new LambdaQueryWrapper<AnnouncementRead>()
                .eq(AnnouncementRead::getStudentId, user.getId())
                .eq(AnnouncementRead::getAnnouncementId, announcementId));
        if (existing == 0) {
            AnnouncementRead row = new AnnouncementRead();
            row.setStudentId(user.getId());
            row.setAnnouncementId(announcementId);
            row.setReadAt(LocalDateTime.now(ZoneOffset.UTC));
            announcementReadMapper.insert(row);
        }
        return ok(null, null);
    }

    // ==================== 内部：范围与通知 ====================

    /** 校验并归一化发布目标班级：null/0 = 全体；管理员可向任意已存在班级发布。 */
    private Integer resolveClassScope(int actorId, Integer classGroupId) {
        if (classGroupId == null || classGroupId == 0) {
            return null;
        }
        User actor = userMapper.selectById(actorId);
        if (isAdmin(actor)) {
            if (classGroupMapper.selectById(classGroupId) == null) {
                throw BizException.badRequest("所选班级不存在");
            }
            return classGroupId;
        }
        long owned = userMapper.selectCount(new LambdaQueryWrapper<User>()
                .eq(User::getRole, "STUDENT")
                .eq(User::getTutorId, actorId)
                .eq(User::getClassGroupId, classGroupId));
        if (owned == 0) {
            throw BizException.badRequest("所选班级下没有你的学生，请重新选择");
        }
        return classGroupId;
    }

    /** 按发布范围计算收件人：管理员=全体学生（可按班级），历史教师=名下学生。 */
    private List<Integer> targetStudentIds(int actorId, Integer classGroupId) {
        boolean admin = isAdmin(userMapper.selectById(actorId));
        LambdaQueryWrapper<User> query = new LambdaQueryWrapper<User>()
                .eq(User::getRole, "STUDENT")
                .select(User::getId);
        if (!admin) {
            query.eq(User::getTutorId, actorId);
        }
        if (classGroupId != null) {
            query.eq(User::getClassGroupId, classGroupId);
        }
        return userMapper.selectList(query).stream().map(User::getId).toList();
    }

    private void sendAnnouncementNotifications(int actorId, TeacherAnnouncement item) {
        if (item == null) {
            return;
        }
        List<Integer> studentIds = targetStudentIds(actorId, item.getClassGroupId());
        if (studentIds.isEmpty()) {
            return;
        }
        String urgency = lower(item.getUrgency(), "normal");
        String label = switch (urgency) {
            case "important" -> "重要";
            case "urgent" -> "紧急";
            default -> "普通";
        };
        String scopeLabel = "";
        if (item.getClassGroupId() != null) {
            String cname = classNames(List.of(item.getClassGroupId())).get(item.getClassGroupId());
            if (cname != null && !cname.isEmpty()) {
                scopeLabel = "·" + cname;
            }
        }
        try {
            notificationService.sendBatchNotifications(studentIds,
                    "[" + label + "公告" + scopeLabel + "] " + item.getTitle(),
                    truncate(item.getContent(), 200), TYPE_ANNOUNCEMENT, NOTICE_LINK,
                    item.getId(), actorId, item.getUrgency());
        } catch (Exception e) {
            log.error("公告推送站内通知失败 announcement_id={}", item.getId(), e);
        }
    }

    private void deleteAnnouncementNotifications(int announcementId) {
        notificationMapper.delete(new LambdaQueryWrapper<Notification>()
                .eq(Notification::getType, TYPE_ANNOUNCEMENT)
                .eq(Notification::getRelatedId, announcementId));
    }

    // ==================== 内部：可见性 ====================

    private List<Integer> adminIds() {
        return userMapper.selectList(new LambdaQueryWrapper<User>()
                .eq(User::getRole, "ADMIN").select(User::getId)).stream().map(User::getId).toList();
    }

    /** 学生可见：管理员公告对全体可见 + 历史辅导员公告仅其名下学生可见；已撤回不可见。 */
    private void applyStudentVisible(LambdaQueryWrapper<TeacherAnnouncement> query, User user) {
        List<Integer> admins = adminIds();
        Integer tutorId = user.getTutorId();
        if (admins.isEmpty() && tutorId == null) {
            query.eq(TeacherAnnouncement::getId, -1);
        } else if (admins.isEmpty()) {
            query.eq(TeacherAnnouncement::getTeacherId, tutorId);
        } else if (tutorId == null) {
            query.in(TeacherAnnouncement::getTeacherId, admins);
        } else {
            query.and(w -> w.in(TeacherAnnouncement::getTeacherId, admins)
                    .or().eq(TeacherAnnouncement::getTeacherId, tutorId));
        }
        query.eq(TeacherAnnouncement::getStatus, "published");
    }

    /** 定向公告只给目标班学生看；无班级归属的学生只看全体公告。 */
    private static void applyClassScope(LambdaQueryWrapper<TeacherAnnouncement> query, Integer classGroupId) {
        if (classGroupId != null) {
            query.and(w -> w.isNull(TeacherAnnouncement::getClassGroupId)
                    .or().eq(TeacherAnnouncement::getClassGroupId, classGroupId));
        } else {
            query.isNull(TeacherAnnouncement::getClassGroupId);
        }
    }

    private List<Integer> readAnnouncementIds(int studentId) {
        return announcementReadMapper.selectList(new LambdaQueryWrapper<AnnouncementRead>()
                .eq(AnnouncementRead::getStudentId, studentId)
                .select(AnnouncementRead::getAnnouncementId)).stream()
                .map(AnnouncementRead::getAnnouncementId).toList();
    }

    // ==================== 内部：出参与统计 ====================

    private List<Map<String, Object>> toOutList(List<TeacherAnnouncement> items) {
        if (items.isEmpty()) {
            return List.of();
        }
        Map<Integer, String> authorNames = userNames(items.stream()
                .map(TeacherAnnouncement::getTeacherId).collect(Collectors.toSet()));
        Map<Integer, int[]> stats = readStats(items);
        List<Map<String, Object>> out = new ArrayList<>();
        for (TeacherAnnouncement a : items) {
            out.add(buildOut(a, authorNames.getOrDefault(a.getTeacherId(), ""),
                    stats.getOrDefault(a.getId(), new int[]{0, 0, 0})));
        }
        return out;
    }

    private Map<String, Object> toOut(TeacherAnnouncement item, String teacherName) {
        String name = teacherName;
        if (name == null) {
            name = userNames(Set.of(item.getTeacherId())).getOrDefault(item.getTeacherId(), "");
        }
        int[] stats = readStats(List.of(item)).getOrDefault(item.getId(), new int[]{0, 0, 0});
        return buildOut(item, name, stats);
    }

    private Map<String, Object> buildOut(TeacherAnnouncement a, String teacherName, int[] stats) {
        String className = "";
        if (a.getClassGroupId() != null) {
            className = classNames(List.of(a.getClassGroupId())).getOrDefault(a.getClassGroupId(), "");
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", a.getId());
        m.put("teacher_id", a.getTeacherId());
        m.put("teacher_name", teacherName == null ? "" : teacherName);
        m.put("title", a.getTitle());
        m.put("content", a.getContent());
        m.put("urgency", lower(a.getUrgency(), "normal"));
        m.put("attachment_url", a.getAttachmentUrl());
        m.put("class_group_id", a.getClassGroupId());
        m.put("class_name", className);
        m.put("status", a.getStatus() == null ? "published" : a.getStatus());
        m.put("read_count", stats[0]);
        m.put("target_count", stats[1]);
        m.put("read_rate", stats[2]);
        m.put("is_read", false);
        m.put("created_at", a.getCreatedAt());
        return m;
    }

    /** 批量计算阅读情况：{公告 id: [已读人数, 应读人数, 触达率%]}。 */
    private Map<Integer, int[]> readStats(List<TeacherAnnouncement> announcements) {
        if (announcements.isEmpty()) {
            return Map.of();
        }
        List<Integer> ids = announcements.stream().map(TeacherAnnouncement::getId).toList();
        Map<Integer, Integer> readMap = new HashMap<>();
        for (Map<String, Object> row : announcementReadMapper.selectMaps(new QueryWrapper<AnnouncementRead>()
                .select("announcement_id AS aid", "COUNT(DISTINCT student_id) AS cnt")
                .in("announcement_id", ids).groupBy("announcement_id"))) {
            readMap.put(intVal(row.get("aid")), intVal(row.get("cnt")));
        }

        Set<Integer> admins = new HashSet<>(adminIds());
        int totalStudents = (int) (long) userMapper.selectCount(new LambdaQueryWrapper<User>()
                .eq(User::getRole, "STUDENT"));
        Map<Integer, Integer> classCounts = new HashMap<>();
        for (Map<String, Object> row : userMapper.selectMaps(new QueryWrapper<User>()
                .select("class_group_id AS cid", "COUNT(id) AS cnt")
                .eq("role", "STUDENT").isNotNull("class_group_id").groupBy("class_group_id"))) {
            classCounts.put(intVal(row.get("cid")), intVal(row.get("cnt")));
        }
        Map<Integer, Integer> tutorCounts = new HashMap<>();
        for (Map<String, Object> row : userMapper.selectMaps(new QueryWrapper<User>()
                .select("tutor_id AS tid", "COUNT(id) AS cnt")
                .eq("role", "STUDENT").isNotNull("tutor_id").groupBy("tutor_id"))) {
            tutorCounts.put(intVal(row.get("tid")), intVal(row.get("cnt")));
        }

        Map<Integer, int[]> stats = new HashMap<>();
        for (TeacherAnnouncement a : announcements) {
            int target;
            if (admins.contains(a.getTeacherId())) {
                target = a.getClassGroupId() != null
                        ? classCounts.getOrDefault(a.getClassGroupId(), 0) : totalStudents;
            } else if (a.getClassGroupId() != null) {
                target = (int) (long) userMapper.selectCount(new LambdaQueryWrapper<User>()
                        .eq(User::getRole, "STUDENT")
                        .eq(User::getTutorId, a.getTeacherId())
                        .eq(User::getClassGroupId, a.getClassGroupId()));
            } else {
                target = tutorCounts.getOrDefault(a.getTeacherId(), 0);
            }
            int read = readMap.getOrDefault(a.getId(), 0);
            int rate = target > 0 ? Math.min(pyRound(read * 100.0 / target), 100) : 0;
            stats.put(a.getId(), new int[]{read, target, rate});
        }
        return stats;
    }

    private Map<Integer, String> classNames(Collection<Integer> ids) {
        Set<Integer> clean = ids.stream().filter(Objects::nonNull).collect(Collectors.toSet());
        if (clean.isEmpty()) {
            return Map.of();
        }
        Map<Integer, String> out = new HashMap<>();
        for (ClassGroup cg : classGroupMapper.selectBatchIds(clean)) {
            out.put(cg.getId(), cg.getName());
        }
        return out;
    }

    private Map<Integer, String> userNames(Collection<Integer> ids) {
        Set<Integer> clean = ids.stream().filter(Objects::nonNull).collect(Collectors.toSet());
        if (clean.isEmpty()) {
            return Map.of();
        }
        Map<Integer, String> out = new HashMap<>();
        for (User u : userMapper.selectList(new LambdaQueryWrapper<User>()
                .in(User::getId, clean).select(User::getId, User::getName))) {
            out.put(u.getId(), u.getName() == null ? "" : u.getName());
        }
        return out;
    }

    // ==================== 内部：附件与小工具 ====================

    private String storeAttachment(MultipartFile file) {
        try {
            String ext = FileStorageService.extensionOf(file.getOriginalFilename());
            String name = UUID.randomUUID().toString().replace("-", "") + ext;
            Path dir = storage.categoryDir("announcements");
            Files.createDirectories(dir);
            Files.write(dir.resolve(name), file.getBytes());
            return ATTACHMENT_URL_PREFIX + name;
        } catch (IOException e) {
            log.error("公告附件保存失败", e);
            throw new BizException(500, "附件保存失败");
        }
    }

    private static String normalizeUrgency(String urgency) {
        if (urgency == null || !URGENCIES.contains(urgency)) {
            return "normal";
        }
        return urgency;
    }

    private static String lower(String value, String fallback) {
        return value == null || value.isEmpty() ? fallback : value.toLowerCase(Locale.ROOT);
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() > max ? value.substring(0, max) : value;
    }

    private static int intVal(Object v) {
        return v instanceof Number n ? n.intValue() : 0;
    }

    /** 对齐 Python round() 的银行家舍入（四舍六入五取偶），避免触达率差 1。 */
    private static int pyRound(double value) {
        return BigDecimal.valueOf(value).setScale(0, RoundingMode.HALF_EVEN).intValue();
    }

    private static Map<String, Object> ok(String key, Object value) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        if (key != null) {
            out.put(key, value);
        }
        return out;
    }
}
