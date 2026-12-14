<!-- 管理端 · 心理关怀台账：风险分层、状态线、打卡日历、处理进度、AI 关怀指令 -->
<template>
  <div class="psy-panel">
    <!-- 筛选 -->
    <div class="psy-toolbar">
      <div class="psy-filter" role="tablist" aria-label="风险等级">
        <button
          v-for="opt in riskOptions"
          :key="opt.value"
          type="button"
          role="tab"
          :aria-selected="riskFilter === opt.value"
          class="psy-filter-item"
          :class="{ active: riskFilter === opt.value }"
          @click="riskFilter = opt.value"
        >{{ opt.label }}<em>{{ opt.count }}</em></button>
      </div>
      <el-input v-model="keyword" clearable placeholder="搜索学生 / 学号 / 班级" style="width: 230px">
        <template #prefix><el-icon><Search /></el-icon></template>
      </el-input>
      <el-button :icon="RefreshCw" :loading="loading" @click="loadOverview">刷新</el-button>
      <el-button @click="exportLedger">导出 CSV</el-button>
      <span class="psy-total">共 {{ filteredRows.length }} 人</span>
    </div>

    <!-- 学生心理台账 -->
    <el-table
      v-loading="loading"
      :data="pagedRows"
      stripe
      class="psy-table"
      @row-click="openDetail"
    >
      <el-table-column label="学生" min-width="170">
        <template #default="{ row }">
          <div class="psy-person">
            <span class="psy-avatar" :class="`is-${row.risk_level}`">{{ row.name?.slice(0, 1) }}</span>
            <div class="psy-person-info">
              <b>{{ row.name }}</b>
              <em>{{ row.username }} · {{ row.class_name || '未分班' }}</em>
            </div>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="风险" width="110">
        <template #default="{ row }">
          <el-tag size="small" :type="riskTagType(row.risk_level)" effect="dark">{{ row.risk_label }}</el-tag>
          <div class="psy-score">{{ row.risk_score }} 分</div>
        </template>
      </el-table-column>
      <el-table-column label="心理状态" width="125">
        <template #default="{ row }">
          <div class="psy-emotion">
            <span>{{ emoji(row.last_emotion) }}</span>
            <div>
              <b>{{ row.last_emotion_label || '暂无记录' }}</b>
              <em>心理风险 {{ row.psychological_risk }}</em>
            </div>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="打卡" width="110">
        <template #default="{ row }">
          <div class="psy-checkin"><b>{{ row.checkin_7d }}</b> 次 / 7天</div>
          <div class="psy-checkin-sub">30天 {{ row.checkin_30d }} 次</div>
        </template>
      </el-table-column>
      <el-table-column label="处理进度" width="115">
        <template #default="{ row }">
          <el-tag size="small" :type="processTagType(row.process_stage)" effect="light">
            {{ row.process_label }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="最近评估" width="110">
        <template #default="{ row }">{{ row.snapshot_date || '—' }}</template>
      </el-table-column>
      <el-table-column label="最新预警" min-width="180" show-overflow-tooltip>
        <template #default="{ row }">
          <span v-if="row.alert_summary" class="psy-alert-text">{{ row.alert_summary }}</span>
          <span v-else class="psy-muted">暂无</span>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="95" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" size="small" @click.stop="openDetail(row)">查看台账</el-button>
        </template>
      </el-table-column>
      <template #empty><el-empty description="暂无学生数据" /></template>
    </el-table>

    <div v-if="filteredRows.length > pageSize" class="psy-pager">
      <el-pagination
        v-model:current-page="page"
        v-model:page-size="pageSize"
        :page-sizes="[15, 30, 50]"
        :total="filteredRows.length"
        layout="total, sizes, prev, pager, next"
      />
    </div>

    <!-- 学生详情抽屉 -->
    <el-drawer v-model="detailOpen" title="心理关怀台账" size="920px" destroy-on-close append-to-body>
      <div v-loading="detailLoading" class="psy-detail">
        <template v-if="detail">
          <header class="dp-head">
            <div class="dp-person">
              <span class="dp-avatar" :class="`is-${detail.risk.level}`">{{ detail.student.name?.slice(0, 1) }}</span>
              <div>
                <h3>{{ detail.student.name }}</h3>
                <p>{{ detail.student.username }} · {{ detail.student.class_name || '未分班' }}</p>
              </div>
            </div>
            <div class="dp-head-tags">
              <el-tag :type="riskTagType(detail.risk.level)" effect="dark">{{ detail.risk.label }}</el-tag>
              <el-tag :type="processTagType(detail.process.stage)" effect="light">{{ detail.process.label }}</el-tag>
              <span class="dp-score">综合风险 {{ detail.risk.score }}</span>
            </div>
            <div class="dp-head-actions">
              <el-button size="small" @click="openLedger">记录台账</el-button>
              <el-button size="small" @click="requestVisit">家访登记</el-button>
              <el-button size="small" @click="dpTab = 'relation'">关系图</el-button>
              <el-button v-if="processAlert" size="small" type="warning" plain @click="openIntervene">登记干预</el-button>
              <el-button
                v-if="canClose"
                size="small"
                type="success"
                plain
                @click="closeAlert"
              >闭环</el-button>
              <el-button size="small" type="primary" @click="dpTab = 'ai'">AI 关怀</el-button>
            </div>
          </header>

          <!-- 处理进度 -->
          <section class="dp-steps">
            <div
              v-for="(step, i) in detail.process.steps"
              :key="step.key"
              class="dp-step"
              :class="{ done: step.done, current: !step.done && detail.process.current_key === step.key }"
            >
              <span class="dp-step-dot">{{ step.done ? '✓' : i + 1 }}</span>
              <div class="dp-step-copy">
                <b>{{ step.label }}</b>
                <em>{{ step.at ? fmtDate(step.at) : '—' }}</em>
                <p :title="step.note">{{ step.note }}</p>
              </div>
            </div>
          </section>

          <el-tabs v-model="dpTab" class="dp-tabs">
            <!-- 心理状态线 -->
            <el-tab-pane label="心理状态线" name="timeline">
              <VChart
                v-if="riskOption"
                :option="riskOption"
                autoresize
                style="width: 100%; height: 280px"
              />
              <el-empty v-else description="暂无画像快照" :image-size="70" />
              <div v-if="latestInsights.length" class="dp-insights">
                <h4>最新画像洞察</h4>
                <p v-for="text in latestInsights" :key="text">· {{ text }}</p>
              </div>
            </el-tab-pane>

            <!-- 关系图画布 -->
            <el-tab-pane label="关系图" name="relation">
              <VChart
                v-if="relationOption"
                :option="relationOption"
                autoresize
                style="width: 100%; height: 420px"
              />
              <el-empty v-else description="暂无可绘制的心理关系数据" :image-size="70" />
              <p class="relation-note">
                中心为学生，外圈按「风险因素 / 关怀动作 / 处置进度」分组；可拖拽节点、滚轮缩放，颜色表示状态。
              </p>
            </el-tab-pane>

            <!-- 打卡日历 -->
            <el-tab-pane label="打卡日历" name="calendar">
              <div class="cal-head">
                <el-button size="small" @click="changeMonth(-1)">‹</el-button>
                <b>{{ monthLabel }}</b>
                <el-button size="small" @click="changeMonth(1)">›</el-button>
                <span class="cal-legend">
                  <i class="dot checkin"></i> 打卡
                  <i class="dot emotion"></i> 情绪
                  <i class="dot alert"></i> 预警
                </span>
              </div>
              <div class="cal-grid">
                <div v-for="w in WEEKDAYS" :key="w" class="cal-week">{{ w }}</div>
                <div
                  v-for="(cell, idx) in calendarCells"
                  :key="idx"
                  class="cal-cell"
                  :class="{ empty: cell.empty, 'has-checkin': (cell.minutes ?? 0) > 0, 'has-alert': cell.alertLevel }"
                  :title="cell.title"
                >
                  <template v-if="!cell.empty">
                    <span class="cal-day">{{ cell.day }}</span>
                    <span v-if="cell.minutes" class="cal-min">{{ cell.minutes }}′</span>
                    <span v-if="cell.emotion" class="cal-emoji">{{ emoji(cell.emotion) }}</span>
                    <i v-if="cell.alertLevel" class="cal-alert-dot"></i>
                  </template>
                </div>
              </div>
            </el-tab-pane>

            <!-- 台账记录 -->
            <el-tab-pane label="台账记录" name="ledger">
              <el-table :data="ledgerRows" size="small" stripe empty-text="暂无台账记录">
                <el-table-column prop="date" label="日期" width="110" />
                <el-table-column label="类型" width="110">
                  <template #default="{ row }">
                    <el-tag size="small" :type="row.tagType" effect="light">{{ row.type }}</el-tag>
                  </template>
                </el-table-column>
                <el-table-column label="内容" min-width="320">
                  <template #default="{ row }">
                    <div class="ledger-text">{{ row.title }}</div>
                    <div v-if="row.note" class="ledger-note">{{ row.note }}</div>
                  </template>
                </el-table-column>
                <el-table-column prop="meta" label="状态 / 备注" width="150" show-overflow-tooltip />
              </el-table>
            </el-tab-pane>

            <!-- AI 关怀 -->
            <el-tab-pane label="AI 关怀" name="ai">
              <div class="ai-box">
                <div class="ai-head">
                  <b>向该学生的 AI 成长导师下达关怀指令</b>
                  <el-select v-model="aiTone" size="small" style="width: 100px">
                    <el-option label="温和" value="warm" />
                    <el-option label="鼓励" value="encourage" />
                    <el-option label="提醒" value="remind" />
                  </el-select>
                </div>
                <div class="ai-templates">
                  <button
                    v-for="t in AI_TEMPLATES"
                    :key="t"
                    type="button"
                    class="ai-template"
                    @click="aiInstruction = t"
                  >{{ t }}</button>
                </div>
                <el-input
                  v-model="aiInstruction"
                  type="textarea"
                  :rows="4"
                  maxlength="500"
                  show-word-limit
                  placeholder="例如：最近考试压力大，记得按时吃饭、好好休息；如果愿意，可以来 AI 成长导师聊聊。"
                />
                <div class="ai-actions">
                  <span class="ai-note">指令会以 AI 成长导师身份推送到学生端，并写入心理台账；当前按模板生成关怀文案。</span>
                  <el-button type="primary" :loading="aiSending" @click="submitAiCare">发送 AI 关怀</el-button>
                </div>
              </div>

              <div class="ai-history">
                <h4>历史 AI 关怀</h4>
                <div v-if="detail.ai_care_history.length" class="ai-history-list">
                  <div v-for="item in detail.ai_care_history" :key="item.id" class="ai-history-item">
                    <span class="ai-history-date">{{ item.event_date }}</span>
                    <div>
                      <b>{{ item.title }}</b>
                      <p>{{ item.note }}</p>
                    </div>
                  </div>
                </div>
                <el-empty v-else description="暂无 AI 关怀记录" :image-size="60" />
              </div>
            </el-tab-pane>
          </el-tabs>
        </template>
      </div>
    </el-drawer>

    <!-- 记录心理台账 -->
    <el-dialog v-model="ledgerVisible" title="记录心理台账" width="520px" append-to-body>
      <el-form label-width="76px">
        <el-form-item label="标题" required>
          <el-input v-model="ledgerForm.title" maxlength="100" />
        </el-form-item>
        <el-form-item label="记录内容">
          <el-input
            v-model="ledgerForm.note"
            type="textarea"
            :rows="4"
            maxlength="500"
            show-word-limit
            placeholder="记录本次谈话、观察或跟进情况"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="ledgerVisible = false">取消</el-button>
        <el-button type="primary" :loading="ledgerSaving" @click="saveLedger">保存</el-button>
      </template>
    </el-dialog>

    <!-- 登记干预 -->
    <el-dialog v-model="interveneVisible" title="登记心理干预" width="520px" append-to-body>
      <el-form label-width="86px">
        <el-form-item label="干预方式">
          <el-radio-group v-model="interveneForm.type">
            <el-radio-button value="谈话">谈话</el-radio-button>
            <el-radio-button value="约谈家长">约谈家长</el-radio-button>
            <el-radio-button value="转介心理咨询">转介心理咨询</el-radio-button>
            <el-radio-button value="其他">其他</el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="干预记录">
          <el-input
            v-model="interveneForm.note"
            type="textarea"
            :rows="3"
            maxlength="300"
            show-word-limit
            placeholder="记录本次处置过程"
          />
        </el-form-item>
        <el-form-item label="随访日期">
          <el-date-picker
            v-model="interveneForm.followUp"
            type="date"
            value-format="YYYY-MM-DD"
            style="width: 100%"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="interveneVisible = false">取消</el-button>
        <el-button type="primary" :loading="interveneSaving" @click="saveIntervene">保存干预</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Search } from '@element-plus/icons-vue'
