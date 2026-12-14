/**
 * 管理端「学生服务」聚合 API：审批、关怀、求助、问卷、公告、学生详情。
 *
 * 教师端下线后，这些原本由教师端承载的处理入口统一迁到管理端；
 * 后端接口沿用原业务路由，鉴权已改为管理员。
 */
import request from '@/utils/request'

// ===== 统一审批 =====
export interface ApprovalItem {
  kind: 'leave' | 'ticket' | 'material'
  id: number
  student_id: number
  student_name?: string
  title?: string
  summary?: string
  status: string
  created_at?: string
  [key: string]: unknown
}

export function getApprovalPending(params?: {
  kind?: string
  status?: string
  student_id?: number
}) {
  return request.get<ApprovalItem[]>('/approval/pending', { params })
}

export function reviewApproval(
  kind: string,
  itemId: number,
  data: { action: 'approve' | 'reject'; reject_reason?: string },
) {
  return request.post(`/approval/${kind}/${itemId}/review`, data)
}

// ===== 关怀中心 =====
export interface CareOverview {
  month: string
  event_count: number
  visit_count: number
  praise_count: number
  pending_visits: number
  closed_visits: number
  upcoming_events: number
}

export function getCareOverview(month?: string) {
  return request.get<CareOverview>('/care-center/overview', { params: { month } })
}

export function getCareEvents(params?: { month?: string; student_id?: number }) {
  return request.get<Record<string, unknown>[]>('/care-center/events', { params })
}

export function getCareVisits(params?: { student_id?: number }) {
  return request.get<Record<string, unknown>[]>('/care-center/visits', { params })
}

export function getCarePraises(params?: { student_id?: number }) {
  return request.get<Record<string, unknown>[]>('/care-center/praises', { params })
}

export function createCareEvent(data: {
  title: string
  event_date: string
  event_type?: string
  care_method?: string | null
  student_id?: number | null
  note?: string | null
}) {
  return request.post('/care-center/events', data)
}

export function completeCareEvent(eventId: number) {
  return request.patch(`/care-center/events/${eventId}`, { status: 'done' })
}

// ===== 学生求助 =====
export interface HelpRequestItem {
  id: number
  student_id: number
  student_name?: string
  category?: string
  content: string
  status: string
  reply?: string | null
  created_at?: string
  anonymous?: boolean
  /** AI 分诊：mild / moderate / severe */
  ai_level?: 'mild' | 'moderate' | 'severe' | null
  ai_reason?: string | null
  ai_handled?: boolean
  [key: string]: unknown
}

export function getHelpRequests(status?: string) {
  return request.get<HelpRequestItem[]>('/help-requests', { params: { status } })
}

export function replyHelpRequest(id: number, data: { reply: string; status?: string }) {
  return request.put(`/help-requests/${id}/reply`, data)
}

// ===== 匿名问卷 =====
export interface SurveyItem {
  id: number
  title: string
  target_type: string
  period?: string | null
  questions: { key: string; label: string; max: number }[]
  status: 'draft' | 'open' | 'closed'
  response_count: number
  created_at?: string
}

export function getSurveys() {
  return request.get<SurveyItem[]>('/peer-surveys')
}

export function createSurvey(data: {
  title: string
  target_type?: string
  period?: string | null
  questions: { key: string; label: string; max: number }[]
  status?: string
}) {
  return request.post<SurveyItem>('/peer-surveys', data)
}

export function updateSurveyStatus(id: number, status: 'draft' | 'open' | 'closed') {
  return request.patch<SurveyItem>(`/peer-surveys/${id}/status`, { status })
}

export function getSurveyResult(id: number) {
  return request.get<Record<string, any>>(`/peer-surveys/${id}/result`)
}

// ===== 公告 =====
export interface AnnouncementItem {
  id: number
  title: string
  content: string
  urgency: 'normal' | 'important' | 'urgent'
  class_group_id?: number | null
  class_name?: string
  attachment_url?: string | null
  status?: 'published' | 'withdrawn'
  read_count?: number
  target_count?: number
  read_rate?: number
  created_at: string
}

export interface AnnouncementPage {
  items: AnnouncementItem[]
  total: number
  page: number
  page_size: number
  counts: Record<string, number>
}

export function getAnnouncements() {
  return request.get<AnnouncementItem[]>('/teacher/announcements')
}

export function getAnnouncementPage(params?: {
  status?: string
  page?: number
  page_size?: number
}) {
  return request.get<AnnouncementPage>('/teacher/announcements/page', { params })
}

export function getAnnouncementClasses() {
  return request.get<{ id: number; name: string; student_count: number }[]>(
    '/teacher/announcement-classes',
  )
}

