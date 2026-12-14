<template>
  <div class="stu-community stu-page">
    <header class="hub-head">
      <div class="hub-head-copy">
        <span class="hub-kicker">LEARNING COMMUNITY</span>
        <h1>学习社区</h1>
        <p>看看大家在学什么，也可以发一条自己的进度或问题。</p>
      </div>
      <div class="hub-head-actions">
        <button type="button" class="circle-switch" @click="circlePanelOpen = true">
          <span class="circle-mark">{{ (activeCircle?.name || '广').slice(0, 1) }}</span>
          <span class="circle-switch-text">
            <b>{{ activeCircle?.name || '全校广场' }}</b>
            <em>{{ activeCircle ? `${activeCircle.member_count} 人` : '所有公开动态' }}</em>
          </span>
          <el-icon :size="14"><ArrowDown /></el-icon>
        </button>
        <StuButton
          variant="primary"
          size="sm"
          :disabled="!!activeCircle && !activeCircle.joined"
          @click="openCompose"
        >
          {{ activeCircle && !activeCircle.joined ? '加入后可发帖' : '发帖' }}
        </StuButton>
      </div>
    </header>

    <section class="hub-surface">
      <div class="hub-toolbar">
        <div class="hub-tabs" role="tablist" aria-label="动态分类">
          <button
            v-for="c in categories"
            :key="c"
            type="button"
            class="hub-tab"
            :class="{ 'is-active': category === c }"
            role="tab"
            :aria-selected="category === c"
            @click="setCategory(c)"
          >{{ c }}</button>
        </div>
        <span class="hub-toolbar-note">{{ posts.length }} 条动态</span>
      </div>

      <div v-if="loading" class="post-skeleton" aria-hidden="true">
        <div v-for="i in 4" :key="i" class="post-skeleton-row">
          <div class="post-skeleton-head">
            <i class="sk-avatar" />
            <i class="sk-line w24" />
          </div>
          <i class="sk-line w70" />
          <i class="sk-line w92" />
          <i class="sk-line w55" />
        </div>
      </div>

      <div v-else-if="posts.length" class="community-feed">
        <article v-for="p in posts" :key="p.id" class="community-post">
          <header class="post-head">
            <el-avatar :size="36" :src="p.author_avatar || ''">{{ p.author_name?.[0] }}</el-avatar>
            <div class="post-who">
              <b>{{ p.author_name || '匿名同学' }}</b>
              <span>{{ formatTime(p.created_at) }}<template v-if="p.circle_name"> · {{ p.circle_name }}</template></span>
            </div>
            <span class="post-cat">{{ p.category }}</span>
          </header>

          <h2 class="post-title">{{ p.title }}</h2>
          <p v-if="previewContent(p.content)" class="post-content">{{ previewContent(p.content) }}</p>

          <div v-if="p.images?.length" class="post-gallery">
            <img v-for="img in p.images.slice(0, 3)" :key="img" :src="img" alt="" loading="lazy" />
          </div>

          <footer class="post-actions">
            <button type="button" :class="{ 'is-on': p.liked }" @click="like(p)">
              <el-icon :size="14"><Pointer /></el-icon>
              <span>{{ p.liked ? '已赞' : '赞' }} {{ p.like_count }}</span>
            </button>
            <span>
              <el-icon :size="14"><ChatDotRound /></el-icon>
              <span>评论 {{ p.comment_count }}</span>
            </span>
            <span>
              <el-icon :size="14"><View /></el-icon>
              <span>浏览 {{ p.view_count }}</span>
            </span>
          </footer>
        </article>
      </div>

      <StuEmpty v-else title="这里还没有动态" description="来发第一条学习进度、打卡或问题吧。">
        <template #action>
          <StuButton variant="soft" size="sm" :disabled="!!activeCircle && !activeCircle.joined" @click="openCompose">发帖</StuButton>
        </template>
      </StuEmpty>
    </section>

    <el-dialog v-model="circlePanelOpen" class="stu-hub-dialog" title="选择圈子" width="520px">
      <div class="circle-panel">
        <section class="circle-group">
          <h4>我的圈子</h4>
          <div class="circle-choice" :class="{ 'is-active': activeCircleId === null }">
            <button type="button" class="circle-choice-main" @click="chooseCircle(null)">
              <span class="circle-glyph">广</span>
              <span class="circle-text"><b>全校广场</b><em>所有公开动态</em></span>
            </button>
            <span v-if="activeCircleId === null" class="circle-current">当前</span>
          </div>
          <div
            v-for="c in myCircles"
            :key="c.id"
            class="circle-choice"
            :class="{ 'is-active': activeCircleId === c.id }"
          >
            <button type="button" class="circle-choice-main" @click="chooseCircle(c.id)">
              <span class="circle-glyph">{{ c.name.slice(0, 1) }}</span>
              <span class="circle-text"><b>{{ c.name }}</b><em>{{ c.member_count }} 人 · {{ c.category }}</em></span>
            </button>
            <span v-if="activeCircleId === c.id" class="circle-current">当前</span>
            <button v-else-if="!c.is_owner" type="button" class="circle-leave" @click="leave(c)">退出</button>
          </div>
          <p v-if="!myCircles.length" class="circle-quiet">还没有加入圈子，可以在下面发现一个。</p>
        </section>

        <section v-if="discoverCircles.length" class="circle-group">
          <h4>发现圈子</h4>
          <div v-for="c in discoverCircles" :key="c.id" class="circle-choice">
            <div class="circle-choice-main is-static">
              <span class="circle-glyph">{{ c.name.slice(0, 1) }}</span>
              <span class="circle-text"><b>{{ c.name }}</b><em>{{ c.description || `${c.member_count} 人 · ${c.category}` }}</em></span>
            </div>
            <button type="button" class="circle-join" @click="join(c)">加入</button>
          </div>
        </section>
      </div>
      <template #footer>
        <el-button @click="circlePanelOpen = false">关闭</el-button>
        <el-button type="primary" @click="openCreateFromPanel">创建圈子</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="createOpen" class="stu-hub-dialog" title="创建学习圈子" width="440px">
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

    <el-dialog v-model="composeOpen" class="stu-hub-dialog" title="发布动态" width="520px">
      <el-form label-width="66px">
        <el-form-item label="圈子">
          <span class="compose-circle">{{ activeCircle?.name || '全校广场' }}</span>
        </el-form-item>
        <el-form-item label="分区">
          <el-select v-model="postForm.category" style="width: 100%">
            <el-option v-for="c in categories.slice(1)" :key="c" :label="c" :value="c" />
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
import { ElMessage } from 'element-plus'
import { ArrowDown, ChatDotRound, Pointer, View } from '@element-plus/icons-vue'
import StuButton from '@/components/student/ui/StuButton.vue'
import StuEmpty from '@/components/student/ui/StuEmpty.vue'
import {
  createCircle, createPost, getCircles, getPosts, joinCircle, leaveCircle, toggleLike,
  type CommunityCircle, type CommunityPost,
} from '@/api/community'