import { RefreshCw } from 'lucide-vue-next'
import { use } from 'echarts/core'
import { CanvasRenderer } from 'echarts/renderers'
import { GraphChart, LineChart } from 'echarts/charts'
import { GridComponent, LegendComponent, TooltipComponent } from 'echarts/components'
import VChart from 'vue-echarts'
import {
  getPsychOverview, getPsychStudentDetail, sendAiCare,
  type PsychDetail, type PsychOverview, type PsychStudentRow,
} from '@/api/carePsychology'
import { createCareEvent } from '@/api/adminService'
import { careExportUrl } from '@/api/careAi'
import { interveneAlert, resolveAlert } from '@/api/crisis'

use([CanvasRenderer, GraphChart, LineChart, GridComponent, TooltipComponent, LegendComponent])

interface VisitTarget {
  student_id: number
  name: string
  class_name: string
  risk_level: string
  risk_label: string
}
const emit = defineEmits<{ changed: []; visit: [student: VisitTarget] }>()

const WEEKDAYS = ['一', '二', '三', '四', '五', '六', '日']
const AI_TEMPLATES = [
  '最近状态看起来有点低落，记得按时吃饭、好好休息，有需要随时找我。',
  '看到你最近在坚持学习，已经很棒了，别给自己太大压力。',
  '如果最近遇到烦心事，可以来 AI 成长导师这里聊聊，我们一起想办法。',
]

