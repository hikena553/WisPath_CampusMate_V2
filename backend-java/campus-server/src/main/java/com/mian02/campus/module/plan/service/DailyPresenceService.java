package com.mian02.campus.module.plan.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mian02.campus.module.plan.entity.DailyPresence;
import com.mian02.campus.module.plan.mapper.DailyPresenceMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;

/**
 * 「每天第一次上线即打卡」——复刻 Python plan_streak.ensure_daily_presence：
 * 仅学生角色写入 daily_presences（0 分钟、不关联计划），依赖 (student_id, check_date) 唯一约束幂等。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DailyPresenceService {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    private final DailyPresenceMapper dailyPresenceMapper;

    public boolean ensureDailyPresence(long studentId, String role) {
        if (role == null || !"student".equalsIgnoreCase(role)) {
            return false;
        }
        LocalDate day = LocalDate.now(SHANGHAI);
        Long exists = dailyPresenceMapper.selectCount(new LambdaQueryWrapper<DailyPresence>()
                .eq(DailyPresence::getStudentId, studentId)
                .eq(DailyPresence::getCheckDate, day));
        if (exists != null && exists > 0) {
            return false;
        }
        DailyPresence record = new DailyPresence();
        record.setStudentId(Math.toIntExact(studentId));
        record.setCheckDate(day);
        record.setSource("login");
        record.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC));
        try {
            dailyPresenceMapper.insert(record);
            return true;
        } catch (DuplicateKeyException e) {
            // 并发请求同时插入：唯一约束兜底，视为已打卡
            return false;
        }
    }
}
