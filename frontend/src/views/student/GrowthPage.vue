<template>
  <div class="growth-page"
    @touchstart.passive="pull.onStart"
    @touchmove="pull.onMove"
    @touchend="pull.onEnd"
    @touchcancel="pull.onCancel"
  >
    <SubPageHeader title="成长档案" fallback="/student" />
    <!-- 移动端下拉刷新：吉祥物指示器（与学业中心 / 工作台共用同一模块） -->
    <PullRefreshIndicator :indicator-style="pull.indicatorStyle" :active="pull.active" />
    <div class="score-header">
      <div class="score-ring">
        <svg viewBox="0 0 120 120" class="score-svg">
          <circle cx="60" cy="60" r="52" fill="none" stroke="#f0f2f5" stroke-width="8" />
          <circle cx="60" cy="60" r="52" fill="none" stroke="url(#scoreGrad)" stroke-width="8"
            :stroke-dasharray="circleLen" :stroke-dashoffset="circleOffset" stroke-linecap="round"
            transform="rotate(-90, 60, 60)" />
          <defs><linearGradient id="scoreGrad" x1="0" y1="0" x2="1" y2="1">
            <stop offset="0%" stop-color="#409eff" /><stop offset="100%" stop-color="#67c23a" />
          </linearGradient></defs>
        </svg>
        <div class="score-center">
          <div class="score-value">{{ profile?.total_score ?? '--' }}</div>
          <div class="score-label">综合评分</div>
        </div>
      </div>
      <div class="score-stats">
        <div class="stat-item" v-for="s in statsCards" :key="s.label">
          <span class="stat-num">{{ s.value }}</span>
          <span class="stat-label">{{ s.label }}</span>
        </div>
      </div>
    </div>

    <!-- 综合能力画像 -->
    <div class="analytics-card">
      <div class="analytics-head">
        <span class="head-bar"></span>
        <span class="head-title">综合能力画像</span>
        <span class="head-sub">多维能力评分与成长类型构成</span>
      </div>
      <div class="analytics-body duo">
        <div class="panel panel-radar">
          <div class="panel-title"><el-icon><DataAnalysis /></el-icon>综合能力雷达</div>
          <v-chart :option="radarOption" class="chart radar-chart" autoresize />
        </div>
        <div class="panel-divider"></div>
        <div class="panel panel-bar">
          <div class="panel-title"><el-icon><Histogram /></el-icon>成长类型分布</div>
          <v-chart :option="barOption" class="chart bar-chart" autoresize />
        </div>
      </div>
    </div>

    <!-- 成长历程 -->
    <div class="analytics-card">
      <div class="analytics-head">
        <span class="head-bar"></span>
        <span class="head-title">成长历程</span>
        <span class="head-sub">月度成长趋势与学期绩点轨迹</span>
      </div>
      <div class="analytics-body duo">
        <div class="panel">
          <div class="panel-title"><el-icon><TrendCharts /></el-icon>成长趋势</div>
          <v-chart :option="lineOption" class="chart line-chart" autoresize />
        </div>
        <div class="panel-divider"></div>
        <div class="panel">
          <div class="panel-title"><el-icon><DataLine /></el-icon>学习绩点轨迹</div>
          <v-chart :option="gpaOption" class="chart line-chart" autoresize />
        </div>
      </div>
    </div>

    <!-- 技能与兴趣 -->
    <div class="analytics-card">
      <div class="analytics-head">
        <span class="head-bar"></span>
        <span class="head-title">技能与兴趣</span>
        <span class="head-sub">点击预设标签即可切换，或自定义添加</span>
        <el-button size="small" type="primary" plain class="head-save" @click="saveSkills">保存</el-button>
      </div>
      <div class="analytics-body">
        <!-- 已选标签 -->
        <div class="cloud-block">
          <div class="cloud-title">已选标签</div>
          <div class="tag-cloud">
            <el-tag v-for="s in localSkills" :key="'s-' + s" closable type="primary"
              @close="removeSkill(s)" class="skill-tag">{{ s }}</el-tag>
            <el-tag v-for="s in localInterests" :key="'i-' + s" closable type="success"
              @close="removeInterest(s)" class="skill-tag">{{ s }}</el-tag>
            <span v-if="!localSkills.length && !localInterests.length" class="cloud-empty">暂无已选标签，点击下方预设或自定义添加</span>
          </div>
        </div>
        <!-- 预设标签 -->
        <div class="preset-block">
          <div class="preset-row">
            <span class="preset-label">技能</span>
            <div class="preset-tags">
              <el-tag v-for="p in skillPresets" :key="p"
                :type="localSkills.includes(p) ? 'primary' : 'info'"
                :effect="localSkills.includes(p) ? 'dark' : 'plain'"
                class="preset-tag" @click="toggleSkill(p)">
                {{ p }}
              </el-tag>
            </div>
          </div>
          <div class="preset-row">
            <span class="preset-label">兴趣</span>
            <div class="preset-tags">
              <el-tag v-for="p in interestPresets" :key="p"
                :type="localInterests.includes(p) ? 'success' : 'info'"
                :effect="localInterests.includes(p) ? 'dark' : 'plain'"
                class="preset-tag" @click="toggleInterest(p)">
                {{ p }}
              </el-tag>
            </div>
          </div>
        </div>
        <!-- 自定义添加 -->
        <div class="tag-input-row">
          <el-radio-group v-model="customType" size="small">
            <el-radio-button value="skill">技能</el-radio-button>
            <el-radio-button value="interest">兴趣</el-radio-button>
          </el-radio-group>
          <el-input v-model="newTag" placeholder="自定义标签" size="small" @keyup.enter="addCustomTag" />
          <el-button size="small" type="primary" @click="addCustomTag">添加</el-button>
        </div>
      </div>
    </div>

    <div class="records-section">
      <div class="section-header clickable" @click="recordsExpanded = !recordsExpanded">
        <span class="header-left">
          <el-icon class="collapse-icon" :class="{ collapsed: !recordsExpanded }"><ArrowRight /></el-icon>
          <el-icon style="margin-right:6px"><Collection /></el-icon>
          成长记录
          <el-tag v-if="records.length" size="small" type="info" effect="plain" style="margin-left:8px">{{ records.length }}</el-tag>
        </span>
        <el-button type="primary" size="small" @click.stop="openDialog">添加记录</el-button>
      </div>
      <Transition name="collapse">
        <div v-show="recordsExpanded">
          <div v-if="records.length" class="records-list">
        <div v-for="r in records" :key="r.id" class="record-card">
          <div class="record-left">
            <div class="record-dot" :style="{ background: dotColor(r.type) }"></div>
            <div class="record-line"></div>
          </div>
          <div class="record-body">
            <div class="record-top">
              <el-tag :type="typeTagType(r.type)" size="small" effect="dark" round>{{ typeLabel(r.type) }}</el-tag>
              <span class="record-date">{{ formatDate(r.date) }}</span>
            </div>
            <div class="record-title">{{ r.title }}</div>
            <div class="record-meta" v-if="r.description">{{ r.description }}</div>
            <div class="record-details" v-if="r.type === 'honor' && r.honor_level">
              <el-tag size="small" hit effect="plain">{{ r.honor_level }}</el-tag>
            </div>
            <div class="record-details" v-else-if="r.type === 'competition'">
              <span v-if="r.organizer" class="detail-item">主办方: {{ r.organizer }}</span>
              <span v-if="r.competition_level" class="detail-item">等级: {{ r.competition_level }}</span>
            </div>
            <div class="record-details" v-else-if="r.type === 'practice' && r.practice_type">
              <span class="detail-item">{{ r.practice_type }}</span>
            </div>
            <div class="record-details" v-else-if="r.type === 'paper'">
              <span v-if="r.paper_name" class="detail-item">{{ r.paper_name }}</span>
              <span v-if="r.paper_type" class="detail-item">[{{ r.paper_type }}]</span>
            </div>
            <div class="record-details" v-else-if="r.type === 'achievement'">
              <span v-if="r.achievement_name" class="detail-item">{{ r.achievement_name }}</span>
              <span v-if="r.achievement_type" class="detail-item">[{{ r.achievement_type }}]</span>
            </div>
            <div class="record-more">
              <el-button size="small" text type="primary" @click="viewRecord(r)">查看详情</el-button>
            </div>
          </div>
        </div>
      </div>
      <el-empty v-else description="暂无成长记录" />
        </div>
      </Transition>
    </div>

    <!-- 计划洞察 -->
    <div class="projects-section">
      <div class="section-header">
        <span class="header-left">
          <el-icon style="margin-right:6px"><Calendar /></el-icon>
          计划洞察
        </span>
        <el-button type="primary" size="small" plain @click="goPlan">去管理计划</el-button>
      </div>
      <div v-if="planInsights" class="plan-insight">
        <div class="insight-stats">
          <div class="insight-stat">
            <div class="insight-num">{{ planInsights.completed_plans }}</div>
            <div class="insight-label">完成计划</div>
          </div>
          <div class="insight-stat">
            <div class="insight-num">{{ planInsights.active_plans }}</div>
            <div class="insight-label">进行中</div>
          </div>
          <div class="insight-stat" :class="{ 'num-warn': planInsights.expired_plans > 0 }">
            <div class="insight-num">{{ planInsights.expired_plans }}</div>
            <div class="insight-label">已逾期</div>
          </div>
          <div class="insight-stat">
            <div class="insight-num">{{ planInsights.task_done }}/{{ planInsights.task_total }}</div>
            <div class="insight-label">任务完成</div>
          </div>
          <div class="insight-stat">
            <div class="insight-num">{{ planInsights.checkin_total }}</div>
            <div class="insight-label">累计打卡</div>
          </div>
          <div class="insight-stat">
            <div class="insight-num">{{ planInsights.minutes_total }}</div>
            <div class="insight-label">学习分钟</div>
          </div>
        </div>
        <div v-if="planInsights.risk && planInsights.risk.length" class="insight-risks">
          <div v-for="(r, i) in planInsights.risk" :key="i" class="risk-item">
            <el-icon :size="14" style="color:#e6a23c;flex-shrink:0"><WarningFilled /></el-icon>
            <span class="risk-text">{{ r }}</span>
          </div>
        </div>
        <div v-else-if="planInsights.total_plans > 0" class="insight-ok">暂无风险，学习节奏良好</div>
      </div>
    </div>

    <!-- 成长记录详情（重内容：移动端=全屏子页 / 桌面端=弹窗） -->
    <ResponsivePopup v-model="recordDetailVisible" title="成长记录详情" width="560px" class="growth-dialog">
      <div v-if="viewingRecord" class="project-detail">
        <div class="detail-head">
          <el-tag :type="typeTagType(viewingRecord.type)" size="small" effect="dark" round>{{ typeLabel(viewingRecord.type) }}</el-tag>
          <div class="project-info">
            <div class="project-name">{{ viewingRecord.title }}</div>
            <div class="project-date">{{ formatDate(viewingRecord.date) }}</div>
          </div>
        </div>
        <el-descriptions :column="1" border class="detail-descriptions">
          <el-descriptions-item label="记录类型">{{ typeLabel(viewingRecord.type) }}</el-descriptions-item>
          <el-descriptions-item label="发生日期">{{ formatDate(viewingRecord.date) }}</el-descriptions-item>
          <el-descriptions-item v-if="viewingRecord.description" label="描述">{{ viewingRecord.description }}</el-descriptions-item>

          <el-descriptions-item v-if="viewingRecord.type === 'honor' && viewingRecord.honor_level" label="荣誉等级">{{ viewingRecord.honor_level }}</el-descriptions-item>

          <el-descriptions-item v-if="viewingRecord.type === 'competition' && viewingRecord.organizer" label="主办方">{{ viewingRecord.organizer }}</el-descriptions-item>
          <el-descriptions-item v-if="viewingRecord.type === 'competition' && viewingRecord.competition_level" label="竞赛等级">{{ viewingRecord.competition_level }}</el-descriptions-item>

          <el-descriptions-item v-if="viewingRecord.type === 'practice' && viewingRecord.practice_type" label="实践类型">{{ viewingRecord.practice_type }}</el-descriptions-item>
          <el-descriptions-item v-if="viewingRecord.type === 'practice' && viewingRecord.practice_certificate" label="荣誉证明">{{ viewingRecord.practice_certificate }}</el-descriptions-item>

          <el-descriptions-item v-if="viewingRecord.type === 'paper' && viewingRecord.paper_name" label="论文题目">{{ viewingRecord.paper_name }}</el-descriptions-item>
          <el-descriptions-item v-if="viewingRecord.type === 'paper' && viewingRecord.paper_type" label="期刊类型">{{ viewingRecord.paper_type }}</el-descriptions-item>
          <el-descriptions-item v-if="viewingRecord.type === 'paper' && viewingRecord.first_author" label="第一作者">{{ viewingRecord.first_author }}</el-descriptions-item>
          <el-descriptions-item v-if="viewingRecord.type === 'paper' && viewingRecord.second_author" label="第二作者">{{ viewingRecord.second_author }}</el-descriptions-item>
          <el-descriptions-item v-if="viewingRecord.type === 'paper' && viewingRecord.third_author" label="第三作者">{{ viewingRecord.third_author }}</el-descriptions-item>

          <el-descriptions-item v-if="viewingRecord.type === 'achievement' && viewingRecord.achievement_type" label="成果类型">{{ viewingRecord.achievement_type }}</el-descriptions-item>
          <el-descriptions-item v-if="viewingRecord.type === 'achievement' && viewingRecord.achievement_name" label="成果名称">{{ viewingRecord.achievement_name }}</el-descriptions-item>

          <el-descriptions-item label="证明材料">
            <el-link v-if="viewingRecord.attachment_url" type="primary" :href="viewingRecord.attachment_url" target="_blank" :icon="Link">查看附件</el-link>
            <span v-else class="detail-empty">无</span>
          </el-descriptions-item>
        </el-descriptions>
      </div>
      <template #footer>
        <el-button @click="recordDetailVisible = false">关闭</el-button>
      </template>
    </ResponsivePopup>

    <!-- 添加成长记录（多字段表单：移动端=全屏子页） -->
    <ResponsivePopup v-model="dialogVisible" :title="'添加成长记录 — ' + typeLabel(form.type)" width="600px" class="growth-dialog">
      <el-form ref="growthFormRef" :model="form" label-width="100px" :rules="growthRules">
        <el-row :gutter="20">
          <el-col :span="12">
            <el-form-item label="类型" prop="type">
              <el-select v-model="form.type" placeholder="请选择记录类型" @change="onTypeChange">
                <el-option label="荣誉" value="honor" />
                <el-option label="竞赛" value="competition" />
                <el-option label="实践" value="practice" />
                <el-option label="论文" value="paper" />
                <el-option label="成果" value="achievement" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="日期" prop="date">
              <el-date-picker v-model="form.date" type="date" value-format="YYYY-MM-DD" style="width:100%" placeholder="请选择发生日期" />
            </el-form-item>
          </el-col>
        </el-row>

        <template v-if="form.type === 'honor'">
          <el-form-item label="荣誉等级" prop="honor_level">
            <el-select v-model="form.honor_level" placeholder="请选择荣誉等级" style="width:100%">
              <el-option label="校级" value="校级" />
              <el-option label="省级" value="省级" />
              <el-option label="国家级" value="国家级" />
              <el-option label="国际级" value="国际级" />
            </el-select>
          </el-form-item>
          <el-form-item label="荣誉名称" prop="title">
            <el-input v-model="form.title" placeholder="例如：国家奖学金" />
          </el-form-item>
          <el-form-item label="荣誉描述">
            <el-input v-model="form.description" type="textarea" :rows="2" placeholder="颁发单位、获奖时间等" />
          </el-form-item>
          <el-form-item label="证明材料">
            <UploadBtn v-model="form.attachment_url" />
          </el-form-item>
        </template>

        <template v-if="form.type === 'competition'">
          <el-form-item label="竞赛名称" prop="title">
            <el-input v-model="form.title" placeholder="例如：ACM-ICPC国际大学生程序设计竞赛" />
          </el-form-item>
          <el-form-item label="主办方">
            <el-input v-model="form.organizer" placeholder="例如：ACM/ICPC组委会" />
          </el-form-item>
          <el-form-item label="竞赛等级" prop="competition_level">
            <el-select v-model="form.competition_level" placeholder="请选择竞赛等级" style="width:100%">
              <el-option label="校级" value="校级" />
              <el-option label="省级" value="省级" />
              <el-option label="国家级" value="国家级" />
              <el-option label="国际级" value="国际级" />
            </el-select>
          </el-form-item>
          <el-form-item label="获奖情况">
            <el-input v-model="form.description" type="textarea" :rows="2" placeholder="金奖/银奖/铜奖/一等奖等" />
          </el-form-item>
          <el-form-item label="证明材料">
            <UploadBtn v-model="form.attachment_url" />
          </el-form-item>
        </template>

        <template v-if="form.type === 'practice'">
          <el-form-item label="实践类型" prop="practice_type">
            <el-select v-model="form.practice_type" placeholder="请选择实践类型" style="width:100%">
              <el-option label="社会志愿活动" value="社会志愿活动" />
              <el-option label="三下乡" value="三下乡" />
              <el-option label="支教" value="支教" />
              <el-option label="西部计划" value="西部计划" />
              <el-option label="筑梦扬帆计划" value="筑梦扬帆计划" />
              <el-option label="其他社会实践" value="其他社会实践" />
            </el-select>
          </el-form-item>
          <el-form-item label="实践名称" prop="title">
            <el-input v-model="form.title" placeholder="例如：暑期三下乡支教活动" />
          </el-form-item>
          <el-form-item label="实践描述">
            <el-input v-model="form.description" type="textarea" :rows="2" placeholder="实践内容、服务时长等" />
          </el-form-item>
          <el-form-item label="荣誉证明">
            <el-input v-model="form.practice_certificate" type="textarea" :rows="2" placeholder="优秀志愿者证书/表彰文件等" />
          </el-form-item>
          <el-form-item label="证明材料">
            <UploadBtn v-model="form.attachment_url" />
          </el-form-item>
        </template>

        <template v-if="form.type === 'paper'">
          <el-form-item label="论文题目" prop="paper_name">
            <el-input v-model="form.paper_name" placeholder="论文完整标题" />
          </el-form-item>
          <el-form-item label="期刊类型" prop="paper_type">
            <el-select v-model="form.paper_type" placeholder="请选择期刊类型" style="width:100%">
              <el-option label="普刊" value="普刊" />
              <el-option label="核心期刊" value="核心期刊" />
              <el-option label="SCI" value="SCI" />
              <el-option label="EI" value="EI" />
              <el-option label="顶刊" value="顶刊" />
              <el-option label="会议论文" value="会议论文" />
            </el-select>
          </el-form-item>
          <el-form-item label="第一作者">
            <el-input v-model="form.first_author" placeholder="姓名，如：张三" />
          </el-form-item>
          <el-row :gutter="20">
            <el-col :span="12">
              <el-form-item label="第二作者">
                <el-input v-model="form.second_author" placeholder="姓名" />
              </el-form-item>
            </el-col>
            <el-col :span="12">
              <el-form-item label="第三作者">
                <el-input v-model="form.third_author" placeholder="姓名" />
              </el-form-item>
            </el-col>
          </el-row>
          <el-form-item label="备注">
            <el-input v-model="form.description" type="textarea" :rows="2" placeholder="发表时间、期刊名称等" />
          </el-form-item>
          <el-form-item label="证明材料">
            <UploadBtn v-model="form.attachment_url" />
          </el-form-item>
        </template>

        <template v-if="form.type === 'achievement'">
          <el-form-item label="成果类型" prop="achievement_type">
            <el-select v-model="form.achievement_type" placeholder="请选择成果类型" style="width:100%">
              <el-option label="发明专利" value="发明专利" />
              <el-option label="实用新型专利" value="实用新型专利" />
              <el-option label="外观设计专利" value="外观设计专利" />
              <el-option label="软件著作权" value="软件著作权" />
              <el-option label="作品著作权" value="作品著作权" />
            </el-select>
          </el-form-item>
          <el-form-item label="成果名称" prop="achievement_name">
            <el-input v-model="form.achievement_name" placeholder="专利/软著名称" />
          </el-form-item>
          <el-form-item label="成果标题">
            <el-input v-model="form.title" placeholder="简短标题" />
          </el-form-item>
          <el-form-item label="成果描述">
            <el-input v-model="form.description" type="textarea" :rows="2" placeholder="授权号、申请日等信息" />
          </el-form-item>
          <el-form-item label="证明材料">
            <UploadBtn v-model="form.attachment_url" />
          </el-form-item>
        </template>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" @click="handleAdd">确认添加</el-button>
      </template>
    </ResponsivePopup>
  </div>
