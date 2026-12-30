<template>
  <div class="admin-service-page cert-review-page">
    <header class="page-head">
      <div class="head-left">
        <h1>证书审核</h1>
        <p>AI 直接审核：可信的直接通过（附审核理由并写入成长档案），存疑的转人工复核；人工通过同样必须填写理由。</p>
      </div>
      <el-button :loading="loading" @click="refreshAll">刷新</el-button>
    </header>

    <!-- 统计与分析 -->
    <div class="cr-stats">
      <div class="cr-stat"><b>{{ stats.total }}</b><span>累计提交</span></div>
      <div class="cr-stat is-warn"><b>{{ stats.pending }}</b><span>待审核</span></div>
      <div class="cr-stat is-ok"><b>{{ stats.approved }}</b><span>已通过</span></div>
      <div class="cr-stat is-ai"><b>{{ stats.ai_approved }}</b><span>AI 通过</span></div>
      <div class="cr-stat"><b>{{ stats.rejected }}</b><span>已驳回</span></div>
    </div>
    <div class="cr-analysis">
      <div class="cr-analysis-block">
        <b>奖项等级分布</b>
        <div v-if="stats.by_level.length" class="cr-level-bars">
          <div v-for="item in stats.by_level" :key="item.level" class="cr-level-bar">
            <span class="cr-level-label">{{ item.label }}</span>
            <div class="cr-level-track">
              <div class="cr-level-fill" :style="{ width: levelWidth(item.count) }" />
            </div>
            <span class="cr-level-count">{{ item.count }}</span>
          </div>
        </div>
        <span v-else class="cr-sub">暂无数据</span>
      </div>
      <div class="cr-analysis-block">
        <b>近 12 个月提交趋势</b>
        <div v-if="stats.monthly.length" class="cr-month-bars">
          <div v-for="item in stats.monthly" :key="item.month" class="cr-month-bar">
            <div class="cr-month-col" :style="{ height: monthHeight(item.count) }">
              <em>{{ item.count }}</em>
            </div>
            <span>{{ item.month.slice(5) }}</span>
          </div>
        </div>
        <span v-else class="cr-sub">暂无数据</span>
      </div>
    </div>

    <div class="cr-filter">
      <el-radio-group v-model="filterStatus" @change="load">
        <el-radio-button value="">全部</el-radio-button>
        <el-radio-button value="pending">待审核</el-radio-button>
        <el-radio-button value="approved">已通过</el-radio-button>
        <el-radio-button value="rejected">已驳回</el-radio-button>
      </el-radio-group>
      <el-input
        v-model="filterKeyword" clearable placeholder="学生 / 学号 / 证书名称"
        style="width: 240px" @keyup.enter="load" @clear="load"
      />
      <el-button @click="load">查询</el-button>
      <el-button type="primary" :loading="aiBatchLoading" :disabled="!pendingRows.length" @click="aiReviewBatch">
        AI 直接审核（{{ pendingRows.length }}）
      </el-button>
      <span class="cr-hint">共 {{ rows.length }} 条</span>
    </div>

    <el-table :data="rows" v-loading="loading" stripe empty-text="暂无证书记录">
      <el-table-column label="学生" min-width="150">
        <template #default="{ row }">
          <b class="cr-name">{{ row.student_name || '—' }}</b>
          <div class="cr-sub">
            {{ row.student_username || row.student_id }}
            <template v-if="row.class_name"> · {{ row.class_name }}</template>
            <template v-else-if="row.college"> · {{ row.college }}</template>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="证书" min-width="200">
        <template #default="{ row }">
          <b class="cr-name">{{ row.title }}</b>
          <div class="cr-sub">
            {{ row.competition_name || '—' }}
            <template v-if="row.award_level"> · {{ awardLabel(row.award_level) }}</template>
            <template v-if="row.date"> · {{ row.date }}</template>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="附件" width="90">
        <template #default="{ row }">
          <el-image
            v-if="row.image_url"
            :src="row.image_url"
            :preview-src-list="[row.image_url]"
            preview-teleported
            fit="cover"
            class="cr-thumb"
          />
          <span v-else class="cr-sub">无</span>
        </template>
      </el-table-column>
      <el-table-column label="AI 审核结论" min-width="190">
        <template #default="{ row }">
          <template v-if="row.ai_review">
            <el-tag
              :type="row.ai_review.decision === 'approve' ? 'success' : 'warning'"
              :effect="row.ai_review.decision === 'approve' ? 'dark' : 'plain'" size="small"
            >
              {{ row.ai_review.decision === 'approve' ? 'AI 通过' : 'AI 转人工' }}
            </el-tag>
            <div class="cr-ai-summary">{{ row.ai_review.reason }}</div>
          </template>
          <span v-else class="cr-sub">未审核</span>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="110">
        <template #default="{ row }">
          <el-tag :type="row.status === 'approved' ? 'success' : row.status === 'rejected' ? 'info' : 'warning'" effect="plain" size="small">
            {{ statusLabel(row.status) }}
          </el-tag>
          <div v-if="row.reviewed_by" class="cr-sub">{{ row.reviewed_by === 'AI' ? 'AI 审核' : `人工 · ${row.reviewed_by}` }}</div>
        </template>
      </el-table-column>
      <el-table-column label="提交时间" width="110">
        <template #default="{ row }">{{ (row.created_at || '').slice(0, 10) }}</template>
      </el-table-column>
      <el-table-column label="操作" width="180" fixed="right">
        <template #default="{ row }">
          <el-button
            v-if="row.status === 'pending'" link type="primary" :loading="aiLoading === row.id"
            @click="aiReview(row)"
          >AI 审核</el-button>
          <el-button v-if="row.status === 'pending'" link type="primary" @click="openReview(row)">人工审核</el-button>
          <el-button v-else link @click="openReview(row)">查看</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-dialog v-model="reviewVisible" :title="active?.status === 'pending' ? '审核证书' : '证书详情'" width="560px" append-to-body>
      <div v-if="active" class="cr-review">
        <div class="cr-preview-wrap">
          <el-image
            v-if="active.image_url" :src="active.image_url"
            :preview-src-list="[active.image_url]" preview-teleported fit="contain" class="cr-preview"
          />
          <div v-else class="cr-preview cr-preview-empty">未上传奖状图片</div>
        </div>
        <p><span>学生</span><b>{{ active.student_name }}（{{ active.student_username }}）</b></p>
        <p><span>证书</span><b>{{ active.title }}</b></p>
        <p v-if="active.competition_name"><span>赛事</span><b>{{ active.competition_name }}</b></p>
        <p v-if="active.award_level"><span>级别</span><b>{{ awardLabel(active.award_level) }}</b></p>
        <p v-if="active.date"><span>日期</span><b>{{ active.date }}</b></p>
        <p v-if="active.description"><span>说明</span><b>{{ active.description }}</b></p>

        <!-- AI 审核结论 -->
        <div class="cr-ai-card">
          <div class="cr-ai-head">
            <b>AI 审核结论</b>
            <el-tag
              v-if="active.ai_review"
              :type="active.ai_review.decision === 'approve' ? 'success' : 'warning'" size="small"
              :effect="active.ai_review.decision === 'approve' ? 'dark' : 'plain'"
            >
              {{ active.ai_review.decision === 'approve' ? 'AI 通过' : 'AI 转人工' }}
            </el-tag>
            <el-button
              v-if="active.status === 'pending'"
              size="small" link type="primary" :loading="aiLoading === active.id"
              class="cr-ai-run"
              @click="aiReview(active)"
            >AI 审核</el-button>
          </div>
          <template v-if="active.ai_review">
            <p class="cr-ai-text">{{ active.ai_review.reason }}</p>
            <ul v-if="active.ai_review.risk_points?.length" class="cr-ai-points">
              <li v-for="(p, i) in active.ai_review.risk_points" :key="i">{{ p }}</li>
            </ul>
            <p v-if="active.ai_review.suggest_level" class="cr-ai-advice">AI 建议等级：{{ awardLabel(active.ai_review.suggest_level) }}</p>
          </template>
          <p v-else class="cr-sub">尚未 AI 审核；AI 判断可信会直接通过并附理由，存疑的转人工，由你在下方给出最终结论。</p>
        </div>

        <!-- 已有审核结论时展示理由 -->
        <p v-if="active.status !== 'pending' && active.review_note" class="cr-review-note">
          <span>审核理由</span>{{ active.review_note }}
        </p>

        <!-- 人工审核：通过理由必填 -->
        <el-input
          v-if="active.status === 'pending'"
          v-model="reviewNote" type="textarea" :rows="3" maxlength="200"
          show-word-limit
          placeholder="审核理由（通过时必填，驳回时建议填写；学生端通知会带上）"
        />
        <p v-else class="cr-done">该证书已{{ statusLabel(active.status) }}，无需重复处理。</p>
      </div>
      <template #footer>
        <el-button @click="reviewVisible = false">关闭</el-button>
        <template v-if="active?.status === 'pending'">
          <el-button type="danger" plain :loading="reviewing" @click="review('reject')">驳回</el-button>
          <el-button type="primary" :loading="reviewing" @click="review('approve')">通过</el-button>
        </template>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import {
  aiReviewCertificate, getAdminCertificates, getCertificateStats,
  reviewCertificate, type AdminCertificate, type CertStats,
} from '@/api/portfolio'

