import request from '@/utils/request'

export type ProactiveActionStatus = 'pending' | 'read' | 'acted' | 'dismissed'

export interface ProactiveAction {
  id: number
  rule_code: string
  title: string
  content: string
  status: ProactiveActionStatus
  notification_id: number | null
  created_at: string
  acted_at: string | null
}

export function getProactiveActions(params?: { status?: string; limit?: number }) {
  return request.get<ProactiveAction[]>('/proactive/actions', { params })
}

export function getProactiveActionCount() {
  return request.get<{ pending: number }>('/proactive/actions/count')
}

export function markProactiveRead(id: number) {
  return request.post(`/proactive/actions/${id}/read`)
}

export function dismissProactiveAction(id: number) {
  return request.post(`/proactive/actions/${id}/dismiss`)
}

export function markProactiveActed(id: number) {
  return request.post(`/proactive/actions/${id}/acted`)
}