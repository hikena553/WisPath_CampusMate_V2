<template>
  <div class="stu-community stu-page">
    <StuPageHeader title="学习圈子" subtitle="像贴吧一样加入圈子，交流学习、分享打卡与成长动态">
      <template #actions>
        <StuButton variant="ghost" size="sm" @click="go('/student/campus?tab=community')">全校社区</StuButton>
        <StuButton variant="primary" size="sm" @click="createOpen = true">创建圈子</StuButton>
      </template>
    </StuPageHeader>

    <div class="community-layout">
      <aside class="circle-side">
        <StuCard>
          <StuSectionHeader title="我的圈子" subtitle="加入后可圈内发帖" />
          <button type="button" class="circle-row" :class="{ 'is-active': activeCircleId === null }" @click="selectCircle(null)">
            <span class="circle-glyph">广</span>
            <span class="circle-main"><b>全校广场</b><em>所有公开动态</em></span>
          </button>
          <div
            v-for="c in myCircles"
            :key="c.id"
            class="circle-row"
            :class="{ 'is-active': activeCircleId === c.id }"
            role="button"
            tabindex="0"
            @click="selectCircle(c.id)"
            @keydown.enter="selectCircle(c.id)"
          >
            <span class="circle-glyph">{{ c.name.slice(0, 1) }}</span>
            <span class="circle-main"><b>{{ c.name }}</b><em>{{ c.member_count }} 人 · {{ c.category }}</em></span>
            <button
              v-if="!c.is_owner"
              type="button"
              class="circle-leave"
              @click.stop="leave(c)"
            >退出</button>
          </div>
          <p v-if="!myCircles.length" class="circle-quiet">还没有加入圈子，去右侧发现一个吧。</p>
        </StuCard>

        <StuCard>
          <StuSectionHeader title="发现圈子" subtitle="加入感兴趣的学习圈子" />
          <div v-for="c in discoverCircles" :key="c.id" class="discover-row">
            <div class="discover-main">
              <b>{{ c.name }}</b>
              <p>{{ c.description || `${c.member_count} 人 · ${c.category}` }}</p>
            </div>
            <button type="button" class="discover-btn" @click="join(c)">加入</button>
          </div>
          <p v-if="!discoverCircles.length" class="circle-quiet">暂无更多圈子</p>
        </StuCard>
      </aside>

      <main class="feed-main">
        <StuCard>
          <div class="feed-head">
            <div>
              <h2>{{ activeCircle?.name || '全校广场' }}</h2>
              <p>{{ activeCircle?.description || '看看大家最近在学什么、分享什么。' }}</p>
            </div>
            <div class="feed-actions">
              <StuChip v-if="activeCircle" tone="neutral">{{ activeCircle.member_count }} 人</StuChip>
              <StuButton
                variant="primary"
                size="sm"
                :disabled="!!activeCircle && !activeCircle.joined"
                @click="openCompose"
              >
                {{ activeCircle && !activeCircle.joined ? '加入后可发帖' : '发帖' }}
              </StuButton>
            </div>
          </div>
          <div class="feed-tabs">
            <button v-for="c in categories" :key="c" type="button" :class="{ 'is-active': category === c }" @click="setCategory(c)">
              {{ c }}
            </button>
          </div>
        </StuCard>

        <div v-if="loading" class="feed-list"><StuSkeleton :rows="3" :height="120" /></div>
        <div v-else-if="posts.length" class="feed-list">
          <StuCard v-for="p in posts" :key="p.id" hover>
            <div class="post-head">
              <el-avatar :size="34" :src="p.author_avatar || ''">{{ p.author_name?.[0] }}</el-avatar>
              <div class="post-who">
                <b>{{ p.author_name || '匿名同学' }}</b>
                <span>{{ formatTime(p.created_at) }}<template v-if="p.circle_name"> · {{ p.circle_name }}</template></span>
              </div>
              <StuChip tone="neutral">{{ p.category }}</StuChip>
            </div>
            <h3>{{ p.title }}</h3>
            <p class="post-content">{{ p.content }}</p>
            <div v-if="p.images?.length" class="post-images">
              <img v-for="img in p.images.slice(0, 3)" :key="img" :src="img" alt="" />
            </div>
            <div class="post-actions">
              <button type="button" :class="{ 'is-on': p.liked }" @click="like(p)">赞 {{ p.like_count }}</button>
              <span>评论 {{ p.comment_count }}</span>
              <span>浏览 {{ p.view_count }}</span>
            </div>
          </StuCard>
        </div>
        <StuEmpty v-else title="这个圈子还没有帖子" description="来发第一条学习动态吧。">
          <template #action>
            <StuButton variant="soft" size="sm" :disabled="!!activeCircle && !activeCircle.joined" @click="openCompose">发帖</StuButton>
          </template>
        </StuEmpty>
      </main>
    </div>

    <el-dialog v-model="createOpen" title="创建学习圈子" width="440px">
      <el-form label-width="76px">
        <el-form-item label="圈子名称"><el-input v-model="circleForm.name" maxlength="30" /></el-form-item>
        <el-form-item label="分类">
          <el-select v-model="circleForm.category" style="width: 100%">
            <el-option label="学习" value="学习" />
            <el-option label="考研" value="考研" />
            <el-option label="竞赛" value="竞赛" />
            <el-option label="打卡" value="打卡" />
            <el-option label="其他" value="其他" />
          </el-select>
        </el-form-item>
        <el-form-item label="简介"><el-input v-model="circleForm.description" type="textarea" :rows="3" maxlength="300" show-word-limit /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="createOpen = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submitCircle">创建</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="composeOpen" title="发布动态" width="520px">
      <el-form label-width="66px">
        <el-form-item label="圈子">
          <span class="compose-circle">{{ activeCircle?.name || '全校广场' }}</span>
        </el-form-item>
        <el-form-item label="分区">
          <el-select v-model="postForm.category" style="width: 100%">
            <el-option v-for="c in categories" :key="c" :label="c" :value="c" />
          </el-select>
        </el-form-item>
        <el-form-item label="标题"><el-input v-model="postForm.title" maxlength="100" show-word-limit /></el-form-item>
        <el-form-item label="内容">
          <el-input v-model="postForm.content" type="textarea" :rows="6" maxlength="2000" show-word-limit placeholder="分享学习进度、打卡记录或问题…" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="composeOpen = false">取消</el-button>
        <el-button type="primary" :loading="publishing" @click="publish">发布</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import StuPageHeader from '@/components/student/ui/StuPageHeader.vue'