const rows = ref<AdminCertificate[]>([])
const loading = ref(false)
const filterStatus = ref('')
const filterKeyword = ref('')
const stats = ref<CertStats>({ total: 0, pending: 0, approved: 0, rejected: 0, ai_approved: 0, by_level: [], monthly: [] })

const reviewVisible = ref(false)
const active = ref<AdminCertificate | null>(null)
const reviewNote = ref('')
const reviewing = ref(false)
const aiLoading = ref<number | null>(null)
const aiBatchLoading = ref(false)

const pendingRows = computed(() => rows.value.filter((r) => r.status === 'pending'))

const AWARD_LABELS: Record<string, string> = {
  school: '校级', city: '市级', province: '省级', national: '国家级', international: '国际级',
}
function awardLabel(v: string) { return AWARD_LABELS[v] || v }
function statusLabel(v: string) {
  return v === 'approved' ? '已通过' : v === 'rejected' ? '已驳回' : '待审核'
}
function levelWidth(count: number) {
  const max = Math.max(...stats.value.by_level.map((i) => i.count), 1)
  return `${Math.max((count / max) * 100, 6)}%`
}
function monthHeight(count: number) {
  const max = Math.max(...stats.value.monthly.map((i) => i.count), 1)
  return `${Math.max((count / max) * 72, 8)}px`
}

