<template>
  <div class="study-room-v2">
    <section class="sr-main">
      <header class="sr-head">
        <div>
          <span class="sr-kicker">FOCUS</span>
          <h2>专注自习室</h2>
          <p>番茄钟、白噪音与严格模式；离开页面也会继续计时。</p>
        </div>
        <div class="sr-head-stats">
          <span>今日 <b>{{ overview.today.focus_minutes }}</b> 分钟</span>
          <span>本周 <b>{{ overview.week.focus_minutes }}</b> 分钟</span>
        </div>
      </header>

      <div class="sr-modes" role="tablist" aria-label="计时模式">
        <button
          v-for="m in MODES" :key="m.key"
          type="button" role="tab" :aria-selected="mode === m.key"
          class="sr-mode" :class="{ 'is-active': mode === m.key }"
          @click="switchMode(m.key)"
        >{{ m.label }}</button>
      </div>

      <div class="sr-body">
        <div class="sr-timer">
          <svg viewBox="0 0 220 220" class="sr-ring" aria-hidden="true">
            <circle class="sr-ring-track" cx="110" cy="110" r="92" />
            <circle
              class="sr-ring-progress" cx="110" cy="110" r="92"
              :stroke-dasharray="RING_C" :stroke-dashoffset="dashOffset"
              transform="rotate(-90 110 110)"
            />
          </svg>
          <div class="sr-time">
            <b>{{ clockText }}</b>
            <span>{{ stateLabel }}</span>
            <small v-if="title.trim()">{{ title }}</small>
          </div>
        </div>

        <div class="sr-controls">
          <div v-if="mode !== 'free'" class="sr-duration">
            <span>时长</span>
            <button type="button" :disabled="durationLocked" @click="adjustDuration(-5)">−</button>
            <input
              v-model.number="durationMinutes" type="number" min="1" max="180"
              inputmode="numeric" aria-label="计时时长（分钟）" :disabled="durationLocked"
            />
            <button type="button" :disabled="durationLocked" @click="adjustDuration(5)">+</button>
            <em>分钟</em>
          </div>
          <p v-else class="sr-free-hint">自由计时 · 结束时按实际时长记录</p>

          <div class="sr-task-field">
            <el-icon :size="15"><EditPen /></el-icon>
            <input v-model="title" maxlength="60" :disabled="running" placeholder="这次专注学什么？" />
          </div>

          <div v-if="todayPlanTasks.length" class="sr-chips">
            <span class="sr-chips-label">今日任务</span>
            <button
              v-for="t in todayPlanTasks" :key="t.task_id ?? t.title"
              type="button" class="sr-chip" :class="{ 'is-on': title === t.title }"
              :disabled="running" @click="pickTask(t)"
            >
              {{ t.title }}
              <em v-if="t.estimated_minutes">{{ t.estimated_minutes }}′</em>
            </button>
          </div>

          <div class="sr-extra-row">
            <div class="sr-tag-field">
              <el-icon :size="14"><CollectionTag /></el-icon>
              <input v-model="tag" maxlength="50" :disabled="running" placeholder="标签：数学 / 英语 / 算法" />
            </div>
            <label class="sr-strict" :class="{ 'is-on': strict }">
              <input v-model="strict" type="checkbox" :disabled="running" />
              <el-icon :size="14"><Lock /></el-icon>
              严格模式
            </label>
          </div>
          <p v-if="strict" class="sr-strict-hint">严格模式下离开页面会中断本次专注并标记。</p>

          <div class="sr-sound">
            <button type="button" class="sr-sound-btn" :class="{ 'is-on': noiseOn }" @click="toggleNoise">
              <el-icon :size="14"><Headset /></el-icon>
              {{ noiseOn ? '关闭白噪音' : '开启白噪音' }}
            </button>
            <template v-if="noiseOn">
              <button
                v-for="s in SOUNDS" :key="s.key" type="button"
                class="sr-sound-chip" :class="{ 'is-on': noiseKind === s.key }"
                @click="setNoise(s.key)"
              >{{ s.label }}</button>
            </template>
          </div>

          <div class="sr-actions">
            <button v-if="!running" type="button" class="sr-btn is-primary" :disabled="!canStart" @click="startOrResume">
              {{ startLabel }}
            </button>
            <button v-else type="button" class="sr-btn" @click="pause">暂停</button>
            <button v-if="running || elapsed > 0" type="button" class="sr-btn is-ghost" @click="finishEarly">结束</button>
            <button v-if="!running && elapsed > 0" type="button" class="sr-btn is-ghost" @click="resetTimer">重置</button>
          </div>
          <p class="sr-hint">专注结束后自动进入短休；自由模式按实际时长记录。</p>
        </div>
      </div>
    </section>

    <aside class="sr-side">
      <section class="sr-card">
        <div class="sr-card-head">
          <h3>今日专注</h3>
          <span>{{ overview.today.session_count }} 次 · {{ fmtDuration(overview.today.focus_minutes) }}</span>
        </div>
        <ul v-if="todaySessions.length" class="sr-list">
          <li v-for="s in todaySessions" :key="s.id" class="sr-row">
            <span class="sr-row-ico"><el-icon :size="14"><Timer /></el-icon></span>
            <span class="sr-row-main">
              <b>{{ s.task_title || '专注学习' }}</b>
              <small>{{ timeRange(s) }}<template v-if="s.tag"> · {{ s.tag }}</template><template v-if="s.source === 'external'"> · 外部补录</template></small>
            </span>
            <span class="sr-row-min">{{ s.actual_minutes }}′</span>
          </li>
        </ul>
        <p v-else class="sr-empty">今天还没有专注记录，完成一个番茄钟就会出现在这里。</p>
      </section>

      <section class="sr-card">
        <div class="sr-card-head">
          <h3>本周节奏</h3>
          <span>{{ overview.week.session_count }} 次 · {{ fmtDuration(overview.week.focus_minutes) }}</span>
        </div>
        <div class="sr-bars">
          <div v-for="d in chartDays" :key="d.key" class="sr-bar-col" :title="`${d.month}月${d.day}日 · ${d.minutes} 分钟`">
            <span class="sr-bar-track">
              <span class="sr-bar" :class="{ 'is-today': d.isToday }" :style="{ height: d.height + 'px' }"></span>
            </span>
            <span class="sr-bar-lb" :class="{ 'is-today': d.isToday }">{{ d.day }}</span>
          </div>
        </div>
        <p class="sr-card-foot">近两周共 {{ fmtDuration(rangeMinutes) }}；外部平台补录 {{ overview.week.external_minutes }} 分钟</p>
      </section>

      <section class="sr-card">
        <div class="sr-card-head">
          <h3>历史记录</h3>
          <span>近 30 天</span>
        </div>
        <div v-if="historyGroups.length" class="sr-groups">
          <div v-for="g in historyGroups" :key="g.date" class="sr-group">
            <div class="sr-group-head"><span>{{ g.label }}</span><span>{{ fmtDuration(g.minutes) }}</span></div>
            <ul class="sr-list">
              <li v-for="s in g.sessions" :key="s.id" class="sr-row">
                <span class="sr-row-main">
                  <b>{{ s.task_title || '专注学习' }}</b>
                  <small>{{ timeRange(s) }}<template v-if="!s.completed"> · 提前结束</template><template v-if="s.tag"> · {{ s.tag }}</template></small>
                </span>
                <span class="sr-row-min">{{ s.actual_minutes }}′</span>
              </li>
            </ul>
          </div>
        </div>
        <p v-else class="sr-empty">还没有历史专注记录。</p>
      </section>
    </aside>

    <!-- 专注锁屏：桌面端点「开始专注」即全屏锁定，计时在背后继续走。
         只能长按 3 秒结束，避免开始后随手切走。 -->
    <Transition name="fl-fade">
      <div
        v-if="locked && !isMobile"
        class="fl-lock"
        role="dialog" aria-modal="true" aria-label="专注锁屏"
        @wheel.prevent.stop @touchmove.prevent
      >
        <div class="fl-glow" aria-hidden="true"></div>

        <header class="fl-top">
          <span class="fl-badge"><el-icon :size="13"><Lock /></el-icon>屏幕已锁定</span>
          <span class="fl-wall">{{ lockWallClock }}</span>
        </header>

        <div class="fl-core">
          <div class="fl-ring-wrap">
            <svg viewBox="0 0 240 240" class="fl-ring" aria-hidden="true">
              <circle class="fl-ring-track" cx="120" cy="120" r="104" />
              <circle
                v-if="!lockDone"
                class="fl-ring-fg" cx="120" cy="120" r="104"
                :stroke-dasharray="LOCK_C" :stroke-dashoffset="lockDash"
                transform="rotate(-90 120 120)"
              />
              <circle v-else class="fl-ring-fg is-done" cx="120" cy="120" r="104" />
            </svg>
            <div class="fl-clock">
              <b>{{ lockDone ? '完成' : clockText }}</b>
              <span>{{ lockDone ? `${lockDoneMinutes} 分钟` : '剩余' }}</span>
            </div>
          </div>

          <p class="fl-task">{{ title.trim() || '专注学习' }}</p>
          <div class="fl-meta">
            <span v-if="tag" class="fl-chip">{{ tag }}</span>
            <span v-if="strict" class="fl-chip is-strict"><el-icon :size="12"><Lock /></el-icon>严格模式</span>
          </div>
        </div>

        <footer class="fl-foot">
          <template v-if="lockDone">
            <p class="fl-done">本次专注完成，已记录 {{ lockDoneMinutes }} 分钟</p>
            <div class="fl-done-actions">
              <button type="button" class="fl-btn is-primary" @click="startBreakAndUnlock">开始 5 分钟休息</button>
              <button type="button" class="fl-btn" @click="exitLock">结束锁屏</button>
            </div>
          </template>
          <template v-else>
            <p class="fl-hint">{{ strict ? '严格模式：切换页面会中断本次专注' : '计时进行中，屏幕保持常亮' }}</p>
            <button
              type="button" class="fl-exit" :class="{ 'is-holding': holdProgress > 0 }"
              @pointerdown.prevent="beginHold" @pointerup="cancelHold"
              @pointerleave="cancelHold" @pointercancel="cancelHold"
            >
              <span class="fl-exit-fill" :style="{ width: holdProgress + '%' }"></span>
              <span class="fl-exit-label"><el-icon :size="13"><Unlock /></el-icon>按住 3 秒结束专注</span>
            </button>
          </template>
        </footer>
      </div>
    </Transition>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { storeToRefs } from 'pinia'
