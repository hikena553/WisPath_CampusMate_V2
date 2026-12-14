<!-- 可视化审批流程画布：节点拖拽、画布平移缩放、增删节点、连线 -->
<template>
  <div class="fc-wrap">
    <div class="fc-toolbar">
      <el-button size="small" type="primary" plain :icon="Plus" @click="addNode">添加审批节点</el-button>
      <span class="fc-tip">拖动节点调整位置 · 拖动画布平移 · 滚轮缩放</span>
      <span class="fc-spacer"></span>
      <el-button size="small" @click="zoomBy(-0.1)">−</el-button>
      <span class="fc-zoom">{{ Math.round(zoom * 100) }}%</span>
      <el-button size="small" @click="zoomBy(0.1)">＋</el-button>
      <el-button size="small" @click="resetView">重置视图</el-button>
    </div>

    <div class="fc-body">
      <div ref="viewportRef" class="fc-viewport" @pointerdown="onViewportDown" @wheel.prevent="onWheel">
        <div class="fc-world" :style="worldStyle">
          <svg class="fc-links" :width="WORLD_W" :height="WORLD_H">
            <defs>
              <marker id="fc-arrow" markerWidth="8" markerHeight="8" refX="7" refY="4" orient="auto">
                <path d="M0,0 L8,4 L0,8 z" fill="#94a3b8" />
              </marker>
            </defs>
            <path v-for="(link, i) in links" :key="i" :d="link" class="fc-link" marker-end="url(#fc-arrow)" />
          </svg>

          <div class="fc-terminal fc-start" :style="{ left: `${startPos.x}px`, top: `${startPos.y}px` }">提交申请</div>

          <div
            v-for="(node, idx) in nodes"
            :key="idx"
            class="fc-node"
            :class="{ selected: selectedIndex === idx }"
            :style="nodeStyle(node)"
            @pointerdown.stop="onNodeDown($event, idx)"
          >
            <div class="fc-node-head">
              <span class="fc-node-seq">{{ idx + 1 }}</span>
              <span class="fc-node-name">{{ node.name || '未命名节点' }}</span>
              <span class="fc-node-mode">{{ modeLabel(node.mode) }}</span>
            </div>
            <div class="fc-node-meta">{{ approverLabel(node) }}</div>
          </div>

          <div class="fc-terminal fc-end" :style="{ left: `${endPos.x}px`, top: `${endPos.y}px` }">审批完成</div>
        </div>
      </div>

      <aside class="fc-inspector">
        <template v-if="selectedNode">
          <div class="fc-inspector-head">
            <b>第 {{ (selectedIndex ?? 0) + 1 }} 级审批</b>
            <span>共 {{ nodes.length }} 级</span>
          </div>
          <el-form label-position="top" size="small" class="fc-form">
            <el-form-item label="节点名称">
              <el-input v-model="selectedNode.name" maxlength="40" placeholder="如：管理员审批" />
            </el-form-item>
            <el-form-item label="审批人">
              <el-select v-model="selectedNode.approver_type" style="width: 100%" @change="onApproverType">
                <el-option label="管理员" value="admin" />
                <el-option label="指定管理员" value="user" />
              </el-select>
            </el-form-item>
            <el-form-item v-if="selectedNode.approver_type === 'user'" label="用户 ID">
              <el-input-number v-model="selectedNode.approver_id" :min="1" style="width: 100%" />
            </el-form-item>
            <el-form-item label="签批方式">
              <el-radio-group v-model="selectedNode.mode">
                <el-radio-button value="any">或签</el-radio-button>
                <el-radio-button value="all">会签</el-radio-button>
              </el-radio-group>
            </el-form-item>
          </el-form>
          <div class="fc-inspector-actions">
            <el-button size="small" :disabled="(selectedIndex ?? 0) <= 0" @click="moveNode(-1)">上移</el-button>
            <el-button size="small" :disabled="(selectedIndex ?? 0) >= nodes.length - 1" @click="moveNode(1)">下移</el-button>
            <el-button size="small" type="danger" plain :disabled="nodes.length <= 1" @click="removeNode">删除节点</el-button>
          </div>
        </template>
        <div v-else class="fc-empty">点击画布中的节点进行配置</div>
      </aside>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { Plus } from '@element-plus/icons-vue'
