import request from '@/utils/request'

export interface TeacherTask {
  id: number
  teacher_id: number
  source_type: string
  source_id: number | null
  student_id: number | null
  student_name: string
  title: string
  detail: string | null
  rule_code: string | null
  status: string
  priority: string
  remind_at: string | null
  remind_due: boolean
  due_at: string | null
  overdue: boolean
  done_at: string | null
  created_at: string
}

export interface TeacherTaskSummary {
  pending: number
  overdue: number
  today: number
  done_this_week: number
  total: number
  high: number
  remind_today: number
}

export function getTaskSummary() {
  return request.get<TeacherTaskSummary>('/teacher-tasks/summary')
}

export function getTasks(params: { status?: string; priority?: string; due?: string; limit?: number; offset?: number } = {}) {
  return request.get<TeacherTask[]>('/teacher-tasks', { params })
}

export function createTask(data: {
  title: string
  detail?: string | null
  student_id?: number | null
  priority?: string
  remind_at?: string | null
  due_at?: string | null
  source_type?: string
}) {
  return request.post<TeacherTask>('/teacher-tasks', data)
}

export function updateTask(id: number, data: Record<string, unknown>) {
  return request.patch<TeacherTask>(`/teacher-tasks/${id}`, data)
}

export function deleteTask(id: number) {
  return request.delete(`/teacher-tasks/${id}`)
}

export function autoGenerateTasks() {
  return request.post<{ created: number; breakdown: Record<string, number> }>('/teacher-tasks/auto-generate')
}
