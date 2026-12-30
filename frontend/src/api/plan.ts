import request from '@/utils/request'

// ---------- 长期目标 ----------
export interface GrowthGoal {
  id: number
  student_id: number
  goal_type: string
  title: string
  target_date: string | null
  status: string
  progress: number
  note: string | null
  created_at: string | null
  plan_count: number
}

export function getGoals() {
  return request.get<GrowthGoal[]>('/plan/goals')
}

export function createGoal(data: { goal_type: string; title: string; target_date?: string | null; note?: string | null }) {
  return request.post<GrowthGoal>('/plan/goals', data)
}

export function updateGoal(id: number, data: Partial<GrowthGoal>) {
  return request.put<GrowthGoal>(`/plan/goals/${id}`, data)
}

export function deleteGoal(id: number) {
  return request.delete(`/plan/goals/${id}`)
}

// ---------- 学习计划 ----------
export interface StudyPlan {
  id: number
  student_id: number
  goal_id: number | null
  title: string
  objective: string | null
  stage: string | null
  start_date: string
  end_date: string | null
  status: string
  created_at: string | null
  task_total: number
  task_done: number
  done_rate: number
  overdue: number
  goal_title: string | null
  checkin_days: number
}

export function getPlans(status?: string) {
  return request.get<StudyPlan[]>('/plan/plans', { params: { status } })
}

export function createPlan(data: { title: string; objective?: string | null; stage?: string | null; start_date: string; end_date?: string | null; goal_id?: number | null }) {
  return request.post<StudyPlan>('/plan/plans', data)
}

export function updatePlan(id: number, data: Partial<StudyPlan>) {
  return request.put<StudyPlan>(`/plan/plans/${id}`, data)
}

export function deletePlan(id: number) {
  return request.delete(`/plan/plans/${id}`)
}

// ---------- 任务 ----------
export type TaskKind = 'study' | 'practice' | 'quiz' | 'game'
export type TaskMetric = 'minutes' | 'count' | 'score' | 'times'

export interface PlanTask {
  id: number
  plan_id: number
  stage_id: number | null
  title: string
  description: string | null
  due_date: string | null
  priority: string
  status: string
  order_index: number
  created_at: string | null
  plan_title: string | null
  checked_today?: boolean
  estimated_minutes?: number
  estimated_pomodoros?: number
  tags?: string | null
  focus_minutes_today?: number
  focus_sessions_today?: number
  kind: TaskKind
  platform_id: number | null
  platform_name: string | null
  metric: TaskMetric
  target_value: number | null
  current_value: number
  progress_pct: number
  record_count: number
}

export function getTasks(params?: { plan_id?: number; status?: string }) {
  return request.get<PlanTask[]>('/plan/tasks', { params })
}

export function createTask(data: {
  plan_id: number
  stage_id?: number | null
  title: string
  description?: string | null
  due_date?: string | null
  priority?: string
  order_index?: number
  estimated_minutes?: number
  estimated_pomodoros?: number
  tags?: string | null
  kind?: TaskKind
  platform_id?: number | null
  metric?: TaskMetric
  target_value?: number | null
}) {
  return request.post<PlanTask>('/plan/tasks', data)
}

export function updateTask(id: number, data: Partial<PlanTask>) {
  return request.put<PlanTask>(`/plan/tasks/${id}`, data)
}

export interface TaskRecordResult {
  id: number
  task_id: number
  metric: TaskMetric
  value: number
  passed: boolean
  note: string | null
  study_date: string
  current_value: number
  target_value: number | null
  progress_pct: number
  task_done: boolean
}

/** 回填任务进度：分钟写专注记录，题数/得分/次数写任务记录；达标自动完成任务 */
export function recordTask(
  id: number,
  data: {
    metric?: TaskMetric
    value: number
    passed?: boolean
    note?: string | null
    study_date?: string | null
    platform_id?: number | null
  },
) {
  return request.post<TaskRecordResult>(`/plan/tasks/${id}/records`, data)
}

/** 一句话加今日任务：后端自动挂到进行中的计划 + 当前关卡，due 默认今天 */
export function createQuickTask(data: { title: string; note?: string | null; due_date?: string | null }) {
  return request.post<PlanTask>('/plan/quick-task', data)
}

export function deleteTask(id: number) {
  return request.delete(`/plan/tasks/${id}`)
}

// ---------- 阶段任务流（闯关式关卡） ----------
export interface PlanStage {
  id: number
  plan_id: number
  title: string
  goal: string | null
  order_index: number
  status: 'locked' | 'active' | 'submitted' | 'done'
  ai_generated: boolean
  score: number | null
  evaluation: string | null
  weaknesses: string | null
  suggestions: string | null
  submitted_result: string | null
  submitted_at: string | null
  created_at: string | null
  task_total: number
  task_done: number
  done_rate: number
}

export function getStages(plan_id: number) {
  return request.get<PlanStage[]>(`/plan/plans/${plan_id}/stages`)
}

export function aiGenerateStages(plan_id: number, force = false) {
  return request.post<{ summary: string; stages: PlanStage[] }>(
    `/plan/plans/${plan_id}/stages/ai-generate${force ? '?force=true' : ''}`,
  )
}

export function createStage(data: { plan_id: number; title: string; goal?: string | null; order_index?: number }) {
  return request.post<PlanStage>(`/plan/plans/${data.plan_id}/stages`, data)
}

export function updateStage(id: number, data: Partial<PlanStage>) {
  return request.put<PlanStage>(`/plan/stages/${id}`, data)
}

export function deleteStage(id: number) {
  return request.delete(`/plan/stages/${id}`)
}

