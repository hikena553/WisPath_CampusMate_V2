import request from '@/utils/request'

export interface CommunityPost {
  id: number
  student_id: number
  category: string
  title: string
  content: string
  /** 文字封面自定义文案；为空时前端取正文首段 */
  cover_text?: string | null
  view_count: number
  like_count: number
  comment_count: number
  created_at: string | null
  author_name: string | null
  author_avatar: string | null
  author_is_following: boolean
  liked: boolean
  /** 配图 URL 数组（最多 9 张），后端出参恒为数组 */
  images: string[]
  /** 服务端统一封面：列表与详情同源；null 表示明确使用文字封面 */
  cover_image?: string | null
  /** 预生成摘要：入库时预热并落库，列表/详情直接读，不必点进详情才抓原文 */
  summary?: string | null
  /** 摘要是否由 AI 生成 */
  summary_ai?: boolean
  circle_id?: number | null
  circle_name?: string | null
}

export interface CommunityCircle {
  id: number
  name: string
  description: string | null
  category: string
  owner_id: number
  owner_name: string
  member_count: number
  joined: boolean
  is_owner: boolean
  /** 由资讯账号自动生成的圈子（管理端画布同步用） */
  is_media?: boolean
  created_at: string | null
}

export interface CommunityComment {
  id: number
  post_id: number
  student_id: number
  content: string
  created_at: string | null
  author_name: string | null
  author_avatar: string | null
}

export const COMMUNITY_CATEGORIES = ['学习', '打卡', '技术', '提问', '分享', '求助', '资讯']

export function getPosts(params?: { category?: string; circle_id?: number; q?: string; page?: number; page_size?: number; sort?: string }) {
  return request.get<CommunityPost[]>('/community/posts', { params })
}

export function getCircles() {
  return request.get<CommunityCircle[]>('/community/circles')
}

export function createCircle(data: { name: string; description?: string | null; category?: string }) {
  return request.post<CommunityCircle>('/community/circles', data)
}

export function joinCircle(id: number) {
  return request.post<CommunityCircle>(`/community/circles/${id}/join`)
}

export function leaveCircle(id: number) {
  return request.delete<CommunityCircle>(`/community/circles/${id}/join`)
}

export function getPost(id: number) {
  return request.get<CommunityPost>(`/community/posts/${id}`)
}

export interface CommunityPostSummary {
  summary: string | null
  ai_generated: boolean
  source_links: { title: string; url: string }[]
  source_url: string | null
  /** 原文封面图：帖子本身没有图时用来补封面 */
  cover_image?: string | null
}

/** 详情页摘要：正文没有摘要时后端会抓原文并生成（LLM 失败则本地抽取） */
export function getPostSummary(id: number) {
  // 后端可能要去抓原文，给足 30s；超时后详情页正文照常显示，只是没有摘要块
  return request.get<CommunityPostSummary>(`/community/posts/${id}/summary`, { timeout: 30000 })
}

export interface TranslateResult {
  translation: string
  provider: string
}

/** 划词翻译：详情页选中英文后调用，后端优先走绵小城 LLM */
export function translateSelection(text: string) {
  return request.post<TranslateResult>('/community/translate', { text }, { timeout: 30000 })
}

/** 整页英文化：批量提交当前页面渲染出的中文文案 */
export function translateTexts(texts: string[]) {
  return request.post<{ translations: string[]; provider: string }>(
    '/community/translate/batch',
    { texts },
    { timeout: 60000 },
  )
}

/** 我发布的帖子（个人中心「我发布的」） */
export function getMyPosts() {
  return request.get<CommunityPost[]>('/community/posts/mine')
}

/**
 * 某个用户发布的帖子（个人主页「TA 的动态」）。
 * 游标分页：翻下一页时传手上最后一条的 id，比 page 分页更抗「翻页期间有人发新帖」。
 */
export function getUserPosts(userId: number, params?: { limit?: number; before_id?: number }) {
  return request.get<CommunityPost[]>(`/community/users/${userId}/posts`, { params })
}

/**
 * 关注流：我关注的人发的帖子（校园资讯「关注」页签）。
 * 与 getPosts 的区别只有作者集合：只收我关注的人，不收自己，也不做推荐加权。
 */
export function getFollowingPosts(params?: { page?: number; page_size?: number }) {
  return request.get<CommunityPost[]>('/community/following', { params })
}

export function createPost(data: { category: string; title: string; content: string; cover_text?: string | null; images?: string[]; circle_id?: number | null }) {
  return request.post<CommunityPost>('/community/posts', data)
}

export function updatePost(id: number, data: Partial<CommunityPost>) {
  return request.put<CommunityPost>(`/community/posts/${id}`, data)
}

export function deletePost(id: number) {
  return request.delete(`/community/posts/${id}`)
}

export function toggleLike(postId: number) {
  return request.post<{ liked: boolean; count: number }>(`/community/posts/${postId}/like`)
}

export function getComments(postId: number) {
  return request.get<CommunityComment[]>(`/community/posts/${postId}/comments`)
}

export function createComment(postId: number, content: string) {
  return request.post<CommunityComment>(`/community/posts/${postId}/comments`, { content })
}

export function deleteComment(commentId: number) {
  return request.delete(`/community/comments/${commentId}`)
}

export function getHotPosts(limit = 5) {
  return request.get<CommunityPost[]>('/community/hot', { params: { limit } })
}

/**
 * 推荐流候选：后端按「新鲜度 × 热度 × 兴趣画像」排好序的帖子，供校园资讯「推荐」页穿插。
 * 与 /posts 的区别是不含自己发的、剔除与资讯重名的、且限制资讯站账号的占比。
 */
export function getRecommendedPosts(limit = 12) {
  return request.get<CommunityPost[]>('/community/recommend', { params: { limit } })
}