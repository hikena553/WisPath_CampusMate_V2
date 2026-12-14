<!-- 预警流水 · AI 辅助处置抽屉：结合预警、画像、打卡与历史干预生成建议 -->
<template>
  <el-drawer
    v-model="visible"
    title="AI 辅助处置"
    size="min(680px, 94vw)"
    append-to-body
    destroy-on-close
  >
    <div v-if="alert" v-loading="loading" class="dd-body">
      <!-- 学生与预警 -->
      <section class="dd-student">
        <span class="dd-avatar" :class="`is-${alert.level}`">{{ alert.student_name.slice(0, 1) }}</span>
        <div class="dd-person">
          <div class="dd-name">
            <b>{{ alert.student_name }}</b>
            <span>#{{ alert.student_id }}</span>
            <el-tag :type="levelTagType(alert.level)" size="small" effect="dark">
              {{ levelText(alert.level) }}
            </el-tag>
          </div>
          <p>{{ detail?.student.class_name || '未分班' }} · 预警 {{ formatTime(alert.created_at) }}</p>
        </div>
        <div v-if="detail" class="dd-risk">
          <b>{{ detail.risk.score }}</b><span>综合风险</span>
        </div>
      </section>

      <section class="dd-card">
        <div class="dd-label">预警摘要</div>
        <p class="dd-summary">{{ alert.summary }}</p>
        <div v-if="keywordList.length" class="dd-tags">
          <el-tag v-for="kw in keywordList" :key="kw" size="small" type="danger" effect="plain">
            {{ kw }}
          </el-tag>
        </div>
      </section>

      <div v-if="detail" class="dd-context">
        <div><span>本月打卡</span><b>{{ detail.checkins.length }} 次</b></div>
        <div><span>最近情绪</span><b>{{ lastEmotion }}</b></div>
        <div><span>未闭环预警</span><b>{{ unresolvedCount }} 条</b></div>
        <div><span>历史干预</span><b>{{ historyCount }} 次</b></div>
      </div>

      <section v-if="historyList.length" class="dd-card">
        <div class="dd-label">历史处置 · {{ historyList.length }} 次</div>
        <div v-for="item in historyList" :key="item.id" class="dd-history">
          <div class="dd-history-head">
            <b>{{ item.intervention_type }}</b>
            <span>{{ formatTime(item.created_at) }}</span>
          </div>
          <p>{{ item.note || '未填写备注' }}</p>
        </div>
      </section>

      <!-- AI 建议 -->
      <section class="dd-ai">
        <div class="dd-ai-head">
          <div class="dd-ai-title">
            <el-icon class="dd-ai-icon"><Sparkles /></el-icon>
            <b>AI 处置建议</b>
            <el-tag size="small" effect="plain">规则引擎</el-tag>
          </div>
          <span class="dd-urgency" :class="{ overdue: suggestion?.overdue }">
            {{ suggestion?.urgency || '生成中…' }}
          </span>
        </div>

        <template v-if="suggestion">
          <div class="dd-ai-grid">
            <div><span>建议方式</span><b>{{ suggestion.interventionType }}</b></div>
            <div><span>建议随访</span><b>{{ suggestion.followUpDate }}</b></div>
            <div>
              <span>预警等待</span>
              <b>{{ suggestion.waitedHours != null ? `${suggestion.waitedHours} 小时` : '—' }}</b>
            </div>
          </div>
          <ol class="dd-steps">
            <li v-for="(step, index) in suggestion.steps" :key="step">
              <i>{{ index + 1 }}</i><span>{{ step }}</span>
            </li>
          </ol>
          <div class="dd-basis">
            <span v-for="item in suggestion.basis" :key="item">✓ {{ item }}</span>
          </div>
        </template>
        <div v-else class="dd-ai-empty">正在根据预警、画像与打卡生成建议…</div>
      </section>

      <!-- 处置登记 -->
      <section class="dd-card">
        <div class="dd-label">登记处置</div>
        <el-form label-width="84px" class="dd-form">
          <el-form-item label="干预方式">
            <el-select v-model="form.intervention_type" style="width: 200px">
              <el-option label="谈话疏导" value="谈话" />
              <el-option label="约谈家长" value="约谈家长" />
              <el-option label="转介心理咨询" value="转介心理咨询" />
              <el-option label="其他" value="其他" />
            </el-select>
          </el-form-item>
          <el-form-item label="处置备注">
            <el-input
              v-model="form.intervention_note"
              type="textarea"
              :rows="4"
              maxlength="500"
              show-word-limit
            />
          </el-form-item>
          <el-form-item label="随访日期">
            <el-date-picker
              v-model="form.follow_up_date"
              type="date"
              value-format="YYYY-MM-DD"
              style="width: 200px"
            />
          </el-form-item>
          <el-form-item label="AI 关怀">
            <el-switch v-model="form.sync_ai_care" active-text="同步发送" inactive-text="不发送" />
            <span class="dd-hint">通过 AI 成长导师发给学生，并写入关怀台账</span>
          </el-form-item>
          <el-form-item v-if="form.sync_ai_care" label="关怀话术">
            <el-input
              v-model="form.message"
              type="textarea"
              :rows="3"
              maxlength="300"
              show-word-limit
            />
          </el-form-item>
        </el-form>
      </section>
    </div>

    <template #footer>
      <div class="dd-footer">
        <el-button @click="visible = false">取消</el-button>
        <el-button :loading="saving" :disabled="loading || !suggestion" @click="save(false)">
          仅登记干预
        </el-button>
        <el-button
          type="primary"
          :loading="saving"
          :disabled="loading || !suggestion"
          @click="save(true)"
        >登记并闭环</el-button>
      </div>
    </template>
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { Sparkles } from 'lucide-vue-next'
import { interveneAlert } from '@/api/crisis'
import { getPsychStudentDetail, sendAiCare, type PsychDetail } from '@/api/carePsychology'
import {
  buildDisposalSuggestion,
  type DisposalSuggestion,
  type DisposalType,
} from '@/utils/crisisDisposal'
import type { CrisisAlert } from '@/types'