import type { ApprovalFlowNode } from '@/api/approval'

const nodes = defineModel<ApprovalFlowNode[]>('nodes', { required: true })

const WORLD_W = 2400
const WORLD_H = 1400
const NODE_W = 180
const NODE_H = 76
const GAP = 220

const viewportRef = ref<HTMLElement | null>(null)
const selectedIndex = ref<number>(0)
const zoom = ref(1)
const pan = reactive({ x: 0, y: 0 })

const worldStyle = computed(() => ({
  transform: `translate(${pan.x}px, ${pan.y}px) scale(${zoom.value})`,
}))

const selectedNode = computed<ApprovalFlowNode | null>(() => {
  const idx = selectedIndex.value
  return nodes.value[idx] ?? null
})

const startPos = computed(() => {
  const first = nodes.value[0]
  return {
    x: Math.max(20, (first?.pos_x ?? 180) - 130),
    y: (first?.pos_y ?? 150) + 18,
  }
})

const endPos = computed(() => {
  const last = nodes.value[nodes.value.length - 1]
  return {
    x: Math.min(WORLD_W - 120, (last?.pos_x ?? 180) + NODE_W + 50),
    y: (last?.pos_y ?? 150) + 18,
  }
})

function nodeStyle(node: ApprovalFlowNode) {
  return {
    left: `${node.pos_x ?? 180}px`,
    top: `${node.pos_y ?? 150}px`,
  }
}

function curve(x1: number, y1: number, x2: number, y2: number) {
  const dx = Math.max(40, Math.abs(x2 - x1) * 0.5)
  return `M ${x1} ${y1} C ${x1 + dx} ${y1}, ${x2 - dx} ${y2}, ${x2} ${y2}`
}

const links = computed<string[]>(() => {
  const list = nodes.value
  if (!list.length) return []
  const out: string[] = []
  const first = list[0]
  out.push(curve(startPos.value.x + 100, startPos.value.y + 20, first.pos_x ?? 180, (first.pos_y ?? 150) + NODE_H / 2))
  for (let i = 0; i < list.length - 1; i += 1) {
    const a = list[i]
    const b = list[i + 1]
    out.push(curve(
      (a.pos_x ?? 180) + NODE_W, (a.pos_y ?? 150) + NODE_H / 2,
      b.pos_x ?? 180, (b.pos_y ?? 150) + NODE_H / 2,
    ))
  }
  const last = list[list.length - 1]
  out.push(curve(
    (last.pos_x ?? 180) + NODE_W, (last.pos_y ?? 150) + NODE_H / 2,
    endPos.value.x, endPos.value.y + 20,
  ))
  return out
})

function approverLabel(node: ApprovalFlowNode) {
  if (node.approver_type === 'admin') return '管理员'
  if (node.approver_type === 'tutor' || node.approver_type === 'teacher' || node.approver_type === 'role') return '管理员代审'
  return node.approver_id ? `管理员 #${node.approver_id}` : '指定管理员'
}
function modeLabel(mode: string) {
  return mode === 'all' ? '会签' : '或签'
}

function onApproverType() {
  const node = selectedNode.value
  if (!node) return
  if (node.approver_type !== 'user') node.approver_id = null
  node.approver_role = null
}

function resequence(list: ApprovalFlowNode[] = nodes.value) {
  list.forEach((n, i) => { n.seq = i + 1 })
}

function layout() {
  nodes.value.forEach((n, i) => {
    if (n.pos_x == null) n.pos_x = 180 + i * GAP
    if (n.pos_y == null) n.pos_y = 160
    if (n.mode !== 'all') n.mode = 'any'
    n.seq = i + 1
  })
  if (nodes.value.length) selectedIndex.value = Math.min(selectedIndex.value, nodes.value.length - 1)
}

function addNode() {
  const last = nodes.value[nodes.value.length - 1]
  const node: ApprovalFlowNode = {
    seq: nodes.value.length + 1,
    name: `第 ${nodes.value.length + 1} 级审批`,
    approver_type: 'admin',
    approver_id: null,
    approver_role: null,
    mode: 'any',
    pos_x: last ? (last.pos_x ?? 180) + GAP : 180,
    pos_y: last?.pos_y ?? 160,
  }
  const next = [...nodes.value, node]
  resequence(next)
  nodes.value = next
  selectedIndex.value = next.length - 1
}