import StuCard from '@/components/student/ui/StuCard.vue'
import StuSectionHeader from '@/components/student/ui/StuSectionHeader.vue'
import StuButton from '@/components/student/ui/StuButton.vue'
import StuChip from '@/components/student/ui/StuChip.vue'
import StuEmpty from '@/components/student/ui/StuEmpty.vue'
import StuSkeleton from '@/components/student/ui/StuSkeleton.vue'
import {
  createCircle, createPost, getCircles, getPosts, joinCircle, leaveCircle, toggleLike,
  type CommunityCircle, type CommunityPost,
} from '@/api/community'

const router = useRouter()
const categories = ['全部', '学习', '打卡', '提问', '分享', '求助']
const circles = ref<CommunityCircle[]>([])
const posts = ref<CommunityPost[]>([])
const activeCircleId = ref<number | null>(null)
const category = ref('全部')
const loading = ref(true)
const createOpen = ref(false)
const composeOpen = ref(false)
const saving = ref(false)
const publishing = ref(false)
const circleForm = ref({ name: '', description: '', category: '学习' })
const postForm = ref({ title: '', content: '', category: '分享' })

const activeCircle = computed(() => circles.value.find((c) => c.id === activeCircleId.value) || null)
const myCircles = computed(() => circles.value.filter((c) => c.joined || c.is_owner))
const discoverCircles = computed(() => circles.value.filter((c) => !c.joined && !c.is_owner))

