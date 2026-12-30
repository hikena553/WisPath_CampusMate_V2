import request from '@/utils/request'

// 分页响应类型
export interface PaginatedResponse<T> {
  items: T[]
  total: number
  page: number
  page_size: number
  total_pages: number
}

// 分页请求参数
export interface PaginationParams {
  page?: number
  page_size?: number
}

// 知识库
export interface KnowledgeItem {
  id: number
  category: string
  question: string
  answer: string
  tags: string | null
}

export interface DocumentInfo {
  id: number
  filename: string
  file_type: string
  status: string
  chunk_count: number
  embedded_count?: number
  source_type?: 'file' | 'url'
  source_url?: string | null
  created_at: string | null
}

export interface KnowledgeIndexStatus {
  segmenter: string
  embedding_model: string | null
  embedding_configured: boolean
  qa_count: number
  document_count: number
  total_chunks: number
  indexed_chunks: number
  index_coverage: number
}

export function getKnowledgeList(params?: { category?: string; search?: string } & PaginationParams) {
  return request.get<PaginatedResponse<KnowledgeItem>>('/admin/knowledge', { params })
}

export function createKnowledgeItem(data: { category: string; question: string; answer: string; tags?: string }) {
  return request.post<KnowledgeItem>('/admin/knowledge', data)
}

export function updateKnowledgeItem(id: number, data: Partial<KnowledgeItem>) {
  return request.put<KnowledgeItem>(`/admin/knowledge/${id}`, data)
}

export function deleteKnowledgeItem(id: number) {
  return request.delete(`/admin/knowledge/${id}`)
}

export function uploadDocument(file: File) {
  const formData = new FormData()
  formData.append('file', file)
  return request.post<{ message: string; document_id: number; chunk_count: number }>('/admin/knowledge/upload', formData)
}

export function getDocumentList() {
  return request.get<DocumentInfo[]>('/admin/knowledge/documents')
}

export function deleteDocument(id: number) {
  return request.delete(`/admin/knowledge/documents/${id}`)
}

// 外部数据源（网络数据位置）引进知识库
export interface ExternalSourceStats {
  total: number
  file_count: number
  url_count: number
}

export function getExternalSourceStats() {
  return request.get<ExternalSourceStats>('/admin/knowledge/source-stats')
}

export function addKnowledgeUrlSource(data: { url: string; title?: string }) {
  return request.post<{ message: string; document_id: number; chunk_count: number; source_url: string }>(
    '/admin/knowledge/sources/url',
    data,
  )
}

export function refetchDocument(id: number) {
  return request.post<{ message: string; document_id: number; chunk_count: number }>(
    `/admin/knowledge/documents/${id}/refetch`,
  )
}

export function reindexKnowledge() {
  return request.post<{ message: string; model: string | null; indexed: number; skipped: number; error: string }>('/admin/knowledge/reindex')
}

export function getKnowledgeIndexStatus() {
  return request.get<KnowledgeIndexStatus>('/admin/knowledge/index-status')
}

// 向量模型（embedding）配置
export interface EmbeddingConfig {
  model: string
  base_url: string
  api_key_set: boolean
  configured: boolean
  using_env_fallback: boolean
  hint: string
}
export function getEmbeddingConfig() {
  return request.get<EmbeddingConfig>('/admin/knowledge/embedding-config')
}
export function saveEmbeddingConfig(data: { model?: string; base_url?: string; api_key?: string }) {
  return request.post<EmbeddingConfig>('/admin/knowledge/embedding-config', data)
}

// 学生管理
export interface StudentBrief {
  id: number
  username: string
  name: string
  college: string | null
  class_name: string | null
  avatar: string | null
  score: number
  crisis_level: string | null
  department?: string | null
  major_id?: number | null
  class_group_id?: number | null
  grade?: string | null
  education?: string | null
  is_active?: boolean
  last_active_at?: string | null
}

export function getStudentList(params?: { search?: string; college?: string; class_name?: string } & PaginationParams) {
  return request.get<PaginatedResponse<StudentBrief>>('/admin/students', { params })
}

export function updateStudent(id: number, data: Partial<StudentBrief>) {
  return request.put<StudentBrief>(`/admin/students/${id}`, data)
}

export interface StudentStats {
  total: number
  college_stats: { college: string; count: number }[]
  crisis_stats: { level: string; count: number }[]
}

