<template>
  <div class="stu-notif-page">
    <SubPageHeader title="通知中心" fallback="/student" />

    <div class="stu-notif-inner">
      <header class="stu-notif-head">
        <div>
          <h1>通知中心</h1>
          <p>审批、主动提醒、求助回复与问卷通知都汇总在这里</p>
        </div>
        <button
          v-if="unreadCount"
          type="button"
          class="stu-notif-readall"
          :disabled="loading"
          @click="readAll"
        >
          全部已读
        </button>
      </header>

      <div v-if="loading" class="stu-notif-skeleton" aria-hidden="true">
        <div v-for="i in 5" :key="i" class="sk-row">
          <span class="sk-icon"></span>
          <span class="sk-lines"><i></i><i></i></span>
        </div>
      </div>

      <div v-else-if="!notifications.length" class="stu-notif-empty">
        <el-icon :size="28"><Bell /></el-icon>
        <p>还没有通知</p>
        <span>新的审批结果、打卡提醒和老师回复会出现在这里</span>
      </div>

      <div v-else class="stu-notif-list">
        <button
          v-for="n in notifications"
          :key="n.id"
          type="button"
          class="stu-notif-row"
          :class="{ 'is-unread': !n.is_read, 'is-urgent': n.level === 'urgent' }"
          @click="openNotification(n)"
        >
          <span class="stu-notif-icon" :style="{ background: meta(n.type).tint, color: meta(n.type).color }">
            <el-icon :size="17"><component :is="meta(n.type).icon" /></el-icon>
          </span>
          <span class="stu-notif-main">
            <span class="stu-notif-top">
              <span class="stu-notif-title">{{ n.title }}</span>
              <span class="stu-notif-time">{{ formatTime(n.created_at) }}</span>
            </span>
            <span class="stu-notif-content">{{ n.content }}</span>
            <span v-if="n.level === 'urgent'" class="stu-notif-level">紧急</span>
          </span>
          <span v-if="!n.is_read" class="stu-notif-dot" aria-label="未读" />
        </button>
      </div>

      <section v-if="actions.length" class="stu-action-card">
        <div class="stu-action-head">
          <b>待处理提醒</b>
          <span>来自学习规划、考试、成长档案等主动提醒</span>
        </div>
        <div v-for="a in actions" :key="a.id" class="stu-action-row">
          <span class="stu-action-dot" :class="`is-${a.status}`" />
          <div class="stu-action-main">
            <b>{{ a.title }}</b>
            <p>{{ a.content }}</p>
          </div>
          <div class="stu-action-ops">
            <button v-if="a.status === 'pending'" type="button" @click="readAction(a)">已读</button>
            <button v-if="a.status !== 'dismissed'" type="button" class="is-muted" @click="dismissAction(a)">忽略</button>
          </div>
        </div>
      </section>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { Bell, ChatDotRound, InfoFilled, Setting, Stamp, WarningFilled } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import SubPageHeader from '@/components/common/SubPageHeader.vue'
import {
  getNotifications,
  markAllNotificationsRead,
  markNotificationsRead,
  type Notification as NotificationItem,
} from '@/api/notification'
import {
  dismissProactiveAction,
  getProactiveActions,
  markProactiveRead,
  type ProactiveAction,
} from '@/api/proactive'

const router = useRouter()
const notifications = ref<NotificationItem[]>([])
const actions = ref<ProactiveAction[]>([])
const loading = ref(true)
const unreadCount = computed(() => notifications.value.filter((n) => !n.is_read).length)

async function load() {
  loading.value = true
  try {
    notifications.value = await getNotifications({ page_size: 50 })
  } catch {
    notifications.value = []
  } finally {
    loading.value = false
  }
}

async function loadActions() {
  try {
    actions.value = await getProactiveActions({ limit: 30 })
  } catch {
    actions.value = []
  }
}

async function readAction(a: ProactiveAction) {
  try {
    await markProactiveRead(a.id)
    a.status = 'read'
  } catch {
    ElMessage.error('操作失败，请稍后再试')
  }
}

async function dismissAction(a: ProactiveAction) {
  try {
    await dismissProactiveAction(a.id)
    actions.value = actions.value.filter((x) => x.id !== a.id)
  } catch {
    ElMessage.error('操作失败，请稍后再试')
  }
}

async function readAll() {
  if (!unreadCount.value) return
  try {
    await markAllNotificationsRead()
    notifications.value.forEach((n) => { n.is_read = true })
  } catch {
    ElMessage.error('操作失败，请稍后再试')
  }
}

async function openNotification(n: NotificationItem) {
  if (!n.is_read) {
    try {
      await markNotificationsRead([n.id])
      n.is_read = true
    } catch {
      /* 标记失败不阻断跳转 */
    }
  }
  if (n.link) {
    void router.push(n.link)
  } else {
    ElMessage.info(n.content || '该通知暂无关联页面')
  }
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
    case 'system':
      return { icon: Setting, color: '#2563eb', tint: '#eef4ff' }
    default:
      return { icon: InfoFilled, color: '#6b7280', tint: '#f2f3f5' }
  }
}

function parseTime(t: string): Date {
  return new Date(t + (t.includes('Z') || t.includes('+') ? '' : 'Z'))
}

