import request from '@/utils/request'
import type { Course, Grade, Exam } from '@/types'

export function getCourses(params?: { semester?: string }) {
  return request.get<Course[]>('/academic/courses', { params })
}
export function getGrades() { return request.get<Grade[]>('/academic/grades') }
export function getExams() { return request.get<Exam[]>('/academic/exams') }

export interface AcademicSemester {
  value: string
  label: string
  current: boolean
}
export function getAcademicSemesters() {
  return request.get<AcademicSemester[]>('/academic/semesters')
}

export interface CourseProgressRow {
  course_name: string
  credit: number | null
  score: number | null
  gpa: number | null
  status: 'graded' | 'ongoing' | 'missing'
  status_label: string
  grade_id: number | null
}
export interface CourseProgress {
  semester: string
  semester_label: string
  semester_ended: boolean
  semester_end_date: string | null
  rows: CourseProgressRow[]
  summary: {
    graded_count: number
    ongoing_count: number
    missing_count: number
    average_score: number | null
  }
}
export function getCourseProgress(params?: { semester?: string; student_id?: number }) {
  return request.get<CourseProgress>('/academic/course-progress', { params })
}

export interface SemesterGoal {
  semester: string
  target_gpa: number
}
export function getSemesterGoals() {
  return request.get<SemesterGoal[]>('/academic/semester-goals')
}
export function saveSemesterGoal(semester: string, targetGpa: number) {
  return request.put<SemesterGoal>(`/academic/semester-goals/${encodeURIComponent(semester)}`, {
    target_gpa: targetGpa,
  })
}

// ─── 管理员课程管理 ─────────────────────────────────────
export function adminGetCourses(params?: { class_group_id?: number; semester?: string; college_id?: number; major_id?: number }) {
  return request.get<Course[]>('/admin/courses', { params })
}
export function adminCreateCourse(data: any) {
  return request.post<Course>('/admin/courses', data)
}
export function adminUpdateCourse(id: number, data: any) {
  return request.put<Course>(`/admin/courses/${id}`, data)
}
export function adminDeleteCourse(id: number) {
  return request.delete(`/admin/courses/${id}`)
}
export function adminBatchDeleteCourses(ids: number[]) {
  return request.delete('/admin/courses/batch', { data: { ids } })
}

export function adminGetSemesters() {
  return request.get<{ value: string; label: string }[]>('/admin/semesters')
}

// ─── 学期管理 ───────────────────────────────────────────
export interface ManagedSemester {
  id: number | null
  value: string
  label: string
  managed: boolean
  course_count: number
}
export function adminGetManagedSemesters() {
  return request.get<ManagedSemester[]>('/admin/semesters/managed')
}
export function adminCreateSemester(data: { year: string; term: number; label?: string }) {
  return request.post<ManagedSemester>('/admin/semesters', data)
}
export function adminUpdateSemester(id: number, data: { label: string }) {
  return request.put<ManagedSemester>(`/admin/semesters/${id}`, data)
}
export function adminDeleteSemester(id: number) {
  return request.delete<{ ok: boolean }>(`/admin/semesters/${id}`)
}

// ─── 课程表总览统计 ─────────────────────────────────────
export interface ScheduleSummaryItem {
  class_group_id: number
  class_name: string
  grade: number
  student_count: number | null
  major_name: string | null
  college_name: string | null
  course_count: number
  filled_slots: number
  total_slots: number
}
export interface ScheduleSummary {
  semesters: { value: string; label: string; schedule_count: number; course_count: number }[]
  schedules: ScheduleSummaryItem[]
  total_courses: number
}
export function adminGetCoursesSummary(params?: { semester?: string; college_id?: number; major_id?: number }) {
  return request.get<ScheduleSummary>('/admin/courses/summary', { params })
}

export function adminImportCourses(formData: FormData, params: { college_id: number; semester: string }) {
  return request.post('/admin/courses/import', formData, { params })
}

