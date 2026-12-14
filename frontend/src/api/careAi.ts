import request from '@/utils/request'

export interface CareAiContext {
  student_id: number
  student_name: string
  class_name: string
  risk_level: string
  risk_label: string
  risk_score: number
  psychological_risk: number
  snapshot_date: string | null
  alert_id: number | null
  alert_summary: string | null
  alert_resolved: boolean | null
  alert_level: string | null
  checkin_7d: number
  checkin_30d: number
  last_emotion: string | null
  last_emotion_label: string | null
  care_count: number
  visit_count: number
  praise_count: number
}

export interface PraiseSuggestion extends CareAiContext {
  basis: string[]
  reason: string
  badge_name: string
  praise_type: string
  message: string
}

export interface VisitSuggestion extends CareAiContext {
  basis: string[]
  method: string
  content: string
  follow_up: string
}

export interface HelpAiResult {
  ai_level: 'mild' | 'moderate' | 'severe'
  ai_reason: string
  required_human: boolean
  reply: string
  request: Record<string, any>
}

export function getPraiseSuggestion(studentId: number) {
  return request.get<PraiseSuggestion>(`/care-center/ai/praise-suggestion/${studentId}`)
}

export function getVisitSuggestion(studentId: number) {
  return request.get<VisitSuggestion>(`/care-center/ai/visit-suggestion/${studentId}`)
}

export function aiHandleHelpRequest(requestId: number) {
  return request.post<HelpAiResult>(`/help-requests/${requestId}/ai-handle`)
}

export function suggestCareEvents(limit = 5) {
  return request.post<{ created: number; items: Record<string, any>[] }>(
    '/care-center/ai/care-events',
    null,
    { params: { limit } },
  )
}

/** CSV 导出地址（带管理员登录 Cookie 直接下载） */
export function careExportUrl(kind: 'events' | 'visits' | 'praises' | 'help' | 'psychology') {
  return `/api/care-center/export/${kind}.csv`
}