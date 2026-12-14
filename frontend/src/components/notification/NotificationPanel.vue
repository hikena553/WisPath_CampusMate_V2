<template>
  <div v-if="open" class="np-mask" @click="close" />
  <section
    v-if="open"
    class="np-panel"
    role="dialog"
    aria-label="通知"
    @mouseenter="keep"
    @mouseleave="leaveHover()"
  >
    <header v-if="!detail" class="np-head">
      <h3>通知</h3>
      <button v-if="hasUnread" type="button" class="np-readall" @click="readAll">全部已读</button>
    </header>
    <header v-else class="np-head np-detail-head">
      <button type="button" class="np-back" aria-label="返回通知列表" @click="detail = null">
        <ChevronLeft :size="18" :stroke-width="1.9" />
      </button>
      <h3>通知详情</h3>
      <span class="np-head-space" />
    </header>

    <div v-if="detail" class="np-detail">
      <div class="np-detail-top">
        <span class="np-icon" :style="{ background: meta(detail.type).tint, color: meta(detail.type).color }">
          <el-icon :size="15"><component :is="meta(detail.type).icon" /></el-icon>
        </span>
        <div class="np-detail-copy">
          <b>{{ detail.title }}</b>
          <span>{{ formatTime(detail.created_at) }} · {{ typeLabel(detail.type) }}</span>
        </div>
      </div>
      <p class="np-detail-content">{{ detail.content || '暂无更多内容' }}</p>
      <p v-if="detail.sender_name" class="np-detail-meta">来自 {{ detail.sender_name }}</p>
      <button v-if="detail.link" type="button" class="np-detail-link" @click="goLink">
        查看关联页面 →
      </button>
    </div>

    <template v-else>
      <div v-if="loading" class="np-loading"><span v-for="i in 4" :key="i" /></div>
      <div v-else-if="!items.length" class="np-empty">
        <Bell :size="26" :stroke-width="1.6" />
        <p>还没有通知</p>
        <span>审批结果、提醒和回复会出现在这里</span>
      </div>
      <div v-else class="np-list">
        <button
          v-for="n in items"
          :key="n.id"
          type="button"
          class="np-row"
          :class="{ 'is-unread': !n.is_read }"
          @click="openItem(n)"
        >
          <span class="np-icon" :style="{ background: meta(n.type).tint, color: meta(n.type).color }">
            <el-icon :size="15"><component :is="meta(n.type).icon" /></el-icon>
          </span>
          <span class="np-main">
            <span class="np-title">{{ n.title }}</span>
            <span class="np-content">{{ n.content }}</span>
            <span class="np-time">{{ formatTime(n.created_at) }}</span>
          </span>
          <i v-if="!n.is_read" class="np-dot" aria-hidden="true" />
        </button>
      </div>
    </template>
  </section>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Bell, ChatDotRound, ChatLineSquare, InfoFilled, Setting, Stamp, WarningFilled } from '@element-plus/icons-vue'
import { ChevronLeft } from 'lucide-vue-next'
import { getNotifications, markAllNotificationsRead, markNotificationsRead, type Notification as NotificationItem } from '@/api/notification'
import { useUnreadSummary } from '@/composables/useUnreadSummary'
import { useNotificationPanel } from '@/composables/useNotificationPanel'

const router = useRouter()
const { open, close, keep, leaveHover } = useNotificationPanel()
const { refresh: refreshUnread } = useUnreadSummary()

const items = ref<NotificationItem[]>([])
const loading = ref(false)
const detail = ref<NotificationItem | null>(null)
const hasUnread = computed(() => items.value.some((n) => !n.is_read))

async function load() {
  loading.value = true
  try {
    items.value = await getNotifications({ page_size: 30 })
  } catch {
    items.value = []
    ElMessage.error('通知加载失败')
  } finally {
    loading.value = false
  }
}

watch(open, (visible) => {
  detail.value = null
  if (visible) void load()
})

async function readAll() {
  try {
    await markAllNotificationsRead()
    items.value = items.value.map((n) => ({ ...n, is_read: true }))
    void refreshUnread()
  } catch {
    ElMessage.error('操作失败，请稍后再试')
  }
}

async function openItem(n: NotificationItem) {
  detail.value = n
  if (!n.is_read) {
    try {
      await markNotificationsRead([n.id])
      n.is_read = true
      void refreshUnread()
    } catch {
      /* 标记失败不阻断查看详情 */
    }
  }
}

function goLink() {
  const link = detail.value?.link
  if (!link) return
  close()
  // 历史主动触达通知的 link 指向已下线的通知页，统一落到「今天」
  void router.push(link.startsWith('/student/notifications') ? '/student/today' : link)
}

function typeLabel(type: string) {
  return ({
    approval: '审批',
    leave: '请假',
    announcement: '公告',
    message: '消息',
    feedback: '反馈',
    crisis: '预警',
    system: '系统',
  } as Record<string, string>)[type] || '通知'
}

function meta(type: string): { icon: any; color: string; tint: string } {
  switch (type) {
    case 'approval':
    case 'leave':
      return { icon: Stamp, color: '#b54708', tint: '#fffaeb' }
    case 'crisis':
      return { icon: WarningFilled, color: '#d92d20', tint: '#fef3f2' }
    case 'announcement':
      return { icon: Bell, color: '#2563eb', tint: '#eef4ff' }
    case 'message':
      return { icon: ChatDotRound, color: '#0891b2', tint: '#ecfeff' }
    case 'feedback':
      return { icon: ChatLineSquare, color: '#7c3aed', tint: '#f5f3ff' }
    case 'system':
      return { icon: Setting, color: '#2563eb', tint: '#eef4ff' }
    default:
      return { icon: InfoFilled, color: '#6b7280', tint: '#f2f3f5' }
  }
}

