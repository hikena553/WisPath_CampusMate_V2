<template>
  <div v-if="!isMobile" class="stu-growth stu-page">
    <StuPageHeader :title="t('growth.title')" :subtitle="t('growth.subtitle')">
      <template #actions>
        <StuButton variant="ghost" size="sm" @click="go('/student/portfolio')">作品集</StuButton>
        <StuButton variant="ghost" size="sm" @click="go('/student/materials')">材料档案</StuButton>
        <StuButton variant="ghost" size="sm" @click="openShareCard">分享成长</StuButton>
        <StuButton variant="soft" size="sm" @click="resumeWizardVisible = true">生成简历</StuButton>
        <StuButton variant="ghost" size="sm" @click="openLayoutDialog">编辑档案</StuButton>
        <StuButton variant="primary" size="sm" @click="openRecordDialog()">记录成长</StuButton>
      </template>
    </StuPageHeader>

    <PageSkeleton v-if="loading" variant="cards" :rows="4" :columns="2" />

    <StuCard v-show="!loading" class="growth-complete">
      <div class="gc-ring" aria-hidden="true">
        <svg viewBox="0 0 56 56">
          <circle cx="28" cy="28" r="23" class="gc-track" />
          <circle cx="28" cy="28" r="23" class="gc-value" :stroke-dasharray="ringDash" transform="rotate(-90 28 28)" />
        </svg>
        <b>{{ completenessPercent }}%</b>
      </div>
      <div class="gc-main">
        <div class="gc-title">
          <b>档案完整度</b>
          <span v-if="missingSteps.length">还差 {{ missingSteps.length }} 步</span>
          <span v-else class="is-done">已完善</span>
        </div>
        <p>完成 {{ completenessSteps.filter((x) => x.done).length }}/{{ completenessSteps.length }} 项，档案越完整，AI 画像和简历越准。</p>
        <div class="gc-actions">
          <button v-for="s in missingSteps" :key="s.key" type="button" @click="handleCompleteAction(s.action)">{{ s.label }} →</button>
          <span v-if="!missingSteps.length" class="gc-complete-note">档案已完整，可以生成简历或分享主页了。</span>
        </div>
      </div>
    </StuCard>

    <div v-show="!loading" class="growth-stats">
      <button type="button" class="stat-link" @click="focusSection('records')">
        <StuStat label="成长值" :value="profile?.total_score ?? 0" hint="综合成长评分" tone="primary" />
      </button>
      <button type="button" class="stat-link" @click="focusSection('records')">
        <StuStat label="成长记录" :value="profile?.total_records ?? 0" unit="条" hint="荣誉 / 竞赛 / 实践 / 论文" />
      </button>
      <button type="button" class="stat-link" @click="focusSection('skills')">
        <StuStat label="技能标签" :value="profile?.total_skills ?? 0" unit="个" hint="由记录与作品自动归纳" tone="success" />
      </button>
      <button type="button" class="stat-link" @click="focusSection('gpa')">
        <StuStat label="当前 GPA" :value="latestGpa" :hint="latestGpa === '—' ? '暂无成绩' : '最近学期'" tone="warning" />
      </button>
    </div>

    <!-- 个人简历：简历直出 + 一排就业平台 + 智能投递 / 我的投递 / 兼职热榜（招考公告单独放在下方每日热榜） -->
    <section ref="resumeSectionRef" class="resume-studio">
      <div class="resume-studio-head">
        <span class="resume-studio-icon" aria-hidden="true"><el-icon :size="22"><Document /></el-icon></span>
        <div class="resume-studio-main">
          <div class="resume-studio-title">
            <h2>个人简历</h2>
            <span class="resume-studio-badge">成长档案直出</span>
          </div>
          <p>把课程、荣誉、实践与项目整理成简历；在弹窗里浏览热榜岗位、选好简历即可直接投递，也可以让智能投递按安全节奏代你安排。</p>
          <div class="resume-studio-feats">
            <span>成长档案直出</span>
            <span>弹窗选岗 · 一键投递</span>
            <span>就业平台一排浏览</span>
            <span>投递速度可调</span>
          </div>
        </div>
        <div class="resume-studio-side">
          <p v-if="resumes.length" class="resume-studio-count"><b>{{ resumes.length }}</b> 份已生成</p>
          <p v-else class="resume-studio-count is-empty">还没有生成过</p>
          <p v-if="latestResume" class="resume-studio-latest" :title="latestResume.filename">{{ latestResume.filename }}</p>
          <StuButton variant="primary" size="sm" @click="resumeWizardVisible = true">生成 / 换简历 →</StuButton>
        </div>
      </div>
      <CareerWorkspace ref="careerRef" v-model="careerTab" :resumes="resumes" class="resume-studio-workspace" @need-resume="resumeWizardVisible = true" />
    </section>

    <!-- 招考公告单独成区：每日热榜（与个人投递页签分离） -->
    <section ref="careerRankRef" class="career-rank-standalone">
      <HotRankBoard
        type="career"
        :resumes="resumes"
        @applied="onHotRankApplied"
        @open-applications="onHotRankOpenApplications"
        @need-resume="resumeWizardVisible = true"
      />
    </section>

    <div v-show="!loading" class="growth-grid">
      <div class="growth-main">
        <StuCard v-if="layout.records.visible" :style="{ order: layout.records.order }">
          <StuSectionHeader title="成长记录" :subtitle="`${records.length} 条`">
            <template #actions>
              <nav v-if="recordPageCount > 1" class="record-pager" aria-label="成长记录分页">
                <button type="button" :disabled="recordPage <= 1" aria-label="上一页" @click="recordPage -= 1">‹</button>
                <span class="record-pager-info"><b>{{ recordPage }}</b> / {{ recordPageCount }}</span>
                <button type="button" :disabled="recordPage >= recordPageCount" aria-label="下一页" @click="recordPage += 1">›</button>
              </nav>
              <button type="button" class="growth-link" @click="go('/student/schedule?tab=growth')">管理全部 →</button>
            </template>
          </StuSectionHeader>

          <div class="record-tools">
            <div class="record-filters">
              <button
                v-for="f in RECORD_FILTERS"
                :key="f.value"
                type="button"
                class="record-filter"
                :class="{ 'is-on': recordFilter === f.value }"
                @click="recordFilter = f.value"
              >
                {{ f.label }}<em v-if="recordFilterCount(f.value)">{{ recordFilterCount(f.value) }}</em>
              </button>
            </div>
            <div class="record-search-box">
              <el-input
                v-model="recordQuery" size="small" clearable placeholder="搜索成长记录" class="record-search"
                @focus="recordAssistOpen = true" @blur="closeRecordAssist"
                @keyup.enter="submitRecordSearch" @keydown.esc="recordAssistOpen = false"
              >
                <template #prefix><el-icon><Search /></el-icon></template>
              </el-input>
              <SearchAssistPanel
                v-if="recordAssistOpen && (recordHistory.length || recordRecommendations.length)"
                :history="recordHistory"
                :recommendations="recordRecommendations"
                recommend-title="最近记录"
                @pick="pickRecordSearch"
                @remove-history="removeRecordHistory"
                @clear-history="clearRecordHistory"
              />
            </div>
          </div>

          <div v-if="filteredRecords.length" class="record-timeline">
            <div v-for="group in recordGroups" :key="group.key" class="record-group">
              <div class="record-month">{{ group.label }}</div>
              <div v-for="r in group.items" :key="r.id" class="record-item">
                <span class="record-axis"><i :class="`is-${r.type}`" /></span>
                <div
                  class="record-card is-clickable"
                  role="button"
                  tabindex="0"
                  @click="openRecordDetail(r)"
                  @keydown.enter.prevent="openRecordDetail(r)"
                  @keydown.space.prevent="openRecordDetail(r)"
                >
                  <div class="record-info">
                    <div class="record-top">
                      <StuChip :tone="recordTone(r.type)">{{ recordLabel(r.type) }}</StuChip>
                      <span class="record-date">{{ r.date }}</span>
                      <span class="record-open">查看 →</span>
                    </div>
                    <b>{{ r.title }}</b>
                    <p v-if="r.description">{{ r.description }}</p>
                  </div>
                  <el-image
                    v-if="recordImage(r)"
                    :src="recordImage(r)"
                    fit="cover"
                    class="record-thumb"
                    :preview-src-list="[recordImage(r)]"
                    preview-teleported
                    @click.stop
                  />
                </div>
              </div>
            </div>
          </div>
          <div v-else-if="records.length" class="record-empty-filter">
            没有匹配的记录，换个筛选或关键词试试。
          </div>
          <StuEmpty v-else title="还没有成长记录" description="从一条荣誉、实践或项目开始记录。">
            <template #action><StuButton variant="soft" size="sm" @click="openRecordDialog()">记录第一条</StuButton></template>
          </StuEmpty>
        </StuCard>
      </div>

      <aside class="growth-side">
        <StuCard v-if="layout.radar.visible" :style="{ order: layout.radar.order }" class="radar-side-card">
          <StuSectionHeader title="五维能力" subtitle="基于成长记录、项目与技能计算" />
          <div v-if="radar.length" class="radar-wrap radar-wrap-side">
            <div class="radar-chart radar-chart-side">
              <svg viewBox="0 0 240 208" role="img" :aria-label="`五维能力雷达图，综合 ${totalScore} 分`">
                <polygon
                  v-for="(ring, i) in ringPolygons" :key="`g-${i}`"
                  :points="ring" class="radar-grid"
                />
                <line
                  v-for="(p, i) in axisPoints" :key="`a-${i}`"
                  :x1="RADAR_CX" :y1="RADAR_CY" :x2="p.x" :y2="p.y" class="radar-axis"
                />
                <polygon :points="valuePolygon" class="radar-area" />
                <polyline :points="valuePolygon" class="radar-line" />
                <circle
                  v-for="(p, i) in valuePoints" :key="`d-${i}`"
                  :cx="p.x" :cy="p.y" :r="active === i ? 5 : 3.2"
                  class="radar-dot" :class="{ on: active === i }"
                />
                <text
                  v-for="(t, i) in axisLabels" :key="`t-${i}`"
                  :x="t.x" :y="t.y" :text-anchor="t.anchor"
                  class="radar-label" :class="{ on: active === i }"
                >{{ t.name }}</text>
              </svg>
            </div>
          </div>
          <StuEmpty v-else title="还没有能力数据" description="记录一条荣誉、实践或项目，五维雷达就会开始生长。" />
        </StuCard>

        <StuCard v-if="layout.portrait.visible" :style="{ order: layout.portrait.order }">
          <StuSectionHeader title="我的画像" :subtitle="portrait?.snapshot_date ? `更新于 ${portrait.snapshot_date}` : 'AI 持续更新'" />
          <div v-if="portrait" class="portrait-grid">
            <div><span>学业</span><b>{{ Math.round(portrait.academic_score) }}</b></div>
            <div><span>参与</span><b>{{ Math.round(portrait.engagement_score) }}</b></div>
            <div><span>成长</span><b>{{ Math.round(portrait.growth_score) }}</b></div>
            <div><span>风险指数</span><b>{{ Math.round(portrait.overall_risk) }}</b></div>
          </div>
          <ul v-if="portrait?.key_insights?.length" class="portrait-insights">
            <li v-for="(t, i) in portrait.key_insights" :key="i">{{ t }}</li>
          </ul>
          <p v-else class="growth-quiet">继续使用 AI 导师、计划与资源中心，画像会自动更新。</p>
        </StuCard>

        <StuCard v-if="layout.skills.visible" :style="{ order: layout.skills.order }">
          <StuSectionHeader title="技能与兴趣" subtitle="由 AI 从成长记录中归纳" />
          <div class="tag-wrap">
            <button v-for="s in profile?.skills || []" :key="`s-${s}`" type="button" class="skill-link" @click="searchSkill(s)">
              <StuChip>{{ s }}</StuChip>
            </button>
            <button v-for="s in profile?.interests || []" :key="`i-${s}`" type="button" class="skill-link" @click="searchSkill(s)">
              <StuChip tone="neutral">{{ s }}</StuChip>
            </button>
            <span v-if="!(profile?.skills || []).length && !(profile?.interests || []).length" class="growth-quiet">暂无标签</span>
          </div>
        </StuCard>

        <StuCard v-if="layout.projects.visible" :style="{ order: layout.projects.order }">
          <StuSectionHeader title="项目与作品" :subtitle="`${projects.length} 个项目`">
            <template #actions>
              <button type="button" class="growth-link" @click="go('/student/portfolio')">作品集 →</button>
            </template>
          </StuSectionHeader>
          <div v-if="projects.length" class="project-list">
            <div
              v-for="p in projects.slice(0, 3)"
              :key="p.id"
              class="project-row is-clickable"
              role="button"
              tabindex="0"
              @click="go('/student/portfolio')"
              @keydown.enter.prevent="go('/student/portfolio')"
              @keydown.space.prevent="go('/student/portfolio')"
            >
              <div class="project-thumb" :class="{ 'is-empty': !projectCover(p) }">
                <el-image
                  v-if="projectCover(p)"
                  :src="projectCover(p)"
                  fit="cover"
                  class="project-thumb-img"
                  :preview-src-list="p.images?.length ? p.images : [projectCover(p)!]"
                  preview-teleported
                  @click.stop
                />
                <span v-else>{{ (p.project_name || '#').slice(0, 1) }}</span>
                <em v-if="(p.images?.length || 0) > 1" class="project-thumb-count">{{ p.images!.length }}</em>
              </div>
              <div class="project-main">
                <b>{{ p.project_name }}</b>
                <p>{{ p.tech_stack || p.my_role || '项目经历' }}</p>
              </div>
            </div>
          </div>
          <StuEmpty v-else title="还没有项目" description="在作品集里添加第一个项目。" />
        </StuCard>
      </aside>
    </div>

    <!-- 记录成长弹窗 -->
    <Teleport to="body">
      <div v-if="recordDialogVisible" class="growth-modal-mask" @click.self="recordDialogVisible = false">
        <section class="growth-modal record-modal" role="dialog" aria-modal="true" aria-labelledby="record-modal-title">
          <header class="gm-head">
            <div class="gm-heading">
              <span class="gm-eyebrow">NEW MILESTONE</span>
              <h2 id="record-modal-title">{{ recordForm.id ? '编辑成长' : '记录成长' }}</h2>
              <p>{{ recordForm.id ? '修改后保存，档案会同步更新' : '把今天的收获，沉淀成档案里的一笔' }}</p>
            </div>
            <button type="button" class="gm-close" aria-label="关闭" @click="recordDialogVisible = false">×</button>
          </header>

          <div class="record-type-grid">
            <button
              v-for="t in RECORD_TYPES"
              :key="t.value"
              type="button"
              class="record-type"
              :class="{ 'is-on': recordForm.type === t.value }"
              @click="recordForm.type = t.value"
            >
              <span class="record-type-emoji">{{ t.emoji }}</span>
              <b>{{ t.label }}</b>
              <em>{{ t.hint }}</em>
            </button>
          </div>

          <label class="gm-field">
            <span>标题</span>
            <div class="gm-input-wrap">
              <input v-model="recordForm.title" maxlength="80" placeholder="例如：获得省级竞赛三等奖" />
              <em>{{ recordForm.title.length }}/80</em>
            </div>
          </label>

          <div class="gm-row">
            <label class="gm-field">
              <span>日期</span>
              <input v-model="recordForm.date" type="date" />
            </label>
            <div class="gm-tip">
              <span>AI 小提示</span>
              <p>描述写具体一点，AI 会自动归纳技能标签。</p>
            </div>
          </div>

          <label class="gm-field">
            <span>说明</span>
            <div class="gm-input-wrap">
              <textarea v-model="recordForm.description" rows="3" maxlength="200" placeholder="补充这条成长的内容、角色或成果" />
              <em>{{ recordForm.description.length }}/200</em>
            </div>
          </label>

          <footer class="gm-foot">
            <button type="button" class="gm-btn ghost" @click="recordDialogVisible = false">取消</button>
            <button type="button" class="gm-btn primary" :disabled="!canSaveRecord || recordSaving" @click="submitRecord">
              {{ recordSaving ? '保存中…' : (recordForm.id ? '保存修改' : '保存成长') }}
            </button>
          </footer>
        </section>
      </div>
    </Teleport>

    <!-- 分享成长：打卡名片 -->
    <Teleport to="body">
      <div v-if="shareVisible" class="growth-modal-mask" @click.self="shareVisible = false">
        <section class="growth-modal share-modal" role="dialog" aria-modal="true" aria-labelledby="share-modal-title">
          <header class="gm-head">
            <div class="gm-heading">
              <span class="gm-eyebrow">SHARE CARD</span>
              <h2 id="share-modal-title">我的成长打卡</h2>
              <p>保存成图片，或带着名片分享到学习社区 · <b class="share-style">{{ shareStyleName }}</b></p>
            </div>
            <button type="button" class="gm-close" aria-label="关闭" @click="shareVisible = false">×</button>
          </header>
          <div class="share-preview">
            <img v-if="shareCardUrl" :src="shareCardUrl" alt="成长打卡名片预览" />
            <div v-else class="share-loading">正在生成名片…</div>
          </div>
          <footer class="gm-foot">
            <button type="button" class="gm-btn ghost" @click="shareVisible = false">关闭</button>
            <button type="button" class="gm-btn soft" :disabled="sharePosting" @click="shuffleShareCard">换一张</button>
            <button type="button" class="gm-btn soft" :disabled="sharePosting" @click="shareToCommunity">
              {{ sharePosting ? '分享中…' : '分享到社区' }}
            </button>
            <button type="button" class="gm-btn primary" @click="saveShareCard">保存图片</button>
          </footer>
        </section>
      </div>
    </Teleport>

    <!-- 编辑档案：自定义布局 -->
    <Teleport to="body">
      <div v-if="layoutVisible" class="growth-modal-mask" @click.self="layoutVisible = false">
        <section class="growth-modal layout-modal" role="dialog" aria-modal="true" aria-labelledby="layout-modal-title">
          <header class="gm-head">
            <div class="gm-heading">
              <span class="gm-eyebrow">PERSONALIZE</span>
              <h2 id="layout-modal-title">编辑成长档案</h2>
              <p>自定义主页布局，隐藏或调整卡片顺序</p>
            </div>
            <button type="button" class="gm-close" aria-label="关闭" @click="layoutVisible = false">×</button>
          </header>

          <div class="layout-groups">
            <div v-for="col in LAYOUT_COLS" :key="col.key" class="layout-group">
              <h3>{{ col.label }}</h3>
              <div v-for="(sec, i) in orderedSections(col.key)" :key="sec.key" class="layout-row">
                <label class="layout-check">
                  <input v-model="layoutDraft[sec.key].visible" type="checkbox" />
                  <span class="layout-name">{{ sec.label }}</span>
                  <em>{{ sec.desc }}</em>
                </label>
                <div class="layout-arrows">
                  <button type="button" :disabled="i === 0" aria-label="上移" @click="moveSection(sec.key, -1)">↑</button>
                  <button type="button" :disabled="i === orderedSections(col.key).length - 1" aria-label="下移" @click="moveSection(sec.key, 1)">↓</button>
                </div>
              </div>
            </div>
          </div>
          <p class="layout-note">隐藏只影响主页展示，不会删除数据。</p>
          <footer class="gm-foot layout-foot">
            <button type="button" class="gm-btn ghost" @click="go('/student/profile')">编辑个人资料</button>
            <span class="gm-spacer" />
            <button type="button" class="gm-btn ghost" @click="resetLayoutDraft">恢复默认</button>
            <button type="button" class="gm-btn ghost" @click="layoutVisible = false">取消</button>
            <button type="button" class="gm-btn primary" @click="saveLayout">保存布局</button>
          </footer>
        </section>
      </div>
    </Teleport>

    <!-- 成长记录详情 -->
    <Teleport to="body">
      <div v-if="selectedRecord" class="growth-modal-mask" @click.self="selectedRecord = null">
        <section class="growth-modal record-detail-modal" role="dialog" aria-modal="true" aria-labelledby="record-detail-title">
          <header class="gm-head">
            <div class="gm-heading">
              <span class="gm-eyebrow">{{ recordLabel(selectedRecord.type) }} · {{ selectedRecord.date }}</span>
              <h2 id="record-detail-title">{{ selectedRecord.title }}</h2>
              <p>成长档案中的一条记录</p>
            </div>
            <button type="button" class="gm-close" aria-label="关闭" @click="selectedRecord = null">×</button>
          </header>
          <div class="rd-body">
            <p v-if="selectedRecord.description" class="rd-desc">{{ selectedRecord.description }}</p>
            <p v-else class="rd-quiet">这条记录还没有补充说明。</p>
            <div v-if="recordImage(selectedRecord)" class="rd-media">
              <el-image
                :src="recordImage(selectedRecord)"
                fit="cover"
                :preview-src-list="[recordImage(selectedRecord)]"
                preview-teleported
              />
            </div>
            <a
              v-else-if="selectedRecord.attachment_url"
              :href="selectedRecord.attachment_url"
              target="_blank"
              rel="noopener noreferrer"
              class="rd-file"
            >打开附件 →</a>
          </div>
          <footer class="gm-foot">
            <button type="button" class="gm-btn ghost" @click="removeSelectedRecord">删除</button>
            <button type="button" class="gm-btn primary" @click="editSelectedRecord">编辑</button>
            <button type="button" class="gm-btn ghost" @click="selectedRecord = null">关闭</button>
          </footer>
        </section>
      </div>
    </Teleport>

    <!-- 简历生成向导：与移动端「我的 → 我的简历」共用同一套流程与后端 -->
    <ResumeExportWizard v-model="resumeWizardVisible" tone="brand" @generated="loadResumes" />
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import StuPageHeader from '@/components/student/ui/StuPageHeader.vue'
import StuCard from '@/components/student/ui/StuCard.vue'
import StuSectionHeader from '@/components/student/ui/StuSectionHeader.vue'
import StuButton from '@/components/student/ui/StuButton.vue'
import StuStat from '@/components/student/ui/StuStat.vue'
import StuChip from '@/components/student/ui/StuChip.vue'
import StuEmpty from '@/components/student/ui/StuEmpty.vue'
import ResumeExportWizard from '@/components/resume/ResumeExportWizard.vue'
import CareerWorkspace from '@/components/career/CareerWorkspace.vue'
import HotRankBoard from '@/components/career/HotRankBoard.vue'
import { Document, Search } from '@element-plus/icons-vue'
import { createGrowthRecord, updateGrowthRecord, deleteGrowthRecord, getGrowthProfile, getGrowthRecords, getMyPortrait, getProjects, type GrowthProfile, type MyPortrait, type StudentProject } from '@/api/growth'
import { getGoals, type GrowthGoal } from '@/api/plan'
import { getResumes, type Resume } from '@/api/portfolio'
import type { CareerTab } from '@/api/career'
import { createPost } from '@/api/community'
import { uploadFile } from '@/api/upload'
import { useAuthStore } from '@/stores/auth'
import type { GrowthRecord } from '@/types'
import { useResponsive } from '@/composables/useResponsive'
import { useLocale } from '@/composables/useLocale'
import { useSearchHistory } from '@/composables/useSearchHistory'
import SearchAssistPanel from '@/components/common/SearchAssistPanel.vue'
import PageSkeleton from '@/components/student/ui/PageSkeleton.vue'
import { actionConfirm } from '@/composables/useActionSheet'
import { useSiteConfig } from '@/composables/useSiteConfig'

