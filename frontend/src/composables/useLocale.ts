import { ref } from 'vue'

export type Locale = 'zh' | 'en'

const STORAGE_KEY = 'mian-locale'
const saved = localStorage.getItem(STORAGE_KEY) as Locale | null
const locale = ref<Locale>(saved === 'en' ? 'en' : 'zh')

type Dict = Record<string, string | string[]>

const zh: Dict = {
  'nav.today': '今天',
  'nav.academic': '学业',
  'nav.growth': '成长',
  'nav.campus': '校园资讯',
  'nav.community': '交流社区',
  'nav.notifications': '通知',
  'nav.messages': '消息',
  'nav.login': '登录',
  'nav.aiChat': '和 AI 导师聊聊',
  'academic.schedule': '课程表',
  'academic.grades': '成绩分析',
  'academic.service': '请假服务',
  'academic.plan': '学习计划',
  'academic.study': '自习室',
  'academic.report': '今日报告',
  'academic.portfolio': '作品集',
  'more.more': '更多',
  'more.about': '关于我们',
  'more.helpSupport': '帮助与支持',
  'more.privacy': '隐私、协议',
  'more.help': '帮助与客服',
  'more.access': '访问方式',
  'more.shortcuts': '键盘快捷键',
  'more.globalSearch': '全站搜索',
  'more.install': '添加到桌面',
  'more.miniWindow': '打开小窗模式',
  'more.settings': '设置',
  'more.darkMode': '深色模式',
  'about.knowUs': '了解我们',
  'about.intro': '学校介绍',
  'about.news': '新闻中心',
  'about.responsibility': '社会责任',
  'about.join': '加入我们',
  'about.contact': '联系我们',
  'about.language': '语言',
  'about.english': 'English',
  'about.chinese': '中文',
  'topbar.search': '搜索校园资讯、社区动态',
  'topbar.searchBtn': '搜索',
  'today.greetingEarly': '凌晨好',
  'today.greetingMorning': '早上好',
  'today.greetingNoon': '中午好',
  'today.greetingAfternoon': '下午好',
  'today.greetingEvening': '晚上好',
  'growth.title': '成长档案',
  'growth.subtitle': '把课程、荣誉、实践与项目沉淀成可回溯的个人轨迹',
  'topbar.client': '客户端',
  'topbar.wallpaper': '壁纸',
  'topbar.notify': '通知',
  'topbar.publish': '投稿',
  'topbar.guestLogin': '登录 / 解锁全部功能',
  'topbar.profile': '个人资料',
  'topbar.logout': '退出登录',
  'aboutDialog.version': 'SMART CAMPUS · 版本 2026.12',
  'aboutDialog.desc': '绵阳城市学院智慧校园 AI 服务平台。课程、成绩、成长档案、校园资讯与交流社区汇聚一处，AI 导师随时帮你梳理学习与生活里的下一步。',
  'aboutDialog.feedback': '意见反馈',
  'aboutDialog.site': '学校官网',
  'aboutDialog.copyright': '© 2026 绵阳城市学院 · 智慧校园 AI 服务平台',
  'contact.title': '联系我们',
  'contact.lines': [
    '学校官网：www.mycc.edu.cn',
    '意见反馈：站内「意见反馈」，提交后可在同一页查看回复。',
    '校务咨询：请联系所在学院办公室或辅导员。',
    '平台维护：绵阳城市学院信息化中心。',
  ],
  'privacy.title': '隐私与协议',
  'privacy.lines': [
    '我们仅收集完成校园服务所必需的信息，包括账号、班级、课程与成长记录。',
    '个人信息仅用于教学管理与服务改进，不会向第三方出售或出租。',
    '你可以在「个人资料」中查看和修改联系方式。',
    '如需导出或删除账号数据，请通过「意见反馈」提交申请。',
  ],
  'shortcuts.title': '键盘快捷键',
  'shortcuts.lines': [
    'Ctrl / ⌘ + K：聚焦顶栏全站搜索。',
    'Esc：关闭当前弹窗、浮层或下拉菜单。',
    'Enter：提交搜索或确认当前操作。',
  ],
  'install.title': '添加到桌面',
  'install.lines': [
    '电脑浏览器：点击地址栏右侧的「安装」图标，或从浏览器菜单选择「安装绵小城」。',
    '手机浏览器：打开浏览器菜单，选择「添加到主屏幕」。',
    '安装后可像独立 App 一样从桌面直接进入。',
  ],
  'responsibility.title': '社会责任',
  'responsibility.lines': [
    '绵阳城市学院坚持立德树人，积极参与地方服务、志愿服务与科普活动。',
    '学校面向社区开放部分课程与场馆资源，并组织学生参与乡村振兴、支教与公益项目。',
    '相关动态可通过学校官网「新闻中心」查看。',
  ],
  'join.title': '加入我们',
  'join.lines': [
    '如果你愿意参与平台内容共建、功能体验与校园服务改进，欢迎加入我们。',
    '请在「意见反馈」中提交申请，标题注明「加入我们」，并简单介绍你的学院、年级与想法。',
    '我们会通过站内通知联系你。',
  ],
  'theme.system': '跟随系统',
  'theme.light': '浅色',
  'theme.dark': '深色',
}

