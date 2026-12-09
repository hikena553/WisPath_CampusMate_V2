import request from '@/utils/request'

export interface MentorScene {
  id: number
  key: string
  title: string
  description: string | null
  glyph: string
  color: string
  tint: string
  prompt: string
  knowledge_categories: string | null
  enabled: boolean
  sort_order: number
  version: number
  updated_at: string | null
}

export interface MentorPromptVersion {
  id: number
  version: number
  prompt: string
  created_by: number | null
  created_at: string | null
}

export function getMentorScenes() {
  return request.get<MentorScene[]>('/mentor/scenes')
}

export function adminGetMentorScenes() {
  return request.get<MentorScene[]>('/admin/mentor/scenes')
}

export function adminCreateMentorScene(data: Omit<MentorScene, 'id' | 'version' | 'updated_at'>) {
  return request.post<MentorScene>('/admin/mentor/scenes', data)
}

export function adminUpdateMentorScene(id: number, data: Omit<MentorScene, 'id' | 'version' | 'updated_at'>) {
  return request.put<MentorScene>(`/admin/mentor/scenes/${id}`, data)
}

export function adminDeleteMentorScene(id: number) {
  return request.delete(`/admin/mentor/scenes/${id}`)
}

export function adminGetMentorVersions(id: number) {
  return request.get<MentorPromptVersion[]>(`/admin/mentor/scenes/${id}/versions`)
}