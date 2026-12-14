<template>
  <ResponsivePopup
    :model-value="modelValue"
    title="记录学习进度"
    width="480px"
    @update:model-value="close"
  >
    <div v-if="task" class="trd">
      <div class="trd-task">
        <b>{{ task.title }}</b>
        <span>{{ kindLabel(task.kind) }} · {{ metricLabel(task.metric) }}</span>
      </div>

      <div class="trd-progress">
        <span>当前 {{ task.current_value }}<template v-if="task.target_value"> / {{ task.target_value }}</template> {{ unit }}</span>
        <span v-if="task.target_value" class="trd-pct">{{ task.progress_pct }}%</span>
      </div>
      <div v-if="task.target_value" class="trd-bar"><i :style="{ width: `${task.progress_pct}%` }"></i></div>

      <el-form label-width="72px" class="trd-form">
        <el-form-item v-if="platforms.length" label="平台">
          <el-select v-model="form.platform_id" clearable placeholder="不关联平台" style="width: 100%">
            <el-option v-for="p in platforms" :key="p.id" :label="p.name" :value="p.id" />
          </el-select>
        </el-form-item>
        <el-form-item :label="metricLabel(task.metric)" required>
          <el-input-number v-model="form.value" :min="1" :max="maxValue" style="width: 150px" />
          <span class="trd-unit">{{ unit }}</span>
        </el-form-item>
        <el-form-item label="日期">
          <el-input v-model="form.study_date" type="date" style="width: 180px" />
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="form.note" maxlength="120" placeholder="如：第 3 章 / 模考二 / 错题复盘" />
        </el-form-item>
      </el-form>
      <p class="trd-hint">
        <template v-if="task.kind === 'quiz' || task.kind === 'game'">
          记录成绩后按达标线自动判定是否完成任务；也可以用内置自测游戏直接生成成绩。
        </template>
        <template v-else>
          分钟记录会同时计入学习周报的平台投入；达到目标值后任务自动完成。
        </template>
      </p>
    </div>

    <template #footer>
      <el-button @click="close">取消</el-button>
      <el-button type="primary" :loading="saving" @click="submit">保存记录</el-button>
    </template>
  </ResponsivePopup>
</template>

<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import ResponsivePopup from '@/components/common/ResponsivePopup.vue'
import { recordTask, type PlanTask, type TaskKind, type TaskMetric } from '@/api/plan'
import type { ExternalPlatform } from '@/api/platform'

const props = withDefaults(defineProps<{
  modelValue: boolean
  task: PlanTask | null
  platforms?: ExternalPlatform[]
}>(), {
  platforms: () => [],
})

const emit = defineEmits<{
  (e: 'update:modelValue', value: boolean): void
  (e: 'saved', result: { task_done: boolean; current_value: number; progress_pct: number }): void
}>()

const saving = ref(false)
const form = reactive({
  platform_id: null as number | null,
  value: 25,
  study_date: new Date().toLocaleDateString('en-CA'),
  note: '',
})

const unit = computed(() => {
  const metric = props.task?.metric
  if (metric === 'minutes') return '分钟'
  if (metric === 'score') return '分'
  if (metric === 'times') return '次'
  return '题'
})

const maxValue = computed(() => {
  if (props.task?.metric === 'score') return 100
  if (props.task?.metric === 'minutes') return 1440
  return 9999
})

watch(() => props.modelValue, (visible) => {
  if (!visible || !props.task) return
  const t = props.task
  const remain = t.target_value ? Math.max(1, t.target_value - t.current_value) : 25
  form.platform_id = t.platform_id
  form.value = t.metric === 'score' ? (t.target_value || 80) : Math.min(maxValue.value, remain)
  form.study_date = new Date().toLocaleDateString('en-CA')
  form.note = ''
})

function kindLabel(kind: TaskKind) {
  return { study: '学习', practice: '练习', quiz: '自测', game: '游戏' }[kind] || '学习'
}

function metricLabel(metric: TaskMetric) {
  return { minutes: '分钟', count: '题数', score: '得分', times: '次数' }[metric] || '数量'
}

async function submit() {
  if (!props.task) return
  if (!form.value || form.value <= 0) {
    ElMessage.warning('请填写有效的记录值')
    return
  }
  saving.value = true
  try {
    const result = await recordTask(props.task.id, {
      metric: props.task.metric,
      value: form.value,
      platform_id: form.platform_id,
      study_date: form.study_date,
      note: form.note.trim() || null,
      passed: props.task.metric === 'score' && !!props.task.target_value && form.value >= props.task.target_value,
    })
    ElMessage.success(result.task_done ? '已记录，任务达标完成' : '学习记录已保存')
    emit('saved', result)
    emit('update:modelValue', false)
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '记录失败')
  } finally {
    saving.value = false
  }
}

function close() {
  emit('update:modelValue', false)
}
</script>

<style scoped>
.trd { display: flex; flex-direction: column; gap: 10px; }
.trd-task { display: flex; flex-direction: column; gap: 2px; }
.trd-task b { font-size: 14px; color: var(--stu-ink, #14171a); }
.trd-task span { font-size: 11px; color: var(--stu-subtle, #9aa0a6); }
.trd-progress { display: flex; justify-content: space-between; font-size: 11.5px; color: var(--stu-muted, #6b7280); }
.trd-pct { color: var(--stu-primary, #4d6bfe); font-weight: 600; }
.trd-bar { height: 4px; border-radius: 999px; background: #eef1f6; overflow: hidden; }
.trd-bar i { display: block; height: 100%; border-radius: inherit; background: var(--stu-primary, #4d6bfe); transition: width .3s ease; }
.trd-form { margin-top: 2px; }
.trd-unit { margin-left: 6px; font-size: 11px; color: #9ca3af; }
.trd-hint { margin: 0; font-size: 11px; line-height: 1.55; color: var(--stu-subtle, #9aa0a6); }
</style>
