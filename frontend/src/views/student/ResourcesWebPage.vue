<template>
  <div class="stu-resources stu-page">
    <header class="hub-head">
      <div class="hub-head-copy">
        <span class="hub-kicker">LEARNING HUB</span>
        <h1>学习资源</h1>
        <p>专业课程、学习资料、知识库与时政信息，按一条内容流读完。</p>
      </div>
      <div class="hub-head-actions">
        <StuButton variant="ghost" size="sm" :loading="refreshing" @click="refreshFeedsNow">刷新资讯</StuButton>
        <StuButton variant="primary" size="sm" @click="go('/student/ai')">让 AI 推荐</StuButton>
      </div>
    </header>

    <section class="hub-surface">
      <div class="hub-toolbar">
        <div class="hub-tabs" role="tablist" aria-label="资源分类">
          <button
            v-for="t in tabs"
            :key="t.key"
            type="button"
            class="hub-tab"
            :class="{ 'is-active': tab === t.key }"
            role="tab"
            :aria-selected="tab === t.key"
            @click="switchTab(t.key)"
          >
            {{ t.label }}
          </button>
        </div>
        <form class="hub-search" @submit.prevent="search">
          <el-icon :size="15"><Search /></el-icon>
          <input v-model="keyword" type="search" placeholder="搜索课程、知识、时政资讯" aria-label="搜索资源" />
          <button v-if="keyword" type="button" class="hub-search-clear" aria-label="清空搜索" @click="keyword = ''">×</button>
        </form>
      </div>

      <div v-if="tab === 'study'" class="hub-subbar">
        <button
          v-for="c in studyCategories"
          :key="c"
          type="button"
          class="hub-chip"
          :class="{ 'is-active': studyCategory === c }"
          @click="setStudyCategory(c)"
        >{{ c }}</button>
      </div>
      <div v-else-if="tab === 'feeds'" class="hub-subbar">
        <button
          v-for="a in accounts"
          :key="a.id"
          type="button"
          class="hub-chip"
          :class="{ 'is-active': activeAccountId === a.id }"
          @click="selectAccount(a.id)"
        >{{ a.name }}</button>
      </div>

      <div v-if="showSkeleton" class="hub-skeleton" aria-hidden="true">
        <div v-for="i in 5" :key="i" class="hub-skeleton-row">
          <div class="hub-skeleton-copy">
            <i class="sk-line w30" />
            <i class="sk-line w85" />
            <i class="sk-line w60" />
          </div>
          <span class="hub-skeleton-thumb" />
        </div>
      </div>

      <div v-else-if="rows.length" class="hub-feed">
        <article v-for="row in rows" :key="row.key" class="hub-row">
          <div class="hub-row-body">
            <div class="hub-eyebrow">
              <span class="hub-cat">{{ row.category }}</span>
              <span v-if="row.meta" class="hub-dot">·</span>
              <span v-if="row.meta">{{ row.meta }}</span>
            </div>
            <h2 class="hub-row-title">{{ row.title }}</h2>
            <p v-if="row.summary" class="hub-row-desc">{{ row.summary }}</p>
            <div class="hub-row-foot">
              <span class="hub-source">{{ row.source }}</span>
              <div class="hub-row-actions">
                <button
                  v-if="row.toggleFav"
                  type="button"
                  :class="{ 'is-on': row.faved }"
                  @click="row.toggleFav()"
                >{{ row.faved ? '已收藏' : '收藏' }}</button>
                <button
                  v-if="row.open"
                  type="button"
                  class="is-primary"
                  @click="row.open()"
                >{{ row.openLabel || '查看 →' }}</button>
              </div>
            </div>
          </div>
          <div class="hub-thumb" :class="`tone-${row.tone}`">
            <img v-if="row.image" :src="row.image" :alt="row.title" loading="lazy" />
            <span v-else>{{ row.thumb }}</span>
          </div>
        </article>
      </div>

      <StuEmpty v-else :title="emptyTitle" :description="emptyDesc">
        <template #action>
          <div v-if="tab === 'knowledge'" class="hub-hot">
            <span>试试</span>
            <button v-for="k in hotKeywords" :key="k" type="button" @click="quickSearch(k)">{{ k }}</button>
          </div>
          <StuButton v-else-if="tab === 'favorites'" variant="soft" size="sm" @click="switchTab('recommend')">去发现内容</StuButton>
          <StuButton v-else variant="soft" size="sm" @click="switchTab('knowledge')">去知识库搜索</StuButton>
        </template>
      </StuEmpty>
    </section>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Search } from '@element-plus/icons-vue'
