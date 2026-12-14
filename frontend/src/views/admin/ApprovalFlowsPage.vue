<template>
  <div class="af-page" :class="{ 'is-embedded': embedded }">
    <header v-if="!embedded" class="af-head">
      <div>
        <h1>审批流程</h1>
        <p>配置请假、办事、材料归档的审批节点；支持多级、或签与会签。</p>
      </div>
      <div class="af-summary">
        <b>{{ rows.filter(r => r.enabled).length }}</b>
        <span>/ {{ rows.length }} 类业务已启用</span>
      </div>
    </header>

    <div v-loading="loading" class="af-grid">
      <article v-for="row in rows" :key="row.business_type" class="af-card" :class="{ 'is-off': !row.enabled }">
        <div class="af-card-head">
          <span class="af-glyph" :style="{ background: row.tint, color: row.color }">{{ row.glyph }}</span>
          <div class="af-card-title">
            <b>{{ row.label }}</b>
            <span>{{ row.name }}</span>
          </div>
          <span class="af-status" :class="{ 'is-on': row.enabled }">{{ row.enabled ? '已启用' : '已停用' }}</span>
        </div>

        <div class="af-brief">
          <div class="af-brief-flow">
            <span class="af-brief-chip is-start">提交</span>
            <template v-if="row.nodes.length">
              <template v-for="node in row.nodes" :key="node.seq">
                <span class="af-brief-arrow">→</span>
                <span class="af-brief-chip">{{ node.name }}</span>
              </template>
            </template>
            <template v-else>
              <span class="af-brief-arrow">→</span>
              <span class="af-brief-chip is-default">默认单级审批</span>
            </template>
            <span class="af-brief-arrow">→</span>
            <span class="af-brief-chip is-end">完成</span>
          </div>
          <p class="af-brief-note">
            {{ row.nodes.length || 1 }} 级审批 · 在画布中拖拽节点、增删步骤，保存后立即生效
          </p>
        </div>

        <button type="button" class="af-edit" @click="openEditor(row)">打开流程画布 →</button>
      </article>
    </div>

    <el-dialog
      v-model="dialog"
      class="af-canvas-dialog"
      :title="`可视化配置 · ${currentLabel}审批流程`"
      width="1060px"
      top="3vh"
      destroy-on-close
    >
      <div class="af-editor-top">
        <div class="af-editor-field">
          <label>流程名称</label>
          <el-input v-model="form.name" maxlength="60" placeholder="如：请假审批流程" />
        </div>
        <div class="af-editor-field is-switch">
          <label>启用</label>
          <el-switch v-model="form.enabled" />
        </div>
        <span class="af-form-tip">停用后该业务回退到默认单级审批</span>
      </div>

      <ApprovalFlowCanvas v-model:nodes="form.nodes" />

      <template #footer>
        <el-button @click="dialog = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存流程</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import {
  getApprovalFlows, saveApprovalFlow,
  type ApprovalFlow, type ApprovalFlowNode,
} from '@/api/approval'
import ApprovalFlowCanvas from './ApprovalFlowCanvas.vue'

/** 以页签内容嵌入审批中心时隐藏自带页头与外边距 */
defineProps<{ embedded?: boolean }>()

interface FlowRow extends ApprovalFlow {
  label: string
  glyph: string
  color: string
  tint: string
  enabled: boolean
  nodes: ApprovalFlowNode[]
}

const businessMeta = [
  { business_type: 'leave', label: '请假申请', glyph: '假', color: '#4d6bfe', tint: '#eef2ff' },
  { business_type: 'ticket', label: '办事工单', glyph: '办', color: '#0f766e', tint: '#ecfdf5' },
  { business_type: 'material', label: '材料归档', glyph: '材', color: '#b45309', tint: '#fffaeb' },
]

const DEFAULT_NODES: Record<string, ApprovalFlowNode[]> = {
  leave: [{ seq: 1, name: '管理员审批', approver_type: 'admin', mode: 'any' }],
  ticket: [{ seq: 1, name: '管理员审批', approver_type: 'admin', mode: 'any' }],
  material: [{ seq: 1, name: '管理员归档审核', approver_type: 'admin', mode: 'any' }],
}

