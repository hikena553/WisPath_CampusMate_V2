package com.mian02.campus.module.system.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mian02.campus.module.academic.service.AcademicWarningService;
import com.mian02.campus.module.academic.service.LearningAlertService;
import com.mian02.campus.module.plan.service.PlanReminderService;
import com.mian02.campus.module.system.entity.SystemSetting;
import com.mian02.campus.module.system.mapper.SystemSettingMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;

/**
 * 后台周期任务（复刻 Python app/tasks/periodic.py 中归属 P4 的三项）：
 * 学习计划提醒、学情预警 pipeline、学业预警兜底。
 * 频率与去重口径与 Python 保持一致：每小时醒一次，是否真正执行由各自的「每日一次」标记/按天去重决定。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BackgroundJobs {

    private static final String ACADEMIC_LAST_RUN_KEY = "academic_warning_last_run";

    private final PlanReminderService planReminderService;
    private final LearningAlertService learningAlertService;
    private final AcademicWarningService academicWarningService;
    private final SystemSettingMapper settingMapper;

    @Value("${app.jobs.enabled:true}")
    private boolean jobsEnabled;

    private boolean runnable() {
        if (!jobsEnabled) {
            return false;
        }
        return !"1".equals(System.getenv("TESTING"));
    }

    /** 学习计划到期/任务逾期提醒：启动后先跑一遍，之后每小时一轮。 */
    @Scheduled(initialDelay = 20_000, fixedDelay = 3_600_000)
    public void planReminders() {
        if (!runnable()) {
            return;
        }
        try {
            planReminderService.runAll();
        } catch (Exception ex) {
            log.error("[计划提醒] 后台检查异常", ex);
        }
    }

    /** 学情预警：每小时检查一次，内部按 learning_alert_last_run 保证每日只真正执行一次。 */
    @Scheduled(initialDelay = 45_000, fixedDelay = 3_600_000)
    public void learningAlert() {
        if (!runnable()) {
            return;
        }
        try {
            learningAlertService.scan(false);
        } catch (Exception ex) {
            log.error("[ALERT-PIPELINE] 扫描执行失败", ex);
        }
    }

    /** 学业预警兜底：每小时检查一次，按 academic_warning_last_run 保证每天扫描一次。 */
    @Scheduled(initialDelay = 70_000, fixedDelay = 3_600_000)
    public void academicWarning() {
        if (!runnable()) {
            return;
        }
        try {
            String today = LocalDate.now().toString();
            SystemSetting row = settingMapper.selectOne(new LambdaQueryWrapper<SystemSetting>()
                    .eq(SystemSetting::getKey, ACADEMIC_LAST_RUN_KEY).last("LIMIT 1"));
            if (row != null && today.equals(row.getValue())) {
                log.info("[ACADEMIC-WARNING] date={} 今日已执行，跳过", today);
                return;
            }
            academicWarningService.scan(null, null, null);
            if (row != null) {
                row.setValue(today);
                settingMapper.updateById(row);
            } else {
                SystemSetting fresh = new SystemSetting();
                fresh.setKey(ACADEMIC_LAST_RUN_KEY);
                fresh.setValue(today);
                settingMapper.insert(fresh);
            }
        } catch (Exception ex) {
            log.error("[ACADEMIC-WARNING] 扫描执行失败", ex);
        }
    }
}
