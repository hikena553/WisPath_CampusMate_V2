<!-- 管理端 · 请假审批：请假单卡片、统计、AI 建议与个人请假关系图 -->
<template>
  <div class="lv-panel">
    <!-- 统计 -->
    <section class="lv-stats">
      <div class="lv-stat">
        <span class="lv-stat-label">待审批</span>
        <b class="lv-stat-value warn">{{ counts.pending }}</b>
        <em>需要处理</em>
      </div>
      <div class="lv-stat">
        <span class="lv-stat-label">累计请假</span>
        <b class="lv-stat-value">{{ stats?.total ?? 0 }}</b>
        <em>全部申请</em>
      </div>
      <div class="lv-stat">
        <span class="lv-stat-label">通过率</span>
        <b class="lv-stat-value ok">{{ approvalRate }}%</b>
        <em>已通过 / 已处理</em>
      </div>
      <div class="lv-stat">
        <span class="lv-stat-label">平均时长</span>
        <b class="lv-stat-value">{{ avgDays }}</b>
        <em>天 / 次</em>
      </div>
    </section>

    <div class="lv-insight">
      <section class="lv-type-card">
        <div class="lv-section-head">
          <span>请假类型分布</span>
          <em>按类型统计次数</em>
        </div>
        <div v-if="stats?.by_type.length" class="lv-type-list">
          <div v-for="t in stats.by_type" :key="t.key" class="lv-type-row">
            <span class="lv-type-name">{{ t.label }}</span>
            <div class="lv-type-track">
              <i class="ok" :style="{ width: barWidth(t.approved) }"></i>
              <i class="pending" :style="{ width: barWidth(t.pending) }"></i>
              <i class="bad" :style="{ width: barWidth(t.rejected) }"></i>
            </div>
            <span class="lv-type-total">{{ t.total }}</span>
          </div>
        </div>
        <el-empty v-else description="暂无请假数据" :image-size="60" />
      </section>

      <section class="lv-class-card">
        <div class="lv-section-head">
          <span>班级请假排行</span>
          <em>次数最多</em>
        </div>
        <div v-if="stats?.by_class.length" class="lv-class-list">
          <div v-for="(c, i) in stats.by_class.slice(0, 6)" :key="c.key" class="lv-class-row">
            <span class="lv-rank" :class="{ top: i < 3 }">{{ i + 1 }}</span>
            <span class="lv-class-name">{{ c.label }}</span>
            <span class="lv-class-total">{{ c.total }} 次</span>
          </div>
        </div>
        <el-empty v-else description="暂无班级数据" :image-size="60" />
      </section>
    </div>

    <!-- 筛选 -->
    <div class="lv-toolbar">
      <div class="lv-filter" role="tablist" aria-label="请假状态">
        <button
          v-for="opt in statusOptions"
          :key="opt.value"
          type="button"
          role="tab"
          :aria-selected="statusFilter === opt.value"
          class="lv-filter-item"
          :class="{ active: statusFilter === opt.value }"
          @click="statusFilter = opt.value"
        >{{ opt.label }}<em>{{ counts[opt.value] }}</em></button>
      </div>
      <el-input
        v-model="keyword"
        clearable
        placeholder="搜索学生 / 请假事由"
        style="width: 220px"
      >
        <template #prefix><el-icon><Search /></el-icon></template>
      </el-input>
      <el-button :icon="RefreshCw" :loading="loading" @click="load">刷新</el-button>
      <span class="lv-total">共 {{ filteredLeaves.length }} 条</span>
    </div>

    <!-- 请假单卡片 -->
    <div v-if="pagedLeaves.length" v-loading="loading" class="lv-cards">
      <article v-for="row in pagedLeaves" :key="row.id" class="lv-card" :class="`is-${row.status}`">
        <header class="lv-card-head">
          <div class="lv-person">
            <span class="lv-avatar">{{ firstChar(row.student_name) }}</span>
            <div class="lv-person-info">
              <b>{{ row.student_name || '未知学生' }}</b>
              <em>{{ typeLabel(row.leave_type) }} · {{ daysOf(row) }} 天</em>
            </div>
          </div>
          <div class="lv-card-tags">
            <el-tag size="small" :type="statusType(row.status)" effect="light">{{ statusLabel(row.status) }}</el-tag>
            <span class="lv-created">{{ fmtTime(row.created_at) }}</span>
          </div>
        </header>

        <div class="lv-card-body">
          <div class="lv-dates">
            <span class="lv-date"><em>开始</em><b>{{ row.start_date }}</b></span>
            <span class="lv-arrow">→</span>
            <span class="lv-date"><em>结束</em><b>{{ row.end_date }}</b></span>
            <span v-if="row.return_confirmed" class="lv-returned">已销假</span>
          </div>
          <p class="lv-reason" :title="row.reason">{{ row.reason || '未填写请假事由' }}</p>
          <p v-if="row.reject_reason" class="lv-reject-msg" :title="row.reject_reason">驳回理由：{{ row.reject_reason }}</p>
        </div>

        <footer class="lv-card-foot">
          <el-button link type="primary" size="small" @click="openDetail(row)">查看详情</el-button>
          <el-button link type="primary" size="small" @click="openRelation(row)">关系图</el-button>
          <span class="lv-foot-spacer"></span>
          <template v-if="row.status === 'pending'">
            <el-button size="small" @click="openReject(row)">驳回</el-button>
            <el-button size="small" type="primary" @click="approve(row)">通过</el-button>
          </template>
        </footer>
      </article>
    </div>
    <div v-if="pagedLeaves.length && filteredLeaves.length > pageSize" class="lv-pager">
      <el-pagination
        v-model:current-page="page"
        v-model:page-size="pageSize"
        :page-sizes="[12, 24, 48]"
        :total="filteredLeaves.length"
        layout="total, sizes, prev, pager, next"
      />
    </div>
    <el-empty v-if="!loading && !filteredLeaves.length" description="当前筛选下没有请假申请" />

    <!-- 请假详情 + AI 建议 -->
    <el-drawer v-model="detailOpen" title="请假审批" size="560px">
      <template v-if="detail">
        <div class="lv-slip-head">
          <div class="lv-slip-person">
            <span class="lv-avatar large">{{ firstChar(detail.student_name) }}</span>
            <div>
              <h3>{{ detail.student_name || '未知学生' }}</h3>
              <p>{{ typeLabel(detail.leave_type) }} · {{ daysOf(detail) }} 天</p>
            </div>
          </div>
          <el-tag :type="statusType(detail.status)" effect="light">{{ statusLabel(detail.status) }}</el-tag>
        </div>

        <div class="lv-slip-grid">
          <div class="lv-slip-item"><em>开始日期</em><b>{{ detail.start_date }}</b></div>
          <div class="lv-slip-item"><em>结束日期</em><b>{{ detail.end_date }}</b></div>
          <div class="lv-slip-item"><em>请假类型</em><b>{{ typeLabel(detail.leave_type) }}</b></div>
          <div class="lv-slip-item"><em>请假天数</em><b>{{ daysOf(detail) }} 天</b></div>
          <div class="lv-slip-item"><em>提交时间</em><b>{{ fmtTime(detail.created_at) }}</b></div>
          <div class="lv-slip-item"><em>审批时间</em><b>{{ detail.status === 'pending' ? '尚未审批' : fmtTime(detail.updated_at) }}</b></div>
          <div class="lv-slip-item"><em>销假状态</em><b>{{ detail.return_confirmed ? '已销假' : '未销假' }}</b></div>
          <div class="lv-slip-item"><em>申请编号</em><b>#{{ detail.id }}</b></div>
        </div>

        <section class="lv-detail-section">
          <h4>请假事由</h4>
          <p class="lv-detail-reason">{{ detail.reason || '未填写请假事由' }}</p>
        </section>

        <section v-if="detail.reject_reason" class="lv-detail-section">
          <h4>驳回理由</h4>
          <p class="lv-reject-box">{{ detail.reject_reason }}</p>
        </section>

        <section class="lv-detail-section">
          <h4>AI 审批建议</h4>
          <div v-if="suggestionLoading" class="lv-ai-loading">
            <el-icon class="is-loading"><Loading /></el-icon>
            正在分析请假类型、时长、频次与理由完整度…
          </div>
          <div v-else-if="suggestion" class="lv-ai" :class="`is-${suggestion.suggestion}`">
            <div class="lv-ai-head">
              <el-icon><Sparkles /></el-icon>
              <b>{{ aiLabel(suggestion.suggestion) }}</b>
              <el-tag size="small" :type="aiTagType(suggestion.suggestion)" effect="light">{{ suggestion.score }} 分</el-tag>
            </div>
            <p class="lv-ai-summary">{{ suggestion.summary }}</p>
            <div v-if="suggestion.reasons.length" class="lv-ai-factors">
              <span v-for="r in suggestion.reasons" :key="r" class="ok">✓ {{ r }}</span>
            </div>
            <div v-if="suggestion.risks.length" class="lv-ai-factors">
              <span v-for="r in suggestion.risks" :key="r" class="risk">! {{ r }}</span>
            </div>
            <p class="lv-ai-note">基于请假类型、时长、近期频次与理由完整度自动生成，仅作审批参考。</p>
            <div v-if="detail.status === 'pending'" class="lv-ai-actions">
              <el-button
                v-if="suggestion.suggestion === 'approve'"
                type="primary"
                size="small"
                :loading="reviewing"
                @click="adoptSuggestion"
              >一键通过</el-button>
              <el-button
                v-else-if="suggestion.suggestion === 'reject'"
                type="danger"
                plain
                size="small"
                @click="adoptSuggestion"
              >按建议驳回</el-button>
              <span v-else class="lv-ai-manual">建议人工复核，请结合风险项判断</span>
            </div>
          </div>
          <div v-else class="lv-ai-empty">暂未生成建议</div>
        </section>

        <div class="lv-detail-actions">
          <el-button @click="openRelation(detail)">查看请假关系图</el-button>
          <span class="lv-foot-spacer"></span>
          <template v-if="detail.status === 'pending'">
            <el-button :loading="reviewing" @click="openReject(detail)">驳回</el-button>
            <el-button type="primary" :loading="reviewing" @click="approve(detail)">通过</el-button>
          </template>
        </div>
      </template>
    </el-drawer>

    <!-- 驳回 -->
    <el-dialog v-model="rejectOpen" title="驳回请假" width="460px">
      <p class="lv-reject-tip">
        {{ rejectTarget?.student_name }} · {{ typeLabel(rejectTarget?.leave_type || '') }}
        {{ rejectTarget?.start_date }} 至 {{ rejectTarget?.end_date }}
      </p>
      <el-input
        v-model="rejectReason"
        type="textarea"
        :rows="4"
        maxlength="300"
        show-word-limit
        placeholder="请填写驳回理由（会通知学生）"
      />
      <template #footer>
        <el-button @click="rejectOpen = false">取消</el-button>
        <el-button type="danger" :loading="reviewing" @click="submitReject">确认驳回</el-button>
      </template>
    </el-dialog>

    <!-- 个人请假关系图 -->
    <el-dialog
      v-model="relationOpen"
      :title="relationStudent ? `${relationStudent.name} · 请假原因关系图` : '请假原因关系图'"
      width="780px"
      top="5vh"
    >
      <div v-loading="relationLoading" class="lv-relation">
        <VChart
          v-if="relationOption && !relationLoading"
          :option="relationOption"
          autoresize
          style="width: 100%; height: 460px"
        />
        <el-empty v-else-if="!relationLoading" description="该学生暂无请假记录" />
      </div>
      <p class="lv-relation-note">
        中心为学生，第一圈为请假类型，外圈为具体请假事由；节点颜色对应审批状态（绿=通过、橙=待审批、红=驳回）。
      </p>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Loading, Search } from '@element-plus/icons-vue'