</template>

<script setup lang="ts">
import { ref, computed, onMounted } from 'vue'
// v6.1 弹窗减负：详情与表单走全屏子页承接
import ResponsivePopup from '@/components/common/ResponsivePopup.vue'
import { useRouter } from 'vue-router'
import SubPageHeader from '@/components/common/SubPageHeader.vue'
import PullRefreshIndicator from '@/components/common/PullRefreshIndicator.vue'
import { usePullRefresh } from '@/composables/usePullRefresh'
import { useResponsive } from '@/composables/useResponsive'
import { DataAnalysis, Histogram, TrendCharts, DataLine, Collection, Link, ArrowRight, Calendar, WarningFilled } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import VChart from 'vue-echarts'
import { use } from 'echarts/core'
import { RadarChart, BarChart, LineChart } from 'echarts/charts'
import { GridComponent, RadarComponent, TooltipComponent, LegendComponent } from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'
import { getGrowthRecords, createGrowthRecord, getGrowthProfile, updateSkills } from '@/api/growth'
import { getPlanInsights } from '@/api/plan'
import type { GrowthProfile } from '@/api/growth'
import type { GrowthRecord } from '@/types'
import UploadBtn from '@/components/upload/UploadBtn.vue'

use([RadarChart, BarChart, LineChart, GridComponent, RadarComponent, TooltipComponent, LegendComponent, CanvasRenderer])

