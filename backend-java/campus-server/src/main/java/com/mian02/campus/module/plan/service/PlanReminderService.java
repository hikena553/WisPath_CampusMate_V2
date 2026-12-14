package com.mian02.campus.module.plan.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mian02.campus.module.message.entity.Notification;
import com.mian02.campus.module.message.mapper.NotificationMapper;
import com.mian02.campus.module.message.service.NotificationService;
import com.mian02.campus.module.plan.entity.PlanTask;
import com.mian02.campus.module.plan.entity.StudyPlan;
import com.mian02.campus.module.plan.mapper.PlanTaskMapper;
import com.mian02.campus.module.plan.mapper.StudyPlanMapper;
import com.mian02.campus.module.user.entity.User;
import com.mian02.campus.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 学习计划提醒（复刻 Python app/services/plan_reminder_service.py）：
 * 到期计划 / 逾期任务 → 站内通知，按「同一用户 + 同一对象 + 当天」去重。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PlanReminderService {

    private final StudyPlanMapper planMapper;
    private final PlanTaskMapper taskMapper;
    private final NotificationMapper notificationMapper;
    private final NotificationService notificationService;
    private final UserMapper userMapper;
    private final PlanStreakService streakService;

    private boolean notifiedToday(int userId, String title, Integer relatedId) {
        LocalDateTime since = streakService.localToday().atStartOfDay();
        LambdaQueryWrapper<Notification> qw = new LambdaQueryWrapper<Notification>()
                .eq(Notification::getUserId, userId)
                .eq(Notification::getTitle, title)
                .ge(Notification::getCreatedAt, since);
        if (relatedId != null) {
            qw.eq(Notification::getRelatedId, relatedId);
        }
        return notificationMapper.selectCount(qw) > 0;
    }

    private boolean notify(int userId, String title, String content, String link, int relatedId) {
        if (notifiedToday(userId, title, relatedId)) {
            return false;
        }
        notificationService.sendNotification(userId, title, content,
                NotificationService.TYPE_SYSTEM, link, relatedId, null, null);
        return true;
    }

    /** 检查一个学生的计划到期/任务逾期，返回本次新触发的文案。 */
    public List<String> runForStudent(int studentId) {
        LocalDate today = streakService.localToday();
        List<String> triggered = new ArrayList<>();
        List<StudyPlan> plans = planMapper.selectList(new LambdaQueryWrapper<StudyPlan>()
                .eq(StudyPlan::getStudentId, studentId)
                .ne(StudyPlan::getStatus, "COMPLETED"));
        for (StudyPlan plan : plans) {
            if (plan.getEndDate() != null && plan.getEndDate().equals(today.plusDays(1))) {
                if (notify(studentId, "计划即将到期",
                        "学习计划《" + plan.getTitle() + "》将于 " + plan.getEndDate()
                                + " 到期，记得提交阶段成果。",
                        "/student/plan", plan.getId())) {
                    triggered.add("计划《" + plan.getTitle() + "》将于明天到期，请检查任务完成情况");
                }
            }

            if (plan.getEndDate() != null && plan.getEndDate().isBefore(today)
                    && "ACTIVE".equalsIgnoreCase(plan.getStatus())) {
                List<PlanTask> tasks = taskMapper.selectList(new LambdaQueryWrapper<PlanTask>()
                        .eq(PlanTask::getPlanId, plan.getId()));
                boolean allDone = !tasks.isEmpty() && tasks.stream()
                        .allMatch(t -> "DONE".equalsIgnoreCase(t.getStatus()));
                if (allDone) {
                    plan.setStatus("COMPLETED");
                    planMapper.updateById(plan);
                } else if (notify(studentId, "计划已到期",
                        "学习计划《" + plan.getTitle() + "》已到期，还有任务未完成，点击查看或用 AI 顺延建议重新排期。",
                        "/student/plan", plan.getId())) {
                    triggered.add("计划《" + plan.getTitle() + "》已到期但仍有任务未完成");
                }
            }

            List<PlanTask> overdue = taskMapper.selectList(new LambdaQueryWrapper<PlanTask>()
                    .eq(PlanTask::getPlanId, plan.getId())
                    .ne(PlanTask::getStatus, "DONE")
                    .isNotNull(PlanTask::getDueDate)
                    .lt(PlanTask::getDueDate, today));
            for (PlanTask t : overdue) {
                if (notify(studentId, "任务逾期提醒",
                        "任务「" + t.getTitle() + "」（" + plan.getTitle() + "）已逾期，建议使用 AI 顺延重新排期。",
                        "/student/plan", t.getId())) {
                    long days = Math.abs(t.getDueDate().toEpochDay() - today.toEpochDay());
                    triggered.add("任务「" + t.getTitle() + "」已逾期 " + days + " 天");
                }
            }
        }
        return triggered;
    }

    /** 后台全量检查：返回本次新产生的提醒条数。 */
    public int runAll() {
        List<User> students = userMapper.selectList(new LambdaQueryWrapper<User>()
                .select(User::getId)
                .eq(User::getRole, "STUDENT"));
        int count = 0;
        for (User s : students) {
            try {
                count += runForStudent(s.getId()).size();
            } catch (Exception ex) {
                log.warn("[计划提醒] 学生 {} 检查失败", s.getId(), ex);
            }
        }
        log.info("[计划提醒] 本轮新增 {} 条", count);
        return count;
    }
}