function removeNode() {
  if (nodes.value.length <= 1) return
  const idx = selectedIndex.value
  const next = nodes.value.filter((_, i) => i !== idx)
  resequence(next)
  nodes.value = next
  selectedIndex.value = Math.max(0, Math.min(idx, next.length - 1))
}

function moveNode(direction: -1 | 1) {
  const i = selectedIndex.value
  const j = i + direction
  if (i < 0 || j < 0 || j >= nodes.value.length) return
  const list = [...nodes.value]
  const a = list[i]
  const b = list[j]
  // 交换顺序的同时交换画布位置，保证视觉顺序与审批顺序一致
  const ax = a.pos_x
  const ay = a.pos_y
  a.pos_x = b.pos_x
  a.pos_y = b.pos_y
  b.pos_x = ax
  b.pos_y = ay
  list[i] = b
  list[j] = a
  resequence(list)
  nodes.value = list
  selectedIndex.value = j
}

// ===== 节点拖拽 =====
let drag: { index: number; startX: number; startY: number; origX: number; origY: number } | null = null

function onNodeDown(e: PointerEvent, index: number) {
  if (e.button !== 0) return
  selectedIndex.value = index
  const node = nodes.value[index]
  drag = {
    index,
    startX: e.clientX,
    startY: e.clientY,
    origX: node.pos_x ?? 180,
    origY: node.pos_y ?? 150,
  }
  window.addEventListener('pointermove', onDragMove)
  window.addEventListener('pointerup', onDragEnd)
  e.preventDefault()
}

function onDragMove(e: PointerEvent) {
  if (!drag) return
  const node = nodes.value[drag.index]
  if (!node) return
  const dx = (e.clientX - drag.startX) / zoom.value
  const dy = (e.clientY - drag.startY) / zoom.value
  node.pos_x = Math.round(Math.max(20, Math.min(WORLD_W - NODE_W - 20, drag.origX + dx)))
  node.pos_y = Math.round(Math.max(20, Math.min(WORLD_H - NODE_H - 20, drag.origY + dy)))
}

function onDragEnd() {
  drag = null
  window.removeEventListener('pointermove', onDragMove)
  window.removeEventListener('pointerup', onDragEnd)
}

// ===== 画布平移 =====
let panning: { startX: number; startY: number; origX: number; origY: number } | null = null

function onViewportDown(e: PointerEvent) {
  if (e.button !== 0) return
  const target = e.target as HTMLElement
  if (target.closest('.fc-node') || target.closest('.fc-terminal')) return
  panning = { startX: e.clientX, startY: e.clientY, origX: pan.x, origY: pan.y }
  window.addEventListener('pointermove', onPanMove)
  window.addEventListener('pointerup', onPanEnd)
  e.preventDefault()
}

function onPanMove(e: PointerEvent) {
  if (!panning) return
  pan.x = panning.origX + (e.clientX - panning.startX)
  pan.y = panning.origY + (e.clientY - panning.startY)
}

function onPanEnd() {
  panning = null
  window.removeEventListener('pointermove', onPanMove)
  window.removeEventListener('pointerup', onPanEnd)
}

function zoomBy(delta: number) {
  zoom.value = Math.min(1.5, Math.max(0.5, Math.round((zoom.value + delta) * 100) / 100))
}

function onWheel(e: WheelEvent) {
  zoomBy(e.deltaY > 0 ? -0.08 : 0.08)
}

function resetView() {
  pan.x = 0
  pan.y = 0
  zoom.value = 1
}

onMounted(layout)
onBeforeUnmount(() => {
  window.removeEventListener('pointermove', onDragMove)
  window.removeEventListener('pointerup', onDragEnd)
  window.removeEventListener('pointermove', onPanMove)
  window.removeEventListener('pointerup', onPanEnd)
})
</script>