const router = useRouter()
const route = useRoute()
const { isMobile } = useResponsive()
const { t } = useLocale()
const { siteMascot } = useSiteConfig()
const auth = useAuthStore()
const profile = ref<GrowthProfile | null>(null)
const portrait = ref<MyPortrait | null>(null)
const records = ref<GrowthRecord[]>([])
const loading = ref(true)
const projects = ref<StudentProject[]>([])
const goals = ref<GrowthGoal[]>([])
const resumes = ref<Resume[]>([])
const resumeWizardVisible = ref(false)
const latestResume = computed(() => resumes.value[0] || null)
// 个人简历板块内嵌的投递工作台：智能投递 / 我的投递 / 兼职热榜（招考公告独立为下方每日热榜）
const careerTab = ref<CareerTab>('hunter')
const careerRef = ref<InstanceType<typeof CareerWorkspace> | null>(null)
const resumeSectionRef = ref<HTMLElement | null>(null)
const careerRankRef = ref<HTMLElement | null>(null)
const CAREER_TABS: CareerTab[] = ['hunter', 'applications', 'gig']

function applyCareerQueryTab() {
  const q = typeof route.query.tab === 'string' ? route.query.tab : ''
  if ((CAREER_TABS as string[]).includes(q)) {
    careerTab.value = q as CareerTab
    void nextTick(() => {
      resumeSectionRef.value?.scrollIntoView({ behavior: 'smooth', block: 'start' })
    })
  } else if (q === 'career') {
    void nextTick(() => {
      careerRankRef.value?.scrollIntoView({ behavior: 'smooth', block: 'start' })
    })
  } else if (q === 'platforms') {
    careerTab.value = 'hunter'
    void nextTick(() => {
      careerRef.value?.scrollPlatformSection()
      resumeSectionRef.value?.scrollIntoView({ behavior: 'smooth', block: 'start' })
    })
  }
}

