<template>
  <div class="drp" :class="{ 'is-embedded': embedded, 'is-open': open }">
    <!-- 加载：绵小城站在轨道里一步步整理今天 -->
    <div v-if="loading && !report" class="report-loading">
      <div class="rl-stage">
        <span class="rl-ring rl-ring-outer"></span>
        <span class="rl-ring rl-ring-inner"></span>
        <span class="rl-spark s1"></span>
        <span class="rl-spark s2"></span>
        <span class="rl-spark s3"></span>
        <div class="rl-mascot-wrap">
          <span class="rl-shadow"></span>
          <img :src="siteMascot" :alt="siteName" class="rl-mascot" draggable="false" />
        </div>
        <span class="rl-badge">AI</span>
      </div>
      <p class="rl-title">绵小城正在帮你整理今天</p>
      <p class="rl-sub">{{ loadingStep }}</p>
      <div class="rl-progress" aria-hidden="true">
        <i v-for="(_, i) in steps" :key="i" :class="{ on: i <= step }"></i>
      </div>
    </div>

    <template v-else-if="report">
      <!-- 嵌入今天页：标题行 + 展开/收起 -->
      <div v-if="embedded" class="drp-bar">
        <span class="drp-bar-title">今日报告</span>
        <span class="drp-bar-date">{{ dateText }}</span>
        <button type="button" class="drp-toggle" @click="onToggle">{{ embedded ? '展开' : (open ? '收起' : '展开') }}</button>
      </div>

      <section class="rp-hero">
        <div class="rp-hero-top">
          <div class="rp-hero-left">
            <p v-if="!embedded" class="rp-date">{{ dateText }}</p>
            <h2 class="rp-greet">{{ report.greeting }}</h2>
          </div>
          <div v-if="report.weather" class="rp-weather" :title="`${report.weather.city} 实时天气`">
            <span class="rp-weather-emoji">{{ report.weather.emoji }}</span>
            <div class="rp-weather-main">
              <span class="rp-weather-temp">{{ report.weather.temp }}℃</span>
              <span class="rp-weather-desc">{{ report.weather.desc }}</span>
            </div>
            <span class="rp-weather-range">{{ report.weather.low }}~{{ report.weather.high }}℃<br />降水 {{ report.weather.rain }}%</span>
          </div>
          <div v-else class="rp-weather rp-weather-off">
            <span class="rp-weather-emoji">🌡️</span>
            <div class="rp-weather-main"><span class="rp-weather-desc">天气暂不可用</span></div>
          </div>
        </div>
        <div class="rp-chips">
          <span class="rp-chip" :style="{ '--chip-c': report.mood?.color || '#9aa0a8' }">
            <span class="rp-chip-emoji">{{ report.mood?.emoji || '🙂' }}</span>
            <template v-if="!report.mood || report.mood.from === 'none'">还没记录心情</template>
            <template v-else-if="report.mood.from === 'last_night'">昨晚 · {{ report.mood.label }}</template>
            <template v-else>今天 · {{ report.mood.label }}</template>
          </span>
          <button type="button" class="rp-chip rp-chip-btn" @click="refresh">
            <AiMascotMark :size="12" />重新生成
          </button>
        </div>
        <div class="rp-hero-meta">
          <span><b>{{ report.sections.length }}</b> 个报告板块</span>
          <span><b>{{ suggestions.length }}</b> 条计划建议</span>
          <span><b>{{ report.fortune.score }}</b> 今日状态分</span>
        </div>
      </section>

      <!-- 折叠时给一句运势摘要，保持 AI 提醒的信息量 -->
      <p v-if="embedded && !open" class="drp-peek">
        今日运势 <b>{{ report.fortune.level }} · {{ report.fortune.score }} 分</b>
        <template v-if="report.fortune.keyword"> · 关键词 {{ report.fortune.keyword }}</template>
      </p>

      <template v-if="open">
        <section class="rp-fortune" :class="'rp-tone-' + fortuneTone(report.fortune.level)">
          <div class="rp-fortune-head">
            <div class="rp-fortune-title">
              <span class="rp-fortune-label">今日运势</span>
              <span class="rp-fortune-level">{{ report.fortune.level }}</span>
            </div>
            <span class="rp-fortune-score">{{ report.fortune.score }}<small>分</small></span>
          </div>
          <div class="rp-fortune-meter" aria-hidden="true">
            <i :style="{ width: report.fortune.score + '%' }"></i>
          </div>
          <p class="rp-fortune-key"><i class="rp-fortune-dot"></i>今日关键词 · {{ report.fortune.keyword }}</p>
          <p v-if="report.fortune.summary" class="rp-fortune-summary">{{ report.fortune.summary }}</p>
          <div class="rp-fortune-meta">
            <div class="rp-fortune-meta-item">
              <small>幸运色</small>
              <span>{{ report.fortune.lucky_color }}</span>
            </div>
            <div class="rp-fortune-meta-item">
              <small>幸运时段</small>
              <span>{{ report.fortune.lucky_time }}</span>
            </div>
          </div>
        </section>

        <div class="rp-flow">
          <section v-for="sec in report.sections" :key="sec.key" class="rp-sec">
            <div class="rp-sec-head">
              <span class="rp-sec-ico">{{ sectionIcon(sec.key) }}</span>
              <h3 class="rp-sec-title">{{ sec.title }}</h3>
            </div>
            <p v-for="(line, li) in sec.items" :key="li" class="rp-sec-line">
              <RichMarkText :text="line" />
            </p>
          </section>
        </div>

        <section class="rp-sec rp-suggest">
          <div class="rp-sec-head">
            <span class="rp-sec-ico">🎯</span>
            <h3 class="rp-sec-title">可以加入今天要做的建议</h3>
            <span class="ai-sec-count">{{ suggestions.length }} 条</span>
          </div>
          <ul v-if="suggestions.length" class="ai-action-list">
            <li v-for="(a, i) in suggestions" :key="i" class="ai-action">
              <span class="ai-prio" :style="{ background: prioMeta(a.priority).bg, color: prioMeta(a.priority).ink }">{{ prioMeta(a.priority).label }}</span>
              <div class="ai-action-main">
                <p class="ai-action-title">
                  <span v-if="a.when" class="ai-action-when">{{ a.when }}</span>{{ a.title }}
                </p>
                <p class="ai-action-content"><RichMarkText :text="a.content" /></p>
                <button v-if="!added[i]" type="button" class="ai-add-btn" @click="addToPlan(a, i)">＋ 加入今天要做</button>
                <span v-else class="ai-added">✓ 已加入今天要做</span>
              </div>
            </li>
          </ul>
          <p v-else class="ai-empty">今天状态不错，暂时没有需要额外加入计划的事。</p>
        </section>

        <div class="rp-export-row">
          <button type="button" class="rp-export-btn" @click="exportReport">
            <el-icon :size="12"><Download /></el-icon>一键导出
          </button>
        </div>
      </template>
    </template>

    <p v-else class="ai-empty">今日报告暂时生成失败，稍后再试。</p>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { Download } from '@element-plus/icons-vue'