import StuButton from '@/components/student/ui/StuButton.vue'
import StuEmpty from '@/components/student/ui/StuEmpty.vue'
import { searchKnowledge, type KnowledgeHit } from '@/api/knowledge'
import {
  addFavorite, getFavorites, getFeedAccounts, getFeeds, getLearningHistory, getRecommend, getStudyResources, refreshFeeds, removeFavorite, trackResource,
  type Favorite, type FeedAccount, type FeedItem, type LearningHistoryItem, type RecommendItem, type StudyResource,
} from '@/api/resources'

type TabKey = 'recommend' | 'study' | 'knowledge' | 'feeds' | 'favorites' | 'history'

interface HubRow {
  key: string
  title: string
  category: string
  summary?: string | null
  meta?: string
  source: string
  thumb: string
  tone: number
  image?: string | null
  faved?: boolean
  toggleFav?: () => void
  open?: () => void
  openLabel?: string
}

const tabs: { key: TabKey; label: string }[] = [
  { key: 'recommend', label: '为你推荐' },
  { key: 'study', label: '课程资料' },
  { key: 'knowledge', label: '知识库' },
  { key: 'feeds', label: '时政资讯' },
  { key: 'favorites', label: '我的收藏' },
  { key: 'history', label: '学习记录' },
]

const router = useRouter()
const tab = ref<TabKey>('recommend')
const keyword = ref('')
const hotKeywords = ['图书馆', '奖学金', '心理咨询', '请假流程', '课程表']
const recommends = ref<RecommendItem[]>([])
const recoLoading = ref(false)
const hits = ref<KnowledgeHit[]>([])
const searched = ref(false)
const accounts = ref<FeedAccount[]>([])
const activeAccountId = ref<number | null>(null)
const feeds = ref<FeedItem[]>([])
const favorites = ref<Favorite[]>([])
const favMap = ref<Record<string, number>>({})
const refreshing = ref(false)
const studyResources = ref<StudyResource[]>([])
const studyCategories = ['全部', '专业课程', '学习资料', '行业资讯', '时政信息', '校园信息']
const studyCategory = ref('全部')
const history = ref<LearningHistoryItem[]>([])

const showSkeleton = computed(() => tab.value === 'recommend' && recoLoading.value)

const emptyTitle = computed(() => {
  if (tab.value === 'recommend') return '暂时没有推荐'
  if (tab.value === 'study') return '暂无课程资料'
  if (tab.value === 'knowledge') return searched.value ? '没有找到相关内容' : '输入关键词检索知识库'
  if (tab.value === 'feeds') return '暂无时政资讯'
  if (tab.value === 'history') return '还没有学习记录'
  return '还没有收藏'
})
const emptyDesc = computed(() => {
  if (tab.value === 'recommend') return '多浏览和收藏资源后，AI 会为你生成推荐。'
  if (tab.value === 'study') return '管理员发布专业课程、学习资料后会显示在这里。'
  if (tab.value === 'knowledge') return '可以搜“图书馆”“奖学金”“请假流程”等校园问题。'
  if (tab.value === 'feeds') return '管理员配置资讯账号后，这里会展示最新内容。'
  if (tab.value === 'history') return '打开资源或课程后，会自动记录在这里。'
  return '看到好内容，点一下收藏就会出现在这里。'
})

