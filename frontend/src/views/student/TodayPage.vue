<template>
  <div class="stu-today stu-page wb-page" ref="pageEl">
    <!-- 抬头：日期锚点 + 问候 -->
    <div class="wb-hero" :class="{ 'is-stuck': headStuck }">
      <div class="wb-hero-main">
        <span class="wb-kicker"><i />{{ t('nav.today') }} · {{ dateLabel }}</span>
        <h1 class="wb-hero-title">{{ greeting }}<em data-no-translate>{{ auth.userName || '同学' }}</em></h1>
      </div>
    </div>

    <!-- 今日资讯：吸顶横向跑马灯 -->
    <div v-if="headlineNews.length" class="wb-news">
      <span class="wb-news-badge">{{ newsLabel }}</span>
      <div class="wb-news-viewport">
        <div class="wb-news-track">
          <a
            v-for="(n, i) in marqueeNews"
            :key="`${n.id}-${i}`"
            :href="n.link"
            target="_blank"
            rel="noopener noreferrer"
            class="wb-news-item"
          >
            <span class="wb-news-title">{{ n.title }}</span>
            <span class="wb-news-meta">
              {{ n.source_name || '资讯中心' }}<template v-if="n.published_at"> · {{ newsTime(n.published_at) }}</template>
            </span>
          </a>
        </div>
      </div>
    </div>

    <!-- KPI 横条 -->
    <div class="wb-kpis">
      <div class="wb-kpi is-clickable" @click="openKpi('courses')">
        <span class="wb-kpi-icon is-blue"><el-icon :size="17"><Calendar /></el-icon></span>
        <div class="wb-kpi-copy">
          <span class="wb-kpi-label">今日课程</span>
          <b class="wb-kpi-value">{{ todayCourses.length }}<em>节</em></b>
          <span class="wb-kpi-hint">{{ nextCourseText }}</span>
        </div>
      </div>
      <div class="wb-kpi is-clickable" @click="openKpi('tasks')">
        <span class="wb-kpi-icon is-green"><el-icon :size="17"><List /></el-icon></span>
        <div class="wb-kpi-copy">
          <span class="wb-kpi-label">待办任务</span>
          <b class="wb-kpi-value">{{ openTasks.length }}<em>项</em></b>
          <span class="wb-kpi-hint">{{ todayDone ? `已完成 ${todayDone} 项` : '今天还没有完成记录' }}</span>
        </div>
      </div>
      <div class="wb-kpi is-clickable" @click="openKpi('streak')">
        <span class="wb-kpi-icon is-amber"><el-icon :size="17"><Sunny /></el-icon></span>
        <div class="wb-kpi-copy">
          <span class="wb-kpi-label">连续打卡</span>
          <b class="wb-kpi-value">{{ streak.current }}<em>天</em></b>
          <span class="wb-kpi-hint">{{ streak.longest ? `最长 ${streak.longest} 天` : '从今天开始积累' }}</span>
        </div>
      </div>
      <div class="wb-kpi is-clickable" @click="openKpi('growth')">
        <span class="wb-kpi-icon is-purple"><el-icon :size="17"><TrendCharts /></el-icon></span>
        <div class="wb-kpi-copy">
          <span class="wb-kpi-label">成长值</span>
          <b class="wb-kpi-value">{{ growth?.total_score ?? 0 }}</b>
          <span class="wb-kpi-hint">{{ growth?.total_records ? `${growth.total_records} 条成长记录` : '记录第一条成长' }}</span>
        </div>
      </div>
    </div>

    <!-- 主体双栏 -->
    <div class="wb-body">
      <div class="wb-main">
      <!-- AI 提醒横幅 -->
      <StuCard class="wb-ai" v-fx="{ max: 3 }">
        <div class="ai-banner-head">
          <div class="ai-banner-title">
            <button
              type="button"
              class="ai-banner-icon"
              title="打开绵小城 AI 助手"
              aria-label="打开绵小城 AI 助手"
              @click="openAi"
            >
              <img :src="siteMascot" alt="绵小城" draggable="false" />
            </button>
            <div>
              <b>AI 提醒</b>
              <span>来自你的学习、成长与课程数据</span>
            </div>
          </div>
          <button type="button" class="ai-banner-link" @click="go('/student/teacher')">和导师聊聊 →</button>
        </div>
        <div v-if="visibleActions.length" class="ai-banner-grid">
          <div v-for="a in visibleActions.slice(0, 3)" :key="actionKey(a)" class="ai-banner-item">
            <i />
            <div class="ai-banner-body">
              <b>{{ a.title }}</b>
              <p>{{ a.content }}</p>
              <div class="ai-banner-acts">
                <button
                  type="button"
                  class="ai-act-btn"
                  :disabled="actionBusy === actionKey(a)"
                  @click="actAction(a)"
                >{{ actionBusy === actionKey(a) ? '处理中…' : (a.cta_label || '一键代办') }}</button>
                <button
                  type="button"
                  class="ai-dismiss-btn"
                  :disabled="actionBusy === actionKey(a)"
                  @click="dismissAction(a)"
                >忽略</button>
              </div>
            </div>
          </div>
        </div>
        <p v-else class="ai-banner-empty">暂时没有新的提醒，保持当前节奏就好。</p>
        <DailyReportPanel embedded @expand="reportDialog = true" />
      </StuCard>

      <!-- 今日安排：横向步骤条 -->
      <StuCard v-if="achievement" class="wb-flow" v-fx="{ max: 2, glare: false, lift: 1 }">
        <header class="wb-flow-head">
          <span class="wb-flow-title">今日安排</span>
          <em class="wb-flow-count">{{ wfDoneCount }}/{{ achievement.workflow.length }} 已完成</em>
        </header>
        <div class="wb-flow-steps">
          <button
            v-for="(s, i) in achievement.workflow"
            :key="s.key"
            type="button"
            class="wb-step"
            :class="{ 'is-done': s.done, 'is-current': !s.done && i === wfCurrentIndex }"
            :title="s.hint"
            @click="handleAchStep(s)"
          >
            <span class="wb-step-dot">
              <el-icon v-if="s.done" :size="10"><Select /></el-icon>
              <template v-else>{{ i + 1 }}</template>
            </span>
            <span class="wb-step-copy">
              <b>{{ s.label }}</b>
              <em>{{ s.done ? '已完成' : '待完成' }}</em>
            </span>
            <i
              v-if="i < achievement.workflow.length - 1"
              class="wb-step-line"
              :class="{ 'is-done': s.done }"
              aria-hidden="true"
            />
          </button>
        </div>
        <p class="wb-flow-hint">{{ wfCurrentHint }}</p>
      </StuCard>

      <!-- 今天要做 -->
      <StuCard class="wb-task">
        <StuSectionHeader title="今天要做" :subtitle="openTasks.length ? `${openTasks.length} 项待办` : '今天的任务已经清空'">
          <template #actions>
            <button type="button" class="wb-link" @click="go('/student/plan')">个人计划 →</button>
          </template>
        </StuSectionHeader>
        <div v-if="loading" class="wb-skeleton"><StuSkeleton :rows="3" :height="48" /></div>
        <div v-else-if="todayTasks.length" class="task-list">
          <div v-for="t in visibleTasks" :key="`${t.plan_id}-${t.task_id ?? t.title}`" class="task-row" :class="{ 'is-done': t.checked_today }">
            <button
              type="button"
              class="task-check"
              :class="{ 'is-on': t.checked_today }"
              :aria-label="t.checked_today ? '撤销完成' : '标记完成'"
              :disabled="taskBusy === rowKey(t)"
              @click="toggleTask(t)"
            >
              <el-icon v-if="t.checked_today" :size="11"><Select /></el-icon>
            </button>
            <button type="button" class="task-main" @click="go('/student/plan')">
              <b>{{ t.title }}</b>
              <em>{{ t.plan_title }}<template v-if="t.due_date"> · 截止 {{ t.due_date }}</template></em>
            </button>
            <StuChip :tone="t.priority === 'high' ? 'danger' : t.priority === 'low' ? 'neutral' : 'warning'">
              {{ priorityLabel(t.priority) }}
            </StuChip>
          </div>
          <button v-if="hiddenTaskCount" type="button" class="task-more" @click="go('/student/plan')">
            还有 {{ hiddenTaskCount }} 项 · 去个人计划 →
          </button>
        </div>
        <StuEmpty v-else title="今天没有待办" description="去个人计划里安排一件小事吧。">
          <template #action><StuButton variant="soft" size="sm" @click="go('/student/plan')">去安排</StuButton></template>
        </StuEmpty>
      </StuCard>

      </div>

      <aside class="wb-side">
      <!-- 今日达标：圆环 + 分项进度 -->
      <StuCard v-if="achievement" class="wb-achievement" v-fx="{ max: 2 }">
        <div class="ach-head">
          <div class="ach-ring-wrap" :class="`is-${achievement.status}`">
            <svg class="ach-ring" viewBox="0 0 84 84" aria-hidden="true">
              <circle cx="42" cy="42" r="36" class="ach-ring-track" />
              <circle
                cx="42" cy="42" r="36"
                class="ach-ring-value"
                :stroke-dasharray="`${achDash} 226.2`"
                transform="rotate(-90 42 42)"
              />
            </svg>
            <div class="ach-ring-copy">
              <b>{{ achievement.score }}</b>
              <span>达标分</span>
            </div>
          </div>
          <div class="ach-main">
            <div class="ach-title-row">
              <h2>今日达标</h2>
              <span class="ach-status" :class="`is-${achievement.status}`">{{ achievement.status_label }}</span>
              <span class="ach-target">目标 {{ achievement.target_score }} 分</span>
            </div>
            <p class="ach-sub">{{ achSub }}</p>
            <div class="ach-streak">
              <span>连续达标</span>
              <b>{{ achievement.streak_days }}</b>
              <em>天</em>
            </div>
          </div>
          <div class="ach-items">
            <button
              v-for="it in achievement.items"
              :key="it.key"
              type="button"
              class="ach-item"
              :class="{ 'is-done': it.done }"
              :title="it.hint"
              @click="handleAchAction(it.action)"
            >
              <span class="ach-item-top">
                <b>{{ it.label }}</b>
                <em>{{ it.score }}/{{ it.max }}</em>
              </span>
              <span class="ach-item-bar">
                <i :style="{ width: `${itemPct(it)}%` }" />
              </span>
              <span class="ach-item-text">{{ it.text }}</span>
            </button>
          </div>
        </div>
      </StuCard>
      <StuCard v-else class="wb-achievement"><StuSkeleton :rows="2" :height="44" /></StuCard>

      <!-- 成长速览 -->
      <StuCard class="wb-growth">
        <StuSectionHeader
          title="成长速览"
          :subtitle="`成长值 ${growth?.total_score ?? 0} · ${growth?.total_records ?? 0} 条记录`"
        >
          <template #actions>
            <button type="button" class="wb-link" @click="go('/student/growth')">查看 →</button>
          </template>
        </StuSectionHeader>
        <div class="growth-tags">
          <StuChip v-for="s in (growth?.skills || []).slice(0, 4)" :key="s" tone="neutral">{{ s }}</StuChip>
          <span v-if="!(growth?.skills || []).length" class="wb-quiet">还没有技能标签，记录一条成长即可生成</span>
        </div>
      </StuCard>

      <!-- 心情记录 -->
      <StuCard class="wb-mood">
        <StuSectionHeader
          title="心情记录"
          :subtitle="todayMood ? `今天 ${todayMood.label} · ${todayMoodTime}` : '今天感觉怎么样？'"
        >
          <template #actions>
            <button type="button" class="wb-link" @click="trashOpen = true">情绪树洞 →</button>
          </template>
        </StuSectionHeader>
        <div class="mood-options">
          <button
            v-for="m in MOODS"
            :key="m.emotion"
            type="button"
            class="mood-btn"
            :class="{ 'is-on': todayMood?.emotion === m.emotion }"
            :disabled="moodBusy"
            @click="recordMood(m.emotion)"
          >
            <span class="mood-emoji">{{ m.emoji }}</span>
            <span class="mood-label">{{ m.label }}</span>
          </button>
        </div>
        <div class="mood-recent">
          <span
            v-for="d in recentMoods"
            :key="d.key"
            class="mood-day"
            :class="{ 'is-empty': !d.emoji }"
            :title="`${d.key} ${d.label}`"
          >{{ d.emoji || '·' }}</span>
          <span class="mood-recent-label">近 7 天</span>
        </div>
        <button type="button" class="mood-shred-entry" @click="shredderOpen = true">
          <span class="mood-shred-emoji" aria-hidden="true">🗑️</span>
          <span class="mood-shred-copy">
            <b>有话想说？扔进情绪回收站</b>
            <i>{{ shredTodayCount ? `今天已回收 ${shredTodayCount} 次` : '粉碎这一下，再把情绪变成一件小事' }}</i>
          </span>
          <span class="mood-shred-arrow" aria-hidden="true">→</span>
        </button>
      </StuCard>

      <!-- 快捷入口 -->
      <StuCard class="wb-quick">
        <StuSectionHeader title="快捷入口" subtitle="六个常用模块" />
        <div class="quick-grid">
          <button v-for="q in quickLinks" :key="q.path" type="button" class="quick-item" @click="go(q.path)">
            <span class="quick-icon" :class="`is-${q.tone}`">{{ q.glyph }}</span>
            <span class="quick-label">{{ q.label }}</span>
          </button>
        </div>
      </StuCard>

      </aside>
    </div>

    <!-- 今日报告全文弹窗 -->
    <el-dialog
      v-model="reportDialog"
      class="today-report-dialog"
      title="今日报告"
      width="760px"
      align-center
      append-to-body
    >
      <DailyReportPanel v-if="reportDialog" />
    </el-dialog>

    <!-- 情绪回收站 -->
    <el-dialog
      v-model="shredderOpen"
      class="today-shredder-dialog"
      title="情绪回收站"
      width="520px"
      align-center
      append-to-body
    >
      <EmotionShredder v-if="shredderOpen" @created="onShredded" @close="shredderOpen = false" />
    </el-dialog>

    <!-- 情绪树洞 -->
    <el-dialog
      v-model="trashOpen"
      class="today-trash-dialog"
      title="情绪树洞"
      width="1060px"
      top="6vh"
      append-to-body
      @closed="loadMood()"
    >
      <EmotionTrashPanel v-if="trashOpen" compact />
    </el-dialog>

    <!-- KPI 详情弹窗 -->
    <el-dialog
      v-model="kpiOpen"
      class="today-kpi-dialog"
      :title="kpiDialogTitle"
      width="560px"
      align-center
      append-to-body
    >
      <div v-if="kpiKey === 'courses'" class="kpi-dialog-list">
        <div v-if="todayCourses.length" v-for="c in todayCourses" :key="c.id" class="kpi-row">
          <span class="kpi-row-time">{{ periodRange(c) }}</span>
          <div class="kpi-row-main">
            <b>{{ c.name }}</b>
            <em>{{ c.teacher }}<template v-if="c.location"> · {{ c.location }}</template></em>
          </div>
        </div>
        <StuEmpty v-else title="今天没有课程" description="今天没有安排课程，好好休息或安排自主学习。" />
      </div>

      <div v-else-if="kpiKey === 'tasks'" class="kpi-dialog-list">
        <div v-if="openTasks.length" v-for="t in openTasks" :key="`${t.plan_id}-${t.task_id ?? t.title}`" class="kpi-row">
          <div class="kpi-row-main">
            <b>{{ t.title }}</b>
            <em>{{ t.plan_title }}<template v-if="t.due_date"> · 截止 {{ t.due_date }}</template></em>
          </div>
          <StuChip :tone="t.priority === 'high' ? 'danger' : t.priority === 'low' ? 'neutral' : 'warning'">
            {{ priorityLabel(t.priority) }}
          </StuChip>
        </div>
        <StuEmpty v-else title="暂无待办" description="今天的任务已经清空，继续保持。" />
      </div>

      <div v-else-if="kpiKey === 'streak'" class="kpi-stats">
        <div class="kpi-stat">
          <b>{{ streak.current }}<em>天</em></b>
          <span>当前连续打卡</span>
        </div>
        <div class="kpi-stat">
          <b>{{ streak.longest }}<em>天</em></b>
          <span>最长连续打卡</span>
        </div>
        <div class="kpi-stat">
          <b>{{ streak.today_checked ? '已打卡' : '未打卡' }}</b>
          <span>今日出勤</span>
        </div>
      </div>

      <div v-else-if="kpiKey === 'growth'" class="kpi-stats">
        <div class="kpi-stat">
          <b>{{ growth?.total_score ?? 0 }}</b>
          <span>成长总分</span>
        </div>
        <div class="kpi-stat">
          <b>{{ growth?.total_records ?? 0 }}<em>条</em></b>
          <span>成长记录</span>
        </div>
        <div class="kpi-stat">
          <b>{{ growth?.total_skills ?? 0 }}<em>项</em></b>
          <span>掌握技能</span>
        </div>
      </div>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useResponsive } from '@/composables/useResponsive'
