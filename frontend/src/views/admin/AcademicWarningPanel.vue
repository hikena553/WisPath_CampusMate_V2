<template>
  <div class="aw-panel">
    <div class="aw-kpis">
      <div class="aw-kpi is-pending"><span>待处置</span><b>{{ summary.pending }}</b></div>
      <div class="aw-kpi is-severe"><span>严重</span><b>{{ summary.severe }}</b></div>
      <div class="aw-kpi is-following"><span>跟进中</span><b>{{ summary.following }}</b></div>
      <div class="aw-kpi is-closed"><span>已闭环</span><b>{{ summary.closed }}</b></div>
    </div>

    <div class="aw-toolbar">
      <el-select v-model="filters.status" clearable placeholder="全部状态" style="width: 128px" @change="load">
        <el-option label="待处置" value="pending" />
        <el-option label="跟进中" value="following" />
        <el-option label="已闭环" value="closed" />
        <el-option label="已忽略" value="dismissed" />
      </el-select>
      <el-select v-model="filters.severity" clearable placeholder="全部等级" style="width: 128px" @change="load">
        <el-option label="严重" value="severe" />
        <el-option label="中度" value="moderate" />
        <el-option label="轻度" value="mild" />
      </el-select>
      <el-select v-model="filters.semester" clearable placeholder="全部学期" style="width: 190px" @change="load">
        <el-option v-for="s in semesters" :key="s.value" :label="s.label" :value="s.value" />
      </el-select>
      <el-input
        v-model="filters.keyword"
        clearable
        placeholder="学生姓名 / 学号 / 课程"
        style="width: 220px"
        @keyup.enter="load"
        @clear="load"
      />
      <el-button @click="load">查询</el-button>
      <div class="aw-toolbar-right">
        <el-button type="primary" :loading="scanning" @click="rescan">重新评估</el-button>
        <el-button @click="rulesVisible = true">预警规则</el-button>
        <el-button @click="exportCsv">导出 CSV</el-button>
      </div>
    </div>

    <el-table :data="rows" v-loading="loading" stripe size="small" empty-text="暂无学业预警">
      <el-table-column label="学生" min-width="150">
        <template #default="{ row }">
          <div class="aw-student">
            <b>{{ row.student_name }}</b>
            <span>{{ row.student_no }}<template v-if="row.class_name"> · {{ row.class_name }}</template></span>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="等级" width="84">
        <template #default="{ row }">
          <el-tag :type="severityType(row.severity)" effect="plain" size="small">{{ row.severity_label }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="预警" min-width="220">
        <template #default="{ row }">
          <div class="aw-title">{{ row.title }}</div>
          <div class="aw-sub">{{ row.rule_label }}<template v-if="row.course_name"> · {{ row.course_name }}</template> · {{ row.semester }}</div>
        </template>
      </el-table-column>
      <el-table-column label="指标" min-width="180" show-overflow-tooltip>
        <template #default="{ row }">{{ metricText(row) }}</template>
      </el-table-column>
      <el-table-column label="状态" width="86">
        <template #default="{ row }">
          <el-tag :type="statusType(row.status)" effect="plain" size="small">{{ row.status_label }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="学生已读" width="86">
        <template #default="{ row }">
          <span :class="row.student_ack_at ? 'aw-ack' : 'aw-unack'">{{ row.student_ack_at ? '已确认' : '未确认' }}</span>
        </template>
      </el-table-column>
      <el-table-column label="首次发现" width="116">
        <template #default="{ row }">{{ (row.first_detected_at || '').slice(0, 10) }}</template>
      </el-table-column>
      <el-table-column label="操作" width="112" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" @click="openDrawer(row)">处置</el-button>
        </template>
      </el-table-column>
    </el-table>

    <div class="aw-pager">
      <el-pagination
        v-model:current-page="page"
        :page-size="pageSize"
        :total="total"
        layout="prev, pager, next, total"
        @current-change="load"
      />
    </div>

    <el-drawer v-model="drawerVisible" title="学业预警处置" size="min(560px, 94vw)" append-to-body>
      <div v-if="active" class="aw-detail">
        <header class="aw-detail-head">
          <div>
            <h3>{{ active.student_name }} <small>{{ active.student_no }}</small></h3>
            <p>{{ active.class_name || '班级未设置' }} · {{ active.semester }}</p>
          </div>
          <el-tag :type="severityType(active.severity)" effect="plain">{{ active.severity_label }}</el-tag>
        </header>

        <div class="aw-detail-block">
          <span>预警事项</span>
          <p><b>{{ active.title }}</b></p>
          <p class="aw-detail-text">{{ active.detail }}</p>
        </div>

        <div class="aw-metric-grid">
          <div v-for="item in metricEntries" :key="item.label">
            <span>{{ item.label }}</span>
            <b>{{ item.value }}</b>
          </div>
        </div>

        <div class="aw-detail-block">
          <span>处置状态</span>
          <div class="aw-status-actions">
            <el-button
              v-for="s in statusOptions"
              :key="s.value"
              :type="active.status === s.value ? 'primary' : 'default'"
              size="small"
              @click="setStatus(s.value)"
            >{{ s.label }}</el-button>
          </div>
        </div>

        <div class="aw-detail-block">
          <span>处置备注</span>
          <el-input v-model="note" type="textarea" :rows="3" placeholder="例如：已约谈、已通知家长、安排补考复习" />
        </div>

        <div class="aw-detail-actions">
          <el-button :loading="notifying" @click="notifyStudent">通知学生</el-button>
          <el-button :loading="tasking" @click="createTask">建跟进任务</el-button>
          <el-button type="primary" :loading="saving" @click="saveNote">保存处置</el-button>
        </div>

        <div class="aw-detail-foot">
          <span>首次发现：{{ (active.first_detected_at || '').replace('T', ' ').slice(0, 16) }}</span>
          <span v-if="active.notified_at">最近通知：{{ active.notified_at.replace('T', ' ').slice(0, 16) }}</span>
        </div>
      </div>
    </el-drawer>

    <el-dialog v-model="rulesVisible" title="学业预警规则" width="520px" append-to-body>
      <el-form label-width="120px">
        <el-form-item label="启用预警"><el-switch v-model="rules.enabled" /></el-form-item>
        <el-form-item label="不及格线">
          <el-input-number v-model="rules.fail_score" :min="0" :max="100" :step="1" />
        </el-form-item>
        <el-form-item label="不及格门数">
          <el-input-number v-model="rules.fail_count" :min="1" :max="20" />
          <span class="aw-rule-hint">达到该门数生成一条严重预警</span>
        </el-form-item>
        <el-form-item label="学期绩点线">
          <el-input-number v-model="rules.gpa_low" :min="0" :max="5" :step="0.1" :precision="1" />
        </el-form-item>
        <el-form-item label="绩点下滑阈值">
          <el-input-number v-model="rules.gpa_drop" :min="0" :max="5" :step="0.1" :precision="1" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="rulesVisible = false">取消</el-button>
        <el-button type="primary" :loading="savingRules" @click="saveRules">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  adminCreateWarningTask, adminGetAcademicWarnings, adminGetWarningRules,
  adminGetWarningSummary, adminNotifyWarning, adminPatchWarning,
  adminSaveWarningRules, adminScanWarnings,
  type AcademicWarning, type AcademicWarningSummary, type WarningRules,
} from '@/api/academicWarning'
import { adminGetManagedSemesters, type ManagedSemester } from '@/api/academic'

const loading = ref(false)
const scanning = ref(false)
const rows = ref<AcademicWarning[]>([])
const total = ref(0)
const page = ref(1)
const pageSize = 20
const summary = ref<AcademicWarningSummary>({
  total: 0, pending: 0, following: 0, closed: 0, dismissed: 0,
  severe: 0, moderate: 0, mild: 0, by_status: {}, by_severity: {},
})
const semesters = ref<ManagedSemester[]>([])
const filters = reactive({ status: '', severity: '', semester: '', keyword: '' })

const drawerVisible = ref(false)
const active = ref<AcademicWarning | null>(null)
const note = ref('')
const notifying = ref(false)
const tasking = ref(false)
const saving = ref(false)

const rulesVisible = ref(false)
const savingRules = ref(false)
const rules = reactive<WarningRules>({
  enabled: true, fail_score: 60, fail_count: 3, gpa_low: 2, gpa_drop: 0.3,
  severe_fail_score: 50, severe_gpa_low: 1.5, severe_gpa_drop: 0.6,
})

const statusOptions = [
  { value: 'pending', label: '待处置' },
  { value: 'following', label: '跟进中' },
  { value: 'closed', label: '已闭环' },
  { value: 'dismissed', label: '已忽略' },
]

const metricEntries = computed(() => {
  const m = active.value?.metric || {}
  const entries: { label: string; value: string }[] = []
  if (m.score != null) entries.push({ label: '课程分数', value: String(m.score) })
  if (m.gpa != null) entries.push({ label: '学期绩点', value: String(m.gpa) })
  if (m.prev_gpa != null) entries.push({ label: '上学期绩点', value: String(m.prev_gpa) })
  if (m.fail_count != null) entries.push({ label: '不及格门数', value: String(m.fail_count) })
  if (m.delta != null) entries.push({ label: '下滑幅度', value: String(m.delta) })
  return entries
})

function severityType(severity: string): 'danger' | 'warning' | 'info' {
  return severity === 'severe' ? 'danger' : severity === 'moderate' ? 'warning' : 'info'
}
function statusType(status: string): 'success' | 'warning' | 'info' | 'danger' {
  return status === 'closed' ? 'success' : status === 'following' ? 'warning' : status === 'dismissed' ? 'info' : 'danger'
}
function metricText(row: AcademicWarning) {
  const m = row.metric || {}
  const parts: string[] = []
  if (m.score != null) parts.push(`分数 ${m.score}`)
  if (m.gpa != null) parts.push(`绩点 ${m.gpa}`)
  if (m.prev_gpa != null) parts.push(`上学期 ${m.prev_gpa}`)
  if (m.fail_count != null) parts.push(`挂科 ${m.fail_count} 门`)
  if (m.delta != null) parts.push(`下降 ${m.delta}`)
  return parts.join(' · ') || '—'
}

async function load() {
  loading.value = true
  try {
    const [list, sum] = await Promise.all([
      adminGetAcademicWarnings({
        status: filters.status || undefined,
        severity: filters.severity || undefined,
        semester: filters.semester || undefined,
        keyword: filters.keyword.trim() || undefined,
        page: page.value,
        page_size: pageSize,
      }),
      adminGetWarningSummary(),
    ])
    rows.value = list.items
    total.value = list.total
    summary.value = sum
  } catch {
    ElMessage.error('学业预警加载失败')
  } finally {
    loading.value = false
  }
}

async function loadSemesters() {
  try {
    semesters.value = await adminGetManagedSemesters()
  } catch {
    semesters.value = []
  }
}

async function rescan() {
  try {
    await ElMessageBox.confirm('将按当前规则重新评估成绩并更新台账，是否继续？', '重新评估', {
      type: 'info', confirmButtonText: '开始评估',
    })
  } catch {
    return
  }
  scanning.value = true
  try {
    const result = await adminScanWarnings({})
    ElMessage.success(`已评估 ${result.students} 人，新增 ${result.created} 条，更新 ${result.updated} 条`)
    await load()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '评估失败')
  } finally {
    scanning.value = false
  }
}

