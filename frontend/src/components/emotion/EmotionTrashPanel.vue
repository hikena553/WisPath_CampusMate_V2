<template>
  <div class="em-panel" :class="{ 'is-compact': compact }">
    <!-- 移动端主视觉（桌面/弹窗里隐藏） -->
    <div v-if="isMobile" class="emotion-hero">
      <div class="hero-glow g1"></div>
      <div class="hero-top">
        <div class="hero-title-wrap">
          <div class="hero-kicker">MOOD · 情绪树洞</div>
          <h2 class="hero-title">把情绪说出来，轻轻放下</h2>
          <p class="hero-sub">这里存放着你通话中流露的情绪，也可以向管理员求助</p>
        </div>
      </div>
      <div class="hero-stats">
        <div class="hs-item">
          <span class="hs-num">{{ stats.total || 0 }}</span>
          <span class="hs-label">情绪记录</span>
        </div>
        <div class="hs-sep"></div>
        <div class="hs-item">
          <span class="hs-num">{{ dominantEmotionLabel || '--' }}</span>
          <span class="hs-label">近期主导</span>
        </div>
        <div class="hs-sep"></div>
        <div class="hs-item">
          <span class="hs-num">{{ positivePercent }}%</span>
          <span class="hs-label">正向占比</span>
        </div>
      </div>
    </div>

    <!-- 网页端：情绪回收站统计 -->
    <div v-if="!isMobile" class="em-stats">
      <StuStat label="情绪记录" :value="stats.total" unit="条" hint="近 30 天" tone="primary" />
      <StuStat label="待消化" :value="stats.pending" unit="条" hint="还没放下的事" tone="warning" />
      <StuStat label="已消化" :value="stats.resolved" unit="条" hint="已经处理过的情绪" tone="success" />
      <StuStat label="正向占比" :value="positivePercent" unit="%" hint="开心 / 平静 / 惊讶" />
    </div>

    <div class="content">
      <div class="col-main">
      <!-- 网页端：情绪回收站（写一句 → 粉碎 → 行动建议） -->
      <div v-if="!isMobile" class="card shredder-card">
        <div class="card-head">
          <span class="head-bar"></span>
          <span class="head-title">情绪回收站</span>
          <span class="head-sub">写一句 → 粉碎 → 拿到一个小行动</span>
        </div>
        <EmotionShredder inline @created="onShredded" />
      </div>

      <!-- 求助管理员：学生有问题 / 求助 → 管理员一对一查看并帮扶 -->
      <div class="card help-card">
        <div class="card-head">
          <span class="head-bar help-bar"></span>
          <span class="head-title">求助管理员</span>
          <span class="head-sub">有困难，找老师</span>
          <el-button size="small" text type="primary" class="help-add" @click="openHelp">
            <el-icon style="margin-right:2px"><ChatDotRound /></el-icon>发起求助
          </el-button>
        </div>
        <p class="help-tip">把困扰写下来，你的管理员会一对一查看并回复；可匿名提交，也可留下身份方便老师找到你。</p>
        <div v-if="helpList.length" class="help-list">
          <div v-for="h in helpList" :key="h.id" class="help-item">
            <div class="help-top">
              <span class="help-cat">{{ HELP_CATEGORY_LABEL[h.category] }}</span>
              <span class="help-status" :class="`st-${h.status}`">{{ HELP_STATUS_LABEL[h.status] }}</span>
              <span class="help-time">{{ timeStr(h.created_at) }}</span>
            </div>
            <div class="help-content">{{ h.content }}</div>
            <div v-if="h.reply" class="help-reply">
              <span class="help-reply-label">{{ h.teacher_name || '管理员' }}回复</span>
              <span class="help-reply-text">{{ h.reply }}</span>
            </div>
            <div v-else class="help-wait">等待管理员查看…</div>
          </div>
        </div>
        <div v-else class="help-empty">还没有发起过求助，遇到难题可以告诉管理员。</div>
      </div>

      </div>

      <div class="col-side">
      <!-- 情绪流水：来源 + 便签 + 已消化闭环 -->
      <div class="card flow-card">
        <div class="card-head">
          <span class="head-bar"></span>
          <span class="head-title">情绪流水</span>
          <el-button size="small" text type="danger" :disabled="!history.length" @click="handleClear">
            <el-icon style="margin-right:2px"><Delete /></el-icon>清空
          </el-button>
        </div>
        <div class="flow-filter">
          <button
            v-for="f in FLOW_FILTERS" :key="f.value" type="button"
            class="flow-chip" :class="{ on: flowStatus === f.value }"
            @click="setFlowStatus(f.value)"
          >{{ f.label }}</button>
        </div>
        <div v-if="history.length" class="emotion-list">
          <div v-for="r in history" :key="r.id" class="emo-item" :class="{ 'is-resolved': !!r.resolved_at }">
            <span class="emo-ico" :style="{ background: colorOf(r.emotion) + '22' }">{{ emoji(r.emotion) }}</span>
            <div class="emo-info">
              <div class="emo-name">
                {{ r.label }}
                <span v-if="r.confidence && r.confidence < 1" class="emo-conf">{{ Math.round(r.confidence * 100) }}%</span>
                <span class="emo-src" :class="`src-${r.source || 'manual'}`">{{ sourceLabel(r.source) }}</span>
              </div>
              <p v-if="r.note" class="emo-note">{{ r.note }}</p>
              <div class="emo-time">
                {{ timeStr(r.created_at) }}
                <template v-if="r.resolved_at"> · {{ timeStr(r.resolved_at) }} 已消化</template>
              </div>
            </div>
            <button type="button" class="emo-resolve" :class="{ 'is-on': !!r.resolved_at }" @click="toggleResolve(r)">
              {{ r.resolved_at ? '已消化' : '标记已消化' }}
            </button>
          </div>
        </div>
        <div v-else class="empty-block">
          <div class="empty-emoji">🍃</div>
          <div class="empty-msg">
            {{ flowStatus === 'resolved' ? '还没有消化过的情绪' : flowStatus === 'pending' ? '没有待消化的情绪，一切安好' : '记录为空，一切安好' }}
          </div>
        </div>
        <!-- 周趋势并进流水卡：单独一张卡只有一条数据时整列都会空 -->
        <div v-if="stats.trending?.length" class="flow-trend">
          <span class="flow-trend-label">周趋势</span>
          <span v-for="(t, i) in stats.trending" :key="i" class="flow-trend-pill">
            {{ emoji(t.emotion) }} {{ t.label }} · 周{{ weekOf(t.week) }}
          </span>
        </div>
      </div>

      <!-- 情绪分布 -->
      <div class="card profile-card">
        <div class="card-head">
          <span class="head-bar"></span>
          <span class="head-title">情绪画像</span>
          <span class="head-sub">近 30 天情绪构成</span>
        </div>
        <div v-if="stats.breakdown?.length" class="emotion-bars">
          <div v-for="b in breakdownDesc" :key="b.emotion" class="bar-row">
            <span class="bar-emoji">{{ emoji(b.emotion) }}</span>
            <span class="bar-label">{{ b.label }}</span>
            <div class="bar-track">
              <div class="bar-fill" :style="{ width: b.percent + '%', background: colorOf(b.emotion) }"></div>
            </div>
            <span class="bar-num">{{ b.count }}</span>
          </div>
        </div>
        <div v-else class="empty-block">
          <div class="empty-emoji">🗑️</div>
          <div class="empty-msg">还没有情绪记录<br />去语音通话并开启摄像头，{{ agentName }}会帮你收集今天的情绪</div>
        </div>
      </div>
      </div>
    </div>

    <!-- 求助管理员（移动端=底部动作面板，桌面=弹窗） -->
    <ActionSheet v-model="helpVisible" title="求助管理员" width="440px" class="help-dialog">
      <div class="help-form">
        <div class="help-field">
          <span class="help-label">求助类型</span>
          <div class="help-cats">
            <button
              v-for="c in HELP_CATEGORIES"
              :key="c.value"
              type="button"
              class="help-cat-btn"
              :class="{ on: helpForm.category === c.value }"
              @click="helpForm.category = c.value"
            >{{ c.label }}</button>
          </div>
        </div>
        <div class="help-field">
          <span class="help-label">求助内容<span class="req">*</span></span>
          <el-input
            v-model="helpForm.content"
            type="textarea"
            :rows="5"
            maxlength="1000"
            show-word-limit
            placeholder="说说你遇到的困难，或需要老师帮忙的地方……"
          />
        </div>
        <div class="help-field help-anon">
          <div class="help-anon-info">
            <span class="help-label">匿名提交</span>
            <p class="help-anon-tip">开启后老师看不到你的姓名，但仍可回复你</p>
          </div>
          <el-switch v-model="helpForm.anonymous" />
        </div>
      </div>
      <template #footer>
        <el-button @click="helpVisible = false">取消</el-button>
        <el-button type="primary" :loading="helpSaving" :disabled="!helpForm.content.trim()" @click="submitHelp">提交求助</el-button>
      </template>
    </ActionSheet>
  </div>