// 预设选项
const skillPresets = ['编程开发', 'UI/UX设计', '数据分析', '人工智能', '项目管理', '产品设计', '视频剪辑', '摄影', '写作', '翻译', '演讲', '团队协作', '领导力']
const interestPresets = ['音乐', '运动', '阅读', '游戏', '旅行', '美食', '电影', '摄影', '绘画', '舞蹈', '编程', '创业', '公益']

// 个人档案
const profile = ref<GrowthProfile | null>(null)
const records = ref<GrowthRecord[]>([])
const recordsExpanded = ref(false)
const dialogVisible = ref(false)
const form = ref<Record<string, any>>({ type: 'honor', title: '', description: '', date: '' })
const growthFormRef = ref()

const growthRules = computed(() => {
  const base: Record<string, any> = {
    type: [{ required: true, message: '请选择记录类型', trigger: 'change' }],
    date: [{ required: true, message: '请选择日期', trigger: 'change' }],
  }
  const t = form.value.type
  if (t === 'honor') {
    base.honor_level = [{ required: true, message: '请选择荣誉等级', trigger: 'change' }]
    base.title = [{ required: true, message: '请输入荣誉名称', trigger: 'blur' }]
  } else if (t === 'competition') {
    base.title = [{ required: true, message: '请输入竞赛名称', trigger: 'blur' }]
    base.competition_level = [{ required: true, message: '请选择竞赛等级', trigger: 'change' }]
  } else if (t === 'practice') {
    base.practice_type = [{ required: true, message: '请选择实践类型', trigger: 'change' }]
    base.title = [{ required: true, message: '请输入实践名称', trigger: 'blur' }]
  } else if (t === 'paper') {
    base.paper_name = [{ required: true, message: '请输入论文题目', trigger: 'blur' }]
    base.paper_type = [{ required: true, message: '请选择期刊类型', trigger: 'change' }]
  } else if (t === 'achievement') {
    base.achievement_type = [{ required: true, message: '请选择成果类型', trigger: 'change' }]
    base.achievement_name = [{ required: true, message: '请输入成果名称', trigger: 'blur' }]
  }
  return base
})