import { onBeforeRouteLeave } from 'vue-router'
import { ElMessage, ElNotification } from 'element-plus'
import { CollectionTag, EditPen, Headset, Lock, Timer, Unlock } from '@element-plus/icons-vue'
import { getToday, type TodayTask } from '@/api/plan'
import { createStudySession, getStudyOverview, type StudySession, type StudyOverview } from '@/api/studyRoom'
import { actionConfirm } from '@/composables/useActionSheet'
import { useResponsive } from '@/composables/useResponsive'
import { useStudyTimerStore, type TimerMode } from '@/stores/studyTimer'

const MODES: { key: TimerMode; label: string; minutes: number }[] = [
  { key: 'free', label: '自由', minutes: 0 },
  { key: 'focus', label: '专注', minutes: 25 },
  { key: 'short_break', label: '短休', minutes: 5 },
  { key: 'long_break', label: '长休', minutes: 15 },
]
const SOUNDS = [
  { key: 'white' as const, label: '白噪音' },
  { key: 'rain' as const, label: '雨声' },
  { key: 'cafe' as const, label: '咖啡厅' },
]

const RING_C = 2 * Math.PI * 92
const timerStore = useStudyTimerStore()
const { isMobile } = useResponsive()
const {
  mode, plannedSeconds, running, title, tag, strict, elapsed, remaining, progressRatio,
} = storeToRefs(timerStore)

