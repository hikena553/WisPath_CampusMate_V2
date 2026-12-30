/**
 * 智能体「接管 UI」前端执行器（阶段五）。
 *
 * 后端 SSE `event: ui_action` 下发的是「提议」，ChatPanel 弹出确认条，
 * 学生点击「允许」后才由这里执行。所有 target 均为后端白名单校验过的值，
 * 这里再做一层防御：未知 target 一律拒绝并提示。
 */
import type { Router } from 'vue-router'
import { ref } from 'vue'

export type UiActionType = 'navigate' | 'open_dialog' | 'prefill_form'

export interface UiAction {
  id?: string
  type: UiActionType
  target: string
  label: string
  reason?: string
  payload?: Record<string, string | number | boolean>
}

/** AI 对话预填：跨页面传递一句待发送的问题，ChatPanel 挂载后消费 */
export const pendingChatPrefill = ref('')

function queryOf(payload?: Record<string, string | number | boolean>): Record<string, string> {
  const out: Record<string, string> = {}
  for (const [k, v] of Object.entries(payload || {})) {
    if (v === null || v === undefined) continue
    out[k] = String(v)
  }
  return out
}

/**
 * 执行一条已确认的 ui_action。
 * 返回 true 表示已处理（跳转/预填），false 表示 target 非法（调用方提示）。
 */
export function executeUiAction(router: Router, action: UiAction): boolean {
  const payload = action.payload || {}
  const q = queryOf(payload)

  if (action.type === 'navigate') {
    // 学习计划走既有 tab 路由
    if (action.target === '/student/plan') {
      void router.push({ path: '/student/schedule', query: { ...q, tab: 'plan' } })
      return true
    }
    void router.push({ path: action.target, query: q })
    return true
  }

  if (action.type === 'open_dialog' || action.type === 'prefill_form') {
    if (action.target === 'job-application') {
      // 成长档案 → 求职中心 → 我的投递，由页面消费 dialog / prefill_* 参数打开投递弹窗
      const query: Record<string, string> = { tab: 'applications', dialog: 'job-application' }
      for (const [k, v] of Object.entries(q)) query[`prefill_${k}`] = v
      void router.push({ path: '/student/growth', query })
      return true
    }
    if (action.target === 'resume-export') {
      void router.push({ path: '/student/growth', query: { tab: 'resume', dialog: 'resume-export' } })
      return true
    }
    if (action.target === 'emotion-shredder') {
      // 今天页内置情绪回收站弹窗（桌面 / 移动端同一入口）
      void router.push({ path: '/student/today', query: { dialog: 'emotion-shredder' } })
      return true
    }
    if (action.target === 'ai-chat') {
      const question = typeof payload.q === 'string' ? payload.q : ''
      if (question) pendingChatPrefill.value = question
      if (router.currentRoute.value.path !== '/student/ai') {
        void router.push('/student/ai')
      }
      return true
    }
  }
  return false
}
