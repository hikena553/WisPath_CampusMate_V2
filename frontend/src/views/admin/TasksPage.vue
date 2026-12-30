<template>
  <div class="admin-service-page tasks-page">
    <header v-if="!props.embedded" class="page-head">
      <div class="head-left">
        <h1>跟进任务</h1>
        <p>请假、学业预警等业务会自动生成待办；在这里跟进、办结，形成处理闭环。</p>
      </div>
      <div class="tp-head-actions">
        <el-button :loading="autoLoading" @click="autoGenerate">智能生成</el-button>
        <el-button :loading="loading" @click="load">刷新</el-button>
      </div>
    </header>

    <div class="tp-stats">
      <div class="tp-stat"><b>{{ summary.pending }}</b><span>待跟进</span></div>
      <div class="tp-stat is-warn"><b>{{ summary.overdue }}</b><span>已逾期</span></div>
      <div class="tp-stat"><b>{{ summary.today }}</b><span>今日到期</span></div>
      <div class="tp-stat"><b>{{ summary.done_this_week }}</b><span>本周办结</span></div>
    </div>

    <div class="tp-filter">
      <el-radio-group v-model="status" @change="load">
        <el-radio-button value="">全部</el-radio-button>
        <el-radio-button value="pending">待处理</el-radio-button>
        <el-radio-button value="contacted">已联系</el-radio-button>
        <el-radio-button value="cared">已关怀</el-radio-button>
        <el-radio-button value="done">已办结</el-radio-button>
      </el-radio-group>
      <el-select v-model="due" clearable placeholder="时间范围" style="width: 130px" @change="load">
        <el-option label="已逾期" value="overdue" />
        <el-option label="今日到期" value="today" />
        <el-option label="今日需提醒" value="remind" />
      </el-select>
      <el-select v-model="priority" clearable placeholder="优先级" style="width: 120px" @change="load">
        <el-option label="高" value="high" />
        <el-option label="中" value="mid" />
        <el-option label="低" value="low" />
      </el-select>
      <el-button type="primary" @click="openCreate">新建任务</el-button>
      <el-button v-if="props.embedded" :loading="autoLoading" @click="autoGenerate">智能生成</el-button>
      <el-button v-if="props.embedded" :loading="loading" @click="load">刷新</el-button>
    </div>

    <el-table :data="tasks" v-loading="loading" stripe empty-text="暂无跟进任务">
      <el-table-column label="任务" min-width="240">
        <template #default="{ row }">
          <b class="tp-title">{{ row.title }}</b>
          <div class="tp-sub">
            <span v-if="row.student_name">{{ row.student_name }}</span>
            <span v-if="row.detail" class="tp-detail">{{ row.detail }}</span>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="来源" width="100">
        <template #default="{ row }">{{ sourceLabel(row.source_type) }}</template>
      </el-table-column>
      <el-table-column label="优先级" width="80">
        <template #default="{ row }">
          <el-tag :type="row.priority === 'high' ? 'danger' : row.priority === 'low' ? 'info' : 'warning'" effect="plain" size="small">
            {{ priorityLabel(row.priority) }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="截止" width="110">
        <template #default="{ row }">
          <span :class="{ 'tp-overdue': row.overdue }">{{ row.due_at || '—' }}</span>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="90">
        <template #default="{ row }">{{ statusLabel(row.status) }}</template>
      </el-table-column>
      <el-table-column label="操作" width="180" fixed="right">
        <template #default="{ row }">
          <template v-if="row.status !== 'done'">
            <el-button v-if="row.status === 'pending'" link type="primary" @click="advance(row, 'contacted')">标记已联系</el-button>
            <el-button v-else-if="row.status === 'contacted'" link type="primary" @click="advance(row, 'cared')">标记已关怀</el-button>
            <el-button link type="success" @click="advance(row, 'done')">办结</el-button>
          </template>
          <span v-else class="tp-done">已办结</span>
          <el-button link type="danger" @click="remove(row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-dialog v-model="createVisible" title="新建跟进任务" width="480px" append-to-body>
      <el-form label-width="76px">
        <el-form-item label="标题" required><el-input v-model="form.title" maxlength="200" /></el-form-item>
        <el-form-item label="说明"><el-input v-model="form.detail" type="textarea" :rows="3" maxlength="500" /></el-form-item>
        <el-form-item label="优先级">
          <el-select v-model="form.priority" style="width: 100%">
            <el-option label="高" value="high" />
            <el-option label="中" value="mid" />
            <el-option label="低" value="low" />
          </el-select>
        </el-form-item>
        <el-form-item label="截止日期">
          <el-date-picker v-model="form.due_at" type="date" value-format="YYYY-MM-DD" style="width: 100%" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="createVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">创建</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  autoGenerateTasks, createTask, deleteTask, getTaskSummary, getTasks, updateTask,
  type TeacherTask, type TeacherTaskSummary,
} from '@/api/teacherTasks'