const loading = ref(false)
const saving = ref(false)
const dialog = ref(false)
const flows = ref<ApprovalFlow[]>([])
const currentType = ref('leave')
const form = reactive<{ name: string; enabled: boolean; nodes: ApprovalFlowNode[] }>({
  name: '默认流程',
  enabled: true,
  nodes: [],
})

const currentLabel = computed(
  () => businessMeta.find((b) => b.business_type === currentType.value)?.label || '',
)

const rows = computed<FlowRow[]>(() =>
  businessMeta.map((meta) => {
    const flow = flows.value.find((f) => f.business_type === meta.business_type)
    return {
      id: flow?.id || 0,
      business_type: meta.business_type,
      name: flow?.name || '默认流程',
      enabled: flow?.enabled ?? true,
      nodes: flow?.nodes?.length ? flow.nodes : DEFAULT_NODES[meta.business_type] || [],
      label: meta.label,
      glyph: meta.glyph,
      color: meta.color,
      tint: meta.tint,
    }
  }),
)

async function load() {
  loading.value = true
  try {
    flows.value = await getApprovalFlows()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '审批流程加载失败')
  } finally {
    loading.value = false
  }
}

function openEditor(row: FlowRow) {
  currentType.value = row.business_type
  form.name = row.name || '默认流程'
  form.enabled = row.enabled
  form.nodes = (row.nodes.length ? row.nodes : DEFAULT_NODES[row.business_type] || []).map((n, i) => ({
    ...n,
    seq: i + 1,
  }))
  dialog.value = true
}

