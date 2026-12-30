<template>
  <section class="care-radar" :class="{ 'is-flash': flashing }">
    <header class="radar-head">
      <div class="radar-title">
        <span class="radar-live" :class="{ on: connected }"><i></i>{{ connected ? '实时在线' : '重连中' }}</span>
        <h2>实时关怀雷达</h2>
        <span class="radar-sub">中高危预警 · 情绪连续波动 · 长期未活跃 · 闭环时效</span>
      </div>
      <div class="radar-actions">
        <span v-if="alertBanner" class="radar-banner">{{ alertBanner }}</span>
        <label class="radar-sound" title="有新信号时声音与高亮提醒">
          <el-switch v-model="soundEnabled" size="small" @change="onSoundChange" />
          <span>声光提醒</span>
        </label>
        <el-button size="small" :loading="loading" @click="refresh">刷新</el-button>
      </div>
    </header>

    <!-- 关怀闭环时效健康度 -->
    <div v-if="data" class="radar-metrics">
      <div class="rm-item">
        <span class="rm-label">待处置预警</span>
        <b>{{ data.timeliness.open_total }}</b>
      </div>
      <div class="rm-item" :class="{ warn: data.timeliness.overdue_24h > 0 }">
        <span class="rm-label">超 24h 未处置</span>
        <b>{{ data.timeliness.overdue_24h }}</b>
      </div>
      <div class="rm-item" :class="{ warn: data.timeliness.overdue_48h > 0 }">
        <span class="rm-label">超 48h 未处置</span>
        <b>{{ data.timeliness.overdue_48h }}</b>
      </div>
      <div class="rm-item">
        <span class="rm-label">7 天平均首次响应</span>
        <b>{{ data.timeliness.avg_first_contact_hours_7d === null ? '—' : data.timeliness.avg_first_contact_hours_7d + 'h' }}</b>
      </div>
      <div class="rm-item">
        <span class="rm-label">7 天平均闭环</span>
        <b>{{ data.timeliness.avg_resolve_hours_7d === null ? '—' : data.timeliness.avg_resolve_hours_7d + 'h' }}</b>
      </div>
      <div class="rm-item">
        <span class="rm-label">7 天响应率</span>
        <b>{{ data.timeliness.response_rate_7d === null ? '—' : data.timeliness.response_rate_7d + '%' }}</b>
      </div>
    </div>

    <!-- 三列信号卡片 -->
    <div v-if="data" class="radar-cols">
      <!-- ① 中高危预警 -->
      <div class="radar-col">
        <div class="rc-head">
          <span class="rc-dot alert"></span>
          <b>中高危预警</b>
          <span class="rc-count">{{ data.alerts.length }}</span>
          <button type="button" class="rc-link" @click="emit('open-alerts')">查看流水 →</button>
        </div>
        <div v-if="data.alerts.length" class="rc-list">
          <div v-for="a in data.alerts" :key="a.id" class="rc-card" :class="a.level">
            <div class="rc-card-top">
              <el-tag size="small" :type="a.level === 'severe' ? 'danger' : 'warning'" effect="dark">
                {{ a.level_label }}
              </el-tag>
              <b class="rc-name">{{ a.student_name }}</b>
              <span class="rc-wait" :class="{ overdue: a.overdue }">{{ waitText(a.waiting_minutes) }}</span>
            </div>
            <p class="rc-summary">{{ a.summary || '（无摘要）' }}</p>
            <div class="rc-card-foot">
              <span class="rc-time">{{ timeText(a.created_at) }}</span>
              <el-button
                size="small" type="primary" plain
                @click="emit('care', { student_id: a.student_id, student_name: a.student_name, source: 'alert', reason: `${a.level_label}预警：${a.summary || '情绪危机信号'}` })"
              >一键发起关怀</el-button>
            </div>
          </div>
        </div>
        <div v-else class="rc-empty">近 7 天没有待处置的中高危预警</div>
      </div>

      <!-- ② 情绪连续波动 -->
      <div class="radar-col">
        <div class="rc-head">
          <span class="rc-dot mood"></span>
          <b>情绪连续波动</b>
          <span class="rc-count">{{ data.mood_waves.length }}</span>
        </div>
        <div v-if="data.mood_waves.length" class="rc-list">
          <div v-for="m in data.mood_waves" :key="m.student_id" class="rc-card" :class="m.level">
            <div class="rc-card-top">
              <el-tag size="small" :type="m.level === 'high' ? 'danger' : 'warning'" effect="dark">
                {{ m.level_label }}
              </el-tag>
              <b class="rc-name">{{ m.student_name }}</b>
              <span v-if="m.class_name" class="rc-class">{{ m.class_name }}</span>
            </div>
            <p class="rc-summary">
              连续低落 {{ m.consecutive_days }} 天 · 近 3 天负面 {{ m.negative_count_3d }} 条 · 最近情绪「{{ m.last_emotion_label }}」
            </p>
            <div class="rc-card-foot">
              <span class="rc-time">{{ timeText(m.last_at) }}</span>
              <el-button
                size="small" type="primary" plain
                @click="emit('care', { student_id: m.student_id, student_name: m.student_name, source: 'mood', reason: `情绪连续波动：连续低落 ${m.consecutive_days} 天，近 3 天负面情绪 ${m.negative_count_3d} 条` })"
              >一键发起关怀</el-button>
            </div>
          </div>
        </div>
        <div v-else class="rc-empty">近 3 天没有持续负向波动的学生</div>
      </div>

      <!-- ③ 长期未活跃 -->
      <div class="radar-col">
        <div class="rc-head">
          <span class="rc-dot inactive"></span>
          <b>长期未活跃</b>
          <span class="rc-count">{{ data.counts.inactive_total ?? data.inactive.length }}</span>
          <span class="rc-note">7~30 天未上线</span>
        </div>
        <div v-if="data.inactive.length" class="rc-list">
          <div v-for="u in data.inactive" :key="u.student_id" class="rc-card" :class="u.level">
            <div class="rc-card-top">
              <el-tag size="small" :type="u.level === 'high' ? 'danger' : 'info'" effect="dark">
                已 {{ u.days_inactive }} 天
              </el-tag>
              <b class="rc-name">{{ u.student_name }}</b>
              <span v-if="u.class_name" class="rc-class">{{ u.class_name }}</span>
            </div>
            <p class="rc-summary">{{ u.reason }}</p>
            <div class="rc-card-foot">
              <span class="rc-time">上次活跃 {{ timeText(u.last_active_at) }}</span>
              <el-button
                size="small" type="primary" plain
                @click="emit('care', { student_id: u.student_id, student_name: u.student_name, source: 'inactive', reason: `长期未活跃：已 ${u.days_inactive} 天未上线，建议主动联系了解近况` })"
              >一键发起关怀</el-button>
            </div>
          </div>
        </div>
        <div v-else class="rc-empty">近 7 天没有长期未活跃学生</div>
      </div>
    </div>

    <div v-else class="radar-loading">正在连接实时关怀通道…</div>
    <p v-if="data" class="radar-foot">
      信号刷新于 {{ timeText(data.generated_at) }}，推送通道 {{ connected ? 'SSE 实时推送' : '降级轮询（30 秒）' }}
    </p>
  </section>