function openDrawer(row: AcademicWarning) {
  active.value = row
  note.value = row.resolution_note || ''
  drawerVisible.value = true
}

async function setStatus(status: string) {
  if (!active.value) return
  saving.value = true
  try {
    active.value = await adminPatchWarning(active.value.id, { status, resolution_note: note.value })
    ElMessage.success('状态已更新')
    await load()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '更新失败')
  } finally {
    saving.value = false
  }
}

async function saveNote() {
  if (!active.value) return
  saving.value = true
  try {
    active.value = await adminPatchWarning(active.value.id, { resolution_note: note.value })
    ElMessage.success('处置备注已保存')
    await load()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '保存失败')
  } finally {
    saving.value = false
  }
}

async function notifyStudent() {
  if (!active.value) return
  notifying.value = true
  try {
    await adminNotifyWarning(active.value.id)
    ElMessage.success('已通知学生')
    await load()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '通知失败')
  } finally {
    notifying.value = false
  }
}

async function createTask() {
  if (!active.value) return
  tasking.value = true
  try {
    const res = await adminCreateWarningTask(active.value.id)
    ElMessage.success(`已建跟进任务 #${res.task_id}`)
    await load()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '建任务失败')
  } finally {
    tasking.value = false
  }
}

async function loadRules() {
  try {
    Object.assign(rules, await adminGetWarningRules())
  } catch { /* 使用默认值 */ }
}
async function saveRules() {
  savingRules.value = true
  try {
    Object.assign(rules, await adminSaveWarningRules(rules))
    ElMessage.success('规则已保存')
    rulesVisible.value = false
    await load()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '保存失败')
  } finally {
    savingRules.value = false
  }
}