import { useLocale } from '@/composables/useLocale'
import { Calendar, List, Select, Sunny, TrendCharts } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import StuCard from '@/components/student/ui/StuCard.vue'
import StuSectionHeader from '@/components/student/ui/StuSectionHeader.vue'
import StuButton from '@/components/student/ui/StuButton.vue'
import StuEmpty from '@/components/student/ui/StuEmpty.vue'
import StuChip from '@/components/student/ui/StuChip.vue'
import StuSkeleton from '@/components/student/ui/StuSkeleton.vue'
import DailyReportPanel from '@/components/report/DailyReportPanel.vue'
import EmotionShredder from '@/components/emotion/EmotionShredder.vue'
import EmotionTrashPanel from '@/components/emotion/EmotionTrashPanel.vue'
import { fx } from '@/directives/tilt'
import { useAuthStore } from '@/stores/auth'
import { useSiteConfig } from '@/composables/useSiteConfig'
import { useStudentAi } from '@/composables/useStudentAi'
import { getCourses } from '@/api/academic'
import {
  getToday, getStreak, getTodayAchievement,
  createCheckin, deleteCheckin,
  type TodayTask, type TodayAchievement, type AchievementStep,
} from '@/api/plan'
import { syncBadgeAwards } from '@/composables/useBadgeAward'
import { getGrowthProfile, type GrowthProfile } from '@/api/growth'
import { actProactiveAction, fetchProactiveActions, type ProactiveAction } from '@/api/agent'
import { executeUiAction } from '@/utils/uiAction'
import { getFeeds, type FeedItem } from '@/api/resources'
import { fetchEmotionHistory, recordEmotion, type EmotionRecordItem } from '@/api/emotion'
import { parseServerTime } from '@/utils/datetime'
import { courseInCurrentWeek } from '@/utils/academicCalendar'
import type { Course } from '@/types'

const router = useRouter()
const route = useRoute()
const { isMobile } = useResponsive()
const auth = useAuthStore()
const { siteMascot } = useSiteConfig()
/** 苹果风指针特效指令：模板里用 v-fx 挂在卡片上 */
const vFx = fx
/** 全局 AI 悬浮助手：今天页的 AI 横幅也走同一实例 */
const { openAi } = useStudentAi()
const loading = ref(true)
const courses = ref<Course[]>([])
const todayTasks = ref<TodayTask[]>([])
const visibleTasks = computed(() => todayTasks.value.slice(0, 3))
const hiddenTaskCount = computed(() => Math.max(0, todayTasks.value.length - 3))
const growth = ref<GrowthProfile | null>(null)
const actions = ref<ProactiveAction[]>([])
/** 阶段五：已忽略 / 已代办的提醒（本地隐藏；回执已写入 proactive_actions） */
const handledKeys = ref<Set<string>>(new Set())
const actionBusy = ref('')
const visibleActions = computed(() => actions.value.filter((a) => !handledKeys.value.has(actionKey(a))))

function actionKey(a: ProactiveAction) {
  return `${a.rule_code || a.trigger}::${a.title}`
}

function markHandled(a: ProactiveAction) {
  const next = new Set(handledKeys.value)
  next.add(actionKey(a))
  handledKeys.value = next
}

/** 阶段五：一键代办 —— 后端按 rule_code 执行代办并落回执，返回可选 ui_action */
async function actAction(a: ProactiveAction) {
  const key = actionKey(a)
  if (actionBusy.value) return
  actionBusy.value = key
  try {
    const res = await actProactiveAction({
      rule_code: a.rule_code || a.trigger,
      title: a.title,
      content: a.content,
      trigger: a.trigger,
      decision: 'act',
    })
    if (!res.success) {
      ElMessage.warning(res.message || '代办失败，请稍后再试')
      return
    }
    markHandled(a)
    ElMessage.success(res.message || '已为你处理')
    if (res.ui_action) {
      const ok = executeUiAction(router, res.ui_action)
      if (!ok) ElMessage.info('已记录回执，请手动前往对应页面')
    }
  } finally {
    actionBusy.value = ''
  }
}

async function dismissAction(a: ProactiveAction) {
  markHandled(a)
  void actProactiveAction({
    rule_code: a.rule_code || a.trigger,
    title: a.title,
    content: a.content,
    trigger: a.trigger,
    decision: 'dismiss',
  })
}
/** 今日报告全文弹窗（AI 提醒里只放摘要，避免把今天页撑高出现旁边留白） */
const reportDialog = ref(false)
/** KPI 详情弹窗：按指标类型展开对应列表/概况 */
type KpiKey = 'courses' | 'tasks' | 'streak' | 'growth'
const kpiOpen = ref(false)
const kpiKey = ref<KpiKey>('courses')
const kpiDialogTitle = computed(() => ({
  courses: '今日课程',
  tasks: '待办任务',
  streak: '连续打卡',
  growth: '成长值',
}[kpiKey.value]))
function openKpi(key: KpiKey) {
  kpiKey.value = key
  kpiOpen.value = true
}
const streak = ref({ current: 0, longest: 0, days: [] as string[], today_checked: false })
const achievement = ref<TodayAchievement | null>(null)
const achDash = computed(() => (((achievement.value?.score ?? 0) / 100) * 226.2).toFixed(1))
const achSub = computed(() => {
  const a = achievement.value
  if (!a) return ''
  if (a.status === 'achieved') {
    return a.streak_days > 1 ? `今天已达标，已连续达标 ${a.streak_days} 天，保持这个节奏。` : '今天已达标，继续完成工作流里剩下的步骤。'
  }
  if (a.status === 'ongoing') return `还差 ${Math.max(0, a.target_score - a.score)} 分达标，优先补齐得分偏低的项。`
  return '新的一天，从安排一件小事、记录一次心情开始。'
})
const wfDoneCount = computed(() => (achievement.value?.workflow ?? []).filter((s) => s.done).length)
const wfCurrentIndex = computed(() => {
  const list = achievement.value?.workflow ?? []
  const idx = list.findIndex((s) => !s.done)
  return idx < 0 ? Math.max(list.length - 1, 0) : idx
})
const wfCurrentHint = computed(() => {
  const list = achievement.value?.workflow ?? []
  const step = list.find((s) => !s.done)
  return step ? `今天先完成：${step.label} · ${step.hint}` : '今日安排已全部完成，去看一眼今日报告吧。'
})
function itemPct(it: { score: number; max: number }) {
  return Math.max(0, Math.min(100, Math.round((it.score / Math.max(1, it.max)) * 100)))
}
function handleAchAction(action: string) {
  if (action === 'mood') {
    trashOpen.value = true
    return
  }
  if (action === 'report') {
    reportDialog.value = true
    return
  }
  if (action) go(action)
}
function handleAchStep(step: AchievementStep) {
  handleAchAction(step.action)
}
async function loadAchievement() {
  try {
    const a = await getTodayAchievement()
    achievement.value = a
    if (a.status === 'achieved') void syncBadgeAwards()
  } catch { /* 达标聚合失败不影响首页其他数据 */ }
}
const shredderOpen = ref(false)
/** 情绪树洞弹窗：完整面板（粉碎机/流水/求助）不离开今天页 */
const trashOpen = ref(false)
const taskBusy = ref('')