const overview = ref<StudyOverview>({
  today: { date: '', focus_minutes: 0, session_count: 0 },
  week: { focus_minutes: 0, session_count: 0, completed_count: 0, external_minutes: 0 },
  days: [],
  sessions: [],
})
const todayPlanTasks = ref<TodayTask[]>([])
const completing = ref(false)

const durationMinutes = computed({
  get: () => Math.round(plannedSeconds.value / 60),
  set: (value: number) => timerStore.setPlannedMinutes(Number(value) || 1),
})
const durationLocked = computed(() => running.value || elapsed.value > 0)
const canStart = computed(() => mode.value === 'free' || remaining.value > 0)
const dashOffset = computed(() => RING_C * (1 - progressRatio.value))

const clockText = computed(() => {
  if (mode.value === 'free') {
    const total = Math.floor(elapsed.value)
    const h = Math.floor(total / 3600)
    const m = Math.floor((total % 3600) / 60)
    const s = total % 60
    return h > 0
      ? `${h}:${String(m).padStart(2, '0')}:${String(s).padStart(2, '0')}`
      : `${String(m).padStart(2, '0')}:${String(s).padStart(2, '0')}`
  }
  const s = Math.ceil(remaining.value)
  return `${String(Math.floor(s / 60)).padStart(2, '0')}:${String(s % 60).padStart(2, '0')}`
})
const stateLabel = computed(() => {
  if (running.value) {
    if (mode.value === 'free') return '自由计时中'
    return mode.value === 'focus' ? '专注中' : '休息中'
  }
  if (elapsed.value > 0) return '已暂停'
  return '准备开始'
})
const startLabel = computed(() => {
  if (mode.value === 'free') return elapsed.value > 0 ? '继续计时' : '开始计时'
  if (elapsed.value > 0) return mode.value === 'focus' ? '继续专注' : '继续休息'
  return mode.value === 'focus' ? '开始专注' : '开始休息'
})

// ===== 专注锁屏 =====
const LOCK_C = 2 * Math.PI * 104
const lockDash = computed(() => LOCK_C * (1 - progressRatio.value))
const locked = ref(false)
const lockDone = ref(false)
const lockDoneMinutes = ref(0)
const holdProgress = ref(0)
const wallNow = ref(Date.now())
const lockWallClock = computed(() => {
  const d = new Date(wallNow.value)
  return `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`
})
let holdTimer: number | null = null
let wallTimer: number | null = null
let wakeLock: any = null

