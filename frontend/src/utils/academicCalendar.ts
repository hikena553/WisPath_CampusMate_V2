/**
 * 学年 / 学期 / 教学周的单一口径。
 *
 * 与后端 `app/services/academic_calendar.py` 保持一致：
 * - 第一学期 9 月 1 日开学，次年 1 月 31 日结束；
 * - 第二学期 2 月 20 日开学，7 月 31 日结束；
 * - 1 月 1 日 - 2 月 19 日仍属上一学年第一学期（寒假）；
 * - 教学周最多 19 周。
 */
import type { Course } from '@/types'

export const SEMESTER_MAX_WEEKS = 19

const TERM1_START = { month: 9, day: 1 }
const TERM2_START = { month: 2, day: 20 }

function atLeast(d: Date, month: number, day: number) {
  const m = d.getMonth() + 1
  return m > month || (m === month && d.getDate() >= day)
}

/** 当前学期值，如 2025-2026-2 */
export function currentSemesterValue(now: Date = new Date()): string {
  let year: number
  let term: number
  if (atLeast(now, TERM1_START.month, TERM1_START.day)) {
    year = now.getFullYear()
    term = 1
  } else if (atLeast(now, TERM2_START.month, TERM2_START.day)) {
    year = now.getFullYear() - 1
    term = 2
  } else {
    year = now.getFullYear() - 1
    term = 1
  }
  return `${year}-${year + 1}-${term}`
}

export function semesterStart(value: string): Date | null {
  const parts = String(value || '').split('-')
  if (parts.length !== 3) return null
  const year = Number(parts[0])
  const term = Number(parts[2])
  if (!Number.isFinite(year) || (term !== 1 && term !== 2)) return null
  return term === 1 ? new Date(year, 8, 1) : new Date(year + 1, 1, 20)
}

/** 指定学期的教学周（从 1 起）；学期值不合法返回 1 */
export function teachingWeek(value: string = currentSemesterValue(), now: Date = new Date()): number {
  const start = semesterStart(value)
  if (!start) return 1
  const diff = Math.floor((now.getTime() - start.getTime()) / (7 * 24 * 60 * 60 * 1000))
  return Math.max(1, diff + 1)
}

/** 课程是否落在指定教学周（含周次区间与调课跳过周） */
export function courseOccursInWeek(course: Course, week: number): boolean {
  if (week < course.week_start || week > course.week_end) return false
  return !(course.skip_weeks ?? []).includes(week)
}

/** 课程是否属于当前学期且当前周有课 */
export function courseInCurrentWeek(
  course: Course,
  now: Date = new Date(),
  semester: string = currentSemesterValue(now),
): boolean {
  if ((course.semester || '') !== semester) return false
  return courseOccursInWeek(course, teachingWeek(semester, now))
}

export function semesterLabel(value?: string | null): string {
  if (!value) return ''
  const parts = String(value).split('-')
  if (parts.length < 3) return value
  return `${parts[0]}-${parts[1]} 第${parts[2] === '1' ? '一' : '二'}学期`
}
