import request from '@/utils/request'
import { getToken } from '@/utils/token'

export type CareEventType = 'birthday' | 'difficulty' | 'academic' | 'other'
export type HomeVisitMethod = 'home' | 'phone' | 'video' | 'school' | 'other'
export type PraiseType = 'praise' | 'badge'
/** 家访回访状态：待回访 / 已回访 */
export type FollowUpStatus = 'pending' | 'done'

export interface CareEvent {
  id: number
  teacher_id: number
  student_id: number | null
  student_name: string
  event_type: CareEventType
  event_date: string
  title: string
  note: string | null
  auto_generated: boolean
  status?: FollowUpStatus
  done_at?: string | null
  created_at: string
}

export interface HomeVisit {
  id: number
  student_id: number
  student_name: string
  teacher_id: number
  visit_date: string
  method: HomeVisitMethod
  content: string
  follow_up: string | null
  follow_up_status: FollowUpStatus
  follow_up_done_at: string
  created_at: string
}

export interface Praise {
  id: number
  student_id: number
  student_name: string
  teacher_id: number
  praise_type: PraiseType
  badge_name: string | null
  reason: string
  occurred_on: string | null
  created_at: string
}

export interface CareCenterOverview {
  month: string
  event_count: number
  visit_count: number
  praise_count: number
  /** 待回访家访数（status=pending） */
  pending_events: number
  /** 未来（含今天）关怀事项数 */
  upcoming_events: number
  /** 已回访家访数（status=done） */
  closed_visit_count: number
}

export const CARE_EVENT_LABEL: Record<CareEventType, string> = {
  birthday: '生日关怀',
  difficulty: '困难学生',
  academic: '学业预警',
  other: '其他事项',
}

export const CARE_EVENT_COLOR: Record<CareEventType, string> = {
  birthday: '#ec4899',
  difficulty: '#f79009',
  academic: '#d92d20',
  other: '#667085',
}

export const VISIT_METHOD_LABEL: Record<HomeVisitMethod, string> = {
  home: '实地家访',
  phone: '电话沟通',
  video: '视频沟通',
  school: '校内约谈',
  other: '其他方式',
}

export const PRAISE_TYPE_LABEL: Record<PraiseType, string> = {
  praise: '表扬',
  badge: '徽章',
}

export const FOLLOW_UP_STATUS_LABEL: Record<FollowUpStatus, string> = {
  pending: '待回访',
  done: '已回访',
}

export function getCareOverview(month?: string) {
  return request.get<CareCenterOverview>('/care-center/overview', { params: { month } })
}

export function getCareEvents(month?: string, studentId?: number) {
  const params: Record<string, unknown> = { month }
  if (studentId != null) params.student_id = studentId
  return request.get<CareEvent[]>('/care-center/events', { params })
}

export function createCareEvent(data: {
  event_type?: CareEventType
  event_date: string
  title: string
  note?: string | null
  student_id?: number | null
}) {
  return request.post<CareEvent>('/care-center/events', data)
}

export function generateCareEvents(month?: string) {
  return request.post<{ created: number; message: string }>('/care-center/events/generate', null, {
    params: { month },
  })
}

export function deleteCareEvent(id: number) {
  return request.delete(`/care-center/events/${id}`)
}

export function updateCareEvent(id: number, status: FollowUpStatus) {
  return request.patch<CareEvent>(`/care-center/events/${id}`, { status })
}

export function getHomeVisits(studentId?: number) {
  return request.get<HomeVisit[]>('/care-center/visits', { params: { student_id: studentId } })
}

export function createHomeVisit(data: {
  student_id: number
  visit_date: string
  method?: HomeVisitMethod
  content: string
  follow_up?: string | null
  /** 是否同步到家校沟通台账（默认关） */
  sync_to_guardian?: boolean
}) {
  return request.post<HomeVisit>('/care-center/visits', data)
}

export function updateHomeVisit(
  id: number,
  data: { content?: string; follow_up?: string | null; follow_up_status?: FollowUpStatus }
) {
  return request.patch<HomeVisit>(`/care-center/visits/${id}`, data)
}

export function deleteHomeVisit(id: number) {
  return request.delete(`/care-center/visits/${id}`)
}

export function getPraises(studentId?: number) {
  return request.get<Praise[]>('/care-center/praises', { params: { student_id: studentId } })
}

export function createPraise(data: {
  student_id: number
  praise_type?: PraiseType
  badge_name?: string | null
  reason: string
  occurred_on?: string | null
}) {
  return request.post<Praise>('/care-center/praises', data)
}

export function deletePraise(id: number) {
  return request.delete(`/care-center/praises/${id}`)
}

// ===== 实时关怀雷达（阶段二：SSE 信号快照） =====
export interface CareRealtimeAlert {
  id: number
  student_id: number
  student_name: string
  level: 'severe' | 'moderate' | string
  level_label: string
  summary: string
  created_at: string | null
  waiting_minutes: number
  overdue: boolean
}

export interface CareRealtimeMoodWave {
  student_id: number
  student_name: string
  class_name: string | null
  consecutive_days: number
  negative_count_3d: number
  negative_count_7d: number
  last_emotion: string
  last_emotion_label: string
  last_at: string | null
  level: 'high' | 'medium' | string
  level_label: string
}

export interface CareRealtimeInactive {
  student_id: number
  student_name: string
  class_name: string | null
  last_active_at: string | null
  days_inactive: number
  level: 'high' | 'medium' | string
  reason: string
}

export interface CareRealtimeTimeliness {
  open_total: number
  overdue_24h: number
  overdue_48h: number
  resolved_7d: number
  avg_resolve_hours_7d: number | null
  avg_first_contact_hours_7d: number | null
  response_rate_7d: number | null
  created_7d: number
  responded_7d: number
}

export interface CareRealtimeSignals {
  generated_at: string
  alerts: CareRealtimeAlert[]
  mood_waves: CareRealtimeMoodWave[]
  inactive: CareRealtimeInactive[]
  timeliness: CareRealtimeTimeliness
  counts: {
    alerts: number
    mood_waves: number
    inactive: number
    inactive_total: number
    total_signals: number
  }
}

export interface CareRealtimeCareItem {
  student_id: number
  student_name: string
  source: 'alert' | 'mood' | 'inactive'
  reason: string
}

export function fetchCareRealtimeSignals() {
  return request.get<CareRealtimeSignals>('/care-center/realtime/signals')
}

/** SSE 流地址：EventSource 不能带自定义头，token 走查询参数（与 /api/realtime/stream 一致） */
export function careRealtimeStreamUrl(): string {
  const token = getToken()
  if (!token) return '/api/care-center/realtime/stream'
  return '/api/care-center/realtime/stream?token=' + encodeURIComponent(token)
}