function go(path: string) { void router.push(path) }
function openLink(link?: string | null) { if (link) window.open(link, '_blank', 'noopener,noreferrer') }
function formatDate(t?: string | null) { return t ? String(t).slice(0, 10) : '' }
function categoryLabel(type: string) {
  return ({
    knowledge: '学习资源', announcement: '校园公告', community: '社区热帖', campus: '校园信息',
    papers: 'AI 论文', news: '时政要闻', opensource: '开源项目',
  } as Record<string, string>)[type] || type
}
function studyTypeLabel(t: string) {
  return ({ course: '课程', document: '文档', video: '视频', link: '外链' } as Record<string, string>)[t] || t
}
function firstChar(text?: string | null) { return (text || '资').trim().slice(0, 1) }
function toneOf(text?: string | null) {
  const s = text || ''
  let n = 0
  for (let i = 0; i < s.length; i++) n = (n + s.charCodeAt(i)) % 5
  return n
}

function isFaved(r: RecommendItem) { return !!favMap.value[`${r.item_type}:${r.item_id}`] }
function isFeedFaved(f: FeedItem) { return !!favMap.value[`${f.source_type}:${f.id}`] }
function isStudyFaved(r: StudyResource) { return !!favMap.value[`study:${r.id}`] }

const rows = computed<HubRow[]>(() => {
  if (tab.value === 'recommend') {
    return recommends.value.map((r) => {
      const category = r.category || categoryLabel(r.item_type)
      return {
        key: `reco-${r.item_type}-${r.item_id}`,
        title: r.title,
        category,
        summary: r.summary || r.reason,
        meta: '',
        source: r.source || '校园知识库',
        thumb: firstChar(category),
        tone: toneOf(category),
        faved: isFaved(r),
        toggleFav: () => void toggleFav(r),
        open: () => {
          void trackResource({ item_type: r.item_type, item_id: r.item_id, action: 'view' }).catch(() => {})
          openLink(r.link)
        },
        openLabel: '查看 →',
      }
    })
  }

  if (tab.value === 'study') {
    return studyResources.value.map((r) => ({
      key: `study-${r.id}`,
      title: r.title,
      category: r.category,
      summary: r.description,
      meta: [studyTypeLabel(r.resource_type), r.course_id ? `课程 #${r.course_id}` : ''].filter(Boolean).join(' · '),
      source: '学习资源库',
      thumb: firstChar(r.category),
      tone: toneOf(r.category),
      image: r.cover_url,
      faved: isStudyFaved(r),
      toggleFav: () => void toggleStudyFav(r),
      open: () => {
        void trackResource({ item_type: 'study', item_id: r.id, action: 'view' }).catch(() => {})
        openLink(r.file_url || r.link_url)
      },
      openLabel: '查看 →',
    }))
  }

  if (tab.value === 'knowledge') {
    return hits.value.map((h, i) => {
      const category = h.type === 'qa' ? '知识问答' : '知识库文档'
      return {
        key: `hit-${h.document_id || i}-${i}`,
        title: h.question || `文档片段 #${h.document_id || ''}`,
        category,
        summary: h.answer || h.content,
        meta: h.score != null ? `相关度 ${h.score}` : '',
        source: '全校知识库',
        thumb: h.type === 'qa' ? '问' : '文',
        tone: h.type === 'qa' ? 0 : 1,
      }
    })
  }

  if (tab.value === 'feeds') {
    return feeds.value.map((f) => {
      const category = f.source_name || f.source_type
      return {
        key: `feed-${f.id}`,
        title: f.title,
        category,
        summary: f.summary || f.author,
        meta: formatDate(f.published_at),
        source: f.author || '外部资讯',
        thumb: firstChar(category),
        tone: toneOf(category),
        faved: isFeedFaved(f),
        toggleFav: () => void toggleFeedFav(f),
        open: () => {
          void trackResource({ item_type: 'feed', item_id: f.id, action: 'view' }).catch(() => {})
          openLink(f.link)
        },
        openLabel: '原文 →',
      }
    })
  }

  if (tab.value === 'history') {
    const ACTION_LABEL: Record<string, string> = { view: '浏览', download: '下载', favorite: '收藏' }
    return history.value.map((h) => ({
      key: `history-${h.id}`,
      title: h.title,
      category: categoryLabel(h.item_type),
      summary: `${ACTION_LABEL[h.action] || h.action}${h.duration_seconds ? ` · ${h.duration_seconds}s` : ''}`,
      meta: formatDate(h.created_at || null),
      source: '我的学习记录',
      thumb: firstChar(h.title),
      tone: toneOf(h.title),
    }))
  }

  return favorites.value.map((f) => ({
    key: `fav-${f.id}`,
    title: f.title,
    category: categoryLabel(f.item_type),
    summary: f.summary,
    meta: formatDate(f.created_at),
    source: '我的收藏',
    thumb: firstChar(categoryLabel(f.item_type)),
    tone: toneOf(categoryLabel(f.item_type)),
    faved: true,
    toggleFav: () => void unfav(f),
    open: () => {
      void trackResource({ item_type: f.item_type, item_id: f.item_id, action: 'view' }).catch(() => {})
      openLink(f.link)
    },
    openLabel: '查看 →',
  }))
})

