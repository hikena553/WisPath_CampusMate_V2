import { createRouter, createWebHistory } from 'vue-router'
import { getUser, setUser, removeToken, isLoggingOut, isForcedLogout } from '@/utils/token'
import { isGuestMode } from '@/utils/guest'
import { getCurrentIdentity } from '@/api/auth'
import { useAuthStore } from '@/stores/auth'
import type { UserInfo } from '@/types'

declare module 'vue-router' {
  interface RouteMeta {
    role?: string
    keepAlive?: boolean
    title?: string
  }
}

const publicPaths = ['/login', '/welcome', '/forgot-password']

/** 首次打开引导页的本地标记（与 WelcomePage.vue 保持一致） */
const WELCOME_SEEN_KEY = 'mian02_welcome_seen'

/** 免费使用（游客）可访问的对外开放页面：校园资讯为公开内容 */
const guestAllowedPaths = ['/student/campus']

const router = createRouter({
  history: createWebHistory(),
  routes: [
    // 对外官网：网页端访问根路径时先展示项目官网（免登录）
    { path: '/', name: 'Landing', component: () => import('@/views/portal/LandingPage.vue'), meta: { title: '绵小城 · 智慧校园' } },
    // 移动端下载页：官网二维码与下载链接的落地页（免登录）
    { path: '/download', name: 'Download', component: () => import('@/views/portal/DownloadPage.vue'), meta: { title: '下载移动端' } },
    { path: '/login', name: 'Login', component: () => import('@/views/login/LoginPage.vue') },
    // 首次打开的产品介绍页（参考抖音 / 微信引导页），无需登录
    { path: '/welcome', name: 'Welcome', component: () => import('@/views/login/WelcomePage.vue'), meta: { title: '认识绵小城' } },
    // 忘记密码：身份核验后自动通知管理员重置
    { path: '/forgot-password', name: 'ForgotPassword', component: () => import('@/views/login/ForgotPasswordPage.vue'), meta: { title: '找回密码' } },
    // QQ 互联回跳落地页：用一次性票据换取登录态，无需登录即可访问
    { path: '/qq-callback', name: 'QqCallback', component: () => import('@/views/login/QqCallbackPage.vue'), meta: { title: 'QQ 登录' } },
    // 学生自助注册：学号 + 学院/专业/导师 + 手机号或 QQ 验证
    { path: '/register', name: 'Register', component: () => import('@/views/register/RegisterPage.vue'), meta: { title: '注册账号' } },
    // 改密页：可独立访问的改密入口（站内提醒横幅走弹窗，本页供直接跳转/分享链接使用）
    {
      path: '/change-password',
      name: 'ChangePassword',
      component: () => import('@/views/login/ChangePasswordPage.vue'),
      meta: { title: '修改密码' },
    },
    // 家长只读分享页：免登录，凭 token 校验有效性（家校沟通 · 家长观察者）
    {
      path: '/share/guardian/:token',
      name: 'guardian-share',
      component: () => import('@/views/share/GuardianSharePage.vue'),
      meta: { title: '家校沟通' },
    },
    // 群邀请落地页：登录后扫码/打开链接访问，凭邀请码入群（无角色限制）
    {
      path: '/join/group/:code',
      name: 'join-group',
      component: () => import('@/views/share/JoinGroupPage.vue'),
      meta: { title: '加入群聊' },
    },

    {
      path: '/student',
      component: () => import('@/components/layout/StudentLayout.vue'),
      meta: { role: 'student' },
      children: [
        { path: '', component: () => import('@/views/student/HomePage.vue') },
        // 网页端新「今天」首页：仅桌面导航使用，移动端仍从 /student 进入原 AI 首页
        { path: 'today', component: () => import('@/views/student/TodayPage.vue') },
        // AI 成长导师别名：保留原 ChatShell 会话侧栏
        { path: 'ai', component: () => import('@/views/student/HomePage.vue') },
        { path: 'agent', redirect: '/student' },
        { path: 'campus', component: () => import('@/views/student/CampusPage.vue') },
        // 网页端贴吧式学习圈子；移动端自动回原交流社区
        { path: 'circles', name: 'student-circles', component: () => import('@/views/student/CommunityEntryPage.vue'), meta: { keepAlive: false } },
        // v4：成长档案并入学业中心「成长轨迹」子页（数据同源），旧路由重定向
        { path: 'growth', name: 'student-growth', component: () => import('@/views/student/GrowthOverviewPage.vue'), meta: { keepAlive: false } },
      { path: 'resources', name: 'student-resources', component: () => import('@/views/student/ResourcesEntryPage.vue'), meta: { keepAlive: false } },
        { path: 'schedule', component: () => import('@/views/student/SchedulePage.vue') },
        // v5：成绩分析并入学业中心「成绩分析」子页，旧路由重定向
        { path: 'grade', name: 'student-grade', redirect: { path: '/student/schedule', query: { tab: 'grades' } } },
        { path: 'grade-analysis', name: 'student-grade-analysis', redirect: { path: '/student/schedule', query: { tab: 'grades' } } },
        // v5：请假服务并入学业中心「请假服务」子页（我的申请记录一并合并），旧路由重定向
        { path: 'service', name: 'student-service', redirect: { path: '/student/schedule', query: { tab: 'service' } } },
        // v5：「工作台」页签已被「消息」取代，整页下线（旧 WorkbenchPage 不再渲染）。
        // 旧地址仍可能出现在书签 / 历史通知里：唯一还有业务含义的是消息页旧版
        // 「我的文件」直达（?page=files），转去独立的文件汇总页，其余一律回消息页。
        {
          path: 'workbench',
          redirect: (to) =>
            to.query.page === 'files'
              // 显式清空 query：否则 page=files 会被带到新地址上（页面不读它，但地址会脏）
              ? { path: '/student/files', query: {} }
              : { path: '/student/messages' },
        },
        // 我的文件：聊天里发过的文档汇总（原工作台的 files 子页）；图片与语音不进这一页
        { path: 'files', name: 'student-files', component: () => import('@/views/student/MyFilesPage.vue'), meta: { keepAlive: false } },
        // 失物招领已并入交流社区（社区分区行里的「失物 / 招领」两个胶囊），独立页下线；
        // 旧地址仍可用：落地即切到社区页签并选中「失物」
        { path: 'lost-found', name: 'student-lost-found', redirect: { path: '/student/campus', query: { tab: 'community', chip: 'lost' } } },
        // 消息：原「工作台」页签位，统筹会话（私聊 / 群聊）、通讯录（关注·粉丝·互关好友）与论坛互动消息
        { path: 'messages', name: 'student-messages', component: () => import('@/views/student/MessagesPage.vue'), meta: { keepAlive: false } },
        // 站内通知独立页：审批结果、主动触达、求助回复、问卷开放等统一入口
        { path: 'notifications', name: 'student-notifications', component: () => import('@/views/student/NotificationsPage.vue'), meta: { keepAlive: false } },
        // 消息页的两个主视图各有地址：/student/messages = 会话，/student/messages/friends = 好友。
        // 两条路由指向同一个组件（动态 import 同一个模块，组件身份不变，切视图不会重建页面），
        // 只是进入时按路由落位到对应视图 —— 刷新 / 分享 / 浏览器前进后退都能停在同一个视图上。
        // 「互动」是页内第三个视图（右上角星标进），没有独立地址，故不单独建路由。
        { path: 'messages/friends', name: 'student-message-friends', component: () => import('@/views/student/MessagesPage.vue'), meta: { keepAlive: false } },
        // 消息搜索子页：移动端点搜索框进入（/student/messages/search），整页做「输入 → 分区结果 → 点进会话」。
        // 不在底部导航白名单里 → 移动端导航自动隐藏，返回链由页头箭头承担；
        // 点结果时 replace 回 /student/messages?chat=<key>，由消息页把会话打开。
        { path: 'messages/search', name: 'student-message-search', component: () => import('@/views/student/MessagesSearchPage.vue'), meta: { keepAlive: false } },
        // 添加朋友子页：消息页「＋」面板与通讯录空态进入。
        // 搜索找人 / 建群 / 可能认识的人 / 我的名片都在这一页，不再借道消息搜索页。
        { path: 'messages/add', name: 'student-message-add', component: () => import('@/views/student/AddFriendPage.vue'), meta: { keepAlive: false } },
        // v4：学习计划收编为学业中心第 5 个 tab，旧路由重定向
        { path: 'plan', name: 'student-plan', component: () => import('@/views/student/PlanPage.vue'), meta: { keepAlive: false } },
        { path: 'portfolio', name: 'student-portfolio', component: () => import('@/views/student/PortfolioView.vue'), meta: { keepAlive: false } },
        // 交流社区已并入校园资讯的「交流社区」分类页签，独立页下线；
        // 旧地址仍可用：带 post 的老链接原样带过去，落地即展开那条帖子
        {
          path: 'community',
          name: 'student-community',
          redirect: (to) => ({
            path: '/student/campus',
            query: { tab: 'community', ...(to.query.post ? { post: String(to.query.post) } : {}) },
          }),
        },
        // v4：情绪树洞淡出，心情卡在学业中心主页承接（打点 + 台账 + AI 提醒），旧路由重定向
        { path: 'emotion', name: 'student-emotion', component: () => import('@/views/student/EmotionTrashPage.vue'), meta: { keepAlive: false } },
        // 学生评辅导员 / 同伴互评：只展示 open 的学生问卷
        { path: 'surveys', name: 'student-surveys', component: () => import('@/views/student/SurveyPage.vue'), meta: { keepAlive: false } },
        // 我的关怀：教师端「人文关怀」的学生侧闭环（激励 / 关怀记录 / 家访记录）
        { path: 'care', name: 'student-care', component: () => import('@/views/student/CarePage.vue'), meta: { keepAlive: false } },
        // v5：「我的申请」并入请假服务子页的申请记录，旧路由重定向
        { path: 'my-requests', name: 'student-my-requests', redirect: { path: '/student/schedule', query: { tab: 'service' } } },
        { path: 'materials', name: 'student-materials', component: () => import('@/views/student/MaterialArchivePage.vue'), meta: { keepAlive: false } },
        { path: 'feedback', component: () => import('@/views/student/FeedbackPage.vue') },
        { path: 'profile', component: () => import('@/views/student/ProfileEntryPage.vue') },
      ],
    },
    {
      path: '/teacher',
      component: () => import('@/components/layout/TeacherLayout.vue'),
      meta: { role: 'teacher' },
      children: [
        { path: '', name: 'teacher-home', component: () => import('@/views/teacher/HomePage.vue'), meta: { keepAlive: true } },
        { path: 'agent', name: 'teacher-agent', component: () => import('@/views/teacher/AgentPage.vue'), meta: { keepAlive: false } },
        { path: 'students', name: 'teacher-students', component: () => import('@/views/teacher/StudentsPage.vue'), meta: { keepAlive: true } },
        { path: 'approval', name: 'teacher-approval', component: () => import('@/views/teacher/ApprovalPage.vue'), meta: { keepAlive: false } },
        { path: 'crisis', name: 'teacher-crisis', component: () => import('@/views/teacher/CrisisWorkbench.vue'), meta: { keepAlive: false } },
        { path: 'portfolio', name: 'teacher-portfolio', component: () => import('@/views/teacher/PortfolioPage.vue'), meta: { keepAlive: false } },
        { path: 'survey', name: 'teacher-survey', component: () => import('@/views/teacher/SurveyPage.vue'), meta: { keepAlive: false } },
        { path: 'care-center', name: 'teacher-care-center', component: () => import('@/views/teacher/CareCenterPage.vue'), meta: { keepAlive: false } },
        // 家校沟通已并入关怀中心：旧链接统一带上 tab=guardian 重定向，保留 student_id / content / scene
        {
          path: 'guardian',
          redirect: (to) => ({ path: '/teacher/care-center', query: { ...to.query, tab: 'guardian' } }),
        },
        { path: 'tasks', name: 'teacher-tasks', component: () => import('@/views/teacher/TasksPage.vue'), meta: { keepAlive: false } },
        { path: 'ai', name: 'teacher-ai-insights', component: () => import('@/views/teacher/AiInsightsPage.vue'), meta: { keepAlive: false } },
        // 功能总览：首页「常用功能」右上角「全部功能」入口下钻至此
        { path: 'features', name: 'teacher-features', component: () => import('@/views/teacher/AllFeaturesPage.vue'), meta: { keepAlive: false } },
        // 原「更多」页签已改名为「消息」；其余功能入口迁至首页宫格，旧链接统一重定向回首页
        { path: 'more', redirect: '/teacher' },
        { path: 'announcement', name: 'teacher-announcement', component: () => import('@/views/teacher/AnnouncementPage.vue'), meta: { keepAlive: false } },
        { path: 'messages', name: 'teacher-messages', component: () => import('@/views/teacher/MessagesPage.vue'), meta: { keepAlive: false } },
        // 添加朋友子页：消息页「＋」面板与空态「发起会话」进入，与学生端同构（搜索找人 / 建群 / 通讯录 / 我的名片）
        { path: 'messages/add', name: 'teacher-message-add', component: () => import('@/views/teacher/AddFriendPage.vue'), meta: { keepAlive: false, title: '添加朋友' } },
        // 消息页的两个子页（与学生端同构）：我的文件（聊天文档汇总，复用学生端同一组件）
        // 与通知（审批/预警/公告，从消息页第四个视图抽出，入口是页头铃铛）。
        { path: 'files', name: 'teacher-files', component: () => import('@/views/student/MyFilesPage.vue'), meta: { keepAlive: false } },
        { path: 'notifications', name: 'teacher-notifications', component: () => import('@/views/teacher/NotificationsPage.vue'), meta: { keepAlive: false } },
        { path: 'profile', name: 'teacher-profile', component: () => import('@/views/teacher/ProfilePage.vue'), meta: { keepAlive: false } },
        // ===== 教师端三合一新增：个人工作台（我的成长）+ 我的课表 =====
        { path: 'growth', name: 'teacher-growth', component: () => import('@/views/teacher/MyGrowthPage.vue'), meta: { keepAlive: false } },
        { path: 'schedule', name: 'teacher-schedule', component: () => import('@/views/teacher/SchedulePage.vue'), meta: { keepAlive: false } },
      ],
    },
    {
      path: '/admin',
      component: () => import('@/components/layout/AdminLayout.vue'),
      meta: { role: 'admin' },
      children: [
        { path: '', meta: { title: '首页' }, component: () => import('@/views/admin/HomePage.vue') },
        { path: 'knowledge', meta: { title: '知识库' }, component: () => import('@/views/admin/KnowledgePage.vue') },
        { path: 'feeds', name: 'admin-feeds', meta: { title: '资讯管理' }, component: () => import('@/views/admin/FeedSourcesPage.vue') },
        { path: 'teachers', meta: { title: '教师管理' }, component: () => import('@/views/admin/TeachersPage.vue') },
        { path: 'students', meta: { title: '学生管理' }, component: () => import('@/views/admin/StudentsPage.vue') },
        // 密码重置申请已并入顶栏消息中心，处理入口在学生 / 教师管理，旧链接重定向
        { path: 'password-requests', redirect: '/admin/students' },
        { path: 'organizations', meta: { title: '院系班级' }, component: () => import('@/views/admin/OrganizationsPage.vue') },
        { path: 'courses', meta: { title: '课程表管理' }, component: () => import('@/views/admin/CourseSchedulePage.vue') },
        { path: 'grades', meta: { title: '成绩与考试' }, component: () => import('@/views/admin/GradesPage.vue') },
        { path: 'resources', meta: { title: '学习资源' }, component: () => import('@/views/admin/StudyResourcesPage.vue') },
        { path: 'mentor', meta: { title: 'AI 导师' }, component: () => import('@/views/admin/MentorScenesPage.vue') },
        { path: 'schedule-approval', meta: { title: '调课增课审批' }, component: () => import('@/views/admin/ScheduleApprovalPage.vue') },
        { path: 'crisis', name: 'admin-crisis', meta: { title: '危机预警' }, component: () => import('@/views/admin/CrisisMonitorPage.vue') },
        { path: 'feedbacks', meta: { title: '反馈管理' }, component: () => import('@/views/admin/FeedbackPage.vue') },
        { path: 'system', name: 'admin-system', meta: { title: '系统监控' }, component: () => import('@/views/admin/SystemMonitorPage.vue') },
        { path: 'settings', meta: { title: '系统设置' }, component: () => import('@/views/admin/SettingPage.vue') },
      ],
    },
    { path: '/:pathMatch(.*)*', redirect: '/' },
  ],
})

