<template>
  <div class="crisis-monitor-page" :class="{ 'is-embedded': embedded }">
    <!-- 危机预警算法：回显算法设计 + 管理员调控 -->
    <div class="algo-panel">
      <div class="algo-head">
        <div class="algo-title">
          <span class="algo-name">
            <el-icon class="algo-ic"><Settings /></el-icon>
            心理危机预警算法
          </span>
          <span class="algo-badge"><i></i>运行中</span>
        </div>
        <el-button text size="small" :icon="Settings" @click="configOpen = !configOpen">
          {{ configOpen ? '收起调控' : '调控设置' }}
        </el-button>
      </div>

      <!-- 算法流程回显 -->
      <div class="algo-flow">
        <div class="algo-step">
          <span class="algo-step-no">1</span>
          <div class="algo-step-main"><b>关键词规则层</b><i>命中预警敏感词库即触发候选（当前 {{ config.keywords.length }} 词）</i></div>
        </div>
        <span class="algo-step-arrow">→</span>
        <div class="algo-step">
          <span class="algo-step-no">2</span>
          <div class="algo-step-main"><b>LLM 语义分级</b><i>结合上下文判定风险等级并提取情绪特征</i></div>
        </div>
        <span class="algo-step-arrow">→</span>
        <div class="algo-step">
          <span class="algo-step-no">3</span>
          <div class="algo-step-main"><b>脱敏摘要生成</b><i>不含姓名、班级、学号等可识别信息</i></div>
        </div>
        <span class="algo-step-arrow">→</span>
        <div class="algo-step">
          <span class="algo-step-no">4</span>
          <div class="algo-step-main"><b>预警上报与干预闭环</b><i>记录预警 → 通知辅导员 → 干预随访</i></div>
        </div>
      </div>

      <!-- 等级判定规则 -->
      <div class="algo-levels">
        <div class="lvl lvl-danger"><b>severe 严重</b><i>明确自杀 / 自残倾向</i><em>立即干预</em></div>
        <div class="lvl lvl-warn"><b>moderate 中度</b><i>明显焦虑、抑郁、压力过大</i><em>重点关注</em></div>
        <div class="lvl lvl-mild"><b>mild 轻度</b><i>轻度情绪困扰</i><em>观察随访</em></div>
      </div>

      <!-- 调控设置区 -->
      <el-collapse-transition>
        <div v-show="configOpen" class="algo-controls">
          <div class="ctrl-item ctrl-keywords">
            <div class="ctrl-label">
              预警敏感词（逗号分隔）
              <span class="ctrl-hint">命中任一词语即进入语义分级，保存后实时生效</span>
            </div>
            <el-select
              v-model="editKeywords"
              multiple
              filterable
              allow-create
              default-first-option
              collapse-tags
              :max-collapse-tags="3"
              placeholder="输入或粘贴敏感词，回车生成标签（如：失眠、焦虑）"
               empty-text="输入后回车添加"
            />
            <div v-if="normalizedKeywords.length" class="ctrl-tags-count">将保存 {{ normalizedKeywords.length }} 个词组</div>
          </div>
          <div class="ctrl-item ctrl-switch">
            <div class="ctrl-label">
              自动通知辅导员
              <span class="ctrl-hint">产生严重 / 中度预警时自动推送</span>
            </div>
            <el-switch v-model="editNotify" active-text="开启" inactive-text="关闭" inline-prompt />
          </div>
          <div class="ctrl-actions">
            <el-button size="small" @click="resetConfig">恢复默认词库</el-button>
            <el-button size="small" type="primary" :icon="Check" :loading="savingConfig" @click="saveConfig">保存配置</el-button>
          </div>
        </div>
      </el-collapse-transition>
    </div>

    <!-- 筛选（统计数量并入筛选，避免与上方概览卡重复） -->
    <div class="filter-bar">
      <el-radio-group v-model="filter" size="small">
        <el-radio-button value="all">全部</el-radio-button>
        <el-radio-button value="unresolved">待处置</el-radio-button>
        <el-radio-button value="resolved">已闭环</el-radio-button>
      </el-radio-group>
      <el-select v-model="levelFilter" placeholder="风险等级" clearable size="small" style="width:130px">
        <el-option label="正常" value="normal" />
        <el-option label="轻度" value="mild" />
        <el-option label="中度" value="moderate" />
        <el-option label="严重" value="severe" />
      </el-select>
      <el-input
        v-model="keyword"
        placeholder="搜索学生姓名"
        clearable
        size="small"
        style="width:180px"
        :prefix-icon="Search"
      />
      <el-button
        class="filter-refresh"
        :icon="RefreshCw"
        :loading="loading"
        circle
        title="刷新预警列表"
        @click="loadAlerts"
      />
    </div>

    <!-- 预警列表 -->
    <el-table v-loading="loading" :data="pagedAlerts" style="width:100%" empty-text="暂无预警记录">
      <el-table-column label="学生" min-width="150">
        <template #default="{ row }">
          <div class="stu-cell">
            <span class="stu-avatar" :style="{ background: levelColor(row.level) }">{{ row.student_name.slice(0, 1) }}</span>
            <span class="stu-name">{{ row.student_name }}</span>
            <span class="stu-id">#{{ row.student_id }}</span>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="等级" width="80">
        <template #default="{ row }">
          <el-tag :type="levelTagType(row.level)" size="small" effect="dark">{{ levelText(row.level) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="created_at" label="预警时间" width="145">
        <template #default="{ row }">{{ formatTime(row.created_at) }}</template>
      </el-table-column>
      <el-table-column label="风险摘要" min-width="240">
        <template #default="{ row }">
          <div class="summary-cell" :title="row.summary">{{ row.summary }}</div>
          <div v-if="keywordList(row.keywords_matched).length" class="summary-keywords">
            <el-tag v-for="kw in keywordList(row.keywords_matched)" :key="kw" size="small" type="danger" effect="plain">
              {{ kw }}
            </el-tag>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="处置记录" min-width="170" show-overflow-tooltip>
        <template #default="{ row }">
          <template v-if="row.intervention_type">
            <el-tag size="small" type="success" effect="light" style="margin-right:4px">{{ row.intervention_type }}</el-tag>
            <span class="note-text">{{ row.intervention_note || '未填写备注' }}</span>
          </template>
          <span v-else class="note-text muted">尚未干预</span>
        </template>
      </el-table-column>
      <el-table-column label="随访 / 状态" width="105">
        <template #default="{ row }">
          <div class="follow-cell" :class="{ 'overdue': isOverdue(row.follow_up_date) && !row.resolved }">
            {{ row.follow_up_date || '未安排' }}
          </div>
          <el-tag :type="row.resolved ? 'success' : 'warning'" size="small" effect="plain" class="follow-tag">
            {{ row.resolved ? '已闭环' : '待处置' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="96" fixed="right">
        <template #default="{ row }">
          <el-button
            v-if="!row.resolved"
            link
            type="primary"
            size="small"
            @click="openDispose(row)"
          >AI 处置</el-button>
          <span v-else class="muted">已闭环</span>
        </template>
      </el-table-column>
    </el-table>

    <!-- 分页 -->
    <div class="pagination-wrapper" v-if="filteredAlerts.length > 0">
      <el-pagination
        v-model:current-page="currentPage"
        v-model:page-size="pageSize"
        :page-sizes="[10, 20, 50]"
        :total="filteredAlerts.length"
        layout="total, sizes, prev, pager, next, jumper"
      />
    </div>

    <CrisisDisposalDrawer
      v-model="disposeVisible"
      :alert="disposeAlert"
      @saved="onDisposed"
    />
  </div>
</template>

<script setup lang="ts">
import { ref, computed, onMounted, watch } from 'vue'
import { RefreshCw, Search, Settings, Check } from 'lucide-vue-next'
import { ElMessage } from 'element-plus'
import { getAlerts, getCrisisConfig, updateCrisisConfig, type CrisisConfig } from '@/api/crisis'
import type { CrisisAlert } from '@/types'
import CrisisDisposalDrawer from './CrisisDisposalDrawer.vue'

/** 以页签内容嵌入「关怀与求助」时去掉外层重复内边距 */
const props = withDefaults(defineProps<{
  embedded?: boolean
  focusFilter?: 'all' | 'unresolved' | 'resolved'
  focusLevel?: string
  focusToken?: number
}>(), {
  embedded: false,
  focusFilter: 'all',
  focusLevel: '',
  focusToken: 0,
})

const emit = defineEmits<{ changed: [] }>()

const alerts = ref<CrisisAlert[]>([])
const loading = ref(false)
const filter = ref<'all' | 'unresolved' | 'resolved'>('all')
const levelFilter = ref('')
const keyword = ref('')
const currentPage = ref(1)
const pageSize = ref(10)

const disposeVisible = ref(false)
const disposeAlert = ref<CrisisAlert | null>(null)

// ===== 危机预警算法配置 =====
const config = ref<CrisisConfig>({ keywords: [], notify_counselor: false, default_keywords: [] })
const configOpen = ref(false)
const editKeywords = ref<string[]>([])
const editNotify = ref(false)
const savingConfig = ref(false)

/** 展开逗号分隔的条目并去重，得到最终保存的词组 */
const normalizedKeywords = computed(() => {
  const list: string[] = []
  for (const raw of editKeywords.value) {
    for (const part of raw.split(/[,，、;；\s]+/)) {
      const p = part.trim()
      if (p && !list.includes(p)) list.push(p)
    }
  }
  return list
})

async function loadConfig() {
  try {
    config.value = await getCrisisConfig()
    editKeywords.value = [...config.value.keywords]
    editNotify.value = config.value.notify_counselor
  } catch (error) {
    console.error('加载算法配置失败:', error)
  }
}

async function saveConfig() {
  const keywords = normalizedKeywords.value
  if (!keywords.length) {
    ElMessage.warning('预警敏感词不能为空')
    return
  }
  savingConfig.value = true
  try {
    const res = await updateCrisisConfig({ keywords, notify_counselor: editNotify.value })
    config.value.keywords = res.keywords
    config.value.notify_counselor = res.notify_counselor
    editKeywords.value = [...res.keywords]
    editNotify.value = res.notify_counselor
    ElMessage.success(`${res.message}，新词库实时生效`)
  } catch (error) {
    console.error('保存算法配置失败:', error)
    ElMessage.error('保存算法配置失败')
  } finally {
    savingConfig.value = false
  }
}

function resetConfig() {
  editKeywords.value = [...config.value.default_keywords]
  ElMessage.info('已恢复默认词库，点击「保存配置」生效')
}

const filteredAlerts = computed(() => {
  let list = alerts.value
  if (filter.value === 'unresolved') list = list.filter(a => !a.resolved)
  if (filter.value === 'resolved') list = list.filter(a => a.resolved)
  if (levelFilter.value) list = list.filter(a => a.level === levelFilter.value)
  if (keyword.value.trim()) {
    const kw = keyword.value.trim().toLowerCase()
    list = list.filter(a => a.student_name.toLowerCase().includes(kw))
  }
  return list
})

const pagedAlerts = computed(() => {
  const start = (currentPage.value - 1) * pageSize.value
  return filteredAlerts.value.slice(start, start + pageSize.value)
})

watch([filter, levelFilter, keyword, pageSize], () => {
  currentPage.value = 1
})

/** 概览卡点击统计后，应用外部传入的筛选条件 */
function applyFocus() {
  filter.value = props.focusFilter
  levelFilter.value = props.focusLevel
  currentPage.value = 1
}

watch(() => props.focusToken, (token) => {
  if (token) applyFocus()
})

async function loadAlerts() {
  loading.value = true
  try {
    alerts.value = await getAlerts()
  } catch (error) {
    console.error('加载预警失败:', error)
    ElMessage.error('加载预警列表失败')
  } finally {
    loading.value = false
  }
}

defineExpose({ refresh: loadAlerts })

function openDispose(row: CrisisAlert) {
  disposeAlert.value = row
  disposeVisible.value = true
}

async function onDisposed() {
  await loadAlerts()
  emit('changed')
}

function splitKeywords(kw: string) {
  return kw
    .split(/[,，、;\s]+/)
    .filter((k) => k && !k.startsWith('proactive:'))
    .slice(0, 4)
}

/** 过滤掉 proactive 等技术标记后，剩余可展示的关键词 */
function keywordList(kw?: string | null) {
  return kw ? splitKeywords(kw) : []
}

function formatTime(t: string) {
  if (!t) return '—'
  return t.replace('T', ' ').slice(0, 16)
}

function isOverdue(date: string | null) {
  if (!date) return false
  return new Date(date).getTime() < Date.now()
}

function levelTagType(level: string) {
  const map: Record<string, string> = { normal: 'info', mild: 'success', moderate: 'warning', severe: 'danger' }
  return map[level] || 'info'
}

function levelText(level: string) {
  const map: Record<string, string> = { normal: '正常', mild: '轻度', moderate: '中度', severe: '严重' }
  return map[level] || level
}

function levelColor(level: string) {
  const map: Record<string, string> = { normal: '#909399', mild: '#67c23a', moderate: '#e6a23c', severe: '#f56c6c' }
  return map[level] || '#909399'
}

onMounted(() => {
  if (props.focusToken) applyFocus()
  loadAlerts()
  loadConfig()
})
</script>

<style scoped>
.crisis-monitor-page {
  padding: 24px 28px;
  min-height: 100%;
}
.crisis-monitor-page.is-embedded { padding: 4px 0 0; }

/* ===== 危机预警算法面板 ===== */
.algo-panel {
  background: #fff;
  border: 1px solid #eef0f4;
  border-radius: 12px;
  box-shadow: 0 2px 8px rgba(0, 0, 0, 0.03);
  padding: 14px 18px;
  margin-bottom: 16px;
}

.algo-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 12px;
}

.algo-title {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.algo-name {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 15px;
  font-weight: 700;
  color: #1f2d3d;
}

.algo-ic {
  color: #409eff;
  font-size: 16px;
}

.algo-badge {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 12px;
  color: #67c23a;
  background: rgba(103, 194, 58, 0.1);
  border: 1px solid rgba(103, 194, 58, 0.3);
  border-radius: 20px;
  padding: 1px 10px;
}

.algo-badge i {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #67c23a;
  animation: algo-pulse 1.6s ease-in-out infinite;
}

@keyframes algo-pulse {
  0%, 100% { box-shadow: 0 0 0 0 rgba(103, 194, 58, 0.45); }
  50% { box-shadow: 0 0 0 5px rgba(103, 194, 58, 0); }
}

.algo-flow {
  display: flex;
  align-items: stretch;
  gap: 10px;
  flex-wrap: wrap;
  margin-bottom: 12px;
}

.algo-step {
  flex: 1 1 170px;
  display: flex;
  align-items: flex-start;
  gap: 8px;
  background: #f7f9fc;
  border: 1px solid #eef0f4;
  border-radius: 10px;
  padding: 10px 12px;
  min-width: 150px;
}

.algo-step-no {
  width: 20px;
  height: 20px;
  border-radius: 50%;
  background: #409eff;
  color: #fff;
  font-size: 12px;
  font-weight: 700;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
  margin-top: 1px;
}

.algo-step-main {
  display: flex;
  flex-direction: column;
  gap: 3px;
}

.algo-step-main b {
  font-size: 13px;
  color: #1f2937;
}

.algo-step-main i {
  font-style: normal;
  font-size: 11.5px;
  color: #8a94a6;
  line-height: 1.5;
}

.algo-step-arrow {
  align-self: center;
  color: #c0c8d4;
  font-size: 15px;
  font-style: normal;
}

.algo-levels {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(200px, 1fr));
  gap: 10px;
  margin-bottom: 4px;
}

.lvl {
  display: flex;
  align-items: center;
  gap: 8px;
  border-radius: 10px;
  padding: 8px 12px;
  font-size: 12px;
}

.lvl b { font-size: 12.5px; }
.lvl i { font-style: normal; color: #4b5563; flex: 1; }
.lvl em { font-style: normal; font-weight: 600; font-size: 11.5px; }

.lvl-danger { background: rgba(245, 108, 108, 0.08); border: 1px solid rgba(245, 108, 108, 0.25); }
.lvl-danger b { color: #f56c6c; }
.lvl-danger em { color: #f56c6c; }

.lvl-warn { background: rgba(230, 162, 60, 0.08); border: 1px solid rgba(230, 162, 60, 0.25); }
.lvl-warn b { color: #e6a23c; }
.lvl-warn em { color: #e6a23c; }

.lvl-mild { background: rgba(103, 194, 58, 0.08); border: 1px solid rgba(103, 194, 58, 0.25); }
.lvl-mild b { color: #67c23a; }
.lvl-mild em { color: #67c23a; }

.algo-controls {
  border-top: 1px dashed #e8ecf2;
  margin-top: 12px;
  padding-top: 14px;
  display: grid;
  grid-template-columns: 1fr 260px;
  gap: 24px;
  align-items: start;
}

.ctrl-keywords {
  min-width: 0;
}

.ctrl-keywords :deep(.el-select) {
  width: 100%;
}

.ctrl-keywords :deep(.el-select__wrapper) {
  border-radius: 8px;
  padding: 4px 10px;
  min-height: 36px;
  box-shadow: 0 0 0 1px #dfe4ec inset;
  transition: box-shadow 0.2s ease;
}

.ctrl-keywords :deep(.el-select__wrapper:hover) {
  box-shadow: 0 0 0 1px #c8d2e0 inset;
}

.ctrl-keywords :deep(.el-select__wrapper.is-focused) {
  box-shadow: 0 0 0 1.5px #409eff inset;
}

.ctrl-keywords :deep(.el-select__selection) {
  gap: 2px 6px;
}

.ctrl-keywords :deep(.el-tag) {
  border-radius: 6px;
  height: 24px;
}

.ctrl-switch {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  min-height: 36px;
  padding: 2px 0;
}

.ctrl-switch .ctrl-label {
  margin-bottom: 0;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px 8px;
}

.ctrl-label {
  font-size: 13px;
  font-weight: 600;
  color: #1f2937;
  margin-bottom: 8px;
  display: flex;
  align-items: center;
  gap: 8px;
}

.ctrl-hint {
  font-weight: 400;
  font-size: 11.5px;
  color: #9aa4b2;
  white-space: nowrap;
}

.ctrl-tags-count {
  font-size: 11.5px;
  color: #9aa4b2;
  margin-top: 8px;
}

.ctrl-actions {
  display: flex;
  gap: 8px;
  justify-content: flex-end;
  grid-column: 1 / -1;
  padding-top: 4px;
}

@media (max-width: 900px) {
  .algo-controls { grid-template-columns: 1fr; gap: 16px; }
  .ctrl-actions { justify-content: flex-start; }
  .algo-step-arrow { display: none; }
}

.filter-bar {
  display: flex;
  gap: 10px;
  margin-bottom: 14px;
  flex-wrap: wrap;
  align-items: center;
}

.filter-refresh {
  margin-left: auto;
}

.stu-cell {
  display: flex;
  align-items: center;
  gap: 12px;
  white-space: nowrap;
}

.stu-avatar {
  width: 28px;
  height: 28px;
  border-radius: 50%;
  color: #fff;
  font-size: 13px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}

.stu-name {
  font-weight: 600;
  font-size: 13.5px;
  color: #1f2937;
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
}

.stu-id {
  font-size: 11px;
  color: #b0b8c4;
  flex-shrink: 0;
  margin-left: 2px;
}

.note-text {
  font-size: 12.5px;
  color: #4b5563;
}

.summary-cell {
  display: -webkit-box;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
  overflow: hidden;
  font-size: 12.5px;
  line-height: 1.45;
  color: #4b5563;
}

.summary-keywords {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
  margin-top: 4px;
}

.follow-cell {
  color: #4b5563;
  font-size: 12px;
}

.follow-tag {
  margin-top: 3px;
}

.muted {
  color: #b0b8c4;
}

.overdue {
  color: #f56c6c;
  font-weight: 600;
}

.pagination-wrapper {
  display: flex;
  justify-content: flex-end;
  margin-top: 12px;
}
</style>