import { RefreshCw, Sparkles } from 'lucide-vue-next'
import { use } from 'echarts/core'
import { CanvasRenderer } from 'echarts/renderers'
import { GraphChart } from 'echarts/charts'
import { TooltipComponent, LegendComponent } from 'echarts/components'
import VChart from 'vue-echarts'
import {
  getAllLeaves, getLeaveStats, getLeaveSuggestion, reviewLeave,
  type LeaveStats, type LeaveSuggestion,
} from '@/api/leave'
import type { LeaveRequestOut } from '@/types'

use([CanvasRenderer, GraphChart, TooltipComponent, LegendComponent])

type StatusFilter = 'pending' | 'approved' | 'rejected' | 'all'

const TYPE_LABEL: Record<string, string> = {
  competition: '竞赛', sick: '病假', personal: '事假', other: '其他',
}
const STATUS_LABEL: Record<string, string> = {
  pending: '待审批', approved: '已通过', rejected: '已驳回',
}
const STATUS_COLOR: Record<string, string> = {
  approved: '#16a34a', pending: '#f59e0b', rejected: '#dc2626',
}

const leaves = ref<LeaveRequestOut[]>([])
const stats = ref<LeaveStats | null>(null)
const loading = ref(false)
const statusFilter = ref<StatusFilter>('pending')
const keyword = ref('')
const page = ref(1)
const pageSize = ref(12)