function exportCsv() {
  const header = ['学生', '学号', '班级', '等级', '规则', '学期', '课程', '标题', '状态', '首次发现']
  const lines = rows.value.map((row) => [
    row.student_name, row.student_no, row.class_name, row.severity_label,
    row.rule_label, row.semester, row.course_name, row.title, row.status_label,
    (row.first_detected_at || '').slice(0, 10),
  ])
  const csv = [header, ...lines]
    .map((cols) => cols.map((c) => `"${String(c ?? '').replace(/"/g, '""')}"`).join(','))
    .join('\n')
  const blob = new Blob(['\ufeff' + csv], { type: 'text/csv;charset=utf-8' })
  const link = document.createElement('a')
  link.href = URL.createObjectURL(blob)
  link.download = `学业预警_${new Date().toISOString().slice(0, 10)}.csv`
  link.click()
  URL.revokeObjectURL(link.href)
}

onMounted(() => {
  void load()
  void loadSemesters()
  void loadRules()
})

defineExpose({ refresh: load })
</script>

<style scoped>
.aw-panel { display: flex; flex-direction: column; gap: 14px; }
.aw-kpis { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 12px; }
.aw-kpi { background: #eef1f5; border: 1px solid #e5e9ef; border-radius: 12px; padding: 14px 16px; display: flex; flex-direction: column; gap: 6px; }
.aw-kpi span { font-size: 12px; color: #6b7280; }
.aw-kpi b { font-size: 26px; line-height: 1; color: #111318; }
.aw-kpi.is-pending b { color: #d97706; }
.aw-kpi.is-severe b { color: #dc2626; }
.aw-kpi.is-following b { color: #2563eb; }
.aw-kpi.is-closed b { color: #16a34a; }
.aw-toolbar { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.aw-toolbar-right { display: flex; gap: 8px; margin-left: auto; }
.aw-student { display: flex; flex-direction: column; gap: 2px; }
.aw-student b { font-size: 13px; color: #111318; }
.aw-student span { font-size: 11px; color: #9ca3af; }
.aw-title { font-size: 13px; color: #111318; font-weight: 500; }
.aw-sub { font-size: 11px; color: #9ca3af; margin-top: 2px; }
.aw-ack { color: #16a34a; font-size: 12px; }
.aw-unack { color: #9ca3af; font-size: 12px; }
.aw-pager { display: flex; justify-content: flex-end; }
.aw-detail { display: flex; flex-direction: column; gap: 18px; }
.aw-detail-head { display: flex; justify-content: space-between; align-items: flex-start; gap: 12px; }
.aw-detail-head h3 { margin: 0; font-size: 18px; color: #111318; }
.aw-detail-head h3 small { margin-left: 6px; font-size: 12px; font-weight: 400; color: #9ca3af; }
.aw-detail-head p { margin: 4px 0 0; font-size: 12px; color: #6b7280; }
.aw-detail-block > span { display: block; font-size: 12px; color: #9ca3af; margin-bottom: 8px; }
.aw-detail-block p { margin: 0; font-size: 13px; color: #111318; }
.aw-detail-text { margin-top: 6px !important; line-height: 1.7; color: #4b5563 !important; }
.aw-metric-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 10px; }
.aw-metric-grid > div { background: #eef1f5; border: 1px solid #e5e9ef; border-radius: 10px; padding: 10px 12px; display: flex; flex-direction: column; gap: 4px; }
.aw-metric-grid span { font-size: 11px; color: #9ca3af; }
.aw-metric-grid b { font-size: 18px; color: #111318; }
.aw-status-actions { display: flex; gap: 8px; flex-wrap: wrap; }
.aw-detail-actions { display: flex; gap: 10px; flex-wrap: wrap; padding-top: 6px; }
.aw-detail-foot { display: flex; flex-direction: column; gap: 4px; font-size: 11px; color: #9ca3af; border-top: 1px solid #eef0f2; padding-top: 12px; }
.aw-rule-hint { margin-left: 8px; font-size: 11px; color: #9ca3af; }
</style>