function onHotRankApplied() {
  void careerRef.value?.reload()
}

function onHotRankOpenApplications() {
  careerTab.value = 'applications'
  void nextTick(() => {
    resumeSectionRef.value?.scrollIntoView({ behavior: 'smooth', block: 'start' })
  })
}

/** 阶段五：智能体接管 UI —— 消费 dialog / prefill_* 参数打开简历向导或投递弹窗，并清理一次性参数 */
function applyUiActionQuery() {
  const dialog = typeof route.query.dialog === 'string' ? route.query.dialog : ''
  if (!dialog) return
  if (dialog === 'resume-export') {
    resumeWizardVisible.value = true
  } else if (dialog === 'job-application') {
    const str = (v: unknown) => (typeof v === 'string' ? v : '')
    const prefill = {
      job_title: str(route.query.prefill_job_title),
      platform_name: str(route.query.prefill_platform_name),
      company: str(route.query.prefill_company),
      city: str(route.query.prefill_city),
      note: str(route.query.prefill_note),
    }
    void nextTick(() => { void careerRef.value?.openCreateByPrefill(prefill) })
  }
  const rest: Record<string, string | string[]> = {}
  for (const [k, v] of Object.entries(route.query)) {
    if (k === 'dialog' || k.startsWith('prefill_') || typeof v === 'undefined') continue
    rest[k] = Array.isArray(v) ? v.filter((x): x is string => typeof x === 'string') : String(v ?? '')
  }
  void router.replace({ path: route.path, query: rest })
}

const latestGpa = computed(() => {
  const trend = profile.value?.gpa_trend || []
  const gpa = trend.length ? Number(trend[trend.length - 1].gpa) : 0
  return gpa > 0 ? gpa : '—'
})

// ── 成长记录：筛选 / 搜索 / 分页 ──
const RECORD_PAGE_SIZE = 5
const RECORD_FILTERS = [
  { value: 'all', label: '全部' },
  { value: 'honor', label: '荣誉' },
  { value: 'competition', label: '竞赛' },
  { value: 'practice', label: '实践' },
  { value: 'paper', label: '论文' },
  { value: 'achievement', label: '成果' },
]
const recordPage = ref(1)
const recordFilter = ref('all')
const recordQuery = ref('')

/* 记录搜索：最近搜索 + 最近几条成长记录 */
const {
  items: recordHistory,
  add: addRecordHistory,
  remove: removeRecordHistory,
  clear: clearRecordHistory,
} = useSearchHistory('growth-records')
const recordAssistOpen = ref(false)
const recordRecommendations = computed(() =>
  records.value.slice(0, 4).map((r) => ({
    id: String(r.id),
    title: r.title,
    subtitle: recordLabel(r.type),
    icon: '记',
  })),
)
function submitRecordSearch() {
  addRecordHistory(recordQuery.value)
  recordAssistOpen.value = false
}
function pickRecordSearch(word: string) {
  recordQuery.value = word
  addRecordHistory(word)
  recordAssistOpen.value = false
}
function closeRecordAssist() {
  window.setTimeout(() => { recordAssistOpen.value = false }, 120)
}
const filteredRecords = computed(() => {
  const q = recordQuery.value.trim().toLowerCase()
  return records.value.filter((r) => {
    if (recordFilter.value !== 'all' && r.type !== recordFilter.value) return false
    if (!q) return true
    return `${r.title} ${r.description || ''}`.toLowerCase().includes(q)
  })
})
const recordPageCount = computed(() => Math.max(1, Math.ceil(filteredRecords.value.length / RECORD_PAGE_SIZE)))
const pagedRecords = computed(() =>
  filteredRecords.value.slice((recordPage.value - 1) * RECORD_PAGE_SIZE, recordPage.value * RECORD_PAGE_SIZE),
)
const recordGroups = computed(() => {
  const groups = new Map<string, { key: string; label: string; items: GrowthRecord[] }>()
  for (const r of pagedRecords.value) {
    const key = (r.date || '').slice(0, 7) || 'unknown'
    const [y, m] = key.split('-')
    const label = y && m ? `${y} 年 ${Number(m)} 月` : '未标注日期'
    if (!groups.has(key)) groups.set(key, { key, label, items: [] })
    groups.get(key)!.items.push(r)
  }
  return [...groups.values()]
})
function recordFilterCount(value: string) {
  return value === 'all' ? records.value.length : records.value.filter((r) => r.type === value).length
}
function recordImage(r: GrowthRecord) {
  const url = r.attachment_url || ''
  return /\.(png|jpe?g|webp|gif)(\?|$)/i.test(url) ? url : ''
}

const selectedRecord = ref<GrowthRecord | null>(null)
function openRecordDetail(r: GrowthRecord) {
  selectedRecord.value = r
}

function focusSection(key: 'records' | 'skills' | 'gpa') {
  if (key === 'gpa') { go('/student/schedule?tab=grades'); return }
  if (key === 'records' && !layout.records.visible) {
    ElMessage.info('成长记录卡片已隐藏，可在「编辑档案」里恢复')
    return
  }
  if (key === 'skills' && !layout.skills.visible) {
    ElMessage.info('技能与兴趣卡片已隐藏，可在「编辑档案」里恢复')
    return
  }
  void nextTick(() => {
    const target = key === 'records'
      ? (document.querySelector('.record-timeline') || document.querySelector('.record-tools'))
      : document.querySelector('.tag-wrap')
    const card = (target?.closest('.stu-card') || target) as HTMLElement | null
    const scroller = document.querySelector('.stu-growth') as HTMLElement | null
    if (!card || !scroller) return
    const top = scroller.scrollTop + card.getBoundingClientRect().top - scroller.getBoundingClientRect().top - 118
    scroller.scrollTo({ top: Math.max(0, top), behavior: 'smooth' })
  })
}

function searchSkill(skill: string) {
  recordFilter.value = 'all'
  recordQuery.value = skill
  focusSection('records')
}

watch([recordFilter, recordQuery], () => { recordPage.value = 1 })
watch(filteredRecords, () => {
  if (recordPage.value > recordPageCount.value) recordPage.value = recordPageCount.value
})

// ── 档案完整度 ──
const completenessSteps = computed(() => [
  { key: 'record', label: '记录一条成长', done: records.value.length > 0, action: 'record' },
  { key: 'skill', label: '积累技能标签', done: (profile.value?.skills || []).length > 0, action: 'record' },
  { key: 'project', label: '添加一个项目', done: projects.value.length > 0, action: '/student/portfolio' },
  { key: 'goal', label: '设定发展目标', done: goals.value.length > 0, action: '/student/plan' },
  { key: 'resume', label: '生成一份简历', done: resumes.value.length > 0, action: 'resume' },
  { key: 'gpa', label: '补充成绩数据', done: latestGpa.value !== '—', action: '/student/schedule?tab=grades' },
])
const completenessPercent = computed(() => Math.round(
  (completenessSteps.value.filter((x) => x.done).length / completenessSteps.value.length) * 100,
))
const missingSteps = computed(() => completenessSteps.value.filter((x) => !x.done).slice(0, 3))
const ringDash = computed(() => `${((completenessPercent.value / 100) * 144.5).toFixed(1)} 144.5`)
function handleCompleteAction(action: string) {
  if (action === 'record') { openRecordDialog(); return }
  if (action === 'resume') { resumeWizardVisible.value = true; return }
  go(action)
}

// ── 记录成长弹窗 ──
const RECORD_TYPES: { value: GrowthRecord['type']; label: string; emoji: string; hint: string }[] = [
  { value: 'honor', label: '荣誉', emoji: '🏅', hint: '奖学金 / 称号' },
  { value: 'competition', label: '竞赛', emoji: '🏆', hint: '学科 / 创新赛' },
  { value: 'practice', label: '实践', emoji: '🌱', hint: '实习 / 志愿' },
  { value: 'paper', label: '论文', emoji: '📄', hint: '论文 / 专利' },
  { value: 'achievement', label: '成果', emoji: '✨', hint: '作品 / 软件' },
]
const recordDialogVisible = ref(false)
const recordSaving = ref(false)
const recordForm = reactive({
  id: 0,
  type: 'honor' as GrowthRecord['type'],
  title: '',
  date: new Date().toISOString().slice(0, 10),
  description: '',
})
const canSaveRecord = computed(() => !!recordForm.title.trim() && !!recordForm.date)
function openRecordDialog(record?: GrowthRecord) {
  if (record) {
    recordForm.id = record.id
    recordForm.type = record.type
    recordForm.title = record.title
    recordForm.date = record.date
    recordForm.description = record.description || ''
  } else {
    recordForm.id = 0
    recordForm.type = 'honor'
    recordForm.title = ''
    recordForm.date = new Date().toISOString().slice(0, 10)
    recordForm.description = ''
  }
  recordDialogVisible.value = true
}
async function submitRecord() {
  if (!canSaveRecord.value || recordSaving.value) return
  recordSaving.value = true
  try {
    const payload = {
      type: recordForm.type,
      title: recordForm.title.trim(),
      date: recordForm.date,
      description: recordForm.description.trim() || null,
    }
    if (recordForm.id) await updateGrowthRecord(recordForm.id, payload)
    else await createGrowthRecord(payload)
    recordDialogVisible.value = false
    ElMessage.success(recordForm.id ? '已保存修改' : '已记录一条成长')
    const [r, p, pt] = await Promise.allSettled([getGrowthRecords(), getGrowthProfile(), getMyPortrait()])
    if (r.status === 'fulfilled') records.value = r.value
    if (p.status === 'fulfilled') profile.value = p.value
    if (pt.status === 'fulfilled') portrait.value = pt.value
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '保存失败，请稍后再试')
  } finally {
    recordSaving.value = false
  }
}

function editSelectedRecord() {
  const record = selectedRecord.value
  selectedRecord.value = null
  if (record) openRecordDialog(record)
}

async function removeSelectedRecord() {
  const record = selectedRecord.value
  if (!record) return
  const ok = await actionConfirm('确认删除这条成长记录？删除后无法恢复。', '删除记录', {
    danger: true,
    confirmButtonText: '删除',
  })
  if (!ok) return
  try {
    await deleteGrowthRecord(record.id)
    selectedRecord.value = null
    ElMessage.success('已删除')
    const [r, p, pt] = await Promise.allSettled([getGrowthRecords(), getGrowthProfile(), getMyPortrait()])
    if (r.status === 'fulfilled') records.value = r.value
    if (p.status === 'fulfilled') profile.value = p.value
    if (pt.status === 'fulfilled') portrait.value = pt.value
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '删除失败')
  }
}

// ── 五维能力雷达：纯 SVG 绘制，避免为一张小图引入图表库 ──
const RADAR_CX = 130
const RADAR_CY = 104
const RADAR_R = 66
const radar = computed(() => profile.value?.radar || [])
const totalScore = computed(() => profile.value?.total_score ?? 0)
/** 当前悬停/聚焦的维度下标：雷达顶点与右侧明细联动高亮 */
const active = ref(-1)

function axisPoint(i: number, radius: number) {
  const angle = ((-90 + i * 72) * Math.PI) / 180
  return { x: RADAR_CX + Math.cos(angle) * radius, y: RADAR_CY + Math.sin(angle) * radius }
}
const axisPoints = computed(() => radar.value.map((_, i) => axisPoint(i, RADAR_R)))
const ringPolygons = computed(() =>
  [0.25, 0.5, 0.75, 1].map((k) =>
    radar.value.map((_, i) => {
      const p = axisPoint(i, RADAR_R * k)
      return `${p.x.toFixed(1)},${p.y.toFixed(1)}`
    }).join(' '),
  ),
)
const valuePoints = computed(() =>
  radar.value.map((r, i) => axisPoint(i, RADAR_R * (Math.min(100, Math.max(0, r.value)) / 100))),
)
const valuePolygon = computed(() => valuePoints.value.map((p) => `${p.x.toFixed(1)},${p.y.toFixed(1)}`).join(' '))
const axisLabels = computed(() =>
  radar.value.map((r, i) => {
    const p = axisPoint(i, RADAR_R + 16)
    const anchor = p.x > RADAR_CX + 6 ? 'start' : p.x < RADAR_CX - 6 ? 'end' : 'middle'
    return { name: r.name.replace(/(素养|能力)$/, ''), x: p.x, y: p.y + 3.5, anchor }
  }),
)

