<template>
  <div
    class="app-shell stu-app"
    :class="{ 'app-mobile': isMobile, 'is-desk-scaled': deskZoom < 1 }"
    :style="{ '--desk-zoom': String(deskZoom) }"
  >
    <!-- 路由懒加载进度条：顶部 2px 品牌蓝，新页面 chunk 到达前给出可见反馈 -->
    <div v-if="routeProgress" class="route-progress" aria-hidden="true"></div>
    <!-- 桌面顶栏：通栏白底，内层与页面共用 1440 内容轴 -->
    <header v-if="!isMobile" class="desktop-topbar" data-no-translate :class="{ 'is-elevated': headerScrolled }">
      <div class="topbar-inner">
        <button type="button" class="topbar-brand" @click="goHome">
          <img src="/images/校徽_圆形.png" class="topbar-brand-logo" alt="绵小城" />
          <span class="topbar-brand-copy"><b>绵小城</b><em>SMART CAMPUS</em></span>
        </button>

        <form class="topbar-search" role="search" @submit.prevent="submitGlobalSearch">
          <input
            ref="globalSearchRef"
            v-model="globalKeyword"
            type="search"
            :placeholder="searchPlaceholder"
            :aria-label="t('topbar.search')"
            @focus="globalSearchAssistOpen = true"
            @blur="closeGlobalSearchAssist"
            @keydown.esc="globalSearchAssistOpen = false"
          />
          <button
            v-if="globalKeyword"
            type="button"
            class="topbar-search-clear"
            aria-label="清空搜索"
            @click="globalKeyword = ''"
          >×</button>
          <button type="submit" class="topbar-search-btn">
            <SearchIcon :size="16" :stroke-width="1.8" />
            <span>{{ t('topbar.searchBtn') }}</span>
          </button>
          <SearchAssistPanel
            v-if="globalSearchAssistOpen && (globalSearchHistory.length || globalSearchRecommendations.length)"
            :history="globalSearchHistory"
            :recommendations="globalSearchRecommendations"
            recommend-title="试试搜索"
            @pick="pickGlobalSearch"
            @remove-history="removeGlobalSearch"
            @clear-history="clearGlobalSearch"
          />
        </form>

        <div class="desktop-top-actions">
          <span v-if="pageTranslating" class="topbar-translating">Translating…</span>
          <!-- 抖音顶栏同款：图标 + 下方小字，顺序 客户端 / 壁纸 / 通知 / 投稿；
               鼠标移上即弹出浮层，点击仍保留原来的直达动作 -->
          <div
            class="topbar-util-slot"
            @mouseenter="openUtilCard('client')"
            @mouseleave="closeUtilCard()"
          >
            <a
              class="topbar-util"
              :class="{ 'is-open': utilCard === 'client' }"
              href="/download"
              :aria-label="t('topbar.client')"
            >
              <MonitorDown :size="18" :stroke-width="1.8" />
              <span>{{ t('topbar.client') }}</span>
              <i class="topbar-util-new">NEW</i>
            </a>
            <Transition name="topbar-pop">
              <div
                v-if="utilCard === 'client'"
                class="topbar-pop topbar-pop-client"
                role="dialog"
                aria-label="下载客户端"
              >
                <div class="topbar-pop-client-top">
                  <span class="topbar-pop-appicon">
                    <img src="/images/校徽_圆形.png" alt="" />
                  </span>
                  <div>
                    <b class="topbar-pop-title">绵小城客户端</b>
                    <span class="topbar-pop-sub">Android 版 · 校园服务随身带</span>
                  </div>
                </div>
                <a class="topbar-pop-download" href="/download">
                  <Download :size="15" :stroke-width="2" />
                  下载安装包
                </a>
                <p class="topbar-pop-hint">适用于 Android 手机</p>
              </div>
            </Transition>
          </div>
          <div
            class="topbar-util-slot"
            @mouseenter="openUtilCard('wallpaper')"
            @mouseleave="closeUtilCard()"
          >
            <button
              type="button"
              class="topbar-util"
              :class="{ 'is-open': utilCard === 'wallpaper' || wallpaperOpen }"
              aria-haspopup="dialog"
              :aria-expanded="utilCard === 'wallpaper' || wallpaperOpen"
              aria-label="壁纸"
              @click="openWallpaperLibrary"
            >
              <ImageIcon :size="18" :stroke-width="1.8" />
              <span>{{ t('topbar.wallpaper') }}</span>
            </button>
            <Transition name="topbar-pop">
              <WallpaperHoverPanel
                v-if="utilCard === 'wallpaper'"
                class="topbar-pop-anchor"
                @open="openWallpaperLibrary"
              />
            </Transition>
          </div>
          <button
            type="button"
            class="topbar-util"
            :class="{ 'is-open': notifyOpen }"
            aria-haspopup="dialog"
            :aria-expanded="notifyOpen"
            :aria-label="t('topbar.notify')"
            @mouseenter="onNotifyHover"
            @mouseleave="leaveNotificationsHover()"
            @click="onNotifyClick"
          >
            <BellLine :size="18" :stroke-width="1.8" />
            <span>{{ t('topbar.notify') }}</span>
            <i v-if="noticeUnread" class="topbar-util-badge">{{ noticeUnread > 99 ? '99+' : noticeUnread }}</i>
          </button>
          <div
            class="topbar-util-slot"
            @mouseenter="openUtilCard('publish')"
            @mouseleave="closeUtilCard()"
          >
            <button
              type="button"
              class="topbar-util"
              :class="{ 'is-open': utilCard === 'publish' }"
              :aria-label="t('topbar.publish')"
              @click="goCompose"
            >
              <SquarePlus :size="18" :stroke-width="1.8" />
              <span>{{ t('topbar.publish') }}</span>
            </button>
            <Transition name="topbar-pop">
              <div
                v-if="utilCard === 'publish'"
                class="topbar-pop topbar-pop-menu"
                role="menu"
                aria-label="投稿"
              >
                <button type="button" class="topbar-pop-item" role="menuitem" @click="goCompose">
                  <span class="topbar-pop-item-icon"><SquarePen :size="16" :stroke-width="1.8" /></span>
                  <span class="topbar-pop-item-copy">
                    <strong>发布动态</strong>
                    <span>图文分享到交流社区</span>
                  </span>
                </button>
                <button type="button" class="topbar-pop-item" role="menuitem" @click="goCommunity">
                  <span class="topbar-pop-item-icon"><Compass :size="16" :stroke-width="1.8" /></span>
                  <span class="topbar-pop-item-copy">
                    <strong>进入交流社区</strong>
                    <span>看看同学们的最新动态</span>
                  </span>
                </button>
              </div>
            </Transition>
          </div>
          <button v-if="auth.guest" type="button" class="guest-login-btn" @click="goLogin">
            {{ t('topbar.guestLogin') }}
          </button>
          <el-dropdown v-else trigger="click">
            <button type="button" class="topbar-user" title="账号">
              <el-avatar :size="32" :src="auth.user?.avatar || ''">{{ auth.userName?.[0] }}</el-avatar>
            </button>
            <template #dropdown>
              <el-dropdown-item @click="goTo('/student/profile')">
                <el-icon style="margin-right:6px"><User /></el-icon>{{ t('topbar.profile') }}
              </el-dropdown-item>
              <el-dropdown-item divided @click="logout">
                <el-icon style="margin-right:6px"><SwitchButton /></el-icon>{{ t('topbar.logout') }}
              </el-dropdown-item>
            </template>
          </el-dropdown>
        </div>
      </div>
      <NotificationPanel />
    </header>

    <!-- 系统公告：与教师端同一份管理端配置，管理员发布后各端同步展示 -->
    <SiteAnnouncementBar />

    <div class="app-body">
      <StudentSideNav
        v-if="!isMobile && !isTeacherShell"
        data-no-translate
        :active-key="navActiveKey"
        :academic-active="academicParentActive"
        :academic-tab="academicTab"
        :guest="auth.guest"
        :unread-count="unreadCount"
        @select="onSideNavSelect"
        @login="goLogin"
        @action="onSideAction"
      />

      <main ref="mainAreaRef" class="main-area" :class="{ 'has-bottom-bar': isMobile }">
        <router-view v-slot="{ Component }">
          <!-- 两种过渡都用默认的「同时」模式（新旧同时在场），因此两者都必须让离场页脱流，
                否则两个整页组件会在 .main-area（flex column）里分摊高度、互相挤压：
                - route-subpage：离场页 absolute + inset:0（见 animations.css）
                - page-card：离场页同样 absolute + inset:0
                :duration 仅覆盖式滑动显式兜底移除，卡片切换交给 Vue 自动检测 -->
          <Transition :name="pageTransition" :duration="transitionDuration">
            <component :is="Component" />
          </Transition>
        </router-view>

        <!-- 绵小城 AI 悬浮助手：全局挂载，切页不重载；完整对话页有独立面板，隐藏它 -->
        <StudentAiFab v-if="!isMobile && !route.path.startsWith('/student/ai') && !route.path.startsWith('/student/teacher')" />
      </main>

      <!-- 个人主页浮层：挂在内容区里，桌面端只盖住主内容，左侧导航保持可见（抖音式）。
           不要再放回 .app-shell 根层，否则会盖住侧边栏。 -->
      <UserHomepage />
    </div>

    <!-- 移动端底部导航栏：只在「一级页面」显示（见 showTabBar）。
         显隐走 .dock-fade（animations.css）：淡出下沉 / 淡入上浮，
         不再「啪」一下消失 —— 那一下与 0.3s 的子页滑动语速对不上，观感割裂。 -->
    <Transition name="dock-fade">
      <MobileTabBar
        v-if="showTabBar"
        data-no-translate
        :class="{ 'is-pushed': isSubpagePushed }"
        :items="mobileNavItems"
        :active-key="activeNavKey"
        :unread-count="unreadCount"
        @select="handleNavSelect"
      />
    </Transition>

    <!-- 壁纸画廊：抖音式深色全屏，数据来自校园图库 / 校园风光 -->
    <WallpaperGallery />

    <!-- 全局番茄钟：离开自习室后继续计时，右下角迷你条 -->
    <MiniStudyTimer />

    <!-- 关于我们：按小红书「关于」浮层的格式：品牌居中 + 版本 + 简介 + 链接行 -->
    <el-dialog v-model="aboutOpen" width="420px" align-center append-to-body class="about-dialog">
      <div class="about-app">
        <img src="/images/校徽_圆形.png" alt="绵小城" class="about-app-logo" />
        <h3>绵小城</h3>
        <p class="about-app-version">{{ t('aboutDialog.version') }}</p>
        <p class="about-app-desc">{{ t('aboutDialog.desc') }}</p>
        <div class="about-app-rows">
          <button type="button" @click="goFeedbackFromAbout">
            <span><el-icon :size="16"><ChatLineSquare /></el-icon>{{ t('aboutDialog.feedback') }}</span>
            <em>→</em>
          </button>
          <button type="button" @click="openExternal('https://www.mycc.edu.cn/')">
            <span><el-icon :size="16"><Link /></el-icon>{{ t('aboutDialog.site') }}</span>
            <em>↗</em>
          </button>
        </div>
        <p class="about-app-copy">{{ t('aboutDialog.copyright') }}</p>
      </div>
    </el-dialog>

    <!-- 更多菜单里的说明型浮层：联系我们 / 隐私协议 / 键盘快捷键 -->
    <el-dialog
      v-model="infoOpen"
      :title="infoDialog.title"
      width="440px"
      align-center
      append-to-body
      class="info-dialog"
    >
      <div class="info-body">
        <p v-for="(line, i) in infoDialog.lines" :key="i">{{ line }}</p>
      </div>
    </el-dialog>

    <!-- 勋章奖励动画：进入应用时结算一次，新解锁的勋章在此播放获得动画 -->
    <BadgeAwardOverlay :badge="currentAward" :remaining="awardRemaining" @next="consume" @skip="skipAll" />
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRouter, useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useAuthStore } from '@/stores/auth'
import { useUnreadSummary } from '@/composables/useUnreadSummary'
import { useSearchHistory } from '@/composables/useSearchHistory'
import { getCourses } from '@/api/academic'
import { getGrowthProfile } from '@/api/growth'
import { fetchProactiveActions } from '@/api/agent'
import { getToday } from '@/api/plan'
import { studentDataCache } from '@/utils/studentDataCache'
import type { Course } from '@/types'
// 校园资讯 Tab 图标用 Memo（册页/刊物）而不是 PictureFilled（相册）：
// 这页现在是「资讯流 + 分类 + 互动」，图片图标会把人引到「校园图库」的错误预期。
import { ChatLineSquare, Link, Memo, Message, Odometer, SwitchButton, User } from '@element-plus/icons-vue'
import { Search as SearchIcon, Bell as BellLine, MonitorDown, SquarePlus, SquarePen, Compass, Download, Image as ImageIcon } from 'lucide-vue-next'
import { useResponsive } from '@/composables/useResponsive'
import { useDockInset } from '@/composables/useDockInset'
import { hasOpenSubPage, isSubpagePushed } from '@/composables/useMobileSubPage'
import { pageTransition, setPageTransition, resolvePageTransition } from '@/utils/routeTransition'
import MobileTabBar from '@/components/responsive/MobileTabBar.vue'
import StudentSideNav from '@/components/layout/StudentSideNav.vue'
import StudentAiFab from '@/components/student/StudentAiFab.vue'
import MiniStudyTimer from '@/components/growth/MiniStudyTimer.vue'
import SiteAnnouncementBar from '@/components/common/SiteAnnouncementBar.vue'
import SearchAssistPanel from '@/components/common/SearchAssistPanel.vue'
import NotificationPanel from '@/components/notification/NotificationPanel.vue'
import WallpaperGallery from '@/components/wallpaper/WallpaperGallery.vue'
import WallpaperHoverPanel from '@/components/wallpaper/WallpaperHoverPanel.vue'
import { useNotificationPanel } from '@/composables/useNotificationPanel'
import { useWallpaperGallery } from '@/composables/useWallpaperGallery'
import UserHomepage from '@/components/profile/UserHomepage.vue'
import { closeUserHomepage } from '@/composables/useUserHomepage'
import BadgeAwardOverlay from '@/components/profile/BadgeAwardOverlay.vue'
import { useBadgeAward } from '@/composables/useBadgeAward'
import { promptLogin } from '@/utils/loginGate'
import { confirmLogout } from '@/utils/logout'
import { onRealtimeData, startRealtime, stopRealtime } from '@/utils/realtime'
import { useLocale } from '@/composables/useLocale'
import { usePageTranslation } from '@/composables/usePageTranslation'

