<template>
  <div v-if="!isMobile" class="stu-growth stu-page">
    <StuPageHeader title="成长档案" subtitle="把课程、荣誉、实践与项目沉淀成可回溯的个人轨迹">
      <template #actions>
        <StuButton variant="ghost" size="sm" @click="go('/student/portfolio')">作品集</StuButton>
        <StuButton variant="ghost" size="sm" @click="go('/student/materials')">材料档案</StuButton>
        <StuButton variant="ghost" size="sm" @click="shareGrowth">分享成长</StuButton>
        <StuButton variant="primary" size="sm" @click="go('/student/schedule?tab=growth')">编辑档案</StuButton>
      </template>
    </StuPageHeader>

    <div class="growth-stats">
      <StuStat label="成长值" :value="profile?.total_score ?? 0" hint="综合成长评分" tone="primary" />
      <StuStat label="成长记录" :value="profile?.total_records ?? 0" unit="条" hint="荣誉 / 竞赛 / 实践 / 论文" />
      <StuStat label="技能标签" :value="profile?.total_skills ?? 0" unit="个" hint="由记录与作品自动归纳" tone="success" />
      <StuStat label="当前 GPA" :value="latestGpa ?? '—'" hint="最近学期" tone="warning" />
    </div>

    <div class="growth-grid">
      <div class="growth-main">
        <StuCard>
          <StuSectionHeader title="五维能力" subtitle="基于成长记录、项目与技能计算" />
          <div class="radar-list">
            <div v-for="r in profile?.radar || []" :key="r.name" class="radar-row">
              <div class="radar-top">
                <span>{{ r.name }}</span>
                <b>{{ Math.round(r.value) }}</b>
              </div>
              <div class="radar-track"><i :style="{ width: `${Math.min(100, Math.max(0, r.value))}%` }" /></div>
            </div>
          </div>
        </StuCard>

        <StuCard>
          <StuSectionHeader title="成长记录" :subtitle="`${records.length} 条`">
            <template #actions>
              <button type="button" class="growth-link" @click="go('/student/schedule?tab=growth')">管理全部 →</button>
            </template>
          </StuSectionHeader>
          <div v-if="records.length" class="record-list">
            <div v-for="r in records.slice(0, 8)" :key="r.id" class="record-row">
              <StuChip :tone="recordTone(r.type)">{{ recordLabel(r.type) }}</StuChip>
              <div class="record-main">
                <b>{{ r.title }}</b>
                <p v-if="r.description">{{ r.description }}</p>
              </div>
              <span class="record-date">{{ r.date }}</span>
            </div>
          </div>
          <StuEmpty v-else title="还没有成长记录" description="从一条荣誉、实践或项目开始记录。">
            <template #action><StuButton variant="soft" size="sm" @click="go('/student/schedule?tab=growth')">去记录</StuButton></template>
          </StuEmpty>
        </StuCard>
      </div>

      <aside class="growth-side">
        <StuCard>
          <StuSectionHeader title="发展目标" :subtitle="`${goals.length} 个目标`">
            <template #actions>
              <button type="button" class="growth-link" @click="go('/student/plan')">计划 →</button>
            </template>
          </StuSectionHeader>
          <div v-if="goals.length" class="goal-list">
            <div v-for="g in goals.slice(0, 5)" :key="g.id" class="goal-row">
              <div class="goal-top">
                <b>{{ g.title }}</b>
                <span>{{ g.progress }}%</span>
              </div>
              <div class="goal-track"><i :style="{ width: `${Math.min(100, Math.max(0, g.progress))}%` }" /></div>
              <em>{{ g.goal_type }}<template v-if="g.target_date"> · {{ g.target_date }}</template></em>
            </div>
          </div>
          <StuEmpty v-else title="还没有发展目标" description="在计划页设定就业、考研或技能目标。" />
        </StuCard>

        <StuCard>
          <StuSectionHeader title="技能与兴趣" subtitle="由 AI 从成长记录中归纳" />
          <div class="tag-wrap">
            <StuChip v-for="s in profile?.skills || []" :key="`s-${s}`">{{ s }}</StuChip>
            <StuChip v-for="s in profile?.interests || []" :key="`i-${s}`" tone="neutral">{{ s }}</StuChip>
            <span v-if="!(profile?.skills || []).length && !(profile?.interests || []).length" class="growth-quiet">暂无标签</span>
          </div>
        </StuCard>

        <StuCard>
          <StuSectionHeader title="项目与作品" :subtitle="`${projects.length} 个项目`">
            <template #actions>
              <button type="button" class="growth-link" @click="go('/student/portfolio')">作品集 →</button>
            </template>
          </StuSectionHeader>
          <div v-if="projects.length" class="project-list">
            <div v-for="p in projects.slice(0, 3)" :key="p.id" class="project-row">
              <b>{{ p.project_name }}</b>
              <p>{{ p.tech_stack || p.my_role || '项目经历' }}</p>
            </div>
          </div>
          <StuEmpty v-else title="还没有项目" description="在作品集里添加第一个项目。" />
        </StuCard>
      </aside>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import StuPageHeader from '@/components/student/ui/StuPageHeader.vue'