const strongest = computed(() => radar.value.length ? radar.value.reduce((a, b) => (b.value > a.value ? b : a)) : null)
const weakest = computed(() => radar.value.length ? radar.value.reduce((a, b) => (b.value < a.value ? b : a)) : null)

const insight = computed(() => {
  const s = strongest.value
  const w = weakest.value
  if (!s || !w) return ''
  if (s.name === w.name) return `${s.name} ${Math.round(s.value)} 分，继续保持。`
  const tail = w.value < 60 ? '，还有明显提升空间' : '，整体保持均衡'
  return `${s.name} ${Math.round(s.value)} 分，是当前最强项；${w.name} ${Math.round(w.value)} 分${tail}。`
})

const RECORD_LABELS: Record<string, string> = {
  honor: '荣誉', competition: '竞赛', practice: '实践', paper: '论文', achievement: '成果', care: '关怀留痕',
}
function recordLabel(t: string) { return RECORD_LABELS[t] || t }
function recordTone(t: string): 'primary' | 'success' | 'warning' | 'danger' | 'neutral' {
  if (t === 'care') return 'primary'
  if (t === 'honor') return 'warning'
  if (t === 'competition') return 'danger'
  if (t === 'practice') return 'success'
  if (t === 'paper') return 'primary'
  return 'neutral'
}
function go(path: string) { void router.push(path) }

/** 项目封面：后端 cover_url 优先，其次第一张图；都没有则用首字占位 */
function projectCover(p: StudentProject) {
  return p.cover_url || (p.images && p.images[0]) || ''
}

// ── 成长打卡名片：Canvas 生成，可保存/分享 ──
const shareVisible = ref(false)
const shareCardUrl = ref('')
const sharePosting = ref(false)
const shareCaption = computed(() => {
  const top = strongest.value ? `${strongest.value.name} ${Math.round(strongest.value.value)} 分` : ''
  const latest = records.value[0]
  return `成长值 ${Math.round(Number(profile.value?.total_score ?? 0))}，已积累 ${records.value.length} 条成长记录${top ? `，${top}` : ''}。${latest ? `最近：${latest.title}` : '继续积累中'} #成长打卡`
})

interface ShareTheme {
  name: string
  bg: [string, string, string]
  text: string
  muted: string
  accent: string
  accentSoft: string
  panel: string
  panelStroke: string
  soft: string
  softStroke: string
  dot: string
  blob1: string
  blob2: string
  halo: string
  halo2: string
  bubble: string
  bubbleStroke: string
  bubbleText: string
  shadow: string
  brandText: string
  brandInk: string
  divider: string
}
const SHARE_THEMES: ShareTheme[] = [
  {
    name: '晴空',
    bg: ['#eef6ff', '#ffffff', '#f5f8ff'],
    text: '#0f1d3a',
    muted: '#6b7a94',
    accent: '#2f7bff',
    accentSoft: '#dbe8ff',
    panel: '#ffffff',
    panelStroke: '#e8eef9',
    soft: '#edf4ff',
    softStroke: '#dce9ff',
    dot: 'rgba(47,123,255,.13)',
    blob1: 'rgba(47,123,255,.20)',
    blob2: 'rgba(124,92,255,.10)',
    halo: 'rgba(47,123,255,.09)',
    halo2: 'rgba(255,255,255,.55)',
    bubble: '#ffffff',
    bubbleStroke: '#dbe8ff',
    bubbleText: '#2f6bdb',
    shadow: 'rgba(15,35,80,.07)',
    brandText: '#34445f',
    brandInk: '#ffffff',
    divider: '#eff3fa',
  },
  {
    name: '夜幕',
    bg: ['#0b1224', '#111d3a', '#1b2b55'],
    text: '#ffffff',
    muted: 'rgba(255,255,255,.65)',
    accent: '#7ea2ff',
    accentSoft: 'rgba(126,162,255,.18)',
    panel: 'rgba(255,255,255,.07)',
    panelStroke: 'rgba(255,255,255,.12)',
    soft: 'rgba(255,255,255,.07)',
    softStroke: 'rgba(255,255,255,.12)',
    dot: 'rgba(255,255,255,.10)',
    blob1: 'rgba(77,107,254,.55)',
    blob2: 'rgba(124,92,255,.34)',
    halo: 'rgba(255,255,255,.06)',
    halo2: 'rgba(255,255,255,.04)',
    bubble: 'rgba(255,255,255,.10)',
    bubbleStroke: 'rgba(255,255,255,.16)',
    bubbleText: '#dbe6ff',
    shadow: 'rgba(0,0,0,.30)',
    brandText: 'rgba(255,255,255,.92)',
    brandInk: '#0b1224',
    divider: 'rgba(255,255,255,.09)',
  },
  {
    name: '暖阳',
    bg: ['#fff7ec', '#fffdf8', '#fdf3e4'],
    text: '#2b2013',
    muted: '#8a7358',
    accent: '#e07a2d',
    accentSoft: '#ffe7cf',
    panel: '#ffffff',
    panelStroke: '#f3e3cf',
    soft: '#fff1df',
    softStroke: '#f7dfc2',
    dot: 'rgba(224,122,45,.13)',
    blob1: 'rgba(255,170,80,.20)',
    blob2: 'rgba(255,210,120,.18)',
    halo: 'rgba(224,122,45,.10)',
    halo2: 'rgba(255,255,255,.55)',
    bubble: '#ffffff',
    bubbleStroke: '#f7dfc2',
    bubbleText: '#c76a20',
    shadow: 'rgba(120,80,30,.08)',
    brandText: '#5b4631',
    brandInk: '#ffffff',
    divider: '#f7ecdd',
  },
  {
    name: '薄荷',
    bg: ['#eafaf3', '#ffffff', '#f0fbf7'],
    text: '#0f2a24',
    muted: '#5f7d75',
    accent: '#14a37f',
    accentSoft: '#d6f5e9',
    panel: '#ffffff',
    panelStroke: '#e0f1eb',
    soft: '#e6f7f1',
    softStroke: '#d4f0e5',
    dot: 'rgba(20,163,127,.12)',
    blob1: 'rgba(20,163,127,.16)',
    blob2: 'rgba(90,200,250,.12)',
    halo: 'rgba(20,163,127,.09)',
    halo2: 'rgba(255,255,255,.6)',
    bubble: '#ffffff',
    bubbleStroke: '#d4f0e5',
    bubbleText: '#0f8a6b',
    shadow: 'rgba(20,80,60,.07)',
    brandText: '#2f5a4e',
    brandInk: '#ffffff',
    divider: '#e9f5f0',
  },
]
const SHARE_VARIANT_COUNT = SHARE_THEMES.length * 2
const shareVariant = ref(0)
const shareStyleName = computed(() => {
  const theme = SHARE_THEMES[shareVariant.value % SHARE_THEMES.length]
  const mirror = Math.floor(shareVariant.value / SHARE_THEMES.length) % 2 === 1
  return `${theme.name} · ${mirror ? '镜像' : '经典'}`
})
function pickShareVariant(exclude = -1) {
  let index = Math.floor(Math.random() * SHARE_VARIANT_COUNT)
  if (index === exclude) index = (index + 1) % SHARE_VARIANT_COUNT
  return index
}

async function shuffleShareCard() {
  if (sharePosting.value) return
  shareVariant.value = pickShareVariant(shareVariant.value)
  shareCardUrl.value = ''
  await buildShareCard()
}

async function openShareCard() {
  shareVariant.value = pickShareVariant()
  shareVisible.value = true
  shareCardUrl.value = ''
  await buildShareCard()
}

function roundRect(ctx: CanvasRenderingContext2D, x: number, y: number, w: number, h: number, r: number) {
  ctx.beginPath()
  ctx.moveTo(x + r, y)
  ctx.arcTo(x + w, y, x + w, y + h, r)
  ctx.arcTo(x + w, y + h, x, y + h, r)
  ctx.arcTo(x, y + h, x, y, r)
  ctx.arcTo(x, y, x + w, y, r)
  ctx.closePath()
}

function wrapCanvasText(ctx: CanvasRenderingContext2D, text: string, maxWidth: number) {
  const lines: string[] = []
  let line = ''
  for (const ch of Array.from(text)) {
    const test = line + ch
    if (ctx.measureText(test).width > maxWidth && line) {
      lines.push(line)
      line = ch
    } else {
      line = test
    }
  }
  if (line) lines.push(line)
  return lines
}

function fitCanvasText(ctx: CanvasRenderingContext2D, text: string, maxWidth: number) {
  if (ctx.measureText(text).width <= maxWidth) return text
  let out = text
  while (out.length > 1 && ctx.measureText(out + '…').width > maxWidth) out = out.slice(0, -1)
  return out + '…'
}

let mascotImage: HTMLImageElement | null = null
function loadMascot() {
  if (mascotImage?.complete) return Promise.resolve(mascotImage)
  return new Promise<HTMLImageElement | null>((resolve) => {
    const img = new Image()
    img.onload = () => { mascotImage = img; resolve(img) }
    img.onerror = () => resolve(null)
    img.src = siteMascot.value
  })
}

