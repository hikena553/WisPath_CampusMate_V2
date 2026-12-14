import type { PsychDetail } from '@/api/carePsychology'

export type DisposalType = '谈话' | '约谈家长' | '转介心理咨询' | '其他'

export interface DisposalInput {
  alertId: number
  level: string
  summary: string
  keywords?: string | null
  createdAt?: string | null
  studentName: string
  detail?: PsychDetail | null
}

export interface DisposalSuggestion {
  urgency: string
  interventionType: DisposalType
  steps: string[]
  followUpDate: string
  message: string
  basis: string[]
  overdue: boolean
  waitedHours: number | null
  levelLabel: string
}

const LEVEL_LABEL: Record<string, string> = {
  severe: '严重',
  moderate: '中度',
  mild: '轻度',
  normal: '正常',
}

function pad(value: number) {
  return String(value).padStart(2, '0')
}

function localDate(date: Date) {
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`
}

function addDays(days: number) {
  const date = new Date()
  date.setDate(date.getDate() + days)
  return localDate(date)
}

function splitKeywords(raw?: string | null) {
  if (!raw) return []
  return raw
    .split(/[,，、;\s]+/)
    .map((item) => item.trim())
    .filter((item) => item && !item.startsWith('proactive:'))
    .slice(0, 6)
}

function hoursSince(createdAt?: string | null) {
  if (!createdAt) return null
  const time = new Date(createdAt.replace(' ', 'T')).getTime()
  if (Number.isNaN(time)) return null
  return Math.max(0, Math.round((Date.now() - time) / 3600000))
}

function buildMessage(level: string, name: string, family: boolean, sleep: boolean) {
  const who = name ? `${name}，` : ''
  if (level === 'severe') {
    return `${who}老师注意到你最近状态很不好，先想确认一下你现在是否安全。方便的时候回我一下，我们一起想办法，不用一个人扛。`
  }
  if (level === 'moderate') {
    return `${who}老师看到你最近压力有点大，想找时间和你聊聊。不是批评，也不是考核，只是想听听你遇到的事，看看学校能帮你做点什么。`
  }
  if (family) {
    return `${who}老师感觉你最近可能有些烦心事。如果愿意，可以回我一句，我们一起看看怎么把这段难熬的时间过好。`
  }
  if (sleep) {
    return `${who}老师注意到你最近可能休息得不太好，想关心一下。最近睡得怎么样？有空回我一句就好。`
  }
  return `${who}老师注意到你最近可能有点累，想关心一下你的近况。最近睡得怎么样、学习上有没有卡住的地方？`
}

/**
 * 本地规则引擎：结合预警等级、触发词、等待时长、画像、打卡与历史干预，
 * 生成可执行的处置建议。LLM 不可用时仍能稳定给出建议。
 */
export function buildDisposalSuggestion(input: DisposalInput): DisposalSuggestion {
  const level = ['severe', 'moderate', 'mild', 'normal'].includes(input.level)
    ? input.level
    : 'mild'
  const keywords = splitKeywords(input.keywords)
  const text = `${input.summary} ${keywords.join(' ')}`
  const family = /家长|父母|家庭|争吵|冲突|监护人/.test(text)
  const sleep = /失眠|睡不着|睡眠|熬夜|心慌|惊醒/.test(text)
  const waitedHours = hoursSince(input.createdAt)
  const limit = level === 'severe' ? 2 : level === 'moderate' ? 24 : level === 'mild' ? 72 : 168
  const overdue = waitedHours !== null && waitedHours > limit

  let interventionType: DisposalType = '谈话'
  if (level === 'severe') interventionType = '转介心理咨询'
  else if (family) interventionType = '约谈家长'
  else if (sleep) interventionType = '转介心理咨询'

  let steps: string[]
  if (level === 'severe') {
    steps = [
      '立即联系学生本人，确认当下人身安全与所在位置',
      '同步通知辅导员与学院，必要时联系家长或学校保卫处',
      '转介学校心理咨询中心，约定 24 小时内面谈',
      '1 天后随访，确认睡眠、情绪与支持系统',
    ]
  } else if (level === 'moderate') {
    steps = [
      '24 小时内约谈学生，围绕预警摘要中的具体压力源展开',
      '评估睡眠、饮食、学业压力与家庭支持情况',
      family ? '与家长沟通，了解家庭互动并约定配合方式' : '与辅导员同步情况，明确重点关注周期',
      '3 天后随访，观察情绪与作息变化',
    ]
  } else {
    steps = [
      '72 小时内安排一次谈话，了解近期情绪、睡眠与学习状态',
      '给出可执行的调节建议：作息、运动、求助渠道',
      sleep ? '如睡眠持续受影响，建议转介心理咨询' : '一周内保持一次简短问候',
      '7 天后随访，确认状态是否回升',
    ]
  }

  const basis = [
    `预警等级：${LEVEL_LABEL[level] || level}`,
    `触发词：${keywords.length ? keywords.join('、') : '未记录'}`,
    waitedHours !== null ? `已等待：${waitedHours} 小时` : '预警时间：未知',
  ]

  const detail = input.detail
  if (detail) {
    basis.push(`综合风险：${detail.risk.score} 分`)
    basis.push(`本月打卡：${detail.checkins.length} 次`)
    const lastEmotion = detail.emotions[detail.emotions.length - 1]
    if (lastEmotion) basis.push(`最近情绪：${lastEmotion.label}`)
    const current = detail.alerts.find((item) => item.id === input.alertId)
    if (current?.interventions.length) {
      basis.push(`历史干预：${current.interventions.length} 次`)
      if (level !== 'severe') {
        interventionType = family ? '约谈家长' : '转介心理咨询'
        steps[steps.length - 2] = '此前干预后仍未闭环，本次建议升级处置方式'
      }
    }
    const unresolved = detail.alerts.filter((item) => !item.resolved).length
    if (unresolved > 1) basis.push(`未闭环预警：${unresolved} 条`)
  }

  return {
    urgency: overdue
      ? '已超时，立即处置'
      : level === 'severe'
        ? '2 小时内'
        : level === 'moderate'
          ? '24 小时内'
          : level === 'mild'
            ? '72 小时内'
            : '本周内',
    interventionType,
    steps,
    followUpDate: addDays(level === 'severe' ? 1 : level === 'moderate' ? 3 : 7),
    message: buildMessage(level, input.studentName, family, sleep),
    basis: basis.slice(0, 6),
    overdue,
    waitedHours,
    levelLabel: LEVEL_LABEL[level] || level,
  }
}