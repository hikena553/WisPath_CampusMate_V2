<template>
  <div class="shredder" :class="{ 'is-inline': inline, 'is-busy': phase === 'shredding' }">
    <!-- 便签纸：写一句，然后撕碎 -->
    <div class="shred-paper" :class="{ 'is-shredding': phase === 'shredding', 'is-done': phase === 'done' }">
      <textarea
        v-model="note"
        class="shred-input"
        maxlength="120"
        rows="3"
        placeholder="把此刻的烦心事写下来，撕碎它…（选填）"
        :disabled="phase !== 'edit'"
      />
      <div class="shred-paper-foot">
        <span>{{ note.length }}/120</span>
        <span class="shred-paper-hint">写给自己，不会有人看到</span>
      </div>
      <div v-if="phase === 'shredding'" class="shred-strips" aria-hidden="true">
        <span v-for="i in 14" :key="i" :style="{ '--i': i }"></span>
      </div>
    </div>

    <!-- 心情选择 -->
    <div class="shred-moods" role="group" aria-label="此刻的心情">
      <button
        v-for="m in MOODS" :key="m.emotion" type="button"
        class="shred-mood" :class="{ on: emotion === m.emotion }"
        :disabled="phase !== 'edit'"
        @click="emotion = m.emotion"
      >
        <span class="shred-mood-emoji">{{ m.emoji }}</span>
        <span>{{ m.label }}</span>
      </button>
    </div>

    <!-- 触发事件（选填）：帮情绪节律报告找到情绪的来源 -->
    <div class="shred-triggers" role="group" aria-label="触发事件（选填）">
      <span class="shred-triggers-label">触发事件</span>
      <button
        v-for="t in TRIGGERS" :key="t.value" type="button"
        class="shred-trigger" :class="{ on: triggerTag === t.value }"
        :disabled="phase !== 'edit'"
        @click="triggerTag = triggerTag === t.value ? '' : t.value"
      >{{ t.label }}</button>
    </div>

    <!-- 粉碎机 -->
    <button
      type="button" class="shred-bin"
      :class="{ 'is-working': phase === 'shredding', 'is-done': phase === 'done' }"
      :disabled="!canShred"
      @click="shred"
    >
      <span class="shred-bin-body">
        <img :src="siteMascot" alt="" class="shred-bin-mascot" draggable="false" />
        <span class="shred-bin-copy">
          <b>{{ phase === 'shredding' ? '正在粉碎…' : phase === 'done' ? '已回收' : '投进情绪粉碎机' }}</b>
          <i>{{ phase === 'done' ? '坏情绪已经离开你了' : '粉碎后绵小城会给你一个小建议' }}</i>
        </span>
      </span>
    </button>

    <!-- 结果：安抚 + 可执行的一小步 -->
    <div v-if="phase === 'done'" class="shred-result">
      <p class="shred-comfort">{{ comfortText }}</p>
      <div class="shred-action">
        <div class="shred-action-main">
          <b>{{ action.title }}</b>
          <p>{{ action.text }}</p>
        </div>
        <button type="button" class="shred-action-add" :disabled="actionAdded" @click="addAction">
          {{ actionAdded ? '✓ 已加入' : '＋ 加入今天要做' }}
        </button>
      </div>
      <div class="shred-result-foot">
        <button type="button" class="shred-again" @click="reset">再写一条</button>
        <button type="button" class="shred-finish" @click="emit('close')">先这样</button>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { useSiteConfig } from '@/composables/useSiteConfig'
import { recordEmotion } from '@/api/emotion'
import { createQuickTask } from '@/api/plan'

withDefaults(defineProps<{
  /** 嵌在页面里（情绪树洞）时去掉外层弹窗的留白 */
  inline?: boolean
}>(), { inline: false })

const emit = defineEmits<{ (e: 'created'): void; (e: 'close'): void }>()

const { siteMascot } = useSiteConfig()

const MOODS = [
  { emotion: 'happy', emoji: '😊', label: '开心' },
  { emotion: 'neutral', emoji: '😐', label: '平静' },
  { emotion: 'sad', emoji: '😢', label: '难过' },
  { emotion: 'angry', emoji: '😠', label: '生气' },
  { emotion: 'fearful', emoji: '😨', label: '害怕' },
]

