import request from '@/utils/request'

// ---------- 就业平台 ----------
export interface JobPlatform {
  id: number
  code: string
  name: string
  category: 'comprehensive' | 'soe' | 'campus' | 'gig' | string
  entry_url: string
  search_url_template: string | null
  domains: string[] | null
  enabled: boolean
  sort_order: number
  adapter: string | null
  is_builtin: boolean
  remark: string | null
  created_at: string | null
  updated_at: string | null
}

export interface CareerNotice {
  id: number
  source_type: 'career' | 'gig' | string
  title: string
  summary: string | null
  link: string
  source_name: string | null
  is_highlight: boolean
  meta: Record<string, unknown> | null
  published_at: string | null
}

export type CareerTab = 'hunter' | 'applications' | 'gig'

export type HotRankType = 'career' | 'gig' | 'all'

export interface HotRankItem {
  id: number
  job_key: string
  notice_id: number | null
  source_type: 'career' | 'gig' | string
  title: string
  company: string
  city: string
  salary: string
  tags: string[]
  summary: string
  link: string
  source_name: string | null
  platform_id: number | null
  platform_name: string
  is_highlight: boolean
  is_curated: boolean
  published_at: string | null
  time_label: string
  hot_score: number
  rank: number
  hot_badge: string
}

export interface HotRankResponse {
  date: string
  type: string
  q: string
  total: number
  total_available: number
  type_counts: Record<string, number>
  platform_counts: Record<string, Record<string, number>>
  keywords: string[]
  items: HotRankItem[]
}

export type ApplicationStatus = 'todo' | 'applied' | 'viewed' | 'interview' | 'offer' | 'rejected' | 'archived'

export interface JobApplication {
  id: number
  platform_id: number | null
  platform_name: string
  job_key: string | null
  job_title: string
  company: string | null
  city: string | null
  status: ApplicationStatus
  source: string
  notice_id: number | null
  resume_filename: string | null
  note: string | null
  applied_at: string | null
  created_at: string | null
  updated_at: string | null
}

export interface ApplicationStats {
  total: number
  submitted: number
  by_status: Record<string, number>
  reply_rate: number
  interview_rate: number
  offer_rate: number
  by_platform: { platform_name: string; count: number }[]
}

export interface AdminCareerStats extends ApplicationStats {
  platform_total: number
  platform_enabled: number
  recent_24h: number
  notice_total: number
  notice_pending: number
}

export interface JobApplicationPayload {
  platform_id?: number | null
  platform_name?: string
  job_title: string
  company?: string
  city?: string
  job_key?: string
  status?: ApplicationStatus
  source?: string
  notice_id?: number | null
  resume_filename?: string
  note?: string
}

// ---------- 学生端 ----------
export function getCareerPlatforms(category?: string) {
  return request.get<JobPlatform[]>('/career/platforms', { params: category ? { category } : {} })
}

export function getCareerNotices(params: { notice_type?: string; q?: string; limit?: number } = {}) {
  return request.get<CareerNotice[]>('/career/notices', { params })
}

export function getCareerHotRank(params: { type?: HotRankType; q?: string; platform_id?: number; limit?: number } = {}) {
  return request.get<HotRankResponse>('/career/hot-rank', { params })
}

export function getMyApplications() {
  return request.get<JobApplication[]>('/career/applications')
}

export function createJobApplication(data: JobApplicationPayload) {
  return request.post<JobApplication>('/career/applications', data)
}

export function updateJobApplication(id: number, data: Partial<JobApplicationPayload>) {
  return request.patch<JobApplication>(`/career/applications/${id}`, data)
}

export function deleteJobApplication(id: number) {
  return request.delete<{ ok: boolean }>(`/career/applications/${id}`)
}

export function getMyApplicationStats() {
  return request.get<ApplicationStats>('/career/applications/stats')
}