/**
 * 把用户写进 pinia 的 auth store。
 *
 * 不能只写 localStorage：store 的 `user` 是在**创建那一刻**读缓存的，
 * 而 store 往往比缓存早一步建好（登录页先挂载 → store 初始化为 null → 登录/探活才写缓存）。
 * 不同步的话 `auth.user` 一直是 null，页面里读 `auth.userName`、`auth.user?.role`
 * 全是空 —— 表现就是问候草稿缺名字、教师刷新后被当成学生。
 */
function syncAuthUser(user: Record<string, unknown>) {
  const auth = useAuthStore()
  if (auth.user?.id === user.id) return
  auth.updateUser(user as unknown as UserInfo)
}

/**
 * 确保拿到完整的当前用户信息。
 * - 本地缓存命中（含 id）直接返回，避免每次导航都请求；
 * - 缓存缺失（localStorage 被清理/篡改）时调 /api/auth/me 拉取并回填；
 * - 拉取失败（token 失效/网络）返回 null，由守卫统一拒绝。
 */
async function ensureUser(): Promise<Record<string, unknown> | null> {
  // 退出登录期间/用户已主动退出后不做探活：服务端撤销 Cookie 可能有延迟，
  // 此时 /auth/me 仍可能返回成功，会把刚清理的登录态重新写回并跳回角色首页
  //（表现为「要刷新才退出」或「刷新后又登进去」）
  if (isLoggingOut() || isForcedLogout()) return null
  const cached = getUser()
  if (cached && cached.id) {
    syncAuthUser(cached)
    return cached
  }
  try {
    const identity = await getCurrentIdentity()
    const user = identity as unknown as Record<string, unknown>
    setUser(user)
    syncAuthUser(user)
    return user
  } catch {
    return null
  }
}