import AiMascotMark from '@/components/common/AiMascotMark.vue'
import RichMarkText from '@/components/common/RichMarkText.vue'
import { useSiteConfig } from '@/composables/useSiteConfig'
import { fetchDailyReport, type DailyReport } from '@/api/agent'
import { createQuickTask, getPlans, createTask } from '@/api/plan'

const props = withDefaults(defineProps<{
  /** 嵌进今天页 AI 提醒横幅：无外框、只露摘要，点「展开」交给父级弹窗看完整报告 */
  embedded?: boolean
}>(), { embedded: false })
const emit = defineEmits<{ expand: [] }>()

const { siteMascot, siteName } = useSiteConfig()

const report = ref<DailyReport | null>(null)
const loading = ref(false)
const open = ref(!props.embedded)
const added = ref<Record<number, boolean>>({})

/** 嵌在 AI 提醒里时不在原位展开（会把整行撑高），交给父级弹窗承载完整报告 */
function onToggle() {
  if (props.embedded) { emit('expand'); return }
  open.value = !open.value
}

/** 通知类动作只是告知（请假审批、上课提醒、里程碑通报），不能一键变任务 */
const NOTICE_TRIGGERS = new Set([
  'leave_pending', 'leave_result', 'class_soon', 'class_today',
  'notification', 'escalation', 'crisis_escalation',
  'milestone_reached', 'prolonged_inactivity', 'growth_record_gap',
])
const suggestions = computed(() =>
  (report.value?.suggestions ?? []).filter((s) => !NOTICE_TRIGGERS.has(s.trigger)),
)

