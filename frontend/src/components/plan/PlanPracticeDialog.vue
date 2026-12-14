<template>
  <ResponsivePopup
    :model-value="modelValue"
    title="本关自测"
    width="680px"
    @update:model-value="close"
  >
    <div class="ppg">
      <header class="ppg-head">
        <div>
          <p class="ppg-kicker">PLAY & CHECK</p>
          <h3>{{ task?.title || '阶段自测' }}</h3>
          <p class="ppg-sub">
            用本关任务与关卡目标复盘；{{ targetScore }} 分达标。
            <span v-if="task?.target_value" class="ppg-target">目标 {{ task.target_value }} 分</span>
          </p>
        </div>
        <div class="ppg-tabs">
          <button type="button" :class="{ on: mode === 'flash' }" @click="switchMode('flash')">闪卡速记</button>
          <button type="button" :class="{ on: mode === 'match' }" @click="switchMode('match')">配对挑战</button>
        </div>
      </header>

      <div v-if="!hasContent" class="ppg-empty">
        当前计划还没有可复盘的任务。先添加几条学习任务，再回来自测。
      </div>

      <template v-else-if="!showResult && mode === 'flash'">
        <div class="ppg-flash">
          <button type="button" class="ppg-card" :class="{ revealed }" @click="revealed = !revealed">
            <span class="ppg-card-count">{{ flashIndex + 1 }} / {{ deck.length }}</span>
            <strong class="ppg-card-front">{{ currentCard?.front }}</strong>
            <span v-if="revealed" class="ppg-card-back">{{ currentCard?.back }}</span>
            <span class="ppg-card-tip">{{ revealed ? '点击卡片翻回正面' : '点击卡片查看提示' }}</span>
          </button>
          <div v-if="revealed" class="ppg-rates">
            <button type="button" class="is-blank" @click="rate(0)">没印象</button>
            <button type="button" class="is-fuzzy" @click="rate(0.5)">有点模糊</button>
            <button type="button" class="is-known" @click="rate(1)">记住了</button>
          </div>
          <div class="ppg-progress"><i :style="{ width: `${flashProgress}%` }"></i></div>
        </div>
      </template>

      <template v-else-if="!showResult && mode === 'match'">
        <p class="ppg-match-hint">把左边的关卡和右边对应的目标连起来。选错会记一次失误。</p>
        <div class="ppg-match">
          <div class="ppg-col">
            <button
              v-for="item in leftItems"
              :key="`l-${item.id}`"
              type="button"
              class="ppg-pair"
              :class="pairState(item.id, 'left')"
              @click="pickLeft(item.id)"
            >{{ item.text }}</button>
          </div>
          <div class="ppg-col">
            <button
              v-for="item in rightItems"
              :key="`r-${item.id}`"
              type="button"
              class="ppg-pair"
              :class="pairState(item.id, 'right')"
              @click="pickRight(item.id)"
            >{{ item.text }}</button>
          </div>
        </div>
        <div class="ppg-match-meta">
          <span>已配对 {{ matched.length }} / {{ pairs.length }}</span>
          <span>失误 {{ mistakes }} 次</span>
        </div>
      </template>

      <div v-if="showResult" class="ppg-result">
        <div class="ppg-score">
          <b>{{ score }}</b><span>分</span>
        </div>
        <div class="ppg-stars">{{ '★'.repeat(stars) }}<em>{{ '★'.repeat(3 - stars) }}</em></div>
        <p class="ppg-result-line">
          {{ passed ? '达标了，这一关的知识点记得不错。' : `差一点，${targetScore} 分达标，再来一次会更稳。` }}
        </p>
        <p class="ppg-result-note">这是基于计划内容的复盘游戏，不计入正式成绩；记录后会写入任务进度。</p>
        <div v-if="weakItems.length" class="ppg-weak">
          <span>需要再看看：</span>
          <i v-for="item in weakItems" :key="item">{{ item }}</i>
        </div>
      </div>
    </div>

    <template #footer>
      <el-button @click="close">关闭</el-button>
      <el-button v-if="showResult" @click="restart">再玩一次</el-button>
      <el-button v-if="showResult" type="primary" :loading="saving" @click="record">记录成绩并完成</el-button>
    </template>
  </ResponsivePopup>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import ResponsivePopup from '@/components/common/ResponsivePopup.vue'
import { recordTask, type PlanStage, type PlanTask } from '@/api/plan'

interface FlashCard { id: string; front: string; back: string }
interface MatchPair { id: string; left: string; right: string }
interface MatchItem { id: string; text: string }

