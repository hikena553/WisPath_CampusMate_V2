<template>
  <div class="admin-service-page">
    <header class="page-head">
      <div class="head-left">
        <h1>{{ detail?.name || '学生详情' }}</h1>
        <p v-if="detail">
          {{ detail.college || '—' }} · {{ detail.department || '—' }} · {{ detail.class_name || '—' }}
          <span class="mono">{{ detail.username }}</span>
        </p>
      </div>
    </header>

    <el-skeleton v-if="loading && !detail" :rows="6" animated />

    <template v-else>
      <el-row :gutter="16">
        <el-col :span="8">
          <el-card shadow="never" class="panel">
            <template #header><b>基础资料</b></template>
            <el-descriptions :column="1" size="small">
              <el-descriptions-item label="学号">{{ detail?.username || '—' }}</el-descriptions-item>
              <el-descriptions-item label="姓名">{{ detail?.name || '—' }}</el-descriptions-item>
              <el-descriptions-item label="学院">{{ detail?.college || '—' }}</el-descriptions-item>
              <el-descriptions-item label="专业">{{ detail?.department || '—' }}</el-descriptions-item>
              <el-descriptions-item label="班级">{{ detail?.class_name || '—' }}</el-descriptions-item>
              <el-descriptions-item label="性别">{{ detail?.gender || '—' }}</el-descriptions-item>
              <el-descriptions-item label="年龄">{{ detail?.age ?? '—' }}</el-descriptions-item>
              <el-descriptions-item label="手机号">{{ detail?.phone || '—' }}</el-descriptions-item>
              <el-descriptions-item label="QQ">{{ detail?.qq || '—' }}</el-descriptions-item>
              <el-descriptions-item label="籍贯">{{ detail?.hometown || '—' }}</el-descriptions-item>
            </el-descriptions>
          </el-card>
        </el-col>

        <el-col :span="16">
          <el-card shadow="never" class="panel">
            <template #header><b>成长画像</b></template>
            <div class="score-grid">
              <div class="score-item"><span>综合评分</span><b>{{ detail?.score ?? '—' }}</b></div>
              <div class="score-item"><span>学业</span><b>{{ profile?.academic_score ?? '—' }}</b></div>
              <div class="score-item"><span>参与度</span><b>{{ profile?.engagement_score ?? '—' }}</b></div>
              <div class="score-item"><span>成长值</span><b>{{ profile?.growth_score ?? '—' }}</b></div>
              <div class="score-item"><span>心理风险</span><b>{{ profile?.psychological_risk ?? '—' }}</b></div>
            </div>
            <el-alert
              v-if="profile?.snapshot_date"
              :title="`画像快照日期：${profile.snapshot_date}`"
              type="info" :closable="false" show-icon class="snapshot-tip"
            />
            <div v-if="insights.length" class="insight-list">
              <p class="section-title">画像洞察</p>
              <ul><li v-for="(t, i) in insights" :key="i">{{ t }}</li></ul>
            </div>
            <div v-if="behaviorEntries.length" class="behavior-list">
              <p class="section-title">行为特征</p>
              <el-tag v-for="[k, v] in behaviorEntries" :key="k" class="behavior-tag" type="info">
                {{ behaviorLabel(k) }}：{{ behaviorValue(k, v) }}
              </el-tag>
            </div>
          </el-card>
        </el-col>
      </el-row>

      <el-tabs v-model="tab" class="detail-tabs">
        <el-tab-pane label="成长记录" name="growth">
          <el-table :data="growth" stripe>
            <el-table-column prop="date" label="日期" width="120" />
            <el-table-column prop="type" label="类型" width="110">
              <template #default="{ row }">{{ recordType(row.type) }}</template>
            </el-table-column>
            <el-table-column prop="title" label="标题" min-width="220" show-overflow-tooltip />
            <el-table-column prop="description" label="说明" min-width="260" show-overflow-tooltip />
            <template #empty><el-empty description="暂无成长记录" /></template>
          </el-table>
        </el-tab-pane>

        <el-tab-pane label="学业成绩" name="academic">
          <div v-loading="academicLoading" class="academic-panel">
            <div v-if="creditAudit?.plan" class="academic-credit">
              <div class="academic-credit-head">
                <span>{{ creditAudit.plan.name }}</span>
                <b>{{ creditAudit.summary.earned_credits }} / {{ creditAudit.summary.required_credits }} 学分</b>
              </div>
              <div class="academic-credit-bar">
                <i :style="{ width: `${Math.min(100, creditAudit.summary.completion_rate)}%` }"></i>
              </div>
              <small>缺 {{ creditAudit.summary.missing_credits }} 学分 · 已完成 {{ creditAudit.summary.completed_count }}/{{ creditAudit.summary.total_count }} 门</small>
            </div>
            <div class="academic-kpis">
              <div><span>平均绩点</span><b>{{ gradeAnalysis?.stats.avg_gpa ?? '—' }}</b></div>
              <div><span>平均分</span><b>{{ gradeAnalysis?.stats.avg_score ?? '—' }}</b></div>
              <div><span>总学分</span><b>{{ gradeAnalysis?.stats.total_credits ?? '—' }}</b></div>
              <div><span>绩点排名</span><b>{{ gradeAnalysis?.stats.gpa_rank ? `第 ${gradeAnalysis.stats.gpa_rank} 名` : '—' }}</b></div>
            </div>

            <h4 class="academic-subtitle">成绩明细 <small>共 {{ grades.length }} 门</small></h4>
            <el-table :data="grades" stripe size="small" empty-text="暂无成绩记录">
              <el-table-column prop="semester" label="学期" width="130" />
              <el-table-column prop="course_name" label="课程" min-width="180" show-overflow-tooltip />
              <el-table-column prop="score" label="分数" width="80" />
              <el-table-column prop="gpa" label="绩点" width="80" />
              <el-table-column prop="credit" label="学分" width="80" />
            </el-table>

            <h4 class="academic-subtitle">考试安排 <small>共 {{ exams.length }} 场</small></h4>
            <el-table :data="exams" stripe size="small" empty-text="暂无考试记录">
              <el-table-column prop="course_name" label="课程" min-width="160" show-overflow-tooltip />
              <el-table-column prop="exam_date" label="日期" width="110" />
              <el-table-column label="时间" width="130">
                <template #default="{ row }">{{ row.start_time }} - {{ row.end_time }}</template>
              </el-table-column>
              <el-table-column prop="location" label="地点" min-width="120" show-overflow-tooltip />
            </el-table>
          </div>
        </el-tab-pane>

        <el-tab-pane label="学情诊断" name="insight">
          <el-card shadow="never" class="panel diagnosis-panel">
            <el-empty v-if="!insight" description="暂无诊断数据" />
            <template v-else>
              <div class="diagnosis-hero">
                <div class="risk-orb-wrap">
                  <div
                    class="risk-orb"
                    :class="`is-${riskTone(insight.profile?.risk_level)}`"
                    :style="{ '--risk-pct': riskScore + '%' }"
                  >
                    <div class="risk-orb-inner">
                      <b>{{ riskLabel(insight.profile?.risk_level) }}</b>
                      <span>当前风险</span>
                    </div>
                  </div>
                  <p>近 {{ insight.profile?.days || 30 }} 天<br />{{ formatTime(insight.profile?.generated_at) }}</p>
                </div>

                <div class="advice-block">
                  <div class="advice-title">
                    <el-icon class="advice-icon"><Sparkles /></el-icon>
                    <b>辅导建议</b>
                    <el-tag v-if="insight.degraded" size="small" type="info" effect="plain">本地规则</el-tag>
                  </div>
                  <p>{{ adviceText }}</p>
                  <span v-if="insight.degraded" class="advice-hint">AI 服务暂不可用，已自动降级</span>
                </div>
              </div>

              <div class="signal-strip">
                <div v-for="m in insightMetrics" :key="m.label" class="signal-item">
                  <span>{{ m.label }}</span><b>{{ m.value }}</b>
                </div>
              </div>

              <div class="diagnosis-grid">
                <div class="diagnosis-block">
                  <div class="block-title">风险依据</div>
                  <div v-if="insight.profile?.risk_reasons?.length" class="reason-list">
                    <span
                      v-for="reason in insight.profile.risk_reasons"
                      :key="reason"
                      class="reason-chip"
                    >{{ reason }}</span>
                  </div>
                  <p v-else class="muted">暂未发现明显风险点</p>
                </div>
                <div class="diagnosis-block">
                  <div class="block-title">证据清单</div>
                  <div class="evidence-list">
                    <div
                      v-for="item in insight.profile?.evidence || []"
                      :key="item.label + item.source"
                      class="evidence-row"
                    >
                      <span class="evidence-source">{{ evidenceSource(item.source) }}</span>
                      <b>{{ item.label }}</b>
                      <em>{{ item.value }}</em>
                    </div>
                  </div>
                </div>
              </div>
            </template>
          </el-card>
        </el-tab-pane>

        <el-tab-pane label="成长趋势" name="trends">
          <el-card shadow="never" class="panel trajectory-panel">
            <el-empty v-if="!trendPoints.length" description="暂无趋势数据" />
            <template v-else>
              <div class="trajectory-hero">
                <div class="growth-orb" :style="{ '--growth-pct': growthIndex + '%' }">
                  <div class="growth-orb-inner">
                    <b>{{ growthIndex }}</b>
                    <span>成长指数</span>
                  </div>
                </div>
                <div class="trajectory-summary">
                  <h3>成长轨迹</h3>
                  <p>最近快照 {{ latestPoint?.date || '—' }} · 共 {{ trendPoints.length }} 个快照</p>
                  <div
                    class="trajectory-delta"
                    :class="growthDelta > 0 ? 'is-up' : growthDelta < 0 ? 'is-down' : 'is-flat'"
                  >
                    {{ deltaText(growthDelta) }}<span>较首个快照</span>
                  </div>
                </div>
                <div class="trajectory-meta">
                  <div><span>心理风险</span><b>{{ latestPoint?.psychological_risk ?? '—' }}</b></div>
                  <div><span>综合风险</span><b>{{ latestPoint?.overall_risk ?? '—' }}</b></div>
                </div>
              </div>

              <div class="journey-note">
                最近 {{ journeyPoints.length }} 个快照
                <span v-if="trendPoints.length > journeyPoints.length">· 共 {{ trendPoints.length }} 个</span>
              </div>
              <div class="journey-rail" :style="{ '--n': journeyPoints.length }">
                <div
                  v-for="(point, i) in journeyPoints"
                  :key="point.date"
                  class="journey-node"
                  :class="{ 'is-latest': i === journeyPoints.length - 1 }"
                ><i></i></div>
              </div>
              <div class="journey-cards" :style="{ '--n': journeyPoints.length }">
                <article
                  v-for="(point, i) in journeyPoints"
                  :key="point.date"
                  class="journey-card"
                  :class="{ 'is-latest': i === journeyPoints.length - 1 }"
                >
                  <header>
                    <span class="journey-date">{{ point.date.slice(5) }}</span>
                    <el-tag
                      v-if="i === journeyPoints.length - 1"
                      size="small"
                      effect="plain"
                    >最新</el-tag>
                    <em :class="journeyDeltaClass(i)">{{ journeyDeltaText(i) }}</em>
                  </header>
                  <div class="journey-metrics">
                    <div v-for="dim in TREND_DIMENSIONS" :key="dim.key">
                      <span><i :style="{ background: dim.color }"></i>{{ dim.label }}</span>
                      <b>{{ point[dim.key] }}</b>
                      <div class="mini-track">
                        <i
                          :style="{
                            width: Math.min(100, Number(point[dim.key]) || 0) + '%',
                            background: dim.color,
                          }"
                        ></i>
                      </div>
                    </div>
                  </div>
                </article>
              </div>
              <p v-if="trendFlat" class="trend-hint">当前快照分数变化较小，轨迹较为平缓。</p>
            </template>
          </el-card>
        </el-tab-pane>
      </el-tabs>
    </template>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Sparkles } from 'lucide-vue-next'