const detailOpen = ref(false)
const detail = ref<LeaveRequestOut | null>(null)
const suggestion = ref<LeaveSuggestion | null>(null)
const suggestionLoading = ref(false)

const rejectOpen = ref(false)
const rejectReason = ref('')
const rejectTarget = ref<LeaveRequestOut | null>(null)
const reviewing = ref(false)

const relationOpen = ref(false)
const relationLoading = ref(false)
const relationLeaves = ref<LeaveRequestOut[]>([])
const relationStudent = ref<{ id: number; name: string } | null>(null)

const statusOptions: { label: string; value: StatusFilter }[] = [
  { label: '待审批', value: 'pending' },
  { label: '已通过', value: 'approved' },
  { label: '已驳回', value: 'rejected' },
  { label: '全部', value: 'all' },
]

const counts = computed(() => ({
  all: leaves.value.length,
  pending: leaves.value.filter((r) => r.status === 'pending').length,
  approved: leaves.value.filter((r) => r.status === 'approved').length,
  rejected: leaves.value.filter((r) => r.status === 'rejected').length,
}))

const filteredLeaves = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  return leaves.value.filter((r) => {
    if (statusFilter.value !== 'all' && r.status !== statusFilter.value) return false
    if (!kw) return true
    return `${r.student_name || ''} ${r.reason || ''}`.toLowerCase().includes(kw)
  })
})

