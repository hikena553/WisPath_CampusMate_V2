package com.mian02.campus.module.plan.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.mian02.campus.module.plan.entity.DailyPresence;
import com.mian02.campus.module.plan.entity.PlanCheckin;
import com.mian02.campus.module.plan.entity.StudySession;
import com.mian02.campus.module.plan.mapper.DailyPresenceMapper;
import com.mian02.campus.module.plan.mapper.PlanCheckinMapper;
import com.mian02.campus.module.plan.mapper.StudySessionMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 学习计划打卡连击唯一口径（复刻 Python app/services/plan_streak.py）：
 * - 日期一律按 Asia/Shanghai 本地日；
 * - 今天未打卡时从昨天起算（1 天宽限）；
 * - 连续学习口径 = 任务打卡 ∪ 每日出勤 ∪ 有效专注（≥5 分钟）。
 */
@Service
@RequiredArgsConstructor
public class PlanStreakService {

    public static final ZoneId LOCAL_TZ = ZoneId.of("Asia/Shanghai");

    private final PlanCheckinMapper checkinMapper;
    private final DailyPresenceMapper presenceMapper;
    private final StudySessionMapper sessionMapper;

    public LocalDate localToday() {
        return LocalDate.now(LOCAL_TZ);
    }

    public Set<LocalDate> checkinDays(int studentId) {
        Set<LocalDate> out = new HashSet<>();
        for (PlanCheckin c : checkinMapper.selectList(new LambdaQueryWrapper<PlanCheckin>()
                .select(PlanCheckin::getCheckDate).eq(PlanCheckin::getStudentId, studentId))) {
            if (c.getCheckDate() != null) {
                out.add(c.getCheckDate());
            }
        }
        return out;
    }

    public Set<LocalDate> presenceDays(int studentId) {
        Set<LocalDate> out = new HashSet<>();
        for (DailyPresence p : presenceMapper.selectList(new LambdaQueryWrapper<DailyPresence>()
                .select(DailyPresence::getCheckDate).eq(DailyPresence::getStudentId, studentId))) {
            if (p.getCheckDate() != null) {
                out.add(p.getCheckDate());
            }
        }
        return out;
    }

    public Set<LocalDate> focusDays(int studentId) {
        Set<LocalDate> out = new HashSet<>();
        QueryWrapper<StudySession> qw = new QueryWrapper<>();
        qw.select("DISTINCT study_date").eq("student_id", studentId)
                .eq("mode", "focus").ge("actual_minutes", 5);
        for (Map<String, Object> row : sessionMapper.selectMaps(qw)) {
            Object d = row.get("study_date");
            if (d instanceof LocalDate ld) {
                out.add(ld);
            } else if (d instanceof java.sql.Date sd) {
                out.add(sd.toLocalDate());
            } else if (d != null) {
                try {
                    out.add(LocalDate.parse(String.valueOf(d)));
                } catch (Exception ignored) {
                }
            }
        }
        return out;
    }

    public Set<LocalDate> activityDays(int studentId) {
        Set<LocalDate> out = new HashSet<>(checkinDays(studentId));
        out.addAll(presenceDays(studentId));
        out.addAll(focusDays(studentId));
        return out;
    }

    public Map<String, Object> computeStreak(int studentId) {
        return computeStreak(studentId, null);
    }

    public Map<String, Object> computeStreak(int studentId, LocalDate todayOrNull) {
        LocalDate today = todayOrNull != null ? todayOrNull : localToday();
        Set<LocalDate> days = activityDays(studentId);
        int current = 0;
        LocalDate cursor = days.contains(today) ? today : today.minusDays(1);
        while (days.contains(cursor)) {
            current++;
            cursor = cursor.minusDays(1);
        }
        int longest = 0;
        int run = 0;
        LocalDate prev = null;
        TreeSet<LocalDate> sorted = new TreeSet<>(days);
        for (LocalDate d : sorted) {
            run = (prev != null && d.toEpochDay() - prev.toEpochDay() == 1) ? run + 1 : 1;
            longest = Math.max(longest, run);
            prev = d;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("current", current);
        out.put("longest", longest);
        out.put("today_checked", days.contains(today));
        out.put("days", new ArrayList<>(sorted));
        return out;
    }
}