// 加载动画文案：让等待过程像「绵小城」真的在一步步干活
const steps = ['读取今天的打卡与心情', '盘点任务和成长积累', '结合实时天气', '排好今天的学习节奏', '把重点标出来']
const step = ref(0)
const loadingStep = computed(() => steps[step.value] ?? steps[0])
let stepTimer: ReturnType<typeof setInterval> | null = null
watch(loading, (busy) => {
  if (stepTimer) { clearInterval(stepTimer); stepTimer = null }
  step.value = 0
  if (!busy) return
  stepTimer = setInterval(() => {
    if (step.value < steps.length - 1) step.value += 1
  }, 1400)
})
onUnmounted(() => { if (stepTimer) clearInterval(stepTimer) })

async function load() {
  loading.value = true
  try {
    const data = await fetchDailyReport()
    // 接口异常时可能返回 [] / {}，先做结构校验，避免整块读 fortune.level 崩溃
    if (data && !Array.isArray(data) && data.fortune && data.date) {
      report.value = data
      added.value = {}
    }
  } finally {
    loading.value = false
  }
}
function refresh() { void load() }
onMounted(load)

const dateText = computed(() => {
  const d = report.value?.date
  if (!d) return ''
  const week = ['周日', '周一', '周二', '周三', '周四', '周五', '周六'][new Date(`${d}T00:00:00`).getDay()]
  return `${d} ${week}`
})

function sectionIcon(key: string): string {
  return ({ review: '🪵', today: '🗓', mood: '💗', task: '🎯', weather: '🌦', achievement: '🏆' } as Record<string, string>)[key] || '·'
}

/** 运势等级 → 配色档位（上签喜庆、平签稳重、缓行签柔和，不用红色渲染负向） */
function fortuneTone(level: string): 'great' | 'good' | 'mid' | 'soft' {
  if (level.includes('上上')) return 'great'
  if (level.includes('上')) return 'good'
  if (level.includes('中')) return 'mid'
  return 'soft'
}

/** 优先级 → 徽标样式（数字越大越紧急） */
function prioMeta(p: number): { label: string; bg: string; ink: string } {
  if (p >= 4) return { label: '紧急', bg: '#fdeaea', ink: '#c0392b' }
  if (p >= 3) return { label: '需关注', bg: '#fdf3e3', ink: '#b45309' }
  return { label: '提示', bg: '#e8f1fa', ink: '#0369a1' }
}

function fmtDate(d: Date) {
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
}

type ReportSuggestion = DailyReport['suggestions'][number]

/** 把一条建议变成「今天要做」的一条任务 */
async function addToPlan(a: ReportSuggestion, i: number) {
  const due = fmtDate(new Date())
  try {
    await createQuickTask({ title: a.title, note: a.content, due_date: due })
  } catch (e: any) {
    // 后端尚未更新到 quick-task 时，退回到「挂到进行中计划」的普通任务
    try {
      const plans = await getPlans('active')
      const plan = plans[0]
      if (!plan) throw new Error('no active plan')
      await createTask({ plan_id: plan.id, title: a.title, description: a.content, due_date: due, priority: 'medium' })
    } catch {
      ElMessage.error(e?.response?.data?.detail || '加入失败，请重试')
      return
    }
  }
  added.value = { ...added.value, [i]: true }
  ElMessage.success('已加入今天要做')
}

/** 去掉报告里的标注记号，导出为纯文本 */
function stripMarks(text: string): string {
  return text
    .replace(/==([^=]+)==/g, '$1')
    .replace(/__([^_]+)__/g, '$1')
    .replace(/\*\*([^*]+)\*\*/g, '$1')
}

