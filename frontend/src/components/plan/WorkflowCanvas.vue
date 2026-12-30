<template>
  <div class="wf">
    <!-- 顶部：搜索框 + 节点/关系统计 -->
    <div class="wf-toolbar">
      <div class="wf-search">
        <el-icon :size="14"><Search /></el-icon>
        <input v-model="keyword" type="text" placeholder="搜索节点（任务 / 标签 / 平台）…" />
        <button v-if="keyword" type="button" class="wf-x" @click="keyword = ''">×</button>
      </div>
      <span class="wf-stat">{{ graph?.stats.node_count || 0 }} 节点 · {{ graph?.stats.edge_count || 0 }} 关系 · 待完成 {{ graph?.stats.pending || 0 }}</span>
    </div>

    <!-- 空态 -->
    <div v-if="!loading && !graph?.nodes.length" class="wf-empty">
      <b>还没有拆分的工作节点</b>
      <p>先给这个计划添加任务，或用「AI 生成」拆解，节点会自动呈现在这里。</p>
      <slot name="empty-action" />
    </div>

    <!-- 关系画布：散点圆形节点 + 细线连接 -->
    <template v-else>
      <div ref="viewportRef" class="wf-viewport" @pointerdown="onViewportDown" @wheel="onWheel">
        <div class="wf-world" :style="worldStyle">
          <svg class="wf-links" :width="WORLD_W" :height="WORLD_H">
            <path
              v-for="(link, i) in links" :key="i"
              :d="link.d" class="wf-link"
              :class="{ 'is-hot': link.hot, 'is-dim': hoverId && !link.hot }"
            />
          </svg>

          <!-- 根节点（最终目标，居中） -->
          <div
            class="wf-node wf-root"
            :style="{ left: rootPos.x + 'px', top: rootPos.y + 'px' }"
            :class="{ 'is-hot': hoverId === 'root', 'is-dim': !!hoverId && hoverId !== 'root' }"
            @pointerenter="hoverId = 'root'"
            @pointerleave="hoverId = null"
            @click.stop="openRoot"
          >
            <span class="wf-root-dot"></span>
            <b class="wf-root-label">{{ graph?.root.title }}</b>
            <span class="wf-root-sub">{{ graph?.root.done_rate }}% · {{ graph?.root.task_total }} 子任务</span>
          </div>

          <!-- 普通任务节点：围绕中心根节点环形扩散 -->
          <div
            v-for="node in filteredNodes" :key="node.task_id"
            class="wf-node wf-task"
            :class="[
              'dot-' + node.status,
              layoutSide(node.task_id),
              { 'is-self': hoverId === node.task_id,
                'is-adj': hoverId !== node.task_id && isAdjacent(node.task_id),
                'is-dim': !!hoverId && hoverId !== node.task_id && !isAdjacent(node.task_id),
                'is-match': keyword && matchesKeyword(node) }
            ]"
            :style="{ left: layoutMap.get(node.task_id)?.x + 'px', top: layoutMap.get(node.task_id)?.y + 'px' }"
            @pointerdown.stop="onNodeDown($event, node)"
            @pointerenter="hoverId = node.task_id"
            @pointerleave="hoverId = null"
            @click.stop="onNodeClick(node)"
          >
            <span class="wf-dot"></span>
            <span class="wf-label">{{ node.title }}</span>
          </div>
        </div>
      </div>

      <!-- 底部提问条（占位样式，后续接 AI 对话） -->
      <div class="wf-askbar">
        <input v-model="askInput" type="text" placeholder="有什么 / 有什么局限 / 谁提出的…" @keyup.enter="onAsk" />
        <button type="button" class="wf-ask-btn" @click="onAsk">提问</button>
      </div>
    </template>
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onMounted, reactive, ref, watch } from 'vue'
import { Search } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { getWorkflow, saveWorkflowNodes, type WorkflowGraph, type WorkflowNode } from '@/api/workflow'

const props = defineProps<{ planId: number }>()
const emit = defineEmits<{
  (e: 'open-node', node: WorkflowNode): void
  (e: 'open-root'): void
  (e: 'changed'): void
}>()

const WORLD_W = 1400
const WORLD_H = 820
const NODE_R = 13
const ROOT_R = 24

const graph = ref<WorkflowGraph | null>(null)
const loading = ref(false)
const keyword = ref('')
const hoverId = ref<number | string | null>(null)
const askInput = ref('')
const zoom = ref(1)
const pan = reactive({ x: 0, y: 0 })
const viewportRef = ref<HTMLElement | null>(null)

const CX = WORLD_W / 2
const CY = WORLD_H / 2