export function createAnnouncement(form: FormData) {
  return request.post<AnnouncementItem>('/teacher/announcements', form)
}

export function updateAnnouncement(id: number, form: FormData) {
  return request.put<AnnouncementItem>(`/teacher/announcements/${id}`, form)
}

export function withdrawAnnouncement(id: number) {
  return request.post<AnnouncementItem>(`/teacher/announcements/${id}/withdraw`)
}

export function republishAnnouncement(id: number) {
  return request.post<AnnouncementItem>(`/teacher/announcements/${id}/republish`)
}

export function deleteAnnouncement(id: number) {
  return request.delete(`/teacher/announcements/${id}`)
}

// ===== 学生详情 =====
export function getStudentDetail(id: number) {
  return request.get<Record<string, unknown>>(`/admin/students/${id}`)
}

export function getStudentProfile(id: number) {
  return request.get<Record<string, unknown> | null>(`/profile/student/${id}`)
}

export function getStudentTrends(id: number) {
  return request.get<Record<string, unknown>>(`/profile/student/${id}/trends`)
}

export function getStudentInsight(id: number, days = 30) {
  return request.get<Record<string, unknown>>(`/teacher/students/${id}/insight`, {
    params: { days },
  })
}

export function getStudentGrowth(id: number) {
  return request.get<Record<string, unknown>[]>('/growth/records', {
    params: { student_id: id },
  })
}
// ===== 多 Agent 配置 / 调用记录 =====
export interface AgentDefinitionItem {
  id: number
  code: string
  name: string
  description?: string | null
  system_prompt: string
  tools_json?: string | null
  knowledge_categories?: string | null
  trigger_keywords?: string | null
  model?: string | null
  temperature: number
  max_tokens: number
  is_router: boolean
  is_builtin?: boolean
  enabled: boolean
  sort_order: number
}

export function getAgentDefinitions() {
  return request.get<AgentDefinitionItem[]>('/admin/agents')
}

export function createAgentDefinition(data: {
  code: string
  name: string
  description?: string | null
  system_prompt: string
  tools_json?: string | null
  knowledge_categories?: string | null
  trigger_keywords?: string | null
  model?: string | null
  temperature?: number
  max_tokens?: number
  enabled?: boolean
  sort_order?: number
}) {
  return request.post<AgentDefinitionItem>('/admin/agents', data)
}

export function deleteAgentDefinition(code: string) {
  return request.delete<{ ok: boolean }>(`/admin/agents/${code}`)
}

export function updateAgentDefinition(code: string, data: Partial<AgentDefinitionItem>) {
  return request.put<AgentDefinitionItem>(`/admin/agents/${code}`, data)
}

export function getAgentVersions(code: string) {
  return request.get<{ id: number; version: number; system_prompt: string; created_at?: string }[]>(
    `/admin/agents/${code}/versions`,
  )
}

export function rollbackAgentPrompt(code: string, version: number) {
  return request.post<AgentDefinitionItem>(`/admin/agents/${code}/rollback/${version}`)
}

export interface AgentRunItem {
  id: number
  agent_code: string
  user_id: number
  user_name?: string
  conversation_id?: number | null
  input_text?: string | null
  output_text?: string | null
  success: boolean
  duration_ms: number
  created_at?: string
}

export function getAgentRuns(params?: { agent_code?: string; days?: number; limit?: number }) {
  return request.get<AgentRunItem[]>('/admin/agent-runs', { params })
}

export interface AgentRunPage {
  items: AgentRunItem[]
  total: number
  page: number
  page_size: number
}

export function getAgentRunPage(params?: {
  agent_code?: string
  days?: number
  page?: number
  page_size?: number
}) {
  return request.get<AgentRunPage>('/admin/agent-runs/page', { params })
}

// ===== 系统日志 / 备份 =====
export interface SystemLogResult {
  lines: string[]
  path: string
  exists: boolean
  total?: number
}

export function getSystemLogs(params?: { lines?: number; level?: string; q?: string }) {
  return request.get<SystemLogResult>('/admin/system/logs', { params })
}

export interface BackupItem {
  name: string
  size_mb: number
  created_at: string
}

export function getBackups() {
  return request.get<BackupItem[]>('/admin/system/backups')
}

export function createBackup() {
  return request.post<{ name: string; size_mb: number }>('/admin/system/backup')
}

export function deleteBackup(name: string) {
  return request.delete(`/admin/system/backups/${encodeURIComponent(name)}`)
}

export function backupDownloadUrl(name: string) {
  return `/api/admin/system/backups/${encodeURIComponent(name)}`
}

// ===== 账号启停 =====
export function setUserStatus(userId: number, is_active: boolean) {
  return request.put<{ id: number; is_active: boolean }>(`/admin/users/${userId}/status`, { is_active })
}
