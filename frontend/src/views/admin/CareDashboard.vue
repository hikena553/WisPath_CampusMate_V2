<!-- 关怀与求助 · 闭环工作台：发现预警 → 建立台账 → 干预跟进 → 闭环留痕 -->
<template>
  <section v-loading="loading" class="care-dash">
    <!-- ① 发现预警 -->
    <article
      class="stage-card stage-discover"
      title="进入危机预警，查看待处置记录"
      @click="emit('crisis', { filter: 'unresolved', level: '' })"
    >
      <div class="stage-head">
        <span class="stage-no">1</span>
        <b>发现预警</b>
        <span class="stage-badge"><i></i>算法运行中</span>
      </div>
      <div class="discover-metrics">
        <div class="metric-main"><b>{{ alertStats.pending }}</b><span>待处置预警</span></div>
      </div>
      <div class="alert-levels">
        <span class="is-severe"><i></i>高危 {{ alertStats.severe }}</span>
        <span class="is-moderate"><i></i>中危 {{ alertStats.moderate }}</span>
        <span class="is-mild"><i></i>轻度 {{ alertStats.mild }}</span>
        <span v-if="alertStats.normal" class="is-normal"><i></i>正常 {{ alertStats.normal }}</span>
      </div>
      <p class="stage-note">来源：AI 对话 / 学生求助 / 心理画像</p>
      <p v-if="academicWarning" class="stage-note academic-note" @click.stop="emit('open-tab', 'academic')">
        学业预警：{{ academicWarning.pending }} 条待处置 · {{ academicWarning.severe }} 条严重 →
      </p>
      <div class="stage-foot">
        <span>累计 {{ alertStats.total }} 条</span>
        <em>看流水 →</em>
      </div>
    </article>

    <i class="stage-arrow">→</i>

    <!-- ② 建立台账 -->
    <article class="stage-card stage-ledger" title="打开心理台账" @click="emit('open-tab', 'psych')">
      <div class="stage-head">
        <span class="stage-no">2</span>
        <b>建立台账</b>
        <span class="stage-meta">{{ total }} 名学生</span>
      </div>
      <div class="risk-bar">
        <i class="severe" :style="{ width: pct(summary.severe) }"></i>
        <i class="moderate" :style="{ width: pct(summary.moderate) }"></i>
        <i class="mild" :style="{ width: pct(summary.mild) }"></i>
        <i class="normal" :style="{ width: pct(summary.normal) }"></i>
      </div>
      <div class="risk-legend">
        <span class="risk-item"><i class="dot severe"></i><em>高危</em><b>{{ summary.severe }}</b></span>
        <span class="risk-item"><i class="dot moderate"></i><em>中危</em><b>{{ summary.moderate }}</b></span>
        <span class="risk-item"><i class="dot mild"></i><em>轻度</em><b>{{ summary.mild }}</b></span>
        <span class="risk-item"><i class="dot normal"></i><em>正常</em><b>{{ summary.normal }}</b></span>
      </div>
      <div class="ledger-flow">
        <span><b>{{ summary.pending_intervention }}</b>待干预</span>
        <i>→</i>
        <span><b>{{ summary.following }}</b>跟进中</span>
        <i>→</i>
        <span><b>{{ summary.follow_up_due }}</b>待随访</span>
      </div>
      <p class="stage-note">未闭环预警 + 画像风险取最高</p>
      <div class="stage-foot">
        <span>高危 / 中危优先</span>
        <em>打开台账 →</em>
      </div>
    </article>

    <i class="stage-arrow">→</i>

    <!-- ③ 干预跟进 -->
    <article class="stage-card stage-action" title="打开关怀事项" @click="emit('open-tab', 'events')">
      <div class="stage-head">
        <span class="stage-no">3</span>
        <b>干预跟进</b>
        <span class="stage-meta">{{ monthLabel }}</span>
      </div>
      <div class="month-grid">
        <div><b>{{ careStats.event_count }}</b><span>关怀事项</span></div>
        <div><b>{{ careStats.visit_count }}</b><span>家访</span></div>
        <div><b>{{ careStats.praise_count }}</b><span>表扬</span></div>
        <div><b>{{ careStats.pending_events }}</b><span>待回访</span></div>
      </div>
      <div class="stage-links">
        <button type="button" @click.stop="emit('open-tab', 'events')">关怀</button>
        <button type="button" @click.stop="emit('open-tab', 'visits')">家访</button>
        <button type="button" @click.stop="emit('open-tab', 'praises')">表扬</button>
        <button type="button" @click.stop="emit('open-tab', 'help')">求助</button>
      </div>
      <p class="stage-note">人工 / AI / 系统全来源留痕</p>
    </article>

    <i class="stage-arrow">→</i>

    <!-- ④ 闭环留痕 -->
    <article class="stage-card stage-close">
      <div class="stage-head">
        <span class="stage-no">4</span>
        <b>闭环留痕</b>
        <span class="stage-meta">本月</span>
      </div>
      <div class="close-metrics">
        <div><b>{{ alertStats.closed }}</b><span>条预警闭环</span></div>
        <div><b>{{ summary.closed }}</b><span>名学生闭环</span></div>
        <div><b>{{ careStats.closed_visit_count }}</b><span>次回访闭环</span></div>
      </div>
      <div class="mini-cal">
        <span v-for="w in WEEKDAYS" :key="w" class="mini-week">{{ w }}</span>
        <span
          v-for="(cell, idx) in calendarCells"
          :key="idx"
          class="mini-day"
          :class="{ empty: cell.empty, 'has-care': cell.care, 'has-alert': cell.alert }"
          :title="cell.title"
        >{{ cell.empty ? '' : cell.day }}</span>
      </div>
      <div class="close-foot">
        <span class="mini-legend">
          <span><i class="dot care"></i>关怀</span>
          <span><i class="dot alert"></i>预警</span>
        </span>
        <el-dropdown trigger="click" @command="exportCsv">
          <button type="button" class="export-btn">导出 CSV</button>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item command="psychology">心理台账</el-dropdown-item>
              <el-dropdown-item command="events">关怀事项</el-dropdown-item>
              <el-dropdown-item command="visits">家访记录</el-dropdown-item>
              <el-dropdown-item command="praises">表扬激励</el-dropdown-item>
              <el-dropdown-item command="help">学生求助</el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
      </div>
    </article>
  </section>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { getCareEvents, getCareOverview, type CareCenterOverview, type CareEvent } from '@/api/careCenter'
