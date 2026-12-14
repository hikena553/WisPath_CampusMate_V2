<template>
  <div
    class="today-ai"
    :class="{ 'is-dragging': aiDragging }"
    :style="{ left: `${aiPos.x}px`, top: `${aiPos.y}px` }"
  >
    <section
      v-if="open"
      class="today-ai-panel"
      :class="[`is-${aiPanel.vertical}`, `is-${aiPanel.side}`]"
      :style="{ maxHeight: `${aiPanel.maxHeight}px` }"
      aria-label="绵小城 AI 助手"
    >
      <header class="today-ai-head">
        <img :src="siteMascot" alt="" class="today-ai-avatar" />
        <div class="today-ai-title">
          <b>绵小城</b>
          <em><i /> AI 助手 · 在线</em>
        </div>
        <button type="button" class="today-ai-icon" title="展开完整对话" @click="openFullChat">
          <el-icon :size="15"><TopRight /></el-icon>
        </button>
        <button type="button" class="today-ai-icon" title="收起" @click="closeAi">
          <el-icon :size="15"><Close /></el-icon>
        </button>
      </header>

      <div ref="aiBodyRef" class="today-ai-body">
        <div v-for="(m, i) in aiMessages" :key="i" class="today-ai-msg" :class="m.role">
          <span v-if="m.role === 'assistant'" class="today-ai-mini">
            <img :src="siteMascot" alt="" />
          </span>
          <p>{{ m.content || '正在思考…' }}</p>
        </div>
        <div v-if="aiMessages.length <= 1 && !aiSending" class="today-ai-quick">
          <button v-for="q in aiQuick" :key="q" type="button" @click="sendAi(q)">{{ q }}</button>
        </div>
      </div>

      <div class="today-ai-input">
        <input
          v-model="aiDraft"
          type="text"
          placeholder="问绵小城，例如：今晚怎么安排？"
          @keydown.enter.prevent="onAiEnter"
        />
        <button type="button" :disabled="!aiDraft.trim() || aiSending" @click="sendAi()">
          {{ aiSending ? '回复中' : '发送' }}
        </button>
      </div>
    </section>

    <button
      type="button"
      class="today-ai-fab"
      :class="{ 'is-open': open }"
      :aria-expanded="open"
      aria-label="打开绵小城 AI 助手，可拖动调整位置"
      @pointerdown="onFabPointerDown"
      @pointermove="onFabPointerMove"
      @pointerup="onFabPointerUp"
      @pointercancel="onFabPointerUp"
      @keydown.enter.prevent="toggleAi"
      @keydown.space.prevent="toggleAi"
    >
      <img :src="siteMascot" alt="绵小城" class="today-ai-fab-img" draggable="false" />
      <span class="today-ai-fab-dot" />
    </button>
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { Close, TopRight } from '@element-plus/icons-vue'
import { useAuthStore } from '@/stores/auth'
import { useSiteConfig } from '@/composables/useSiteConfig'
import { useStudentAi } from '@/composables/useStudentAi'
import { sendChatMessage } from '@/api/agent'

const router = useRouter()
const auth = useAuthStore()
const { siteMascot } = useSiteConfig()
const { open, closeAi, toggleAi } = useStudentAi()

const aiDraft = ref('')
const aiSending = ref(false)
const aiMessages = ref<{ role: 'user' | 'assistant'; content: string }[]>([])
const aiBodyRef = ref<HTMLElement | null>(null)
const aiQuick = ['今天还有什么课？', '帮我安排今晚的学习', '最近成长有什么建议？']