const pagedLeaves = computed(() => {
  const start = (page.value - 1) * pageSize.value
  return filteredLeaves.value.slice(start, start + pageSize.value)
})

watch([statusFilter, keyword], () => { page.value = 1 })
watch(pageSize, () => { page.value = 1 })

const approvalRate = computed(() => {
  const processed = counts.value.approved + counts.value.rejected
  return processed ? Math.round((counts.value.approved / processed) * 100) : 0
})

const avgDays = computed(() => {
  if (!leaves.value.length) return '0'
  const total = leaves.value.reduce((sum, r) => sum + daysOf(r), 0)
  return (total / leaves.value.length).toFixed(1)
})

const maxTypeTotal = computed(() =>
  Math.max(1, ...(stats.value?.by_type || []).map((t) => t.total)),
)

function barWidth(value: number) {
  return `${Math.round((value / maxTypeTotal.value) * 100)}%`
}

function typeLabel(v: string) {
  return TYPE_LABEL[v] || v || '其他'
}
function statusLabel(v: string) {
  return STATUS_LABEL[v] || v
}
function statusType(v: string): 'warning' | 'success' | 'danger' | 'info' {
  return v === 'pending' ? 'warning' : v === 'approved' ? 'success' : v === 'rejected' ? 'danger' : 'info'
}
function firstChar(name?: string) {
  return name?.trim().slice(0, 1) || '生'
}
function daysOf(r: LeaveRequestOut) {
  const start = new Date(`${r.start_date}T00:00:00`)
  const end = new Date(`${r.end_date}T00:00:00`)
  return Math.max(1, Math.round((end.getTime() - start.getTime()) / 86400000) + 1)
}
function fmtTime(v?: string | null) {
  if (!v) return '—'
  const d = new Date(v)
  return Number.isNaN(d.getTime()) ? String(v).slice(0, 16).replace('T', ' ') : d.toLocaleString('zh-CN', { hour12: false })
}

function aiLabel(v: string) {
  return v === 'approve' ? '建议通过' : v === 'reject' ? '建议驳回' : '建议人工复核'
}
function aiTagType(v: string): 'success' | 'danger' | 'warning' {
  return v === 'approve' ? 'success' : v === 'reject' ? 'danger' : 'warning'
}