async function loadFavorites() {
  try {
    favorites.value = await getFavorites()
    favMap.value = {}
    for (const f of favorites.value) favMap.value[`${f.item_type}:${f.item_id}`] = f.id
  } catch { favorites.value = [] }
}

async function loadStudy() {
  try {
    studyResources.value = await getStudyResources({
      category: studyCategory.value === '全部' ? undefined : studyCategory.value,
    })
  } catch { studyResources.value = [] }
}
function setStudyCategory(c: string) {
  studyCategory.value = c
  void loadStudy()
}

async function loadRecommend() {
  recoLoading.value = true
  try { recommends.value = await getRecommend(8) } catch { recommends.value = [] } finally { recoLoading.value = false }
}

async function toggleFav(r: RecommendItem) {
  const key = `${r.item_type}:${r.item_id}`
  try {
    if (favMap.value[key]) await removeFavorite(favMap.value[key])
    else await addFavorite({ item_type: r.item_type, item_id: r.item_id, title: r.title, category: r.category, summary: r.summary, link: r.link })
    await loadFavorites()
  } catch { ElMessage.error('操作失败') }
}
async function toggleFeedFav(f: FeedItem) {
  const key = `${f.source_type}:${f.id}`
  try {
    if (favMap.value[key]) await removeFavorite(favMap.value[key])
    else await addFavorite({ item_type: f.source_type, item_id: f.id, title: f.title, category: f.source_name, summary: f.summary, link: f.link })
    await loadFavorites()
  } catch { ElMessage.error('操作失败') }
}
async function toggleStudyFav(r: StudyResource) {
  const key = `study:${r.id}`
  try {
    if (favMap.value[key]) await removeFavorite(favMap.value[key])
    else await addFavorite({
      item_type: 'study', item_id: r.id, title: r.title, category: r.category,
      summary: r.description, link: r.file_url || r.link_url,
    })
    if (!favMap.value[key]) {
      void trackResource({ item_type: 'study', item_id: r.id, action: 'favorite' }).catch(() => {})
    }
    await loadFavorites()
  } catch { ElMessage.error('操作失败') }
}
async function unfav(f: Favorite) {
  try { await removeFavorite(f.id); await loadFavorites() } catch { ElMessage.error('操作失败') }
}

