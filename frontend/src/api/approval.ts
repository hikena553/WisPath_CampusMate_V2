import request from '@/utils/request'

export interface ApprovalItem {
  kind: 'leave' | 'ticket' | 'material'
  id: number
  title: string
  applicant_id: number
  applicant_name: string
  status: string
  created_at: string
  detail?: string
}

export interface ApprovalByKind {
  label: string
  count: number
  pending: number
}

export interface ApprovalStats {
  /** 全量口径（兼容旧字段） */
  total: number
  pending: number
  approved: number
  rejected: number
  /** 近 N 天口径：提交量 / 通过量 / 驳回量 */
  submitted: number
  /** 已受理（工单处理中） */
  accepted: number
  approved_window: number
  rejected_window: number
  by_kind: Record<string, ApprovalByKind>
  trend: Array<{ day: string; count: number }>
}

// 教师/管理员：聚合待审（按 kind/status/student_id 过滤）
export function getApprovalPending(params?: { status?: string; kind?: string; student_id?: number }) {
  return request.get<ApprovalItem[]>('/approval/pending', { params })
}

// 统一审核
export function reviewApproval(kind: string, id: number, action: 'approve' | 'reject', reject_reason?: string) {
  return request.post(`/approval/${kind}/${id}/review`, { action, reject_reason })
}

// 数据统计
export function getApprovalStats(days = 30, studentId?: number) {
  const params: Record<string, unknown> = { days }
  if (studentId != null) params.student_id = studentId
  return request.get<ApprovalStats>('/approval/stats', { params })
}

export const APPROVAL_KIND_LABEL: Record<string, string> = {
  leave: '请假申请',
  ticket: '办事工单',
  material: '材料档案',
  schedule: '调课增课',
}

export interface ApprovalFlowNode {
  id?: number
  seq: number
  name: string
  approver_type: 'tutor' | 'admin' | 'teacher' | 'role' | 'user'
  approver_id?: number | null
  approver_role?: string | null
  mode: 'any' | 'all'
  /** 画布坐标（px），仅用于管理端可视化编辑 */
  pos_x?: number | null
  pos_y?: number | null
}

export interface ApprovalFlow {
  id: number
  business_type: string
  name: string
  enabled: boolean
  nodes: ApprovalFlowNode[]
}

// 管理端：四类业务的审批流程（未配置的类型不返回，由页面补默认行）
export function getApprovalFlows() {
  return request.get<ApprovalFlow[]>('/approval/flows')
}

// 管理端：保存某类业务的审批节点
export function saveApprovalFlow(
  businessType: string,
  payload: { name: string; enabled: boolean; nodes: ApprovalFlowNode[] },
) {
  return request.put(`/approval/flows/${businessType}`, payload)
}