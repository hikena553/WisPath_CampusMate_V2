<template>
  <div class="ent-page">
    <header class="ent-top">
      <div class="ent-brand">
        <span class="ent-logo">企</span>
        <div>
          <h1>{{ profile?.company_name || '企业工作台' }}</h1>
          <p>联系人：{{ profile?.name || '—' }} · 登录账号：{{ profile?.username || '—' }}</p>
        </div>
      </div>
      <div class="ent-actions">
        <el-button :icon="RefreshCw" :loading="loading" @click="load">刷新</el-button>
        <el-button :icon="Pencil" @click="openEdit">编辑企业资料</el-button>
        <el-button :icon="LogOut" @click="logout">退出登录</el-button>
      </div>
    </header>

    <div v-if="errorText" class="ent-error">
      <p>{{ errorText }}</p>
      <el-button type="primary" @click="load">重新加载</el-button>
    </div>

    <template v-else>
      <section class="ent-stats">
        <div class="ent-stat">
          <span class="label">收到投递</span>
          <strong>{{ stats?.total ?? 0 }}</strong>
          <em>意向投递总数</em>
        </div>
        <div class="ent-stat">
          <span class="label">已投递</span>
          <strong>{{ stats?.submitted ?? 0 }}</strong>
          <em>回复率 {{ stats?.reply_rate ?? 0 }}%</em>
        </div>
        <div class="ent-stat">
          <span class="label">面试中</span>
          <strong>{{ stats?.interview ?? 0 }}</strong>
          <em>面试率 {{ stats?.interview_rate ?? 0 }}%</em>
        </div>
        <div class="ent-stat">
          <span class="label">已录用</span>
          <strong>{{ stats?.offer ?? 0 }}</strong>
          <em>录用率 {{ stats?.offer_rate ?? 0 }}%</em>
        </div>
      </section>

      <!-- ===== 个人绩效 + 今日工作安排（复用成绩分析模板，数据待对接任务/绩效接口） ===== -->
      <section class="ent-stats ent-perf-row">
        <div class="ent-stat">
          <span class="label">待办任务</span>
          <strong>{{ perf.todo }}</strong><em>今日待处理</em>
        </div>
        <div class="ent-stat">
          <span class="label">进行中</span>
          <strong>{{ perf.doing }}</strong><em>正在推进</em>
        </div>
        <div class="ent-stat">
          <span class="label">已完成</span>
          <strong>{{ perf.done }}</strong><em>今日办结</em>
        </div>
        <div class="ent-stat">
          <span class="label">绩效评分</span>
          <strong>{{ perf.score || '--' }}</strong><em>阶段性考核</em>
        </div>
      </section>

      <section class="ent-card ent-today">
        <div class="card-head">
          <h2>今日工作安排</h2>
          <span class="card-sub">任务接口对接后自动同步</span>
        </div>
        <el-empty description="暂无待办工作安排" :image-size="64" />
      </section>

      <div class="ent-grid">
        <section class="ent-card">
          <div class="card-head">
            <h2>投递状态分布</h2>
            <span class="card-sub">按企业名称匹配学生投递记录</span>
          </div>
          <div v-if="statusBars.length" class="bar-list">
            <div v-for="b in statusBars" :key="b.status" class="bar-row">
              <span class="bar-label">{{ b.label }}</span>
              <div class="bar-track"><div class="bar-fill" :style="{ width: pct(b.count, maxStatus) }" /></div>
              <span class="bar-num">{{ b.count }}</span>
            </div>
          </div>
          <el-empty v-else description="暂无投递数据" :image-size="72" />
        </section>

        <section class="ent-card">
          <div class="card-head">
            <h2>外派 / 兼职合作</h2>
            <span class="card-sub">后续版本开放</span>
          </div>
          <div class="ent-placeholder">
            <p>{{ overview?.notice || '企业外派任务发布将在后续版本开放。' }}</p>
            <ul>
              <li>可查看本校学生投递至本企业的意向记录</li>
              <li>外派任务发布、接单审核与履约确认规划中</li>
              <li>当前可用就业平台 {{ stats?.platform_enabled ?? 0 }} 个</li>
            </ul>
          </div>
        </section>
      </div>

      <section class="ent-card">
        <div class="card-head">
          <h2>企业资讯</h2>
          <span class="card-sub">来自本企业官网，自动同步</span>
        </div>
        <div v-if="news.length" class="hub-feed">
          <a
            v-for="(n, i) in news"
            :key="String(n.url)"
            class="hub-row"
            :href="String(n.url)"
            target="_blank"
            rel="noopener"
          >
            <div class="hub-row-body">
              <h3 class="hub-row-title">{{ n.title }}</h3>
              <div class="hub-row-meta">
                <span class="hub-cat">{{ sourceLabel(n.source) }}</span>
                <span v-if="n.date" class="hub-date">{{ n.date }}</span>
              </div>
            </div>
            <div class="hub-thumb" :class="`tone-${i % 5}`">
              <img v-if="n.image_url" :src="n.image_url" :alt="n.title" loading="lazy" />
              <span v-else class="hub-thumb-mark">{{ firstChar(n.title) }}</span>
            </div>
          </a>
        </div>
        <el-empty v-else description="暂无企业资讯，完善官网地址后自动同步" :image-size="64" />
      </section>

      <section class="ent-card">
        <div class="card-head">
          <h2>收到的投递</h2>
          <span class="card-sub">最多展示最近 30 条</span>
        </div>
        <el-table :data="applications" v-loading="loading" stripe>
          <el-table-column label="学生" min-width="150">
            <template #default="{ row }">
              <div class="stu-cell">
                <b>{{ row.student_name || '—' }}</b>
                <span>{{ row.student_no || '' }}</span>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="院系 / 学历" min-width="190">
            <template #default="{ row }">
              {{ [row.college, row.major, row.education].filter(Boolean).join(' · ') || '—' }}
            </template>
          </el-table-column>
          <el-table-column label="投递岗位" min-width="180" show-overflow-tooltip>
            <template #default="{ row }">{{ row.job_title || '—' }}</template>
          </el-table-column>
          <el-table-column label="平台" width="120" show-overflow-tooltip>
            <template #default="{ row }">{{ row.platform_name || '—' }}</template>
          </el-table-column>
          <el-table-column label="城市" width="100">
            <template #default="{ row }">{{ row.city || '—' }}</template>
          </el-table-column>
          <el-table-column label="状态" width="100">
            <template #default="{ row }">
              <el-tag size="small" :type="statusTag(row.status)" effect="light">
                {{ row.status_label || statusLabel(row.status) }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="投递时间" width="160">
            <template #default="{ row }">{{ formatTime(row.applied_at || row.updated_at) }}</template>
          </el-table-column>
        </el-table>
        <el-empty v-if="!loading && applications.length === 0" description="暂无学生投递到本企业的记录" />
      </section>
    </template>

    <el-dialog v-model="dialogVisible" title="编辑企业资料" width="480px">
      <el-form :model="form" label-width="90px">
        <el-form-item label="企业名称" required>
          <el-input v-model.trim="form.company_name" maxlength="60" placeholder="请输入企业全称" />
        </el-form-item>
        <el-form-item label="联系人" required>
          <el-input v-model.trim="form.name" maxlength="20" placeholder="请输入联系人姓名" />
        </el-form-item>
        <el-form-item label="官网地址">
          <el-input v-model.trim="form.website_url" maxlength="500" placeholder="请输入企业官网首页 URL，用于资讯中心抓取" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="saveProfile">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { RefreshCw, Pencil, LogOut } from 'lucide-vue-next'
import {
  getEnterpriseOverview,
  updateEnterpriseProfile,
  type EnterpriseOverview,
} from '@/api/enterprise'
import { getImpression } from '@/api/campus'
import type { ImpressionItem } from '@/types'
import { useAuthStore } from '@/stores/auth'

const router = useRouter()
const auth = useAuthStore()

const overview = ref<EnterpriseOverview | null>(null)
/** 个人绩效与今日工作安排：占位数据，待对接任务 / 绩效接口 */
const perf = ref({ todo: 0, doing: 0, done: 0, score: '' as string | number })
const loading = ref(false)
const errorText = ref('')
const dialogVisible = ref(false)
const saving = ref(false)
const form = reactive({ company_name: '', name: '', website_url: '' })

const profile = computed(() => overview.value?.profile || null)
const stats = computed(() => overview.value?.stats || null)
const applications = computed(() => overview.value?.applications || [])
const news = ref<ImpressionItem[]>([])

async function loadNews() {
  try {
    news.value = await getImpression()
  } catch {
    news.value = []
  }
}

function sourceLabel(source?: string | null) {
  if (!source) return '官网'
  return source === 'website' ? '官网' : source
}

function firstChar(title?: string) {
  return (title || '资讯').trim().charAt(0) || '讯'
}
const statusBars = computed(() => (overview.value?.status_dist || []).filter((s) => s.count > 0))
const maxStatus = computed(() => Math.max(1, ...statusBars.value.map((s) => s.count)))

const STATUS_LABELS: Record<string, string> = {
  todo: '待投递',
  applied: '已投递',
  viewed: '已查看',
  interview: '面试中',
  offer: '已录用',
  rejected: '未通过',
  archived: '已归档',
}

function statusLabel(status: string) {
  return STATUS_LABELS[status] || status
}

function statusTag(status: string) {
  if (status === 'offer') return 'success'
  if (status === 'interview') return 'warning'
  if (status === 'rejected') return 'danger'
  if (status === 'applied' || status === 'viewed') return 'primary'
  return 'info'
}

function pct(count: number, max: number) {
  return `${Math.max(4, Math.round((count / max) * 100))}%`
}

function formatTime(value?: string | null) {
  if (!value) return '—'
  return value.replace('T', ' ').slice(0, 16)
}

async function load() {
  loading.value = true
  errorText.value = ''
  try {
    overview.value = await getEnterpriseOverview()
  } catch (e: any) {
    errorText.value = e?.response?.data?.detail || '企业工作台数据加载失败，请稍后重试'
  } finally {
    loading.value = false
  }
}

function openEdit() {
  form.company_name = profile.value?.company_name || ''
  form.name = profile.value?.name || ''
  form.website_url = profile.value?.website_url || ''
  dialogVisible.value = true
}

async function saveProfile() {
  if (form.company_name.length < 2) {
    ElMessage.warning('请填写企业名称（至少 2 个字）')
    return
  }
  if (form.name.length < 2) {
    ElMessage.warning('请填写联系人姓名')
    return
  }
  saving.value = true
  try {
    await updateEnterpriseProfile({
      company_name: form.company_name,
      name: form.name,
      website_url: form.website_url,
    })
    ElMessage.success('企业资料已更新')
    dialogVisible.value = false
    await load()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '保存失败')
  } finally {
    saving.value = false
  }
}