async function requestWakeLock() {
  try {
    wakeLock = (await (navigator as any).wakeLock?.request?.('screen')) ?? null
  } catch {
    wakeLock = null
  }
}
function releaseWakeLock() {
  try { void wakeLock?.release?.() } catch { /* 已释放 */ }
  wakeLock = null
}
function enterLock() {
  lockDone.value = false
  lockDoneMinutes.value = 0
  holdProgress.value = 0
  locked.value = true
  wallNow.value = Date.now()
  if (wallTimer == null) wallTimer = window.setInterval(() => { wallNow.value = Date.now() }, 1000)
  document.body.classList.add('focus-locked')
  window.addEventListener('beforeunload', handleBeforeUnload)
  void requestWakeLock()
}
function exitLock() {
  locked.value = false
  lockDone.value = false
  holdProgress.value = 0
  cancelHold()
  if (wallTimer != null) { clearInterval(wallTimer); wallTimer = null }
  document.body.classList.remove('focus-locked')
  window.removeEventListener('beforeunload', handleBeforeUnload)
  releaseWakeLock()
}
function handleBeforeUnload(e: BeforeUnloadEvent) {
  if (!locked.value) return
  e.preventDefault()
  e.returnValue = ''
}
function beginHold() {
  if (holdTimer != null) return
  const started = Date.now()
  holdProgress.value = 1
  holdTimer = window.setInterval(() => {
    holdProgress.value = Math.min(100, ((Date.now() - started) / 3000) * 100)
    if (holdProgress.value >= 100) {
      cancelHold()
      void emergencyExit()
    }
  }, 40)
}
function cancelHold() {
  if (holdTimer != null) { clearInterval(holdTimer); holdTimer = null }
  holdProgress.value = 0
}
async function emergencyExit() {
  exitLock()
  await finishEarly()
}
function startBreakAndUnlock() {
  exitLock()
  timerStore.start()
}

// 锁屏期间不允许离开路由；侧栏被锁屏盖住，这里兜住浏览器返回等操作
onBeforeRouteLeave(() => {
  if (!locked.value) return true
  ElMessage.warning('专注进行中，请先按住 3 秒结束本次专注')
  return false
})

const todaySessions = computed(() =>
  overview.value.sessions.filter((s) => s.study_date === overview.value.today.date),
)
const rangeMinutes = computed(() => overview.value.days.reduce((sum, d) => sum + d.focus_minutes, 0))
const chartDays = computed(() => {
  const days = overview.value.days.slice(-14)
  const max = Math.max(1, ...days.map((d) => d.focus_minutes))
  return days.map((d) => {
    const minutes = d.focus_minutes
    return {
      key: d.date,
      minutes,
      month: Number(d.date.slice(5, 7)),
      day: Number(d.date.slice(8, 10)),
      isToday: d.date === overview.value.today.date,
      height: minutes ? Math.max(4, Math.round((minutes / max) * 46)) : 2,
    }
  })
})
const historyGroups = computed(() => {
  const groups: { date: string; label: string; minutes: number; sessions: StudySession[] }[] = []
  for (const s of overview.value.sessions) {
    if (s.study_date === overview.value.today.date) continue
    let g = groups.find((x) => x.date === s.study_date)
    if (!g) {
      g = { date: s.study_date, label: groupLabel(s.study_date), minutes: 0, sessions: [] }
      groups.push(g)
    }
    g.sessions.push(s)
    g.minutes += s.actual_minutes
  }
  return groups.slice(0, 12)
})

function dateKey(d: Date) {
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
}
function groupLabel(date: string) {
  const today = overview.value.today.date
  const target = new Date(`${date}T00:00:00`)
  const yesterday = new Date(`${today}T00:00:00`)
  yesterday.setDate(yesterday.getDate() - 1)
  if (date === today) return '今天'
  if (date === dateKey(yesterday)) return '昨天'
  return `${target.getMonth() + 1}月${target.getDate()}日`
}
function timeRange(s: StudySession) {
  if (!s.start_time) return '专注'
  return s.end_time ? `${s.start_time} - ${s.end_time}` : s.start_time
}
function fmtDuration(minutes: number) {
  if (minutes < 60) return `${minutes} 分钟`
  const h = Math.floor(minutes / 60)
  const m = minutes % 60
  return m ? `${h} 小时 ${m} 分` : `${h} 小时`
}

async function switchMode(next: TimerMode) {
  if (running.value) {
    ElMessage.info('先暂停或结束当前计时再切换模式')
    return
  }
  if (elapsed.value > 0) {
    const ok = await actionConfirm('切换模式会清空当前计时，确认切换？', '切换模式', { danger: true })
    if (!ok) return
  }
  const cfg = MODES.find((m) => m.key === next)
  timerStore.setMode(next, next === 'free' ? 60 : cfg?.minutes)
}

function adjustDuration(delta: number) {
  if (durationLocked.value) return
  durationMinutes.value = durationMinutes.value + delta
}

function startOrResume() {
  if (running.value) return
  if (mode.value !== 'free' && remaining.value <= 0) timerStore.reset()
  timerStore.start()
  if (!isMobile.value && mode.value === 'focus') enterLock()
}
function pause() { timerStore.pause() }
function resetTimer() { timerStore.reset() }

function pickTask(t: TodayTask) {
  timerStore.setContext({
    title: t.title,
    taskId: t.task_id,
    planId: t.plan_id,
    tag: t.tags || '',
  })
}

function vibrate() {
  try { navigator.vibrate?.(120) } catch { /* 部分浏览器不支持 */ }
}

