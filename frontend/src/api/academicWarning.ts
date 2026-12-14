import request from '@/utils/request'

export interface AcademicWarning {
  id: number
  student_id: number
  student_name: string
  student_no: string
  class_name: string
  rule_code: string
  rule_label: string
  severity: 'mild' | 'moderate' | 'severe'
  severity_label: string
  status: 'pending' | 'following' | 'closed' | 'dismissed'
  status_label: string
  semester: string
  course_name: string
  title: string
  detail: string
  metric: Record<string, any>
  first_detected_at: string
  last_evaluated_at: string
  notified_at: string | null
  student_ack_at: string | null
  closed_at: string | null
  closed_by: number | null
  teacher_task_id: number | null
  care_event_id: number | null
  resolution_note: string | null
}

export interface AcademicWarningSummary {
  total: number
  pending: number
  following: number
  closed: number
  dismissed: number
  severe: number
  moderate: number
  mild: number
  by_status: Record<string, number>
  by_severity: Record<string, number>
}

export interface WarningRules {
  enabled?: boolean
  fail_score?: number
  fail_count?: number
  gpa_low?: number
  gpa_drop?: number
  severe_fail_score?: number
  severe_gpa_low?: number
  severe_gpa_drop?: number
}

export function getMyAcademicWarnings(status = 'active') {
  return request.get<AcademicWarning[]>('/student/academic-warnings', { params: { status } })
}
export function ackAcademicWarning(id: number) {
  return request.post<{ ok: boolean; student_ack_at: string }>(`/student/academic-warnings/${id}/ack`)
}

export function adminGetAcademicWarnings(params?: {
  student_id?: number
  status?: string
  severity?: string
  semester?: string
  class_id?: number
  keyword?: string
  page?: number
  page_size?: number
}) {
  return request.get<{ items: AcademicWarning[]; total: number; page: number; page_size: number }>(
    '/admin/academic-warnings',
    { params },
  )
}
export function adminGetWarningSummary() {
  return request.get<AcademicWarningSummary>('/admin/academic-warnings/summary')
}
export function adminScanWarnings(data: { student_ids?: number[]; class_id?: number; semester?: string }) {
  return request.post<{
    students: number
    created: number
    updated: number
    dismissed: number
    notified: number
  }>('/admin/academic-warnings/scan', data)
}
export function adminPatchWarning(id: number, data: { status?: string; severity?: string; resolution_note?: string }) {
  return request.patch<AcademicWarning>(`/admin/academic-warnings/${id}`, data)
}
export function adminNotifyWarning(id: number) {
  return request.post<{ ok: boolean }>(`/admin/academic-warnings/${id}/notify`)
}
export function adminCreateWarningTask(id: number) {
  return request.post<{ ok: boolean; task_id: number }>(`/admin/academic-warnings/${id}/task`)
}
export function adminGetWarningRules() {
  return request.get<WarningRules>('/admin/academic-warnings/rules')
}
export function adminSaveWarningRules(data: WarningRules) {
  return request.put<WarningRules>('/admin/academic-warnings/rules', data)
}
