<template>
  <div v-if="!isMobile" class="stu-news stu-page">
    <StuPageHeader title="校园资讯" subtitle="教学动态、通知公告与学院新闻，在应用内直接阅读">
      <template #actions>
        <StuButton variant="ghost" size="sm" :loading="loading" @click="load">刷新</StuButton>
        <StuButton variant="primary" size="sm" @click="go('/student/ai')">让 AI 帮我读</StuButton>
      </template>
    </StuPageHeader>

    <div class="news-toolbar">
      <div class="news-tabs">
        <button
          v-for="t in tabs"
          :key="t.key"
          type="button"
          class="news-tab"
          :class="{ 'is-active': activeSource === t.key }"
          @click="activeSource = t.key"
        >
          {{ t.label }}
          <span v-if="t.count" class="news-tab-count">{{ t.count }}</span>
        </button>
      </div>
      <span class="news-updated">{{ updatedLabel }}</span>
    </div>

    <div class="news-layout">
      <section class="news-surface" aria-label="资讯列表">
        <div v-if="loading" class="news-loading">
          <div v-for="i in 5" :key="i" class="news-skeleton">
            <span class="sk-thumb" />
            <span class="sk-copy">
              <i class="sk-line w40" />
              <i class="sk-line w90" />
              <i class="sk-line w60" />
            </span>
          </div>
        </div>
        <StuEmpty
          v-else-if="!filtered.length"
          title="暂时没有更新"
          description="校站还没有发布新的内容，稍后再来看看。"
        >
          <template #action>
            <StuButton variant="soft" size="sm" @click="load">重新加载</StuButton>
          </template>
        </StuEmpty>
        <template v-else>
          <button
            v-for="item in filtered"
            :key="item.url"
            type="button"
            class="news-row"
            @click="openArticle(item)"
          >
            <span class="news-thumb">
              <img v-if="item.image_url" :src="item.image_url" :alt="item.title" loading="lazy" />
              <span v-else class="news-thumb-mark">{{ sourceMeta(item.source).short }}</span>
            </span>
            <span class="news-copy">
              <span class="news-meta">
                <StuChip :tone="sourceMeta(item.source).tone">{{ sourceMeta(item.source).label }}</StuChip>
                <span class="news-date">{{ formatDate(item.date) }}</span>
              </span>
              <b class="news-title">{{ item.title }}</b>
              <span class="news-foot">
                <span>{{ sourceMeta(item.source).from }}</span>
                <span class="news-read">阅读全文 →</span>
              </span>
            </span>
          </button>
        </template>
      </section>

      <aside class="news-side">
        <StuCard>
          <div class="news-side-head">
            <h3>通知公告</h3>
            <button type="button" @click="activeSource = 'jwc_tzgg'">全部 →</button>
          </div>
          <div v-if="topNotices.length" class="news-side-list">
            <button
              v-for="n in topNotices"
              :key="n.url"
              type="button"
              class="news-side-row"
              @click="openArticle(n)"
            >
              <span class="news-side-date">{{ shortDate(n.date) }}</span>
              <span class="news-side-text">{{ n.title }}</span>
            </button>
          </div>
          <p v-else class="news-side-empty">暂无新公告</p>
        </StuCard>

        <StuCard>
          <div class="news-side-head"><h3>常用入口</h3></div>
          <div class="news-entry-grid">
            <button v-for="e in entries" :key="e.label" type="button" class="news-entry" @click="openExternal(e.url)">
              <span class="news-entry-dot" :style="{ background: e.tint, color: e.color }">{{ e.glyph }}</span>
              <span>{{ e.label }}</span>
            </button>
          </div>
        </StuCard>

        <StuCard class="news-ai-card">
          <span class="news-ai-kicker">AI 资讯助手</span>
          <h3>没时间读全文？</h3>
          <p>把公告链接发给 AI 导师，让它提炼要点、列出截止时间。</p>
          <StuButton variant="primary" size="sm" block @click="go('/student/ai')">去问 AI 导师</StuButton>
        </StuCard>
      </aside>
    </div>

    <ArticleReader ref="readerRef" />
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import type { ImpressionItem } from '@/types'
import { getImpression } from '@/api/campus'
import { isGuestMode } from '@/utils/guest'
import { promptLogin } from '@/utils/loginGate'
import { useResponsive } from '@/composables/useResponsive'
import StuPageHeader from '@/components/student/ui/StuPageHeader.vue'
import StuButton from '@/components/student/ui/StuButton.vue'
import StuCard from '@/components/student/ui/StuCard.vue'
import StuChip from '@/components/student/ui/StuChip.vue'
import StuEmpty from '@/components/student/ui/StuEmpty.vue'
import ArticleReader from '@/components/campus/ArticleReader.vue'