async function saveFocus(snapshot: ReturnType<typeof timerStore.finish>): Promise<boolean> {
  try {
    const actual = Math.max(1, Math.min(snapshot.actualMinutes, 24 * 60))
    await createStudySession({
      mode: 'focus',
      task_title: snapshot.title.trim() || null,
      planned_minutes: Math.max(actual, Math.min(snapshot.plannedMinutes, 24 * 60)),
      actual_minutes: actual,
      completed: snapshot.completed,
      started_at: snapshot.startedAt,
      ended_at: snapshot.endedAt,
      plan_id: snapshot.planId,
      task_id: snapshot.taskId,
      tag: snapshot.tag.trim() || null,
      source: 'timer',
      strict: snapshot.strict,
      interrupted: snapshot.interrupted,
      client_session_id: `timer-${(crypto as any).randomUUID?.() || `${Date.now()}-${Math.random().toString(36).slice(2)}`}`,
    })
    await loadOverview()
    return true
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '专注记录保存失败，请检查网络后重试')
    return false
  }
}

async function complete() {
  if (!running.value || mode.value === 'free' || completing.value) return
  completing.value = true
  const wasFocus = mode.value === 'focus'
  const snapshot = timerStore.finish()
  vibrate()
  try {
    if (wasFocus) {
      const saved = await saveFocus(snapshot)
      if (!saved) {
        if (locked.value) exitLock()
        return
      }
      if (locked.value) {
        // 锁屏里完成：不弹通知，直接把锁屏切成「完成」状态
        lockDoneMinutes.value = snapshot.actualMinutes
        lockDone.value = true
        releaseWakeLock()
      } else {
        ElNotification({ title: '专注完成', message: `完成 ${snapshot.actualMinutes} 分钟专注，起来活动一下吧。`, type: 'success' })
      }
      timerStore.setMode('short_break', 5)
    } else {
      ElNotification({ title: '休息结束', message: '准备下一段专注吧。', type: 'success' })
      timerStore.setMode('focus', 25)
    }
  } finally {
    completing.value = false
  }
}

async function finishEarly() {
  if (mode.value !== 'focus' && mode.value !== 'free') {
    timerStore.reset()
    return
  }
  const snapshot = timerStore.finish()
  if (snapshot.actualMinutes < 1) {
    ElMessage.info('不满 1 分钟，本次不记录')
    timerStore.reset()
    return
  }
  const saved = await saveFocus(snapshot)
  if (!saved) return
  ElMessage.success(`已记录本次专注 ${snapshot.actualMinutes} 分钟`)
  timerStore.reset()
}

// ===== 白噪音：Web Audio 合成，无音频素材 =====
const noiseOn = ref(false)
const noiseKind = ref<'white' | 'rain' | 'cafe'>('white')
let audioCtx: AudioContext | null = null
let noiseSource: AudioBufferSourceNode | null = null
let noiseGain: GainNode | null = null
function stopNoise() {
  try { noiseSource?.stop() } catch { /* 已停止 */ }
  noiseSource = null
  noiseGain = null
  noiseOn.value = false
}
function startNoise() {
  const Ctor = window.AudioContext || (window as any).webkitAudioContext
  if (!Ctor) return
  audioCtx ||= new Ctor()
  const ctx = audioCtx
  const buffer = ctx.createBuffer(1, ctx.sampleRate * 2, ctx.sampleRate)
  const data = buffer.getChannelData(0)
  for (let i = 0; i < data.length; i++) data[i] = Math.random() * 2 - 1
  noiseSource = ctx.createBufferSource()
  noiseSource.buffer = buffer
  noiseSource.loop = true
  const filter = ctx.createBiquadFilter()
  if (noiseKind.value === 'rain') {
    filter.type = 'highpass'
    filter.frequency.value = 900
  } else if (noiseKind.value === 'cafe') {
    filter.type = 'lowpass'
    filter.frequency.value = 600
  } else {
    filter.type = 'bandpass'
    filter.frequency.value = 1000
    filter.Q.value = 0.7
  }
  noiseGain = ctx.createGain()
  noiseGain.gain.value = 0.045
  noiseSource.connect(filter)
  filter.connect(noiseGain)
  noiseGain.connect(ctx.destination)
  noiseSource.start()
  noiseOn.value = true
}
function toggleNoise() {
  if (noiseOn.value) stopNoise()
  else startNoise()
}
function setNoise(kind: 'white' | 'rain' | 'cafe') {
  noiseKind.value = kind
  if (noiseOn.value) {
    stopNoise()
    startNoise()
  }
}

// ===== 严格模式：离开页面即中断 =====
function handleVisibility() {
  if (!document.hidden || !strict.value || !running.value) return
  timerStore.markInterrupted()
  ElMessage.warning('严格模式：离开页面已中断本次专注')
}
function handlePageHide() {
  if (strict.value && running.value) timerStore.markInterrupted()
}
// 锁屏期间窗口重新可见时补回 Wake Lock（浏览器切走会释放）
function handleWakeVisibility() {
  if (locked.value && document.visibilityState === 'visible' && !wakeLock) void requestWakeLock()
}

