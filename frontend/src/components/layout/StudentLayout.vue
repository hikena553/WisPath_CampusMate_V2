<template>
  <div class="app-shell stu-app" :class="{ 'app-mobile': isMobile }">
    <header class="topbar" :class="{ 'topbar-mobile': isMobile }">
      <div class="topbar-left" style="cursor:pointer" @click="goHome">
        <img src="/images/校徽_圆形.png" class="topbar-badge" />
        <span class="logo">绵小城</span>
        <template v-if="!isMobile">
          <span class="logo-divider"></span>
          <span class="motto">博学、笃行、严谨、创新</span>
        </template>
      </div>
      <div class="topbar-nav">
        <template v-if="!isMobile">
          <div class="nav-item" :class="{ 'nav-active': route.path === '/student' || route.path === '/student/today' }" @click="navTo('/student', '查看今天')">
            <el-icon :size="16"><House /></el-icon>
            <span>今天</span>
          </div>
          <div class="nav-item" :class="{ 'nav-active': (route.path.startsWith('/student/schedule') && route.query.tab !== 'growth') || route.path.startsWith('/student/grade') }" @click="navTo('/student/schedule', '进入学业中心')">
            <el-icon :size="16"><Odometer /></el-icon>
            <span>学业</span>
          </div>
          <div class="nav-item" :class="{ 'nav-active': route.path.startsWith('/student/growth') || route.query.tab === 'growth' }" @click="navTo('/student/schedule?tab=growth', '查看成长档案')">
            <el-icon :size="16"><TrendCharts /></el-icon>
            <span>成长</span>
          </div>
          <div class="nav-item" :class="{ 'nav-active': route.path.startsWith('/student/campus') }" @click="navTo('/student/campus', '浏览校园社区')">
            <el-icon :size="16"><Memo /></el-icon>
            <span>社区</span>
          </div>
          <div class="nav-item" :class="{ 'nav-active': route.path.startsWith('/student/ai') || route.path.startsWith('/student/agent') }" @click="navTo('/student/ai', '和 AI 成长导师对话')">
            <el-icon :size="16"><ChatDotRound /></el-icon>
            <span>AI 导师</span>
          </div>
          <div class="nav-item" :class="{ 'nav-active': route.path.startsWith('/student/messages') }" @click="navTo('/student/messages', '查看消息')" style="position:relative">
            <el-icon :size="16"><Message /></el-icon>
            <span>消息</span>
            <el-badge v-if="unreadCount" :value="unreadCount > 99 ? '99+' : unreadCount" class="contact-badge" title="点击清除未读提示" @click.stop="clearUnread" />
          </div>
        </template>
      </div>
      <div class="topbar-right">
        <button v-if="auth.guest" type="button" class="guest-login-btn" @click="goLogin">
          登录<span v-if="!isMobile"> / 解锁全部功能</span>
        </button>
        <button
          v-else
          type="button"
          class="notice-btn"
          :class="{ 'has-urgent': urgentUnread > 0 }"
          title="通知中心"
          @click="goTo('/student/notifications')"
        >
          <el-icon :size="18"><Bell /></el-icon>
          <span v-if="noticeUnread" class="notice-badge">{{ noticeUnread > 99 ? '99+' : noticeUnread }}</span>
        </button>
        <template v-if="!isMobile">
          <el-dropdown v-if="!auth.guest" trigger="click">
            <span class="user-btn">
              <el-avatar :size="28" :src="auth.user?.avatar || ''">{{ auth.userName?.[0] }}</el-avatar>
              <span class="user-name">{{ auth.userName }}</span>
            </span>
            <template #dropdown>
              <el-dropdown-item @click="goTo('/student/profile')">
                <el-icon style="margin-right:6px"><User /></el-icon>个人资料
              </el-dropdown-item>
              <el-dropdown-item divided @click="logout">
                <el-icon style="margin-right:6px"><SwitchButton /></el-icon>退出登录
              </el-dropdown-item>
            </template>
          </el-dropdown>
        </template>
      </div>
    </header>
    <!-- 系统公告：与教师端同一份管理端配置，管理员发布后各端同步展示 -->
    <SiteAnnouncementBar />
    <!-- 移动端没有顶部栏：用固定铃铛承接通知中心入口；滚动内容不会遮挡 -->
    <button
      v-if="isMobile && !auth.guest"
      type="button"
      class="mobile-notice-btn"
      :class="{ 'has-urgent': urgentUnread > 0 }"
      title="通知中心"
      @click="goTo('/student/notifications')"
    >
      <el-icon :size="18"><Bell /></el-icon>
      <span v-if="noticeUnread" class="notice-badge">{{ noticeUnread > 99 ? '99+' : noticeUnread }}</span>
    </button>
    <button
      v-if="isMobile && !auth.guest"
      type="button"
      class="mobile-msg-btn"
      title="消息"
      @click="goTo('/student/messages')"
    >
      <el-icon :size="18"><Message /></el-icon>
      <span v-if="unreadCount" class="notice-badge">{{ unreadCount > 99 ? '99+' : unreadCount }}</span>
    </button>
    <main class="main-area" :class="{ 'has-bottom-bar': isMobile }">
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
    </main>

    <!-- 移动端底部导航栏：只在「一级页面」显示（见 showTabBar）。
         显隐走 .dock-fade（animations.css）：淡出下沉 / 淡入上浮，
         不再「啪」一下消失 —— 那一下与 0.3s 的子页滑动语速对不上，观感割裂。 -->
    <Transition name="dock-fade">
      <MobileTabBar
        v-if="showTabBar"
        :class="{ 'is-pushed': isSubpagePushed }"
        :items="mobileNavItems"
        :active-key="activeNavKey"
        :unread-count="unreadCount"
        @select="handleNavSelect"
      />
    </Transition>

    <!-- 个人主页浮层：消息中心 / 社区等入口调用 openUserHomepage() 即拉起，全端共用一份 -->
    <UserHomepage />

    <!-- 勋章奖励动画：进入应用时结算一次，新解锁的勋章在此播放获得动画 -->
    <BadgeAwardOverlay :badge="currentAward" :remaining="awardRemaining" @next="consume" @skip="skipAll" />
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted } from 'vue'
import { useRouter, useRoute } from 'vue-router'
import { useAuthStore } from '@/stores/auth'
import { useUnreadSummary } from '@/composables/useUnreadSummary'
import { getCourses } from '@/api/academic'
import { getGrowthProfile } from '@/api/growth'
import { fetchProactiveActions } from '@/api/agent'
import { getToday } from '@/api/plan'
import { studentDataCache } from '@/utils/studentDataCache'
import type { Course } from '@/types'
// 校园资讯 Tab 图标用 Memo（册页/刊物）而不是 PictureFilled（相册）：
// 这页现在是「资讯流 + 分类 + 互动」，图片图标会把人引到「校园图库」的错误预期。
import { Bell, ChatDotRound, House, Memo, Message, TrendCharts, User, SwitchButton, Odometer } from '@element-plus/icons-vue'
import { useResponsive } from '@/composables/useResponsive'
import { useDockInset } from '@/composables/useDockInset'
import { hasOpenSubPage, isSubpagePushed } from '@/composables/useMobileSubPage'
import { pageTransition, setPageTransition, resolvePageTransition } from '@/utils/routeTransition'
import MobileTabBar from '@/components/responsive/MobileTabBar.vue'
import SiteAnnouncementBar from '@/components/common/SiteAnnouncementBar.vue'
import UserHomepage from '@/components/profile/UserHomepage.vue'
import BadgeAwardOverlay from '@/components/profile/BadgeAwardOverlay.vue'
import { useBadgeAward } from '@/composables/useBadgeAward'
import { promptLogin } from '@/utils/loginGate'
import { confirmLogout } from '@/utils/logout'
import { onRealtimeData, startRealtime, stopRealtime } from '@/utils/realtime'