const worldStyle = computed(() => ({
  transform: `translate(${pan.x}px, ${pan.y}px) scale(${zoom.value})`,
  width: WORLD_W + 'px',
  height: WORLD_H + 'px',
}))
// 根节点固定在画布正中心
const rootPos = computed(() => ({ x: CX - ROOT_R, y: CY - ROOT_R }))

/** 放射环形布局：任务节点以根节点为圆心均匀分布在内外两层圆环上 */
function radialPos(i: number, total: number) {
  const angle = -Math.PI / 2 + (i / Math.max(1, total)) * Math.PI * 2
  const R = i % 2 === 0 ? 288 : 200
  return { x: CX + R * Math.cos(angle), y: CY + R * Math.sin(angle) }
}
const layoutMap = computed(() => {
  const m = new Map<number, { x: number; y: number }>()
  const nodes = graph.value?.nodes || []
  nodes.forEach((n, i) => m.set(n.task_id, radialPos(i, nodes.length)))
  return m
})
/** 节点在中心左/右侧，决定标签朝向，避免溢出画布 */
function layoutSide(taskId: number) {
  const p = layoutMap.value.get(taskId)
  return p && p.x > CX ? 'side-right' : 'side-left'
}

const filteredNodes = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  return (graph.value?.nodes || []).filter(n => {
    if (!kw) return true
    return [n.title, n.tags, n.platform_name, n.description]
      .filter(Boolean).join(' ').toLowerCase().includes(kw)
  })
})

function matchesKeyword(node: WorkflowNode) {
  const kw = keyword.value.trim().toLowerCase()
  if (!kw) return false
  return [node.title, node.tags, node.platform_name, node.description]
    .filter(Boolean).join(' ').toLowerCase().includes(kw)
}

/** 悬停点亮：根节点高亮所有节点；普通节点高亮其直接上下游 */
function isAdjacent(taskId: number) {
  if (hoverId.value === 'root') return true
  if (typeof hoverId.value !== 'number') return false
  return (graph.value?.edges || []).some(e =>
    (e.from_task_id === hoverId.value && e.to_task_id === taskId) ||
    (e.to_task_id === hoverId.value && e.from_task_id === taskId),
  )
}

function nodeCenter(taskId: number) {
  const p = layoutMap.value.get(taskId)
  if (!p) return null
  return { x: p.x + NODE_R, y: p.y + NODE_R }
}
function curve(x1: number, y1: number, x2: number, y2: number) {
  const dx = Math.max(40, Math.abs(x2 - x1) * 0.5)
  return `M ${x1} ${y1} C ${x1 + dx} ${y1}, ${x2 - dx} ${y2}, ${x2} ${y2}`
}

const links = computed(() => {
  const g = graph.value
  if (!g) return []
  const out: { d: string; hot: boolean }[] = []
  const hv = hoverId.value
  const rootC = { x: rootPos.value.x + ROOT_R, y: rootPos.value.y + ROOT_R }
  for (const e of g.edges) {
    const a = nodeCenter(e.from_task_id)
    const b = nodeCenter(e.to_task_id)
    if (!a || !b) continue
    const hot = hv === 'root' || hv === e.from_task_id || hv === e.to_task_id
    out.push({ d: curve(a.x, a.y, b.x, b.y), hot })
  }
  const hasIn = new Set(g.edges.map(e => e.to_task_id))
  for (const n of g.nodes) {
    if (hasIn.has(n.task_id)) continue
    const b = nodeCenter(n.task_id)
    if (!b) continue
    const hot = hv === 'root' || hv === n.task_id
    out.push({ d: curve(rootC.x, rootC.y, b.x, b.y), hot })
  }
  return out
})

async function load() {
  loading.value = true
  try {
    graph.value = await getWorkflow(props.planId)
    await nextTick()
    fitToViewport()
  } catch {
    graph.value = null
  } finally {
    loading.value = false
  }
}