watch(remaining, (value) => {
  if (running.value && mode.value !== 'free' && value <= 0) void complete()
})
watch([title, tag], () => {
  timerStore.setContext({ title: title.value, tag: tag.value })
})
watch(strict, (value) => timerStore.setStrict(value))

async function loadOverview() {
  try { overview.value = await getStudyOverview(30) } catch { /* 保留旧数据 */ }
}
async function loadTodayTasks() {
  try {
    const tasks = await getToday()
    todayPlanTasks.value = tasks
      .filter((t) => !t.checked_today && t.status !== 'done')
      .slice(0, 6)
  } catch { /* 无任务时不展示快捷 chip */ }
}

onMounted(() => {
  timerStore.hydrate()
  void loadOverview()
  void loadTodayTasks()
  document.addEventListener('visibilitychange', handleVisibility)
  document.addEventListener('visibilitychange', handleWakeVisibility)
  window.addEventListener('pagehide', handlePageHide)
})
onUnmounted(() => {
  document.removeEventListener('visibilitychange', handleVisibility)
  document.removeEventListener('visibilitychange', handleWakeVisibility)
  window.removeEventListener('pagehide', handlePageHide)
  if (locked.value) exitLock()
  releaseWakeLock()
  stopNoise()
  if (audioCtx) { void audioCtx.close(); audioCtx = null }
})
</script>