</template>

<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import {
  careRealtimeStreamUrl, fetchCareRealtimeSignals,
  type CareRealtimeCareItem, type CareRealtimeSignals,
} from '@/api/careCenter'
import { parseServerTime } from '@/utils/datetime'

const emit = defineEmits<{
  (e: 'care', item: CareRealtimeCareItem): void
  (e: 'open-alerts'): void
}>()

const SOUND_KEY = 'care_realtime_sound'

const data = ref<CareRealtimeSignals | null>(null)
const connected = ref(false)
const loading = ref(false)
const flashing = ref(false)
const alertBanner = ref('')
const soundEnabled = ref(localStorage.getItem(SOUND_KEY) !== '0')

let es: EventSource | null = null
let reconnectTimer: number | null = null
let pollTimer: number | null = null
let flashTimer: number | null = null
let reconnectDelay = 3000
let initialized = false

const seenAlerts = new Set<number>()
const seenWaves = new Set<string>()

function waveKey(m: { student_id: number; last_at: string | null }) {
  return `${m.student_id}:${m.last_at || ''}`
}

function onSoundChange(val: string | number | boolean) {
  localStorage.setItem(SOUND_KEY, val ? '1' : '0')
}

/** 声光提醒：WebAudio 合成双音提示，不依赖音频素材；播放失败静默 */
function beep() {
  try {
    const Ctx = window.AudioContext || (window as any).webkitAudioContext
    if (!Ctx) return
    const ctx = new Ctx()
    const now = ctx.currentTime
    ;[0, 0.28].forEach((offset, i) => {
      const osc = ctx.createOscillator()
      const gain = ctx.createGain()
      osc.type = 'sine'
      osc.frequency.value = i === 0 ? 880 : 1174.66
      gain.gain.setValueAtTime(0.0001, now + offset)
      gain.gain.exponentialRampToValueAtTime(0.18, now + offset + 0.03)
      gain.gain.exponentialRampToValueAtTime(0.0001, now + offset + 0.22)
      osc.connect(gain)
      gain.connect(ctx.destination)
      osc.start(now + offset)
      osc.stop(now + offset + 0.24)
    })
    window.setTimeout(() => { void ctx.close() }, 800)
  } catch {
    /* 浏览器未解锁音频 / 环境不支持时静默 */
  }
}