async function load() {
  loading.value = true
  try {
    const [list, st] = await Promise.all([getAllLeaves(), getLeaveStats()])
    leaves.value = list
    stats.value = st
    const maxPage = Math.max(1, Math.ceil(filteredLeaves.value.length / pageSize.value))
    if (page.value > maxPage) page.value = maxPage
  } catch {
    ElMessage.error('请假数据加载失败')
  } finally {
    loading.value = false
  }
}

async function openDetail(row: LeaveRequestOut) {
  detail.value = row
  detailOpen.value = true
  suggestion.value = null
  suggestionLoading.value = true
  try {
    suggestion.value = await getLeaveSuggestion(row.id)
  } catch {
    suggestion.value = null
  } finally {
    suggestionLoading.value = false
  }
}

function openReject(row: LeaveRequestOut, prefill = '') {
  rejectTarget.value = row
  rejectReason.value = prefill
  rejectOpen.value = true
}

async function approve(row: LeaveRequestOut) {
  try {
    await ElMessageBox.confirm(
      `确认通过 ${row.student_name || '该学生'} 的${typeLabel(row.leave_type)}请假（${daysOf(row)} 天）？`,
      '通过请假',
      { type: 'warning', confirmButtonText: '通过' },
    )
  } catch {
    return
  }
  await submitReview(row, 'approve')
}

async function submitReject() {
  if (!rejectTarget.value) return
  if (!rejectReason.value.trim()) {
    ElMessage.warning('请填写驳回理由')
    return
  }
  await submitReview(rejectTarget.value, 'reject', rejectReason.value.trim())
}

async function submitReview(row: LeaveRequestOut, action: 'approve' | 'reject', reason?: string) {
  reviewing.value = true
  try {
    const res: any = await reviewLeave(row.id, action, reason)
    ElMessage.success(action === 'approve' ? (res?.message || '已通过') : '已驳回')
    rejectOpen.value = false
    detailOpen.value = false
    await load()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '审批失败')
  } finally {
    reviewing.value = false
  }
}

function adoptSuggestion() {
  if (!detail.value || !suggestion.value) return
  if (suggestion.value.suggestion === 'approve') {
    void approve(detail.value)
  } else if (suggestion.value.suggestion === 'reject') {
    const row = detail.value
    detailOpen.value = false
    openReject(row, suggestion.value.suggested_reject_reason || '')
  }
}

async function openRelation(row: LeaveRequestOut) {
  relationStudent.value = { id: row.student_id, name: row.student_name || '该学生' }
  relationOpen.value = true
  relationLoading.value = true
  relationLeaves.value = []
  try {
    relationLeaves.value = await getAllLeaves(undefined, row.student_id)
  } catch {
    ElMessage.error('请假记录加载失败')
  } finally {
    relationLoading.value = false
  }
}