</template>

<script setup lang="ts">
import { ref, computed, onMounted } from 'vue'
// v6.1 弹窗减负：求助小表单与清空确认走底部动作面板
import ActionSheet from '@/components/common/ActionSheet.vue'
import { actionConfirm } from '@/composables/useActionSheet'
import StuStat from '@/components/student/ui/StuStat.vue'
import EmotionShredder from '@/components/emotion/EmotionShredder.vue'
import { ElMessage } from 'element-plus'
import { Delete, ChatDotRound } from '@element-plus/icons-vue'
import {
  fetchEmotionStats, fetchEmotionHistory, resolveEmotion, clearEmotions,
  type EmotionStats, type EmotionRecordItem,
} from '@/api/emotion'
import {
  createHelpRequest, fetchMyHelpRequests,
  HELP_CATEGORY_LABEL, HELP_STATUS_LABEL,
  type HelpRequest, type HelpCategory,
} from '@/api/helpRequest'
import { useSiteConfig } from '@/composables/useSiteConfig'
import { useResponsive } from '@/composables/useResponsive'
import { parseServerTime } from '@/utils/datetime'

withDefaults(defineProps<{
  /** 弹窗内使用：去掉外层留白和卡片阴影，让弹窗更干净 */
  compact?: boolean
}>(), { compact: false })

