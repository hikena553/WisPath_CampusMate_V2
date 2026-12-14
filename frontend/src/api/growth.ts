import request from '@/utils/request'
import type { GrowthRecord } from '@/types'

/** 标签来源证据：成长记录 / 项目 / 课程 / 对话 */
export interface GrowthTagEvidence {
  source: string
  label: string
  title: string
  date: string
  detail: string
}

/** 绵小城依据成长档案生成的技能/兴趣标签 */
export interface GrowthTagItem {
  name: string
  kind: 'skill' | 'interest'
  evidence: GrowthTagEvidence[]
}

export interface GrowthProfile {
  total_score: number
  radar: { name: string; value: number }[]
  stats_by_type: { name: string; value: number }[]
  monthly_trend: { month: string; count: number; type: string }[]
  skills: string[]
  interests: string[]
  skill_items?: GrowthTagItem[]
  interest_items?: GrowthTagItem[]
  total_records: number
  total_skills: number
  gpa_trend: { semester: string; gpa: number }[]
}

export function getGrowthProfile() {
  return request.get<GrowthProfile>('/growth/profile')
}

export function getGrowthRecords(studentId?: number) {
  return request.get<GrowthRecord[]>('/growth/records', { params: { student_id: studentId } })
}

export function createGrowthRecord(data: Partial<GrowthRecord>) {
  return request.post<GrowthRecord>('/growth/records', data)
}

export function updateGrowthRecord(id: number, data: Partial<GrowthRecord>) {
  return request.put<GrowthRecord>(`/growth/records/${id}`, data)
}

export function deleteGrowthRecord(id: number) {
  return request.delete(`/growth/records/${id}`)
}

// ---- Project Showcase ----
export interface StudentProject {
  id: number
  student_id: number
  project_name: string
  start_date: string
  end_date: string | null
  is_team: boolean
  team_members: string | null
  attachment_url: string | null
  tech_stack: string | null
  my_role: string | null
  project_link: string | null
  description: string | null
  /** 作品图片（最多 6 张），首张为封面 */
  images: string[]
  /** 后端派生的封面地址 = images[0] */
  cover_url: string | null
}

export function getProjects() {
  return request.get<StudentProject[]>('/growth/projects')
}

/** 某个用户的项目经历（他人主页只读，管理员/教师返回空数组） */
export function getUserProjects(userId: number) {
  return request.get<StudentProject[]>(`/growth/users/${userId}/projects`)
}

export function createProject(data: Partial<StudentProject>) {
  return request.post<StudentProject>('/growth/projects', data)
}

export function updateProject(id: number, data: Partial<StudentProject>) {
  return request.put<StudentProject>(`/growth/projects/${id}`, data)
}

export function deleteProject(id: number) {
  return request.delete(`/growth/projects/${id}`)
}

export function updateSkills(data: { skills: string[]; interests: string[] }) {
  return request.put('/growth/skills', data)
}

// ---------- 本人画像 ----------
export interface MyPortrait {
  id: number
  snapshot_date: string
  academic_score: number
  psychological_risk: number
  engagement_score: number
  growth_score: number
  overall_risk: number
  key_insights?: string[]
  behavioral_patterns?: Record<string, any>
}

export function getMyPortrait() {
  return request.get<MyPortrait | null>('/profile/me')
}