/** 一键导出今日报告为 Markdown 文件 */
function exportReport() {
  const r = report.value
  if (!r) return
  const w = r.weather
  const lines: string[] = []
  lines.push(`# AI 今日报告 · ${dateText.value}`, '', r.greeting)
  if (w) lines.push(`天气：${w.city} ${w.temp}℃ ${w.desc}（${w.low}~${w.high}℃，降水 ${w.rain}%）`)
  const moodText = r.mood.from === 'none' ? '还没记录心情' : r.mood.from === 'last_night' ? `昨晚 · ${r.mood.label}` : `今天 · ${r.mood.label}`
  lines.push(`心情：${moodText}`)

  lines.push('', `## 今日运势 · ${r.fortune.level} ${r.fortune.score} 分`)
  if (r.fortune.keyword) lines.push(`关键词：${r.fortune.keyword}`)
  if (r.fortune.summary) lines.push(r.fortune.summary)
  lines.push(`幸运色：${r.fortune.lucky_color}　幸运时段：${r.fortune.lucky_time}`)

  for (const sec of r.sections) {
    lines.push('', `## ${sec.title}`)
    for (const item of sec.items) lines.push(`- ${stripMarks(item)}`)
  }
  if (suggestions.value.length) {
    lines.push('', '## 可以加入今天要做的建议')
    for (const s of suggestions.value) lines.push(`- ${s.title}：${stripMarks(s.content)}`)
  }

  const blob = new Blob([lines.join('\n')], { type: 'text/markdown;charset=utf-8' })
  const a = document.createElement('a')
  a.href = URL.createObjectURL(blob)
  a.download = `AI今日报告_${r.date}.md`
  document.body.appendChild(a)
  a.click()
  setTimeout(() => { URL.revokeObjectURL(a.href); a.remove() }, 1500)
  ElMessage.success('已导出今日报告')
}
</script>