const router = useRouter()
const route = useRoute()
const auth = useAuthStore()
const { isMobile } = useResponsive()
const { t, tl, locale } = useLocale()
const {
  open: notifyOpen,
  hoverDriven: notifyHoverDriven,
  show: showNotifications,
  pin: pinNotifications,
  close: closeNotifications,
  leaveHover: leaveNotificationsHover,
} = useNotificationPanel()
const { open: wallpaperOpen, show: showWallpaper } = useWallpaperGallery()

/* ===== 顶栏工具位悬停浮层（抖音式：鼠标移上就弹，不用点） =====
   进入留 70ms、离开留 140ms：划过一行图标时不会误弹，从图标挪进
   浮层（两者间有 8px 间隙）也不会闪一下又收起。 */
type UtilCard = 'client' | 'wallpaper' | 'publish'
const utilCard = ref<UtilCard | ''>('')
let utilCardTimer: number | null = null

function clearUtilCardTimer() {
  if (utilCardTimer !== null) {
    window.clearTimeout(utilCardTimer)
    utilCardTimer = null
  }
}

function openUtilCard(card: UtilCard) {
  clearUtilCardTimer()
  utilCardTimer = window.setTimeout(() => {
    utilCardTimer = null
    // 同一时刻只留一层浮层：通知面板可能常驻着，先收起再亮出新卡片
    closeNotifications()
    utilCard.value = card
  }, 70)
}

function closeUtilCard(delay = 140) {
  clearUtilCardTimer()
  if (!utilCard.value) return
  utilCardTimer = window.setTimeout(() => {
    utilCardTimer = null
    utilCard.value = ''
  }, delay)
}

function dismissUtilCard() {
  clearUtilCardTimer()
  utilCard.value = ''
}

/** 铃铛点击：悬停打开时点击转为常驻（不反手关掉），已常驻时再点收起 */
function onNotifyClick() {
  // 游客点铃铛：直接去登录，不发通知请求（后端 401 会变成一条错误提示）
  if (!auth.isLoggedIn) {
    closeNotifications()
    void router.push({ path: '/login', query: { reason: 'notification' } })
    return
  }
  if (!notifyOpen.value) showNotifications('click')
  else if (notifyHoverDriven.value) pinNotifications()
  else closeNotifications()
}

/** 鼠标移上铃铛：先收掉其它工具位的浮层，再弹通知面板 */
function onNotifyHover() {
  if (!auth.isLoggedIn) return
  dismissUtilCard()
  showNotifications('hover')
}

function openWallpaperLibrary() {
  dismissUtilCard()
  closeNotifications()
  showWallpaper()
}

function goCommunity() {
  dismissUtilCard()
  void navTo('/student/community', '交流社区')
}

