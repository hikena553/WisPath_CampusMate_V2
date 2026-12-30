<template>
  <div class="admin-service-page">
    <header class="page-head">
      <div>
        <h1>关怀与求助</h1>
        <p>从心理预警到关怀、家访、表扬与求助，全流程留痕；高危学生优先跟进。</p>
      </div>
      <el-button :loading="loading" @click="refreshAll">刷新</el-button>
    </header>

    <CareDashboard ref="dashboardRef" @crisis="openCrisis" @open-tab="openTab" />

    <CareRealtimePanel @care="startRealtimeCare" @open-alerts="openCrisis({ filter: 'unresolved', level: '' })" />

    <el-tabs v-model="tab" @tab-change="loadTab">
      <el-tab-pane label="心理台账" name="psych">
        <!-- 一个入口，两个视角：人账 / 事账 -->
        <div class="psych-view-bar">
          <div class="psych-view-switch" role="tablist" aria-label="心理台账视角">
            <button
              type="button"
              role="tab"
              :aria-selected="psychView === 'students'"
              :class="{ active: psychView === 'students' }"
              @click="psychView = 'students'"
            >学生台账</button>
            <button
              type="button"
              role="tab"
              :aria-selected="psychView === 'alerts'"
              :class="{ active: psychView === 'alerts' }"
              @click="psychView = 'alerts'"
            >预警流水</button>
          </div>
          <span class="psych-view-hint">
            {{ psychView === 'students'
              ? '以学生为中心：状态、打卡、处置与关怀'
              : '以事件为中心：算法、时间线与 AI 辅助处置' }}
          </span>
        </div>

        <div v-show="psychView === 'students'">
          <CarePsychologyPanel
            ref="psychRef"
            @changed="onPsychChanged"
            @visit="openVisitForStudent"
          />
        </div>
        <div v-show="psychView === 'alerts'">
          <CrisisMonitorPage
            ref="crisisRef"
            embedded
            :focus-filter="crisisFocus.filter"
            :focus-level="crisisFocus.level"
            :focus-token="crisisFocus.token"
            @changed="onAlertChanged"
          />
        </div>
      </el-tab-pane>

      <!-- 学业预警 -->
      <el-tab-pane label="学业预警" name="academic">
        <AcademicWarningPanel ref="warningRef" />
      </el-tab-pane>

      <!-- 关怀事项 -->
      <el-tab-pane label="关怀事项" name="events">
        <div class="toolbar">
          <el-button type="primary" @click="openCreate">新增关怀事项</el-button>
          <el-button :loading="aiEventLoading" @click="generateAiEvents">AI 生成关怀建议</el-button>
          <el-button @click="exportCsv('events')">导出 CSV</el-button>
          <span class="toolbar-hint">包含人工记录、AI 关怀建议/指令、系统自动生成（生日、学业预警）；家访单独在“家访记录”登记。</span>
        </div>
        <div class="method-graph">
          <div class="method-graph-head">
            <b>关怀方式关系图</b>
            <span>节点随实际出现的方式自动生长，点击节点筛选事项</span>
            <el-tag
              v-if="careMethodFilter !== 'all'"
              size="small"
              closable
              @close="careMethodFilter = 'all'"
            >{{ careMethodFilter }}</el-tag>
          </div>
          <VChart
            v-if="methodGraphOption"
            :option="methodGraphOption"
            autoresize
            style="width: 100%; height: 230px"
            @click="onMethodGraphClick"
          />
          <el-empty
            v-else
            description="暂无关怀事项，新增后这里会自动生长出方式节点"
            :image-size="50"
          />
        </div>
        <el-table v-loading="loading" :data="filteredEvents" stripe>
          <el-table-column prop="event_date" label="日期" width="105" />
          <el-table-column prop="student_name" label="学生" width="100" />
          <el-table-column label="关怀方式" width="105">
            <template #default="{ row }">
              <el-tag size="small" effect="plain">{{ row.care_method || '谈心谈话' }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="来源" width="75">
            <template #default="{ row }">
              <el-tag size="small" :type="sourceType(row)" effect="plain">{{ sourceLabel(row) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="title" label="事项" min-width="190" show-overflow-tooltip />
          <el-table-column prop="note" label="备注" min-width="210" show-overflow-tooltip />
          <el-table-column prop="status" label="状态" width="85">
            <template #default="{ row }">
              <el-tag size="small" :type="row.status === 'done' ? 'success' : 'warning'">
                {{ row.status === 'done' ? '已完成' : '待处理' }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="95">
            <template #default="{ row }">
              <el-button
                v-if="row.status !== 'done'"
                type="primary" link @click="completeEvent(row.id)"
              >标记完成</el-button>
              <span v-else class="muted">已完成</span>
            </template>
          </el-table-column>
          <template #empty><el-empty description="该关怀方式下暂无事项" /></template>
        </el-table>
      </el-tab-pane>

      <!-- 家访记录：内嵌家校台账，形成"家访 / 沟通 / 家长档案"一体台账 -->
      <el-tab-pane label="家访记录" name="visits">
        <div class="psych-view-bar">
          <div class="psych-view-switch" role="tablist" aria-label="家访台账视角">
            <button
              type="button"
              role="tab"
              :aria-selected="visitsView === 'visits'"
              :class="{ active: visitsView === 'visits' }"
              @click="visitsView = 'visits'"
            >家访记录</button>
            <button
              type="button"
              role="tab"
              :aria-selected="visitsView === 'guardians'"
              :class="{ active: visitsView === 'guardians' }"
              @click="visitsView = 'guardians'"
            >家校台账</button>
          </div>
          <span class="psych-view-hint">
            {{ visitsView === 'visits'
              ? '家访登记、AI 推荐与回访闭环；留痕自动同步学生成长档案'
              : '沟通台账与家长档案（原家校台账）' }}
          </span>
        </div>

        <div v-show="visitsView === 'visits'">
          <div class="toolbar">
            <el-button type="primary" @click="openVisit()">登记家访</el-button>
            <el-button :loading="studentsLoading" @click="openVisit(true)">AI 推荐家访对象</el-button>
            <el-button @click="exportCsv('visits')">导出 CSV</el-button>
            <span class="toolbar-hint">选择高危/中危学生 → AI 生成家访要点 → 登记家访 → 标记回访，形成干预闭环。</span>
          </div>
          <el-table v-loading="loading" :data="visits" stripe>
            <el-table-column prop="visit_date" label="日期" width="110" />
            <el-table-column prop="student_name" label="学生" width="110" />
            <el-table-column prop="method" label="方式" width="100">
              <template #default="{ row }">{{ visitMethodLabel(row.method) }}</template>
            </el-table-column>
            <el-table-column prop="content" label="内容" min-width="260" show-overflow-tooltip />
            <el-table-column prop="follow_up" label="后续计划" min-width="160" show-overflow-tooltip />
            <el-table-column label="回访" width="90">
              <template #default="{ row }">
                <el-tag size="small" :type="row.follow_up_status === 'done' ? 'success' : 'warning'">
                  {{ row.follow_up_status === 'done' ? '已回访' : '待回访' }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="105">
              <template #default="{ row }">
                <el-button
                  v-if="row.follow_up_status !== 'done'"
                  type="primary" link @click="markVisitDone(row)"
                >标记回访</el-button>
                <span v-else class="muted">已闭环</span>
              </template>
            </el-table-column>
            <template #empty><el-empty description="暂无家访记录" /></template>
          </el-table>
        </div>
        <div v-show="visitsView === 'guardians'">
          <GuardiansPage embedded />
        </div>
      </el-tab-pane>

      <!-- 跟进任务：请假/预警等业务自动生成待办，办结后写入学生成长档案 -->
      <el-tab-pane label="跟进任务" name="follow">
        <TasksPage embedded />
      </el-tab-pane>

      <!-- 表扬激励 -->
      <el-tab-pane label="表扬激励" name="praises">
        <div class="toolbar">
          <el-button type="primary" @click="openPraise()">AI 表扬建议</el-button>
          <el-button @click="exportCsv('praises')">导出 CSV</el-button>
          <span class="toolbar-hint">先选学生，AI 会结合风险、打卡与情绪给出表扬事由和称号；确认后发给学生并留痕。</span>
        </div>

        <div class="praise-stats">
          <div><span>累计表扬</span><b>{{ praises.length }}</b></div>
          <div><span>AI 建议</span><b>{{ aiPraiseCount }}</b></div>
          <div><span>徽章激励</span><b>{{ badgeCount }}</b></div>
          <div><span>覆盖学生</span><b>{{ praiseStudentCount }}</b></div>
        </div>

        <div v-if="praises.length" class="praise-wall">
          <article
            v-for="(row, i) in praises"
            :key="row.id"
            class="praise-card"
            :class="`tone-${i % 5}`"
          >
            <div class="praise-medal">{{ praiseEmoji(row.badge_name) }}</div>
            <div class="praise-body">
              <div class="praise-head">
                <b>{{ row.student_name || '学生' }}</b>
                <el-tag size="small" effect="light">{{ row.badge_name || '正向激励' }}</el-tag>
              </div>
              <p class="praise-reason">{{ row.reason }}</p>
              <div class="praise-meta">
                <span>{{ row.occurred_on }}</span>
                <span>{{ row.praise_type === 'badge' ? '徽章激励' : '口头表扬' }}</span>
                <span v-if="isAiPraise(row)" class="praise-ai">AI 建议</span>
              </div>
            </div>
          </article>
        </div>
        <el-empty v-else description="暂无表扬记录，试试 AI 表扬建议" />
      </el-tab-pane>

      <!-- 学生求助 -->
      <el-tab-pane label="学生求助" name="help">
        <div class="toolbar">
          <div class="help-filter">
            <button
              v-for="opt in helpFilterOptions"
              :key="opt.value"
              type="button"
              class="help-filter-item"
              :class="{ active: helpFilter === opt.value }"
              @click="helpFilter = opt.value"
            >{{ opt.label }}<em>{{ opt.count }}</em></button>
          </div>
          <el-button @click="exportCsv('help')">导出 CSV</el-button>
          <span class="toolbar-hint">轻度求助 AI 自动回复办结；中/重度转人工并留痕；高危同步进入危机预警。</span>
        </div>
        <el-table
          v-loading="loading"
          :data="filteredHelp"
          stripe
          :row-class-name="helpRowClass"
        >
          <el-table-column prop="created_at" label="时间" width="150">
            <template #default="{ row }">{{ fmtTime(row.created_at) }}</template>
          </el-table-column>
          <el-table-column prop="student_name" label="学生" width="95">
            <template #default="{ row }">{{ row.anonymous ? '匿名' : (row.student_name || '—') }}</template>
          </el-table-column>
          <el-table-column prop="category" label="类型" width="90">
            <template #default="{ row }">{{ helpCategoryLabel(row.category) }}</template>
          </el-table-column>
          <el-table-column label="求助内容" min-width="230">
            <template #default="{ row }">
              <div class="help-content">{{ row.content }}</div>
              <div v-if="row.ai_reason" class="help-ai-reason">AI 依据：{{ row.ai_reason }}</div>
            </template>
          </el-table-column>
          <el-table-column label="优先级" width="80">
            <template #default="{ row }">
              <el-tag size="small" :type="helpLevelType(row.ai_level)" effect="dark">
                {{ helpLevelLabel(row.ai_level) }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="处理方式" width="95">
            <template #default="{ row }">
              <span v-if="row.ai_handled" class="help-mode is-ai">AI 自动办结</span>
              <span v-else-if="row.ai_level" class="help-mode is-human">转人工</span>
              <span v-else class="muted">—</span>
            </template>
          </el-table-column>
          <el-table-column prop="status" label="状态" width="85">
            <template #default="{ row }">
              <el-tag size="small" :type="row.status === 'resolved' ? 'success' : row.status === 'processing' ? 'warning' : 'info'">
                {{ row.status === 'resolved' ? '已办结' : row.status === 'processing' ? '处理中' : '待受理' }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="135">
            <template #default="{ row }">
              <el-button
                v-if="!row.ai_level && row.status !== 'resolved'"
                type="primary" link :loading="helpAiLoading === row.id"
                @click="aiHandle(row)"
              >AI 分诊</el-button>
              <el-button
                v-if="row.status !== 'resolved'"
                type="primary" link @click="openReply(row)"
              >人工回复</el-button>
              <span v-else class="muted">已办结</span>
            </template>
          </el-table-column>
          <template #empty><el-empty description="暂无学生求助" /></template>
        </el-table>
      </el-tab-pane>
    </el-tabs>

    <!-- 新增关怀事项 -->
    <el-dialog v-model="createVisible" title="新增关怀事项" width="480px" append-to-body>
      <el-form label-width="80px">
        <el-form-item label="事项" required>
          <el-input v-model="createForm.title" maxlength="100" placeholder="例如：期中考试后学业关心" />
        </el-form-item>
        <el-form-item label="日期" required>
          <el-date-picker v-model="createForm.event_date" type="date" value-format="YYYY-MM-DD" style="width:100%" />
        </el-form-item>
        <el-form-item label="学生">
          <el-input v-model.number="createForm.student_id" type="number" placeholder="学生 id（可空）" />
        </el-form-item>
        <el-form-item label="关怀方式">
          <el-select
            v-model="createForm.care_method"
            filterable
            allow-create
            default-first-option
            style="width: 100%"
            placeholder="选择或输入关怀方式"
          >
            <el-option v-for="m in CARE_METHODS" :key="m" :label="m" :value="m" />
          </el-select>
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="createForm.note" type="textarea" :rows="3" maxlength="300" show-word-limit />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="createVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="saveEvent">保存</el-button>
      </template>
    </el-dialog>

    <!-- 家访登记 -->
    <el-dialog v-model="visitVisible" title="登记家访" width="620px" append-to-body destroy-on-close>
      <el-form label-width="88px">
        <el-form-item label="学生" required>
          <el-select
            v-model="visitForm.student_id"
            filterable
            clearable
            :loading="studentsLoading"
            placeholder="选择需要家访的学生"
            style="width: 100%"
            @change="onVisitStudentChange"
          >
            <el-option
              v-for="s in psychStudents"
              :key="s.student_id"
              :label="`${s.name} · ${s.class_name || '未分班'} · ${s.risk_label}`"
              :value="s.student_id"
            />
          </el-select>
        </el-form-item>
        <div v-if="visitAiLoading" class="ai-suggest-loading">AI 正在结合风险与预警生成家访建议…</div>
        <div v-else-if="visitSuggestion" class="ai-suggest">
          <div class="ai-suggest-head">
            <b>AI 家访建议</b>
            <el-tag size="small" :type="riskTagType(visitSuggestion.risk_level)" effect="dark">{{ visitSuggestion.risk_label }}</el-tag>
          </div>
          <p>{{ visitSuggestion.content }}</p>
          <div class="ai-basis">
            <span v-for="b in visitSuggestion.basis" :key="b">✓ {{ b }}</span>
          </div>
        </div>
        <el-form-item label="家访日期" required>
          <el-date-picker v-model="visitForm.visit_date" type="date" value-format="YYYY-MM-DD" style="width: 100%" />
        </el-form-item>
        <el-form-item label="家访方式">
          <el-select v-model="visitForm.method" style="width: 180px">
            <el-option label="电话" value="phone" />
            <el-option label="视频" value="video" />
            <el-option label="实地家访" value="home" />
            <el-option label="校内约谈家长" value="school" />
            <el-option label="其他" value="other" />
          </el-select>
        </el-form-item>
        <el-form-item label="家访内容" required>
          <el-input v-model="visitForm.content" type="textarea" :rows="4" maxlength="1000" show-word-limit placeholder="可先让 AI 生成，再按实际情况修改" />
        </el-form-item>
        <el-form-item label="后续计划">
          <el-input v-model="visitForm.follow_up" type="textarea" :rows="2" maxlength="500" show-word-limit placeholder="例如：1 周后回访情绪与学习状态" />
        </el-form-item>
        <el-form-item label="同步家长">
          <el-checkbox v-model="visitForm.sync_to_guardian">同步到家校沟通台账</el-checkbox>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="visitVisible = false">取消</el-button>
        <el-button type="primary" :loading="visitSaving" @click="saveVisit">保存家访</el-button>
      </template>
    </el-dialog>

    <!-- 表扬建议 -->
    <el-dialog v-model="praiseVisible" title="AI 表扬建议" width="600px" append-to-body destroy-on-close>
      <el-form label-width="82px">
        <el-form-item label="学生" required>
          <el-select
            v-model="praiseForm.student_id"
            filterable
            clearable
            :loading="studentsLoading"
            placeholder="选择要表扬的学生"
            style="width: 100%"
            @change="onPraiseStudentChange"
          >
            <el-option
              v-for="s in psychStudents"
              :key="s.student_id"
              :label="`${s.name} · ${s.class_name || '未分班'} · ${s.risk_label}`"
              :value="s.student_id"
            />
          </el-select>
        </el-form-item>
        <div v-if="praiseAiLoading" class="ai-suggest-loading">AI 正在结合风险、打卡与情绪生成表扬建议…</div>
        <div v-else-if="praiseSuggestion" class="ai-suggest">
          <div class="ai-suggest-head">
            <b>学生情况</b>
            <el-tag size="small" :type="riskTagType(praiseSuggestion.risk_level)" effect="dark">{{ praiseSuggestion.risk_label }}</el-tag>
          </div>
          <div class="praise-context">
            <span>近 7 天打卡 <b>{{ praiseSuggestion.checkin_7d }}</b> 次</span>
            <span>最近情绪 <b>{{ praiseSuggestion.last_emotion_label || '暂无' }}</b></span>
            <span v-if="praiseSuggestion.alert_summary">预警：{{ praiseSuggestion.alert_summary }}</span>
          </div>
          <div class="ai-basis">
            <span v-for="b in praiseSuggestion.basis" :key="b">✓ {{ b }}</span>
          </div>
          <p class="praise-message">{{ praiseSuggestion.message }}</p>
        </div>
        <el-form-item label="称号">
          <el-input v-model="praiseForm.badge_name" maxlength="50" placeholder="如：自律之星" />
        </el-form-item>
        <el-form-item label="表扬事由" required>
          <el-input v-model="praiseForm.reason" type="textarea" :rows="3" maxlength="300" show-word-limit />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="praiseVisible = false">取消</el-button>
        <el-button type="primary" :loading="praiseSaving" @click="savePraise">确认表扬</el-button>
      </template>
    </el-dialog>

    <!-- 人工回复求助 -->
    <el-dialog v-model="replyVisible" title="回复学生求助" width="500px" append-to-body>
      <p class="reply-tip">{{ currentHelp?.content }}</p>
      <el-input v-model="replyText" type="textarea" :rows="4" maxlength="500" show-word-limit placeholder="写下回复，学生会在通知中看到" />
      <template #footer>
        <el-button @click="replyVisible = false">取消</el-button>
        <el-button type="primary" :loading="replying" @click="submitReply">发送回复</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { useRoute } from 'vue-router'
import { use } from 'echarts/core'
import { CanvasRenderer } from 'echarts/renderers'
import { GraphChart } from 'echarts/charts'
import { TooltipComponent } from 'echarts/components'
import VChart from 'vue-echarts'
import {
  completeCareEvent, createCareEvent, getCareEvents, getCarePraises,
  getCareVisits, getHelpRequests, replyHelpRequest,
  type HelpRequestItem,
} from '@/api/adminService'
import { createHomeVisit, createPraise, updateHomeVisit, type CareRealtimeCareItem } from '@/api/careCenter'
import {
  aiHandleHelpRequest, careExportUrl, getPraiseSuggestion, getVisitSuggestion,
  suggestCareEvents, type PraiseSuggestion, type VisitSuggestion,
} from '@/api/careAi'
import { getPsychOverview, type PsychStudentRow } from '@/api/carePsychology'
import CareDashboard from './CareDashboard.vue'
import CareRealtimePanel from './components/CareRealtimePanel.vue'
import CarePsychologyPanel from './CarePsychologyPanel.vue'
import CrisisMonitorPage from './CrisisMonitorPage.vue'
import AcademicWarningPanel from './AcademicWarningPanel.vue'
import GuardiansPage from './GuardiansPage.vue'
import TasksPage from './TasksPage.vue'

use([CanvasRenderer, GraphChart, TooltipComponent])

type HelpFilter = 'all' | 'severe' | 'moderate' | 'mild' | 'none'
type PsychView = 'students' | 'alerts'
type VisitsView = 'visits' | 'guardians'

const CARE_TABS = ['psych', 'academic', 'events', 'visits', 'follow', 'praises', 'help']
const route = useRoute()

function resolveRouteView(value: unknown): { tab: string; view: PsychView } {
  if (value === 'crisis') return { tab: 'psych', view: 'alerts' }
  if (typeof value === 'string' && CARE_TABS.includes(value)) {
    return { tab: value, view: 'students' }
  }
  return { tab: 'psych', view: 'students' }
}

const initialView = resolveRouteView(route.query.tab)
const tab = ref(initialView.tab)
const psychView = ref<PsychView>(initialView.view)
const visitsView = ref<VisitsView>('visits')

watch(() => route.query.tab, (v) => {
  if (v === 'crisis') {
    tab.value = 'psych'
    psychView.value = 'alerts'
    return
  }
  if (typeof v === 'string' && CARE_TABS.includes(v)) {
    tab.value = v
    if (v === 'psych') psychView.value = 'students'
    return
  }
  if (v === undefined || v === null) {
    tab.value = 'psych'
    psychView.value = 'students'
  }
})

const psychRef = ref<InstanceType<typeof CarePsychologyPanel> | null>(null)
const crisisRef = ref<InstanceType<typeof CrisisMonitorPage> | null>(null)
const warningRef = ref<InstanceType<typeof AcademicWarningPanel> | null>(null)

/** 概览卡点击预警统计后，进入心理台账的预警流水视角 */
type CrisisFilter = 'all' | 'unresolved' | 'resolved'
const crisisFocus = reactive<{ filter: CrisisFilter; level: string; token: number }>({
  filter: 'all',
  level: '',
  token: 0,
})

function openCrisis(payload: { filter?: CrisisFilter; level?: string }) {
  crisisFocus.filter = payload.filter || 'all'
  crisisFocus.level = payload.level || ''
  crisisFocus.token += 1
  psychView.value = 'alerts'
  tab.value = 'psych'
}

/** 实时关怀雷达 → 一键发起关怀：直接建立一条关怀事项并刷新台账/概览 */
async function startRealtimeCare(item: CareRealtimeCareItem) {
  const now = new Date()
  const pad = (n: number) => String(n).padStart(2, '0')
  const eventDate = `${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())}`
  const titleMap: Record<string, string> = { alert: '预警跟进', mood: '情绪关怀', inactive: '主动联系' }
  try {
    await createCareEvent({
      title: `实时关怀 · ${titleMap[item.source] || '关怀'} · ${item.student_name}`,
      event_date: eventDate,
      event_type: 'other',
      care_method: item.source === 'alert' ? '心理疏导' : '谈心谈话',
      student_id: item.student_id || null,
      note: `${item.reason}（来源：实时关怀雷达 · ${item.student_name}）`,
    })
    ElMessage.success(`已为 ${item.student_name} 发起关怀事项，可在「关怀事项」中跟进`)
    await refreshAll()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '发起关怀失败')
  }
}

/** 概览阶段卡 → 对应页签 / 视角 */
function openTab(name: string) {
  if (name === 'psych') {
    psychView.value = 'students'
    tab.value = 'psych'
    return
  }
  tab.value = name
}

/** 预警流水里完成处置后，同步概览与学生台账 */
function onAlertChanged() {
  refreshDashboard()
  void psychRef.value?.refresh()
}

/** 学生台账里完成干预/闭环后，同步预警流水与概览 */
function onPsychChanged() {
  refreshDashboard()
  void crisisRef.value?.refresh()
}

const loading = ref(false)
const dashboardRef = ref<InstanceType<typeof CareDashboard> | null>(null)
const events = ref<Record<string, any>[]>([])
const visits = ref<Record<string, any>[]>([])
const praises = ref<Record<string, any>[]>([])
const helpRequests = ref<HelpRequestItem[]>([])

const createVisible = ref(false)
const saving = ref(false)
const createForm = reactive({
  title: '',
  event_date: '',
  student_id: undefined as number | undefined,
  care_method: '谈心谈话',
  note: '',
})
const aiEventLoading = ref(false)
const careMethodFilter = ref('all')

const CARE_METHODS = [
  '谈心谈话', '学业帮扶', '生活帮扶', '心理疏导', '家校沟通',
  '朋辈互助', '资源链接', '生日关怀', 'AI 关怀', '危机转介',
]
const METHOD_COLORS: Record<string, string> = {
  谈心谈话: '#4d6bfe', 学业帮扶: '#2563eb', 生活帮扶: '#16a34a', 心理疏导: '#7c3aed',
  家校沟通: '#f59e0b', 朋辈互助: '#06b6d4', 资源链接: '#0ea5e9', 生日关怀: '#ec4899',
  'AI 关怀': '#8b5cf6', 危机转介: '#dc2626',
}
const METHOD_PALETTE = ['#4d6bfe', '#16a34a', '#f59e0b', '#7c3aed', '#0ea5e9', '#ec4899', '#dc2626']

function methodColor(method: string) {
  if (METHOD_COLORS[method]) return METHOD_COLORS[method]
  let hash = 0
  for (let i = 0; i < method.length; i += 1) hash = (hash * 31 + method.charCodeAt(i)) % 997
  return METHOD_PALETTE[hash % METHOD_PALETTE.length]
}

const methodGraphOption = computed<any>(() => {
  const counts = new Map<string, number>()
  events.value.forEach((e) => {
    const method = e.care_method || '谈心谈话'
    counts.set(method, (counts.get(method) || 0) + 1)
  })
  if (!counts.size) return null

  const nodes: any[] = [{
    id: 'care-root',
    method: '',
    name: `关怀事项\n${events.value.length}`,
    symbolSize: 54,
    itemStyle: { color: '#4d6bfe', shadowBlur: 16, shadowColor: 'rgba(77,107,254,.35)' },
    label: { show: true, color: '#fff', fontSize: 11, fontWeight: 600, lineHeight: 14 },
  }]
  const links: any[] = []
  counts.forEach((count, method) => {
    const id = `method-${method}`
    nodes.push({
      id,
      method,
      name: `${method}\n${count} 次`,
      symbolSize: Math.min(24 + count * 5, 50),
      itemStyle: { color: methodColor(method) },
      value: `${count} 条关怀事项`,
      label: { show: true, fontSize: 10, color: '#475569', position: 'bottom', distance: 4, lineHeight: 13 },
    })
    links.push({
      source: 'care-root',
      target: id,
      value: count,
      label: { show: true, formatter: `${count}`, color: '#94a3b8', fontSize: 9 },
    })
  })

  return {
    animationDurationUpdate: 600,
    tooltip: {
      formatter: (params: any) => {
        if (params.dataType === 'edge') return `关联 ${params.data.value} 条`
        const name = String(params.data.name || '').replace('\n', ' ')
        const value = params.data.value ? `\n${params.data.value}` : ''
        return `${name}${value}`
      },
    },
    series: [{
      type: 'graph',
      layout: 'force',
      roam: true,
      draggable: true,
      force: { repulsion: 240, edgeLength: [70, 120], gravity: 0.08 },
      data: nodes,
      links,
      lineStyle: { color: '#cbd5e1', width: 1.1, curveness: 0.08 },
      emphasis: { focus: 'adjacency', lineStyle: { width: 2, color: '#94a3b8' } },
      labelLayout: { hideOverlap: true },
    }],
  }
})

function onMethodGraphClick(params: any) {
  const data = params?.data
  if (!data) return
  if (data.id === 'care-root') {
    careMethodFilter.value = 'all'
  } else if (data.method) {
    careMethodFilter.value = data.method
  }
}

const filteredEvents = computed(() =>
  careMethodFilter.value === 'all'
    ? events.value
    : events.value.filter((e) => (e.care_method || '谈心谈话') === careMethodFilter.value),
)

const psychStudents = ref<PsychStudentRow[]>([])
const studentsLoading = ref(false)

const visitVisible = ref(false)
const visitSaving = ref(false)
const visitAiLoading = ref(false)
const visitSuggestion = ref<VisitSuggestion | null>(null)
const visitForm = reactive({
  student_id: undefined as number | undefined,
  visit_date: todayLocal(),
  method: 'phone',
  content: '',
  follow_up: '',
  sync_to_guardian: false,
})

const praiseVisible = ref(false)
const praiseSaving = ref(false)
const praiseAiLoading = ref(false)
const praiseSuggestion = ref<PraiseSuggestion | null>(null)
const praiseForm = reactive({
  student_id: undefined as number | undefined,
  badge_name: '',
  reason: '',
})

const replyVisible = ref(false)
const replying = ref(false)
const currentHelp = ref<HelpRequestItem | null>(null)
const replyText = ref('')
const helpAiLoading = ref<number | null>(null)
const helpFilter = ref<HelpFilter>('all')

const helpCounts = computed(() => ({
  all: helpRequests.value.length,
  severe: helpRequests.value.filter((r) => r.ai_level === 'severe').length,
  moderate: helpRequests.value.filter((r) => r.ai_level === 'moderate').length,
  mild: helpRequests.value.filter((r) => r.ai_level === 'mild').length,
  none: helpRequests.value.filter((r) => !r.ai_level).length,
}))
const helpFilterOptions = computed(() => [
  { label: '全部', value: 'all' as const, count: helpCounts.value.all },
  { label: '高危', value: 'severe' as const, count: helpCounts.value.severe },
  { label: '中危', value: 'moderate' as const, count: helpCounts.value.moderate },
  { label: '轻度', value: 'mild' as const, count: helpCounts.value.mild },
  { label: '未分诊', value: 'none' as const, count: helpCounts.value.none },
])
const filteredHelp = computed(() => {
  if (helpFilter.value === 'all') return helpRequests.value
  if (helpFilter.value === 'none') return helpRequests.value.filter((r) => !r.ai_level)
  return helpRequests.value.filter((r) => r.ai_level === helpFilter.value)
})

const aiPraiseCount = computed(() =>
  praises.value.filter((r) => String(r.reason || '').startsWith('【AI 建议】')).length,
)
const badgeCount = computed(() => praises.value.filter((r) => r.praise_type === 'badge').length)
const praiseStudentCount = computed(() => new Set(praises.value.map((r) => r.student_id)).size)

function isAiPraise(row: Record<string, any>) {
  return String(row.reason || '').startsWith('【AI 建议】')
}
function praiseEmoji(badge?: string) {
  return {
    自律之星: '🏅',
    积极心态星: '🌟',
    韧性成长星: '💪',
    稳步成长星: '🌱',
  }[badge || ''] || '🎖️'
}

function fmtTime(v?: string) {
  if (!v) return '—'
  const d = new Date(v)
  return Number.isNaN(d.getTime()) ? v : d.toLocaleString('zh-CN', { hour12: false })
}
function todayLocal() {
  const d = new Date()
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
}
function sourceLabel(row: Record<string, any>) {
  const title = String(row.title || '')
  if (title.startsWith('AI ')) return 'AI'
  if (row.auto_generated) return '系统'
  return '人工'
}
function sourceType(row: Record<string, any>): 'primary' | 'info' | 'success' {
  return sourceLabel(row) === 'AI' ? 'primary' : sourceLabel(row) === '系统' ? 'info' : 'success'
}
function visitMethodLabel(method: string) {
  return { home: '实地家访', phone: '电话', video: '视频', school: '校内约谈家长', other: '其他' }[method] || method
}
function riskTagType(level: string): 'danger' | 'warning' | 'primary' | 'success' | 'info' {
  return level === 'severe' ? 'danger' : level === 'moderate' ? 'warning' : level === 'mild' ? 'primary' : 'success'
}
function helpLevelLabel(level?: string | null) {
  return level === 'severe' ? '高危' : level === 'moderate' ? '中危' : level === 'mild' ? '轻度' : '未分诊'
}
function helpLevelType(level?: string | null): 'danger' | 'warning' | 'success' | 'info' {
  return level === 'severe' ? 'danger' : level === 'moderate' ? 'warning' : level === 'mild' ? 'success' : 'info'
}
function helpCategoryLabel(category?: string) {
  return { academic: '学业', life: '生活', mental: '心理', relation: '关系', other: '其他' }[category || ''] || category || '其他'
}
function helpRowClass({ row }: { row: HelpRequestItem }) {
  return row.ai_level === 'severe' ? 'help-row-severe' : ''
}

async function loadTab() {
  if (tab.value === 'psych') return
  loading.value = true
  try {
    if (tab.value === 'academic') {
      await warningRef.value?.refresh()
      return
    }
    if (tab.value === 'events') events.value = await getCareEvents()
    else if (tab.value === 'visits') visits.value = await getCareVisits()
    else if (tab.value === 'praises') praises.value = await getCarePraises()
    else helpRequests.value = await getHelpRequests()
  } catch {
    ElMessage.error('数据加载失败')
  } finally {
    loading.value = false
  }
}

function refreshDashboard() {
  void dashboardRef.value?.refresh()
}

async function refreshAll() {
  loading.value = true
  try {
    await dashboardRef.value?.refresh()
    if (tab.value === 'psych') {
      if (psychView.value === 'alerts') await crisisRef.value?.refresh()
      else await psychRef.value?.refresh()
    } else {
      await loadTab()
    }
  } finally {
    loading.value = false
  }
}

function exportCsv(kind: 'events' | 'visits' | 'praises' | 'help' | 'psychology') {
  window.open(careExportUrl(kind), '_blank')
}

async function loadStudents() {
  if (psychStudents.value.length) return
  studentsLoading.value = true
  try {
    const data = await getPsychOverview()
    psychStudents.value = data.students
  } catch {
    ElMessage.error('学生列表加载失败')
  } finally {
    studentsLoading.value = false
  }
}

async function generateAiEvents() {
  aiEventLoading.value = true
  try {
    const res = await suggestCareEvents(5)
    ElMessage.success(
      res.created
        ? `已生成 ${res.created} 条 AI 关怀建议`
        : '暂无新的高危/中危学生需要生成建议',
    )
    await loadTab()
    refreshDashboard()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '生成失败')
  } finally {
    aiEventLoading.value = false
  }
}

function openCreate() {
  createForm.title = ''
  createForm.event_date = todayLocal()
  createForm.student_id = undefined
  createForm.care_method = '谈心谈话'
  createForm.note = ''
  createVisible.value = true
}

async function saveEvent() {
  if (!createForm.title.trim()) return ElMessage.warning('请填写事项标题')
  if (!createForm.event_date) return ElMessage.warning('请选择日期')
  saving.value = true
  try {
    await createCareEvent({
      title: createForm.title.trim(),
      event_date: createForm.event_date,
      event_type: 'other',
      care_method: createForm.care_method || null,
      student_id: createForm.student_id || null,
      note: createForm.note || null,
    })
    ElMessage.success('已新增关怀事项')
    createVisible.value = false
    await refreshAll()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '保存失败')
  } finally {
    saving.value = false
  }
}

async function completeEvent(id: number) {
  try {
    await completeCareEvent(id)
    ElMessage.success('已标记完成')
    await refreshAll()
  } catch {
    ElMessage.error('操作失败')
  }
}

// ===== 家访 =====
async function openVisit(recommend = false) {
  visitSuggestion.value = null
  Object.assign(visitForm, {
    student_id: undefined,
    visit_date: todayLocal(),
    method: 'phone',
    content: '',
    follow_up: '',
    sync_to_guardian: false,
  })
  visitVisible.value = true
  await loadStudents()
  if (recommend && psychStudents.value.length) {
    const candidate = psychStudents.value.find((s) => s.risk_level === 'severe')
      || psychStudents.value.find((s) => s.risk_level === 'moderate')
      || psychStudents.value[0]
    visitForm.student_id = candidate.student_id
    await onVisitStudentChange(candidate.student_id)
  }
}

async function openVisitForStudent(student: { student_id: number }) {
  await openVisit(false)
  visitForm.student_id = student.student_id
  await onVisitStudentChange(student.student_id)
}

async function onVisitStudentChange(studentId?: number) {
  if (!studentId) {
    visitSuggestion.value = null
    return
  }
  visitAiLoading.value = true
  try {
    const s = await getVisitSuggestion(studentId)
    visitSuggestion.value = s
    visitForm.method = s.method
    visitForm.content = `【AI 建议】${s.content}`
    visitForm.follow_up = s.follow_up
  } catch {
    ElMessage.error('AI 家访建议生成失败')
  } finally {
    visitAiLoading.value = false
  }
}

async function saveVisit() {
  if (!visitForm.student_id) return ElMessage.warning('请选择学生')
  if (!visitForm.content.trim()) return ElMessage.warning('请填写家访内容')
  visitSaving.value = true
  try {
    await createHomeVisit({
      student_id: visitForm.student_id,
      visit_date: visitForm.visit_date,
      method: visitForm.method as any,
      content: visitForm.content.trim(),
      follow_up: visitForm.follow_up.trim() || null,
      sync_to_guardian: visitForm.sync_to_guardian,
    })
    ElMessage.success('家访记录已保存')
    visitVisible.value = false
    await refreshAll()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '保存失败')
  } finally {
    visitSaving.value = false
  }
}

async function markVisitDone(row: Record<string, any>) {
  try {
    await updateHomeVisit(row.id, { follow_up_status: 'done' })
    ElMessage.success('已标记回访')
    await refreshAll()
  } catch {
    ElMessage.error('操作失败')
  }
}

// ===== 表扬 =====
async function openPraise(recommend = true) {
  praiseSuggestion.value = null
  Object.assign(praiseForm, { student_id: undefined, badge_name: '', reason: '' })
  praiseVisible.value = true
  await loadStudents()
  if (recommend && psychStudents.value.length) {
    const candidate = psychStudents.value.find((s) => s.checkin_7d > 0)
      || psychStudents.value.find((s) => s.last_emotion === 'happy' || s.last_emotion === 'positive')
      || psychStudents.value[0]
    praiseForm.student_id = candidate.student_id
    await onPraiseStudentChange(candidate.student_id)
  }
}

async function onPraiseStudentChange(studentId?: number) {
  if (!studentId) {
    praiseSuggestion.value = null
    return
  }
  praiseAiLoading.value = true
  try {
    const s = await getPraiseSuggestion(studentId)
    praiseSuggestion.value = s
    praiseForm.badge_name = s.badge_name
    praiseForm.reason = s.reason
  } catch {
    ElMessage.error('AI 表扬建议生成失败')
  } finally {
    praiseAiLoading.value = false
  }
}

async function savePraise() {
  if (!praiseForm.student_id) return ElMessage.warning('请选择学生')
  if (!praiseForm.reason.trim()) return ElMessage.warning('请填写表扬事由')
  praiseSaving.value = true
  try {
    const reason = praiseSuggestion.value && !praiseForm.reason.startsWith('【AI 建议】')
      ? `【AI 建议】${praiseForm.reason.trim()}`
      : praiseForm.reason.trim()
    await createPraise({
      student_id: praiseForm.student_id,
      praise_type: 'badge',
      badge_name: praiseForm.badge_name.trim() || null,
      reason,
      occurred_on: todayLocal(),
    })
    ElMessage.success('表扬已发送并留痕')
    praiseVisible.value = false
    await refreshAll()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '保存失败')
  } finally {
    praiseSaving.value = false
  }
}

// ===== 求助 =====
async function aiHandle(row: HelpRequestItem) {
  helpAiLoading.value = row.id
  try {
    const res = await aiHandleHelpRequest(row.id)
    const updated = (res as any).request
    if (updated) {
      const idx = helpRequests.value.findIndex((r) => r.id === row.id)
      if (idx >= 0) helpRequests.value[idx] = { ...helpRequests.value[idx], ...updated }
    }
    if (res.required_human) {
      ElMessage.warning(`已分诊为${helpLevelLabel(res.ai_level)}，已转人工并留痕`)
    } else {
      ElMessage.success('AI 已自动回复并办结')
    }
    refreshDashboard()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || 'AI 处理失败')
  } finally {
    helpAiLoading.value = null
  }
}

function openReply(row: HelpRequestItem) {
  currentHelp.value = row
  replyText.value = row.reply || ''
  replyVisible.value = true
}

async function submitReply() {
  if (!currentHelp.value || !replyText.value.trim()) return ElMessage.warning('请填写回复内容')
  replying.value = true
  try {
    const updated: any = await replyHelpRequest(currentHelp.value.id, { reply: replyText.value.trim(), status: 'resolved' })
    if (updated) {
      const idx = helpRequests.value.findIndex((r) => r.id === currentHelp.value?.id)
      if (idx >= 0) helpRequests.value[idx] = { ...helpRequests.value[idx], ...updated }
    }
    ElMessage.success('回复已发送')
    replyVisible.value = false
    refreshDashboard()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '发送失败')
  } finally {
    replying.value = false
  }
}

