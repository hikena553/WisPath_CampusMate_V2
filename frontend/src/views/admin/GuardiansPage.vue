<template>
  <div class="admin-service-page guardian-page">
    <header v-if="!props.embedded" class="page-head">
      <div class="head-left">
        <h1>家校台账</h1>
        <p>家长档案、沟通记录与家长只读链接；台账可与请假 / 预警 / 关怀记录联动。</p>
      </div>
      <el-button :loading="loading" @click="loadLogs">刷新</el-button>
    </header>

    <el-tabs v-model="tab" class="gp-tabs">
      <el-tab-pane label="沟通台账" name="logs">
        <div class="gp-filter">
          <el-input v-model="filters.keyword" clearable placeholder="学生 / 家长 / 摘要" style="width: 200px" @keyup.enter="loadLogs" @clear="loadLogs" />
          <el-select v-model="filters.scene" clearable placeholder="场景" style="width: 130px" @change="loadLogs">
            <el-option v-for="(label, key) in GUARDIAN_SCENE_LABEL" :key="key" :label="label" :value="key" />
          </el-select>
          <el-select v-model="filters.status" clearable placeholder="状态" style="width: 120px" @change="loadLogs">
            <el-option v-for="(label, key) in GUARDIAN_STATUS_LABEL" :key="key" :label="label" :value="key" />
          </el-select>
          <el-button type="primary" @click="openCreate">新增记录</el-button>
          <el-button @click="downloadTemplate">下载模板</el-button>
          <el-button @click="triggerImport">导入</el-button>
          <el-button @click="exportLogs">导出</el-button>
          <input ref="fileRef" type="file" accept=".xlsx,.xls" style="display:none" @change="onImport" />
          <span class="gp-hint">共 {{ total }} 条</span>
        </div>

        <el-table :data="logs" v-loading="loading" stripe empty-text="暂无沟通记录">
          <el-table-column label="学生" min-width="130">
            <template #default="{ row }">{{ row.student_name || `#${row.student_id}` }}</template>
          </el-table-column>
          <el-table-column prop="guardian_name" label="家长" width="110" />
          <el-table-column label="场景" width="100">
            <template #default="{ row }">{{ sceneLabel(row.scene) }}</template>
          </el-table-column>
          <el-table-column label="渠道" width="100">
            <template #default="{ row }">{{ channelLabel(row.channel) }}</template>
          </el-table-column>
          <el-table-column prop="content_summary" label="摘要" min-width="220" show-overflow-tooltip />
          <el-table-column label="状态" width="90">
            <template #default="{ row }">{{ statusLabel(row.status) }}</template>
          </el-table-column>
          <el-table-column label="时间" width="150">
            <template #default="{ row }">{{ fmt(row.created_at) }}</template>
          </el-table-column>
          <el-table-column label="操作" width="160" fixed="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="share(row)">分享链接</el-button>
              <el-button link type="danger" @click="removeLog(row)">删除</el-button>
            </template>
          </el-table-column>
        </el-table>

        <div class="gp-pager">
          <el-pagination
            v-model:current-page="page" :page-size="pageSize" :total="total"
            layout="prev, pager, next, total" @current-change="loadLogs"
          />
        </div>
      </el-tab-pane>

      <el-tab-pane label="家长档案" name="guardians">
        <div class="gp-filter">
          <el-select
            v-model="studentId" filterable remote clearable placeholder="搜索学生（姓名 / 学号）"
            :remote-method="searchStudents" :loading="studentLoading" style="width: 260px"
            @change="loadGuardians"
          >
            <el-option v-for="s in studentOptions" :key="s.id" :label="`${s.name}（${s.username}）`" :value="s.id" />
          </el-select>
          <el-button type="primary" :disabled="!studentId" @click="openGuardian">新增家长</el-button>
          <span class="gp-hint">先选学生，再维护其家长联系人</span>
        </div>

        <el-table :data="guardians" v-loading="guardianLoading" stripe empty-text="请选择学生查看家长档案">
          <el-table-column prop="name" label="姓名" width="120" />
          <el-table-column prop="relation" label="关系" width="100" />
          <el-table-column prop="phone_masked" label="手机" width="150" />
          <el-table-column label="主联系人" width="90">
            <template #default="{ row }">{{ row.is_primary ? '是' : '否' }}</template>
          </el-table-column>
          <el-table-column prop="remark" label="备注" min-width="180" show-overflow-tooltip />
          <el-table-column label="操作" width="100" fixed="right">
            <template #default="{ row }">
              <el-button link type="danger" @click="removeGuardian(row)">删除</el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-tab-pane>
    </el-tabs>

    <!-- 新增沟通记录 -->
    <el-dialog v-model="createVisible" title="新增沟通记录" width="520px" append-to-body>
      <el-form label-width="76px">
        <el-form-item label="学生" required>
          <el-select
            v-model="form.student_id" filterable remote placeholder="搜索学生（姓名 / 学号）"
            :remote-method="searchStudents" :loading="studentLoading" style="width: 100%"
            @change="loadGuardians"
          >
            <el-option v-for="s in studentOptions" :key="s.id" :label="`${s.name}（${s.username}）`" :value="s.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="家长">
          <el-select v-model="form.guardian_id" clearable placeholder="可选" style="width: 100%">
            <el-option v-for="g in guardians" :key="g.id" :label="`${g.name}（${g.relation}）`" :value="g.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="场景">
          <el-select v-model="form.scene" style="width: 100%">
            <el-option v-for="(label, key) in GUARDIAN_SCENE_LABEL" :key="key" :label="label" :value="key" />
          </el-select>
        </el-form-item>
        <el-form-item label="渠道">
          <el-select v-model="form.channel" style="width: 100%">
            <el-option v-for="(label, key) in GUARDIAN_CHANNEL_LABEL" :key="key" :label="label" :value="key" />
          </el-select>
        </el-form-item>
        <el-form-item label="内容" required>
          <el-input v-model="form.content_summary" type="textarea" :rows="4" maxlength="500" show-word-limit />
        </el-form-item>
        <el-form-item label="短信">
          <el-checkbox v-model="form.send_sms">同步给家长发一条短信提示</el-checkbox>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="createVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="saveLog">保存</el-button>
      </template>
    </el-dialog>

    <!-- 新增家长 -->
    <el-dialog v-model="guardianVisible" title="新增家长" width="460px" append-to-body>
      <el-form label-width="76px">
        <el-form-item label="姓名" required><el-input v-model="guardianForm.name" maxlength="30" /></el-form-item>
        <el-form-item label="关系"><el-input v-model="guardianForm.relation" placeholder="父亲 / 母亲 / 其他" maxlength="20" /></el-form-item>
        <el-form-item label="手机"><el-input v-model="guardianForm.phone" maxlength="20" /></el-form-item>
        <el-form-item label="主联系人"><el-switch v-model="guardianForm.is_primary" /></el-form-item>
        <el-form-item label="备注"><el-input v-model="guardianForm.remark" type="textarea" :rows="2" maxlength="200" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="guardianVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="saveGuardian">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { getStudentList, type StudentBrief } from '@/api/admin'
