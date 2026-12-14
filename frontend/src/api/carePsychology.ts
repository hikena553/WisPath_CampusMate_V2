import request from '@/utils/request'

export interface PsychSummary {
  total: number
  severe: number
  moderate: number
  mild: number
  normal: number
  unassessed: number
  pending_intervention: number
  following: number
  follow_up_due: number
  closed: number
  watch: number
}

export interface PsychStudentRow {
  student_id: number
  name: string
  username: string
  class_name: string
  grade: string
  college: string
  risk_level: 'severe' | 'moderate' | 'mild' | 'normal' | 'unassessed'
  risk_label: string
  risk_score: number
  psychological_risk: number
  overall_risk: number
  snapshot_date: string | null
  alert_id: number | null
  alert_level: string | null
  alert_summary: string | null
  alert_created_at: string | null
  alert_resolved: boolean | null
  intervention_type: string | null
  intervention_note: string | null
  follow_up_date: string | null
  process_stage: string
  process_label: string
  checkin_7d: number
  checkin_30d: number
  last_checkin: string | null
  last_emotion: string | null
  last_emotion_label: string | null
  last_emotion_at: string | null
  care_open_count: number
}

export interface PsychOverview {
  summary: PsychSummary
  students: PsychStudentRow[]
  total: number
}

export interface PsychProcessStep {
  key: string
  label: string
  done: boolean
  at: string | null
  note: string
}

export interface PsychProcess {
  stage: string
  label: string
  current_key: string
  steps: PsychProcessStep[]
  alert_id: number | null
  alert_level: string | null
  alert_summary: string | null
}

export interface PsychSnapshotPoint {
  date: string
  overall_risk: number
  psychological_risk: number
  academic_score: number
  engagement_score: number
  growth_score: number
  insights: string[]
}

export interface PsychAlert {
  id: number
  level: string
  level_label: string
  summary: string
  keywords: string | null
  created_at: string | null
  resolved: boolean
  resolved_at: string | null
  intervention_type: string | null
  intervention_note: string | null
  follow_up_date: string | null
  interventions: {
    id: number
    intervention_type: string
    note: string
    follow_up_date: string | null
    created_at: string | null
  }[]
}

export interface PsychCheckin {
  date: string
  weekday: string
  minutes: number
  note: string
  plan_title: string
}

export interface PsychEmotion {
  created_at: string | null
  date: string | null
  emotion: string
  label: string
  source: string
  note: string
}

export interface PsychCareEvent {
  id: number
  event_date: string
  event_type: string
  title: string
  note: string
  status: string
  created_at: string | null
}

export interface PsychDetail {
  student: {
    id: number
    name: string
    username: string
    class_name: string
    grade: string
    college: string
  }
  month: string
  risk: {
    level: string
    label: string
    score: number
    profile_level: string
    overall_risk: number
    psychological_risk: number
    snapshot_date: string | null
  }
  process: PsychProcess
  snapshots: PsychSnapshotPoint[]
  alerts: PsychAlert[]
  checkins: PsychCheckin[]
  emotions: PsychEmotion[]
  care_events: PsychCareEvent[]
  ai_care_history: {
    id: number
    event_date: string
    title: string
    note: string
    created_at: string | null
  }[]
}

export function getPsychOverview(params?: { level?: string; keyword?: string }) {
  return request.get<PsychOverview>('/care-center/psychology/overview', { params })
}

export function getPsychStudentDetail(studentId: number, month?: string) {
  return request.get<PsychDetail>(`/care-center/psychology/students/${studentId}`, {
    params: month ? { month } : {},
  })
}

export function sendAiCare(studentId: number, data: { instruction: string; tone?: string }) {
  return request.post<{
    ok: boolean
    event_id: number
    notification_id: number
    proactive_id: number
    content: string
  }>(`/care-center/psychology/students/${studentId}/ai-care`, data)
}