/** 加载后按节点包围盒自动缩放并居中，使全部节点进入视口 */
function fitToViewport() {
  const g = graph.value
  const vp = viewportRef.value
  if (!g || !vp || !g.nodes.length) return
  const pts = [
    { x: rootPos.value.x + ROOT_R, y: rootPos.value.y + ROOT_R },
    ...g.nodes.map(n => {
      const p = layoutMap.value.get(n.task_id)!
      return { x: p.x + NODE_R, y: p.y + NODE_R }
    }),
  ]
  const minX = Math.min(...pts.map(p => p.x))
  const maxX = Math.max(...pts.map(p => p.x))
  const minY = Math.min(...pts.map(p => p.y))
  const maxY = Math.max(...pts.map(p => p.y))
  const boxW = Math.max(1, maxX - minX)
  const boxH = Math.max(1, maxY - minY)
  const pad = 70
  const vw = vp.clientWidth - pad * 2
  const vh = vp.clientHeight - pad * 2
  const z = Math.min(1.6, Math.max(0.5, Math.min(vw / boxW, vh / boxH)))
  zoom.value = +z.toFixed(2)
  const cx = (minX + maxX) / 2
  const cy = (minY + maxY) / 2
  pan.x = +(vp.clientWidth / 2 - cx * z).toFixed(1)
  pan.y = +(vp.clientHeight / 2 - cy * z).toFixed(1)
}
onMounted(load)
watch(() => props.planId, load)

function zoomBy(delta: number) {
  zoom.value = Math.max(0.5, Math.min(1.6, +(zoom.value + delta).toFixed(2)))
}
function onWheel(e: WheelEvent) {
  // 仅 Ctrl + 滚轮缩放；普通滚轮放行，便于页面/画布滑动
  if (!e.ctrlKey) return
  e.preventDefault()
  zoomBy(e.deltaY < 0 ? 0.08 : -0.08)
}