import { getPsychOverview, type PsychOverview } from '@/api/carePsychology'
import { getAlerts } from '@/api/crisis'
import { adminGetWarningSummary, type AcademicWarningSummary } from '@/api/academicWarning'
import { careExportUrl } from '@/api/careAi'
import type { CrisisAlert } from '@/types'

const WEEKDAYS = ['一', '二', '三', '四', '五', '六', '日']
type ExportKind = 'events' | 'visits' | 'praises' | 'help' | 'psychology'

const emit = defineEmits<{
  crisis: [payload: { filter: 'all' | 'unresolved' | 'resolved'; level: string }]
  'open-tab': [tab: string]
}>()

const loading = ref(false)
const psych = ref<PsychOverview | null>(null)
const care = ref<CareCenterOverview | null>(null)
const careEvents = ref<CareEvent[]>([])
const alerts = ref<CrisisAlert[]>([])
const academicWarning = ref<AcademicWarningSummary | null>(null)

const now = new Date()
const monthKey = `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}`
const monthLabel = `${now.getFullYear()} 年 ${now.getMonth() + 1} 月`

const summary = computed(() => psych.value?.summary ?? {
  total: 0, severe: 0, moderate: 0, mild: 0, normal: 0, unassessed: 0,
  pending_intervention: 0, following: 0, follow_up_due: 0, closed: 0, watch: 0,
})

