<template>
  <el-dialog
    v-model="visible"
    width="860px"
    append-to-body
    destroy-on-close
    class="hot-apply-dialog"
    :class="{ 'is-mobile': isMobile }"
  >
    <template #header>
      <div class="had-head">
        <span class="had-head-icon"><el-icon :size="20"><Promotion /></el-icon></span>
        <div>
          <h3>{{ titleText }}</h3>
          <p>当前热榜岗位集中展示 · 选择简历一键投递 · 全程站内完成不跳转平台</p>
        </div>
      </div>
    </template>

    <div class="had-body">
      <!-- 简历选择条：置顶且默认选中当前简历 -->
      <div class="had-resume-bar" :class="{ 'is-warn': !resumes.length }">
        <div class="had-resume-label">
          <el-icon :size="20"><Document /></el-icon>
          <div>
            <b>{{ resumes.length ? '选择投递简历' : '还没有可用简历' }}</b>
            <span>{{ resumes.length ? '以下岗位将统一使用这份简历投递' : '请先生成个人简历后再投递岗位' }}</span>
          </div>
        </div>
        <template v-if="resumes.length">
          <el-select v-model="resumeFilename" class="had-resume-select" placeholder="选择简历">
            <el-option
              v-for="r in resumes"
              :key="r.id"
              :label="r.is_current ? `${r.filename}（当前默认）` : r.filename"
              :value="r.filename"
            />
          </el-select>
        </template>
        <button v-else type="button" class="had-make-btn" @click="emit('needResume')">去生成简历</button>
      </div>

      <!-- 类型页签 + 搜索 -->
      <div class="had-toolbar">
        <div class="had-seg" role="tablist">
          <button type="button" :class="{ on: typeFilter === 'all' }" @click="setType('all')">全部热榜</button>
          <button type="button" :class="{ on: typeFilter === 'career' }" @click="setType('career')">招考热榜</button>
          <button type="button" :class="{ on: typeFilter === 'gig' }" @click="setType('gig')">兼职热榜</button>
        </div>
        <el-input
          v-model="search"
          clearable
          placeholder="搜索岗位名称、单位、技能…"
          class="had-search"
          :prefix-icon="Search"
        />
      </div>

      <!-- 平台筛选胶囊：一排横向滚动 -->
      <div ref="chipsRef" class="had-chips">
        <button
          type="button"
          class="had-chip"
          :class="{ on: platformFilter === 'all' }"
          @click="platformFilter = 'all'"
        >全部平台<i>{{ rawItems.length }}</i></button>
        <button
          v-for="pc in platformChips"
          :key="pc.id"
          type="button"
          class="had-chip"
          :class="{ on: platformFilter === pc.id }"
          @click="platformFilter = pc.id"
        >{{ pc.name }}<i>{{ pc.count }}</i></button>
      </div>

      <!-- 热榜岗位列表 -->
      <div v-loading="loading" class="had-list">
        <div v-if="!filteredItems.length && !loading" class="had-empty">
          <p>没有找到匹配的热榜岗位</p>
          <span>试试更换搜索关键词，或切回「全部热榜 / 全部平台」</span>
          <button type="button" class="had-reset" @click="resetFilters">重置筛选条件</button>
        </div>
        <article
          v-for="j in filteredItems"
          :key="j.job_key"
          :data-job-key="j.job_key"
          class="had-job"
          :class="{ 'is-focus': focusKey === j.job_key, 'is-applied': isApplied(j) }"
        >
          <span class="had-rank" :class="rankClass(j.rank)">{{ j.rank }}</span>
          <div class="had-job-main">
            <div class="had-job-title-row">
              <span v-if="j.hot_badge" class="had-badge">{{ j.hot_badge }}</span>
              <b :title="j.title">{{ j.title }}</b>
              <span v-if="j.is_curated" class="had-pick">精选</span>
            </div>
            <div class="had-job-meta">
              <span class="had-company">{{ j.company || j.platform_name }}</span>
              <span v-if="j.city" class="had-city">{{ j.city }}</span>
              <span v-if="j.salary" class="had-salary">{{ j.salary }}</span>
            </div>
            <div v-if="j.tags.length" class="had-tags">
              <span v-for="t in j.tags.slice(0, 4)" :key="t">{{ t }}</span>
            </div>
          </div>
          <div class="had-job-act">
            <span class="had-heat"><el-icon :size="13"><HotWater /></el-icon>{{ j.hot_score }} 热度</span>
            <button
              v-if="!isApplied(j)"
              type="button"
              class="had-apply-btn"
              :disabled="!!savingKey"
              @click="applyJob(j)"
            >
              {{ savingKey === j.job_key ? '投递中…' : '立即投递' }}
            </button>
            <span v-else class="had-applied-pill"><el-icon><CircleCheck /></el-icon>已投递</span>
          </div>
        </article>
      </div>
    </div>

    <template #footer>
      <div class="had-footer">
        <span class="had-footer-tip">
          {{ resumeFilename ? `当前使用简历：${resumeFilename}` : '请先选择简历' }} · 已投递 {{ appliedCount }} 个热榜岗位
        </span>
        <div class="had-footer-btns">
          <el-button @click="visible = false">关闭弹窗</el-button>
          <el-button type="primary" plain @click="handleViewApplications">查看我的投递</el-button>
        </div>
      </div>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