// 技能编辑
const localSkills = ref<string[]>([])
const localInterests = ref<string[]>([])
const newTag = ref('')
const customType = ref<'skill' | 'interest'>('skill')

function toggleSkill(s: string) {
  const idx = localSkills.value.indexOf(s)
  if (idx >= 0) localSkills.value.splice(idx, 1)
  else localSkills.value.push(s)
}

function removeSkill(s: string) {
  localSkills.value = localSkills.value.filter(x => x !== s)
}

function toggleInterest(s: string) {
  const idx = localInterests.value.indexOf(s)
  if (idx >= 0) localInterests.value.splice(idx, 1)
  else localInterests.value.push(s)
}

function removeInterest(s: string) {
  localInterests.value = localInterests.value.filter(x => x !== s)
}

function addCustomTag() {
  const s = newTag.value.trim()
  if (!s) return
  if (customType.value === 'skill') {
    if (!localSkills.value.includes(s)) localSkills.value.push(s)
  } else {
    if (!localInterests.value.includes(s)) localInterests.value.push(s)
  }
  newTag.value = ''
}

async function saveSkills() {
  try {
    await updateSkills({ skills: localSkills.value, interests: localInterests.value })
    ElMessage.success('技能/兴趣已保存')
    profile.value = await getGrowthProfile()
  } catch { ElMessage.error('保存失败') }
}