const total = computed(() => summary.value.total)
const careStats = computed(() => care.value ?? {
  month: monthKey, event_count: 0, visit_count: 0, praise_count: 0,
  pending_events: 0, upcoming_events: 0, closed_visit_count: 0,
})

/** 预警台账：与危机预警页同源 */
const alertStats = computed(() => {
  const list = alerts.value
  const unresolved = list.filter((a) => !a.resolved)
  const byLevel = { severe: 0, moderate: 0, mild: 0, normal: 0 }
  unresolved.forEach((a) => {
    if (a.level in byLevel) byLevel[a.level as keyof typeof byLevel] += 1
  })
  return {
    total: list.length,
    pending: unresolved.length,
    severe: byLevel.severe,
    moderate: byLevel.moderate,
    mild: byLevel.mild,
    normal: byLevel.normal,
    closed: list.filter((a) => a.resolved).length,
  }
})

function pct(value: number) {
  return total.value ? `${Math.round((value / total.value) * 100)}%` : '0%'
}

function exportCsv(kind: string) {
  window.open(careExportUrl(kind as ExportKind), '_blank')
}

const calendarCells = computed(() => {
  const [year, month] = monthKey.split('-').map(Number)
  const first = new Date(year, month - 1, 1)
  const startOffset = (first.getDay() + 6) % 7
  const days = new Date(year, month, 0).getDate()

  const careMap = new Map<string, number>()
  careEvents.value.forEach((e) => {
    if (!e.event_date?.startsWith(monthKey)) return
    careMap.set(e.event_date, (careMap.get(e.event_date) || 0) + 1)
  })
  const alertMap = new Map<string, number>()
  psych.value?.students.forEach((s) => {
    if (!s.alert_created_at) return
    const d = s.alert_created_at.slice(0, 10)
    if (!d.startsWith(monthKey)) return
    alertMap.set(d, (alertMap.get(d) || 0) + 1)
  })

  const cells: Array<{ empty?: boolean; day?: number; care?: boolean; alert?: boolean; title?: string }> = []
  for (let i = 0; i < startOffset; i += 1) cells.push({ empty: true })
  for (let day = 1; day <= days; day += 1) {
    const date = `${monthKey}-${String(day).padStart(2, '0')}`
    const care = careMap.get(date) || 0
    const alert = alertMap.get(date) || 0
    const parts = [date]
    if (care) parts.push(`关怀 ${care} 项`)
    if (alert) parts.push(`预警 ${alert} 条`)
    cells.push({ day, care: care > 0, alert: alert > 0, title: parts.join('\n') })
  }
  return cells
})

async function load() {
  loading.value = true
  try {
    const [p, c, e, a, w] = await Promise.all([
      getPsychOverview().catch(() => null),
      getCareOverview(monthKey).catch(() => null),
      getCareEvents(monthKey).catch(() => [] as CareEvent[]),
      getAlerts().catch(() => [] as CrisisAlert[]),
      adminGetWarningSummary().catch(() => null),
    ])
    psych.value = p
    care.value = c
    careEvents.value = e || []
    alerts.value = a || []
    academicWarning.value = w
  } finally {
    loading.value = false
  }
}

defineExpose({ refresh: load })
onMounted(load)
</script>

<style scoped>
.care-dash {
  display: grid;
  grid-template-columns:
    minmax(0, 1fr) 18px
    minmax(0, 1.18fr) 18px
    minmax(0, 1fr) 18px
    minmax(0, 1.18fr);
  gap: 0 2px;
  margin-bottom: 14px;
  align-items: stretch;
}

.stage-card {
  display: flex;
  flex-direction: column;
  min-width: 0;
  padding: 11px 13px;
  background: #fff;
  border: 1px solid #eef2f7;
  border-radius: 12px;
  transition: border-color 0.16s ease, box-shadow 0.16s ease, transform 0.16s ease;
}

