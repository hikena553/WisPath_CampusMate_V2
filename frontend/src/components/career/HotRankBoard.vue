<template>
  <section class="hrb-board" :class="[`is-${type}`, { 'is-embedded': embedded, 'is-mobile': isMobile }]">
    <!-- 榜单头部横幅 -->
    <div class="hrb-banner">
      <div class="hrb-banner-left">
        <span class="hrb-icon">
          <el-icon :size="22"><HotWater v-if="type === 'career'" /><Briefcase v-else /></el-icon>
        </span>
        <div>
          <div class="hrb-title-row">
            <h3>{{ boardTitle }}</h3>
            <span class="hrb-live">{{ type === 'career' ? '每日更新' : '实时接单榜' }}</span>
            <span class="hrb-date">{{ dateText }}</span>
          </div>
          <p>{{ type === 'career' ? '招考公告集中成榜，榜内选岗后在弹窗中选简历直接投递' : '搜索岗位、技能或方向，找到想接的单，选简历在弹窗里直接投递' }}</p>
        </div>
      </div>
      <div class="hrb-banner-ops">
        <button type="button" class="hrb-ghost-btn" :disabled="loading" @click="load">
          <el-icon :size="14"><Refresh /></el-icon>刷新
        </button>
        <button type="button" class="hrb-primary-btn" @click="openDialog(null)">
          <el-icon :size="14"><Promotion /></el-icon>弹窗选岗投递
        </button>
      </div>
    </div>

    <!-- 搜索与热词 -->
    <div class="hrb-tools">
      <el-input
        v-model="search"
        clearable
        class="hrb-search"
        :placeholder="type === 'gig' ? '搜索兼职方向 / 技能 / 城市，如 Python、剪辑、远程…' : '搜索招考单位、考试类型或岗位方向…'"
        :prefix-icon="Search"
      />
      <div v-if="keywords.length" class="hrb-keywords">
        <span class="hrb-kw-label">热词</span>
        <button
          v-for="k in keywords.slice(0, 6)"
          :key="k"
          type="button"
          class="hrb-kw"
          :class="{ on: search === k }"
          @click="toggleKeyword(k)"
        >{{ k }}</button>
      </div>
    </div>

    <!-- 热榜列表 -->
    <div v-loading="loading" class="hrb-list">
      <div v-if="!items.length && !loading" class="hrb-empty">
        <p>{{ search ? `没有找到与「${search}」相关的热榜条目` : '今日榜单暂未更新，点击刷新重试' }}</p>
        <span v-if="search">可以缩短关键词，或清空搜索查看完整榜单</span>
        <button v-if="search" type="button" class="hrb-clear-btn" @click="search = ''">清空搜索</button>
      </div>
      <article
        v-for="j in visibleItems"
        :key="j.job_key"
        class="hrb-item"
        :class="{ 'is-top3': j.rank <= 3, 'is-applied': isApplied(j) }"
        @click="openDialog(j)"
      >
        <div class="hrb-rank-wrap">
          <span class="hrb-rank" :class="rankClass(j.rank)">{{ j.rank }}</span>
        </div>
        <div class="hrb-item-main">
          <div class="hrb-item-title">
            <span v-if="j.rank <= 3 && !search" class="hrb-tag-badge">{{ j.hot_badge }}</span>
            <b :title="j.title">{{ j.title }}</b>
          </div>
          <div class="hrb-item-meta">
            <span class="hrb-org">{{ j.company || j.source_name || j.platform_name }}</span>
            <span v-if="j.city" class="hrb-dot-sep">{{ j.city }}</span>
            <span v-if="j.salary" class="hrb-salary">{{ j.salary }}</span>
          </div>
          <div class="hrb-item-tags">
            <span v-for="t in j.tags.slice(0, 3)" :key="t" class="hrb-tag">{{ t }}</span>
            <span v-if="j.time_label" class="hrb-time">{{ j.time_label }}</span>
          </div>
        </div>
        <div class="hrb-item-act" @click.stop>
          <span class="hrb-heat"><el-icon :size="12"><HotWater /></el-icon>{{ j.hot_score }}</span>
          <span v-if="isApplied(j)" class="hrb-done-pill"><el-icon><CircleCheck /></el-icon>已投递</span>
          <button v-else type="button" class="hrb-go-btn" @click="openDialog(j)">选简历投递</button>
        </div>
      </article>
    </div>

    <div v-if="items.length > collapsedCount" class="hrb-more-row">
      <button type="button" class="hrb-more-btn" @click="expanded = !expanded">
        {{ expanded ? '收起热榜' : `展开完整热榜（共 ${items.length} 条）` }}
      </button>
    </div>

    <CareerHotJobsDialog
      v-model="dialogVisible"
      :platforms="platforms"
      :resumes="resumes"
      :initial-type="dialogType"
      :focus-job="focusJob"
      :title="dialogTitle"
      @applied="onApplied"
      @view-applications="emit('open-applications')"
      @need-resume="emit('need-resume')"
    />
  </section>