const recordDetailVisible = ref(false)
const viewingRecord = ref<GrowthRecord | null>(null)

function viewRecord(r: GrowthRecord) {
  viewingRecord.value = r
  recordDetailVisible.value = true
}

// 成长记录表单
function typeLabel(t: string) {
  const labels: Record<string, string> = { honor: '荣誉', competition: '竞赛', practice: '实践', paper: '论文', achievement: '成果', care: '关怀留痕' }
  return labels[t] || t
}

function typeTagType(t: string) {
  const types: Record<string, string> = { honor: 'warning', competition: 'primary', practice: 'success', paper: 'danger', achievement: 'info' }
  return types[t] || 'default'
}

function dotColor(t: string) {
  const colors: Record<string, string> = { honor: '#e6a23c', competition: '#409eff', practice: '#67c23a', paper: '#f56c6c', achievement: '#909399' }
  return colors[t] || '#bbb'
}

function formatDate(d: string) {
  if (!d) return ''
  return d.slice(0, 10)
}

// ---------- 计划洞察 ----------
const router = useRouter()
const planInsights = ref<any>(null)
async function loadPlanInsights() {
  try { planInsights.value = await getPlanInsights() } catch { planInsights.value = null }
}
function goPlan() {
  router.push('/student/plan')
}

function onTypeChange() {
  form.value.title = ''
  form.value.description = ''
  form.value.honor_level = ''
  form.value.organizer = ''
  form.value.competition_level = ''
  form.value.practice_type = ''
  form.value.practice_certificate = ''
  form.value.paper_type = ''
  form.value.paper_name = ''
  form.value.first_author = ''
  form.value.second_author = ''
  form.value.third_author = ''
  form.value.achievement_type = ''
  form.value.achievement_name = ''
}

function openDialog() {
  onTypeChange()
  dialogVisible.value = true
}

const circleLen = 2 * Math.PI * 52

const circleOffset = computed(() => {
  if (!profile.value) return circleLen
  return circleLen - (circleLen * Math.min(100, profile.value.total_score) / 100)
})

const statsCards = computed(() => [
  { label: '成长记录', value: profile.value?.total_records ?? 0 },
  { label: '技能数量', value: profile.value?.total_skills ?? 0 },
  { label: '荣誉', value: profile.value?.stats_by_type.find(s => s.name === '荣誉')?.value ?? 0 },
  { label: '竞赛', value: profile.value?.stats_by_type.find(s => s.name === '竞赛')?.value ?? 0 },
  { label: '实践', value: profile.value?.stats_by_type.find(s => s.name === '实践')?.value ?? 0 },
  { label: '论文', value: profile.value?.stats_by_type.find(s => s.name === '论文')?.value ?? 0 },
  { label: '成果', value: profile.value?.stats_by_type.find(s => s.name === '成果')?.value ?? 0 },
])

const radarOption = computed(() => ({
  radar: {
    indicator: (profile.value?.radar ?? []).map(d => ({ name: d.name, max: 100 })),
    shape: 'circle',
    center: ['50%', '50%'],
    radius: '65%',
    axisName: { color: '#333', fontSize: 12 },
    splitArea: { areaStyle: { color: ['rgba(64,158,255,.03)', 'rgba(64,158,255,.06)'] } },
  },
  series: [{
    type: 'radar',
    data: [{ value: profile.value?.radar.map(d => d.value) ?? [0, 0, 0, 0, 0] }],
    areaStyle: { color: 'rgba(64,158,255,.2)' },
    lineStyle: { color: '#409eff', width: 2 },
    itemStyle: { color: '#409eff' },
    animationDuration: 2000,
    animationEasing: 'cubicOut' as const,
    animationDelay: function(idx: number) {
      return idx * 100;
    }
  }],
  animationDuration: 2000,
  animationEasing: 'cubicOut' as const,
}))

const barOption = computed(() => ({
  tooltip: { trigger: 'axis' },
  grid: { left: 55, right: 20, top: 20, bottom: 40 },
  xAxis: {
    type: 'category',
    data: (profile.value?.stats_by_type ?? []).map(s => s.name),
    name: '成长类型',
    nameLocation: 'center',
    nameGap: 25,
    axisLabel: { color: '#666' },
  },
  yAxis: { type: 'value', name: '数量', nameLocation: 'center', nameGap: 35, minInterval: 1, axisLabel: { color: '#666' }, splitLine: { lineStyle: { color: '#f0f0f0' } } },
  series: [{
    type: 'bar',
    data: (profile.value?.stats_by_type ?? []).map(s => s.value),
    barWidth: '40%',
    itemStyle: {
      borderRadius: [6, 6, 0, 0],
      color: { type: 'linear', x: 0, y: 0, x2: 0, y2: 1, colorStops: [{ offset: 0, color: '#409eff' }, { offset: 1, color: '#67c23a' }] },
    },
    animationDuration: 1500,
    animationEasing: 'elasticOut' as const,
    animationDelay: function(idx: number) {
      return idx * 200;
    }
  }],
  animationDuration: 1500,
  animationEasing: 'cubicOut' as const,
}))