function formatTime(t: string | null) {
  if (!t) return ''
  try {
    const diff = Date.now() - parseTime(t).getTime()
    const minutes = Math.floor(diff / 60000)
    const hours = Math.floor(diff / 3600000)
    if (minutes < 1) return '刚刚'
    if (minutes < 60) return `${minutes}分钟前`
    if (hours < 24) return `${hours}小时前`
    const d = parseTime(t)
    return `${d.getMonth() + 1}月${d.getDate()}日`
  } catch {
    return ''
  }
}

onMounted(() => {
  void load()
  void loadActions()
})
</script>

<style scoped>
.stu-notif-page {
  min-height: 100%;
  background: var(--sp-bg, #f5f6f7);
}
.stu-notif-inner {
  max-width: 920px;
  margin: 0 auto;
  padding: 24px 20px 48px;
}
.stu-notif-head {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 18px;
}
.stu-notif-head h1 {
  margin: 0;
  font-size: 24px;
  color: var(--sp-ink, #14171a);
}
.stu-notif-head p {
  margin: 6px 0 0;
  font-size: 13px;
  color: var(--sp-muted, #6b7280);
}
.stu-notif-readall {
  border: 0;
  border-radius: 999px;
  padding: 9px 16px;
  background: #111318;
  color: #fff;
  font-size: 13px;
  cursor: pointer;
}
.stu-notif-readall:disabled { opacity: .5; cursor: default; }
.stu-notif-list {
  background: #fff;
  border: 1px solid var(--sp-border, #e9ebee);
  border-radius: 16px;
  overflow: hidden;
}
.stu-notif-row {
  width: 100%;
  display: flex;
  gap: 12px;
  align-items: flex-start;
  padding: 16px;
  border: 0;
  border-bottom: 1px solid #f0f1f3;
  background: #fff;
  text-align: left;
  cursor: pointer;
}
.stu-notif-row:last-child { border-bottom: 0; }
.stu-notif-row:hover { background: #fafbfc; }
.stu-notif-row.is-unread { background: #f8faff; }
.stu-notif-icon {
  flex: 0 0 36px;
  width: 36px;
  height: 36px;
  border-radius: 11px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
}
.stu-notif-main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 4px; }
.stu-notif-top { display: flex; justify-content: space-between; gap: 12px; }
.stu-notif-title { font-size: 14px; font-weight: 650; color: #14171a; }
.stu-notif-time { flex: 0 0 auto; font-size: 12px; color: #9aa0a6; }
.stu-notif-content { font-size: 13px; color: #6b7280; line-height: 1.55; }
.stu-notif-level {
  align-self: flex-start;
  margin-top: 2px;
  padding: 1px 7px;
  border-radius: 999px;
  background: #fef3f2;
  color: #d92d20;
  font-size: 11px;
}
.stu-notif-dot {
  flex: 0 0 8px;
  width: 8px;
  height: 8px;
  margin-top: 8px;
  border-radius: 50%;
  background: #4d6bfe;
}
.stu-notif-empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 6px;
  padding: 72px 20px;
  background: #fff;
  border: 1px solid var(--sp-border, #e9ebee);
  border-radius: 16px;
  color: #9aa0a6;
}
.stu-notif-empty p { margin: 4px 0 0; font-size: 15px; font-weight: 600; color: #4b5563; }
.stu-notif-empty span { font-size: 13px; }
.stu-action-card {
  margin-top: 14px;
  padding: 16px;
  background: #fff;
  border: 1px solid var(--sp-border, #e9ebee);
  border-radius: 16px;
}
.stu-action-head { display: flex; align-items: baseline; gap: 10px; margin-bottom: 8px; }
.stu-action-head b { font-size: 14px; color: #14171a; }
.stu-action-head span { font-size: 12px; color: #9aa0a6; }
.stu-action-row { display: flex; align-items: flex-start; gap: 10px; padding: 10px 0; border-top: 1px solid #f1f2f4; }
.stu-action-row:first-of-type { border-top: 0; }
.stu-action-dot { flex: 0 0 7px; width: 7px; height: 7px; margin-top: 7px; border-radius: 50%; background: #4d6bfe; }
.stu-action-dot.is-read { background: #c7cad1; }
.stu-action-dot.is-acted { background: #16a34a; }
.stu-action-main { flex: 1; min-width: 0; }
.stu-action-main b { font-size: 13.5px; color: #14171a; }
.stu-action-main p { margin: 3px 0 0; font-size: 12.5px; color: #6b7280; line-height: 1.5; }
.stu-action-ops { display: flex; gap: 6px; flex: 0 0 auto; }
.stu-action-ops button {
  border: 1px solid #e5e7eb;
  background: #fff;
  border-radius: 999px;
  padding: 4px 10px;
  font-size: 12px;
  color: #4d6bfe;
  cursor: pointer;
}
.stu-action-ops button.is-muted { color: #9aa0a6; }
.stu-notif-skeleton { display: flex; flex-direction: column; gap: 10px; }
.sk-row { display: flex; gap: 12px; padding: 16px; background: #fff; border-radius: 14px; }
.sk-icon { width: 36px; height: 36px; border-radius: 11px; background: #eef0f3; }
.sk-lines { flex: 1; display: flex; flex-direction: column; gap: 8px; }
.sk-lines i { display: block; height: 12px; border-radius: 6px; background: #eef0f3; }
.sk-lines i:last-child { width: 62%; }
@media (max-width: 767px) {
  .stu-notif-inner { padding: 16px 12px 96px; }
  .stu-notif-head h1 { font-size: 20px; }
  .stu-notif-head p { font-size: 12px; }
  .stu-notif-list { border-radius: 14px; }
}
</style>