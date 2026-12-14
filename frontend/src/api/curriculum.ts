import request from '@/utils/request'

export interface CurriculumPlan {
  id: number
  major_id: number
  enroll_year: number
  name: string
  version: string
  total_credits: number
  required_credits: number | null
  elective_credits: number | null
  practice_credits: number | null
  status: 'draft' | 'published' | 'archived'
  published_at: string | null
  created_at?: string
  updated_at?: string
  item_count?: number
}

export interface CurriculumItem {
  id: number
  plan_id: number
  course_code: string | null
  course_name: string
  course_type: 'required' | 'elective' | 'practice' | 'general'
  course_type_label: string
  requirement_group: string | null
  credit: number
  suggested_term: number | null
  is_practice: boolean
  note: string | null
  sort_order: number
}

export interface CurriculumItemStatus extends CurriculumItem {
  status: 'completed' | 'failed' | 'not_started'
  status_label: string
  score: number | null
  gpa: number | null
  grade_semester: string | null
}

export interface CreditAudit {
  plan: CurriculumPlan | null
  items: CurriculumItemStatus[]
  missing_items: CurriculumItemStatus[]
  extra_courses: {
    course_name: string
    score: number | null
    credit: number | null
    gpa: number | null
    semester: string
  }[]
  summary: {
    earned_credits: number
    required_credits: number
    missing_credits: number
    completion_rate: number
    extra_credits: number
    weighted_gpa: number | null
    completed_count: number
    total_count: number
  }
  by_type: {
    key: string
    label: string
    required_credits: number
    earned_credits: number
    completion_rate: number
    item_count: number
    completed_count: number
  }[]
  by_group: {
    key: string
    label: string
    required_credits: number
    earned_credits: number
    completion_rate: number
    item_count: number
    completed_count: number
  }[]
}

export function getMyCurriculum() {
  return request.get<CreditAudit>('/academic/curriculum')
}
export function getMyCreditAudit() {
  return request.get<CreditAudit>('/academic/credit-audit')
}

export function adminGetCurriculumPlans(params?: {
  major_id?: number
  enroll_year?: number
  status?: string
}) {
  return request.get<CurriculumPlan[]>('/admin/curriculum/plans', { params })
}
export function adminGetCurriculumPlan(id: number) {
  return request.get<CurriculumPlan & { items: CurriculumItem[] }>(`/admin/curriculum/plans/${id}`)
}
export function adminCreateCurriculumPlan(data: {
  major_id: number
  enroll_year: number
  name: string
  version?: string
  total_credits?: number
  required_credits?: number | null
  elective_credits?: number | null
  practice_credits?: number | null
}) {
  return request.post<CurriculumPlan>('/admin/curriculum/plans', data)
}
export function adminUpdateCurriculumPlan(id: number, data: Parameters<typeof adminCreateCurriculumPlan>[0]) {
  return request.put<CurriculumPlan>(`/admin/curriculum/plans/${id}`, data)
}
export function adminDeleteCurriculumPlan(id: number) {
  return request.delete(`/admin/curriculum/plans/${id}`)
}
export function adminPublishCurriculumPlan(id: number) {
  return request.post<CurriculumPlan>(`/admin/curriculum/plans/${id}/publish`)
}
export function adminCreateCurriculumItem(planId: number, data: Partial<CurriculumItem>) {
  return request.post<CurriculumItem>(`/admin/curriculum/plans/${planId}/items`, data)
}
export function adminUpdateCurriculumItem(itemId: number, data: Partial<CurriculumItem>) {
  return request.put<CurriculumItem>(`/admin/curriculum/items/${itemId}`, data)
}
export function adminDeleteCurriculumItem(itemId: number) {
  return request.delete(`/admin/curriculum/items/${itemId}`)
}
export function adminImportCurriculumItems(planId: number, formData: FormData) {
  return request.post<{
    total: number
    created: number
    updated: number
    skipped: number
    errors: { row: number; msg: string }[]
  }>(`/admin/curriculum/plans/${planId}/items/import`, formData)
}
export function adminGetCurriculumAudit(params: {
  plan_id?: number
  major_id?: number
  enroll_year?: number
  student_id?: number
}) {
  return request.get<
    CreditAudit | {
      plan: CurriculumPlan | null
      students: {
        student_id: number
        name: string
        username: string
        class_name: string
        earned_credits: number
        required_credits: number
        missing_credits: number
        completion_rate: number
        extra_credits: number
        weighted_gpa: number | null
        completed_count: number
        total_count: number
        missing_count: number
      }[]
    }
  >('/admin/curriculum/audit', { params })
}
