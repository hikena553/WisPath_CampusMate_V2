<template>
  <div class="stu-survey-page">
    <SubPageHeader title="问卷评价" fallback="/student" />
    <div class="stu-survey-inner">
      <header class="stu-survey-head">
        <h1>问卷评价</h1>
        <p>匿名评价辅导员；提交后不可修改，系统不保存填写人身份</p>
      </header>

      <div v-if="loading" class="stu-survey-empty">加载中…</div>
      <div v-else-if="!surveys.length" class="stu-survey-empty">
        <el-icon :size="26"><Tickets /></el-icon>
        <p>暂时没有开放的问卷</p>
        <span>辅导员开放评价后会显示在这里</span>
      </div>
      <div v-else class="stu-survey-list">
        <article v-for="s in surveys" :key="s.id" class="stu-survey-card">
          <div class="stu-survey-card-head">
            <span class="stu-survey-badge">匿名</span>
            <span class="stu-survey-period">{{ s.period || '未标注周期' }}</span>
          </div>
          <h2>{{ s.title }}</h2>
          <p>{{ s.questions.length }} 个评价维度 · {{ s.response_count }} 人已参与</p>
          <button type="button" class="stu-survey-btn" @click="openFill(s)">
            {{ s.my_submitted ? '已提交（可再次评价其他老师）' : '开始评价' }}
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
import SurveyFillDialog from '@/components/teacher/survey/SurveyFillDialog.vue'
import { listSurveys, type PeerSurvey } from '@/api/peerSurvey'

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

function openFill(survey: PeerSurvey) {
  activeSurvey.value = survey
  fillVisible.value = true
}

onMounted(load)
</script>

<style scoped>
.stu-survey-page { min-height: 100%; background: #f5f6f7; }
.stu-survey-inner { max-width: 920px; margin: 0 auto; padding: 24px 20px 48px; }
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
.stu-survey-empty { display: flex; flex-direction: column; align-items: center; gap: 6px; padding: 70px 20px; background: #fff; border: 1px solid #e9ebee; border-radius: 16px; color: #9aa0a6; }
.stu-survey-empty p { margin: 4px 0 0; color: #4b5563; font-size: 15px; font-weight: 600; }
.stu-survey-empty span { font-size: 13px; }
@media (max-width: 767px) {
  .stu-survey-inner { padding: 16px 12px 96px; }
  .stu-survey-head h1 { font-size: 20px; }
}
</style>