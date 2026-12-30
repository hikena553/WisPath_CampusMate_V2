<template>
  <div class="admin-service-page platforms-page">
    <header v-if="!props.embedded" class="page-head">
      <div class="head-left">
        <h1>学习平台</h1>
        <p>系统平台 + 学生自建平台；学生端按目录校验域名，把分钟/题数/成绩回填到个人计划。</p>
      </div>
      <div class="head-actions">
        <el-button :loading="loading" @click="load">刷新</el-button>
        <el-button type="primary" @click="openCreate">新增平台</el-button>
      </div>
    </header>

    <div v-if="props.embedded" class="pf-embedded-bar">
      <el-button :loading="loading" @click="load">刷新</el-button>
      <el-button type="primary" @click="openCreate">新增平台</el-button>
    </div>

    <el-table :data="rows" v-loading="loading" stripe empty-text="暂无外部平台">
      <el-table-column prop="name" label="平台" min-width="160" show-overflow-tooltip />
      <el-table-column label="分类" width="90">
        <template #default="{ row }">{{ categoryLabel(row.category) }}</template>
      </el-table-column>
      <el-table-column label="来源" width="82">
        <template #default="{ row }">
          <el-tag :type="row.source === 'student' ? 'warning' : 'info'" effect="plain" size="small">
            {{ row.source === 'student' ? '学生' : '系统' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="可记录" width="150" show-overflow-tooltip>
        <template #default="{ row }">
          <span>{{ (row.metrics || []).map(metricLabel).join(' / ') || '分钟' }}</span>
          <span v-if="row.data_mode === 'api'" class="api-tag">API</span>
        </template>
      </el-table-column>
      <el-table-column prop="deep_link" label="链接" min-width="220" show-overflow-tooltip>
        <template #default="{ row }"><a :href="row.deep_link" target="_blank" rel="noopener">{{ row.deep_link }}</a></template>
      </el-table-column>
      <el-table-column label="需登录" width="80">
        <template #default="{ row }">{{ row.requires_login ? '是' : '否' }}</template>
      </el-table-column>
      <el-table-column label="状态" width="90">
        <template #default="{ row }">
          <el-tag :type="row.enabled ? 'success' : 'info'" effect="plain" size="small">{{ row.enabled ? '启用' : '停用' }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="sort_order" label="排序" width="70" />
      <el-table-column label="操作" width="120" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" @click="openEdit(row)">编辑</el-button>
          <el-button link type="danger" @click="remove(row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-dialog v-model="dialogVisible" :title="form.id ? '编辑平台' : '新增平台'" width="520px" append-to-body>
      <el-form label-width="92px">
        <el-form-item label="名称" required><el-input v-model="form.name" maxlength="100" /></el-form-item>
        <el-form-item label="分类">
          <el-select v-model="form.category" style="width: 100%">
            <el-option label="慕课" value="mooc" />
            <el-option label="算法/编程" value="coding" />
            <el-option label="英语" value="english" />
            <el-option label="考试" value="exam" />
            <el-option label="待办清单" value="task" />
            <el-option label="其他" value="other" />
          </el-select>
        </el-form-item>
        <el-form-item label="链接" required><el-input v-model="form.deep_link" placeholder="https://..." /></el-form-item>
        <el-form-item label="域名"><el-input v-model="form.domain" placeholder="如：leetcode.cn" /></el-form-item>
        <el-form-item label="接入方式">
          <el-select v-model="form.data_mode" style="width: 100%">
            <el-option label="深链 + 手动回填" value="manual" />
            <el-option label="API 自动同步（预留）" value="api" />
          </el-select>
        </el-form-item>
        <el-form-item label="可记录指标">
          <el-input v-model="form.metrics" placeholder="minutes,count,score （逗号分隔）" />
        </el-form-item>
        <el-form-item label="Logo"><el-input v-model="form.logo_url" placeholder="可选，图片地址" /></el-form-item>
        <el-form-item label="说明"><el-input v-model="form.description" type="textarea" :rows="2" /></el-form-item>
        <el-form-item label="需登录"><el-switch v-model="form.requires_login" /></el-form-item>
        <el-form-item label="启用"><el-switch v-model="form.enabled" /></el-form-item>
        <el-form-item label="排序"><el-input-number v-model="form.sort_order" :min="0" :max="999" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  adminCreatePlatform, adminDeletePlatform, adminGetPlatforms, adminUpdatePlatform,
  type AdminPlatformPayload, type ExternalPlatform,
} from '@/api/platform'

type AdminForm = AdminPlatformPayload & { id: number }

const props = withDefaults(defineProps<{ embedded?: boolean }>(), { embedded: false })

const loading = ref(false)
const saving = ref(false)
const rows = ref<ExternalPlatform[]>([])
const dialogVisible = ref(false)
const form = reactive<AdminForm>({
  id: 0,
  name: '',
  domain: '',
  logo_url: '',
  category: 'other',
  deep_link: '',
  description: '',
  requires_login: true,
  enabled: true,
  sort_order: 0,
  data_mode: 'manual',
  metrics: 'minutes',
})

function metricLabel(metric: string) {
  const map: Record<string, string> = { minutes: '分钟', count: '题数', score: '得分', progress: '进度', times: '次数' }
  return map[metric] || metric
}

function categoryLabel(value: string) {
  const map: Record<string, string> = {
    mooc: '慕课', coding: '算法/编程', english: '英语', exam: '考试', task: '待办', other: '其他',
  }
  return map[value] || value
}

async function load() {
  loading.value = true
  try {
    rows.value = await adminGetPlatforms()
  } catch {
    ElMessage.error('平台列表加载失败')
  } finally {
    loading.value = false
  }
}

function openCreate() {
  Object.assign(form, {
    id: 0, name: '', domain: '', logo_url: '', category: 'other', deep_link: '',
    description: '', requires_login: true, enabled: true, sort_order: rows.value.length,
    data_mode: 'manual', metrics: 'minutes', connector_key: null,
  })
  dialogVisible.value = true
}

function openEdit(row: ExternalPlatform) {
  Object.assign(form, row, { metrics: (row.metrics || ['minutes']).join(',') })
  dialogVisible.value = true
}

async function save() {
  if (!form.name.trim() || !form.deep_link.trim()) {
    ElMessage.warning('请填写名称与链接')
    return
  }
  saving.value = true
  try {
    const payload = {
      name: form.name.trim(),
      domain: form.domain || null,
      logo_url: form.logo_url || null,
      category: form.category,
      deep_link: form.deep_link.trim(),
      description: form.description || null,
      requires_login: form.requires_login,
      enabled: form.enabled,
      sort_order: form.sort_order,
      data_mode: form.data_mode,
      metrics: form.metrics,
    }
    if (form.id) await adminUpdatePlatform(form.id, payload)
    else await adminCreatePlatform(payload)
    ElMessage.success('已保存')
    dialogVisible.value = false
    await load()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '保存失败')
  } finally {
    saving.value = false
  }
}

async function remove(row: ExternalPlatform) {
  try {
    await ElMessageBox.confirm(`确认删除平台「${row.name}」？`, '删除平台', {
      type: 'warning', confirmButtonText: '删除',
    })
  } catch {
    return
  }
  try {
    await adminDeletePlatform(row.id)
    ElMessage.success('已删除')
    await load()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '删除失败')
  }
}

onMounted(load)
</script>

<style scoped>
.platforms-page { padding: 20px 24px; }
.page-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 16px; margin-bottom: 16px; }
.pf-embedded-bar { display: flex; align-items: center; gap: 8px; margin-bottom: 12px; }
.head-left h1 { margin: 6px 0 4px; font-size: 22px; color: #111318; }
.head-left p { margin: 0; color: #6b7280; font-size: 13px; }
.head-actions { display: flex; gap: 8px; }
.api-tag { margin-left: 6px; padding: 0 5px; border-radius: 999px; background: #eef3ff; color: #3563d9; font-size: 9.5px; }
</style>