const relationOption = computed<any>(() => {
  const rows = relationLeaves.value
  const student = relationStudent.value
  if (!rows.length || !student) return null

  const typeCounts = new Map<string, number>()
  rows.forEach((r) => {
    const key = TYPE_LABEL[r.leave_type] ? r.leave_type : 'other'
    typeCounts.set(key, (typeCounts.get(key) || 0) + 1)
  })

  const typeColor: Record<string, string> = {
    sick: '#f59e0b', personal: '#3b82f6', competition: '#8b5cf6', other: '#64748b',
  }
  const nodes: any[] = [{
    id: 'student',
    name: student.name,
    symbolSize: 62,
    category: 0,
    itemStyle: { color: '#2563eb', shadowBlur: 18, shadowColor: 'rgba(37,99,235,.35)' },
    label: { show: true, color: '#fff', fontWeight: 600, fontSize: 13 },
  }]
  const links: any[] = []

  typeCounts.forEach((count, key) => {
    nodes.push({
      id: `type-${key}`,
      name: `${TYPE_LABEL[key]}\n${count} 次`,
      symbolSize: Math.min(30 + count * 5, 56),
      category: 1,
      itemStyle: { color: typeColor[key] || '#64748b' },
      label: { show: true, color: '#fff', fontSize: 11, lineHeight: 15 },
    })
    links.push({
      source: 'student',
      target: `type-${key}`,
      value: count,
      label: { show: true, formatter: `${count}`, color: '#64748b', fontSize: 10 },
    })
  })

  const recent = [...rows]
    .sort((a, b) => String(b.created_at || '').localeCompare(String(a.created_at || '')))
    .slice(0, 10)
  recent.forEach((r, i) => {
    const key = TYPE_LABEL[r.leave_type] ? r.leave_type : 'other'
    const fullReason = r.reason || '未填写事由'
    const shortReason = fullReason.length > 12 ? `${fullReason.slice(0, 12)}…` : fullReason
    nodes.push({
      id: `reason-${i}`,
      name: shortReason,
      symbolSize: 20,
      category: 2,
      itemStyle: { color: STATUS_COLOR[r.status] || '#94a3b8' },
      value: `${fullReason}\n${r.start_date} 至 ${r.end_date} · ${statusLabel(r.status)}`,
      label: { show: true, color: '#475569', fontSize: 10, position: 'bottom', distance: 4 },
    })
    links.push({ source: `type-${key}`, target: `reason-${i}` })
  })

  return {
    tooltip: {
      formatter: (params: any) => {
        if (params.dataType === 'edge') return `请假 ${params.data.value ?? ''} 次`
        const v = params.data?.value
        if (v) return `${params.data.name}\n${v}`
        return params.data?.name || ''
      },
    },
    legend: [{ data: ['学生', '请假类型', '具体原因'], bottom: 0, itemWidth: 10, itemHeight: 10, textStyle: { fontSize: 11, color: '#64748b' } }],
    series: [{
      type: 'graph',
      layout: 'force',
      roam: true,
      draggable: true,
      categories: [{ name: '学生' }, { name: '请假类型' }, { name: '具体原因' }],
      force: { repulsion: 340, edgeLength: [90, 150], gravity: 0.08 },
      data: nodes,
      links,
      lineStyle: { color: '#cbd5e1', width: 1.2, curveness: 0.08 },
      emphasis: { focus: 'adjacency', lineStyle: { width: 2, color: '#94a3b8' } },
      labelLayout: { hideOverlap: true },
    }],
  }
})

onMounted(load)
</script>

<style scoped>
.lv-panel { padding-top: 4px; }