// ---------- 管理端 ----------
export interface JobPlatformPayload {
  code?: string
  name?: string
  category?: string
  entry_url?: string
  search_url_template?: string | null
  domains?: string[] | string | null
  enabled?: boolean
  sort_order?: number
  adapter?: string | null
  remark?: string | null
}

export function getAdminCareerPlatforms(category?: string) {
  return request.get<JobPlatform[]>('/admin/career/platforms', { params: category ? { category } : {} })
}

export function createCareerPlatform(data: JobPlatformPayload) {
  return request.post<JobPlatform>('/admin/career/platforms', data)
}

export function updateCareerPlatform(id: number, data: JobPlatformPayload) {
  return request.patch<JobPlatform>(`/admin/career/platforms/${id}`, data)
}

export function deleteCareerPlatform(id: number) {
  return request.delete<{ ok: boolean }>(`/admin/career/platforms/${id}`)
}

export function getAdminCareerStats() {
  return request.get<AdminCareerStats>('/admin/career/stats')
}

// ---------- 智能投递（BossHunter 式安全投递工作台） ----------

export type HunterPoolStatus = 'pending' | 'queued' | 'delivered' | 'skipped'
export type HunterTaskStatus = 'running' | 'paused' | 'completed' | 'stopped'
export type HunterSpeedPreset = 'conservative' | 'balanced' | 'fast' | 'custom'

export interface HunterQuota {
  daily_cap: number
  delivered_today: number
  remaining: number
}

export interface HunterPace {
  preset: HunterSpeedPreset | string
  label?: string
  interval_min_sec: number
  interval_max_sec: number
  round_size: number
  round_gap_sec: number
  daily_limit: number
}

export interface HunterPreset extends HunterPace {
  desc: string
}

export interface HunterBounds {
  min_interval_sec: number
  max_interval_sec: number
  min_round_gap_sec: number
  min_round_size: number
  max_round_size: number
  max_daily_limit: number
  max_target_count: number
  max_random_rest_pct: number
  default_time_start: string
  default_time_end: string
}

export interface HunterConfig {
  presets: HunterPreset[]
  bounds: HunterBounds
  safety_rules: string[]
  quota: HunterQuota
}

export interface HunterPoolItem {
  id: number
  platform_id: number | null
  platform_name: string
  job_key: string
  job_title: string
  company: string | null
  city: string | null
  salary: string | null
  job_url: string | null
  jd_text?: string | null
  source: 'feed' | 'manual' | string
  source_name: string | null
  prefilter_score: number
  match_score: number
  score_reason: string | null
  greeting: string | null
  status: HunterPoolStatus
  task_id: number | null
  delivered_at: string | null
  created_at: string | null
}

export interface HunterPoolResponse {
  items: HunterPoolItem[]
  summary: Record<string, number>
  total: number
}

export interface HunterCollectPayload {
  keyword?: string
  city?: string
  platform_id?: number | null
  resume_filename?: string
  limit?: number
}

export interface HunterCollectResult {
  added: number
  updated: number
  items: HunterPoolItem[]
  total: number
  keyword: string | null
  city: string | null
  skills: string[]
  resume_filename: string | null
}

export interface HunterPoolAddPayload {
  platform_id?: number | null
  job_title: string
  company?: string
  city?: string
  salary?: string
  job_url?: string
  jd_text?: string
  keyword?: string
  greeting_template?: string
}

export interface HunterPlanPayload extends HunterCollectPayload {
  target_count?: number
  speed_preset?: HunterSpeedPreset | string
  interval_min_sec?: number
  interval_max_sec?: number
  round_size?: number
  round_gap_sec?: number
  daily_limit?: number
  time_start?: string
  time_end?: string
  browse_before_send?: boolean
  random_rest_pct?: number
  greeting_template?: string
  job_ids?: number[]
}