const props = withDefaults(defineProps<{ embedded?: boolean }>(), { embedded: false })

const tasks = ref<TeacherTask[]>([])
const summary = ref<TeacherTaskSummary>({ pending: 0, overdue: 0, today: 0, done_this_week: 0, total: 0, high: 0, remind_today: 0 })
const loading = ref(false)
const status = ref('')
const due = ref('')
const priority = ref('')
const autoLoading = ref(false)

const createVisible = ref(false)
const saving = ref(false)
const form = reactive({ title: '', detail: '', priority: 'mid', due_at: '' })

const SOURCE_LABELS: Record<string, string> = {
  manual: '手动', academic_warning: '学业预警', leave: '请假', crisis: '危机', care: '关怀', auto: '智能生成',
}
const PRIORITY_LABELS: Record<string, string> = { high: '高', mid: '中', low: '低' }
const STATUS_LABELS: Record<string, string> = {
  pending: '待处理', contacted: '已联系', cared: '已关怀', done: '已办结', expired: '已过期',
}
function sourceLabel(v: string) { return SOURCE_LABELS[v] || v }
function priorityLabel(v: string) { return PRIORITY_LABELS[v] || v }
function statusLabel(v: string) { return STATUS_LABELS[v] || v }

async function load() {
  loading.value = true
  try {
    const [list, sum] = await Promise.all([
      getTasks({
        status: status.value || undefined,
        due: due.value || undefined,
        priority: priority.value || undefined,
        limit: 100,
      }),
      getTaskSummary(),
    ])
    tasks.value = list
    summary.value = sum
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '任务加载失败')
  } finally {
    loading.value = false
  }
}

async function autoGenerate() {
  autoLoading.value = true
  try {
    const res = await autoGenerateTasks()
    ElMessage.success(res.created ? `已生成 ${res.created} 条跟进任务` : '暂无可自动生成的任务')
    await load()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '生成失败')
  } finally {
    autoLoading.value = false
  }
}

async function advance(row: TeacherTask, next: string) {
  try {
    await updateTask(row.id, { status: next })
    ElMessage.success(next === 'done' ? '已办结' : '状态已更新')
    await load()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '更新失败')
  }
}

function openCreate() {
  Object.assign(form, { title: '', detail: '', priority: 'mid', due_at: '' })
  createVisible.value = true
}

async function save() {
  if (!form.title.trim()) { ElMessage.warning('请填写任务标题'); return }
  saving.value = true
  try {
    await createTask({
      title: form.title.trim(),
      detail: form.detail.trim() || null,
      priority: form.priority,
      due_at: form.due_at || null,
    })
    ElMessage.success('任务已创建')
    createVisible.value = false
    await load()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '创建失败')
  } finally {
    saving.value = false
  }
}

async function remove(row: TeacherTask) {
  try {
    await ElMessageBox.confirm(`删除任务「${row.title}」？`, '删除任务', { type: 'warning' })
    await deleteTask(row.id)
    ElMessage.success('已删除')
    await load()
  } catch { /* 取消 */ }
}

onMounted(load)
</script>

<style scoped>
.page-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 16px; margin-bottom: 12px; }
.page-head h1 { margin: 0 0 4px; font-size: 20px; color: #111318; }
.page-head p { margin: 0; font-size: 12.5px; color: #6b7280; }
.tp-head-actions { display: flex; gap: 8px; }
.tp-stats { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 10px; margin-bottom: 14px; }
.tp-stat { padding: 14px 16px; border-radius: 12px; background: #eef1f5; border: 1px solid #e5e9ef; }
.tp-stat b { display: block; font-size: 22px; color: #111318; }
.tp-stat span { font-size: 12px; color: #6b7280; }
.tp-stat.is-warn b { color: #dc2626; }
.tp-filter { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; margin-bottom: 12px; }
.tp-title { font-size: 13px; color: #1f2329; }
.tp-sub { display: flex; gap: 8px; margin-top: 2px; font-size: 11.5px; color: #9aa0a6; }
.tp-detail { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; max-width: 360px; }
.tp-overdue { color: #dc2626; font-weight: 600; }
.tp-done { font-size: 12px; color: #9aa0a6; margin-right: 8px; }
</style>
