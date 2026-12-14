<template>
  <div class="admin-service-page">
    <header class="page-head">
      <div>
        <h1>审批中心</h1>
      </div>
      <el-button v-if="kind !== 'leave'" :loading="loading" @click="load">刷新</el-button>
    </header>

    <!-- 审批流程：直接放在页面标题下方 -->
    <section class="flow-block">
      <ApprovalFlowsPage embedded />
    </section>

    <!-- 待办审批 -->
    <section class="todo-block">
      <div class="block-head">
        <div class="block-title">
          <b>待办审批</b>
          <span>请假、办事工单、材料归档统一受理</span>
        </div>
      </div>
      <el-tabs v-model="kind" @tab-change="onKindChange">
        <el-tab-pane label="请假" name="leave" />
        <el-tab-pane label="办事工单" name="ticket" />
        <el-tab-pane label="材料归档" name="material" />
      </el-tabs>

      <div v-if="kind !== 'leave'" class="status-filter">
        <el-radio-group v-model="statusMode" @change="load">
          <el-radio-button value="pending">待处理</el-radio-button>
          <el-radio-button value="done">已处理</el-radio-button>
        </el-radio-group>
      </div>

      <!-- 请假：专用审批面板（请假单、统计、AI 建议、关系图） -->
      <LeaveApprovalPanel v-if="kind === 'leave'" />

      <el-table v-else v-loading="loading" :data="items" stripe @row-click="openDetail">
        <el-table-column prop="applicant_name" label="学生" width="120" />
        <el-table-column prop="title" label="事项" min-width="220" show-overflow-tooltip />
        <el-table-column prop="detail" label="说明" min-width="240" show-overflow-tooltip />
        <el-table-column prop="status" label="状态" width="110">
          <template #default="{ row }">
            <el-tag size="small" :type="statusType(row.status)">{{ statusLabel(row.status) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="created_at" label="提交时间" width="180">
          <template #default="{ row }">{{ fmtTime(row.created_at) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="200" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click.stop="openDetail(row)">查看</el-button>
            <el-button
              v-if="row.status === 'pending'"
              type="primary"
              link
              @click.stop="openReview(row, 'approve')"
            >通过</el-button>
            <el-button
              v-if="row.status === 'pending'"
              type="danger"
              link
              @click.stop="openReview(row, 'reject')"
            >驳回</el-button>
          </template>
        </el-table-column>
        <template #empty>
          <el-empty :description="statusMode === 'pending' ? '暂无待处理事项' : '暂无已处理记录'" />
        </template>
      </el-table>
    </section>

    <el-dialog v-model="reviewVisible" :title="reviewAction === 'approve' ? '通过审批' : '驳回申请'" width="460px">
      <p class="review-tip">
        {{ reviewAction === 'approve' ? '确认通过' : '确认驳回' }}「{{ current?.title }}」？
      </p>
      <el-input
        v-if="reviewAction === 'reject'"
        v-model="rejectReason"
        type="textarea"
        :rows="3"
        maxlength="200"
        show-word-limit
        placeholder="请填写驳回原因（可选）"
      />
      <template #footer>
        <el-button @click="reviewVisible = false">取消</el-button>
        <el-button
          :type="reviewAction === 'approve' ? 'primary' : 'danger'"
          :loading="reviewing"
          @click="submitReview"
        >确定</el-button>
      </template>
    </el-dialog>

    <el-drawer v-model="detailVisible" title="申请详情" size="440px" append-to-body>
      <div v-if="detail" class="approval-detail">
        <p><span>学生</span><b>{{ detail.applicant_name || `#${detail.applicant_id}` }}</b></p>
        <p><span>事项</span><b>{{ detail.title }}</b></p>
        <p><span>状态</span><b>{{ statusLabel(detail.status) }}</b></p>
        <p><span>提交</span><b>{{ fmtTime(detail.created_at) }}</b></p>
        <p v-if="detail.detail"><span>说明</span><b class="is-block">{{ detail.detail }}</b></p>
        <template v-if="formEntries.length">
          <p v-for="[label, value] in formEntries" :key="label"><span>{{ label }}</span><b>{{ value }}</b></p>
        </template>
        <div v-if="attachmentList.length" class="ad-block">
          <span class="ad-label">附件</span>
          <div class="ad-files">
            <a
              v-for="(url, i) in attachmentList" :key="i"
              :href="url" target="_blank" rel="noopener noreferrer" class="ad-file"
            >
              <img v-if="isImage(url)" :src="url" alt="" />
              <template v-else>附件 {{ i + 1 }}</template>
            </a>
          </div>
        </div>
        <p v-if="detail.review_comment"><span>审批意见</span><b class="is-block">{{ detail.review_comment }}</b></p>
        <p v-if="detail.reject_reason"><span>驳回原因</span><b class="is-block">{{ detail.reject_reason }}</b></p>
        <p v-if="detail.approver_name"><span>处理人</span><b>{{ detail.approver_name }}</b></p>
        <p v-if="detail.updated_at"><span>处理时间</span><b>{{ fmtTime(detail.updated_at as string) }}</b></p>
      </div>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { getApprovalPending, reviewApproval, type ApprovalItem } from '@/api/adminService'
import ApprovalFlowsPage from './ApprovalFlowsPage.vue'
import LeaveApprovalPanel from './LeaveApprovalPanel.vue'

const kind = ref<'leave' | 'ticket' | 'material'>('leave')
const statusMode = ref<'pending' | 'done'>('pending')
const items = ref<ApprovalItem[]>([])
const loading = ref(false)
const detailVisible = ref(false)
const detail = ref<ApprovalItem | null>(null)
const attachmentList = computed<string[]>(() => {
  const raw = detail.value?.attachments
  if (!Array.isArray(raw)) return []
  return raw.filter((x): x is string => typeof x === 'string' && !!x)
})
const formEntries = computed<[string, string][]>(() => {
  const raw = detail.value?.form_data
  if (!raw || typeof raw !== 'object') return []
  return Object.entries(raw as Record<string, unknown>)
    .filter(([, v]) => v !== null && v !== undefined && String(v).trim() !== '')
    .map(([k, v]) => [k, String(v)])
})
function isImage(url: string) {
  return /\.(png|jpe?g|gif|webp|bmp|svg)(\?|$)/i.test(url)
}
function openDetail(row: ApprovalItem) {
  detail.value = row
  detailVisible.value = true
}
const reviewVisible = ref(false)
const reviewing = ref(false)
const reviewAction = ref<'approve' | 'reject'>('approve')
const current = ref<ApprovalItem | null>(null)
const rejectReason = ref('')

const STATUS_LABEL: Record<string, string> = {
  pending: '待处理',
  processing: '处理中',
  approved: '已通过',
  rejected: '已驳回',
  archived: '已归档',
  done: '已完成',
  cancelled: '已取消',
}
function statusLabel(s: string) { return STATUS_LABEL[s] || s }
function statusType(s: string) {
  return s === 'pending' ? 'warning' : s === 'rejected' ? 'danger' : 'success'
}
function fmtTime(v?: string) {
  if (!v) return '—'
  const d = new Date(v)
  return Number.isNaN(d.getTime()) ? v : d.toLocaleString('zh-CN', { hour12: false })
}

async function load() {
  // 请假页签由专用面板自行加载（统计 + 全部状态）
  if (kind.value === 'leave') return
  loading.value = true
  try {
    const params: Record<string, unknown> = { kind: kind.value }
    if (statusMode.value === 'pending') params.status = 'pending'
    const data = await getApprovalPending(params)
    items.value = statusMode.value === 'pending'
      ? data
      : data.filter((row) => !['pending', 'processing'].includes(row.status))
  } catch {
    ElMessage.error('审批列表加载失败')
  } finally {
    loading.value = false
  }
}

function onKindChange() {
  if (kind.value === 'leave') return
  load()
}

function openReview(row: ApprovalItem, action: 'approve' | 'reject') {
  current.value = row
  reviewAction.value = action
  rejectReason.value = ''
  reviewVisible.value = true
}

async function submitReview() {
  if (!current.value) return
  reviewing.value = true
  try {
    await reviewApproval(current.value.kind, current.value.id, {
      action: reviewAction.value,
      reject_reason: rejectReason.value || undefined,
    })
    ElMessage.success(reviewAction.value === 'approve' ? '已通过' : '已驳回')
    reviewVisible.value = false
    await load()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '审批失败')
  } finally {
    reviewing.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.admin-service-page { padding: 20px 24px; }
.page-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 16px; margin-bottom: 12px; }
.page-head h1 { margin: 0; font-size: 22px; color: #111318; }
.flow-block { margin-bottom: 18px; }
.block-head { display: flex; align-items: flex-end; justify-content: space-between; gap: 12px; margin-bottom: 8px; }
.block-title { display: flex; align-items: baseline; gap: 10px; flex-wrap: wrap; }
.block-title b { color: #111318; font-size: 15px; }
.block-title span { color: #9aa0a6; font-size: 11.5px; }
.review-tip { margin: 0 0 12px; color: #374151; }
.muted { color: #9ca3af; font-size: 12px; }
.status-filter { margin: 0 0 10px; }
.approval-detail p { display: flex; gap: 10px; margin: 0 0 10px; font-size: 12.5px; line-height: 1.65; }
.approval-detail p > span { flex: 0 0 64px; color: #9aa0a6; }
.approval-detail p > b { flex: 1; color: #1f2329; font-weight: 500; }
.approval-detail p > b.is-block { white-space: pre-wrap; }
.ad-block { margin: 4px 0 12px; font-size: 12.5px; }
.ad-label { color: #9aa0a6; }
.ad-files { display: flex; flex-wrap: wrap; gap: 8px; margin-top: 8px; }
.ad-file {
  display: inline-flex; align-items: center; justify-content: center;
  min-width: 76px; height: 56px; padding: 0 10px;
  border-radius: 8px; background: #f5f6f8;
  color: #4d6bfe; font-size: 12px; text-decoration: none;
}
.ad-file img { width: 76px; height: 56px; object-fit: cover; border-radius: 8px; }
</style>