function formatTime(t: string | null) {
  if (!t) return ''
  try {
    const date = new Date(t + (t.includes('Z') || t.includes('+') ? '' : 'Z'))
    const diff = Date.now() - date.getTime()
    const minutes = Math.floor(diff / 60000)
    const hours = Math.floor(diff / 3600000)
    if (minutes < 1) return '刚刚'
    if (minutes < 60) return `${minutes}分钟前`
    if (hours < 24) return `${hours}小时前`
    return `${date.getMonth() + 1}月${date.getDate()}日`
  } catch {
    return ''
  }
}
</script>

<style scoped>
.np-mask {
  position: fixed;
  top: var(--stu-header-h, 72px);
  left: 0;
  right: 0;
  bottom: 0;
  z-index: 180;
  background: transparent;
}
.np-panel {
  position: absolute;
  top: calc(100% + 8px);
  right: 16px;
  z-index: 190;
  width: 344px;
  max-height: min(60vh, 440px);
  display: flex;
  flex-direction: column;
  background: #fff;
  border: 1px solid #f0f1f3;
  border-radius: 12px;
  box-shadow: 0 16px 40px rgba(17, 19, 24, .16);
  overflow: hidden;
  animation: npIn .15s cubic-bezier(.2, .8, .2, 1);
}
@keyframes npIn {
  from { opacity: 0; transform: translateY(-6px) scale(.995); }
}
.np-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 11px 14px 8px;
  border-bottom: 1px solid #f4f4f5;
}
.np-head h3 { margin: 0; color: #111318; font-size: 14.5px; font-weight: 700; }
.np-detail-head { gap: 8px; }
.np-back {
  width: 26px;
  height: 26px;
  flex-shrink: 0;
  display: grid;
  place-items: center;
  padding: 0;
  border: 0;
  border-radius: 6px;
  background: transparent;
  color: #4b5563;
  cursor: pointer;
}
.np-back:hover { background: #f5f5f5; color: #111318; }
.np-head-space { width: 26px; flex-shrink: 0; }
.np-detail { flex: 1; min-height: 0; overflow-y: auto; padding: 14px 16px 18px; }
.np-detail-top { display: flex; align-items: flex-start; gap: 10px; }
.np-detail-copy { flex: 1; min-width: 0; }
.np-detail-copy b { display: block; color: #111318; font-size: 15px; line-height: 1.5; word-break: break-word; }
.np-detail-copy span { display: block; margin-top: 4px; color: #9aa0a6; font-size: 11.5px; }
.np-detail-content { margin: 14px 0 0; color: #374151; font-size: 13.5px; line-height: 1.8; white-space: pre-wrap; word-break: break-word; }
.np-detail-meta { margin: 12px 0 0; color: #9aa0a6; font-size: 12px; }
.np-detail-link {
  margin-top: 16px;
  height: 32px;
  padding: 0 14px;
  border: 0;
  border-radius: 8px;
  background: #fe2c55;
  color: #fff;
  font-family: inherit;
  font-size: 12.5px;
  font-weight: 600;
  cursor: pointer;
}
.np-detail-link:hover { background: #e6244b; }
.np-readall { border: 0; background: none; color: #fe2c55; font-family: inherit; font-size: 12px; font-weight: 600; cursor: pointer; }
.np-list { flex: 1; min-height: 0; overflow-y: auto; padding: 2px 0; }
.np-row {
  position: relative;
  display: flex;
  align-items: flex-start;
  gap: 9px;
  width: 100%;
  padding: 9px 14px;
  border: 0;
  background: transparent;
  font-family: inherit;
  text-align: left;
  cursor: pointer;
}
.np-row:hover { background: #fafafa; }
.np-row.is-unread { background: #fff7f8; }
.np-row.is-unread:hover { background: #fff1f4; }
.np-icon { flex: 0 0 30px; width: 30px; height: 30px; border-radius: 50%; display: grid; place-items: center; }
.np-icon .el-icon { font-size: 15px; }
.np-main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 2px; }
.np-title { color: #111318; font-size: 13px; font-weight: 600; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.np-content { color: #6b7280; font-size: 12px; line-height: 1.45; display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; }
.np-time { color: #9aa0a6; font-size: 10.5px; }
.np-dot { position: absolute; top: 13px; right: 9px; width: 6px; height: 6px; border-radius: 50%; background: #fe2c55; }
.np-loading { padding: 8px 14px; display: flex; flex-direction: column; gap: 8px; }
.np-loading span { height: 42px; border-radius: 8px; background: #f3f4f6; animation: npPulse 1.4s ease-in-out infinite; }
.np-empty { display: flex; flex-direction: column; align-items: center; gap: 4px; padding: 36px 16px; color: #9aa0a6; font-size: 12px; }
.np-empty p { margin: 2px 0 0; color: #4b5563; font-size: 13.5px; }
@keyframes npPulse { 0%, 100% { opacity: 1; } 50% { opacity: .55; } }
@media (max-width: 767px) {
  .np-panel { display: none; }
  .np-mask { display: none; }
}
</style>
