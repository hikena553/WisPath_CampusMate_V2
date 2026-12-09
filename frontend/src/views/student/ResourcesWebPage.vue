<template>
  <div class="stu-resources stu-page">
    <StuPageHeader title="学习资源" subtitle="专业课程、学习资料、时政信息与知识库检索">
      <template #actions>
        <StuButton variant="ghost" size="sm" :loading="refreshing" @click="refreshFeedsNow">刷新资讯</StuButton>
        <StuButton variant="primary" size="sm" @click="go('/student/ai')">让 AI 推荐</StuButton>
      </template>
    </StuPageHeader>

    <div class="res-search">
      <el-input v-model="keyword" placeholder="搜索课程、知识、时政资讯" clearable size="large" @keyup.enter="search" />
      <StuButton variant="primary" @click="search">搜索</StuButton>
    </div>
    <div class="res-hot">
      <span>热门：</span>
      <button v-for="k in hotKeywords" :key="k" type="button" @click="quickSearch(k)">{{ k }}</button>
    </div>

    <div class="res-tabs">
      <button v-for="t in tabs" :key="t.key" type="button" :class="{ 'is-active': tab === t.key }" @click="switchTab(t.key)">
        {{ t.label }}
      </button>
    </div>

    <div v-if="tab === 'recommend'" class="res-grid">
      <StuCard v-for="r in recommends" :key="`${r.item_type}-${r.item_id}`" hover>
        <div class="res-card-head">
          <StuChip tone="primary">{{ r.category || categoryLabel(r.item_type) }}</StuChip>
          <button type="button" class="res-fav" :class="{ 'is-on': isFaved(r) }" @click="toggleFav(r)">
            {{ isFaved(r) ? '已收藏' : '收藏' }}
          </button>
        </div>
        <h3>{{ r.title }}</h3>
        <p>{{ r.summary || r.reason || '为你推荐的学习内容' }}</p>
        <div class="res-card-foot">
          <span>{{ r.source || '校园知识库' }}</span>
          <button type="button" @click="openLink(r.link)">查看 →</button>
        </div>
      </StuCard>
      <StuEmpty v-if="!recommends.length && !recoLoading" title="暂无推荐" description="多浏览和收藏资源后，AI 会为你生成推荐。" />
    </div>

    <div v-else-if="tab === 'study'" class="res-study">
      <div class="res-study-filter">
        <button v-for="c in studyCategories" :key="c" type="button" :class="{ 'is-active': studyCategory === c }" @click="setStudyCategory(c)">{{ c }}</button>
      </div>
      <div class="res-grid">
        <StuCard v-for="r in studyResources" :key="r.id" hover>
          <div class="res-card-head">
            <StuChip tone="primary">{{ r.category }}</StuChip>
            <button type="button" class="res-fav" :class="{ 'is-on': isStudyFaved(r) }" @click="toggleStudyFav(r)">
              {{ isStudyFaved(r) ? '已收藏' : '收藏' }}
            </button>
          </div>
          <h3>{{ r.title }}</h3>
          <p>{{ r.description || `${r.category} · ${studyTypeLabel(r.resource_type)}` }}</p>
          <div class="res-card-foot">
            <span>{{ r.course_id ? `课程 #${r.course_id}` : studyTypeLabel(r.resource_type) }}</span>
            <button type="button" @click="openLink(r.file_url || r.link_url)">查看 →</button>
          </div>
        </StuCard>
        <StuEmpty v-if="!studyResources.length" title="暂无课程资料" description="管理员发布专业课程、学习资料后会显示在这里。" />
      </div>
    </div>

    <div v-else-if="tab === 'knowledge'" class="res-knowledge">
      <StuCard v-for="(h, i) in hits" :key="i">
        <div class="res-card-head">
          <StuChip :tone="h.type === 'qa' ? 'primary' : 'neutral'">{{ h.type === 'qa' ? '知识问答' : '知识库文档' }}</StuChip>
          <span class="res-score">{{ h.score != null ? `相关度 ${h.score}` : '' }}</span>
        </div>
        <h3>{{ h.question || `文档片段 #${h.document_id || ''}` }}</h3>
        <p>{{ h.answer || h.content }}</p>
      </StuCard>
      <StuEmpty v-if="!hits.length" :title="searched ? '没有找到相关内容' : '输入关键词检索知识库'" description="试试“图书馆”“奖学金”“请假流程”。" />
    </div>

    <div v-else-if="tab === 'feeds'" class="res-feeds">
      <div class="res-channels">
        <button v-for="a in accounts" :key="a.id" type="button" :class="{ 'is-active': activeAccountId === a.id }" @click="selectAccount(a.id)">
          {{ a.name }}
        </button>
      </div>
      <StuCard v-for="f in feeds" :key="f.id" hover>
        <div class="res-card-head">
          <StuChip tone="neutral">{{ f.source_name || f.source_type }}</StuChip>
          <span class="res-score">{{ formatDate(f.published_at) }}</span>
        </div>
        <h3>{{ f.title }}</h3>
        <p>{{ f.summary || f.author || '点击查看原文' }}</p>
        <div class="res-card-foot">
          <button type="button" class="res-fav" :class="{ 'is-on': isFeedFaved(f) }" @click="toggleFeedFav(f)">
            {{ isFeedFaved(f) ? '已收藏' : '收藏' }}
          </button>
          <button type="button" @click="openLink(f.link)">原文 →</button>
        </div>
      </StuCard>
      <StuEmpty v-if="!feeds.length" title="暂无资讯" description="管理员配置资讯账号后，这里会展示最新内容。" />
    </div>

    <div v-else class="res-favs">
      <StuCard v-for="f in favorites" :key="f.id">
        <div class="res-card-head">
          <StuChip tone="neutral">{{ categoryLabel(f.item_type) }}</StuChip>
          <button type="button" class="res-fav is-on" @click="unfav(f)">取消收藏</button>
        </div>
        <h3>{{ f.title }}</h3>
        <p>{{ f.summary || '已收藏的学习内容' }}</p>
        <div class="res-card-foot">
          <span>{{ formatDate(f.created_at) }}</span>
          <button type="button" @click="openLink(f.link)">查看 →</button>
        </div>
      </StuCard>
      <StuEmpty v-if="!favorites.length" title="还没有收藏" description="看到好内容，点一下收藏就会出现在这里。" />
    </div>
  </div>