/**
 * 桌面整体缩放：窗口变窄时不重排，而是把完整布局等比缩小。
 * 参考宽度 1024：常见笔记本/窄窗口下不再过度缩小，顶栏 72、侧栏 208
 * 基本保持小红书同档位的观感；更窄时才按比例整体缩小。
 */
const DESKTOP_REF_WIDTH = 1024
const deskZoom = ref(1)
function updateDeskZoom() {
  if (isMobile.value) {
    deskZoom.value = 1
    return
  }
  const raw = window.innerWidth / DESKTOP_REF_WIDTH
  deskZoom.value = Math.round(Math.min(1, Math.max(0.5, raw)) * 1000) / 1000
}
watch(isMobile, updateDeskZoom)

/* ===== 抬头边界：静止无边框，滚动 / 路由切换时才出现 =====
   各页面的滚动容器不统一（有的整页、有的页根），用捕获阶段监听
   .main-area 内所有 scroll，避免逐个页面接事件。 */
const mainAreaRef = ref<HTMLElement | null>(null)
/** English 全文：语言切到 en 时把页面与弹层里的中文文本批量翻成英文 */
const { translating: pageTranslating, retranslate: retranslatePage } = usePageTranslation()
let mainAreaEl: HTMLElement | null = null
const headerScrolled = ref(false)

function onMainAreaScroll(e: Event) {
  const target = e.target
  if (!(target instanceof HTMLElement)) return
  headerScrolled.value = target.scrollTop > 4
}

watch(() => route.fullPath, () => {
  headerScrolled.value = false
})

const academicTab = computed(() => {
  const path = route.path
  if (path.startsWith('/student/portfolio')) return 'portfolio'
  if (path.startsWith('/student/plan')) return 'plan'
  if (path.startsWith('/student/schedule')) {
    const tab = typeof route.query.tab === 'string' ? route.query.tab : 'schedule'
    // 成绩分析已并入课程表：下钻到成绩视图时侧边仍高亮「课程表」
    return tab === 'grades' ? 'schedule' : tab
  }
  return ''
})

const academicParentActive = computed(() =>
  route.path.startsWith('/student/schedule') ||
  route.path.startsWith('/student/plan') ||
  route.path.startsWith('/student/portfolio'),
)

const campusActive = computed(() =>
  route.path.startsWith('/student/news') ||
  route.path.startsWith('/student/resources') ||
  route.path.startsWith('/student/campus'),
)

const communityActive = computed(() =>
  route.path.startsWith('/student/community') ||
  route.path.startsWith('/student/circles'),
)

/** 小城老师对话壳：左侧使用对话会话侧边栏，隐藏全局学生导航 */
const isTeacherShell = computed(() => route.path.startsWith('/student/teacher'))

/** 主导航当前选中的 key；AI 导师由侧栏主按钮承接，不参与主分组 */
const navActiveKey = computed(() => {
  if (route.path === '/student/today') return 'today'
  if (academicParentActive.value) return 'academic'
  if (route.path.startsWith('/student/growth')) return 'growth'
  if (campusActive.value) return 'campus'
  if (communityActive.value) return 'community'
  return ''
})

/** 顶栏全局搜索：按当前页面切换搜索语境（小红书式单搜索入口） */
const globalKeyword = ref('')
const globalSearchRef = ref<HTMLInputElement | null>(null)
/** 顶栏搜索的历史与推荐（与页面内搜索分开存，互不串味） */
const {
  items: globalSearchHistory,
  add: rememberGlobalSearch,
  remove: removeGlobalSearch,
  clear: clearGlobalSearch,
} = useSearchHistory('global')
const globalSearchAssistOpen = ref(false)
const globalSearchRecommendations = [
  { id: 'holiday', title: '放假安排', subtitle: '校历与假期通知', icon: '假' },
  { id: 'scholarship', title: '奖学金', subtitle: '评奖评优与公示', icon: '奖' },
  { id: 'lecture', title: '讲座活动', subtitle: '本周校园活动', icon: '讲' },
  { id: 'lost', title: '失物招领', subtitle: '社区失物 / 招领', icon: '失' },
  { id: 'job', title: '招聘信息', subtitle: '实习与就业动态', icon: '聘' },
]
const infoOpen = ref(false)
const infoDialog = ref({ title: '', lines: [] as string[] })

const searchPlaceholder = computed(() => {
  if (locale.value === 'en') return t('topbar.search')
  if (route.path.startsWith('/student/messages/add')) return '搜索 学号 / 姓名'
  if (route.path.startsWith('/student/messages')) return '搜索消息 / 联系人'
  return t('topbar.search')
})

function submitGlobalSearch() {
  const q = globalKeyword.value.trim()
  rememberGlobalSearch(q)
  globalSearchAssistOpen.value = false
  if (route.path.startsWith('/student/messages')) {
    void router.push({ path: route.path, query: q ? { q } : {} })
    return
  }
  void router.push({ path: '/student/news', query: q ? { q } : {} })
}

function pickGlobalSearch(word: string) {
  globalKeyword.value = word
  submitGlobalSearch()
}

/** 失焦延迟关闭：留出点击面板内条目的时间 */
function closeGlobalSearchAssist() {
  window.setTimeout(() => { globalSearchAssistOpen.value = false }, 120)
}

function focusGlobalSearch() {
  globalSearchRef.value?.focus()
  globalSearchRef.value?.select()
}

function openInfo(title: string, lines: string[]) {
  infoDialog.value = { title, lines }
  infoOpen.value = true
}

/** 侧栏「更多 / 关于我们」的动作：能落地的都接到真实页面/浮层，未开放的明确提示 */
function onSideAction(key: string) {
  switch (key) {
    case 'intro':
      aboutOpen.value = true
      break
    case 'news':
      void navTo('/student/news', t('about.news'))
      break
    case 'responsibility':
      openInfo(t('responsibility.title'), tl('responsibility.lines'))
      break
    case 'join':
      openInfo(t('join.title'), tl('join.lines'))
      break
    case 'contact':
      openInfo(t('contact.title'), tl('contact.lines'))
      break
    case 'privacy':
      openInfo(t('privacy.title'), tl('privacy.lines'))
      break
    case 'help':
      void navTo('/student/feedback', t('more.help'))
      break
    case 'shortcuts':
      openInfo(t('shortcuts.title'), tl('shortcuts.lines'))
      break
    case 'search':
      focusGlobalSearch()
      break
    case 'install':
      handleInstall()
      break
    case 'popup':
      openMiniWindow()
      break
  }
}

/** 添加到桌面：支持 PWA 安装时直接唤起，否则给出浏览器操作说明 */
let installPrompt: any = null
function onBeforeInstall(e: Event) {
  e.preventDefault()
  installPrompt = e
}
function handleInstall() {
  if (installPrompt) {
    installPrompt.prompt()
    installPrompt = null
    return
  }
  openInfo(t('install.title'), tl('install.lines'))
}

/** 小窗模式：浏览器允许时开一个窄窗口，适合边看资讯边做别的事 */
function openMiniWindow() {
  const win = window.open(
    window.location.href,
    'mian-mini',
    'width=480,height=820,menubar=no,toolbar=no,location=no,status=no,resizable=yes,scrollbars=yes',
  )
  if (!win) ElMessage.warning('浏览器拦截了小窗，请允许本站弹出窗口后重试')
}

/** Ctrl / ⌘ + K：与小红书一致的全站搜索快捷键 */
function onGlobalKeydown(e: KeyboardEvent) {
  if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === 'k') {
    e.preventDefault()
    focusGlobalSearch()
  }
}

const aboutOpen = ref(false)
function goFeedbackFromAbout() {
  aboutOpen.value = false
  goTo('/student/feedback')
}
function openExternal(url: string) {
  aboutOpen.value = false
  window.open(url, '_blank', 'noopener,noreferrer')
}

function onSideNavSelect(path: string, feature: string) {
  void navTo(path, feature)
}

watch(() => route.fullPath, () => {
  closeNotifications()
  dismissUtilCard()
  // 个人主页现在只盖住内容区，侧边栏仍可点：换路由时必须收起，否则会挡在新页面上
  closeUserHomepage()
  // 路由切换后页面内容陆续渲染：两次补翻译（首次可能只赶上骨架/旧页面）
  window.setTimeout(() => retranslatePage(document.body), 100)
  window.setTimeout(() => retranslatePage(document.body), 800)
})


