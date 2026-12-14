import request from '@/utils/request'

export interface ResourceItem {
  item_type: string
  item_id: number
  title: string
  category: string | null
  summary: string | null
  link: string | null
  source: string | null
  extra: Record<string, any>
}

export interface RecommendItem extends ResourceItem {
  reason: string
}

export function getResourceItems(params?: { category?: string; q?: string; page?: number; page_size?: number }) {
  return request.get<ResourceItem[]>('/resources/items', { params })
}

export function getRecommend(limit = 6) {
  return request.get<RecommendItem[]>('/resources/recommend', { params: { limit } })
}

export interface Favorite {
  id: number
  item_type: string
  item_id: number
  title: string
  category: string | null
  summary: string | null
  link: string | null
  created_at: string | null
}

export function getFavorites() {
  return request.get<Favorite[]>('/resources/favorites')
}

export function addFavorite(data: { item_type: string; item_id: number; title: string; category?: string | null; summary?: string | null; link?: string | null }) {
  return request.post<Favorite>('/resources/favorites', data)
}

export function removeFavorite(id: number) {
  return request.delete(`/resources/favorites/${id}`)
}

// ---------- 外部资讯中心（论文/开源榜/智能体榜/权威要闻） ----------

export type FeedSourceType = 'papers' | 'agents' | 'opensource' | 'news' | 'ai_news' | 'rankings' | 'cn_ai'

export interface FeedItem {
  id: number
  source_type: FeedSourceType
  feed_key: string
  title: string
  summary: string | null
  link: string
  author: string | null
  source_name: string | null
  is_highlight: boolean
  meta: Record<string, any>
  published_at: string | null
}

export function getFeeds(params: { account_id?: number; source_type?: FeedSourceType | 'all'; limit?: number; q?: string }) {
  return request.get<FeedItem[]>('/feeds', { params })
}

/** 移动端资讯分类：管理端画布上的二级资讯账号（启用且已接入资讯站） */
export interface FeedAccount {
  id: number
  name: string
  avatar: string | null
  signature: string | null
  content_scope: FeedSourceType[]
  source_count: number
  item_count: number
}

export function getFeedAccounts() {
  return request.get<FeedAccount[]>('/feeds/accounts')
}

export function refreshFeeds(sourceType: FeedSourceType | 'all' = 'all') {
  return request.post<{ sources: Record<string, { fetched: number; inserted: number }> }>(
    `/feeds/refresh?source_type=${sourceType}`,
  )
}

// ---------- 订阅源管理（动态源） ----------

export interface FeedSource {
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
}

export function getFeedSources(sourceType?: FeedSourceType | 'all') {
  return request.get<FeedSource[]>('/feeds/sources', { params: { source_type: sourceType } })
}

export function createFeedSource(body: Partial<FeedSource>) {
  return request.post<FeedSource>('/feeds/sources', body)
}

export function updateFeedSource(id: number, body: Partial<FeedSource>) {
  return request.patch<FeedSource>(`/feeds/sources/${id}`, body)
}

export function deleteFeedSource(id: number) {
  return request.delete(`/feeds/sources/${id}`)
}

// ---------- 专业课程 / 学习资料 / 时政资源 ----------
export type StudyResourceCategory = '专业课程' | '学习资料' | '行业资讯' | '时政信息' | '校园信息'
export type StudyResourceType = 'course' | 'document' | 'video' | 'link'

export interface StudyResource {
  id: number
  title: string
  category: StudyResourceCategory
  resource_type: StudyResourceType
  course_id: number | null
  description: string | null
  file_url: string | null
  link_url: string | null
  cover_url: string | null
  status: string
  created_at: string | null
}

export function getStudyResources(params?: { category?: string; q?: string; limit?: number }) {
  return request.get<StudyResource[]>('/resources/study', { params })
}

export function adminGetStudyResources(params?: { category?: string }) {
  return request.get<StudyResource[]>('/admin/study-resources', { params })
}

export function adminCreateStudyResource(data: {
  title: string
  category: StudyResourceCategory
  resource_type: StudyResourceType
  course_id?: number | null
  description?: string | null
  file_url?: string | null
  link_url?: string | null
  cover_url?: string | null
  status?: string
}) {
  return request.post<StudyResource>('/admin/study-resources', data)
}

export function adminUpdateStudyResource(id: number, data: Parameters<typeof adminCreateStudyResource>[0]) {
  return request.put<StudyResource>(`/admin/study-resources/${id}`, data)
}

export function adminDeleteStudyResource(id: number) {
  return request.delete(`/admin/study-resources/${id}`)
}
// ---------- 资源学习记录 ----------
export function trackResource(data: { item_type: string; item_id: number; action?: string; duration_seconds?: number }) {
  return request.post<{ ok: boolean; view_count: number; download_count: number }>('/resources/track', data)
}

export interface LearningHistoryItem {
  id: number
  item_type: string
  item_id: number
  action: string
  duration_seconds: number
  title: string
  created_at?: string | null
}

export function getLearningHistory(limit = 50) {
  return request.get<LearningHistoryItem[]>('/resources/history', { params: { limit } })
}