.stage-discover,
.stage-ledger,
.stage-action { cursor: pointer; }

.stage-discover:hover,
.stage-ledger:hover,
.stage-action:hover {
  border-color: #dbe6fb;
  box-shadow: 0 6px 18px rgba(37, 99, 235, 0.07);
  transform: translateY(-1px);
}

.stage-arrow {
  display: flex;
  align-items: center;
  justify-content: center;
  align-self: center;
  width: 18px;
  height: 18px;
  border-radius: 50%;
  background: #f1f5f9;
  color: #64748b;
  font-size: 11px;
  font-weight: 600;
  flex-shrink: 0;
}

/* 阶段标题 */
.stage-head {
  display: flex;
  align-items: center;
  gap: 6px;
  min-height: 18px;
}
.stage-no {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 17px;
  height: 17px;
  border-radius: 50%;
  color: #fff;
  font-size: 10px;
  font-weight: 700;
  flex-shrink: 0;
}
.stage-discover .stage-no { background: #ef4444; }
.stage-ledger .stage-no { background: #2563eb; }
.stage-action .stage-no { background: #16a34a; }
.stage-close .stage-no { background: #64748b; }
.stage-head b { color: #111318; font-size: 12.5px; }
.stage-meta {
  margin-left: auto;
  color: #9aa0a6;
  font-size: 9.5px;
  white-space: nowrap;
}
.stage-badge {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  margin-left: auto;
  padding: 1px 7px;
  border: 1px solid rgba(22, 163, 74, 0.2);
  border-radius: 999px;
  background: rgba(22, 163, 74, 0.08);
  color: #16a34a;
  font-size: 9px;
  white-space: nowrap;
}
.stage-badge i {
  width: 4px;
  height: 4px;
  border-radius: 50%;
  background: #16a34a;
}

.stage-note {
  margin: auto 0 0;
  padding-top: 7px;
  color: #9aa0a6;
  font-size: 9.5px;
  line-height: 1.45;
}
.academic-note { color: #d97706; cursor: pointer; margin-top: 2px; padding-top: 0; }
.academic-note:hover { text-decoration: underline; }
.stage-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-top: 7px;
}
.stage-foot span { color: #9aa0a6; font-size: 9px; }
.stage-foot em {
  color: #2563eb;
  font-size: 9.5px;
  font-style: normal;
  white-space: nowrap;
}

/* ① 发现预警 */
.discover-metrics {
  display: flex;
  align-items: flex-end;
  margin: 14px 0 7px;
}
.metric-main b { color: #111318; font-size: 28px; line-height: 1; }
.metric-main span {
  display: block;
  margin-top: 3px;
  color: #6b7280;
  font-size: 9.5px;
}
.alert-levels {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 10px;
}
.alert-levels span {
  display: flex;
  align-items: center;
  gap: 4px;
  color: #6b7280;
  font-size: 9px;
  white-space: nowrap;
}
.alert-levels i {
  width: 5px;
  height: 5px;
  border-radius: 50%;
  flex-shrink: 0;
}
.alert-levels .is-severe i { background: #dc2626; }
.alert-levels .is-moderate i { background: #f59e0b; }
.alert-levels .is-mild i { background: #3b82f6; }
.alert-levels .is-normal i { background: #22c55e; }

/* ② 建立台账 */
.risk-bar {
  display: flex;
  height: 8px;
  overflow: hidden;
  border-radius: 999px;
  background: #f1f5f9;
  margin: 11px 0 9px;
}
.risk-bar i { display: block; height: 100%; }
.risk-bar .severe { background: #ef4444; }
.risk-bar .moderate { background: #f59e0b; }
.risk-bar .mild { background: #3b82f6; }
.risk-bar .normal { background: #22c55e; }
.risk-legend {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 5px 10px;
}
.risk-item {
  display: flex;
  align-items: center;
  gap: 4px;
  min-width: 0;
}
.risk-item em {
  color: #6b7280;
  font-size: 9.5px;
  font-style: normal;
}
.risk-item b {
  margin-left: auto;
  color: #111318;
  font-size: 11.5px;
}
.dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  flex-shrink: 0;
}
.dot.severe { background: #ef4444; }
.dot.moderate { background: #f59e0b; }
.dot.mild { background: #3b82f6; }
.dot.normal { background: #22c55e; }
.dot.care { background: #2563eb; }
.dot.alert { background: #dc2626; }

.ledger-flow {
  display: flex;
  align-items: center;
  gap: 4px;
  margin-top: 9px;
}
.ledger-flow span {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 1px;
  padding: 4px 2px;
  border-radius: 7px;
  background: #f8fafc;
  color: #6b7280;
  font-size: 8.5px;
  white-space: nowrap;
}
.ledger-flow b { color: #111318; font-size: 12px; }
.ledger-flow i { color: #cbd5e1; font-size: 9px; font-style: normal; }

/* ③ 干预跟进 */
.month-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 6px;
  flex: 1;
  margin-top: 10px;
}
.month-grid > div {
  display: flex;
  flex-direction: column;
  justify-content: center;
  gap: 1px;
  padding: 6px 8px;
  border-radius: 8px;
  background: #f8fafc;
}
.month-grid b { color: #111318; font-size: 16px; line-height: 1.1; }
.month-grid span { color: #6b7280; font-size: 9.5px; }

.stage-links {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
  margin-top: 8px;
}
.stage-links button {
  padding: 3px 7px;
  border: 0;
  border-radius: 999px;
  background: #f1f5f9;
  color: #475569;
  font-family: inherit;
  font-size: 9px;
  cursor: pointer;
}
.stage-links button:hover { background: #e8efff; color: #2563eb; }

/* ④ 闭环留痕 */
.close-metrics {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 4px;
  margin: 10px 0 6px;
}
.close-metrics > div {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 1px;
  padding: 4px 2px;
  border-radius: 7px;
  background: #f8fafc;
}
.close-metrics b { color: #111318; font-size: 14px; line-height: 1.1; }
.close-metrics span {
  color: #6b7280;
  font-size: 8.5px;
  white-space: nowrap;
}

.mini-cal {
  display: grid;
  grid-template-columns: repeat(7, 1fr);
  gap: 2px;
  flex: 1;
  align-content: start;
}
.mini-week {
  text-align: center;
  color: #9aa0a6;
  font-size: 8px;
  padding-bottom: 1px;
}
.mini-day {
  position: relative;
  display: grid;
  place-items: center;
  height: 16px;
  border-radius: 4px;
  background: #f8fafc;
  color: #94a3b8;
  font-size: 8.5px;
}
.mini-day.empty { background: transparent; }
.mini-day.has-care { background: #eff6ff; color: #2563eb; font-weight: 600; }
.mini-day.has-alert { background: #fef2f2; color: #dc2626; font-weight: 600; }
.mini-day.has-alert::after {
  content: '';
  position: absolute;
  right: 2px;
  top: 2px;
  width: 3px;
  height: 3px;
  border-radius: 50%;
  background: #dc2626;
}

.close-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-top: 6px;
}
.mini-legend {
  display: flex;
  gap: 7px;
  color: #9aa0a6;
  font-size: 8.5px;
}
.mini-legend span { display: flex; align-items: center; gap: 3px; }
.export-btn {
  padding: 0;
  border: 0;
  background: transparent;
  color: #2563eb;
  font-family: inherit;
  font-size: 9.5px;
  cursor: pointer;
  white-space: nowrap;
}

@media (max-width: 1180px) {
  .care-dash {
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 10px;
  }
  .stage-arrow { display: none; }
}
@media (max-width: 700px) {
  .care-dash { grid-template-columns: 1fr; }
}
</style>