/* ===== 统计 ===== */
.lv-stats {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
  margin-bottom: 12px;
}
.lv-stat {
  display: flex;
  flex-direction: column;
  gap: 3px;
  padding: 14px 16px;
  background: #fff;
  border: 1px solid #eef2f7;
  border-radius: 12px;
}
.lv-stat-label { color: #7b8498; font-size: 12px; }
.lv-stat-value { color: #111318; font-size: 24px; line-height: 1.2; }
.lv-stat-value.warn { color: #d97706; }
.lv-stat-value.ok { color: #16a34a; }
.lv-stat em { color: #9aa0a6; font-size: 11px; font-style: normal; }

.lv-insight {
  display: grid;
  grid-template-columns: minmax(0, 1.4fr) minmax(0, 1fr);
  gap: 12px;
  margin-bottom: 14px;
}
.lv-type-card,
.lv-class-card {
  background: #fff;
  border: 1px solid #eef2f7;
  border-radius: 12px;
  padding: 14px 16px;
}
.lv-section-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  margin-bottom: 10px;
}
.lv-section-head span { color: #111318; font-size: 13px; font-weight: 600; }
.lv-section-head em { color: #9aa0a6; font-size: 11px; font-style: normal; }
.lv-type-list { display: flex; flex-direction: column; gap: 9px; }
.lv-type-row { display: flex; align-items: center; gap: 10px; }
.lv-type-name { width: 44px; color: #475569; font-size: 12px; flex-shrink: 0; }
.lv-type-track { flex: 1; display: flex; height: 8px; overflow: hidden; border-radius: 999px; background: #f1f5f9; }
.lv-type-track i { display: block; height: 100%; }
.lv-type-track i.ok { background: #22c55e; }
.lv-type-track i.pending { background: #f59e0b; }
.lv-type-track i.bad { background: #ef4444; }
.lv-type-total { width: 28px; text-align: right; color: #111318; font-size: 12px; font-weight: 600; }
.lv-class-list { display: flex; flex-direction: column; gap: 7px; }
.lv-class-row { display: flex; align-items: center; gap: 8px; font-size: 12px; }
.lv-rank {
  display: grid; place-items: center; width: 18px; height: 18px;
  border-radius: 6px; background: #f1f5f9; color: #94a3b8; font-size: 10px; font-weight: 700;
}
.lv-rank.top { background: #eff6ff; color: #2563eb; }
.lv-class-name { flex: 1; color: #475569; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.lv-class-total { color: #111318; font-weight: 600; }

/* ===== 筛选 ===== */
.lv-toolbar { display: flex; align-items: center; gap: 10px; margin-bottom: 12px; flex-wrap: wrap; }
.lv-filter {
  display: inline-flex; align-items: center; gap: 2px; padding: 3px;
  background: #f2f5f9; border: 1px solid #e8edf5; border-radius: 10px;
}
.lv-filter-item {
  border: 0; background: transparent; color: #64748b;
  font-family: inherit; font-size: 13px; font-weight: 500; line-height: 1;
  padding: 7px 12px; border-radius: 8px; cursor: pointer;
  transition: color .15s ease, background-color .15s ease, box-shadow .15s ease;
}
.lv-filter-item em { margin-left: 5px; font-style: normal; font-size: 11px; color: #9aa0a6; }
.lv-filter-item:hover { color: #334155; background: rgba(255,255,255,.7); }
.lv-filter-item.active {
  color: #2563eb; background: #fff; font-weight: 600;
  box-shadow: 0 1px 3px rgba(15, 23, 42, .1);
}
.lv-filter-item.active em { color: #2563eb; }
.lv-total { color: #9aa0a6; font-size: 12px; }

/* ===== 请假单卡片 ===== */
.lv-cards {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
}
.lv-card {
  display: flex;
  flex-direction: column;
  background: #fff;
  border: 1px solid #eef2f7;
  border-radius: 12px;
  overflow: hidden;
  transition: box-shadow .18s ease, transform .18s ease;
}
.lv-card:hover { box-shadow: 0 8px 24px rgba(15, 23, 42, .06); transform: translateY(-1px); }
.lv-card.is-pending { border-left: 3px solid #f59e0b; }
.lv-card.is-approved { border-left: 3px solid #22c55e; }
.lv-card.is-rejected { border-left: 3px solid #ef4444; }
.lv-card-head {
  display: flex; align-items: center; justify-content: space-between; gap: 8px;
  padding: 11px 12px 8px;
}
.lv-person { display: flex; align-items: center; gap: 8px; min-width: 0; }
.lv-avatar {
  display: grid; place-items: center; width: 32px; height: 32px; flex-shrink: 0;
  border-radius: 10px; background: #eff6ff; color: #2563eb; font-size: 13px; font-weight: 700;
}
.lv-avatar.large { width: 44px; height: 44px; border-radius: 13px; font-size: 17px; }
.lv-person-info { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.lv-person-info b { color: #111318; font-size: 13px; }
.lv-person-info em { color: #9aa0a6; font-size: 10.5px; font-style: normal; }
.lv-card-tags { display: flex; align-items: center; gap: 6px; flex-shrink: 0; }
.lv-created { color: #9aa0a6; font-size: 10px; }
.lv-card-body { padding: 0 12px 8px; }
.lv-dates { display: flex; align-items: center; gap: 6px; margin-bottom: 7px; }
.lv-date {
  display: flex; flex-direction: column; gap: 1px;
  padding: 4px 8px; border-radius: 8px; background: #f8fafc;
}
.lv-date em { color: #9aa0a6; font-size: 9.5px; font-style: normal; }
.lv-date b { color: #334155; font-size: 11.5px; font-weight: 600; }
.lv-arrow { color: #cbd5e1; font-size: 12px; }
.lv-returned {
  margin-left: auto; padding: 2px 7px; border-radius: 999px;
  background: #ecfdf3; color: #16a34a; font-size: 10px;
}
.lv-reason {
  margin: 0; color: #475569; font-size: 12px; line-height: 1.65;
  white-space: pre-wrap; word-break: break-word;
  display: -webkit-box; -webkit-line-clamp: 3; -webkit-box-orient: vertical; overflow: hidden;
}
.lv-reject-msg {
  margin: 7px 0 0; padding: 6px 8px; border-radius: 7px;
  background: #fef2f2; color: #b91c1c; font-size: 11.5px; line-height: 1.55;
  display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden;
}
.lv-card-foot {
  display: flex; align-items: center; gap: 2px;
  padding: 7px 12px; border-top: 1px solid #f4f6fa;
}
.lv-card-foot :deep(.el-button) { font-size: 12px; }
.lv-foot-spacer { flex: 1; }
.lv-pager { display: flex; justify-content: flex-end; margin-top: 14px; }

/* ===== 详情 ===== */
.lv-slip-head {
  display: flex; align-items: center; justify-content: space-between; gap: 12px;
  padding-bottom: 14px; border-bottom: 1px dashed #e8edf5;
}
.lv-slip-person { display: flex; align-items: center; gap: 12px; }
.lv-slip-person h3 { margin: 0 0 3px; font-size: 18px; color: #111318; }
.lv-slip-person p { margin: 0; color: #6b7280; font-size: 12.5px; }
.lv-slip-grid {
  display: grid; grid-template-columns: 1fr 1fr; gap: 10px;
  margin: 14px 0; padding: 14px; background: #f8fafc; border-radius: 12px;
}
.lv-slip-item { display: flex; flex-direction: column; gap: 2px; }
.lv-slip-item em { color: #9aa0a6; font-size: 10.5px; font-style: normal; }
.lv-slip-item b { color: #334155; font-size: 12.5px; font-weight: 600; }
.lv-detail-section { margin-top: 18px; }
.lv-detail-section h4 { margin: 0 0 8px; color: #374151; font-size: 13px; }
.lv-detail-reason {
  margin: 0; padding: 12px 14px; border-radius: 10px;
  background: #f8fafc; color: #374151; font-size: 13px; line-height: 1.85;
  white-space: pre-wrap; word-break: break-word;
}
.lv-reject-box {
  margin: 0; padding: 10px 12px; border-radius: 10px;
  background: #fef2f2; color: #b91c1c; font-size: 13px; line-height: 1.7;
  white-space: pre-wrap; word-break: break-word;
}

/* ===== AI ===== */
.lv-ai-loading { display: flex; align-items: center; gap: 6px; color: #6b7280; font-size: 12.5px; }
.lv-ai {
  padding: 13px 14px; border-radius: 12px; border: 1px solid #e8edf5; background: #f8fafc;
}
.lv-ai.is-approve { border-color: #bbf7d0; background: #f0fdf4; }
.lv-ai.is-review { border-color: #fde68a; background: #fffbeb; }
.lv-ai.is-reject { border-color: #fecaca; background: #fef2f2; }
.lv-ai-head { display: flex; align-items: center; gap: 7px; margin-bottom: 7px; }
.lv-ai-head b { color: #111318; font-size: 13px; }
.lv-ai-head .el-tag { margin-left: auto; }
.lv-ai-summary { margin: 0 0 8px; color: #374151; font-size: 12.5px; line-height: 1.7; }
.lv-ai-factors { display: flex; flex-wrap: wrap; gap: 6px; margin-top: 6px; }
.lv-ai-factors span { padding: 2px 8px; border-radius: 999px; font-size: 11px; }
.lv-ai-factors .ok { background: #ecfdf3; color: #15803d; }
.lv-ai-factors .risk { background: #fef2f2; color: #b91c1c; }
.lv-ai-note { margin: 9px 0 0; color: #9aa0a6; font-size: 10.5px; line-height: 1.6; }
.lv-ai-actions { margin-top: 10px; }
.lv-ai-manual { color: #b45309; font-size: 12px; }
.lv-ai-empty { color: #9aa0a6; font-size: 12.5px; }
.lv-detail-actions {
  display: flex; align-items: center; gap: 8px;
  margin-top: 22px; padding-top: 16px; border-top: 1px solid #eef2f7;
}
.lv-reject-tip { margin: 0 0 10px; color: #6b7280; font-size: 12.5px; }
.lv-relation { min-height: 240px; }
.lv-relation-note { margin: 8px 0 0; color: #9aa0a6; font-size: 11.5px; line-height: 1.6; }

@media (max-width: 1100px) {
  .lv-stats { grid-template-columns: repeat(2, 1fr); }
  .lv-insight { grid-template-columns: 1fr; }
  .lv-cards { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
@media (max-width: 760px) {
  .lv-cards { grid-template-columns: 1fr; }
}
@media (max-width: 600px) {
  .lv-stats { grid-template-columns: 1fr 1fr; }
  .lv-slip-grid { grid-template-columns: 1fr; }
}
</style>