const props = withDefaults(defineProps<{
  modelValue: boolean
  task?: PlanTask | null
  stages?: PlanStage[]
  tasks?: PlanTask[]
}>(), {
  task: null,
  stages: () => [],
  tasks: () => [],
})

const emit = defineEmits<{
  (e: 'update:modelValue', value: boolean): void
  (e: 'saved', payload: { score: number }): void
}>()

const mode = ref<'flash' | 'match'>('flash')
const deck = ref<FlashCard[]>([])
const pairs = ref<MatchPair[]>([])
const leftItems = ref<MatchItem[]>([])
const rightItems = ref<MatchItem[]>([])
const flashIndex = ref(0)
const revealed = ref(false)
const ratings = ref<{ front: string; rating: number }[]>([])
const flashDone = ref(false)
const selectedLeft = ref<string | null>(null)
const selectedRight = ref<string | null>(null)
const matched = ref<string[]>([])
const mistakes = ref(0)
const wrongIds = ref<string[]>([])
const lock = ref(false)
const saving = ref(false)

const targetScore = computed(() => props.task?.target_value || 60)
const hasContent = computed(() => deck.value.length > 0 || pairs.value.length > 0)
const currentCard = computed(() => deck.value[flashIndex.value] || null)
const flashProgress = computed(() => deck.value.length ? Math.round(((flashIndex.value + (flashDone.value ? 1 : 0)) / deck.value.length) * 100) : 0)

const flashScore = computed(() => {
  if (!deck.value.length) return 0
  const total = ratings.value.reduce((sum, item) => sum + item.rating, 0)
  return Math.round((total / deck.value.length) * 100)
})

const matchScore = computed(() => {
  if (!pairs.value.length) return 0
  return Math.max(0, Math.round((matched.value.length / pairs.value.length) * 100) - mistakes.value * 5)
})

const showResult = computed(() => mode.value === 'flash' ? flashDone.value : matched.value.length > 0 && matched.value.length >= pairs.value.length)
const score = computed(() => mode.value === 'flash' ? flashScore.value : matchScore.value)
const stars = computed(() => score.value >= 85 ? 3 : score.value >= 70 ? 2 : score.value >= 55 ? 1 : 0)
const passed = computed(() => score.value >= targetScore.value)
const weakItems = computed(() => ratings.value.filter(r => r.rating < 1).map(r => r.front).slice(0, 4))

watch(() => props.modelValue, (visible) => {
  if (visible) resetAll()
})

function shuffle<T>(list: T[]): T[] {
  const arr = list.slice()
  for (let i = arr.length - 1; i > 0; i--) {
    const j = Math.floor(Math.random() * (i + 1))
    ;[arr[i], arr[j]] = [arr[j], arr[i]]
  }
  return arr
}

function stageGoal(stageId: number | null): string {
  const stage = props.stages.find(s => s.id === stageId)
  return stage?.goal || ''
}

function buildDeck() {
  const task = props.task
  const stageMap = new Map(props.stages.map(s => [s.id, s]))
  const pool = props.tasks.filter(t =>
    t.id !== task?.id && t.kind !== 'quiz' && t.kind !== 'game',
  )
  const sameStage = task?.stage_id ? pool.filter(t => t.stage_id === task.stage_id) : []
  const picked = (sameStage.length >= 3 ? sameStage : pool).slice(0, 8)
  const cards: FlashCard[] = picked.map(t => ({
    id: `t-${t.id}`,
    front: t.title,
    back: t.description?.trim()
      || stageGoal(t.stage_id)
      || (t.tags ? `关键词：${t.tags}` : '能复述出这项任务的完成标准即可。'),
  }))
  if (cards.length < 3) {
    for (const stage of props.stages.slice(0, 8)) {
      if (!stage.goal) continue
      cards.push({
        id: `s-${stage.id}`,
        front: stage.title,
        back: stage.goal,
      })
    }
  }
  deck.value = cards.slice(0, 8)

  let matchPairs: MatchPair[] = props.stages
    .filter(s => !!s.goal)
    .slice(0, 5)
    .map(s => ({
      id: `s-${s.id}`,
      left: s.title,
      right: (s.goal || '').length > 46 ? `${(s.goal || '').slice(0, 46)}…` : (s.goal || ''),
    }))
  if (matchPairs.length < 2) {
    matchPairs = picked
      .filter(t => !!t.tags)
      .slice(0, 5)
      .map(t => ({
        id: `t-${t.id}`,
        left: t.title,
        right: t.tags || stageMap.get(t.stage_id || -1)?.title || '学习任务',
      }))
  }
  pairs.value = matchPairs
  leftItems.value = shuffle(matchPairs.map(p => ({ id: p.id, text: p.left })))
  rightItems.value = shuffle(matchPairs.map(p => ({ id: p.id, text: p.right })))
}