// AI 助手称谓取自站点配置（管理端「自我称谓」）
const { agentName } = useSiteConfig()
const { isMobile } = useResponsive()

const stats = ref<EmotionStats>({ total: 0, pending: 0, resolved: 0, breakdown: [], trending: [] })
const history = ref<EmotionRecordItem[]>([])

/** 流水筛选：默认看待消化，切到全部可回看 */
const FLOW_FILTERS = [
  { value: 'pending', label: '待消化' },
  { value: 'resolved', label: '已消化' },
  { value: 'all', label: '全部' },
] as const
type FlowStatus = (typeof FLOW_FILTERS)[number]['value']
const flowStatus = ref<FlowStatus>('pending')

function setFlowStatus(s: FlowStatus) {
  if (flowStatus.value === s) return
  flowStatus.value = s
  void loadHistory()
}

async function loadHistory() {
  try {
    history.value = await fetchEmotionHistory(30, 100, flowStatus.value)
  } catch { /* ignore */ }
}

/** 情绪来源 → 徽标文案（不再把 AI 对话/回收站都叫「手动」） */
function sourceLabel(source: string | null): string {
  return ({
    voice_call: '通话',
    ai_dialog: 'AI 对话',
    shredder: '回收站',
    today_mood: '手动',
    manual: '手动',
  } as Record<string, string>)[source || 'manual'] || '手动'
}

