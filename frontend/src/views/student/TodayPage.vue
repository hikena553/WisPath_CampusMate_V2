<template>
  <div class="stu-today stu-page">
    <header class="today-hero">
      <div class="today-hero-copy">
        <span class="today-kicker">TODAY · {{ dateLabel }}</span>
        <h1>{{ greeting }}，{{ auth.userName || '同学' }}</h1>
        <p>今天有 {{ todayCourses.length }} 节课、{{ openTasks.length }} 项待办；把注意力放在下一件小事上。</p>
      </div>
      <div class="today-hero-actions">
        <button type="button" class="today-icon-btn" title="通知中心" @click="go('/student/notifications')">
          <el-icon :size="18"><Bell /></el-icon>
          <span v-if="noticeUnread" class="today-dot">{{ noticeUnread > 99 ? '99+' : noticeUnread }}</span>
        </button>
        <StuButton variant="ghost" @click="shareToday">分享今日</StuButton>
        <StuButton variant="primary" @click="go('/student/ai')">问 AI 导师</StuButton>
      </div>
    </header>

    <div class="today-stats">
      <StuStat label="今日课程" :value="todayCourses.length" unit="节" :hint="nextCourseText" tone="primary" />
      <StuStat label="待办任务" :value="openTasks.length" unit="项" :hint="todayDone ? `已完成 ${todayDone} 项` : '今天还没有完成记录'" />
      <StuStat label="连续打卡" :value="streak.current" unit="天" :hint="streak.longest ? `最长 ${streak.longest} 天` : '从今天开始积累'" tone="success" />
      <StuStat label="成长值" :value="growth?.total_score ?? 0" :hint="growth?.total_records ? `${growth.total_records} 条成长记录` : '记录第一条成长'" tone="warning" />
    </div>

    <div class="today-grid">
      <div class="today-main">
        <StuCard>
          <StuSectionHeader title="今天的课" :subtitle="nextCourseText">
            <template #actions>
              <button type="button" class="today-link" @click="go('/student/schedule')">完整课表 →</button>
            </template>
          </StuSectionHeader>
          <div v-if="loading" class="today-skeleton"><StuSkeleton :rows="2" :height="56" /></div>
          <div v-else-if="todayCourses.length" class="course-list">
            <div v-for="c in todayCourses" :key="c.id" class="course-row" :class="{ 'is-next': c.id === nextCourse?.id }">
              <span class="course-time">{{ periodRange(c) }}</span>
              <span class="course-main">
                <b>{{ c.name }}</b>
                <em>{{ c.teacher || '待定' }} · {{ c.location || '地点待定' }}</em>
              </span>
              <StuChip v-if="c.id === nextCourse?.id" tone="primary">下一节</StuChip>
            </div>
          </div>
          <StuEmpty v-else title="今天没有课" description="留一点时间给自习、运动或休息。" />
        </StuCard>

        <StuCard>
          <StuSectionHeader title="今天要做" :subtitle="openTasks.length ? `${openTasks.length} 项待办` : '今天的任务已经清空'">
            <template #actions>
              <button type="button" class="today-link" @click="go('/student/plan')">学习计划 →</button>
            </template>
          </StuSectionHeader>
          <div v-if="loading" class="today-skeleton"><StuSkeleton :rows="3" :height="48" /></div>
          <div v-else-if="todayTasks.length" class="task-list">
            <div v-for="t in todayTasks" :key="`${t.plan_id}-${t.task_id ?? t.title}`" class="task-row" :class="{ 'is-done': t.checked_today }">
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
          </div>
          <StuEmpty v-else title="今天没有待办" description="去学习计划里安排一件小事吧。">
            <template #action><StuButton variant="soft" size="sm" @click="go('/student/plan')">去安排</StuButton></template>
          </StuEmpty>
        </StuCard>

        <StuCard>
          <StuSectionHeader title="AI 提醒" subtitle="来自你的学习、成长与课程数据">
            <template #actions>
              <button type="button" class="today-link" @click="go('/student/ai')">和导师聊聊 →</button>
            </template>
          </StuSectionHeader>
          <div v-if="actions.length" class="ai-list">
            <div v-for="a in actions.slice(0, 3)" :key="a.title + a.content" class="ai-row">
              <span class="ai-dot" />
              <div class="ai-copy">
                <b>{{ a.title }}</b>
                <p>{{ a.content }}</p>
              </div>
            </div>
          </div>
          <StuEmpty v-else title="暂时没有新的提醒" description="保持节奏，AI 会在需要时提醒你。" />
        </StuCard>
      </div>

      <aside class="today-side">
        <StuCard>
          <StuSectionHeader title="成长速览" subtitle="你的成长档案正在积累">
            <template #actions>
              <button type="button" class="today-link" @click="go('/student/growth')">查看 →</button>
            </template>
          </StuSectionHeader>
          <div class="growth-score">
            <span class="growth-num">{{ growth?.total_score ?? 0 }}</span>
            <span class="growth-unit">成长值</span>
          </div>
          <div class="growth-tags">
            <StuChip v-for="s in (growth?.skills || []).slice(0, 4)" :key="s" tone="neutral">{{ s }}</StuChip>
            <span v-if="!(growth?.skills || []).length" class="today-quiet">还没有技能标签，记录一条成长即可生成</span>
          </div>
          <div class="growth-meta">
            <span>{{ growth?.total_records ?? 0 }} 条记录</span>
            <span>{{ growth?.total_skills ?? 0 }} 个技能</span>
          </div>
        </StuCard>

        <StuCard>
          <StuSectionHeader title="本周学习" :subtitle="`${weekly?.start || ''} ~ ${weekly?.end || ''}`">
            <template #actions>
              <button type="button" class="today-link" @click="go('/student/plan')">计划 →</button>
            </template>
          </StuSectionHeader>
          <div class="weekly-stats">
            <span><b>{{ weekly?.checkin_count ?? 0 }}</b><em>打卡</em></span>
            <span><b>{{ weekly?.minutes ?? 0 }}</b><em>分钟</em></span>
            <span><b>{{ weekly?.active_days ?? 0 }}</b><em>活跃天</em></span>
          </div>
          <div class="weekly-bars">
            <div v-for="d in weekly?.by_day || []" :key="d.date" class="weekly-bar">
              <i :style="{ height: `${barHeight(d.minutes)}%` }" />
              <span>{{ d.date.slice(8) }}</span>
            </div>
          </div>
        </StuCard>

        <StuCard>
          <StuSectionHeader title="快捷入口" subtitle="六个常用模块" />
          <div class="quick-grid">
            <button v-for="q in quickLinks" :key="q.path" type="button" class="quick-item" @click="go(q.path)">
              <span class="quick-icon" :style="{ background: q.tint, color: q.color }">{{ q.glyph }}</span>
              <span class="quick-label">{{ q.label }}</span>
            </button>
          </div>
        </StuCard>

        <StuCard>
          <StuSectionHeader title="校园公告" subtitle="最近发布">
            <template #actions>
              <button type="button" class="today-link" @click="go('/student/campus')">更多 →</button>
            </template>
          </StuSectionHeader>
          <div v-if="announcements.length" class="notice-list">
            <div v-for="a in announcements.slice(0, 3)" :key="a.id" class="notice-row">
              <StuChip :tone="a.urgency === 'urgent' ? 'danger' : a.urgency === 'important' ? 'warning' : 'neutral'">
                {{ a.urgency === 'urgent' ? '紧急' : a.urgency === 'important' ? '重要' : '公告' }}
              </StuChip>
              <span class="notice-title">{{ a.title }}</span>
            </div>
          </div>
          <StuEmpty v-else title="暂无新公告" />
        </StuCard>
      </aside>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { Bell, Select } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import StuCard from '@/components/student/ui/StuCard.vue'