/** 触发事件快捷标签（与后端 EmotionService.TRIGGER_LABELS 对齐） */
const TRIGGERS = [
  { value: 'study', label: '学习压力' },
  { value: 'relation', label: '人际' },
  { value: 'sleep', label: '睡眠' },
  { value: 'family', label: '家庭' },
  { value: 'other', label: '其他' },
]

/** 安慰文案：按情绪给一句，不评判、不说教 */
const COMFORT: Record<string, string> = {
  happy: '开心也值得被认真记住，它是你攒下的能量。',
  neutral: '平静也是一种状态，留一点空间给自己。',
  sad: '难过被看见了，它不用马上好起来。',
  angry: '生气说明有东西碰到了你的边界，先让它离开身体。',
  fearful: '害怕的时候，先只处理眼前这一小步。',
}
/** 行动建议：把情绪转成一件 5 分钟能开始的小事 */
const ACTIONS: Record<string, { title: string; text: string }> = {
  happy: { title: '记下这份开心', text: '把今天让你开心的事写进成长档案，以后还能翻到。' },
  neutral: { title: '保持节奏', text: '给自己倒杯水，继续手上的事，别急着切换。' },
  sad: { title: '给自己十分钟', text: '听一首喜欢的歌，或给信任的人发一条消息。' },
  angry: { title: '把怒气用掉', text: '快走 10 分钟或做一组拉伸，再回来看这件事。' },
  fearful: { title: '拆出最小一步', text: '把担心的事写成一句可执行的小任务，先做 5 分钟。' },
}

const phase = ref<'edit' | 'shredding' | 'done'>('edit')
const emotion = ref('')
const note = ref('')
const triggerTag = ref('')
const actionAdded = ref(false)

const canShred = computed(() => phase.value === 'edit' && !!emotion.value)
const comfortText = computed(() => COMFORT[emotion.value] || COMFORT.neutral)
const action = computed(() => ACTIONS[emotion.value] || ACTIONS.neutral)

/** 碎纸音：Web Audio 合成白噪声 burst，不依赖音频素材 */
function playShredSound() {
  try {
    const Ctx = window.AudioContext || (window as any).webkitAudioContext
    if (!Ctx) return
    const ctx = new Ctx()
    const duration = 0.55
    const buffer = ctx.createBuffer(1, Math.floor(ctx.sampleRate * duration), ctx.sampleRate)
    const data = buffer.getChannelData(0)
    for (let i = 0; i < data.length; i++) {
      const t = i / data.length
      // 纸张撕裂：白噪声 × 衰减包络 × 轻微抖动
      data[i] = (Math.random() * 2 - 1) * Math.pow(1 - t, 1.6) * (0.5 + 0.5 * Math.sin(t * 90))
    }
    const src = ctx.createBufferSource()
    src.buffer = buffer
    const filter = ctx.createBiquadFilter()
    filter.type = 'bandpass'
    filter.frequency.value = 1800
    filter.Q.value = 0.7
    const gain = ctx.createGain()
    gain.gain.value = 0.22
    src.connect(filter)
    filter.connect(gain)
    gain.connect(ctx.destination)
    src.start()
    src.onended = () => { void ctx.close() }
  } catch {
    // 浏览器未解锁音频时静默，不影响主流程
  }
}

async function shred() {
  if (!canShred.value) return
  phase.value = 'shredding'
  playShredSound()
  const text = note.value.trim()
  try {
    await recordEmotion(emotion.value, 1, 'shredder', null, text || null, triggerTag.value || null)
  } catch {
    phase.value = 'edit'
    ElMessage.error('投递失败，请稍后再试')
    return
  }
  // 让纸条动画播完再露出结果
  window.setTimeout(() => {
    phase.value = 'done'
    emit('created')
  }, 720)
}

async function addAction() {
  if (actionAdded.value) return
  const today = new Date()
  const due = `${today.getFullYear()}-${String(today.getMonth() + 1).padStart(2, '0')}-${String(today.getDate()).padStart(2, '0')}`
  try {
    await createQuickTask({ title: action.value.title, note: action.value.text, due_date: due })
    actionAdded.value = true
    ElMessage.success('已加入今天要做')
  } catch {
    ElMessage.error('加入失败，请稍后再试')
  }
}