async function buildShareCard() {
  const W = 720
  const H = 1000
  const scale = 2
  const theme = SHARE_THEMES[shareVariant.value % SHARE_THEMES.length]
  const mirror = Math.floor(shareVariant.value / SHARE_THEMES.length) % 2 === 1
  const canvas = document.createElement('canvas')
  canvas.width = W * scale
  canvas.height = H * scale
  const ctx = canvas.getContext('2d')
  if (!ctx) return
  ctx.scale(scale, scale)
  const mascot = await loadMascot()

  const bg = ctx.createLinearGradient(0, 0, 0, H)
  bg.addColorStop(0, theme.bg[0])
  bg.addColorStop(0.48, theme.bg[1])
  bg.addColorStop(1, theme.bg[2])
  ctx.fillStyle = bg
  ctx.fillRect(0, 0, W, H)

  const blob = (x: number, y: number, r: number, color: string) => {
    const rg = ctx.createRadialGradient(x, y, 0, x, y, r)
    rg.addColorStop(0, color)
    rg.addColorStop(1, 'rgba(255,255,255,0)')
    ctx.fillStyle = rg
    ctx.fillRect(x - r, y - r, r * 2, r * 2)
  }
  blob(mirror ? 100 : 620, 80, 300, theme.blob1)
  blob(mirror ? 660 : 40, 900, 260, theme.blob2)
  blob(mirror ? 120 : 600, 760, 200, theme.blob2)

  ctx.fillStyle = theme.dot
  const dotStart = mirror ? 24 : 470
  for (let x = dotStart; x < dotStart + 250 && x < 720; x += 24) {
    for (let y = 24; y < 220; y += 24) {
      ctx.beginPath()
      ctx.arc(x, y, 1.6, 0, Math.PI * 2)
      ctx.fill()
    }
  }

  const name = auth.userName || '同学'
  const sub = [auth.user?.college, auth.user?.class_name].filter(Boolean).join(' · ') || '绵阳城市学院'
  const score = Math.round(Number(profile.value?.total_score ?? 0))
  const top = strongest.value
  const latest = records.value[0]
  const now = new Date()
  const dateText = `${now.getFullYear()}.${String(now.getMonth() + 1).padStart(2, '0')}.${String(now.getDate()).padStart(2, '0')}`

  ctx.beginPath()
  ctx.arc(58, 66, 22, 0, Math.PI * 2)
  ctx.fillStyle = '#ffffff'
  ctx.fill()
  ctx.strokeStyle = theme.panelStroke
  ctx.lineWidth = 1.5
  ctx.stroke()
  if (mascot) ctx.drawImage(mascot, 40, 46, 38, 42)

  ctx.fillStyle = theme.text
  ctx.font = '700 20px -apple-system, "PingFang SC", "Microsoft YaHei", sans-serif'
  ctx.fillText('绵小城', 92, 62)
  ctx.fillStyle = theme.muted
  ctx.font = '400 12px -apple-system, "PingFang SC", "Microsoft YaHei", sans-serif'
  ctx.fillText('智慧校园 · 成长打卡', 92, 82)

  ctx.textAlign = 'right'
  ctx.fillStyle = theme.muted
  ctx.font = '400 12px -apple-system, "PingFang SC", "Microsoft YaHei", sans-serif'
  ctx.fillText(dateText, W - 56, 66)
  ctx.textAlign = 'left'

  const copyX = mirror ? W - 56 : 56
  ctx.textAlign = mirror ? 'right' : 'left'
  ctx.fillStyle = theme.text
  ctx.font = '600 25px -apple-system, "PingFang SC", "Microsoft YaHei", sans-serif'
  ctx.fillText(fitCanvasText(ctx, name, 350), copyX, 148)
  ctx.fillStyle = theme.muted
  ctx.font = '400 13px -apple-system, "PingFang SC", "Microsoft YaHei", sans-serif'
  ctx.fillText(fitCanvasText(ctx, sub, 360), copyX, 176)

  ctx.fillStyle = theme.text
  ctx.font = '700 150px -apple-system, "PingFang SC", "Microsoft YaHei", sans-serif'
  ctx.fillText(String(score), copyX, 330)
  ctx.fillStyle = theme.muted
  ctx.font = '500 20px -apple-system, "PingFang SC", "Microsoft YaHei", sans-serif'
  ctx.fillText('成长值', copyX === 56 ? 58 : W - 52, 368)

  ctx.fillStyle = theme.accent
  ctx.font = '600 12px -apple-system, "PingFang SC", "Microsoft YaHei", sans-serif'
  ctx.fillText('KEEP GROWING', copyX === 56 ? 58 : W - 52, 398)
  ctx.textAlign = 'left'

  if (mascot) ctx.drawImage(mascot, mirror ? 56 : 452, 112, 214, 234)

  const bubbleX = mirror ? 296 : 350
  roundRect(ctx, bubbleX, 76, 240, 48, 24)
  ctx.fillStyle = theme.bubble
  ctx.shadowColor = theme.shadow
  ctx.shadowBlur = 16
  ctx.shadowOffsetY = 6
  ctx.fill()
  ctx.shadowColor = 'transparent'
  ctx.shadowBlur = 0
  ctx.shadowOffsetY = 0
  ctx.strokeStyle = theme.bubbleStroke
  ctx.lineWidth = 1.5
  ctx.stroke()
  ctx.beginPath()
  if (mirror) {
    ctx.moveTo(bubbleX + 198, 122)
    ctx.lineTo(bubbleX + 212, 138)
    ctx.lineTo(bubbleX + 182, 124)
  } else {
    ctx.moveTo(bubbleX + 42, 122)
    ctx.lineTo(bubbleX + 30, 138)
    ctx.lineTo(bubbleX + 58, 124)
  }
  ctx.closePath()
  ctx.fillStyle = theme.bubble
  ctx.fill()
  ctx.fillStyle = theme.bubbleText
  ctx.font = '500 13px -apple-system, "PingFang SC", "Microsoft YaHei", sans-serif'
  ctx.fillText('今天也在慢慢变强～', bubbleX + 18, 106)

  const panel = (y: number, h: number, fill = theme.panel, stroke = theme.panelStroke) => {
    roundRect(ctx, 48, y, W - 96, h, 20)
    ctx.fillStyle = fill
    ctx.shadowColor = theme.shadow
    ctx.shadowBlur = 20
    ctx.shadowOffsetY = 7
    ctx.fill()
    ctx.shadowColor = 'transparent'
    ctx.shadowBlur = 0
    ctx.shadowOffsetY = 0
    ctx.strokeStyle = stroke
    ctx.lineWidth = 1
    ctx.stroke()
  }

  panel(426, 108)
  const stats: [string, number][] = [
    ['成长记录', records.value.length],
    ['技能标签', profile.value?.total_skills ?? 0],
    ['项目作品', projects.value.length],
  ]
  stats.forEach(([label, value], i) => {
    const cx = 48 + ((W - 96) / 3) * i + (W - 96) / 6
    ctx.textAlign = 'center'
    ctx.fillStyle = theme.text
    ctx.font = '700 30px -apple-system, "PingFang SC", "Microsoft YaHei", sans-serif'
    ctx.fillText(String(value), cx, 480)
    ctx.fillStyle = theme.muted
    ctx.font = '400 13px -apple-system, "PingFang SC", "Microsoft YaHei", sans-serif'
    ctx.fillText(label, cx, 506)
    if (i < stats.length - 1) {
      ctx.strokeStyle = theme.divider
      ctx.beginPath()
      ctx.moveTo(48 + ((W - 96) / 3) * (i + 1), 452)
      ctx.lineTo(48 + ((W - 96) / 3) * (i + 1), 508)
      ctx.stroke()
    }
  })
  ctx.textAlign = 'left'

  panel(552, 120, theme.soft, theme.softStroke)
  ctx.fillStyle = theme.muted
  ctx.font = '500 12px -apple-system, "PingFang SC", "Microsoft YaHei", sans-serif'
  ctx.fillText('当前最强项', 76, 586)
  ctx.fillStyle = theme.text
  ctx.font = '600 23px -apple-system, "PingFang SC", "Microsoft YaHei", sans-serif'
  ctx.fillText(top?.name || '持续积累中', 76, 620)
  if (top) {
    ctx.textAlign = 'right'
    ctx.fillStyle = theme.accent
    ctx.font = '700 24px -apple-system, "PingFang SC", "Microsoft YaHei", sans-serif'
    ctx.fillText(String(Math.round(top.value)), W - 76, 620)
    ctx.textAlign = 'left'
  }
  roundRect(ctx, 76, 638, W - 152, 8, 4)
  ctx.fillStyle = theme.accentSoft
  ctx.fill()
  if (top) {
    roundRect(ctx, 76, 638, (W - 152) * Math.min(1, Math.max(0, top.value / 100)), 8, 4)
    ctx.fillStyle = theme.accent
    ctx.fill()
  }

  panel(692, 112)
  ctx.fillStyle = theme.muted
  ctx.font = '500 12px -apple-system, "PingFang SC", "Microsoft YaHei", sans-serif'
  ctx.fillText('最近记录', 76, 724)
  if (latest) {
    ctx.textAlign = 'right'
    ctx.fillStyle = theme.accent
    ctx.font = '500 12px -apple-system, "PingFang SC", "Microsoft YaHei", sans-serif'
    ctx.fillText(recordLabel(latest.type), W - 76, 724)
    ctx.textAlign = 'left'
    ctx.fillStyle = theme.text
    ctx.font = '600 20px -apple-system, "PingFang SC", "Microsoft YaHei", sans-serif'
    ctx.fillText(fitCanvasText(ctx, latest.title, W - 200), 76, 760)
    ctx.fillStyle = theme.muted
    ctx.font = '400 12px -apple-system, "PingFang SC", "Microsoft YaHei", sans-serif'
    ctx.fillText(latest.date, 76, 784)
  } else {
    ctx.fillStyle = theme.muted
    ctx.font = '400 14px -apple-system, "PingFang SC", "Microsoft YaHei", sans-serif'
    ctx.fillText('从下一条成长记录开始。', 76, 760)
  }

  const quote = insight.value || '把注意力放在下一件小事上。'
  ctx.fillStyle = theme.accent
  ctx.font = '700 34px -apple-system, "PingFang SC", "Microsoft YaHei", sans-serif'
  ctx.fillText('“', 52, 866)
  ctx.fillStyle = theme.brandText
  ctx.font = '400 15px -apple-system, "PingFang SC", "Microsoft YaHei", sans-serif'
  wrapCanvasText(ctx, quote, W - 120).slice(0, 2).forEach((line, i) => {
    ctx.fillText(line, 76, 860 + i * 23)
  })

  roundRect(ctx, 52, 926, 34, 34, 9)
  ctx.fillStyle = theme.accent
  ctx.fill()
  ctx.fillStyle = theme.brandInk
  ctx.font = '600 17px -apple-system, "PingFang SC", "Microsoft YaHei", sans-serif'
  ctx.textAlign = 'center'
  ctx.fillText('绵', 69, 949)
  ctx.textAlign = 'left'
  ctx.fillStyle = theme.brandText
  ctx.font = '600 13px -apple-system, "PingFang SC", "Microsoft YaHei", sans-serif'
  ctx.fillText('绵小城 · 学生成长档案', 98, 948)
  ctx.textAlign = 'right'
  ctx.fillStyle = theme.muted
  ctx.font = '400 11px -apple-system, "PingFang SC", "Microsoft YaHei", sans-serif'
  ctx.fillText('绵阳城市学院 · 智慧校园', W - 56, 948)
  ctx.textAlign = 'left'

  shareCardUrl.value = canvas.toDataURL('image/png')
}

async function saveShareCard() {
  if (!shareCardUrl.value) await buildShareCard()
  if (!shareCardUrl.value) return
  const a = document.createElement('a')
  a.href = shareCardUrl.value
  a.download = `绵小城-成长打卡-${new Date().toISOString().slice(0, 10)}.png`
  a.click()
}

function dataUrlToFile(dataUrl: string, filename: string) {
  const [head, body] = dataUrl.split(',')
  const mime = /data:(.*?);/.exec(head)?.[1] || 'image/png'
  const bin = atob(body)
  const bytes = new Uint8Array(bin.length)
  for (let i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i)
  return new File([bytes], filename, { type: mime })
}

async function shareToCommunity() {
  if (sharePosting.value) return
  if (!shareCardUrl.value) await buildShareCard()
  if (!shareCardUrl.value) return
  sharePosting.value = true
  try {
    const file = dataUrlToFile(shareCardUrl.value, `成长打卡-${new Date().toISOString().slice(0, 10)}.png`)
    const up = await uploadFile(file)
    await createPost({ category: '分享', title: '我的成长打卡', content: shareCaption.value, images: [up.url] })
    ElMessage.success('已分享到学习社区')
    shareVisible.value = false
  } catch (e: any) {
    ElMessage.error(e?.message || '分享失败，请稍后再试')
  } finally {
    sharePosting.value = false
  }
}

// ── 自定义布局 ──
type LayoutKey = 'radar' | 'records' | 'goals' | 'portrait' | 'skills' | 'projects'
const LAYOUT_KEY = 'mian-growth-layout-v1'
const LAYOUT_COLS: { key: 'main' | 'side'; label: string }[] = [
  { key: 'main', label: '主栏' },
  { key: 'side', label: '侧栏' },
]
const LAYOUT_SECTIONS: { key: LayoutKey; label: string; desc: string; col: 'main' | 'side' }[] = [
  { key: 'radar', label: '五维能力', desc: '雷达图', col: 'side' },
  { key: 'records', label: '成长记录', desc: '时间轴与筛选', col: 'main' },
  { key: 'portrait', label: '我的画像', desc: 'AI 学情画像', col: 'side' },
  { key: 'skills', label: '技能与兴趣', desc: 'AI 归纳的标签', col: 'side' },
  { key: 'projects', label: '项目与作品', desc: '作品集缩略', col: 'side' },
]
type LayoutState = Record<LayoutKey, { visible: boolean; order: number }>
function defaultLayout(): LayoutState {
  return {
    radar: { visible: true, order: 0 },
    records: { visible: true, order: 1 },
    goals: { visible: true, order: 0 },
    portrait: { visible: true, order: 1 },
    skills: { visible: true, order: 2 },
    projects: { visible: true, order: 3 },
  }
}
function readLayout(): LayoutState {
  const base = defaultLayout()
  try {
    const raw = localStorage.getItem(LAYOUT_KEY)
    if (!raw) return base
    const parsed = JSON.parse(raw)
    for (const s of LAYOUT_SECTIONS) {
      if (parsed?.[s.key] && typeof parsed[s.key].visible === 'boolean' && typeof parsed[s.key].order === 'number') {
        base[s.key] = { visible: parsed[s.key].visible, order: parsed[s.key].order }
      }
    }
  } catch { /* 忽略损坏的本地配置 */ }
  return base
}
const layout = reactive<LayoutState>(readLayout())
const layoutDraft = reactive<LayoutState>(readLayout())
const layoutVisible = ref(false)
function openLayoutDialog() {
  const current = defaultLayout()
  for (const s of LAYOUT_SECTIONS) Object.assign(current[s.key], layout[s.key])
  for (const s of LAYOUT_SECTIONS) Object.assign(layoutDraft[s.key], current[s.key])
  layoutVisible.value = true
}
function orderedSections(col: 'main' | 'side') {
  return LAYOUT_SECTIONS.filter((s) => s.col === col).sort((a, b) => layoutDraft[a.key].order - layoutDraft[b.key].order)
}
function moveSection(key: LayoutKey, dir: number) {
  const section = LAYOUT_SECTIONS.find((s) => s.key === key)
  if (!section) return
  const list = orderedSections(section.col)
  const idx = list.findIndex((s) => s.key === key)
  const target = list[idx + dir]
  if (!target) return
  const a = layoutDraft[key].order
  layoutDraft[key].order = layoutDraft[target.key].order
  layoutDraft[target.key].order = a
}
function resetLayoutDraft() {
  const d = defaultLayout()
  for (const s of LAYOUT_SECTIONS) Object.assign(layoutDraft[s.key], d[s.key])
}
function saveLayout() {
  for (const s of LAYOUT_SECTIONS) Object.assign(layout[s.key], layoutDraft[s.key])
  try { localStorage.setItem(LAYOUT_KEY, JSON.stringify(layout)) } catch { /* 本地存储不可用 */ }
  layoutVisible.value = false
  ElMessage.success('布局已保存')
}