<style scoped>
.study-room-v2 {
  --sr-ink: #14171a;
  --sr-ink-2: #5b6470;
  --sr-ink-3: #8b939e;
  --sr-line: #e9ebee;
  --sr-soft: #f5f6f8;
  --sr-blue: #4d6bfe;
  --sr-orange: #e8590c;
  display: grid;
  grid-template-columns: minmax(0, 1fr) 320px;
  gap: 14px;
  align-items: start;
}
.sr-main, .sr-card {
  background: #fff;
  border-radius: 16px;
  box-shadow: 0 1px 2px rgba(17, 19, 24, .04);
}
.sr-main { padding: 20px; }
.sr-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 16px; }
.sr-kicker { font-size: 10px; font-weight: 700; letter-spacing: .16em; color: var(--sr-blue); }
.sr-head h2 { margin: 4px 0 4px; font-size: 22px; color: var(--sr-ink); }
.sr-head p { margin: 0; font-size: 12.5px; color: var(--sr-ink-3); }
.sr-head-stats { display: flex; gap: 14px; flex: none; font-size: 11px; color: var(--sr-ink-3); }
.sr-head-stats b { display: block; margin-top: 2px; font-size: 18px; color: var(--sr-ink); }
.sr-modes { display: inline-flex; gap: 4px; padding: 4px; margin: 18px 0; border-radius: 12px; background: var(--sr-soft); }
.sr-mode { border: 0; background: transparent; border-radius: 9px; padding: 7px 14px; font-size: 12.5px; color: var(--sr-ink-2); cursor: pointer; }
.sr-mode.is-active { background: #fff; color: var(--sr-ink); box-shadow: 0 1px 3px rgba(17, 19, 24, .08); font-weight: 600; }
.sr-body { display: grid; grid-template-columns: 240px minmax(0, 1fr); gap: 26px; align-items: center; }
.sr-timer { position: relative; width: 220px; height: 220px; margin: 0 auto; }
.sr-ring { width: 220px; height: 220px; transform: rotate(0deg); }
.sr-ring-track { fill: none; stroke: #eef0f3; stroke-width: 10; }
.sr-ring-progress { fill: none; stroke: var(--sr-orange); stroke-width: 10; stroke-linecap: round; transition: stroke-dashoffset .3s linear; }
.sr-time { position: absolute; inset: 0; display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 4px; text-align: center; padding: 0 20px; }
.sr-time b { font-size: 34px; line-height: 1; color: var(--sr-ink); font-variant-numeric: tabular-nums; }
.sr-time span { font-size: 12px; color: var(--sr-ink-3); }
.sr-time small { max-width: 160px; font-size: 11px; color: var(--sr-ink-2); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.sr-controls { min-width: 0; display: flex; flex-direction: column; gap: 12px; }
.sr-duration { display: flex; align-items: center; gap: 8px; font-size: 12px; color: var(--sr-ink-2); }
.sr-duration button { width: 26px; height: 26px; border-radius: 8px; border: 1px solid var(--sr-line); background: #fff; cursor: pointer; }
.sr-duration input { width: 52px; height: 30px; border: 1px solid var(--sr-line); border-radius: 8px; text-align: center; font-size: 13px; color: var(--sr-ink); }
.sr-duration em { font-style: normal; color: var(--sr-ink-3); }
.sr-free-hint { margin: 0; font-size: 12px; color: var(--sr-ink-3); }
.sr-task-field, .sr-tag-field { display: flex; align-items: center; gap: 8px; padding: 9px 11px; border: 1px solid var(--sr-line); border-radius: 10px; background: #fafbfc; }
.sr-task-field input, .sr-tag-field input { flex: 1; min-width: 0; border: 0; outline: 0; background: transparent; font-size: 13px; color: var(--sr-ink); }
.sr-chips { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; }
.sr-chips-label { font-size: 11px; color: var(--sr-ink-3); }
.sr-chip { border: 1px solid var(--sr-line); background: #fff; border-radius: 999px; padding: 5px 10px; font-size: 11.5px; color: var(--sr-ink-2); cursor: pointer; }
.sr-chip em { margin-left: 4px; font-style: normal; color: var(--sr-ink-3); }
.sr-chip.is-on { border-color: var(--sr-blue); color: var(--sr-blue); background: rgba(77, 107, 254, .06); }
.sr-extra-row { display: flex; align-items: center; gap: 10px; }
.sr-tag-field { flex: 1; }
.sr-strict { display: inline-flex; align-items: center; gap: 5px; font-size: 12px; color: var(--sr-ink-3); white-space: nowrap; cursor: pointer; }
.sr-strict input { accent-color: var(--sr-blue); }
.sr-strict.is-on { color: var(--sr-blue); }
.sr-strict-hint { margin: -4px 0 0; font-size: 11px; color: var(--sr-ink-3); }
.sr-sound { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; }
.sr-sound-btn { display: inline-flex; align-items: center; gap: 5px; border: 1px solid var(--sr-line); background: #fff; border-radius: 999px; padding: 6px 11px; font-size: 11.5px; color: var(--sr-ink-2); cursor: pointer; }
.sr-sound-btn.is-on { border-color: var(--sr-blue); color: var(--sr-blue); }
.sr-sound-chip { border: 0; background: var(--sr-soft); border-radius: 999px; padding: 5px 10px; font-size: 11px; color: var(--sr-ink-2); cursor: pointer; }
.sr-sound-chip.is-on { background: rgba(77, 107, 254, .1); color: var(--sr-blue); }
.sr-actions { display: flex; gap: 8px; flex-wrap: wrap; padding-top: 2px; }
.sr-btn { border: 1px solid var(--sr-line); background: #fff; border-radius: 10px; padding: 10px 20px; font-size: 13px; color: var(--sr-ink); cursor: pointer; }
.sr-btn.is-primary { border-color: var(--sr-ink); background: var(--sr-ink); color: #fff; }
.sr-btn.is-ghost { color: var(--sr-ink-2); }
.sr-btn:disabled { opacity: .45; cursor: not-allowed; }
.sr-hint { margin: 0; font-size: 11px; color: var(--sr-ink-3); }
.sr-side { display: flex; flex-direction: column; gap: 12px; }
.sr-card { padding: 16px; }
.sr-card-head { display: flex; align-items: baseline; justify-content: space-between; gap: 8px; margin-bottom: 10px; }
.sr-card-head h3 { margin: 0; font-size: 14px; color: var(--sr-ink); }
.sr-card-head span { font-size: 11px; color: var(--sr-ink-3); }
.sr-list { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; }
.sr-row { display: flex; align-items: center; gap: 9px; padding: 8px 0; border-top: 1px solid var(--sr-line); }
.sr-row:first-child { border-top: 0; }
.sr-row-ico { color: var(--sr-orange); }
.sr-row-main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 2px; }
.sr-row-main b { font-size: 12.5px; color: var(--sr-ink); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.sr-row-main small { font-size: 10.5px; color: var(--sr-ink-3); }
.sr-row-min { font-size: 12px; color: var(--sr-ink-2); }
.sr-empty { margin: 0; font-size: 11.5px; line-height: 1.6; color: var(--sr-ink-3); }
.sr-bars { display: flex; align-items: flex-end; justify-content: space-between; gap: 4px; height: 70px; padding: 4px 0 0; }
.sr-bar-col { flex: 1; display: flex; flex-direction: column; align-items: center; gap: 4px; }
.sr-bar-track { height: 48px; display: flex; align-items: flex-end; }
.sr-bar { width: 8px; border-radius: 4px; background: #dfe4ea; }
.sr-bar.is-today { background: var(--sr-orange); }
.sr-bar-lb { font-size: 9px; color: var(--sr-ink-3); }
.sr-bar-lb.is-today { color: var(--sr-orange); font-weight: 600; }
.sr-card-foot { margin: 10px 0 0; font-size: 10.5px; color: var(--sr-ink-3); line-height: 1.5; }
.sr-groups { display: flex; flex-direction: column; gap: 10px; max-height: 320px; overflow-y: auto; }
.sr-group-head { display: flex; justify-content: space-between; font-size: 10.5px; color: var(--sr-ink-3); margin-bottom: 2px; }

/* ===== 专注锁屏 ===== */
:global(body.focus-locked) { overflow: hidden; }
.fl-lock {
  position: fixed; inset: 0; z-index: 2000;
  display: flex; flex-direction: column; align-items: center; justify-content: space-between;
  padding: 34px 48px 42px;
  background: radial-gradient(120% 90% at 50% 0%, #1b2333 0%, #0b0e14 55%, #07090d 100%);
  color: #eef1f7;
  overflow: hidden;
  user-select: none;
}
.fl-glow {
  position: absolute; width: 760px; height: 760px; left: 50%; top: 16%;
  transform: translate(-50%, -50%);
  background: radial-gradient(circle, rgba(77, 107, 254, .26) 0%, rgba(77, 107, 254, 0) 62%);
  pointer-events: none;
}
.fl-top { position: relative; width: 100%; display: flex; align-items: center; justify-content: space-between; }
.fl-badge {
  display: inline-flex; align-items: center; gap: 6px;
  padding: 6px 12px; border-radius: 999px;
  background: rgba(255, 255, 255, .07); border: 1px solid rgba(255, 255, 255, .08);
  font-size: 11.5px; letter-spacing: .02em; color: rgba(238, 241, 247, .78);
}
.fl-wall { font-size: 13px; color: rgba(238, 241, 247, .48); font-variant-numeric: tabular-nums; }
.fl-core { position: relative; display: flex; flex-direction: column; align-items: center; text-align: center; }
.fl-ring-wrap { position: relative; width: 300px; height: 300px; display: grid; place-items: center; }
.fl-ring { position: absolute; inset: 0; width: 100%; height: 100%; }
.fl-ring-track { fill: none; stroke: rgba(255, 255, 255, .09); stroke-width: 6; }
.fl-ring-fg {
  fill: none; stroke: #7c93ff; stroke-width: 6; stroke-linecap: round;
  transition: stroke-dashoffset .8s linear;
  filter: drop-shadow(0 0 12px rgba(96, 120, 255, .45));
}
.fl-clock b {
  display: block; font-size: 64px; font-weight: 700; line-height: 1;
  letter-spacing: -.02em; font-variant-numeric: tabular-nums; color: #f7f9ff;
}
.fl-clock span { display: block; margin-top: 10px; font-size: 12px; letter-spacing: .22em; color: rgba(238, 241, 247, .45); }
.fl-task { margin: 24px 0 0; max-width: 640px; font-size: 18px; font-weight: 600; color: #eef1f7; }
.fl-meta { display: flex; gap: 8px; margin-top: 12px; min-height: 24px; }
.fl-chip {
  display: inline-flex; align-items: center; gap: 5px;
  padding: 4px 10px; border-radius: 999px;
  background: rgba(255, 255, 255, .08); font-size: 11px; color: rgba(238, 241, 247, .72);
}
.fl-chip.is-strict { background: rgba(255, 176, 32, .12); color: #f0c26a; }
.fl-foot { position: relative; width: 100%; max-width: 560px; display: flex; flex-direction: column; align-items: center; gap: 12px; }
.fl-hint { margin: 0; font-size: 11.5px; color: rgba(238, 241, 247, .4); }
.fl-exit {
  position: relative; width: 100%; max-width: 340px;
  border: 1px solid rgba(255, 255, 255, .14); background: rgba(255, 255, 255, .06);
  border-radius: 999px; padding: 13px 20px;
  font-size: 12.5px; color: rgba(238, 241, 247, .72);
  cursor: pointer; overflow: hidden; touch-action: none;
}
.fl-exit-fill {
  position: absolute; left: 0; top: 0; bottom: 0;
  background: rgba(124, 147, 255, .34);
  transition: width .04s linear;
}
.fl-exit-label { position: relative; display: inline-flex; align-items: center; gap: 6px; }
.fl-exit.is-holding { border-color: rgba(124, 147, 255, .55); color: #fff; }
.fl-done { margin: 0; font-size: 13px; color: rgba(238, 241, 247, .7); }
.fl-done-actions { display: flex; gap: 10px; }
.fl-btn {
  border: 1px solid rgba(255, 255, 255, .14); background: rgba(255, 255, 255, .06);
  color: rgba(238, 241, 247, .8); border-radius: 999px;
  padding: 11px 22px; font-size: 12.5px; cursor: pointer;
}
.fl-btn.is-primary { background: #7c93ff; border-color: #7c93ff; color: #0b0e14; font-weight: 700; }
.fl-fade-enter-active, .fl-fade-leave-active { transition: opacity .26s ease; }
.fl-fade-enter-from, .fl-fade-leave-to { opacity: 0; }

@media (max-width: 1100px) {
  .study-room-v2 { grid-template-columns: 1fr; }
  .sr-side { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
@media (max-width: 767px) {
  .sr-main { padding: 16px; }
  .sr-head { flex-direction: column; }
  .sr-head-stats { gap: 18px; }
  .sr-body { grid-template-columns: 1fr; gap: 18px; }
  .sr-timer { width: 200px; height: 200px; }
  .sr-ring { width: 200px; height: 200px; }
  .sr-side { grid-template-columns: 1fr; }
  .sr-extra-row { flex-direction: column; align-items: stretch; }
}
</style>
