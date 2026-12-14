package com.mian02.campus.module.academic.service;

import java.time.LocalDate;

/**
 * 学年/学期/教学周单一口径（复刻 Python app/services/academic_calendar.py）：
 * - 第一学期：9/1 开学，次年 1/31 结束；第二学期：2/20 开学，7/31 结束
 * - 学期值统一为 `2025-2026-2` 三段式
 */
public final class AcademicCalendar {

    public static final int MAX_WEEKS = 19;

    private AcademicCalendar() {
    }

    public static String currentSemesterValue() {
        return currentSemesterValue(LocalDate.now());
    }

    public static String currentSemesterValue(LocalDate d) {
        int startYear;
        int term;
        int md = d.getMonthValue() * 100 + d.getDayOfMonth();
        if (md >= 901) {
            startYear = d.getYear();
            term = 1;
        } else if (md >= 220) {
            startYear = d.getYear() - 1;
            term = 2;
        } else {
            startYear = d.getYear() - 1;
            term = 1;
        }
        return startYear + "-" + (startYear + 1) + "-" + term;
    }

    /** 解析 `2025-2026-2` → [2025, 2]；格式不对返回 null */
    public static int[] parseSemester(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String[] parts = value.split("-");
        if (parts.length != 3) {
            return null;
        }
        try {
            int startYear = Integer.parseInt(parts[0]);
            int term = Integer.parseInt(parts[2]);
            if (term != 1 && term != 2) {
                return null;
            }
            return new int[]{startYear, term};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public static LocalDate semesterStart(String value) {
        int[] parsed = parseSemester(value);
        if (parsed == null) {
            return null;
        }
        return parsed[1] == 1 ? LocalDate.of(parsed[0], 9, 1) : LocalDate.of(parsed[0] + 1, 2, 20);
    }

    public static LocalDate semesterEnd(String value) {
        int[] parsed = parseSemester(value);
        if (parsed == null) {
            return null;
        }
        return parsed[1] == 1 ? LocalDate.of(parsed[0] + 1, 1, 31) : LocalDate.of(parsed[0] + 1, 7, 31);
    }

    public static String semesterLabel(String value) {
        int[] parsed = parseSemester(value);
        if (parsed == null) {
            return value == null ? "" : value;
        }
        int startYear = parsed[0];
        String termLabel = parsed[1] == 1 ? "一" : "二";
        return startYear + "-" + (startYear + 1) + " 第" + termLabel + "学期";
    }
}