</template>

<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import StuPageHeader from '@/components/student/ui/StuPageHeader.vue'
import StuCard from '@/components/student/ui/StuCard.vue'
import StuButton from '@/components/student/ui/StuButton.vue'
import StuChip from '@/components/student/ui/StuChip.vue'
import StuEmpty from '@/components/student/ui/StuEmpty.vue'
import { searchKnowledge, type KnowledgeHit } from '@/api/knowledge'
import {
  addFavorite, getFavorites, getFeedAccounts, getFeeds, getRecommend, getStudyResources, refreshFeeds, removeFavorite,
  type Favorite, type FeedAccount, type FeedItem, type RecommendItem, type StudyResource,
} from '@/api/resources'

type TabKey = 'recommend' | 'study' | 'knowledge' | 'feeds' | 'favorites'
const tabs: { key: TabKey; label: string }[] = [
  { key: 'recommend', label: '为你推荐' },
  { key: 'study', label: '课程资料' },
  { key: 'knowledge', label: '知识库' },
  { key: 'feeds', label: '时政资讯' },
  { key: 'favorites', label: '我的收藏' },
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
const studyCategories = ['全部', '专业课程', '学习资料', '时政信息']
const studyCategory = ref('全部')


function go(path: string) { void router.push(path) }
function openLink(link?: string | null) { if (link) window.open(link, '_blank') }
function formatDate(t?: string | null) { return t ? String(t).slice(0, 10) : '' }
function categoryLabel(type: string) {
  return ({ knowledge: '学习资源', announcement: '校园公告', community: '社区热帖', campus: '校园信息', papers: 'AI 论文', news: '时政要闻', opensource: '开源项目' } as Record<string, string>)[type] || type
}
function isFaved(r: RecommendItem) { return !!favMap.value[`${r.item_type}:${r.item_id}`] }
function isFeedFaved(f: FeedItem) { return !!favMap.value[`${f.source_type}:${f.id}`] }
function isStudyFaved(r: StudyResource) { return !!favMap.value[`study:${r.id}`] }
function studyTypeLabel(t: string) { return ({ course: '课程', document: '文档', video: '视频', link: '外链' } as Record<string, string>)[t] || t }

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
function switchTab(key: TabKey) {
  tab.value = key
  if (key === 'feeds' && !feeds.value.length) void loadFeeds()
}

onMounted(async () => {
  await Promise.all([loadFavorites(), loadRecommend(), loadStudy(), loadAccounts()])
  if (activeAccountId.value != null) await loadFeeds()
})
</script>

<style scoped>
.stu-resources { padding-top: 28px; }
.res-search { display: flex; gap: 10px; max-width: 720px; }
.res-search :deep(.el-input__wrapper) { border-radius: 999px; box-shadow: 0 0 0 1px var(--stu-border) inset; }
.res-hot { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; margin: 10px 0 18px; font-size: 12px; color: var(--stu-subtle); }
.res-hot button { border: 0; background: none; color: var(--stu-muted); font-size: 12px; cursor: pointer; }
.res-hot button:hover { color: var(--stu-primary); }
.res-tabs { display: flex; gap: 6px; padding: 5px; background: #eef0f3; border-radius: 999px; width: fit-content; margin-bottom: 18px; }
.res-tabs button { border: 0; background: transparent; padding: 7px 14px; border-radius: 999px; font-size: 12.5px; color: var(--stu-muted); cursor: pointer; }
.res-tabs button.is-active { background: #fff; color: var(--stu-ink); font-weight: 650; box-shadow: 0 1px 2px rgba(17,19,24,.06); }
.res-study-filter { display: flex; gap: 6px; flex-wrap: wrap; margin-bottom: 12px; }
.res-study-filter button { border: 1px solid var(--stu-border); background: #fff; border-radius: 999px; padding: 5px 12px; font-size: 12px; color: var(--stu-muted); cursor: pointer; }
.res-study-filter button.is-active { background: var(--stu-ink); color: #fff; border-color: transparent; }
.res-grid, .res-knowledge, .res-feeds, .res-favs { display: grid; grid-template-columns: repeat(auto-fill, minmax(280px, 1fr)); gap: 14px; }
.res-study { display: flex; flex-direction: column; }
.res-study .res-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(280px, 1fr)); gap: 14px; }
.res-card-head { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.res-fav { border: 1px solid var(--stu-border); border-radius: 999px; background: #fff; padding: 3px 9px; font-size: 11px; color: var(--stu-muted); cursor: pointer; }
.res-fav.is-on { background: var(--stu-primary-weak); border-color: transparent; color: var(--stu-primary); }
.res-grid h3, .res-knowledge h3, .res-feeds h3, .res-favs h3 { margin: 12px 0 6px; font-size: 15px; color: var(--stu-ink); line-height: 1.4; }
.res-grid p, .res-knowledge p, .res-feeds p, .res-favs p { margin: 0; font-size: 12.5px; line-height: 1.6; color: var(--stu-muted); display: -webkit-box; -webkit-line-clamp: 3; -webkit-box-orient: vertical; overflow: hidden; }
.res-card-foot { display: flex; align-items: center; justify-content: space-between; gap: 8px; margin-top: 14px; padding-top: 10px; border-top: 1px solid #f1f2f4; font-size: 11.5px; color: var(--stu-subtle); }
.res-card-foot button { border: 0; background: none; color: var(--stu-primary); font-size: 12px; cursor: pointer; }
.res-score { font-size: 11px; color: var(--stu-subtle); }
.res-channels { grid-column: 1 / -1; display: flex; gap: 8px; overflow-x: auto; padding-bottom: 4px; }
.res-channels button { border: 1px solid var(--stu-border); background: #fff; border-radius: 999px; padding: 6px 12px; font-size: 12px; color: var(--stu-muted); white-space: nowrap; cursor: pointer; }
.res-channels button.is-active { background: var(--stu-ink); color: #fff; border-color: transparent; }
@media (max-width: 767px) {
  .stu-resources { padding-top: 18px; }
  .res-tabs { width: 100%; overflow-x: auto; }
}
</style>