import StuSectionHeader from '@/components/student/ui/StuSectionHeader.vue'
import StuButton from '@/components/student/ui/StuButton.vue'
import StuEmpty from '@/components/student/ui/StuEmpty.vue'
import StuStat from '@/components/student/ui/StuStat.vue'
import StuChip from '@/components/student/ui/StuChip.vue'
import StuSkeleton from '@/components/student/ui/StuSkeleton.vue'
import { useAuthStore } from '@/stores/auth'
import { getCourses } from '@/api/academic'
import { getToday, getStreak, getWeeklyReport, createCheckin, deleteCheckin, type TodayTask, type WeeklyReport } from '@/api/plan'
import { getGrowthProfile, type GrowthProfile } from '@/api/growth'
import { fetchProactiveActions, type ProactiveAction } from '@/api/agent'
import { getNotificationCount } from '@/api/notification'
import { getStudentAnnouncements, type AnnouncementItem } from '@/api/announcement'
import { createPost } from '@/api/community'
import type { Course } from '@/types'

const router = useRouter()
const auth = useAuthStore()
const loading = ref(true)
const courses = ref<Course[]>([])
const todayTasks = ref<TodayTask[]>([])
const growth = ref<GrowthProfile | null>(null)
const actions = ref<ProactiveAction[]>([])
const announcements = ref<AnnouncementItem[]>([])
const noticeUnread = ref(0)
const streak = ref({ current: 0, longest: 0 })
const weekly = ref<WeeklyReport | null>(null)
const weeklyMax = computed(() => Math.max(1, ...(weekly.value?.by_day || []).map((d) => d.minutes)))
const taskBusy = ref('')