const categories = ['全部', '学习', '打卡', '提问', '分享', '求助']
const circles = ref<CommunityCircle[]>([])
const posts = ref<CommunityPost[]>([])
const activeCircleId = ref<number | null>(null)
const category = ref('全部')
const loading = ref(true)
const circlePanelOpen = ref(false)
const createOpen = ref(false)
const composeOpen = ref(false)
const saving = ref(false)
const publishing = ref(false)
const circleForm = ref({ name: '', description: '', category: '学习' })
const postForm = ref({ title: '', content: '', category: '分享' })

const activeCircle = computed(() => circles.value.find((c) => c.id === activeCircleId.value) || null)
const myCircles = computed(() => circles.value.filter((c) => c.joined || c.is_owner))
const discoverCircles = computed(() => circles.value.filter((c) => !c.joined && !c.is_owner))

/** 信息流预览不展示裸链接与连续空白：资讯机器人会把完整 URL 写进正文，
    直接截断只会在第二行留下一个“...”。 */
function previewContent(text: string) {
  return (text || '')
    .replace(/https?:\/\/\S+/gi, '')
    .replace(/原文链接[：:]\s*/g, '')
    .replace(/\s+/g, ' ')
    .trim()
}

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
function chooseCircle(id: number | null) {
  selectCircle(id)
  circlePanelOpen.value = false
}
function setCategory(c: string) { category.value = c; void loadPosts() }

