<template>
  <div class="table-actions">
    <el-tooltip v-if="showViewStudents" content="查看学生" placement="top">
      <el-button class="action-btn primary" circle @click.stop="$emit('viewStudents')">
        <el-icon><Eye /></el-icon>
      </el-button>
    </el-tooltip>
    <el-tooltip content="重置密码" placement="top">
      <el-button class="action-btn warn" circle @click.stop="showDialog = true">
        <el-icon><KeyRound /></el-icon>
      </el-button>
    </el-tooltip>
  </div>

  <el-dialog
    v-model="showDialog"
    title="确认重置密码"
    width="460px"
    :close-on-click-modal="false"
    append-to-body
  >
    <p>确定要重置 <strong>{{ userName }}</strong> 的密码吗？</p>
    <p class="reset-hint">系统会生成新的初始密码（存在待处理密码申请时恢复默认密码），新密码只显示一次。</p>
    <template #footer>
      <el-button @click="showDialog = false">取消</el-button>
      <el-button type="primary" @click="handleReset" :loading="loading">确定</el-button>
    </template>
  </el-dialog>

  <el-dialog
    v-model="resultVisible"
    title="新密码已生成"
    width="460px"
    :close-on-click-modal="false"
    append-to-body
  >
    <p>请将下面的初始密码线下转交给 <strong>{{ userName }}</strong>，并提醒学生登录后立即修改：</p>
    <div class="reset-result">
      <code>{{ resultPassword }}</code>
      <el-button size="small" @click="copyPassword">复制</el-button>
    </div>
    <p v-if="resultHint" class="reset-hint">{{ resultHint }}</p>
    <template #footer>
      <el-button type="primary" @click="resultVisible = false">我知道了</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Eye, KeyRound } from 'lucide-vue-next'
import { resetPassword } from '@/api/admin'

const props = defineProps<{
  userId: number
  userName: string
  showViewStudents?: boolean
}>()

const emit = defineEmits<{
  viewStudents: []
  resetSuccess: []
}>()

const showDialog = ref(false)
const resultVisible = ref(false)
const resultPassword = ref('')
const resultHint = ref('')
const loading = ref(false)

async function copyPassword() {
  try {
    await navigator.clipboard.writeText(resultPassword.value)
    ElMessage.success('密码已复制')
  } catch {
    ElMessage.warning('复制失败，请手动选中密码')
  }
}

async function handleReset() {
  loading.value = true
  try {
    const res = await resetPassword(props.userId)
    resultPassword.value = res.initial_password
    resultHint.value = res.hint || ''
    showDialog.value = false
    resultVisible.value = true
    // 重置成功后通知顶栏消息组件刷新，已闭环的重置申请红点即时消失
    window.dispatchEvent(new Event('admin:messages-refresh'))
    emit('resetSuccess')
  } catch {
    ElMessage.error('重置密码失败')
  } finally {
    loading.value = false
  }
}

</script>

<style scoped>
.reset-hint { margin: 8px 0 0; color: #909399; font-size: 12px; line-height: 1.6; }
.reset-result {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-top: 12px;
  padding: 12px 14px;
  border: 1px solid #e4e9f2;
  border-radius: 10px;
  background: #f8fafc;
}
.reset-result code { color: #1f2937; font-size: 18px; font-weight: 700; letter-spacing: 1px; }
.table-actions {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
.action-btn.brand {
  color: #2563eb;
  border-color: rgba(37, 99, 235, 0.3);
}
</style>