const router = useRouter()
const route = useRoute()
const auth = useAuthStore()
const { isMobile } = useResponsive()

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
  { key: 'today', label: '今天', icon: House, route: '/student' },
  { key: 'schedule', label: '学业', icon: Odometer, route: '/student/schedule' },
  { key: 'agent', label: 'AI 导师', iconImg: '/images/校徽_圆形.png', center: true, route: '/student/ai' },
  { key: 'growth', label: '成长', icon: TrendCharts, route: '/student/schedule?tab=growth' },
  { key: 'profile', label: '我的', icon: User, route: '/student/profile' },
]

const activeNavKey = computed(() => {
  const path = route.path
  if (path === '/student' || path === '/student/today') return 'today'
  if (path.startsWith('/student/ai') || path.startsWith('/student/agent')) return 'agent'
  if (path.startsWith('/student/campus')) return 'campus'
  if (path.startsWith('/student/schedule') && route.query.tab === 'growth') return 'growth'
  if (path.startsWith('/student/growth')) return 'growth'
  if (path.startsWith('/student/schedule') || path.startsWith('/student/grade') || path.startsWith('/student/plan') || path.startsWith('/student/portfolio')) return 'schedule'
  if (path.startsWith('/student/profile')) return 'profile'
  if (path.startsWith('/student/messages')) return 'messages'
  return 'today'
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
  '/student/today',
  '/student/ai',
  '/student/agent',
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
  router.push(auth.guest ? '/student/campus' : '/student')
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
  urgentUnread,
  refresh: refreshUnread,
  start: startUnreadWatch,
  stop: stopUnreadWatch,
  clearAll: clearUnread,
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
  stopUnreadWatch()
  stopNoticeRealtime?.()
  stopNoticeRealtime = null
  stopRealtime()
  if (warmTimer) window.clearTimeout(warmTimer)
})

