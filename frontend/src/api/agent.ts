import { getToken } from '@/utils/token'
import type { UiAction } from '@/utils/uiAction'

/** SSE 末尾回传的会话元信息（见后端 agent_service.chat 的 meta 事件） */
export interface ChatMeta {
  conversation_id: number | null
  title: string | null
  /** 服务端是否已把本轮回复落库；false/缺失时前端可兜底写入 */
  saved: boolean
  /** RAG 引用来源（问答/知识库文档），后端落库后随 meta 回传 */
  citations?: { source_type: string; source_id?: number | null; title: string; score?: number | null; url?: string | null }[]
  /** 本次实际参与的子 Agent code（多 Agent 编排） */
  agents?: string[]
}

export async function sendChatMessage(
  message: string,
  history: { role: string; content: string }[],
  onChunk: (text: string) => void,
  onDone: (full: string) => void,
  onSuggestions: (suggestions: any[]) => void,
  onReasoning: (text: string) => void,
  fileUrl?: string,
  conversationId?: number,
  deepThink?: boolean,
  skipConv?: boolean,
  answerMode?: string,
  onMeta?: (meta: ChatMeta) => void,
  scene?: string,
  onAgent?: (agent: { code: string; name: string }) => void,
  onUiAction?: (action: UiAction) => void,
) {
  const headers: Record<string, string> = { 'Content-Type': 'application/json', 'X-Requested-With': 'XMLHttpRequest' }
  const token = getToken()
  if (token) headers['Authorization'] = `Bearer ${token}`

  const resp = await fetch('/api/agent/chat', {
    method: 'POST',
    headers,
    body: JSON.stringify({ message, history, file_url: fileUrl, conversation_id: conversationId, deep_think: deepThink || false, answer_mode: answerMode || 'normal', skip_conversation: skipConv || false, scene: scene || null }),
  })

  if (!resp.ok) {
    throw new Error(`HTTP ${resp.status}`)
  }

  const reader = resp.body!.getReader()
  const decoder = new TextDecoder()
  let full = ''
  let buffer = ''

  while (true) {
    const { done, value } = await reader.read()
    if (done) break
    buffer += decoder.decode(value, { stream: true })

    // 按 SSE 事件分割（双换行符）
    const events = buffer.split('\n\n')
    buffer = events.pop() || ''  // 保留不完整的事件

    for (const event of events) {
      if (!event.trim()) continue

      const lines = event.split('\n')
      let eventType = 'message'
      let data = ''

      for (const line of lines) {
        if (line.startsWith('event: ')) {
          eventType = line.slice(7)
        } else if (line.startsWith('data: ')) {
          data = line.slice(6)
        }
      }

      if (!data) continue

      try {
        const parsed = JSON.parse(data)
        switch (eventType) {
          case 'reasoning':
            onReasoning(parsed)
            break
          case 'suggestions':
            onSuggestions(parsed)
            break
          case 'meta':
            onMeta?.(parsed as ChatMeta)
            break
          case 'agent':
            onAgent?.(parsed)
            break
          case 'ui_action':
            onUiAction?.(parsed as UiAction)
            break
          default:  // 'content' 或 'message'
            onChunk(parsed)
            full += parsed
        }
      } catch {
        // 兼容旧协议
        if (data.startsWith('__REASONING__:')) {
          onReasoning(data.slice(14))
        } else if (data.startsWith('__SUGGESTIONS__:')) {
          try { onSuggestions(JSON.parse(data.slice(16))) } catch { /* ignore */ }
        } else {
          onChunk(data)
          full += data
        }
      }
    }
  }

  // 处理缓冲区剩余内容
  if (buffer.trim()) {
    const lines = buffer.split('\n')
    let eventType = 'message'
    let data = ''

    for (const line of lines) {
      if (line.startsWith('event: ')) {
        eventType = line.slice(7)
      } else if (line.startsWith('data: ')) {
        data = line.slice(6)
      }
    }

    if (data) {
      try {
        const parsed = JSON.parse(data)
        switch (eventType) {
          case 'reasoning':
            onReasoning(parsed)
            break
          case 'suggestions':
            onSuggestions(parsed)
            break
          case 'meta':
            onMeta?.(parsed as ChatMeta)
            break
          case 'ui_action':
            onUiAction?.(parsed as UiAction)
            break
          default:
            onChunk(parsed)
            full += parsed
        }
      } catch {
        if (data.startsWith('__REASONING__:')) {
          onReasoning(data.slice(14))
        } else if (data.startsWith('__SUGGESTIONS__:')) {
          try { onSuggestions(JSON.parse(data.slice(16))) } catch { /* ignore */ }
        } else {
          onChunk(data)
          full += data
        }
      }
    }
  }

  onDone(full)
}


export interface ProactiveAction {
  trigger: string
  student_id: number
  priority: number
  action_type: string
  title: string
  content: string
  target_role: string
  /** 阶段五：规则编码（与 proactive_actions.rule_code 对齐，供一键代办回执） */
  rule_code?: string
  /** 是否支持一键代办（后端按规则给出） */
  actionable?: boolean
  /** 一键代办按钮文案，如「去处理」「记一笔」 */
  cta_label?: string
}

export interface ProactiveActResult {
  success: boolean
  message: string
  receipt_id?: number | null
  status?: string
  ui_action?: UiAction | null
}