export function submitStage(id: number, data: { result: string }) {
  return request.post<{ id: number; status: string; score: number | null; evaluation: string | null; weaknesses: string | null; suggestions: string | null }>(`/plan/stages/${id}/submit`, data)
}

// ---------- 打卡 ----------
export interface Checkin {
  id: number
  plan_id: number
  task_id: number | null
  check_date: string
  minutes: number
  note: string | null
  plan_title: string | null
}

export function createCheckin(data: { plan_id: number; task_id?: number | null; minutes?: number; note?: string | null }) {
  return request.post<Checkin>('/plan/checkin', data)
}

export function getCheckins() {
  return request.get<Checkin[]>('/plan/checkins')
}

/** 撤销当天打卡（误点修正），任务会同步回退为进行中 */
export function deleteCheckin(id: number) {
  return request.delete(`/plan/checkins/${id}`)
}

export interface Streak {
  current: number
  longest: number
  today_checked: boolean
  days: string[]
}

export function getStreak() {
  return request.get<Streak>('/plan/streak')
}

// ---------- 今日任务 ----------
export interface TodayTask {
  task_id: number | null
  title: string
  due_date: string | null
  priority: string
  status: string
  plan_id: number
  plan_title: string
  checked_today: boolean
  checkin_id: number | null
  estimated_minutes?: number
  estimated_pomodoros?: number
  tags?: string | null
  focus_minutes_today?: number
  focus_sessions_today?: number
  kind: TaskKind
  platform_id: number | null
  platform_name: string | null
  metric: TaskMetric
  target_value: number | null
  current_value: number
  progress_pct: number
  record_count: number
}

export function getToday() {
  return request.get<TodayTask[]>('/plan/today')
}

// ---------- 今日达标 ----------
export type AchievementStatus = 'achieved' | 'ongoing' | 'pending'

export interface AchievementItem {
  key: string
  label: string
  score: number
  max: number
  text: string
  hint: string
  done: boolean
  action: string
}

export interface AchievementStep {
  key: string
  label: string
  done: boolean
  hint: string
  action: string
}

export interface TodayAchievement {
  date: string
  score: number
  target_score: number
  status: AchievementStatus
  status_label: string
  streak_days: number
  items: AchievementItem[]
  workflow: AchievementStep[]
  metrics: Record<string, number | boolean>
  generated_at: string
}

/** 今日达标聚合：综合评分 / 五项完成度 / 工作流步骤 / 连续达标天数 */
export function getTodayAchievement() {
  return request.get<TodayAchievement>('/plan/achievement')
}

// ---------- 提醒与洞察 ----------
export interface PlanRemindersResult {
  triggered: string[]
  count: number
}

export function getPlanReminders() {
  return request.get<PlanRemindersResult>('/plan/reminders')
}

export interface WeeklyReport {
  start: string
  end: string
  checkin_count: number
  checkin_days: number
  minutes: number
  checkin_minutes: number
  focus_minutes: number
  focus_sessions: number
  focus_completed_sessions: number
  external_minutes: number
  learning_minutes: number
  active_days: number
  by_day: {
    date: string
    minutes: number
    count: number
    focus_minutes: number
    focus_sessions: number
    learning_minutes: number
  }[]
  task: { total: number; done: number; overdue: number; done_rate: number; plans: { plan_id: number; title: string; total: number; done: number; done_rate: number }[] }
  tags: { tag: string; minutes: number }[]
  platforms: { platform_id: number; name: string; minutes: number }[]
  comparison: { learning_minutes_delta: number; prev_learning_minutes: number }
  streak: Streak
  plan_events: { id: number; verb: string; occurred_at: string; object_type?: string }[]
}

export function getWeeklyReport() {
  return request.get<WeeklyReport>('/plan/weekly-report')
}

export interface PlanInsights {
  total_plans: number
  completed_plans: number
  active_plans: number
  expired_plans: number
  task_total: number
  task_done: number
  checkin_total: number
  minutes_total: number
  focus_minutes_total?: number
  focus_sessions_total?: number
  focus_days?: number
  last_focus_at?: string | null
  risk: string[]
}

export function getPlanInsights() {
  return request.get<PlanInsights>('/plan/insights')
}

// ---------- AI 顺延/重排建议 ----------
export interface AISuggestItem {
  task_id: number
  title: string
  due_date: string | null
  status: string
  suggest: string
}

export interface AISuggest {
  summary: string
  items: AISuggestItem[]
}

export function getAISuggest(plan_id?: number) {
  return request.post<AISuggest>('/plan/ai-suggest', null, { params: { plan_id } })
}
// ---------- 一键生成 / 动态调整 ----------
export interface PlanGeneratePayload {
  goal_title?: string | null
  goal_type?: string
  plan_title: string
  objective?: string | null
  weeks?: number
  hours_per_week?: number
  start_date?: string | null
}

export function generatePlan(data: PlanGeneratePayload) {
  return request.post('/plan/generate', data)
}

export interface RebalanceChange {
  task_id: number
  title: string
  old_due?: string | null
  new_due?: string | null
  old_priority?: string | null
  new_priority?: string | null
  reason: string
}

export interface RebalanceResult {
  plan_id: number
  applied: boolean
  summary: string
  changes: RebalanceChange[]
}

export function rebalancePlan(plan_id: number, apply = false) {
  return request.post<RebalanceResult>(`/plan/plans/${plan_id}/rebalance`, { apply })
}

export function shareCheckin(checkin_id: number, data?: { title?: string; content?: string }) {
  return request.post<{ post_id: number; title: string }>(`/plan/checkins/${checkin_id}/share`, data || {})
}