function go(path: string) { void router.push(path) }
function formatTime(t: string | null) {
  if (!t) return ''
  const d = new Date(t)
  if (Number.isNaN(d.getTime())) return ''
  const diff = Date.now() - d.getTime()
  const min = Math.floor(diff / 60000)
  if (min < 1) return '刚刚'
  if (min < 60) return `${min}分钟前`
  if (min < 1440) return `${Math.floor(min / 60)}小时前`
  return `${d.getMonth() + 1}月${d.getDate()}日`
}

async function loadCircles() {
  try { circles.value = await getCircles() } catch { circles.value = [] }
}
async function loadPosts() {
  loading.value = true
  try {
    posts.value = await getPosts({
      circle_id: activeCircleId.value ?? undefined,
      category: category.value === '全部' ? undefined : category.value,
      page_size: 30,
    })
  } catch { posts.value = [] } finally { loading.value = false }
}
function selectCircle(id: number | null) {
  activeCircleId.value = id
  void loadPosts()
}
function setCategory(c: string) { category.value = c; void loadPosts() }

async function join(c: CommunityCircle) {
  try {
    const updated = await joinCircle(c.id)
    Object.assign(c, updated)
    ElMessage.success(`已加入「${c.name}」`)
    await loadPosts()
  } catch (e: any) { ElMessage.error(e?.response?.data?.detail || '加入失败') }
}
async function leave(c: CommunityCircle) {
  try {
    const updated = await leaveCircle(c.id)
    Object.assign(c, updated)
    if (activeCircleId.value === c.id) selectCircle(null)
  } catch (e: any) { ElMessage.error(e?.response?.data?.detail || '退出失败') }
}

async function submitCircle() {
  if (circleForm.value.name.trim().length < 2) { ElMessage.warning('圈子名称至少 2 个字'); return }
  saving.value = true
  try {
    const c = await createCircle({
      name: circleForm.value.name.trim(),
      description: circleForm.value.description.trim() || null,
      category: circleForm.value.category,
    })
    circles.value.unshift(c)
    createOpen.value = false
    circleForm.value = { name: '', description: '', category: '学习' }
    ElMessage.success('圈子已创建')
    selectCircle(c.id)
  } catch (e: any) { ElMessage.error(e?.response?.data?.detail || '创建失败') } finally { saving.value = false }
}

function openCompose() {
  if (activeCircle.value && !activeCircle.value.joined) return
  postForm.value = { title: '', content: '', category: '分享' }
  composeOpen.value = true
}
async function publish() {
  if (!postForm.value.title.trim() || !postForm.value.content.trim()) {
    ElMessage.warning('请填写标题和内容')
    return
  }
  publishing.value = true
  try {
    await createPost({
      category: postForm.value.category,
      title: postForm.value.title.trim(),
      content: postForm.value.content.trim(),
      circle_id: activeCircleId.value,
    })
    composeOpen.value = false
    ElMessage.success('已发布')
    await loadPosts()
  } catch (e: any) { ElMessage.error(e?.response?.data?.detail || '发布失败') } finally { publishing.value = false }
}
async function like(p: CommunityPost) {
  try {
    const r = await toggleLike(p.id)
    p.liked = r.liked
    p.like_count = r.count
  } catch { /* ignore */ }
}

onMounted(async () => {
  await loadCircles()
  await loadPosts()
})
</script>