/** 今日资讯 */
const news = ref<FeedItem[]>([])

/** 心情记录（情绪树洞的今日快捷入口） */
const emotionHistory = ref<EmotionRecordItem[]>([])
const moodBusy = ref(false)
const MOODS = [
  { emotion: 'happy', label: '开心', emoji: '😄' },
  { emotion: 'neutral', label: '平静', emoji: '🙂' },
  { emotion: 'sad', label: '难过', emoji: '😢' },
  { emotion: 'angry', label: '生气', emoji: '😠' },
  { emotion: 'fearful', label: '焦虑', emoji: '😰' },
]

const WEEK = ['周日', '周一', '周二', '周三', '周四', '周五', '周六']
const PERIOD_START = ['08:30', '09:20', '10:25', '11:15', '14:10', '15:00', '16:05', '16:55', '18:30', '19:20', '20:10', '21:00']
const PERIOD_END = ['09:10', '10:00', '11:05', '11:55', '14:50', '15:40', '16:45', '17:35', '19:10', '20:00', '20:50', '21:40']

const now = new Date()
const dateLabel = `${now.getMonth() + 1}月${now.getDate()}日 ${WEEK[now.getDay()]}`
const { t, locale } = useLocale()
const greeting = computed(() => {
  const h = now.getHours()
  const key = h < 6 ? 'today.greetingEarly'
    : h < 12 ? 'today.greetingMorning'
      : h < 14 ? 'today.greetingNoon'
        : h < 18 ? 'today.greetingAfternoon'
          : 'today.greetingEvening'
  // 英文用逗号+空格，中文用全角逗号；模板只渲染 greeting 本身
  return t(key) + (locale.value === 'en' ? ', ' : '，')
})

/* ===== 打卡日历 ===== */
const todayKey = `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}-${String(now.getDate()).padStart(2, '0')}`
function dateKey(d: Date) {
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
}

function moodEmoji(emotion: string) {
  // surprised 是旧版成长页的第 5 档，按开心显示，避免历史记录落到默认脸
  if (emotion === 'surprised') return '😄'
  return MOODS.find((m) => m.emotion === emotion)?.emoji || '🙂'
}

const todayMood = computed(() => emotionHistory.value.find((r) => {
  const ms = parseServerTime(r.created_at)
  return !Number.isNaN(ms) && dateKey(new Date(ms)) === todayKey
}) || null)

const recentMoods = computed(() => {
  const days: { key: string; emoji: string; label: string }[] = []
  for (let i = 6; i >= 0; i--) {
    const d = new Date(now)
    d.setDate(now.getDate() - i)
    const key = dateKey(d)
    const rec = emotionHistory.value.find((r) => {
      const ms = parseServerTime(r.created_at)
      return !Number.isNaN(ms) && dateKey(new Date(ms)) === key
    })
    days.push({ key, emoji: rec ? moodEmoji(rec.emotion) : '', label: rec?.label || '未记录' })
  }
  return days
})

const todayMoodTime = computed(() => {
  if (!todayMood.value) return ''
  const ms = parseServerTime(todayMood.value.created_at)
  if (Number.isNaN(ms)) return ''
  const d = new Date(ms)
  return `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`
})

async function loadMood() {
  try {
    emotionHistory.value = await fetchEmotionHistory(7, 60)
  } catch { /* 情绪记录加载失败不影响首页其他数据 */ }
}

/** 今天通过情绪回收站粉碎的条数 */
const shredTodayCount = computed(() => emotionHistory.value.filter((r) => {
  if (r.source !== 'shredder') return false
  const ms = parseServerTime(r.created_at)
  return !Number.isNaN(ms) && dateKey(new Date(ms)) === todayKey
}).length)

async function onShredded() {
  await loadMood()
  void loadAchievement()
}

/** 打卡状态刷新：任务勾选/自动出勤后同步日历与连续天数 */
async function refreshStreak() {
  try {
    const s = await getStreak()
    streak.value = {
      current: s.current || 0,
      longest: s.longest || 0,
      days: s.days || [],
      today_checked: !!s.today_checked,
    }
  } catch { /* 刷新失败不阻塞勾选 */ }
}

async function recordMood(emotion: string) {
  if (moodBusy.value) return
  moodBusy.value = true
  try {
    await recordEmotion(emotion, 1, 'today_mood')
    await loadMood()
    ElMessage.success('已记录今天的心情')
    void loadAchievement()
  } catch {
    ElMessage.error('记录失败，请稍后再试')
  } finally {
    moodBusy.value = false
  }
}

/* ===== 今日资讯：吸顶横向播放 ===== */
const todayNews = computed(() => news.value.filter((n) => {
  const ms = parseServerTime(n.published_at)
  return !Number.isNaN(ms) && dateKey(new Date(ms)) === todayKey
}))
const headlineNews = computed(() =>
  news.value.filter((n) => !!n.link).slice(0, 8),
)
const marqueeNews = computed(() => [...headlineNews.value, ...headlineNews.value])
const newsLabel = computed(() => (todayNews.value.length ? '今日资讯' : '最新资讯'))

function newsTime(value: string | null) {
  const ms = parseServerTime(value)
  if (Number.isNaN(ms)) return ''
  const d = new Date(ms)
  return `${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')} ${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`
}

const todayCourses = computed(() => {
  const weekday = now.getDay() === 0 ? 7 : now.getDay()
  return courses.value
    // 多学期课程共用一张表：今天页只显示当前学期、当前教学周、未被调课跳过的课
    .filter((c) => c.day_of_week === weekday && courseInCurrentWeek(c))
    .sort((a, b) => a.start_period - b.start_period)
})
const nextCourse = computed(() => {
  const hhmm = `${String(now.getHours()).padStart(2, '0')}:${String(now.getMinutes()).padStart(2, '0')}`
  return todayCourses.value.find((c) => (PERIOD_END[c.start_period - 1] || '00:00') >= hhmm) || todayCourses.value[0] || null
})
const nextCourseText = computed(() => {
  if (!nextCourse.value) return todayCourses.value.length ? '今天的课已结束' : '今天没有课'
  return `下一节 ${periodRange(nextCourse.value)}《${nextCourse.value.name}》`
})
const openTasks = computed(() => todayTasks.value.filter((t) => !t.checked_today))
const todayDone = computed(() => todayTasks.value.filter((t) => t.checked_today).length)

const quickLinks = [
  { label: '成长档案', path: '/student/growth', glyph: '成', tone: 'blue' },
  { label: '小城老师', path: '/student/teacher', glyph: 'AI', tone: 'neutral' },
  { label: '个人计划', path: '/student/plan', glyph: '计', tone: 'green' },
  { label: '资讯中心', path: '/student/news', glyph: '讯', tone: 'blue' },
  { label: '交流社区', path: '/student/community', glyph: '圈', tone: 'cyan' },
  { label: '问卷评价', path: '/student/surveys', glyph: '卷', tone: 'red' },
]

function periodRange(c: Course) {
  return `${PERIOD_START[c.start_period - 1] || ''}-${PERIOD_END[c.end_period - 1] || ''}`
}
function priorityLabel(p: string) {
  return p === 'high' ? '高' : p === 'low' ? '低' : '中'
}
function rowKey(t: TodayTask) {
  return `${t.plan_id}-${t.task_id ?? t.title}`
}
function go(path: string) {
  void router.push(path)
}

async function toggleTask(t: TodayTask) {
  const key = rowKey(t)
  if (taskBusy.value) return
  taskBusy.value = key
  try {
    if (t.checked_today && t.checkin_id) {
      await deleteCheckin(t.checkin_id)
      t.checked_today = false
      t.checkin_id = null
    } else if (t.task_id) {
      const cin = await createCheckin({ plan_id: t.plan_id, task_id: t.task_id, minutes: 30, note: '今日首页完成' })
      t.checked_today = true
      t.checkin_id = cin.id
    }
  } catch {
    ElMessage.error('操作失败，请稍后再试')
  } finally {
    taskBusy.value = ''
    void refreshStreak()
    void loadAchievement()
  }
}

async function load() {
  loading.value = true
  const [c, t, g, a, s, f, eh, achRes] = await Promise.allSettled([
    getCourses(),
    getToday(),
    getGrowthProfile(),
    fetchProactiveActions(),
    getStreak(),
    getFeeds({ source_type: 'all', limit: 12 }),
    fetchEmotionHistory(7, 60),
    getTodayAchievement(),
  ])
  if (c.status === 'fulfilled') courses.value = c.value
  if (t.status === 'fulfilled') todayTasks.value = t.value
  if (g.status === 'fulfilled') growth.value = g.value
  if (a.status === 'fulfilled') actions.value = a.value.filter((x) => x.target_role === 'student')
  if (s.status === 'fulfilled') {
    streak.value = {
      current: s.value.current || 0,
      longest: s.value.longest || 0,
      days: s.value.days || [],
      today_checked: !!s.value.today_checked,
    }
  }
  if (f.status === 'fulfilled') news.value = f.value
  if (eh.status === 'fulfilled') emotionHistory.value = eh.value
  if (achRes.status === 'fulfilled') {
    achievement.value = achRes.value
    if (achRes.value.status === 'achieved') void syncBadgeAwards()
  }
  loading.value = false
}

/* 吸顶紧凑态：滚动后抬头只留「问候 + 日期」一行，资讯条也压矮 */
const pageEl = ref<HTMLElement | null>(null)
const headStuck = ref(false)
function onPageScroll() {
  const el = pageEl.value
  if (!el) return
  headStuck.value = el.scrollTop > 16
}

onMounted(() => {
  // 「今天」是桌面端专属首页；移动端仍从 /student 进入原 AI 首页
  if (isMobile.value) {
    void router.replace('/student')
    return
  }
  // 阶段五：智能体 ui_action(open_dialog: emotion-shredder) 跳到今天页并打开情绪回收站
  if (route.query.dialog === 'emotion-shredder') {
    shredderOpen.value = true
    const rest = { ...route.query }
    delete rest.dialog
    void router.replace({ path: route.path, query: rest })
  }
  void load()
  pageEl.value?.addEventListener('scroll', onPageScroll, { passive: true })
})
onBeforeUnmount(() => {
  pageEl.value?.removeEventListener('scroll', onPageScroll)
})
</script>