async function search() {
  if (!keyword.value.trim()) { tab.value = 'knowledge'; return }
  tab.value = 'knowledge'
  searched.value = true
  hits.value = await searchKnowledge(keyword.value.trim(), 10)
}
function quickSearch(k: string) { keyword.value = k; void search() }

async function loadAccounts() {
  try {
    accounts.value = await getFeedAccounts()
    if (activeAccountId.value == null) activeAccountId.value = accounts.value[0]?.id ?? null
  } catch { accounts.value = [] }
}
async function loadFeeds() {
  if (activeAccountId.value == null) { feeds.value = []; return }
  try { feeds.value = await getFeeds({ account_id: activeAccountId.value, limit: 20 }) } catch { feeds.value = [] }
}
function selectAccount(id: number) { activeAccountId.value = id; void loadFeeds() }
async function refreshFeedsNow() {
  refreshing.value = true
  try {
    await refreshFeeds('all')
    await loadFeeds()
    ElMessage.success('已刷新')
  } catch { ElMessage.warning('刷新失败，请稍后再试') } finally { refreshing.value = false }
}
async function loadHistory() {
  try { history.value = await getLearningHistory(100) } catch { /* 记录为空不影响页面 */ }
}

function switchTab(key: TabKey) {
  tab.value = key
  if (key === 'feeds' && !feeds.value.length) void loadFeeds()
  if (key === 'history') void loadHistory()
}

onMounted(async () => {
  await Promise.all([loadFavorites(), loadRecommend(), loadStudy(), loadAccounts()])
  if (activeAccountId.value != null) await loadFeeds()
})
</script>

<style scoped>
.stu-resources { padding-top: 24px; }