// ─── 喜鹊儿（青果教务）课表同步 ─────────────────────────
export interface XiqueConfig {
  configured: boolean
  root_url: string
  username: string
  password_set: boolean
  school_year: number
  term: number
  semester: string
  hint: string
}
export function adminGetXiqueConfig() {
  return request.get<XiqueConfig>('/admin/courses/xique/config')
}
export function adminSaveXiqueConfig(data: { root_url: string; username: string; password?: string; school_year: number; term: number }) {
  return request.post<XiqueConfig>('/admin/courses/xique/config', data)
}
export function adminSyncXique(data?: { root_url?: string; username?: string; password?: string; school_year?: number; term?: number }) {
  return request.post<{
    success: boolean; message: string; semester: string; class_name: string
    total: number; created: number; updated: number; skipped: number
  }>('/admin/courses/sync/xique', data || {})
}

// ─── 管理员成绩 / 考试 ─────────────────────────────────
export interface StudentCourseRow {
  course_name: string
  score: number | null
  credit: number | null
  gpa: number | null
  status: 'graded' | 'ongoing' | 'missing'
  status_label: string
  grade_id: number | null
}

export interface ClassStudentTeaching {
  student_id: number
  name: string
  username: string
  class_name: string
  graded_count: number
  ongoing_count: number
  missing_count: number
  average_score: number | null
  courses: StudentCourseRow[]
}

export interface ClassTeaching {
  class: {
    id: number
    name: string
    grade: number
    college_name: string
    major_name: string
    student_count: number
  }
  semester: string
  semester_label: string
  semester_ended: boolean
  semester_end_date: string | null
  course_count: number
  students: ClassStudentTeaching[]
}

export function adminGetClassTeaching(classGroupId: number, semester: string) {
  return request.get<ClassTeaching>(`/admin/class-groups/${classGroupId}/teaching`, {
    params: { semester },
  })
}

export function adminNotifyGrades(data: { student_ids: number[]; semester: string }) {
  return request.post<{ sent: number; skipped: number }>('/admin/grades/notify', data)
}

export interface AdminGrade {
  id: number
  student_id: number
  student_name: string
  student_no: string
  course_name: string
  score: number
  credit: number
  gpa: number
  semester: string
}
export interface AdminExam {
  id: number
  student_id: number
  student_name: string
  student_no: string
  course_name: string
  exam_date: string
  start_time: string
  end_time: string
  location: string
}
export interface ImportResult {
  total: number
  created: number
  updated: number
  skipped: number
  errors: { row: number; msg: string }[]
  unmatched_students: string[]
  warnings_created?: number
  warnings_updated?: number
  warnings_dismissed?: number
}

export function adminGetGrades(params?: { student_id?: number; semester?: string; keyword?: string; limit?: number }) {
  return request.get<AdminGrade[]>('/admin/grades', { params })
}
export function adminImportGrades(formData: FormData, semester?: string) {
  return request.post<ImportResult>('/admin/grades/import', formData, {
    params: semester ? { semester } : undefined,
  })
}
export function adminDeleteGrade(id: number) {
  return request.delete(`/admin/grades/${id}`)
}
export function adminUpdateGrade(id: number, data: { score: number; credit?: number; gpa?: number }) {
  return request.put<AdminGrade>(`/admin/grades/${id}`, data)
}
export function adminGetExams(params?: { student_id?: number; class_group_id?: number; limit?: number }) {
  return request.get<AdminExam[]>('/admin/exams', { params })
}
export function adminCreateExam(data: {
  student_id: number
  course_name: string
  exam_date: string
  start_time: string
  end_time: string
  location: string
}) {
  return request.post('/admin/exams', data)
}
export function adminUpdateExam(id: number, data: Parameters<typeof adminCreateExam>[0]) {
  return request.put(`/admin/exams/${id}`, data)
}
export function adminDeleteExam(id: number) {
  return request.delete(`/admin/exams/${id}`)
}
export function adminImportExams(formData: FormData) {
  return request.post<ImportResult>('/admin/exams/import', formData)
}
