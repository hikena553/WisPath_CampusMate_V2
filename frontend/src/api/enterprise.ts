import request from '@/utils/request'

export interface EnterpriseProfile {
  id: number
  username: string
  name: string
  role: string
  identity: string
  phone?: string | null
  avatar?: string | null
  company_name?: string | null
  website_url?: string | null
  school_id?: number | null
  school_name?: string | null
}

export interface EnterpriseStats {
  total: number
  submitted: number
  pending: number
  interview: number
  offer: number
  reply_rate: number
  interview_rate: number
  offer_rate: number
  platform_enabled: number
}

export interface EnterpriseApplication {
  id: number
  job_title?: string | null
  company?: string | null
  city?: string | null
  status: string
  status_label?: string
  platform_name?: string | null
  resume_filename?: string | null
  applied_at?: string | null
  updated_at?: string | null
  student_name?: string
  student_no?: string
  college?: string | null
  major?: string | null
  education?: string | null
}

export interface EnterpriseOverview {
  profile: EnterpriseProfile
  stats: EnterpriseStats
  status_dist: { status: string; label: string; count: number }[]
  by_platform: { platform_name: string; count: number }[]
  by_status: Record<string, number>
  applications: EnterpriseApplication[]
  dispatch_enabled: boolean
  dispatch_tasks: unknown[]
  notice: string
}

export function getEnterpriseOverview() {
  return request.get<EnterpriseOverview>('/enterprise/overview')
}

export function updateEnterpriseProfile(body: { company_name?: string; name?: string; website_url?: string }) {
  return request.put<EnterpriseProfile>('/enterprise/profile', body)
}