.hub-head {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 20px;
  margin-bottom: 18px;
}
.hub-kicker {
  display: block;
  margin-bottom: 8px;
  color: var(--stu-primary, #4d6bfe);
  font-size: 10.5px;
  font-weight: 750;
  letter-spacing: 2.6px;
}
.hub-head h1 {
  margin: 0;
  color: var(--stu-ink, #111318);
  font-size: 28px;
  line-height: 1.2;
  font-weight: 750;
  letter-spacing: -0.03em;
}
.hub-head p {
  margin: 7px 0 0;
  color: var(--stu-muted, #6b7280);
  font-size: 13px;
  line-height: 1.6;
}
.hub-head-actions { display: flex; align-items: center; gap: 8px; flex-shrink: 0; }

.hub-surface {
  background: var(--stu-surface, #fff);
  border: 1px solid var(--stu-border, #e9ebee);
  border-radius: var(--stu-radius-lg, 20px);
  box-shadow: var(--stu-shadow-sm, 0 1px 2px rgba(17, 19, 24, .04));
  overflow: hidden;
}
.hub-toolbar {
  display: flex;
  align-items: center;
  gap: 20px;
  min-height: 58px;
  padding: 0 22px;
  border-bottom: 1px solid var(--stu-border, #e9ebee);
}
.hub-tabs {
  display: flex;
  align-items: stretch;
  gap: 24px;
  min-width: 0;
  margin-right: auto;
  overflow-x: auto;
  scrollbar-width: none;
}
.hub-tabs::-webkit-scrollbar { display: none; }
.hub-tab {
  position: relative;
  flex-shrink: 0;
  padding: 18px 0 16px;
  border: 0;
  background: transparent;
  color: var(--stu-muted, #6b7280);
  font-family: inherit;
  font-size: 13.5px;
  font-weight: 600;
  line-height: 1;
  white-space: nowrap;
  cursor: pointer;
  transition: color .2s ease;
}
.hub-tab::after {
  content: '';
  position: absolute;
  left: 50%;
  bottom: 0;
  width: 0;
  height: 3px;
  border-radius: 3px 3px 0 0;
  background: var(--stu-ink, #111318);
  transform: translateX(-50%);
  transition: width .24s var(--stu-ease, ease);
}
.hub-tab:hover { color: var(--stu-ink, #111318); }
.hub-tab.is-active { color: var(--stu-ink, #111318); font-weight: 700; }
.hub-tab.is-active::after { width: 22px; }

.hub-search {
  display: flex;
  align-items: center;
  gap: 7px;
  flex: 0 0 270px;
  height: 36px;
  padding: 0 12px;
  border: 1px solid transparent;
  border-radius: var(--stu-radius-pill, 999px);
  background: #f3f4f6;
  color: var(--stu-subtle, #9aa0a6);
  transition: background .2s ease, border-color .2s ease;
}
.hub-search:focus-within {
  border-color: var(--stu-ink, #111318);
  background: #fff;
}
.hub-search input {
  flex: 1;
  min-width: 0;
  border: 0;
  outline: none;
  background: transparent;
  color: var(--stu-ink, #111318);
  font-family: inherit;
  font-size: 12.5px;
}
.hub-search input::placeholder { color: var(--stu-subtle, #9aa0a6); }
.hub-search input::-webkit-search-cancel-button { display: none; }
.hub-search-clear {
  border: 0;
  background: none;
  padding: 0 2px;
  color: var(--stu-subtle, #9aa0a6);
  font-size: 16px;
  line-height: 1;
  cursor: pointer;
}
.hub-search-clear:hover { color: var(--stu-ink, #111318); }

.hub-subbar {
  display: flex;
  align-items: center;
  gap: 7px;
  flex-wrap: wrap;
  padding: 12px 22px;
  border-bottom: 1px solid var(--stu-border, #e9ebee);
  background: #fbfcfd;
}
.hub-chip {
  height: 28px;
  padding: 0 12px;
  border: 1px solid var(--stu-border, #e9ebee);
  border-radius: var(--stu-radius-pill, 999px);
  background: #fff;
  color: var(--stu-muted, #6b7280);
  font-family: inherit;
  font-size: 11.5px;
  font-weight: 550;
  cursor: pointer;
  transition: background .18s ease, border-color .18s ease, color .18s ease;
}
.hub-chip:hover { border-color: #d7dbe2; color: var(--stu-ink, #111318); }
.hub-chip.is-active {
  border-color: var(--stu-ink, #111318);
  background: var(--stu-ink, #111318);
  color: #fff;
}

.hub-feed { display: flex; flex-direction: column; }
.hub-row {
  display: flex;
  align-items: flex-start;
  gap: 18px;
  padding: 16px 22px;
  border-bottom: 1px solid #f0f0f0;
  transition: background .18s ease;
}
.hub-row:last-child { border-bottom: 0; }
.hub-row:hover { background: #fafbfc; }
.hub-row:hover .hub-row-title { color: var(--stu-primary, #4d6bfe); }
.hub-row-body { flex: 1; min-width: 0; }
.hub-eyebrow {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-bottom: 6px;
  color: var(--stu-subtle, #9aa0a6);
  font-size: 11.5px;
  line-height: 1.4;
}
.hub-cat { color: var(--stu-primary, #4d6bfe); font-weight: 650; }
.hub-dot { color: #d1d5db; }
.hub-row-title {
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  margin: 0;
  color: var(--stu-ink, #111318);
  font-size: 16.5px;
  line-height: 1.5;
  font-weight: 600;
  letter-spacing: -0.005em;
  transition: color .18s ease;
}
.hub-row-desc {
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  max-width: 880px;
  margin: 5px 0 0;
  color: var(--stu-muted, #6b7280);
  font-size: 12.5px;
  line-height: 1.65;
}
.hub-row-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-top: 8px;
  color: var(--stu-subtle, #9aa0a6);
  font-size: 11.5px;
}
.hub-source { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.hub-row-actions { display: flex; align-items: center; gap: 14px; flex-shrink: 0; }
.hub-row-actions button {
  border: 0;
  background: none;
  padding: 2px 0;
  color: var(--stu-muted, #6b7280);
  font-family: inherit;
  font-size: 11.5px;
  font-weight: 550;
  cursor: pointer;
}
.hub-row-actions button:hover { color: var(--stu-ink, #111318); }
.hub-row-actions button.is-on { color: var(--stu-primary, #4d6bfe); }
.hub-row-actions button.is-primary { color: var(--stu-primary, #4d6bfe); font-weight: 650; }

.hub-thumb {
  flex: 0 0 120px;
  width: 120px;
  height: 72px;
  border-radius: 11px;
  overflow: hidden;
  display: grid;
  place-items: center;
  font-size: 22px;
  font-weight: 720;
  letter-spacing: 2px;
  user-select: none;
}
.hub-thumb img { width: 100%; height: 100%; object-fit: cover; display: block; }
.tone-0 { background: #eef2ff; color: #4d6bfe; }
.tone-1 { background: #f2f3f5; color: #374151; }
.tone-2 { background: #ecfdf3; color: #16a34a; }
.tone-3 { background: #fffaeb; color: #d97706; }
.tone-4 { background: #fdf2f8; color: #db2777; }

.hub-skeleton { padding: 4px 0; }
.hub-skeleton-row {
  display: flex;
  align-items: flex-start;
  gap: 20px;
  padding: 18px 22px;
  border-bottom: 1px solid #f0f0f0;
}
.hub-skeleton-row:last-child { border-bottom: 0; }
.hub-skeleton-copy { flex: 1; display: flex; flex-direction: column; gap: 9px; padding-top: 3px; }
.sk-line {
  display: block;
  height: 11px;
  border-radius: 6px;
  background: #f0f2f5;
  animation: hubPulse 1.4s ease-in-out infinite;
}
.sk-line.w30 { width: 30%; }
.sk-line.w85 { width: 85%; height: 16px; }
.sk-line.w60 { width: 60%; }
.hub-skeleton-thumb {
  flex: 0 0 120px;
  width: 120px;
  height: 72px;
  border-radius: 11px;
  background: #f0f2f5;
  animation: hubPulse 1.4s ease-in-out infinite;
}
@keyframes hubPulse { 0%, 100% { opacity: 1; } 50% { opacity: .55; } }

.hub-hot { display: flex; align-items: center; gap: 7px; flex-wrap: wrap; justify-content: center; }
.hub-hot span { color: var(--stu-subtle, #9aa0a6); font-size: 11.5px; }
.hub-hot button {
  border: 0;
  background: none;
  padding: 0;
  color: var(--stu-muted, #6b7280);
  font-family: inherit;
  font-size: 11.5px;
  text-decoration: underline;
  text-underline-offset: 3px;
  cursor: pointer;
}
.hub-hot button:hover { color: var(--stu-primary, #4d6bfe); }

@media (max-width: 1023px) {
  .hub-toolbar { flex-wrap: wrap; gap: 0 20px; padding-bottom: 12px; }
  .hub-tabs { width: 100%; }
  .hub-search { flex: 1 1 100%; max-width: none; margin-bottom: 2px; }
}
@media (max-width: 767px) {
  .stu-resources { padding-top: 18px; }
  .hub-head h1 { font-size: 22px; }
  .hub-head-actions { display: none; }
  .hub-row { gap: 12px; padding: 15px 16px; }
  .hub-thumb { flex-basis: 96px; width: 96px; height: 62px; border-radius: 9px; font-size: 19px; }
  .hub-skeleton-thumb { flex-basis: 96px; width: 96px; height: 62px; }
  .hub-skeleton-row { padding: 15px 16px; }
  .hub-toolbar, .hub-subbar { padding-left: 16px; padding-right: 16px; }
}
@media (prefers-reduced-motion: reduce) {
  .hub-tab::after, .hub-row, .hub-row-title, .hub-chip { transition: none; }
  .sk-line, .hub-skeleton-thumb { animation: none; }
}
</style>