const en: Dict = {
  'nav.today': 'Today',
  'nav.academic': 'Academics',
  'nav.growth': 'Growth',
  'nav.campus': 'Campus News',
  'nav.community': 'Community',
  'nav.notifications': 'Notifications',
  'nav.messages': 'Messages',
  'nav.login': 'Log in',
  'nav.aiChat': 'Chat with AI Mentor',
  'academic.schedule': 'Schedule',
  'academic.grades': 'Grades',
  'academic.service': 'Leave request',
  'academic.plan': 'Study plan',
  'academic.study': 'Study room',
  'academic.report': 'Daily report',
  'academic.portfolio': 'Portfolio',
  'more.more': 'More',
  'more.about': 'About us',
  'more.helpSupport': 'Help & support',
  'more.privacy': 'Privacy & terms',
  'more.help': 'Help & customer service',
  'more.access': 'Access',
  'more.shortcuts': 'Keyboard shortcuts',
  'more.globalSearch': 'Global search',
  'more.install': 'Add to desktop',
  'more.miniWindow': 'Open mini window',
  'more.settings': 'Settings',
  'more.darkMode': 'Dark mode',
  'about.knowUs': 'About us',
  'about.intro': 'About the school',
  'about.news': 'News center',
  'about.responsibility': 'Social responsibility',
  'about.join': 'Join us',
  'about.contact': 'Contact us',
  'about.language': 'Language',
  'about.english': 'English',
  'about.chinese': '中文',
  'topbar.search': 'Search campus news and community',
  'topbar.searchBtn': 'Search',
  'today.greetingEarly': 'Good early morning',
  'today.greetingMorning': 'Good morning',
  'today.greetingNoon': 'Good afternoon',
  'today.greetingAfternoon': 'Good afternoon',
  'today.greetingEvening': 'Good evening',
  'growth.title': 'Growth Profile',
  'growth.subtitle': 'Courses, honors, practice and projects in one traceable timeline',
  'topbar.client': 'App',
  'topbar.wallpaper': 'Wallpapers',
  'topbar.notify': 'Alerts',
  'topbar.publish': 'Create',
  'topbar.guestLogin': 'Log in / Unlock all features',
  'topbar.profile': 'Profile',
  'topbar.logout': 'Log out',
  'aboutDialog.version': 'SMART CAMPUS · Version 2026.12',
  'aboutDialog.desc': 'An AI-powered smart campus platform for Mianyang City College. Courses, grades, growth records, campus news and community live in one place, with an AI mentor ready to help with your next step.',
  'aboutDialog.feedback': 'Feedback',
  'aboutDialog.site': 'School website',
  'aboutDialog.copyright': '© 2026 Mianyang City College · Smart Campus AI Platform',
  'contact.title': 'Contact us',
  'contact.lines': [
    'School website: www.mycc.edu.cn',
    'Feedback: use the in-app Feedback page and check the reply there.',
    'Campus affairs: please contact your college office or counselor.',
    'Platform support: Information Center, Mianyang City College.',
  ],
  'privacy.title': 'Privacy & terms',
  'privacy.lines': [
    'We only collect information required for campus services, including account, class, courses and growth records.',
    'Personal information is used only for teaching administration and service improvement, and is never sold or rented to third parties.',
    'You can view and edit your contact details in Profile.',
    'To export or delete your account data, submit a request via Feedback.',
  ],
  'shortcuts.title': 'Keyboard shortcuts',
  'shortcuts.lines': [
    'Ctrl / ⌘ + K: focus the global search bar.',
    'Esc: close the current dialog, popover or dropdown.',
    'Enter: submit search or confirm the current action.',
  ],
  'install.title': 'Add to desktop',
  'install.lines': [
    'Desktop browser: click the Install icon in the address bar, or choose "Install Mian Xiaocheng" from the browser menu.',
    'Mobile browser: open the browser menu and choose "Add to Home Screen".',
    'Once installed, it opens like a standalone app from your desktop.',
  ],
  'responsibility.title': 'Social responsibility',
  'responsibility.lines': [
    'Mianyang City College actively takes part in local service, volunteering and public science activities.',
    'The college opens selected courses and facilities to the community and organizes rural revitalization, teaching support and charity programs.',
    'Follow the News Center on the school website for updates.',
  ],
  'join.title': 'Join us',
  'join.lines': [
    'If you would like to help build content, test features and improve campus services, you are welcome to join us.',
    'Submit a request via Feedback with the title "Join us", and briefly introduce your college, year and ideas.',
    'We will contact you through in-app notifications.',
  ],
  'theme.system': 'System',
  'theme.light': 'Light',
  'theme.dark': 'Dark',
}

const dict: Record<Locale, Dict> = { zh, en }

function t(key: string): string {
  const value = dict[locale.value][key] ?? zh[key] ?? key
  return Array.isArray(value) ? value.join(' ') : value
}

function tl(key: string): string[] {
  const value = dict[locale.value][key] ?? zh[key] ?? []
  return Array.isArray(value) ? value : [value]
}

function setLocale(next: Locale) {
  locale.value = next
  localStorage.setItem(STORAGE_KEY, next)
}

function toggleLocale() {
  setLocale(locale.value === 'zh' ? 'en' : 'zh')
}

export function useLocale() {
  return { locale, t, tl, setLocale, toggleLocale }
}