function triggerAlert(text: string) {
  alertBanner.value = text
  flashing.value = true
  if (flashTimer) window.clearTimeout(flashTimer)
  flashTimer = window.setTimeout(() => {
    flashing.value = false
    alertBanner.value = ''
  }, 5000)
  if (soundEnabled.value) beep()
}

/** 收到快照：按 id 差集识别新信号；首帧只建立基线，不触发声光 */
function applySignals(payload: CareRealtimeSignals, live: boolean) {
  const newAlerts = payload.alerts.filter(a => !seenAlerts.has(a.id))
  const newWaves = payload.mood_waves.filter(m => !seenWaves.has(waveKey(m)))
  payload.alerts.forEach(a => seenAlerts.add(a.id))
  payload.mood_waves.forEach(m => seenWaves.add(waveKey(m)))
  data.value = payload
  if (live && initialized) {
    const alert = newAlerts.find(a => a.level === 'severe' || a.overdue) || newAlerts[0]
    const wave = newWaves.find(m => m.level === 'high') || newWaves[0]
    if (alert) {
      triggerAlert(`新${alert.level_label}预警：${alert.student_name}`)
      ElMessage.warning(`收到新的${alert.level_label}预警：${alert.student_name}`)
    } else if (wave) {
      triggerAlert(`情绪波动提醒：${wave.student_name}`)
      ElMessage.warning(`${wave.student_name} 连续低落 ${wave.consecutive_days} 天，请及时关怀`)
    }
  }
  initialized = true
}

async function loadOnce() {
  loading.value = true
  try {
    const res = await fetchCareRealtimeSignals()
    applySignals(res, false)
  } catch {
    /* SSE 兜底；忽略单次失败 */
  } finally {
    loading.value = false
  }
}

function refresh() {
  void loadOnce()
  if (!connected.value) connect()
}

function stopEs() {
  if (es) {
    es.close()
    es = null
  }
}

function stopPolling() {
  if (pollTimer) {
    window.clearInterval(pollTimer)
    pollTimer = null
  }
}

function startPolling() {
  if (pollTimer) return
  pollTimer = window.setInterval(() => { void loadOnce() }, 30000)
}

function scheduleReconnect() {
  if (reconnectTimer) return
  reconnectTimer = window.setTimeout(() => {
    reconnectTimer = null
    connect()
  }, reconnectDelay)
  reconnectDelay = Math.min(reconnectDelay * 2, 30000)
}

function connect() {
  stopEs()
  if (typeof EventSource === 'undefined') {
    startPolling()
    return
  }
  try {
    es = new EventSource(careRealtimeStreamUrl())
  } catch {
    scheduleReconnect()
    startPolling()
    return
  }
  es.addEventListener('signals', (ev) => {
    try {
      const payload = JSON.parse((ev as MessageEvent).data) as CareRealtimeSignals
      connected.value = true
      reconnectDelay = 3000
      stopPolling()
      applySignals(payload, true)
    } catch {
      /* 忽略非法帧 */
    }
  })
  es.onopen = () => {
    connected.value = true
    reconnectDelay = 3000
    stopPolling()
  }
  es.onerror = () => {
    connected.value = false
    stopEs()
    startPolling()
    scheduleReconnect()
  }
}

function waitText(minutes: number): string {
  if (minutes < 60) return `等待 ${Math.max(0, minutes)} 分钟`
  const hours = Math.floor(minutes / 60)
  if (hours < 24) return `等待 ${hours} 小时`
  return `等待 ${Math.floor(hours / 24)} 天`
}