import {
  GUARDIAN_CHANNEL_LABEL, GUARDIAN_SCENE_LABEL, GUARDIAN_STATUS_LABEL,
  createContactLog, createGuardian, createShareLink, deleteContactLog, deleteGuardian,
  downloadContactLogTemplate, exportContactLogs, getContactLogsPaged, getGuardians, importContactLogs,
  type ContactLog, type Guardian, type GuardianChannel, type GuardianScene,
} from '@/api/guardian'

const props = withDefaults(defineProps<{ embedded?: boolean }>(), { embedded: false })

const tab = ref<'logs' | 'guardians'>('logs')
const loading = ref(false)
const logs = ref<ContactLog[]>([])
const total = ref(0)
const page = ref(1)
const pageSize = 20
const filters = reactive<{ keyword: string; scene: GuardianScene | ''; status: string }>({
  keyword: '', scene: '', status: '',
})

const studentOptions = ref<StudentBrief[]>([])
const studentLoading = ref(false)
const studentId = ref<number | null>(null)
const guardians = ref<Guardian[]>([])
const guardianLoading = ref(false)

const createVisible = ref(false)
const guardianVisible = ref(false)
const saving = ref(false)
const form = reactive({
  student_id: null as number | null,
  guardian_id: null as number | null,
  scene: 'care' as GuardianScene,
  channel: 'note' as GuardianChannel,
  content_summary: '',
  send_sms: false,
})
const guardianForm = reactive({ name: '', relation: '家长', phone: '', is_primary: true, remark: '' })
const fileRef = ref<HTMLInputElement | null>(null)

function sceneLabel(v: string) { return GUARDIAN_SCENE_LABEL[v as GuardianScene] || v }
function channelLabel(v: string) { return GUARDIAN_CHANNEL_LABEL[v as GuardianChannel] || v }
function statusLabel(v: string) { return GUARDIAN_STATUS_LABEL[v as keyof typeof GUARDIAN_STATUS_LABEL] || v }

function fmt(value: string) {
  if (!value) return '—'
  const d = new Date(value)
  if (Number.isNaN(d.getTime())) return value.slice(0, 16).replace('T', ' ')
  return `${d.getMonth() + 1}月${d.getDate()}日 ${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`
}

async function searchStudents(keyword: string) {
  if (!keyword.trim()) return
  studentLoading.value = true
  try {
    const res = await getStudentList({ search: keyword.trim(), page: 1, page_size: 20 })
    studentOptions.value = res.items || []
  } finally {
    studentLoading.value = false
  }
}

async function loadLogs() {
  loading.value = true
  try {
    const res = await getContactLogsPaged({
      page: page.value,
      page_size: pageSize,
      keyword: filters.keyword.trim() || undefined,
      scene: (filters.scene || undefined) as GuardianScene | undefined,
      status: (filters.status || undefined) as any,
    })
    logs.value = res.items || []
    total.value = res.total || 0
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '台账加载失败')
  } finally {
    loading.value = false
  }
}

