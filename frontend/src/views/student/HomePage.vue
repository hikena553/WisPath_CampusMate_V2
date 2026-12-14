<template>
  <div class="home-page">
    <!-- 移动端：保留顶部横幅。桌面端改为进入时弹窗，不再占用对话区首屏 -->
    <div v-if="isMobile && unreadAnnouncements.length > 0" class="announce-banner">
      <div
        v-for="a in bannerList"
        :key="a.id"
        class="banner-item"
        :class="`banner-${a.urgency}`"
        @click="showAnnouncementDetail(a)"
      >
        <span class="banner-dot"></span>
        <span class="banner-text">{{ a.title }}</span>
        <el-tag :type="urgencyTag(a.urgency)" size="small" effect="dark" class="banner-tag">
          {{ urgencyLabel(a.urgency) }}
        </el-tag>
      </div>
      <!-- 只有普通公告时：不占横幅，仅一行轻提示，保留进入公告的入口 -->
      <div v-if="!bannerList.length" class="banner-item banner-item-quiet">
        <span class="banner-dot banner-dot-quiet"></span>
        <span class="banner-text">有 {{ unreadAnnouncements.length }} 条新通知</span>
      </div>
      <div class="banner-footer">
        <el-button text size="small" type="primary" @click="goCampusAnnounce">
          查看全部公告 →
        </el-button>
      </div>
    </div>

    <div class="chat-main">
      <ChatShell pull-refresh />
    </div>

    <!-- 桌面端：公告弹窗。同一会话内只弹一次，关闭后不再重复打扰 -->
    <el-dialog
      v-if="!isMobile"
      v-model="announceOpen"
      class="announce-dialog"
      width="520px"
      align-center
      append-to-body
    >
      <template #header>
        <div class="announce-dialog-head">
          <span class="announce-dialog-title">校园公告</span>
          <span class="announce-dialog-sub">{{ unreadAnnouncements.length }} 条未读</span>
        </div>
      </template>

      <div v-if="popupList.length" class="announce-dialog-list">
        <div
          v-for="a in popupList"
          :key="a.id"
          class="announce-dialog-item"
          :class="`announce-${a.urgency}`"
        >
          <span class="announce-dot"></span>
          <div class="announce-dialog-main">
            <div class="announce-dialog-line">
              <span class="announce-dialog-item-title">{{ a.title }}</span>
              <el-tag
                :type="urgencyTag(a.urgency)"
                size="small"
                effect="dark"
                class="announce-dialog-tag"
              >
                {{ urgencyLabel(a.urgency) }}
              </el-tag>
            </div>
            <p class="announce-dialog-content">{{ a.content }}</p>
          </div>
        </div>
        <p v-if="unreadAnnouncements.length > popupList.length" class="announce-dialog-more">
          还有 {{ unreadAnnouncements.length - popupList.length }} 条公告未展示
        </p>
      </div>

      <template #footer>
        <div class="announce-dialog-footer">
          <el-button text type="primary" @click="goCampusAnnounce">查看全部公告 →</el-button>
          <el-button type="primary" @click="ackAll">我知道了</el-button>
        </div>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, computed, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { getStudentAnnouncements, getUnreadCount, markAnnouncementRead, type AnnouncementItem } from '@/api/announcement'
// v6.1 弹窗减负：公告提醒用底部动作面板替代居中弹窗（移动端已读详情）
import { actionAlert } from '@/composables/useActionSheet'
import { useResponsive } from '@/composables/useResponsive'
import ChatShell from '@/components/agent/ChatShell.vue'

const router = useRouter()
const { isMobile } = useResponsive()

const unreadAnnouncements = ref<AnnouncementItem[]>([])
/** 桌面端公告弹窗开合 */
const announceOpen = ref(false)

/** 会话内已强提醒过的紧急公告 id：避免同一次使用里反复弹窗 */
const urgentShown = new Set<number>()
/** 会话内已弹过公告的 id：关闭弹窗后不再重复弹出（未读状态仍保留） */
const popupShown = new Set<number>()

const urgencyRank: Record<string, number> = { urgent: 0, important: 1, normal: 2 }

/** 横幅只放「紧急 / 重要」：紧急在前；普通公告不进横幅，仅计红点 */
const bannerList = computed(() =>
  [...unreadAnnouncements.value]
    .filter((a) => a.urgency !== 'normal')
    .sort((a, b) => (a.urgency === 'urgent' ? 0 : 1) - (b.urgency === 'urgent' ? 0 : 1))
    .slice(0, 3)
)

/** 桌面弹窗最多展示 5 条：紧急 → 重要 → 普通，同级按发布时间倒序 */
const popupList = computed(() =>
  [...unreadAnnouncements.value]
    .sort((a, b) => {
      const diff = (urgencyRank[a.urgency] ?? 3) - (urgencyRank[b.urgency] ?? 3)
      if (diff !== 0) return diff
      return new Date(b.created_at).getTime() - new Date(a.created_at).getTime()
    })
    .slice(0, 5)
)

function urgencyTag(u: string) {
  const map: Record<string, string> = { urgent: 'danger', important: 'warning', normal: '' }
  return map[u] || ''
}
function urgencyLabel(u: string) {
  const map: Record<string, string> = { urgent: '紧急', important: '重要', normal: '普通' }
  return map[u] || u
}