</template>

<script setup lang="ts">
/**
 * 每日热榜看板（招考公告 / 兼职接单共用）：
 * - type=career 独立成「招考公告 · 每日热榜」，放在个人简历之外；type=gig 作为「兼职热榜」支持搜索接单。
 * - 点击榜单条目或「选简历投递」打开 CareerHotJobsDialog，展示热榜岗位并在弹窗内完成投递，不跳转外部平台。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { Briefcase, CircleCheck, HotWater, Promotion, Refresh, Search } from '@element-plus/icons-vue'
import { useResponsive } from '@/composables/useResponsive'
import type { Resume } from '@/api/portfolio'
import {
  getCareerHotRank,
  getMyApplications,
  type HotRankItem,
  type JobApplication,
  type JobPlatform,
} from '@/api/career'
import CareerHotJobsDialog from '@/components/career/CareerHotJobsDialog.vue'

const props = withDefaults(defineProps<{
  type: 'career' | 'gig'
  resumes?: Resume[]
  platforms?: JobPlatform[]
  limit?: number
  collapsedCount?: number
  embedded?: boolean
}>(), {
  resumes: () => [],
  platforms: () => [],
  limit: 30,
  collapsedCount: 10,
  embedded: false,
})

const emit = defineEmits<{
  (e: 'applied', app: JobApplication): void
  (e: 'open-applications'): void
  (e: 'need-resume'): void
}>()

const { isMobile } = useResponsive()
const boardTitle = computed(() => (props.type === 'career' ? '招考公告 · 每日热榜' : '兼职接单 · 热榜'))

const items = ref<HotRankItem[]>([])
const keywords = ref<string[]>([])
const dateStr = ref('')
const loading = ref(false)
const search = ref('')
const expanded = ref(false)
const appliedSet = ref<Set<string>>(new Set())

const dialogVisible = ref(false)
const dialogType = ref<'all' | 'career' | 'gig'>(props.type)
const dialogTitle = ref('')
const focusJob = ref<HotRankItem | null>(null)

const dateText = computed(() => {
  if (!dateStr.value) return '今日榜单'
  const parts = dateStr.value.split('-')
  return `${Number(parts[1])}月${Number(parts[2])}日`
})

const visibleItems = computed(() => (expanded.value ? items.value : items.value.slice(0, props.collapsedCount)))

function rankClass(rank: number) {
  return rank <= 3 ? `is-top r${rank}` : ''
}

function isApplied(j: HotRankItem) {
  return appliedSet.value.has(j.job_key)
}

async function load() {
  loading.value = true
  try {
    const res = await getCareerHotRank({ type: props.type, q: search.value.trim() || undefined, limit: props.limit })
    items.value = res.items || []
    if (!search.value.trim()) keywords.value = res.keywords || []
    dateStr.value = res.date
  } catch (e) {
    console.error(e)
  } finally {
    loading.value = false
  }
}

async function loadApplied() {
  try {
    const apps = await getMyApplications()
    const s = new Set<string>()
    for (const a of apps) {
      if (a.status === 'todo') continue
      if (a.job_key) s.add(a.job_key)
    }
    appliedSet.value = s
  } catch {
    // ignore
  }
}

let timer: number | null = null
watch(search, () => {
  if (timer) window.clearTimeout(timer)
  timer = window.setTimeout(() => { void load() }, 300)
})

function toggleKeyword(k: string) {
  search.value = search.value === k ? '' : k
}

function openDialog(j: HotRankItem | null) {
  focusJob.value = j
  dialogType.value = props.type
  dialogTitle.value = j
    ? `${props.type === 'gig' ? '兼职热榜' : '招考热榜'} · 选简历直接投递`
    : `${props.type === 'gig' ? '兼职接单' : '招考公告'}热榜 · 选简历投递`
  dialogVisible.value = true
}

function onApplied(app: JobApplication) {
  const s = new Set(appliedSet.value)
  if (app.job_key) s.add(app.job_key)
  appliedSet.value = s
  emit('applied', app)
}

onMounted(() => {
  void load()
  void loadApplied()
})

defineExpose({ reload: load })
</script>

<style scoped>
.hrb-board {
  border: 1px solid #e8ecf5;
  border-radius: 18px;
  background: var(--stu-surface, #fff);
  overflow: hidden;
}
.hrb-board.is-embedded { border-color: transparent; background: transparent; }

.hrb-banner {
  display: flex; align-items: center; justify-content: space-between; gap: 14px;
  padding: 16px 18px;
  background: linear-gradient(105deg, #fff3eb 0%, #fff8f4 55%, #fff 100%);
  border-bottom: 1px solid rgba(255, 107, 61, .12);
}
.hrb-board.is-gig .hrb-banner {
  background: linear-gradient(105deg, #ebf5ff 0%, #f2f7ff 55%, #fff 100%);
  border-bottom-color: rgba(37, 99, 235, .12);
}
.hrb-banner-left { display: flex; align-items: center; gap: 12px; min-width: 0; }
.hrb-icon {
  flex: none; width: 44px; height: 44px; border-radius: 13px;
  display: inline-flex; align-items: center; justify-content: center; color: #fff;
  background: linear-gradient(135deg, #ff7a3d, #f43f5e);
  box-shadow: 0 8px 18px rgba(244, 63, 94, .22);
}
.hrb-board.is-gig .hrb-icon { background: linear-gradient(135deg, #0ea5e9, #4f46e5); box-shadow: 0 8px 18px rgba(14, 165, 233, .22); }
.hrb-title-row { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.hrb-title-row h3 { margin: 0; font-size: 17px; font-weight: 700; color: #1f2937; }
.hrb-live {
  font-size: 10.5px; font-weight: 600; padding: 2px 8px; border-radius: 999px;
  background: rgba(244, 63, 94, .12); color: #e11d48;
}
.hrb-board.is-gig .hrb-live { background: rgba(37, 99, 235, .12); color: #2563eb; }
.hrb-date { font-size: 11.5px; color: #6b7280; }
.hrb-banner-left p { margin: 5px 0 0; font-size: 12.5px; color: #6b7280; line-height: 1.5; }

.hrb-banner-ops { display: flex; align-items: center; gap: 8px; flex: none; }
.hrb-ghost-btn {
  display: inline-flex; align-items: center; gap: 4px;
  padding: 7px 12px; border-radius: 10px; cursor: pointer; font-size: 12px;
  border: 1px solid rgba(0, 0, 0, .08); background: rgba(255, 255, 255, .85); color: #4b5563;
}
.hrb-primary-btn {
  display: inline-flex; align-items: center; gap: 5px;
  padding: 8px 14px; border-radius: 10px; border: none; cursor: pointer;
  font-size: 12.5px; font-weight: 600; color: #fff;
  background: linear-gradient(135deg, #ff6b3d, #e11d48);
  box-shadow: 0 4px 12px rgba(225, 29, 72, .22);
}
.hrb-board.is-gig .hrb-primary-btn { background: linear-gradient(135deg, #0ea5e9, #4f46e5); box-shadow: 0 4px 12px rgba(14, 165, 233, .22); }

.hrb-tools { padding: 14px 18px 6px; display: flex; flex-direction: column; gap: 9px; }
.hrb-search { max-width: 440px; }
.hrb-keywords { display: flex; align-items: center; flex-wrap: wrap; gap: 6px; }
.hrb-kw-label { font-size: 11.5px; color: #9ca3af; margin-right: 2px; }
.hrb-kw {
  border: 1px solid #eef0f4; background: #f8f9fc; color: #4b5563;
  font-size: 11.5px; padding: 2px 9px; border-radius: 999px; cursor: pointer;
}
.hrb-kw.on, .hrb-kw:hover { background: #fff0eb; border-color: #ffc2a8; color: #ea580c; }
.hrb-board.is-gig .hrb-kw.on, .hrb-board.is-gig .hrb-kw:hover { background: #eff6ff; border-color: #bfdbfe; color: #2563eb; }

.hrb-list {
  padding: 10px 16px 14px;
  display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 10px;
  min-height: 120px;
}
.hrb-item {
  display: flex; align-items: flex-start; gap: 10px;
  padding: 11px 12px; border-radius: 13px;
  border: 1px solid #eef1f6; background: #fcfcfe;
  cursor: pointer; transition: border-color .16s, background .16s, box-shadow .16s;
}
.hrb-item:hover { background: #fff; border-color: #ffba99; box-shadow: 0 6px 16px rgba(255, 107, 61, .08); }
.hrb-board.is-gig .hrb-item:hover { border-color: #93c5fd; box-shadow: 0 6px 16px rgba(14, 165, 233, .09); }
.hrb-item.is-top3 { background: linear-gradient(135deg, #fffaf5 0%, #fff 100%); border-color: #ffe0cc; }
.hrb-board.is-gig .hrb-item.is-top3 { background: linear-gradient(135deg, #f0f7ff 0%, #fff 100%); border-color: #d4e8ff; }
.hrb-item.is-applied { opacity: .88; }

.hrb-rank-wrap { flex: none; padding-top: 1px; }
.hrb-rank {
  width: 26px; height: 26px; border-radius: 8px;
  display: inline-flex; align-items: center; justify-content: center;
  font-size: 13px; font-weight: 700; color: #6b7280; background: #f1f3f7;
}
.hrb-rank.r1 { background: linear-gradient(135deg, #ffb020, #f43f3f); color: #fff; box-shadow: 0 3px 8px rgba(244, 63, 63, .25); }
.hrb-rank.r2 { background: linear-gradient(135deg, #94a3b8, #64748b); color: #fff; }
.hrb-rank.r3 { background: linear-gradient(135deg, #d97706, #b45309); color: #fff; }

.hrb-item-main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 5px; }
.hrb-item-title { display: flex; align-items: center; gap: 5px; min-width: 0; }
.hrb-item-title b { font-size: 13.5px; font-weight: 600; color: #1f2937; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.hrb-tag-badge {
  flex: none; font-size: 10px; font-weight: 700; color: #fff; padding: 1px 5px; border-radius: 4px;
  background: linear-gradient(135deg, #ff6b3d, #ef4444);
}
.hrb-item-meta { display: flex; flex-wrap: wrap; align-items: center; gap: 4px 6px; font-size: 11.5px; color: #6b7280; }
.hrb-org { max-width: 190px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-weight: 500; color: #4b5563; }
.hrb-dot-sep { color: #6b7280; }
.hrb-salary { color: #ea580c; font-weight: 600; }
.hrb-item-tags { display: flex; flex-wrap: wrap; align-items: center; gap: 5px; }
.hrb-tag { font-size: 10.5px; color: #6366f1; background: #f0f2ff; padding: 1px 6px; border-radius: 4px; }
.hrb-time { margin-left: auto; font-size: 10.5px; color: #9ca3af; }

.hrb-item-act { flex: none; display: flex; flex-direction: column; align-items: flex-end; gap: 6px; }
.hrb-heat { display: inline-flex; align-items: center; gap: 2px; font-size: 11px; color: #f43f5e; font-weight: 600; font-variant-numeric: tabular-nums; }
.hrb-go-btn {
  border: none; cursor: pointer; border-radius: 8px; padding: 6px 10px;
  font-size: 11.5px; font-weight: 600; color: #ea580c; background: #fff1e8;
  white-space: nowrap;
}
.hrb-board.is-gig .hrb-go-btn { color: #2563eb; background: #e8f2ff; }
.hrb-done-pill { display: inline-flex; align-items: center; gap: 3px; font-size: 11.5px; color: #16a34a; font-weight: 600; }

.hrb-empty { grid-column: 1 / -1; text-align: center; padding: 30px 16px; color: #6b7280; }
.hrb-empty p { margin: 0 0 6px; font-size: 13.5px; font-weight: 600; color: #374151; }
.hrb-empty span { font-size: 12px; }
.hrb-clear-btn { margin-top: 10px; border: 1px solid #c7d7fe; background: #eff6ff; color: #2563eb; border-radius: 8px; padding: 5px 12px; cursor: pointer; }

.hrb-more-row { display: flex; justify-content: center; padding: 0 16px 14px; }
.hrb-more-btn {
  border: 1px solid #e8ecf5; background: #f8f9fc; color: #4b5563;
  padding: 5px 20px; border-radius: 999px; font-size: 12px; cursor: pointer;
}

html.dark .hrb-board { background: #1a1d23; border-color: #2a2e36; }
html.dark .hrb-board.is-embedded { background: transparent; border-color: transparent; }
html.dark .hrb-banner { background: linear-gradient(105deg, #2a201c 0%, #1a1d23 100%); border-bottom-color: #3a2b24; }
html.dark .hrb-board.is-gig .hrb-banner { background: linear-gradient(105deg, #172534 0%, #1a1d23 100%); border-bottom-color: #20364a; }
html.dark .hrb-title-row h3 { color: #e8e8ea; }
html.dark .hrb-date, html.dark .hrb-banner-left p { color: #a1a1aa; }
html.dark .hrb-ghost-btn { background: #262a34; border-color: #343a46; color: #d1d5db; }
html.dark .hrb-kw { background: #22262f; border-color: #303642; color: #c4c8d0; }
html.dark .hrb-item { background: #20242d; border-color: #2e3340; }
html.dark .hrb-item:hover { background: #252a35; border-color: #6b4634; box-shadow: none; }
html.dark .hrb-board.is-gig .hrb-item:hover { border-color: #31557a; }
html.dark .hrb-item.is-top3 { background: linear-gradient(135deg, #2b231d 0%, #20242d 100%); border-color: #4a3629; }
html.dark .hrb-board.is-gig .hrb-item.is-top3 { background: linear-gradient(135deg, #19283b 0%, #20242d 100%); border-color: #284463; }
html.dark .hrb-item-title b { color: #e5e7eb; }
html.dark .hrb-org { color: #cbd5e1; }
html.dark .hrb-tag { background: #262c3d; color: #a5b4fc; }
html.dark .hrb-go-btn { background: #3a271e; color: #ffab7a; }
html.dark .hrb-board.is-gig .hrb-go-btn { background: #1b2e48; color: #7cc4ff; }
html.dark .hrb-rank { background: #2b303b; color: #9ca3af; }
html.dark .hrb-more-btn { background: #20242d; border-color: #2e3340; color: #c4c8d0; }

.hrb-board.is-mobile .hrb-banner { flex-direction: column; align-items: stretch; padding: 14px; gap: 12px; }
.hrb-board.is-mobile .hrb-banner-ops { justify-content: flex-end; }
.hrb-board.is-mobile .hrb-title-row h3 { font-size: 15.5px; }
.hrb-board.is-mobile .hrb-tools { padding: 12px 12px 4px; }
.hrb-board.is-mobile .hrb-search { max-width: none; width: 100%; }
.hrb-board.is-mobile .hrb-list { grid-template-columns: 1fr; padding: 8px 12px 12px; gap: 9px; }
.hrb-board.is-mobile .hrb-org { max-width: 140px; }
.hrb-board.is-mobile .hrb-time { display: none; }
</style>