export function getStudentStats() {
  return request.get<StudentStats>('/admin/students/stats')
}

// 密码管理
export interface ResetPasswordResult {
  message: string
  initial_password: string
  hint?: string
}

export function resetPassword(userId: number) {
  return request.post<ResetPasswordResult>(`/admin/reset-password/${userId}`)
}

// ===== 顶栏消息中心（密码重置申请 / 待处理反馈） =====
export interface AdminMessageItem {
  id: string
  kind: 'password_reset' | 'feedback' | 'system'
  level: 'urgent' | 'important' | 'normal'
  title: string
  content: string
  link: string | null
  created_at: string
}

export interface AdminMessageOverview {
  items: AdminMessageItem[]
  /** 待处理事项总数（顶栏红点） */
  unread: number
  counts: { password_reset: number; feedback: number }
}

export function getAdminMessages() {
  return request.get<AdminMessageOverview>('/admin/messages')
}

/** 驳回（忽略）某条忘记密码申请，申请人会收到站内通知 */
export function rejectPasswordReset(id: number, note?: string) {
  return request.post<{ message: string }>(`/admin/password-reset-requests/${id}/reject`, null, {
    params: { note },
  })
}

// 数据导入导出
export function exportData(role: 'student') {
  return request.get('/admin/export', { params: { role }, responseType: 'blob' })
}

export interface ImportResult {
  total: number
  created: number
  skipped: number
  errors: string[]
}

export function importData(role: 'student', file: File) {
  const formData = new FormData()
  formData.append('file', file)
  return request.post<ImportResult>(`/admin/import?role=${role}`, formData)
}

export interface DashboardStats {
  admin_count?: number
  teacher_count?: number
  student_count: number
  college_count: number
  knowledge_count: number
  document_count: number
  student_gender_stats: Record<string, number>
  teacher_gender_stats?: Record<string, number>
  conversation_count: number
  message_count: number
  college_stats: { college: string; count: number }[]
  teacher_college_stats?: { college: string; count: number }[]
  crisis_stats: { level: string; count: number }[]
  avg_response_time?: number
}

export function getDashboardStats() {
  return request.get<DashboardStats>('/admin/dashboard')
}

// ==================== 外部资讯统一管理（管理端） ====================

export type FeedSourceType = 'papers' | 'agents' | 'opensource' | 'news' | 'ai_news' | 'rankings' | 'cn_ai' | 'career' | 'gig'

export interface AdminFeedSource {
  id: number
  name: string
  kind: 'rss' | 'html' | 'arxiv' | 'github' | 'gitee' | 'lmarena'
  source_type: FeedSourceType
  url: string
  query: string | null
  base_url: string | null
  filter_kw: string[]
  date_only: boolean
  per_page: number
  is_builtin: boolean
  enabled: boolean
  sort_order: number
  item_count: number
  last_ingested_at: string | null
  /** 阶段三：归属学校（空 = 通用源） */
  school_id?: number | null
  school_name?: string | null
  feed_key?: string | null
}

export interface AdminFeedItem {
  id: number
  source_type: FeedSourceType
  feed_key: string
  title: string
  summary: string | null
  link: string
  author: string | null
  source_name: string | null
  is_highlight: boolean
  review_status?: 'pending' | 'approved' | 'rejected'
  review_note?: string | null
  meta: Record<string, any>
  published_at: string | null
  created_at: string | null
}

export function getAdminFeedSources(sourceType: FeedSourceType | 'all' = 'all') {
  return request.get<AdminFeedSource[]>('/admin/feeds/sources', { params: { source_type: sourceType } })
}

export function createAdminFeedSource(body: Partial<AdminFeedSource>) {
  return request.post<AdminFeedSource>('/admin/feeds/sources', body)
}

export function updateAdminFeedSource(id: number, body: Partial<AdminFeedSource>) {
  return request.patch<AdminFeedSource>(`/admin/feeds/sources/${id}`, body)
}

export function deleteAdminFeedSource(id: number) {
  return request.delete<{ ok: boolean; message?: string }>(`/admin/feeds/sources/${id}`)
}

// ==================== 学校管理（阶段三） ====================

export interface AdminSchool {
  id: number
  name: string
  code: string
  province: string | null
  city: string | null
  status: 'active' | 'disabled'
  is_builtin: boolean
  sort_order: number
  has_org?: boolean
  student_count?: number
  website_url?: string | null
  news_url?: string | null
}