import {
  getStudentDetail, getStudentGrowth, getStudentInsight, getStudentProfile, getStudentTrends,
} from '@/api/adminService'
import {
  adminGetGrades, adminGetExams, type AdminGrade, type AdminExam,
} from '@/api/academic'
import { getGradeAnalysis, type GradeAnalysis } from '@/api/gradeAnalysis'
import { adminGetCurriculumAudit, type CreditAudit } from '@/api/curriculum'

const route = useRoute()
const id = computed(() => Number(route.params.id))
const loading = ref(false)
const detail = ref<Record<string, any> | null>(null)
const profile = ref<Record<string, any> | null>(null)
const trends = ref<Record<string, any> | null>(null)
const insight = ref<Record<string, any> | null>(null)
const growth = ref<Record<string, any>[]>([])
const tab = ref('growth')
const grades = ref<AdminGrade[]>([])
const exams = ref<AdminExam[]>([])
const gradeAnalysis = ref<GradeAnalysis | null>(null)
const creditAudit = ref<CreditAudit | null>(null)
const academicLoading = ref(false)

async function loadAcademic() {
  if (!id.value) return
  academicLoading.value = true
  try {
    const [g, e, a, c] = await Promise.all([
      adminGetGrades({ student_id: id.value, limit: 1000 }).catch(() => [] as AdminGrade[]),
      adminGetExams({ student_id: id.value, limit: 1000 }).catch(() => [] as AdminExam[]),
      getGradeAnalysis(id.value).catch(() => null),
      adminGetCurriculumAudit({ student_id: id.value }).catch(() => null),
    ])
    grades.value = g
    exams.value = e
    gradeAnalysis.value = a
    creditAudit.value = c && 'summary' in c ? (c as CreditAudit) : null
  } finally {
    academicLoading.value = false
  }
}

