<template>
  <div class="schools-page">
    <header class="page-head">
      <div>
        <h1>学校管理</h1>
        <p>维护注册可选学校与资讯归属学校；内置学校承载院系专业数据，不可删除或停用。</p>
      </div>
      <div class="head-actions">
        <el-button :icon="RefreshCw" :loading="loading" @click="load">刷新</el-button>
        <el-button type="primary" :icon="Plus" @click="openCreate">新增学校</el-button>
      </div>
    </header>

    <div class="stat-cards">
      <div class="stat-card">
        <div class="stat-label">学校总数</div>
        <div class="stat-value">{{ schools.length }}</div>
        <div class="stat-desc">注册页按启用学校展示</div>
      </div>
      <div class="stat-card">
        <div class="stat-label">启用学校</div>
        <div class="stat-value">{{ enabledCount }}</div>
        <div class="stat-desc">停用 {{ schools.length - enabledCount }} 所</div>
      </div>
      <div class="stat-card">
        <div class="stat-label">覆盖用户</div>
        <div class="stat-value">{{ totalStudents }}</div>
        <div class="stat-desc">按 school_id 归属统计</div>
      </div>
      <div class="stat-card">
        <div class="stat-label">内置学校</div>
        <div class="stat-value">{{ builtinCount }}</div>
        <div class="stat-desc">内置学校不可删除 / 停用</div>
      </div>
    </div>

    <el-table :data="schools" v-loading="loading" stripe>
      <el-table-column label="排序" width="70" align="center">
        <template #default="{ row }">{{ row.sort_order }}</template>
      </el-table-column>
      <el-table-column label="学校名称" min-width="200">
        <template #default="{ row }">
          <div class="school-name-row">
            <el-tag v-if="row.is_builtin" size="small" type="info" effect="plain">内置</el-tag>
            <b>{{ row.name }}</b>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="代码" width="120">
        <template #default="{ row }"><span class="school-code">{{ row.code }}</span></template>
      </el-table-column>
      <el-table-column label="省市" width="140">
        <template #default="{ row }">{{ [row.province, row.city].filter(Boolean).join(' · ') || '—' }}</template>
      </el-table-column>
      <el-table-column label="官网源" min-width="160">
        <template #default="{ row }">
          <span v-if="row.website_url" class="site-url">{{ row.website_url }}</span>
          <el-tag v-else size="small" type="info" effect="plain">未配置</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="院系数据" width="100">
        <template #default="{ row }">
          <el-tag size="small" :type="row.has_org ? 'success' : 'info'" effect="light">
            {{ row.has_org ? '已维护' : '未维护' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="归属用户" width="100" align="center">
        <template #default="{ row }">{{ row.student_count ?? 0 }}</template>
      </el-table-column>
      <el-table-column label="状态" width="90">
        <template #default="{ row }">
          <el-tag size="small" :type="row.status === 'active' ? 'success' : 'info'" effect="light">
            {{ row.status === 'active' ? '启用' : '停用' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="190" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" size="small" @click="openEdit(row)">编辑</el-button>
          <el-button
            link
            size="small"
            :type="row.status === 'active' ? 'warning' : 'success'"
            :disabled="row.is_builtin"
            @click="toggle(row)"
          >{{ row.status === 'active' ? '停用' : '启用' }}</el-button>
          <el-button v-if="!row.is_builtin" link type="danger" size="small" @click="remove(row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>
    <el-empty v-if="!loading && schools.length === 0" description="暂无学校" />

    <el-dialog v-model="dialogVisible" :title="editingId ? '编辑学校' : '新增学校'" width="520px">
      <el-form :model="form" label-width="90px">
        <el-form-item label="学校名称" required>
          <el-input v-model.trim="form.name" maxlength="50" placeholder="如：西南科技大学" />
        </el-form-item>
        <el-form-item label="学校代码" required>
          <el-input v-model.trim="form.code" maxlength="30" :disabled="editingBuiltin" placeholder="小写字母 / 数字，如 swust" />
          <span class="form-hint">代码唯一；内置学校不可修改代码</span>
        </el-form-item>
        <el-form-item label="省份">
          <el-input v-model.trim="form.province" maxlength="40" placeholder="如：四川" />
        </el-form-item>
        <el-form-item label="城市">
          <el-input v-model.trim="form.city" maxlength="40" placeholder="如：绵阳" />
        </el-form-item>
        <el-form-item label="排序">
          <el-input-number v-model="form.sort_order" :min="0" :max="9999" controls-position="right" />
          <span class="form-hint">数值越小越靠前</span>
        </el-form-item>
        <el-form-item label="官网首页">
          <el-input v-model.trim="form.website_url" maxlength="500" placeholder="如：https://www.swust.edu.cn" />
          <span class="form-hint">资讯通用解析入口，留空则该校不展示官网资讯</span>
        </el-form-item>
        <el-form-item label="资讯列表页">
          <el-input v-model.trim="form.news_url" maxlength="500" placeholder="如：https://news.swust.edu.cn" />
          <span class="form-hint">可选，留空则解析官网首页</span>
        </el-form-item>
        <el-form-item label="状态">
          <el-switch
            v-model="form.active"
            :disabled="editingBuiltin"
            active-text="启用"
            inactive-text="停用"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { RefreshCw, Plus } from 'lucide-vue-next'
import {
  getAdminSchools,
  createAdminSchool,
  updateAdminSchool,
  deleteAdminSchool,
  type AdminSchool,
} from '@/api/admin'

const schools = ref<AdminSchool[]>([])
const loading = ref(false)
const dialogVisible = ref(false)
const editingId = ref<number | null>(null)
const editingBuiltin = ref(false)
const saving = ref(false)
const form = reactive({
  name: '',
  code: '',
  province: '',
  city: '',
  sort_order: 100,
  active: true,
  website_url: '',
  news_url: '',
})

const enabledCount = computed(() => schools.value.filter((s) => s.status === 'active').length)
const builtinCount = computed(() => schools.value.filter((s) => s.is_builtin).length)
const totalStudents = computed(() => schools.value.reduce((sum, s) => sum + (s.student_count || 0), 0))

async function load() {
  loading.value = true
  try {
    schools.value = await getAdminSchools()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '加载学校列表失败')
  } finally {
    loading.value = false
  }
}

function resetForm() {
  form.name = ''
  form.code = ''
  form.province = ''
  form.city = ''
  form.sort_order = 100
  form.active = true
  form.website_url = ''
  form.news_url = ''
}

function openCreate() {
  editingId.value = null
  editingBuiltin.value = false
  resetForm()
  dialogVisible.value = true
}

function openEdit(row: AdminSchool) {
  editingId.value = row.id
  editingBuiltin.value = row.is_builtin
  form.name = row.name
  form.code = row.code
  form.province = row.province || ''
  form.city = row.city || ''
  form.sort_order = row.sort_order ?? 0
  form.active = row.status === 'active'
  form.website_url = row.website_url || ''
  form.news_url = row.news_url || ''
  dialogVisible.value = true
}

async function save() {
  if (form.name.length < 2) {
    ElMessage.warning('请填写学校名称（至少 2 个字）')
    return
  }
  if (!/^[a-z0-9_-]{2,30}$/.test(form.code)) {
    ElMessage.warning('学校代码需为 2-30 位小写字母、数字、下划线或短横线')
    return
  }
  saving.value = true
  const payload = {
    name: form.name,
    code: form.code,
    province: form.province || null,
    city: form.city || null,
    sort_order: form.sort_order,
    status: (form.active ? 'active' : 'disabled') as AdminSchool['status'],
    website_url: form.website_url.trim() || null,
    news_url: form.news_url.trim() || null,
  }
  try {
    if (editingId.value) {
      await updateAdminSchool(editingId.value, payload)
      ElMessage.success('已更新学校信息')
    } else {
      await createAdminSchool(payload)
      ElMessage.success('已新增学校')
    }
    dialogVisible.value = false
    await load()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '保存失败')
  } finally {
    saving.value = false
  }
}

async function toggle(row: AdminSchool) {
  try {
    await updateAdminSchool(row.id, { status: row.status === 'active' ? 'disabled' : 'active' })
    ElMessage.success(row.status === 'active' ? '已停用' : '已启用')
    await load()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '操作失败')
  }
}

async function remove(row: AdminSchool) {
  try {
    await ElMessageBox.confirm(`确认删除学校「${row.name}」？`, '删除确认', { type: 'warning' })
  } catch {
    return
  }
  try {
    await deleteAdminSchool(row.id)
    ElMessage.success('已删除')
    await load()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '删除失败')
  }
}

