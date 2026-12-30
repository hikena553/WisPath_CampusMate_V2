<template>
  <div class="career-admin-page">
    <header class="page-head">
      <div>
        <h1>就业平台管控</h1>
        <p>统一维护学生端「求职中心」的就业平台入口、启停与排序，并查看投递转化数据；招考公告与兼职资讯源在「内容管理 → 资讯源与账号」中维护。</p>
      </div>
      <div class="head-actions">
        <el-button :icon="RefreshCw" :loading="loading" @click="reloadAll">刷新</el-button>
        <el-button :icon="Rss" @click="goContentSources">管理招考 / 兼职资讯源</el-button>
        <el-button type="primary" :icon="Plus" @click="openCreate">新增平台</el-button>
      </div>
    </header>

    <div class="stat-cards">
      <div class="stat-card">
        <div class="stat-label">就业平台</div>
        <div class="stat-value">{{ stats?.platform_enabled ?? 0 }} <em>/ {{ stats?.platform_total ?? 0 }}</em></div>
        <div class="stat-desc">启用 / 平台总数</div>
      </div>
      <div class="stat-card">
        <div class="stat-label">学生投递总量</div>
        <div class="stat-value">{{ stats?.total ?? 0 }}</div>
        <div class="stat-desc">近 24 小时新增 {{ stats?.recent_24h ?? 0 }} 条</div>
      </div>
      <div class="stat-card">
        <div class="stat-label">已投递</div>
        <div class="stat-value">{{ stats?.submitted ?? 0 }}</div>
        <div class="stat-desc">回复率 {{ stats?.reply_rate ?? 0 }}% · 录用率 {{ stats?.offer_rate ?? 0 }}%</div>
      </div>
      <div class="stat-card">
        <div class="stat-label">招考 / 兼职资讯</div>
        <div class="stat-value">{{ stats?.notice_total ?? 0 }}</div>
        <div class="stat-desc">待审核 {{ stats?.notice_pending ?? 0 }} 条</div>
      </div>
    </div>

    <div class="analytics-row">
      <div class="analytics-card">
        <div class="ac-title">投递状态分布</div>
        <div v-if="statusBars.length" class="bar-list">
          <div v-for="b in statusBars" :key="b.key" class="bar-row">
            <span class="bar-label">{{ b.label }}</span>
            <div class="bar-track"><div class="bar-fill" :style="{ width: pct(b.count, statusMax) }" /></div>
            <span class="bar-num">{{ b.count }}</span>
          </div>
        </div>
        <div v-else class="ac-empty">暂无投递数据</div>
      </div>
      <div class="analytics-card">
        <div class="ac-title">平台投递分布</div>
        <div v-if="(stats?.by_platform || []).length" class="bar-list">
          <div v-for="p in (stats?.by_platform || []).slice(0, 8)" :key="p.platform_name" class="bar-row">
            <span class="bar-label" :title="p.platform_name">{{ p.platform_name }}</span>
            <div class="bar-track"><div class="bar-fill is-blue" :style="{ width: pct(p.count, platformMax) }" /></div>
            <span class="bar-num">{{ p.count }}</span>
          </div>
        </div>
        <div v-else class="ac-empty">暂无平台投递数据</div>
      </div>
    </div>

    <div class="filter-bar">
      <el-select v-model="categoryFilter" placeholder="按分类筛选" clearable style="width: 160px" @change="loadPlatforms">
        <el-option v-for="c in categories" :key="c.value" :label="c.label" :value="c.value" />
      </el-select>
      <el-button :icon="RefreshCw" :loading="platformLoading" @click="loadPlatforms">查询</el-button>
      <span class="filter-tip">内置平台不可删除，可停用或调整入口与排序</span>
    </div>

    <el-table :data="platforms" v-loading="platformLoading" stripe>
      <el-table-column label="排序" width="70" align="center">
        <template #default="{ row }">{{ row.sort_order }}</template>
      </el-table-column>
      <el-table-column label="平台名称" min-width="170">
        <template #default="{ row }">
          <div class="pf-name-row">
            <el-tag v-if="row.is_builtin" size="small" type="info" effect="plain">内置</el-tag>
            <b>{{ row.name }}</b>
            <span class="pf-code">{{ row.code }}</span>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="分类" width="100">
        <template #default="{ row }">
          <el-tag size="small" :type="categoryTag(row.category)" effect="light">{{ categoryLabel(row.category) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="平台入口" min-width="220" show-overflow-tooltip>
        <template #default="{ row }">
          <a :href="row.entry_url" target="_blank" rel="noopener noreferrer" class="pf-link">{{ row.entry_url }}</a>
        </template>
      </el-table-column>
      <el-table-column label="搜索链接模板" min-width="220" show-overflow-tooltip>
        <template #default="{ row }">{{ row.search_url_template || '—' }}</template>
      </el-table-column>
      <el-table-column label="适配方式" width="100">
        <template #default="{ row }">{{ row.adapter || 'semi_auto' }}</template>
      </el-table-column>
      <el-table-column label="状态" width="90">
        <template #default="{ row }">
          <el-tag size="small" :type="row.enabled ? 'success' : 'info'" effect="light">
            {{ row.enabled ? '启用' : '停用' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="190" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" size="small" @click="openEdit(row)">编辑</el-button>
          <el-button link size="small" :type="row.enabled ? 'warning' : 'success'" @click="togglePlatform(row)">
            {{ row.enabled ? '停用' : '启用' }}
          </el-button>
          <el-button v-if="!row.is_builtin" link type="danger" size="small" @click="removePlatform(row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>
    <el-empty v-if="!platformLoading && platforms.length === 0" description="暂无就业平台" />

    <!-- 合作企业账号（管理员维护企业官网） -->
    <div class="ent-section">
      <div class="section-head">
        <div>
          <h2>合作企业账号</h2>
          <p>维护企业名称与官网地址；绑定官网后，企业资讯中心自动同步本企业官网内容。</p>
        </div>
        <el-input
          v-model="entSearch"
          placeholder="搜索企业 / 联系人 / 账号"
          clearable
          style="width: 220px"
          @keyup.enter="loadEnterprises"
          @clear="loadEnterprises"
        >
          <template #prefix><el-icon><Search /></el-icon></template>
        </el-input>
      </div>
      <el-table :data="enterprises" v-loading="entLoading" stripe>
        <el-table-column label="企业名称" min-width="180">
          <template #default="{ row }"><b>{{ row.company_name || '—' }}</b></template>
        </el-table-column>
        <el-table-column label="联系人" width="120">
          <template #default="{ row }">{{ row.name || '—' }}</template>
        </el-table-column>
        <el-table-column label="登录账号" width="130">
          <template #default="{ row }">{{ row.username }}</template>
        </el-table-column>
        <el-table-column label="官网地址" min-width="240" show-overflow-tooltip>
          <template #default="{ row }">
            <a v-if="row.website_url" :href="row.website_url" target="_blank" rel="noopener" class="pf-link">{{ row.website_url }}</a>
            <span v-else class="ent-muted">未配置</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="90">
          <template #default="{ row }">
            <el-tag size="small" :type="row.is_active ? 'success' : 'info'" effect="light">
              {{ row.is_active ? '启用' : '停用' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="100" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" size="small" @click="openEntEdit(row)">编辑</el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-empty v-if="!entLoading && enterprises.length === 0" description="暂无合作企业账号" />
    </div>

    <!-- 新增 / 编辑平台 -->
    <el-dialog
      v-model="dialogVisible"
      :title="form.id ? '编辑就业平台' : '新增就业平台'"
      width="600px"
      append-to-body
      destroy-on-close
    >
      <el-form label-width="110px" :model="form">
        <el-form-item v-if="!form.id" label="平台标识" required>
          <el-input v-model="form.code" maxlength="40" placeholder="小写字母、数字、下划线或中划线，如 boss" />
        </el-form-item>
        <el-form-item label="平台名称" required>
          <el-input v-model="form.name" maxlength="80" placeholder="如：BOSS直聘" />
        </el-form-item>
        <el-form-item label="平台分类" required>
          <el-select v-model="form.category" style="width: 100%">
            <el-option v-for="c in categories" :key="c.value" :label="c.label" :value="c.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="平台入口" required>
          <el-input v-model="form.entry_url" maxlength="500" placeholder="https://..." />
        </el-form-item>
        <el-form-item label="搜索链接模板">
          <el-input v-model="form.search_url_template" maxlength="500" placeholder="可选，支持 {keyword} 占位符，如 https://www.zhipin.com/web/geek/job?query={keyword}" />
        </el-form-item>
        <el-form-item label="匹配域名">
          <el-input v-model="form.domains" placeholder="可选，逗号分隔，用于招考公告自动匹配平台，如 zhipin.com,boss.com" />
        </el-form-item>
        <el-form-item label="排序值">
          <el-input-number v-model="form.sort_order" :min="0" :max="999" />
          <span class="form-tip">值越小越靠前</span>
        </el-form-item>
        <el-form-item label="适配方式">
          <el-select v-model="form.adapter" style="width: 100%">
            <el-option label="半自动投递（记录 + 跳转）" value="semi_auto" />
            <el-option label="手动记录" value="manual" />
            <el-option label="官方 API（预留）" value="api" />
          </el-select>
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="form.remark" maxlength="200" placeholder="展示在学生端平台卡片上的说明" />
        </el-form-item>
        <el-form-item label="是否启用">
          <el-switch v-model="form.enabled" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submit">保存</el-button>
      </template>
    </el-dialog>

    <!-- 编辑企业账号 -->
    <el-dialog
      v-model="entDialogVisible"
      title="编辑企业账号"
      width="520px"
      append-to-body
      destroy-on-close
    >
      <el-form label-width="90px" :model="entForm">
        <el-form-item label="企业名称" required>
          <el-input v-model.trim="entForm.company_name" maxlength="60" placeholder="请输入企业全称" />
        </el-form-item>
        <el-form-item label="官网地址">
          <el-input v-model.trim="entForm.website_url" maxlength="500" placeholder="https://...，用于资讯中心抓取" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="entDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="entSaving" @click="submitEnt">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus, RefreshCw, Rss, Search } from 'lucide-vue-next'
import {
  createCareerPlatform,
  deleteCareerPlatform,
  getAdminCareerPlatforms,
  getAdminCareerStats,
  updateCareerPlatform,
  type AdminCareerStats,
  type JobPlatform,
  type JobPlatformPayload,
} from '@/api/career'
import { getAdminEnterprises, updateAdminEnterprise, type AdminEnterprise } from '@/api/admin'

const router = useRouter()

const loading = ref(false)
const platformLoading = ref(false)
const saving = ref(false)
const stats = ref<AdminCareerStats | null>(null)
const platforms = ref<JobPlatform[]>([])
const categoryFilter = ref('')
const dialogVisible = ref(false)

// ─── 合作企业账号（管理员维护企业官网） ───
const enterprises = ref<AdminEnterprise[]>([])
const entLoading = ref(false)
const entSearch = ref('')
const entDialogVisible = ref(false)
const entSaving = ref(false)
const entForm = reactive({ id: 0, company_name: '', website_url: '' })

const categories = [
  { value: 'comprehensive', label: '综合招聘' },
  { value: 'soe', label: '央国企' },
  { value: 'campus', label: '就业服务' },
  { value: 'gig', label: '兼职外包' },
]

const statusLabels: Record<string, string> = {
  todo: '待投递',
  applied: '已投递',
  viewed: '已查看',
  interview: '面试中',
  offer: '已录用',
  rejected: '未通过',
  archived: '已归档',
}

const form = reactive({
  id: 0,
  code: '',
  name: '',
  category: 'comprehensive',
  entry_url: '',
  search_url_template: '',
  domains: '',
  sort_order: 10,
  adapter: 'semi_auto',
  remark: '',
  enabled: true,
})

const statusBars = computed(() =>
  Object.entries(stats.value?.by_status || {}).map(([key, count]) => ({
    key,
    label: statusLabels[key] || key,
    count,
  })),
)
const statusMax = computed(() => Math.max(1, ...statusBars.value.map((b) => b.count)))
const platformMax = computed(() => Math.max(1, ...(stats.value?.by_platform || []).map((p) => p.count)))

function pct(n: number, max: number) {
  return `${Math.round((n / max) * 100)}%`
}

function categoryLabel(c: string) {
  return categories.find((x) => x.value === c)?.label || c
}

function categoryTag(c: string): 'primary' | 'danger' | 'success' | 'warning' | 'info' {
  if (c === 'soe') return 'danger'
  if (c === 'campus') return 'success'
  if (c === 'gig') return 'warning'
  return 'primary'
}

function goContentSources() {
  void router.push({ path: '/admin/content', query: { tab: 'sources' } })
}

async function loadStats() {
  try {
    stats.value = await getAdminCareerStats()
  } catch (e) {
    console.error(e)
  }
}

async function loadPlatforms() {
  platformLoading.value = true
  try {
    platforms.value = await getAdminCareerPlatforms(categoryFilter.value || undefined)
  } catch (e) {
    console.error(e)
  } finally {
    platformLoading.value = false
  }
}

async function loadEnterprises() {
  entLoading.value = true
  try {
    const res = await getAdminEnterprises(entSearch.value || undefined)
    enterprises.value = res.items || []
  } catch (e) {
    console.error(e)
  } finally {
    entLoading.value = false
  }
}

function openEntEdit(row: AdminEnterprise) {
  entForm.id = row.id
  entForm.company_name = row.company_name || ''
  entForm.website_url = row.website_url || ''
  entDialogVisible.value = true
}

async function submitEnt() {
  if (entForm.company_name.trim().length < 2) {
    ElMessage.warning('请填写企业名称（至少 2 字）')
    return
  }
  entSaving.value = true
  try {
    await updateAdminEnterprise(entForm.id, {
      company_name: entForm.company_name.trim(),
      website_url: entForm.website_url.trim(),
    })
    ElMessage.success('企业信息已更新')
    entDialogVisible.value = false
    await loadEnterprises()
  } catch (e) {
    console.error(e)
  } finally {
    entSaving.value = false
  }
}

async function reloadAll() {
  loading.value = true
  try {
    await Promise.all([loadStats(), loadPlatforms(), loadEnterprises()])
  } finally {
    loading.value = false
  }
}

function resetForm() {
  form.id = 0
  form.code = ''
  form.name = ''
  form.category = 'comprehensive'
  form.entry_url = ''
  form.search_url_template = ''
  form.domains = ''
  form.sort_order = 10
  form.adapter = 'semi_auto'
  form.remark = ''
  form.enabled = true
}

function openCreate() {
  resetForm()
  dialogVisible.value = true
}

function openEdit(row: JobPlatform) {
  resetForm()
  form.id = row.id
  form.code = row.code
  form.name = row.name
  form.category = row.category
  form.entry_url = row.entry_url
  form.search_url_template = row.search_url_template || ''
  form.domains = Array.isArray(row.domains) ? row.domains.join(',') : ''
  form.sort_order = row.sort_order ?? 10
  form.adapter = row.adapter || 'semi_auto'
  form.remark = row.remark || ''
  form.enabled = row.enabled
  dialogVisible.value = true
}

async function submit() {
  if (!form.id && !/^[a-z0-9][a-z0-9_-]{1,39}$/.test(form.code.trim())) {
    ElMessage.warning('平台标识需为 2-40 位小写字母、数字、下划线或中划线')
    return
  }
  if (!form.name.trim()) {
    ElMessage.warning('请填写平台名称')
    return
  }
  if (!form.entry_url.trim()) {
    ElMessage.warning('请填写平台入口')
    return
  }
  const payload: JobPlatformPayload = {
    name: form.name.trim(),
    category: form.category,
    entry_url: form.entry_url.trim(),
    search_url_template: form.search_url_template.trim() || null,
    domains: form.domains.trim() || null,
    sort_order: form.sort_order,
    adapter: form.adapter,
    remark: form.remark.trim() || null,
    enabled: form.enabled,
  }
  saving.value = true
  try {
    if (form.id) {
      await updateCareerPlatform(form.id, payload)
      ElMessage.success('平台已更新')
    } else {
      await createCareerPlatform({ ...payload, code: form.code.trim() })
      ElMessage.success('平台已新增')
    }
    dialogVisible.value = false
    await reloadAll()
  } catch (e) {
    console.error(e)
  } finally {
    saving.value = false
  }
}

async function togglePlatform(row: JobPlatform) {
  try {
    await updateCareerPlatform(row.id, { enabled: !row.enabled })
    ElMessage.success(row.enabled ? '平台已停用' : '平台已启用')
    await reloadAll()
  } catch (e) {
    console.error(e)
  }
}

async function removePlatform(row: JobPlatform) {
  try {
    await ElMessageBox.confirm(`确定删除就业平台「${row.name}」吗？`, '删除确认', { type: 'warning' })
  } catch {
    return
  }
  try {
    await deleteCareerPlatform(row.id)
    ElMessage.success('已删除')
    await reloadAll()
  } catch (e) {
    console.error(e)
  }
}

onMounted(() => { void reloadAll() })
</script>

<style scoped>
.career-admin-page { padding: 20px 24px; }
.page-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 16px; margin-bottom: 16px; }
.page-head h1 { margin: 0 0 4px; font-size: 22px; color: #111318; }
.page-head p { margin: 0; max-width: 760px; color: #6b7280; font-size: 13px; line-height: 1.6; }
.head-actions { display: flex; gap: 8px; flex-shrink: 0; }

.stat-cards { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 14px; margin-bottom: 16px; }
.stat-card {
  background: #fff; border: 1px solid #eef0f3; border-radius: 12px; padding: 14px 16px;
  box-shadow: 0 1px 3px rgba(17, 19, 24, .04);
}
.stat-label { font-size: 12.5px; color: #6b7280; }
.stat-value { margin: 6px 0 4px; font-size: 26px; font-weight: 700; color: #111318; font-variant-numeric: tabular-nums; }
.stat-value em { font-size: 14px; font-style: normal; font-weight: 500; color: #9ca3af; }
.stat-desc { font-size: 12px; color: #9ca3af; }

.analytics-row { display: grid; grid-template-columns: 1fr 1fr; gap: 14px; margin-bottom: 16px; }
.analytics-card { background: #fff; border: 1px solid #eef0f3; border-radius: 12px; padding: 14px 16px; }
.ac-title { font-size: 13.5px; font-weight: 600; color: #111318; margin-bottom: 10px; }
.ac-empty { font-size: 12.5px; color: #9ca3af; padding: 8px 0; }
.bar-list { display: flex; flex-direction: column; gap: 7px; }
.bar-row { display: grid; grid-template-columns: 92px 1fr 36px; align-items: center; gap: 8px; font-size: 12.5px; }
.bar-label { color: #4b5563; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.bar-track { height: 8px; border-radius: 999px; background: #f1f3f8; overflow: hidden; }
.bar-fill { height: 100%; border-radius: 999px; background: linear-gradient(90deg, #5b8def, #7c6cf0); }
.bar-fill.is-blue { background: linear-gradient(90deg, #10b981, #34d399); }
.bar-num { text-align: right; color: #111318; font-variant-numeric: tabular-nums; }

.filter-bar { display: flex; align-items: center; gap: 8px; margin-bottom: 12px; }
.filter-tip { font-size: 12px; color: #9ca3af; margin-left: 4px; }

.ent-section { margin-top: 24px; }
.section-head { display: flex; justify-content: space-between; align-items: flex-start; gap: 16px; margin-bottom: 12px; }
.section-head h2 { margin: 0 0 4px; font-size: 16px; color: #111318; }
.section-head p { margin: 0; font-size: 12.5px; color: #6b7280; }
.ent-muted { color: #9ca3af; }

.pf-name-row { display: flex; align-items: center; gap: 8px; }
.pf-code { font-size: 12px; color: #9ca3af; }
.pf-link { color: #2563eb; text-decoration: none; }
.pf-link:hover { text-decoration: underline; }
.form-tip { margin-left: 10px; font-size: 12px; color: #9ca3af; }

html.dark .career-admin-page { color: #e5e7eb; }
html.dark .page-head h1 { color: #f3f4f6; }
html.dark .stat-card,
html.dark .analytics-card { background: #1e1e20; border-color: #2c2f36; }
html.dark .stat-value,
html.dark .ac-title,
html.dark .bar-num { color: #f3f4f6; }
html.dark .bar-label { color: #c0c4cc; }
html.dark .bar-track { background: #2a2e36; }

@media (max-width: 900px) {
  .stat-cards { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .analytics-row { grid-template-columns: 1fr; }
  .page-head { flex-direction: column; }
  .head-actions { flex-wrap: wrap; }
}
</style>