const router = useRouter()
const { isMobile } = useResponsive()

interface SourceMeta {
  label: string
  short: string
  from: string
  tone: 'primary' | 'neutral' | 'warning' | 'success' | 'danger'
}

const SOURCE_META: Record<string, SourceMeta> = {
  jwc_jxdt: { label: '教学动态', short: '教', from: '教务处', tone: 'primary' },
  jwc_tzgg: { label: '通知公告', short: '通', from: '教务处', tone: 'warning' },
  jwc_gjxx: { label: '高教信息', short: '高', from: '高教信息', tone: 'neutral' },
  jwc_jxjs: { label: '教学建设', short: '建', from: '教学建设', tone: 'success' },
  college_news: { label: '学院动态', short: '院', from: '学院新闻', tone: 'neutral' },
  jwc_entries: { label: '系统入口', short: '入', from: '教务系统', tone: 'neutral' },
}

const entries = [
  { label: '教务系统', url: 'https://jwc.mycc.edu.cn/', glyph: '教', tint: '#eef2ff', color: '#4d6bfe' },
  { label: '图书馆', url: 'https://lib.mycc.edu.cn/', glyph: '书', tint: '#ecfdf3', color: '#16a34a' },
  { label: '就业信息', url: 'https://jy.mycc.edu.cn/', glyph: '业', tint: '#fffaeb', color: '#d97706' },
  { label: '学校官网', url: 'https://www.mycc.edu.cn/', glyph: '校', tint: '#f5f3ff', color: '#7c5cff' },
]

const all = ref<ImpressionItem[]>([])
const loading = ref(false)
const loadedAt = ref<Date | null>(null)
const activeSource = ref('all')
const readerRef = ref<InstanceType<typeof ArticleReader> | null>(null)

function sourceMeta(source: string): SourceMeta {
  return SOURCE_META[source] || { label: '校园资讯', short: '讯', from: '校园资讯', tone: 'neutral' }
}

function byDateDesc(a: ImpressionItem, b: ImpressionItem) {
  const da = a.date ? Date.parse(a.date) : 0
  const db = b.date ? Date.parse(b.date) : 0
  return db - da
}

const deduped = computed(() => {
  const seen = new Set<string>()
  return [...all.value]
    .sort(byDateDesc)
    .filter((item) => {
      if (!item.url || seen.has(item.title)) return false
      seen.add(item.title)
      return true
    })
})

const tabs = computed(() => {
  const counts = new Map<string, number>()
  for (const item of deduped.value) counts.set(item.source, (counts.get(item.source) || 0) + 1)
  const ordered = ['jwc_tzgg', 'jwc_jxdt', 'college_news', 'jwc_gjxx', 'jwc_jxjs']
  return [
    { key: 'all', label: '全部', count: deduped.value.length },
    ...ordered
      .filter((key) => counts.has(key))
      .map((key) => ({ key, label: sourceMeta(key).label, count: counts.get(key) || 0 })),
  ]
})

const filtered = computed(() => {
  const list = activeSource.value === 'all'
    ? deduped.value
    : deduped.value.filter((item) => item.source === activeSource.value)
  return list.slice(0, 40)
})

const topNotices = computed(() =>
  deduped.value.filter((item) => item.source === 'jwc_tzgg').slice(0, 5),
)

const updatedLabel = computed(() =>
  loadedAt.value ? `更新于 ${loadedAt.value.toLocaleTimeString('zh-CN', { hour: '2-digit', minute: '2-digit' })}` : '正在读取校站资讯',
)

function formatDate(date?: string | null) {
  if (!date) return '刚刚'
  return String(date).slice(0, 10)
}

function shortDate(date?: string | null) {
  if (!date) return '—'
  const text = String(date)
  return text.length >= 10 ? text.slice(5, 10) : text
}

async function load() {
  loading.value = true
  try {
    all.value = await getImpression()
    loadedAt.value = new Date()
  } catch {
    ElMessage.error('资讯加载失败，请稍后重试')
  } finally {
    loading.value = false
  }
}

function openArticle(item: ImpressionItem) {
  if (!item.url) return
  if (isGuestMode()) {
    void promptLogin('阅读资讯全文')
    return
  }
  readerRef.value?.open(item.url, item.title)
}