// 路由过渡分方向（2026-10 起，与页内子页的覆盖式观感对齐）：三种过渡、一张层级表，
// 配置在 utils/routeTransition.ts 的 ROUTE_NAV_DEPTH —— 校园资讯 / 消息 及其子页
// （messages/search、messages/add、portfolio）都在那张表里标了层级，这里只按
// 「下钻 = route-subpage、返回 = route-subpage-back、平级 = page-card」取名字，
// 不再维护一份 if 路径列表（此前 quickPagePaths 里 plan/growth/emotion 早就变成
// 重定向、永远匹配不到，只剩 portfolio 一条真正生效）。
// 1) 推入：.route-subpage —— 新页从右滑入盖住旧页，旧页原地不动。
//    **不能用 .subpage** —— 那个类给页内场景设计（主页面在 Transition 之外、没有
//    leave 元素）。桌面端路由页是流内布局，离场页不脱流就会与进场页分摊高度
//    （各约 50%）→ 高度塌陷抽搐；移动端子页自身是 fixed 整屏覆盖层，离场页留在流内
//    也不会被分摊高度，几何规则见 animations.css 路由段的断点拆分。
// 2) 返回：.route-subpage-back —— 离场的子页**原路向右滑出**，一级页原地露出来。
//    两页同时位移是「传送带」穿帮（此前用户反馈过「退出动画不对」），所以滑动的
//    只有该动的那一页。
// 3) 平级（底部导航 / 顶栏之间，如校园资讯 ↔ 消息 ↔ 驾驶舱）：卡片式切换。
//
// 为什么用 router.beforeEach 而不是 watch(route.path)：**返回（router.back()）会输**。
// popstate 那条路径上，路由提交与 <router-view> 的 patch 挨得太近 —— 实测（390×844，
// 消息搜索页点返回）离开元素拿到的是上一次的过渡名（route-subpage-leave-*），
// 而 animations.css 只定义了 .route-subpage-back-leave-active，于是「没有动画、
// 干等 320ms 再消失」。守卫在路由提交之前跑，name 一定是这一趟的。
const stopTransitionGuard = router.beforeEach((to, from) => {
  // 学业中心的功能子页没有独立路径（/student/plan 等旧路由都 redirect 到
  // /student/schedule?tab=xxx），只有带上 ?tab= 才能把它和「平级切到学业中心主页」
  // 区分开：前者是下钻子页（右滑 + 下层让位），后者仍是页签级淡入。
  const tabOf = (r: typeof to) => (typeof r.query.tab === 'string' ? r.query.tab : undefined)
  setPageTransition(resolvePageTransition(to.path, from.path, {
    toTab: tabOf(to),
    fromTab: tabOf(from),
  }))
})
onUnmounted(stopTransitionGuard)

/* 路由进度条：懒加载 chunk 未到之前，顶部给出 2px 品牌蓝反馈（抖音式“切页有回应”） */
const routeProgress = ref(false)
let progressTimer: number | null = null
const stopProgressStart = router.beforeEach((to, from) => {
  if (to.path === from.path) return
  if (progressTimer) { window.clearTimeout(progressTimer); progressTimer = null }
  routeProgress.value = true
})
const stopProgressEnd = router.afterEach(() => {
  if (progressTimer) window.clearTimeout(progressTimer)
  progressTimer = window.setTimeout(() => { routeProgress.value = false }, 220)
})
onUnmounted(() => {
  stopProgressStart()
  stopProgressEnd()
  if (progressTimer) window.clearTimeout(progressTimer)
})

/** 只有覆盖式过渡需要显式时长兜底移除（离场页脱流，见 animations.css）；
    卡片切换交给 Vue 自动检测，与 CSS 时长精确对齐 */
const transitionDuration = computed(() => {
  // 子页横滑的位移是一屏宽（320ms，与 animations.css 同步）；卡片切换交给 Vue 自动检测
  if (pageTransition.value === 'route-subpage' || pageTransition.value === 'route-subpage-back') return 320
  return undefined
})

// 移动端底部导航
// 「工作台」页签已改为「消息」：会话 / 通讯录 / 论坛互动集中在这里。
// 办事入口（请假 / 证明 / 项目）已并入学业中心 · 请假服务子页，旧工作台整页下线，
// /student/workbench 只保留重定向，不再渲染任何页面。
const mobileNavItems = [
  { key: 'campus', label: t('nav.campus'), icon: Memo, route: '/student/campus' },
  { key: 'schedule', label: t('nav.academic'), icon: Odometer, route: '/student/schedule' },
  { key: 'agent', label: '绵小城', iconImg: '/images/校徽_圆形.png', center: true, route: '/student/teacher' },
  { key: 'messages', label: '消息', icon: Message, route: '/student/messages', badge: true },
  { key: 'profile', label: '个人中心', icon: User, route: '/student/profile' },
]

const activeNavKey = computed(() => {
  const path = route.path
  if (path === '/student' || path.startsWith('/student/agent') || path.startsWith('/student/ai') || path.startsWith('/student/teacher')) return 'agent'
  if (path.startsWith('/student/campus')) return 'campus'
  if (path.startsWith('/student/schedule') || path.startsWith('/student/growth') || path.startsWith('/student/grade') || path.startsWith('/student/plan') || path.startsWith('/student/portfolio')) return 'schedule'
  if (path.startsWith('/student/profile')) return 'profile'
  if (path.startsWith('/student/messages')) return 'messages'
  return 'agent'
})

/**
 * 底部悬浮导航只属于「一级页面」：即底部五个页签自身对应的路由。
 * 二级及更深层的页面（作品集 / 资源空间 / 我的关怀 / 材料归档 / 我的文件 / 反馈等）
 * 一律不挂全局导航 —— 它们的返回由上页或子页自己的返回链路承担，
 * 否则子页里会出现与当前上下文无关的页签，还会压住子页底部内容。
 * 页内下钻的子页（学生详情、个人中心设置等）通过 useMobileSubPage 登记，
 * 打开期间同样隐藏导航。
 */
const TAB_BAR_ROUTES = new Set([
  '/student',
  '/student/agent',
  '/student/teacher',
  '/student/campus',
  '/student/schedule',
  '/student/messages',
  // 消息页「好友」视图是它自己的地址（同一页面、另一个视图），仍属一级页面
  '/student/messages/friends',
  '/student/profile',
])

/**
 * 搜索页退场期间的「导航让位」：底部导航属于底下那页（消息列表），
 * 它 z-index 1000，会浮在正在下滑的搜索页上面 —— 看起来像导航提前跳出来压着页面。
 * 先按住 360ms（与下滑动画同长），等搜索页滑走再挂载，导航跟着列表一起露出来。
 */
const showTabBar = computed(() =>
  isMobile.value && TAB_BAR_ROUTES.has(route.path) && !hasOpenSubPage.value
)

// 悬浮胶囊的底部让位（加到页面根元素上，而不是 .main-area 的外层内边距）。
// 注意这里**不跟 showTabBar 走**：showTabBar 在打开子页的那一刻就变 false，
// 若留白一起撤掉，页面根元素的 padding-bottom:82px 会瞬间消失 —— 此时子页
// 正向左推开这一页（-30%），观感是内容突然往上跳一截，比导航消失更割裂。
// 子页是整屏不透明覆盖层，这点留白看不见，所以按「路由是否页签页」来算：
// 页签页一直留白（含子页打开期间），非页签路由（消息搜索 / 添加朋友）为 0。
const dockInsetOn = computed(() => isMobile.value && TAB_BAR_ROUTES.has(route.path))
useDockInset(dockInsetOn)

function handleNavSelect(item: { route: string; label?: string }) {
  if (item.route.startsWith('/student/campus')) {
    router.push(item.route)
    return
  }
  void navTo(item.route, item.label ? `进入${item.label}` : '使用该功能')
}

/** 游客点按受限入口：先提示登录，同意后回登录页；登录用户正常跳转 */
async function navTo(path: string, feature: string) {
  if (auth.guest && !path.startsWith('/student/campus')) {
    await promptLogin(feature)
    return
  }
  router.push(path)
}

function goHome() {
  if (auth.guest) {
    router.push('/student/campus')
    return
  }
  // 网页端首页 = 新「今天」；移动端保持原来的 AI 首页
  router.push(isMobile.value ? '/student' : '/student/today')
}

function goLogin() {
  auth.exitGuest()
  router.push({ path: '/login', query: { reason: 'login' } })
}

/**
 * 全局未读提示：单聊 + 群聊 + 站内通知三路汇总（此前漏算站内通知），
 * WS 实时 + 5s 轮询兜底；红点可点击清除。
 * 用 msgTotal 而不是 total：论坛互动未读归交流社区页的互动消息入口，
 * 不该让底部「消息」页签亮红点（否则又变成两套消息在同一处提示）。
 */
const {
  msgTotal: unreadCount,
  notification: noticeUnread,
  refresh: refreshUnread,
  start: startUnreadWatch,
  stop: stopUnreadWatch,
} = useUnreadSummary()

/** 站内通知 SSE 订阅：通知落库后立即刷新铃铛，不依赖 5 秒轮询 */
let stopNoticeRealtime: (() => void) | null = null