function resetAll() {
  buildDeck()
  mode.value = deck.value.length ? 'flash' : 'match'
  flashIndex.value = 0
  revealed.value = false
  ratings.value = []
  flashDone.value = false
  selectedLeft.value = null
  selectedRight.value = null
  matched.value = []
  mistakes.value = 0
  wrongIds.value = []
  lock.value = false
  saving.value = false
}

function switchMode(next: 'flash' | 'match') {
  if (mode.value === next) return
  if (next === 'flash' && !deck.value.length) {
    ElMessage.info('当前计划还没有可做成闪卡的任务')
    return
  }
  mode.value = next
  selectedLeft.value = null
  selectedRight.value = null
  matched.value = []
  mistakes.value = 0
  wrongIds.value = []
  flashIndex.value = 0
  revealed.value = false
  ratings.value = []
  flashDone.value = false
}

function rate(rating: number) {
  const card = currentCard.value
  if (!card) return
  ratings.value.push({ front: card.front, rating })
  revealed.value = false
  if (flashIndex.value + 1 >= deck.value.length) {
    flashDone.value = true
  } else {
    flashIndex.value += 1
  }
}

function pairState(id: string, side: 'left' | 'right') {
  if (matched.value.includes(id)) return 'is-matched'
  if (wrongIds.value.includes(id)) return 'is-wrong'
  if (side === 'left' && selectedLeft.value === id) return 'is-picked'
  if (side === 'right' && selectedRight.value === id) return 'is-picked'
  return ''
}

function pickLeft(id: string) {
  if (lock.value || matched.value.includes(id)) return
  selectedLeft.value = id
  tryMatch()
}

function pickRight(id: string) {
  if (lock.value || matched.value.includes(id)) return
  selectedRight.value = id
  tryMatch()
}

function tryMatch() {
  if (!selectedLeft.value || !selectedRight.value) return
  if (selectedLeft.value === selectedRight.value) {
    if (!matched.value.includes(selectedLeft.value)) matched.value.push(selectedLeft.value)
    selectedLeft.value = null
    selectedRight.value = null
    return
  }
  mistakes.value += 1
  wrongIds.value = [selectedLeft.value, selectedRight.value]
  lock.value = true
  window.setTimeout(() => {
    wrongIds.value = []
    selectedLeft.value = null
    selectedRight.value = null
    lock.value = false
  }, 420)
}

async function record() {
  if (!props.task) {
    ElMessage.warning('没有关联的任务')
    return
  }
  saving.value = true
  try {
    const result = await recordTask(props.task.id, {
      metric: 'score',
      value: score.value,
      passed: passed.value,
      note: mode.value === 'flash' ? `闪卡速记 ${score.value} 分` : `配对挑战 ${score.value} 分`,
      study_date: new Date().toLocaleDateString('en-CA'),
    })
    ElMessage.success(result.task_done ? '自测达标，任务已完成' : '自测成绩已记录')
    emit('saved', { score: score.value })
    emit('update:modelValue', false)
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '记录失败')
  } finally {
    saving.value = false
  }
}

function restart() {
  resetAll()
}

function close() {
  emit('update:modelValue', false)
}
</script>

