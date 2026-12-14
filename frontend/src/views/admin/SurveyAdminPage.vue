<template>
  <div class="admin-service-page">
    <header class="page-head">
      <div>
        <h1>匿名问卷</h1>
        <p>面向学生开展匿名评价：可按分院或具体学生发起，1–5 分量化维度，结果自动聚合。</p>
      </div>
      <div class="head-actions">
        <el-button :loading="loading" @click="load">刷新</el-button>
        <el-button type="primary" @click="openCreate">新建问卷</el-button>
      </div>
    </header>

    <section class="overview-panel">
      <div class="overview-kpis">
        <div class="overview-kpi">
          <span>问卷总数</span>
          <b>{{ overview?.survey_count ?? 0 }}</b>
          <em>分院 {{ overview?.scope_counts.college ?? 0 }} · 学生 {{ overview?.scope_counts.student ?? 0 }}</em>
        </div>
        <div class="overview-kpi">
          <span>进行中</span>
          <b>{{ overview?.open_count ?? 0 }}</b>
          <em>开放中的问卷</em>
        </div>
        <div class="overview-kpi">
          <span>累计答卷</span>
          <b>{{ overview?.response_count ?? 0 }}</b>
          <em>匿名提交</em>
        </div>
        <div class="overview-kpi">
          <span>覆盖学生</span>
          <b>{{ overview?.covered_students ?? 0 }}</b>
          <em>平均参与率 {{ overview?.average_participation ?? 0 }}%</em>
        </div>
      </div>

      <div class="overview-charts">
        <div class="overview-chart">
          <div class="chart-title">各问卷参与率</div>
          <VChart
            v-if="participationOption"
            :option="participationOption"
            autoresize
            style="width: 100%; height: 230px"
          />
          <div v-else class="overview-empty">新建问卷并收到答卷后，这里会显示参与率</div>
        </div>
        <div class="overview-chart">
          <div class="chart-title">近 14 天答卷趋势</div>
          <VChart
            v-if="trendOption && (overview?.response_count ?? 0) > 0"
            :option="trendOption"
            autoresize
            style="width: 100%; height: 230px"
          />
          <div v-else class="overview-empty">暂无答卷数据</div>
        </div>
      </div>
    </section>

    <section v-if="overview?.targets?.length" class="target-section">
      <div class="section-head">
        <div class="chart-title">被评对象概览</div>
        <span class="section-hint">按对象聚合，不展示填写人身份</span>
      </div>
      <div class="target-list">
        <div class="target-row target-head">
          <span>对象</span><span>问卷数</span><span>答卷数</span><span>均分</span>
        </div>
        <div
          v-for="row in overview.targets"
          :key="`${row.target_scope}-${row.target_name}`"
          class="target-row"
        >
          <span class="target-name">
            <el-tag size="small" :type="targetScopeTag(row.target_scope)" effect="plain">
              {{ targetScopeLabel(row.target_scope) }}
            </el-tag>
            <span>{{ row.target_name }}</span>
          </span>
          <b>{{ row.survey_count }}</b>
          <b>{{ row.response_count }}</b>
          <span v-if="row.average != null" class="avg-chip">{{ row.average }}</span>
          <span v-else class="muted">—</span>
        </div>
      </div>
    </section>

    <el-table v-loading="loading" :data="tableRows" stripe @row-click="openDetail">
      <el-table-column label="问卷" min-width="220">
        <template #default="{ row }">
          <div class="survey-title">{{ row.title }}</div>
          <div class="survey-sub">
            {{ row.period || '未标注周期' }} · {{ row.questions.length }} 个量化维度
          </div>
        </template>
      </el-table-column>
      <el-table-column label="评价对象" min-width="180">
        <template #default="{ row }">
          <div v-if="row.target_name" class="target-cell">
            <el-tag
              size="small"
              :type="row.target_scope === 'college' ? 'warning' : 'success'"
              effect="plain"
            >
              {{ scopeLabel(row.target_scope) }}
            </el-tag>
            <span>{{ row.target_name }}</span>
          </div>
          <span v-else class="muted">—</span>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="90">
        <template #default="{ row }">
          <el-tag
            size="small"
            :type="row.status === 'open' ? 'success' : row.status === 'closed' ? 'info' : 'warning'"
          >
            {{ row.status === 'open' ? '开放中' : row.status === 'closed' ? '已关闭' : '草稿' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="response_count" label="答卷" width="70" />
      <el-table-column label="参与率" width="145">
        <template #default="{ row }">
          <div class="rate-cell">
            <el-progress
              :percentage="Math.min(100, row.stat?.participation_rate || 0)"
              :show-text="false"
              :stroke-width="6"
              color="#4d6bfe"
            />
            <span>{{ row.stat?.participation_rate ?? 0 }}%</span>
            <em>{{ row.stat?.response_count ?? row.response_count }}/{{ row.stat?.audience_count ?? 0 }}</em>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="均分" width="75">
        <template #default="{ row }">
          <span v-if="row.stat?.overall_average != null" class="avg-chip">
            {{ row.stat.overall_average }}
          </span>
          <span v-else class="muted">—</span>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="235" fixed="right">
        <template #default="{ row }">
          <el-button type="primary" link @click.stop="openDetail(row)">详情</el-button>
          <el-button type="primary" link @click.stop="viewResult(row)">统计</el-button>
          <el-button
            v-if="row.status !== 'open'"
            type="success"
            link
            @click.stop="setStatus(row, 'open')"
          >开放</el-button>
          <el-button
            v-if="row.status === 'open'"
            type="warning"
            link
            @click.stop="setStatus(row, 'closed')"
          >关闭</el-button>
        </template>
      </el-table-column>
      <template #empty><el-empty description="暂无问卷" /></template>
    </el-table>

    <!-- 新建问卷 -->
    <el-dialog v-model="createVisible" :title="editingId ? '编辑问卷' : '新建匿名问卷'" width="680px" append-to-body destroy-on-close>
      <el-form label-width="92px" class="create-form">
        <div v-if="editLocked" class="edit-lock-hint">
          该问卷已有答卷，只能修改标题、周期和评分说明；评价对象与量化维度不可修改。
        </div>
        <el-form-item label="标题" required>
          <el-input v-model="form.title" maxlength="100" placeholder="例如：2026 年学生综合表现评价" />
        </el-form-item>

        <el-form-item label="评价对象">
          <div class="target-fixed">
            <el-tag type="primary" effect="dark">学生</el-tag>
            <span>匿名问卷仅支持评价学生，不再提供同行互评</span>
          </div>
        </el-form-item>

        <el-form-item label="对象范围" required>
          <el-radio-group v-model="form.target_scope" :disabled="editLocked" @change="onScopeChange">
            <el-radio-button value="college">分院</el-radio-button>
            <el-radio-button value="student">具体学生</el-radio-button>
          </el-radio-group>
          <span class="form-hint inline">
            {{ form.target_scope === 'college'
              ? '该分院学生参与评价'
              : '仅被评学生同班同学参与，排除本人' }}
          </span>
        </el-form-item>

        <el-form-item v-if="form.target_scope === 'college'" label="选择分院" required>
          <el-select
            v-model="form.target_id"
            filterable
            :loading="collegesLoading"
            :disabled="editLocked"
            placeholder="选择要评价的分院"
            style="width: 100%"
          >
            <el-option v-for="c in colleges" :key="c.id" :label="c.name" :value="c.id" />
          </el-select>
        </el-form-item>

        <el-form-item v-else label="选择学生" required>
          <el-select
            v-model="form.target_id"
            filterable
            remote
            :remote-method="searchStudents"
            :loading="studentLoading"
            :disabled="editLocked"
            placeholder="输入姓名或学号搜索学生"
            style="width: 100%"
          >
            <el-option
              v-for="s in studentOptions"
              :key="s.id"
              :label="studentOptionLabel(s)"
              :value="s.id"
            />
          </el-select>
        </el-form-item>

        <el-form-item label="周期">
          <el-input v-model="form.period" maxlength="40" placeholder="例如：2026-2027-1" />
        </el-form-item>

        <el-form-item label="评分说明">
          <el-input v-model="form.scale_hint" maxlength="40" placeholder="1 分最低，5 分最高" />
        </el-form-item>

        <el-form-item label="量化维度" required>
          <div class="dimension-list">
            <div v-for="(q, i) in form.questions" :key="i" class="dimension-row">
              <span class="dimension-no">{{ i + 1 }}</span>
              <el-input v-model="q.label" maxlength="40" :disabled="editLocked" placeholder="维度名称，如：学习态度" />
              <el-tag size="small" effect="plain">1–5 分</el-tag>
              <el-button link type="danger" :disabled="editLocked" @click="form.questions.splice(i, 1)">删除</el-button>
            </div>
            <div class="dimension-actions">
              <el-button link type="primary" :disabled="editLocked" @click="addQuestion">+ 添加维度</el-button>
              <span class="form-hint">学生端逐题评分，自动计算均分与分布；至少 1 个维度</span>
            </div>
          </div>
        </el-form-item>

        <el-form-item v-if="!editingId" label="创建后">
          <el-radio-group v-model="form.status">
            <el-radio-button value="draft">先存草稿</el-radio-button>
            <el-radio-button value="open">立即开放</el-radio-button>
          </el-radio-group>
        </el-form-item>
      </el-form>

      <div class="create-note">
        匿名约束：答卷不保存填写人身份；样本不足 5 份时只显示答卷数，不展示均分与分布。
      </div>

      <template #footer>
        <el-button @click="createVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">{{ editingId ? '保存' : '创建' }}</el-button>
      </template>
    </el-dialog>

    <!-- 统计结果 -->
    <el-drawer
      v-model="resultVisible"
      title="问卷统计"
      size="min(920px, 94vw)"
      append-to-body
      destroy-on-close
    >
      <div v-loading="resultLoading" class="result-body">
        <template v-if="result">
          <header class="result-head">
            <div>
              <h3>{{ result.title }}</h3>
              <p>
                {{ resultScopeLabel }} · {{ result.target_name || '未指定' }}
                <span v-if="result.scale_hint"> · {{ result.scale_hint }}</span>
              </p>
            </div>
            <el-tag :type="result.enough_sample ? 'success' : 'warning'" effect="plain">
              {{ result.enough_sample ? '样本充足' : `样本不足 ${result.min_sample} 份` }}
            </el-tag>
          </header>

          <div class="result-kpis">
            <div><span>有效答卷</span><b>{{ result.response_count }}</b></div>
            <div><span>总体均分</span><b>{{ result.overall_average ?? '—' }}</b></div>
            <div><span>评价维度</span><b>{{ result.questions.length }}</b></div>
            <div><span>满分制</span><b>5 分</b></div>
          </div>

          <section class="analysis-section">
            <div class="analysis-head">
              <div class="analysis-title">
                <el-icon class="analysis-icon"><Sparkles /></el-icon>
                <b>AI 分析</b>
                <el-tag v-if="analysis" size="small" effect="plain">
                  {{ analysis.source === 'ai' ? 'AI 生成' : '规则引擎' }}
                </el-tag>
              </div>
              <div class="analysis-actions">
                <el-button
                  size="small"
                  :loading="analysisLoading"
                  @click="loadAnalysis(result.survey_id)"
                >重新生成</el-button>
                <el-button size="small" type="primary" plain @click="exportResultCsv">
                  导出 CSV
                </el-button>
              </div>
            </div>
            <div v-loading="analysisLoading" class="analysis-body">
              <template v-if="analysis">
                <p class="analysis-summary">{{ analysis.summary }}</p>
                <div class="analysis-grid">
                  <div>
                    <span>主要发现</span>
                    <ul><li v-for="item in analysis.highlights" :key="item">{{ item }}</li></ul>
                  </div>
                  <div>
                    <span>需要关注</span>
                    <ul><li v-for="item in analysis.risks" :key="item">{{ item }}</li></ul>
                  </div>
                  <div>
                    <span>改进建议</span>
                    <ul><li v-for="item in analysis.actions" :key="item">{{ item }}</li></ul>
                  </div>
                </div>
              </template>
              <p v-else-if="!analysisLoading" class="analysis-empty">暂无分析</p>
            </div>
          </section>

          <template v-if="result.enough_sample">
            <div class="chart-grid">
              <section class="chart-card">
                <div class="chart-title">维度画像</div>
                <VChart
                  v-if="radarOption"
                  :option="radarOption"
                  autoresize
                  style="width: 100%; height: 300px"
                />
              </section>
              <section class="chart-card">
                <div class="chart-title">评分分布</div>
                <VChart
                  v-if="distributionOption"
                  :option="distributionOption"
                  autoresize
                  style="width: 100%; height: 300px"
                />
              </section>
            </div>

            <section class="result-card">
              <div class="chart-title">各维度明细</div>
              <el-table :data="result.questions" size="small">
                <el-table-column prop="label" label="维度" min-width="160" />
                <el-table-column label="均分" width="170">
                  <template #default="{ row }">
                    <div class="avg-cell">
                      <b>{{ row.average ?? '—' }}</b>
                      <el-progress
                        :percentage="Math.round(((row.average || 0) / (row.max || 5)) * 100)"
                        :show-text="false"
                        :stroke-width="6"
                        :color="avgColor(row.average)"
                      />
                    </div>
                  </template>
                </el-table-column>
                <el-table-column label="评分分布" min-width="260">
                  <template #default="{ row }">
                    <div class="dist-list">
                      <span
                        v-for="v in (row.max || 5)"
                        :key="v"
                        class="dist-item"
                        :class="`is-${v}`"
                      ><i></i>{{ v }} 分 <b>{{ row.distribution?.[String(v)] || 0 }}</b></span>
                    </div>
                  </template>
                </el-table-column>
                <el-table-column prop="response_count" label="样本" width="70" />
              </el-table>
            </section>

            <section v-if="result.suggestions.length" class="result-card">
              <div class="chart-title">匿名建议</div>
              <p v-for="(s, i) in result.suggestions" :key="i" class="suggestion">· {{ s }}</p>
            </section>
          </template>

          <el-alert
            v-else
            type="warning"
            :closable="false"
            show-icon
            title="样本不足，暂不展示均分与分布"
            description="至少需要 5 份有效答卷，避免小样本反推个人。"
          />
        </template>
        <el-empty v-else-if="!resultLoading" description="暂无结果" />
      </div>
    </el-drawer>

    <!-- 问卷详情 -->
    <el-drawer
      v-model="detailVisible"
      title="问卷详情"
      size="min(620px, 94vw)"
      append-to-body
      destroy-on-close
    >
      <div v-if="detailSurvey" class="detail-body">
        <header class="detail-head">
          <div>
            <h3>{{ detailSurvey.title }}</h3>
            <p>
              {{ scopeLabel(detailSurvey.target_scope) }} · {{ detailSurvey.target_name || '未指定' }}
              · {{ detailSurvey.period || '未标注周期' }}
            </p>
          </div>
          <el-tag :type="statusTagType(detailSurvey.status)" effect="plain">
            {{ statusText(detailSurvey.status) }}
          </el-tag>
        </header>

        <div class="detail-kpis">
          <div><span>答卷</span><b>{{ detailSurvey.stat?.response_count ?? detailSurvey.response_count }}</b></div>
          <div><span>对象人数</span><b>{{ detailSurvey.stat?.audience_count ?? '—' }}</b></div>
          <div><span>参与率</span><b>{{ detailSurvey.stat?.participation_rate ?? 0 }}%</b></div>
          <div><span>均分</span><b>{{ detailSurvey.stat?.overall_average ?? '—' }}</b></div>
        </div>

        <section class="detail-section">
          <div class="detail-label">评分说明</div>
          <p>{{ detailSurvey.scale_hint || '1 分最低，5 分最高' }}</p>
        </section>

        <section class="detail-section">
          <div class="detail-label">量化维度（1–5 分）</div>
          <div v-for="(q, i) in detailSurvey.questions" :key="q.key" class="detail-question">
            <span class="detail-no">{{ i + 1 }}</span>
            <b>{{ q.label }}</b>
            <em>1–5 分</em>
          </div>
        </section>

        <div class="detail-actions">
          <el-button @click="openEdit(detailSurvey)">编辑</el-button>
          <el-button @click="duplicate(detailSurvey)">复制</el-button>
          <el-button type="danger" plain @click="remove(detailSurvey)">删除</el-button>
          <el-button @click="viewResult(detailSurvey)">统计</el-button>
          <el-button
            v-if="detailSurvey.status !== 'open'"
            type="success"
            @click="setStatus(detailSurvey, 'open')"
          >开放</el-button>
          <el-button
            v-else
            type="warning"
            @click="setStatus(detailSurvey, 'closed')"
          >关闭</el-button>
        </div>
        <p class="detail-hint">
          已有答卷的问卷只能修改标题、周期和评分说明；题目与对象不可改。
        </p>
      </div>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Sparkles } from 'lucide-vue-next'
import { use } from 'echarts/core'
import { CanvasRenderer } from 'echarts/renderers'
import { BarChart, LineChart, RadarChart } from 'echarts/charts'
import { GridComponent, LegendComponent, TooltipComponent } from 'echarts/components'
import VChart from 'vue-echarts'
import {
  createSurvey,
  deleteSurvey,
  duplicateSurvey,
  getSurveyResult,
  getSurveyAnalysis,
  getSurveyOverview,
  listSurveys,
  updateSurvey,
  updateSurveyStatus,
  DEFAULT_SURVEY_QUESTIONS,
  SURVEY_SCOPE_LABEL,
  type PeerSurvey,
  type PeerSurveyResult,
  type SurveyAnalysis,
  type SurveyOverview,
  type SurveyOverviewItem,
  type SurveyTargetScope,
} from '@/api/peerSurvey'
import { getColleges } from '@/api/organization'
import { getStudentList } from '@/api/admin'
import type { College } from '@/types'

use([CanvasRenderer, BarChart, LineChart, RadarChart, GridComponent, LegendComponent, TooltipComponent])

const surveys = ref<PeerSurvey[]>([])
const overview = ref<SurveyOverview | null>(null)
const loading = ref(false)
const createVisible = ref(false)
const saving = ref(false)
const resultVisible = ref(false)
const resultLoading = ref(false)
const result = ref<PeerSurveyResult | null>(null)
const analysis = ref<SurveyAnalysis | null>(null)
const analysisLoading = ref(false)
let analysisFor: number | null = null

const detailVisible = ref(false)
const detailSurvey = ref<(PeerSurvey & { stat?: SurveyOverviewItem }) | null>(null)
const editingId = ref<number | null>(null)
const editingResponseCount = ref(0)
const editLocked = computed(
  () => editingId.value !== null && editingResponseCount.value > 0,
)

const colleges = ref<College[]>([])
const collegesLoading = ref(false)
type StudentOption = {
  id: number
  name: string
  username?: string
  class_name?: string | null
}
const studentOptions = ref<StudentOption[]>([])
const studentLoading = ref(false)

const form = reactive({
  title: '',
  target_scope: 'college' as SurveyTargetScope,
  target_id: undefined as number | undefined,
  period: '',
  scale_hint: '1 分最低，5 分最高',
  status: 'open' as 'draft' | 'open',
  questions: [] as { key: string; label: string; max: number }[],
})

const resultScopeLabel = computed(() => {
  const scope = result.value?.target_scope
  return scope ? SURVEY_SCOPE_LABEL[scope] : '旧版问卷'
})

const overviewById = computed(
  () => new Map((overview.value?.surveys || []).map((item) => [item.id, item])),
)

const tableRows = computed(() =>
  surveys.value.map((survey) => ({
    ...survey,
    stat: overviewById.value.get(survey.id),
  })),
)

const participationOption = computed<any>(() => {
  const items = [...(overview.value?.surveys || [])]
    .filter((item) => item.audience_count > 0)
    .sort((a, b) => b.participation_rate - a.participation_rate)
    .slice(0, 8)
  if (!items.length) return null
  return {
    tooltip: {
      trigger: 'axis',
      axisPointer: { type: 'shadow' },
      formatter: (params: any) => {
        const item = items[params[0]?.dataIndex ?? 0]
        if (!item) return ''
        return `${item.title}<br/>参与率 ${item.participation_rate}%<br/>答卷 ${item.response_count} / 对象 ${item.audience_count}`
      },
    },
    grid: { left: 150, right: 45, top: 10, bottom: 18 },
    xAxis: {
      type: 'value',
      max: 100,
      axisLabel: { formatter: '{value}%', color: '#9aa0a6', fontSize: 9.5 },
      splitLine: { lineStyle: { color: '#f1f5f9' } },
    },
    yAxis: {
      type: 'category',
      data: items.map((item) => item.title),
      axisLabel: { color: '#4b5563', fontSize: 10, width: 132, overflow: 'truncate' },
    },
    series: [
      {
        type: 'bar',
        data: items.map((item) => item.participation_rate),
        barWidth: 14,
        itemStyle: { color: '#4d6bfe', borderRadius: [0, 4, 4, 0] },
        label: {
          show: true,
          position: 'right',
          formatter: '{c}%',
          color: '#6b7280',
          fontSize: 9.5,
        },
      },
    ],
  }
})

const trendOption = computed<any>(() => {
  const points = overview.value?.trend || []
  if (!points.length) return null
  return {
    tooltip: { trigger: 'axis' },
    grid: { left: 36, right: 16, top: 16, bottom: 26 },
    xAxis: {
      type: 'category',
      data: points.map((point) => point.date.slice(5)),
      axisLabel: { color: '#9aa0a6', fontSize: 9.5 },
      boundaryGap: false,
    },
    yAxis: {
      type: 'value',
      minInterval: 1,
      splitLine: { lineStyle: { color: '#f1f5f9' } },
      axisLabel: { color: '#9aa0a6', fontSize: 9.5 },
    },
    series: [
      {
        type: 'line',
        smooth: true,
        symbol: 'circle',
        symbolSize: 5,
        data: points.map((point) => point.count),
        lineStyle: { color: '#22c55e', width: 2 },
        itemStyle: { color: '#22c55e' },
        areaStyle: { color: 'rgba(34, 197, 94, 0.10)' },
      },
    ],
  }
})

const radarOption = computed<any>(() => {
  const stats = result.value?.questions || []
  if (!stats.length) return null
  const max = Math.max(5, ...stats.map((q) => q.max || 5))
  return {
    tooltip: {},
    radar: {
      indicator: stats.map((q) => ({ name: q.label, max })),
      radius: '62%',
      splitNumber: 5,
      axisName: { color: '#6b7280', fontSize: 11 },
      splitLine: { lineStyle: { color: '#eef2f7' } },
      splitArea: { areaStyle: { color: ['#ffffff', '#f8fafc'] } },
    },
    series: [
      {
        type: 'radar',
        data: [
          {
            value: stats.map((q) => q.average ?? 0),
            name: '维度均分',
            areaStyle: { color: 'rgba(77, 107, 254, 0.18)' },
            lineStyle: { color: '#4d6bfe', width: 2 },
            itemStyle: { color: '#4d6bfe' },
          },
        ],
      },
    ],
  }
})

const distributionOption = computed<any>(() => {
  const stats = result.value?.questions || []
  if (!stats.length) return null
  const maxScore = Math.max(5, ...stats.map((q) => q.max || 5))
  const palette = [
    '#ef4444', '#f97316', '#f59e0b', '#3b82f6', '#22c55e',
    '#14b8a6', '#8b5cf6', '#ec4899', '#64748b', '#0ea5e9',
  ]
  return {
    tooltip: { trigger: 'axis', axisPointer: { type: 'shadow' } },
    legend: { bottom: 0, itemWidth: 10, itemHeight: 10, textStyle: { fontSize: 10 } },
    grid: { left: 110, right: 20, top: 10, bottom: 40 },
    xAxis: {
      type: 'value',
      minInterval: 1,
      splitLine: { lineStyle: { color: '#f1f5f9' } },
    },
    yAxis: {
      type: 'category',
      data: stats.map((q) => q.label),
      axisLabel: { color: '#4b5563', fontSize: 11 },
    },
    series: Array.from({ length: maxScore }, (_, index) => ({
      name: `${index + 1} 分`,
      type: 'bar',
      stack: 'total',
      barWidth: 16,
      itemStyle: { color: palette[index % palette.length] },
      data: stats.map((q) => q.distribution?.[String(index + 1)] || 0),
    })),
  }
})

async function load() {
  loading.value = true
  try {
    const [list, stats] = await Promise.all([
      listSurveys(),
      getSurveyOverview().catch(() => null),
    ])
    surveys.value = list
    overview.value = stats
  } catch {
    ElMessage.error('问卷列表加载失败')
  } finally {
    loading.value = false
  }
}

async function loadColleges() {
  if (colleges.value.length) return
  collegesLoading.value = true
  try {
    colleges.value = await getColleges()
  } catch {
    ElMessage.error('分院列表加载失败')
  } finally {
    collegesLoading.value = false
  }
}

function openCreate() {
  editingId.value = null
  editingResponseCount.value = 0
  form.title = ''
  form.target_scope = 'college'
  form.target_id = undefined
  form.period = ''
  form.scale_hint = '1 分最低，5 分最高'
  form.status = 'open'
  form.questions = DEFAULT_SURVEY_QUESTIONS.map((q) => ({ ...q, max: q.max || 5 }))
  studentOptions.value = []
  createVisible.value = true
  void loadColleges()
}

function openDetail(row: PeerSurvey & { stat?: SurveyOverviewItem }) {
  detailSurvey.value = row
  detailVisible.value = true
}

async function openEdit(survey: PeerSurvey & { stat?: SurveyOverviewItem }) {
  editingId.value = survey.id
  editingResponseCount.value = survey.stat?.response_count ?? survey.response_count ?? 0
  form.title = survey.title
  form.target_scope = (survey.target_scope || 'college') as SurveyTargetScope
  form.target_id = survey.target_id || undefined
  form.period = survey.period || ''
  form.scale_hint = survey.scale_hint || '1 分最低，5 分最高'
  form.status = survey.status === 'draft' ? 'draft' : 'open'
  form.questions = (survey.questions || []).map((q) => ({
    key: q.key,
    label: q.label,
    max: q.max || 5,
  }))
  detailVisible.value = false
  createVisible.value = true
  studentOptions.value = []

  if (form.target_scope === 'college') {
    await loadColleges()
    return
  }
  if (!form.target_id) return
  studentOptions.value = [
    {
      id: form.target_id,
      name: survey.target_name || '当前学生',
      username: '',
      class_name: '',
    },
  ]
  if (survey.target_name) {
    try {
      const res = await getStudentList({
        search: survey.target_name,
        page: 1,
        page_size: 20,
      })
      const matched = res.items.find((item) => item.id === form.target_id)
      if (matched) studentOptions.value = [matched]
    } catch {
      // 保留兜底选项，保证编辑时能显示当前对象
    }
  }
}

async function duplicate(survey: PeerSurvey & { stat?: SurveyOverviewItem }) {
  try {
    await duplicateSurvey(survey.id)
    ElMessage.success('已复制为草稿')
    detailVisible.value = false
    await load()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '复制失败')
  }
}

