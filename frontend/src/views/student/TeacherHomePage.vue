<template>
  <div class="mentor-shell">
    <!-- 桌面端：保留对话页的会话侧边栏，顶部一行：返回工作台 + 折叠开关 -->
    <div v-if="!isMobile" class="sidebar-container" :class="{ collapsed }">
      <div class="sidebar-topbar">
        <button type="button" class="sidebar-back-btn" @click="goHome">
          <svg class="sidebar-back-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
            <rect x="3.5" y="3.5" width="7" height="7" rx="1.6" />
            <rect x="13.5" y="3.5" width="7" height="7" rx="1.6" />
            <rect x="3.5" y="13.5" width="7" height="7" rx="1.6" />
            <rect x="13.5" y="13.5" width="7" height="7" rx="1.6" />
          </svg>
          <span v-if="!collapsed" class="sidebar-back-text">{{ t('mentor.backHome') }}</span>
        </button>
        <button
          type="button"
          class="sidebar-toggle"
          :aria-label="collapsed ? '展开侧边栏' : '收起侧边栏'"
          @click="store.sidebarCollapsed = !store.sidebarCollapsed"
        >
          <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
            <rect x="3" y="4.5" width="18" height="15" rx="3.5" />
            <path d="M9.6 4.5v15" />
          </svg>
        </button>
      </div>
      <Sidebar :role="role" @select="onSelect" @new="onNew" />
    </div>

    <!-- 移动端：侧边栏遮罩 + 滑入抽屉 -->
    <template v-if="isMobile">
      <div v-if="mobileSidebarVisible" class="mobile-sidebar-mask" @click="mobileSidebarVisible = false"></div>
      <div class="mobile-sidebar-drawer" :class="{ open: mobileSidebarVisible }">
        <div class="sidebar-topbar sidebar-topbar--mobile">
          <button type="button" class="sidebar-back-btn" @click="goHome">
            <svg class="sidebar-back-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
              <rect x="3.5" y="3.5" width="7" height="7" rx="1.6" />
              <rect x="13.5" y="3.5" width="7" height="7" rx="1.6" />
              <rect x="3.5" y="13.5" width="7" height="7" rx="1.6" />
              <rect x="13.5" y="13.5" width="7" height="7" rx="1.6" />
            </svg>
            <span class="sidebar-back-text">{{ t('mentor.backHome') }}</span>
          </button>
        </div>
        <Sidebar :role="role" @select="onSelect" @new="onNew" @close="mobileSidebarVisible = false" />
      </div>
    </template>

    <div class="main-wrap">
      <!-- 引导首页：问候 + 输入 + 推荐 + 工具 + 实例 -->
      <div v-if="view === 'guide'" class="guide-body">
        <div class="guide-topbar">
          <button
            v-if="isMobile"
            type="button"
            class="guide-menu"
            aria-label="对话列表"
            @click="mobileSidebarVisible = !mobileSidebarVisible"
          >
            <el-icon :size="18"><Menu /></el-icon>
            <span>对话列表</span>
          </button>
        </div>

        <div class="guide-scroll">
          <div class="guide-hero-block">
          <!-- 问候区 -->
          <section class="mentor-hero">
            <h1 class="mentor-greeting">{{ greeting }}{{ t('mentor.greetingTail') }}</h1>
            <p class="mentor-subtitle">{{ t('mentor.subtitle') }}</p>
          </section>

          <!-- 输入卡片 -->
          <section class="mentor-input-card">
            <div v-if="pendingFiles.length" class="mentor-pending-files">
              <el-tag
                v-for="(file, idx) in pendingFiles"
                :key="`${file.name}-${file.size}-${idx}`"
                :type="getFileTypeTag(file.name)"
                size="small"
                closable
                class="mentor-file-tag"
                @close="removePendingFile(idx)"
                @click="previewPendingFile(file)"
              >
                <el-icon style="margin-right:4px;vertical-align:-2px"><Document /></el-icon>
                {{ file.name }}
              </el-tag>
            </div>
            <textarea
              ref="textareaRef"
              v-model="draft"
              class="mentor-textarea"
              rows="3"
              :placeholder="t('mentor.placeholder')"
              maxlength="8000"
              @input="autoResize"
              @keydown.enter.prevent="onSubmit"
            ></textarea>
            <div class="mentor-input-actions">
              <div class="mentor-input-tools">
                <el-tooltip content="深度思考" placement="top" :disabled="isMobile">
                  <button
                    type="button"
                    :class="['mentor-toggle', { active: deepThinkEnabled }]"
                    @click="deepThinkEnabled = !deepThinkEnabled"
                  >
                    <svg class="deep-think-icon" viewBox="0 0 16 16" aria-hidden="true">
                      <g transform="matrix(0.9907,0,0,0.9907,0.074,0.074)">
                        <path
                          fill="currentColor"
                          d="M8,6.77 C8.68,6.77 9.23,7.32 9.23,8 C9.23,8.68 8.68,9.23 8,9.23 C7.32,9.23 6.77,8.68 6.77,8 C6.77,7.32 7.32,6.77 8,6.77z"
                        />
                        <path
                          fill-opacity="0"
                          stroke="currentColor"
                          stroke-linecap="round"
                          stroke-linejoin="round"
                          stroke-width="1.4"
                          d="M10.51,10.51 C7.30,13.71 3.58,15.19 2.20,13.80 C0.81,12.42 2.29,8.70 5.49,5.49 C8.70,2.29 12.42,0.81 13.80,2.20 C15.19,3.58 13.71,7.30 10.51,10.51z"
                        />
                        <path
                          fill-opacity="0"
                          stroke="currentColor"
                          stroke-linecap="round"
                          stroke-linejoin="round"
                          stroke-width="1.4"
                          d="M10.73,5.27 C13.94,8.47 15.31,12.29 13.80,13.80 C12.29,15.31 8.48,13.94 5.27,10.73 C2.07,7.53 0.69,3.71 2.20,2.20 C3.71,0.69 7.53,2.06 10.73,5.27z"
                        />
                      </g>
                    </svg>
                    <span>深度思考</span>
                  </button>
                </el-tooltip>
                <el-tooltip content="上传图片" placement="top" :disabled="isMobile">
                  <button type="button" class="mentor-tool-btn" aria-label="上传图片" @click="triggerImageUpload">
                    <el-icon :size="18"><Picture /></el-icon>
                  </button>
                </el-tooltip>
                <el-tooltip content="上传文件" placement="top" :disabled="isMobile">
                  <button type="button" class="mentor-tool-btn" aria-label="上传文件" @click="triggerUpload">
                    <el-icon :size="18"><Paperclip /></el-icon>
                  </button>
                </el-tooltip>
                <el-tooltip content="我的文件" placement="top" :disabled="isMobile">
                  <button type="button" class="mentor-tool-btn" aria-label="我的文件" @click="goMyFiles">
                    <el-icon :size="18"><FolderOpened /></el-icon>
                  </button>
                </el-tooltip>
                <el-tooltip :content="micTooltip" placement="top">
                  <button
                    type="button"
                    :class="['mentor-tool-btn', { active: speech.isListening.value || recorder.isRecording.value }]"
                    aria-label="语音输入"
                    :disabled="!speech.isSupported.value && !recorder.isSupported.value"
                    @click="toggleMic"
                  >
                    <el-icon :size="18"><Microphone /></el-icon>
                  </button>
                </el-tooltip>
                <el-tooltip content="语音通话" placement="top" :disabled="isMobile">
                  <button type="button" class="mentor-tool-btn" aria-label="语音通话" @click="startVoiceCall">
                    <PhoneIcon :size="18" :stroke-width="2" />
                  </button>
                </el-tooltip>
              </div>
              <div class="mentor-input-right">
                <span class="mentor-input-hint">{{ draft.length }} / 8000</span>
                <button
                  type="button"
                  class="mentor-send"
                  :disabled="(!draft.trim() && !pendingFiles.length) || sending"
                  @click="onSubmit"
                >
                  <el-icon :size="17"><Promotion /></el-icon>
                  <span>{{ t('mentor.send') }}</span>
                </button>
              </div>
            </div>
            <input
              ref="fileInputRef"
              type="file"
              multiple
              accept=".jpg,.jpeg,.png,.gif,.bmp,.pdf,.doc,.docx,.zip,.rar"
              style="display: none"
              @change="onFileSelected"
            />
            <input
              ref="imageInputRef"
              type="file"
              multiple
              accept=".jpg,.jpeg,.png,.gif,.bmp,.webp,.svg"
              style="display: none"
              @change="onImageSelected"
            />
          </section>
          </div>

          <!-- 为我推荐 -->
          <section class="mentor-section">
            <div class="mentor-section-title">{{ t('mentor.recommend') }}</div>
            <div
              class="mentor-chip-row"
              @pointerdown="onDragDown"
              @pointermove="onDragMove"
              @pointerup="onDragEnd"
              @pointerleave="onDragEnd"
            >
              <button
                v-for="item in recommendItems"
                :key="item"
                type="button"
                class="mentor-chip"
                @click="onClickGuard($event, item)"
              >
                <el-icon :size="15"><Promotion /></el-icon>
                <span>{{ item }}</span>
              </button>
            </div>
          </section>

          <!-- 快捷工具 -->
          <section class="mentor-section">
            <div class="mentor-section-title">{{ t('mentor.toolsTitle') }}</div>
            <div
              class="mentor-chip-row"
              @pointerdown="onDragDown"
              @pointermove="onDragMove"
              @pointerup="onDragEnd"
              @pointerleave="onDragEnd"
            >
              <button
                v-for="tool in tools"
                :key="tool.key"
                type="button"
                class="mentor-chip mentor-chip--tool"
                @click="onClickGuard($event, tool.prompt)"
              >
                <el-icon :size="15" :style="{ color: tool.color }"><component :is="tool.icon" /></el-icon>
                <span>{{ label(tool) }}</span>
              </button>
            </div>
          </section>

          <!-- 选择实例：选实例 = 指定要使用的工具 -->
          <section class="mentor-section">
            <div class="mentor-section-title">{{ t('mentor.examplesTitle') }}</div>
            <p class="mentor-section-hint">{{ t('mentor.examplesHint') }}</p>
            <div class="mentor-example-grid">
              <button
                v-for="ex in examples"
                :key="ex.key"
                type="button"
                class="mentor-example"
                @click="onStart(`【${label(ex)}】${ex.prompt}`)"
              >
                <div class="mentor-example-head">
                  <div class="mentor-example-main">
                    <div class="mentor-example-name-row">
                      <span class="mentor-example-name">{{ label(ex) }}</span>
                      <el-icon class="mentor-example-arrow" :size="16"><ArrowRight /></el-icon>
                    </div>
                    <div class="mentor-example-tags">
                      <span v-for="tag in tags(ex)" :key="tag" class="mentor-example-tag">{{ tag }}</span>
                    </div>
                  </div>
                  <div class="mentor-example-cover">
                    <img :src="ex.cover" :alt="label(ex)" class="mentor-example-img" />
                  </div>
                </div>
              </button>
            </div>
          </section>
        </div>
      </div>

      <!-- 对话视图：选中会话或发起对话后进入 -->
      <ChatPanel
        v-else
        ref="panelRef"
        :key="chatKey"
        :role="role"
        :conversation-id="store.activeId"
        :fetching="fetching"
        :show-menu-button="isMobile"
        @toggle-sidebar="mobileSidebarVisible = !mobileSidebarVisible"
        @new="onNew"
      />
    </div>
  </div>
