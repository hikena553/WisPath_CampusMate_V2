<template>
  <div class="feedback-page">
    <SubPageHeader title="意见反馈" fallback="/student" />
    <div class="page-header">
      <h2>意见反馈</h2>
      <p class="subtitle">您的意见是我们改进的动力</p>
    </div>

    <div class="content-row">
      <!-- 提交反馈表单 -->
      <div class="form-section">
        <div class="form-card">
          <h3>提交反馈</h3>
          <el-form ref="formRef" :model="form" label-width="80px" :rules="formRules">
            <el-form-item label="反馈类型" prop="type">
              <el-select v-model="form.type" placeholder="请选择反馈类型" style="width: 100%">
                <el-option label="问题反馈" value="bug" />
                <el-option label="功能建议" value="feature" />
                <el-option label="投诉" value="complaint" />
                <el-option label="其他" value="other" />
              </el-select>
            </el-form-item>
            <el-form-item label="标题" prop="title">
              <el-input v-model="form.title" placeholder="请简要描述您的反馈，如：课表无法加载" maxlength="100" show-word-limit />
            </el-form-item>
            <el-form-item label="详细内容" prop="content">
              <el-input v-model="form.content" type="textarea" :rows="5" placeholder="请详细描述您的问题或建议，越具体越有助于我们改进" maxlength="1000" show-word-limit />
            </el-form-item>
            <el-form-item label="联系方式">
              <el-input v-model="form.contact" placeholder="手机号/邮箱，方便我们联系您" />
            </el-form-item>
            <el-form-item>
              <el-button type="primary" @click="handleSubmit" :loading="submitting">提交反馈</el-button>
              <el-button @click="resetForm">重置</el-button>
            </el-form-item>
          </el-form>
        </div>
      </div>

      <!-- 我的反馈记录 -->
      <div class="history-section">
        <div class="history-card">
          <h3>我的反馈</h3>
          <div
            class="feedback-list"
            v-loading="loading"
            @touchstart.passive="pull.onStart"
            @touchmove="pull.onMove"
            @touchend="pull.onEnd"
            @touchcancel="pull.onCancel"
          >
            <!-- 移动端下拉刷新：反馈记录列表是真正的滚动容器（标题在容器外，保持不动） -->
            <PullRefreshIndicator :indicator-style="pull.indicatorStyle" :active="pull.active" />

            <div v-if="feedbacks.length === 0" class="empty-state">
              <el-empty description="暂无反馈记录" :image-size="60" />
            </div>
            <div v-for="item in feedbacks" :key="item.id" class="feedback-item">
              <div class="item-header">
                <el-tag :type="getTypeTag(item.type)" size="small">{{ getTypeLabel(item.type) }}</el-tag>
                <el-tag :type="getStatusTag(item.status)" size="small" effect="plain">{{ getStatusLabel(item.status) }}</el-tag>
              </div>
              <div class="item-title">{{ item.title }}</div>
              <div class="item-content">{{ item.content }}</div>
              <div class="item-time">{{ item.created_at }}</div>
              <div v-if="item.reply" class="item-reply">
                <div class="reply-label">管理员回复：</div>
                <div class="reply-text">{{ item.reply }}</div>
              </div>
            </div>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { ref, onMounted } from 'vue'
import SubPageHeader from '@/components/common/SubPageHeader.vue'
import { ElMessage } from 'element-plus'
import { createFeedback, getFeedbacks, type Feedback, type FeedbackCreate } from '@/api/feedback'
import { useResponsive } from '@/composables/useResponsive'
import { usePullRefresh } from '@/composables/usePullRefresh'
import PullRefreshIndicator from '@/components/common/PullRefreshIndicator.vue'

const loading = ref(false)
const submitting = ref(false)
const feedbacks = ref<Feedback[]>([])
const formRef = ref<any>()

const formRules = {
  type: [{ required: true, message: '请选择反馈类型', trigger: 'change' }],
  title: [{ required: true, message: '请输入反馈标题', trigger: 'blur' }],
  content: [{ required: true, message: '请输入详细内容', trigger: 'blur' }],
}

const form = ref<FeedbackCreate>({
  type: 'other',
  title: '',
  content: '',
  contact: ''
})

function getTypeLabel(type: string) {
  const map: Record<string, string> = {
    bug: '问题反馈',
    feature: '功能建议',
    complaint: '投诉',
    other: '其他'
  }
  return map[type] || type
}

function getTypeTag(type: string) {
  const map: Record<string, string> = {
    bug: 'danger',
    feature: 'primary',
    complaint: 'warning',
    other: 'info'
  }
  return map[type] || ''
}

