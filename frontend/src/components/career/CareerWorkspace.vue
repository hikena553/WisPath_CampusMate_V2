<template>
  <div class="career-workspace" :class="{ 'is-mobile': isMobile }">
    <!-- 投递概览统计（仅「我的投递」页签展示，保持智能投递与热榜页清爽） -->
    <div v-if="tab === 'applications'" class="cw-stats">
      <StuStat label="投递总数" :value="stats?.total ?? 0" unit="条" hint="含全部投递记录" tone="primary" />
      <StuStat label="已投递" :value="stats?.submitted ?? 0" unit="条" hint="等待或已获回复" tone="success" />
      <StuStat label="回复率" :value="stats?.reply_rate ?? 0" :unit="'%'" hint="被查看 / 面试 / 录用" tone="warning" />
      <StuStat label="录用意向" :value="stats?.offer_rate ?? 0" :unit="'%'" hint="已录用 / 已投递" />
    </div>

    <!-- 就业平台：一排展示，多余横向滚动，点击在弹窗内选简历投递 -->
    <section ref="platformSectionRef" class="cw-platform-section">
      <div class="cw-pf-head">
        <div class="cw-pf-head-left">
          <span class="cw-pf-title-icon"><el-icon :size="16"><OfficeBuilding /></el-icon></span>
          <div>
            <div class="cw-pf-title-row">
              <h3>就业平台</h3>
              <span class="cw-pf-count">{{ platforms.length }} 个</span>
            </div>
            <p>一排左右滑动浏览，点击平台在弹窗内浏览热榜岗位、选择简历直接投递</p>
          </div>
        </div>
        <div class="cw-pf-head-ops">
          <button type="button" class="cw-rail-btn" aria-label="向左滚动平台" @click="scrollRail(-1)">
            <el-icon :size="14"><ArrowLeft /></el-icon>
          </button>
          <button type="button" class="cw-rail-btn" aria-label="向右滚动平台" @click="scrollRail(1)">
            <el-icon :size="14"><ArrowRight /></el-icon>
          </button>
          <button type="button" class="cw-hot-entry" @click="openHotDialog()">
            <el-icon :size="14"><HotWater /></el-icon>热榜弹窗
          </button>
        </div>
      </div>

      <div ref="railRef" class="cw-platform-rail">
        <article
          v-for="(p, idx) in platforms"
          :key="p.id"
          class="cw-platform-card"
          :class="`tone-${idx % 5}`"
          role="button"
          tabindex="0"
          @click="openPlatformJobs(p)"
          @keydown.enter="openPlatformJobs(p)"
        >
          <div class="cw-pf-top">
            <span class="cw-pf-avatar">{{ p.name.slice(0, 1) }}</span>
            <span class="cw-pf-badge" :class="`is-${p.category}`">{{ categoryLabel(p.category) }}</span>
          </div>
          <b class="cw-pf-name" :title="p.name">{{ p.name }}</b>
          <div class="cw-pf-foot">
            <span>热榜岗位</span>
            <em>选岗 →</em>
          </div>
        </article>
        <div v-if="!platforms.length" class="cw-empty">暂无启用中的就业平台</div>
      </div>
    </section>

    <!-- 主频道切换：智能投递 / 我的投递 / 兼职热榜（招考公告独立为每日热榜，移至简历板块下方） -->
    <div class="cw-tabs" role="tablist">
      <button
        v-for="t in tabList"
        :key="t.key"
        type="button"
        role="tab"
        class="cw-tab"
        :class="{ on: tab === t.key, 'is-hunter': t.key === 'hunter', 'is-gig': t.key === 'gig' }"
        :aria-selected="tab === t.key"
        @click="tab = t.key"
      >
        <el-icon v-if="t.key === 'hunter'" :size="14"><Promotion /></el-icon>
        <el-icon v-else-if="t.key === 'gig'" :size="14"><HotWater /></el-icon>
        {{ t.label }}
        <em v-if="t.count">{{ t.count }}</em>
      </button>
      <span class="cw-tabs-note">招考公告已移至下方「每日热榜」</span>
    </div>

    <!-- 智能投递 -->
    <section v-if="tab === 'hunter'" class="cw-panel cw-panel-hunter">
      <CareerHunterPanel
        :resumes="resumes"
        @changed="onHunterChanged"
        @open-applications="tab = 'applications'"
      />
    </section>

    <!-- 我的投递 -->
    <section v-else-if="tab === 'applications'" class="cw-panel">
      <div class="cw-panel-head">
        <div>
          <h3>我的投递</h3>
          <p>{{ platformSummary }}</p>
        </div>
        <div class="cw-panel-ops">
          <StuButton variant="soft" size="sm" @click="openHotDialog()">热榜选岗投递</StuButton>
          <StuButton variant="ghost" size="sm" @click="openManualCreate()">手动补记</StuButton>
        </div>
      </div>

      <div v-if="!applications.length" class="cw-empty">
        <p>还没有投递记录。</p>
        <p class="cw-empty-sub">去上方热榜或就业平台挑一个岗位，在弹窗里选好简历即可一键投递。</p>
        <StuButton variant="primary" size="sm" @click="openHotDialog()">打开热榜选岗</StuButton>
      </div>

      <div v-else class="cw-app-list">
        <div v-for="a in applications" :key="a.id" class="cw-app-card">
          <div class="cw-app-top">
            <div class="cw-app-title">
              <b>{{ a.job_title }}</b>
              <span class="cw-app-tag">{{ a.platform_name }}</span>
            </div>
            <el-dropdown trigger="click" @command="(cmd: string | number | object) => onStatusCommand(a, cmd)">
              <span class="cw-status" :class="`is-${a.status}`">
                {{ statusLabel(a.status) }}
                <el-icon :size="12"><ArrowDown /></el-icon>
              </span>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item
                    v-for="s in statusOptions"
                    :key="s.value"
                    :command="s.value"
                    :disabled="s.value === a.status"
                  >{{ s.label }}</el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>
          </div>
          <div class="cw-app-meta">
            <span v-if="a.company">{{ a.company }}</span>
            <span v-if="a.city">{{ a.city }}</span>
            <span v-if="a.resume_filename">简历：{{ a.resume_filename }}</span>
            <span v-if="a.applied_at">投递时间：{{ formatTime(a.applied_at) }}</span>
            <span v-else>创建于 {{ formatTime(a.created_at) }}</span>
          </div>
          <p v-if="a.note" class="cw-app-note">{{ a.note }}</p>
          <div class="cw-app-acts">
            <button type="button" @click="openEdit(a)">编辑记录</button>
            <button type="button" class="is-danger" @click="removeApplication(a)">删除</button>
          </div>
        </div>
      </div>
    </section>

    <!-- 兼职热榜：热榜排行 + 搜索接单 + 弹窗投递 -->
    <section v-else-if="tab === 'gig'" class="cw-panel cw-panel-gig">
      <HotRankBoard
        type="gig"
        embedded
        :resumes="resumes"
        :platforms="platforms"
        @applied="onHotApplied"
        @open-applications="tab = 'applications'"
        @need-resume="emit('need-resume')"
      />
    </section>

    <!-- 热榜岗位弹窗（站内选简历投递，不跳转平台） -->
    <CareerHotJobsDialog
      v-model="hotDialogVisible"
      :platforms="platforms"
      :resumes="resumes"
      :initial-type="hotDialogType"
      :initial-platform-id="hotDialogPlatformId"
      :initial-query="hotDialogQuery"
      :focus-job="hotDialogFocusJob"
      :title="hotDialogTitle"
      @applied="onHotApplied"
      @view-applications="tab = 'applications'"
      @need-resume="onNeedResume"
    />

    <!-- 编辑 / 手动补记投递记录 -->
    <JobApplicationDialog
      v-model="editDialogVisible"
      :platforms="platforms"
      :resumes="resumes"
      :editing="editingApp"
      :preset="preset"
      @saved="onSaved"
    />
  </div>
