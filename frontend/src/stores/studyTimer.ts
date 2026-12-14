import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import type { StudyMode } from '@/api/studyRoom'

const STORAGE_KEY = 'study_timer_state_v1'
export type TimerMode = StudyMode | 'free'

interface PersistedTimer {
  mode: TimerMode
  plannedSeconds: number
  elapsedBase: number
  running: boolean
  runStartedAt: number
  sessionStartedAt: number | null
  title: string
  tag: string
  taskId: number | null
  planId: number | null
  strict: boolean
  interrupted: boolean
  lastTickAt: number
}

/**
 * 自习室全局计时：离开自习室 tab 继续走，刷新页面按 lastTickAt 校正，
 * 不把页面关闭期间的时间补算进来。
 */
export const useStudyTimerStore = defineStore('studyTimer', () => {
  const mode = ref<TimerMode>('focus')
  const plannedSeconds = ref(25 * 60)
  const elapsedBase = ref(0)
  const running = ref(false)
  const runStartedAt = ref(0)
  const sessionStartedAt = ref<number | null>(null)
  const title = ref('')
  const tag = ref('')
  const taskId = ref<number | null>(null)
  const planId = ref<number | null>(null)
  const strict = ref(false)
  const interrupted = ref(false)
  const lastTickAt = ref(0)
  const now = ref(Date.now())

  let ticker: number | null = null
  let hydrated = false

  const cap = computed(() =>
    mode.value === 'free' ? Number.POSITIVE_INFINITY : plannedSeconds.value,
  )
  const elapsed = computed(() => {
    const extra = running.value ? Math.max(0, (now.value - runStartedAt.value) / 1000) : 0
    return Math.min(cap.value, Math.max(0, elapsedBase.value + extra))
  })
  const remaining = computed(() => Math.max(0, plannedSeconds.value - elapsed.value))
  const progressRatio = computed(() =>
    plannedSeconds.value > 0 ? Math.min(1, elapsed.value / plannedSeconds.value) : 0,
  )
  const miniVisible = computed(() => running.value || elapsedBase.value > 0)

  function ensureTicker() {
    if (ticker || typeof window === 'undefined') return
    ticker = window.setInterval(() => {
      now.value = Date.now()
      if (running.value) lastTickAt.value = now.value
    }, 500)
  }

  function persist() {
    if (typeof localStorage === 'undefined') return
    const data: PersistedTimer = {
      mode: mode.value,
      plannedSeconds: plannedSeconds.value,
      elapsedBase: elapsedBase.value,
      running: running.value,
      runStartedAt: runStartedAt.value,
      sessionStartedAt: sessionStartedAt.value,
      title: title.value,
      tag: tag.value,
      taskId: taskId.value,
      planId: planId.value,
      strict: strict.value,
      interrupted: interrupted.value,
      lastTickAt: lastTickAt.value || Date.now(),
    }
    localStorage.setItem(STORAGE_KEY, JSON.stringify(data))
  }

  function hydrate() {
    if (hydrated) return
    hydrated = true
    ensureTicker()
    if (typeof localStorage === 'undefined') return
    try {
      const raw = localStorage.getItem(STORAGE_KEY)
      if (!raw) return
      const data = JSON.parse(raw) as PersistedTimer
      mode.value = data.mode || 'focus'
      plannedSeconds.value = data.plannedSeconds || 25 * 60
      elapsedBase.value = data.elapsedBase || 0
      sessionStartedAt.value = data.sessionStartedAt || null
      title.value = data.title || ''
      tag.value = data.tag || ''
      taskId.value = data.taskId ?? null
      planId.value = data.planId ?? null
      strict.value = !!data.strict
      interrupted.value = !!data.interrupted
      if (data.running) {
        // 只补到最后一个 tick，页面关闭/刷新期间不计入
        const last = data.lastTickAt || data.runStartedAt || Date.now()
        elapsedBase.value += Math.max(0, (last - (data.runStartedAt || last)) / 1000)
        if (strict.value) interrupted.value = true
        running.value = false
      }
      runStartedAt.value = 0
      lastTickAt.value = Date.now()
    } catch {
      // 损坏的本地状态直接忽略
    }
  }

  function start() {
    if (running.value) return
    ensureTicker()
    if (sessionStartedAt.value == null) sessionStartedAt.value = Date.now()
    runStartedAt.value = Date.now()
    lastTickAt.value = runStartedAt.value
    now.value = runStartedAt.value
    running.value = true
    persist()
  }

  function pause() {
    if (!running.value) return
    elapsedBase.value += Math.max(0, (Date.now() - runStartedAt.value) / 1000)
    running.value = false
    runStartedAt.value = 0
    lastTickAt.value = Date.now()
    persist()
  }

  function markInterrupted() {
    if (strict.value) interrupted.value = true
    pause()
  }

  function reset() {
    running.value = false
    elapsedBase.value = 0
    runStartedAt.value = 0
    sessionStartedAt.value = null
    interrupted.value = false
    lastTickAt.value = Date.now()
    persist()
  }

  function setMode(next: TimerMode, minutes?: number) {
    reset()
    mode.value = next
    if (minutes) plannedSeconds.value = minutes * 60
    title.value = ''
    tag.value = ''
    taskId.value = null
    planId.value = null
    strict.value = false
    persist()
  }

  function setPlannedMinutes(minutes: number) {
    plannedSeconds.value = Math.max(60, Math.min(12 * 60, Math.round(minutes) * 60))
    if (!running.value) elapsedBase.value = Math.min(elapsedBase.value, plannedSeconds.value)
    persist()
  }

  function setContext(payload: { title?: string; tag?: string; taskId?: number | null; planId?: number | null }) {
    if (payload.title !== undefined) title.value = payload.title
    if (payload.tag !== undefined) tag.value = payload.tag
    if (payload.taskId !== undefined) taskId.value = payload.taskId
    if (payload.planId !== undefined) planId.value = payload.planId
    persist()
  }

  function setStrict(value: boolean) {
    strict.value = value
    if (!value) interrupted.value = false
    persist()
  }

  /** 结束当前计时，返回待保存的会话快照；不自动清空状态，由调用方决定保存后 reset。 */
  function finish() {
    const seconds = elapsed.value
    const actualMinutes = Math.max(1, Math.round(seconds / 60))
    const started = sessionStartedAt.value || Date.now() - seconds * 1000
    const snapshot = {
      mode: mode.value,
      plannedMinutes: Math.max(1, Math.round(plannedSeconds.value / 60)),
      actualMinutes,
      completed: mode.value === 'free' ? true : seconds >= plannedSeconds.value * 0.98,
      interrupted: interrupted.value,
      strict: strict.value,
      startedAt: new Date(started).toISOString(),
      endedAt: new Date().toISOString(),
      title: title.value,
      tag: tag.value,
      taskId: taskId.value,
      planId: planId.value,
    }
    pause()
    return snapshot
  }

  hydrate()

  return {
    mode,
    plannedSeconds,
    elapsedBase,
    running,
    sessionStartedAt,
    title,
    tag,
    taskId,
    planId,
    strict,
    interrupted,
    elapsed,
    remaining,
    progressRatio,
    miniVisible,
    hydrate,
    start,
    pause,
    reset,
    finish,
    markInterrupted,
    setMode,
    setPlannedMinutes,
    setContext,
    setStrict,
  }
})
