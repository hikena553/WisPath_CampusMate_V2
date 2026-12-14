<template>
  <aside class="stu-side-nav" aria-label="学生端侧边导航">
    <nav class="side-menu">
      <button
        type="button"
        class="side-item"
        :class="{ 'is-active': activeKey === 'today' }"
        :title="t('nav.today')"
        @click="emit('select', '/student/today', '查看今天')"
      >
        <House :size="20" :stroke-width="1.8" />
        <span class="side-text">{{ t('nav.today') }}</span>
      </button>

      <div class="side-academic">
        <button
          type="button"
          class="side-item"
          :class="{ 'is-active': academicActive }"
          :title="t('nav.academic')"
          @click="onAcademicClick"
        >
          <GraduationCap :size="20" :stroke-width="1.8" />
          <span class="side-text">{{ t('nav.academic') }}</span>
          <ChevronDown
            class="side-caret"
            :class="{ 'is-open': academicOpen }"
            :size="14"
            :stroke-width="2"
          />
        </button>
        <div v-if="academicOpen" class="side-sub">
          <button
            v-for="item in academicNav"
            :key="item.key"
            type="button"
            class="side-sub-item"
            :class="{ 'is-active': academicTab === item.key }"
            @click="emit('select', item.path, item.hint)"
          >
            <component :is="item.icon" :size="16" :stroke-width="1.8" />
            <span>{{ t(item.labelKey) }}</span>
          </button>
        </div>
      </div>

      <button
        type="button"
        class="side-item"
        :class="{ 'is-active': activeKey === 'growth' }"
        :title="t('nav.growth')"
        @click="emit('select', '/student/growth', '查看成长档案')"
      >
        <TrendingUp :size="20" :stroke-width="1.8" />
        <span class="side-text">{{ t('nav.growth') }}</span>
      </button>
      <button
        type="button"
        class="side-item"
        :class="{ 'is-active': activeKey === 'campus' }"
        :title="t('nav.campus')"
        @click="emit('select', '/student/news', '浏览校园资讯')"
      >
        <Newspaper :size="20" :stroke-width="1.8" />
        <span class="side-text">{{ t('nav.campus') }}</span>
      </button>
      <button
        type="button"
        class="side-item"
        :class="{ 'is-active': activeKey === 'community' }"
        :title="t('nav.community')"
        @click="emit('select', '/student/community', '浏览交流社区')"
      >
        <MessagesSquare :size="20" :stroke-width="1.8" />
        <span class="side-text">{{ t('nav.community') }}</span>
      </button>
      <button
        type="button"
        class="side-item"
        :class="{ 'is-active': route.path.startsWith('/student/messages') }"
        :title="t('nav.messages')"
        @click="emit('select', '/student/messages', '查看消息')"
      >
        <MessageCircle :size="20" :stroke-width="1.8" />
        <span class="side-text">{{ t('nav.messages') }}</span>
        <em v-if="unreadCount" class="side-badge">{{ unreadCount > 99 ? '99+' : unreadCount }}</em>
      </button>
    </nav>

    <!-- 与小红书侧栏一致的整行主按钮：未登录=登录；已登录=AI 导师 -->
    <button
      type="button"
      class="side-primary"
      :class="{ 'is-ai': !guest }"
      :title="guest ? t('nav.login') : t('nav.aiChat')"
      @click="onPrimary"
    >
      <img
        v-if="!guest"
        :src="siteMascot"
        :alt="siteName"
        class="side-primary-mascot"
        draggable="false"
      />
      <LogIn v-else :size="18" :stroke-width="1.9" />
      <span class="side-primary-text">{{ guest ? t('nav.login') : t('nav.aiChat') }}</span>
    </button>

    <div class="side-bottom">
      <!-- 更多：隐私、帮助、访问方式、设置等工具型入口 -->
      <el-popover
        v-model:visible="moreOpen"
        placement="top-start"
        :width="196"
        :offset="8"
        :show-arrow="false"
        trigger="click"
        popper-class="side-more-popover"
      >
        <template #reference>
          <button type="button" class="side-item side-bottom-item" :title="t('more.more')">
            <Menu :size="18" :stroke-width="1.8" />
            <span class="side-text">{{ t('more.more') }}</span>
          </button>
        </template>
        <div class="side-more-menu">
          <p class="side-more-label">{{ t('more.helpSupport') }}</p>
          <button type="button" @click="onMoreAction('privacy')">{{ t('more.privacy') }}</button>
          <button type="button" @click="onMoreAction('help')">{{ t('more.help') }}</button>

          <p class="side-more-label">{{ t('more.access') }}</p>
          <button type="button" @click="onMoreAction('shortcuts')">{{ t('more.shortcuts') }}</button>
          <button type="button" @click="onMoreAction('search')">{{ t('more.globalSearch') }}</button>
          <button type="button" @click="onMoreAction('install')">{{ t('more.install') }}</button>
          <button type="button" @click="onMoreAction('popup')">{{ t('more.miniWindow') }}</button>

          <p class="side-more-label">{{ t('more.settings') }}</p>
          <div class="side-theme-row">
            <span>{{ t('more.darkMode') }}</span>
            <div class="side-theme-switch" role="group" :aria-label="t('more.darkMode')" @click.stop>
              <button
                type="button"
                :class="{ 'is-active': mode === 'system' }"
                :aria-pressed="mode === 'system'"
                :title="t('theme.system')"
                @click.stop="setMode('system')"
              ><Monitor :size="15" :stroke-width="1.8" /></button>
              <button
                type="button"
                :class="{ 'is-active': mode === 'light' }"
                :aria-pressed="mode === 'light'"
                :title="t('theme.light')"
                @click.stop="setMode('light')"
              ><Sun :size="15" :stroke-width="1.8" /></button>
              <button
                type="button"
                :class="{ 'is-active': mode === 'dark' }"
                :aria-pressed="mode === 'dark'"
                :title="t('theme.dark')"
                @click.stop="setMode('dark')"
              ><Moon :size="15" :stroke-width="1.8" /></button>
            </div>
          </div>
        </div>
      </el-popover>

      <!-- 关于我们：学校/公司信息类入口，与「更多」分开 -->
      <el-popover
        v-model:visible="aboutMenuOpen"
        placement="top-start"
        :width="196"
        :offset="8"
        :show-arrow="false"
        trigger="click"
        popper-class="side-more-popover"
      >
        <template #reference>
          <button type="button" class="side-item side-bottom-item" :title="t('more.about')">
            <Info :size="18" :stroke-width="1.8" />
            <span class="side-text">{{ t('more.about') }}</span>
          </button>
        </template>
        <div class="side-more-menu">
          <p class="side-more-label">{{ t('about.knowUs') }}</p>
          <button type="button" @click="onMoreAction('intro')">{{ t('about.intro') }}</button>
          <button type="button" @click="onMoreAction('news')">{{ t('about.news') }}</button>
          <button type="button" @click="onMoreAction('responsibility')">{{ t('about.responsibility') }}</button>
          <button type="button" @click="onMoreAction('join')">{{ t('about.join') }}</button>
          <button type="button" @click="onMoreAction('contact')">{{ t('about.contact') }}</button>

          <p class="side-more-label">{{ t('about.language') }}</p>
          <button type="button" @click="toggleLocale">
            {{ locale === 'zh' ? t('about.english') : t('about.chinese') }}
            <em class="side-lang-tag">{{ locale === 'zh' ? 'EN' : '中' }}</em>
          </button>
        </div>
      </el-popover>
    </div>
  </aside>