const loading = ref(false)
const overview = ref<PsychOverview | null>(null)
const riskFilter = ref<'all' | 'severe' | 'moderate' | 'mild' | 'normal'>('all')
const keyword = ref('')
const page = ref(1)
const pageSize = ref(15)

const detailOpen = ref(false)
const detailLoading = ref(false)
const detail = ref<PsychDetail | null>(null)
const currentStudentId = ref<number | null>(null)
const dpTab = ref('timeline')

const ledgerVisible = ref(false)
const ledgerSaving = ref(false)
const ledgerForm = reactive({ title: '心理台账记录', note: '' })

const interveneVisible = ref(false)
const interveneSaving = ref(false)
const interveneForm = reactive({
  type: '谈话',
  note: '',
  followUp: '',
})

const aiInstruction = ref('')
const aiTone = ref('warm')
const aiSending = ref(false)

const summary = computed(() => overview.value?.summary ?? {
  total: 0, severe: 0, moderate: 0, mild: 0, normal: 0, unassessed: 0,
  pending_intervention: 0, following: 0, follow_up_due: 0, closed: 0, watch: 0,
})

const riskOptions = computed(() => [
  { label: '全部', value: 'all' as const, count: summary.value.total },
  { label: '高危', value: 'severe' as const, count: summary.value.severe },
  { label: '中危', value: 'moderate' as const, count: summary.value.moderate },
  { label: '轻度', value: 'mild' as const, count: summary.value.mild },
  { label: '正常', value: 'normal' as const, count: summary.value.normal },
])