import StuCard from '@/components/student/ui/StuCard.vue'
import StuSectionHeader from '@/components/student/ui/StuSectionHeader.vue'
import StuButton from '@/components/student/ui/StuButton.vue'
import StuStat from '@/components/student/ui/StuStat.vue'
import StuChip from '@/components/student/ui/StuChip.vue'
import StuEmpty from '@/components/student/ui/StuEmpty.vue'
import { getGrowthProfile, getGrowthRecords, getProjects, type GrowthProfile, type StudentProject } from '@/api/growth'
import { getGoals, type GrowthGoal } from '@/api/plan'
import { createPost } from '@/api/community'
import type { GrowthRecord } from '@/types'
import { useResponsive } from '@/composables/useResponsive'

const router = useRouter()
const { isMobile } = useResponsive()
const profile = ref<GrowthProfile | null>(null)
const records = ref<GrowthRecord[]>([])
const projects = ref<StudentProject[]>([])
const goals = ref<GrowthGoal[]>([])

const latestGpa = computed(() => {
  const trend = profile.value?.gpa_trend || []
  return trend.length ? trend[trend.length - 1].gpa : ''
})

const RECORD_LABELS: Record<string, string> = {
  honor: '荣誉', competition: '竞赛', practice: '实践', paper: '论文', achievement: '成果',
}
function recordLabel(t: string) { return RECORD_LABELS[t] || t }
function recordTone(t: string): 'primary' | 'success' | 'warning' | 'danger' | 'neutral' {
  if (t === 'honor') return 'warning'
  if (t === 'competition') return 'danger'
  if (t === 'practice') return 'success'
  if (t === 'paper') return 'primary'
  return 'neutral'
}
function go(path: string) { void router.push(path) }

async function shareGrowth() {
  const latest = records.value[0]
  const draft = latest
    ? `最近记录了「${latest.title}」，目前成长值 ${profile.value?.total_score ?? 0}，继续积累。`
    : `我的成长档案已经记录了 ${profile.value?.total_records ?? 0} 条内容，成长值 ${profile.value?.total_score ?? 0}。`
  try {
    const { value } = await ElMessageBox.prompt('写一句成长感悟，分享到学习社区：', '分享成长', {
      inputValue: draft,
      inputType: 'textarea',
      confirmButtonText: '分享',
      cancelButtonText: '取消',
      inputValidator: (v) => (v && v.trim() ? true : '写一点内容再分享吧'),
    })
    if (!value?.trim()) return
    await createPost({ category: '分享', title: '我的成长记录', content: value.trim() })
    ElMessage.success('已分享到社区')
  } catch {
    /* 用户取消 */
  }
}

async function load() {
  if (isMobile.value) {
    void router.replace('/student/schedule?tab=growth')
    return
  }
  const [p, r, pr, g] = await Promise.allSettled([
    getGrowthProfile(), getGrowthRecords(), getProjects(), getGoals(),
  ])
  if (p.status === 'fulfilled') profile.value = p.value
  if (r.status === 'fulfilled') records.value = r.value
  if (pr.status === 'fulfilled') projects.value = pr.value
  if (g.status === 'fulfilled') goals.value = g.value
}

onMounted(load)
</script>

<style scoped>
.growth-stats { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 12px; margin-bottom: 18px; }
.growth-grid { display: grid; grid-template-columns: minmax(0, 1.5fr) minmax(320px, .9fr); gap: 16px; align-items: start; }
.growth-main, .growth-side { display: flex; flex-direction: column; gap: 16px; }
.growth-link { border: 0; background: none; color: var(--stu-primary, #4d6bfe); font-size: 12px; cursor: pointer; white-space: nowrap; }
.radar-list { display: flex; flex-direction: column; gap: 12px; }
.radar-top { display: flex; justify-content: space-between; font-size: 12.5px; color: var(--stu-ink-2, #374151); margin-bottom: 5px; }
.radar-top b { color: var(--stu-ink, #111318); }
.radar-track, .goal-track { height: 7px; border-radius: 999px; background: #f1f3f5; overflow: hidden; }
.radar-track i, .goal-track i { display: block; height: 100%; border-radius: inherit; background: linear-gradient(90deg, #4d6bfe, #7c5cff); }
.record-row { display: flex; align-items: flex-start; gap: 12px; padding: 11px 0; border-top: 1px solid #f1f2f4; }
.record-row:first-child { border-top: 0; }
.record-main { flex: 1; min-width: 0; }
.record-main b { font-size: 13.5px; color: var(--stu-ink, #111318); }
.record-main p { margin: 3px 0 0; font-size: 12px; line-height: 1.5; color: var(--stu-muted, #6b7280); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.record-date { flex: 0 0 auto; font-size: 11.5px; color: var(--stu-subtle, #9aa0a6); }
.goal-row { padding: 10px 0; border-top: 1px solid #f1f2f4; }
.goal-row:first-child { border-top: 0; }
.goal-top { display: flex; justify-content: space-between; gap: 8px; font-size: 12.5px; color: var(--stu-ink-2, #374151); margin-bottom: 6px; }
.goal-top b { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.goal-row em { display: block; margin-top: 5px; font-style: normal; font-size: 11px; color: var(--stu-subtle, #9aa0a6); }
.tag-wrap { display: flex; flex-wrap: wrap; gap: 6px; }
.growth-quiet { font-size: 12px; color: var(--stu-subtle, #9aa0a6); }
.project-row { padding: 10px 0; border-top: 1px solid #f1f2f4; }
.project-row:first-child { border-top: 0; }
.project-row b { font-size: 13px; color: var(--stu-ink, #111318); }
.project-row p { margin: 3px 0 0; font-size: 11.5px; color: var(--stu-muted, #6b7280); }
@media (max-width: 1023px) {
  .growth-grid { grid-template-columns: 1fr; }
  .growth-stats { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
</style>