const insights = computed<string[]>(() => {
  const list = profile.value?.key_insights
  if (!Array.isArray(list)) return []
  return list.map((x: any) => {
    if (typeof x === 'string') return x
    const content = x?.content || x?.text || x?.insight
    if (content) return String(content)
    return [x?.dimension, x?.type].filter(Boolean).join('：') || JSON.stringify(x)
  })
})

const riskScore = computed(() => {
  const m = (insight.value?.profile?.metrics || {}) as Record<string, any>
  let score = 0
  const level = String(insight.value?.profile?.risk_level || '')
  if (level === 'high') score += 45
  else if (level === 'medium') score += 28
  else if (level === 'low') score += 10
  if (m.crisis_level === 'severe') score += 25
  else if (m.crisis_level === 'moderate') score += 15
  else if (m.crisis_level === 'mild') score += 8
  score += Math.min(20, Number(m.leave_total || 0) * 8)
  score += Math.min(15, Number(m.open_tasks || 0) * 6)
  if (Number(m.learning_total || 0) === 0) score += 8
  return Math.min(96, Math.max(8, score))
})
const behaviorEntries = computed<[string, any][]>(() =>
  Object.entries(profile.value?.behavioral_patterns || {}).slice(0, 8),
)

interface TrendPoint {
  date: string
  academic_score: number
  psychological_risk: number
  engagement_score: number
  growth_score: number
  overall_risk: number
}