<style scoped>
.ppg { display: flex; flex-direction: column; gap: 14px; min-height: 340px; }
.ppg-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 16px; }
.ppg-kicker { margin: 0; font-size: 10px; letter-spacing: .14em; color: var(--stu-primary, #4d6bfe); font-weight: 700; }
.ppg-head h3 { margin: 4px 0 0; font-size: 19px; line-height: 1.3; color: var(--stu-ink, #14171a); }
.ppg-sub { margin: 4px 0 0; font-size: 11.5px; color: var(--stu-muted, #6b7280); }
.ppg-target { margin-left: 6px; padding: 1px 7px; border-radius: 999px; background: #eef3ff; color: #3563d9; font-size: 10.5px; }
.ppg-tabs { display: flex; flex: none; gap: 2px; padding: 3px; border-radius: 10px; background: #f3f5f8; }
.ppg-tabs button { border: 0; background: transparent; padding: 6px 12px; border-radius: 8px; font-size: 11.5px; color: #6b7280; cursor: pointer; }
.ppg-tabs button.on { background: #fff; color: var(--stu-ink, #14171a); box-shadow: 0 1px 3px rgba(17, 19, 24, .08); font-weight: 600; }

.ppg-empty { padding: 46px 20px; text-align: center; font-size: 12px; color: var(--stu-subtle, #9aa0a6); }

.ppg-flash { display: flex; flex-direction: column; align-items: center; gap: 14px; padding: 6px 0 2px; }
.ppg-card { position: relative; display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 10px; width: 100%; min-height: 176px; padding: 26px 30px; border: 1px solid #e6eaf2; border-radius: 18px; background: linear-gradient(160deg, #fbfcff 0%, #f4f7ff 100%); cursor: pointer; text-align: center; }
.ppg-card.revealed { background: #fff; border-color: rgba(77, 107, 254, .32); box-shadow: 0 10px 30px rgba(49, 78, 173, .08); }
.ppg-card-count { position: absolute; top: 12px; left: 16px; font-size: 10.5px; color: #9aa0a6; }
.ppg-card-front { font-size: 18px; line-height: 1.45; color: var(--stu-ink, #14171a); }
.ppg-card-back { max-width: 90%; font-size: 12.5px; line-height: 1.65; color: #4b5563; }
.ppg-card-tip { font-size: 10.5px; color: #a6adb8; }
.ppg-rates { display: flex; gap: 8px; }
.ppg-rates button { min-width: 92px; padding: 9px 14px; border-radius: 999px; border: 1px solid #e7ebf2; background: #fff; font-size: 11.5px; font-weight: 600; cursor: pointer; }
.ppg-rates .is-blank { color: #d05b5b; border-color: #f3d6d6; background: #fff8f8; }
.ppg-rates .is-fuzzy { color: #b27a1a; border-color: #f3e3c4; background: #fffbf2; }
.ppg-rates .is-known { color: #1f7a4d; border-color: #d3ead9; background: #f5fcf7; }
.ppg-progress { width: 100%; height: 4px; border-radius: 999px; background: #eef1f6; overflow: hidden; }
.ppg-progress i { display: block; height: 100%; border-radius: inherit; background: var(--stu-primary, #4d6bfe); transition: width .3s ease; }

.ppg-match-hint { margin: 0; font-size: 11px; color: var(--stu-subtle, #9aa0a6); }
.ppg-match { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; }
.ppg-col { display: flex; flex-direction: column; gap: 8px; }
.ppg-pair { width: 100%; min-height: 44px; padding: 9px 11px; border: 1px solid #e9edf3; border-radius: 10px; background: #fff; color: #3f4752; font-size: 11.5px; line-height: 1.45; text-align: left; cursor: pointer; transition: border-color .15s, background .15s, transform .15s; }
.ppg-pair:hover { border-color: #c9d6ff; }
.ppg-pair.is-picked { border-color: var(--stu-primary, #4d6bfe); background: #f2f5ff; color: #2747b8; }
.ppg-pair.is-matched { border-color: #cfe9d8; background: #f2fbf5; color: #1f7a4d; cursor: default; }
.ppg-pair.is-wrong { border-color: #efc4c4; background: #fff5f5; color: #c14545; animation: ppg-shake .32s ease; }
.ppg-match-meta { display: flex; justify-content: space-between; font-size: 11px; color: var(--stu-subtle, #9aa0a6); }
@keyframes ppg-shake { 0%, 100% { transform: translateX(0); } 30% { transform: translateX(-3px); } 60% { transform: translateX(3px); } }

.ppg-result { display: flex; flex-direction: column; align-items: center; gap: 8px; padding: 18px 20px 8px; text-align: center; }
.ppg-score { display: flex; align-items: baseline; gap: 2px; color: var(--stu-primary, #4d6bfe); }
.ppg-score b { font-size: 46px; line-height: 1; letter-spacing: -.04em; }
.ppg-score span { font-size: 13px; font-weight: 600; }
.ppg-stars { font-size: 18px; letter-spacing: 3px; color: #f5a623; }
.ppg-stars em { color: #e5e8ee; font-style: normal; }
.ppg-result-line { margin: 2px 0 0; font-size: 12.5px; color: #4b5563; }
.ppg-result-note { margin: 0; font-size: 10.5px; color: #9aa0a6; }
.ppg-weak { display: flex; flex-wrap: wrap; justify-content: center; gap: 5px; margin-top: 4px; font-size: 10.5px; color: #8b939e; }
.ppg-weak i { padding: 2px 7px; border-radius: 999px; background: #fff7e8; color: #b26a00; font-style: normal; }
</style>
