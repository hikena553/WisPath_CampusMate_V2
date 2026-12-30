package com.mian02.campus.module.ai.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mian02.campus.module.academic.entity.Course;
import com.mian02.campus.module.academic.entity.Exam;
import com.mian02.campus.module.academic.mapper.CourseMapper;
import com.mian02.campus.module.academic.mapper.ExamMapper;
import com.mian02.campus.module.content.entity.AnnouncementRead;
import com.mian02.campus.module.content.entity.TeacherAnnouncement;
import com.mian02.campus.module.content.entity.TeacherSchedule;
import com.mian02.campus.module.content.mapper.AnnouncementReadMapper;
import com.mian02.campus.module.content.mapper.TeacherAnnouncementMapper;
import com.mian02.campus.module.content.mapper.TeacherScheduleMapper;
import com.mian02.campus.module.plan.entity.PlanTask;
import com.mian02.campus.module.plan.entity.StudyPlan;
import com.mian02.campus.module.plan.mapper.PlanTaskMapper;
import com.mian02.campus.module.plan.mapper.StudyPlanMapper;
import com.mian02.campus.module.service.entity.LeaveRequest;
import com.mian02.campus.module.service.mapper.LeaveRequestMapper;
import com.mian02.campus.module.user.entity.User;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Agent 推荐问题（对齐 Python app/api/agent.py::get_recommendations）：
 * 只来自「真实数据信号 + 角色预设清单」，不做 LLM 自由生成；固定返回 4 条；
 * 同一用户 5 分钟缓存。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AgentRecommendationService {

    private static final int RECOMMEND_COUNT = 4;
    private static final long CACHE_TTL_MS = 300_000L;

    private static final List<String> STUDENT_DEFAULTS = List.of(
            "帮我查一下下周的课程安排",
            "我今天的计划任务有哪些",
            "查一下我的作品集",
            "社区最近有什么热门帖子");
    private static final List<String> ADMIN_DEFAULTS = List.of(
            "帮我查看今天的待办任务",
            "帮我看看最近的教务处公告",
            "帮我记一条成长档案",
            "帮我查看这个月的日程安排");

    private final PlanTaskMapper planTaskMapper;
    private final StudyPlanMapper studyPlanMapper;
    private final TeacherAnnouncementMapper announcementMapper;
    private final AnnouncementReadMapper announcementReadMapper;
    private final LeaveRequestMapper leaveRequestMapper;
    private final CourseMapper courseMapper;
    private final ExamMapper examMapper;
    private final TeacherScheduleMapper teacherScheduleMapper;

    private final Map<String, CacheEntry> cache = new ConcurrentHashMap<>();

    private record CacheEntry(long ts, List<String> items) {
    }

    private static String roleOf(User user) {
        return user.getRole() == null ? "" : user.getRole().toLowerCase(java.util.Locale.ROOT);
    }

    public Map<String, Object> recommendations(User user) {
        String cacheKey = user.getId() + ":" + roleOf(user);
        CacheEntry hit = cache.get(cacheKey);
        if (hit != null && System.currentTimeMillis() - hit.ts() < CACHE_TTL_MS) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("recommendations", new ArrayList<>(hit.items()));
            return out;
        }

        List<String> signalQuestions = collectSignalQuestions(user);
        List<String> defaults = "admin".equals(roleOf(user)) ? ADMIN_DEFAULTS : STUDENT_DEFAULTS;
        List<String> merged = mergeRecommendations(signalQuestions, defaults);
        if (!merged.isEmpty()) {
            cache.put(cacheKey, new CacheEntry(System.currentTimeMillis(), new ArrayList<>(merged)));
            if (cache.size() > 2000) {
                int removed = 0;
                for (String key : new ArrayList<>(cache.keySet())) {
                    if (removed++ >= 500) {
                        break;
                    }
                    cache.remove(key);
                }
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("recommendations", merged);
        return out;
    }

    private List<String> collectSignalQuestions(User user) {
        List<String> questions = new ArrayList<>();
        LocalDate today = LocalDate.now(AgentTextUtil.SHANGHAI);

        if ("student".equals(roleOf(user))) {
            try {
                List<StudyPlan> plans = studyPlanMapper.selectList(new LambdaQueryWrapper<StudyPlan>()
                        .eq(StudyPlan::getStudentId, user.getId()));
                if (!plans.isEmpty()) {
                    List<Integer> planIds = plans.stream().map(StudyPlan::getId).toList();
                    List<PlanTask> rows = planTaskMapper.selectList(new LambdaQueryWrapper<PlanTask>()
                            .in(PlanTask::getPlanId, planIds)
                            .ne(PlanTask::getStatus, "DONE")
                            .isNotNull(PlanTask::getDueDate)
                            .le(PlanTask::getDueDate, today.plusDays(7))
                            .orderByAsc(PlanTask::getDueDate)
                            .last("LIMIT 3"));
                    if (!rows.isEmpty()) {
                        boolean anyDue = false;
                        for (PlanTask r : rows) {
                            if (r.getDueDate() != null && !r.getDueDate().isAfter(today)) {
                                anyDue = true;
                                break;
                            }
                        }
                        if (anyDue) {
                            questions.add("我今天有哪些任务要完成");
                        } else {
                            questions.add("帮我看看快到期的任务怎么安排");
                        }
                    }
                }
            } catch (Exception e) {
                log.warn("推荐信号-计划任务 取数失败: {}", e.getMessage());
            }

            try {
                Long total = announcementMapper.selectCount(new LambdaQueryWrapper<TeacherAnnouncement>());
                Long read = announcementReadMapper.selectCount(new LambdaQueryWrapper<AnnouncementRead>()
                        .eq(AnnouncementRead::getStudentId, user.getId()));
                long unread = Math.max(0, (total == null ? 0 : total) - (read == null ? 0 : read));
                if (unread > 0) {
                    questions.add("最近有什么校园公告");
                }
            } catch (Exception e) {
                log.warn("推荐信号-公告 取数失败: {}", e.getMessage());
            }

            try {
                Long pending = leaveRequestMapper.selectCount(new LambdaQueryWrapper<LeaveRequest>()
                        .eq(LeaveRequest::getStudentId, user.getId())
                        .eq(LeaveRequest::getStatus, "PENDING"));
                if (pending != null && pending > 0) {
                    questions.add("我的请假申请批到哪一步了");
                }
            } catch (Exception e) {
                log.warn("推荐信号-请假 取数失败: {}", e.getMessage());
            }

            try {
                if (user.getClassGroupId() != null) {
                    List<Course> courses = courseMapper.selectList(new LambdaQueryWrapper<Course>()
                            .eq(Course::getClassGroupId, user.getClassGroupId())
                            .eq(Course::getDayOfWeek, today.getDayOfWeek().getValue())
                            .orderByAsc(Course::getStartPeriod)
                            .last("LIMIT 4"));
                    if (!courses.isEmpty()) {
                        questions.add("我今天有哪些课");
                    }
                }
            } catch (Exception e) {
                log.warn("推荐信号-课表 取数失败: {}", e.getMessage());
            }

            try {
                List<Exam> exams = examMapper.selectList(new LambdaQueryWrapper<Exam>()
                        .eq(Exam::getStudentId, user.getId())
                        .ge(Exam::getExamDate, today)
                        .le(Exam::getExamDate, today.plusDays(14))
                        .orderByAsc(Exam::getExamDate)
                        .last("LIMIT 3"));
                if (!exams.isEmpty()) {
                    questions.add("我最近有什么考试要准备");
                }
            } catch (Exception e) {
                log.warn("推荐信号-考试 取数失败: {}", e.getMessage());
            }
        } else {
            try {
                List<TeacherSchedule> schedules = teacherScheduleMapper.selectList(
                        new LambdaQueryWrapper<TeacherSchedule>()
                                .eq(TeacherSchedule::getTeacherId, user.getId())
                                .eq(TeacherSchedule::getDate, today)
                                .eq(TeacherSchedule::getCompleted, false)
                                .last("LIMIT 3"));
                if (!schedules.isEmpty()) {
                    questions.add("帮我查看今天的待办任务");
                }
            } catch (Exception e) {
                log.warn("推荐信号-教师日程 取数失败: {}", e.getMessage());
            }

            try {
                Long pending = leaveRequestMapper.selectCount(new LambdaQueryWrapper<LeaveRequest>()
                        .eq(LeaveRequest::getTutorId, user.getId())
                        .eq(LeaveRequest::getStatus, "PENDING"));
                if (pending != null && pending > 0) {
                    questions.add("有哪些学生请假待我审批");
                }
            } catch (Exception e) {
                log.warn("推荐信号-教师请假 取数失败: {}", e.getMessage());
            }

            try {
                Long mine = announcementMapper.selectCount(new LambdaQueryWrapper<TeacherAnnouncement>()
                        .eq(TeacherAnnouncement::getTeacherId, user.getId()));
                if (mine == null) {
                    mine = 0L;
                }
                // 仅上下文，不生成推荐问题
            } catch (Exception e) {
                log.warn("推荐信号-教师公告 取数失败: {}", e.getMessage());
            }
        }
        return questions;
    }

    private static List<String> mergeRecommendations(List<String> signals, List<String> defaults) {
        List<String> merged = new ArrayList<>();
        for (List<String> group : List.of(signals, defaults)) {
            for (String raw : group) {
                String q = raw == null ? "" : raw.strip();
                if (!q.isEmpty() && !merged.contains(q)) {
                    merged.add(q);
                }
                if (merged.size() >= RECOMMEND_COUNT) {
                    return merged;
                }
            }
        }
        return merged;
    }
}
