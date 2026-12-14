import request from '@/utils/request'

export type PlatformMetric = 'minutes' | 'count' | 'score' | 'progress' | 'times'

export interface ExternalPlatform {
  id: number
  name: string
  domain: string | null
  logo_url: string | null
  category: string
  deep_link: string
  description: string | null
  requires_login: boolean
  enabled: boolean
  sort_order: number
  owner_id: number | null
  connector_key: string | null
  data_mode: 'manual' | 'api' | string
  metrics: PlatformMetric[]
  is_custom: boolean
  source: 'system' | 'student'
}

export interface PlatformSpec {
  key: string
  name: string
  category: string
  category_label: string
  domains: string[]
  deep_link: string
  metrics: PlatformMetric[]
  metric_labels: string[]
  data_mode: string
  description: string | null
}

export interface PlatformCatalog {
  metrics: { key: PlatformMetric; label: string }[]
  categories: { key: string; label: string }[]
  platforms: PlatformSpec[]
}

export interface PlatformValidation {
  supported: boolean
  normalized_url: string | null
  match_type: 'existing' | 'catalog' | null
  reason: string
  can_add_manual: boolean
  matched_platform?: ExternalPlatform
  spec?: PlatformSpec
  metrics: PlatformMetric[]
}

export function getPlatforms() {
  return request.get<ExternalPlatform[]>('/platforms')
}

export function getPlatformCatalog() {
  return request.get<PlatformCatalog>('/platforms/catalog')
}

export function validatePlatformUrl(url: string) {
  return request.post<PlatformValidation>('/platforms/validate', { url })
}

export function addMyPlatform(data: { url: string; name?: string; allow_manual?: boolean }) {
  return request.post<ExternalPlatform>('/platforms', data)
}

export function deleteMyPlatform(id: number) {
  return request.delete(`/platforms/${id}`)
}

export interface AdminPlatformPayload {
  name: string
  domain?: string | null
  logo_url?: string | null
  category?: string
  deep_link: string
  description?: string | null
  requires_login?: boolean
  enabled?: boolean
  sort_order?: number
  connector_key?: string | null
  data_mode?: string | null
  metrics?: string | null
}

export function adminGetPlatforms() {
  return request.get<ExternalPlatform[]>('/admin/platforms')
}

export function adminCreatePlatform(data: AdminPlatformPayload) {
  return request.post<ExternalPlatform>('/admin/platforms', data)
}

export function adminUpdatePlatform(id: number, data: AdminPlatformPayload) {
  return request.put<ExternalPlatform>(`/admin/platforms/${id}`, data)
}

export function adminDeletePlatform(id: number) {
  return request.delete(`/admin/platforms/${id}`)
}