function timeText(iso: string | null): string {
  if (!iso) return '—'
  const d = new Date(parseServerTime(iso))
  if (Number.isNaN(d.getTime())) return '—'
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`
}

onMounted(() => {
  void loadOnce()
  connect()
})

onBeforeUnmount(() => {
  stopEs()
  stopPolling()
  if (reconnectTimer) window.clearTimeout(reconnectTimer)
  if (flashTimer) window.clearTimeout(flashTimer)
})
</script>

<style scoped>
.care-radar {
  margin-bottom: 18px;
  padding: 16px 18px;
  border: 1px solid #e8ecf3;
  border-radius: 16px;
  background: linear-gradient(180deg, #fbfcff 0%, #ffffff 100%);
  transition: box-shadow .25s, border-color .25s;
}
.care-radar.is-flash {
  border-color: #f59e0b;
  box-shadow: 0 0 0 3px rgba(245, 158, 11, .18), 0 8px 28px rgba(229, 72, 77, .14);
  animation: radarPulse 1.1s ease-in-out infinite;
}
@keyframes radarPulse {
  0%, 100% { box-shadow: 0 0 0 3px rgba(245, 158, 11, .16), 0 8px 24px rgba(229, 72, 77, .10); }
  50% { box-shadow: 0 0 0 6px rgba(245, 158, 11, .26), 0 10px 30px rgba(229, 72, 77, .20); }
}

.radar-head { display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap; }
.radar-title { display: flex; align-items: center; gap: 12px; flex-wrap: wrap; min-width: 0; }
.radar-title h2 { margin: 0; font-size: 16px; font-weight: 700; color: #1f2430; }
.radar-sub { font-size: 12px; color: #8a93a0; }
.radar-live {
  display: inline-flex; align-items: center; gap: 5px;
  padding: 2px 9px; border-radius: 999px;
  font-size: 11px; font-weight: 600;
  background: #fff4e5; color: #b45309;
}
.radar-live i { width: 6px; height: 6px; border-radius: 50%; background: currentColor; }
.radar-live.on { background: #e7f7ee; color: #15803d; }
.radar-live.on i { animation: livePulse 1.6s ease-in-out infinite; }
@keyframes livePulse { 0%, 100% { opacity: 1; } 50% { opacity: .25; } }

.radar-actions { display: flex; align-items: center; gap: 12px; flex-wrap: wrap; }
.radar-sound { display: inline-flex; align-items: center; gap: 6px; font-size: 12px; color: #5b6472; cursor: pointer; }
.radar-banner {
  padding: 3px 10px; border-radius: 999px;
  background: #fee2e2; color: #b91c1c; font-size: 12px; font-weight: 600;
}

.radar-metrics {
  display: grid; grid-template-columns: repeat(6, minmax(0, 1fr));
  gap: 10px; margin-top: 14px;
}
.rm-item {
  padding: 10px 12px; border-radius: 12px;
  background: #f5f7fb; border: 1px solid transparent;
}
.rm-item .rm-label { display: block; font-size: 11px; color: #7c8695; }
.rm-item b { display: block; margin-top: 3px; font-size: 18px; font-weight: 700; color: #1f2430; line-height: 1.2; }
.rm-item.warn { background: #fff1f2; border-color: #fecdd3; }
.rm-item.warn b { color: #dc2626; }

.radar-cols { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 12px; margin-top: 14px; }
.radar-col {
  display: flex; flex-direction: column; min-width: 0;
  padding: 12px; border-radius: 12px; background: #fff;
  border: 1px solid #eef1f6;
}
.rc-head { display: flex; align-items: center; gap: 7px; margin-bottom: 8px; }
.rc-head b { font-size: 13px; color: #283040; }
.rc-dot { width: 8px; height: 8px; border-radius: 50%; }
.rc-dot.alert { background: #e5484d; }
.rc-dot.mood { background: #f472b6; }
.rc-dot.inactive { background: #94a3b8; }
.rc-count {
  min-width: 20px; height: 18px; padding: 0 6px; border-radius: 999px;
  display: inline-flex; align-items: center; justify-content: center;
  background: #f1f4f9; color: #5b6472; font-size: 11px; font-weight: 600;
}
.rc-link { margin-left: auto; border: 0; background: transparent; color: #4d6bfe; font-size: 11.5px; cursor: pointer; }
.rc-note { margin-left: auto; font-size: 11px; color: #9aa3af; }

.rc-list { display: flex; flex-direction: column; gap: 8px; max-height: 318px; overflow-y: auto; padding-right: 2px; }
.rc-card {
  padding: 9px 10px; border-radius: 10px; background: #fafbfd;
  border-left: 3px solid #f59e0b;
}
.rc-card.severe { border-left-color: #e5484d; background: #fff7f7; }
.rc-card.high { border-left-color: #e5484d; background: #fff7f7; }
.rc-card-top { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; }
.rc-name { font-size: 13px; color: #1f2430; }
.rc-class { font-size: 11px; color: #8a93a0; }
.rc-wait { margin-left: auto; font-size: 11px; color: #8a93a0; white-space: nowrap; }
.rc-wait.overdue { color: #dc2626; font-weight: 600; }
.rc-summary { margin: 5px 0 6px; font-size: 12px; line-height: 1.5; color: #525d6e; word-break: break-word; }
.rc-card-foot { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.rc-time { font-size: 11px; color: #9aa3af; }
.rc-empty { padding: 22px 8px; text-align: center; font-size: 12px; color: #9aa3af; }
.radar-loading { padding: 24px 0; text-align: center; font-size: 12.5px; color: #8a93a0; }
.radar-foot { margin: 10px 0 0; font-size: 11px; color: #a0a8b5; text-align: right; }

@media (max-width: 1180px) {
  .radar-metrics { grid-template-columns: repeat(3, minmax(0, 1fr)); }
  .radar-cols { grid-template-columns: 1fr; }
}
</style>
