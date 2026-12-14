import request from '@/utils/request'

export type SurveyTargetType = 'peer' | 'student'
export type SurveyTargetScope = 'college' | 'student'
export type SurveyStatus = 'draft' | 'open' | 'closed'

export interface SurveyQuestion {
  key: string
  label: string
  max?: number
}

export interface PeerSurvey {
  id: number
  title: string
  target_type: SurveyTargetType
  target_scope: SurveyTargetScope | null
  target_id: number | null
  target_name: string | null
  period: string | null
  scale_hint: string | null
  questions: SurveyQuestion[]
  status: SurveyStatus
  created_by: number
  created_at: string
  response_count: number
  my_submitted: boolean
}

export interface QuestionStat {
  key: string
  label: string
  max: number
  average: number | null
  distribution: Record<string, number>
  response_count: number
}

export interface PeerSurveyResult {
  survey_id: number
  title: string
  target_teacher_id: number | null
  target_scope: SurveyTargetScope | null
  target_name: string | null
  scale_hint: string | null
  response_count: number
  min_sample: number
  enough_sample: boolean
  overall_average: number | null
  questions: QuestionStat[]
  suggestions: string[]
}

export interface PeerSurveyMine extends PeerSurveyResult {
  period: string | null
  target_type: SurveyTargetType
}

export interface SurveyOverviewItem {
  id: number
  title: string
  target_scope: SurveyTargetScope | null
  target_name: string | null
  status: SurveyStatus
  response_count: number
  audience_count: number
  participation_rate: number
  overall_average: number | null
  enough_sample: boolean
  question_count: number
  period: string | null
}

export interface SurveyTrendPoint {
  date: string
  count: number
}

export interface SurveyTargetStat {
  target_scope: SurveyTargetScope | 'legacy'
  target_name: string
  survey_count: number
  response_count: number
  average: number | null
}

export interface SurveyOverview {
  survey_count: number
  open_count: number
  response_count: number
  covered_students: number
  average_participation: number
  scope_counts: { college: number; student: number; legacy: number }
  surveys: SurveyOverviewItem[]
  trend: SurveyTrendPoint[]
  targets: SurveyTargetStat[]
}

export interface SurveyAnalysis {
  survey_id: number
  source: 'ai' | 'rule'
  summary: string
  highlights: string[]
  risks: string[]
  actions: string[]
  generated_at: string
}

export const SURVEY_STATUS_LABEL: Record<SurveyStatus, string> = {
  draft: '草稿',
  open: '进行中',
  closed: '已结束',
}

export const SURVEY_TARGET_LABEL: Record<SurveyTargetType, string> = {
  peer: '同行互评（旧）',
  student: '学生评价',
}

export const SURVEY_SCOPE_LABEL: Record<SurveyTargetScope, string> = {
  college: '分院',
  student: '具体学生',
}

/** 默认问卷模板：四道学生评价量化题 */
export const DEFAULT_SURVEY_QUESTIONS: SurveyQuestion[] = [
  { key: 'attitude', label: '学习态度', max: 5 },
  { key: 'discipline', label: '纪律表现', max: 5 },
  { key: 'teamwork', label: '协作沟通', max: 5 },
  { key: 'growth', label: '成长进步', max: 5 },
]

export interface SurveyAIDraft {
  title: string
  questions: SurveyQuestion[]
  /** ai=大模型生成；rule=未配置模型时的本地规则兜底 */
  source: 'ai' | 'rule'
}

/** AI 辅助发起：一句场景描述 → 推荐问卷标题与评价维度 */
export function generateSurveyDraft(data: { scene: string; target_type: SurveyTargetType }) {
  return request.post<SurveyAIDraft>('/peer-surveys/ai-draft', data)
}

export function listSurveys() {
  return request.get<PeerSurvey[]>('/peer-surveys')
}

export function getSurveyOverview() {
  return request.get<SurveyOverview>('/peer-surveys/overview')
}

export function createSurvey(data: {
  title: string
  target_type?: SurveyTargetType
  target_scope: SurveyTargetScope
  target_id: number
  period?: string | null
  scale_hint?: string | null
  questions?: SurveyQuestion[]
  status?: SurveyStatus
}) {
  return request.post<PeerSurvey>('/peer-surveys', data)
}

export function updateSurveyStatus(id: number, status: SurveyStatus) {
  return request.patch<PeerSurvey>(`/peer-surveys/${id}/status`, { status })
}

export function updateSurvey(
  id: number,
  data: {
    title?: string
    target_type?: SurveyTargetType
    target_scope?: SurveyTargetScope
    target_id?: number
    period?: string | null
    scale_hint?: string | null
    questions?: SurveyQuestion[]
  },
) {
  return request.put<PeerSurvey>(`/peer-surveys/${id}`, data)
}

export function deleteSurvey(id: number) {
  return request.delete<{ message: string; deleted_responses: number }>(
    `/peer-surveys/${id}`,
  )
}

export function duplicateSurvey(id: number) {
  return request.post<PeerSurvey>(`/peer-surveys/${id}/duplicate`)
}

export function submitSurvey(
  id: number,
  data: { scores: Record<string, number>; suggestion?: string | null }
) {
  return request.post<{ message: string }>(`/peer-surveys/${id}/responses`, data)
}

export function getSurveyResult(id: number) {
  return request.get<PeerSurveyResult>(`/peer-surveys/${id}/result`)
}

export function getSurveyAnalysis(id: number) {
  return request.get<SurveyAnalysis>(`/peer-surveys/${id}/analysis`)
}

export function getMySurveyResults() {
  return request.get<PeerSurveyMine[]>('/peer-surveys/mine')
}