<style scoped>
.stu-today {
  height: 100%;
  overflow-y: auto;
  box-sizing: border-box;
  background: transparent;
  overscroll-behavior-y: contain;
  scrollbar-width: none;
  -ms-overflow-style: none;
}
.stu-today::-webkit-scrollbar { display: none; }
/* 小红书式页头：不再铺整块渐变底，文字直接落在页面白底上 */
.today-hero {
  position: relative;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 28px;
  min-height: 0;
  margin-bottom: 20px;
  padding: 4px 2px 20px;
  border: 0;
  border-radius: 0;
  background: transparent;
  box-shadow: none;
  overflow: visible;
}
.today-hero-orb { display: none; }
.today-hero-copy { position: relative; z-index: 1; max-width: 720px; }
@media (min-width: 768px) {
  /* 右侧打卡方格加大后，文案区域相应收窄，避免与方格重叠 */
  .today-hero-copy { max-width: min(720px, calc(100% - 350px)); }
}
.today-kicker {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 6px 12px;
  border: 0;
  border-radius: 999px;
  background: #f5f5f7;
  font-size: 11.5px;
  font-weight: 700;
  letter-spacing: .08em;
  color: #4b5158;
}
.today-kicker i {
  width: 6px; height: 6px;
  border-radius: 50%;
  background: linear-gradient(135deg, #0071e3, #5ac8fa);
  box-shadow: 0 0 0 3px rgba(0, 113, 227, .10);
}
.today-hero h1 {
  margin: 14px 0 8px;
  font-size: 34px;
  line-height: 1.14;
  font-weight: 760;
  letter-spacing: -.03em;
  color: var(--stu-ink, #111318);
}
.today-hero h1 em {
  font-style: normal;
  background: linear-gradient(120deg, #0071e3 10%, #5ac8fa 90%);
  -webkit-background-clip: text;
  background-clip: text;
  -webkit-text-fill-color: transparent;
}
.today-hero p { margin: 0; font-size: 15px; line-height: 1.7; color: #5b6475; }
.today-hero p b { color: #1d2129; font-weight: 700; }
.today-hero-chips { display: flex; flex-wrap: wrap; gap: 10px; margin-top: 16px; }
.today-chip {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  height: 32px;
  padding: 0 13px;
  border: 0;
  border-radius: 999px;
  background: #f5f5f7;
  color: #4e5969;
  font-size: 12.5px;
}
.today-chip .el-icon { color: #0071e3; }
.today-chip-dot {
  width: 6px; height: 6px;
  border-radius: 50%;
  background: #16a34a;
  box-shadow: 0 0 0 3px rgba(22, 163, 74, .10);
}
/* 打卡日历直接嵌在页头右侧：玻璃底、半透明，不抢问候语 */
/* 打卡日历只保留日期方块，作为页头右侧的淡背景 */
.today-hero-cal {
  position: absolute;
  right: 10px;
  top: 50%;
  transform: translateY(-50%);
  z-index: 0;
  width: 320px;
  /* 日历可被鼠标浏览：悬停格子放大并提示当天打卡状态 */
  pointer-events: auto;
  opacity: .9;
}
.thc-grid { display: grid; grid-template-columns: repeat(7, minmax(0, 1fr)); gap: 6px; }
.thc-day {
  height: 32px;
  border-radius: 9px;
  background: #f2f3f5;
  transform-origin: center;
  transition: transform .16s var(--stu-ease, cubic-bezier(.2, .8, .2, 1)),
    background .16s, box-shadow .16s;
}
.thc-day.is-out { opacity: 0; pointer-events: none; }
.thc-day.is-future { background: #f7f7f8; }
.thc-day.is-checked {
  background: rgba(22, 163, 74, .28);
}
.thc-day.is-today {
  box-shadow: inset 0 0 0 1.5px rgba(0, 113, 227, .55);
}
/* 悬停：放大 + 高亮；相邻格子轻微跟随，鼠标扫过时像水波经过 */
.thc-day:hover {
  position: relative;
  z-index: 2;
  transform: scale(1.14);
  background: rgba(77, 107, 254, .18);
  box-shadow: 0 3px 10px rgba(77, 107, 254, .20);
}
.thc-day.is-checked:hover {
  background: rgba(22, 163, 74, .55);
  box-shadow: 0 3px 10px rgba(22, 163, 74, .22);
}
.thc-day:hover + .thc-day { transform: scale(1.05); }
.thc-day:has(+ .thc-day:hover) { transform: scale(1.05); }
/* 今日资讯自动滚动条 */
.today-ticker {
  display: flex;
  align-items: center;
  gap: 14px;
  height: 54px;
  padding: 0 18px;
  margin-bottom: 18px;
  background: #fff;
  border: 1px solid #f0f1f3;
  border-radius: 16px;
  box-shadow: 0 1px 2px rgba(0, 0, 0, .03), 0 6px 20px rgba(0, 0, 0, .035);
}
.ticker-badge {
  flex-shrink: 0;
  height: 24px;
  padding: 0 10px;
  border-radius: 7px;
  background: #e8f1ff;
  color: #0071e3;
  font-size: 11.5px;
  font-weight: 700;
  line-height: 24px;
}
.ticker-window {
  position: relative;
  flex: 1;
  min-width: 0;
  height: 100%;
  overflow: hidden;
  display: flex;
  align-items: center;
}
.ticker-item {
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
  min-width: 0;
  color: #1d2129;
  text-decoration: none;
}
.ticker-title {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 13.5px;
  font-weight: 600;
}
.ticker-meta { flex-shrink: 0; font-size: 11.5px; color: #9aa0a6; }
.ticker-more {
  flex-shrink: 0;
  border: 0;
  background: none;
  color: #0071e3;
  font-family: inherit;
  font-size: 12.5px;
  cursor: pointer;
}
.ticker-slide-enter-active,
.ticker-slide-leave-active { transition: opacity .26s ease; }
.ticker-slide-enter-from,
.ticker-slide-leave-to { opacity: 0; }
/* 离场条目脱流，新旧两条短暂叠在一起，避免轮播时出现空白间隙 */
.ticker-slide-leave-active {
  position: absolute;
  inset: 0;
  display: flex;
  align-items: center;
  gap: 10px;
}

/* 今日概览：一张白卡 + 四条指标，替代四块彩色卡片 */
.today-overview {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  margin-bottom: 18px;
  background: #fff;
  border: 1px solid #f0f1f3;
  border-radius: var(--stu-radius-card, 16px);
  box-shadow: 0 1px 2px rgba(0, 0, 0, .03), 0 10px 30px rgba(0, 0, 0, .04);
  overflow: hidden;
}
.ov-item {
  position: relative;
  display: flex;
  align-items: flex-start;
  gap: 14px;
  min-width: 0;
  padding: 22px 24px;
}
.ov-item + .ov-item::before {
  content: "";
  position: absolute; left: 0; top: 18px; bottom: 18px;
  width: 1px;
  background: #f1f2f5;
}
.ov-icon {
  width: 40px; height: 40px;
  flex-shrink: 0;
  display: grid; place-items: center;
  border-radius: 12px;
}
.ov-icon.is-blue { background: #e8f1ff; color: #0071e3; }
.ov-icon.is-green { background: #e9f9ef; color: #34c759; }
.ov-icon.is-amber { background: #fff4e5; color: #ff9500; }
.ov-icon.is-purple { background: #f7edff; color: #af52de; }
.ov-copy { display: flex; flex-direction: column; gap: 4px; min-width: 0; }
.ov-label { font-size: 12.5px; color: #86909c; }
.ov-value {
  font-size: 28px;
  line-height: 1.1;
  font-weight: 740;
  letter-spacing: -.02em;
  color: #111318;
}
.ov-value em { margin-left: 2px; font-style: normal; font-size: 12px; font-weight: 600; color: #86909c; }
.ov-hint {
  font-size: 12px;
  color: #9aa0a6;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.today-grid { display: grid; grid-template-columns: minmax(0, 1.55fr) minmax(340px, .9fr); gap: 20px; align-items: stretch; }
.today-main, .today-side {
  display: flex;
  flex-direction: column;
  gap: 20px;
  /* 卡片内边距调大：组件整体更舒展 */
  --stu-card-pad: 20px;
}
.today-main { height: 100%; }
/* 今天要做撑满主栏剩余高度，底边和右侧「校园公告」对齐 */
.today-task-card { flex: 1; display: flex; flex-direction: column; }
.today-task-card :deep(.stu-empty) { flex: 1; }
/* 卡片统一成苹果式白卡：大圆角、无描边、极轻投影 */
.today-main :deep(.stu-card),
.today-side :deep(.stu-card) {
  border-radius: var(--stu-radius-card, 16px);
  border-color: transparent;
  box-shadow: 0 1px 2px rgba(0, 0, 0, .03), 0 10px 30px rgba(0, 0, 0, .04);
}
.today-link { border: 0; background: none; color: #0071e3; font-size: 13px; cursor: pointer; white-space: nowrap; }
.today-main :deep(.stu-sec-main h2),
.today-side :deep(.stu-sec-main h2) { font-size: 17px; }
.today-main :deep(.stu-sec-main p),
.today-side :deep(.stu-sec-main p) { font-size: 13px; }
.today-skeleton { padding: 4px 0; }
.course-list, .task-list, .ai-list, .notice-list { display: flex; flex-direction: column; }
.course-row, .task-row, .notice-row { display: flex; align-items: center; gap: 12px; padding: 13px 0; border-top: 1px solid #f1f2f4; }
.course-row:first-child, .task-row:first-child, .notice-row:first-child { border-top: 0; }
.course-row.is-next { background: #f7f9ff; border-radius: 12px; padding-left: 10px; padding-right: 10px; margin: 0 -10px; }
.course-time {
  flex: 0 0 104px;
  padding: 4px 8px;
  border-radius: 8px;
  background: #f7f8fa;
  text-align: center;
  font-size: 11px;
  font-variant-numeric: tabular-nums;
  color: var(--stu-muted, #6b7280);
}
.course-row.is-next .course-time { background: #e8f1ff; color: #0071e3; font-weight: 600; }
.course-main, .task-main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 2px; text-align: left; border: 0; background: none; padding: 0; cursor: pointer; }
.course-main b, .task-main b { font-size: 14.5px; font-weight: 650; color: var(--stu-ink, #111318); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.course-main em, .task-main em { font-style: normal; font-size: 12.5px; color: var(--stu-muted, #6b7280); }
.task-check {
  flex: 0 0 20px; width: 20px; height: 20px;
  border: 1.5px solid #d5d9df; border-radius: 50%;
  background: #fff; cursor: pointer; display: inline-flex; align-items: center; justify-content: center;
  color: #fff;
}
.task-check.is-on { background: var(--stu-success, #16a34a); border-color: var(--stu-success, #16a34a); }
.task-row.is-done .task-main b { color: var(--stu-subtle, #9aa0a6); text-decoration: line-through; }
/* AI 提醒横幅 */
.today-ai-banner {
  margin-bottom: 20px;
  background: linear-gradient(135deg, #f7f8ff 0%, #fbfbff 60%, #fff 100%);
  border-color: transparent;
  box-shadow: 0 1px 2px rgba(0, 0, 0, .03), 0 10px 30px rgba(0, 0, 0, .04);
}
.ai-banner-head {
  display: flex; align-items: center; justify-content: space-between; gap: 16px;
  margin-bottom: 16px;
}
.ai-banner-title { display: flex; align-items: center; gap: 12px; min-width: 0; }
.ai-banner-icon {
  width: 50px; height: 50px;
  flex-shrink: 0;
  display: grid; place-items: center;
  padding: 0;
  border: 0;
  border-radius: 14px;
  background: #eef5ff;
  overflow: hidden;
  cursor: pointer;
  transition: transform .22s cubic-bezier(.22, .61, .36, 1), background .22s ease, box-shadow .22s ease;
}
.ai-banner-icon img {
  width: 50px; height: 50px;
  display: block;
  object-fit: cover;
  object-position: 50% 16%;
  pointer-events: none;
  -webkit-user-drag: none;
  transition: transform .22s cubic-bezier(.22, .61, .36, 1);
}
.ai-banner-icon:hover {
  transform: translateY(-2px) rotate(-4deg) scale(1.06);
  background: #e2efff;
  box-shadow: 0 8px 20px rgba(0, 113, 227, .16);
}
.ai-banner-icon:hover img { transform: scale(1.06); }
.ai-banner-icon:active { transform: scale(.92); }
.ai-banner-title b { display: block; font-size: 15px; color: #111318; }
.ai-banner-title span { display: block; margin-top: 3px; font-size: 12.5px; color: #86909c; }
.ai-banner-link {
  flex-shrink: 0;
  height: 30px;
  padding: 0 12px;
  border: 1px solid #e1e4ea;
  border-radius: 999px;
  background: #fff;
  color: #0071e3;
  font-family: inherit; font-size: 11.5px; font-weight: 600;
  cursor: pointer;
}
.ai-banner-link:hover { border-color: #bfd8f7; background: #f7fbff; }
.ai-banner-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 12px; }
.ai-banner-item {
  display: flex;
  gap: 9px;
  padding: 12px 14px;
  border: 1px solid rgba(0, 0, 0, .04);
  border-radius: 12px;
  background: #fff;
}
.ai-banner-item > i {
  flex-shrink: 0;
  width: 7px; height: 7px;
  margin-top: 6px;
  border-radius: 50%;
  background: #0071e3;
}
.ai-banner-item b { font-size: 12px; color: #1d2129; }
.ai-banner-item p {
  margin: 4px 0 0;
  font-size: 11.5px; line-height: 1.55; color: #6b7280;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.ai-banner-empty { margin: 0; padding: 8px 0 2px; font-size: 12px; color: #9aa0a6; }
.ai-banner-body { min-width: 0; }
.ai-banner-acts { display: flex; align-items: center; flex-wrap: wrap; gap: 6px; margin-top: 8px; }
.ai-act-btn,
.ai-dismiss-btn {
  flex-shrink: 0;
  white-space: nowrap;
  height: 26px;
  padding: 0 9px;
  border-radius: 999px;
  font-size: 11.5px;
  font-weight: 600;
  cursor: pointer;
  transition: opacity .16s, border-color .16s, background .16s;
}
.ai-act-btn { border: none; background: linear-gradient(135deg, #5b8def, #7c6cf0); color: #fff; }
.ai-act-btn:hover { opacity: .9; }
.ai-act-btn:disabled,
.ai-dismiss-btn:disabled { opacity: .55; cursor: default; }
.ai-dismiss-btn { border: 1px solid #e3e8f0; background: #fff; color: #667085; }
.ai-dismiss-btn:hover { border-color: #c5cfdf; color: #475467; }

/* 心情记录 */
.mood-options { display: grid; grid-template-columns: repeat(5, minmax(0, 1fr)); gap: 8px; }
.mood-btn {
  display: flex; flex-direction: column; align-items: center; gap: 5px;
  padding: 12px 4px;
  border: 1px solid transparent;
  border-radius: 14px;
  background: #f5f5f7;
  cursor: pointer;
  transition: background .18s, border-color .18s;
}
.mood-btn:hover { background: #eef1f6; border-color: transparent; }
.mood-btn.is-on { background: #e8f1ff; border-color: transparent; }
.mood-btn:disabled { opacity: .6; cursor: default; }
.mood-emoji { font-size: 26px; line-height: 1; }
.mood-label { font-size: 12px; color: #6b7280; }
.mood-btn.is-on .mood-label { color: #0071e3; font-weight: 600; }
.mood-recent {
  display: flex; align-items: center; gap: 5px;
  margin-top: 12px;
  padding-top: 10px;
  border-top: 1px solid #f2f3f5;
}
.mood-day {
  width: 24px; height: 24px;
  display: grid; place-items: center;
  border-radius: 50%;
  background: #f7f8fa;
  font-size: 13px;
}
.mood-day.is-empty { color: #c9cdd4; font-size: 12px; background: #fafbfc; }
.mood-recent-label { margin-left: auto; font-size: 10px; color: #9aa0a6; }
.growth-score { display: flex; align-items: baseline; gap: 6px; }
.growth-num { font-size: 44px; line-height: 1; font-weight: 760; letter-spacing: -0.03em; color: var(--stu-ink, #111318); }
.growth-unit { font-size: 12px; color: var(--stu-muted, #6b7280); }
.growth-bar {
  height: 6px;
  margin-top: 14px;
  border-radius: 999px;
  background: #f1f3f8;
  overflow: hidden;
}
.growth-bar i {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: linear-gradient(90deg, #0071e3, #5ac8fa);
  transition: width .4s ease;
}
.growth-tags { display: flex; flex-wrap: wrap; gap: 6px; margin-top: 12px; }
.growth-meta { display: flex; justify-content: space-between; margin-top: 14px; padding-top: 10px; border-top: 1px solid #f1f2f4; font-size: 12.5px; color: var(--stu-subtle, #9aa0a6); }
.today-quiet { font-size: 12px; color: var(--stu-subtle, #9aa0a6); }
.quick-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 12px; }
.quick-item { display: flex; flex-direction: column; align-items: flex-start; gap: 9px; padding: 14px; border: 1px solid transparent; border-radius: 14px; background: #f5f5f7; cursor: pointer; transition: background .2s, border-color .2s; }
.quick-item:hover { background: #ececf0; border-color: transparent; }
.quick-icon { width: 34px; height: 34px; display: inline-flex; align-items: center; justify-content: center; border-radius: 10px; font-size: 13px; font-weight: 700; }
.quick-icon.is-blue { background: #e8f1ff; color: #0071e3; }
.quick-icon.is-neutral { background: #f2f2f4; color: #1d1d1f; }
.quick-icon.is-green { background: #e9f9ef; color: #34c759; }
.quick-icon.is-cyan { background: #e8f7fd; color: #32ade6; }
.quick-icon.is-red { background: #ffe9ee; color: #ff2d55; }
.quick-label { font-size: 12.5px; color: var(--stu-ink-2, #374151); }
.notice-title { flex: 1; min-width: 0; font-size: 13.5px; color: var(--stu-ink-2, #374151); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }


/* ===== 飞书式工作台：12 栏卡片网格 ===== */
.today-board {
  display: grid;
  grid-template-columns: repeat(12, minmax(0, 1fr));
  gap: 16px;
  align-items: stretch;
  --stu-card-pad: 16px;
}
.today-grid,
.today-main,
.today-side { display: contents; }
.today-board .today-main,
.today-board .today-side { --stu-card-pad: 16px; }

.today-overview {
  grid-column: span 4;
  margin-bottom: 0;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  /* 与右侧 AI 提醒等高：报告并入后右侧变高，这里拉伸填满行高，避免左侧下方留白 */
  align-self: stretch;
  grid-template-rows: repeat(2, minmax(0, 1fr));
  border-radius: 10px;
  border-color: var(--stu-border, #e9ebee);
  box-shadow: none;
}
.today-overview .ov-item { padding: 12px 14px; gap: 10px; }
.today-overview .ov-icon { width: 32px; height: 32px; border-radius: 9px; }
.today-overview .ov-icon .el-icon { font-size: 15px; }
.today-overview .ov-label { font-size: 11.5px; }
.today-overview .ov-value { font-size: 22px; }
.today-overview .ov-value em { font-size: 11px; }
.today-overview .ov-hint { font-size: 11px; }
.today-overview .ov-item:nth-child(3)::before { display: none; }
.today-overview .ov-item:nth-child(3),
.today-overview .ov-item:nth-child(4) { border-top: 1px solid #f1f2f5; }

.today-ai-banner {
  grid-column: span 8;
  margin-bottom: 0;
  border-radius: 10px;
  border-color: var(--stu-border, #e9ebee);
  box-shadow: none;
}
.today-ai-banner .ai-banner-head { margin-bottom: 10px; }
.today-ai-banner .ai-banner-icon { width: 38px; height: 38px; border-radius: 10px; }
.today-ai-banner .ai-banner-icon img { width: 38px; height: 38px; }
.today-ai-banner .ai-banner-title { gap: 9px; }
.today-ai-banner .ai-banner-title b { font-size: 13.5px; }
.today-ai-banner .ai-banner-title span { margin-top: 2px; font-size: 11px; }
.today-ai-banner .ai-banner-link { height: 26px; padding: 0 10px; font-size: 11px; }
.today-ai-banner .ai-banner-grid { gap: 8px; }
.today-ai-banner .ai-banner-item { padding: 8px 10px; gap: 7px; border-radius: 8px; }
.today-ai-banner .ai-banner-item b { font-size: 11.5px; }
.today-ai-banner .ai-banner-item p { margin-top: 3px; font-size: 11px; line-height: 1.45; }

.today-course-card,
.today-task-card,
.today-mood-card,
.today-growth-card,
.today-quick-card,
.today-notice-card { grid-column: span 4; }

.today-board :deep(.stu-card) {
  border-radius: 10px;
  border-color: var(--stu-border, #e9ebee);
  box-shadow: none;
}
.today-board :deep(.stu-sec-main h2) { font-size: 15px; }
.today-board :deep(.stu-sec-main p) { font-size: 11.5px; }
.today-link { font-size: 12px; }

.course-row,
.task-row,
.notice-row { padding: 9px 0; gap: 10px; }
.course-row.is-next { border-radius: 8px; padding-left: 8px; padding-right: 8px; margin: 0 -8px; }
.course-time { flex-basis: 86px; padding: 3px 6px; border-radius: 6px; font-size: 11px; }
.course-main b,
.task-main b { font-size: 13.5px; }
.course-main em,
.task-main em { font-size: 11.5px; }
.task-check { flex-basis: 18px; width: 18px; height: 18px; }

.mood-options { gap: 5px; }
.mood-btn { padding: 8px 3px; gap: 3px; border-radius: 9px; }
.mood-emoji { font-size: 22px; }
.mood-label { font-size: 11px; }
.mood-recent { margin-top: 8px; padding-top: 8px; }
.mood-day { width: 22px; height: 22px; font-size: 12px; }
.mood-recent-label { font-size: 11px; }

.growth-num { font-size: 32px; }
.growth-bar { margin-top: 10px; }
.growth-tags { margin-top: 8px; }
.growth-meta { margin-top: 10px; padding-top: 8px; font-size: 11.5px; }

.quick-grid { gap: 6px; }
.quick-item { padding: 8px; gap: 6px; border-radius: 8px; background: var(--stu-surface-soft, #fbfcfe); }
.quick-icon { width: 28px; height: 28px; border-radius: 8px; font-size: 12px; }
.quick-label { font-size: 11.5px; }
.notice-title { font-size: 12px; }

.today-hero { margin-bottom: 14px; padding: 2px 2px 12px; }
.today-hero h1 { margin: 10px 0 6px; font-size: 28px; }
.today-hero p { font-size: 13px; }
.today-chip { height: 28px; padding: 0 11px; font-size: 11.5px; }
.today-hero-cal { width: 280px; opacity: .85; }
.thc-day { height: 28px; }
.today-ticker { height: 48px; margin-bottom: 14px; padding: 0 14px; border-radius: 10px; }

/* 桌面改用整页等比缩放：1023 以下不再把主栅格折成一列 */
@media (max-width: 767px) {
  .stu-today { padding: 18px clamp(16px, 4vw, 24px) 80px; }
  .today-hero { flex-direction: column; align-items: flex-start; gap: 18px; min-height: 0; padding: 22px; }
  .today-hero h1 { font-size: 24px; }
  .today-hero-cal { display: none; }
  .today-ticker { padding: 0 12px; gap: 8px; }
  .ticker-meta { display: none; }
  .ai-banner-head { flex-wrap: wrap; }
  .ai-banner-grid { grid-template-columns: 1fr; }
  .ov-item { padding: 14px; }
  .quick-grid { grid-template-columns: repeat(3, minmax(0, 1fr)); }
}

@media (max-width: 1180px) {
  .today-board { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .today-overview,
  .today-ai-banner { grid-column: span 2; }
  .today-course-card,
  .today-task-card,
  .today-mood-card,
  .today-growth-card,
  .today-quick-card,
  .today-notice-card { grid-column: span 1; }
}
@media (max-width: 767px) {
  .today-board { grid-template-columns: minmax(0, 1fr); }
  .today-overview,
  .today-ai-banner,
  .today-course-card,
  .today-task-card,
  .today-mood-card,
  .today-growth-card,
  .today-quick-card,
  .today-notice-card { grid-column: span 1; }
}
/* ===== 飞书式紧凑收口 ===== */
.today-board { gap: 14px; --stu-card-pad: 14px; }
.today-board .today-main,
.today-board .today-side { --stu-card-pad: 14px; }
.today-hero { margin-bottom: 10px; padding: 0 2px 10px; }
.today-hero h1 { margin: 8px 0 4px; font-size: 26px; }
.today-hero p { font-size: 12.5px; }
.today-kicker { padding: 4px 10px; font-size: 11px; }
.today-chip { height: 26px; padding: 0 10px; font-size: 11px; }
.today-ticker { height: 44px; margin-bottom: 10px; padding: 0 12px; border-radius: 8px; }

.today-overview .ov-item { padding: 10px 12px; gap: 9px; }
.today-overview .ov-icon { width: 30px; height: 30px; border-radius: 8px; }
.today-overview .ov-label { font-size: 11px; }
.today-overview .ov-value { font-size: 21px; }
.today-overview .ov-hint { font-size: 11px; }

.today-ai-banner .ai-banner-head { margin-bottom: 8px; }
.today-ai-banner .ai-banner-icon { width: 34px; height: 34px; border-radius: 9px; }
.today-ai-banner .ai-banner-icon img { width: 34px; height: 34px; }
.today-ai-banner .ai-banner-title b { font-size: 13px; }
.today-ai-banner .ai-banner-title span { font-size: 11px; }
.today-ai-banner .ai-banner-item { padding: 7px 9px; }
.today-ai-banner .ai-banner-item p { font-size: 10.5px; }

.today-board :deep(.stu-sec-main h2) { font-size: 14px; }
.today-board :deep(.stu-sec-main p) { font-size: 11px; }
.today-board :deep(.stu-card) { border-radius: 9px; }

.course-row,
.task-row,
.notice-row { padding: 6px 0; }
.course-row.is-next { padding-left: 7px; padding-right: 7px; margin: 0 -7px; }
.course-time { flex-basis: 82px; font-size: 10.5px; }
.course-main b,
.task-main b { font-size: 13px; }
.course-main em,
.task-main em { font-size: 11px; }
.today-course-card :deep(.stu-empty) { padding: 26px 16px; }
.today-course-card :deep(.stu-empty-icon) { width: 34px; height: 34px; border-radius: 10px; font-size: 15px; }
.task-more {
  margin-top: 6px;
  padding-top: 7px;
  border-top: 1px solid #f1f2f4;
  border-left: 0;
  border-right: 0;
  border-bottom: 0;
  background: none;
  color: #0071e3;
  font-family: inherit;
  font-size: 11px;
  text-align: left;
  cursor: pointer;
}

.mood-options { gap: 4px; }
.mood-btn { padding: 6px 2px; gap: 2px; border-radius: 8px; }
.mood-emoji { font-size: 20px; }
.mood-label { font-size: 10.5px; }
.mood-recent { margin-top: 6px; padding-top: 6px; }
.mood-day { width: 20px; height: 20px; font-size: 11px; }

.growth-num { font-size: 30px; }
.growth-bar { margin-top: 8px; height: 5px; }
.growth-tags { margin-top: 6px; gap: 4px; }
.growth-meta { margin-top: 8px; padding-top: 6px; font-size: 11px; }
.quick-grid { gap: 5px; }
.quick-item { padding: 7px; gap: 5px; border-radius: 7px; }
.quick-icon { width: 26px; height: 26px; border-radius: 7px; font-size: 11px; }
.quick-label { font-size: 11px; }
.notice-title { font-size: 11.5px; }
.today-notice-card .notice-list { gap: 0; }


/* ===== 一屏收口 ===== */
.today-board { gap: 12px; --stu-card-pad: 12px; }
.today-board .today-main,
.today-board .today-side { --stu-card-pad: 12px; }
.today-hero { margin-bottom: 8px; padding: 0 2px 8px; }
.today-hero h1 { margin: 6px 0 3px; font-size: 24px; }
.today-hero p { font-size: 12px; }
.today-kicker { padding: 3px 9px; font-size: 10.5px; }
.today-chip { height: 24px; padding: 0 9px; font-size: 10.5px; }
.today-ticker { height: 40px; margin-bottom: 8px; }
.today-overview .ov-item { padding: 8px 10px; gap: 8px; }
.today-overview .ov-icon { width: 28px; height: 28px; }
.today-overview .ov-value { font-size: 20px; }
.today-ai-banner .ai-banner-head { margin-bottom: 6px; }
.today-ai-banner .ai-banner-icon { width: 32px; height: 32px; }
.today-ai-banner .ai-banner-icon img { width: 32px; height: 32px; }
.today-ai-banner .ai-banner-item { padding: 6px 8px; }
.today-board :deep(.stu-card) { border-radius: 9px; }
.course-row, .notice-row { padding: 5px 0; }
.task-row { padding: 4px 0; }
.course-main b, .task-main b { font-size: 12.5px; }
.course-main em, .task-main em { font-size: 10.5px; }
.growth-num { font-size: 28px; }
.growth-bar { margin-top: 6px; }
.growth-tags { margin-top: 5px; }
.growth-meta { margin-top: 6px; padding-top: 5px; }


/* ===== 最终一屏微调 ===== */
.today-hero { margin-bottom: 6px; padding-bottom: 6px; }
.today-ticker { height: 38px; margin-bottom: 6px; }
.today-overview .ov-item { padding: 7px 10px; }
.today-ai-banner .ai-banner-head { margin-bottom: 4px; }
.task-row { padding: 3px 0; }
.growth-num { font-size: 26px; }
.growth-tags { margin-top: 4px; }
.growth-meta { margin-top: 4px; }


/* ===== 抬头固定 + 日历缩小 ===== */
.today-hero {
  position: sticky;
  top: 0;
  z-index: 30;
  margin-bottom: 10px;
  padding: 8px 2px 10px;
  background: var(--stu-bg, #fff);
  border-bottom: 1px solid var(--stu-border, #e9ebee);
}
.today-hero-cal { width: 210px; right: 8px; opacity: .78; }
.thc-grid { gap: 4px; }
.thc-day { height: 22px; border-radius: 6px; }
@media (min-width: 768px) {
  .today-hero-copy { max-width: min(720px, calc(100% - 250px)); }
}


/* ===== 抬头吸顶补齐顶部留白 + 日历再缩小 ===== */
.stu-today { padding-top: 0; }
.today-hero { padding-top: 32px; }
.today-hero-cal { width: 180px; right: 10px; opacity: .7; }
.thc-grid { gap: 3px; }
.thc-day { height: 20px; border-radius: 5px; }
@media (min-width: 768px) {
  .today-hero-copy { max-width: min(720px, calc(100% - 220px)); }
}


/* ===== 抬头 + 资讯固定，资讯改为静态新闻列表 ===== */
.today-sticky-head {
  position: sticky;
  top: 0;
  z-index: 30;
  margin-bottom: 10px;
  background: var(--stu-bg, #fff);
  border-bottom: 1px solid var(--stu-border, #e9ebee);
}
.today-hero {
  position: relative;
  top: auto;
  z-index: auto;
  margin-bottom: 0;
  padding: 32px 2px 10px;
  background: transparent;
  border-bottom: 0;
}
.today-news {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 7px 2px 8px;
  border-top: 1px solid var(--stu-border, #e9ebee);
}
.today-news-badge {
  flex-shrink: 0;
  height: 22px;
  padding: 0 8px;
  border-radius: 6px;
  background: #eef5ff;
  color: #0071e3;
  font-size: 11px;
  font-weight: 600;
  line-height: 22px;
}
.today-news-list { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 2px; }
.today-news-item { display: flex; align-items: baseline; gap: 10px; min-width: 0; text-decoration: none; }
.today-news-title {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 12px;
  color: var(--stu-ink, #111318);
}
.today-news-item:hover .today-news-title { color: #0071e3; }
.today-news-meta { flex-shrink: 0; font-size: 10.5px; color: var(--stu-subtle, #9aa0a6); }


/* ===== 资讯播放条：横向滑动 ===== */
.today-news { height: 44px; padding: 0 2px; overflow: hidden; }
.today-news-viewport { flex: 1; min-width: 0; overflow: hidden; }
.today-news-track {
  display: flex;
  width: 100%;
  flex-wrap: nowrap;
  transition: transform .55s cubic-bezier(.22, .61, .36, 1);
  will-change: transform;
}
.today-news-slide {
  flex: 0 0 100%;
  min-width: 100%;
  display: flex;
  align-items: baseline;
  gap: 10px;
  text-decoration: none;
}
.today-news-dots { display: flex; align-items: center; gap: 4px; flex-shrink: 0; }
.today-news-dots button {
  width: 5px;
  height: 5px;
  padding: 0;
  border: 0;
  border-radius: 50%;
  background: #d5d9df;
  cursor: pointer;
  transition: width .2s ease, background .2s ease;
}
.today-news-dots button.is-on { width: 13px; border-radius: 3px; background: #0071e3; }


/* ===== 日历适度加大 ===== */
.today-hero-cal { width: 210px; right: 10px; opacity: .78; }
.thc-grid { gap: 4px; }
.thc-day { height: 22px; border-radius: 6px; }
@media (min-width: 768px) {
  .today-hero-copy { max-width: min(720px, calc(100% - 250px)); }
}


/* ===== 资讯跑马灯：连续横向滚动 ===== */
.today-news-track {
  display: flex;
  width: max-content;
  transition: none;
  animation: today-news-marquee 56s linear infinite;
  will-change: transform;
}
.today-news-item {
  flex: 0 0 auto;
  position: relative;
  display: flex;
  align-items: baseline;
  gap: 8px;
  padding-right: 30px;
  text-decoration: none;
}
.today-news-item .today-news-title {
  flex: none;
  overflow: visible;
  text-overflow: clip;
  white-space: nowrap;
}
.today-news-item::after {
  content: "";
  position: absolute;
  right: 12px;
  top: 50%;
  width: 4px;
  height: 4px;
  border-radius: 50%;
  background: #c9cdd4;
  transform: translateY(-50%);
}
.today-news:hover .today-news-track { animation-play-state: paused; }
@keyframes today-news-marquee {
  from { transform: translateX(0); }
  to { transform: translateX(-50%); }
}
@media (prefers-reduced-motion: reduce) {
  .today-news-track { animation: none; }
}


/* ===== 工作台卡片适度放大 ===== */
.today-board { gap: 14px; --stu-card-pad: 14px; }
.today-board .today-main,
.today-board .today-side { --stu-card-pad: 14px; }
.today-board :deep(.stu-sec-main h2) { font-size: 15px; }
.today-board :deep(.stu-sec-main p) { font-size: 12px; }

.today-overview .ov-item { padding: 10px 12px; gap: 10px; }
.today-overview .ov-icon { width: 32px; height: 32px; }
.today-overview .ov-label { font-size: 12px; }
.today-overview .ov-value { font-size: 22px; }
.today-overview .ov-hint { font-size: 12px; }

.today-ai-banner .ai-banner-icon { width: 36px; height: 36px; }
.today-ai-banner .ai-banner-icon img { width: 36px; height: 36px; }
.today-ai-banner .ai-banner-title b { font-size: 14px; }
.today-ai-banner .ai-banner-title span { font-size: 12px; }
.today-ai-banner .ai-banner-item { padding: 8px 10px; }
.today-ai-banner .ai-banner-item b { font-size: 12.5px; }
.today-ai-banner .ai-banner-item p { font-size: 11.5px; }

.course-row,
.notice-row { padding: 6px 0; }
.task-row { padding: 5px 0; }
.course-main b,
.task-main b { font-size: 13.5px; }
.course-main em,
.task-main em { font-size: 11.5px; }

.mood-btn { padding: 8px 2px; gap: 3px; }
.mood-emoji { font-size: 24px; }
.mood-label { font-size: 11.5px; }
.growth-num { font-size: 30px; }
.growth-unit { font-size: 12px; }
.growth-meta { font-size: 12px; }
.quick-item { padding: 10px; gap: 6px; }
.quick-icon { width: 30px; height: 30px; font-size: 12px; }
.quick-label { font-size: 12px; }
.notice-title { font-size: 12.5px; }


/* ===== 卡片按内容高度排列，避免页面放大后出现大块空白 ===== */
.today-board { align-items: start; }


/* 空态不再撑高卡片 */
.today-task-card :deep(.stu-empty) { padding: 26px 16px; }


/* ===== 按高度重排：高的卡同桌，减少留白 ===== */
.today-course-card { order: 1; }
.today-task-card { order: 2; }
.today-quick-card { order: 3; }
.today-growth-card { order: 4; }
.today-mood-card { order: 5; }
.today-notice-card { order: 6; }
@media (max-width: 1180px) {
  .today-mood-card { order: 3; }
  .today-growth-card { order: 4; }
  .today-quick-card { order: 5; }
  .today-notice-card { order: 6; }
}

/* ===== 情绪回收站入口 ===== */
.mood-shred-entry {
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
  margin-top: 12px;
  padding: 10px 12px;
  border: 1px dashed #d8dde4;
  border-radius: 12px;
  background: #fafbfc;
  color: var(--stu-ink-2, #374151);
  font-family: inherit;
  text-align: left;
  cursor: pointer;
  transition: border-color .16s, background .16s, transform .16s var(--stu-ease, ease);
}
.mood-shred-entry:hover { border-color: #b9c2d0; background: #f6f8fa; }
.mood-shred-entry:active { transform: scale(.985); }
.mood-shred-emoji { font-size: 18px; flex: none; }
.mood-shred-copy { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 1px; }
.mood-shred-copy b { font-size: 12.5px; font-weight: 600; color: var(--stu-ink, #111318); }
.mood-shred-copy i { font-style: normal; font-size: 11px; color: var(--stu-subtle, #9aa0a6); }
.mood-shred-arrow { color: var(--stu-subtle, #9aa0a6); font-size: 13px; }

/* ===== 苹果风指针交互（只给鼠标设备，触屏不启用） ===== */
.today-board .course-row,
.today-board .notice-row { cursor: pointer; border-radius: 10px; transition: background .16s; }
@media (hover: hover) and (pointer: fine) {
  .today-board .fx-tilt {
    transition: transform .22s var(--stu-ease, cubic-bezier(.2, .8, .2, 1)),
      box-shadow .22s var(--stu-ease, ease);
    transform-style: preserve-3d;
  }
  .today-board .fx-tilt.is-fx-hover {
    box-shadow: var(--stu-shadow-md, 0 8px 24px rgba(17, 19, 24, .06));
    z-index: 2;
  }
  .today-board .fx-glare { position: relative; }
  .today-board .fx-glare::after {
    content: '';
    position: absolute;
    inset: 0;
    z-index: 1;
    border-radius: inherit;
    pointer-events: none;
    background: radial-gradient(
      240px circle at var(--fx-x, 50%) var(--fx-y, 50%),
      rgba(255, 255, 255, .32),
      transparent 62%
    );
    opacity: 0;
    transition: opacity .2s ease;
  }
  .today-board .fx-glare.is-fx-hover::after { opacity: 1; }
  .today-board .course-row:hover,
  .today-board .notice-row:hover { background: #f7f8fa; }
}
html.dark .today-board .fx-glare::after {
  background: radial-gradient(
    240px circle at var(--fx-x, 50%) var(--fx-y, 50%),
    rgba(160, 180, 255, .16),
    transparent 64%
  );
}
html.dark .mood-shred-entry { background: #22272f; border-color: #2f3540; }
html.dark .mood-shred-entry:hover { background: #262b34; }
html.dark .mood-shred-copy b { color: var(--stu-ink, #e8eaee); }

/* ===== 暗色：工作台旧版硬编码浅色块适配 ===== */
html.dark .ai-banner-icon { background: var(--stu-primary-weak); }
html.dark .ai-banner-icon:hover { background: var(--stu-primary-weak); }
html.dark .ai-banner-link { background: var(--stu-surface-soft); border-color: var(--stu-border); color: var(--stu-primary); }
html.dark .ai-banner-link:hover { background: var(--stu-surface); border-color: var(--stu-primary); }
html.dark .ai-banner-item { background: var(--stu-surface-soft); border-color: var(--stu-border); }
html.dark .ai-banner-item b { color: var(--stu-ink); }
html.dark .ai-banner-item p { color: var(--stu-muted); }
html.dark .ai-dismiss-btn { background: var(--stu-surface); border-color: var(--stu-border); color: var(--stu-muted); }
html.dark .ai-dismiss-btn:hover { background: var(--stu-surface-soft); color: var(--stu-ink-2); border-color: var(--stu-border-strong); }

html.dark .mood-btn { background: var(--stu-surface-soft); }
html.dark .mood-btn:hover { background: var(--stu-surface); }
html.dark .mood-btn.is-on { background: var(--stu-primary-weak); }
html.dark .mood-label { color: var(--stu-muted); }
html.dark .mood-day { background: var(--stu-surface-soft); }
html.dark .mood-day.is-empty { background: var(--stu-surface-soft); color: var(--stu-subtle); }
html.dark .growth-bar { background: var(--stu-border); }
html.dark .quick-item { background: var(--stu-surface-soft); }
html.dark .quick-item:hover { background: var(--stu-surface); }
html.dark .quick-icon.is-blue { background: var(--stu-primary-weak); color: var(--stu-primary); }
html.dark .quick-icon.is-neutral { background: var(--stu-surface); color: var(--stu-ink-2); }
html.dark .quick-icon.is-green { background: var(--stu-success-weak); color: #4ade80; }
html.dark .quick-icon.is-cyan { background: rgba(50, 173, 230, .16); color: #6cc6ef; }
html.dark .quick-icon.is-red { background: var(--stu-danger-weak); color: #ff6b8a; }

html.dark .ach-item { background: var(--stu-surface-soft); border-color: var(--stu-border); }
html.dark .ach-item:hover { background: var(--stu-surface); border-color: var(--stu-border-strong); }
html.dark .ach-item.is-done { background: rgba(22, 163, 74, .14); border-color: rgba(22, 163, 74, .32); }
html.dark .ach-item-top b { color: var(--stu-ink-2); }
html.dark .ach-item-top em { color: var(--stu-subtle); }
html.dark .ach-item-bar { background: var(--stu-border); }
html.dark .ach-item-text { color: var(--stu-muted); }

html.dark .ach-status { background: var(--stu-warning-weak); }
html.dark .ach-status.is-achieved { background: var(--stu-success-weak); }
html.dark .ach-status.is-ongoing { background: var(--stu-primary-weak); }
html.dark .ach-sub { color: var(--stu-muted); }
html.dark .ach-streak { color: var(--stu-subtle); }
html.dark .ach-streak b { color: var(--stu-ink); }

/* 按压缩放 + 键盘焦点描边 */
.quick-item, .mood-btn, .task-check, .task-more, .today-link, .ai-banner-link {
  transition: transform .16s var(--stu-ease, ease), background .18s, color .18s, border-color .18s;
}
.quick-item:active, .mood-btn:active { transform: scale(.96); }
.task-check:active { transform: scale(.9); }
.today-link:active, .ai-banner-link:active, .task-more:active { transform: scale(.97); }
.today-board :is(button, a, [tabindex]):focus-visible {
  outline: 2px solid var(--stu-primary, #4d6bfe);
  outline-offset: 2px;
  border-radius: 8px;
}

/* ===== 吸顶紧凑态（滚动后）：抬头收成一行，资讯条压矮，别占半屏 ===== */
.today-hero { transition: padding .18s ease; }
.today-news { transition: height .18s ease; }
.today-hero-mini { display: none; }
.today-sticky-head.is-stuck .today-hero {
  padding: 9px 2px 7px;
}
.today-sticky-head.is-stuck .today-kicker,
.today-sticky-head.is-stuck .today-hero p,
.today-sticky-head.is-stuck .today-hero-chips,
.today-sticky-head.is-stuck .today-hero-cal { display: none; }
.today-sticky-head.is-stuck .today-hero-copy { max-width: 100%; flex: 1 1 auto; min-width: 0; }
.today-sticky-head.is-stuck .today-hero h1 {
  margin: 0;
  font-size: 19px;
  line-height: 1.25;
  font-weight: 700;
  letter-spacing: -.02em;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.today-sticky-head.is-stuck .today-hero-mini {
  display: inline-flex;
  align-items: center;
  flex: 0 0 auto;
  margin-left: 16px;
  font-size: 11.5px;
  letter-spacing: .04em;
  color: var(--stu-subtle, #9aa0a6);
}
.today-sticky-head.is-stuck .today-news { height: 32px; }
.today-sticky-head.is-stuck .today-news-badge { height: 20px; line-height: 20px; font-size: 10.5px; }

/* ===== 今日达标 + 工作流 ===== */
.today-achievement { grid-column: span 12; order: -1; padding: 18px 20px; margin-bottom: 0; }
.ach-skeleton { padding: 4px 0; }
.ach-head { display: flex; align-items: center; gap: 18px; flex-wrap: wrap; }
.ach-ring-wrap { position: relative; width: 84px; height: 84px; flex: 0 0 84px; }
.ach-ring { width: 84px; height: 84px; display: block; }
.ach-ring-track { fill: none; stroke: #eef0f3; stroke-width: 7; }
.ach-ring-value {
  fill: none;
  stroke: #0071e3;
  stroke-width: 7;
  stroke-linecap: round;
  transition: stroke-dasharray .5s cubic-bezier(.2, .8, .2, 1);
}
.ach-ring-wrap.is-achieved .ach-ring-value { stroke: #16a34a; }
.ach-ring-wrap.is-pending .ach-ring-value { stroke: #f59e0b; }
.ach-ring-copy {
  position: absolute;
  inset: 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  line-height: 1.1;
}
.ach-ring-copy b { font-size: 24px; font-weight: 760; letter-spacing: -.03em; color: #111318; }
.ach-ring-copy span { margin-top: 3px; font-size: 10px; color: #9aa0a6; }
.ach-main { flex: 1 1 200px; min-width: 180px; }
.ach-title-row { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; }
.ach-title-row h2 { margin: 0; font-size: 16px; font-weight: 700; color: #111318; letter-spacing: -.01em; }
.ach-status {
  display: inline-flex;
  align-items: center;
  height: 20px;
  padding: 0 8px;
  border-radius: 999px;
  font-size: 10.5px;
  font-weight: 650;
  background: #fff7e6;
  color: #b45309;
}
.ach-status.is-achieved { background: #e9f9ef; color: #15803d; }
.ach-status.is-ongoing { background: #e8f1ff; color: #0071e3; }
.ach-target { font-size: 11.5px; color: #9aa0a6; }
.ach-sub { margin: 6px 0 8px; font-size: 12.5px; line-height: 1.55; color: #5b6475; }
.ach-streak { display: inline-flex; align-items: baseline; gap: 4px; color: #8a919c; font-size: 11.5px; }
.ach-streak b { font-size: 19px; font-weight: 750; color: #111318; letter-spacing: -.02em; }
.ach-streak em { font-style: normal; font-size: 10.5px; }
.ach-items {
  flex: 1 1 430px;
  min-width: 0;
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 8px;
}
.ach-item {
  display: flex;
  flex-direction: column;
  gap: 5px;
  padding: 9px 10px;
  border: 1px solid #eef0f3;
  border-radius: 12px;
  background: #fafbfc;
  text-align: left;
  cursor: pointer;
  transition: border-color .16s, background .16s, box-shadow .16s, transform .16s;
}
.ach-item:hover { border-color: #cfe0fb; background: #fff; box-shadow: 0 4px 12px rgba(17, 19, 24, .05); transform: translateY(-1px); }
.ach-item.is-done { background: #f2faf5; border-color: #d5efdc; }
.ach-item-top { display: flex; align-items: center; justify-content: space-between; gap: 4px; }
.ach-item-top b { font-size: 11.5px; font-weight: 650; color: #374151; white-space: nowrap; }
.ach-item-top em { font-style: normal; font-size: 10px; color: #9aa3af; }
.ach-item.is-done .ach-item-top em { color: #15803d; }
.ach-item-bar { display: block; height: 4px; border-radius: 999px; background: #e8eaee; overflow: hidden; }
.ach-item-bar i { display: block; height: 100%; border-radius: inherit; background: #0071e3; transition: width .4s ease; }
.ach-item.is-done .ach-item-bar i { background: #16a34a; }
.ach-item-text { font-size: 10.5px; color: #667085; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.ach-workflow { margin-top: 14px; padding-top: 12px; border-top: 1px solid #f0f1f3; }
.ach-wf-head { display: flex; align-items: center; justify-content: space-between; font-size: 12px; }
.ach-wf-head span { font-weight: 650; color: #374151; }
.ach-wf-head em { font-style: normal; color: #9aa0a6; font-size: 11px; }
.ach-wf-steps { display: flex; align-items: center; margin-top: 10px; overflow-x: auto; scrollbar-width: none; }
.ach-wf-steps::-webkit-scrollbar { display: none; }
.ach-step {
  position: relative;
  flex: 1 0 132px;
  min-width: 132px;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 0 22px 0 0;
  border: 0;
  background: transparent;
  text-align: left;
  cursor: pointer;
}
.ach-step-dot {
  width: 22px;
  height: 22px;
  flex: 0 0 22px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: 50%;
  border: 1px solid #e5e7eb;
  background: #f5f5f7;
  color: #8a919c;
  font-size: 10.5px;
  font-weight: 700;
}
.ach-step.is-done .ach-step-dot { background: #16a34a; border-color: #16a34a; color: #fff; }
.ach-step.is-current .ach-step-dot { background: #e8f1ff; border-color: #9cc4fa; color: #0071e3; box-shadow: 0 0 0 3px rgba(0, 113, 227, .10); }
.ach-step-copy { display: flex; flex-direction: column; gap: 1px; min-width: 0; }
.ach-step-copy b { font-size: 12px; font-weight: 600; color: #4b5563; white-space: nowrap; }
.ach-step-copy em { font-style: normal; font-size: 10px; color: #9aa3af; }
.ach-step.is-done .ach-step-copy b { color: #15803d; }
.ach-step.is-done .ach-step-copy em { color: #46a35f; }
.ach-step-line {
  position: absolute;
  right: 4px;
  top: 50%;
  width: 14px;
  height: 2px;
  margin-top: -1px;
  border-radius: 2px;
  background: #e5e7eb;
}
.ach-step-line.is-done { background: #a9dfb8; }
.ach-wf-hint { margin: 10px 0 0; font-size: 11.5px; line-height: 1.5; color: #8a919c; }
@media (max-width: 1180px) {
  .ach-items { grid-template-columns: repeat(3, minmax(0, 1fr)); flex-basis: 100%; }
  .today-achievement { grid-column: span 2; }
}
@media (max-width: 767px) {
  .today-achievement { grid-column: span 1; }
  .ach-items { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}

/* ===== 工作台布局（KPI 横条 + 多列网格 + 工作流步骤条） ===== */
.wb-page {
  height: 100%;
  overflow-y: auto;
  box-sizing: border-box;
  background: transparent;
  overscroll-behavior-y: contain;
  scrollbar-width: none;
}
.wb-page::-webkit-scrollbar { display: none; }

/* 抬头 */
.wb-hero {
  position: sticky;
  top: 0;
  z-index: 30;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 20px;
  padding: 14px 4px 12px;
  margin-bottom: 14px;
  background: transparent;
  border: 0;
  border-radius: 0;
}
.wb-hero-main {
  flex: 1 1 auto;
  min-width: 0;
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px 16px;
}
.wb-kicker {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  font-size: 11px;
  font-weight: 700;
  letter-spacing: .06em;
  color: var(--stu-muted);
}
.wb-kicker i {
  width: 6px; height: 6px;
  border-radius: 50%;
  background: var(--stu-primary);
  box-shadow: 0 0 0 3px var(--stu-primary-weak);
}
.wb-hero-title {
  margin: 0;
  font-size: 20px;
  line-height: 1.2;
  font-weight: 760;
  letter-spacing: -.02em;
  color: var(--stu-ink);
}
.wb-hero-title em {
  font-style: normal;
  background: linear-gradient(120deg, var(--stu-primary) 10%, var(--stu-accent) 90%);
  -webkit-background-clip: text;
  background-clip: text;
  -webkit-text-fill-color: transparent;
}

/* 吸顶紧凑态：滚出首屏后背景铺满遮盖下方滚动内容 */
.wb-hero.is-stuck {
  background: var(--stu-bg);
  padding: 10px 4px;
  margin-bottom: 12px;
  box-shadow: 0 1px 0 var(--stu-border);
}
.wb-hero.is-stuck .wb-hero-title { margin: 2px 0 0; font-size: 17px; }

/* 资讯跑马灯 */
.wb-news {
  display: flex;
  align-items: center;
  gap: 10px;
  height: 34px;
  padding: 0 12px;
  margin-bottom: 12px;
  background: var(--stu-surface);
  border: 1px solid var(--stu-border);
  border-radius: var(--stu-radius-md, 10px);
}
.wb-news-badge {
  flex-shrink: 0;
  height: 20px;
  padding: 0 8px;
  border-radius: 6px;
  background: var(--stu-primary-weak);
  color: var(--stu-primary);
  font-size: 11px;
  font-weight: 700;
  line-height: 20px;
}
.wb-news-viewport { flex: 1; min-width: 0; overflow: hidden; }
.wb-news-track {
  display: flex;
  flex-wrap: nowrap;
  gap: 20px;
  width: max-content;
  animation: today-news-marquee 56s linear infinite;
  will-change: transform;
}
.wb-news:hover .wb-news-track { animation-play-state: paused; }
.wb-news-item {
  display: flex;
  align-items: center;
  gap: 8px;
  flex: 0 0 auto;
  color: var(--stu-ink);
  text-decoration: none;
}
.wb-news-title {
  flex: 0 0 auto;
  white-space: nowrap;
  font-size: 12px;
  font-weight: 600;
}
.wb-news-meta { flex-shrink: 0; font-size: 11px; color: var(--stu-subtle); white-space: nowrap; }
@media (prefers-reduced-motion: reduce) {
  .wb-news-track { animation: none; }
}

/* KPI 横条 */
.wb-kpis {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 16px;
  margin-bottom: 16px;
}
.wb-kpi {
  display: flex;
  gap: 12px;
  padding: 15px 16px;
  background: var(--stu-surface);
  border: 1px solid var(--stu-border);
  border-radius: var(--stu-radius-card, 16px);
}
.wb-kpi.is-clickable {
  cursor: pointer;
  transition: border-color .16s, box-shadow .16s, transform .16s;
}
.wb-kpi.is-clickable:hover {
  border-color: var(--stu-primary);
  box-shadow: 0 6px 18px rgba(0, 0, 0, .06);
}
.wb-kpi-icon {
  width: 34px; height: 34px;
  flex-shrink: 0;
  display: grid;
  place-items: center;
  border-radius: 10px;
}
.wb-kpi-icon.is-blue { background: var(--stu-primary-weak); color: var(--stu-primary); }
.wb-kpi-icon.is-green { background: var(--stu-success-weak); color: var(--stu-success); }
.wb-kpi-icon.is-amber { background: var(--stu-warning-weak); color: var(--stu-warning); }
.wb-kpi-icon.is-purple { background: var(--stu-accent, #7c5cff); color: #fff; }
.wb-kpi-copy { display: flex; flex-direction: column; gap: 4px; min-width: 0; }
.wb-kpi-label { font-size: 12.5px; color: var(--stu-muted); }
.wb-kpi-value {
  font-size: 22px;
  line-height: 1.1;
  font-weight: 720;
  letter-spacing: -.02em;
  color: var(--stu-ink);
}
.wb-kpi-value em { margin-left: 2px; font-style: normal; font-size: 12px; font-weight: 600; color: var(--stu-muted); }
.wb-kpi-hint {
  font-size: 11.5px;
  color: var(--stu-subtle);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

/* KPI 详情弹窗 */
.kpi-dialog-list { display: flex; flex-direction: column; gap: 10px; }
.kpi-row {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 12px 14px;
  border: 1px solid var(--stu-border);
  border-radius: 12px;
  background: var(--stu-surface-soft, #f2f3f5);
}
.kpi-row-time {
  flex-shrink: 0;
  width: 96px;
  font-size: 11.5px;
  font-weight: 600;
  color: var(--stu-primary);
}
.kpi-row-main { flex: 1 1 auto; min-width: 0; display: flex; flex-direction: column; gap: 2px; }
.kpi-row-main b { font-size: 13.5px; color: var(--stu-ink); }
.kpi-row-main em { font-style: normal; font-size: 11.5px; color: var(--stu-muted); }
.kpi-stats { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 12px; }
.kpi-stat {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 6px;
  padding: 18px 10px;
  border: 1px solid var(--stu-border);
  border-radius: 12px;
  background: var(--stu-surface-soft, #f2f3f5);
}
.kpi-stat b { font-size: 24px; font-weight: 720; letter-spacing: -.02em; color: var(--stu-ink); }
.kpi-stat b em { margin-left: 2px; font-style: normal; font-size: 12px; font-weight: 600; color: var(--stu-muted); }
.kpi-stat span { font-size: 12px; color: var(--stu-muted); }

/* 工作流步骤条 */
.wb-flow { padding: 20px; }
.wb-flow-head { display: flex; align-items: center; justify-content: space-between; margin-bottom: 18px; }
.wb-flow-title { font-size: 15px; font-weight: 680; color: var(--stu-ink); }
.wb-flow-count { font-style: normal; font-size: 12.5px; color: var(--stu-muted); }
.wb-flow-steps { display: flex; align-items: flex-start; }
.wb-step {
  position: relative;
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
  background: none;
  border: 0;
  cursor: pointer;
  padding: 0;
}
.wb-step-dot {
  width: 32px; height: 32px;
  display: grid;
  place-items: center;
  border-radius: 50%;
  background: var(--stu-surface-soft);
  border: 1px solid var(--stu-border-strong);
  color: var(--stu-muted);
  font-size: 13px;
  font-weight: 700;
}
.wb-step.is-done .wb-step-dot { background: var(--stu-success); border-color: var(--stu-success); color: #fff; }
.wb-step.is-current .wb-step-dot { background: var(--stu-primary); border-color: var(--stu-primary); color: #fff; }
.wb-step-copy { display: flex; flex-direction: column; align-items: center; gap: 2px; text-align: center; }
.wb-step-copy b { font-size: 13px; font-weight: 600; color: var(--stu-ink); white-space: nowrap; }
.wb-step-copy em { font-style: normal; font-size: 11px; color: var(--stu-subtle); }
.wb-step-line {
  position: absolute;
  top: 16px;
  left: calc(50% + 20px);
  width: calc(100% - 40px);
  height: 2px;
  background: var(--stu-border);
}
.wb-step-line.is-done { background: var(--stu-success); }
.wb-flow-hint { margin: 16px 0 0; font-size: 12.5px; color: var(--stu-muted); }

/* 卡片右上角跳转链接按钮 */
.wb-link {
  flex-shrink: 0;
  border: 0;
  background: none;
  padding: 5px 9px;
  border-radius: 8px;
  color: var(--stu-primary);
  font-family: inherit;
  font-size: 12.5px;
  font-weight: 600;
  white-space: nowrap;
  cursor: pointer;
  transition: background .16s, color .16s;
}
.wb-link:hover { background: var(--stu-primary-weak); }

/* 主体双栏：左主列 + 右窄栏 */
.wb-body {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 340px;
  gap: 16px;
  align-items: start;
}
.wb-main { display: flex; flex-direction: column; gap: 16px; min-width: 0; }
.wb-side { display: flex; flex-direction: column; gap: 16px; min-width: 0; }

/* 补回：AI 横幅内部尺寸（旧父类前缀规则在新结构下失效） */
.wb-ai .ai-banner-head { margin-bottom: 10px; }
.wb-ai .ai-banner-icon { width: 38px; height: 38px; border-radius: 10px; }
.wb-ai .ai-banner-icon img { width: 38px; height: 38px; }
.wb-ai .ai-banner-title { gap: 9px; }
.wb-ai .ai-banner-title b { font-size: 13.5px; }
.wb-ai .ai-banner-title span { margin-top: 2px; font-size: 11px; }
.wb-ai .ai-banner-link { height: 26px; padding: 0 10px; font-size: 11px; }
.wb-ai .ai-banner-grid { gap: 8px; }
.wb-ai .ai-banner-item { padding: 8px 10px; gap: 7px; border-radius: 8px; }
.wb-ai .ai-banner-item b { font-size: 11.5px; }
.wb-ai .ai-banner-item p { margin-top: 3px; font-size: 11px; line-height: 1.45; }

.wb-skeleton { padding: 4px 0; }
.wb-quiet { font-size: 11.5px; color: var(--stu-subtle); }

@media (max-width: 1100px) {
  .wb-kpis { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .wb-body { grid-template-columns: minmax(0, 1fr); }
}
@media (max-width: 768px) {
  .wb-kpis { grid-template-columns: 1fr; }
}

</style>