onMounted(load)
</script>

<style scoped>
.schools-page {
  padding: 22px 26px 40px;
  min-height: 100%;
  background: #f5f7fb;
  color: #1a1a2e;
}
.page-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 16px;
  margin-bottom: 18px;
}
.page-head h1 {
  margin: 0 0 6px;
  font-size: 21px;
  font-weight: 650;
  color: #1a1a2e;
}
.page-head p {
  margin: 0;
  font-size: 13px;
  color: #6b7280;
  line-height: 1.6;
  max-width: 680px;
}
.head-actions {
  display: flex;
  gap: 10px;
  flex-shrink: 0;
}
.stat-cards {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(190px, 1fr));
  gap: 14px;
  margin-bottom: 18px;
}
.stat-card {
  background: #fff;
  border: 1px solid #eef0f6;
  border-radius: 14px;
  padding: 16px 18px;
  box-shadow: 0 1px 2px rgba(17, 17, 17, 0.03);
}
.stat-label {
  font-size: 12.5px;
  color: #6b7280;
}
.stat-value {
  font-size: 26px;
  font-weight: 700;
  color: #1a1a2e;
  line-height: 1.35;
  margin: 4px 0 2px;
}
.stat-desc {
  font-size: 12px;
  color: #909399;
}
.school-name-row {
  display: flex;
  align-items: center;
  gap: 8px;
}
.school-code {
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: 12px;
  color: #6b7280;
  background: #f5f7fb;
  padding: 2px 7px;
  border-radius: 6px;
}
.site-url {
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: 12px;
  color: #2563eb;
  word-break: break-all;
}
.form-hint {
  margin-left: 10px;
  font-size: 12px;
  color: #909399;
}
:deep(.el-table) {
  border-radius: 14px;
  overflow: hidden;
  border: 1px solid #eef0f6;
}
</style>
