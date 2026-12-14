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

export interface EmotionStats {
  total: number
  /** 待消化（还没标记已放下） */
  pending: number
  /** 已消化 */
  resolved: number
  breakdown: EmotionStat[]
  trending: EmotionTrend[]
}

/** 记录单条情绪 */
export function recordEmotion(
  emotion: string,
  confidence = 0,
  source = 'voice_call',
  conversationId?: number | null,
  note?: string | null,
) {
  return request.post('/emotions/record', null, {
    params: { emotion, confidence, source, conversation_id: conversationId, note: note || undefined },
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

/** 清空情绪记录 */
export function clearEmotions(days = 3650) {
  return request.delete('/emotions/clear', { params: { days } })
}