async function loadStats() {
  try {
    stats.value = await getCertificateStats()
  } catch { /* 统计失败不打断列表 */ }
}

async function load() {
  loading.value = true
  try {
    rows.value = await getAdminCertificates({
      status: filterStatus.value || undefined,
      keyword: filterKeyword.value.trim() || undefined,
    })
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '证书记录加载失败')
  } finally {
    loading.value = false
  }
}

async function refreshAll() {
  await Promise.all([load(), loadStats()])
}

/** AI 直接审核：可信 → AI 通过（附理由并写入成长档案）；存疑 → 转人工 */
async function aiReview(row: AdminCertificate) {
  aiLoading.value = row.id
  try {
    const result = await aiReviewCertificate(row.id)
    if (result.auto_approved) {
      ElMessage.success(`AI 已通过「${row.title}」：${result.reason}`)
    } else {
      ElMessage.info(`「${row.title}」AI 判断存疑，已转人工复核：${result.reason}`)
    }
    await refreshAll()
    if (active.value?.id === row.id) {
      const fresh = rows.value.find((r) => r.id === row.id)
      if (fresh) active.value = fresh
    }
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || 'AI 审核失败')
  } finally {
    aiLoading.value = null
  }
}

/** 批量 AI 直接审核所有待审核证书（逐条串行，避免并发冲击 LLM） */
async function aiReviewBatch() {
  if (!pendingRows.value.length) return ElMessage.info('没有待审核证书')
  aiBatchLoading.value = true
  let approved = 0
  let manual = 0
  let failed = 0
  for (const row of pendingRows.value) {
    try {
      const result = await aiReviewCertificate(row.id)
      if (result.auto_approved) approved += 1
      else manual += 1
    } catch {
      failed += 1
    }
  }
  aiBatchLoading.value = false
  const parts = [`通过 ${approved}`, `转人工 ${manual}`]
  if (failed) parts.push(`失败 ${failed}`)
  ElMessage.success(`AI 直接审核完成：${parts.join('，')}`)
  await refreshAll()
}

function openReview(row: AdminCertificate) {
  active.value = row
  reviewNote.value = ''
  reviewVisible.value = true
}

async function review(action: 'approve' | 'reject') {
  if (!active.value) return
  const note = reviewNote.value.trim()
  if (action === 'approve' && !note) {
    ElMessage.warning('通过审核必须填写审核理由')
    return
  }
  reviewing.value = true
  try {
    await reviewCertificate(active.value.id, action, note || undefined)
    ElMessage.success(action === 'approve' ? '已通过，已写入学生成长档案并通知学生' : '已驳回并通知学生')
    reviewVisible.value = false
    await refreshAll()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '审核失败')
  } finally {
    reviewing.value = false
  }
}

onMounted(refreshAll)
</script>

