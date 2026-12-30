import request from '@/utils/request'

export interface WorkflowPlatformRef {
  id: number
  name: string
  category: string
  deep_link: string
  reason: string
}

export interface WorkflowNode {
  task_id: number
  plan_id: number
  stage_id: number | null
  title: string
  description: string | null
  status: string
  priority: string
  order_index: number
  estimated_minutes: number
  tags: string | null
  kind: string
  platform_id: number | null
  platform_name: string | null
  metric: string
  target_value: number | null
  current_value: number
  progress_pct: number
  checked_today: boolean
  pos_x: number
  pos_y: number
  parent_id: number | null
  recommended_platforms: WorkflowPlatformRef[]
}

export interface WorkflowEdge {
  from_task_id: number
  to_task_id: number
}

export interface WorkflowRoot {
  plan_id: number
  title: string
  objective: string | null
  done_rate: number
  task_total: number
  task_done: number
  pos_x: number
  pos_y: number
}

export interface WorkflowStats {
  node_count: number
  edge_count: number
  done: number
  doing: number
  todo: number
  pending: number
}

export interface WorkflowGraph {
  plan: WorkflowRoot
  root: WorkflowRoot
  nodes: WorkflowNode[]
  edges: WorkflowEdge[]
  stats: WorkflowStats
}

export function getWorkflow(planId: number) {
  return request.get<WorkflowGraph>('/plan/workflow', { params: { plan_id: planId } })
}

export function saveWorkflowNodes(planId: number, nodes: { task_id: number; pos_x: number; pos_y: number; parent_id?: number | null }[]) {
  return request.post<{ saved: number; plan_id: number }>('/plan/workflow/nodes', { plan_id: planId, nodes })
}

export function saveWorkflowEdges(planId: number, edges: WorkflowEdge[]) {
  return request.post<{ saved: number; plan_id: number }>('/plan/workflow/edges', { plan_id: planId, edges })
}

export function adjustWorkflowProgress(planId: number, progressPct: number) {
  return request.post<{ plan_id: number; task_total: number; task_done: number; done_rate: number }>(
    '/plan/workflow/progress', { plan_id: planId, progress_pct: progressPct },
  )
}