async function toggleResolve(r: EmotionRecordItem) {
  try {
    await resolveEmotion(r.id, !r.resolved_at)
    await Promise.all([loadHistory(), refreshStats()])
    ElMessage.success(r.resolved_at ? '已恢复为待消化' : '已消化，做得很好')
  } catch {
    ElMessage.error('操作失败，请稍后再试')
  }
}

async function onShredded() {
  await Promise.all([loadHistory(), refreshStats()])
}

async function refreshStats() {
  try { stats.value = await fetchEmotionStats(30) } catch { /* ignore */ }
}

/* ===== 求助管理员：学生发起 → 管理员回复 ===== */
const HELP_CATEGORIES: { value: HelpCategory; label: string }[] = [
  { value: 'academic', label: '学业困扰' },
  { value: 'life', label: '生活困难' },
  { value: 'mental', label: '心理情绪' },
  { value: 'relation', label: '人际关系' },
  { value: 'other', label: '其他' },
]
const helpList = ref<HelpRequest[]>([])
const helpVisible = ref(false)
const helpSaving = ref(false)
const helpForm = ref<{ category: HelpCategory; content: string; anonymous: boolean }>({
  category: 'academic',
  content: '',
  anonymous: false,
})

function openHelp() {
  helpForm.value = { category: 'academic', content: '', anonymous: false }
  helpVisible.value = true
}

async function submitHelp() {
  if (!helpForm.value.content.trim()) return
  helpSaving.value = true
  try {
    await createHelpRequest({
      category: helpForm.value.category,
      content: helpForm.value.content.trim(),
      anonymous: helpForm.value.anonymous,
    })
    ElMessage.success('求助已提交，管理员会尽快查看')
    helpVisible.value = false
    await loadHelp()
  } catch {
    ElMessage.error('提交失败，请稍后再试')
  } finally {
    helpSaving.value = false
  }
}

async function loadHelp() {
  try {
    helpList.value = await fetchMyHelpRequests()
  } catch {
    /* ignore */
  }
}

const emoji = (e: string) =>
  ({ neutral: '😐', happy: '😄', sad: '😢', angry: '😡', fearful: '😨', disgusted: '😖', surprised: '😲', negative: '🫥' }[e] ?? '🙂')

const colorOf = (e: string) =>
  ({ neutral: '#9aa6b8', happy: '#34b37a', sad: '#5b8def', angry: '#f56c6c', fearful: '#e6a23c', disgusted: '#a78bfa', surprised: '#409eff', negative: '#8b7bd8' }[e] ?? '#9aa6b8')

const POSITIVE = ['happy', 'surprised', 'neutral']

const breakdownDesc = computed(() =>
  // 只展示真正出现过的情绪，0 值类别不占行，画像卡更紧凑
  [...(stats.value.breakdown ?? [])].filter((b) => b.count > 0).sort((a, b) => b.count - a.count),
)

const dominantEmotionLabel = computed(() => {
  const arr = stats.value.breakdown ?? []
  if (!arr.length) return ''
  return arr.reduce((a, b) => (b.count > a.count ? b : a)).label
})

const positivePercent = computed(() => {
  const arr = stats.value.breakdown ?? []
  const pos = arr.filter((b) => POSITIVE.includes(b.emotion)).reduce((s, b) => s + b.count, 0)
  return stats.value.total ? Math.round((pos / stats.value.total) * 100) : 0
})