async function remove(survey: PeerSurvey & { stat?: SurveyOverviewItem }) {
  const count = survey.stat?.response_count ?? survey.response_count ?? 0
  try {
    await ElMessageBox.confirm(
      `删除后不可恢复${count ? `，将同时删除 ${count} 份匿名答卷` : ''}。确定删除「${survey.title}」？`,
      '删除问卷',
      { type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消' },
    )
  } catch {
    return
  }
  try {
    await deleteSurvey(survey.id)
    ElMessage.success('问卷已删除')
    detailVisible.value = false
    await load()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '删除失败')
  }
}

function onScopeChange() {
  form.target_id = undefined
  studentOptions.value = []
}

async function searchStudents(query: string) {
  const keyword = query.trim()
  if (!keyword) {
    studentOptions.value = []
    return
  }
  studentLoading.value = true
  try {
    const res = await getStudentList({ search: keyword, page: 1, page_size: 20 })
    studentOptions.value = res.items
  } catch {
    studentOptions.value = []
  } finally {
    studentLoading.value = false
  }
}

function addQuestion() {
  form.questions.push({
    key: `q${form.questions.length + 1}`,
    label: '',
    max: 5,
  })
}

async function save() {
  if (!form.title.trim()) return ElMessage.warning('请填写问卷标题')
  const targetId = form.target_id
  if (!targetId) {
    return ElMessage.warning(form.target_scope === 'college' ? '请选择分院' : '请选择学生')
  }
  const questions = form.questions
    .map((q) => ({ ...q, label: q.label.trim() }))
    .filter((q) => q.label)
  if (!questions.length) return ElMessage.warning('至少添加一个量化维度')

  saving.value = true
  try {
    if (editingId.value) {
      const payload: {
        title: string
        period: string | null
        scale_hint: string | null
        target_scope?: SurveyTargetScope
        target_id?: number
        questions?: { key: string; label: string; max: number }[]
      } = {
        title: form.title.trim(),
        period: form.period || null,
        scale_hint: form.scale_hint || null,
      }
      if (!editLocked.value) {
        payload.target_scope = form.target_scope
        payload.target_id = targetId
        payload.questions = questions
      }
      await updateSurvey(editingId.value, payload)
      ElMessage.success('问卷已保存')
    } else {
      await createSurvey({
        title: form.title.trim(),
        target_type: 'student',
        target_scope: form.target_scope,
        target_id: targetId,
        period: form.period || null,
        scale_hint: form.scale_hint || null,
        questions,
        status: form.status,
      })
      ElMessage.success('问卷已创建')
    }
    createVisible.value = false
    await load()
  } catch (e: any) {
    ElMessage.error(
      e?.response?.data?.detail || (editingId.value ? '保存失败' : '创建失败'),
    )
  } finally {
    saving.value = false
  }
}