const filteredRows = computed(() => {
  const rows = overview.value?.students || []
  const kw = keyword.value.trim().toLowerCase()
  return rows.filter((r) => {
    if (riskFilter.value !== 'all' && r.risk_level !== riskFilter.value) return false
    if (!kw) return true
    return `${r.name} ${r.username} ${r.class_name}`.toLowerCase().includes(kw)
  })
})

const pagedRows = computed(() => {
  const start = (page.value - 1) * pageSize.value
  return filteredRows.value.slice(start, start + pageSize.value)
})

const processAlert = computed(() => {
  const alertId = detail.value?.process.alert_id
  if (!alertId) return null
  return detail.value?.alerts.find((a) => a.id === alertId) || null
})

const canClose = computed(() => {
  const alert = processAlert.value
  if (!alert || alert.resolved) return false
  const intervene = detail.value?.process.steps.find((s) => s.key === 'intervene')
  return !!intervene?.done
})

const latestInsights = computed(() => {
  const snaps = detail.value?.snapshots || []
  return snaps.length ? snaps[snaps.length - 1].insights || [] : []
})

function requestVisit() {
  const d = detail.value
  if (!d) return
  emit('visit', {
    student_id: d.student.id,
    name: d.student.name,
    class_name: d.student.class_name,
    risk_level: d.risk.level,
    risk_label: d.risk.label,
  })
}

const relationOption = computed<any>(() => {
  const d = detail.value
  if (!d) return null
  const nodes: any[] = [
    {
      id: 'student',
      name: d.student.name,
      symbolSize: 58,
      itemStyle: { color: '#4d6bfe', shadowBlur: 18, shadowColor: 'rgba(77,107,254,.35)' },
      label: { show: true, color: '#fff', fontWeight: 600, fontSize: 12 },
    },
  ]
  const links: any[] = []
  const leafLabel = { show: true, fontSize: 9.5, color: '#475569', position: 'bottom', distance: 3 }
  const hubs = [
    { id: 'hub-risk', name: '风险因素', color: '#ef4444' },
    { id: 'hub-care', name: '关怀动作', color: '#16a34a' },
    { id: 'hub-process', name: '处置进度', color: '#2563eb' },
  ]
  hubs.forEach((h) => {
    nodes.push({
      id: h.id, name: h.name, symbolSize: 40,
      itemStyle: { color: h.color },
      label: { show: true, color: '#fff', fontSize: 10.5, fontWeight: 600 },
    })
    links.push({ source: 'student', target: h.id })
  })

  d.alerts.slice(0, 2).forEach((a, i) => {
    const id = `alert-${i}`
    nodes.push({
      id,
      name: `预警·${a.level_label}`,
      symbolSize: 22,
      itemStyle: { color: a.level === 'severe' ? '#dc2626' : a.level === 'moderate' ? '#f59e0b' : '#3b82f6' },
      value: a.summary,
      label: leafLabel,
    })
    links.push({ source: 'hub-risk', target: id })
  })
  if (d.emotions.length) {
    const last = d.emotions[d.emotions.length - 1]
    nodes.push({
      id: 'emotion', name: `情绪·${last.label}`, symbolSize: 22,
      itemStyle: { color: '#f59e0b' }, value: last.note || last.date || '', label: leafLabel,
    })
    links.push({ source: 'hub-risk', target: 'emotion' })
  }
  nodes.push({
    id: 'checkin', name: `本月打卡 ${d.checkins.length} 次`, symbolSize: 22,
    itemStyle: { color: d.checkins.length ? '#3b82f6' : '#cbd5e1' },
    value: d.checkins.map((c) => `${c.date} ${c.minutes}′`).join('\n') || '本月暂无打卡',
    label: leafLabel,
  })
  links.push({ source: 'hub-risk', target: 'checkin' })

  d.care_events.slice(0, 3).forEach((e, i) => {
    const id = `care-${i}`
    nodes.push({
      id,
      name: (e.title || '关怀记录').slice(0, 12),
      symbolSize: 22,
      itemStyle: { color: '#22c55e' },
      value: `${e.event_date}\n${e.note || e.title}`,
      label: leafLabel,
    })
    links.push({ source: 'hub-care', target: id })
  })

  d.process.steps.forEach((s) => {
    const id = `step-${s.key}`
    nodes.push({
      id,
      name: `${s.label}·${s.done ? '已完成' : '待处理'}`,
      symbolSize: 22,
      itemStyle: { color: s.done ? '#16a34a' : '#cbd5e1' },
      value: `${s.at || '—'}\n${s.note}`,
      label: leafLabel,
    })
    links.push({ source: 'hub-process', target: id })
  })

  return {
    tooltip: {
      formatter: (params: any) => {
        if (params.dataType === 'edge') return ''
        return `${params.data.name}${params.data.value ? `\n${params.data.value}` : ''}`
      },
    },
    series: [{
      type: 'graph',
      layout: 'force',
      roam: true,
      draggable: true,
      force: { repulsion: 320, edgeLength: [70, 130], gravity: 0.08 },
      data: nodes,
      links,
      lineStyle: { color: '#cbd5e1', width: 1.1, curveness: 0.08 },
      emphasis: { focus: 'adjacency', lineStyle: { width: 2, color: '#94a3b8' } },
      labelLayout: { hideOverlap: true },
    }],
  }
})

