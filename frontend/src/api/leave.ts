import request from '@/utils/request'
import type { LeaveRequestOut, LeaveRequestCreate } from '@/types'

export function getMyLeaves() {
  return request.get<LeaveRequestOut[]>('/leave/my')
}

export function createLeave(data: LeaveRequestCreate) {
  return request.post<LeaveRequestOut>('/leave/create', data)
}

export function deleteLeave(id: number) {
  return request.delete(`/leave/${id}`)
}

export function confirmLeaveReturn(id: number) {
  return request.post(`/leave/${id}/return`)
}

export function getPendingLeaves(studentId?: number) {
  return request.get<LeaveRequestOut[]>('/leave/pending', { params: { student_id: studentId } })
}

export function reviewLeave(id: number, action: 'approve' | 'reject', reject_reason?: string) {
  return request.post(`/leave/${id}/review`, { action, reject_reason })
}

export function getAllLeaves(status?: string, studentId?: number) {
  const params: Record<string, unknown> = {}
  if (status) params.status = status
  if (studentId != null) params.student_id = studentId
  return request.get<LeaveRequestOut[]>('/leave/all', { params })
}

export function analyzeLeave(id: number) {
  return request.get<{ suggestion: string; reason: string }>(`/leave/${id}/analyze`)
}

export interface LeaveSuggestion {
  suggestion: 'approve' | 'review' | 'reject'
  score: number
  confidence: number
  days: number
  leave_type: string
  leave_type_label: string
  reason_length: number
  recent_count: number
  prior_rejected: number
  overlap_count: number
  reasons: string[]
  risks: string[]
  summary: string
  suggested_reject_reason?: string | null
  student_name?: string
  student_class?: string | null
}

export function getLeaveSuggestion(id: number) {
  return request.get<LeaveSuggestion>(`/leave/${id}/suggest`)
}

export interface LeaveStatsItem {
  key: string
  label: string
  total: number
  approved: number
  rejected: number
  pending: number
}

export interface LeaveStats {
  total: number
  approved: number
  rejected: number
  pending: number
  by_type: LeaveStatsItem[]
  by_class: LeaveStatsItem[]
}

export function getLeaveStats() {
  return request.get<LeaveStats>('/leave/stats')
}