</template>

<script setup lang="ts">
/**
 * 个人简历投递工作台（重构版）：
 * - 就业平台：单排横向滚动卡片，点击在弹窗内展示热榜岗位并选简历投递，不跳转外部平台；
 * - 页签：智能投递 / 我的投递 / 兼职热榜（支持搜索接单）；
 * - 招考公告不再占用简历页签，独立为「招考公告 · 每日热榜」放在简历板块下方（或移动端子页下方）。
 */
import { computed, onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { ArrowDown, ArrowLeft, ArrowRight, HotWater, OfficeBuilding, Promotion } from '@element-plus/icons-vue'
import StuButton from '@/components/student/ui/StuButton.vue'
import StuStat from '@/components/student/ui/StuStat.vue'
import JobApplicationDialog from '@/components/career/JobApplicationDialog.vue'
import CareerHunterPanel from '@/components/career/CareerHunterPanel.vue'
import CareerHotJobsDialog from '@/components/career/CareerHotJobsDialog.vue'
import HotRankBoard from '@/components/career/HotRankBoard.vue'
import { useResponsive } from '@/composables/useResponsive'
import type { Resume } from '@/api/portfolio'
import {
  deleteJobApplication,
  getCareerPlatforms,
  getMyApplications,
  getMyApplicationStats,
  updateJobApplication,
  type ApplicationStats,
  type ApplicationStatus,
  type CareerTab,
  type HotRankItem,
  type JobApplication,
  type JobApplicationPayload,
  type JobPlatform,
} from '@/api/career'

const props = withDefaults(defineProps<{
  modelValue?: CareerTab
  resumes?: Resume[]
}>(), {
  modelValue: 'hunter',
  resumes: () => [],
})

const emit = defineEmits<{
  (e: 'update:modelValue', v: CareerTab): void
  (e: 'need-resume'): void
}>()

const { isMobile } = useResponsive()
const tab = computed({
  get: () => props.modelValue,
  set: (v: CareerTab) => emit('update:modelValue', v),
})

const platforms = ref<JobPlatform[]>([])
const applications = ref<JobApplication[]>([])
const stats = ref<ApplicationStats | null>(null)
const railRef = ref<HTMLElement | null>(null)
const platformSectionRef = ref<HTMLElement | null>(null)

const hotDialogVisible = ref(false)
const hotDialogPlatformId = ref<number | null>(null)
const hotDialogType = ref<'all' | 'career' | 'gig'>('all')
const hotDialogQuery = ref('')
const hotDialogFocusJob = ref<HotRankItem | null>(null)
const hotDialogTitle = ref('')

const editDialogVisible = ref(false)
const editingApp = ref<JobApplication | null>(null)
const preset = ref<Partial<JobApplicationPayload> | null>(null)

const statusOptions: { value: ApplicationStatus; label: string }[] = [
  { value: 'todo', label: '待投递' },
  { value: 'applied', label: '已投递' },
  { value: 'viewed', label: '已查看' },
  { value: 'interview', label: '面试中' },
  { value: 'offer', label: '已录用' },
  { value: 'rejected', label: '未通过' },
  { value: 'archived', label: '已归档' },
]

const tabList = computed(() => [
  { key: 'hunter' as CareerTab, label: '智能投递', count: 0 },
  { key: 'applications' as CareerTab, label: '我的投递', count: applications.value.length },
  { key: 'gig' as CareerTab, label: '兼职热榜', count: 0 },
])

function scrollRail(dir: number) {
  const el = railRef.value
  if (!el) return
  el.scrollBy({ left: dir * Math.max(280, Math.round(el.clientWidth * 0.7)), behavior: 'smooth' })
}

function scrollPlatformSection() {
  platformSectionRef.value?.scrollIntoView({ behavior: 'smooth', block: 'start' })
}

function openHotDialog(focusJob?: HotRankItem | null) {
  hotDialogFocusJob.value = focusJob || null
  hotDialogPlatformId.value = null
  hotDialogType.value = 'all'
  hotDialogQuery.value = ''
  hotDialogTitle.value = '每日热榜岗位 · 选简历直接投递'
  hotDialogVisible.value = true
}

function openPlatformJobs(p: JobPlatform) {
  hotDialogFocusJob.value = null
  hotDialogPlatformId.value = p.id
  hotDialogType.value = p.category === 'gig' ? 'gig' : 'all'
  hotDialogQuery.value = ''
  hotDialogTitle.value = `${p.name} · 热榜岗位选简历投递`
  hotDialogVisible.value = true
}

function onHunterChanged() {
  void loadApplications()
}

function onHotApplied() {
  void loadApplications()
}

function onNeedResume() {
  hotDialogVisible.value = false
  emit('need-resume')
}

const platformSummary = computed(() => {
  const list = stats.value?.by_platform || []
  if (!list.length) return '在热榜或就业平台中选中岗位，即可在弹窗中完成简历投递'
  return list.slice(0, 4).map((p) => `${p.platform_name} ${p.count}`).join(' · ')
})

function statusLabel(s: string) {
  return statusOptions.find((x) => x.value === s)?.label || s
}

function categoryLabel(c: string) {
  return { comprehensive: '综合招聘', soe: '央国企', campus: '就业服务', gig: '兼职外包' }[c] || c
}

function formatTime(t: string | null) {
  if (!t) return '—'
  return t.replace('T', ' ').slice(0, 16)
}

// ==================== 数据加载 ====================

async function loadPlatforms() {
  try {
    platforms.value = await getCareerPlatforms()
  } catch (e) {
    console.error(e)
  }
}

async function loadApplications() {
  try {
    const [apps, s] = await Promise.all([getMyApplications(), getMyApplicationStats()])
    applications.value = apps
    stats.value = s
  } catch (e) {
    console.error(e)
  }
}

onMounted(async () => {
  await Promise.all([loadPlatforms(), loadApplications()])
})

// ==================== 投递操作 ====================

function openManualCreate(p?: Partial<JobApplicationPayload>) {
  editingApp.value = null
  preset.value = p || null
  editDialogVisible.value = true
}

/** 阶段五：智能体接管 UI 的投递预填 —— 直接打开热榜岗位弹窗，支持按关键词/平台预填 */
async function openCreateByPrefill(payload: {
  job_title?: string
  platform_name?: string
  company?: string
  city?: string
  note?: string
}) {
  if (!platforms.value.length) {
    try { await loadPlatforms() } catch { /* ignore */ }
  }
  let platformId: number | null = null
  const name = (payload.platform_name || '').trim().toLowerCase()
  if (name) {
    const hit = platforms.value.find((p) => p.name.toLowerCase().includes(name) || name.includes(p.name.toLowerCase()))
    platformId = hit?.id ?? null
  }
  hotDialogFocusJob.value = null
  hotDialogPlatformId.value = platformId
  hotDialogType.value = 'all'
  hotDialogQuery.value = payload.job_title || ''
  hotDialogTitle.value = '智能预填 · 热榜岗位选简历投递'
  hotDialogVisible.value = true
}

function openEdit(a: JobApplication) {
  editingApp.value = a
  preset.value = null
  editDialogVisible.value = true
}

function onSaved(app: JobApplication) {
  const idx = applications.value.findIndex((x) => x.id === app.id)
  if (idx >= 0) applications.value.splice(idx, 1, app)
  else applications.value.unshift(app)
  void loadApplications()
  tab.value = 'applications'
}

async function onStatusCommand(a: JobApplication, cmd: string | number | object) {
  const status = String(cmd) as ApplicationStatus
  if (status === a.status) return
  try {
    const updated = await updateJobApplication(a.id, { status })
    const idx = applications.value.findIndex((x) => x.id === a.id)
    if (idx >= 0) applications.value.splice(idx, 1, updated)
    void loadApplications()
    ElMessage.success(`状态已更新为「${statusLabel(status)}」`)
  } catch (e) {
    console.error(e)
  }
}

async function removeApplication(a: JobApplication) {
  try {
    await ElMessageBox.confirm(`确定删除「${a.job_title}」的投递记录吗？`, '删除确认', { type: 'warning' })
  } catch {
    return
  }
  try {
    await deleteJobApplication(a.id)
    applications.value = applications.value.filter((x) => x.id !== a.id)
    void loadApplications()
    ElMessage.success('已删除')
  } catch (e) {
    console.error(e)
  }
}

defineExpose({ reload: async () => { await Promise.all([loadPlatforms(), loadApplications()]) }, openCreateByPrefill, scrollPlatformSection, openHotDialog })
</script>

<style scoped>
.career-workspace {
  display: flex;
  flex-direction: column;
  gap: 14px;
  min-width: 0;
}

/* 概览统计 */
.cw-stats {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
}
.career-workspace.is-mobile .cw-stats { grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 10px; }

/* 就业平台：一排横向滚动 */
.cw-platform-section {
  padding: 14px 16px 15px;
  border-radius: 16px;
  background: linear-gradient(120deg, #f5f7ff 0%, #ffffff 65%);
  border: 1px solid #e6ebff;
}
html.dark .cw-platform-section { background: linear-gradient(120deg, #1c2233 0%, #1a1d23 70%); border-color: #2a334a; }

.cw-pf-head { display: flex; align-items: center; justify-content: space-between; gap: 12px; margin-bottom: 12px; }
.cw-pf-head-left { display: flex; align-items: center; gap: 10px; min-width: 0; }
.cw-pf-title-icon {
  flex: none; width: 34px; height: 34px; border-radius: 10px;
  display: inline-flex; align-items: center; justify-content: center;
  color: #4f46e5; background: #eef2ff;
}
html.dark .cw-pf-title-icon { background: #242e4f; color: #a5b4fc; }
.cw-pf-title-row { display: flex; align-items: center; gap: 7px; }
.cw-pf-title-row h3 { margin: 0; font-size: 14.5px; font-weight: 700; color: #111827; }
html.dark .cw-pf-title-row h3 { color: #e8e8ea; }
.cw-pf-count { font-size: 11px; color: #4f46e5; background: rgba(79, 70, 229, .1); padding: 1px 7px; border-radius: 999px; }
.cw-pf-head-left p { margin: 3px 0 0; font-size: 12px; color: #6b7280; }

.cw-pf-head-ops { display: flex; align-items: center; gap: 6px; flex: none; }
.cw-rail-btn {
  width: 28px; height: 28px; border-radius: 8px; cursor: pointer;
  display: inline-flex; align-items: center; justify-content: center;
  border: 1px solid #e5e7eb; background: #fff; color: #4b5563;
}
.cw-rail-btn:hover { border-color: #93c5fd; color: #2563eb; }
.cw-hot-entry {
  display: inline-flex; align-items: center; gap: 4px; margin-left: 4px;
  border: none; cursor: pointer; border-radius: 8px; padding: 6px 11px;
  font-size: 12px; font-weight: 600; color: #fff;
  background: linear-gradient(135deg, #ff6b3d, #e11d48);
}

.cw-platform-rail {
  display: flex; flex-wrap: nowrap; gap: 10px;
  overflow-x: auto; overflow-y: hidden;
  padding-bottom: 6px;
  scroll-behavior: smooth;
  scrollbar-width: thin;
}
.cw-platform-rail::-webkit-scrollbar { height: 5px; }
.cw-platform-rail::-webkit-scrollbar-thumb { background: #d6deef; border-radius: 999px; }
html.dark .cw-platform-rail::-webkit-scrollbar-thumb { background: #3b4256; }

.cw-platform-card {
  flex: 0 0 178px;
  width: 178px;
  display: flex; flex-direction: column; gap: 8px;
  padding: 12px 13px;
  border-radius: 13px;
  border: 1px solid #e9edf6;
  background: #fff;
  cursor: pointer;
  transition: transform .16s, box-shadow .16s, border-color .16s;
}
.cw-platform-card:hover { transform: translateY(-2px); border-color: #8ea9ff; box-shadow: 0 8px 18px rgba(77, 107, 254, .12); }
.cw-pf-top { display: flex; align-items: center; justify-content: space-between; gap: 6px; }
.cw-pf-avatar {
  width: 30px; height: 30px; border-radius: 9px;
  display: inline-flex; align-items: center; justify-content: center;
  font-size: 14px; font-weight: 700; color: #fff;
  background: linear-gradient(135deg, #4d6bfe, #6a5cff);
}
.cw-platform-card.tone-1 .cw-pf-avatar { background: linear-gradient(135deg, #0ea5e9, #2563eb); }
.cw-platform-card.tone-2 .cw-pf-avatar { background: linear-gradient(135deg, #ef4444, #dc2626); }
.cw-platform-card.tone-3 .cw-pf-avatar { background: linear-gradient(135deg, #10b981, #059669); }
.cw-platform-card.tone-4 .cw-pf-avatar { background: linear-gradient(135deg, #f59e0b, #d97706); }

.cw-pf-badge { font-size: 10.5px; padding: 1px 7px; border-radius: 6px; background: #eef2ff; color: #4f46e5; }
.cw-pf-badge.is-soe { background: #fdecec; color: #dc2626; }
.cw-pf-badge.is-campus { background: #e7f8ef; color: #16a34a; }
.cw-pf-badge.is-gig { background: #fff4e5; color: #d97706; }
.cw-pf-name {
  font-size: 13.5px; font-weight: 600; color: #111827;
  overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
}
html.dark .cw-pf-name { color: #e5e7eb; }
.cw-pf-foot { display: flex; align-items: center; justify-content: space-between; font-size: 11px; color: #6b7280; }
.cw-pf-foot em { font-style: normal; color: #4d6bfe; font-weight: 600; }

/* 主频道页签 */
.cw-tabs {
  display: flex; align-items: center; gap: 8px; flex-wrap: wrap;
}
.cw-tab {
  flex-shrink: 0;
  display: inline-flex; align-items: center; gap: 5px;
  padding: 7px 16px; border-radius: 999px;
  border: 1px solid var(--stu-border, #e9ebee);
  background: var(--stu-surface, #fff);
  color: var(--stu-ink-2, #374151);
  font-size: 13px; cursor: pointer;
  transition: background .16s, color .16s, border-color .16s;
}
.cw-tab em { font-style: normal; font-size: 11px; padding: 0 6px; border-radius: 999px; background: rgba(0, 0, 0, .06); color: inherit; }
.cw-tab.on { border-color: var(--stu-ink, #111318); background: var(--stu-ink, #111318); color: #fff; font-weight: 600; }
.cw-tab.on em { background: rgba(255, 255, 255, .25); }
.cw-tab.is-hunter { background: #eef2ff; border-color: #d7e0ff; color: #3d56d6; }
.cw-tab.is-gig { background: #eff8ff; border-color: #d3ebff; color: #0284c7; }
.cw-tab.on.is-hunter, .cw-tab.on.is-gig { background: linear-gradient(135deg, #4d6bfe, #6a5cff); color: #fff; border-color: transparent; }
.cw-tabs-note { margin-left: auto; font-size: 11.5px; color: #9ca3af; }
.career-workspace.is-mobile .cw-tabs-note { display: none; }

.cw-panel { min-width: 0; }
.cw-panel-gig { border: 1px solid #e8f1fc; border-radius: 18px; overflow: hidden; }
html.dark .cw-panel-gig { border-color: #233549; }
.cw-panel-head { display: flex; align-items: center; justify-content: space-between; gap: 10px; margin-bottom: 12px; flex-wrap: wrap; }
.cw-panel-head h3 { margin: 0 0 3px; font-size: 15px; color: var(--stu-ink, #111318); }
.cw-panel-head p { margin: 0; font-size: 12px; color: var(--stu-muted, #6b7280); }
.cw-panel-ops { display: flex; gap: 8px; }

.cw-empty {
  text-align: center; padding: 28px 20px; border-radius: 14px;
  border: 1px dashed var(--stu-border, #e9ebee); background: var(--stu-surface, #fff);
  color: var(--stu-muted, #6b7280); font-size: 13px;
}
.cw-empty p { margin: 0 0 6px; }
.cw-empty-sub { font-size: 12px; color: var(--stu-subtle, #9aa0a6); margin-bottom: 14px !important; }

.cw-app-list { display: grid; grid-template-columns: repeat(auto-fill, minmax(320px, 1fr)); gap: 12px; }
.career-workspace.is-mobile .cw-app-list { grid-template-columns: 1fr; }
.cw-app-card {
  background: var(--stu-surface, #fff); border: 1px solid var(--stu-border, #e9ebee);
  border-radius: 12px; padding: 12px 14px; box-shadow: var(--stu-shadow-sm, 0 1px 2px rgba(17, 19, 24, .04));
}
.cw-app-top { display: flex; align-items: center; justify-content: space-between; gap: 10px; }
.cw-app-title { display: flex; align-items: center; gap: 8px; min-width: 0; }
.cw-app-title b { font-size: 14px; color: var(--stu-ink, #111318); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.cw-app-tag { flex-shrink: 0; font-size: 11px; padding: 1px 8px; border-radius: 999px; background: #eef2ff; color: #4f46e5; }
.cw-status { flex-shrink: 0; display: inline-flex; align-items: center; gap: 3px; font-size: 12px; padding: 3px 10px; border-radius: 999px; cursor: pointer; background: #f1f3f8; color: #5a6478; }
.cw-status.is-applied, .cw-status.is-viewed { background: #e8f3ff; color: #2f7ae5; }
.cw-status.is-interview { background: #fff4e5; color: #d97706; }
.cw-status.is-offer { background: #e7f8ef; color: #16a34a; }
.cw-status.is-rejected { background: #fdecec; color: #dc2626; }
.cw-app-meta { display: flex; flex-wrap: wrap; gap: 4px 12px; margin-top: 6px; font-size: 12px; color: var(--stu-subtle, #909399); }
.cw-app-note { margin: 6px 0 0; font-size: 12px; color: var(--stu-muted, #6b7280); line-height: 1.5; display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; }
.cw-app-acts { display: flex; gap: 14px; margin-top: 8px; }
.cw-app-acts button { background: none; border: none; padding: 0; font-size: 12px; color: var(--stu-primary, #5b8def); cursor: pointer; }
.cw-app-acts button.is-danger { color: #dc2626; }

html.dark .cw-tab { background: transparent; border-color: transparent; color: #a0a0a8; }
html.dark .cw-tab.is-hunter { background: #1f2747; color: #9db1ff; }
html.dark .cw-tab.is-gig { background: #1a2a3a; color: #7cc4ff; }
html.dark .cw-tab:hover:not(.on) { background: #23272f; color: #e8e8ea; }
html.dark .cw-tab.on, html.dark .cw-tab.on.is-hunter, html.dark .cw-tab.on.is-gig { background: linear-gradient(135deg, #4d6bfe, #6a5cff); color: #fff; }
html.dark .cw-platform-card { background: #1f242f; border-color: #2c3240; }
html.dark .cw-pf-badge { background: #252b40; color: #a5b4fc; }
html.dark .cw-pf-badge.is-soe { background: #3a2228; color: #fca5a5; }
html.dark .cw-pf-badge.is-campus { background: #1d3528; color: #86efac; }
html.dark .cw-pf-badge.is-gig { background: #3b2d1c; color: #fcd34d; }
html.dark .cw-rail-btn { background: #23272f; border-color: #333a47; color: #c0c4cc; }
html.dark .cw-app-card, html.dark .cw-empty { background: #1a1d23; border-color: #2a2e36; box-shadow: none; }
html.dark .cw-app-tag { background: #23263a; color: #a5b4fc; }
html.dark .cw-status { background: #23272f; color: #c0c4cc; }
</style>