router.beforeEach(async (to) => {
  // 已缓存登录用户时忽略游客标记，避免多标签页残留标记把登录态误判成游客
  const guest = isGuestMode() && !getUser()
  // 游客没有登录凭证：跳过 /auth/me 探活，避免每次导航都打一次必然 401 的请求
  const user = guest ? null : await ensureUser()
  const roleHome = (u: Record<string, unknown>) =>
    ({ teacher: '/teacher', admin: '/admin' } as Record<string, string>)[u.role as string] || '/student'

  // 移动端壳（Capacitor APK）启动时不要停在官网首页：
  // 已登录直接进对应工作台，未登录进引导页/登录页。
  const isNativeApp =
    typeof window !== 'undefined' &&
    !!(window as unknown as { Capacitor?: { isNativePlatform?: () => boolean } }).Capacitor?.isNativePlatform?.()
  if (isNativeApp && to.path === '/') {
    if (user) return roleHome(user)
    let seenWelcome = false
    try {
      seenWelcome = !!localStorage.getItem(WELCOME_SEEN_KEY)
    } catch {
      seenWelcome = true
    }
    return seenWelcome ? '/login' : '/welcome'
  }


  // 改密页：登录后可随时进入（未改密用户不再被强制跳转，仅由提醒横幅引导）
  if (to.path === '/change-password') {
    return user ? true : '/login'
  }

  // 家长只读分享页：公开访问，无需登录（凭 token 校验）
  if (to.path.startsWith('/share/')) {
    return true
  }

  // QQ 授权回跳页：登录/绑定两种模式都要能进入（已登录用户也可能在此完成绑定）
  if (to.path === '/qq-callback') {
    return true
  }

  // 学生注册页：未登录可访问
  if (to.path === '/register') {
    return true
  }

  // 官网首页与下载页：完全公开，无论是否登录、是否为游客都直接展示，不做角色重定向
  if (to.path === '/' || to.path === '/download' || to.path === '/download/') {
    return true
  }

  // 首次访问登录页：先展示产品介绍（已登录用户不受影响）
  if (to.path === '/login' && !user) {
    let seen = false
    try {
      seen = !!localStorage.getItem(WELCOME_SEEN_KEY)
    } catch {
      seen = true
    }
    if (!seen) return '/welcome'
  }

  // 登录页：已登录按角色重定向；游客可回登录页走账号密码/一键登录
  if (publicPaths.includes(to.path)) {
    if (!user) return
    return roleHome(user)
  }

  // 免费使用（游客）：仅放开对外开放页面，其余功能引导登录
  if (guest) {
    if (to.path === '/student') return '/student/campus'
    if (guestAllowedPaths.some((p) => to.path.startsWith(p))) return true
    return { path: '/login', query: { reason: 'login' } }
  }

  // 其余路由一律要求已登录
  if (!user) {
    removeToken()
    return '/login'
  }

  // 角色检查：目标路由声明了角色时，必须持有完整 user 信息且角色匹配，
  // 否则一律拒绝（修复 user 缺失时跳过角色检查的旁路）。
  if (to.meta.role) {
    // 管理员可访问所有路由
    if (user.role === 'admin') return

    // 学生不能访问教师端
    if (user.role === 'student' && to.meta.role === 'teacher') return '/student'
    // 学生不能访问管理端
    if (user.role === 'student' && to.meta.role === 'admin') return '/student'

    // 教师不能访问学生端
    if (user.role === 'teacher' && to.meta.role === 'student') return '/teacher'
    // 教师不能访问管理端
    if (user.role === 'teacher' && to.meta.role === 'admin') return '/teacher'

    // 其它角色不匹配情况一律回登录
    if (user.role !== to.meta.role) return '/login'
  }
})

export default router
