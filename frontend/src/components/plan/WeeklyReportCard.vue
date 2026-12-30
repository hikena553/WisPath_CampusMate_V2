<template>
  <section class="wr-card" v-loading="loading">
    <header class="wr-head">
      <div>
        <span class="wr-kicker">WEEKLY</span>
        <h3>本周学习</h3>
        <p>{{ report?.start || '—' }} ~ {{ report?.end || '—' }}</p>
      </div>
      <span v-if="report" class="wr-delta" :class="{ 'is-up': report.comparison.learning_minutes_delta >= 0 }">
        {{ report.comparison.learning_minutes_delta >= 0 ? '+' : '' }}{{ report.comparison.learning_minutes_delta }} 分钟
        <small>较上周</small>
      </span>
    </header>

    <template v-if="report">
      <div class="wr-stats">
        <div><span>专注</span><b>{{ report.focus_minutes }}</b><small>分钟 · {{ report.focus_sessions }} 次</small></div>
        <div><span>打卡</span><b>{{ report.checkin_minutes }}</b><small>分钟 · {{ report.checkin_days }} 天</small></div>
        <div><span>活跃</span><b>{{ report.active_days }}</b><small>天</small></div>
        <div><span>任务</span><b>{{ report.task.done_rate }}%</b><small>{{ report.task.done }}/{{ report.task.total }}</small></div>
      </div>

      <div class="wr-bars">
        <div v-for="d in report.by_day" :key="d.date" class="wr-bar-col" :title="`${d.date} 打卡 ${d.minutes} 分钟 / 专注 ${d.focus_minutes} 分钟`">
          <span class="wr-bar-track">
            <i class="wr-bar-checkin" :style="{ height: barHeight(d.minutes) + 'px' }"></i>
            <i class="wr-bar-focus" :style="{ height: barHeight(d.focus_minutes) + 'px' }"></i>
          </span>
          <span class="wr-bar-day">{{ d.date.slice(8) }}</span>
        </div>
      </div>
      <div class="wr-legend">
        <span><i class="is-checkin"></i>打卡</span>
        <span><i class="is-focus"></i>专注</span>
        <span v-if="report.external_minutes">外部补录 {{ report.external_minutes }} 分钟</span>
      </div>

      <div v-if="report.tags.length || report.platforms.length" class="wr-tags">
        <span v-for="t in report.tags.slice(0, 5)" :key="t.tag" class="wr-tag">{{ t.tag }} · {{ t.minutes }}′</span>
        <span v-for="p in report.platforms.slice(0, 3)" :key="p.platform_id" class="wr-tag is-platform">{{ p.name }} · {{ p.minutes }}′</span>
      </div>
      <p v-if="report.task.overdue" class="wr-overdue">还有 {{ report.task.overdue }} 项任务逾期，建议做一次顺延调整。</p>
    </template>
    <p v-else-if="!loading" class="wr-empty">本周还没有学习记录，开始一个番茄钟吧。</p>
  </section>
</template>

<script setup lang="ts">
import type { WeeklyReport } from '@/api/plan'

const props = defineProps<{ report: WeeklyReport | null; loading?: boolean }>()

function barHeight(minutes: number) {
  const max = Math.max(1, ...(props.report?.by_day || []).map((d) => Math.max(d.minutes, d.focus_minutes)))
  return minutes ? Math.max(4, Math.round((minutes / max) * 46)) : 2
}
</script>

<style scoped>
.wr-card { background: var(--bg-card); border: 1px solid var(--border-color); border-radius: 16px; padding: 16px 18px; box-shadow: 0 1px 2px rgba(17, 19, 24, .04); }
.wr-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 12px; }
.wr-kicker { font-size: 10px; font-weight: 700; letter-spacing: .14em; color: #4d6bfe; }
.wr-head h3 { margin: 4px 0 2px; font-size: 16px; color: var(--text-primary); }
.wr-head p { margin: 0; font-size: 10.5px; color: var(--text-muted); }
.wr-delta { font-size: 13px; font-weight: 600; color: #c2600a; text-align: right; }
.wr-delta.is-up { color: #16a34a; }
.wr-delta small { display: block; font-size: 9.5px; font-weight: 400; color: var(--text-muted); }
.wr-stats { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 8px; margin: 14px 0; }
.wr-stats > div { background: var(--hover-bg); border-radius: 10px; padding: 9px 10px; display: flex; flex-direction: column; gap: 2px; }
.wr-stats span { font-size: 10px; color: var(--text-muted); }
.wr-stats b { font-size: 18px; line-height: 1.1; color: var(--text-primary); }
.wr-stats small { font-size: 9.5px; color: var(--text-muted); }
.wr-bars { display: flex; align-items: flex-end; justify-content: space-between; gap: 6px; height: 62px; padding-top: 4px; }
.wr-bar-col { flex: 1; display: flex; flex-direction: column; align-items: center; gap: 4px; }
.wr-bar-track { height: 48px; display: flex; align-items: flex-end; gap: 2px; }
.wr-bar-checkin, .wr-bar-focus { display: block; width: 5px; border-radius: 3px; }
.wr-bar-checkin { background: #c7d2fe; }
.wr-bar-focus { background: #4d6bfe; }
.wr-bar-day { font-size: 9px; color: var(--text-muted); }
.wr-legend { display: flex; align-items: center; gap: 12px; margin-top: 6px; font-size: 9.5px; color: var(--text-muted); }
.wr-legend i { display: inline-block; width: 6px; height: 6px; border-radius: 2px; margin-right: 4px; }
.wr-legend i.is-checkin { background: #c7d2fe; }
.wr-legend i.is-focus { background: #4d6bfe; }
.wr-tags { display: flex; flex-wrap: wrap; gap: 6px; margin-top: 10px; }
.wr-tag { font-size: 10px; color: var(--text-secondary); background: var(--hover-bg); border-radius: 999px; padding: 4px 8px; }
.wr-tag.is-platform { background: rgba(232, 89, 12, .08); color: #c2600a; }
.wr-overdue { margin: 8px 0 0; font-size: 10.5px; color: #c2600a; }
.wr-empty { margin: 12px 0 0; font-size: 11.5px; color: var(--text-muted); }
@media (max-width: 767px) {
  .wr-stats { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
</style>