async function checkUnread() {
  try {
    const { count } = await getUnreadCount()
    if (count <= 0) return
    const items = await getStudentAnnouncements(true)
    unreadAnnouncements.value = items

    if (isMobile.value) {
      // 移动端：保留原「紧急公告强提醒一次」的行为
      const fresh = items.filter((a) => a.urgency === 'urgent' && !urgentShown.has(a.id))
      if (fresh.length) {
        fresh.forEach((a) => urgentShown.add(a.id))
        try {
          await actionAlert(
            fresh.map((a) => `【${a.title}】\n${a.content}`).join('\n\n'),
            '紧急公告',
            { confirmButtonText: '我知道了' }
          )
        } catch {
          /* 用户关闭弹窗也视为已知晓，继续走已读标记 */
        }
        fresh.forEach((a) => markAnnouncementRead(a.id).catch(() => {}))
        unreadAnnouncements.value = unreadAnnouncements.value.filter((x) => !fresh.some((f) => f.id === x.id))
      }
      return
    }

    // 桌面端：有本次会话还没弹过的公告才弹窗，避免每次切回 AI 页都打扰
    const fresh = items.filter((a) => !popupShown.has(a.id))
    if (!fresh.length) return
    items.forEach((a) => popupShown.add(a.id))
    announceOpen.value = true
  } catch { /* ignore */ }
}

/** 「我知道了」：当前展示的公告全部标记已读并关闭弹窗 */
function ackAll() {
  const ids = popupList.value.map((a) => a.id)
  ids.forEach((id) => markAnnouncementRead(id).catch(() => {}))
  unreadAnnouncements.value = unreadAnnouncements.value.filter((a) => !ids.includes(a.id))
  announceOpen.value = false
}

function showAnnouncementDetail(a: AnnouncementItem) {
  actionAlert(a.content, a.title, { confirmButtonText: '我知道了' })
  markAnnouncementRead(a.id).catch(() => {})
  unreadAnnouncements.value = unreadAnnouncements.value.filter(x => x.id !== a.id)
}

function goCampusAnnounce() {
  announceOpen.value = false
  router.push('/student/campus?tab=notice')
}

onMounted(checkUnread)
</script>

<style scoped>
.home-page { display: flex; flex-direction: column; height: 100%; }
.chat-main { flex: 1; min-height: 0; }
.announce-banner {
  background: linear-gradient(135deg, #f0f7ff 0%, #e8f4fd 100%);
  border-radius: 12px;
  padding: 12px 16px 8px;
  margin-bottom: 16px;
  border: 1px solid rgba(91,141,239,0.1);
}
@media (max-width: 767px) {
  /* 移动端顶部导航隐藏，公告横幅是第一行：让出状态栏 / 挖孔高度 */
  .announce-banner { margin-top: var(--sat, 0px); }
}
.banner-item {
  display: flex; align-items: center; gap: 8px;
  padding: 8px 10px; border-radius: 8px;
  cursor: pointer; transition: background 0.2s;
  margin-bottom: 4px;
}
.banner-item:hover { background: rgba(91,141,239,0.08); }
.banner-dot {
  width: 8px; height: 8px; border-radius: 50%; flex-shrink: 0;
}
.banner-urgent .banner-dot { background: #f56c6c; box-shadow: 0 0 6px #f56c6c; }
.banner-important .banner-dot { background: #e6a23c; }
.banner-normal .banner-dot { background: #409eff; }
/* 仅普通公告时的弱提示行 */
.banner-item-quiet { cursor: default; }
.banner-dot-quiet { background: #c0c4cc; }
.banner-text {
  flex: 1; font-size: 13.5px; color: #333;
  white-space: nowrap; overflow: hidden; text-overflow: ellipsis;
}
.banner-tag { flex-shrink: 0; }
.banner-footer { text-align: right; padding-top: 4px; }

/* ===== 桌面端公告弹窗 ===== */
.announce-dialog-head { display: flex; align-items: baseline; gap: 8px; }
.announce-dialog-title { font-size: 16px; font-weight: 600; color: #111318; }
.announce-dialog-sub { font-size: 12px; color: #8a8f99; }
.announce-dialog-list {
  display: flex; flex-direction: column; gap: 10px;
  max-height: 52vh; overflow-y: auto; padding-right: 2px;
}
.announce-dialog-item {
  display: flex; gap: 10px;
  padding: 12px 14px; border-radius: 10px;
  background: #f7f9fc;
  border: 1px solid rgba(17,19,24,0.04);
}
.announce-urgent { background: #fff6f6; border-color: rgba(245,108,108,0.18); }
.announce-normal { background: #f7f9fc; }
.announce-dot {
  width: 7px; height: 7px; border-radius: 50%;
  margin-top: 6px; flex-shrink: 0;
}
.announce-urgent .announce-dot { background: #f56c6c; box-shadow: 0 0 6px rgba(245,108,108,0.7); }
.announce-important .announce-dot { background: #e6a23c; }
.announce-normal .announce-dot { background: #409eff; }
.announce-dialog-main { flex: 1; min-width: 0; }
.announce-dialog-line { display: flex; align-items: center; gap: 8px; margin-bottom: 4px; }
.announce-dialog-item-title {
  flex: 1; min-width: 0;
  font-size: 14px; font-weight: 600; color: #1f2329;
  overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
}
.announce-dialog-tag { flex-shrink: 0; }
.announce-dialog-content {
  margin: 0; font-size: 13px; line-height: 1.6; color: #5c6370;
  white-space: pre-wrap; word-break: break-word;
}
.announce-dialog-more {
  margin: 2px 0 0; text-align: center;
  font-size: 12px; color: #a8abb2;
}
.announce-dialog-footer { display: flex; align-items: center; justify-content: space-between; }
</style>