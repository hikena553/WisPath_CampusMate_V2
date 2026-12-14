import request from '@/utils/request'

export interface RetakeIntent {
  id: number
  student_id: number
  student_name: string
  student_no: string
  class_name: string
  course_name: string
  semester: string
  reason: string | null
  status: 'pending' | 'accepted' | 'rejected'
  status_label: string
  review_note: string | null
  created_at: string
  updated_at: string
}

export function getMyRetakeIntents() {
  return request.get<RetakeIntent[]>('/academic/retake-intents')
}
export function createRetakeIntent(data: { course_name: string; semester: string; reason?: string }) {
  return request.post<RetakeIntent>('/academic/retake-intents', data)
}
export function cancelRetakeIntent(id: number) {
  return request.delete(`/academic/retake-intents/${id}`)
}

export function adminGetRetakeIntents(params?: {
  status?: string
  semester?: string
  keyword?: string
  page?: number
  page_size?: number
}) {
  return request.get<{ items: RetakeIntent[]; total: number; page: number; page_size: number }>(
    '/admin/retake-intents',
    { params },
  )
}
export function adminReviewRetakeIntent(id: number, data: { action: 'accept' | 'reject'; review_note?: string }) {
  return request.put<RetakeIntent>(`/admin/retake-intents/${id}`, data)
}