const props = defineProps<{
  modelValue: boolean
  alert: CrisisAlert | null
}>()

const emit = defineEmits<{
  'update:modelValue': [value: boolean]
  saved: []
}>()

const visible = computed({
  get: () => props.modelValue,
  set: (value: boolean) => emit('update:modelValue', value),
})

const loading = ref(false)
const saving = ref(false)
const detail = ref<PsychDetail | null>(null)
const suggestion = ref<DisposalSuggestion | null>(null)
const form = reactive({
  intervention_type: '谈话' as DisposalType,
  intervention_note: '',
  follow_up_date: '',
  sync_ai_care: true,
  message: '',
})

let requestSeq = 0

const keywordList = computed(() => {
  const raw = props.alert?.keywords_matched
  if (!raw) return []
  return raw
    .split(/[,，、;\s]+/)
    .map((item) => item.trim())
    .filter((item) => item && !item.startsWith('proactive:'))
    .slice(0, 6)
})

const lastEmotion = computed(() => {
  const list = detail.value?.emotions || []
  return list.length ? list[list.length - 1].label : '暂无'
})

const unresolvedCount = computed(() =>
  detail.value ? detail.value.alerts.filter((item) => !item.resolved).length : 0,
)

const historyCount = computed(() => {
  if (!detail.value || !props.alert) return 0
  return detail.value.alerts.find((item) => item.id === props.alert?.id)?.interventions.length || 0
})

const historyList = computed(() => {
  if (!detail.value || !props.alert) return []
  return detail.value.alerts.find((item) => item.id === props.alert?.id)?.interventions || []
})