const lineOption = computed(() => {
  const trend = profile.value?.monthly_trend ?? []
  const months = [...new Set(trend.map(t => t.month))].sort()
  const types = [...new Set(trend.map(t => t.type))]
  const colors: Record<string, string> = { honor: '#e6a23c', competition: '#409eff', practice: '#67c23a', paper: '#f56c6c', achievement: '#909399' }
  const typeLabels: Record<string, string> = { honor: '荣誉', competition: '竞赛', practice: '实践', paper: '论文', achievement: '成果', care: '关怀留痕' }

  return {
    tooltip: { trigger: 'axis' },
    legend: { data: types.map(t => typeLabels[t] || t), bottom: 0 },
    grid: { left: 55, right: 20, top: 20, bottom: 65 },
    xAxis: { type: 'category', data: months, name: '月份', nameLocation: 'center', nameGap: 25, axisLabel: { color: '#666' } },
    yAxis: { type: 'value', name: '记录数', nameLocation: 'center', nameGap: 35, minInterval: 1, axisLabel: { color: '#666' }, splitLine: { lineStyle: { color: '#f0f0f0' } } },
    series: types.map(t => ({
      name: typeLabels[t] || t,
      type: 'line',
      smooth: true,
      data: months.map(m => trend.find(item => item.month === m && item.type === t)?.count ?? 0),
      itemStyle: { color: colors[t] || '#909399' },
      areaStyle: { color: { type: 'linear', x: 0, y: 0, x2: 0, y2: 1, colorStops: [{ offset: 0, color: (colors[t] || '#909399') + '40' }, { offset: 1, color: (colors[t] || '#909399') + '05' }] } },
      animationDuration: 2000,
      animationEasing: 'cubicOut' as const,
      animationDelay: function(idx: number) {
        return idx * 100;
      }
    })),
    animationDuration: 2000,
    animationEasing: 'cubicOut' as const,
  }
})

const gpaOption = computed(() => {
  const data = profile.value?.gpa_trend ?? []
  if (!data.length) return {}
  const semLabels = data.map(d => d.semester.replace('2023-2024-1', '23-24 上').replace('2023-2024-2', '23-24 下').replace('2024-2025-1', '24-25 上').replace('2024-2025-2', '24-25 下'))
  const values = data.map(d => d.gpa)
  const minGpa = Math.max(0, Math.floor(Math.min(...values) * 10) / 10 - 0.3)
  return {
    tooltip: { trigger: 'axis', formatter: (p: any) => `${p[0].axisValue}<br/>平均绩点: ${p[0].value}` },
    grid: { left: 55, right: 60, top: 30, bottom: 40 },
    xAxis: { type: 'category', data: semLabels, name: '学期', nameLocation: 'center', nameGap: 25, axisLabel: { color: '#666', fontSize: 13 } },
    yAxis: { type: 'value', min: minGpa, max: 4.0, name: '绩点', nameLocation: 'center', nameGap: 35, axisLabel: { color: '#666' }, splitLine: { lineStyle: { color: '#f0f0f0' } } },
    series: [{
      type: 'line', data: values, smooth: true,
      symbol: 'circle', symbolSize: 10,
      lineStyle: { color: '#e6a23c', width: 3 },
      itemStyle: { color: '#e6a23c' },
      areaStyle: { color: { type: 'linear', x: 0, y: 0, x2: 0, y2: 1, colorStops: [{ offset: 0, color: '#e6a23c40' }, { offset: 1, color: '#e6a23c05' }] } },
      markLine: { data: [{ yAxis: 3.5, label: { formatter: '优秀线 3.5', color: '#67c23a' } }, { yAxis: 2.5, label: { formatter: '警戒线 2.5', color: '#f56c6c' } }], silent: true, lineStyle: { type: 'dashed' } },
      animationDuration: 2000,
      animationEasing: 'cubicOut' as const,
      animationDelay: function(idx: number) {
        return idx * 200;
      }
    }],
    animationDuration: 2000,
    animationEasing: 'cubicOut' as const,
  }
})

onMounted(async () => {
  try {
    const p = await getGrowthProfile()
    profile.value = p
    localSkills.value = [...(p.skills || [])]
    localInterests.value = [...(p.interests || [])]
  } catch { /* ignore */ }
  records.value = await getGrowthRecords() as any
  loadPlanInsights()
})

/** 下拉刷新：重拉画像 / 技能 / 成长记录 / 计划洞察，失败静默不弹提示 */
async function refreshAll() {
  try {
    const p = await getGrowthProfile()
    profile.value = p
    localSkills.value = [...(p.skills || [])]
    localInterests.value = [...(p.interests || [])]
  } catch { /* 静默 */ }
  try { records.value = await getGrowthRecords() as any } catch { /* 静默 */ }
  await loadPlanInsights()
}

// 下拉刷新（移动端）：桌面端不响应手势
const { isMobile } = useResponsive()
const pull = usePullRefresh(refreshAll, { enabled: () => isMobile.value })

async function handleAdd() {
  if (growthFormRef.value) {
    try { await growthFormRef.value.validate() } catch { return }
  }
  const payload: Record<string, any> = {}
  for (const k of Object.keys(form.value)) {
    if (form.value[k] !== '' && form.value[k] !== undefined) {
      payload[k] = form.value[k]
    }
  }
  // 论文/成果类型必填的"标题"字段来自各自的名称字段，回填给 title
  if (!payload.title && payload.paper_name) payload.title = payload.paper_name
  if (!payload.title && payload.achievement_name) payload.title = payload.achievement_name
  try {
    await createGrowthRecord(payload as any)
    ElMessage.success('添加成功')
    dialogVisible.value = false
    records.value = await getGrowthRecords() as any
    profile.value = await getGrowthProfile() as any
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '添加失败')
  }
}
</script>

<style scoped>
.growth-page {
  max-width: 1600px;
  margin: 0 auto;
  padding: 4px clamp(20px, 2.5vw, 56px) 24px;
  height: 100%;
  overflow-y: auto;
  box-sizing: border-box;
  scrollbar-width: none;
  -ms-overflow-style: none;
  /* 下拉刷新接管顶部下拉手势，需屏蔽浏览器原生下拉刷新 */
  overscroll-behavior-y: contain;
}

/* 移动端：整屏覆盖子页（与资讯搜索/详情子页同一形式）——
   滑入/滑出时连顶栏与底部导航一起盖住，返回走页面顶部的 SubPageHeader。
   z-index 1500：盖过顶栏(100)/底部导航(1000)，低于 Element Plus 弹层基准(2000+)，
   页内的下拉等弹出层不受影响。 */
@media (max-width: 767px) {
  .growth-page {
    position: fixed;
    inset: 0;
    z-index: 1500;
    max-width: none;
  }
  .growth-page > .tui-appbar {
    position: sticky;
    top: 0;
    z-index: 5;
  }
}
.growth-page::-webkit-scrollbar { display: none; }