const riskOption = computed<any>(() => {
  const snaps = detail.value?.snapshots || []
  if (!snaps.length) return null
  return {
    tooltip: { trigger: 'axis' },
    legend: { top: 0, right: 0, itemWidth: 12, itemHeight: 8, textStyle: { fontSize: 11, color: '#64748b' } },
    grid: { left: 38, right: 18, top: 34, bottom: 26 },
    xAxis: {
      type: 'category',
      data: snaps.map((s) => s.date.slice(5)),
      axisLine: { lineStyle: { color: '#e2e8f0' } },
      axisLabel: { color: '#94a3b8', fontSize: 10 },
    },
    yAxis: {
      type: 'value',
      min: 0,
      max: 100,
      splitLine: { lineStyle: { color: '#f1f5f9' } },
      axisLabel: { color: '#94a3b8', fontSize: 10 },
    },
    series: [
      {
        name: '综合风险',
        type: 'line',
        smooth: true,
        showSymbol: true,
        symbolSize: 5,
        data: snaps.map((s) => s.overall_risk),
        itemStyle: { color: '#ef4444' },
        lineStyle: { width: 2 },
        areaStyle: { color: 'rgba(239,68,68,.08)' },
      },
      {
        name: '心理风险',
        type: 'line',
        smooth: true,
        showSymbol: true,
        symbolSize: 5,
        data: snaps.map((s) => s.psychological_risk),
        itemStyle: { color: '#f59e0b' },
        lineStyle: { width: 2 },
      },
    ],
  }
})

const monthLabel = computed(() => {
  const key = detail.value?.month || ''
  const parts = key.split('-')
  return parts.length === 2 ? `${parts[0]} 年 ${Number(parts[1])} 月` : ''
})

const calendarCells = computed(() => {
  const d = detail.value
  if (!d) return []
  const [year, month] = d.month.split('-').map(Number)
  const first = new Date(year, month - 1, 1)
  const startOffset = (first.getDay() + 6) % 7
  const days = new Date(year, month, 0).getDate()

  const checkinMap = new Map<string, { minutes: number; notes: string[] }>()
  d.checkins.forEach((c) => {
    const row = checkinMap.get(c.date) || { minutes: 0, notes: [] }
    row.minutes += c.minutes
    if (c.note) row.notes.push(c.note)
    checkinMap.set(c.date, row)
  })
  const emotionMap = new Map<string, string>()
  d.emotions.forEach((e) => {
    if (e.date) emotionMap.set(e.date, e.emotion)
  })
  const alertMap = new Map<string, string>()
  d.alerts.forEach((a) => {
    if (a.created_at) alertMap.set(a.created_at.slice(0, 10), a.level)
  })

  const cells: Array<{
    empty?: boolean
    day?: number
    date?: string
    minutes?: number
    emotion?: string
    alertLevel?: string
    title?: string
  }> = []
  for (let i = 0; i < startOffset; i += 1) cells.push({ empty: true })
  for (let day = 1; day <= days; day += 1) {
    const date = `${year}-${String(month).padStart(2, '0')}-${String(day).padStart(2, '0')}`
    const check = checkinMap.get(date)
    const emotion = emotionMap.get(date)
    const alertLevel = alertMap.get(date)
    const titleParts = [`${date}`]
    if (check) titleParts.push(`打卡 ${check.minutes} 分钟`)
    if (check?.notes.length) titleParts.push(check.notes.join('；'))
    if (emotion) titleParts.push(`情绪：${emotionLabel(emotion)}`)
    if (alertLevel) titleParts.push(`预警：${alertLevel}`)
    cells.push({
      day,
      date,
      minutes: check?.minutes || 0,
      emotion,
      alertLevel,
      title: titleParts.join('\n'),
    })
  }
  return cells
})

const ledgerRows = computed(() => {
  const d = detail.value
  if (!d) return []
  const rows: Array<{
    date: string
    type: string
    tagType: 'danger' | 'warning' | 'primary' | 'success' | 'info'
    title: string
    note: string
    meta: string
  }> = []
  d.alerts.forEach((a) => {
    rows.push({
      date: a.created_at?.slice(0, 10) || '—',
      type: '心理预警',
      tagType: a.level === 'severe' ? 'danger' : a.level === 'moderate' ? 'warning' : 'info',
      title: a.summary,
      note: a.keywords ? `关键词：${a.keywords}` : '',
      meta: a.resolved ? '已闭环' : '未闭环',
    })
    a.interventions.forEach((i) => {
      rows.push({
        date: i.created_at?.slice(0, 10) || '—',
        type: '干预记录',
        tagType: 'primary',
        title: i.intervention_type,
        note: i.note,
        meta: i.follow_up_date ? `随访 ${i.follow_up_date}` : '',
      })
    })
  })
  d.care_events.forEach((e) => {
    rows.push({
      date: e.event_date,
      type: '关怀台账',
      tagType: 'success',
      title: e.title,
      note: e.note,
      meta: e.status === 'done' ? '已完成' : '待处理',
    })
  })
  rows.sort((a, b) => String(b.date).localeCompare(String(a.date)))
  return rows
})