/**
 * 勋章结算与奖励动画：布局层只负责「进应用时结算一次」，
 * 动画本身由 BadgeAwardOverlay 渲染，因此切到任何页面都能看到获得动画。
 */
const { currentAward, awardRemaining, sync: syncBadgeAwards, consume, skipAll } = useBadgeAward()

// 驾驶舱首屏数据预热：布局常驻，登录后空闲时先把课程/画像/AI 主动发现/待办灌入模块级缓存，
// 这样首次切到驾驶舱也能首帧渲染真实内容，不会出现「骨架 → 内容」的高度跳变（卡片抽搐）
let warmTimer: number | undefined
function warmDashboardCache() {
  // 已缓存或当前就在驾驶舱（页面自己会拉）则不重复请求
  if (route.path === '/student/schedule') return
  if (!studentDataCache.courses) void getCourses().then(list => { studentDataCache.courses = list as Course[] }).catch(() => {})
  if (!studentDataCache.profile) void getGrowthProfile().then(p => { studentDataCache.profile = p }).catch(() => {})
  if (!studentDataCache.actions) void fetchProactiveActions().then(all => { studentDataCache.actions = all.filter(a => a.target_role === 'student') }).catch(() => {})
  if (!studentDataCache.tasks) void getToday().then(t => { studentDataCache.tasks = t }).catch(() => {})
}

onMounted(() => {
  mainAreaEl = mainAreaRef.value
  mainAreaEl?.addEventListener('scroll', onMainAreaScroll, true)
  updateDeskZoom()
  window.addEventListener('resize', updateDeskZoom)
  window.addEventListener('keydown', onGlobalKeydown)
  window.addEventListener('beforeinstallprompt', onBeforeInstall)
  // 游客只浏览公开内容，跳过所有需要登录态的请求（未读/勋章/数据预热）
  if (auth.guest) return
  startUnreadWatch()
  startRealtime()
  stopNoticeRealtime = onRealtimeData(['student-notification'], () => { void refreshUnread() })
  // 勋章结算放在首屏请求之后，避免与页面自身的数据请求抢占带宽
  window.setTimeout(() => { void syncBadgeAwards() }, 900)
  // 延迟 1.2s 让当前页首屏请求先走，再后台预热
  warmTimer = window.setTimeout(warmDashboardCache, 1200)
})

onUnmounted(() => {
  mainAreaEl?.removeEventListener('scroll', onMainAreaScroll, true)
  mainAreaEl = null
  window.removeEventListener('resize', updateDeskZoom)
  window.removeEventListener('keydown', onGlobalKeydown)
  window.removeEventListener('beforeinstallprompt', onBeforeInstall)
  stopUnreadWatch()
  stopNoticeRealtime?.()
  stopNoticeRealtime = null
  stopRealtime()
  if (warmTimer) window.clearTimeout(warmTimer)
})

function goTo(path: string) { router.push(path) }
function goCompose() {
  dismissUtilCard()
  void navTo('/student/community?compose=1', '发布动态')
}

function logout() {
  confirmLogout()
}
</script>