export interface HunterPreview {
  jobs: HunterPoolItem[]
  total: number
  eligible_count: number
  target_count: number
  pace: HunterPace
  browse_before_send: boolean
  random_rest_pct: number
  time_start: string
  time_end: string
  estimated_seconds: number
  outside_window: boolean
  next_window_start: string | null
  quota: HunterQuota
  collected_added: number
  collected_updated: number
  greeting_preview: string
  safety_rules: string[]
}

export interface HunterTaskSummary extends Omit<HunterPace, 'preset' | 'label'> {
  id: number
  resume_id: number | null
  resume_filename: string | null
  keyword: string | null
  city: string | null
  platform_id: number | null
  platform_name: string | null
  speed_preset: string
  target_count: number
  time_start: string
  time_end: string
  browse_before_send: boolean
  random_rest_pct: number
  greeting_template: string | null
  status: HunterTaskStatus
  total_count: number
  delivered_count: number
  failed_count: number
  backoff_level: number
  last_error: string | null
  next_run_in_sec: number
  estimated_seconds: number
  started_at: string | null
  finished_at: string | null
  created_at: string | null
  updated_at: string | null
}

export interface HunterTaskItem {
  id: number
  pool_id: number | null
  platform_id: number | null
  platform_name: string | null
  job_key: string
  job_title: string
  company: string | null
  city: string | null
  salary: string | null
  job_url: string | null
  match_score: number
  greeting: string | null
  status: 'pending' | 'delivered' | 'failed' | 'skipped' | string
  order_no: number
  attempts: number
  error: string | null
  executed_at: string | null
  application_id: number | null
}

export interface HunterLog {
  id: number
  level: 'info' | 'ok' | 'warn' | 'error' | string
  message: string
  time: string
  created_at: string | null
}

export interface HunterTask extends HunterTaskSummary {
  items: HunterTaskItem[]
  logs: HunterLog[]
}

export function getHunterConfig() {
  return request.get<HunterConfig>('/career/hunter/config')
}

export function getHunterPool(status = 'all') {
  return request.get<HunterPoolResponse>('/career/hunter/pool', { params: { status } })
}

export function addHunterPoolItem(data: HunterPoolAddPayload) {
  return request.post<HunterPoolItem>('/career/hunter/pool', data)
}

export function collectHunterPool(data: HunterCollectPayload) {
  return request.post<HunterCollectResult>('/career/hunter/pool/collect', data)
}

export function deleteHunterPoolItem(id: number) {
  return request.delete<{ ok: boolean }>(`/career/hunter/pool/${id}`)
}

export function previewHunterPlan(data: HunterPlanPayload) {
  return request.post<HunterPreview>('/career/hunter/plan/preview', data)
}

export function createHunterTask(data: HunterPlanPayload & { confirmed: boolean; resume_id?: number | null }) {
  return request.post<HunterTask>('/career/hunter/tasks', data)
}

export function getHunterTasks() {
  return request.get<HunterTaskSummary[]>('/career/hunter/tasks')
}

export function getCurrentHunterTask() {
  return request.get<{ task: HunterTask | null }>('/career/hunter/tasks/current')
}

export function getHunterTask(id: number) {
  return request.get<HunterTask>(`/career/hunter/tasks/${id}`)
}

export function patchHunterPace(id: number, data: Partial<HunterPlanPayload>) {
  return request.patch<HunterTask>(`/career/hunter/tasks/${id}/pace`, data)
}

export function pauseHunterTask(id: number, reason?: string) {
  return request.post<HunterTask>(`/career/hunter/tasks/${id}/pause`, reason ? { reason } : {})
}

export function resumeHunterTask(id: number) {
  return request.post<HunterTask>(`/career/hunter/tasks/${id}/resume`, {})
}

export function stopHunterTask(id: number) {
  return request.post<HunterTask>(`/career/hunter/tasks/${id}/stop`, {})
}

export function reportHunterRisk(id: number, reason?: string) {
  return request.post<HunterTask>(`/career/hunter/tasks/${id}/report-risk`, reason ? { reason } : {})
}