async function prepare() {
  const alert = props.alert
  if (!alert) return
  const token = ++requestSeq
  loading.value = true
  detail.value = null
  suggestion.value = null
  form.sync_ai_care = alert.level === 'severe' || alert.level === 'moderate'

  try {
    const data = await getPsychStudentDetail(alert.student_id)
    if (token === requestSeq) detail.value = data
  } catch {
    if (token === requestSeq) detail.value = null
  }
  if (token !== requestSeq) return

  const result = buildDisposalSuggestion({
    alertId: alert.id,
    level: alert.level,
    summary: alert.summary,
    keywords: alert.keywords_matched,
    createdAt: alert.created_at,
    studentName: alert.student_name,
    detail: detail.value,
  })
  suggestion.value = result
  form.intervention_type = result.interventionType
  form.intervention_note = result.steps.map((step, index) => `${index + 1}. ${step}`).join('\n')
  form.follow_up_date = result.followUpDate
  form.message = result.message
  loading.value = false
}

watch(
  () => [props.modelValue, props.alert?.id] as const,
  ([open]) => {
    if (open) void prepare()
  },
  { immediate: true },
)

async function save(resolved: boolean) {
  const alert = props.alert
  if (!alert) return
  if (!form.intervention_note.trim()) {
    ElMessage.warning('请填写处置备注')
    return
  }
  if (form.sync_ai_care && form.message.trim().length < 2) {
    ElMessage.warning('请填写关怀话术')
    return
  }

  saving.value = true
  try {
    await interveneAlert(alert.id, {
      intervention_type: form.intervention_type,
      intervention_note: form.intervention_note.trim(),
      follow_up_date: form.follow_up_date || undefined,
      resolved,
    })

    let aiSent = false
    if (form.sync_ai_care && form.message.trim()) {
      try {
        await sendAiCare(alert.student_id, { instruction: form.message.trim(), tone: 'warm' })
        aiSent = true
      } catch {
        ElMessage.warning('处置已保存，但 AI 关怀发送失败')
      }
    }

    ElMessage.success(
      resolved ? '已登记处置并闭环' : aiSent ? '已登记处置并发送 AI 关怀' : '处置已保存',
    )
    visible.value = false
    emit('saved')
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '保存处置失败')
  } finally {
    saving.value = false
  }
}

function levelTagType(level: string): 'danger' | 'warning' | 'success' | 'info' {
  return level === 'severe'
    ? 'danger'
    : level === 'moderate'
      ? 'warning'
      : level === 'mild'
        ? 'success'
        : 'info'
}

function levelText(level: string) {
  return { severe: '严重', moderate: '中度', mild: '轻度', normal: '正常' }[level] || level
}

function formatTime(value?: string | null) {
  if (!value) return '—'
  return value.replace('T', ' ').slice(0, 16)
}
</script>

<style scoped>
.dd-body { padding: 0 4px 8px; }