function getStatusLabel(status: string) {
  const map: Record<string, string> = {
    pending: '待处理',
    processing: '处理中',
    resolved: '已解决',
    rejected: '已拒绝'
  }
  return map[status] || status
}

function getStatusTag(status: string) {
  const map: Record<string, string> = {
    pending: 'warning',
    processing: 'primary',
    resolved: 'success',
    rejected: 'danger'
  }
  return map[status] || ''
}

function resetForm() {
  form.value = {
    type: 'other',
    title: '',
    content: '',
    contact: ''
  }
}

async function handleSubmit() {
  if (formRef.value) {
    try { await formRef.value.validate() } catch { return }
  }
  submitting.value = true
  try {
    await createFeedback(form.value)
    ElMessage.success('反馈已提交，感谢您的意见！')
    resetForm()
    loadFeedbacks()
  } catch (error) {
    ElMessage.error('提交失败')
  } finally {
    submitting.value = false
  }
}

async function loadFeedbacks() {
  loading.value = true
  try {
    const data = await getFeedbacks()
    feedbacks.value = data
  } catch (error) {
    console.error('加载反馈失败:', error)
  } finally {
    loading.value = false
  }
}

onMounted(() => {
  loadFeedbacks()
})

// 下拉刷新（移动端）：复用反馈记录加载，失败静默
async function refreshAll() {
  await loadFeedbacks()
}

const { isMobile } = useResponsive()
const pull = usePullRefresh(refreshAll, { enabled: () => isMobile.value })
</script>

<style scoped>
.feedback-page {
  padding: 24px;
  height: 100%;
  overflow-y: auto;
}
@media (min-width: 768px) {
  .feedback-page {
    width: min(calc(100% - 2 * var(--stu-gutter, 32px)), var(--stu-content-narrow, 960px));
    margin: 0 auto;
    padding: 24px 0;
    box-sizing: border-box;
  }
}

.page-header {
  margin-bottom: 20px;
}

.page-header h2 {
  font-size: var(--stu-title-page, 28px);
  line-height: 1.25;
  font-weight: 720;
  letter-spacing: -0.02em;
  margin: 0 0 8px;
  color: var(--stu-ink, #111318);
}

.subtitle {
  color: var(--stu-muted, #6b7280);
  font-size: 13.5px;
  margin: 0;
}

.content-row {
  display: flex;
  gap: 20px;
}

.form-section {
  flex: 1;
  min-width: 0;
}

.history-section {
  width: 380px;
  flex-shrink: 0;
}

.form-card, .history-card {
  background: #fff;
  border: 1px solid #f0f1f3;
  border-radius: var(--stu-radius-card, 16px);
  padding: 20px;
  box-shadow: var(--stu-shadow-sm, 0 1px 2px rgba(17, 19, 24, .04));
}

.form-card h3, .history-card h3 {
  font-size: 15px;
  font-weight: 650;
  color: var(--stu-ink, #111318);
  margin: 0 0 18px;
}

.feedback-list {
  max-height: 500px;
  overflow-y: auto;
  /* 下拉刷新接管顶部下拉手势，需屏蔽浏览器原生下拉刷新 */
  overscroll-behavior-y: contain;
}

.feedback-item {
  padding: 16px 0;
  border-bottom: 1px solid #f0f0f0;
}

.feedback-item:last-child {
  border-bottom: none;
}

.item-header {
  display: flex;
  gap: 8px;
  margin-bottom: 8px;
}

.item-title {
  font-size: 14px;
  font-weight: 500;
  color: #1a1a2e;
  margin-bottom: 6px;
}

.item-content {
  font-size: 13px;
  color: #666;
  line-height: 1.5;
  margin-bottom: 6px;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.item-time {
  font-size: 12px;
  color: #999;
}

.item-reply {
  margin-top: 10px;
  padding: 10px 12px;
  background: #f8f9fa;
  border-radius: 8px;
}

.reply-label {
  font-size: 12px;
  color: #666;
  margin-bottom: 4px;
}

.reply-text {
  font-size: 13px;
  color: #333;
}

.empty-state {
  padding: 40px 0;
}

/* ===== Mobile ===== */
@media (max-width: 767px) {
  .feedback-page { padding: 16px 16px calc(24px + env(safe-area-inset-bottom, 0px)); }
  .page-header h2 { font-size: 18px; }
  .content-row { flex-direction: column; gap: 16px; }
  .history-section { width: 100%; }
  .form-card, .history-card { padding: 16px; }
  .form-card h3, .history-card h3 { font-size: 15px; margin-bottom: 14px; }
}
</style>