export function getAdminSchools() {
  return request.get<AdminSchool[]>('/admin/schools')
}

export function createAdminSchool(body: Partial<AdminSchool>) {
  return request.post<AdminSchool>('/admin/schools', body)
}

export function updateAdminSchool(id: number, body: Partial<AdminSchool>) {
  return request.put<AdminSchool>(`/admin/schools/${id}`, body)
}

export function deleteAdminSchool(id: number) {
  return request.delete<{ ok: boolean; message?: string }>(`/admin/schools/${id}`)
}

// ==================== 企业账号（管理员维护企业官网） ====================

export interface AdminEnterprise {
  id: number
  username: string
  name: string
  company_name: string | null
  website_url: string | null
  phone: string | null
  is_active: boolean
}

export function getAdminEnterprises(search?: string) {
  return request.get<{ items: AdminEnterprise[]; total: number }>('/admin/enterprises', {
    params: search ? { search } : {},
  })
}

export function updateAdminEnterprise(id: number, body: { company_name?: string; website_url?: string }) {
  return request.put<AdminEnterprise>(`/admin/enterprises/${id}`, body)
}

export function getAdminFeedItems(params: {
  source_type?: FeedSourceType | 'all'
  q?: string
  feed_key?: string
  page?: number
  page_size?: number
}) {
  return request.get<PaginatedResponse<AdminFeedItem>>('/admin/feeds/items', { params })
}

export function updateAdminFeedItem(id: number, body: { is_highlight?: boolean; review_status?: 'pending' | 'approved' | 'rejected'; review_note?: string }) {
  return request.patch<AdminFeedItem>(`/admin/feeds/items/${id}`, body)
}

export function deleteAdminFeedItem(id: number) {
  return request.delete<{ ok: boolean }>(`/admin/feeds/items/${id}`)
}

export function refreshAdminFeeds(sourceType: FeedSourceType | 'all' = 'all') {
  return request.post<{ inserted: number; sources: Record<string, { fetched: number; inserted: number }>; errors: string[] }>(
    `/admin/feeds/refresh?source_type=${sourceType}`,
  )
}

// ==================== 统一内容列表（学习资源 + 外部资讯） ====================

export type ContentType = 'study' | 'feed'

export interface AdminContentItem {
  content_type: ContentType
  id: number
  title: string
  category: string
  category_label: string
  summary: string | null
  description: string | null
  source: string
  link: string | null
  file_url: string | null
  link_url: string | null
  cover_url: string | null
  status: string
  status_label: string
  is_highlight: boolean
  course_id: number | null
  sub_type: string | null
  sub_type_label: string | null
  created_at: string | null
  published_at: string | null
}

export function getAdminContents(params: {
  content_type?: ContentType | 'all'
  q?: string
  category?: string
  page?: number
  page_size?: number
}) {
  return request.get<PaginatedResponse<AdminContentItem>>('/admin/contents', { params })
}

/** 按需从原文提取约 300 字摘要（仅外部资讯），结果会缓存在后端 */
export function generateContentSummary(id: number) {
  return request.post<{ summary: string; cached: boolean }>(`/admin/contents/feed/${id}/summary`)
}

// ==================== 资讯账号管理（管理端） ====================

export interface MediaAccount {
  id: number
  user_id: number
  username: string
  name: string
  avatar: string | null
  signature: string | null
  is_enabled: boolean
  station_connected: boolean
  content_scope: FeedSourceType[] | null
  relay_interval_minutes: number
  post_count: number
  last_posted_at: string | null
  created_at: string | null
}

export interface MediaSourceLink {
  id: number
  account_id: number
  feed_source_id: number
  name: string
  enabled: boolean
  source_name: string
  source_type: FeedSourceType
  source_kind: string
  source_enabled: boolean
  feed_key: string | null
  url: string
}

export interface MediaAccountGraph extends MediaAccount {
  links: MediaSourceLink[]
}

export interface MediaStationConfig {
  id: number
  name: string
  is_enabled: boolean
  ingest_interval_minutes: number
  digest_hour: number
  publish_mode: 'auto' | 'digest' | 'manual'
  description: string | null
  updated_at: string | null
}