/**
 * 阶段五：主动提醒「一键代办 / 忽略」。
 * 后端按 rule_code 执行对应代办（创建补救任务 / 打开相应页面或弹窗），
 * 并写入 proactive_actions 回执行，返回回执文案与可选的 ui_action。
 */
export async function actProactiveAction(payload: {
  rule_code: string
  title: string
  content?: string
  trigger?: string
  decision?: 'act' | 'dismiss'
}): Promise<ProactiveActResult> {
  const headers: Record<string, string> = {
    'Content-Type': 'application/json',
    'X-Requested-With': 'XMLHttpRequest',
  }
  const token = getToken()
  if (token) headers['Authorization'] = `Bearer ${token}`
  try {
    const resp = await fetch('/api/agent-actions/proactive/act', {
      method: 'POST',
      headers,
      body: JSON.stringify(payload),
    })
    if (resp.ok) {
      return (await resp.json()) as ProactiveActResult
    }
    return { success: false, message: `操作失败（HTTP ${resp.status}）` }
  } catch (e) {
    console.error('主动提醒代办失败', e)
    return { success: false, message: '网络异常，请稍后再试' }
  }
}

/** 主动发现完整载荷：动作列表 + （服务端命中缓存时的）LLM 洞察 */
export interface ProactiveFeed {
  actions: ProactiveAction[]
  insight: string | null
}

/**
 * 拉取主动发现完整载荷。
 * 后端只回规则文案以保证首屏速度；insight 仅在服务端 30 分钟缓存命中时非空，
 * 未命中时前端再调 fetchProactiveInsight() 在后台补一句个性化洞察。
 */
export async function fetchProactiveFeed(studentId?: number): Promise<ProactiveFeed> {
  const headers: Record<string, string> = {}
  const token = getToken()
  if (token) headers['Authorization'] = `Bearer ${token}`
  const url = studentId != null ? `/api/agent/proactive?student_id=${studentId}` : '/api/agent/proactive'
  try {
    const resp = await fetch(url, { headers })
    if (resp.ok) {
      const data = await resp.json()
      return { actions: data.actions || [], insight: data.insight ?? null }
    }
  } catch (e) {
    console.error('获取主动发现动作失败', e)
  }
  return { actions: [], insight: null }
}

/** AI 主动发现驾驶舱：拉取当前角色相关的主动触达动作 */
export async function fetchProactiveActions(studentId?: number): Promise<ProactiveAction[]> {
  return (await fetchProactiveFeed(studentId)).actions
}

/**
 * AI 主动发现：LLM 个性化洞察。
 * 服务端按「学生 + 动作指纹」缓存 30 分钟；未配置 LLM / 超时 / 异常均返回 null，
 * 前端保持规则文案即可（调用方不得阻塞卡片渲染）。
 */
export async function fetchProactiveInsight(): Promise<string | null> {
  const headers: Record<string, string> = {}
  const token = getToken()
  if (token) headers['Authorization'] = `Bearer ${token}`
  try {
    const resp = await fetch('/api/agent/proactive/insight', { headers })
    if (resp.ok) {
      const data = await resp.json()
      return data.insight ?? null
    }
  } catch (e) {
    console.error('获取 AI 洞察失败', e)
  }
  return null
}


// ---------- AI 今日报告（心情 / 任务 / 积累 / 天气 + 运势）----------

export interface ReportWeather {
  city: string
  temp: number
  feels: number
  desc: string
  emoji: string
  high: number
  low: number
  rain: number
}

export interface ReportMood {
  from: 'today' | 'last_night' | 'none'
  emotion?: string
  label: string
  emoji: string
  score: number
  at: string
  color: string
}

export interface ReportFortune {
  level: string
  score: number
  keyword: string
  summary: string
  lucky_color: string
  lucky_time: string
}

export interface ReportSection {
  key: 'mood' | 'task' | 'achievement' | 'weather' | string
  title: string
  items: string[]
}

export interface DailyReport {
  date: string
  greeting: string
  weather: ReportWeather | null
  mood: ReportMood
  fortune: ReportFortune
  sections: ReportSection[]
  suggestions: (Pick<ProactiveAction, 'trigger' | 'priority' | 'title' | 'content'> & { when?: string })[]
  generated_at: string
}

/** 拉取 AI 今日报告；后端已做规则兜底，失败时返回 null 由页面显示空态 */
export async function fetchDailyReport(): Promise<DailyReport | null> {
  const headers: Record<string, string> = {}
  const token = getToken()
  if (token) headers['Authorization'] = `Bearer ${token}`
  try {
    const resp = await fetch('/api/agent/daily-report', { headers })
    if (resp.ok) return (await resp.json()) as DailyReport
  } catch (e) {
    console.error('获取今日报告失败', e)
  }
  return null
}


export async function fetchRecommendations(): Promise<string[]> {
  const headers: Record<string, string> = {}
  const token = getToken()
  if (token) headers['Authorization'] = `Bearer ${token}`

  try {
    const resp = await fetch('/api/agent/recommendations', { headers })
    if (resp.ok) {
      const data = await resp.json()
      return data.recommendations || []
    }
  } catch (e) {
    console.error('获取推荐失败', e)
  }
  return []
}