let panning: { startX: number; startY: number; origX: number; origY: number } | null = null
function onViewportDown(e: PointerEvent) {
  if (e.button !== 0) return
  if ((e.target as HTMLElement).closest('.wf-node')) return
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

let drag: { node: WorkflowNode; startX: number; startY: number; origX: number; origY: number; moved: boolean } | null = null
function onNodeDown(e: PointerEvent, node: WorkflowNode) {
  if (e.button !== 0) return
  drag = { node, startX: e.clientX, startY: e.clientY, origX: node.pos_x, origY: node.pos_y, moved: false }
  window.addEventListener('pointermove', onNodeDrag)
  window.addEventListener('pointerup', onNodeDragEnd)
}
function onNodeDrag(e: PointerEvent) {
  if (!drag) return
  const dx = (e.clientX - drag.startX) / zoom.value
  const dy = (e.clientY - drag.startY) / zoom.value
  if (Math.abs(dx) > 3 || Math.abs(dy) > 3) drag.moved = true
  drag.node.pos_x = Math.round(Math.max(10, Math.min(WORLD_W - NODE_R - 10, drag.origX + dx)))
  drag.node.pos_y = Math.round(Math.max(10, Math.min(WORLD_H - NODE_R - 10, drag.origY + dy)))
}
async function onNodeDragEnd() {
  const d = drag
  drag = null
  window.removeEventListener('pointermove', onNodeDrag)
  window.removeEventListener('pointerup', onNodeDragEnd)
  if (d?.moved) {
    try {
      await saveWorkflowNodes(props.planId, [{
        task_id: d.node.task_id, pos_x: d.node.pos_x, pos_y: d.node.pos_y, parent_id: d.node.parent_id,
      }])
    } catch { ElMessage.warning('节点位置保存失败') }
  }
}

function onNodeClick(node: WorkflowNode) {
  if (drag?.moved) return
  emit('open-node', node)
}
function openRoot() {
  emit('open-root')
}
function onAsk() {
  if (!askInput.value.trim()) return
  ElMessage.info('AI 提问功能后续接入，当前为占位入口。')
}
</script>

<style scoped>
.wf { border-radius: 16px; }

/* ── 顶部搜索 + 统计 ── */
.wf-toolbar { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; margin-bottom: 14px; }
.wf-search { display: flex; align-items: center; gap: 6px; border: 1px solid var(--stu-border, #e9ebee); background: var(--stu-surface-soft, #fbfcfe); border-radius: 9px; padding: 0 9px; height: 32px; min-width: 220px; color: var(--stu-muted, #8b939e); }
.wf-search:focus-within { border-color: var(--stu-primary, #4d6bfe); }
.wf-search input { flex: 1; min-width: 0; border: 0; outline: 0; background: transparent; font-size: 11.5px; color: var(--stu-ink, #14171a); }
.wf-search input::placeholder { color: var(--stu-muted, #8b939e); }
.wf-x { border: 0; background: transparent; color: var(--stu-muted, #8b939e); font-size: 15px; cursor: pointer; padding: 0 2px; }
.wf-stat { font-size: 11px; color: var(--stu-muted, #8b939e); white-space: nowrap; margin-left: auto; }

/* ── 空态 ── */
.wf-empty { border: 1px dashed var(--stu-border, #e9ebee); border-radius: 14px; padding: 36px 20px; text-align: center; }
.wf-empty b { display: block; font-size: 14px; color: var(--stu-ink, #14171a); }
.wf-empty p { margin: 6px 0 12px; font-size: 11.5px; color: var(--stu-muted, #8b939e); }

/* ── 关系画布：散点 ── */
.wf-viewport { position: relative; height: 520px; border: 1px solid var(--stu-border, #e9ebee); border-radius: 12px; overflow: hidden; background: radial-gradient(circle, rgba(77,107,254,.06) 1px, transparent 1px) 0 0 / 20px 20px, var(--stu-surface-soft, #fbfcfe); cursor: grab; touch-action: none; }
.wf-viewport:active { cursor: grabbing; }
.wf-world { position: relative; transform-origin: 0 0; }
.wf-links { position: absolute; inset: 0; pointer-events: none; }
.wf-link { fill: none; stroke: #cbd2dc; stroke-width: 1.5; transition: stroke .2s, opacity .2s; }
.wf-link.is-hot { stroke: #4d6bfe; stroke-width: 2.2; }
.wf-link.is-dim { opacity: .16; }

.wf-node { position: absolute; display: flex; align-items: center; gap: 8px; cursor: pointer; user-select: none; transition: opacity .2s; }
.wf-node.is-dim { opacity: .22; }
.wf-node.is-match .wf-label { color: #f59e0b; }

/* 标签朝向：中心左侧节点标签放左，右侧放右 */
.wf-task.side-left { flex-direction: row-reverse; }
.wf-task.side-left .wf-label { text-align: right; }

/* 圆点 */
.wf-dot { width: 26px; height: 26px; border-radius: 50%; flex: none; box-shadow: 0 2px 8px rgba(17,19,24,.12); transition: transform .18s, box-shadow .18s, outline-color .18s; }
.dot-todo .wf-dot { background: #a9b3ac; }
.dot-doing .wf-dot { background: #4d6bfe; }
.dot-done .wf-dot { background: #22c55e; }
/* 悬停自身：放大 + 发光高亮 */
.wf-task.is-self .wf-dot { transform: scale(1.3); outline: 3px solid rgba(77,107,254,.3); box-shadow: 0 0 0 6px rgba(77,107,254,.14), 0 6px 16px rgba(77,107,254,.35); }
.wf-task.is-self .wf-label { font-weight: 700; color: var(--stu-primary, #4d6bfe); }
/* 相邻关联节点：略提亮 */
.wf-task.is-adj .wf-dot { outline: 2px solid rgba(77,107,254,.22); }

.wf-label { font-size: 11.5px; color: var(--stu-ink, #14171a); font-weight: 600; white-space: nowrap; text-shadow: 0 1px 2px rgba(255,255,255,.8); }

/* 根节点 */
.wf-root { flex-direction: column; align-items: flex-start; gap: 3px; }
.wf-root-dot { width: 48px; height: 48px; border-radius: 50%; flex: none; background: linear-gradient(135deg, #4d6bfe, #7c5cff); box-shadow: 0 6px 18px rgba(77,107,254,.32); }
.wf-root-label { font-size: 13px; font-weight: 700; color: var(--stu-ink, #14171a); white-space: nowrap; }
.wf-root-sub { font-size: 10px; color: var(--stu-muted, #8b939e); white-space: nowrap; }

/* ── 底部提问条（占位） ── */
.wf-askbar { display: flex; gap: 8px; margin-top: 12px; }
.wf-askbar input { flex: 1; min-width: 0; height: 38px; border: 1px solid var(--stu-border, #e9ebee); border-radius: 10px; background: var(--stu-surface, #fff); padding: 0 12px; font-size: 12px; color: var(--stu-ink, #14171a); outline: 0; }
.wf-askbar input:focus { border-color: var(--stu-primary, #4d6bfe); }
.wf-ask-btn { flex: none; height: 38px; padding: 0 20px; border: 0; border-radius: 10px; background: var(--stu-primary, #4d6bfe); color: #fff; font-size: 12.5px; font-weight: 600; cursor: pointer; }
.wf-ask-btn:hover { background: #3d5ce0; }

html.dark .wf-search, html.dark .wf-askbar input { border-color: #2a2f39; background: #1a1d23; }
html.dark .wf-viewport { background: radial-gradient(circle, rgba(122,145,255,.1) 1px, transparent 1px) 0 0 / 20px 20px, #161920; border-color: #2a2f39; }
html.dark .wf-label, html.dark .wf-root-label { color: #e8ecf2; }
html.dark .wf-link { stroke: #5f6b7d; }
html.dark .wf-link.is-hot { stroke: #7a91ff; }
</style>