onMounted(loadTab)
</script>

<style scoped>
.admin-service-page { padding: 20px 24px; }
.page-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 16px; }
.page-head h1 { margin: 0 0 4px; font-size: 22px; color: #111318; }
.page-head p { margin: 0; color: #6b7280; font-size: 13px; }
.psych-view-bar {
  display: flex;
  align-items: center;
  gap: 12px;
  margin: 2px 0 12px;
  flex-wrap: wrap;
}
.psych-view-switch {
  display: inline-flex;
  padding: 3px;
  border-radius: 999px;
  background: #f1f5f9;
}
.psych-view-switch button {
  padding: 5px 14px;
  border: 0;
  border-radius: 999px;
  background: transparent;
  color: #64748b;
  font-family: inherit;
  font-size: 12px;
  cursor: pointer;
  transition: background 0.15s ease, color 0.15s ease, box-shadow 0.15s ease;
}
.psych-view-switch button:hover { color: #2563eb; }
.psych-view-switch button.active {
  background: #fff;
  color: #111318;
  font-weight: 600;
  box-shadow: 0 1px 3px rgba(15, 23, 42, 0.08);
}
.psych-view-hint { color: #9aa0a6; font-size: 11px; }
.toolbar { display: flex; align-items: center; gap: 8px; margin-bottom: 10px; flex-wrap: wrap; }
.toolbar-hint { color: #9aa0a6; font-size: 11px; line-height: 1.5; }
.method-graph {
  margin-bottom: 12px;
  padding: 10px 12px 4px;
  border: 1px solid #eef2f7;
  border-radius: 12px;
  background: #fbfcfe;
}
.method-graph-head { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.method-graph-head b { color: #111318; font-size: 13px; }
.method-graph-head span { color: #9aa0a6; font-size: 11px; }
.method-graph-head .el-tag { margin-left: auto; }
.muted { color: #9ca3af; font-size: 12px; }
.reply-tip { background: #f7f8fa; border-radius: 8px; padding: 12px; color: #374151; white-space: pre-wrap; }

.help-filter { display: inline-flex; align-items: center; gap: 2px; padding: 3px; background: #f2f5f9; border: 1px solid #e8edf5; border-radius: 10px; }
.help-filter-item {
  border: 0; background: transparent; color: #64748b; font-family: inherit;
  font-size: 12.5px; font-weight: 500; padding: 6px 10px; border-radius: 8px; cursor: pointer;
}
.help-filter-item em { margin-left: 4px; font-style: normal; font-size: 10.5px; color: #9aa0a6; }
.help-filter-item.active { color: #2563eb; background: #fff; font-weight: 600; box-shadow: 0 1px 3px rgba(15,23,42,.1); }
.help-filter-item.active em { color: #2563eb; }
.help-content { color: #374151; font-size: 12px; line-height: 1.55; }
.help-ai-reason { color: #9aa0a6; font-size: 10.5px; margin-top: 2px; }
.help-mode { font-size: 11.5px; }
.help-mode.is-ai { color: #16a34a; }
.help-mode.is-human { color: #d97706; }
:deep(.help-row-severe td) { background: #fff7f7 !important; }

/* 表扬荣誉墙 */
.praise-stats { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 10px; margin-bottom: 14px; }
.praise-stats > div {
  display: flex; flex-direction: column; gap: 2px; padding: 12px 14px;
  border: 1px solid #eef2f7; border-radius: 12px; background: #fff;
}
.praise-stats span { color: #7b8498; font-size: 11.5px; }
.praise-stats b { color: #111318; font-size: 22px; line-height: 1.15; }
.praise-wall { display: grid; grid-template-columns: repeat(auto-fill, minmax(300px, 1fr)); gap: 12px; }
.praise-card {
  position: relative; display: flex; gap: 12px; padding: 16px;
  border: 1px solid #eef2f7; border-radius: 14px; background: #fff; overflow: hidden;
  transition: transform .15s ease, box-shadow .15s ease;
}
.praise-card:hover { transform: translateY(-2px); box-shadow: 0 10px 26px rgba(15, 23, 42, .08); }
.praise-card::after {
  content: ''; position: absolute; right: -34px; top: -34px; width: 120px; height: 120px;
  border-radius: 50%; opacity: .16; pointer-events: none;
}
.praise-card.tone-0::after { background: radial-gradient(circle, #f59e0b, transparent 70%); }
.praise-card.tone-1::after { background: radial-gradient(circle, #2563eb, transparent 70%); }
.praise-card.tone-2::after { background: radial-gradient(circle, #16a34a, transparent 70%); }
.praise-card.tone-3::after { background: radial-gradient(circle, #7c3aed, transparent 70%); }
.praise-card.tone-4::after { background: radial-gradient(circle, #dc2626, transparent 70%); }
.praise-medal { flex-shrink: 0; font-size: 38px; line-height: 1; position: relative; z-index: 1; }
.praise-body { flex: 1; min-width: 0; position: relative; z-index: 1; }
.praise-head { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; margin-bottom: 6px; }
.praise-head b { color: #111318; font-size: 14px; }
.praise-reason { margin: 0 0 10px; color: #475569; font-size: 12.5px; line-height: 1.7; }
.praise-meta { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; color: #9aa0a6; font-size: 10.5px; }
.praise-ai { padding: 1px 7px; border-radius: 999px; background: #eff6ff; color: #2563eb; }

.ai-suggest { margin: 0 0 12px; padding: 11px 13px; border: 1px solid #dbeafe; border-radius: 10px; background: #f6f9ff; }
.ai-suggest-head { display: flex; align-items: center; gap: 8px; margin-bottom: 6px; }
.ai-suggest-head b { color: #111318; font-size: 12.5px; }
.ai-suggest p { margin: 0; color: #475569; font-size: 12px; line-height: 1.7; }
.ai-basis { display: flex; flex-wrap: wrap; gap: 5px; margin-top: 7px; }
.ai-basis span { padding: 2px 7px; border-radius: 999px; background: #ecfdf3; color: #15803d; font-size: 10.5px; }
.ai-suggest-loading { margin-bottom: 12px; color: #6b7280; font-size: 12px; }
.praise-context { display: flex; flex-wrap: wrap; gap: 10px; color: #6b7280; font-size: 11.5px; }
.praise-context b { color: #111318; }
.praise-message { margin-top: 8px; padding: 8px 10px; border-radius: 8px; background: #fff; color: #475569; font-size: 12px; line-height: 1.7; }
</style>