const trendPoints = computed<TrendPoint[]>(() => {
  const list = trends.value?.trends
  return Array.isArray(list) ? (list as TrendPoint[]) : []
})
const latestPoint = computed(
  () => trendPoints.value[trendPoints.value.length - 1] || null,
)

const trendFlat = computed(() => {
  const points = trendPoints.value
  if (points.length < 2) return true
  const keys = [
    'academic_score',
    'engagement_score',
    'growth_score',
    'psychological_risk',
  ] as const
  return keys.every((key) =>
    points.every((point) => point[key] === points[0][key]),
  )
})

const METRIC_LABELS: Record<string, string> = {
  learning_total: '学情事件',
  leave_total: '请假次数',
  leave_pending: '待审批请假',
  crisis_level: '最新预警',
  care_total: '关怀记录',
  growth_total: '成长记录',
  open_tasks: '未办结任务',
}
const insightMetrics = computed(() => {
  const metrics = (insight.value?.profile?.metrics || {}) as Record<string, any>
  return Object.entries(METRIC_LABELS).map(([key, label]) => ({
    label,
    value: key === 'crisis_level' ? crisisLabel(metrics[key]) : (metrics[key] ?? '—'),
  }))
})

const adviceText = computed(() => {
  const text = String(insight.value?.advice || '暂无建议')
  return text.replace(
    /风险等级：(low|medium|moderate|high|severe)/g,
    (_, level: string) => `风险等级：${riskLabel(level)}`,
  )
})