/* 学生 */
.dd-student {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 12px 14px;
  margin-bottom: 12px;
  border: 1px solid #eef2f7;
  border-radius: 12px;
  background: #fff;
}
.dd-avatar {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 42px;
  height: 42px;
  border-radius: 50%;
  color: #fff;
  font-size: 17px;
  font-weight: 600;
  flex-shrink: 0;
  background: linear-gradient(135deg, #94a3b8, #64748b);
}
.dd-avatar.is-severe { background: linear-gradient(135deg, #ef4444, #f97316); }
.dd-avatar.is-moderate { background: linear-gradient(135deg, #f59e0b, #fbbf24); }
.dd-avatar.is-mild { background: linear-gradient(135deg, #3b82f6, #60a5fa); }
.dd-person { min-width: 0; }
.dd-name { display: flex; align-items: center; gap: 6px; }
.dd-name b { color: #111318; font-size: 15px; }
.dd-name span { color: #b0b8c4; font-size: 10.5px; }
.dd-person p { margin: 4px 0 0; color: #8a94a6; font-size: 11px; }
.dd-risk { margin-left: auto; text-align: right; flex-shrink: 0; }
.dd-risk b { display: block; color: #2563eb; font-size: 22px; line-height: 1; }
.dd-risk span { color: #9aa0a6; font-size: 9.5px; }

/* 通用卡片 */
.dd-card {
  padding: 12px 14px;
  margin-bottom: 12px;
  border: 1px solid #eef2f7;
  border-radius: 12px;
  background: #fff;
}
.dd-label {
  margin-bottom: 6px;
  color: #9aa0a6;
  font-size: 10px;
  letter-spacing: 0.4px;
}
.dd-summary {
  margin: 0;
  color: #374151;
  font-size: 12.8px;
  line-height: 1.7;
}
.dd-tags { display: flex; flex-wrap: wrap; gap: 4px; margin-top: 8px; }

/* 画像摘要 */
.dd-context {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 7px;
  margin-bottom: 12px;
}
.dd-context > div {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 7px 9px;
  border-radius: 9px;
  background: #f8fafc;
}
.dd-context span { color: #9aa0a6; font-size: 9px; white-space: nowrap; }
.dd-context b { color: #111318; font-size: 12.5px; }

/* 历史处置 */
.dd-history { padding: 8px 0; border-top: 1px dashed #eef2f7; }
.dd-history:first-of-type { border-top: 0; padding-top: 2px; }
.dd-history-head { display: flex; align-items: baseline; justify-content: space-between; gap: 8px; }
.dd-history-head b { color: #374151; font-size: 12px; }
.dd-history-head span { color: #9aa0a6; font-size: 10px; }
.dd-history p { margin: 3px 0 0; color: #6b7280; font-size: 11.5px; line-height: 1.55; }

/* AI 建议 */
.dd-ai {
  padding: 13px 14px;
  margin-bottom: 12px;
  border: 1px solid #dbeafe;
  border-radius: 12px;
  background: linear-gradient(135deg, #f5f9ff, #fbfdff);
}
.dd-ai-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.dd-ai-title { display: flex; align-items: center; gap: 6px; }
.dd-ai-title b { color: #1e3a8a; font-size: 12.5px; }
.dd-ai-icon { color: #2563eb; font-size: 15px; }
.dd-urgency {
  padding: 2px 8px;
  border-radius: 999px;
  background: rgba(245, 158, 11, 0.12);
  color: #d97706;
  font-size: 10.5px;
  white-space: nowrap;
}
.dd-urgency.overdue { background: rgba(220, 38, 38, 0.1); color: #dc2626; }
.dd-ai-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 7px;
  margin: 10px 0;
}
.dd-ai-grid > div {
  padding: 7px 9px;
  border-radius: 8px;
  background: rgba(255, 255, 255, 0.75);
}
.dd-ai-grid span { display: block; color: #8a94a6; font-size: 9px; }
.dd-ai-grid b { color: #1f2937; font-size: 12px; }
.dd-steps {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin: 8px 0 0;
  padding: 0;
  list-style: none;
}
.dd-steps li {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  color: #4b5563;
  font-size: 12px;
  line-height: 1.55;
}
.dd-steps i {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 16px;
  height: 16px;
  margin-top: 1px;
  border-radius: 50%;
  background: #2563eb;
  color: #fff;
  font-size: 9px;
  font-style: normal;
  flex-shrink: 0;
}
.dd-basis {
  display: flex;
  flex-wrap: wrap;
  gap: 5px;
  margin-top: 10px;
}
.dd-basis span {
  padding: 2px 7px;
  border-radius: 999px;
  background: rgba(37, 99, 235, 0.06);
  color: #2563eb;
  font-size: 9.5px;
}
.dd-ai-empty { padding: 10px 0; color: #9aa0a6; font-size: 12px; }

/* 表单 */
.dd-form { margin-top: 4px; }
.dd-hint { margin-left: 10px; color: #9aa0a6; font-size: 10.5px; }
.dd-footer { display: flex; justify-content: flex-end; gap: 8px; }

@media (max-width: 640px) {
  .dd-context { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .dd-ai-grid { grid-template-columns: 1fr; }
}
</style>