async function logout() {
  try {
    await ElMessageBox.confirm('确认退出企业工作台登录？', '退出确认', { type: 'warning' })
  } catch {
    return
  }
  await auth.logout()
  router.replace('/login')
}

onMounted(() => {
  load()
  loadNews()
})
</script>

<style scoped>
.ent-page {
  min-height: 100vh;
  padding: 22px 28px 44px;
  background: #f5f7fb;
  color: #1a1a2e;
  box-sizing: border-box;
}
.ent-top {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 16px;
  margin-bottom: 18px;
  flex-wrap: wrap;
}
.ent-brand {
  display: flex;
  align-items: center;
  gap: 12px;
}
.ent-logo {
  width: 44px;
  height: 44px;
  border-radius: 13px;
  display: grid;
  place-items: center;
  font-size: 18px;
  font-weight: 700;
  color: #fff;
  background: linear-gradient(135deg, #5b8def, #7c6cf0);
}
.ent-brand h1 {
  margin: 0;
  font-size: 20px;
  font-weight: 650;
}
.ent-brand p {
  margin: 3px 0 0;
  font-size: 12.5px;
  color: #6b7280;
}
.ent-actions {
  display: flex;
  gap: 10px;
  flex-wrap: wrap;
}
.ent-stats {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(190px, 1fr));
  gap: 14px;
  margin-bottom: 16px;
}
.ent-stat {
  background: #fff;
  border: 1px solid #eef0f6;
  border-radius: 14px;
  padding: 16px 18px;
  display: flex;
  flex-direction: column;
  gap: 3px;
  box-shadow: 0 1px 2px rgba(17, 17, 17, 0.03);
}
.ent-stat .label {
  font-size: 12.5px;
  color: #6b7280;
}
.ent-stat strong {
  font-size: 26px;
  font-weight: 700;
  line-height: 1.3;
}
.ent-stat em {
  font-style: normal;
  font-size: 12px;
  color: #909399;
}
.ent-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(320px, 1fr));
  gap: 16px;
  margin-bottom: 16px;
}
.ent-perf-row { margin-bottom: 16px; }
.ent-today { margin-bottom: 16px; }
.ent-card {
  background: #fff;
  border: 1px solid #eef0f6;
  border-radius: 14px;
  padding: 18px 20px;
  box-shadow: 0 1px 2px rgba(17, 17, 17, 0.03);
}
.card-head {
  display: flex;
  justify-content: space-between;
  align-items: baseline;
  gap: 10px;
  margin-bottom: 14px;
}
.card-head h2 {
  margin: 0;
  font-size: 15.5px;
  font-weight: 650;
}
.card-sub {
  font-size: 12px;
  color: #909399;
}
.bar-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.bar-row {
  display: grid;
  grid-template-columns: 82px 1fr 34px;
  align-items: center;
  gap: 10px;
  font-size: 13px;
}
.bar-label {
  color: #4b5563;
}
.bar-track {
  height: 8px;
  border-radius: 999px;
  background: #eef1f8;
  overflow: hidden;
}
.bar-fill {
  height: 100%;
  border-radius: 999px;
  background: linear-gradient(90deg, #5b8def, #7c6cf0);
}
.bar-num {
  text-align: right;
  font-variant-numeric: tabular-nums;
  color: #1a1a2e;
  font-weight: 600;
}
.ent-placeholder {
  font-size: 13px;
  color: #4b5563;
  line-height: 1.75;
}
.ent-placeholder p {
  margin: 0 0 8px;
  padding: 10px 12px;
  border-radius: 10px;
  background: #f5f7fb;
  color: #5b6478;
}
.ent-placeholder ul {
  margin: 0;
  padding-left: 18px;
  color: #6b7280;
}
.ent-error {
  background: #fff;
  border-radius: 14px;
  padding: 40px 20px;
  text-align: center;
  color: #6b7280;
  border: 1px solid #eef0f6;
}
.stu-cell {
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.stu-cell span {
  font-size: 12px;
  color: #909399;
}
.hub-feed {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.hub-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 14px;
  padding: 14px;
  border: 1px solid #eef0f6;
  border-radius: 12px;
  background: #fff;
  text-decoration: none;
  color: #1a1a2e;
  transition: all 0.16s ease;
}
.hub-row:hover {
  border-color: #c9d8f5;
  background: #f7faff;
}
.hub-row-body {
  flex: 1;
  min-width: 0;
}
.hub-row-title {
  margin: 0 0 6px;
  font-size: 14px;
  font-weight: 600;
  line-height: 1.5;
  overflow: hidden;
  text-overflow: ellipsis;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
}
.hub-row-meta {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12px;
  color: #909399;
}
.hub-cat {
  color: #5b8def;
  background: rgba(91, 141, 239, 0.1);
  padding: 1px 8px;
  border-radius: 6px;
}
.hub-date {
  font-variant-numeric: tabular-nums;
}
.hub-thumb {
  width: 72px;
  height: 72px;
  flex-shrink: 0;
  border-radius: 10px;
  overflow: hidden;
  display: flex;
  align-items: center;
  justify-content: center;
}
.hub-thumb img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}
.hub-thumb-mark {
  color: #fff;
  font-size: 22px;
  font-weight: 700;
}
.tone-0 { background: linear-gradient(135deg, #5b8def, #7c6cf0); }
.tone-1 { background: linear-gradient(135deg, #34d399, #10b981); }
.tone-2 { background: linear-gradient(135deg, #f59e0b, #f97316); }
.tone-3 { background: linear-gradient(135deg, #6366f1, #8b5cf6); }
.tone-4 { background: linear-gradient(135deg, #ec4899, #f43f5e); }
:deep(.el-table) {
  border-radius: 12px;
  overflow: hidden;
  border: 1px solid #eef0f6;
}
@media (max-width: 767px) {
  .ent-page {
    padding: 16px 14px 32px;
  }
}
</style>