async function join(c: CommunityCircle) {
  try {
    const updated = await joinCircle(c.id)
    Object.assign(c, updated)
    ElMessage.success(`已加入「${c.name}」`)
    chooseCircle(c.id)
  } catch (e: any) { ElMessage.error(e?.response?.data?.detail || '加入失败') }
}
async function leave(c: CommunityCircle) {
  try {
    const updated = await leaveCircle(c.id)
    Object.assign(c, updated)
    if (activeCircleId.value === c.id) selectCircle(null)
  } catch (e: any) { ElMessage.error(e?.response?.data?.detail || '退出失败') }
}

function openCreateFromPanel() {
  circlePanelOpen.value = false
  createOpen.value = true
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
    chooseCircle(c.id)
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
.stu-community { padding-top: 24px; }

.circle-switch {
  display: flex;
  align-items: center;
  gap: 9px;
  height: 40px;
  padding: 0 12px 0 6px;
  border: 1px solid var(--stu-border, #e9ebee);
  border-radius: var(--stu-radius-pill, 999px);
  background: #fff;
  color: var(--stu-ink, #111318);
  font-family: inherit;
  cursor: pointer;
  transition: border-color .18s ease, box-shadow .18s ease;
}
.circle-switch:hover {
  border-color: #d5d9e0;
  box-shadow: var(--stu-shadow-sm, 0 1px 2px rgba(17, 19, 24, .04));
}
.circle-mark {
  display: grid;
  place-items: center;
  width: 28px;
  height: 28px;
  border-radius: 50%;
  background: linear-gradient(140deg, #4d6bfe, #7c5cff);
  color: #fff;
  font-size: 12px;
  font-weight: 700;
}
.circle-switch-text { display: flex; flex-direction: column; gap: 1px; text-align: left; }
.circle-switch-text b { font-size: 12.5px; line-height: 1.3; font-weight: 650; }
.circle-switch-text em { color: var(--stu-subtle, #9aa0a6); font-size: 10.5px; font-style: normal; }
.circle-switch > .el-icon { color: var(--stu-subtle, #9aa0a6); }

.community-feed { display: flex; flex-direction: column; }
.community-post {
  padding: 18px 22px;
  border-bottom: 1px solid #f0f0f0;
  transition: background .18s ease;
}
.community-post:last-child { border-bottom: 0; }
.community-post:hover { background: #fafbfc; }
.post-head { display: flex; align-items: center; gap: 10px; }
.post-who { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 2px; }
.post-who b { color: var(--stu-ink, #111318); font-size: 13px; font-weight: 650; }
.post-who span { color: var(--stu-subtle, #9aa0a6); font-size: 11px; }
.post-cat {
  flex-shrink: 0;
  padding: 3px 9px;
  border-radius: var(--stu-radius-pill, 999px);
  background: #f5f6f8;
  color: var(--stu-muted, #6b7280);
  font-size: 11px;
  font-weight: 550;
}
.post-title {
  margin: 14px 0 6px;
  color: var(--stu-ink, #111318);
  font-size: 18px;
  line-height: 1.45;
  font-weight: 650;
  letter-spacing: -0.01em;
}
.post-content {
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  max-width: 980px;
  margin: 0;
  color: var(--stu-ink-2, #374151);
  font-size: 13.5px;
  line-height: 1.7;
  white-space: normal;
}
.post-gallery { display: flex; gap: 8px; margin-top: 12px; overflow: hidden; }
.post-gallery img {
  width: 168px;
  height: 122px;
  object-fit: cover;
  border-radius: 11px;
  background: #f3f4f6;
}
.post-actions {
  display: flex;
  align-items: center;
  gap: 24px;
  margin-top: 14px;
  padding-top: 12px;
  border-top: 1px solid #f3f4f6;
  color: var(--stu-subtle, #9aa0a6);
  font-size: 12px;
}
.post-actions button,
.post-actions span {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}
.post-actions button {
  border: 0;
  background: none;
  padding: 0;
  color: var(--stu-subtle, #9aa0a6);
  font-family: inherit;
  font-size: 12px;
  cursor: pointer;
  transition: color .18s ease;
}
.post-actions button:hover { color: var(--stu-ink, #111318); }
.post-actions button.is-on { color: var(--stu-primary, #4d6bfe); }

.circle-panel { display: flex; flex-direction: column; gap: 22px; max-height: 52vh; overflow-y: auto; }
.circle-group h4 {
  margin: 0 0 8px;
  color: var(--stu-subtle, #9aa0a6);
  font-size: 11px;
  font-weight: 650;
  letter-spacing: 1px;
}
.circle-choice {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 7px 8px;
  border-radius: 12px;
  transition: background .18s ease;
}
.circle-choice:hover { background: #f7f8fa; }
.circle-choice.is-active { background: var(--stu-primary-weak, #eef2ff); }
.circle-choice-main {
  display: flex;
  flex: 1;
  align-items: center;
  gap: 10px;
  min-width: 0;
  border: 0;
  background: none;
  padding: 2px;
  text-align: left;
  font-family: inherit;
  cursor: pointer;
}
.circle-choice-main.is-static { cursor: default; }
.circle-glyph {
  flex: 0 0 34px;
  width: 34px;
  height: 34px;
  display: grid;
  place-items: center;
  border-radius: 10px;
  background: #f1f3f5;
  color: var(--stu-ink-2, #374151);
  font-size: 12px;
  font-weight: 700;
}
.circle-choice.is-active .circle-glyph { background: #fff; color: var(--stu-primary, #4d6bfe); }
.circle-text { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.circle-text b { color: var(--stu-ink, #111318); font-size: 13px; font-weight: 600; }
.circle-text em {
  overflow: hidden;
  color: var(--stu-subtle, #9aa0a6);
  font-size: 11px;
  font-style: normal;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.circle-current { flex-shrink: 0; color: var(--stu-primary, #4d6bfe); font-size: 11px; font-weight: 600; }
.circle-leave,
.circle-join {
  flex-shrink: 0;
  border: 0;
  background: none;
  padding: 4px 6px;
  color: var(--stu-subtle, #9aa0a6);
  font-family: inherit;
  font-size: 11.5px;
  cursor: pointer;
}
.circle-leave:hover { color: var(--stu-danger, #dc2626); }
.circle-join {
  padding: 5px 12px;
  border: 1px solid var(--stu-border, #e9ebee);
  border-radius: var(--stu-radius-pill, 999px);
  color: var(--stu-primary, #4d6bfe);
  font-weight: 550;
}
.circle-join:hover { border-color: #cbd5ff; background: var(--stu-primary-weak, #eef2ff); }
.circle-quiet { margin: 8px 0 0; color: var(--stu-subtle, #9aa0a6); font-size: 12px; }
.compose-circle { color: var(--stu-ink-2, #374151); font-size: 13px; }

.post-skeleton { padding: 4px 0; }
.post-skeleton-row { padding: 20px 22px; border-bottom: 1px solid #f0f0f0; }
.post-skeleton-row:last-child { border-bottom: 0; }
.post-skeleton-head { display: flex; align-items: center; gap: 10px; margin-bottom: 13px; }
.sk-avatar { width: 36px; height: 36px; border-radius: 50%; background: #f0f2f5; animation: postPulse 1.4s ease-in-out infinite; }
.sk-line {
  display: block;
  height: 11px;
  margin-bottom: 9px;
  border-radius: 6px;
  background: #f0f2f5;
  animation: postPulse 1.4s ease-in-out infinite;
}
.sk-line.w24 { width: 24%; margin-bottom: 0; }
.sk-line.w70 { width: 70%; height: 16px; }
.sk-line.w92 { width: 92%; }
.sk-line.w55 { width: 55%; margin-bottom: 0; }
@keyframes postPulse { 0%, 100% { opacity: 1; } 50% { opacity: .55; } }

@media (max-width: 767px) {
  .stu-community { padding-top: 18px; }
  .community-post { padding: 16px; }
  .post-gallery img { width: 130px; height: 96px; }
  .post-skeleton-row { padding: 16px; }
}
@media (prefers-reduced-motion: reduce) {
  .community-post, .post-actions button, .circle-choice { transition: none; }
  .sk-avatar, .sk-line { animation: none; }
}
</style>