const EMOTION_EMOJI: Record<string, string> = {
  happy: '😊', sad: '😔', angry: '😠', fearful: '😨', disgusted: '😖', surprised: '😮', neutral: '😐',
  negative: '😔', positive: '😊',
}
const EMOTION_LABEL: Record<string, string> = {
  happy: '开心', sad: '难过', angry: '生气', fearful: '害怕', disgusted: '厌恶', surprised: '惊讶', neutral: '平静',
  negative: '低落', positive: '积极',
}
function emoji(emotion?: string | null) {
  return EMOTION_EMOJI[emotion || ''] || '·'
}
function emotionLabel(emotion: string) {
  return EMOTION_LABEL[emotion] || emotion
}

function riskTagType(level: string): 'danger' | 'warning' | 'primary' | 'success' | 'info' {
  return level === 'severe' ? 'danger' : level === 'moderate' ? 'warning' : level === 'mild' ? 'primary' : level === 'normal' ? 'success' : 'info'
}
function processTagType(stage: string): 'danger' | 'warning' | 'primary' | 'success' | 'info' {
  if (stage === 'pending_intervention') return 'danger'
  if (stage === 'follow_up_due') return 'warning'
  if (stage === 'following') return 'primary'
  if (stage === 'closed') return 'success'
  return 'info'
}
function fmtDate(v?: string | null) {
  if (!v) return '—'
  return v.slice(0, 16).replace('T', ' ')
}

function exportLedger() {
  window.open(careExportUrl('psychology'), '_blank')
}

async function loadOverview() {
  loading.value = true
  try {
    overview.value = await getPsychOverview()
    const maxPage = Math.max(1, Math.ceil(filteredRows.value.length / pageSize.value))
    if (page.value > maxPage) page.value = maxPage
  } catch {
    ElMessage.error('心理台账加载失败')
  } finally {
    loading.value = false
  }
}

async function openDetail(row: Pick<PsychStudentRow, 'student_id'>) {
  currentStudentId.value = row.student_id
  dpTab.value = 'timeline'
  detailOpen.value = true
  await loadDetail(row.student_id)
}

async function loadDetail(studentId: number, month?: string) {
  detailLoading.value = true
  try {
    detail.value = await getPsychStudentDetail(studentId, month)
    if (detail.value) currentStudentId.value = detail.value.student.id
  } catch {
    ElMessage.error('学生心理详情加载失败')
  } finally {
    detailLoading.value = false
  }
}

async function refreshDetail() {
  if (!currentStudentId.value) return
  await loadDetail(currentStudentId.value, detail.value?.month)
  await loadOverview()
  emit('changed')
}

function changeMonth(delta: number) {
  const key = detail.value?.month
  if (!key) return
  const [year, month] = key.split('-').map(Number)
  const target = new Date(year, month - 1 + delta, 1)
  const next = `${target.getFullYear()}-${String(target.getMonth() + 1).padStart(2, '0')}`
  void loadDetail(currentStudentId.value as number, next)
}

function openLedger() {
  if (!detail.value) return
  ledgerForm.title = `心理台账记录 · ${detail.value.student.name}`
  ledgerForm.note = ''
  ledgerVisible.value = true
}

async function saveLedger() {
  if (!detail.value || !ledgerForm.title.trim()) {
    ElMessage.warning('请填写台账标题')
    return
  }
  ledgerSaving.value = true
  try {
    await createCareEvent({
      title: ledgerForm.title.trim(),
      event_date: new Date().toISOString().slice(0, 10),
      event_type: 'other',
      student_id: detail.value.student.id,
      note: ledgerForm.note.trim() || null,
    })
    ElMessage.success('已写入心理台账')
    ledgerVisible.value = false
    await refreshDetail()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '保存失败')
  } finally {
    ledgerSaving.value = false
  }
}

function openIntervene() {
  const alert = processAlert.value
  if (!alert) {
    ElMessage.warning('该学生暂无心理预警，可先记录关怀台账')
    return
  }
  interveneForm.type = alert.intervention_type || '谈话'
  interveneForm.note = alert.intervention_note || ''
  interveneForm.followUp = alert.follow_up_date || ''
  interveneVisible.value = true
}

async function saveIntervene() {
  const alert = processAlert.value
  if (!alert) return
  interveneSaving.value = true
  try {
    await interveneAlert(alert.id, {
      intervention_type: interveneForm.type,
      intervention_note: interveneForm.note.trim() || undefined,
      follow_up_date: interveneForm.followUp || undefined,
      resolved: false,
    })
    ElMessage.success('干预记录已保存')
    interveneVisible.value = false
    await refreshDetail()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '保存失败')
  } finally {
    interveneSaving.value = false
  }
}

async function closeAlert() {
  const alert = processAlert.value
  if (!alert) return
  try {
    await ElMessageBox.confirm(
      `确认将该预警标记为已闭环？请确保已完成干预与随访。`,
      '闭环确认',
      { type: 'warning' },
    )
  } catch {
    return
  }
  try {
    await resolveAlert(alert.id, true)
    ElMessage.success('已闭环')
    await refreshDetail()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '操作失败')
  }
}

