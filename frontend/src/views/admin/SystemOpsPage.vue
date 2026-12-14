<template>
  <div class="admin-service-page">
    <header class="page-head">
      <div>
        <h1>系统运维</h1>
        <p>服务状态、后台任务、运行日志与数据备份统一入口；教师端下线后的系统级维护入口。</p>
      </div>
    </header>

    <el-tabs v-model="tab">
      <el-tab-pane label="监控概览" name="monitor">
        <SystemMonitorPage embedded />
      </el-tab-pane>

      <el-tab-pane label="运行日志" name="logs">
        <div class="toolbar">
          <el-select v-model="level" clearable placeholder="日志级别" style="width: 130px" @change="loadLogs">
            <el-option label="ERROR" value="ERROR" />
            <el-option label="WARNING" value="WARNING" />
            <el-option label="INFO" value="INFO" />
          </el-select>
          <el-input v-model="keyword" clearable placeholder="关键词" style="width: 220px" @keyup.enter="loadLogs" />
          <el-button type="primary" :loading="logsLoading" @click="loadLogs">查询</el-button>
        </div>
        <el-card shadow="never">
          <el-empty v-if="!logs.length" description="暂无日志" />
          <pre v-else class="log-view">{{ logs.join('\n') }}</pre>
        </el-card>
      </el-tab-pane>

      <el-tab-pane label="数据备份" name="backup">
        <div class="toolbar">
          <el-button type="primary" :loading="backingUp" @click="doBackup">立即备份</el-button>
          <el-button :loading="backupsLoading" @click="loadBackups">刷新</el-button>
        </div>
        <el-table :data="backups" v-loading="backupsLoading" stripe>
          <el-table-column prop="name" label="备份文件" min-width="360" show-overflow-tooltip />
          <el-table-column prop="size_mb" label="大小(MB)" width="110" />
          <el-table-column prop="created_at" label="创建时间" width="190" />
          <el-table-column label="操作" width="170">
            <template #default="{ row }">
              <el-button link type="primary" @click="download(row.name)">下载</el-button>
              <el-button link type="danger" @click="remove(row.name)">删除</el-button>
            </template>
          </el-table-column>
          <template #empty><el-empty description="暂无备份" /></template>
        </el-table>
        <p class="tip">备份使用 mysqldump 生成，保存在仓库 backup/ 目录；下载需要管理员登录态。</p>
      </el-tab-pane>
    </el-tabs>
  </div>
</template>

<script setup lang="ts">
import { onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  backupDownloadUrl, createBackup, deleteBackup, getBackups, getSystemLogs, type BackupItem,
} from '@/api/adminService'
import SystemMonitorPage from './SystemMonitorPage.vue'

const route = useRoute()
const OPS_TABS = ['monitor', 'logs', 'backup']
function tabFromQuery(v: unknown) {
  return typeof v === 'string' && OPS_TABS.includes(v) ? v : 'monitor'
}
const tab = ref(tabFromQuery(route.query.tab))
// 从旧「系统监控」链接进入后，再点侧边栏「系统运维」回到监控概览
watch(() => route.query.tab, (v) => { tab.value = tabFromQuery(v) })
const logs = ref<string[]>([])
const logsLoading = ref(false)
const level = ref('')
const keyword = ref('')
const backups = ref<BackupItem[]>([])
const backupsLoading = ref(false)
const backingUp = ref(false)

async function loadLogs() {
  logsLoading.value = true
  try {
    const res = await getSystemLogs({ lines: 300, level: level.value || undefined, q: keyword.value || undefined })
    logs.value = res.lines || []
  } catch {
    ElMessage.error('日志加载失败')
  } finally {
    logsLoading.value = false
  }
}

async function loadBackups() {
  backupsLoading.value = true
  try {
    backups.value = await getBackups()
  } catch {
    ElMessage.error('备份列表加载失败')
  } finally {
    backupsLoading.value = false
  }
}

async function doBackup() {
  backingUp.value = true
  try {
    const res = await createBackup()
    ElMessage.success(`备份完成：${res.name}（${res.size_mb} MB）`)
    await loadBackups()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '备份失败')
  } finally {
    backingUp.value = false
  }
}

function download(name: string) {
  window.open(backupDownloadUrl(name), '_blank')
}

async function remove(name: string) {
  try {
    await ElMessageBox.confirm(`确认删除备份「${name}」？`, '删除备份', { type: 'warning' })
  } catch {
    return
  }
  try {
    await deleteBackup(name)
    ElMessage.success('已删除')
    await loadBackups()
  } catch {
    ElMessage.error('删除失败')
  }
}

onMounted(async () => {
  await Promise.all([loadLogs(), loadBackups()])
})
</script>

<style scoped>
.admin-service-page { padding: 20px 24px; }
.page-head h1 { margin: 0 0 4px; font-size: 22px; color: #111318; }
.page-head p { margin: 0 0 12px; color: #6b7280; font-size: 13px; }
.toolbar { display: flex; gap: 8px; margin-bottom: 12px; }
.log-view { margin: 0; max-height: 560px; overflow: auto; font-size: 12px; line-height: 1.6; background: #0f172a; color: #d1d5db; padding: 12px; border-radius: 8px; }
.tip { color: #9ca3af; font-size: 12px; margin-top: 10px; }
</style>