const TREND_DIMENSIONS = [
  { key: 'academic_score' as const, label: '学业', color: '#2563eb' },
  { key: 'engagement_score' as const, label: '参与度', color: '#f59e0b' },
  { key: 'growth_score' as const, label: '成长值', color: '#16a34a' },
  { key: 'psychological_risk' as const, label: '心理风险', color: '#dc2626' },
]

const journeyPoints = computed(() => trendPoints.value.slice(-5))

function pointGrowth(point: TrendPoint) {
  return (
    Math.round(
      ((Number(point.academic_score) +
        Number(point.engagement_score) +
        Number(point.growth_score)) /
        3) *
        10,
    ) / 10
  )
}

const growthSeries = computed(() => trendPoints.value.map(pointGrowth))
const growthIndex = computed(
  () => growthSeries.value[growthSeries.value.length - 1] ?? 0,
)
const growthDelta = computed(() => {
  if (growthSeries.value.length < 2) return 0
  return Math.round((growthIndex.value - growthSeries.value[0]) * 10) / 10
})

function deltaText(value: number) {
  if (Math.abs(value) < 0.05) return '持平'
  return `${value > 0 ? '+' : ''}${value}`
}

function journeyDelta(index: number) {
  const points = journeyPoints.value
  if (index <= 0 || index >= points.length) return 0
  return Math.round((pointGrowth(points[index]) - pointGrowth(points[index - 1])) * 10) / 10
}

function journeyDeltaText(index: number) {
  if (index <= 0) return '起始'
  return deltaText(journeyDelta(index))
}

function journeyDeltaClass(index: number) {
  if (index <= 0) return 'is-flat'
  const delta = journeyDelta(index)
  if (Math.abs(delta) < 0.05) return 'is-flat'
  return delta > 0 ? 'is-up' : 'is-down'
}

function formatTime(value?: string | null) {
  if (!value) return '—'
  return value.replace('T', ' ').slice(0, 16)
}

function riskLabel(level?: string | null) {
  if (level === 'low') return '低风险'
  if (level === 'medium' || level === 'moderate') return '中风险'
  if (level === 'high' || level === 'severe') return '高风险'
  return '未知'
}

function riskTone(level?: string | null) {
  if (level === 'low') return 'low'
  if (level === 'medium' || level === 'moderate') return 'medium'
  if (level === 'high' || level === 'severe') return 'high'
  return 'unknown'
}


const EVIDENCE_SOURCE_LABELS: Record<string, string> = {
  learning_events: '学情',
  leave: '请假',
  crisis: '预警',
  care_record: '关怀',
  growth: '成长',
  teacher_task: '跟进',
}
function evidenceSource(source: string) {
  return EVIDENCE_SOURCE_LABELS[source] || source
}

const RECORD_TYPES: Record<string, string> = {
  honor: '荣誉', competition: '竞赛', practice: '实践', paper: '论文',
  project: '项目', certificate: '证书', other: '其他', internship: '实习', study: '学习',
  care: '关怀留痕',
}
function recordType(t: string) { return RECORD_TYPES[t] || t }
const BEHAVIOR_LABELS: Record<string, string> = {
  leave_frequency: '请假频率', crisis_trend: '心理趋势', grade_trajectory: '成绩趋势',
  engagement_level: '参与度', inactive_days: '未活跃天数',
  plan_overdue: '逾期计划', plan_done_rate: '计划完成率', checkin_days_30: '近30天打卡天数',
}
function behaviorLabel(k: string) { return BEHAVIOR_LABELS[k] || k }
function crisisLabel(v: any) {
  const raw = String(v || '')
  return ({ severe: '严重', moderate: '中等', mild: '轻微', normal: '正常', none: '无' } as Record<string, string>)[raw] || raw || '无'
}

function behaviorValue(_k: string, v: any) {
  if (typeof v === 'boolean') return v ? '是' : '否'
  if (typeof v === 'number') return String(v)
  const raw = String(v ?? '')
  const map: Record<string, string> = {
    stable: '平稳', rising: '上升', declining: '下降', improving: '好转', worsening: '变差',
    low: '低', medium: '中等', high: '高', none: '无', normal: '正常',
  }
  return map[raw] || raw || '—'
}