function openExternal(url: string) {
  window.open(url, '_blank', 'noopener,noreferrer')
}

function go(path: string) {
  void router.push(path)
}

onMounted(() => {
  if (isMobile.value) {
    void router.replace('/student/campus')
    return
  }
  void load()
})
</script>

<style scoped>
.stu-news { min-height: 100%; }

.news-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 16px;
}
.news-tabs {
  display: flex;
  align-items: center;
  gap: 4px;
  padding: 4px;
  border-radius: var(--stu-radius-pill, 999px);
  background: #f1f2f5;
  overflow-x: auto;
  scrollbar-width: none;
}
.news-tabs::-webkit-scrollbar { display: none; }
.news-tab {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 32px;
  padding: 0 13px;
  border: 0;
  border-radius: var(--stu-radius-pill, 999px);
  background: transparent;
  color: var(--stu-muted, #6b7280);
  font-family: inherit;
  font-size: 12.5px;
  font-weight: 600;
  cursor: pointer;
  white-space: nowrap;
  transition: background .2s var(--stu-ease, ease), color .2s var(--stu-ease, ease), box-shadow .2s var(--stu-ease, ease);
}
.news-tab:hover { color: var(--stu-ink, #111318); }
.news-tab.is-active {
  background: #fff;
  color: var(--stu-ink, #111318);
  box-shadow: 0 1px 4px rgba(17, 19, 24, 0.08);
}
.news-tab-count {
  min-width: 18px;
  height: 18px;
  padding: 0 5px;
  border-radius: 999px;
  background: rgba(17, 19, 24, 0.06);
  color: var(--stu-subtle, #9aa0a6);
  font-size: 10.5px;
  line-height: 18px;
  text-align: center;
}
.news-tab.is-active .news-tab-count { background: #eef2ff; color: var(--stu-primary, #4d6bfe); }
.news-updated { flex-shrink: 0; color: var(--stu-subtle, #9aa0a6); font-size: 12px; }

.news-layout {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 320px;
  gap: 20px;
  align-items: start;
}
.news-surface {
  background: var(--stu-surface, #fff);
  border: 1px solid var(--stu-border, #e9ebee);
  border-radius: var(--stu-radius-lg, 20px);
  box-shadow: var(--stu-shadow-sm, 0 1px 2px rgba(17, 19, 24, 0.04));
  overflow: hidden;
}
.news-row {
  display: flex;
  gap: 16px;
  width: 100%;
  padding: 18px 20px;
  border: 0;
  border-bottom: 1px solid var(--stu-border, #e9ebee);
  background: transparent;
  font-family: inherit;
  text-align: left;
  cursor: pointer;
  transition: background .2s ease;
}
.news-row:last-child { border-bottom: 0; }
.news-row:hover { background: #fafbfc; }
.news-row:hover .news-title { color: var(--stu-primary, #4d6bfe); }
.news-row:hover .news-read { opacity: 1; transform: translateX(0); }

.news-thumb {
  flex: 0 0 148px;
  width: 148px;
  height: 96px;
  border-radius: 12px;
  overflow: hidden;
  background: linear-gradient(145deg, #eef2ff, #f7f8fa);
}
.news-thumb img { width: 100%; height: 100%; object-fit: cover; display: block; transition: transform .35s var(--stu-ease, ease); }
.news-row:hover .news-thumb img { transform: scale(1.04); }
.news-thumb-mark {
  display: grid;
  place-items: center;
  width: 100%;
  height: 100%;
  color: var(--stu-primary, #4d6bfe);
  font-size: 26px;
  font-weight: 720;
  letter-spacing: 2px;
}

.news-copy { display: flex; flex-direction: column; min-width: 0; padding: 2px 0; }
.news-meta { display: flex; align-items: center; gap: 8px; margin-bottom: 7px; }
.news-date { color: var(--stu-subtle, #9aa0a6); font-size: 11.5px; }
.news-title {
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  color: var(--stu-ink, #111318);
  font-size: 15.5px;
  line-height: 1.55;
  font-weight: 650;
  transition: color .2s ease;
}
.news-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-top: auto;
  padding-top: 10px;
  color: var(--stu-subtle, #9aa0a6);
  font-size: 11.5px;
}
.news-read {
  color: var(--stu-primary, #4d6bfe);
  font-weight: 600;
  opacity: 0;
  transform: translateX(-4px);
  transition: opacity .2s ease, transform .25s var(--stu-ease, ease);
}

.news-side { display: flex; flex-direction: column; gap: 16px; position: sticky; top: 20px; }
.news-side-head { display: flex; align-items: center; justify-content: space-between; margin-bottom: 12px; }
.news-side-head h3 { margin: 0; font-size: 14.5px; font-weight: 700; color: var(--stu-ink, #111318); }
.news-side-head button {
  border: 0;
  background: transparent;
  color: var(--stu-muted, #6b7280);
  font-size: 11.5px;
  cursor: pointer;
}
.news-side-head button:hover { color: var(--stu-primary, #4d6bfe); }
.news-side-list { display: flex; flex-direction: column; }
.news-side-row {
  display: flex;
  gap: 10px;
  width: 100%;
  padding: 10px 0;
  border: 0;
  border-bottom: 1px dashed var(--stu-border, #e9ebee);
  background: transparent;
  font-family: inherit;
  text-align: left;
  cursor: pointer;
}
.news-side-row:last-child { border-bottom: 0; padding-bottom: 2px; }
.news-side-row:hover .news-side-text { color: var(--stu-primary, #4d6bfe); }
.news-side-date { flex: 0 0 38px; color: var(--stu-subtle, #9aa0a6); font-size: 11px; line-height: 1.6; }
.news-side-text {
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  color: var(--stu-ink-2, #374151);
  font-size: 12.5px;
  line-height: 1.6;
  transition: color .2s ease;
}
.news-side-empty { margin: 4px 0; color: var(--stu-subtle, #9aa0a6); font-size: 12px; }

.news-entry-grid { display: grid; grid-template-columns: 1fr 1fr; gap: 8px; }
.news-entry {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 9px 10px;
  border: 1px solid var(--stu-border, #e9ebee);
  border-radius: 12px;
  background: #fff;
  color: var(--stu-ink-2, #374151);
  font-family: inherit;
  font-size: 12px;
  font-weight: 550;
  cursor: pointer;
  transition: border-color .2s ease, transform .2s ease, box-shadow .2s ease;
}
.news-entry:hover {
  border-color: #d6dbe6;
  transform: translateY(-1px);
  box-shadow: var(--stu-shadow-sm, 0 1px 2px rgba(17, 19, 24, 0.04));
}
.news-entry-dot {
  display: grid;
  place-items: center;
  width: 24px;
  height: 24px;
  border-radius: 8px;
  font-size: 11px;
  font-weight: 700;
}

.news-ai-card {
  background: linear-gradient(150deg, #111318 0%, #252a38 100%) !important;
  border-color: transparent !important;
  color: #fff;
}
.news-ai-kicker { display: block; margin-bottom: 8px; color: rgba(255, 255, 255, 0.55); font-size: 10.5px; font-weight: 700; letter-spacing: 1.6px; }
.news-ai-card h3 { margin: 0 0 6px; color: #fff; font-size: 16px; font-weight: 700; }
.news-ai-card p { margin: 0 0 14px; color: rgba(255, 255, 255, 0.66); font-size: 12px; line-height: 1.7; }
.news-ai-card :deep(.stu-btn.is-primary) { background: #fff; color: #111318; }
.news-ai-card :deep(.stu-btn.is-primary:hover) { background: #f0f2f7; }

.news-loading { padding: 6px 0; }
.news-skeleton { display: flex; gap: 16px; padding: 18px 20px; border-bottom: 1px solid var(--stu-border, #e9ebee); }
.news-skeleton:last-child { border-bottom: 0; }
.sk-thumb { flex: 0 0 148px; width: 148px; height: 96px; border-radius: 12px; background: #f0f2f5; animation: newsPulse 1.5s ease-in-out infinite; }
.sk-copy { display: flex; flex: 1; flex-direction: column; gap: 9px; padding-top: 6px; }
.sk-line { display: block; height: 12px; border-radius: 6px; background: #f0f2f5; animation: newsPulse 1.5s ease-in-out infinite; }
.sk-line.w40 { width: 40%; }
.sk-line.w90 { width: 90%; height: 16px; }
.sk-line.w60 { width: 60%; }
@keyframes newsPulse { 0%, 100% { opacity: 1; } 50% { opacity: .55; } }

@media (max-width: 1100px) {
  .news-layout { grid-template-columns: minmax(0, 1fr) 280px; }
  .news-thumb, .sk-thumb { flex-basis: 124px; width: 124px; height: 84px; }
}
@media (prefers-reduced-motion: reduce) {
  .news-row, .news-title, .news-read, .news-thumb img, .news-entry { transition: none; }
  .sk-line, .sk-thumb { animation: none; }
}
</style>