async function save() {
  if (!form.name.trim()) {
    ElMessage.warning('请填写流程名称')
    return
  }
  for (const node of form.nodes) {
    if (!node.name.trim()) {
      ElMessage.warning('每个节点都需要填写名称')
      return
    }
    if (node.approver_type === 'user' && !node.approver_id) {
      ElMessage.warning('指定管理员节点需要填写用户 ID')
      return
    }
  }
  saving.value = true
  try {
    await saveApprovalFlow(currentType.value, {
      name: form.name.trim(),
      enabled: form.enabled,
      nodes: form.nodes.map((n, i) => ({
        seq: i + 1,
        name: n.name.trim(),
        approver_type: ['admin', 'user'].includes(n.approver_type) ? n.approver_type : 'admin',
        approver_id: n.approver_type === 'user' ? n.approver_id : null,
        approver_role: null,
        mode: n.mode,
        pos_x: n.pos_x ?? null,
        pos_y: n.pos_y ?? null,
      })),
    })
    ElMessage.success('审批流程已保存')
    dialog.value = false
    await load()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '保存失败')
  } finally {
    saving.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.af-page { padding: 24px; max-width: 1280px; margin: 0 auto; }
.af-page.is-embedded { padding: 4px 0 0; max-width: none; }
.af-head { display: flex; align-items: flex-end; justify-content: space-between; gap: 20px; margin-bottom: 18px; }
.af-head h1 { margin: 0; color: #14171a; font-size: 24px; }
.af-head p { margin: 6px 0 0; color: #6b7280; font-size: 13px; line-height: 1.6; }
.af-summary { flex-shrink: 0; color: #9aa0a6; font-size: 12px; }
.af-summary b { color: #111318; font-size: 22px; }

.af-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(230px, 1fr));
  gap: 12px;
}
.af-card {
  display: flex;
  flex-direction: column;
  min-height: 180px;
  padding: 18px;
  border: 1px solid #e9ebee;
  border-radius: 16px;
  background: #fff;
  box-shadow: 0 1px 2px rgba(17, 19, 24, .04);
  transition: box-shadow .2s ease, transform .2s ease;
}
.af-card:hover { transform: translateY(-1px); box-shadow: 0 8px 24px rgba(17, 19, 24, .06); }
.af-card.is-off { opacity: .72; }
.af-card-head { display: flex; align-items: center; gap: 10px; }
.af-glyph {
  display: grid;
  place-items: center;
  width: 38px;
  height: 38px;
  border-radius: 11px;
  font-size: 14px;
  font-weight: 700;
}
.af-card-title { display: flex; flex: 1; flex-direction: column; gap: 2px; min-width: 0; }
.af-card-title b { color: #111318; font-size: 14px; }
.af-card-title span { overflow: hidden; color: #9aa0a6; font-size: 11.5px; text-overflow: ellipsis; white-space: nowrap; }
.af-status {
  flex-shrink: 0;
  padding: 3px 8px;
  border-radius: 999px;
  background: #f2f3f5;
  color: #9aa0a6;
  font-size: 10.5px;
}
.af-status.is-on { background: #ecfdf3; color: #16a34a; }

.af-brief { margin: 14px 0 10px; }
.af-brief-flow { display: flex; align-items: center; flex-wrap: wrap; gap: 5px; }
.af-brief-chip {
  max-width: 132px;
  padding: 3px 9px;
  border-radius: 999px;
  background: #f1f5f9;
  color: #475569;
  font-size: 11px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.af-brief-chip.is-start { background: #eff6ff; color: #2563eb; }
.af-brief-chip.is-end { background: #ecfdf3; color: #16a34a; }
.af-brief-chip.is-default { border: 1px dashed #cbd5e1; background: #fff; color: #94a3b8; }
.af-brief-arrow { color: #cbd5e1; font-size: 11px; }
.af-brief-note { margin: 9px 0 0; color: #9aa0a6; font-size: 10.5px; line-height: 1.5; }
.af-card.is-off .af-brief { opacity: .55; }
.af-editor-top {
  display: flex;
  align-items: flex-end;
  gap: 16px;
  flex-wrap: wrap;
  margin-bottom: 12px;
  padding: 12px 14px;
  background: #f8fafc;
  border: 1px solid #eef2f7;
  border-radius: 10px;
}
.af-editor-field { display: flex; flex-direction: column; gap: 4px; }
.af-editor-field label { color: #6b7280; font-size: 11.5px; }
.af-editor-field :deep(.el-input) { width: 260px; }
.af-editor-field.is-switch { align-items: flex-start; }
.af-page :deep(.af-editor-top + .fc-wrap) { margin-top: 0; }
.af-page :deep(.el-dialog__body) { padding-top: 10px; }
.af-edit {
  align-self: flex-start;
  border: 0;
  background: none;
  padding: 0;
  color: #4d6bfe;
  font-family: inherit;
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
}
.af-edit:hover { text-decoration: underline; text-underline-offset: 3px; }

.af-form-tip { margin-left: 10px; color: #9aa0a6; font-size: 11.5px; }
.af-editor-head { display: flex; align-items: flex-end; justify-content: space-between; gap: 12px; margin: 4px 0 10px; }
.af-editor-head b { display: block; color: #111318; font-size: 13px; }
.af-editor-head span { display: block; margin-top: 3px; color: #9aa0a6; font-size: 11.5px; }
.af-editor { display: flex; flex-direction: column; gap: 10px; max-height: 48vh; overflow-y: auto; padding-right: 2px; }
.af-editor-node {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  padding: 12px;
  border: 1px solid #eef0f3;
  border-radius: 12px;
  background: #fbfcfd;
}
.af-editor-seq {
  display: grid;
  place-items: center;
  width: 24px;
  height: 24px;
  margin-top: 6px;
  border-radius: 50%;
  background: #111318;
  color: #fff;
  font-size: 10px;
  font-weight: 700;
}
.af-editor-fields { display: flex; flex: 1; flex-direction: column; gap: 8px; min-width: 0; }
.af-editor-row { display: flex; flex-wrap: wrap; gap: 8px; }
.af-node-del {
  margin-top: 7px;
  border: 0;
  background: none;
  color: #9aa0a6;
  font-family: inherit;
  font-size: 11.5px;
  cursor: pointer;
}
.af-node-del:hover:not(:disabled) { color: #dc2626; }
.af-node-del:disabled { opacity: .35; cursor: not-allowed; }

@media (max-width: 767px) {
  .af-page { padding: 16px; }
  .af-head { flex-direction: column; align-items: stretch; }
  .af-grid { grid-template-columns: 1fr; }
  .af-editor-row > * { width: 100% !important; }
}
</style>
<style>
/* 画布弹窗需要比全局 66vh 更高的可用高度（Element Plus 弹窗挂载在 body 下，需全局样式） */
.af-canvas-dialog { max-height: calc(100vh - 24px) !important; }
.af-canvas-dialog .el-dialog__body { max-height: none; overflow: visible; }
</style>