/* ===== 悬浮形象拖动 ===== */
const FAB_SIZE = 76
const FAB_EDGE = 24
const viewport = reactive({ w: window.innerWidth, h: window.innerHeight })
function defaultAiPos() {
  return {
    x: Math.max(8, viewport.w - FAB_SIZE - FAB_EDGE),
    y: Math.max(8, viewport.h - FAB_SIZE - FAB_EDGE),
  }
}
function clampAiPos(x: number, y: number) {
  return {
    x: Math.min(Math.max(8, x), Math.max(8, viewport.w - FAB_SIZE - 8)),
    y: Math.min(Math.max(8, y), Math.max(8, viewport.h - FAB_SIZE - 8)),
  }
}
function loadAiPos(): { x: number; y: number } | null {
  try {
    const raw = localStorage.getItem('mian-today-ai-pos')
    if (!raw) return null
    const parsed = JSON.parse(raw)
    if (typeof parsed?.x === 'number' && typeof parsed?.y === 'number') return parsed
  } catch { /* 本地存储不可用时用默认位置 */ }
  return null
}
function saveAiPos() {
  try {
    localStorage.setItem('mian-today-ai-pos', JSON.stringify({ x: aiPos.x, y: aiPos.y }))
  } catch { /* 忽略隐私模式下的写入失败 */ }
}
const savedAiPos = loadAiPos()
const initialAiPos = savedAiPos ? clampAiPos(savedAiPos.x, savedAiPos.y) : defaultAiPos()
const aiPos = reactive({ x: initialAiPos.x, y: initialAiPos.y })
const aiPosCustom = ref(!!savedAiPos)
const aiDragging = ref(false)
let dragOrigin = { x: 0, y: 0, left: 0, top: 0 }
let dragMoved = false

/** 根据悬浮形象当前位置，决定浮窗往上还是往下、左对齐还是右对齐 */
const aiPanel = computed(() => {
  const gap = 12
  const spaceAbove = Math.max(0, aiPos.y - gap)
  const spaceBelow = Math.max(0, viewport.h - aiPos.y - FAB_SIZE - gap)
  const above = spaceAbove >= spaceBelow
  return {
    vertical: above ? 'above' : 'below',
    side: aiPos.x + FAB_SIZE / 2 < viewport.w / 2 ? 'left' : 'right',
    maxHeight: Math.max(220, Math.min(520, (above ? spaceAbove : spaceBelow) - 8)),
  }
})

function onViewportResize() {
  viewport.w = window.innerWidth
  viewport.h = window.innerHeight
  if (aiPosCustom.value) {
    const next = clampAiPos(aiPos.x, aiPos.y)
    aiPos.x = next.x
    aiPos.y = next.y
  } else {
    const next = defaultAiPos()
    aiPos.x = next.x
    aiPos.y = next.y
  }
}

function onFabPointerDown(e: PointerEvent) {
  if (e.pointerType === 'mouse' && e.button !== 0) return
  aiDragging.value = true
  dragMoved = false
  dragOrigin = { x: e.clientX, y: e.clientY, left: aiPos.x, top: aiPos.y }
  try { (e.currentTarget as HTMLElement).setPointerCapture(e.pointerId) } catch { /* ignore */ }
}

function onFabPointerMove(e: PointerEvent) {
  if (!aiDragging.value) return
  const dx = e.clientX - dragOrigin.x
  const dy = e.clientY - dragOrigin.y
  if (!dragMoved && Math.abs(dx) + Math.abs(dy) > 4) {
    dragMoved = true
    if (open.value) open.value = false
  }
  if (!dragMoved) return
  const next = clampAiPos(dragOrigin.left + dx, dragOrigin.top + dy)
  aiPos.x = next.x
  aiPos.y = next.y
}

function onFabPointerUp(e: PointerEvent) {
  if (!aiDragging.value) return
  aiDragging.value = false
  try { (e.currentTarget as HTMLElement).releasePointerCapture(e.pointerId) } catch { /* ignore */ }
  if (!dragMoved) {
    toggleAi()
    return
  }
  aiPosCustom.value = true
  saveAiPos()
}

/* ===== 对话 ===== */
function greetingText() {
  const h = new Date().getHours()
  const hello = h < 6 ? '凌晨好' : h < 12 ? '早上好' : h < 14 ? '中午好' : h < 18 ? '下午好' : '晚上好'
  return `${hello}，${auth.userName || '同学'}。我是绵小城，可以帮你查课表、看成绩、安排学习，也可以聊聊最近的成长。`
}

// 首次打开或从「今天」页的 AI 横幅唤起时，补一条开场白
watch(open, (visible) => {
  if (!visible || aiMessages.value.length) return
  aiMessages.value.push({ role: 'assistant', content: greetingText() })
  scrollAiToBottom()
})

function scrollAiToBottom() {
  void nextTick(() => {
    const el = aiBodyRef.value
    if (el) el.scrollTop = el.scrollHeight
  })
}

function openFullChat() {
  closeAi()
  void router.push('/student/ai')
}