export interface MediaGraphSource {
  id: number
  name: string
  kind: string
  source_type: FeedSourceType
  feed_key: string | null
  url: string
  enabled: boolean
  is_builtin: boolean
  item_count: number
  last_ingested_at: string | null
}

export interface MediaGraph {
  station: MediaStationConfig
  accounts: MediaAccountGraph[]
  sources: MediaGraphSource[]
}

export interface MediaAccountPayload {
  name?: string
  avatar?: string | null
  signature?: string | null
  content_scope?: FeedSourceType[] | null
  relay_interval_minutes?: number | null
  is_enabled?: boolean
}

export function getAdminMediaAccounts() {
  return request.get<MediaAccount[]>('/admin/media/accounts')
}

export function createAdminMediaAccount(body: MediaAccountPayload) {
  return request.post<MediaAccount>('/admin/media/accounts', body)
}

export function updateAdminMediaAccount(id: number, body: MediaAccountPayload) {
  return request.patch<MediaAccount>(`/admin/media/accounts/${id}`, body)
}

export function deleteAdminMediaAccount(id: number) {
  return request.delete<{ message: string }>(`/admin/media/accounts/${id}`)
}

export function publishMediaDigest(id: number, force = false) {
  return request.post<{ posted: boolean; message: string; post_id: number | null; title: string | null }>(
    `/admin/media/accounts/${id}/publish?force=${force}`,
  )
}

// ==================== 绵小城 AI 资讯站图谱（管理端画布） ====================

export function getMediaGraph() {
  return request.get<MediaGraph>('/admin/media/graph')
}

export function updateMediaStation(body: Partial<MediaStationConfig>) {
  return request.patch<MediaStationConfig>('/admin/media/station', body)
}

export function setMediaAccountStationLink(id: number, connected: boolean) {
  return request.patch<MediaAccount>(`/admin/media/accounts/${id}/station-link`, { connected })
}

export function createMediaSourceLink(
  accountId: number,
  body: { feed_source_id: number; name?: string | null },
) {
  return request.post<MediaSourceLink>(`/admin/media/accounts/${accountId}/source-links`, body)
}

export function updateMediaSourceLink(id: number, body: { name?: string; enabled?: boolean }) {
  return request.patch<MediaSourceLink>(`/admin/media/source-links/${id}`, body)
}

export function deleteMediaSourceLink(id: number) {
  return request.delete<{ message: string }>(`/admin/media/source-links/${id}`)
}

// ==================== 系统监控与运维 ====================

export interface SystemServiceInfo {
  status: string
  version: string
  env: string
  log_level: string
  python: string
  platform: string
  uptime_seconds: number
  started_at: string
  server_time: string
}

export interface SystemDatabaseInfo {
  reachable: boolean
  dialect: string
  target: string
  table_counts: Record<string, number>
}

export interface SystemTaskInfo {
  name: string
  interval_seconds: number
  desc: string
}

export interface SystemFeedStatus {
  source_total: number
  source_enabled: number
  item_total: number
  type_counts: Record<string, number>
  last_ingested_at: string | null
}

export interface SystemIntegrations {
  llm_configured: boolean
  embedding_configured: boolean
  embedding_model: string | null
  github_token_set: boolean
  gitee_token_set: boolean
  sentry_configured: boolean
}

export interface SystemModuleInfo {
  prefix: string
  tags: string[]
  route_count: number
}

export interface SystemOverview {
  service: SystemServiceInfo
  database: SystemDatabaseInfo
  background_tasks: SystemTaskInfo[]
  feeds: SystemFeedStatus
  knowledge: KnowledgeIndexStatus
  integrations: SystemIntegrations
  modules: SystemModuleInfo[]
}

export function getSystemOverview() {
  return request.get<SystemOverview>('/admin/system/overview')
}

export function runMaintenance(action: 'refresh_feeds' | 'reindex_knowledge') {
  return request.post<{ action: string; ok: boolean; result: any }>('/admin/system/maintenance', { action })
}

// ---------- 运营趋势 ----------
export interface DashboardTrends {
  days: string[]
  dau: number[]
  messages: number[]
  tool_calls: number[]
  resource_views: number[]
  checkins: number[]
  top_resources: { id: number; title: string; category: string; view_count: number; download_count: number }[]
}

export function getDashboardTrends(days = 30) {
  return request.get<DashboardTrends>('/admin/dashboard/trends', { params: { days } })
}