function reset() {
  phase.value = 'edit'
  note.value = ''
  emotion.value = ''
  triggerTag.value = ''
  actionAdded.value = false
}
</script>

<style scoped>
.shredder { display: flex; flex-direction: column; gap: 12px; }
.shredder.is-inline { padding: 0; }

/* ── 便签纸 ── */
.shred-paper {
  position: relative;
  padding: 14px 14px 8px;
  border-radius: 14px;
  background:
    repeating-linear-gradient(180deg, transparent 0 27px, rgba(120, 110, 80, .10) 27px 28px),
    #fffdf5;
  border: 1px solid #ece4cf;
  box-shadow: 0 2px 10px rgba(120, 100, 60, .06);
  overflow: hidden;
  transition: opacity .2s ease;
}
.shred-paper.is-done { opacity: .55; }
.shred-input {
  width: 100%;
  border: 0;
  outline: 0;
  resize: none;
  background: transparent;
  color: #3f3a2f;
  font-family: inherit;
  font-size: 13.5px;
  line-height: 28px;
  min-height: 84px;
}
.shred-input::placeholder { color: #b3a98f; }
.shred-paper-foot {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 10.5px;
  color: #b3a98f;
}
.shred-paper-hint { margin-left: auto; }

/* 撕碎动画：便签被切成 14 条纸条向下掉落 */
.shred-strips { position: absolute; inset: 0; display: flex; overflow: hidden; pointer-events: none; }
.shred-strips span {
  flex: 1;
  background: #fffdf5;
  border-right: 1px dashed rgba(120, 110, 80, .16);
  transform-origin: top center;
  animation: stripFall .72s cubic-bezier(.36, 0, .7, .5) forwards;
  animation-delay: calc(var(--i) * 16ms);
}
@keyframes stripFall {
  0% { transform: translateY(0) rotate(0); opacity: 1; }
  100% { transform: translateY(130px) rotate(calc((var(--i) - 7) * 1.6deg)); opacity: 0; }
}

/* ── 心情 ── */
.shred-moods { display: grid; grid-template-columns: repeat(5, minmax(0, 1fr)); gap: 8px; }
.shred-mood {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 3px;
  padding: 8px 4px;
  border: 1px solid #eceef1;
  border-radius: 12px;
  background: #fafbfc;
  color: var(--stu-muted, #6b7280);
  font-size: 11.5px;
  font-family: inherit;
  cursor: pointer;
  transition: transform .16s var(--stu-ease, ease), border-color .16s, background .16s;
}
.shred-mood:hover { border-color: #d8dde4; }
.shred-mood:active { transform: scale(.95); }
.shred-mood.on {
  border-color: var(--stu-primary, #4d6bfe);
  background: var(--stu-primary-weak, #eef2ff);
  color: #3247c4;
  font-weight: 600;
}
.shred-mood-emoji { font-size: 20px; line-height: 1; }
.shred-mood:disabled { cursor: default; opacity: .7; }

/* ── 触发事件 ── */
.shred-triggers { display: flex; flex-wrap: wrap; align-items: center; gap: 6px; }
.shred-triggers-label { font-size: 11px; color: #9aa3af; margin-right: 2px; }
.shred-trigger {
  padding: 4px 10px;
  border: 1px solid #eceef1;
  border-radius: 999px;
  background: #fafbfc;
  color: #7a828f;
  font-size: 11.5px;
  font-family: inherit;
  cursor: pointer;
  transition: border-color .16s, background .16s, color .16s;
}
.shred-trigger:hover { border-color: #d8dde4; }
.shred-trigger.on {
  border-color: #c7b3f5;
  background: #f3efff;
  color: #6d4fd1;
  font-weight: 600;
}
.shred-trigger:disabled { cursor: default; opacity: .7; }

/* ── 粉碎机 ── */
.shred-bin {
  position: relative;
  display: flex;
  flex-direction: column;
  align-items: stretch;
  gap: 0;
  padding: 0;
  border: 0;
  background: transparent;
  font-family: inherit;
  cursor: pointer;
}
.shred-bin-body {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 12px 16px;
  border-radius: 14px;
  background: linear-gradient(160deg, #23262d, #15171c);
  color: #fff;
  box-shadow: inset 0 5px 9px -5px rgba(0, 0, 0, .6), 0 6px 18px rgba(17, 19, 24, .18);
  transition: transform .18s var(--stu-ease, ease), box-shadow .18s;
}
.shred-bin:hover .shred-bin-body { transform: translateY(-1px); box-shadow: inset 0 5px 9px -5px rgba(0, 0, 0, .6), 0 10px 24px rgba(17, 19, 24, .24); }
.shred-bin:active .shred-bin-body { transform: scale(.985); }
.shred-bin:disabled { cursor: default; opacity: .7; }
.shred-bin.is-working .shred-bin-body { animation: binShake .5s ease-in-out infinite; }
.shred-bin.is-done .shred-bin-body {
  background: linear-gradient(160deg, #1f6b4d, #14503a);
  box-shadow: inset 0 5px 9px -5px rgba(0, 0, 0, .4), 0 6px 18px rgba(20, 80, 58, .22);
}
@keyframes binShake {
  0%, 100% { transform: translateX(0); }
  25% { transform: translateX(-1.5px) rotate(-.3deg); }
  75% { transform: translateX(1.5px) rotate(.3deg); }
}
.shred-bin-mascot { width: 38px; height: 38px; object-fit: contain; flex: none; }
.shred-bin-copy { display: flex; flex-direction: column; gap: 2px; text-align: left; }
.shred-bin-copy b { font-size: 13.5px; font-weight: 650; }
.shred-bin-copy i { font-style: normal; font-size: 11px; color: rgba(255, 255, 255, .62); }

/* ── 结果 ── */
.shred-result { display: flex; flex-direction: column; gap: 10px; }
.shred-comfort {
  margin: 0;
  padding: 11px 13px;
  border-radius: 12px;
  background: #f6f8ff;
  color: #3247c4;
  font-size: 12.5px;
  line-height: 1.65;
}
.shred-action {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 12px 14px;
  border: 1px solid #f0f1f3;
  border-radius: 12px;
  background: #fff;
}
.shred-action-main { flex: 1; min-width: 0; }
.shred-action-main b { display: block; font-size: 13px; color: var(--stu-ink, #111318); }
.shred-action-main p { margin: 3px 0 0; font-size: 11.5px; line-height: 1.55; color: var(--stu-muted, #6b7280); }
.shred-action-add {
  flex: none;
  height: 30px;
  padding: 0 12px;
  border: 1px solid var(--stu-primary, #4d6bfe);
  border-radius: 999px;
  background: var(--stu-primary, #4d6bfe);
  color: #fff;
  font-size: 12px;
  font-family: inherit;
  cursor: pointer;
}
.shred-action-add:disabled { opacity: .65; cursor: default; }
.shred-result-foot { display: flex; align-items: center; gap: 10px; }
.shred-again, .shred-finish {
  height: 30px;
  padding: 0 14px;
  border-radius: 999px;
  font-size: 12px;
  font-family: inherit;
  cursor: pointer;
}
.shred-again { border: 1px solid var(--stu-border, #e9ebee); background: #fff; color: var(--stu-ink-2, #374151); }
.shred-finish { margin-left: auto; border: 0; background: transparent; color: var(--stu-subtle, #9aa0a6); }

/* 深色 */
html.dark .shred-paper {
  background:
    repeating-linear-gradient(180deg, transparent 0 27px, rgba(255, 255, 255, .05) 27px 28px),
    #262a31;
  border-color: #343a44;
}
html.dark .shred-input { color: #e8eaee; }
html.dark .shred-mood { background: #22272f; border-color: #2f3540; color: #9aa3af; }
html.dark .shred-mood.on { background: rgba(77, 107, 254, .2); border-color: #7f96ff; color: #c3ccff; }
html.dark .shred-comfort { background: rgba(77, 107, 254, .14); color: #aab9ff; }
html.dark .shred-action { background: var(--stu-surface, #1a1d23); border-color: #2a2f39; }
html.dark .shred-action-main b { color: #e8eaee; }
html.dark .shred-again { background: #22272f; border-color: #2f3540; color: #c6ccd5; }
</style>