async function loadAll() {
  if (!id.value) return
  loading.value = true
  try {
    const [d, p, t, i, g] = await Promise.all([
      getStudentDetail(id.value),
      getStudentProfile(id.value).catch(() => null),
      getStudentTrends(id.value).catch(() => null),
      getStudentInsight(id.value).catch(() => null),
      getStudentGrowth(id.value).catch(() => []),
    ])
    detail.value = d
    profile.value = p
    trends.value = t
    insight.value = i
    growth.value = g
    void loadAcademic()
  } catch {
    ElMessage.error('学生详情加载失败')
  } finally {
    loading.value = false
  }
}

onMounted(loadAll)
</script>

<style scoped>
.admin-service-page { padding: 20px 24px; }
.page-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 16px; margin-bottom: 14px; }
.head-left h1 { margin: 6px 0 4px; font-size: 22px; color: #111318; }
.head-left p { margin: 0; color: #6b7280; font-size: 13px; }
.mono { margin-left: 8px; font-family: ui-monospace, Consolas, monospace; color: #9ca3af; }
.panel { border-radius: 12px; }
.score-grid { display: grid; grid-template-columns: repeat(5, minmax(0, 1fr)); gap: 10px; }
.score-item { background: #f7f8fa; border-radius: 10px; padding: 12px; display: flex; flex-direction: column; gap: 6px; }
.score-item span { color: #6b7280; font-size: 12px; }
.score-item b { font-size: 22px; color: #111318; }
.snapshot-tip { margin-top: 12px; }
.section-title { margin: 16px 0 8px; font-size: 13px; color: #6b7280; }
.insight-list ul { margin: 0; padding-left: 18px; color: #374151; font-size: 13px; line-height: 1.8; }
.behavior-tag { margin: 0 8px 8px 0; }
.detail-tabs { margin-top: 16px; }

/* 学业成绩 */
.academic-panel { padding: 4px 0; }
.academic-credit { background: #f7f8fa; border-radius: 12px; padding: 14px 16px; margin-bottom: 16px; }
.academic-credit-head { display: flex; align-items: baseline; justify-content: space-between; gap: 12px; }
.academic-credit-head span { font-size: 13px; color: #111318; }
.academic-credit-head b { font-size: 18px; color: #111318; }
.academic-credit-bar { height: 8px; border-radius: 999px; background: #e5e7eb; overflow: hidden; margin: 10px 0 6px; }
.academic-credit-bar i { display: block; height: 100%; border-radius: 999px; background: #4d6bfe; }
.academic-credit small { font-size: 11px; color: #9ca3af; }
.academic-kpis { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 10px; margin-bottom: 18px; }
.academic-kpis > div { background: #f7f8fa; border-radius: 10px; padding: 12px 14px; display: flex; flex-direction: column; gap: 6px; }
.academic-kpis span { color: #6b7280; font-size: 12px; }
.academic-kpis b { font-size: 22px; color: #111318; }
.academic-subtitle { margin: 18px 0 10px; font-size: 14px; color: #111318; }
.academic-subtitle small { margin-left: 6px; font-size: 12px; font-weight: 400; color: #9ca3af; }

/* 学情诊断 */
.diagnosis-panel :deep(.el-card__body) { padding: 20px 22px; }
.diagnosis-hero {
  display: grid;
  grid-template-columns: 150px minmax(0, 1fr);
  align-items: center;
  gap: 22px;
  padding-bottom: 16px;
  border-bottom: 1px solid #f1f5f9;
}
.risk-orb-wrap { display: flex; flex-direction: column; align-items: center; gap: 9px; }
.risk-orb {
  width: 112px;
  height: 112px;
  border-radius: 50%;
  display: grid;
  place-items: center;
  background: conic-gradient(var(--risk-color) var(--risk-pct), #eef2f7 0);
  transition: background 0.3s ease;
}
.risk-orb.is-low { --risk-color: #22c55e; }
.risk-orb.is-medium { --risk-color: #f59e0b; }
.risk-orb.is-high { --risk-color: #ef4444; }
.risk-orb.is-unknown { --risk-color: #94a3b8; }
.risk-orb-inner {
  width: 86px;
  height: 86px;
  border-radius: 50%;
  background: #fff;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 2px;
}
.risk-orb-inner b { color: #111318; font-size: 15px; }
.risk-orb-inner span { color: #9aa0a6; font-size: 9px; }
.risk-orb-wrap p {
  margin: 0;
  color: #9aa0a6;
  font-size: 9.5px;
  line-height: 1.6;
  text-align: center;
}
.advice-block {
  padding: 4px 0 4px 18px;
  border-left: 3px solid #4d6bfe;
  background: linear-gradient(90deg, rgba(77, 107, 254, 0.06), transparent 70%);
  border-radius: 0 10px 10px 0;
}
.advice-title { display: flex; align-items: center; gap: 6px; margin-bottom: 8px; }
.advice-icon { color: #4d6bfe; font-size: 15px; }
.advice-title b { color: #1e3a8a; font-size: 12.5px; }
.advice-block p {
  margin: 0;
  color: #374151;
  font-size: 12.5px;
  line-height: 1.75;
  white-space: pre-wrap;
}
.advice-hint { display: inline-block; margin-top: 7px; color: #9aa0a6; font-size: 10px; }

.signal-strip {
  display: flex;
  flex-wrap: wrap;
  gap: 7px 24px;
  padding: 11px 0;
  margin: 14px 0;
  border-top: 1px solid #f1f5f9;
  border-bottom: 1px solid #f1f5f9;
}
.signal-item { display: flex; align-items: baseline; gap: 6px; }
.signal-item span { color: #9aa0a6; font-size: 10px; }
.signal-item b { color: #111318; font-size: 13px; }

.diagnosis-grid {
  display: grid;
  grid-template-columns: 0.75fr 1.25fr;
  gap: 26px;
}
.diagnosis-block { min-width: 0; }
.block-title { margin-bottom: 9px; color: #9aa0a6; font-size: 10px; }
.reason-list { display: flex; flex-wrap: wrap; gap: 6px; }
.reason-chip {
  padding: 3px 9px;
  border-radius: 999px;
  background: #f8fafc;
  border: 1px solid #eef2f7;
  color: #475569;
  font-size: 10.5px;
  line-height: 1.5;
}
.evidence-list { display: flex; flex-direction: column; }
.evidence-row {
  display: grid;
  grid-template-columns: 44px minmax(0, 1fr) 44px;
  align-items: center;
  gap: 8px;
  padding: 8px 0;
  border-bottom: 1px dashed #f1f5f9;
}
.evidence-row:last-child { border-bottom: 0; }
.evidence-source {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  padding: 1px 6px;
  border-radius: 999px;
  background: #eff4ff;
  color: #2563eb;
  font-size: 9px;
}
.evidence-row b { color: #4b5563; font-size: 11.5px; font-weight: 500; }
.evidence-row em {
  color: #111318;
  font-size: 12.5px;
  font-style: normal;
  text-align: right;
}
.muted { margin: 0; color: #b0b8c4; font-size: 12px; }

/* 成长趋势 */
.trajectory-panel :deep(.el-card__body) { padding: 20px 22px; }
.trajectory-hero {
  display: grid;
  grid-template-columns: 110px minmax(0, 1fr) auto;
  align-items: center;
  gap: 22px;
  padding-bottom: 16px;
  border-bottom: 1px solid #f1f5f9;
}
.growth-orb {
  width: 96px;
  height: 96px;
  border-radius: 50%;
  display: grid;
  place-items: center;
  background: conic-gradient(#4d6bfe var(--growth-pct), #eef2f7 0);
}
.growth-orb-inner {
  width: 74px;
  height: 74px;
  border-radius: 50%;
  background: #fff;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 1px;
}
.growth-orb-inner b { color: #111318; font-size: 22px; line-height: 1; }
.growth-orb-inner span { color: #9aa0a6; font-size: 8.5px; }
.trajectory-summary h3 { margin: 0; color: #111318; font-size: 17px; }
.trajectory-summary p { margin: 5px 0 8px; color: #9aa0a6; font-size: 11px; }
.trajectory-delta {
  display: flex;
  align-items: baseline;
  gap: 6px;
  font-size: 15px;
  font-weight: 700;
}
.trajectory-delta span { color: #9aa0a6; font-size: 10px; font-weight: 400; }
.trajectory-delta.is-up { color: #16a34a; }
.trajectory-delta.is-down { color: #dc2626; }
.trajectory-delta.is-flat { color: #94a3b8; }
.trajectory-meta { display: flex; gap: 22px; }
.trajectory-meta > div { display: flex; flex-direction: column; gap: 2px; }
.trajectory-meta span { color: #9aa0a6; font-size: 9px; }
.trajectory-meta b { color: #111318; font-size: 17px; }
.journey-note { margin: 12px 0 8px; color: #9aa0a6; font-size: 10px; }
.journey-note span { color: #b0b8c4; }
.journey-rail { display: flex; margin-bottom: 7px; }
.journey-node {
  position: relative;
  flex: 1;
  display: flex;
  justify-content: center;
}
.journey-node:not(:last-child)::after {
  content: '';
  position: absolute;
  top: 5px;
  left: 50%;
  width: 100%;
  height: 1px;
  background: #e2e8f0;
}
.journey-node i {
  position: relative;
  z-index: 1;
  width: 9px;
  height: 9px;
  border-radius: 50%;
  background: #cbd5e1;
  border: 2px solid #fff;
  box-shadow: 0 0 0 1px #cbd5e1;
}
.journey-node.is-latest i {
  background: #4d6bfe;
  box-shadow: 0 0 0 1px #4d6bfe, 0 0 0 5px rgba(77, 107, 254, 0.12);
}
.journey-cards {
  display: grid;
  grid-template-columns: repeat(var(--n), minmax(0, 1fr));
  gap: 12px;
}
.journey-card {
  min-width: 0;
  padding: 12px 14px;
  border: 1px solid #eef2f7;
  border-radius: 12px;
  background: #fff;
  transition: border-color 0.16s ease, box-shadow 0.16s ease, transform 0.16s ease;
}
.journey-card:hover {
  border-color: #dbe6fb;
  box-shadow: 0 6px 18px rgba(37, 99, 235, 0.06);
  transform: translateY(-1px);
}
.journey-card.is-latest {
  border-color: #c7d7fe;
  background: linear-gradient(135deg, #f7faff, #fff);
  box-shadow: 0 4px 14px rgba(77, 107, 254, 0.08);
}
.journey-card header {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-bottom: 10px;
}
.journey-date { color: #111318; font-size: 12px; font-weight: 600; }
.journey-card header em {
  margin-left: auto;
  font-size: 9.5px;
  font-style: normal;
  font-weight: 600;
}
.journey-card header em.is-up { color: #16a34a; }
.journey-card header em.is-down { color: #dc2626; }
.journey-card header em.is-flat { color: #b0b8c4; }
.journey-metrics { display: flex; flex-direction: column; gap: 9px; }
.journey-metrics > div {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: center;
  gap: 4px 8px;
}
.journey-metrics span {
  display: flex;
  align-items: center;
  gap: 5px;
  min-width: 0;
  color: #6b7280;
  font-size: 9.5px;
}
.journey-metrics span i {
  width: 5px;
  height: 5px;
  border-radius: 50%;
  flex-shrink: 0;
}
.journey-metrics b {
  color: #111318;
  font-size: 11.5px;
  text-align: right;
}
.mini-track {
  grid-column: 1 / -1;
  height: 3px;
  border-radius: 999px;
  background: #f1f5f9;
  overflow: hidden;
}
.mini-track i { display: block; height: 100%; border-radius: 999px; }
.trend-hint { margin: 8px 0 0; color: #9aa0a6; font-size: 10.5px; }

@media (max-width: 900px) {
  .diagnosis-hero { grid-template-columns: 1fr; gap: 14px; }
  .risk-orb-wrap { flex-direction: row; justify-content: flex-start; }
  .risk-orb-wrap p { text-align: left; }
  .diagnosis-grid { grid-template-columns: 1fr; gap: 18px; }
  .trajectory-hero { grid-template-columns: 90px 1fr; }
  .trajectory-meta { grid-column: 1 / -1; }
  .journey-rail { display: none; }
  .journey-cards { display: flex; overflow-x: auto; padding-bottom: 4px; }
  .journey-card { flex: 0 0 220px; }
}
</style>