<style scoped>
.route-progress {
  position: fixed;
  top: 0;
  left: 0;
  z-index: 4000;
  height: 2px;
  width: 0;
  background: linear-gradient(90deg, #4d6bfe, #7c5cff);
  border-radius: 0 2px 2px 0;
  animation: route-progress-grow 1.4s cubic-bezier(.1, .7, .3, 1) forwards;
  pointer-events: none;
}
@keyframes route-progress-grow {
  0% { width: 0; opacity: 1; }
  70% { width: 82%; }
  100% { width: 92%; opacity: 1; }
}
.app-shell {
  display: flex;
  flex-direction: column;
  width: 100%;
  height: 100vh;
  background: #ffffff;

  /* 底部导航选中态变量：MobileTabBar 是学生/教师共用组件，
     这里只覆盖学生端，其它端仍是品牌蓝 */
  --tab-active-color: #14171a;
  --tab-active-chip: #f0f1f4;
  --tab-idle-color: #4b5158;
  --tab-center-bg: radial-gradient(circle at 32% 26%, #ffffff 0%, #f7f8f9 58%, #eef0f2 100%);
  --tab-center-glow: rgba(20, 23, 26, 0.06);
  --tab-center-ring: rgba(20, 23, 26, 0.10);
  --tab-center-glow-strong: rgba(20, 23, 26, 0.10);

  overflow: hidden;
}
@media (min-width: 768px) {
  .app-shell { background: #ffffff; }
}

/* 桌面整体缩放：布局仍按 1440 CSS px 排版，再整体缩到视口宽度。
   width/height 反向补偿，保证缩放后刚好铺满视口，不出现空白或滚动条。 */
.app-shell.is-desk-scaled {
  width: calc(100% / var(--desk-zoom));
  height: calc(100vh / var(--desk-zoom));
  zoom: var(--desk-zoom);
}

/* 移动(App)模式：宽屏下模拟手机容器，居中限宽。
   注意这两个条件是「且」：
   - 视口够宽（≥600px）：否则真机上容器被限到 440px 后撑不满屏幕，
     两侧会露出 .app-shell 的浅蓝渐变底，加上下面那圈大投影，
     看上去就是页面四周浮着一圈蓝黑边框；
   - 视口是移动布局（isMobile，由 .app-mobile 类保证）。
   真机（常见 360~430px）两个条件不同时成立，因此容器铺满全屏、无描边无投影。 */
@media (min-width: 600px) {
  .app-mobile {
    max-width: 440px;
    margin: 0 auto;
    box-shadow: 0 0 0 1px rgba(255,255,255,0.08), 0 24px 48px rgba(0,0,0,0.4);
  }
}

/* 底部导航是悬浮胶囊（见 MobileTabBar）：左右内缩、居中由组件自身的
   left:50% + translateX(-50%) 完成，宽屏预览时胶囊中心与手机容器中心重合，
   所以这里不再需要把 left/right 拉平到容器宽度。 */

/* 真机全屏时容器铺满，`.app-shell` 的浅蓝渐变会在卡片四周透出来一圈 —— 那正是
   「页面外一圈蓝边」的另一半。移动布局下把它改成纯白：页面白卡与屏边之间是白色留白，
   不是蓝色留白。宽屏预览（≥600px）仍保留渐变，让居中的手机容器浮起来。 */
@media (max-width: 599px) {
  .app-shell { background: #fff; }
}

/* ===== 网页端：顶栏 + 左侧导航 + 右侧内容区 ===== */
.app-body {
  position: relative;
  flex: 1;
  min-width: 0;
  min-height: 0;
  height: auto;
  display: flex;
  flex-direction: row;
  overflow: hidden;
}
.app-sidebar {
  width: 224px;
  flex: 0 0 224px;
  height: 100vh;
  display: flex;
  flex-direction: column;
  padding: 13px 11px 12px;
  background: #15181f;
  border-right: 1px solid #242933;
  color: #8d95a3;
  overflow: hidden;
  transition: width .2s var(--stu-ease, ease), flex-basis .2s var(--stu-ease, ease);
  z-index: 110;
}
.sidebar-collapsed .app-sidebar {
  width: 72px;
  flex-basis: 72px;
  padding-left: 9px;
  padding-right: 9px;
}
.side-brand {
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
  padding: 4px 8px 15px;
  border: 0;
  background: transparent;
  color: #fff;
  text-align: left;
  cursor: pointer;
}
.side-brand-logo {
  width: 33px;
  height: 33px;
  flex: 0 0 33px;
  border-radius: 10px;
  object-fit: cover;
  box-shadow: 0 4px 12px rgba(77, 107, 254, .28);
}
.side-brand-copy { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.side-brand-copy b { font-size: 15px; line-height: 1.2; letter-spacing: .2px; }
.side-brand-copy em { color: #69717f; font-size: 8.5px; font-style: normal; letter-spacing: 1.2px; }
.sidebar-collapsed .side-brand { justify-content: center; padding-left: 0; padding-right: 0; }
.side-nav { flex: 1; min-height: 0; overflow-y: auto; scrollbar-width: none; }
.side-nav::-webkit-scrollbar { display: none; }
.side-group { display: flex; flex-direction: column; }
.side-label {
  padding: 11px 10px 5px;
  color: #5d6572;
  font-size: 8.5px;
  font-weight: 650;
  letter-spacing: 1.3px;
}
.side-item,
.side-sub-item {
  display: flex;
  align-items: center;
  gap: 9px;
  width: 100%;
  min-width: 0;
  border: 0;
  background: transparent;
  text-align: left;
  cursor: pointer;
  font-family: inherit;
  transition: background .16s ease, color .16s ease;
}
.side-item {
  height: 37px;
  padding: 0 10px;
  border-radius: 8px;
  color: #98a0ad;
  font-size: 12.5px;
  font-weight: 500;
}
.side-item:hover { background: #1d222c; color: #fff; }
.side-item.is-active { background: #222834; color: #fff; }
.side-item.is-active > .el-icon { color: #8ea2ff; }
.side-item > .el-icon { flex-shrink: 0; color: #7e8795; font-size: 16px; }
.side-chevron { margin-left: auto; color: #5f6775 !important; font-size: 12px !important; }
.side-sub { margin: 3px 0 3px 17px; padding-left: 8px; border-left: 1px solid #2b303b; }
.side-sub-item {
  height: 31px;
  padding: 0 9px;
  border-radius: 7px;
  color: #8d95a3;
  font-size: 11.5px;
  font-weight: 450;
}
.side-sub-item:hover { background: #1d222c; color: #fff; }
.side-sub-item.is-active {
  background: rgba(77, 107, 254, .14);
  color: #aab8ff;
  box-shadow: inset 2px 0 0 #5f7aff;
}
.side-sub-item.is-active .el-icon { color: #aab8ff; }
.side-sub-item .el-icon { flex-shrink: 0; font-size: 14px; color: #6f7786; }
.sidebar-collapsed .side-item { justify-content: center; padding: 0; }
.sidebar-collapsed .side-sub { display: none; }
.side-bottom { margin-top: auto; padding-top: 10px; border-top: 1px solid #252a34; }
.side-user {
  display: flex;
  align-items: center;
  gap: 9px;
  width: 100%;
  padding: 9px 8px 2px;
  border: 0;
  background: transparent;
  color: #e7e9ee;
  text-align: left;
  cursor: pointer;
}
.sidebar-collapsed .side-user { justify-content: center; padding-left: 0; padding-right: 0; }
.side-user-copy { display: flex; flex: 1; flex-direction: column; gap: 1px; min-width: 0; }
.side-user-copy b { overflow: hidden; font-size: 10.5px; font-weight: 600; text-overflow: ellipsis; white-space: nowrap; }
.side-user-copy em { color: #626a78; font-size: 8.5px; font-style: normal; }
.side-user-setting { color: #626a78; font-size: 14px; }
.side-login {
  width: 100%;
  height: 34px;
  border: 1px solid #343a47;
  border-radius: 8px;
  background: #20242e;
  color: #fff;
  font-family: inherit;
  font-size: 11px;
  cursor: pointer;
}

/* 恢复浅色侧栏：白底、黑字、黑色选中胶囊 */
.app-sidebar {
  background: #fff;
  border-right: 1px solid var(--stu-border, #e9ebee);
  color: var(--stu-muted, #6b7280);
  box-shadow: 1px 0 0 rgba(17, 19, 24, .01);
}
.side-brand { color: var(--stu-ink, #111318); }
.side-brand-copy b { color: var(--stu-ink, #111318); }
.side-brand-copy em { color: var(--stu-subtle, #9aa0a6); }
.side-label { color: var(--stu-subtle, #9aa0a6); }
.side-item { color: var(--stu-muted, #6b7280); }
.side-item > .el-icon { color: #9aa0a6; }
.side-item:hover { background: #f5f6f8; color: var(--stu-ink, #111318); }
.side-item.is-active {
  background: var(--stu-ink, #111318);
  color: #fff;
  box-shadow: 0 4px 12px rgba(17, 19, 24, .14);
}
.side-item.is-active > .el-icon { color: #fff; }
.side-item.is-parent-active {
  background: #f4f5f7;
  color: var(--stu-ink, #111318);
}
.side-item.is-parent-active > .el-icon { color: var(--stu-primary, #4d6bfe); }
.side-chevron { color: var(--stu-subtle, #9aa0a6) !important; }
.side-sub { border-left: 1px solid #eef0f3; }
.side-sub-item { color: var(--stu-muted, #6b7280); }
.side-sub-item .el-icon { color: #9aa0a6; }
.side-sub-item:hover { background: #f5f6f8; color: var(--stu-ink, #111318); }
.side-sub-item.is-active {
  background: var(--stu-ink, #111318);
  color: #fff;
  box-shadow: none;
}
.side-sub-item.is-active .el-icon { color: #fff; }
.side-bottom { border-top: 1px solid #eef0f3; }
.side-user { color: var(--stu-ink, #111318); }
.side-user-copy b { color: var(--stu-ink, #111318); }
.side-user-copy em { color: var(--stu-subtle, #9aa0a6); }
.side-user-setting { color: var(--stu-subtle, #9aa0a6); }
.side-login {
  border-color: var(--stu-border, #e9ebee);
  background: #fff;
  color: var(--stu-ink, #111318);
}
.topbar-brand {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 0;
  border: 0;
  background: transparent;
  font-family: inherit;
  cursor: pointer;
  flex-shrink: 0;
}
.topbar-brand-logo {
  width: 30px;
  height: 30px;
  border-radius: 50%;
  object-fit: cover;
  box-shadow: 0 0 0 1px rgba(17, 19, 24, .06);
}
.topbar-brand-copy { display: flex; flex-direction: column; gap: 1px; text-align: left; }
.topbar-brand-copy b {
  color: var(--stu-ink, #111318);
  font-family: "StuBrandDisplay", var(--stu-brand-font, var(--stu-font, sans-serif));
  font-size: 20px;
  line-height: 1.15;
  letter-spacing: .03em;
  font-weight: 400;
}
.topbar-brand-copy em { display: none; }

/* 顶栏通栏：白底 + 细分割线；内层与页面共用 1440 内容轴 */
.desktop-topbar {
  position: relative;
  z-index: 120;
  height: var(--stu-header-h, 64px);
  flex-shrink: 0;
  background: #fff;
  border-bottom: 0;
  transition: box-shadow .2s ease;
}
.desktop-topbar.is-elevated {
  box-shadow: 0 6px 18px rgba(17, 19, 24, .05);
}
.topbar-inner {
  width: min(100% - 2 * var(--stu-gutter, 32px), var(--stu-content-max, 1440px));
  height: 100%;
  margin: 0 auto;
  display: flex;
  align-items: center;
  gap: clamp(14px, 2vw, 28px);
}
.topbar-search {
  position: relative;
  flex: 0 1 620px;
  min-width: 220px;
  height: 40px;
  margin-inline: auto;
  display: flex;
  align-items: center;
  gap: 4px;
  padding: 0 0 0 18px;
  border: 1px solid transparent;
  border-radius: 999px;
  background: #f5f5f5;
  color: var(--stu-subtle, #9aa0a6);
  overflow: hidden;
  transition: background .2s ease, border-color .2s ease, box-shadow .2s ease;
}
.topbar-search:focus-within {
  background: #fff;
  border-color: #e3e3e3;
  box-shadow: 0 2px 10px rgba(0, 0, 0, .04);
}
.topbar-search input {
  flex: 1;
  min-width: 0;
  border: 0;
  outline: 0;
  background: transparent;
  color: var(--stu-ink, #111318);
  font-family: inherit;
  font-size: 13.5px;
}
.topbar-search input::placeholder { color: var(--stu-subtle, #9aa0a6); }
.topbar-search input::-webkit-search-cancel-button { display: none; }
/* 右侧「搜索」按钮：与抖音一致，竖线分隔 + 放大镜 + 文案 */
.topbar-search-btn {
  align-self: stretch;
  flex-shrink: 0;
  display: inline-flex;
  align-items: center;
  gap: 7px;
  margin-left: 8px;
  padding: 0 18px;
  border: 0;
  border-left: 1px solid #e3e3e3;
  background: transparent;
  color: #1f2329;
  font-family: inherit;
  font-size: 13px;
  font-weight: 550;
  cursor: pointer;
}
.topbar-search-btn:hover { color: #fe2c55; }
.topbar-search-clear {
  border: 0;
  background: transparent;
  color: var(--stu-subtle, #9aa0a6);
  font-size: 18px;
  line-height: 1;
  cursor: pointer;
}
.topbar-search-clear:hover { color: var(--stu-ink, #111318); }

.desktop-top-actions { display: flex; align-items: center; gap: 6px; flex-shrink: 0; }
/* 抖音顶栏同款工具位：图标在上、文字在下，紧凑尺寸 */
.topbar-util {
  position: relative;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 1px;
  min-width: 42px;
  height: 48px;
  padding: 0 3px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: #4b5563;
  font-family: inherit;
  font-size: 10px;
  line-height: 1.2;
  text-decoration: none;
  cursor: pointer;
  transition: background .16s ease, color .16s ease;
}
.topbar-util:hover { background: #f5f5f5; color: #111318; }
.topbar-util.is-open { background: #f5f5f5; color: #111318; }

/* 抖音式悬停浮层：鼠标移上工具位即弹出，离开缓冲区后收起 */
.topbar-util-slot { position: relative; display: flex; }
.topbar-pop {
  position: absolute;
  top: calc(100% + 8px);
  right: 0;
  z-index: 60;
  border: 1px solid #f0f1f3;
  border-radius: 12px;
  background: #fff;
  box-shadow: 0 16px 40px rgba(17, 19, 24, .16);
}
.topbar-pop-enter-active,
.topbar-pop-leave-active { transition: opacity .14s ease, transform .14s ease; }
.topbar-pop-enter-from,
.topbar-pop-leave-to { opacity: 0; transform: translateY(-6px); }
/* 深色壁纸预览自带底色/描边：这里只给定位，样式全部交给子组件 */
.topbar-pop-anchor {
  position: absolute;
  top: calc(100% + 8px);
  right: 0;
  z-index: 60;
}

.topbar-pop-client { width: 262px; padding: 14px; }
.topbar-pop-client-top { display: flex; align-items: center; gap: 10px; }
.topbar-pop-appicon {
  width: 40px;
  height: 40px;
  flex-shrink: 0;
  display: grid;
  place-items: center;
  border-radius: 10px;
  background: #fff5f7;
}
.topbar-pop-appicon img { width: 32px; height: 32px; object-fit: contain; }
.topbar-pop-title { display: block; color: #111318; font-size: 13.5px; font-weight: 700; }
.topbar-pop-sub { display: block; margin-top: 2px; color: #9aa0a6; font-size: 11.5px; }
.topbar-pop-download {
  height: 36px;
  margin-top: 12px;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  border-radius: 8px;
  background: #fe2c55;
  color: #fff;
  font-size: 12.5px;
  font-weight: 600;
  text-decoration: none;
  transition: background .16s ease;
}
.topbar-pop-download:hover { background: #e6244b; }
.topbar-pop-hint { margin: 8px 0 0; color: #9aa0a6; font-size: 11px; text-align: center; }

.topbar-pop-menu { width: 224px; padding: 6px; }
.topbar-pop-item {
  width: 100%;
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 9px 10px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  font-family: inherit;
  text-align: left;
  cursor: pointer;
  transition: background .16s ease;
}
.topbar-pop-item:hover { background: #fafafa; }
.topbar-pop-item-icon {
  width: 30px;
  height: 30px;
  flex-shrink: 0;
  display: grid;
  place-items: center;
  border-radius: 8px;
  background: #f4f4f5;
  color: #111318;
}
.topbar-pop-item-copy strong { display: block; color: #111318; font-size: 12.5px; font-weight: 600; }
.topbar-pop-item-copy span { display: block; margin-top: 1px; color: #9aa0a6; font-size: 11px; }
.topbar-util svg { color: #1f2329; }
.topbar-util-badge {
  position: absolute;
  top: 3px;
  right: 3px;
  min-width: 16px;
  height: 16px;
  padding: 0 4px;
  border-radius: 999px;
  background: #fe2c55;
  color: #fff;
  font-size: 9.5px;
  font-style: normal;
  font-weight: 600;
  line-height: 16px;
  text-align: center;
}
.topbar-util-new {
  position: absolute;
  top: 0;
  right: 0;
  padding: 0 4px;
  border-radius: 4px;
  background: #fe2c55;
  color: #fff;
  font-size: 8px;
  font-style: normal;
  line-height: 12px;
}
.topbar-translating {
  display: inline-flex;
  align-items: center;
  height: 28px;
  padding: 0 12px;
  border-radius: 999px;
  background: var(--stu-primary-weak, #eef2ff);
  color: var(--stu-primary, #4d6bfe);
  font-size: 11.5px;
  font-weight: 600;
  white-space: nowrap;
}
.topbar-user {
  width: 40px;
  height: 40px;
  padding: 0;
  display: grid;
  place-items: center;
  border: 0;
  border-radius: 50%;
  background: transparent;
  cursor: pointer;
}
.topbar-user:hover { background: #f3f4f6; }
.desktop-top-actions .guest-login-btn {
  height: 40px;
  padding: 0 18px;
  border: 1px solid var(--stu-border, #e9ebee);
  border-radius: 999px;
  background: #fff;
  color: var(--stu-ink, #111318);
  font-family: inherit;
  font-size: 13px;
  font-weight: 600;
  white-space: nowrap;
  cursor: pointer;
}
.desktop-top-actions .guest-login-btn:hover { border-color: #d6dbe6; background: #fafbfc; }

/* 桌面缩放模式下顶栏布局固定，不再按视口宽度隐藏品牌/缩短搜索框 */
@media (max-width: 767px) {
  .app-body { height: auto; }
}
.topbar {
  display: flex; align-items: center; justify-content: space-between;
  padding: 0 24px; height: 56px;
  background: rgba(255,255,255,.94);
  border-bottom: 1px solid var(--stu-border, #e9ebee);
  backdrop-filter: blur(12px);
  flex-shrink: 0; z-index: 100;
  box-shadow: none;
}
/* 移动(App)模式隐藏顶部抬头 */
.topbar-mobile { display: none !important; }
@media (max-width: 767px) {
  .topbar { display: none; }
}
.topbar-left { display: flex; align-items: center; gap: 8px; cursor: pointer; position: relative; z-index: 101; flex-shrink: 0; }
.topbar-badge { height: 36px; width: 36px; border-radius: 50%; object-fit: cover; filter: brightness(0.85) saturate(1.3); }
.logo { font-size: 18px; font-weight: 720; color: var(--stu-ink, #111318); letter-spacing: .5px; white-space: nowrap; }
.logo-divider { width: 1px; height: 18px; background: var(--stu-border-strong, #dfe3e8); margin: 0 6px; }
.motto {
  font-size: 12px; font-weight: 500;
  color: var(--stu-muted, #6b7280);
  letter-spacing: 2px;
}
.topbar-nav {
  display: flex; align-items: center; gap: 10px;
  margin-left: auto;
}
.nav-list {
  position: relative;
  display: flex; align-items: center; gap: 2px;
  padding: 4px;
  border-radius: 999px;
  background: rgba(243, 244, 246, 0.9);
  border: 1px solid rgba(17, 19, 24, 0.04);
}
/* 黑色胶囊是唯一的激活背景，滑动时只动这一层，文字颜色交叉淡入 */
.nav-indicator {
  position: absolute;
  left: 0;
  top: 4px;
  bottom: 4px;
  width: 0;
  border-radius: 999px;
  background: var(--stu-ink, #111318);
  box-shadow: 0 2px 8px rgba(17, 19, 24, 0.18);
  opacity: 0;
  transform: translateX(0);
  transition:
    transform 0.42s cubic-bezier(0.22, 1, 0.36, 1),
    width 0.42s cubic-bezier(0.22, 1, 0.36, 1),
    opacity 0.18s ease;
  will-change: transform, width;
  pointer-events: none;
}
.nav-indicator.is-ready { opacity: 1; }
.nav-item {
  position: relative;
  z-index: 1;
  display: flex; align-items: center; gap: 6px;
  padding: 7px 14px;
  border: 0;
  border-radius: 999px;
  background: transparent;
  color: var(--stu-muted, #6b7280);
  font-family: inherit;
  font-size: 13px; font-weight: 600;
  line-height: 1;
  cursor: pointer; white-space: nowrap;
  transition: color 0.24s ease, transform 0.24s ease, background 0.24s ease;
  animation: navItemIn 0.5s var(--stu-ease, cubic-bezier(.2, .8, .2, 1)) both;
}
.nav-item .el-icon { transition: transform 0.24s ease; }
.nav-item:hover {
  color: var(--stu-ink, #111318);
  transform: translateY(-1px);
  background: rgba(17, 19, 24, 0.05);
}
.nav-item.nav-active,
.nav-item.nav-active:hover {
  color: #fff;
  background: transparent;
  transform: none;
}
.nav-item.nav-active .el-icon { transform: scale(1.08); }
.nav-divider {
  width: 1px; height: 20px;
  background: var(--stu-border-strong, #dfe3e8);
  margin: 0 1px;
}
/* AI 是唯一强调按钮：深色底 + 扫光，激活时切换为品牌渐变 */
.ai-nav-btn {
  position: relative;
  display: flex; align-items: center; gap: 7px;
  height: 36px;
  padding: 0 16px;
  border: 0;
  border-radius: 999px;
  background: linear-gradient(135deg, #111318 0%, #2b3040 100%);
  color: #fff;
  font-family: inherit;
  font-size: 13px; font-weight: 650;
  letter-spacing: 0.1px;
  cursor: pointer;
  overflow: hidden;
  isolation: isolate;
  box-shadow: 0 4px 14px rgba(17, 19, 24, 0.18);
  transition: transform 0.25s ease, box-shadow 0.25s ease, background 0.25s ease;
  animation: navItemIn 0.5s var(--stu-ease, cubic-bezier(.2, .8, .2, 1)) 0.14s both;
}
.ai-nav-btn::after {
  content: '';
  position: absolute;
  inset: 0;
  z-index: -1;
  background: linear-gradient(110deg, transparent 20%, rgba(255, 255, 255, 0.24) 45%, transparent 70%);
  transform: translateX(-120%);
  transition: transform 0.65s ease;
}
.ai-nav-btn:hover {
  transform: translateY(-1px);
  box-shadow: 0 8px 22px rgba(77, 107, 254, 0.26);
}
.ai-nav-btn:hover::after { transform: translateX(120%); }
.ai-nav-btn.is-active {
  background: linear-gradient(135deg, var(--stu-primary, #4d6bfe) 0%, var(--stu-accent, #7c5cff) 100%);
  box-shadow: 0 6px 20px rgba(77, 107, 254, 0.3);
}
@keyframes navItemIn {
  from { opacity: 0; transform: translateY(-6px); }
  to { opacity: 1; transform: translateY(0); }
}
@media (prefers-reduced-motion: reduce) {
  .nav-indicator,
  .nav-item,
  .ai-nav-btn,
  .ai-nav-btn::after { animation: none; transition: none; }
}
/* 中等宽度（平板横屏 / 小笔记本）：先收口号，再收用户名和 AI 文案，
   保证 768px 仍是一行顶栏，而不是把 Logo 挤成竖排。 */
@media (max-width: 1180px) {
  .logo-divider,
  .motto { display: none; }
}
@media (max-width: 960px) {
  .topbar { padding: 0 16px; }
  .topbar-left { gap: 6px; }
  .nav-item { gap: 4px; padding: 7px 10px; font-size: 12.5px; }
  .nav-list { gap: 0; }
  .ai-nav-btn {
    width: 36px;
    padding: 0;
    justify-content: center;
  }
  .ai-nav-btn span { display: none; }
  .user-name { display: none; }
  .topbar-right { margin-left: 4px; }
}
.topbar-right { display: flex; align-items: center; gap: 2px; margin-left: 8px; }
.notice-btn,
.mobile-notice-btn {
  position: relative;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 34px;
  height: 34px;
  border: 0;
  border-radius: 10px;
  background: transparent;
  color: var(--stu-ink-2, #374151);
  cursor: pointer;
  transition: background .2s ease, color .2s ease;
}
.notice-btn:hover { background: #f5f6f8; color: var(--stu-ink, #111318); }
.notice-btn.has-urgent { color: #b91c1c; }
.notice-badge {
  position: absolute;
  top: 0;
  right: 0;
  min-width: 16px;
  height: 16px;
  padding: 0 4px;
  border-radius: 999px;
  border: 2px solid #fff;
  background: #ef4444;
  color: #fff;
  font-size: 9.5px;
  line-height: 12px;
  text-align: center;
  font-weight: 700;
  box-sizing: border-box;
}
.mobile-notice-btn,
.mobile-msg-btn {
  position: fixed;
  top: calc(env(safe-area-inset-top, 0px) + 10px);
  z-index: 80;
  color: #14171a;
  background: rgba(255,255,255,0.94);
  border: 1px solid rgba(20,23,26,0.08);
  box-shadow: 0 4px 14px rgba(20,23,26,0.12);
  backdrop-filter: blur(8px);
}
.mobile-notice-btn { right: 12px; }
.mobile-msg-btn { right: 56px; }
.mobile-notice-btn.has-urgent { color: #b91c1c; border-color: rgba(185,28,28,0.22); }
.user-btn { display: flex; align-items: center; gap: 8px; cursor: pointer; padding: 4px 8px; border-radius: 8px; color: var(--stu-ink, #111318); }
.user-btn:hover { background: #f3f4f6; }
.user-name { font-size: 13px; font-weight: 600; color: var(--stu-ink, #111318); }
.main-area { flex: 1; overflow: hidden; display: flex; flex-direction: column; position: relative; -ms-overflow-style: none; scrollbar-width: none; }
.main-area::-webkit-scrollbar { display: none; }
/* 底部让位不再由 .main-area 承担：外层内边距会把滚动区整体切短，
   内容到不了胶囊下面，胶囊就成了「坐在白带上」。改由 useDockInset() 把留白
   加到页面根元素（滚动容器）上，内容可以滚到胶囊下方，滚到底也不会被遮。 */
.main-area.has-bottom-bar { padding-bottom: 0; }

.contact-badge { position: absolute; top: 2px; right: 2px; }
.guest-login-btn {
  border: 1px solid rgba(255,255,255,0.45);
  background: rgba(255,255,255,0.12);
  color: #fff;
  font-size: 12px;
  padding: 6px 12px;
  border-radius: 999px;
  cursor: pointer;
  transition: background .2s ease;
}
.guest-login-btn:hover { background: rgba(255,255,255,0.22); }
:deep(.topbar-right .el-button) { color: rgba(255,255,255,0.85); }
:deep(.topbar-right .el-button:hover) { color: #ffffff; background: rgba(255,255,255,0.2); }
:deep(.topbar-right .el-divider--vertical) { border-color: rgba(255,255,255,0.3); }

/* 关于我们：小红书式居中信息浮层 */
.about-app {
  display: flex;
  flex-direction: column;
  align-items: center;
  padding: 2px 10px 6px;
  text-align: center;
}
.about-app-logo {
  width: 64px;
  height: 64px;
  border-radius: 50%;
  object-fit: cover;
  box-shadow: 0 8px 24px rgba(17, 19, 24, .12), 0 0 0 1px rgba(17, 19, 24, .04);
}
.about-app h3 {
  margin: 14px 0 5px;
  color: #111318;
  font-size: 20px;
  font-weight: 720;
  letter-spacing: -.02em;
}
.about-app-version { margin: 0; color: #9aa0a6; font-size: 12px; letter-spacing: .4px; }
.about-app-desc {
  margin: 16px 0 18px;
  color: #5f6673;
  font-size: 13.5px;
  line-height: 1.8;
  text-align: left;
}
.about-app-rows { width: 100%; display: flex; flex-direction: column; border-top: 1px solid #f0f1f3; }
.about-app-rows button {
  display: flex;
  align-items: center;
  justify-content: space-between;
  width: 100%;
  height: 46px;
  padding: 0 4px;
  border: 0;
  border-bottom: 1px solid #f5f6f8;
  background: transparent;
  color: #1f2329;
  font-family: inherit;
  font-size: 14px;
  font-weight: 500;
  cursor: pointer;
  transition: color .16s ease;
}
.about-app-rows button span { display: flex; align-items: center; gap: 9px; }
.about-app-rows button .el-icon { color: #6b7280; transition: color .16s ease; }
.about-app-rows button em { color: #9aa0a6; font-style: normal; }
.about-app-rows button:hover { color: var(--stu-primary, #4d6bfe); }
.about-app-rows button:hover .el-icon { color: var(--stu-primary, #4d6bfe); }
.about-app-copy { margin: 16px 0 0; color: #b0b4bb; font-size: 11px; }

/* 说明型浮层正文 */
.info-body p {
  margin: 0 0 10px;
  color: #5f6673;
  font-size: 13.5px;
  line-height: 1.8;
}
.info-body p:last-child { margin-bottom: 0; }
</style>

<style>
/* 手机端首屏底色与页面同色：App 冷启动时 CSS 先到、Vue 还没挂载，
   若这里写深色会先闪一屏深蓝（用户反馈的「启动时出现一会儿深色页面」）。
   宽屏预览（≥600px）才用深色，给居中的手机容器当背景。 */
html, body, #app {
  height: 100vh;
  overflow: hidden;
  margin: 0;
  background-color: #ffffff;
}
@media (min-width: 600px) {
  html, body, #app { background-color: #0f172a; }
}
.el-drawer__header { margin-bottom: 0 !important; padding: 6px 16px !important; }
.el-drawer__body { padding: 0 !important; }

/* 关于我们：Element Plus 弹窗 teleport 到 body，需全局样式 */
.about-dialog.el-dialog {
  border-radius: 18px;
  overflow: hidden;
}
.about-dialog .el-dialog__header {
  margin: 0;
  padding: 12px 14px 0;
}
.about-dialog .el-dialog__headerbtn {
  top: 8px;
  right: 8px;
  width: 34px;
  height: 34px;
}
.about-dialog .el-dialog__body { padding: 4px 26px 26px; }

/* 联系我们 / 隐私协议 / 快捷键说明浮层 */
.info-dialog.el-dialog { border-radius: 16px; overflow: hidden; }
.info-dialog .el-dialog__header { margin: 0; padding: 18px 22px 6px; }
.info-dialog .el-dialog__title { font-size: 16px; font-weight: 700; color: #111318; }
.info-dialog .el-dialog__body { padding: 8px 22px 22px; }
</style>