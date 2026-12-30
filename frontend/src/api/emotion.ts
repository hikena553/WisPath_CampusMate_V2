import request from '@/utils/request'

export interface EmotionRecordItem {
  id: number
  emotion: string
  label: string
  confidence: number
  source: string | null
  conversation_id: number | null
  /** 情绪回收站里写的便签原文 */
  note: string | null
  /** 情绪触发事件标签（study/relation/sleep/family/other） */
  trigger_tag?: string | null
  trigger_label?: string | null
  /** 已消化时间；空表示待消化 */
  resolved_at: string | null
  created_at: string
}

export interface EmotionStat {
  emotion: string
  label: string
  count: number
  percent: number
}

export interface EmotionTrend {
  week: string
  emotion: string
  label: string
}

export interface EmotionTriggerStat {
  tag: string
  label: string
  count: number
}

export interface EmotionStats {
  total: number
  /** 待消化（还没标记已放下） */
  pending: number
  /** 已消化 */
  resolved: number
  breakdown: EmotionStat[]
  trending: EmotionTrend[]
  triggers?: EmotionTriggerStat[]
}

export interface EmotionCurvePoint {
  date: string
  iso_date: string
  weekday: string
  score: number | null
  count: number
  emotion: string | null
  emotion_label: string | null
  focus_minutes: number
  checkin: boolean
  messages: number
}

export interface EmotionHabits {
  chronotype: string
  chronotype_label: string
  night_events_7d: number
  early_events_7d: number
  focus_minutes_7d: number
  focus_minutes_prev7d: number
  checkin_days_7d: number
  checkin_minutes_7d: number
  checkin_streak: number
  task_total: number
  task_done: number
  task_completion_rate: number
  messages_7d: number
  mood_avg_7d: number | null
  mood_avg_prev7d: number | null
  mood_delta: number | null
  mood_records_7d: number
}

export interface EmotionRiskWindow {
  date: string
  type: string
  level: 'high' | 'medium'
  title: string
  detail: string
}

export interface EmotionSuggestion {
  icon: string
  title: string
  text: string
  action: 'chat' | 'plan' | 'study' | 'help'
}

export interface EmotionRhythm {
  days: number
  range: { start: string; end: string }
  curve: EmotionCurvePoint[]
  habits: EmotionHabits
  triggers: EmotionTriggerStat[]
  high_risk_windows: EmotionRiskWindow[]
  summary: string
  suggestions: EmotionSuggestion[]
}

/** 记录单条情绪 */
export function recordEmotion(
  emotion: string,
  confidence = 0,
  source = 'voice_call',
  conversationId?: number | null,
  note?: string | null,
  triggerTag?: string | null,
) {
  return request.post('/emotions/record', null, {
    params: {
      emotion, confidence, source,
      conversation_id: conversationId,
      note: note || undefined,
      trigger_tag: triggerTag || undefined,
    },
  })
}

/** 批量记录情绪 */
export function batchRecordEmotion(
  records: Array<{ emotion: string; confidence: number; source?: string; conversation_id?: number | null }>,
) {
  return request.post('/emotions/record/batch', { records })
}

/** 情绪历史记录（可按待消化/已消化筛选） */
export function fetchEmotionHistory(days = 30, limit = 200, status: 'all' | 'pending' | 'resolved' = 'all') {
  return request.get<EmotionRecordItem[]>('/emotions/history', { params: { days, limit, status } })
}

/** 标记/取消「已消化」 */
export function resolveEmotion(id: number, resolved = true) {
  return request.put(`/emotions/${id}/resolve`, { resolved })
}

/** 情绪统计（垃圾桶） */
export function fetchEmotionStats(days = 30) {
  return request.get<EmotionStats>('/emotions/stats', { params: { days } })
}

/** 情绪节律报告：近 N 天情绪曲线 × 生活习性画像 × 高危时段 × 周环比 */
export function fetchEmotionRhythm(days = 14) {
  return request.get<EmotionRhythm>('/emotions/rhythm', { params: { days } })
}

/** 清空情绪记录 */
export function clearEmotions(days = 3650) {
  return request.delete('/emotions/clear', { params: { days } })
}