const WEEK = ['周日', '周一', '周二', '周三', '周四', '周五', '周六']
const PERIOD_START = ['08:30', '09:20', '10:25', '11:15', '14:10', '15:00', '16:05', '16:55', '18:30', '19:20', '20:10', '21:00']
const PERIOD_END = ['09:10', '10:00', '11:05', '11:55', '14:50', '15:40', '16:45', '17:35', '19:10', '20:00', '20:50', '21:40']

const now = new Date()
const dateLabel = `${now.getMonth() + 1}月${now.getDate()}日 ${WEEK[now.getDay()]}`
const greeting = computed(() => {
  const h = now.getHours()
  if (h < 6) return '凌晨好'
  if (h < 12) return '早上好'
  if (h < 14) return '中午好'
  if (h < 18) return '下午好'
  return '晚上好'
})

const todayCourses = computed(() => {
  const weekday = now.getDay() === 0 ? 7 : now.getDay()
  return courses.value
    .filter((c) => c.day_of_week === weekday)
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
  { label: '成长档案', path: '/student/growth', glyph: '成', tint: '#eef2ff', color: '#4d6bfe' },
  { label: 'AI 导师', path: '/student/ai', glyph: 'AI', tint: '#f3efff', color: '#7c5cff' },
  { label: '学习计划', path: '/student/plan', glyph: '计', tint: '#ecfdf3', color: '#16a34a' },
  { label: '学习资源', path: '/student/resources', glyph: '资', tint: '#fffaeb', color: '#d97706' },
  { label: '学习圈子', path: '/student/circles', glyph: '圈', tint: '#ecfeff', color: '#0891b2' },
  { label: '问卷评价', path: '/student/surveys', glyph: '卷', tint: '#fef3f2', color: '#dc2626' },
]

function periodRange(c: Course) {
  return `${PERIOD_START[c.start_period - 1] || ''}-${PERIOD_END[c.end_period - 1] || ''}`
}
function barHeight(minutes: number) {
  return Math.max(6, Math.round((minutes / weeklyMax.value) * 100))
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

async function shareToday() {
  const finished = todayDone.value
  const total = todayTasks.value.length
  const draft = finished
    ? `今天完成了 ${finished}/${total} 项学习任务，继续保持节奏。`
    : `今天安排了 ${total} 项学习任务，准备开始。`
  try {
    const { value } = await ElMessageBox.prompt('写一句今天的收获或计划，分享到学习社区：', '分享今日打卡', {
      inputValue: draft,
      inputType: 'textarea',
      confirmButtonText: '分享',
      cancelButtonText: '取消',
      inputValidator: (v) => (v && v.trim() ? true : '写一点内容再分享吧'),
    })
    if (!value?.trim()) return
    await createPost({ category: '分享', title: '今日学习打卡', content: value.trim() })
    ElMessage.success('已分享到社区')
  } catch {
    /* 用户取消 */
  }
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
  }
}

async function load() {
  loading.value = true
  // 通知计数单独异步：它可能比首屏数据慢，不能拖住课程/任务/成长整页渲染
  void getNotificationCount().then((n) => { noticeUnread.value = n.unread || 0 }).catch(() => {})
  const [c, t, g, a, ann, s, w] = await Promise.allSettled([
    getCourses(),
    getToday(),
    getGrowthProfile(),
    fetchProactiveActions(),
    getStudentAnnouncements(),
    getStreak(),
    getWeeklyReport(),
  ])
  if (c.status === 'fulfilled') courses.value = c.value
  if (t.status === 'fulfilled') todayTasks.value = t.value
  if (g.status === 'fulfilled') growth.value = g.value
  if (a.status === 'fulfilled') actions.value = a.value.filter((x) => x.target_role === 'student')
  if (ann.status === 'fulfilled') announcements.value = ann.value
  if (s.status === 'fulfilled') streak.value = { current: s.value.current || 0, longest: s.value.longest || 0 }
  if (w.status === 'fulfilled') weekly.value = w.value
  loading.value = false
}

onMounted(load)
</script>

<style scoped>
.stu-today { padding-top: 28px; }
.today-hero {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 18px;
  margin-bottom: 20px;
}
.today-kicker {
  display: inline-block;
  margin-bottom: 8px;
  font-size: 11px;
  font-weight: 700;
  letter-spacing: .12em;
  color: var(--stu-primary, #4d6bfe);
}
.today-hero h1 {
  margin: 0;
  font-size: 30px;
  line-height: 1.2;
  font-weight: 740;
  letter-spacing: -0.025em;
  color: var(--stu-ink, #111318);
}
.today-hero p { margin: 8px 0 0; font-size: 13.5px; color: var(--stu-muted, #6b7280); }
.today-hero-actions { display: flex; align-items: center; gap: 10px; }
.today-icon-btn {
  position: relative;
  width: 38px; height: 38px;
  display: inline-flex; align-items: center; justify-content: center;
  border: 1px solid var(--stu-border, #e9ebee);
  border-radius: 50%;
  background: var(--stu-surface, #fff);
  color: var(--stu-ink-2, #374151);
  cursor: pointer;
}
.today-dot {
  position: absolute; top: -3px; right: -6px;
  min-width: 17px; height: 17px; padding: 0 4px;
  border-radius: 999px; background: #ef4444; color: #fff;
  font-size: 10px; line-height: 17px; font-weight: 700; text-align: center;
}
.today-stats { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 12px; margin-bottom: 18px; }
.today-grid { display: grid; grid-template-columns: minmax(0, 1.55fr) minmax(300px, .9fr); gap: 16px; align-items: start; }
.today-main, .today-side { display: flex; flex-direction: column; gap: 16px; }
.today-link { border: 0; background: none; color: var(--stu-primary, #4d6bfe); font-size: 12px; cursor: pointer; white-space: nowrap; }
.today-skeleton { padding: 4px 0; }
.course-list, .task-list, .ai-list, .notice-list { display: flex; flex-direction: column; }
.course-row, .task-row, .ai-row, .notice-row { display: flex; align-items: center; gap: 12px; padding: 11px 0; border-top: 1px solid #f1f2f4; }
.course-row:first-child, .task-row:first-child, .ai-row:first-child, .notice-row:first-child { border-top: 0; }
.course-row.is-next { background: linear-gradient(90deg, var(--stu-primary-weak, #eef2ff), transparent 75%); border-radius: 10px; padding-left: 10px; padding-right: 10px; margin: 0 -10px; }
.course-time { flex: 0 0 96px; font-size: 11.5px; font-variant-numeric: tabular-nums; color: var(--stu-muted, #6b7280); }
.course-main, .task-main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 2px; text-align: left; border: 0; background: none; padding: 0; cursor: pointer; }
.course-main b, .task-main b { font-size: 13.5px; font-weight: 650; color: var(--stu-ink, #111318); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.course-main em, .task-main em { font-style: normal; font-size: 11.5px; color: var(--stu-muted, #6b7280); }
.task-check {
  flex: 0 0 20px; width: 20px; height: 20px;
  border: 1.5px solid #d5d9df; border-radius: 50%;
  background: #fff; cursor: pointer; display: inline-flex; align-items: center; justify-content: center;
  color: #fff;
}
.task-check.is-on { background: var(--stu-success, #16a34a); border-color: var(--stu-success, #16a34a); }
.task-row.is-done .task-main b { color: var(--stu-subtle, #9aa0a6); text-decoration: line-through; }
.ai-row { align-items: flex-start; }
.ai-dot { flex: 0 0 7px; width: 7px; height: 7px; margin-top: 7px; border-radius: 50%; background: var(--stu-accent, #7c5cff); }
.ai-copy { flex: 1; min-width: 0; }
.ai-copy b { font-size: 13px; color: var(--stu-ink, #111318); }
.ai-copy p { margin: 3px 0 0; font-size: 12px; line-height: 1.55; color: var(--stu-muted, #6b7280); }
.growth-score { display: flex; align-items: baseline; gap: 6px; }
.growth-num { font-size: 40px; line-height: 1; font-weight: 760; letter-spacing: -0.03em; color: var(--stu-ink, #111318); }
.growth-unit { font-size: 12px; color: var(--stu-muted, #6b7280); }
.growth-tags { display: flex; flex-wrap: wrap; gap: 6px; margin-top: 12px; }
.growth-meta { display: flex; justify-content: space-between; margin-top: 14px; padding-top: 10px; border-top: 1px solid #f1f2f4; font-size: 11.5px; color: var(--stu-subtle, #9aa0a6); }
.today-quiet { font-size: 12px; color: var(--stu-subtle, #9aa0a6); }
.weekly-stats { display: flex; gap: 18px; margin-bottom: 12px; }
.weekly-stats span { display: flex; flex-direction: column; gap: 2px; }
.weekly-stats b { font-size: 20px; color: var(--stu-ink, #111318); line-height: 1; }
.weekly-stats em { font-style: normal; font-size: 11px; color: var(--stu-subtle, #9aa0a6); }
.weekly-bars { display: flex; align-items: flex-end; gap: 8px; height: 64px; padding-top: 4px; }
.weekly-bar { flex: 1; height: 100%; display: flex; flex-direction: column; justify-content: flex-end; align-items: center; gap: 4px; }
.weekly-bar i { display: block; width: 100%; max-width: 26px; border-radius: 5px 5px 2px 2px; background: linear-gradient(180deg, #7c5cff, #4d6bfe); min-height: 4px; }
.weekly-bar span { font-size: 10px; color: var(--stu-subtle, #9aa0a6); }
.quick-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 8px; }
.quick-item { display: flex; flex-direction: column; align-items: flex-start; gap: 7px; padding: 10px; border: 1px solid transparent; border-radius: 12px; background: #fafbfc; cursor: pointer; transition: background .2s; }
.quick-item:hover { background: var(--stu-primary-weak, #eef2ff); }
.quick-icon { width: 28px; height: 28px; display: inline-flex; align-items: center; justify-content: center; border-radius: 9px; font-size: 12px; font-weight: 700; }
.quick-label { font-size: 11.5px; color: var(--stu-ink-2, #374151); }
.notice-title { flex: 1; min-width: 0; font-size: 12.5px; color: var(--stu-ink-2, #374151); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
@media (max-width: 1023px) {
  .today-grid { grid-template-columns: 1fr; }
  .today-stats { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
@media (max-width: 767px) {
  .stu-today { padding-top: 18px; }
  .today-hero { flex-direction: column; align-items: flex-start; }
  .today-hero h1 { font-size: 23px; }
  .today-hero-actions { width: 100%; justify-content: flex-end; }
  .today-icon-btn { display: none; }
  .today-stats { gap: 8px; }
  .quick-grid { grid-template-columns: repeat(3, minmax(0, 1fr)); }
}
</style>