async function loadResumes() {
  try { resumes.value = await getResumes() } catch { /* 简历接口失败不挡成长页 */ }
}

async function load() {
  if (isMobile.value) {
    void router.replace('/student/schedule?tab=growth')
    return
  }
  loading.value = true
  try {
    const [p, r, pr, g, pt, rs] = await Promise.allSettled([
      getGrowthProfile(), getGrowthRecords(), getProjects(), getGoals(), getMyPortrait(), getResumes(),
    ])
    if (p.status === 'fulfilled') profile.value = p.value
    if (r.status === 'fulfilled') records.value = r.value
    if (pr.status === 'fulfilled') projects.value = pr.value
    if (g.status === 'fulfilled') goals.value = g.value
    if (pt.status === 'fulfilled') portrait.value = pt.value
    if (rs.status === 'fulfilled') resumes.value = rs.value
  } finally {
    loading.value = false
  }
  applyCareerQueryTab()
  applyUiActionQuery()
}

watch(() => route.query.tab, () => { if (!loading.value) applyCareerQueryTab() })
watch(() => route.query.dialog, () => { if (!loading.value) applyUiActionQuery() })

onMounted(load)
</script>

<style scoped>
.stu-growth {
  height: 100%;
  overflow-y: auto;
  box-sizing: border-box;
  overscroll-behavior-y: contain;
}
.growth-stats { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 16px; margin-bottom: 18px; }