function goTo(path: string) { router.push(path) }

function logout() {
  confirmLogout()
}
</script>

<style scoped>
.app-shell {
  display: flex;
  flex-direction: column;
  height: 100vh;
  background: var(--stu-bg, #f7f8fa);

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
.topbar-left { display: flex; align-items: center; gap: 8px; cursor: pointer; position: relative; z-index: 101; }
.topbar-badge { height: 36px; width: 36px; border-radius: 50%; object-fit: cover; filter: brightness(0.85) saturate(1.3); }
.logo { font-size: 18px; font-weight: 720; color: var(--stu-ink, #111318); letter-spacing: .5px; }
.logo-divider { width: 1px; height: 18px; background: var(--stu-border-strong, #dfe3e8); margin: 0 6px; }
.motto {
  font-size: 12px; font-weight: 500;
  color: var(--stu-muted, #6b7280);
  letter-spacing: 2px;
}
.topbar-nav {
  display: flex; align-items: center; gap: 4px;
  margin-left: auto;
}
.nav-item {
  display: flex; align-items: center; gap: 4px;
  padding: 5px 9px; border-radius: 8px;
  color: var(--stu-muted, #6b7280); font-size: 12.5px; font-weight: 550;
  cursor: pointer; transition: all 0.2s ease; white-space: nowrap;
}
.nav-item:hover {
  background: #f3f4f6; color: var(--stu-ink, #111318);
}
.nav-active {
  background: var(--stu-ink, #111318) !important; color: #fff !important;
}
.nav-active .el-icon { color: #fff; }
.topbar-right { display: flex; align-items: center; gap: 4px; }
.notice-btn,
.mobile-notice-btn {
  position: relative;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 36px;
  height: 36px;
  border: 0;
  border-radius: 50%;
  background: transparent;
  color: var(--stu-ink-2, #374151);
  cursor: pointer;
  transition: background .2s ease, color .2s ease;
}
.notice-btn:hover { background: #f3f4f6; color: var(--stu-ink, #111318); }
.notice-btn.has-urgent { color: #b91c1c; }
.notice-badge {
  position: absolute;
  top: 1px;
  right: 0;
  min-width: 16px;
  height: 16px;
  padding: 0 4px;
  border-radius: 999px;
  background: #ef4444;
  color: #fff;
  font-size: 10px;
  line-height: 16px;
  text-align: center;
  font-weight: 700;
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
</style>

<style>
/* 手机端首屏底色与页面同色：App 冷启动时 CSS 先到、Vue 还没挂载，
   若这里写深色会先闪一屏深蓝（用户反馈的「启动时出现一会儿深色页面」）。
   宽屏预览（≥600px）才用深色，给居中的手机容器当背景。 */
html, body, #app {
  height: 100vh;
  overflow: hidden;
  margin: 0;
  background-color: #f5f6f7;
}
@media (min-width: 600px) {
  html, body, #app { background-color: #0f172a; }
}
.el-drawer__header { margin-bottom: 0 !important; padding: 6px 16px !important; }
.el-drawer__body { padding: 0 !important; }
</style>