function onAiEnter(e: KeyboardEvent) {
  if (e.isComposing) return
  void sendAi()
}

async function sendAi(text?: string) {
  const content = (text ?? aiDraft.value).trim()
  if (!content || aiSending.value) return
  if (!open.value) open.value = true
  // 历史只带已经完成的对话，当前问题单独传给接口
  const history = aiMessages.value
    .filter((m) => m.content)
    .map((m) => ({ role: m.role, content: m.content }))
  aiDraft.value = ''
  aiMessages.value.push({ role: 'user', content })
  const replyIndex = aiMessages.value.length
  aiMessages.value.push({ role: 'assistant', content: '' })
  aiSending.value = true
  scrollAiToBottom()

  const setReply = (value: string) => {
    aiMessages.value[replyIndex] = { role: 'assistant', content: value }
  }

  // LLM 不可用时后端可能长时间不返回；给悬浮窗一个短超时，避免一直「正在思考」
  let finished = false
  let timer = 0
  const finishWith = (value: string) => {
    if (finished) return
    finished = true
    window.clearTimeout(timer)
    setReply(value)
    aiSending.value = false
    scrollAiToBottom()
  }
  timer = window.setTimeout(() => {
    finishWith('AI 导师响应有点慢，可能暂时不可用。可以点右上角展开，去完整对话页再试。')
  }, 8000)

  try {
    let full = ''
    await sendChatMessage(
      content,
      history,
      (chunk) => {
        if (finished) return
        full += chunk
        setReply(full)
        scrollAiToBottom()
      },
      (done) => {
        if (finished) return
        if (!full) full = done || ''
        finishWith(full || '暂时没有想好怎么回答，换个问法试试？')
      },
      () => {},
      () => {},
      undefined, undefined, false, true, 'normal', undefined, 'today',
    )
    if (!finished) {
      finishWith(aiMessages.value[replyIndex]?.content || '暂时没有想好怎么回答，换个问法试试？')
    }
  } catch {
    finishWith('AI 导师暂时连接不上。可以点右上角展开，去完整对话页再试。')
  } finally {
    window.clearTimeout(timer)
    aiSending.value = false
  }
}

onMounted(() => {
  window.addEventListener('resize', onViewportResize)
})
onUnmounted(() => {
  window.removeEventListener('resize', onViewportResize)
  open.value = false
})
</script>