<style scoped>
.fc-wrap { display: flex; flex-direction: column; gap: 10px; }
.fc-toolbar { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.fc-tip { color: #9aa0a6; font-size: 11.5px; }
.fc-spacer { flex: 1; }
.fc-zoom { color: #64748b; font-size: 12px; min-width: 38px; text-align: center; }

.fc-body { display: flex; gap: 12px; align-items: stretch; }
.fc-viewport {
  position: relative;
  flex: 1;
  height: clamp(320px, calc(100vh - 300px), 520px);
  overflow: hidden;
  border: 1px solid #e8edf5;
  border-radius: 12px;
  background: #f7f9fc;
  cursor: grab;
  user-select: none;
  touch-action: none;
}
.fc-viewport:active { cursor: grabbing; }
.fc-world {
  position: absolute;
  left: 0;
  top: 0;
  width: 2400px;
  height: 1400px;
  transform-origin: 0 0;
  background-image: radial-gradient(#dbe3ef 1px, transparent 1px);
  background-size: 20px 20px;
}
.fc-links { position: absolute; left: 0; top: 0; pointer-events: none; }
.fc-link { fill: none; stroke: #94a3b8; stroke-width: 1.6; }

.fc-terminal {
  position: absolute;
  width: 100px;
  height: 40px;
  display: flex;
  align-items: center;
  justify-content: center;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 600;
  letter-spacing: .5px;
}
.fc-start { background: #eff6ff; color: #2563eb; border: 1px solid #bfdbfe; }
.fc-end { background: #ecfdf3; color: #16a34a; border: 1px solid #bbf7d0; }

.fc-node {
  position: absolute;
  width: 180px;
  height: 76px;
  padding: 9px 11px;
  border: 1px solid #dfe6f0;
  border-radius: 12px;
  background: #fff;
  box-shadow: 0 2px 6px rgba(15, 23, 42, .05);
  cursor: grab;
  transition: border-color .15s ease, box-shadow .15s ease;
}
.fc-node:hover { border-color: #bfd3f5; }
.fc-node.selected {
  border-color: #4d6bfe;
  box-shadow: 0 0 0 3px rgba(77, 107, 254, .14), 0 6px 18px rgba(77, 107, 254, .12);
}
.fc-node:active { cursor: grabbing; }
.fc-node-head { display: flex; align-items: center; gap: 6px; }
.fc-node-seq {
  display: grid;
  place-items: center;
  width: 20px;
  height: 20px;
  flex-shrink: 0;
  border-radius: 50%;
  background: #eef2ff;
  color: #4d6bfe;
  font-size: 10px;
  font-weight: 700;
}
.fc-node-name {
  flex: 1;
  min-width: 0;
  color: #111318;
  font-size: 12.5px;
  font-weight: 600;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.fc-node-mode {
  flex-shrink: 0;
  padding: 1px 6px;
  border-radius: 999px;
  background: #f2f3f5;
  color: #9aa0a6;
  font-size: 9.5px;
}
.fc-node-meta { margin-top: 7px; color: #9aa0a6; font-size: 10.5px; }

.fc-inspector {
  width: 250px;
  flex-shrink: 0;
  padding: 14px;
  border: 1px solid #eef2f7;
  border-radius: 12px;
  background: #fff;
  overflow-y: auto;
  max-height: clamp(320px, calc(100vh - 300px), 520px);
}
.fc-inspector-head { display: flex; align-items: baseline; justify-content: space-between; margin-bottom: 10px; }
.fc-inspector-head b { color: #111318; font-size: 13px; }
.fc-inspector-head span { color: #9aa0a6; font-size: 11px; }
.fc-form :deep(.el-form-item) { margin-bottom: 12px; }
.fc-form :deep(.el-form-item__label) { color: #6b7280; font-size: 11.5px; padding-bottom: 4px; }
.fc-inspector-actions { display: flex; flex-direction: column; gap: 6px; margin-top: 4px; }
.fc-inspector-actions :deep(.el-button + .el-button) { margin-left: 0; }
.fc-empty { color: #9aa0a6; font-size: 12px; line-height: 1.7; padding-top: 8px; }

@media (max-width: 900px) {
  .fc-body { flex-direction: column; }
  .fc-inspector { width: auto; max-height: none; }
  .fc-viewport { height: 360px; }
}
</style>