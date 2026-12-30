<template>
  <ResponsivePopup
    :model-value="modelValue"
    :title="node?.title || '工作节点'"
    width="540px"
    @update:model-value="$emit('update:modelValue', $event)"
  >
    <div v-if="node" class="wnd">
      <div class="wnd-status">
        <span class="wnd-chip" :class="'is-' + node.status">{{ statusLabel(node.status) }}</span>
        <span v-if="node.estimated_minutes" class="wnd-meta">预估 {{ node.estimated_minutes }}′</span>
        <span v-if="node.platform_name" class="wnd-meta">绑定 {{ node.platform_name }}</span>
        <span v-if="node.tags" class="wnd-meta">标签 {{ node.tags }}</span>
      </div>

      <p v-if="node.description" class="wnd-desc">{{ node.description }}</p>

      <div class="wnd-progress">
        <div class="wnd-progress-head">
          <span>任务进度</span>
          <b>{{ node.progress_pct || 0 }}%</b>
        </div>
        <el-progress :percentage="node.progress_pct || 0" :stroke-width="7" :show-text="false" />
      </div>

      <!-- 推荐学习平台 + 连接对应外部平台 -->
      <div class="wnd-sec">
        <h4>推荐学习平台</h4>
        <div class="wnd-plats">
          <button
            v-for="p in node.recommended_platforms || []" :key="p.id"
            type="button" class="wnd-plat"
            @click="$emit('open-platform', p.id)"
          >
            <span class="wnd-plat-logo">{{ (p.name || '平').slice(0, 1) }}</span>
            <span class="wnd-plat-name">{{ p.name }}</span>
            <span class="wnd-plat-reason">{{ p.reason }}</span>
            <span class="wnd-plat-go">打开 ↗</span>
          </button>
        </div>
        <p v-if="!node.recommended_platforms?.length" class="wnd-hint">暂无匹配平台，可在外部学习平台区搜索或接入。</p>
      </div>

      <!-- 加入学习任务打卡 / 打卡完成 / 状态调整 -->
      <div class="wnd-actions">
        <el-button type="primary" :loading="busy" @click="onCheckin">
          {{ node.status === 'done' ? '撤销打卡' : '添加进学习任务打卡' }}
        </el-button>
        <el-button v-if="node.status === 'todo'" @click="setStatus('doing')">标记进行中</el-button>
        <el-button v-if="node.status === 'doing'" type="success" @click="setStatus('done')">标记完成</el-button>
      </div>
      <p class="wnd-foot">打卡后会同步到今日任务、学习周报与连续打卡统计。</p>
    </div>
  </ResponsivePopup>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { ElMessage } from 'element-plus'
import ResponsivePopup from '@/components/common/ResponsivePopup.vue'
import type { WorkflowNode } from '@/api/workflow'
import { updateTask, createCheckin, recordTask } from '@/api/plan'

const props = defineProps<{
  modelValue: boolean
  node: WorkflowNode | null
}>()
const emit = defineEmits<{
  (e: 'update:modelValue', v: boolean): void
  (e: 'open-platform', platformId: number): void
  (e: 'changed'): void
}>()

const busy = ref(false)
function statusLabel(s: string) {
  return s === 'done' ? '已完成' : s === 'doing' ? '进行中' : '待办'
}

async function onCheckin() {
  const n = props.node
  if (!n) return
  busy.value = true
  try {
    if (n.status === 'done') {
      await updateTask(n.task_id, { status: 'todo' })
      ElMessage.success('已撤销完成状态')
    } else if (n.platform_id || n.metric !== 'minutes') {
      // 绑定了外部平台或按题数/得分计量的任务：记一条达标记录，自动完成并打卡
      await recordTask(n.task_id, {
        metric: n.metric as any,
        value: n.target_value || 1,
        passed: true,
        platform_id: n.platform_id || undefined,
        note: '工作流节点打卡',
      })
      ElMessage.success('已加入学习任务并打卡完成')
    } else {
      // 普通任务：更新状态并记一次打卡
      await updateTask(n.task_id, { status: 'done' })
      await createCheckin({ plan_id: n.plan_id, task_id: n.task_id, minutes: n.estimated_minutes || 30, note: '工作流节点打卡' })
      ElMessage.success('已加入学习任务并打卡完成')
    }
    emit('changed')
    emit('update:modelValue', false)
  } catch {
    ElMessage.warning('打卡失败，请稍后重试')
  } finally {
    busy.value = false
  }
}

async function setStatus(status: string) {
  const n = props.node
  if (!n) return
  try {
    await updateTask(n.task_id, { status })
    ElMessage.success('状态已更新')
    emit('changed')
    emit('update:modelValue', false)
  } catch { ElMessage.warning('状态更新失败') }
}
</script>

<style scoped>
.wnd { display: flex; flex-direction: column; gap: 14px; }
.wnd-status { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.wnd-chip { border-radius: 999px; padding: 3px 10px; font-size: 11px; background: #eef0f2; color: #5b6470; }
.wnd-chip.is-doing { background: #eef3ff; color: #3563d9; }
.wnd-chip.is-done { background: #e8f8ef; color: #1f7a4d; }
.wnd-meta { font-size: 11px; color: var(--stu-muted, #8b939e); }
.wnd-desc { margin: 0; font-size: 12.5px; line-height: 1.6; color: var(--stu-ink-2, #5b6470); }
.wnd-progress-head { display: flex; justify-content: space-between; font-size: 11.5px; color: var(--stu-ink-2, #5b6470); margin-bottom: 6px; }
.wnd-progress-head b { color: var(--stu-primary, #4d6bfe); }
.wnd-sec h4 { margin: 0 0 8px; font-size: 12.5px; color: var(--stu-ink, #14171a); }
.wnd-plats { display: flex; flex-direction: column; gap: 6px; }
.wnd-plat { display: flex; align-items: center; gap: 8px; border: 1px solid var(--stu-border, #e9ebee); background: var(--stu-surface-soft, #fbfcfe); border-radius: 10px; padding: 8px 10px; cursor: pointer; text-align: left; }
.wnd-plat:hover { border-color: var(--stu-primary, #4d6bfe); }
.wnd-plat-logo { width: 26px; height: 26px; border-radius: 8px; background: rgba(77,107,254,.1); color: var(--stu-primary, #4d6bfe); display: flex; align-items: center; justify-content: center; font-size: 12px; font-weight: 700; flex: none; }
.wnd-plat-name { font-size: 12px; font-weight: 600; color: var(--stu-ink, #14171a); }
.wnd-plat-reason { font-size: 10px; color: var(--stu-muted, #8b939e); background: var(--stu-border, #eef0f2); border-radius: 999px; padding: 1px 6px; }
.wnd-plat-go { margin-left: auto; font-size: 10.5px; color: var(--stu-primary, #4d6bfe); }
.wnd-hint { margin: 0; font-size: 11px; color: var(--stu-muted, #8b939e); }
.wnd-actions { display: flex; gap: 8px; flex-wrap: wrap; }
.wnd-foot { margin: 0; font-size: 10.5px; color: var(--stu-muted, #8b939e); }
html.dark .wnd-plat { background: #1a1d23; border-color: #2a2f39; }
html.dark .wnd-plat-name { color: #e8ecf2; }
html.dark .wnd-chip { background: #262b34; color: #c6ccd6; }
</style>