<style scoped>
.drp { display: flex; flex-direction: column; }
.drp.is-embedded { margin-top: 4px; padding-top: 14px; border-top: 1px solid #eef0f3; }

/* ── 嵌入标题行 ── */
.drp-bar { display: flex; align-items: baseline; gap: 8px; margin-bottom: 8px; }
.drp-bar-title { font-size: 13px; font-weight: 650; color: var(--stu-ink, #111318); }
.drp-bar-date { font-size: 11px; color: var(--stu-subtle, #9aa0a6); }
.drp-toggle {
  margin-left: auto; padding: 2px 8px;
  border: 0; border-radius: 6px; background: transparent;
  color: var(--stu-primary, #4d6bfe); font-size: 12px; font-family: inherit; cursor: pointer;
}
.drp-toggle:hover { background: var(--stu-primary-weak, #eef2ff); }
.drp-peek { margin: 8px 0 0; font-size: 11.5px; line-height: 1.6; color: var(--stu-muted, #6b7280); }
.drp-peek b { color: var(--stu-ink-2, #374151); font-weight: 600; }

/* ── 加载动画 ── */
.report-loading {
  display: flex; flex-direction: column; align-items: center; justify-content: center;
  padding: 28px 16px 32px; text-align: center;
}
.rl-stage { position: relative; width: 116px; height: 116px; display: flex; align-items: center; justify-content: center; margin-bottom: 14px; }
.rl-ring { position: absolute; border-radius: 50%; }
.rl-ring-outer { inset: 0; border: 1px dashed rgba(99, 91, 201, 0.24); animation: rlSpin 9s linear infinite; }
.rl-ring-inner {
  inset: 17px; border: 1px solid rgba(20, 23, 26, 0.05);
  background: radial-gradient(circle at 50% 44%, #f3f4fc 0%, #fafbfc 62%, rgba(250, 251, 252, 0) 74%);
  animation: rlPulse 2.6s ease-in-out infinite;
}
.rl-mascot-wrap { position: relative; width: 64px; height: 64px; z-index: 2; animation: rlBob 2.2s ease-in-out infinite; }
.rl-mascot { display: block; width: 100%; height: 100%; object-fit: contain; filter: drop-shadow(0 6px 10px rgba(20, 23, 26, 0.1)); user-select: none; -webkit-user-drag: none; }
.rl-shadow {
  position: absolute; left: 50%; bottom: -8px; width: 34px; height: 7px;
  transform: translateX(-50%); border-radius: 50%;
  background: radial-gradient(ellipse, rgba(20, 23, 26, 0.16), rgba(20, 23, 26, 0) 70%);
  animation: rlShadow 2.2s ease-in-out infinite;
}
.rl-badge {
  position: absolute; right: 16px; top: 22px; z-index: 3;
  display: flex; align-items: center; justify-content: center;
  min-width: 20px; height: 20px; padding: 0 4px;
  border-radius: 6px; background: #14171a; color: #fff;
  font-size: 9px; font-weight: 700; letter-spacing: 0.04em;
  animation: rlBadge 2.2s ease-in-out infinite;
}
.rl-spark { position: absolute; width: 4px; height: 4px; border-radius: 50%; background: #c9c5f2; }
.rl-spark.s1 { left: 14px; top: 26px; animation: rlTwinkle 2.4s ease-in-out infinite; }
.rl-spark.s2 { right: 20px; bottom: 26px; width: 3px; height: 3px; animation: rlTwinkle 2.4s 0.6s ease-in-out infinite; }
.rl-spark.s3 { left: 24px; bottom: 20px; width: 2.5px; height: 2.5px; animation: rlTwinkle 2.4s 1.2s ease-in-out infinite; }
.rl-title { margin: 0; font-size: 13.5px; font-weight: 600; color: var(--stu-ink, #14171a); }
.rl-sub { min-height: 17px; margin: 5px 0 0; font-size: 12px; color: var(--stu-subtle, #9aa0a8); }
.rl-progress { display: flex; gap: 5px; margin-top: 12px; }
.rl-progress i { width: 16px; height: 3px; border-radius: 999px; background: #e9ebee; transition: width 0.3s ease, background 0.3s ease; }
.rl-progress i.on { width: 20px; background: #14171a; }
@keyframes rlSpin { to { transform: rotate(360deg); } }
@keyframes rlPulse { 0%, 100% { transform: scale(0.96); opacity: 0.8; } 50% { transform: scale(1.04); opacity: 1; } }
@keyframes rlBob { 0%, 100% { transform: translateY(2px) rotate(-1.5deg); } 50% { transform: translateY(-5px) rotate(1.5deg); } }
@keyframes rlShadow { 0%, 100% { transform: translateX(-50%) scaleX(1); opacity: 0.55; } 50% { transform: translateX(-50%) scaleX(0.7); opacity: 0.26; } }
@keyframes rlBadge { 0%, 100% { transform: translateY(0); } 50% { transform: translateY(-3px); } }
@keyframes rlTwinkle { 0%, 100% { opacity: 0.2; transform: scale(0.7); } 50% { opacity: 0.9; transform: scale(1.3); } }
@media (prefers-reduced-motion: reduce) {
  .rl-ring-outer, .rl-ring-inner, .rl-mascot-wrap, .rl-shadow, .rl-badge, .rl-spark { animation: none; }
}

/* ── 顶部主视觉：问候 + 实时天气 + 心情胶囊 ── */
.rp-hero {
  position: relative; overflow: hidden;
  padding: 16px 16px 14px; border-radius: 18px;
  background:
    radial-gradient(120% 90% at 100% 0%, rgba(124, 108, 240, 0.16), transparent 60%),
    radial-gradient(100% 80% at 0% 100%, rgba(255, 196, 120, 0.16), transparent 62%),
    linear-gradient(160deg, #f7f8ff 0%, #fbf9f6 100%);
  border: 1px solid rgba(124, 108, 240, 0.10);
}
.rp-hero-top { display: flex; align-items: flex-start; justify-content: space-between; gap: 10px; }
.rp-hero-left { min-width: 0; flex: 1; }
.rp-date { margin: 0; font-size: 11px; letter-spacing: 0.06em; color: var(--stu-subtle, #9aa0a8); }
.rp-greet { margin: 5px 0 0; font-size: 19px; line-height: 25px; font-weight: 700; color: var(--stu-ink, #14171a); }
.rp-weather {
  flex: none; display: flex; align-items: center; gap: 7px;
  padding: 8px 10px; border-radius: 12px;
  background: rgba(255, 255, 255, 0.78);
  box-shadow: 0 1px 3px rgba(20, 23, 26, 0.05);
}
.rp-weather-emoji { font-size: 20px; line-height: 1; }
.rp-weather-main { display: flex; flex-direction: column; gap: 1px; }
.rp-weather-temp { font-size: 15px; font-weight: 700; color: var(--stu-ink, #14171a); line-height: 17px; }
.rp-weather-desc { font-size: 10.5px; color: var(--stu-subtle, #9aa0a8); line-height: 13px; }
.rp-weather-range { font-size: 10px; line-height: 14px; color: var(--stu-subtle, #9aa0a8); text-align: right; }
.rp-weather-off { opacity: 0.72; }

.rp-chips { display: flex; align-items: center; gap: 8px; margin-top: 12px; flex-wrap: wrap; }
.rp-chip {
  display: inline-flex; align-items: center; gap: 5px;
  padding: 4px 10px; border-radius: 999px;
  background: color-mix(in srgb, var(--chip-c, #9db4c8) 16%, #ffffff);
  color: var(--chip-c, #6b7d92);
  font-size: 11.5px; font-weight: 600; line-height: 16px;
  border: 1px solid color-mix(in srgb, var(--chip-c, #9db4c8) 34%, transparent);
}
.rp-chip-emoji { font-size: 13px; line-height: 1; }
.rp-chip-btn {
  --chip-c: #7c6cf0;
  cursor: pointer; font-family: inherit;
  -webkit-tap-highlight-color: transparent;
}
.rp-chip-btn:active { transform: scale(0.97); }
.rp-hero-meta { display: flex; flex-wrap: wrap; gap: 6px 16px; margin-top: 12px; font-size: 11px; color: var(--stu-subtle, #9aa0a8); }
.rp-hero-meta b { margin-right: 2px; color: var(--stu-ink-2, #5b6472); font-weight: 650; }

/* ── 运势卡：中性底 + 单色点缀 ── */
.rp-fortune {
  --fc: #6b8399; --fc-soft: #f0f3f6;
  margin-top: 12px; padding: 13px 14px 12px;
  border: 1px solid var(--stu-border, #e9ebee); border-radius: 16px;
  background: var(--stu-surface, #fff);
  color: var(--stu-ink, #14171a);
}
.rp-tone-great { --fc: #b07c24; --fc-soft: #faf3e3; }
.rp-tone-good { --fc: #97732c; --fc-soft: #f8f4e9; }
.rp-tone-mid { --fc: #5b54c9; --fc-soft: #f1effc; }
.rp-tone-soft { --fc: #6b8399; --fc-soft: #eff3f6; }
.rp-fortune-head { display: flex; align-items: center; justify-content: space-between; gap: 10px; }
.rp-fortune-title { display: flex; align-items: center; gap: 8px; min-width: 0; }
.rp-fortune-label { font-size: 11px; letter-spacing: 0.06em; color: var(--stu-subtle, #9aa0a8); }
.rp-fortune-level {
  padding: 2px 8px; border-radius: 999px;
  background: var(--fc-soft); color: var(--fc);
  font-size: 12px; font-weight: 600; line-height: 17px;
}
.rp-fortune-score {
  font-size: 24px; font-weight: 800; line-height: 1;
  letter-spacing: -0.02em; color: var(--fc);
  font-variant-numeric: tabular-nums;
}
.rp-fortune-score small { margin-left: 2px; font-size: 10px; font-weight: 500; color: var(--stu-subtle, #9aa0a8); }
.rp-fortune-meter { height: 3px; margin-top: 10px; border-radius: 999px; background: #f0f2f4; overflow: hidden; }
.rp-fortune-meter i { display: block; height: 100%; border-radius: 999px; background: var(--fc); opacity: 0.78; }
.rp-fortune-key {
  display: flex; align-items: center; gap: 6px;
  margin: 10px 0 0; font-size: 12px; font-weight: 600; color: var(--stu-ink, #14171a);
}
.rp-fortune-dot { width: 5px; height: 5px; border-radius: 50%; background: var(--fc); flex: none; }
.rp-fortune-summary { margin: 5px 0 0; font-size: 12px; line-height: 18px; color: var(--stu-ink-2, #5b6472); }
.rp-fortune-meta { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px; margin-top: 10px; }
.rp-fortune-meta-item {
  display: flex; flex-direction: column; gap: 1px; min-width: 0;
  padding: 7px 9px; border-radius: 10px;
  background: var(--fc-soft);
}
.rp-fortune-meta-item small { font-size: 10px; color: var(--stu-subtle, #9aa0a8); }
.rp-fortune-meta-item span {
  font-size: 12px; font-weight: 600; color: var(--stu-ink, #14171a);
  overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
}

/* ── 报告正文 ── */
.rp-sec { padding: 15px 0 3px; }
.rp-sec + .rp-sec { border-top: 1px solid var(--stu-border, #e9ebee); }
.rp-sec-head { display: flex; align-items: center; gap: 7px; margin-bottom: 7px; }
.rp-sec-ico { font-size: 14px; line-height: 1; }
.rp-sec-title { margin: 0; font-size: 14.5px; font-weight: 600; color: var(--stu-ink, #14171a); }
.rp-sec-line { margin: 0 0 7px; font-size: 13px; line-height: 20px; color: var(--stu-ink-2, #5b6472); }
.rp-sec-line:last-child { margin-bottom: 0; }

/* ── 建议卡：时段 + 优先级，动作按钮保持中性 ── */
.rp-suggest { padding-bottom: 4px; }
.ai-sec-count { font-size: 12px; color: var(--stu-subtle, #9aa0a8); }
.ai-action-list { list-style: none; margin: 0; padding: 0; }
.ai-action { display: flex; gap: 10px; padding: 10px 0; }
.ai-action + .ai-action { border-top: 1px solid var(--stu-border, #e9ebee); }
.ai-prio {
  flex: none; align-self: flex-start; margin-top: 1px;
  padding: 1px 6px; border-radius: 5px;
  font-size: 10px; line-height: 15px; font-weight: 600;
  white-space: nowrap;
}
.ai-action-main { flex: 1; min-width: 0; }
.ai-action-title { margin: 0; font-size: 13.5px; font-weight: 600; color: var(--stu-ink, #14171a); line-height: 19px; }
.ai-action-when {
  display: inline-block; margin-right: 6px; padding: 1px 5px;
  border-radius: 5px; background: #f3f4f6;
  color: var(--stu-ink-2, #5b6472);
  font-size: 10.5px; font-weight: 500; line-height: 15px;
  vertical-align: 1px;
}
.ai-action-content { margin: 2px 0 0; font-size: 12.5px; line-height: 18px; color: var(--stu-ink-2, #5b6472); }
.ai-add-btn {
  margin-top: 8px; padding: 5px 12px;
  border: 1px solid var(--stu-border, #e9ebee); border-radius: 8px;
  background: var(--stu-surface, #ffffff);
  font-family: inherit; font-size: 12px; color: #3730a3; cursor: pointer;
  -webkit-tap-highlight-color: transparent;
}
.ai-add-btn:active { transform: scale(0.97); }
.ai-added { display: inline-block; margin-top: 8px; font-size: 12px; color: #15803d; }
.ai-empty { margin: 8px 0 4px; font-size: 13px; color: var(--stu-subtle, #9aa0a8); }
.rp-export-row { display: flex; justify-content: flex-end; margin-top: 14px; }
.rp-export-btn {
  display: inline-flex; align-items: center; gap: 4px;
  padding: 6px 12px;
  border: 1px solid var(--stu-border, #e9ebee); border-radius: 9px;
  background: transparent; color: var(--stu-ink-2, #5b6472);
  font-family: inherit; font-size: 12px; cursor: pointer;
  -webkit-tap-highlight-color: transparent;
}
.rp-export-btn:active { transform: scale(0.97); background: #f7f8f9; }

/* ── 嵌入今天页：折叠态压成两行摘要（问候/天气 + 运势），展开再恢复完整报告 ── */
.drp.is-embedded { margin-top: 2px; padding-top: 12px; border-top: 1px solid #eef0f3; }
.drp.is-embedded .drp-bar { margin-bottom: 6px; }
/* 嵌入态加载收成一行，避免首屏把 AI 提醒卡撑高 */
.drp.is-embedded .report-loading { flex-direction: row; justify-content: flex-start; gap: 10px; padding: 8px 0 10px; text-align: left; }
.drp.is-embedded .rl-stage { width: 40px; height: 40px; margin-bottom: 0; }
.drp.is-embedded .rl-mascot-wrap { width: 26px; height: 26px; }
.drp.is-embedded .rl-ring-outer, .drp.is-embedded .rl-spark, .drp.is-embedded .rl-shadow { display: none; }
.drp.is-embedded .rl-ring-inner { inset: 3px; }
.drp.is-embedded .rl-badge { display: none; }
.drp.is-embedded .rl-title { font-size: 12.5px; }
.drp.is-embedded .rl-sub { min-height: 0; margin-top: 2px; font-size: 11px; }
.drp.is-embedded .rl-progress { display: none; }
.drp.is-embedded .rp-hero {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  gap: 7px 18px;
  align-items: center;
  padding: 0; border: 0; border-radius: 0; background: transparent;
}
.drp.is-embedded .rp-hero-top { display: contents; }
.drp.is-embedded .rp-hero-left { grid-column: 1; grid-row: 1; }
.drp.is-embedded .rp-weather { grid-column: 2; grid-row: 1; padding: 6px 9px; border-radius: 10px; background: #f7f8fa; box-shadow: none; }
.drp.is-embedded .rp-weather-emoji { font-size: 17px; }
.drp.is-embedded .rp-weather-temp { font-size: 13.5px; }
.drp.is-embedded .rp-greet { margin: 0; font-size: 15px; line-height: 21px; }
.drp.is-embedded .rp-chips,
.drp.is-embedded .rp-hero-meta { display: none; }
.drp.is-embedded .drp-peek { margin-top: 6px; }
.drp.is-embedded .rp-fortune { margin-top: 10px; }
.drp.is-embedded .rp-sec:first-child { padding-top: 12px; }
.drp.is-embedded .rp-suggest { padding-top: 12px; }

/* 展开：恢复单列完整报告（心情胶囊、报告 meta 重新出现） */
.drp.is-embedded.is-open .rp-hero { display: block; }
.drp.is-embedded.is-open .rp-hero-top { display: flex; }
.drp.is-embedded.is-open .rp-chips { display: flex; margin-top: 10px; }
.drp.is-embedded.is-open .rp-hero-meta { display: flex; margin-top: 9px; }
.drp.is-embedded.is-open .drp-peek { display: none; }

/* 深色：今天页与 AI 提醒一起变暗 */
html.dark .drp.is-embedded { border-top-color: #262b34; }
html.dark .drp .rp-hero { background: transparent; border-color: #2a2f39; }
html.dark .drp .rp-greet { color: var(--stu-ink, #e8eaee); }
html.dark .drp .rp-weather { background: #22272f; box-shadow: none; }
html.dark .drp .rp-fortune { background: var(--stu-surface, #1a1d23); border-color: #2a2f39; }
html.dark .drp .rp-sec + .rp-sec { border-top-color: #262b34; }
html.dark .drp .rp-sec-title { color: var(--stu-ink, #e8eaee); }
html.dark .drp .rp-sec-line { color: var(--stu-muted, #9aa3af); }
html.dark .drp .ai-action + .ai-action { border-top-color: #262b34; }
html.dark .drp .ai-action-title { color: var(--stu-ink, #e8eaee); }
html.dark .drp .ai-action-when { background: #262b34; color: #9aa3af; }
html.dark .drp .ai-add-btn { background: #22272f; border-color: #2f3540; color: #aab9ff; }
html.dark .drp .rp-export-btn { border-color: #2f3540; color: #9aa3af; }
html.dark .drp .rp-date,
html.dark .drp .rp-fortune-label,
html.dark .drp .ai-sec-count,
html.dark .drp .ai-empty { color: #727b87; }
html.dark .drp .rp-fortune-level { background: rgba(255, 255, 255, .07); color: #c6ccd5; }
html.dark .drp .rp-fortune-key { color: #e8eaee; }
html.dark .drp .rp-fortune-summary,
html.dark .drp .ai-action-content { color: #9aa3af; }
html.dark .drp .rp-fortune-meta-item { background: #22272f; }
html.dark .drp .rp-fortune-meta-item small { color: #727b87; }
html.dark .drp .rp-fortune-meta-item span { color: #e8eaee; }
html.dark .drp .rp-chip { background: #22272f; border-color: #2f3540; color: #9aa3af; }
html.dark .drp .rp-chip-btn { background: #262b34; }
html.dark .drp .drp-peek { color: #9aa3af; }
html.dark .drp .rl-progress i { background: #2a2f39; }
html.dark .drp .rl-progress i.on { background: #e8eaee; }
html.dark .drp .rl-ring-inner { background: radial-gradient(circle at 50% 44%, #22262e 0%, #1a1d23 62%, rgba(26, 29, 35, 0) 74%); border-color: rgba(255, 255, 255, .05); }
</style>
