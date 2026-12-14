<template>
  <el-drawer
    :model-value="modelValue"
    title="互动消息"
    size="400px"
    append-to-body
    class="community-interact-drawer"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <div class="ci-head">
      <span>对我帖子的互动</span>
      <button v-if="hasUnread" type="button" class="ci-readall" @click="readAll">全部已读</button>
    </div>

    <div v-if="loading" class="ci-empty"><p>加载中…</p></div>
    <div v-else-if="!items.length" class="ci-empty">
      <p>还没有互动消息</p>
      <span>点赞、收藏、评论和新粉丝都会汇总在这里</span>
    </div>
    <div v-else class="ci-list">
      <button
        v-for="m in items"
        :key="m.id"
        type="button"
        :class="['ci-row', { unread: !m.is_read }]"
        @click="openItem(m)"
      >
        <el-avatar :size="38" :src="m.actor_avatar || undefined">
          {{ (m.actor_name || '同学').slice(0, 1) }}
        </el-avatar>
        <div class="ci-main">
          <div class="ci-line">
            <b>{{ m.actor_name || '同学' }}</b>
            <span>{{ actionLabel(m.kind) }}</span>
            <span v-if="m.post_title" class="ci-post">《{{ m.post_title }}》</span>
          </div>
          <p v-if="m.kind === 'comment' && m.content" class="ci-quote">{{ m.content }}</p>
          <span class="ci-time">{{ formatTime(m.created_at) }}</span>
        </div>
        <i v-if="!m.is_read" class="ci-dot" aria-hidden="true" />
      </button>
    </div>
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { getForumMessages, markForumRead, type ForumKind, type ForumMessageOut } from '@/api/social'
import { getPost, type CommunityPost } from '@/api/community'
import { openUserHomepage } from '@/composables/useUserHomepage'
import { useUnreadSummary } from '@/composables/useUnreadSummary'

const props = defineProps<{ modelValue: boolean }>()
const emit = defineEmits<{
  'update:modelValue': [value: boolean]
  'open-post': [post: CommunityPost]
  read: []
}>()

const { refresh: refreshUnread } = useUnreadSummary()
const items = ref<ForumMessageOut[]>([])
const loading = ref(false)
const hasUnread = computed(() => items.value.some((m) => !m.is_read))

function actionLabel(kind: ForumKind) {
  return ({
    like: '赞了你的帖子',
    favorite: '收藏了你的帖子',
    comment: '评论了你的帖子',
    follow: '关注了你',
  } as Record<ForumKind, string>)[kind] || '与你互动'
}

function formatTime(value?: string | null) {
  if (!value) return ''
  const text = value.replace('T', ' ')
  return text.length >= 16 ? text.slice(5, 16) : text.slice(5, 10)
}

async function load() {
  loading.value = true
  try {
    items.value = await getForumMessages({ limit: 50 })
  } catch {
    items.value = []
    ElMessage.error('互动消息加载失败')
  } finally {
    loading.value = false
  }
}

async function readAll() {
  try {
    await markForumRead()
    items.value = items.value.map((m) => ({ ...m, is_read: true }))
    emit('read')
    void refreshUnread()
  } catch {
    ElMessage.error('操作失败，请稍后再试')
  }
}

async function openItem(m: ForumMessageOut) {
  if (m.kind === 'follow') {
    void openUserHomepage(m.actor_id)
    return
  }
  if (!m.post_id) return
  try {
    const post = await getPost(m.post_id)
    emit('open-post', post)
    emit('update:modelValue', false)
  } catch {
    ElMessage.error('帖子不存在或已删除')
  }
  if (!m.is_read) {
    m.is_read = true
    void markForumRead([m.id]).then(() => refreshUnread()).catch(() => {})
  }
}

watch(
  () => props.modelValue,
  (open) => { if (open) void load() },
  { immediate: true },
)
</script>

<style scoped>
.ci-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0 4px 12px;
  color: #6b7280;
  font-size: 12.5px;
}
.ci-readall {
  border: 0;
  background: none;
  color: var(--stu-primary, #4d6bfe);
  font-family: inherit;
  font-size: 12.5px;
  cursor: pointer;
}
.ci-list { display: flex; flex-direction: column; }
.ci-row {
  position: relative;
  display: flex;
  align-items: flex-start;
  gap: 12px;
  width: 100%;
  padding: 14px 4px;
  border: 0;
  border-bottom: 1px solid #f2f3f5;
  background: none;
  font-family: inherit;
  text-align: left;
  cursor: pointer;
}
.ci-row:hover { background: #fafbfc; }
.ci-row.unread { background: #f7f9ff; }
.ci-row.unread:hover { background: #f2f6ff; }
.ci-main { flex: 1; min-width: 0; }
.ci-line { color: #4b5563; font-size: 13.5px; line-height: 1.5; }
.ci-line b { color: #111318; }
.ci-post { color: #111318; }
.ci-quote {
  margin: 6px 0 0;
  padding: 6px 9px;
  border-radius: 6px;
  background: #f4f5f7;
  color: #6b7280;
  font-size: 12.5px;
  line-height: 1.5;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.ci-time { display: inline-block; margin-top: 5px; color: #9aa0a6; font-size: 11.5px; }
.ci-dot {
  position: absolute;
  top: 18px;
  right: 6px;
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #fa5151;
}
.ci-empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 5px;
  padding: 64px 20px;
  color: #9aa0a6;
  font-size: 12.5px;
  text-align: center;
}
.ci-empty p { margin: 0; color: #4b5563; font-size: 14px; }
</style>