<style scoped>
/* ===== 绵小城 AI 悬浮窗（全局） ===== */
.today-ai {
  position: fixed;
  width: 76px; height: 76px;
  z-index: 900;
  touch-action: none;
}
.today-ai.is-dragging { cursor: grabbing; }
.today-ai-fab {
  position: relative;
  width: 76px; height: 76px;
  display: grid; place-items: center;
  padding: 0;
  border: 0;
  border-radius: 0;
  background: transparent;
  box-shadow: none;
  cursor: grab;
  touch-action: none;
  user-select: none;
  transition: transform .18s ease;
}
.today-ai-fab:active { cursor: grabbing; }
.today-ai-fab:hover { transform: translateY(-3px) scale(1.02); }
.today-ai-fab.is-open { transform: scale(.95); }
.today-ai-fab-img {
  width: 76px; height: 76px;
  display: block;
  object-fit: contain;
  pointer-events: none;
  user-select: none;
  -webkit-user-drag: none;
  filter: drop-shadow(0 12px 22px rgba(17, 19, 24, .22));
  transition: filter .18s ease;
}
.today-ai-fab:hover .today-ai-fab-img {
  filter: drop-shadow(0 16px 28px rgba(17, 19, 24, .28));
}
.today-ai-fab-dot {
  position: absolute; right: 2px; bottom: 2px;
  width: 14px; height: 14px;
  border-radius: 50%;
  background: #16a34a;
  border: 2px solid #fff;
}
.today-ai-panel {
  position: absolute;
  width: min(360px, calc(100vw - 16px));
  max-height: min(520px, calc(100vh - 120px));
  display: flex; flex-direction: column;
  background: #fff;
  border: 1px solid #eef0f3;
  border-radius: 18px;
  box-shadow: 0 24px 60px rgba(17, 19, 24, .18);
  overflow: hidden;
  transform-origin: bottom right;
  animation: today-ai-in .18s ease-out;
}
/* 根据悬浮形象位置选择浮窗方向，拖到屏幕四角都不会出界 */
.today-ai-panel.is-above { bottom: 88px; }
.today-ai-panel.is-below { top: 88px; }
.today-ai-panel.is-left { left: 0; }
.today-ai-panel.is-right { right: 0; }
.today-ai-panel.is-below { transform-origin: top right; }
@keyframes today-ai-in {
  from { opacity: 0; transform: translateY(8px) scale(.97); }
  to { opacity: 1; transform: none; }
}
.today-ai-head {
  display: flex; align-items: center; gap: 9px;
  padding: 12px 14px;
  border-bottom: 1px solid #f2f3f5;
  background: linear-gradient(180deg, #f8f9ff, #fff);
}
.today-ai-avatar {
  width: 34px; height: 34px;
  flex-shrink: 0;
  border-radius: 50%;
  object-fit: contain;
  background: #fff;
  padding: 2px;
  box-shadow: 0 4px 12px rgba(17, 19, 24, .12);
}
.today-ai-title { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 2px; }
.today-ai-title b { font-size: 13.5px; color: #111318; }
.today-ai-title em {
  display: flex; align-items: center; gap: 4px;
  font-style: normal; font-size: 10.5px; color: #9aa0a6;
}
.today-ai-title em i { width: 6px; height: 6px; border-radius: 50%; background: #16a34a; }
.today-ai-icon {
  width: 28px; height: 28px;
  display: grid; place-items: center;
  border: 0; border-radius: 8px;
  background: transparent; color: #86909c;
  cursor: pointer;
}
.today-ai-icon:hover { background: #f2f3f5; color: #1d2129; }
.today-ai-body {
  flex: 1; min-height: 0;
  overflow-y: auto;
  display: flex; flex-direction: column; gap: 10px;
  padding: 14px;
  background: #fbfcff;
  scrollbar-width: thin;
}
.today-ai-msg { display: flex; align-items: flex-start; gap: 8px; }
.today-ai-msg.user { justify-content: flex-end; }
.today-ai-msg p {
  margin: 0;
  max-width: 82%;
  padding: 9px 12px;
  border: 1px solid #eef0f3;
  border-radius: 12px;
  background: #fff;
  color: #1d2129;
  font-size: 12.5px; line-height: 1.65;
  white-space: pre-wrap; word-break: break-word;
}
.today-ai-msg.user p {
  border-color: transparent;
  background: linear-gradient(135deg, #4d6bfe, #6b7cff);
  color: #fff;
}
.today-ai-mini {
  flex: 0 0 24px;
  width: 24px; height: 24px;
  margin-top: 2px;
  border-radius: 50%;
  overflow: hidden;
  background: #fff;
  box-shadow: 0 2px 6px rgba(17, 19, 24, .10);
}
.today-ai-mini img {
  width: 100%; height: 100%;
  display: block;
  object-fit: contain;
}
.today-ai-quick { display: flex; flex-direction: column; gap: 6px; margin-top: 2px; }
.today-ai-quick button {
  padding: 9px 11px;
  border: 1px solid #e6e9f2;
  border-radius: 10px;
  background: #fff;
  color: #4d5b7c;
  font-family: inherit; font-size: 12px;
  text-align: left;
  cursor: pointer;
}
.today-ai-quick button:hover { border-color: #c7d2fe; background: #f5f7ff; color: #3f57d6; }
.today-ai-input {
  display: flex; gap: 8px;
  padding: 10px 12px;
  border-top: 1px solid #f2f3f5;
  background: #fff;
}
.today-ai-input input {
  flex: 1; min-width: 0;
  height: 36px;
  padding: 0 12px;
  border: 1px solid #e5e7ef;
  border-radius: 10px;
  outline: none;
  background: #fafbfc;
  color: #1d2129;
  font-family: inherit; font-size: 12.5px;
}
.today-ai-input input:focus { border-color: #b9c6ff; background: #fff; }
.today-ai-input button {
  height: 36px;
  padding: 0 14px;
  border: 0; border-radius: 10px;
  background: linear-gradient(135deg, #4d6bfe, #7c5cff);
  color: #fff;
  font-family: inherit; font-size: 12.5px; font-weight: 600;
  cursor: pointer;
}
.today-ai-input button:disabled { opacity: .45; cursor: not-allowed; }
</style>