async function submitAiCare() {
  if (!detail.value) return
  if (aiInstruction.value.trim().length < 2) {
    ElMessage.warning('请填写关怀指令')
    return
  }
  aiSending.value = true
  try {
    await sendAiCare(detail.value.student.id, {
      instruction: aiInstruction.value.trim(),
      tone: aiTone.value,
    })
    ElMessage.success('AI 关怀已发送并写入台账')
    aiInstruction.value = ''
    await refreshDetail()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '发送失败')
  } finally {
    aiSending.value = false
  }
}

watch([riskFilter, keyword], () => { page.value = 1 })
watch(pageSize, () => { page.value = 1 })

defineExpose({
  refresh: loadOverview,
})

onMounted(loadOverview)
</script>

<style scoped>
.psy-panel { padding-top: 4px; }

/* ===== 筛选 ===== */
.psy-toolbar { display: flex; align-items: center; gap: 10px; margin-bottom: 12px; flex-wrap: wrap; }
.psy-filter {
  display: inline-flex; align-items: center; gap: 2px; padding: 3px;
  background: #f2f5f9; border: 1px solid #e8edf5; border-radius: 10px;
}
.psy-filter-item {
  border: 0; background: transparent; color: #64748b;
  font-family: inherit; font-size: 13px; font-weight: 500; line-height: 1;
  padding: 7px 12px; border-radius: 8px; cursor: pointer;
  transition: color .15s ease, background-color .15s ease, box-shadow .15s ease;
}
.psy-filter-item em { margin-left: 5px; font-style: normal; font-size: 11px; color: #9aa0a6; }
.psy-filter-item:hover { color: #334155; background: rgba(255,255,255,.7); }
.psy-filter-item.active {
  color: #2563eb; background: #fff; font-weight: 600;
  box-shadow: 0 1px 3px rgba(15, 23, 42, .1);
}
.psy-filter-item.active em { color: #2563eb; }
.psy-total { color: #9aa0a6; font-size: 12px; }

/* ===== 表格 ===== */
.psy-table :deep(.el-table__row) { cursor: pointer; }
.psy-person { display: flex; align-items: center; gap: 9px; }
.psy-avatar {
  display: grid; place-items: center; width: 32px; height: 32px; flex-shrink: 0;
  border-radius: 10px; background: #f1f5f9; color: #64748b; font-size: 12px; font-weight: 700;
}
.psy-avatar.is-severe { background: #fef2f2; color: #dc2626; }
.psy-avatar.is-moderate { background: #fffbeb; color: #d97706; }
.psy-avatar.is-mild { background: #eff6ff; color: #2563eb; }
.psy-avatar.is-normal { background: #ecfdf3; color: #16a34a; }
.psy-person-info { display: flex; flex-direction: column; gap: 1px; min-width: 0; }
.psy-person-info b { color: #111318; font-size: 13px; }
.psy-person-info em { color: #9aa0a6; font-size: 10.5px; font-style: normal; }
.psy-score { margin-top: 3px; color: #94a3b8; font-size: 10.5px; }
.psy-emotion { display: flex; align-items: center; gap: 6px; }
.psy-emotion > span { font-size: 17px; }
.psy-emotion b { display: block; color: #374151; font-size: 12px; }
.psy-emotion em { display: block; color: #9aa0a6; font-size: 10px; font-style: normal; }
.psy-checkin { color: #475569; font-size: 12px; }
.psy-checkin b { color: #111318; font-size: 14px; }
.psy-checkin-sub { color: #9aa0a6; font-size: 10.5px; }
.psy-alert-text { color: #64748b; font-size: 12px; }
.psy-muted { color: #c0c4cc; font-size: 12px; }
.psy-pager { display: flex; justify-content: flex-end; margin-top: 14px; }

/* ===== 详情 ===== */
.psy-detail { min-height: 220px; }
.dp-head { display: flex; align-items: center; gap: 14px; flex-wrap: wrap; padding-bottom: 14px; border-bottom: 1px solid #eef2f7; }
.dp-person { display: flex; align-items: center; gap: 11px; min-width: 200px; }
.dp-avatar {
  display: grid; place-items: center; width: 44px; height: 44px;
  border-radius: 13px; background: #f1f5f9; color: #64748b; font-size: 17px; font-weight: 700;
}
.dp-avatar.is-severe { background: #fef2f2; color: #dc2626; }
.dp-avatar.is-moderate { background: #fffbeb; color: #d97706; }
.dp-avatar.is-mild { background: #eff6ff; color: #2563eb; }
.dp-avatar.is-normal { background: #ecfdf3; color: #16a34a; }
.dp-person h3 { margin: 0 0 3px; color: #111318; font-size: 18px; }
.dp-person p { margin: 0; color: #6b7280; font-size: 12px; }
.dp-head-tags { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.dp-score { color: #64748b; font-size: 12px; }
.dp-head-actions { display: flex; gap: 6px; margin-left: auto; flex-wrap: wrap; }

/* 处理进度 */
.dp-steps {
  display: flex;
  gap: 8px;
  margin: 14px 0;
  overflow-x: auto;
  padding-bottom: 2px;
}
.dp-step {
  position: relative;
  flex: 1;
  min-width: 150px;
  display: flex;
  gap: 8px;
  padding: 10px 11px;
  border: 1px solid #eef2f7;
  border-radius: 10px;
  background: #fbfcfd;
}
.dp-step.done { border-color: #d7f0de; background: #f6fdf8; }
.dp-step.current { border-color: #fde68a; background: #fffdf5; }
.dp-step-dot {
  display: grid; place-items: center;
  width: 22px; height: 22px; flex-shrink: 0;
  border-radius: 50%; background: #f1f5f9; color: #94a3b8;
  font-size: 10px; font-weight: 700;
}
.dp-step.done .dp-step-dot { background: #dcfce7; color: #16a34a; }
.dp-step.current .dp-step-dot { background: #fef3c7; color: #d97706; }
.dp-step-copy { display: flex; flex-direction: column; gap: 1px; min-width: 0; }
.dp-step-copy b { color: #374151; font-size: 12px; }
.dp-step-copy em { color: #9aa0a6; font-size: 10px; font-style: normal; }
.dp-step-copy p {
  margin: 2px 0 0; color: #94a3b8; font-size: 10.5px; line-height: 1.5;
  overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
}

.dp-tabs { margin-top: 4px; }
.dp-insights { margin-top: 14px; padding: 12px 14px; border-radius: 10px; background: #f8fafc; }
.dp-insights h4 { margin: 0 0 6px; color: #374151; font-size: 12.5px; }
.dp-insights p { margin: 4px 0 0; color: #6b7280; font-size: 12px; line-height: 1.6; }

.relation-note {
  margin: 6px 0 0;
  color: #9aa0a6;
  font-size: 11px;
  line-height: 1.6;
}

/* 打卡日历 */
.cal-head { display: flex; align-items: center; gap: 8px; margin-bottom: 10px; }
.cal-head b { color: #111318; font-size: 14px; }
.cal-legend { margin-left: auto; color: #9aa0a6; font-size: 11px; display: flex; align-items: center; gap: 5px; }
.cal-legend .dot { width: 7px; height: 7px; border-radius: 50%; display: inline-block; margin-left: 6px; }
.cal-legend .dot.checkin { background: #2563eb; }
.cal-legend .dot.emotion { background: #f59e0b; }
.cal-legend .dot.alert { background: #dc2626; }
.cal-grid { display: grid; grid-template-columns: repeat(7, 1fr); gap: 6px; }
.cal-week { text-align: center; color: #9aa0a6; font-size: 11px; padding-bottom: 2px; }
.cal-cell {
  position: relative;
  min-height: 56px;
  padding: 5px 6px;
  border: 1px solid #eef2f7;
  border-radius: 8px;
  background: #fff;
}
.cal-cell.empty { border-color: transparent; background: transparent; }
.cal-cell.has-checkin { background: #f4f8ff; border-color: #dbeafe; }
.cal-cell.has-alert { border-color: #fecaca; }
.cal-day { color: #94a3b8; font-size: 10px; }
.cal-min {
  display: block; margin-top: 3px;
  color: #2563eb; font-size: 10px; font-weight: 600;
}
.cal-emoji { position: absolute; right: 5px; bottom: 4px; font-size: 14px; }
.cal-alert-dot { position: absolute; right: 5px; top: 5px; width: 6px; height: 6px; border-radius: 50%; background: #dc2626; }

/* 台账 */
.ledger-text { color: #374151; font-size: 12px; }
.ledger-note { color: #9aa0a6; font-size: 11px; margin-top: 2px; line-height: 1.5; }

/* AI */
.ai-box { padding: 14px; border: 1px solid #eef2f7; border-radius: 12px; background: #fbfcfd; }
.ai-head { display: flex; align-items: center; justify-content: space-between; gap: 10px; margin-bottom: 10px; }
.ai-head b { color: #111318; font-size: 13px; }
.ai-templates { display: flex; flex-direction: column; gap: 5px; margin-bottom: 10px; }
.ai-template {
  text-align: left; border: 1px dashed #dbe3ef; border-radius: 8px;
  background: #fff; color: #64748b; font-family: inherit; font-size: 11.5px;
  padding: 6px 9px; cursor: pointer; line-height: 1.5;
}
.ai-template:hover { border-color: #93b4f8; color: #2563eb; }
.ai-actions { display: flex; align-items: center; gap: 12px; margin-top: 10px; }
.ai-note { flex: 1; color: #9aa0a6; font-size: 10.5px; line-height: 1.5; }
.ai-history { margin-top: 16px; }
.ai-history h4 { margin: 0 0 8px; color: #374151; font-size: 12.5px; }
.ai-history-list { display: flex; flex-direction: column; gap: 8px; }
.ai-history-item { display: flex; gap: 10px; padding: 9px 11px; border-radius: 9px; background: #f8fafc; }
.ai-history-date { flex-shrink: 0; color: #94a3b8; font-size: 10.5px; }
.ai-history-item b { color: #374151; font-size: 12px; }
.ai-history-item p { margin: 3px 0 0; color: #6b7280; font-size: 11.5px; line-height: 1.6; white-space: pre-wrap; }

@media (max-width: 700px) {
  .cal-grid { gap: 3px; }
  .cal-cell { min-height: 46px; }
}
</style>