/* ── 简历工坊：成长档案 → 可投递简历 ── */
.resume-studio {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 16px;
  padding: 18px 20px 20px;
  margin-bottom: 18px;
  border: 1px solid #e6ebff;
  border-radius: 18px;
  background:
    radial-gradient(120% 180% at 0% 0%, #eef2ff 0%, rgba(238, 242, 255, 0) 55%),
    linear-gradient(100deg, #fbfcff 0%, #fff 62%);
  overflow: hidden;
  scroll-margin-top: 112px;
}
.resume-studio-head {
  display: flex;
  align-items: center;
  gap: 16px;
}
.resume-studio-workspace {
  padding-top: 16px;
  border-top: 1px solid rgba(77, 107, 254, .12);
}
html.dark .resume-studio-workspace { border-top-color: var(--stu-border, #2a2f39); }
.resume-studio-icon {
  flex: none;
  width: 46px; height: 46px;
  border-radius: 14px;
  display: inline-flex; align-items: center; justify-content: center;
  color: #fff;
  background: linear-gradient(135deg, #4d6bfe, #7c5cff);
  box-shadow: 0 6px 16px rgba(77, 107, 254, .26);
}
.resume-studio-main { flex: 1; min-width: 0; }
.resume-studio-title { display: flex; align-items: center; gap: 8px; }
.resume-studio-title h2 {
  margin: 0; font-size: 16px; font-weight: 700; letter-spacing: -.01em;
  color: var(--stu-ink, #111318);
}
.resume-studio-badge {
  padding: 2px 8px; border-radius: 999px;
  background: rgba(77, 107, 254, .1);
  font-size: 10.5px; font-weight: 600; color: #3d56d6;
}
.resume-studio-main > p {
  margin: 6px 0 0; max-width: 620px;
  font-size: 12.5px; line-height: 1.6; color: var(--stu-muted, #6b7280);
}
.resume-studio-feats { display: flex; flex-wrap: wrap; gap: 14px; margin-top: 9px; }
.resume-studio-feats span {
  display: inline-flex; align-items: center; gap: 6px;
  font-size: 11.5px; color: var(--stu-ink-2, #374151);
}
.resume-studio-feats span::before {
  content: ''; width: 5px; height: 5px; border-radius: 50%;
  background: #4d6bfe;
}
.resume-studio-side {
  flex: none; display: flex; flex-direction: column; align-items: flex-end; gap: 6px;
}
.resume-studio-count { margin: 0; font-size: 11.5px; color: var(--stu-muted, #6b7280); }
.resume-studio-count b {
  margin-right: 2px;
  font-size: 20px; font-weight: 700; color: var(--stu-ink, #111318);
  font-variant-numeric: tabular-nums;
}
.resume-studio-count.is-empty { color: var(--stu-subtle, #9aa0a6); }
.resume-studio-latest {
  margin: 0; max-width: 220px;
  overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
  font-size: 11px; color: var(--stu-subtle, #9aa0a6);
}
.resume-studio-side :deep(.stu-btn) { margin-top: 2px; }

.career-rank-standalone {
  margin: -4px 0 18px;
  scroll-margin-top: 112px;
}
html.dark .resume-studio {
  border-color: var(--stu-border, #2a2f39);
  background:
    radial-gradient(120% 180% at 0% 0%, rgba(77, 107, 254, .16) 0%, rgba(77, 107, 254, 0) 58%),
    var(--stu-surface, #1a1d23);
}
html.dark .resume-studio-badge {
  background: rgba(127, 150, 255, .16);
  color: #aab9ff;
}
html.dark .record-pager button {
  background: var(--stu-surface, #1a1d23);
  border-color: var(--stu-border, #2a2f39);
  color: var(--stu-ink-2, #c6ccd5);
}
html.dark .record-pager button:hover:not(:disabled) { background: #22272f; }
/* StuButton 的 primary 用 --stu-ink 做底，深色下会翻成白底白字，页内两处主按钮改品牌蓝 */
html.dark .resume-studio-side :deep(.stu-btn.is-primary),
html.dark :deep(.stu-page-head-actions .stu-btn.is-primary) {
  background: #4d6bfe;
  color: #fff;
}
.portrait-grid { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 8px; }
.portrait-grid div { background: #f7f8fa; border-radius: 10px; padding: 10px; display: flex; flex-direction: column; gap: 4px; }
.portrait-grid span { color: #6b7280; font-size: 12px; }
.portrait-grid b { color: #111318; font-size: 20px; }
.portrait-insights { margin: 10px 0 0; padding-left: 18px; color: #374151; font-size: 13px; line-height: 1.7; }
.growth-grid { display: grid; grid-template-columns: minmax(0, 1.5fr) minmax(320px, .9fr); gap: 16px; align-items: start; }
.growth-main, .growth-side { display: flex; flex-direction: column; gap: 16px; }
.growth-link { border: 0; background: none; color: var(--stu-primary, #4d6bfe); font-size: 12px; cursor: pointer; white-space: nowrap; }

/* 成长记录分页：夹在标题与「管理全部」之间 */
.record-pager { display: inline-flex; align-items: center; gap: 2px; margin-right: 8px; }
.record-pager button {
  width: 24px; height: 24px;
  display: inline-flex; align-items: center; justify-content: center;
  border: 1px solid var(--stu-border, #e9ebee); border-radius: 7px;
  background: var(--stu-surface, #fff); color: var(--stu-ink-2, #374151);
  font-size: 13px; line-height: 1; font-family: inherit; cursor: pointer;
  transition: background .15s, border-color .15s;
}
.record-pager button:hover:not(:disabled) { background: #f7f8fa; border-color: var(--stu-border-strong, #dfe3e8); }
.record-pager button:disabled { opacity: .38; cursor: default; }
.record-pager-info { padding: 0 5px; font-size: 11.5px; color: var(--stu-subtle, #9aa0a6); font-variant-numeric: tabular-nums; }
.record-pager-info b { color: var(--stu-ink, #111318); font-weight: 600; }
/* ── 五维能力：雷达图 + 维度明细 ── */
.radar-level { padding: 3px 9px; border-radius: 999px; font-size: 11px; font-weight: 600; }
.radar-level.is-strong { background: #ecfdf3; color: #15803d; }
.radar-level.is-good { background: #eef2ff; color: #3d56d6; }
.radar-level.is-mid { background: #fffaeb; color: #b45309; }
.radar-level.is-weak { background: #fef3f2; color: #b42318; }

.radar-wrap { display: flex; align-items: center; gap: 14px; }
.radar-chart { flex: none; width: 240px; }
.radar-wrap-side { justify-content: center; }
.radar-side-card .radar-chart-side { width: 188px; }
.radar-chart svg { display: block; width: 100%; height: auto; overflow: visible; }
.radar-grid, .radar-axis { fill: none; stroke: #eef1f5; stroke-width: 1; }
.radar-area { fill: rgba(77, 107, 254, .14); }
.radar-line { fill: none; stroke: #4d6bfe; stroke-width: 2; stroke-linejoin: round; }
.radar-dot { fill: #fff; stroke: #4d6bfe; stroke-width: 2; transition: r .15s ease, fill .15s ease; }
.radar-dot.on { fill: #4d6bfe; }
.radar-label { fill: var(--stu-muted, #6b7280); font-size: 10.5px; }
.radar-label.on { fill: #4d6bfe; font-weight: 600; }

.radar-dims { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 2px; }
.radar-dim {
  display: flex; flex-direction: column; gap: 5px;
  width: 100%; padding: 5px 7px;
  border: 0; border-radius: 8px;
  background: transparent; font-family: inherit; text-align: left;
  cursor: default; transition: background .15s ease;
}
.radar-dim.on { background: #f6f8ff; }
.radar-dim-top { display: flex; align-items: baseline; gap: 6px; }
.radar-dim-name { font-size: 12.5px; color: var(--stu-ink-2, #374151); }
.radar-dim-tag { padding: 0 5px; border-radius: 4px; font-size: 9.5px; font-style: normal; line-height: 15px; }
.radar-dim-tag.is-strong { background: #ecfdf3; color: #15803d; }
.radar-dim-tag.is-good { background: #eef2ff; color: #3d56d6; }
.radar-dim-tag.is-mid { background: #fffaeb; color: #b45309; }
.radar-dim-tag.is-weak { background: #fef3f2; color: #b42318; }
.radar-dim-top b {
  margin-left: auto; font-size: 12.5px; font-weight: 700;
  color: var(--stu-ink, #111318); font-variant-numeric: tabular-nums;
}
.radar-track { height: 5px; border-radius: 999px; background: #f1f3f5; overflow: hidden; }
.radar-track i {
  display: block; height: 100%; border-radius: inherit;
  background: linear-gradient(90deg, #4d6bfe, #7c5cff);
  transition: width .5s var(--stu-ease, cubic-bezier(.2, .8, .2, 1));
}

.radar-foot { margin-top: 12px; padding-top: 11px; border-top: 1px solid #f1f2f4; }
.radar-insight { margin: 0; font-size: 12px; line-height: 1.6; color: var(--stu-ink-2, #374151); }
.radar-source { margin: 4px 0 0; font-size: 11px; line-height: 1.5; color: var(--stu-subtle, #9aa0a6); }

/* 1024 基线：左栏卡片约 440px，雷达与明细改上下排，避免明细条被压到 150px */
@media (max-width: 1199px) {
  .radar-wrap { flex-direction: column; align-items: stretch; gap: 10px; }
  .radar-chart { width: 220px; align-self: center; }
}

html.dark .radar-grid,
html.dark .radar-axis { stroke: #2a2f39; }
html.dark .radar-dim.on { background: #22272f; }
html.dark .radar-dim-name { color: #c6ccd5; }
html.dark .radar-track { background: #262b34; }
html.dark .radar-foot { border-top-color: #262b34; }
html.dark .radar-level.is-strong,
html.dark .radar-dim-tag.is-strong { background: rgba(22, 163, 74, .16); color: #7fd3a0; }
html.dark .radar-level.is-good,
html.dark .radar-dim-tag.is-good { background: rgba(77, 107, 254, .18); color: #aab9ff; }
html.dark .radar-level.is-mid,
html.dark .radar-dim-tag.is-mid { background: rgba(217, 119, 6, .18); color: #f3c77a; }
html.dark .radar-level.is-weak,
html.dark .radar-dim-tag.is-weak { background: rgba(220, 38, 38, .16); color: #f1998f; }

.goal-track { height: 7px; border-radius: 999px; background: #f1f3f5; overflow: hidden; }
.goal-track i { display: block; height: 100%; border-radius: inherit; background: linear-gradient(90deg, #4d6bfe, #7c5cff); }
.record-row { display: flex; align-items: flex-start; gap: 12px; padding: 11px 0; border-top: 1px solid #f1f2f4; }
.record-row:first-child { border-top: 0; }
.record-main { flex: 1; min-width: 0; }
.record-main b { font-size: 13.5px; color: var(--stu-ink, #111318); }
.record-main p { margin: 3px 0 0; font-size: 12px; line-height: 1.5; color: var(--stu-muted, #6b7280); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.record-date { flex: 0 0 auto; font-size: 11.5px; color: var(--stu-subtle, #9aa0a6); }
.goal-row { padding: 10px 0; border-top: 1px solid #f1f2f4; }
.goal-row:first-child { border-top: 0; }
.goal-top { display: flex; justify-content: space-between; gap: 8px; font-size: 12.5px; color: var(--stu-ink-2, #374151); margin-bottom: 6px; }
.goal-top b { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.goal-row em { display: block; margin-top: 5px; font-style: normal; font-size: 11px; color: var(--stu-subtle, #9aa0a6); }
.tag-wrap { display: flex; flex-wrap: wrap; gap: 6px; }
.growth-quiet { font-size: 12px; color: var(--stu-subtle, #9aa0a6); }
.project-row { display: flex; align-items: center; gap: 10px; padding: 9px 0; border-top: 1px solid #f1f2f4; }
.project-row:first-child { border-top: 0; }
.project-thumb {
  position: relative; flex: none;
  width: 58px; height: 44px;
  border-radius: 9px; overflow: hidden;
  display: flex; align-items: center; justify-content: center;
  background: linear-gradient(135deg, #eef2ff, #f6f2ff);
}
.project-thumb.is-empty span { font-size: 17px; font-weight: 700; color: #7c8cf8; }
.project-thumb :deep(.el-image) { width: 100%; height: 100%; display: block; }
.project-thumb :deep(img) { width: 100%; height: 100%; object-fit: cover; display: block; }
.project-thumb-count {
  position: absolute; right: 3px; bottom: 3px;
  padding: 0 4px; border-radius: 5px;
  background: rgba(17, 19, 24, .55); color: #fff;
  font-size: 9px; font-style: normal; line-height: 15px;
}
.project-main { flex: 1; min-width: 0; }
.project-main b {
  display: block; font-size: 13px; color: var(--stu-ink, #111318);
  overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
}
.project-main p {
  margin: 3px 0 0; font-size: 11.5px; color: var(--stu-muted, #6b7280);
  overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
}
html.dark .project-thumb { background: rgba(77, 107, 254, .16); }
html.dark .project-thumb.is-empty span { color: #aab9ff; }

/* ===== 成长档案抬头吸顶 ===== */
.stu-app .stu-growth { padding-top: 0; }
.stu-growth :deep(.stu-page-head) {
  position: sticky;
  top: 0;
  z-index: 30;
  padding: 24px 0 12px;
  margin-bottom: 14px;
  background: var(--stu-bg, #fff);
  border-bottom: 1px solid var(--stu-border, #e9ebee);
}

/* ===== 档案完整度 ===== */
.growth-complete {
  display: flex;
  align-items: center;
  gap: 16px;
  margin-bottom: 18px;
  border-color: var(--stu-border, #e9ebee);
  background: linear-gradient(110deg, #fbfcff 0%, #fff 58%);
}
.gc-ring { position: relative; width: 58px; height: 58px; flex: none; }
.gc-ring svg { width: 58px; height: 58px; display: block; }
.gc-track { fill: none; stroke: var(--stu-border, #e9ebee); stroke-width: 5; }
.gc-value { fill: none; stroke: var(--stu-primary, #4d6bfe); stroke-width: 5; stroke-linecap: round; transition: stroke-dasharray .4s var(--stu-ease, ease); }
.gc-ring b {
  position: absolute; inset: 0;
  display: grid; place-items: center;
  font-size: 12.5px; font-weight: 700;
  color: var(--stu-ink, #111318);
  font-variant-numeric: tabular-nums;
}
.gc-main { flex: 1; min-width: 0; }
.gc-title { display: flex; align-items: baseline; gap: 8px; }
.gc-title b { font-size: 15px; font-weight: 700; color: var(--stu-ink, #111318); }
.gc-title span { font-size: 11.5px; color: var(--stu-warning, #d97706); }
.gc-title span.is-done { color: var(--stu-success, #16a34a); }
.gc-main > p { margin: 3px 0 0; font-size: 12px; line-height: 1.5; color: var(--stu-muted, #6b7280); }
.gc-actions { display: flex; align-items: center; flex-wrap: wrap; gap: 6px; margin-top: 8px; }
.gc-actions button {
  height: 26px; padding: 0 9px;
  border: 0; border-radius: 7px;
  background: var(--stu-primary-weak, #eef2ff);
  color: var(--stu-primary, #4d6bfe);
  font-family: inherit; font-size: 11.5px; font-weight: 600;
  cursor: pointer;
}
.gc-actions button:hover { filter: brightness(.97); }
.gc-complete-note { font-size: 11.5px; color: var(--stu-success, #16a34a); }

/* ===== 成长记录：筛选 / 搜索 / 时间轴 ===== */
.record-tools {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  margin: 2px 0 10px;
  flex-wrap: wrap;
}
.record-filters { display: flex; align-items: center; flex-wrap: wrap; gap: 4px; }
.record-filter {
  height: 26px; padding: 0 9px;
  border: 0; border-radius: 999px;
  background: transparent;
  color: var(--stu-muted, #6b7280);
  font-family: inherit; font-size: 11.5px;
  cursor: pointer;
}
.record-filter em {
  margin-left: 4px;
  font-style: normal;
  font-size: 10.5px;
  color: var(--stu-subtle, #9aa0a6);
}
.record-filter:hover { background: var(--stu-surface-soft, #f5f6f8); }
.record-filter.is-on { background: var(--stu-primary-weak, #eef2ff); color: var(--stu-primary, #4d6bfe); font-weight: 600; }
.record-filter.is-on em { color: var(--stu-primary, #4d6bfe); }
.record-search { width: 190px; }
.record-search-box { position: relative; width: 190px; }
.record-search-box :deep(.sap) { right: auto; width: 320px; }
.record-timeline { position: relative; }
.record-group + .record-group { margin-top: 10px; }
.record-month {
  margin: 0 0 6px 22px;
  font-size: 11px;
  color: var(--stu-subtle, #9aa0a6);
  font-variant-numeric: tabular-nums;
}
.record-item { position: relative; display: flex; gap: 10px; padding-bottom: 12px; }
.record-item::before {
  content: "";
  position: absolute; left: 7px; top: 15px; bottom: -2px;
  width: 1px;
  background: var(--stu-border, #e9ebee);
}
.record-group .record-item:last-child::before { display: none; }
.record-axis {
  position: relative; z-index: 1;
  width: 15px; flex: none;
  display: flex; justify-content: center;
  padding-top: 5px;
}
.record-axis i {
  width: 7px; height: 7px; border-radius: 50%;
  background: var(--stu-primary, #4d6bfe);
  box-shadow: 0 0 0 3px var(--stu-primary-weak, #eef2ff);
}
.record-axis i.is-honor { background: #d97706; box-shadow: 0 0 0 3px #fef3c7; }
.record-axis i.is-competition { background: #dc2626; box-shadow: 0 0 0 3px #fee2e2; }
.record-axis i.is-practice { background: #16a34a; box-shadow: 0 0 0 3px #dcfce7; }
.record-axis i.is-paper { background: #4d6bfe; box-shadow: 0 0 0 3px #e0e7ff; }
.record-axis i.is-achievement { background: #7c5cff; box-shadow: 0 0 0 3px #ede9fe; }
.record-card {
  flex: 1; min-width: 0;
  display: flex; align-items: flex-start; gap: 10px;
  padding: 8px 10px;
  border: 1px solid var(--stu-border, #e9ebee);
  border-radius: 9px;
  background: var(--stu-surface-soft, #fbfcfe);
  transition: border-color .2s ease, background .2s ease;
}
.record-card:hover { border-color: var(--stu-border-strong, #dfe3e8); background: var(--stu-surface, #fff); }
.record-info { flex: 1; min-width: 0; }
.record-top { display: flex; align-items: center; gap: 8px; min-width: 0; }
.record-top .record-date { margin-left: auto; flex: none; font-size: 11px; color: var(--stu-subtle, #9aa0a6); }
.record-info > b {
  display: block;
  margin-top: 4px;
  font-size: 13px; font-weight: 600;
  color: var(--stu-ink, #111318);
  overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
}
.record-info > p {
  margin: 3px 0 0;
  font-size: 11.5px; line-height: 1.5;
  color: var(--stu-muted, #6b7280);
  display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical;
  overflow: hidden;
}
.record-thumb { width: 68px; height: 48px; flex: none; border-radius: 7px; overflow: hidden; }
.record-empty-filter {
  padding: 22px 0;
  text-align: center;
  font-size: 12px;
  color: var(--stu-subtle, #9aa0a6);
}


html.dark .growth-complete {
  background: linear-gradient(110deg, #1d2130 0%, #1a1d23 58%);
  border-color: var(--stu-border, #2a2f39);
}

/* ===== 成长档案弹窗（打卡名片 / 记录成长 / 自定义布局） ===== */
.growth-modal-mask {
  position: fixed;
  inset: 0;
  z-index: 4000;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 24px;
  background: rgba(15, 23, 42, .48);
  -webkit-backdrop-filter: blur(6px);
  backdrop-filter: blur(6px);
  overflow-y: auto;
  animation: growth-mask-in .18s ease both;
}
.growth-modal {
  --gm-bg: #fff;
  --gm-text: #111318;
  --gm-muted: #6b7280;
  --gm-subtle: #9aa0a6;
  --gm-border: #e9ebee;
  --gm-fill: #f7f8fa;
  --gm-brand: #4d6bfe;
  --gm-brand-weak: #eef2ff;
  width: min(560px, calc(100vw - 32px));
  max-height: calc(100vh - 48px);
  overflow-y: auto;
  border: 1px solid var(--gm-border);
  border-radius: 20px;
  background: var(--gm-bg);
  color: var(--gm-text);
  box-shadow: 0 30px 80px rgba(15, 23, 42, .28);
  animation: growth-modal-in .24s cubic-bezier(.2, .8, .2, 1) both;
}
.growth-modal.record-modal { width: min(620px, calc(100vw - 32px)); }
.growth-modal.share-modal { width: min(430px, calc(100vw - 32px)); }
.growth-modal.layout-modal { width: min(580px, calc(100vw - 32px)); }
html.dark .growth-modal {
  --gm-bg: #1a1d23;
  --gm-text: #e8eaee;
  --gm-muted: #9aa3af;
  --gm-subtle: #727b87;
  --gm-border: #2a2f39;
  --gm-fill: #22262e;
  --gm-brand: #7f96ff;
  --gm-brand-weak: rgba(77, 107, 254, .18);
  box-shadow: 0 30px 80px rgba(0, 0, 0, .5);
}
.gm-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 14px;
  padding: 22px 24px 16px;
  border-bottom: 1px solid var(--gm-border);
  background: linear-gradient(135deg, #f4f7ff 0%, #fff 62%);
}
html.dark .gm-head { background: linear-gradient(135deg, #20263a 0%, #1a1d23 62%); }
.gm-heading { min-width: 0; }
.gm-eyebrow {
  display: block;
  margin-bottom: 6px;
  font-size: 10.5px;
  font-weight: 700;
  letter-spacing: .16em;
  color: var(--gm-brand);
}
.gm-heading h2 { margin: 0; font-size: 22px; line-height: 1.2; font-weight: 720; letter-spacing: -.02em; }
.gm-heading p { margin: 5px 0 0; font-size: 12.5px; line-height: 1.5; color: var(--gm-muted); }
.gm-close {
  flex: none;
  width: 30px; height: 30px;
  border: 1px solid var(--gm-border);
  border-radius: 50%;
  background: var(--gm-bg);
  color: var(--gm-muted);
  font-size: 19px;
  line-height: 1;
  cursor: pointer;
}
.gm-close:hover { color: var(--gm-text); background: var(--gm-fill); }

.record-type-grid {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 7px;
  padding: 18px 24px 0;
}
.record-type {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 2px;
  padding: 10px 4px 8px;
  border: 1px solid var(--gm-border);
  border-radius: 11px;
  background: var(--gm-bg);
  color: var(--gm-text);
  cursor: pointer;
  transition: border-color .18s ease, background .18s ease, transform .18s ease;
}
.record-type:hover { border-color: #c7d3ff; transform: translateY(-1px); }
.record-type.is-on { border-color: var(--gm-brand); background: var(--gm-brand-weak); box-shadow: 0 0 0 2px var(--gm-brand-weak); }
.record-type-emoji { font-size: 20px; line-height: 1.2; }
.record-type b { font-size: 12px; font-weight: 600; }
.record-type em { font-style: normal; font-size: 10.5px; color: var(--gm-muted); white-space: nowrap; }

.gm-field { display: flex; flex-direction: column; gap: 6px; margin: 14px 24px 0; }
.gm-field > span { font-size: 11.5px; font-weight: 600; color: var(--gm-muted); }
.gm-field input,
.gm-field textarea {
  width: 100%;
  box-sizing: border-box;
  padding: 10px 12px;
  border: 1px solid var(--gm-border);
  border-radius: 9px;
  background: var(--gm-bg);
  color: var(--gm-text);
  font-family: inherit;
  font-size: 13px;
  outline: none;
  transition: border-color .18s ease, box-shadow .18s ease;
}
.gm-field textarea { resize: vertical; min-height: 86px; line-height: 1.6; }
.gm-field input:focus,
.gm-field textarea:focus { border-color: var(--gm-brand); box-shadow: 0 0 0 3px var(--gm-brand-weak); }
.gm-field input::placeholder,
.gm-field textarea::placeholder { color: var(--gm-subtle); }
.gm-input-wrap { position: relative; }
.gm-input-wrap input,
.gm-input-wrap textarea { padding-right: 52px; }
.gm-input-wrap textarea { padding-bottom: 24px; }
.gm-input-wrap > em {
  position: absolute;
  right: 10px;
  bottom: 9px;
  font-style: normal;
  font-size: 10.5px;
  color: var(--gm-subtle);
  pointer-events: none;
}
.gm-row { display: grid; grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); gap: 12px; }
.gm-row .gm-field { margin-left: 0; margin-right: 0; }
.gm-tip {
  margin: 14px 24px 0 0;
  padding: 9px 11px;
  border-radius: 9px;
  background: var(--gm-brand-weak);
}
.gm-tip > span { display: block; font-size: 11px; font-weight: 600; color: var(--gm-brand); }
.gm-tip p { margin: 3px 0 0; font-size: 11px; line-height: 1.5; color: var(--gm-muted); }
.gm-foot {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 20px;
  padding: 16px 24px 20px;
  border-top: 1px solid var(--gm-border);
}
.gm-spacer { flex: 1; }
.gm-btn {
  height: 36px;
  padding: 0 16px;
  border: 1px solid transparent;
  border-radius: 9px;
  font-family: inherit;
  font-size: 12.5px;
  font-weight: 600;
  cursor: pointer;
  transition: background .18s ease, border-color .18s ease, opacity .18s ease;
}
.gm-btn.ghost { border-color: var(--gm-border); background: transparent; color: var(--gm-muted); }
.gm-btn.ghost:hover { background: var(--gm-fill); color: var(--gm-text); }
.gm-btn.soft { background: var(--gm-brand-weak); color: var(--gm-brand); }
.gm-btn.soft:hover { filter: brightness(.97); }
.gm-btn.primary { background: var(--gm-brand); color: #fff; }
.gm-btn.primary:hover { filter: brightness(.96); }
.gm-btn:disabled { opacity: .45; cursor: default; }

.share-style { color: var(--gm-brand); font-weight: 600; }
.share-preview { padding: 18px 24px 0; }
.share-preview img {
  display: block;
  width: 100%;
  max-height: 56vh;
  object-fit: contain;
  border-radius: 14px;
  background: #eef6ff;
  border: 1px solid #e6eefb;
  box-shadow: 0 12px 30px rgba(15, 23, 42, .10);
}
.share-loading { height: 320px; display: grid; place-items: center; font-size: 12px; color: var(--gm-muted); }

.layout-groups {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 20px;
  padding: 4px 24px 0;
}
.layout-group h3 { margin: 14px 0 4px; font-size: 11.5px; font-weight: 600; color: var(--gm-muted); }
.layout-row {
  display: flex;
  align-items: center;
  gap: 8px;
  min-height: 40px;
  border-top: 1px solid var(--gm-border);
}
.layout-group .layout-row:first-of-type { border-top: 0; }
.layout-check { display: flex; align-items: center; gap: 7px; flex: 1; min-width: 0; cursor: pointer; }
.layout-check input { width: 14px; height: 14px; accent-color: var(--gm-brand); flex: none; }
.layout-name { font-size: 12.5px; color: var(--gm-text); white-space: nowrap; }
.layout-check em { margin-left: auto; font-style: normal; font-size: 10.5px; color: var(--gm-subtle); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.layout-arrows { display: flex; gap: 3px; flex: none; }
.layout-arrows button {
  width: 24px; height: 24px;
  border: 1px solid var(--gm-border);
  border-radius: 6px;
  background: transparent;
  color: var(--gm-muted);
  font-size: 12px;
  line-height: 1;
  cursor: pointer;
}
.layout-arrows button:hover:not(:disabled) { background: var(--gm-fill); color: var(--gm-text); }
.layout-arrows button:disabled { opacity: .3; cursor: default; }
.layout-note { margin: 10px 24px 0; font-size: 11px; line-height: 1.5; color: var(--gm-subtle); }
.layout-foot { justify-content: flex-start; }

@keyframes growth-mask-in { from { opacity: 0; } to { opacity: 1; } }
@keyframes growth-modal-in {
  from { opacity: 0; transform: translateY(14px) scale(.98); }
  to { opacity: 1; transform: translateY(0) scale(1); }
}
@media (max-width: 640px) {
  .growth-modal-mask { padding: 10px; align-items: flex-end; }
  .growth-modal { width: 100%; max-height: calc(100vh - 20px); border-radius: 18px; }
  .gm-head { padding: 18px 18px 14px; }
  .record-type-grid { grid-template-columns: repeat(3, minmax(0, 1fr)); padding: 14px 18px 0; }
  .gm-field, .gm-row .gm-field { margin-left: 18px; margin-right: 18px; }
  .gm-row { grid-template-columns: minmax(0, 1fr); gap: 0; padding: 0 18px; }
  .gm-row .gm-field { margin-left: 0; margin-right: 0; }
  .gm-tip { margin: 10px 18px 0; }
  .gm-foot { padding: 14px 18px 18px; }
  .layout-groups { grid-template-columns: minmax(0, 1fr); padding: 0 18px; gap: 0; }
  .layout-note { margin-left: 18px; margin-right: 18px; }
  .share-preview { padding: 14px 18px 0; }
}


/* ===== 成长页鼠标悬停 / 点击反馈 ===== */
.stat-link {
  display: block;
  width: 100%;
  padding: 0;
  border: 0;
  background: none;
  color: inherit;
  font: inherit;
  text-align: left;
  cursor: pointer;
  border-radius: var(--stu-radius-md, 14px);
  transition: transform .18s var(--stu-ease, ease), box-shadow .18s var(--stu-ease, ease);
}
.stat-link :deep(.stu-stat) { height: 100%; transition: box-shadow .18s ease; }
.stat-link:hover { transform: translateY(-2px); }
.stat-link:hover :deep(.stu-stat) { box-shadow: 0 10px 24px rgba(17, 19, 24, .08); }
.stat-link:focus-visible { outline: 2px solid var(--stu-primary, #4d6bfe); outline-offset: 2px; }

.radar-dim { cursor: pointer; }
.project-row.is-clickable,
.goal-row.is-clickable {
  cursor: pointer;
  padding-left: 6px;
  padding-right: 6px;
  margin-left: -6px;
  margin-right: -6px;
  border-radius: 8px;
  transition: background .18s ease, transform .18s ease;
}
.project-row.is-clickable:hover,
.goal-row.is-clickable:hover { background: var(--stu-surface-soft, #f7f8fa); }
.project-row.is-clickable:active,
.goal-row.is-clickable:active { transform: scale(.995); }
.project-row.is-clickable:focus-visible,
.goal-row.is-clickable:focus-visible { outline: 2px solid var(--stu-primary, #4d6bfe); outline-offset: 1px; }
.project-row.is-clickable::after {
  content: "→";
  margin-left: auto;
  flex: none;
  color: var(--stu-primary, #4d6bfe);
  font-size: 13px;
  opacity: 0;
  transform: translateX(-3px);
  transition: opacity .18s ease, transform .18s ease;
}
.project-row.is-clickable:hover::after { opacity: 1; transform: translateX(0); }
.project-row.is-clickable:hover .project-main b { color: var(--stu-primary, #4d6bfe); }

.skill-link {
  display: inline-flex;
  padding: 0;
  border: 0;
  background: none;
  font: inherit;
  cursor: pointer;
  border-radius: 999px;
  transition: transform .16s ease;
}
.skill-link:hover { transform: translateY(-1px); }
.skill-link:hover :deep(.stu-chip) { background: var(--stu-primary-weak, #eef2ff); color: var(--stu-primary, #4d6bfe); }
.skill-link:focus-visible { outline: 2px solid var(--stu-primary, #4d6bfe); outline-offset: 2px; }

.portrait-grid div { transition: background .18s ease, transform .18s ease; }
.portrait-grid div:hover { background: var(--stu-primary-weak, #eef2ff); transform: translateY(-1px); }

.resume-studio { transition: border-color .2s ease, box-shadow .2s ease; }
.resume-studio:hover { border-color: #c9d8ff; box-shadow: 0 12px 28px rgba(77, 107, 254, .08); }

.record-card.is-clickable {
  cursor: pointer;
  transition: transform .18s var(--stu-ease, ease), box-shadow .18s ease, border-color .18s ease, background .18s ease;
}
.record-card.is-clickable:hover {
  transform: translateY(-1px);
  box-shadow: 0 8px 20px rgba(17, 19, 24, .06);
  border-color: var(--stu-border-strong, #dfe3e8);
  background: var(--stu-surface, #fff);
}
.record-card.is-clickable:active { transform: scale(.997); }
.record-card.is-clickable:focus-visible { outline: 2px solid var(--stu-primary, #4d6bfe); outline-offset: 1px; }
.record-open {
  flex: none;
  margin-left: 2px;
  font-size: 11px;
  color: var(--stu-primary, #4d6bfe);
  opacity: 0;
  transform: translateX(-3px);
  transition: opacity .18s ease, transform .18s ease;
}
.record-card.is-clickable:hover .record-open,
.record-card.is-clickable:focus-visible .record-open { opacity: 1; transform: translateX(0); }

.record-detail-modal { width: min(540px, calc(100vw - 32px)); }
.rd-body { padding: 20px 24px 4px; }
.rd-desc { margin: 0; font-size: 14px; line-height: 1.8; color: var(--gm-text, #111318); white-space: pre-wrap; }
.rd-quiet { margin: 0; font-size: 13px; color: var(--gm-muted, #6b7280); }
.rd-media { margin-top: 16px; border-radius: 12px; overflow: hidden; background: var(--gm-fill, #f7f8fa); }
.rd-media :deep(img) { display: block; width: 100%; max-height: 50vh; object-fit: contain; }
.rd-file {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  margin-top: 16px;
  color: var(--gm-brand, #4d6bfe);
  font-size: 13px;
  font-weight: 600;
  text-decoration: none;
}
.rd-file:hover { text-decoration: underline; }

</style>