/* 动画工具类 (fadeInUp/scaleIn/pulse 等) 已统一在全局 styles/animations.css 中定义，此处直接引用 */
.score-header {
  display: flex; align-items: center; gap: 36px;
  padding: 20px 28px; margin-bottom: 20px;
  background: var(--gradient-card);
  border-radius: 16px; border: 1px solid var(--border-color);
  animation: fadeInUp 0.35s ease-out;
}
.score-ring { 
  position: relative; 
  width: 110px; 
  height: 110px; 
  flex-shrink: 0;
  animation: scaleIn 0.8s ease-out;
}
.score-svg { 
  width: 110px; 
  height: 110px;
  display: block;
}
.score-center {
  position: absolute;
  top: 0;
  left: 0;
  width: 100%;
  height: 100%;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
}
.score-value {
  font-size: 28px;
  font-weight: 700;
  color: var(--accent-blue);
  animation: pulse 2s ease-in-out infinite;
  line-height: 1;
}
.score-label {
  font-size: 11px;
  color: var(--text-muted);
  margin-top: 4px;
}
.score-stats { display: flex; gap: 28px; flex: 1; flex-wrap: wrap; }
.stat-item { 
  display: flex; 
  flex-direction: column; 
  align-items: center; 
  min-width: 56px;
  opacity: 0;
  transform: translateY(20px);
  animation: fadeInUp 0.3s ease-out forwards;
}
.stat-item:nth-child(1) { animation-delay: 0.05s; }
.stat-item:nth-child(2) { animation-delay: 0.1s; }
.stat-item:nth-child(3) { animation-delay: 0.15s; }
.stat-item:nth-child(4) { animation-delay: 0.2s; }
.stat-item:nth-child(5) { animation-delay: 0.25s; }
.stat-item:nth-child(6) { animation-delay: 0.3s; }
.stat-item:nth-child(7) { animation-delay: 0.35s; }
.stat-num {
  font-size: 26px;
  font-weight: 700;
  color: var(--text-primary);
  transition: all 0.15s ease;
}
.stat-item:hover .stat-num {
  transform: scale(1.1);
  color: var(--accent-blue);
}
.stat-label { font-size: 11px; color: var(--text-muted); margin-top: 2px; }

/* ===== Analytics Sections ===== */
.analytics-card {
  background: var(--bg-card);
  border-radius: 18px;
  border: 1px solid var(--border-color);
  box-shadow: var(--shadow-md);
  margin-bottom: 16px;
  overflow: hidden;
  opacity: 0;
  transform: translateY(20px);
  animation: fadeInUp 0.35s ease-out forwards;
}
.analytics-card:nth-child(1) { animation-delay: 0.1s; }
.analytics-card:nth-child(2) { animation-delay: 0.15s; }
.analytics-card:nth-child(3) { animation-delay: 0.2s; }
.analytics-head {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 14px 20px;
  border-bottom: 1px solid var(--border-light);
  background: linear-gradient(180deg, var(--hover-bg) 0%, rgba(64,158,255,0) 100%);
}
.head-bar {
  width: 4px;
  height: 16px;
  border-radius: 2px;
  flex-shrink: 0;
  background: linear-gradient(180deg, var(--accent-blue) 0%, var(--accent-green) 100%);
}
.head-title { font-size: 15px; font-weight: 700; color: var(--text-primary); line-height: 1; }
.head-sub {
  font-size: 12px;
  color: var(--text-muted);
  line-height: 1;
  margin-left: 2px;
}
.head-save { margin-left: auto; }
.analytics-body { padding: 18px 20px 20px; }
.analytics-body.duo { display: flex; align-items: stretch; }
.panel { flex: 1; min-width: 0; }
.panel-radar { flex: 5; }
.panel-bar { flex: 7; }
.panel-divider {
  width: 1px;
  margin: 2px 22px;
  background: var(--border-light);
  flex-shrink: 0;
}
.panel-title {
  display: flex; align-items: center; gap: 6px;
  font-size: 12px; font-weight: 600;
  color: var(--text-secondary);
  line-height: 1;
  margin-bottom: 12px;
}
.panel-title .el-icon {
  color: var(--accent-blue);
  font-size: 14px;
  width: 14px;
  height: 14px;
  flex-shrink: 0;
}
.chart { 
  width: 100%; 
  height: 250px;
  animation: scaleIn 0.8s ease-out;
  animation-delay: 0.4s;
  animation-fill-mode: both;
}
.radar-chart { height: 280px; }
.line-chart { height: 230px; }

/* ===== Tags (Skills + Interests) ===== */
.cloud-block { margin-bottom: 16px; }
.cloud-title {
  font-size: 12px; font-weight: 600; color: var(--text-secondary);
  margin-bottom: 8px;
}
.tag-cloud { display: flex; flex-wrap: wrap; gap: 8px; min-height: 30px; }
.cloud-empty {
  font-size: 12px; color: var(--text-placeholder);
  line-height: 24px;
}
.skill-tag { 
  font-size: 12px; 
  padding: 3px 12px; 
  border-radius: 16px;
  transition: all 0.2s ease;
}
.skill-tag:hover {
  transform: translateY(-2px);
  box-shadow: 0 4px 8px rgba(0,0,0,0.1);
}
.preset-block {
  display: flex; flex-direction: column; gap: 10px;
  padding: 14px 16px;
  margin-bottom: 16px;
  border-radius: 12px;
  background: var(--hover-bg);
  border: 1px solid var(--border-light);
}
.preset-row { display: flex; align-items: flex-start; gap: 12px; }
.preset-label {
  flex-shrink: 0;
  font-size: 12px; font-weight: 600;
  color: var(--text-muted);
  line-height: 24px;
  width: 32px;
}
.preset-tags { display: flex; flex-wrap: wrap; gap: 6px; flex: 1; }
.preset-tag { 
  cursor: pointer; 
  font-size: 12px;
  transition: all 0.2s ease;
}
.preset-tag:hover {
  transform: scale(1.05);
}
.preset-tag:active {
  transform: scale(0.95);
}
.tag-input-row { display: flex; gap: 8px; align-items: center; }
.tag-input-row .el-input { flex: 1; }