</template>

<script setup lang="ts">
import { ref, computed, nextTick, watch, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import {
  ArrowRight, Promotion, Calendar, DataLine, FolderOpened, Briefcase, Menu,
  Picture, Paperclip, Microphone, Document,
} from '@element-plus/icons-vue'
import { Phone as PhoneIcon } from 'lucide-vue-next'
import Sidebar from '@/components/agent/Sidebar.vue'
import ChatPanel from '@/components/agent/ChatPanel.vue'
import { fetchRecommendations } from '@/api/agent'
import { useLocale } from '@/composables/useLocale'
import { useConversationStore, type Conversation } from '@/stores/conversation'
import { useAgentStore } from '@/stores/agent'
import { useResponsive } from '@/composables/useResponsive'
import { useSpeechRecognition } from '@/composables/useSpeechRecognition'
import { useMediaRecorder } from '@/composables/useMediaRecorder'

const role: 'student' = 'student'
const router = useRouter()
const { t, locale } = useLocale()
const store = useConversationStore()
const agentStore = useAgentStore()
const { isMobile } = useResponsive()

const collapsed = computed(() => store.sidebarCollapsed)
const view = ref<'guide' | 'chat'>('guide')
const chatKey = ref(0)
const fetching = ref(false)
const mobileSidebarVisible = ref(false)
const panelRef = ref<InstanceType<typeof ChatPanel>>()

const draft = ref('')
const sending = ref(false)
const textareaRef = ref<HTMLTextAreaElement>()
const deepThinkEnabled = ref(false)
const pendingFiles = ref<File[]>([])
const fileInputRef = ref<HTMLInputElement>()
const imageInputRef = ref<HTMLInputElement>()
const speech = useSpeechRecognition()
const recorder = useMediaRecorder()

const MAX_FILE_SIZE = 10 * 1024 * 1024

function getFileTypeTag(name: string) {
  const n = name.toLowerCase()
  if (n.match(/\.(jpg|jpeg|png|gif|bmp|webp|svg)$/)) return 'success'
  return 'warning'
}

function isDuplicate(file: File): boolean {
  return pendingFiles.value.some(f => f.name === file.name && f.size === file.size)
}

function addPendingFiles(list: FileList | null) {
  if (!list?.length) return
  for (const file of Array.from(list)) {
    if (file.size > MAX_FILE_SIZE) {
      ElMessage.warning(`"${file.name}" 超过 10MB，已跳过`)
      continue
    }
    if (isDuplicate(file)) {
      ElMessage.warning(`"${file.name}" 已存在，已跳过`)
      continue
    }
    pendingFiles.value.push(file)
  }
}

function triggerUpload() { fileInputRef.value?.click() }
function triggerImageUpload() { imageInputRef.value?.click() }

function onFileSelected(e: Event) {
  const t = e.target as HTMLInputElement
  addPendingFiles(t.files)
  t.value = ''
}

function onImageSelected(e: Event) {
  const t = e.target as HTMLInputElement
  addPendingFiles(t.files)
  t.value = ''
}

function removePendingFile(index: number) {
  pendingFiles.value.splice(index, 1)
}

function previewPendingFile(file: File) {
  const url = URL.createObjectURL(file)
  window.open(url, '_blank')
  setTimeout(() => URL.revokeObjectURL(url), 60_000)
}

function toggleMic() {
  if (!speech.isSupported.value && recorder.isSupported.value) {
    if (recorder.isRecording.value) recorder.stop()
    else recorder.start()
    return
  }
  if (speech.isListening.value) {
    speech.stop()
    if (speech.transcript.value) {
      draft.value += speech.transcript.value
      nextTick(autoResize)
    }
  } else {
    speech.start()
  }
}

const micTooltip = computed(() => {
  if (!speech.isSupported.value && recorder.isSupported.value) {
    if (recorder.transcribing.value) return '转写中...'
    if (recorder.isRecording.value) return '录音中...'
    return '录音输入'
  }
  if (!speech.isSupported.value) return '当前浏览器不支持语音输入'
  if (speech.isListening.value) return '正在聆听...'
  return '语音输入'
})

watch(() => recorder.transcript.value, (val) => {
  if (val) {
    draft.value += val
    nextTick(autoResize)
  }
})

function goMyFiles() {
  router.push('/student/files')
}

/** 语音通话：切入对话视图后由 ChatPanel 内同一套通话链路接起 */
async function startVoiceCall() {
  if (sending.value) return
  if (view.value !== 'chat') {
    view.value = 'chat'
    chatKey.value++
    await nextTick()
  }
  await nextTick()
  panelRef.value?.startVoiceCall()
}

const isEn = computed(() => locale.value === 'en')
const preview = (file: string) => `${import.meta.env.BASE_URL.replace(/\/$/, '')}/images/app-preview/${file}`

/** 时段问候，复用工作台口径 */
const greeting = computed(() => {
  const h = new Date().getHours()
  const key = h < 6 ? 'today.greetingEarly'
    : h < 12 ? 'today.greetingMorning'
      : h < 14 ? 'today.greetingNoon'
        : h < 18 ? 'today.greetingAfternoon'
          : 'today.greetingEvening'
  return t(key) + (isEn.value ? ', ' : '，')
})

/** 推荐问题：接口优先，失败用兜底（与对话页兜底口径一致） */
const FALLBACK: Record<string, string[]> = {
  zh: [
    '帮我查一下下周的课程安排',
    '我今天的计划任务有哪些',
    '查一下我的作品集',
    '社区最近有什么热门帖子',
  ],
  en: [
    'Show my schedule for next week',
    'What tasks are on my plan today',
    'Show my portfolio',
    'What is trending in the community',
  ],
}
const recommendItems = ref<string[]>([])

interface ToolItem {
  key: string
  icon: any
  zh: string
  en: string
  prompt: string
  color: string
}
const tools: ToolItem[] = [
  { key: 'schedule', icon: Calendar, zh: '课程安排', en: 'Schedule', prompt: '帮我查一下下周的课程安排', color: '#4d6bfe' },
  { key: 'plan', icon: Promotion, zh: '个人计划', en: 'Personal Plan', prompt: '我今天的计划任务有哪些，帮我梳理优先级', color: '#7c5cff' },
  { key: 'grade', icon: DataLine, zh: '成绩分析', en: 'Grades', prompt: '结合我的成绩记录，分析绩点、排名与学期趋势', color: '#16a34a' },
  { key: 'portfolio', icon: FolderOpened, zh: '作品集', en: 'Portfolio', prompt: '查一下我的作品集，帮我梳理可展示的项目', color: '#f59e0b' },
  { key: 'growth', icon: FolderOpened, zh: '成长档案', en: 'Growth Record', prompt: '帮我整理成长档案，汇总竞赛、荣誉与实践经历', color: '#0ea5e9' },
  { key: 'career', icon: Briefcase, zh: '求职简历', en: 'Resume', prompt: '根据我的成长档案和作品集，帮我打磨求职简历', color: '#ec4899' },
]

interface ExampleItem {
  key: string
  zh: string
  en: string
  tagsZh: string[]
  tagsEn: string[]
  prompt: string
  cover: string
}
const examples: ExampleItem[] = [
  {
    key: 'plan-board',
    zh: '学业规划看板',
    en: 'Study Plan Board',
    tagsZh: ['课程', '学分', '待办'],
    tagsEn: ['Courses', 'Credits', 'To-do'],
    prompt: '帮我做一份本学期学业规划，梳理课程表、未完成的计划任务与待办事项，给出优先级建议。',
    cover: preview('student-schedule.png'),
  },
  {
    key: 'grade-report',
    zh: '成绩分析报告',
    en: 'Grade Report',
    tagsZh: ['GPA', '排名', '趋势'],
    tagsEn: ['GPA', 'Rank', 'Trend'],
    prompt: '结合我的成绩记录，分析绩点、排名与学期趋势，找出薄弱环节并给出可执行的提升建议。',
    cover: preview('student-grades.png'),
  },
  {
    key: 'growth-record',
    zh: '成长档案梳理',
    en: 'Growth Record',
    tagsZh: ['竞赛', '荣誉', '实践'],
    tagsEn: ['Contest', 'Honor', 'Practice'],
    prompt: '帮我整理成长档案，把竞赛、荣誉、实践经历汇总成条理清晰、可用于叙述的成长素材。',
    cover: preview('student-growth.png'),
  },
  {
    key: 'resume',
    zh: '求职简历助手',
    en: 'Resume Assistant',
    tagsZh: ['经历', '技能', '投递'],
    tagsEn: ['Experience', 'Skills', 'Apply'],
    prompt: '根据我的成长档案和作品集，帮我打磨求职简历、技能描述与一段自我介绍。',
    cover: preview('student-home.png'),
  },
  {
    key: 'portfolio-review',
    zh: '项目作品集复盘',
    en: 'Portfolio Review',
    tagsZh: ['项目', '作品', '复盘'],
    tagsEn: ['Projects', 'Works', 'Review'],
    prompt: '帮我梳理现有项目作品集，按技术栈、实现亮点和可展示成果，整理成可以在面试中讲述的复盘清单。',
    cover: preview('teacher-portfolio.png'),
  },
  {
    key: 'contest-plan',
    zh: '学科竞赛备赛',
    en: 'Contest Prep',
    tagsZh: ['赛程', '备赛', '里程碑'],
    tagsEn: ['Schedule', 'Training', 'Milestone'],
    prompt: '结合我要参加的学科竞赛，帮我拆解赛程节点、备赛任务与练习计划，并给出阶段里程碑。',
    cover: preview('student-campus.png'),
  },
]

function label(item: { zh: string; en: string }) {
  return isEn.value ? item.en : item.zh
}
function tags(ex: ExampleItem) {
  return isEn.value ? ex.tagsEn : ex.tagsZh
}

function autoResize() {
  const el = textareaRef.value
  if (!el) return
  el.style.height = 'auto'
  el.style.height = Math.min(el.scrollHeight, 180) + 'px'
}

/** chips 行鼠标拖拽横滑 */
const drag = { down: false, startX: 0, startScroll: 0, moved: false }
function onDragDown(e: PointerEvent) {
  const row = e.currentTarget as HTMLElement
  drag.down = true
  drag.startX = e.pageX
  drag.startScroll = row.scrollLeft
  drag.moved = false
}
function onDragMove(e: PointerEvent) {
  if (!drag.down) return
  const row = e.currentTarget as HTMLElement
  const dx = e.pageX - drag.startX
  if (Math.abs(dx) > 4) drag.moved = true
  row.scrollLeft = drag.startScroll - dx
}
function onDragEnd() { drag.down = false }
/** 拖拽结束后抑制误触点击 */
function onClickGuard(e: MouseEvent, action: string) {
  if (drag.moved) { e.preventDefault(); e.stopPropagation(); drag.moved = false; return }
  onStart(action)
}

/** 发起对话：进入右侧对话视图并自动发送（附件 / 深度思考状态一并透传） */
async function onStart(text: string) {
  const q = text.trim()
  if ((!q && !pendingFiles.value.length) || sending.value) return
  sending.value = true
  const files = [...pendingFiles.value]
  const content = q || '请帮我看看这些文件'
  const deep = deepThinkEnabled.value
  pendingFiles.value = []
  draft.value = ''
  view.value = 'chat'
  chatKey.value++
  await nextTick()
  panelRef.value?.sendText(content, 'mentor', files, deep)
  sending.value = false
}

function onSubmit() {
  onStart(draft.value)
}

function goHome() {
  router.push('/student/today')
}

/** 选中既有会话：加载消息并进入对话视图 */
async function onSelect(conv: Conversation) {
  fetching.value = true
  store.setActive(conv.id)
  await store.fetchMessages(conv.id)
  const msgs = store.messages.map(m => ({
    id: m.id.toString(),
    role: m.role as 'user' | 'assistant',
    content: m.content,
    timestamp: m.timestamp,
  }))
  agentStore.replaceMessages(msgs)
  fetching.value = false
  view.value = 'chat'
  chatKey.value++
  if (isMobile.value) mobileSidebarVisible.value = false
}

/** 新建对话：清空消息，回到引导首页 */
function onNew() {
  store.setActive(null)
  agentStore.clearMessages()
  view.value = 'guide'
  chatKey.value++
  draft.value = ''
  if (isMobile.value) mobileSidebarVisible.value = false
}

onMounted(async () => {
  store.setActive(null)
  agentStore.clearMessages()
  store.fetchList()
  try {
    const items = await fetchRecommendations()
    recommendItems.value = items.length > 0 ? items : FALLBACK[isEn.value ? 'en' : 'zh']
  } catch {
    recommendItems.value = FALLBACK[isEn.value ? 'en' : 'zh']
  }
  nextTick(autoResize)
})
</script>

<style scoped>
.mentor-shell {
  display: flex;
  height: 100%;
  background: var(--bg-primary);
  border-radius: 12px;
  overflow: hidden;
  box-shadow: var(--shadow-lg);
}

.sidebar-container {
  width: 260px;
  flex-shrink: 0;
  display: flex;
  flex-direction: column;
  overflow: hidden;
  background: #fafafa;
}
.sidebar-container.collapsed {
  width: 48px;
}
/* 折叠后侧边栏内部头部已无可见内容，整块隐藏避免留白占位 */
.sidebar-container.collapsed :deep(.sidebar-header) {
  display: none;
}
.sidebar-container.collapsed .sidebar-topbar {
  flex-direction: column;
  gap: 6px;
  padding: 10px 9px;
}
.sidebar-container :deep(.sidebar) {
  flex: 1;
  min-height: 0;
}

/* 侧边栏顶部：左返回工作台胶囊，右折叠开关 */
.sidebar-topbar {
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 10px 10px 6px;
}
.sidebar-topbar--mobile {
  justify-content: flex-start;
}
.sidebar-back-btn {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  height: 34px;
  padding: 0 12px;
  border: none;
  border-radius: 10px;
  background: var(--bg-secondary);
  color: var(--text-primary);
  font-size: 13px;
  cursor: pointer;
  transition: background 0.15s, color 0.15s, border-color 0.15s;
  border: 1px solid var(--border-color);
}
.sidebar-back-btn:hover { background: var(--stu-primary-weak, #eef2ff); color: var(--stu-primary, #4d6bfe); }
.sidebar-back-icon { width: 16px; height: 16px; flex-shrink: 0; }
.sidebar-back-text {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.sidebar-toggle {
  flex-shrink: 0;
  width: 30px;
  height: 30px;
  display: flex;
  align-items: center;
  justify-content: center;
  border: none;
  border-radius: 8px;
  background: transparent;
  color: var(--text-secondary);
  cursor: pointer;
  transition: background 0.15s, color 0.15s;
}
.sidebar-toggle:hover { background: rgba(15, 23, 42, 0.05); color: var(--text-primary); }
.sidebar-toggle svg { width: 17px; height: 17px; }

/* 隐藏 Sidebar 自带的折叠按钮，统一由顶部右侧开关承担 */
.sidebar-container :deep(.sidebar-header .toggle-btn) {
  display: none;
}
.sidebar-container.collapsed .sidebar-back-btn {
  padding: 0;
  width: 30px;
  height: 30px;
  justify-content: center;
  border-radius: 9px;
}
.sidebar-container.collapsed .sidebar-toggle {
  width: 30px;
  height: 30px;
}

.mobile-sidebar-mask {
  position: fixed; inset: 0; z-index: 1400;
  background: rgba(15, 23, 42, 0.42);
  -webkit-backdrop-filter: blur(3px);
  backdrop-filter: blur(3px);
  animation: fadeIn 0.18s ease;
}
@keyframes fadeIn { from { opacity: 0; } to { opacity: 1; } }

.mobile-sidebar-drawer {
  position: fixed; top: 0; left: 0; bottom: 0;
  width: 86vw; max-width: 340px; z-index: 1401;
  display: flex;
  flex-direction: column;
  transform: translateX(-100%);
  transition: transform 0.24s cubic-bezier(0.4, 0, 0.2, 1);
  box-shadow: 2px 0 24px rgba(15, 23, 42, 0.18);
  border-radius: 0 16px 16px 0;
  overflow: hidden;
}
.mobile-sidebar-drawer :deep(.sidebar) { flex: 1; min-height: 0; }
.mobile-sidebar-drawer.open { transform: translateX(0); }

.main-wrap {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  background: var(--bg-secondary);
  overflow: hidden;
}

/* ===== 引导首页 ===== */
.guide-body {
  flex: 1;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

.guide-topbar {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 16px 24px 0;
}
.guide-menu {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  height: 34px;
  padding: 0 14px;
  border: 1px solid var(--border-color);
  border-radius: 10px;
  background: var(--bg-secondary);
  color: var(--text-primary);
  font-size: 13px;
  cursor: pointer;
}

/* 问候 + 输入卡：在主区水平、垂直居中，占满中部剩余高度 */
.guide-scroll {
  flex: 1;
  overflow-y: auto;
  display: flex;
  flex-direction: column;
  min-height: 0;
}

/* 问候 + 输入卡：水平居中，整体下移到页面居中位置 */
.guide-hero-block {
  width: 100%;
  max-width: 1000px;
  margin: 110px auto 24px;
  padding: 0 24px;
}

/* ===== 问候区 ===== */
.mentor-hero {
  max-width: 100%;
  margin: 0 auto 24px;
  text-align: center;
}
.mentor-greeting {
  margin: 0 0 10px;
  font-size: 28px;
  font-weight: 700;
  color: var(--text-primary);
  letter-spacing: 0.01em;
}
.mentor-subtitle {
  margin: 0;
  font-size: 14px;
  color: var(--text-secondary);
}

/* ===== 输入卡片 ===== */
.mentor-input-card {
  max-width: 100%;
  margin: 0 auto;
  background: var(--bg-secondary);
  border: 1px solid var(--border-color);
  border-radius: 18px;
  padding: 18px 18px 14px;
  box-shadow: var(--shadow-lg);
}
.mentor-textarea {
  width: 100%;
  border: none;
  outline: none;
  resize: none;
  background: transparent;
  color: var(--text-primary);
  font-size: 15px;
  line-height: 1.6;
  min-height: 64px;
}
.mentor-textarea::placeholder { color: var(--text-secondary); }
.mentor-input-actions {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 10px;
}
.mentor-input-tools {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 2px;
  min-width: 0;
}
.mentor-input-right {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-left: auto;
}
.mentor-input-hint {
  font-size: 12px;
  color: var(--text-secondary);
}
.mentor-pending-files {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-bottom: 8px;
}
.mentor-file-tag {
  cursor: pointer;
  max-width: 100%;
}
.mentor-file-tag :deep(.el-tag__content) {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.mentor-tool-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 32px;
  height: 32px;
  border: none;
  border-radius: 8px;
  background: transparent;
  color: var(--text-secondary, #6b7280);
  cursor: pointer;
  padding: 0;
  transition: background 0.15s, color 0.15s;
}
.mentor-tool-btn:hover:not(:disabled) {
  background: var(--bg-primary, #f3f4f6);
  color: var(--text-primary, #374151);
}
.mentor-tool-btn.active {
  background: rgba(64, 158, 255, 0.1);
  color: #409eff;
}
.mentor-tool-btn:disabled {
  opacity: 0.4;
  cursor: not-allowed;
}
.mentor-toggle {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 32px;
  padding: 0 10px;
  margin-right: 2px;
  border-radius: 16px;
  border: 1px solid var(--border-color, #e5e7eb);
  background: transparent;
  color: var(--text-secondary, #6b7280);
  font-size: 12.5px;
  cursor: pointer;
  white-space: nowrap;
  transition: all 0.15s;
}
.mentor-toggle:hover { background: var(--bg-primary, #f3f4f6); color: var(--text-primary, #374151); }
.mentor-toggle.active {
  border-color: #4d6bfe;
  background: rgba(77, 107, 254, 0.08);
  color: #4d6bfe;
}
.deep-think-icon {
  display: block;
  width: 16px;
  height: 16px;
  flex-shrink: 0;
}
.mentor-send {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  height: 38px;
  padding: 0 18px;
  border: none;
  border-radius: 10px;
  background: linear-gradient(135deg, var(--stu-primary, #4d6bfe), var(--stu-accent, #7c5cff));
  color: #fff;
  font-size: 14px;
  cursor: pointer;
  transition: opacity 0.2s, transform 0.15s;
}
.mentor-send:disabled { opacity: 0.45; cursor: not-allowed; }
.mentor-send:not(:disabled):hover { opacity: 0.92; }
.mentor-send:not(:disabled):active { transform: scale(0.98); }

/* ===== 通用区块 ===== */
.mentor-section {
  width: 100%;
  max-width: 1000px;
  margin: 0 auto 24px;
  padding: 0 24px;
}
.mentor-section-title {
  font-size: 14px;
  font-weight: 600;
  color: var(--text-primary);
  margin-bottom: 10px;
}
.mentor-section-hint {
  margin: -6px 0 10px;
  font-size: 12px;
  color: var(--text-secondary);
}
.mentor-chip-row {
  display: flex;
  flex-wrap: nowrap;
  gap: 8px;
  overflow-x: auto;
  scrollbar-width: none;
  -webkit-overflow-scrolling: touch;
  cursor: grab;
  user-select: none;
}
.mentor-chip-row:active { cursor: grabbing; }
.mentor-chip-row::-webkit-scrollbar { display: none; }
.mentor-chip {
  flex-shrink: 0;
  display: inline-flex;
  align-items: center;
  gap: 7px;
  height: 32px;
  padding: 0 12px;
  border: 1px solid var(--border-color);
  border-radius: 9px;
  background: var(--bg-secondary);
  color: var(--text-primary);
  font-size: 12.5px;
  white-space: nowrap;
  cursor: pointer;
  transition: background 0.2s, border-color 0.2s, transform 0.15s;
}
.mentor-chip:hover {
  background: var(--stu-primary-weak, #eef2ff);
  border-color: var(--stu-primary, #4d6bfe);
  color: var(--stu-primary, #4d6bfe);
}
.mentor-chip:active { transform: scale(0.98); }
.mentor-chip--tool { color: var(--text-secondary); }

/* ===== 实例卡片 ===== */
.mentor-example-grid {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 12px;
}
.mentor-example {
  text-align: left;
  background: var(--bg-secondary);
  border: 1px solid var(--border-color);
  border-radius: 14px;
  padding: 14px;
  cursor: pointer;
  transition: box-shadow 0.2s, border-color 0.2s, transform 0.15s;
}
.mentor-example:hover {
  border-color: var(--stu-primary, #4d6bfe);
  box-shadow: var(--shadow-lg);
}
.mentor-example:active { transform: scale(0.99); }
.mentor-example-head {
  display: flex;
  align-items: flex-start;
  gap: 12px;
}
.mentor-example-main { flex: 1; min-width: 0; }
.mentor-example-name-row {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-bottom: 6px;
}
.mentor-example-name {
  font-size: 14px;
  font-weight: 600;
  color: var(--text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.mentor-example-arrow {
  flex-shrink: 0;
  color: var(--text-secondary);
}
.mentor-example-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.mentor-example-tag {
  font-size: 12px;
  color: var(--text-secondary);
  background: var(--bg-primary);
  border: 1px solid var(--border-color);
  border-radius: 6px;
  padding: 2px 8px;
}
.mentor-example-cover {
  position: relative;
  flex-shrink: 0;
  width: 96px;
  height: 60px;
  border-radius: 10px;
  overflow: hidden;
  background: var(--bg-primary);
  box-shadow: 0 2px 8px rgba(15, 23, 42, 0.12);
}
.mentor-example-cover::before {
  content: '';
  position: absolute;
  inset: 0;
  border-radius: inherit;
  box-shadow: inset 0 0 0 1px rgba(15, 23, 42, 0.06);
}
.mentor-example-img {
  width: 100%;
  height: 100%;
  object-fit: cover;
  display: block;
}

@media (max-width: 1023px) {
  .mentor-example-grid { grid-template-columns: repeat(2, 1fr); }
}
@media (max-width: 767px) {
  .mentor-toggle { padding: 0 9px; }
  .mentor-toggle span { font-size: 12px; }
  .guide-topbar { padding: 12px 16px 0; }
  .guide-scroll { flex: 1 1 0; }
  .guide-hero-block { margin: 20px auto 24px; padding: 0 16px; }
  .mentor-hero { margin: 0 0 20px; }
  .mentor-greeting { font-size: 24px; }
  .mentor-input-card, .mentor-section { max-width: 100%; padding-left: 16px; padding-right: 16px; }
  .mentor-example-grid { grid-template-columns: 1fr; }
}
</style>