<style scoped>
.stu-community { padding-top: 28px; }
.community-layout { display: grid; grid-template-columns: 300px minmax(0, 1fr); gap: 16px; align-items: start; }
.circle-side, .feed-main { display: flex; flex-direction: column; gap: 16px; }
.circle-row { width: 100%; display: flex; align-items: center; gap: 10px; padding: 9px 8px; border: 0; border-radius: 11px; background: transparent; text-align: left; cursor: pointer; }
.circle-row:hover { background: #f7f8fa; }
.circle-row.is-active { background: var(--stu-primary-weak, #eef2ff); }
.circle-glyph { flex: 0 0 30px; width: 30px; height: 30px; display: inline-flex; align-items: center; justify-content: center; border-radius: 9px; background: #f1f3f5; font-size: 12px; font-weight: 700; color: var(--stu-ink-2); }
.circle-row.is-active .circle-glyph { background: #fff; color: var(--stu-primary); }
.circle-main { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.circle-main b { font-size: 13px; color: var(--stu-ink); }
.circle-main em { font-style: normal; font-size: 11px; color: var(--stu-subtle); }
.circle-leave { flex: 0 0 auto; border: 0; background: none; color: var(--stu-subtle); font-size: 11px; cursor: pointer; padding: 2px 4px; }
.circle-leave:hover { color: var(--stu-danger); }
.circle-quiet { margin: 10px 0 0; font-size: 12px; color: var(--stu-subtle); }
.discover-row { display: flex; align-items: center; justify-content: space-between; gap: 10px; padding: 10px 0; border-top: 1px solid #f1f2f4; }
.discover-row:first-of-type { border-top: 0; }
.discover-main { min-width: 0; }
.discover-main b { font-size: 13px; color: var(--stu-ink); }
.discover-main p { margin: 3px 0 0; font-size: 11.5px; color: var(--stu-muted); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.discover-btn { flex: 0 0 auto; border: 1px solid var(--stu-border); background: #fff; border-radius: 999px; padding: 4px 10px; font-size: 11.5px; color: var(--stu-primary); cursor: pointer; }
.feed-head { display: flex; justify-content: space-between; gap: 14px; align-items: flex-start; }
.feed-head h2 { margin: 0; font-size: 20px; color: var(--stu-ink); }
.feed-head p { margin: 5px 0 0; font-size: 12.5px; color: var(--stu-muted); }
.feed-actions { display: flex; align-items: center; gap: 8px; }
.feed-tabs { display: flex; gap: 4px; flex-wrap: wrap; margin-top: 14px; }
.feed-tabs button { border: 0; background: #f5f6f8; border-radius: 999px; padding: 5px 11px; font-size: 12px; color: var(--stu-muted); cursor: pointer; }
.feed-tabs button.is-active { background: var(--stu-ink); color: #fff; }
.feed-list { display: flex; flex-direction: column; gap: 14px; }
.post-head { display: flex; align-items: center; gap: 10px; }
.post-who { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 2px; }
.post-who b { font-size: 13px; color: var(--stu-ink); }
.post-who span { font-size: 11px; color: var(--stu-subtle); }
.feed-list h3 { margin: 12px 0 6px; font-size: 16px; color: var(--stu-ink); }
.post-content { margin: 0; font-size: 13px; line-height: 1.7; color: var(--stu-ink-2); white-space: pre-wrap; }
.post-images { display: flex; gap: 6px; margin-top: 10px; }
.post-images img { width: 120px; height: 90px; object-fit: cover; border-radius: 10px; }
.post-actions { display: flex; gap: 16px; margin-top: 12px; padding-top: 10px; border-top: 1px solid #f1f2f4; font-size: 12px; color: var(--stu-muted); }
.post-actions button { border: 0; background: none; padding: 0; font-size: 12px; color: var(--stu-muted); cursor: pointer; }
.post-actions button.is-on { color: var(--stu-primary); }
.compose-circle { font-size: 13px; color: var(--stu-ink-2); }
@media (max-width: 1023px) {
  .community-layout { grid-template-columns: 1fr; }
}
@media (max-width: 767px) {
  .stu-community { padding-top: 18px; }
}
</style>