/* ===== Section ===== */
.section-header {
  display: flex; justify-content: space-between; align-items: center;
  margin-bottom: 16px; font-size: 15px; font-weight: 600; color: var(--text-primary);
}
.section-header.clickable {
  cursor: pointer;
  padding: 10px 16px;
  border-radius: 12px;
  background: var(--bg-card);
  border: 1px solid var(--border-color);
  transition: all 0.2s ease;
  margin-bottom: 12px;
}
.section-header.clickable:hover {
  background: var(--hover-bg, #f5f7fa);
  border-color: var(--accent-blue, #409eff);
}
.header-left {
  display: flex;
  align-items: center;
  gap: 2px;
}
.collapse-icon {
  transition: transform 0.15s ease;
  font-size: 14px;
  margin-right: 4px;
}
.collapse-icon.collapsed {
  transform: rotate(0deg);
}
.collapse-icon:not(.collapsed) {
  transform: rotate(90deg);
}

/* Collapse transition */
.collapse-enter-active, .collapse-leave-active {
  transition: all 0.2s ease;
  overflow: hidden;
}
.collapse-enter-from, .collapse-leave-to {
  opacity: 0;
  max-height: 0;
  transform: translateY(-8px);
}
.collapse-enter-to, .collapse-leave-from {
  opacity: 1;
  max-height: 2000px;
  transform: translateY(0);
}

/* ===== Records (Timeline Style) ===== */
.records-section { margin-bottom: 24px; }
.records-list { display: flex; flex-direction: column; gap: 0; position: relative; }
.record-card {
  display: flex; gap: 16px; padding: 14px 18px;
  background: var(--bg-card); border-radius: 12px; margin-bottom: 8px;
  border: 1px solid var(--border-color); box-shadow: var(--shadow-sm);
  transition: all 0.2s cubic-bezier(0.34, 1.56, 0.64, 1);
  opacity: 0;
  transform: translateY(20px);
  animation: fadeInUp 0.35s ease-out forwards;
}
.record-card:nth-child(1) { animation-delay: 0.05s; }
.record-card:nth-child(2) { animation-delay: 0.1s; }
.record-card:nth-child(3) { animation-delay: 0.15s; }
.record-card:nth-child(4) { animation-delay: 0.2s; }
.record-card:nth-child(5) { animation-delay: 0.25s; }
.record-card:hover { 
  transform: translateY(-4px); 
  box-shadow: 0 8px 24px rgba(0,0,0,0.12);
}
.record-left {
  display: flex; flex-direction: column; align-items: center;
  width: 12px; flex-shrink: 0; padding-top: 6px;
}
.record-dot { 
  width: 10px; 
  height: 10px; 
  border-radius: 50%; 
  flex-shrink: 0;
  transition: all 0.15s ease;
}
.record-card:hover .record-dot {
  transform: scale(1.3);
  box-shadow: 0 0 8px rgba(0,0,0,0.2);
}
.record-body { flex: 1; min-width: 0; }
.record-top { display: flex; align-items: center; gap: 10px; margin-bottom: 4px; }
.record-date { font-size: 11px; color: var(--text-placeholder); }
.record-title {
  font-size: 14px;
  font-weight: 600;
  color: var(--text-primary);
  margin-bottom: 2px;
  transition: color 0.2s ease;
}
.record-card:hover .record-title {
  color: var(--accent-blue);
}
.record-meta { font-size: 13px; color: var(--text-secondary); line-height: 1.5; margin-bottom: 4px; }
.record-details { display: flex; gap: 8px; flex-wrap: wrap; }
.record-more { margin-top: 2px; opacity: 0; transform: translateX(-6px); transition: all 0.15s ease; }
.record-card:hover .record-more { opacity: 1; transform: translateX(0); }
.detail-item {
  font-size: 12px;
  color: var(--text-muted);
  transition: color 0.2s ease;
}
.record-card:hover .detail-item {
  color: var(--text-secondary);
}

/* ===== Projects ===== */
.projects-section { margin-bottom: 24px; }
.project-info { flex: 1; min-width: 0; }
.project-name {
  font-size: 14px;
  font-weight: 600;
  color: var(--text-primary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  transition: color 0.2s ease;
}
.project-date { font-size: 11px; color: var(--text-placeholder); margin-top: 2px; }

/* ===== Dialog overrides ===== */
:deep(.el-dialog__body) { padding: 20px 24px; }

/* ===== Project Detail ===== */
.project-detail .detail-head {
  display: flex; align-items: center; gap: 12px; margin-bottom: 16px;
}
.project-detail .detail-descriptions :deep(.el-descriptions__label) { font-weight: 600; }
.detail-empty { color: var(--text-placeholder); }

/* ===== Mobile ===== */
@media (max-width: 767px) {
  .growth-page { padding: 8px 12px calc(24px + env(safe-area-inset-bottom, 0px)); }
  .score-header { flex-direction: column; align-items: center; gap: 16px; padding: 16px; }
  .score-stats { gap: 16px; justify-content: center; }
  .stat-num { font-size: 20px; }
  .charts-row { flex-direction: column; }
  .chart { height: 210px; }
  .radar-chart { height: 240px; }
  .line-chart { height: 200px; }
  .split-row { flex-direction: column; }
  .analytics-body.duo { flex-direction: column; }
  .panel { flex: none; }
  .panel-divider { width: 100%; height: 1px; margin: 14px 12px; }
  .analytics-head { flex-wrap: wrap; row-gap: 6px; padding: 12px 16px; }
  .head-sub { display: none; }
  .record-card { padding: 12px; }
  .record-title { font-size: 13px; }
}

/* 计划洞察 */
.plan-insight { padding: 4px 2px 2px; }
.insight-stats {
  display: flex; flex-wrap: wrap; gap: 8px;
}
.insight-stat {
  flex: 1 1 30%;
  min-width: 90px;
  text-align: center;
  background: #f6f8fc;
  border-radius: 10px;
  padding: 10px 6px;
}
.insight-num {
  font-size: 18px; font-weight: 700; color: #1a1a2e;
}
.insight-stat.num-warn .insight-num { color: #e6a23c; }
.insight-label { font-size: 11px; color: #999; margin-top: 2px; }
.insight-risks { margin-top: 12px; }
.risk-item {
  display: flex; align-items: flex-start; gap: 6px;
  background: #fffaf0; border: 1px solid rgba(230, 162, 60, 0.3);
  border-radius: 8px; padding: 8px 10px; margin-bottom: 6px;
}
.risk-text { font-size: 12px; color: #8a6d3b; line-height: 1.5; }
.insight-ok {
  margin-top: 10px; font-size: 12px; color: #67c23a;
  background: #f0f9eb; border-radius: 8px; padding: 8px 10px;
}
</style>