function timeStr(iso: string): string {
  if (!iso) return ''
  // 后端 created_at 是 naive UTC，parseServerTime 补齐时区后再转本地
  const d = new Date(parseServerTime(iso))
  if (Number.isNaN(d.getTime())) return ''
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${d.getMonth() + 1}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`
}

function weekOf(w: string): string {
  const m = w.split('-').map(Number)
  const date = new Date(2026, (m[0] || 1) - 1, m[1] || 1)
  const base = new Date(date.getFullYear(), 0, 1)
  return String(Math.floor((date.valueOf() - base.valueOf()) / 604800000) + 1)
}

async function loadAll() {
  try {
    const [s, h] = await Promise.all([
      fetchEmotionStats(30),
      fetchEmotionHistory(30, 100, flowStatus.value),
    ])
    stats.value = s
    history.value = h
  } catch {
    /* ignore */
  }
  await loadHelp()
}

async function handleClear() {
  if (!(await actionConfirm('确定要清空情绪记录吗？历史情绪记录将被删除。', '清空记录', { danger: true, confirmButtonText: '确定清空', cancelButtonText: '再想想' }))) return
  try {
    await clearEmotions()
    ElMessage.success('已清空情绪记录')
    await loadAll()
  } catch {
    ElMessage.error('操作失败，请稍后再试')
  }
}

onMounted(loadAll)
defineExpose({ refresh: loadAll, openHelp })
</script>

<style scoped>
.em-panel { display: block; }

/* ── 移动端主视觉 ── */
.emotion-hero {
  position: relative;
  overflow: hidden;
  color: #fff;
  background: linear-gradient(140deg, #e57fe0 0%, #f472b6 40%, #f9709b 75%, #fb7d7d 100%);
  padding: 20px 20px 20px;
  border-radius: 0 0 28px 28px;
  box-shadow: 0 10px 30px rgba(244, 114, 182, 0.25);
}
.hero-glow { position: absolute; border-radius: 50%; pointer-events: none; }
.hero-glow.g1 {
  width: 190px; height: 190px;
  background: radial-gradient(circle, rgba(255, 255, 255, .2), transparent 62%);
  top: -80px; right: -40px;
}
.hero-top { display: flex; align-items: center; gap: 12px; }
.hero-title-wrap { text-align: left; }
.hero-kicker { font-size: 11px; letter-spacing: 1px; opacity: .85; font-weight: 600; }
.hero-title { margin: 4px 0 2px; font-size: 20px; font-weight: 700; }
.hero-sub { font-size: 12px; opacity: .85; }

.hero-stats {
  display: flex; align-items: center;
  margin-top: 16px;
  background: rgba(255, 255, 255, .16);
  border: 1px solid rgba(255, 255, 255, .24);
  border-radius: 16px;
  padding: 12px 8px;
  backdrop-filter: blur(6px);
}
.hs-item { flex: 1; text-align: center; }
.hs-num { display: block; font-size: 20px; font-weight: 700; line-height: 1.1; }
.hs-label { display: block; font-size: 11px; opacity: .85; margin-top: 2px; }
.hs-sep { width: 1px; height: 26px; background: rgba(255, 255, 255, .3); }

/* ── 内容 ── */
.content { padding: 16px 16px 28px; }
/* 移动端两列容器透明，卡片仍按原顺序流式排列 */
.col-main, .col-side { display: contents; }
/* 桌面把画像移到右栏后，移动端用 order 恢复「求助 → 画像 → 流水」的原顺序 */
@media (max-width: 767px) {
  .content { display: flex; flex-direction: column; padding: 16px 16px 28px; }
  .help-card { order: 1; }
  .profile-card { order: 2; }
  .flow-card { order: 3; }
}

.card {
  background: #fff;
  border-radius: 16px;
  padding: 16px;
  margin-bottom: 14px;
  box-shadow: 0 2px 12px rgba(91, 120, 200, .06);
}
.card-head { display: flex; align-items: center; margin-bottom: 14px; }
.head-bar {
  width: 4px; height: 16px; border-radius: 2px;
  background: linear-gradient(180deg, #f472b6, #f9709b);
  margin-right: 8px;
}
.head-title { font-size: 15px; font-weight: 700; color: #303133; }
.head-sub { font-size: 12px; color: #909399; margin-left: 8px; }

/* 情绪条 */
.emotion-bars { display: flex; flex-direction: column; gap: 10px; }
.bar-row { display: flex; align-items: center; gap: 8px; }
.bar-emoji { font-size: 18px; width: 24px; text-align: center; }
.bar-label { font-size: 13px; color: #606266; width: 56px; flex-shrink: 0; }
.bar-track { flex: 1; height: 8px; border-radius: 4px; background: #f0f2f5; overflow: hidden; }
.bar-fill { height: 100%; border-radius: 4px; transition: width .6s ease; }
.bar-num { font-size: 13px; color: #909399; width: 24px; text-align: right; }

/* 清单 */
.emotion-list { display: flex; flex-direction: column; gap: 8px; }
.emo-item {
  display: flex; align-items: center; gap: 10px;
  padding: 8px 10px;
  border-radius: 12px;
  background: #fafbfe;
}
.emo-ico {
  width: 38px; height: 38px; border-radius: 12px;
  display: flex; align-items: center; justify-content: center;
  font-size: 20px; flex-shrink: 0;
}
.emo-info { flex: 1; min-width: 0; }
.emo-name { font-size: 14px; font-weight: 600; color: #303133; }
.emo-conf { font-size: 11px; color: #909399; font-weight: 400; }
.emo-time { font-size: 12px; color: #a5adbb; margin-top: 2px; }
.emo-src {
  font-size: 11px; color: #7c5cff;
  background: #f1edff; border-radius: 8px;
  padding: 2px 8px; flex-shrink: 0;
}

/* 周趋势：作为流水卡底部一行，不再单独占一张卡 */
.flow-trend {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  margin-top: 12px;
  padding-top: 10px;
  border-top: 1px solid #eef0f3;
}
.flow-trend-label { font-size: 11.5px; color: #9aa0a6; }
.flow-trend-pill {
  padding: 2px 8px;
  border-radius: 999px;
  background: #f5f7f9;
  color: #5b6472;
  font-size: 11.5px;
  line-height: 1.5;
}

/* 空态 */
.empty-block { text-align: center; padding: 30px 0; }
.empty-emoji { font-size: 42px; margin-bottom: 8px; }
.empty-msg { font-size: 13px; color: #a5adbb; line-height: 1.7; }

/* 求助 */
.help-bar { background: linear-gradient(180deg, #5b8def, #7c5cff); }
.help-add { margin-left: auto; font-weight: 600; }
.help-tip { margin: 0 0 12px; font-size: 12px; color: #909399; line-height: 1.6; }
.help-list { display: flex; flex-direction: column; gap: 10px; }
.help-item {
  border: 1px solid #eef1f6;
  border-radius: 12px;
  padding: 10px 12px;
  background: #fafbfe;
}
.help-top { display: flex; align-items: center; gap: 8px; }
.help-cat {
  font-size: 11px; font-weight: 600; color: #5b8def;
  background: #eaf1ff; border-radius: 8px; padding: 2px 8px;
}
.help-status { font-size: 11px; font-weight: 600; border-radius: 8px; padding: 2px 8px; }
.help-status.st-pending { color: #e6a23c; background: #fdf3e2; }
.help-status.st-processing { color: #409eff; background: #e8f3ff; }
.help-status.st-resolved { color: #34b37a; background: #e6f6ee; }
.help-time { margin-left: auto; font-size: 11px; color: #a5adbb; }
.help-content {
  margin-top: 8px; font-size: 13px; color: #303133;
  line-height: 1.6; white-space: pre-wrap; word-break: break-word;
}
.help-reply {
  margin-top: 8px; padding: 8px 10px; border-radius: 10px;
  background: #eef4ff; border-left: 3px solid #5b8def;
}
.help-reply-label { display: block; font-size: 11px; font-weight: 700; color: #5b8def; margin-bottom: 3px; }
.help-reply-text { font-size: 12.5px; color: #4a5568; line-height: 1.6; white-space: pre-wrap; }
.help-wait { margin-top: 8px; font-size: 12px; color: #a5adbb; }
.help-empty { text-align: center; font-size: 12.5px; color: #a5adbb; line-height: 1.7; padding: 8px 4px; }

.help-form { display: flex; flex-direction: column; gap: 16px; }
.help-field { display: flex; flex-direction: column; gap: 8px; }
.help-label { font-size: 13px; font-weight: 600; color: #303133; }
.help-label .req { color: #f56c6c; margin-left: 2px; }
.help-cats { display: flex; flex-wrap: wrap; gap: 8px; }
.help-cat-btn {
  font-family: inherit; font-size: 12.5px; color: #606266;
  padding: 6px 14px; border-radius: 999px;
  border: 1px solid #e4e7ed; background: #fff; cursor: pointer;
  transition: all .15s ease;
}
.help-cat-btn.on { color: #5b8def; border-color: #5b8def; background: #eaf1ff; font-weight: 600; }
.help-anon { flex-direction: row; align-items: center; justify-content: space-between; }
.help-anon-info { display: flex; flex-direction: column; gap: 3px; }
.help-anon-tip { margin: 0; font-size: 11.5px; color: #a5adbb; }

/* 回收站：筛选 / 便签 / 消化状态 */
.em-stats { display: none; }
.flow-filter { display: flex; flex-wrap: wrap; gap: 6px; margin: -4px 0 10px; }
.flow-chip {
  height: 28px; padding: 0 12px;
  border: 1px solid #e9ebee; border-radius: 999px;
  background: #fff; color: #6b7280;
  font-size: 12px; font-family: inherit; cursor: pointer;
  transition: background .15s, border-color .15s, color .15s;
}
.flow-chip.on { border-color: #303133; background: #303133; color: #fff; font-weight: 600; }
.emo-note {
  margin: 3px 0 0; font-size: 12px; line-height: 1.55; color: #606266;
  display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden;
}
.emo-src.src-voice_call { color: #2f8f6b; background: #e9f7ef; }
.emo-src.src-ai_dialog { color: #7c5cff; background: #f1edff; }
.emo-src.src-shredder { color: #b45309; background: #fdf3e3; }
.emo-src.src-today_mood,
.emo-src.src-manual { color: #5b6b7c; background: #eef2f6; }
.emo-item.is-resolved { opacity: .62; }
.emo-resolve {
  flex: none; height: 28px; padding: 0 10px;
  border: 1px solid #e5e7eb; border-radius: 999px;
  background: #fff; color: #6b7280;
  font-size: 11.5px; font-family: inherit; cursor: pointer;
  transition: background .15s, border-color .15s, color .15s;
}
.emo-resolve:hover { border-color: #c9cfd8; }
.emo-resolve.is-on { border-color: #cbe6d8; background: #eef8f2; color: #15803d; }

/* ── 网页端两栏（页面与弹窗共用） ── */
@media (min-width: 768px) {
  .emotion-hero { display: none; }
  .em-stats {
    display: grid;
    grid-template-columns: repeat(4, minmax(0, 1fr));
    gap: 16px;
    margin-bottom: 18px;
  }
  .content {
    display: flex;
    gap: 16px;
    padding: 0;
    align-items: flex-start;
  }
  /* 两列各自纵向堆叠：右列流水下面直接接趋势，不再按行对齐留出空档 */
  .col-main, .col-side { display: flex; flex-direction: column; gap: 16px; min-width: 0; }
  .col-main { flex: 1 1 0; }
  .col-side { flex: 1.15 1 0; }
  .card {
    margin-bottom: 0;
    border: 1px solid #f0f1f3;
    border-radius: 16px;
    background: #fff;
    box-shadow: var(--stu-shadow-sm, 0 1px 2px rgba(17, 19, 24, .04));
  }

  .head-bar { display: none; }
  .head-title { font-size: 15px; font-weight: 650; color: var(--stu-ink, #111318); }
  .head-sub { font-size: 11.5px; color: var(--stu-muted, #6b7280); }
  .emo-item { padding: 10px 12px; }
  .emo-name { font-size: 13.5px; }
  .emo-time { font-size: 11px; }
  .emo-ico { width: 36px; height: 36px; font-size: 18px; }

  /* 弹窗内：不再叠一层页面留白，卡片阴影收掉，统计与间距一起压紧 */
  .em-panel.is-compact .content { padding: 0 0 4px; gap: 12px; }
  .em-panel.is-compact .col-main,
  .em-panel.is-compact .col-side { gap: 12px; }
  .em-panel.is-compact .card { box-shadow: none; padding: 14px; }
  .em-panel.is-compact .em-stats { gap: 10px; margin-bottom: 12px; }
  .em-panel.is-compact :deep(.stu-stat) { padding: 10px 12px; }
  .em-panel.is-compact :deep(.stu-stat-value) { font-size: 20px; }
  .em-panel.is-compact :deep(.stu-stat-hint) { font-size: 10.5px; }
  .em-panel.is-compact .emotion-bars { gap: 7px; }
  .em-panel.is-compact .bar-track { height: 6px; }
  .em-panel.is-compact .empty-block { padding: 16px 0; }
  .em-panel.is-compact .emotion-hero { display: none; }

  /* 深色 */
  html.dark .card {
    background: var(--stu-surface, #1a1d23);
    border-color: var(--stu-border, #2a2f39);
  }
  /* 弹窗挂在 body 下，拿不到 .stu-app 的深色变量，统计卡单独适配 */
  html.dark .em-panel :deep(.stu-stat) {
    background: #1a1d23;
    border-color: #2a2f39;
  }
  html.dark .em-panel :deep(.stu-stat-label) { color: #9aa3af; }
  html.dark .em-panel :deep(.stu-stat-value) { color: #e8eaee; }
  html.dark .em-panel :deep(.stu-stat-hint) { color: #727b87; }
  html.dark .em-panel :deep(.stu-stat.is-primary) { background: rgba(77, 107, 254, .18); border-color: transparent; }
  html.dark .em-panel :deep(.stu-stat.is-primary .stu-stat-value) { color: #aab9ff; }
  html.dark .em-panel :deep(.stu-stat.is-success) { background: rgba(22, 163, 74, .15); border-color: transparent; }
  html.dark .em-panel :deep(.stu-stat.is-success .stu-stat-value) { color: #7fd3a0; }
  html.dark .em-panel :deep(.stu-stat.is-warning) { background: rgba(217, 119, 6, .16); border-color: transparent; }
  html.dark .em-panel :deep(.stu-stat.is-warning .stu-stat-value) { color: #f3c77a; }
  html.dark .head-title { color: var(--stu-ink, #e8eaee); }
  html.dark .head-sub { color: var(--stu-muted, #9aa3af); }
  html.dark .flow-chip { background: #22272f; border-color: #2f3540; color: #9aa3af; }
  html.dark .flow-chip.on { background: #4d6bfe; border-color: #4d6bfe; color: #fff; }
  html.dark .emo-item { background: #1f232a; }
  html.dark .emo-name { color: var(--stu-ink, #e8eaee); }
  html.dark .emo-note { color: var(--stu-muted, #9aa3af); }
  html.dark .emo-resolve { background: #22272f; border-color: #2f3540; color: #9aa3af; }
  html.dark .emo-resolve.is-on { background: rgba(22, 163, 74, .15); border-color: transparent; color: #7fd3a0; }
  html.dark .bar-label { color: var(--stu-muted, #9aa3af); }
  html.dark .flow-trend { border-top-color: #262b34; }
  html.dark .flow-trend-label { color: #727b87; }
  html.dark .flow-trend-pill { background: #22272f; color: #c6ccd5; }
}
</style>
