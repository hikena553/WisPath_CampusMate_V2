<template>
  <ResponsivePopup
    :model-value="modelValue"
    title="补录学习记录"
    width="480px"
    @update:model-value="$emit('update:modelValue', $event)"
  >
    <el-form label-width="72px" class="prs-form">
      <el-form-item label="平台" required>
        <el-select v-model="form.platform_id" placeholder="选择平台" style="width: 100%">
          <el-option v-for="p in platforms" :key="p.id" :label="p.name" :value="p.id" />
        </el-select>
      </el-form-item>
      <el-form-item label="日期">
        <el-input v-model="form.study_date" type="date" />
      </el-form-item>
      <el-form-item label="时长" required>
        <el-input-number v-model="form.minutes" :min="1" :max="600" style="width: 140px" />
        <span class="prs-unit">分钟</span>
      </el-form-item>
      <el-form-item v-if="taskOptions.length" label="关联任务">
        <el-select v-model="form.task_id" clearable placeholder="不关联计划任务" style="width: 100%">
          <el-option
            v-for="task in taskOptions"
            :key="task.id"
            :label="`${task.title}${task.target_value ? `（${task.current_value}/${task.target_value}）` : ''}`"
            :value="task.id"
          />
        </el-select>
      </el-form-item>
      <el-form-item label="内容">
        <el-input v-model="form.title" maxlength="80" placeholder="如：线代第 3 章 / 四级听力 2 篇" />
      </el-form-item>
      <el-form-item label="标签">
        <el-input v-model="form.tag" maxlength="30" placeholder="如：数学 / 英语 / 算法" />
      </el-form-item>
    </el-form>
    <p class="prs-hint">只记录学习时长与内容，不会同步平台账号；关联任务后会自动推进任务进度，达标即完成。</p>
    <template #footer>
      <el-button @click="$emit('update:modelValue', false)">取消</el-button>
      <el-button type="primary" :loading="saving" @click="submit">保存补录</el-button>
    </template>
  </ResponsivePopup>
</template>

<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import ResponsivePopup from '@/components/common/ResponsivePopup.vue'
import { createStudySession } from '@/api/studyRoom'
import type { ExternalPlatform } from '@/api/platform'
import type { PlanTask } from '@/api/plan'

const props = withDefaults(defineProps<{
  modelValue: boolean
  platforms: ExternalPlatform[]
  tasks?: PlanTask[]
  defaultPlatformId?: number | null
  defaultTaskId?: number | null
}>(), {
  tasks: () => [],
  defaultPlatformId: null,
  defaultTaskId: null,
})

const emit = defineEmits<{
  (e: 'update:modelValue', value: boolean): void
  (e: 'saved'): void
}>()

const saving = ref(false)
const form = reactive({
  platform_id: null as number | null,
  task_id: null as number | null,
  study_date: new Date().toLocaleDateString('en-CA'),
  minutes: 25,
  title: '',
  tag: '',
})

const taskOptions = computed(() => props.tasks.filter(t =>
  t.status !== 'done' && (!t.platform_id || t.platform_id === form.platform_id),
))

watch(() => props.modelValue, (visible) => {
  if (!visible) return
  form.platform_id = props.defaultPlatformId ?? props.platforms[0]?.id ?? null
  form.task_id = props.defaultTaskId ?? null
  form.study_date = new Date().toLocaleDateString('en-CA')
  form.minutes = 25
  form.title = ''
  form.tag = ''
})

watch(() => form.platform_id, () => {
  if (form.task_id && !taskOptions.value.some(t => t.id === form.task_id)) {
    form.task_id = null
  }
})

async function submit() {
  if (!form.platform_id) {
    ElMessage.warning('请选择平台')
    return
  }
  const linked = props.tasks.find(t => t.id === form.task_id) || null
  saving.value = true
  try {
    await createStudySession({
      mode: 'focus',
      task_title: form.title.trim() || linked?.title || null,
      planned_minutes: Math.max(1, form.minutes),
      actual_minutes: Math.max(1, form.minutes),
      completed: true,
      study_date: form.study_date,
      source: 'external',
      platform_id: form.platform_id,
      task_id: linked?.id ?? null,
      plan_id: linked?.plan_id ?? null,
      tag: form.tag.trim() || null,
    })
    ElMessage.success(linked ? '学习记录已补录，任务进度已推进' : '学习记录已补录，周报已更新')
    emit('saved')
    emit('update:modelValue', false)
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '补录失败')
  } finally {
    saving.value = false
  }
}
</script>

<style scoped>
.prs-form { padding-top: 2px; }
.prs-unit { margin-left: 6px; font-size: 11px; color: #9ca3af; }
.prs-hint { margin: 4px 0 0; font-size: 11px; line-height: 1.5; color: #9ca3af; }
</style>