/**
 * 热榜岗位投递弹窗（站内投递闭环）：
 * - 展示当前热榜岗位（支持全部 / 招考 / 兼职类型切换、平台胶囊筛选、关键词搜索）；
 * - 顶部选择简历（默认当前简历），点击「立即投递」直接写入 job_applications（status=applied），不打开外部平台。
 */
import { computed, nextTick, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { CircleCheck, Document, HotWater, Promotion, Search } from '@element-plus/icons-vue'
import { useResponsive } from '@/composables/useResponsive'
import type { Resume } from '@/api/portfolio'
import {
  createJobApplication,
  getCareerHotRank,
  getCareerPlatforms,
  getMyApplications,
  type HotRankItem,
  type HotRankType,
  type JobApplication,
  type JobPlatform,
} from '@/api/career'

const props = withDefaults(defineProps<{
  modelValue: boolean
  platforms?: JobPlatform[]
  resumes?: Resume[]
  initialType?: HotRankType
  initialPlatformId?: number | null
  initialQuery?: string
  focusJob?: HotRankItem | null
  title?: string
}>(), {
  platforms: () => [],
  resumes: () => [],
  initialType: 'all',
  initialPlatformId: null,
  initialQuery: '',
  focusJob: null,
  title: '',
})

const emit = defineEmits<{
  (e: 'update:modelValue', v: boolean): void
  (e: 'applied', app: JobApplication): void
  (e: 'view-applications'): void
  (e: 'needResume'): void
}>()

const { isMobile } = useResponsive()
const visible = computed({
  get: () => props.modelValue,
  set: (v) => emit('update:modelValue', v),
})

const titleText = computed(() => props.title || '热榜岗位 · 选简历直接投递')
const typeFilter = ref<HotRankType>('all')
const platformFilter = ref<number | 'all'>('all')
const search = ref('')
const rawItems = ref<HotRankItem[]>([])
const loading = ref(false)
const resumeFilename = ref('')
const savingKey = ref('')
const appliedKeys = ref<Set<string>>(new Set())
const localPlatforms = ref<JobPlatform[]>([])
const focusKey = ref('')
const chipsRef = ref<HTMLElement | null>(null)

const platformList = computed(() => (props.platforms.length ? props.platforms : localPlatforms.value))

const platformChips = computed(() => {
  const counts = new Map<number, number>()
  for (const j of rawItems.value) {
    if (j.platform_id) counts.set(j.platform_id, (counts.get(j.platform_id) || 0) + 1)
  }
  return platformList.value
    .filter((p) => counts.has(p.id))
    .map((p) => ({ id: p.id, name: p.name, count: counts.get(p.id) || 0 }))
    .sort((a, b) => b.count - a.count)
})

const filteredItems = computed(() => {
  const kw = search.value.trim().toLowerCase()
  return rawItems.value.filter((j) => {
    if (platformFilter.value !== 'all' && j.platform_id !== platformFilter.value) return false
    if (!kw) return true
    const hay = `${j.title} ${j.company} ${j.city} ${j.salary} ${j.tags.join(' ')} ${j.summary} ${j.platform_name}`.toLowerCase()
    return kw.includes(' ') ? kw.split(/\s+/).every((w) => hay.includes(w)) : hay.includes(kw)
  })
})

const appliedCount = computed(() => rawItems.value.filter((j) => isApplied(j)).length)

function rankClass(rank: number) {
  return rank <= 3 ? `is-top r${rank}` : ''
}

function isApplied(j: HotRankItem) {
  return appliedKeys.value.has(j.job_key)
}

function markApplied(j: HotRankItem) {
  const next = new Set(appliedKeys.value)
  next.add(j.job_key)
  if (j.notice_id) next.add(`notice:${j.notice_id}`)
  appliedKeys.value = next
}

function pickDefaultResume() {
  const list = props.resumes || []
  const current = list.find((r) => !!r.is_current) || list[0]
  if (!resumeFilename.value || !list.some((r) => r.filename === resumeFilename.value)) {
    resumeFilename.value = current?.filename || ''
  }
}

async function loadHot() {
  loading.value = true
  try {
    const res = await getCareerHotRank({ type: typeFilter.value, limit: 80 })
    rawItems.value = res.items || []
    if (focusKey.value) {
      await nextTick()
      document.querySelector(`.hot-apply-dialog .had-job[data-job-key="${focusKey.value}"]`)
        ?.scrollIntoView({ behavior: 'smooth', block: 'center' })
    }
    await nextTick()
    chipsRef.value?.querySelector('.had-chip.on')?.scrollIntoView({ behavior: 'smooth', block: 'nearest', inline: 'center' })
  } catch (e) {
    console.error(e)
    ElMessage.error('热榜岗位加载失败，请稍后重试')
  } finally {
    loading.value = false
  }
}

async function loadBase() {
  pickDefaultResume()
  try {
    const tasks: Promise<unknown>[] = []
    if (!props.platforms.length && !localPlatforms.value.length) {
      tasks.push(getCareerPlatforms().then((p) => { localPlatforms.value = p }))
    }
    tasks.push(getMyApplications().then((apps) => {
      const s = new Set<string>()
      for (const a of apps) {
        if (a.status === 'todo') continue
        if (a.job_key) s.add(a.job_key)
        if (a.notice_id) s.add(`notice:${a.notice_id}`)
      }
      // 统一将 notice:xx 展开为岗位 job_key
      appliedKeys.value = s
      for (const j of rawItems.value) {
        if ((j.notice_id && s.has(`notice:${j.notice_id}`))) {
          s.add(j.job_key)
        }
      }
    }))
    await Promise.all(tasks)
  } catch (e) {
    console.error(e)
  }
}

let searchTimer: number | null = null
watch(search, () => {
  if (!props.modelValue) return
  // 本地即时过滤，输入停顿后再同步服务端排序加分
  if (searchTimer) window.clearTimeout(searchTimer)
  searchTimer = window.setTimeout(() => { void loadHot() }, 420)
})

watch(() => props.modelValue, (open) => {
  if (!open) {
    if (searchTimer) window.clearTimeout(searchTimer)
    return
  }
  const fj = props.focusJob
  typeFilter.value = props.initialType || (fj ? (fj.source_type === 'gig' ? 'gig' : 'career') : 'all')
  platformFilter.value = props.initialPlatformId ?? 'all'
  search.value = props.initialQuery || ''
  focusKey.value = fj?.job_key || ''
  void loadHot().then(() => {
    // 将 focusJob 放到最上方便于确认
    if (fj && !rawItems.value.some((x) => x.job_key === fj.job_key)) {
      rawItems.value.unshift(fj)
    }
  })
  void loadBase()
})

function setType(t: HotRankType) {
  if (typeFilter.value === t) return
  typeFilter.value = t
  if (platformFilter.value !== 'all' && !rawItems.value.some((j) => j.platform_id === platformFilter.value)) {
    // 保留筛选但提示由空状态兜底
  }
  void loadHot()
}

function resetFilters() {
  search.value = ''
  platformFilter.value = 'all'
  if (typeFilter.value !== 'all') setType('all')
  else void loadHot()
}

async function applyJob(j: HotRankItem) {
  if (!resumeFilename.value) {
    ElMessage.warning(resumesAvailable() ? '请先选择投递简历' : '请先生成一份个人简历')
    return
  }
  if (savingKey.value || isApplied(j)) return
  savingKey.value = j.job_key
  try {
    const app = await createJobApplication({
      platform_id: j.platform_id || undefined,
      platform_name: j.platform_id ? undefined : j.platform_name,
      job_title: j.title.slice(0, 120),
      company: j.company || undefined,
      city: j.city || undefined,
      job_key: j.job_key,
      status: 'applied',
      source: j.source_type === 'gig' ? 'gig' : 'notice',
      notice_id: j.notice_id ?? undefined,
      resume_filename: resumeFilename.value,
      note: `热榜岗位投递 · 热度 ${j.hot_score}${j.salary ? ` · ${j.salary}` : ''}`,
    })
    markApplied(j)
    ElMessage.success(`已用简历「${resumeFilename.value}」投递：${j.title.slice(0, 22)}`)
    emit('applied', app)
  } catch (e) {
    console.error(e)
  } finally {
    savingKey.value = ''
  }
}

function resumesAvailable() {
  return (props.resumes || []).length > 0
}

function handleViewApplications() {
  visible.value = false
  emit('view-applications')
}
</script>

<style scoped>
.had-head { display: flex; align-items: center; gap: 12px; }
.had-head-icon {
  flex: none; width: 42px; height: 42px; border-radius: 12px;
  display: inline-flex; align-items: center; justify-content: center;
  color: #fff; background: linear-gradient(135deg, #ff6b3d, #f43f5e);
  box-shadow: 0 6px 16px rgba(244, 63, 94, .24);
}
.had-head h3 { margin: 0; font-size: 17px; font-weight: 700; color: var(--el-text-color-primary); }
.had-head p { margin: 4px 0 0; font-size: 12px; color: var(--el-text-color-secondary); }

.had-body {
  display: flex; flex-direction: column; gap: 10px;
  height: calc(84vh - 185px); max-height: 640px;
}
.had-body > :not(.had-list) { flex-shrink: 0; }

.had-resume-bar {
  display: flex; align-items: center; justify-content: space-between; gap: 14px;
  padding: 12px 14px; border-radius: 12px;
  background: linear-gradient(100deg, #eef4ff, #f5f3ff);
  border: 1px solid #dbe6ff;
}
.had-resume-bar.is-warn { background: #fff7ed; border-color: #fed7aa; }
.had-resume-label { display: flex; align-items: center; gap: 10px; color: #3b62d8; min-width: 0; }
.had-resume-label b { display: block; font-size: 13.5px; color: #1e293b; }
.had-resume-label span { display: block; font-size: 11.5px; color: #64748b; margin-top: 2px; }
.had-resume-select { width: 330px; flex: none; }
.had-make-btn {
  flex: none; border: none; cursor: pointer; border-radius: 9px;
  padding: 8px 16px; font-size: 13px; font-weight: 600; color: #fff;
  background: linear-gradient(135deg, #4d6bfe, #6a5cff);
}

.had-toolbar { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.had-seg { display: inline-flex; background: #f2f4f8; border-radius: 10px; padding: 3px; gap: 2px; }
.had-seg button {
  border: none; background: transparent; cursor: pointer;
  padding: 6px 14px; border-radius: 8px; font-size: 12.5px; color: #4b5563;
}
.had-seg button.on { background: #fff; color: #2563eb; font-weight: 600; box-shadow: 0 1px 4px rgba(0, 0, 0, .08); }
.had-search { width: 270px; }

.had-chips {
  display: flex; gap: 8px; overflow-x: auto; padding-bottom: 3px;
  scrollbar-width: none; flex-wrap: nowrap;
}
.had-chips::-webkit-scrollbar { display: none; }
.had-chip {
  flex: none; display: inline-flex; align-items: center; gap: 5px;
  border: 1px solid #e5e7eb; background: #fff; color: #374151;
  padding: 5px 11px; border-radius: 999px; font-size: 12px; cursor: pointer;
}
.had-chip i { font-style: normal; font-size: 11px; color: #9ca3af; }
.had-chip.on { background: #eef4ff; border-color: #93b4ff; color: #2563eb; font-weight: 600; }
.had-chip.on i { color: #2563eb; }

.had-list {
  flex: 1; min-height: 0; overflow-y: auto; display: flex; flex-direction: column; gap: 8px;
  padding-right: 4px;
}
.had-job {
  flex-shrink: 0;
  display: flex; align-items: center; gap: 12px;
  padding: 11px 12px; border-radius: 12px;
  border: 1px solid #eef0f4; background: #fff;
  transition: border-color .15s, box-shadow .15s;
}
.had-job:hover { border-color: #bfd2ff; box-shadow: 0 4px 12px rgba(37, 99, 235, .06); }
.had-job.is-focus { border-color: #5b8def; background: #f7faff; box-shadow: 0 0 0 2px rgba(91, 141, 239, .14); }
.had-job.is-applied { background: #f8fbf9; border-color: #d7efe0; }

.had-rank {
  flex: 0 0 28px; width: 28px; min-width: 28px; height: 28px; border-radius: 8px;
  white-space: nowrap; overflow: hidden;
  display: inline-flex; align-items: center; justify-content: center;
  font-size: 13px; font-weight: 700; color: #6b7280; background: #f3f4f6;
}
.had-rank.is-top { color: #fff; }
.had-rank.r1 { background: linear-gradient(135deg, #f59e0b, #ef4444); }
.had-rank.r2 { background: linear-gradient(135deg, #64748b, #94a3b8); }
.had-rank.r3 { background: linear-gradient(135deg, #b45309, #d97706); }

.had-job-main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 5px; }
.had-job-title-row { display: flex; align-items: center; gap: 6px; min-width: 0; }
.had-job-title-row b {
  font-size: 13.5px; color: #111827; overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
}
.had-badge {
  flex: none; font-size: 10px; font-weight: 700; padding: 1px 5px; border-radius: 4px;
  color: #fff; background: linear-gradient(135deg, #ff6b3d, #ef4444);
}
.had-pick {
  flex: none; font-size: 10px; padding: 0 5px; border-radius: 4px;
  color: #6366f1; background: #eef2ff;
}
.had-job-meta { display: flex; flex-wrap: wrap; align-items: center; gap: 4px 10px; font-size: 12px; color: #6b7280; }
.had-company { font-weight: 500; color: #374151; max-width: 220px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.had-salary { color: #ea580c; font-weight: 600; }
.had-tags { display: flex; flex-wrap: wrap; gap: 5px; }
.had-tags span { font-size: 10.5px; padding: 1px 7px; border-radius: 5px; background: #f3f5f9; color: #5b6475; }

.had-job-act { flex: none; display: flex; flex-direction: column; align-items: flex-end; gap: 6px; }
.had-heat { display: inline-flex; align-items: center; gap: 3px; font-size: 11px; color: #f43f5e; font-variant-numeric: tabular-nums; }
.had-apply-btn {
  border: none; cursor: pointer; border-radius: 8px; padding: 7px 14px;
  font-size: 12.5px; font-weight: 600; color: #fff;
  background: linear-gradient(135deg, #4d6bfe, #6366f1);
  transition: opacity .15s, transform .15s;
}
.had-apply-btn:hover:not(:disabled) { transform: translateY(-1px); }
.had-apply-btn:disabled { opacity: .65; cursor: not-allowed; }
.had-applied-pill { display: inline-flex; align-items: center; gap: 4px; font-size: 12px; font-weight: 600; color: #16a34a; }

.had-empty { text-align: center; padding: 34px 16px; color: #6b7280; }
.had-empty p { margin: 0 0 6px; font-size: 14px; color: #374151; font-weight: 600; }
.had-empty span { font-size: 12px; }
.had-reset { margin-top: 12px; border: 1px solid #c7d7fe; background: #eef4ff; color: #2563eb; border-radius: 8px; padding: 6px 14px; cursor: pointer; font-size: 12px; }

.had-footer { display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap; }
.had-footer-tip { font-size: 11.5px; color: #6b7280; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; max-width: 420px; }

html.dark .had-resume-bar { background: #1b2233; border-color: #2c3a5e; }
html.dark .had-resume-label b { color: #e5e7eb; }
html.dark .had-seg { background: #1f2430; }
html.dark .had-seg button { color: #a1a1aa; }
html.dark .had-seg button.on { background: #2d3548; color: #93c5fd; }
html.dark .had-chip { background: #1a1d23; border-color: #2a2e36; color: #c0c4cc; }
html.dark .had-chip.on { background: #1e2b4a; border-color: #3b5bd9; color: #93c5fd; }
html.dark .had-job { background: #1a1d23; border-color: #2a2e36; }
html.dark .had-job.is-applied { background: #16251c; border-color: #234b33; }
html.dark .had-job.is-focus { background: #1c2540; border-color: #4d6bfe; }
html.dark .had-job-title-row b { color: #e5e7eb; }
html.dark .had-company { color: #d1d5db; }
html.dark .had-tags span { background: #262a34; color: #a1a1aa; }
html.dark .had-rank { background: #262a34; color: #a1a1aa; }
html.dark .had-rank.r1 { background: linear-gradient(135deg, #f59e0b, #ef4444); color: #fff; }
html.dark .had-rank.r2 { background: linear-gradient(135deg, #64748b, #94a3b8); color: #fff; }
html.dark .had-rank.r3 { background: linear-gradient(135deg, #b45309, #d97706); color: #fff; }

.hot-apply-dialog.is-mobile .had-head h3 { font-size: 15px; line-height: 1.4; }
.hot-apply-dialog.is-mobile .had-body { height: calc(84dvh - 180px); max-height: none; overflow: hidden; }
.hot-apply-dialog.is-mobile .had-resume-bar { flex-direction: column; align-items: stretch; padding: 9px 11px; gap: 8px; }
.hot-apply-dialog.is-mobile .had-resume-select { width: 100%; }
.hot-apply-dialog.is-mobile .had-toolbar { flex-direction: column; align-items: stretch; gap: 8px; }
.hot-apply-dialog.is-mobile .had-search { width: 100%; }
.hot-apply-dialog.is-mobile .had-seg { align-self: flex-start; }
.hot-apply-dialog.is-mobile .had-list { max-height: none; min-height: 0; overflow-y: auto; }
.hot-apply-dialog.is-mobile .had-job { gap: 8px; padding: 10px; flex-shrink: 0; }
.hot-apply-dialog.is-mobile .had-heat { display: none; }
.hot-apply-dialog.is-mobile .had-footer-tip { max-width: 100%; white-space: normal; }
.hot-apply-dialog.is-mobile .had-footer-btns { width: 100%; display: flex; justify-content: flex-end; }
</style>

<style>
.hot-apply-dialog { max-width: calc(100vw - 24px); max-height: 84vh; max-height: 84dvh; }
.hot-apply-dialog .el-dialog__body { overflow: hidden !important; }
@media (max-width: 767px) {
  .hot-apply-dialog { --el-dialog-width: 94vw !important; max-height: 84dvh !important; }
}
</style>