async function setStatus(row: PeerSurvey, status: 'open' | 'closed') {
  try {
    await updateSurveyStatus(row.id, status)
    if (detailSurvey.value?.id === row.id) detailSurvey.value.status = status
    ElMessage.success(status === 'open' ? '问卷已开放' : '问卷已关闭')
    await load()
  } catch {
    ElMessage.error('操作失败')
  }
}

async function viewResult(row: PeerSurvey) {
  detailVisible.value = false
  result.value = null
  analysis.value = null
  analysisFor = row.id
  resultVisible.value = true
  resultLoading.value = true
  try {
    result.value = await getSurveyResult(row.id)
    await loadAnalysis(row.id)
  } catch {
    ElMessage.error('统计结果加载失败')
  } finally {
    resultLoading.value = false
  }
}

async function loadAnalysis(surveyId: number) {
  analysisFor = surveyId
  analysisLoading.value = true
  try {
    const data = await getSurveyAnalysis(surveyId)
    if (analysisFor === surveyId) analysis.value = data
  } catch {
    if (analysisFor === surveyId) {
      analysis.value = null
      ElMessage.error('AI 分析生成失败')
    }
  } finally {
    if (analysisFor === surveyId) analysisLoading.value = false
  }
}

function csvCell(value: unknown) {
  const text = String(value ?? '')
  return /[",\n\r]/.test(text) ? `"${text.replace(/"/g, '""')}"` : text
}

function exportResultCsv() {
  const data = result.value
  if (!data) return
  const maxScore = Math.max(5, ...data.questions.map((item) => item.max || 5))
  const lines: string[] = []
  const push = (...cells: unknown[]) => lines.push(cells.map(csvCell).join(','))

  push('问卷统计报告')
  push('问卷', data.title)
  push('评价对象', `${resultScopeLabel.value} · ${data.target_name || '未指定'}`)
  push('有效答卷', data.response_count)
  push('总体均分', data.overall_average ?? '—')
  push('统计门槛', data.min_sample)
  push()
  push('维度', '均分', '样本', ...Array.from({ length: maxScore }, (_, i) => `${i + 1} 分`))
  data.questions.forEach((question) => {
    push(
      question.label,
      question.average ?? '—',
      question.response_count,
      ...Array.from(
        { length: maxScore },
        (_, index) => question.distribution?.[String(index + 1)] ?? 0,
      ),
    )
  })
  push()

  if (data.suggestions.length) {
    push('匿名建议')
    data.suggestions.forEach((suggestion) => push(suggestion))
    push()
  }

  if (analysis.value) {
    push('AI 分析')
    push('来源', analysis.value.source === 'ai' ? 'AI 生成' : '规则引擎')
    push('总体判断', analysis.value.summary)
    push('主要发现')
    analysis.value.highlights.forEach((item) => push(item))
    push('需要关注')
    analysis.value.risks.forEach((item) => push(item))
    push('改进建议')
    analysis.value.actions.forEach((item) => push(item))
  }

  const blob = new Blob(['\uFEFF' + lines.join('\r\n')], {
    type: 'text/csv;charset=utf-8;',
  })
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  const safeTitle = data.title.replace(/[\\/:*?"<>|]/g, '_').slice(0, 60)
  link.href = url
  link.download = `问卷统计_${safeTitle}_${new Date().toISOString().slice(0, 10)}.csv`
  link.click()
  URL.revokeObjectURL(url)
}

function scopeLabel(scope: string | null) {
  if (!scope) return '旧版'
  return SURVEY_SCOPE_LABEL[scope as SurveyTargetScope]
}

function targetScopeLabel(scope: string) {
  if (scope === 'college') return '分院'
  if (scope === 'student') return '具体学生'
  return '旧版'
}

function targetScopeTag(scope: string): 'warning' | 'success' | 'info' {
  return scope === 'college' ? 'warning' : scope === 'student' ? 'success' : 'info'
}

function statusText(status: string) {
  if (status === 'open') return '开放中'
  if (status === 'closed') return '已关闭'
  return '草稿'
}

function statusTagType(status: string): 'success' | 'info' | 'warning' {
  return status === 'open' ? 'success' : status === 'closed' ? 'info' : 'warning'
}

function studentOptionLabel(option: StudentOption) {
  const meta = [option.username, option.class_name].filter(Boolean).join(' · ')
  return meta ? `${option.name} · ${meta}` : option.name
}

function avgColor(value: number | null) {
  if (value == null) return '#cbd5e1'
  if (value >= 4) return '#22c55e'
  if (value >= 3) return '#3b82f6'
  if (value >= 2) return '#f59e0b'
  return '#ef4444'
}

onMounted(load)
</script>

<style scoped>
.admin-service-page { padding: 20px 24px; }
.page-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 16px; margin-bottom: 14px; }
.page-head h1 { margin: 0 0 4px; font-size: 22px; color: #111318; }
.page-head p { margin: 0; color: #6b7280; font-size: 13px; }
.head-actions { display: flex; gap: 8px; }
.survey-title { color: #111318; font-size: 13.5px; font-weight: 600; }
.survey-sub { margin-top: 3px; color: #9aa0a6; font-size: 11px; }

/* 数据总览 */
.overview-panel {
  padding: 16px 20px 12px;
  margin-bottom: 14px;
  border-radius: 16px;
  background: #fff;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.03);
}
.overview-kpis {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
}
.overview-kpi {
  padding: 0 18px;
  border-left: 1px solid #f1f5f9;
}
.overview-kpi:first-child {
  padding-left: 0;
  border-left: 0;
}
.overview-kpi span { color: #9aa0a6; font-size: 10.5px; }
.overview-kpi b {
  display: block;
  margin-top: 5px;
  color: #111318;
  font-size: 26px;
  line-height: 1.05;
}
.overview-kpi em {
  display: block;
  margin-top: 4px;
  color: #9aa0a6;
  font-size: 9.5px;
  font-style: normal;
}
.overview-charts {
  display: grid;
  grid-template-columns: 1.05fr 1fr;
  margin-top: 16px;
  padding-top: 14px;
  border-top: 1px solid #f1f5f9;
}
.overview-chart { min-width: 0; }
.overview-chart + .overview-chart {
  padding-left: 18px;
  border-left: 1px solid #f1f5f9;
}

/* 被评对象 */
.target-section {
  padding: 14px 20px 4px;
  margin-bottom: 14px;
  border-radius: 16px;
  background: #fff;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.03);
}
.section-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 10px;
}
.section-hint { color: #9aa0a6; font-size: 9.5px; }
.target-list { margin-top: 4px; }
.target-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 76px 76px 76px;
  align-items: center;
  gap: 10px;
  padding: 9px 0;
  border-bottom: 1px solid #f5f7fa;
}
.target-row:last-child { border-bottom: 0; }
.target-head { padding: 5px 0; color: #9aa0a6; font-size: 9.5px; }
.target-head span:not(:first-child) { text-align: right; }
.target-row > b {
  justify-self: end;
  color: #111318;
  font-size: 12.5px;
}
.target-row > .avg-chip,
.target-row > .muted { justify-self: end; }
.target-name { display: flex; align-items: center; gap: 7px; min-width: 0; }
.target-name > span {
  overflow: hidden;
  color: #374151;
  font-size: 12.5px;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.overview-empty {
  display: grid;
  place-items: center;
  height: 230px;
  color: #b0b8c4;
  font-size: 11px;
}
.rate-cell { display: flex; align-items: center; gap: 6px; }
.rate-cell :deep(.el-progress) { width: 58px; flex-shrink: 0; }
.rate-cell span { color: #374151; font-size: 11px; }
.rate-cell em {
  color: #9aa0a6;
  font-size: 9.5px;
  font-style: normal;
  white-space: nowrap;
}
.avg-chip {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 36px;
  padding: 2px 7px;
  border-radius: 999px;
  background: #eff6ff;
  color: #2563eb;
  font-size: 11px;
  font-weight: 600;
}
.target-cell { display: flex; align-items: center; gap: 7px; min-width: 0; }
.target-cell span { overflow: hidden; color: #374151; font-size: 12.5px; text-overflow: ellipsis; white-space: nowrap; }
.muted { color: #b0b8c4; font-size: 12px; }

/* 新建 */
.target-fixed { display: flex; align-items: center; gap: 8px; }
.target-fixed span { color: #9aa0a6; font-size: 11.5px; }
.form-hint { color: #9aa0a6; font-size: 10.5px; line-height: 1.5; }
.form-hint.inline { margin-left: 10px; }
.dimension-list { width: 100%; display: flex; flex-direction: column; gap: 8px; }
.dimension-row { display: flex; align-items: center; gap: 8px; }
.dimension-no {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 20px;
  height: 20px;
  border-radius: 50%;
  background: #eff4ff;
  color: #2563eb;
  font-size: 10px;
  font-weight: 700;
  flex-shrink: 0;
}
.dimension-actions { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.create-note {
  margin: 2px 0 0;
  padding: 8px 11px;
  border-radius: 9px;
  background: #f8fafc;
  color: #8a94a6;
  font-size: 11px;
  line-height: 1.6;
}

.edit-lock-hint {
  margin-bottom: 12px;
  padding: 8px 11px;
  border: 1px solid #fde68a;
  border-radius: 9px;
  background: #fffbeb;
  color: #b45309;
  font-size: 11px;
  line-height: 1.6;
}

/* 问卷详情 */
.detail-body { padding: 0 4px 12px; }
.detail-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 14px;
}
.detail-head h3 { margin: 0; color: #111318; font-size: 17px; line-height: 1.4; }
.detail-head p { margin: 5px 0 0; color: #8a94a6; font-size: 11.5px; }
.detail-kpis {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 0;
  margin-bottom: 14px;
  padding: 10px 0;
  border-top: 1px solid #f1f5f9;
  border-bottom: 1px solid #f1f5f9;
}
.detail-kpis > div {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 0 12px;
  border: 0;
  border-left: 1px solid #f1f5f9;
  border-radius: 0;
  background: transparent;
}
.detail-kpis > div:first-child { padding-left: 0; border-left: 0; }
.detail-kpis span { color: #9aa0a6; font-size: 9.5px; }
.detail-kpis b { color: #111318; font-size: 18px; line-height: 1.1; }
.detail-section {
  padding: 0 0 12px;
  margin-bottom: 12px;
  border: 0;
  border-bottom: 1px solid #f5f7fa;
  border-radius: 0;
  background: transparent;
}
.detail-section:last-of-type { border-bottom: 0; margin-bottom: 4px; }
.detail-label { margin-bottom: 7px; color: #9aa0a6; font-size: 10px; }
.detail-section p { margin: 0; color: #4b5563; font-size: 12px; line-height: 1.6; }
.detail-question {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 7px 0;
  border-bottom: 1px dashed #f1f5f9;
}
.detail-question:last-child { border-bottom: 0; }
.detail-no {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 18px;
  height: 18px;
  border-radius: 50%;
  background: #eff4ff;
  color: #2563eb;
  font-size: 9px;
  font-weight: 700;
  flex-shrink: 0;
}
.detail-question b { color: #374151; font-size: 12.5px; }
.detail-question em {
  margin-left: auto;
  color: #9aa0a6;
  font-size: 10px;
  font-style: normal;
}
.detail-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  padding-top: 4px;
}
.detail-actions :deep(.el-button) { border-radius: 999px; }
.detail-hint {
  margin: 10px 0 0;
  color: #9aa0a6;
  font-size: 10.5px;
  line-height: 1.6;
}

/* 统计 */
.result-body { padding: 0 4px 12px; }
.result-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 12px; }
.result-head h3 { margin: 0; color: #111318; font-size: 17px; }
.result-head p { margin: 5px 0 0; color: #8a94a6; font-size: 11.5px; }
.analysis-section {
  padding: 12px 0 14px;
  margin-bottom: 12px;
  border-top: 1px solid #f1f5f9;
  border-bottom: 1px solid #f1f5f9;
}
.analysis-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
}
.analysis-title { display: flex; align-items: center; gap: 6px; }
.analysis-icon { color: #2563eb; font-size: 15px; }
.analysis-title b { color: #1e3a8a; font-size: 12.5px; }
.analysis-actions { display: flex; gap: 6px; }
.analysis-actions :deep(.el-button) { border-radius: 999px; }
.analysis-body { margin-top: 8px; min-height: 40px; }
.analysis-summary {
  margin: 0 0 10px;
  color: #374151;
  font-size: 12.5px;
  line-height: 1.75;
}
.analysis-grid {
  display: grid;
  grid-template-columns: 1.2fr 1fr 1fr;
  gap: 14px;
}
.analysis-grid > div { min-width: 0; }
.analysis-grid span { color: #9aa0a6; font-size: 9.5px; }
.analysis-grid ul { margin: 4px 0 0; padding-left: 14px; }
.analysis-grid li {
  margin: 2px 0;
  color: #4b5563;
  font-size: 11.5px;
  line-height: 1.55;
}
.analysis-empty { margin: 0; color: #b0b8c4; font-size: 11px; }
.result-kpis {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 0;
  margin: 14px 0;
  padding: 10px 0;
  border-top: 1px solid #f1f5f9;
  border-bottom: 1px solid #f1f5f9;
}
.result-kpis > div {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 0 12px;
  border: 0;
  border-left: 1px solid #f1f5f9;
  border-radius: 0;
  background: transparent;
}
.result-kpis > div:first-child { padding-left: 0; border-left: 0; }
.result-kpis span { color: #9aa0a6; font-size: 10px; }
.result-kpis b { color: #111318; font-size: 20px; line-height: 1.1; }
.chart-grid {
  display: grid;
  grid-template-columns: 1fr 1.15fr;
  gap: 0;
  margin-bottom: 12px;
}
.chart-card,
.result-card {
  padding: 0 0 12px;
  border: 0;
  border-bottom: 1px solid #f5f7fa;
  border-radius: 0;
  background: transparent;
}
.chart-card { border-bottom: 0; }
.chart-card + .chart-card {
  padding-left: 16px;
  border-left: 1px solid #f1f5f9;
}
.result-card { margin-bottom: 12px; }
.result-card:last-child { border-bottom: 0; }
.chart-title { margin-bottom: 8px; color: #374151; font-size: 12px; font-weight: 600; }
.avg-cell { display: flex; align-items: center; gap: 8px; }
.avg-cell b { width: 28px; color: #111318; font-size: 13px; }
.avg-cell :deep(.el-progress) { flex: 1; }
.dist-list { display: flex; flex-wrap: wrap; gap: 4px; }
.dist-item {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  padding: 2px 6px;
  border-radius: 999px;
  background: #f8fafc;
  color: #6b7280;
  font-size: 9.5px;
  white-space: nowrap;
}
.dist-item i { width: 5px; height: 5px; border-radius: 50%; background: #cbd5e1; }
.dist-item b { color: #111318; font-size: 10px; }
.dist-item.is-1 i { background: #ef4444; }
.dist-item.is-2 i { background: #f97316; }
.dist-item.is-3 i { background: #f59e0b; }
.dist-item.is-4 i { background: #3b82f6; }
.dist-item.is-5 i { background: #22c55e; }
.suggestion { margin: 5px 0 0; color: #4b5563; font-size: 12px; line-height: 1.6; }

@media (max-width: 900px) {
  .chart-grid { grid-template-columns: 1fr; }
  .chart-card + .chart-card {
    margin-top: 14px;
    padding-top: 14px;
    padding-left: 0;
    border-top: 1px solid #f1f5f9;
    border-left: 0;
  }
  .result-kpis { grid-template-columns: repeat(2, minmax(0, 1fr)); row-gap: 14px; }
  .result-kpis > div:nth-child(odd) { padding-left: 0; border-left: 0; }
  .analysis-grid { grid-template-columns: 1fr; gap: 10px; }
  .overview-kpis { grid-template-columns: repeat(2, minmax(0, 1fr)); row-gap: 14px; }
  .overview-kpi { padding: 0 14px; }
  .overview-kpi:nth-child(odd) { padding-left: 0; border-left: 0; }
  .overview-charts { grid-template-columns: 1fr; }
  .overview-chart + .overview-chart {
    margin-top: 14px;
    padding-top: 14px;
    padding-left: 0;
    border-top: 1px solid #f1f5f9;
    border-left: 0;
  }
  .target-row { grid-template-columns: minmax(0, 1fr) 56px 56px 56px; gap: 6px; }
}
</style>