</template>

<script setup lang="ts">
import { ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import {
  BarChart3, CalendarDays, ChevronDown, FileText,
  FolderKanban, GraduationCap, House, Info, LogIn, Menu, MessageCircle,
  MessagesSquare, Monitor, Moon, Newspaper, Sun, Target, Timer, TrendingUp,
} from 'lucide-vue-next'
import { useLocale } from '@/composables/useLocale'
import { useTheme } from '@/composables/useTheme'
import { useSiteConfig } from '@/composables/useSiteConfig'

interface Props {
  activeKey: string
  academicActive: boolean
  academicTab: string
  guest?: boolean
  unreadCount?: number
}

const props = withDefaults(defineProps<Props>(), {
  guest: false,
  unreadCount: 0,
})

const emit = defineEmits<{
  select: [path: string, feature: string]
  login: []
  action: [key: string]
}>()

const route = useRoute()
const { t, locale, toggleLocale } = useLocale()
const { mode, setMode } = useTheme()
const { siteMascot, siteName } = useSiteConfig()

const academicNav = [
  { key: 'schedule', labelKey: 'academic.schedule', icon: CalendarDays, path: '/student/schedule?tab=schedule', hint: '查看课程表' },
  { key: 'grades', labelKey: 'academic.grades', icon: BarChart3, path: '/student/schedule?tab=grades', hint: '查看成绩分析' },
  { key: 'service', labelKey: 'academic.service', icon: FileText, path: '/student/schedule?tab=service', hint: '进入请假服务' },
  { key: 'plan', labelKey: 'academic.plan', icon: Target, path: '/student/schedule?tab=plan', hint: '查看学习计划' },
  { key: 'study', labelKey: 'academic.study', icon: Timer, path: '/student/schedule?tab=study', hint: '进入自习室' },
  { key: 'portfolio', labelKey: 'academic.portfolio', icon: FolderKanban, path: '/student/portfolio', hint: '查看我的作品集' },
] as const

const academicOpen = ref(props.academicActive)
watch(
  () => props.academicActive,
  (active) => { if (active) academicOpen.value = true },
)

const moreOpen = ref(false)
const aboutMenuOpen = ref(false)
watch(() => route.fullPath, () => {
  moreOpen.value = false
  aboutMenuOpen.value = false
})

function onAcademicClick() {
  academicOpen.value = !academicOpen.value
}

function onPrimary() {
  if (props.guest) {
    emit('login')
    return
  }
  emit('select', '/student/ai', '和 AI 成长导师对话')
}

function onMoreAction(key: string) {
  moreOpen.value = false
  aboutMenuOpen.value = false
  emit('action', key)
}
</script>

<style scoped>
.stu-side-nav {
  width: var(--stu-side-w, 208px);
  flex: 0 0 var(--stu-side-w, 208px);
  height: 100%;
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 18px 12px;
  background: #fff;
  border-right: 1px solid #f0f1f3;
  overflow-y: auto;
  scrollbar-width: none;
  z-index: 90;
  -webkit-font-smoothing: antialiased;
  text-rendering: optimizeLegibility;
  transition: width .2s var(--stu-ease, ease), flex-basis .2s var(--stu-ease, ease), padding .2s var(--stu-ease, ease);
}
.stu-side-nav::-webkit-scrollbar { display: none; }

.side-menu { display: flex; flex-direction: column; gap: 2px; }

.side-item {
  position: relative;
  display: flex;
  align-items: center;
  gap: 13px;
  width: 100%;
  height: 48px;
  padding: 0 14px;
  border: 0;
  border-radius: 12px;
  background: transparent;
  color: #4b5563;
  font-family: var(--stu-nav-font, var(--stu-font, inherit));
  font-size: 15px;
  font-weight: 500;
  letter-spacing: .01em;
  text-align: left;
  white-space: nowrap;
  cursor: pointer;
  transition: background .16s ease, color .16s ease;
}
.side-item:hover { background: #f7f7f8; color: #111318; }
.side-item.is-active { background: #f2f3f5; color: #111318; font-weight: 600; }
.side-item.is-active:hover { background: #f2f3f5; }
.side-text { min-width: 0; overflow: hidden; text-overflow: ellipsis; }
.side-item > svg { flex-shrink: 0; color: #6b7280; }
.side-item.is-active > svg { color: #111318; }

.side-caret { margin-left: auto; color: #9aa0a6 !important; transition: transform .2s ease; }
.side-caret.is-open { transform: rotate(180deg); }

.side-sub { display: flex; flex-direction: column; gap: 1px; padding: 4px 0 6px 32px; }
.side-sub-item {
  display: flex;
  align-items: center;
  gap: 9px;
  height: 34px;
  padding: 0 10px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: #6b7280;
  font-family: var(--stu-nav-font, var(--stu-font, inherit));
  font-size: 13px;
  font-weight: 450;
  letter-spacing: .01em;
  text-align: left;
  cursor: pointer;
  transition: background .18s ease, color .18s ease;
}
.side-sub-item:hover { background: #f7f7f8; color: #1f2329; }
.side-sub-item.is-active { color: #111318; font-weight: 600; background: #f2f3f5; }
.side-sub-item > svg { color: #9aa0a6; }
.side-sub-item.is-active > svg { color: #111318; }

/* 整行主按钮：对应小红书侧栏的「登录」红胶囊；这里保留品牌蓝 */
.side-primary {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  width: 100%;
  height: 46px;
  margin-top: 16px;
  padding: 0 12px;
  border: 0;
  border-radius: 999px;
  background: linear-gradient(135deg, var(--stu-primary, #4d6bfe), var(--stu-accent, #7c5cff));
  color: #fff;
  font-family: inherit;
  font-size: 14px;
  font-weight: 650;
  cursor: pointer;
  box-shadow: 0 8px 20px rgba(77, 107, 254, .22);
  transition: transform .18s ease, box-shadow .18s ease, filter .18s ease;
}
.side-primary:hover {
  transform: translateY(-1px);
  box-shadow: 0 10px 24px rgba(77, 107, 254, .28);
  filter: brightness(1.03);
}
.side-primary:active { transform: translateY(0) scale(.99); }
.side-primary-mascot {
  width: 30px;
  height: 30px;
  flex-shrink: 0;
  object-fit: contain;
  filter: drop-shadow(0 4px 8px rgba(17, 19, 24, .18));
  transition: transform .2s ease;
}
.side-primary:hover .side-primary-mascot { transform: scale(1.08) rotate(-4deg); }
.side-primary-text { min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }

/* 已登录的 AI 入口不再做渐变主按钮，和上方导航项同款 */
.side-primary.is-ai {
  align-items: center;
  justify-content: flex-start;
  gap: 13px;
  height: 48px;
  margin-top: 8px;
  padding: 0 14px;
  border-radius: 12px;
  background: transparent;
  color: #3f4650;
  font-family: var(--stu-nav-font, var(--stu-font, inherit));
  font-size: 15px;
  font-weight: 500;
  letter-spacing: .01em;
  text-align: left;
  box-shadow: none;
}
.side-primary.is-ai:hover {
  background: #f7f7f8;
  box-shadow: none;
  filter: none;
  transform: none;
}
.side-primary.is-ai:active { transform: none; }
.side-primary.is-ai .side-primary-mascot {
  width: 24px;
  height: 24px;
  filter: none;
}
.side-primary.is-ai:hover .side-primary-mascot { transform: none; }

.side-bottom {
  margin-top: auto;
  padding-top: 10px;
  border-top: 1px solid #f0f1f3;
  display: flex;
  flex-direction: column;
  gap: 2px;
}
/* 底部两项按小红书样式：不加箭头、不加分组，保持与主菜单同尺寸的轻量行 */
.side-bottom-item { font-weight: 500; }
.side-bottom-item > svg { color: #6b7280; }

.side-badge {
  margin-left: auto;
  min-width: 18px;
  height: 18px;
  padding: 0 5px;
  border-radius: 999px;
  background: #ef4444;
  color: #fff;
  font-size: 10px;
  font-style: normal;
  font-weight: 700;
  line-height: 18px;
  text-align: center;
}
.side-item.has-urgent { color: #b91c1c; }
</style>

<style>
/* 已登录的 AI 入口在深色模式下跟随侧栏文字色 */
html.dark .side-primary.is-ai { color: #e8eaee; }
html.dark .side-primary.is-ai:hover { background: #22262e; }

/* 「更多」弹出菜单：Element Plus 的 popover 会 teleport 到 body，必须用全局样式 */
.side-more-popover.el-popper {
  padding: 6px;
  border-radius: 12px;
  border: 1px solid #f0f1f3;
  box-shadow: 0 12px 32px rgba(17, 19, 24, .10);
  max-height: min(72vh, 560px);
  overflow-y: auto;
  scrollbar-width: thin;
}
.side-more-popover .side-more-menu { display: flex; flex-direction: column; gap: 1px; }
.side-more-popover .side-more-menu button {
  display: flex;
  align-items: center;
  gap: 9px;
  width: 100%;
  height: 38px;
  padding: 0 10px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: #1f2329;
  font-family: var(--stu-font, -apple-system, BlinkMacSystemFont, "PingFang SC", "Microsoft YaHei", sans-serif);
  font-size: 13.5px;
  font-weight: 500;
  text-align: left;
  cursor: pointer;
}
.side-more-popover .side-more-menu button:hover { background: #f7f7f8; }
.side-more-popover .side-more-sep { height: 1px; margin: 6px 4px; background: #f0f1f3; }
.side-more-popover .side-more-label {
  margin: 10px 10px 4px;
  color: #9aa0a6;
  font-size: 11px;
  font-weight: 650;
  letter-spacing: .5px;
}
.side-more-popover .side-more-menu button.is-soon em {
  margin-left: auto;
  color: #b0b4bb;
  font-size: 11px;
  font-style: normal;
  font-weight: 500;
}
.side-more-popover .side-lang-tag {
  margin-left: auto;
  color: #b0b4bb;
  font-size: 11px;
  font-style: normal;
  font-weight: 500;
}
/* 深色模式切换：跟随系统 / 浅色 / 深色 */
.side-more-popover .side-theme-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  height: 38px;
  padding: 0 10px;
  color: #1f2329;
  font-size: 13px;
  font-weight: 500;
  white-space: nowrap;
}
.side-more-popover .side-theme-switch {
  display: flex;
  align-items: center;
  gap: 2px;
  padding: 2px;
  border-radius: 999px;
  background: #f2f3f5;
}
.side-more-popover .side-theme-switch button {
  width: 26px;
  height: 24px;
  padding: 0;
  border: 0;
  border-radius: 999px;
  background: transparent;
  color: #9aa0a6;
  display: grid;
  place-items: center;
  cursor: pointer;
}
.side-more-popover .side-theme-switch button:hover { color: #1f2329; }
.side-more-popover .side-theme-switch button.is-active {
  background: var(--stu-primary, #4d6bfe);
  color: #fff;
  box-shadow: 0 1px 3px rgba(77, 107, 254, .35);
}
</style>