async function loadGuardians() {
  if (!studentId.value) { guardians.value = []; return }
  guardianLoading.value = true
  try {
    guardians.value = await getGuardians(studentId.value)
  } catch {
    guardians.value = []
  } finally {
    guardianLoading.value = false
  }
}

function openCreate() {
  Object.assign(form, { student_id: null, guardian_id: null, scene: 'care', channel: 'note', content_summary: '', send_sms: false })
  createVisible.value = true
}

function openGuardian() {
  Object.assign(guardianForm, { name: '', relation: '家长', phone: '', is_primary: true, remark: '' })
  guardianVisible.value = true
}

async function saveLog() {
  if (!form.student_id || !form.content_summary.trim()) {
    ElMessage.warning('请选择学生并填写沟通内容')
    return
  }
  saving.value = true
  try {
    await createContactLog({
      student_id: form.student_id,
      guardian_id: form.guardian_id,
      scene: form.scene,
      channel: form.channel,
      content_summary: form.content_summary.trim(),
      send_sms: form.send_sms,
    })
    ElMessage.success('已保存沟通记录')
    createVisible.value = false
    page.value = 1
    await loadLogs()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '保存失败')
  } finally {
    saving.value = false
  }
}

async function saveGuardian() {
  if (!studentId.value || !guardianForm.name.trim()) {
    ElMessage.warning('请选择学生并填写家长姓名')
    return
  }
  saving.value = true
  try {
    await createGuardian({
      student_id: studentId.value,
      name: guardianForm.name.trim(),
      relation: guardianForm.relation,
      phone: guardianForm.phone || null,
      is_primary: guardianForm.is_primary,
      remark: guardianForm.remark || null,
    })
    ElMessage.success('家长档案已新增')
    guardianVisible.value = false
    await loadGuardians()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '保存失败')
  } finally {
    saving.value = false
  }
}

async function removeLog(row: ContactLog) {
  try {
    await ElMessageBox.confirm(`删除与「${row.student_name || row.student_id}」的这条沟通记录？`, '删除记录', { type: 'warning' })
    await deleteContactLog(row.id)
    ElMessage.success('已删除')
    await loadLogs()
  } catch { /* 取消 */ }
}

async function removeGuardian(row: Guardian) {
  try {
    await ElMessageBox.confirm(`删除家长「${row.name}」？`, '删除家长', { type: 'warning' })
    await deleteGuardian(row.id)
    ElMessage.success('已删除')
    await loadGuardians()
  } catch { /* 取消 */ }
}

async function share(row: ContactLog) {
  try {
    const link = await createShareLink(row.id)
    const url = `${window.location.origin}${link.path}`
    await navigator.clipboard?.writeText(url).catch(() => {})
    ElMessageBox.alert(`只读链接已生成并复制到剪贴板（有效期至 ${fmt(link.expires_at)}）：\n${url}`, '家长只读链接')
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '链接生成失败')
  }
}

async function exportLogs() {
  try {
    const blob = await exportContactLogs({ keyword: filters.keyword || undefined } as any)
    const url = URL.createObjectURL(blob)
    const a = document.createElement('a')
    a.href = url
    a.download = '家校沟通台账.xlsx'
    a.click()
    URL.revokeObjectURL(url)
  } catch {
    ElMessage.error('导出失败')
  }
}

async function downloadTemplate() {
  try {
    const blob = await downloadContactLogTemplate()
    const url = URL.createObjectURL(blob)
    const a = document.createElement('a')
    a.href = url
    a.download = '家校台账导入模板.xlsx'
    a.click()
    URL.revokeObjectURL(url)
  } catch {
    ElMessage.error('模板下载失败')
  }
}

function triggerImport() { fileRef.value?.click() }

async function onImport(e: Event) {
  const file = (e.target as HTMLInputElement).files?.[0]
  if (!file) return
  try {
    const res = await importContactLogs(file)
    ElMessage.success(`导入完成：新增 ${res.created} 条${res.errors?.length ? `，失败 ${res.errors.length} 条` : ''}`)
    await loadLogs()
  } catch (err: any) {
    ElMessage.error(err?.response?.data?.detail || '导入失败')
  } finally {
    if (fileRef.value) fileRef.value.value = ''
  }
}

onMounted(loadLogs)
</script>

<style scoped>
.page-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 16px; margin-bottom: 10px; }
.page-head h1 { margin: 0 0 4px; font-size: 20px; color: #111318; }
.page-head p { margin: 0; font-size: 12.5px; color: #6b7280; }
.gp-tabs { margin-top: 4px; }
.gp-filter { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; margin-bottom: 12px; }
.gp-hint { font-size: 12px; color: #9aa0a6; }
.gp-pager { display: flex; justify-content: flex-end; margin-top: 12px; }
</style>