<style scoped>
.page-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 16px; margin-bottom: 14px; }
.page-head h1 { margin: 0 0 4px; font-size: 20px; color: #111318; }
.page-head p { margin: 0; font-size: 12.5px; color: #6b7280; }
.cr-stats { display: grid; grid-template-columns: repeat(5, minmax(0, 1fr)); gap: 10px; margin-bottom: 10px; }
.cr-stat { padding: 13px 16px; border-radius: 12px; background: #eef1f5; border: 1px solid #e5e9ef; }
.cr-stat b { display: block; font-size: 22px; color: #111318; }
.cr-stat span { font-size: 12px; color: #6b7280; }
.cr-stat.is-warn b { color: #d97706; }
.cr-stat.is-ok b { color: #16a34a; }
.cr-stat.is-ai b { color: #4d6bfe; }
.cr-analysis { display: grid; grid-template-columns: 1fr 1fr; gap: 10px; margin-bottom: 12px; }
.cr-analysis-block { padding: 12px 14px; border: 1px solid #eef2f7; border-radius: 12px; background: #fff; }
.cr-analysis-block > b { display: block; margin-bottom: 10px; font-size: 13px; color: #111318; }
.cr-level-bars { display: flex; flex-direction: column; gap: 7px; }
.cr-level-bar { display: flex; align-items: center; gap: 8px; }
.cr-level-label { flex: 0 0 52px; font-size: 11.5px; color: #6b7280; }
.cr-level-track { flex: 1; height: 8px; border-radius: 999px; background: #f1f5f9; overflow: hidden; }
.cr-level-fill { height: 100%; border-radius: 999px; background: linear-gradient(90deg, #4d6bfe, #7c9bff); }
.cr-level-count { flex: 0 0 30px; text-align: right; font-size: 11.5px; color: #111318; }
.cr-month-bars { display: flex; align-items: flex-end; gap: 10px; height: 96px; }
.cr-month-bar { display: flex; flex-direction: column; align-items: center; gap: 4px; flex: 1; }
.cr-month-col {
  position: relative; width: 100%; max-width: 28px; border-radius: 6px 6px 2px 2px;
  background: linear-gradient(180deg, #7c9bff, #4d6bfe); display: flex; justify-content: center;
}
.cr-month-col em {
  position: absolute; top: -15px; font-style: normal; font-size: 10px; color: #6b7280;
}
.cr-month-bar > span { font-size: 10px; color: #9aa0a6; }
.cr-filter { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; margin-bottom: 12px; }
.cr-hint { font-size: 12px; color: #9aa0a6; }
.cr-name { font-size: 13px; color: #1f2329; }
.cr-sub { margin-top: 2px; font-size: 11.5px; color: #9aa0a6; }
.cr-thumb { width: 44px; height: 44px; border-radius: 8px; cursor: zoom-in; }
.cr-ai-summary { margin-top: 3px; font-size: 11.5px; color: #6b7280; line-height: 1.5; display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; }
.cr-preview-wrap { margin-bottom: 10px; }
.cr-preview { width: 100%; max-height: 260px; border-radius: 10px; background: #f5f6f8; }
.cr-preview-empty { display: flex; align-items: center; justify-content: center; height: 120px; font-size: 12px; color: #9aa0a6; }
.cr-ai-card { margin: 4px 0 12px; padding: 12px 14px; border: 1px solid #dbeafe; border-radius: 10px; background: #f6f9ff; }
.cr-ai-head { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; margin-bottom: 6px; }
.cr-ai-head b { color: #111318; font-size: 12.5px; }
.cr-ai-run { margin-left: auto; }
.cr-ai-text { margin: 0 0 6px; font-size: 12px; color: #475569; line-height: 1.7; }
.cr-ai-points { margin: 0 0 6px; padding-left: 18px; }
.cr-ai-points li { font-size: 11.5px; color: #b45309; line-height: 1.7; }
.cr-ai-advice { margin: 0; font-size: 11.5px; color: #15803d; line-height: 1.6; }
.cr-review-note {
  display: flex; gap: 10px; margin: 0 0 10px; padding: 9px 12px;
  border-radius: 8px; background: #f6f9ff; border: 1px solid #dbeafe;
  font-size: 12.5px; color: #1f2329; line-height: 1.6;
}
.cr-review-note > span { flex: 0 0 60px; color: #9aa0a6; }
.cr-review p { display: flex; gap: 10px; margin: 0 0 8px; font-size: 12.5px; line-height: 1.6; }
.cr-review p > span { flex: 0 0 46px; color: #9aa0a6; }
.cr-review p > b { flex: 1; color: #1f2329; font-weight: 500; }
.cr-done { margin-top: 8px; font-size: 12px; color: #9aa0a6; }
</style>
