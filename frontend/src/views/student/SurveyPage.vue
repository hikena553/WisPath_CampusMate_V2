<template>
  <div class="stu-survey-page">
    <SubPageHeader title="问卷评价" fallback="/student" />
    <div class="stu-survey-inner">
      <header class="stu-survey-head">
        <h1>问卷评价</h1>
        <p>匿名评价学生；提交后不可修改，系统不保存填写人身份</p>
      </header>

      <div v-if="loading" class="stu-survey-empty">加载中…</div>
      <div v-else-if="!surveys.length" class="stu-survey-empty">
        <el-icon :size="26"><Tickets /></el-icon>
        <p>暂时没有开放的问卷</p>
        <span>管理员开放评价后会显示在这里</span>
      </div>
      <div v-else class="stu-survey-list">
        <article v-for="s in surveys" :key="s.id" class="stu-survey-card">
          <div class="stu-survey-card-head">
            <span class="stu-survey-badge">匿名</span>
            <span class="stu-survey-period">{{ s.period || '未标注周期' }}</span>
          </div>
          <h2>{{ s.title }}</h2>
          <p>{{ targetLabel(s) }} · {{ s.questions.length }} 个量化维度 · {{ s.response_count }} 人已参与</p>
          <button
            type="button"
            class="stu-survey-btn"
            :disabled="s.my_submitted"
            @click="openFill(s)"
          >
            {{ s.my_submitted ? '已提交' : '开始评价' }}
          </button>
        </article>
      </div>
    </div>

    <SurveyFillDialog v-model="fillVisible" :survey="activeSurvey" @saved="load" />
  </div>
</template>

<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Tickets } from '@element-plus/icons-vue'
import SubPageHeader from '@/components/common/SubPageHeader.vue'
import SurveyFillDialog from '@/components/survey/SurveyFillDialog.vue'
import { listSurveys, SURVEY_SCOPE_LABEL, type PeerSurvey } from '@/api/peerSurvey'

const loading = ref(true)
const surveys = ref<PeerSurvey[]>([])
const fillVisible = ref(false)
const activeSurvey = ref<PeerSurvey | null>(null)

async function load() {
  loading.value = true
  try {
    const all = await listSurveys()
    surveys.value = all.filter((s) => s.target_type === 'student' && s.status === 'open')
  } catch {
    ElMessage.error('问卷加载失败')
    surveys.value = []
  } finally {
    loading.value = false
  }
}

function targetLabel(s: PeerSurvey) {
  const scope = s.target_scope ? SURVEY_SCOPE_LABEL[s.target_scope] : '学生'
  return s.target_name ? `${scope} · ${s.target_name}` : scope
}

function openFill(survey: PeerSurvey) {
  if (survey.my_submitted) return
  activeSurvey.value = survey
  fillVisible.value = true
}

onMounted(load)
</script>

<style scoped>
.stu-survey-page { min-height: 100%; background: #ffffff; }
@media (min-width: 768px) {
  .stu-survey-page { height: 100%; overflow-y: auto; box-sizing: border-box; }
}
.stu-survey-inner {
  width: min(calc(100% - 2 * var(--stu-gutter, 32px)), var(--stu-content-narrow, 960px));
  margin: 0 auto;
  padding: 24px 0 48px;
}
.stu-survey-head h1 { margin: 0; font-size: 24px; color: #14171a; }
.stu-survey-head p { margin: 6px 0 18px; color: #6b7280; font-size: 13px; }
.stu-survey-list { display: grid; grid-template-columns: repeat(auto-fill, minmax(280px, 1fr)); gap: 14px; }
.stu-survey-card { background: #fff; border: 1px solid #e9ebee; border-radius: 16px; padding: 18px; }
.stu-survey-card-head { display: flex; align-items: center; gap: 8px; }
.stu-survey-badge { background: #eef2ff; color: #4d6bfe; border-radius: 999px; padding: 2px 8px; font-size: 11px; }
.stu-survey-period { color: #9aa0a6; font-size: 12px; }
.stu-survey-card h2 { margin: 12px 0 6px; font-size: 17px; color: #14171a; }
.stu-survey-card p { margin: 0 0 16px; color: #6b7280; font-size: 12.5px; }
.stu-survey-btn { border: 0; border-radius: 999px; background: #111318; color: #fff; padding: 9px 16px; font-size: 13px; cursor: pointer; }
.stu-survey-btn:disabled { background: #e5e7eb; color: #9aa0a6; cursor: not-allowed; }
.stu-survey-empty { display: flex; flex-direction: column; align-items: center; gap: 6px; padding: 70px 20px; background: #fff; border: 1px solid #e9ebee; border-radius: 16px; color: #9aa0a6; }
.stu-survey-empty p { margin: 4px 0 0; color: #4b5563; font-size: 15px; font-weight: 600; }
.stu-survey-empty span { font-size: 13px; }
@media (max-width: 767px) {
  .stu-survey-inner { width: 100%; max-width: none; padding: 16px 12px 96px; }
  .stu-survey-head h1 { font-size: 20px; }
}

/* 深色 */
html.dark .stu-survey-page { background: #14171c; }
html.dark .stu-survey-head h1 { color: #e8eaee; }
html.dark .stu-survey-head p { color: #9aa3ad; }
html.dark .stu-survey-card { background: #1a1d23; border-color: #2a2f37; }
html.dark .stu-survey-card h2 { color: #e8eaee; }
html.dark .stu-survey-card p { color: #9aa3ad; }
html.dark .stu-survey-badge { background: rgba(77, 107, 254, .18); color: #aab9ff; }
html.dark .stu-survey-period { color: #8a9099; }
html.dark .stu-survey-btn { background: #4d6bfe; color: #fff; }
html.dark .stu-survey-btn:disabled { background: #2a2f37; color: #6b7280; }
html.dark .stu-survey-empty { background: #1a1d23; border-color: #2a2f37; color: #8a9099; }
html.dark .stu-survey-empty p { color: #c9ced6; }
</style>