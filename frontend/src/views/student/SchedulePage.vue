<template>
  <div ref="pageEl" class="schedule-page" :class="{ 'has-subpage': isMobile && activeTab !== 'home' }"
      @touchstart.passive="pull.onStart"
      @touchmove="pull.onMove"
      @touchend="pull.onEnd"
      @touchcancel="pull.onCancel"
    >
    <!-- 移动端下拉刷新：吉祥物指示器（与教师端首页 / 学生工作台共用同一模块） -->
    <PullRefreshIndicator :indicator-style="pull.indicatorStyle" :active="pull.active" />

    <!-- ===== 移动端：驾驶舱主页（成长总览 + 内置学业功能区，子页面入口） =====
         主页**刻意放在 <Transition> 之外**：这样它永远收不到 enter/leave 类，
         任何时刻都不会有动画 —— 进子页时被子页盖住，返回时子页滑走即露出主页。
         （此前主页与子页是同一个 <Transition> 的两个互斥分支，导致「返回主页」时
         主页作为进场页从右侧滑入，看起来像「主页面有滑出动画」，已按此结构消除。）
         桌面端不渲染本块（!isMobile），由下面的 .content-row 承载两栏布局。 -->
    <!-- 主页固定 Head（v4.1）：与子页同规格——48px fixed + 同底色 + 滚动阴影线，
         保证「学业中心」标题始终在视口顶部；滚动区由 .dashboard-home 让出高度 -->
    <div v-if="isMobile && activeTab === 'home'" class="home-bar">
      <div class="sp-title-wrap">
        <span class="sp-title">学业中心</span>
      </div>
    </div>
    <div v-if="isMobile && activeTab === 'home'" class="dashboard-home">
      <GrowthDashboard
        ref="dashboardRef"
        :courses="courses"
        :current-week="currentWeek"
        :period-times="periodTimes"
        :is-holiday="isHoliday"
        :courses-loading="!scheduleReady"
        @open="openSubPage"
      />
    </div>
    <!-- ===== 内容区：移动端子页面 / 桌面端两栏布局 =====
         只有本块参与过渡（覆盖式：从右滑入 / 原路向右滑出），主页在 Transition 之外不动。 -->
    <Transition :name="subpageTransitionName" :duration="subpageTransitionName ? 320 : undefined">
    <div v-if="!isMobile || activeTab !== 'home'" key="content" class="content-row"
      @scroll.passive="onSubpageScroll"
      @touchstart.passive="subPull.onStart"
      @touchmove="subPull.onMove"
      @touchend="subPull.onEnd"
      @touchcancel="subPull.onCancel"
    >
      <div class="content-main">
        <!-- ===== 移动端子页面：固定顶栏（Head） =====
             三个子页共用同一个顶栏，高度恒为 48px 且 sticky 吸顶 —— 滚动时不再消失。
             旧版是一个 38px 的圆角卡片，作为普通流节点躺在滚动内容里，滚 600px 后
             top 变成 -592（整条滚出视口）。现在 .content-row 仍是滚动容器，
             顶栏改为 sticky 后贴在它的顶部；内容区自带 8px 上下留白也一并交给滚动区。
             左右两个 .sp-side 等宽，保证标题真正居中（而不是被右侧占位挤偏）。
             顶栏只保留主标题，高度恒为 48px（避免布局跳动）。 -->
        <div v-if="isMobile" class="subpage-bar" :class="{ 'is-scrolled': subpageScrolled }">
          <div class="sp-side sp-left">
            <button class="sp-back" type="button" :aria-label="backLabel" @click="backToHome">
              <el-icon :size="19"><ArrowLeft /></el-icon>
            </button>
          </div>
          <div class="sp-title-wrap">
            <span class="sp-title">{{ subPageTitle }}</span>
          </div>
          <div class="sp-side sp-right"></div>
        </div>
        <!-- 子页下拉刷新：指示器放在吸顶栏之后，顶栏保持不动，其下内容整体下移 -->
        <PullRefreshIndicator v-if="isMobile" :indicator-style="subPull.indicatorStyle" :active="subPull.active" />
        <!-- 网页端页头：课程表/成绩分析/学习计划/自习室/请假服务都有自己的页头，不再挂统一标题栏 -->
        <header v-if="!isMobile && !['schedule', 'grades', 'plan', 'study', 'service'].includes(activeTab)" class="academic-page-head">
          <div>
            <h1>{{ subPageTitle }}</h1>
            <p>{{ academicSubtitle }}</p>
          </div>
        </header>
        <Transition name="tab-fade" mode="out-in">
        <div v-if="activeTab === 'schedule'" key="schedule" class="schedule-view">
          <div v-if="!scheduleReady" class="loading-box">
            <el-icon class="is-loading" :size="20"><Loading /></el-icon>
            <span>加载中...</span>
          </div>
          <template v-if="scheduleReady">
            <div v-if="!isMobile" class="schedule-stats">
              <article class="schedule-stat">
                <span class="ss-icon blue">课</span>
                <div><span class="ss-label">今日课程</span><b>{{ todayCourseCount }} <em>节</em></b><small>第 {{ currentWeek }} 周</small></div>
              </article>
              <article class="schedule-stat">
                <span class="ss-icon green">周</span>
                <div><span class="ss-label">本周课程</span><b>{{ weekCourseCount }} <em>节</em></b><small>按当前周统计</small></div>
              </article>
              <article class="schedule-stat">
                <span class="ss-icon amber">时</span>
                <div><span class="ss-label">本周学时</span><b>{{ weekHours.toFixed(1) }} <em>小时</em></b><small>每节按 45 分钟</small></div>
              </article>
              <article class="schedule-stat">
                <span class="ss-icon pink">期</span>
                <div><span class="ss-label">教学周</span><b>{{ currentWeek }} <em>周</em></b><small>共 {{ currentSemester.maxWeeks }} 周</small></div>
              </article>
            </div>
            <!-- 教学安排 + 本周课表 -->
            <div class="content-card" style="margin-bottom:20px;position:relative">
              <div class="schedule-toolbar">
                <span class="schedule-toolbar-title">教学安排</span>
                <div class="week-nav">
                  <button class="week-nav-btn" @click="goPrevWeek" :disabled="currentWeek <= 1">‹</button>
                  <span class="week-label">第{{ currentWeek }}周</span>
                  <button class="week-nav-btn" @click="goNextWeek">›</button>
                </div>
                <el-button v-if="showResetBtn" size="small" text type="primary" class="reset-week-btn" @click="resetWeek">回到本周</el-button>
                <el-select v-model="selectedScheduleSem" size="small" class="semester-tag semester-select" popper-class="semester-select-popper" fit-input-width>
                  <el-option v-for="s in scheduleSemesterOptions" :key="s.value" :label="isMobile ? semesterLabelCompact(s.value) : s.label" :value="s.value" />
                </el-select>
              </div>
              <div style="border-bottom:1px solid #ebeef5;margin:0"></div>
              <div class="card-body" style="padding:0">
                <div v-if="isHoliday" class="holiday-box">
                  <div class="holiday-icon">🎉</div>
                  <div class="holiday-title">当前为假期，暂无课程安排</div>
                  <div class="holiday-sub">假期愉快，注意劳逸结合哦</div>
                </div>
                <Transition v-else :name="'slide-' + slideDir" mode="out-in">
                  <div :key="currentWeek">
                    <table class="schedule-table">
                      <thead>
                        <tr>
                          <th>节次</th>
                          <th v-for="d in visibleDays" :key="d" :class="{ 'th-today': isTodayCol(d), 'th-weekend': isWeekendCol(d) }">{{ d }}</th>
                        </tr>
                      </thead>
                      <tbody>
                        <tr v-for="row in courseGrid" :key="row.period">
                          <td class="period-cell">
                            <div class="period-name">第{{ row.period }}节</div>
                            <div class="period-time">{{ periodTimeLabel(row.period) }}</div>
                          </td>
                          <template v-for="(cell, ci) in row.cells" :key="ci">
                            <td v-if="cell.empty" :class="{ 'td-today': isTodayCol(cell.day), 'td-weekend': isWeekendCol(cell.day) }"></td>
                            <td v-else :rowspan="cell.rowspan" :class="['cell-filled', { 'td-today': isTodayCol(cell.day), 'td-weekend': isWeekendCol(cell.day) }]">
                              <div class="schedule-course" :class="{ 'course-today': isTodayCol(cell.day) }" :style="{ borderLeftColor: courseColor(cell.course.name).slice(0,7), background: courseCellBg(cell.course.name, cell.day) }"
                                @mouseenter="onCourseEnter(cell.course, $event)" @mouseleave="onCourseLeave" @click="onCourseClick(cell.course, $event)">
                                <div class="course-name">{{ cell.course.name }}</div>
                                <div class="course-teacher">{{ cell.course.teacher }}</div>
                                <div class="course-loc">{{ cell.course.location }}</div>
                              </div>
                            </td>
                          </template>
                        </tr>
                      </tbody>
                    </table>
                  </div>
                </Transition>
              </div>
            </div>

            <!-- 课程悬浮详情 -->
            <Teleport to="body">
              <Transition name="course-tip">
                <div v-if="courseTipVisible && hoverCourse" class="course-tip-layer">
                  <div class="course-tip"
                    :style="{ left: tooltipPos.x + 'px', top: tooltipPos.y + 'px', borderLeftColor: tipColor, background: tipBg }"
                    @click.stop @mouseenter="onTipEnter" @mouseleave="onTipLeave">
                    <div class="ct-name">{{ hoverCourse.name }}</div>
                    <div class="ct-detail"><span class="ct-label">教师</span>{{ hoverCourse.teacher }}</div>
                    <div class="ct-detail"><span class="ct-label">教室</span>{{ hoverCourse.location }}</div>
                    <div class="ct-detail"><span class="ct-label">时间</span>{{ dayName(hoverCourse.day_of_week) }} 第{{ hoverCourse.start_period }}-{{ hoverCourse.end_period }}节</div>
                    <div class="ct-detail"><span class="ct-label">周次</span>第{{ hoverCourse.week_start }}-{{ hoverCourse.week_end }}周</div>
                    <div class="ct-detail"><span class="ct-label">学分</span>{{ hoverCourse.credit ?? '--' }}</div>
                    <div class="ct-detail"><span class="ct-label">学期</span>{{ formatSemester(hoverCourse.semester) }}</div>
                  </div>
                </div>
              </Transition>
            </Teleport>
          </template>
        </div>

        <!-- ===== 成绩分析 ===== -->
        <div v-else-if="activeTab === 'grades'" key="grades" class="grades-view">
          <!-- 成绩数据按需加载：首次进入本页签时才请求，先给一次加载态，避免闪出「暂无数据」 -->
          <div v-if="!gradesReady" class="loading-box">
            <el-icon class="is-loading" :size="20"><Loading /></el-icon>
            <span>加载中...</span>
          </div>
          <template v-else>
          <!-- v5：结论优先 hero（仿 Apple Health 高亮摘要），图表压缩成辅助 -->
          <div class="gr-hero">
            <p class="gr-hero-big">绩点 <b>{{ gradeAnalysis.stats.avg_gpa || '--' }}</b> · {{ gradeAnalysis.stats.gpa_rank ? `排名第 ${gradeAnalysis.stats.gpa_rank}` : '暂无排名' }}<span class="gr-hero-of"> / {{ gradeAnalysis.stats.total_students }} 人</span></p>
            <!-- v8 移动端（对齐 grades-1 版式）：一行小字 + 一条迷你走势，不再用三枚灰格子 -->
            <p v-if="isMobile" class="gr-inline-stats">
              <span><b>{{ gradeAnalysis.stats.total_courses || '--' }}</b> 门</span>
              <span>均分 <b>{{ gradeAnalysis.stats.avg_score || '--' }}</b></span>
              <span>总学分 <b>{{ gradeAnalysis.stats.total_credits || '--' }}</b></span>
            </p>
            <div v-if="isMobile && gradeAnalysis.semester_gpa.length > 1" class="gr-spark-wrap">
              <v-chart :option="sparkOption" class="gr-spark" autoresize />
              <div class="gr-spark-foot">
                <span>{{ shortSem(gradeAnalysis.semester_gpa[0]?.semester || '') }}</span>
                <span>学期绩点走势</span>
                <span>{{ shortSem(gradeAnalysis.semester_gpa[gradeAnalysis.semester_gpa.length - 1]?.semester || '') }}</span>
              </div>
            </div>
            <p class="gr-hero-sub">均分 {{ gradeAnalysis.stats.avg_score || '--' }} · 总学分 {{ gradeAnalysis.stats.total_credits || '--' }} · 数据详见下方明细</p>
          </div>

          <AcademicWarningCard
            :warnings="academicWarnings"
            @ack="ackWarning"
            @ack-all="ackAllWarnings"
            @view-details="gradeTab = 'details'"
            @view-progress="gradeTab = 'progress'"
          />

          <!-- 移动端：毕业学分进度（桌面走「毕业进度」子页签） -->
          <div v-if="isMobile && creditAudit?.plan" class="mobile-credit-card">
            <div class="mcc-head">
              <b>毕业学分进度</b>
              <span>{{ creditAudit.summary.earned_credits }} / {{ creditAudit.summary.required_credits }} 学分</span>
            </div>
            <div class="mcc-bar"><i :style="{ width: `${Math.min(100, creditAudit.summary.completion_rate)}%` }"></i></div>
            <p>已完成 {{ creditAudit.summary.completed_count }} / {{ creditAudit.summary.total_count }} 门，还差 {{ creditAudit.summary.missing_credits }} 学分</p>
          </div>

          <!-- 核心指标 -->
          <div class="grade-stats-row">
            <div class="grade-stat-card">
              <div class="stat-icon" style="background:rgba(64,158,255,.1);color:#409eff"><el-icon :size="20"><Trophy /></el-icon></div>
              <div class="stat-info">
                <div class="stat-value">{{ gradeAnalysis.stats.gpa_rank ? `第${gradeAnalysis.stats.gpa_rank}名` : '--' }}</div>
                <div class="stat-label">绩点排名 / 共{{ gradeAnalysis.stats.total_students }}人</div>
              </div>
            </div>
            <div class="grade-stat-card stat-clickable" @click="openFormula('gpa')">
              <div class="stat-icon" style="background:rgba(103,194,58,.1);color:#67c23a"><el-icon :size="20"><TrendCharts /></el-icon></div>
              <div class="stat-info"><div class="stat-value">{{ gradeAnalysis.stats.avg_gpa || '--' }}</div><div class="stat-label">平均绩点 <el-icon class="stat-help"><InfoFilled /></el-icon></div></div>
            </div>
            <div class="grade-stat-card stat-clickable" @click="openFormula('score')">
              <div class="stat-icon" style="background:rgba(230,162,60,.1);color:#e6a23c"><el-icon :size="20"><Star /></el-icon></div>
              <div class="stat-info"><div class="stat-value">{{ gradeAnalysis.stats.avg_score || '--' }}</div><div class="stat-label">平均分 <el-icon class="stat-help"><InfoFilled /></el-icon></div></div>
            </div>
            <div class="grade-stat-card">
              <div class="stat-icon" style="background:rgba(124,92,255,.1);color:#7c5cff"><el-icon :size="20"><Collection /></el-icon></div>
              <div class="stat-info">
                <div class="stat-value">
                  <template v-if="creditAudit?.plan">{{ creditAudit.summary.earned_credits }} <em class="stat-value-of">/ {{ creditAudit.summary.required_credits }}</em></template>
                  <template v-else>{{ gradeAnalysis.stats.total_credits || '--' }}</template>
                </div>
                <div class="stat-label">{{ creditAudit?.plan ? '已修 / 要求学分' : '总学分' }}</div>
              </div>
            </div>
          </div>

          <div v-if="!isMobile" ref="gradeTabsWrap" class="grade-subtabs-wrap" :class="{ 'is-stuck': gradeSubtabsStuck }">
            <div class="grade-subtabs">
              <button type="button" :class="{ 'is-active': gradeTab === 'overview' }" @click="gradeTab = 'overview'">成绩概览</button>
              <button type="button" :class="{ 'is-active': gradeTab === 'details' }" @click="gradeTab = 'details'">学期明细</button>
              <button type="button" :class="{ 'is-active': gradeTab === 'progress' }" @click="gradeTab = 'progress'">修读进度</button>
              <button type="button" :class="{ 'is-active': gradeTab === 'graduation' }" @click="gradeTab = 'graduation'">毕业进度</button>
              <button type="button" :class="{ 'is-active': gradeTab === 'exams' }" @click="gradeTab = 'exams'">考试安排</button>
              <button type="button" :class="{ 'is-active': gradeTab === 'goals' }" @click="gradeTab = 'goals'">目标计划</button>
            </div>
          </div>

          <template v-if="isMobile || gradeTab === 'overview'">
          <!-- 成绩趋势：桌面保留；移动端走势已压进 hero，不再占一张卡 -->
          <div v-if="!isMobile" class="analytics-card trend-card">
            <div class="analytics-head">
              <span class="head-bar"></span>
              <span class="head-title">成绩趋势</span>
              <span class="head-sub">学期绩点走势与分数段分布</span>
            </div>
            <div class="analytics-body duo">
              <div class="panel" style="flex:6">
                <div class="panel-title"><el-icon><TrendCharts /></el-icon>学期绩点趋势</div>
                <v-chart v-if="gradeAnalysis.semester_gpa.length" :option="semGpaOption" class="chart" autoresize />
                <el-empty v-else description="暂无数据" :image-size="48" />
              </div>
              <div class="panel-divider"></div>
              <div class="panel" style="flex:5">
                <div class="panel-title"><el-icon><Histogram /></el-icon>分数段分布</div>
                <v-chart v-if="hasScores" :option="distOption" class="chart" autoresize />
                <el-empty v-else description="暂无数据" :image-size="48" />
              </div>
            </div>
            <!-- v7 移动端：分数段由「第 2 张柱状图」压成一条分段进度条，
                 同样的信息只占 1/4 高度（图表够用就好，不为每类数据各开一张图） -->
            <div v-if="isMobile && gradeAnalysis.score_distribution.length" class="gr-dist">
              <div class="gr-dist-bar" aria-hidden="true">
                <span
                  v-for="d in gradeAnalysis.score_distribution" :key="'gs' + d.range"
                  :style="{ flexGrow: d.count || 0.0001, background: distSegColor(d.range) }"
                ></span>
              </div>
              <div class="gr-dist-legend">
                <span v-for="d in gradeAnalysis.score_distribution" :key="'gl' + d.range">
                  <i :style="{ background: distSegColor(d.range) }"></i>{{ d.range }}<b>{{ d.count }}</b>
                </span>
              </div>
            </div>
          </div>

          <!-- 课程画像（移动端默认折叠，点击标题行展开，带高度过渡动画） -->
          <div v-if="!isMobile" class="analytics-card course-profile-card" :class="{ 'is-open': courseProfileOpen }">
            <div class="analytics-head" @click="toggleCourseProfile">
              <span class="head-bar"></span>
              <span class="head-title">课程画像</span>
              <span class="head-sub">课程类型表现与优劣势科目</span>
              <el-icon class="head-toggle"><ArrowDown /></el-icon>
            </div>
            <el-collapse-transition>
              <div v-if="courseProfileOpen" class="analytics-body duo">
                <div class="panel" style="flex:5">
                  <div class="panel-title"><el-icon><DataAnalysis /></el-icon>课程类型均分</div>
                  <v-chart v-if="gradeAnalysis.course_type_stats.length" :option="typeOption" class="chart" autoresize />
                  <el-empty v-else description="暂无数据" :image-size="48" />
                </div>
                <div class="panel-divider"></div>
                <div class="panel" style="flex:6">
                  <div class="panel-title"><el-icon><Trophy /></el-icon>优势与待提升课程</div>
                  <div class="course-rank-scroll">
                    <div class="cr-group-label good">优势课程</div>
                    <template v-if="gradeAnalysis.top_courses.length">
                      <div v-for="c in gradeAnalysis.top_courses.slice(0, 4)" :key="'t' + c.course_name" class="course-rank-item">
                        <span class="cr-name" :title="c.course_name">{{ c.course_name }}</span>
                        <div class="cr-bar"><div class="cr-bar-inner good" :style="{ width: barWidth(c.score) }"></div></div>
                        <span class="cr-score good">{{ c.score ?? '--' }}</span>
                      </div>
                    </template>
                    <div v-else class="cr-empty">暂无优势课程记录</div>
                    <div class="cr-group-label weak">待提升课程</div>
                    <template v-if="gradeAnalysis.weak_courses.length">
                      <div v-for="c in gradeAnalysis.weak_courses.slice(0, 4)" :key="'w' + c.course_name" class="course-rank-item">
                        <span class="cr-name" :title="c.course_name">{{ c.course_name }}</span>
                        <div class="cr-bar"><div class="cr-bar-inner weak" :style="{ width: barWidth(c.score) }"></div></div>
                        <span class="cr-score weak">{{ c.score ?? '--' }}</span>
                      </div>
                    </template>
                    <div v-else class="cr-empty">太棒了，暂无薄弱课程</div>
                  </div>
                </div>
              </div>
            </el-collapse-transition>
          </div>

          <AcademicServiceCard />
          </template>

          <!-- 学期明细 + 右侧栏 -->
          <template v-if="isMobile || gradeTab === 'details'">
          <div class="grades-detail-row">
            <div class="analytics-card detail-card">
              <div class="analytics-head">
                <span class="head-bar"></span>
                <span class="head-title">学期成绩明细</span>
                <span class="head-sub">按学期查看各科成绩</span>
              </div>
              <div class="analytics-body">
                <div class="sem-selector">
                  <el-select v-model="selectedSem" placeholder="选择学期" class="semester-tag semester-select" popper-class="semester-select-popper">
                    <el-option v-for="s in semesters" :key="s" :label="semesterLabel(s)" :value="s" />
                  </el-select>
                  <div v-if="selectedSem" class="sem-stats-inline">
                    <span>{{ semStats[selectedSem]?.count }} 门</span>
                    <span>均分 <b :style="{ color: avgColor(semStats[selectedSem]?.avg) }">{{ semStats[selectedSem]?.avg }}</b></span>
                    <span>均绩 <b>{{ semStats[selectedSem]?.gpa }}</b></span>
                    <span>学分 <b>{{ semStats[selectedSem]?.credits }}</b></span>
                  </div>
                  <a href="https://jwgl.mycc.edu.cn/frame/homes.action?v=32141370228717481160781" target="_blank" class="sem-link-action">
                    <el-icon :size="14"><Link /></el-icon>
                    <span>查询学期 / 下载证明</span>
                    <el-icon :size="12"><ArrowRight /></el-icon>
                  </a>
                </div>
                <div v-if="selectedSem && gradesBySem[selectedSem]?.length" class="grade-grid" ref="gradeGridRef">
                  <div v-for="g in visibleGrades" :key="g.id" class="grade-card" :class="scoreLevel(g.score)">
                    <div class="gc-top">
                      <span class="gc-name">{{ g.course_name }}</span>
                      <span class="gc-score">{{ g.score }}</span>
                    </div>
                    <div class="gc-meta">
                      <span>绩点 {{ g.gpa }}</span>
                      <span>学分 {{ g.credit }}</span>
                    </div>
                  </div>
                  <div class="grade-card grade-card-more" @click="allGradesVisible = true">
                    <div class="gc-top">
                      <span class="gc-name more-text"><el-icon :size="14" class="more-icon"><Grid /></el-icon> 全部课程</span>
                      <span class="gc-score more-arrow"><el-icon :size="12"><ArrowRight /></el-icon></span>
                    </div>
                    <div class="gc-meta"><span>点击查看明细</span></div>
                  </div>
                </div>
                <el-empty v-else description="该学期暂无成绩" :image-size="48" />

                <!-- 全部成绩弹窗（移动端=全屏子页 / 桌面端=方案A弹窗，下同） -->
                <ResponsivePopup v-model="allGradesVisible" title="全部成绩明细" width="900px" top="6vh">
                  <div class="grade-grid grade-grid-all">
                    <div v-for="g in gradesBySem[selectedSem]" :key="'a-' + g.id" class="grade-card" :class="scoreLevel(g.score)">
                      <div class="gc-top">
                        <span class="gc-name">{{ g.course_name }}</span>
                        <span class="gc-score">{{ g.score }}</span>
                      </div>
                      <div class="gc-meta">
                        <span>绩点 {{ g.gpa }}</span>
                        <span>学分 {{ g.credit }}</span>
                      </div>
                    </div>
                  </div>
                  <template #footer>
                    <el-button @click="allGradesVisible = false">关闭</el-button>
                  </template>
                </ResponsivePopup>
              </div>
            </div>
            <div class="grades-side-col">
              <div v-if="upcomingExams.length" class="analytics-card side-exam-card">
                <div class="analytics-head">
                  <span class="head-bar"></span>
                  <span class="head-title">即将考试</span>
                  <span class="head-sub">{{ upcomingExams.length }} 场</span>
                </div>
                <div class="analytics-body exam-list">
                  <div v-for="e in upcomingExams.slice(0, 6)" :key="e.id" class="exam-card">
                    <div class="ec-left">
                      <div class="ec-date">{{ formatDate(e.exam_date) }}</div>
                      <div class="ec-time">{{ e.start_time?.slice(0, 5) }} - {{ e.end_time?.slice(0, 5) }}</div>
                    </div>
                    <div class="ec-body">
                      <div class="ec-name">{{ e.course_name }}</div>
                      <div class="ec-location"><el-icon><Location /></el-icon> {{ e.location }}</div>
                    </div>
                  </div>
                </div>
              </div>
              <!-- AI 学情智能分析（侧栏） -->
              <div v-if="!isMobile" class="analytics-card side-ai-card">
                <div class="analytics-head">
                  <span class="head-bar"></span>
                  <span class="head-title">AI 学情分析</span>
                  <span class="head-sub">个性化学习建议</span>
                  <el-button type="primary" size="small" class="head-save" :loading="gradeLoading && !gradeRaw" @click="startAiAnalysis({ stream: true })">
                    <AiMascotMark v-if="!gradeLoading" :size="14" style="margin-right:4px" />
                    {{ gradeLoading && !gradeRaw ? '分析中...' : '重新分析' }}
                  </el-button>
                </div>
                <div class="analytics-body ai-side-body">
                  <div v-if="gradeRaw" class="ai-result-card">
                    <div v-if="gradeLoading && gradeFromCache" class="ai-refresh-bar">
                      <el-icon class="is-loading" :size="14"><Loading /></el-icon>
                      <span>正在更新...</span>
                    </div>
                    <div class="ai-result-content" v-html="gradeHtml"></div>
                  </div>
                  <div v-else-if="gradeLoading" class="ai-loading-card">
                    <div class="ai-loading-header">
                      <el-icon class="is-loading" :size="20"><Loading /></el-icon>
                      <span>AI 正在分析您的学情数据...</span>
                    </div>
                    <div class="ai-loading-skeleton">
                      <div class="skeleton-line" style="width:80%"></div>
                      <div class="skeleton-line" style="width:60%"></div>
                      <div class="skeleton-line" style="width:90%"></div>
                    </div>
                  </div>
                  <div v-else class="ai-placeholder">
                    <AiMascotMark :size="40" />
                    <p>点击"重新分析"按钮，AI 将为您分析学情数据</p>
                  </div>
                </div>
              </div>
            </div>
          </div>
          </template>

          <!-- 修读进度：已出分 / 未结束 / 未录入，与管理端班级详情同一口径 -->
          <template v-if="!isMobile && gradeTab === 'progress'">
            <div class="analytics-card">
              <div class="analytics-head">
                <span class="head-bar"></span>
                <span class="head-title">修读进度</span>
                <span class="head-sub">已出分、未结束与未录入课程</span>
                <el-select
                  v-model="progressSem"
                  size="small"
                  class="progress-sem"
                  @change="loadCourseProgress(progressSem)"
                >
                  <el-option
                    v-for="s in scheduleSemesterOptions"
                    :key="s.value"
                    :label="s.label"
                    :value="s.value"
                  />
                </el-select>
              </div>
              <div class="analytics-body" v-loading="progressLoading">
                <div v-if="courseProgress" class="progress-kpis">
                  <div><span>已出分</span><b class="is-graded">{{ courseProgress.summary.graded_count }}</b></div>
                  <div><span>未结束</span><b class="is-ongoing">{{ courseProgress.summary.ongoing_count }}</b></div>
                  <div><span>未录入</span><b class="is-missing">{{ courseProgress.summary.missing_count }}</b></div>
                  <div><span>平均分</span><b>{{ courseProgress.summary.average_score ?? '—' }}</b></div>
                </div>
                <div v-if="progressGroups.length" class="progress-groups">
                  <div v-for="g in progressGroups" :key="g.key" class="progress-group">
                    <div class="progress-group-head">
                      <b>{{ g.label }}</b>
                      <small>{{ g.desc }}</small>
                      <em>{{ g.rows.length }}</em>
                    </div>
                    <div v-for="row in g.rows" :key="`${g.key}-${row.course_name}`" class="progress-row">
                      <span class="progress-name">{{ row.course_name }}</span>
                      <span class="progress-credit">{{ row.credit ? `${row.credit} 学分` : '' }}</span>
                      <span v-if="row.status === 'graded'" class="progress-score">
                        {{ row.score }} 分<i v-if="row.gpa"> · 绩点 {{ row.gpa }}</i>
                      </span>
                      <el-tag
                        v-else
                        :type="row.status === 'ongoing' ? 'success' : 'warning'"
                        effect="plain"
                        size="small"
                      >{{ row.status_label }}</el-tag>
                    </div>
                  </div>
                </div>
                <el-empty v-else description="该学期暂无课程" :image-size="56" />
              </div>
            </div>
          </template>

          <!-- 毕业进度：培养方案 + 学分审计 -->
          <template v-if="!isMobile && gradeTab === 'graduation'">
            <div class="analytics-card">
              <div class="analytics-head">
                <span class="head-bar"></span>
                <span class="head-title">毕业进度</span>
                <span class="head-sub">按培养方案统计已修学分与缺修课程</span>
              </div>
              <div class="analytics-body" v-loading="creditLoading">
                <template v-if="creditAudit?.plan">
                  <div class="grad-head">
                    <div>
                      <b>{{ creditAudit.plan.name }}</b>
                      <span>{{ creditAudit.plan.enroll_year }} 级 · {{ creditAudit.plan.version }} · 加权绩点 {{ creditAudit.summary.weighted_gpa ?? '—' }}</span>
                    </div>
                    <div class="grad-rate">
                      <b>{{ creditAudit.summary.completion_rate }}%</b>
                      <span>{{ creditAudit.summary.earned_credits }} / {{ creditAudit.summary.required_credits }} 学分</span>
                    </div>
                  </div>
                  <div class="grad-bar"><i :style="{ width: `${Math.min(100, creditAudit.summary.completion_rate)}%` }"></i></div>
                  <div class="grad-kpis">
                    <div><span>已完成</span><b>{{ creditAudit.summary.completed_count }} 门</b></div>
                    <div><span>缺修</span><b>{{ creditAudit.summary.missing_credits }} 学分</b></div>
                    <div><span>计划外学分</span><b>{{ creditAudit.summary.extra_credits }}</b></div>
                    <div><span>加权绩点</span><b>{{ creditAudit.summary.weighted_gpa ?? '—' }}</b></div>
                  </div>

                  <div v-if="creditAudit.by_type.length" class="grad-types">
                    <div v-for="group in creditAudit.by_type" :key="group.key" class="grad-type">
                      <div class="grad-type-head">
                        <b>{{ group.label }}</b>
                        <span>{{ group.earned_credits }} / {{ group.required_credits }} 学分 · {{ group.completed_count }}/{{ group.item_count }} 门</span>
                      </div>
                      <div class="grad-type-bar"><i :style="{ width: `${Math.min(100, group.completion_rate)}%` }"></i></div>
                    </div>
                  </div>

                  <h4 class="grad-list-title">缺修 / 未通过课程 <small>{{ creditAudit.missing_items.length }} 门</small></h4>
                  <div v-if="creditAudit.missing_items.length" class="grad-list">
                    <div v-for="item in creditAudit.missing_items" :key="item.id" class="grad-row">
                      <span class="grad-row-name">{{ item.course_name }}</span>
                      <span class="grad-row-type">{{ item.course_type_label }}</span>
                      <span class="grad-row-term">{{ item.suggested_term ? `建议第 ${item.suggested_term} 学期` : '未设学期' }}</span>
                      <span class="grad-row-credit">{{ item.credit }} 学分</span>
                      <span class="grad-row-status" :class="`is-${item.status}`">{{ item.status_label }}</span>
                    </div>
                  </div>
                  <el-empty v-else description="方案内课程已全部完成" :image-size="46" />

                  <h4 v-if="creditAudit.extra_courses.length" class="grad-list-title">计划外课程 <small>{{ creditAudit.extra_courses.length }} 门</small></h4>
                  <div v-if="creditAudit.extra_courses.length" class="grad-list">
                    <div v-for="item in creditAudit.extra_courses" :key="item.course_name" class="grad-row is-extra">
                      <span class="grad-row-name">{{ item.course_name }}</span>
                      <span class="grad-row-type">计划外</span>
                      <span class="grad-row-term">{{ item.semester }}</span>
                      <span class="grad-row-credit">{{ item.credit }} 学分</span>
                      <span class="grad-row-status">{{ item.score }} 分</span>
                    </div>
                  </div>
                </template>
                <el-empty v-else description="培养方案尚未发布，请联系教务管理员" :image-size="56" />
              </div>
            </div>
          </template>

          <!-- 考试安排：完整列表，移动端也保留一张只读卡 -->
          <template v-if="isMobile || gradeTab === 'exams'">
            <div class="analytics-card">
              <div class="analytics-head">
                <span class="head-bar"></span>
                <span class="head-title">考试安排</span>
                <span class="head-sub">即将开始 {{ upcomingExamRows.length }} 场 · 已结束 {{ pastExamRows.length }} 场</span>
              </div>
              <div class="analytics-body exam-body">
                <div class="exam-section">
                  <div class="exam-section-head">即将开始</div>
                  <div v-for="e in upcomingExamRows" :key="`exam-up-${e.id}`" class="exam-row">
                    <div class="exam-date"><b>{{ e.exam_date ? e.exam_date.slice(5) : '待定' }}</b><small>{{ e.start_time }}</small></div>
                    <div class="exam-main"><b>{{ e.course_name }}</b><small>{{ e.location || '地点待定' }}</small></div>
                    <span class="exam-countdown">{{ examCountdown(e) }}</span>
                  </div>
                  <el-empty v-if="!upcomingExamRows.length" description="暂无即将开始的考试" :image-size="46" />
                </div>
                <div class="exam-section">
                  <div class="exam-section-head">已结束</div>
                  <div v-for="e in pastExamRows" :key="`exam-past-${e.id}`" class="exam-row is-past">
                    <div class="exam-date"><b>{{ e.exam_date ? e.exam_date.slice(5) : '待定' }}</b><small>{{ e.start_time }}</small></div>
                    <div class="exam-main"><b>{{ e.course_name }}</b><small>{{ e.location || '地点待定' }}</small></div>
                    <span class="exam-countdown is-past">已结束</span>
                  </div>
                  <el-empty v-if="!pastExamRows.length" description="暂无历史考试" :image-size="46" />
                </div>
              </div>
            </div>
          </template>

          <!-- 目标计划 -->
          <template v-if="isMobile || gradeTab === 'goals'">
          <div class="analytics-card">
            <div class="analytics-head">
              <span class="head-bar"></span>
              <span class="head-title">目标计划</span>
              <span class="head-sub">设定学期绩点目标并跟踪达成情况</span>
            </div>
            <div class="analytics-body goal-list">
              <!-- 移动端 v7：目标圆环（参考 Apple Fitness / Keep 目标卡）——
                   环形达成度 + 当前/目标两项数字 + 一句差值结论，比刻度轨道更快读懂。
                   桌面端仍走下面的表格式 goal-item，结构不动。 -->
              <template v-if="isMobile">
                <div
                  v-for="(sem, idx) in semesters" :key="'gp-' + sem"
                  class="gp-item" :class="{ 'is-current': idx === 0 }"
                >
                  <div class="gp-head">
                    <span class="gp-sem">{{ semesterLabel(sem) }}</span>
                    <span v-if="idx === 0" class="gp-badge">当前学期</span>
                    <span v-else class="gp-badge is-past" :class="{ 'is-ok': glDone(sem) }">{{ glDone(sem) ? '已达成' : '未达成' }}</span>
                  </div>

                  <div class="gp-body">
                    <div class="gp-ring" :class="{ 'is-empty': glTarget(sem) == null, 'is-done': glDone(sem) }">
                      <svg viewBox="0 0 76 76" class="gp-ring-svg" aria-hidden="true">
                        <circle class="gp-ring-bg" cx="38" cy="38" r="31" />
                        <circle class="gp-ring-fg" cx="38" cy="38" r="31"
                          :stroke-dasharray="GP_CIRC"
                          :stroke-dashoffset="GP_CIRC - GP_CIRC * glRate(sem) / 100"
                          transform="rotate(-90 38 38)" />
                      </svg>
                      <div class="gp-ring-val">
                        <b>{{ glRateText(sem) }}</b>
                        <span>达成度</span>
                      </div>
                    </div>
                    <div class="gp-figs">
                      <div class="gp-fig">
                        <span>当前绩点</span>
                        <b>{{ glGpa(sem) ? glGpa(sem).toFixed(2) : '--' }}</b>
                      </div>
                      <div class="gp-fig">
                        <span>目标绩点</span>
                        <b>{{ glTargetText(sem) }}</b>
                      </div>
                      <p class="gp-delta" :class="glDone(sem) ? 'is-ok' : 'is-todo'">{{ glDeltaText(sem) }}</p>
                    </div>
                  </div>

                  <div v-if="idx === 0" class="gp-edit">
                    <span class="gp-edit-label">目标绩点</span>
                    <div class="gp-stepper">
                      <button type="button" aria-label="降低目标" @click="stepGoal(sem, -0.1)">−</button>
                      <b>{{ (goalInputs[sem] ?? 3.5).toFixed(2) }}</b>
                      <button type="button" aria-label="提高目标" @click="stepGoal(sem, 0.1)">+</button>
                    </div>
                    <button type="button" class="gp-save" @click="saveGoalForSem(sem)">保存</button>
                  </div>
                </div>
              </template>
              <template v-else>
              <div v-for="(sem, idx) in semesters" :key="sem" class="goal-item" :class="{ 'is-current': idx === 0 }">
                <div class="goal-item-header">
                  <span class="goal-sem-name">{{ semesterLabel(sem) }}</span>
                  <el-tag v-if="idx === 0" type="success" size="small" effect="light">当前学期</el-tag>
                  <el-tag v-else type="info" size="small" effect="plain">已完成</el-tag>
                </div>
                <div class="goal-item-body">
                  <div class="goal-item-left">
                    <span class="goal-label">目标绩点</span>
                    <template v-if="idx === 0">
                      <div class="goal-input-wrap">
                        <el-input-number v-model="goalInputs[sem]" :min="0" :max="4" :step="0.1" :precision="2" size="small" controls-position="right" style="width:110px" />
                        <el-button type="primary" size="small" @click="saveGoalForSem(sem)" style="margin-left:6px">保存</el-button>
                      </div>
                    </template>
                    <template v-else>
                      <div class="goal-locked"><el-icon><Lock /></el-icon><span>{{ goals[sem] != null ? goals[sem].toFixed(2) : '未设置' }}</span></div>
                    </template>
                  </div>
                  <div class="goal-item-right">
                    <span>实际 <b :style="{ color: avgColor(semStats[sem]?.avg) }">{{ semStats[sem]?.gpa || '--' }}</b></span>
                    <span v-if="goals[sem] != null" class="goal-achieve">
                      <template v-if="parseFloat(semStats[sem]?.gpa || '0') >= goals[sem]">
                        <el-icon color="#67c23a"><CircleCheckFilled /></el-icon> 已达成
                      </template>
                      <template v-else>
                        <el-icon color="#f56c6c"><WarningFilled /></el-icon> 差 {{ (goals[sem] - parseFloat(semStats[sem]?.gpa || '0')).toFixed(2) }}
                      </template>
                    </span>
                  </div>
                </div>
              </div>
              </template>
            </div>
          </div>
          </template>
          <el-empty v-if="!grades.length && !upcomingExams.length && !gradeAnalysis.semester_gpa.length" description="暂无考试成绩数据" />

          <!-- 移动端：右下角绵小城（点击弹出 AI 学情分析） -->
          <div class="grades-mascot" @click="mascotDialogVisible = true">
            <img :src="siteMascot" :alt="siteName" draggable="false" />
          </div>

          <!-- 移动端：AI 学情分析（全屏子页承接） -->
          <ResponsivePopup v-model="mascotDialogVisible" title="AI 学情分析" width="92%" top="6vh" class="mascot-ai-dialog">
            <div class="mascot-ai-head">
              <img :src="siteMascot" :alt="siteName" draggable="false" />
              <div class="mascot-ai-head-text">
                <div class="mascot-ai-title">{{ siteName }}学情报告</div>
                <div class="mascot-ai-sub">个性化学习建议</div>
              </div>
              <el-button type="primary" size="small" :loading="gradeLoading && !gradeRaw" @click="startAiAnalysis({ stream: true })">
                <AiMascotMark v-if="!gradeLoading" :size="14" style="margin-right:4px" />
                {{ gradeRaw ? '重新分析' : '开始分析' }}
              </el-button>
            </div>
            <div class="mascot-ai-body">
              <div v-if="gradeRaw" class="ai-result-card">
                <div v-if="gradeLoading && gradeFromCache" class="ai-refresh-bar">
                  <el-icon class="is-loading" :size="14"><Loading /></el-icon>
                  <span>正在更新...</span>
                </div>
                <div class="ai-result-content" v-html="gradeHtml"></div>
              </div>
              <div v-else-if="gradeLoading" class="ai-loading-card">
                <div class="ai-loading-header">
                  <el-icon class="is-loading" :size="20"><Loading /></el-icon>
                  <span>AI 正在分析您的学情数据...</span>
                </div>
                <div class="ai-loading-skeleton">
                  <div class="skeleton-line" style="width:80%"></div>
                  <div class="skeleton-line" style="width:60%"></div>
                  <div class="skeleton-line" style="width:90%"></div>
                </div>
              </div>
              <div v-else class="ai-placeholder ai-placeholder-small">
                <AiMascotMark :size="32" />
                <p>点击"开始分析"按钮，AI 将为您分析学情数据</p>
              </div>
            </div>
            <template #footer>
              <el-button @click="mascotDialogVisible = false">关闭</el-button>
            </template>
          </ResponsivePopup>
          </template>

        </div>

        <!-- ===== 成长轨迹 ===== -->
        <div v-else-if="activeTab === 'growth'" key="growth" class="growth-view">
          <!-- 成长数据按需加载：首次进入本页签时才请求 -->
          <div v-if="!growthLoaded" class="loading-box">
            <el-icon class="is-loading" :size="20"><Loading /></el-icon>
            <span>加载中...</span>
          </div>
          <template v-else>
          <div class="gv-col-main">
          <!-- ===== 状态卡（参考 Keep 9.0「数据概览」健康状态卡） =====
               原来这里是一个渐变底大卡 + 92px 渐变圆环 + 吉祥物 + 7 个横排数字，占满整屏。
               现在：一句人话评价 + 一句具体建议 + 一排紧凑数字。色彩只落在评分圆环和
               警示数字上，卡片本身是白底。 -->
          <section class="gv-hero" :class="'tone-' + growthTier.tone">
            <div class="gv-hero-top">
              <div class="gv-score">
                <div class="gv-gauge">
                  <svg viewBox="0 0 60 60" class="gv-gauge-svg" aria-hidden="true">
                    <circle cx="30" cy="30" r="25" fill="none" stroke="#eef0f3" stroke-width="5" />
                    <circle cx="30" cy="30" r="25" fill="none" stroke="currentColor" stroke-width="5"
                      :stroke-dasharray="gaugeLen" :stroke-dashoffset="gaugeOffset" stroke-linecap="round"
                      transform="rotate(-90, 30, 30)" />
                  </svg>
                  <span class="gv-gauge-val">{{ profile?.total_score ?? '--' }}</span>
                </div>
                <div class="gv-score-text">
                  <div class="gv-tier">{{ growthTier.label }}</div>
                  <div class="gv-advice">{{ growthAdvice }}</div>
                </div>
              </div>
              <button class="gv-add" type="button" @click="openDialog">
                <el-icon :size="15"><Plus /></el-icon>
                <span>记一笔</span>
              </button>
            </div>

            <!-- 紧凑数字网格：2 行 × 4 列，替代原来占半屏的 7 个横排大字 -->
            <div class="gv-metrics">
              <div v-for="m in growthMetrics" :key="m.label" class="gv-metric">
                <span class="gv-metric-val">{{ m.value }}</span>
                <span class="gv-metric-label">{{ m.label }}</span>
              </div>
            </div>
          </section>

          <!-- ===== 坚持日历（参考 Duolingo 连续打卡热力图） =====
               只占用约 90px 高度，但能把「我这学期一直在记」这件事变成看得见的东西。 -->
          <section class="gv-card gv-heat">
            <header class="gv-card-head">
              <h3 class="gv-card-title">坚持情况</h3>
              <span class="gv-card-meta" v-if="growthStreak">连续 {{ growthStreak }} 天</span>
            </header>
            <div class="gv-heat-body">
              <div class="gv-heat-grid" role="img" :aria-label="`近 ${growthHeatmap.rangeWeeks} 周共 ${growthHeatmap.totalInRange} 次学习活动，${growthHeatmap.activeDays} 天有记录`">
                <div v-for="(col, ci) in growthHeatmap.weeks" :key="ci" class="gv-heat-week" role="presentation">
                  <span
                    v-for="(cell, di) in col"
                    :key="di"
                    class="gv-heat-cell"
                    :class="[`lv-${cell.level}`, { 'is-today': cell.isToday }]"
                    :title="cell.isFuture ? '' : cell.title"
                  ></span>
                </div>
              </div>
              <div class="gv-heat-foot">
                <span v-if="growthHeatmap.hasAny">近 {{ growthHeatmap.rangeWeeks }} 周 {{ growthHeatmap.totalInRange }} 次 · {{ growthHeatmap.activeDays }} 天</span>
                <span v-else>还没有记录，打卡一次或记一笔就会出现第一个格子</span>
                <div class="gv-heat-legend" aria-hidden="true">
                  <span class="gv-heat-cell lv-0"></span>
                  <span class="gv-heat-cell lv-1"></span>
                  <span class="gv-heat-cell lv-2"></span>
                  <span class="gv-heat-cell lv-3"></span>
                </div>              </div>
            </div>
          </section>

          <!-- ===== 能力画像：小雷达与五维数字**并排**（参考 Keep 上周运动周报） =====
               原来雷达图单独占 280~400px 高的一整块，五维数字根本看不见，用户只能读图猜数值。 -->
          <section class="gv-card">
            <header class="gv-card-head">
              <h3 class="gv-card-title">能力画像</h3>
              <span class="gv-card-meta">满分 100</span>
            </header>
            <div class="gv-dim-body">
              <div class="gv-radar">
                <v-chart v-if="profile?.radar?.length" :option="radarOption" class="gv-radar-chart" autoresize />
                <el-empty v-else description="暂无数据" :image-size="40" />
              </div>
              <div class="gv-dim-list">
                <div
                  v-for="d in (profile?.radar ?? [])"
                  :key="d.name"
                  class="gv-dim-row"
                  :class="{ 'is-low': d.name === growthLowestDim && d.value < 80 }"
                >
                  <div class="gv-dim-top">
                    <span class="gv-dim-name">{{ d.name }}</span>
                    <span class="gv-dim-val">{{ d.value }}</span>
                  </div>
                  <div class="gv-dim-track"><div class="gv-dim-fill" :style="{ width: Math.min(100, d.value) + '%' }"></div></div>
                </div>
              </div>
            </div>
            <p class="gv-insight" v-if="growthAdvice">{{ growthAdvice }}</p>
          </section>

          <!-- ===== 记录构成：48px 迷你柱状图（参考 Apple Health 噪音模块） =====
               柱状图从占满一屏压到 48px，把省下的空间给一句结论。 -->
          <section class="gv-card">
            <header class="gv-card-head">
              <h3 class="gv-card-title">记录构成</h3>
              <span class="gv-card-meta">{{ growthBarInsight }}</span>
            </header>
            <div class="gv-mini">
              <v-chart v-if="profile?.stats_by_type?.length" :option="growthBarOption" class="gv-mini-chart" autoresize />
              <el-empty v-else description="暂无数据" :image-size="40" />
            </div>
          </section>

          <!-- ===== 成长历程：折线压到 110px，饼图去掉（分布已由上面的柱状图承担） ===== -->
          <section class="gv-card">
            <header class="gv-card-head">
              <h3 class="gv-card-title">成长历程</h3>
              <span class="gv-card-meta">{{ growthTrendInsight }}</span>
            </header>
            <div class="gv-mini is-line">
              <v-chart v-if="profile?.monthly_trend?.length" :option="growthLineOption" class="gv-line-chart" autoresize />
              <el-empty v-else description="暂无数据" :image-size="40" />
            </div>
          </section>
          </div>

          <div class="gv-col-side">
          <!-- 成长记录 -->
          <section class="gv-card gv-records">
            <header class="gv-card-head">
              <h3 class="gv-card-title">成长记录</h3>
              <span class="gv-card-meta" v-if="growthRecords.length">{{ growthRecords.length }} 条</span>
              <button v-if="growthRecords.length > 3" class="gv-text-btn" type="button" @click="allRecordsVisible = true">全部</button>
            </header>
            <div v-if="growthRecords.length" class="gv-record-list">
              <button
                v-for="r in growthRecords.slice(0, 3)"
                :key="r.id"
                class="gv-record"
                type="button"
                @click="showRecordDetail(r)"
              >
                <span class="gv-record-dot" :style="{ background: dotColor(r.type) }"></span>
                <span class="gv-record-main">
                  <span class="gv-record-title">{{ r.title }}</span>
                  <span class="gv-record-sub">{{ typeLabel(r.type) }} · {{ formatGrowthDate(r.date) }}</span>
                </span>
                <el-icon class="gv-record-arrow" :size="14"><ArrowRight /></el-icon>
              </button>
            </div>
            <p v-else class="gv-empty-text">还没有成长记录，点右上角「记一笔」开始</p>
            <button class="gv-add-block" type="button" @click="openDialog">
              <el-icon :size="14"><Plus /></el-icon>
              <span>添加成长记录</span>
            </button>
          </section>

          <!-- 项目展示 -->
          <section class="gv-card">
            <header class="gv-card-head">
              <h3 class="gv-card-title">项目展示</h3>
              <span class="gv-card-meta" v-if="projects.length">{{ projects.length }} 个</span>
              <button v-if="projects.length > 3" class="gv-text-btn" type="button" @click="showAllProjects = !showAllProjects">{{ showAllProjects ? '收起' : '更多' }}</button>
            </header>
            <div v-if="projects.length" class="gv-project-list">
              <button v-for="p in visibleProjects" :key="p.id" class="gv-project" type="button" @click="editProject(p)">
                <span class="gv-project-icon" :class="p.is_team ? 'team' : 'solo'">
                  <el-icon :size="15"><UserFilled v-if="p.is_team" /><User v-else /></el-icon>
                </span>
                <span class="gv-project-main">
                  <span class="gv-project-name">{{ p.project_name }}</span>
                  <span class="gv-project-sub">{{ p.start_date }} ~ {{ p.end_date || '至今' }}<template v-if="p.is_team && p.team_members"> · {{ p.team_members }}</template></span>
                </span>
                <el-icon class="gv-record-arrow" :size="14"><ArrowRight /></el-icon>
              </button>
            </div>
            <p v-else class="gv-empty-text">还没有项目，可以把课程设计、竞赛作品放进来</p>
            <button class="gv-add-block" type="button" @click="openProjectDialog">
              <el-icon :size="14"><Plus /></el-icon>
              <span>添加项目</span>
            </button>
          </section>

          <!-- 技能与兴趣（AI 归纳版）
               标签不再由学生手动增删：绵小城依据成长档案（成长记录 / 项目作品 / 课程成绩 /
               对话沉淀）自动归纳，学生只读查看；点击任意标签展开「来源证据」，
               能直接看到这条标签是从哪一条档案推出来的，避免出现无依据的标签。 -->
          <section class="gv-card skills-card">
            <header class="gv-card-head">
              <h3 class="gv-card-title">技能与兴趣</h3>
              <span class="gv-card-meta" v-if="aiTags.length">绵小城归纳 · {{ aiTags.length }}</span>
            </header>
            <div class="skills-body skills-body-compact">
              <div v-if="aiTags.length" class="tag-cloud">
                <button
                  v-for="t in aiTags"
                  :key="t.key"
                  type="button"
                  class="ai-tag"
                  :class="[`is-${t.kind}`, { active: activeTagKey === t.key }]"
                  @click="toggleTagEvidence(t.key)"
                >
                  <span class="ai-tag-name">{{ t.name }}</span>
                  <span class="ai-tag-count">{{ t.evidence.length }}</span>
                </button>
              </div>
              <p v-else class="skills-empty">成长档案还很空，记录一条成长或完成一次打卡后，绵小城会自动归纳标签</p>

              <div v-if="activeTag" class="tag-evidence">
                <div class="tag-evidence-head">
                  <span class="tag-evidence-head-title">{{ activeTag.name }} · 来源证据</span>
                  <button class="tag-evidence-close" type="button" @click="activeTagKey = ''">收起</button>
                </div>
                <div v-if="activeTag.evidence.length" class="tag-evidence-list">
                  <div v-for="(e, i) in activeTag.evidence" :key="i" class="tag-evidence-item">
                    <span class="tag-evidence-label" :class="`src-${e.source}`">{{ e.label }}</span>
                    <span class="tag-evidence-main">
                      <span class="tag-evidence-title">{{ e.title }}</span>
                      <span class="tag-evidence-detail">{{ e.detail }}<template v-if="e.date"> · {{ e.date }}</template></span>
                    </span>
                  </div>
                </div>
                <p v-else class="tag-evidence-empty">这个标签来自对话记忆，暂时没有可展示的档案条目</p>
              </div>
            </div>
          </section>
          </div>

          <!-- Dialogs -->
          <ResponsivePopup v-model="projectDialogVisible" :title="editingProject ? '编辑项目' : '添加项目'" width="500px">
            <el-form ref="projectFormRef" :model="projectForm" label-width="100px" :rules="projectRules">
              <el-form-item label="项目名称" prop="project_name"><el-input v-model="projectForm.project_name" placeholder="请输入项目名称，如：基于大数据的智慧校园平台" /></el-form-item>
              <el-row :gutter="20">
                <el-col :span="12"><el-form-item label="开始日期" prop="start_date"><el-date-picker v-model="projectForm.start_date" type="date" value-format="YYYY-MM-DD" style="width:100%" placeholder="请选择开始日期" /></el-form-item></el-col>
                <el-col :span="12"><el-form-item label="结束日期"><el-date-picker v-model="projectForm.end_date" type="date" value-format="YYYY-MM-DD" style="width:100%" clearable placeholder="不填表示进行中" /></el-form-item></el-col>
              </el-row>
              <el-form-item label="是否团队"><el-switch v-model="projectForm.is_team" active-text="团队" inactive-text="个人" /></el-form-item>
              <el-form-item v-if="projectForm.is_team" label="团队成员" prop="team_members"><el-input v-model="projectForm.team_members" placeholder="逗号分隔，如：张三, 李四, 王五" /></el-form-item>
              <el-form-item label="项目成果"><UploadBtn v-model="projectForm.attachment_url" /></el-form-item>
            </el-form>
            <template #footer>
              <el-button v-if="editingProject" type="danger" text @click="handleDeleteProject(editingProject.id)">删除项目</el-button>
              <el-button @click="projectDialogVisible = false">取消</el-button>
              <el-button type="primary" @click="handleSaveProject">{{ editingProject ? '保存' : '添加' }}</el-button>
            </template>
          </ResponsivePopup>

          <ResponsivePopup v-model="dialogVisible" :title="(form.id ? '编辑成长记录 — ' : '添加成长记录 — ') + typeLabel(form.type)" width="600px" class="growth-dialog">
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
                  <el-form-item label="日期" prop="date"><el-date-picker v-model="form.date" type="date" value-format="YYYY-MM-DD" style="width:100%" placeholder="请选择发生日期" /></el-form-item>
                </el-col>
              </el-row>
              <template v-if="form.type === 'honor'">
                <el-form-item label="荣誉等级" prop="honor_level"><el-select v-model="form.honor_level" placeholder="请选择荣誉等级" style="width:100%"><el-option label="校级" value="校级" /><el-option label="省级" value="省级" /><el-option label="国家级" value="国家级" /><el-option label="国际级" value="国际级" /></el-select></el-form-item>
                <el-form-item label="荣誉名称" prop="title"><el-input v-model="form.title" placeholder="例如：国家奖学金" /></el-form-item>
                <el-form-item label="荣誉描述"><el-input v-model="form.description" type="textarea" :rows="2" placeholder="颁发单位、获奖时间等" /></el-form-item>
                <el-form-item label="证明材料"><UploadBtn v-model="form.attachment_url" /></el-form-item>
              </template>
              <template v-if="form.type === 'competition'">
                <el-form-item label="竞赛名称" prop="title"><el-input v-model="form.title" placeholder="例如：ACM-ICPC国际大学生程序设计竞赛" /></el-form-item>
                <el-form-item label="主办方"><el-input v-model="form.organizer" placeholder="例如：ACM/ICPC组委会" /></el-form-item>
                <el-form-item label="竞赛等级" prop="competition_level"><el-select v-model="form.competition_level" placeholder="请选择竞赛等级" style="width:100%"><el-option label="校级" value="校级" /><el-option label="省级" value="省级" /><el-option label="国家级" value="国家级" /><el-option label="国际级" value="国际级" /></el-select></el-form-item>
                <el-form-item label="获奖情况"><el-input v-model="form.description" type="textarea" :rows="2" placeholder="金奖/银奖/铜奖/一等奖等" /></el-form-item>
                <el-form-item label="证明材料"><UploadBtn v-model="form.attachment_url" /></el-form-item>
              </template>
              <template v-if="form.type === 'practice'">
                <el-form-item label="实践类型" prop="practice_type"><el-select v-model="form.practice_type" placeholder="请选择实践类型" style="width:100%"><el-option label="社会志愿活动" value="社会志愿活动" /><el-option label="三下乡" value="三下乡" /><el-option label="支教" value="支教" /><el-option label="西部计划" value="西部计划" /><el-option label="筑梦扬帆计划" value="筑梦扬帆计划" /><el-option label="其他社会实践" value="其他社会实践" /></el-select></el-form-item>
                <el-form-item label="实践名称" prop="title"><el-input v-model="form.title" placeholder="例如：暑期三下乡支教活动" /></el-form-item>
                <el-form-item label="实践描述"><el-input v-model="form.description" type="textarea" :rows="2" placeholder="实践内容、服务时长等" /></el-form-item>
                <el-form-item label="荣誉证明"><el-input v-model="form.practice_certificate" type="textarea" :rows="2" placeholder="优秀志愿者证书/表彰文件等" /></el-form-item>
                <el-form-item label="证明材料"><UploadBtn v-model="form.attachment_url" /></el-form-item>
              </template>
              <template v-if="form.type === 'paper'">
                <el-form-item label="论文题目" prop="paper_name"><el-input v-model="form.paper_name" placeholder="论文完整标题" /></el-form-item>
                <el-form-item label="期刊类型" prop="paper_type"><el-select v-model="form.paper_type" placeholder="请选择期刊类型" style="width:100%"><el-option label="普刊" value="普刊" /><el-option label="核心期刊" value="核心期刊" /><el-option label="SCI" value="SCI" /><el-option label="EI" value="EI" /><el-option label="顶刊" value="顶刊" /><el-option label="会议论文" value="会议论文" /></el-select></el-form-item>
                <el-form-item label="第一作者"><el-input v-model="form.first_author" placeholder="姓名，如：张三" /></el-form-item>
                <el-row :gutter="20">
                  <el-col :span="12"><el-form-item label="第二作者"><el-input v-model="form.second_author" placeholder="姓名" /></el-form-item></el-col>
                  <el-col :span="12"><el-form-item label="第三作者"><el-input v-model="form.third_author" placeholder="姓名" /></el-form-item></el-col>
                </el-row>
                <el-form-item label="备注"><el-input v-model="form.description" type="textarea" :rows="2" placeholder="发表时间、期刊名称等" /></el-form-item>
                <el-form-item label="证明材料"><UploadBtn v-model="form.attachment_url" /></el-form-item>
              </template>
              <template v-if="form.type === 'achievement'">
                <el-form-item label="成果类型" prop="achievement_type"><el-select v-model="form.achievement_type" placeholder="请选择成果类型" style="width:100%"><el-option label="发明专利" value="发明专利" /><el-option label="实用新型专利" value="实用新型专利" /><el-option label="外观设计专利" value="外观设计专利" /><el-option label="软件著作权" value="软件著作权" /><el-option label="作品著作权" value="作品著作权" /></el-select></el-form-item>
                <el-form-item label="成果名称" prop="achievement_name"><el-input v-model="form.achievement_name" placeholder="专利/软著名称" /></el-form-item>
                <el-form-item label="成果标题"><el-input v-model="form.title" placeholder="简短标题" /></el-form-item>
                <el-form-item label="成果描述"><el-input v-model="form.description" type="textarea" :rows="2" placeholder="授权号、申请日等信息" /></el-form-item>
                <el-form-item label="证明材料"><UploadBtn v-model="form.attachment_url" /></el-form-item>
              </template>
            </el-form>
            <template #footer>
              <el-button @click="dialogVisible = false">取消</el-button>
              <el-button type="primary" @click="handleAdd">{{ form.id ? '保存修改' : '确认添加' }}</el-button>
            </template>
          </ResponsivePopup>

          <!-- 查看全部成长记录 -->
          <ResponsivePopup v-model="allRecordsVisible" title="全部成长记录" width="680px" top="5vh">
            <div class="all-records-scroll">
              <div v-for="r in growthRecords" :key="r.id" class="record-card">
                <div class="record-left">
                  <div class="record-dot" :style="{ background: dotColor(r.type) }"></div>
                </div>
                <div class="record-body">
                  <div class="record-top">
                    <el-tag :type="typeTagType(r.type)" size="small" effect="dark" round>{{ typeLabel(r.type) }}</el-tag>
                    <span class="record-date">{{ formatGrowthDate(r.date) }}</span>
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
                </div>
              </div>
            </div>
          </ResponsivePopup>

          <!-- 成长记录详情（小内容：移动端=底部动作面板 / 桌面端=方案A弹窗） -->
          <ActionSheet v-model="recordDetailVisible" :title="recordDetail?.title || '记录详情'" width="420px" class="record-detail-dialog">
            <template v-if="recordDetail">
              <div class="rd-header">
                <el-tag :type="typeTagType(recordDetail.type)" size="small" effect="dark" round>{{ typeLabel(recordDetail.type) }}</el-tag>
                <span class="rd-date">{{ formatGrowthDate(recordDetail.date) }}</span>
              </div>
              <div v-if="recordDetail.description" class="rd-desc">{{ recordDetail.description }}</div>
              <div class="rd-fields">
                <template v-if="recordDetail.type === 'honor'">
                  <div v-if="recordDetail.honor_level" class="rd-field"><span class="rd-label">荣誉等级</span><span class="rd-value">{{ recordDetail.honor_level }}</span></div>
                </template>
                <template v-else-if="recordDetail.type === 'competition'">
                  <div v-if="recordDetail.organizer" class="rd-field"><span class="rd-label">主办方</span><span class="rd-value">{{ recordDetail.organizer }}</span></div>
                  <div v-if="recordDetail.competition_level" class="rd-field"><span class="rd-label">竞赛等级</span><span class="rd-value">{{ recordDetail.competition_level }}</span></div>
                </template>
                <template v-else-if="recordDetail.type === 'practice'">
                  <div v-if="recordDetail.practice_type" class="rd-field"><span class="rd-label">实践类型</span><span class="rd-value">{{ recordDetail.practice_type }}</span></div>
                  <div v-if="recordDetail.practice_certificate" class="rd-field"><span class="rd-label">荣誉证明</span><span class="rd-value">{{ recordDetail.practice_certificate }}</span></div>
                </template>
                <template v-else-if="recordDetail.type === 'paper'">
                  <div v-if="recordDetail.paper_name" class="rd-field"><span class="rd-label">论文题目</span><span class="rd-value">{{ recordDetail.paper_name }}</span></div>
                  <div v-if="recordDetail.paper_type" class="rd-field"><span class="rd-label">期刊类型</span><span class="rd-value">{{ recordDetail.paper_type }}</span></div>
                  <div v-if="recordDetail.first_author" class="rd-field"><span class="rd-label">作者</span><span class="rd-value">{{ [recordDetail.first_author, recordDetail.second_author, recordDetail.third_author].filter(Boolean).join('、') }}</span></div>
                </template>
                <template v-else-if="recordDetail.type === 'achievement'">
                  <div v-if="recordDetail.achievement_name" class="rd-field"><span class="rd-label">成果名称</span><span class="rd-value">{{ recordDetail.achievement_name }}</span></div>
                  <div v-if="recordDetail.achievement_type" class="rd-field"><span class="rd-label">成果类型</span><span class="rd-value">{{ recordDetail.achievement_type }}</span></div>
                </template>
                <div v-if="recordDetail.attachment_url" class="rd-field"><span class="rd-label">证明材料</span><el-link type="primary" :href="recordDetail.attachment_url" target="_blank">查看附件</el-link></div>
              </div>
            </template>
            <template #footer>
              <el-button type="danger" plain @click="removeGrowthRecordFromDetail">删除</el-button>
              <el-button @click="editGrowthRecordFromDetail">编辑</el-button>
              <el-button @click="recordDetailVisible = false">关闭</el-button>
            </template>
          </ActionSheet>
          </template>

        </div>
        </Transition>

        <!-- 计算规则说明（小内容：移动端=底部动作面板 / 桌面端=方案A弹窗；独立于各页签，始终可触发） -->
        <ActionSheet v-model="formulaDialogVisible" :title="formulaDialogTitle" width="700px" class="formula-dialog">          <!-- GPA 计算规则 -->
          <template v-if="formulaDialogType === 'gpa'">
            <div class="formula-tip">
              <el-icon><InfoFilled /></el-icon>
              <span>当前 GPA 即已录入的全部课程绩点的平均值。<b>注意：</b>这里采用的是简单平均而非按学分加权平均。</span>
            </div>
            <div class="formula-block">
              <div class="formula-title">计算公式</div>
              <div class="formula-line">平均GPA =（课程1绩点 + 课程2绩点 + … + 课程{{ gradeAnalysis.stats.total_courses }}绩点）÷ 课程总数</div>
              <div class="formula-sub">
                当前数据：共 <b>{{ gradeAnalysis.stats.total_courses }}</b> 门课程，当前 GPA = <b>{{ Number(gradeAnalysis.stats.avg_gpa).toFixed(2) }}</b>
              </div>
            </div>
            <div class="formula-block">
              <div class="formula-title">各课程绩点明细 <span style="font-weight:400;font-size:12px;color:#999">（便于找出拉低平均绩点的课程）</span></div>
              <div class="formula-table-wrap">
                <table class="formula-table">
                  <thead>
                    <tr><th>课程</th><th>学期</th><th>分数</th><th>绩点</th><th>学分</th></tr>
                  </thead>
                  <tbody>
                    <tr v-for="(c, idx) in gpaFormulaCourses" :key="idx">
                      <td class="ft-name">{{ c.course_name }}</td>
                      <td>{{ c.semester }}</td>
                      <td>{{ c.score ?? '--' }}</td>
                      <td class="ft-gpa" :class="{ low: c.gpa < 3.5 }">{{ c.gpa.toFixed(2) }}</td>
                      <td>{{ c.credit }}</td>
                    </tr>
                  </tbody>
                </table>
              </div>
            </div>
            <div class="formula-tip">
              <el-icon><WarningFilled /></el-icon>
              <span>提升建议：重点提升绩点低于平均值的课程，绩点低于 3.5 的课程（红色标注）是提高整体 GPA 的关键突破口。</span>
            </div>
          </template>

          <!-- 综合评分计算规则 -->
          <template v-else>
            <div class="formula-tip">
              <el-icon><InfoFilled /></el-icon>
              <span>综合评分由 <b>5 个能力维度</b>构成，每个维度满分 100 分，综合评分即 5 个维度得分的<b>平均值</b>。</span>
            </div>
            <div class="formula-block">
              <div class="formula-title">计算公式</div>
              <div class="formula-line">综合评分 =（学术素养 + 创新能力 + 实践能力 + 社交素养 + 综合素质）÷ 5</div>
              <div class="formula-sub">
                当前数据：综合评分 = 各维度得分之和 ÷ 5 = <b>{{ profile?.total_score ?? '--' }}</b>
              </div>
            </div>
            <div class="formula-block">
              <div class="formula-title">各维度得分与计算规则</div>
              <div class="formula-dims">
                <div v-for="d in scoreDetail.dims" :key="d.name" class="formula-dim">
                  <div class="fd-top">
                    <span class="fd-name">{{ d.name }}</span>
                    <span class="fd-value">{{ d.value }} 分</span>
                  </div>
                  <div class="fd-bar"><div class="fd-bar-inner" :style="{ width: d.value + '%', background: fdColor(d.value) }"></div></div>
                  <div class="fd-formula">min(100, {{ d.formula }})</div>
                </div>
              </div>
            </div>
            <div class="formula-tip">
              <el-icon><WarningFilled /></el-icon>
              <span>提升建议：优先补齐得分偏低的维度（<b>{{ scoreSuggest(scoreDetail.dims) }}</b>），多记录成长档案、参与竞赛/实践、完善技能与兴趣，即可快速提升综合评分。</span>
            </div>
          </template>
          <template #footer>
            <el-button @click="formulaDialogVisible = false">关闭</el-button>
          </template>
        </ActionSheet>

        <!-- ===== 请假服务子页（v3 新增）=====
            把原工作台的「请假申请 / 证明申请 / 项目申请」三个入口融合成一个子页，
            顶部用分段控制切换（对照 Apple Health 的「分类浏览」+ iOS 分段控件）。
            设计沿用子页规范：白卡 + 每页一个识别色（葡萄紫 #6d28d9，与课表赭橙 / 成绩青绿 / 成长靛蓝互不串色），
            表单项按 8px 节奏收紧，主按钮通栏。
            注意：这里用 v-if 而非 v-else-if —— 本页与 growth 之间隔着 Transition 边界，
            链式写法会因中间的独立弹窗元素而编译失败。 -->
        <div v-if="activeTab === 'service'" key="service" class="service-view">
          <template v-if="isMobile">
          <!-- v5：美团订单流——顶部当前申请进度（无图标），表单收进「发起新申请」二级
               仅移动端；桌面端保持 v3 的「分段控件 + 常驻表单」原样。 -->
          <div v-if="isMobile && svCurrent" class="sv-current">
            <span class="svc-cap">当前进行中的申请</span>
            <h4 class="svc-title">{{ svCurrent.title }}</h4>
            <div class="svc-steps">
              <div class="svc-step done"><i>✓</i><p>已提交</p></div>
              <div class="svc-step cur"><i></i><p>审批中</p></div>
              <div class="svc-step"><i></i><p>完成</p></div>
            </div>
            <p class="svc-hint">预计 24 小时内出结果，进展会同步到主页心情卡提醒</p>
          </div>
          <button v-if="isMobile" type="button" class="sv-cta" @click="svShowForms = !svShowForms">
            {{ svShowForms ? '收起申请表单' : '＋ 发起新申请' }}
          </button>
          <div v-show="isMobile ? svShowForms : true" class="sv-forms">
          <div class="sv-segment" role="tablist" aria-label="申请类型">
            <button v-for="t in SERVICE_TABS" :key="t.key" type="button" role="tab"
              :aria-selected="svTab === t.key"
              :class="['sv-seg-item', { active: svTab === t.key }]"
              @click="svTab = t.key">{{ t.label }}</button>
          </div>

          <!-- 请假 -->
          <div v-show="svTab === 'leave'" class="sv-card">
            <div class="sv-tip"><el-icon :size="13"><InfoFilled /></el-icon><span>提交后由管理员审批，请如实填写</span></div>
            <div class="sv-field">
              <label class="sv-label">请假类型<i class="sv-req">*</i></label>
              <el-select v-model="svLeave.leave_type" placeholder="请选择" style="width:100%">
                <el-option label="课假" value="课假" /><el-option label="公假" value="公假" /><el-option label="宿假" value="宿假" />
                <el-option label="事假" value="事假" /><el-option label="病假" value="病假" /><el-option label="其他" value="其他" />
              </el-select>
            </div>
            <div class="sv-row2">
              <div class="sv-field"><label class="sv-label">开始日期<i class="sv-req">*</i></label>
                <el-date-picker v-model="svLeave.start_date" type="date" value-format="YYYY-MM-DD" placeholder="开始" style="width:100%" :disabled-date="svDisableStart" /></div>
              <div class="sv-field"><label class="sv-label">结束日期<i class="sv-req">*</i></label>
                <el-date-picker v-model="svLeave.end_date" type="date" value-format="YYYY-MM-DD" placeholder="结束" style="width:100%" :disabled-date="svDisableEnd" /></div>
            </div>
            <!-- 宿假专属：宿舍位置 -->
            <div v-if="svLeave.leave_type === '宿假'" class="sv-row2">
              <div class="sv-field"><label class="sv-label">宿舍楼<i class="sv-req">*</i></label><el-input v-model="svLeave.dormitory_building" placeholder="如：A栋" /></div>
              <div class="sv-field"><label class="sv-label">宿舍号<i class="sv-req">*</i></label><el-input v-model="svLeave.dormitory_room" placeholder="如：301" /></div>
            </div>
            <!-- 类型相关补充信息：不同假种要交代的内容不同 -->
            <div v-if="svLeaveExtra" class="sv-field">
              <label class="sv-label">{{ svLeaveExtra.label }}<i class="sv-req">*</i></label>
              <el-input v-model="svLeave.extra" :placeholder="svLeaveExtra.placeholder" />
            </div>
            <div class="sv-field">
              <label class="sv-label">请假理由<i class="sv-req">*</i></label>
              <el-input v-model="svLeave.reason" type="textarea" :rows="3" :placeholder="svLeaveReasonPlaceholder" />
            </div>
            <!-- 证明材料：任何假种都必须上传 -->
            <div class="sv-field">
              <label class="sv-label">{{ svLeaveProofLabel }}<i class="sv-req">*</i></label>
              <UploadBtn @uploaded="svLeave.attachments.push($event)" />
              <div v-if="svLeave.attachments.length" class="sv-files">
                <el-tag v-for="(f, i) in svLeave.attachments" :key="i" closable type="info" @close="svLeave.attachments.splice(i, 1)">{{ svFileName(f) }}</el-tag>
              </div>
              <p class="sv-hint-text">{{ svLeaveProofHint }}</p>
            </div>
            <!-- 宿假额外要求家长知情同意 -->
            <div v-if="svLeave.leave_type === '宿假'" class="sv-field">
              <label class="sv-label">家长知情同意<i class="sv-req">*</i></label>
              <UploadBtn v-model="svLeave.parent_proof" />
            </div>
            <button class="sv-submit" type="button" :disabled="svSubmitting" @click="svSubmitLeave">{{ svSubmitting ? '提交中…' : '提交申请' }}</button>
          </div>

          <!-- 证明 -->
          <div v-show="svTab === 'certificate'" class="sv-card">
            <div class="sv-field">
              <label class="sv-label">证明类型</label>
              <el-select v-model="svCert.certificate_type" placeholder="请选择" style="width:100%">
                <el-option label="在校证明" value="在校证明" /><el-option label="成绩单" value="成绩单" />
                <el-option label="在读证明" value="在读证明" /><el-option label="学籍证明" value="学籍证明" /><el-option label="其他" value="其他" />
              </el-select>
            </div>
            <div class="sv-field"><label class="sv-label">用途说明</label><el-input v-model="svCert.content" type="textarea" :rows="3" placeholder="请说明开具证明的用途" /></div>
            <div class="sv-field"><label class="sv-label">所需份数</label><el-input-number v-model="svCert.quantity" :min="1" :max="20" style="width:100%" /></div>
            <div class="sv-field"><label class="sv-label">附件材料</label><UploadBtn @uploaded="(u: string) => svCert.attachments.push(u)" />
              <div class="sv-files"><el-tag v-for="(f, i) in svCert.attachments" :key="i" closable @close="svCert.attachments.splice(i, 1)">{{ svFileName(f) }}</el-tag></div></div>
            <button class="sv-submit" type="button" :disabled="svSubmitting" @click="svSubmitCert">{{ svSubmitting ? '提交中…' : '提交申请' }}</button>
          </div>

          <!-- 项目 -->
          <div v-show="svTab === 'project'" class="sv-card">
            <div class="sv-field">
              <label class="sv-label">项目类型</label>
              <el-select v-model="svProject.project_type" placeholder="请选择" style="width:100%">
                <el-option label="竞赛项目" value="竞赛项目" /><el-option label="科研项目" value="科研项目" />
                <el-option label="社会实践" value="社会实践" /><el-option label="创业项目" value="创业项目" />
                <el-option label="学生工作" value="学生工作" /><el-option label="其他" value="其他" />
              </el-select>
            </div>
            <div class="sv-field"><label class="sv-label">项目名称</label><el-input v-model="svProject.title" placeholder="请输入项目名称" /></div>
            <div class="sv-row2">
              <div class="sv-field"><label class="sv-label">指导老师</label><el-input v-model="svProject.advisor" placeholder="姓名" /></div>
              <div class="sv-field"><label class="sv-label">预算（元）</label><el-input-number v-model="svProject.budget" :min="0" :step="100" style="width:100%" /></div>
            </div>
            <div class="sv-field"><label class="sv-label">团队成员</label><el-input v-model="svProject.team_members" placeholder="多个用逗号隔开" /></div>
            <div class="sv-row2">
              <div class="sv-field"><label class="sv-label">开始日期</label><el-date-picker v-model="svProject.start_date" type="date" value-format="YYYY-MM-DD" placeholder="开始" style="width:100%" /></div>
              <div class="sv-field"><label class="sv-label">结束日期</label><el-date-picker v-model="svProject.end_date" type="date" value-format="YYYY-MM-DD" placeholder="结束" style="width:100%" /></div>
            </div>
            <div class="sv-field"><label class="sv-label">项目简介</label><el-input v-model="svProject.content" type="textarea" :rows="4" placeholder="项目背景、目标、预期成果" /></div>
            <div class="sv-field"><label class="sv-label">附件材料</label><UploadBtn @uploaded="(u: string) => svProject.attachments.push(u)" />
              <div class="sv-files"><el-tag v-for="(f, i) in svProject.attachments" :key="i" closable @close="svProject.attachments.splice(i, 1)">{{ svFileName(f) }}</el-tag></div></div>
            <button class="sv-submit" type="button" :disabled="svSubmitting" @click="svSubmitProject">{{ svSubmitting ? '提交中…' : '提交申请' }}</button>
          </div>
          </div>

          <!-- v5：申请 / 工单记录（请假/证明/项目与工单分视图，原「我的申请」「我的工单」并入这里）——仅移动端 -->
          <div class="sv-records">
            <div class="ai-sec-head">
              <h3 class="ai-sec-title">我的记录</h3>
              <span class="ai-sec-count">{{ svVisibleRecords.length }} 条</span>
            </div>
            <div class="sv-rec-switch" role="tablist" aria-label="记录类型">
              <button
                v-for="v in SV_VIEWS"
                :key="v.key"
                type="button"
                class="sv-rec-switch-item"
                :class="{ active: svView === v.key }"
                @click="switchSvView(v.key)"
              >{{ v.label }}</button>
            </div>
            <div
              v-for="r in svVisibleRecords"
              :key="r.kind + '-' + r.id"
              class="svr-row"
              :class="{ 'is-clickable': !isMobile }"
              @click="openSvDetail(r)"
            >
              <div class="svr-main">
                <h5>{{ r.title }}</h5>
                <small>{{ r.date }}</small>
                <p v-if="r.status === 'rejected' && r.note" class="svr-reject">退回原因：{{ r.note }}</p>
              </div>
              <div class="svr-actions">
                <span class="svr-st" :class="svStatusClass(r.status)">{{ svStatusLabel(r.status) }}</span>
                <button
                  v-if="!isMobile && r.status === 'pending'"
                  type="button"
                  class="svr-cancel"
                  :disabled="svCancelBusy === `${r.kind}-${r.id}`"
                  @click.stop="svCancelRecord(r)"
                >{{ svCancelBusy === `${r.kind}-${r.id}` ? '撤销中' : '撤销' }}</button>
              </div>
            </div>
            <p v-if="!svVisibleRecords.length && !svRecordsLoading" class="ai-empty">
              {{ svView === 'ticket' ? '还没有工单记录' : svView === 'leave' ? '还没有申请记录' : '还没有申请记录' }}
            </p>
          </div>

          <!-- 申请/工单详情（桌面端）：撤回历史能力，移动端保持原列表版式 -->
          <el-drawer v-model="svDetailVisible" title="申请详情" size="420px" append-to-body>
            <div v-if="svDetail" class="sv-detail">
              <div class="sv-detail-head">
                <h4>{{ svDetail.title }}</h4>
                <span class="svr-st" :class="svStatusClass(svDetail.status)">{{ svStatusLabel(svDetail.status) }}</span>
              </div>
              <div class="sv-detail-meta">
                <p><span>类型</span><b>{{ svDetail.kind === 'leave' ? '请假申请' : '办事工单' }}</b></p>
                <template v-if="svDetail.kind === 'leave'">
                  <p><span>请假类型</span><b>{{ svLeaveTypeLabel(svDetail.detail?.leave_type) }}</b></p>
                  <p><span>起止日期</span><b>{{ svDetail.detail?.start_date }} ~ {{ svDetail.detail?.end_date }}</b></p>
                  <p><span>提交时间</span><b>{{ svTime(svDetail.detail?.created_at) }}</b></p>
                  <p><span>更新时间</span><b>{{ svTime(svDetail.detail?.updated_at) }}</b></p>
                </template>
                <template v-else>
                  <p><span>工单类型</span><b>{{ svTicketTypeLabel(svDetail.detail?.type) }}</b></p>
                  <p><span>提交时间</span><b>{{ svTime(svDetail.detail?.created_at) }}</b></p>
                </template>
              </div>
              <div class="sv-detail-block">
                <span>{{ svDetail.kind === 'leave' ? '请假理由' : '内容' }}</span>
                <p>{{ svDetail.kind === 'leave' ? (svDetail.detail?.reason || '—') : (svDetail.detail?.content || '—') }}</p>
              </div>
              <div v-if="svDetail.note" class="sv-detail-block is-reject">
                <span>退回原因</span>
                <p>{{ svDetail.note }}</p>
              </div>
              <div v-if="svDetail.kind === 'ticket' && svDetail.detail?.attachments?.length" class="sv-detail-block">
                <span>附件</span>
                <p>
                  <a
                    v-for="(a, i) in svDetail.detail.attachments"
                    :key="i"
                    :href="a"
                    target="_blank"
                    rel="noopener"
                  >{{ svFileName(a) }}</a>
                </p>
              </div>
              <div class="sv-detail-actions">
                <button
                  v-if="svDetail.status === 'pending'"
                  type="button"
                  class="svr-cancel"
                  :disabled="svCancelBusy === `${svDetail.kind}-${svDetail.id}`"
                  @click="svCancelRecord(svDetail)"
                >撤销申请</button>
                <button type="button" class="sv-detail-close" @click="svDetailVisible = false">关闭</button>
              </div>
            </div>
          </el-drawer>
          </template>

          <template v-else>
            <div class="sv-oa-toolbar">
              <div>
                <span class="sv-oa-kicker">APPROVALS</span>
                <p>共 {{ svRecords.length }} 条 · 待审批 {{ svCounts.pending }} 条</p>
              </div>
              <div class="sv-oa-toolbar-actions">
                <button type="button" @click="loadServiceRecords">刷新</button>
                <button type="button" class="is-primary" @click="svOpenApply()">＋ 发起申请</button>
              </div>
            </div>

            <div class="sv-oa">
              <aside class="sv-oa-side">
                <header class="sv-oa-side-head">
                  <div>
                    <h3>我的申请</h3>
                    <p>按状态与类型筛选</p>
                  </div>
                  <span>{{ svFilteredRecords.length }} 条</span>
                </header>

                <div class="sv-oa-status">
                  <button
                    v-for="f in SV_STATUS_FILTERS" :key="f.key"
                    type="button" class="sv-oa-chip"
                    :class="{ 'is-active': svStatusFilter === f.key }"
                    @click="svStatusFilter = f.key"
                  >{{ f.label }}<em>{{ svCounts[f.key] }}</em></button>
                </div>
                <div class="sv-oa-type">
                  <button
                    v-for="f in SV_TYPE_FILTERS" :key="f.key"
                    type="button" class="sv-oa-type-chip"
                    :class="{ 'is-active': svTypeFilter === f.key }"
                    @click="svTypeFilter = f.key"
                  >{{ f.label }}</button>
                </div>
                <div class="sv-oa-search">
                  <el-icon :size="13"><Search /></el-icon>
                  <input
                    v-model="svKeyword" type="search" placeholder="搜索标题 / 事由 / 审批意见"
                    @focus="svAssistOpen = true" @blur="closeSvAssist"
                    @keyup.enter="submitSvSearch" @keydown.esc="svAssistOpen = false"
                  />
                  <button v-if="svKeyword" type="button" @click="svKeyword = ''">×</button>
                  <SearchAssistPanel
                    v-if="svAssistOpen && (svHistory.length || svRecommendations.length)"
                    :history="svHistory"
                    :recommendations="svRecommendations"
                    recommend-title="最近申请"
                    @pick="pickSvSearch"
                    @remove-history="removeSvHistory"
                    @clear-history="clearSvHistory"
                  />
                </div>

                <div v-if="svFilteredRecords.length" class="sv-oa-list">
                  <button
                    v-for="r in svFilteredRecords" :key="r.key"
                    type="button" class="sv-oa-row"
                    :class="{ 'is-active': svSelectedKey === r.key }"
                    @click="svSelectRecord(r)"
                  >
                    <span class="sv-oa-row-top">
                      <b>{{ r.title }}</b>
                      <i :class="svStatusClass(r.status)">{{ svStatusLabel(r.status) }}</i>
                    </span>
                    <span class="sv-oa-row-meta">{{ r.subtypeLabel }} · {{ r.dateText }}</span>
                    <span v-if="r.note" class="sv-oa-row-note">{{ r.note }}</span>
                  </button>
                </div>
                <p v-else class="sv-oa-empty">没有符合条件的申请</p>
              </aside>

              <section class="sv-oa-detail">
                <template v-if="svSelected">
                  <header class="sv-oa-detail-head">
                    <div>
                      <p class="sv-oa-detail-kicker">#{{ svSelected.id }} · {{ svSelected.kind === 'leave' ? '请假申请' : '办事工单' }}</p>
                      <h2>{{ svSelected.title }}</h2>
                      <p class="sv-oa-detail-sub">提交于 {{ svFmtTime(svSelected.createdAt) }}</p>
                    </div>
                    <span class="sv-oa-status-pill" :class="svStatusClass(svSelected.status)">{{ svStatusLabel(svSelected.status) }}</span>
                  </header>

                  <div class="sv-oa-meta">
                    <div><span>类型</span><b>{{ svSelected.subtypeLabel }}</b></div>
                    <div><span>天数 / 数量</span><b>{{ svSelected.amountText }}</b></div>
                    <div><span>开始日期</span><b>{{ svSelected.startDate || '—' }}</b></div>
                    <div><span>结束日期</span><b>{{ svSelected.endDate || '—' }}</b></div>
                    <div><span>提交时间</span><b>{{ svFmtTime(svSelected.createdAt) }}</b></div>
                    <div><span>处理时间</span><b>{{ svFmtTime(svSelected.updatedAt) }}</b></div>
                    <div><span>审批人</span><b>{{ svSelected.approver || '管理员' }}</b></div>
                    <div><span>销假状态</span><b>{{ svSelected.returnConfirmed ? `已销假 · ${svFmtTime(svSelected.returnConfirmedAt)}` : '未销假' }}</b></div>
                  </div>

                  <div class="sv-oa-block">
                    <h4>{{ svSelected.kind === 'leave' ? '请假理由' : '申请内容' }}</h4>
                    <p class="sv-oa-text">{{ svSelected.bodyText || '—' }}</p>
                  </div>

                  <div v-if="svSelected.formEntries.length" class="sv-oa-block">
                    <h4>申请信息</h4>
                    <div class="sv-oa-form-grid">
                      <p v-for="entry in svSelected.formEntries" :key="entry[0]">
                        <span>{{ entry[0] }}</span><b>{{ entry[1] }}</b>
                      </p>
                    </div>
                  </div>

                  <div v-if="svSelected.attachments.length" class="sv-oa-block">
                    <h4>证明材料</h4>
                    <div class="sv-oa-files">
                      <a
                        v-for="(file, i) in svSelected.attachments" :key="`${file}-${i}`"
                        :href="file" target="_blank" rel="noopener"
                      >{{ svFileName(file) }} ↗</a>
                    </div>
                  </div>

                  <div v-if="svSelected.note" class="sv-oa-block" :class="{ 'is-reject': svSelected.status === 'rejected' }">
                    <h4>{{ svSelected.status === 'rejected' ? '退回原因' : '审批意见' }}</h4>
                    <p class="sv-oa-text">{{ svSelected.note }}</p>
                  </div>

                  <div class="sv-oa-block">
                    <h4>审批进度</h4>
                    <el-timeline class="sv-oa-timeline">
                      <el-timeline-item
                        v-for="node in svTimeline" :key="node.key"
                        :timestamp="node.time" :type="node.type" :hollow="node.hollow"
                      >
                        <div class="sv-oa-node">
                          <b>{{ node.title }}</b>
                          <p v-if="node.desc">{{ node.desc }}</p>
                        </div>
                      </el-timeline-item>
                    </el-timeline>
                  </div>

                  <footer class="sv-oa-foot">
                    <button
                      v-if="svSelected.status === 'pending'" type="button"
                      class="sv-oa-btn is-danger"
                      :disabled="svCancelBusy === `${svSelected.kind}-${svSelected.id}`"
                      @click="svCancelRecord(svSelected)"
                    >撤销申请</button>
                    <button
                      v-if="svSelected.kind === 'leave' && svSelected.status === 'approved' && !svSelected.returnConfirmed"
                      type="button" class="sv-oa-btn"
                      @click="svConfirmReturn(svSelected)"
                    >确认销假</button>
                    <button
                      v-if="svSelected.status === 'rejected'" type="button"
                      class="sv-oa-btn is-primary" @click="svOpenApply(svSelected)"
                    >重新申请</button>
                    <button type="button" class="sv-oa-btn is-ghost" @click="svSelectedKey = ''">关闭</button>
                  </footer>
                </template>
                <div v-else class="sv-oa-empty-detail">
                  <span>OA</span>
                  <h3>选择一条申请</h3>
                  <p>从左侧查看审批进度、证明材料与处理意见。</p>
                </div>
              </section>
            </div>

            <!-- 发起申请 -->
            <el-dialog v-model="svFormVisible" title="发起申请" width="720px" append-to-body class="sv-oa-dialog">
              <el-tabs v-model="svTab">
                <el-tab-pane label="请假" name="leave">
                  <div class="sv-oa-form">
                    <div class="sv-tip"><el-icon :size="13"><InfoFilled /></el-icon><span>提交后由管理员审批，请如实填写</span></div>
                    <div class="sv-row2">
                      <div class="sv-field"><label class="sv-label">请假类型<i class="sv-req">*</i></label>
                        <el-select v-model="svLeave.leave_type" placeholder="请选择" style="width:100%">
                          <el-option label="课假" value="课假" /><el-option label="公假" value="公假" /><el-option label="宿假" value="宿假" />
                          <el-option label="事假" value="事假" /><el-option label="病假" value="病假" /><el-option label="其他" value="其他" />
                        </el-select>
                      </div>
                      <div class="sv-field"><label class="sv-label">请假天数</label>
                        <div class="sv-oa-static">{{ svLeave.start_date && svLeave.end_date ? `${svDayCount(svLeave.start_date, svLeave.end_date)} 天` : '按起止日期计算' }}</div>
                      </div>
                    </div>
                    <div class="sv-row2">
                      <div class="sv-field"><label class="sv-label">开始日期<i class="sv-req">*</i></label>
                        <el-date-picker v-model="svLeave.start_date" type="date" value-format="YYYY-MM-DD" style="width:100%" :disabled-date="svDisableStart" /></div>
                      <div class="sv-field"><label class="sv-label">结束日期<i class="sv-req">*</i></label>
                        <el-date-picker v-model="svLeave.end_date" type="date" value-format="YYYY-MM-DD" style="width:100%" :disabled-date="svDisableEnd" /></div>
                    </div>
                    <div v-if="svLeave.leave_type === '宿假'" class="sv-row2">
                      <div class="sv-field"><label class="sv-label">宿舍楼<i class="sv-req">*</i></label><el-input v-model="svLeave.dormitory_building" placeholder="如：A栋" /></div>
                      <div class="sv-field"><label class="sv-label">宿舍号<i class="sv-req">*</i></label><el-input v-model="svLeave.dormitory_room" placeholder="如：301" /></div>
                    </div>
                    <div v-if="svLeaveExtra" class="sv-field">
                      <label class="sv-label">{{ svLeaveExtra.label }}<i class="sv-req">*</i></label>
                      <el-input v-model="svLeave.extra" :placeholder="svLeaveExtra.placeholder" />
                    </div>
                    <div class="sv-field"><label class="sv-label">请假理由<i class="sv-req">*</i></label>
                      <el-input v-model="svLeave.reason" type="textarea" :rows="3" :placeholder="svLeaveReasonPlaceholder" /></div>
                    <div class="sv-field"><label class="sv-label">{{ svLeaveProofLabel }}<i class="sv-req">*</i></label>
                      <UploadBtn @uploaded="svLeave.attachments.push($event)" />
                      <div v-if="svLeave.attachments.length" class="sv-files">
                        <el-tag v-for="(f, i) in svLeave.attachments" :key="i" closable type="info" @close="svLeave.attachments.splice(i, 1)">{{ svFileName(f) }}</el-tag>
                      </div>
                      <p class="sv-hint-text">{{ svLeaveProofHint }}</p>
                    </div>
                    <div v-if="svLeave.leave_type === '宿假'" class="sv-field"><label class="sv-label">家长知情同意<i class="sv-req">*</i></label><UploadBtn v-model="svLeave.parent_proof" /></div>
                    <button class="sv-submit" type="button" :disabled="svSubmitting" @click="svSubmitLeave">{{ svSubmitting ? '提交中…' : '提交请假申请' }}</button>
                  </div>
                </el-tab-pane>
                <el-tab-pane label="证明" name="certificate">
                  <div class="sv-oa-form">
                    <div class="sv-field"><label class="sv-label">证明类型</label>
                      <el-select v-model="svCert.certificate_type" placeholder="请选择" style="width:100%">
                        <el-option label="在校证明" value="在校证明" /><el-option label="成绩单" value="成绩单" />
                        <el-option label="在读证明" value="在读证明" /><el-option label="学籍证明" value="学籍证明" /><el-option label="其他" value="其他" />
                      </el-select>
                    </div>
                    <div class="sv-field"><label class="sv-label">用途说明</label><el-input v-model="svCert.content" type="textarea" :rows="3" placeholder="请说明开具证明的用途" /></div>
                    <div class="sv-field"><label class="sv-label">所需份数</label><el-input-number v-model="svCert.quantity" :min="1" :max="20" style="width:100%" /></div>
                    <div class="sv-field"><label class="sv-label">附件材料</label><UploadBtn @uploaded="(u: string) => svCert.attachments.push(u)" />
                      <div class="sv-files"><el-tag v-for="(f, i) in svCert.attachments" :key="i" closable @close="svCert.attachments.splice(i, 1)">{{ svFileName(f) }}</el-tag></div></div>
                    <button class="sv-submit" type="button" :disabled="svSubmitting" @click="svSubmitCert">{{ svSubmitting ? '提交中…' : '提交证明申请' }}</button>
                  </div>
                </el-tab-pane>
                <el-tab-pane label="项目" name="project">
                  <div class="sv-oa-form">
                    <div class="sv-row2">
                      <div class="sv-field"><label class="sv-label">项目类型</label>
                        <el-select v-model="svProject.project_type" placeholder="请选择" style="width:100%">
                          <el-option label="竞赛项目" value="竞赛项目" /><el-option label="科研项目" value="科研项目" />
                          <el-option label="社会实践" value="社会实践" /><el-option label="创业项目" value="创业项目" />
                          <el-option label="学生工作" value="学生工作" /><el-option label="其他" value="其他" />
                        </el-select>
                      </div>
                      <div class="sv-field"><label class="sv-label">项目名称</label><el-input v-model="svProject.title" placeholder="请输入项目名称" /></div>
                    </div>
                    <div class="sv-row2">
                      <div class="sv-field"><label class="sv-label">指导老师</label><el-input v-model="svProject.advisor" placeholder="姓名" /></div>
                      <div class="sv-field"><label class="sv-label">预算（元）</label><el-input-number v-model="svProject.budget" :min="0" :step="100" style="width:100%" /></div>
                    </div>
                    <div class="sv-field"><label class="sv-label">团队成员</label><el-input v-model="svProject.team_members" placeholder="多个用逗号隔开" /></div>
                    <div class="sv-row2">
                      <div class="sv-field"><label class="sv-label">开始日期</label><el-date-picker v-model="svProject.start_date" type="date" value-format="YYYY-MM-DD" style="width:100%" /></div>
                      <div class="sv-field"><label class="sv-label">结束日期</label><el-date-picker v-model="svProject.end_date" type="date" value-format="YYYY-MM-DD" style="width:100%" /></div>
                    </div>
                    <div class="sv-field"><label class="sv-label">项目简介</label><el-input v-model="svProject.content" type="textarea" :rows="4" placeholder="项目背景、目标、预期成果" /></div>
                    <div class="sv-field"><label class="sv-label">附件材料</label><UploadBtn @uploaded="(u: string) => svProject.attachments.push(u)" />
                      <div class="sv-files"><el-tag v-for="(f, i) in svProject.attachments" :key="i" closable @close="svProject.attachments.splice(i, 1)">{{ svFileName(f) }}</el-tag></div></div>
                    <button class="sv-submit" type="button" :disabled="svSubmitting" @click="svSubmitProject">{{ svSubmitting ? '提交中…' : '提交项目申请' }}</button>
                  </div>
                </el-tab-pane>
              </el-tabs>
            </el-dialog>
          </template>
        </div>

        <!-- ===== 学习计划子页（v4：原 /student/plan 独立路由收编为第 5 个 tab） =====
             PlanView 以 embedded 模式渲染（隐藏自带顶栏与滚动容器），内容流进本页滚动区。
             独立 v-if 而非挂进 v-else-if 链：与 service 同理，链中间隔着 Transition 边界。 -->
        <div v-if="activeTab === 'plan'" key="plan" class="plan-view-wrap">
          <PlanView ref="planRef" embedded />
        </div>

        <!-- ===== 自习室子页：番茄钟计时 + 今日/历史专注记录 ===== -->
        <div v-if="activeTab === 'study'" key="study" class="study-view-wrap">
          <StudyRoomPanel />
        </div>

        <!-- ===== AI 今日报告子页（v5）：心情 / 任务 / 已实现 / 天气 + 运势 =====
             事实由后端采集（心情今日优先、缺省沿用昨晚；任务含今日与遗留；实时天气），
             LLM 只负责措辞与重点标注；报告中带重点标注的条目可一键转成学习计划。 -->
        <div v-if="activeTab === 'ai'" key="ai" class="ai-view">
          <DailyReportPanel />
        </div>
        </div>


    <!-- ===== 右侧垂直标签栏（桌面端），移动端由驾驶舱入口卡片代替 ===== -->
        </div>
    </Transition>
  </div>
</template>

<script setup lang="ts">
import { ref, computed, onMounted, onUnmounted, watch, nextTick } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { getCourses as fetchCourses, getGrades, getExams, getAcademicSemesters, getCourseProgress, getSemesterGoals, saveSemesterGoal } from '@/api/academic'
import type { CourseProgress } from '@/api/academic'
import { getGradeAnalysis, type GradeAnalysis } from '@/api/gradeAnalysis'
import { ackAcademicWarning, getMyAcademicWarnings, type AcademicWarning } from '@/api/academicWarning'
import { getMyCreditAudit, type CreditAudit } from '@/api/curriculum'
import AcademicWarningCard from '@/components/academic/AcademicWarningCard.vue'
import AcademicServiceCard from '@/components/academic/AcademicServiceCard.vue'
import { WarningFilled, Location, TrendCharts, CircleCheckFilled, Lock, Loading, Star, Trophy, DataAnalysis, Histogram, Collection, Link, User, UserFilled, InfoFilled, ArrowRight, ArrowDown, ArrowLeft, Grid, Plus, Search } from '@element-plus/icons-vue'
import AiMascotMark from '@/components/common/AiMascotMark.vue'
import DailyReportPanel from '@/components/report/DailyReportPanel.vue'
import { ElMessage, ElCollapseTransition } from 'element-plus'
import VChart from 'vue-echarts'
import { use } from 'echarts/core'
import { LineChart, BarChart, PieChart, RadarChart } from 'echarts/charts'
import { GridComponent, TooltipComponent, MarkLineComponent, LegendComponent, RadarComponent } from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'
import type { Course, Grade, Exam, LeaveRequestOut, ServiceTicket } from '@/types'
import { useAuthStore } from '@/stores/auth'
import { useAiAnalysis } from '@/composables/useAiAnalysis'
import { studentDataCache } from '@/utils/studentDataCache'
import { useResponsive } from '@/composables/useResponsive'
import { useMobileSubPage } from '@/composables/useMobileSubPage'
import { useSiteConfig } from '@/composables/useSiteConfig'
import { getGrowthRecords, createGrowthRecord, updateGrowthRecord, deleteGrowthRecord, getGrowthProfile, getProjects, createProject, updateProject, deleteProject } from '@/api/growth'
import type { GrowthProfile, StudentProject, GrowthTagItem } from '@/api/growth'
import { NOTICE_ORIGIN, SYSTEM_NOTICE_ROUTE } from '@/utils/systemNotice'
import { getStreak } from '@/api/plan'
import type { Streak } from '@/api/plan'
import type { GrowthRecord } from '@/types'
import { renderMarkdown } from '@/utils/markdown'
import {
  SEMESTER_MAX_WEEKS,
  currentSemesterValue,
  teachingWeek,
  semesterLabel as calendarSemesterLabel,
} from '@/utils/academicCalendar'
import { createLeave, getMyLeaves, deleteLeave, confirmLeaveReturn } from '@/api/leave'
import { createTicket, getTickets, cancelTicket } from '@/api/service'
import UploadBtn from '@/components/upload/UploadBtn.vue'
import GrowthDashboard from '@/components/growth/GrowthDashboard.vue'
import PlanView from '@/views/student/PlanView.vue'
import StudyRoomPanel from '@/components/growth/StudyRoomPanel.vue'
import { usePullRefresh } from '@/composables/usePullRefresh'
import PullRefreshIndicator from '@/components/common/PullRefreshIndicator.vue'
import SearchAssistPanel from '@/components/common/SearchAssistPanel.vue'
import { useSearchHistory } from '@/composables/useSearchHistory'
// v6 弹窗重设计：移动端以全屏子页承接弹窗内容，桌面端保持 el-dialog（方案A 极简卡片样式）
import ResponsivePopup from '@/components/common/ResponsivePopup.vue'
// v6.1 弹窗减负：小内容走底部动作面板，确认类交互用 actionConfirm（移动端=底部面板 / 桌面端=ElMessageBox）
import ActionSheet from '@/components/common/ActionSheet.vue'
import { actionConfirm } from '@/composables/useActionSheet'
import { useChartTheme } from '@/composables/useChartTheme'
import { useLocale } from '@/composables/useLocale'

use([LineChart, BarChart, PieChart, RadarChart, GridComponent, TooltipComponent, MarkLineComponent, LegendComponent, RadarComponent, CanvasRenderer])

const chartTheme = useChartTheme()
const { locale } = useLocale()
const isEn = computed(() => locale.value === 'en')
function darkChartArea() {
  return chartTheme.value.dark ? 'rgba(111, 138, 255, .18)' : 'rgba(26, 79, 214, .10)'
}

const auth = useAuthStore()
const route = useRoute()
const router = useRouter()
const { isMobile } = useResponsive()

// 吉祥物与站点名称取自站点配置：管理端变更后学生端同步
const { siteMascot, siteName } = useSiteConfig()


// ===== 视图状态：home=主页（移动端），schedule/grades/growth/service=子页面 =====
const tabKeys = ['schedule', 'grades', 'growth', 'service', 'plan', 'study', 'ai'] as const
const validInitTab = (route.query.tab as string) || ''
const activeTab = ref<string>(
  (tabKeys as readonly string[]).includes(validInitTab)
    ? validInitTab
    : isMobile.value ? 'home' : 'schedule'
)
/** 子页标题：仅保留主标题，不再挂副标题与彩色圆点 */
const subPageTitle = computed(() => {
  const map: Record<string, string> = { schedule: '课程表', grades: '成绩分析', growth: '成长轨迹', service: '请假服务', plan: '学习计划', study: '自习室', ai: '今日报告' }
  return map[activeTab.value] || '学业中心'
})
const academicSubtitle = computed(() => {
  const map: Record<string, string> = {
    schedule: '按周查看课程、教室与时间安排。',
    grades: '按学期看趋势，找到优势课程与需要补强的方向。',
    growth: '把课程、荣誉、实践与项目沉淀成可回溯的个人轨迹。',
    service: '请假申请、审批进度与销假都在这里。',
    plan: '今天先做最重要的一件事，其他按节奏推进。',
    study: '专注计时、自习记录与本周投入。',
    ai: '今日学习、情绪与成长变化的一页报告。',
  }
  return map[activeTab.value] || '学业中心的课程、成绩、计划与服务。'
})

/**
 * 这趟子页是「从别的页面点进来」的（地址上带着 ?tab=xxx），
 * 而不是在驾驶舱主页点卡片下钻的（页内下钻不改地址）。
 * 返回键据此分流：前者整页退回来处，后者只回驾驶舱主页 —— 见 backToHome。
 */
const enteredSubPageByRoute = ref((tabKeys as readonly string[]).includes(validInitTab))

// 学业中心的各功能子页属于二级页，打开时让出移动端底部悬浮导航
useMobileSubPage(computed(() => isMobile.value && activeTab.value !== 'home'))



// ===== 请假服务子页（v3 新增：融合原工作台的三个申请入口） =====
const SERVICE_TABS = [
  { key: 'leave', label: '请假' },
  { key: 'certificate', label: '证明' },
  { key: 'project', label: '项目' },
] as const
const svTab = ref<'leave' | 'certificate' | 'project'>('leave')
const svSubmitting = ref(false)
const svLeave = ref({ leave_type: '', start_date: '', end_date: '', reason: '', extra: '', dormitory_building: '', dormitory_room: '', parent_proof: '', attachments: [] as string[] })

/** 不同假种需要补充的信息不同：病假写就诊信息、公假写活动、课假写课程…… */
const svLeaveExtra = computed(() => {
  const t = svLeave.value.leave_type
  if (t === '病假') return { label: '就诊信息', placeholder: '医院 / 科室 / 就诊时间，如：校医院 内科 11月5日' }
  if (t === '公假') return { label: '活动信息', placeholder: '活动名称与主办单位，如：校运会 · 体育学院' }
  if (t === '课假') return { label: '涉及课程', placeholder: '课程名称与上课时间，如：Web前端开发 周五 3-4 节' }
  if (t === '事假') return { label: '事由补充', placeholder: '具体事由，如：回家办理身份证' }
  if (t === '其他') return { label: '补充说明', placeholder: '请补充说明请假情况' }
  return null
})
/** 证明材料标题随假种变化 */
const svLeaveProofLabel = computed(() => {
  const t = svLeave.value.leave_type
  if (t === '病假') return '医院证明（病假条 / 病历）'
  if (t === '公假') return '公假证明（活动通知 / 公函）'
  if (t === '课假') return '课程证明（课表 / 任课教师说明）'
  if (t === '事假') return '事由证明（家长沟通截图等）'
  if (t === '宿假') return '离校证明（家长知情截图等）'
  return '证明材料'
})
const svLeaveProofHint = computed(() => '任何请假都必须附证明；支持图片 / PDF / Word，单个不超过 10MB。')
const svLeaveReasonPlaceholder = computed(() => {
  const t = svLeave.value.leave_type
  if (t === '病假') return '请描述症状与就医情况'
  if (t === '事假') return '请描述具体事由'
  if (t === '公假') return '请说明参加的活动与时间'
  if (t === '宿假') return '请说明离校与返校安排'
  return '请描述请假原因'
})
const svCert = ref({ certificate_type: '', content: '', quantity: 1, attachments: [] as string[] })
const svProject = ref({ project_type: '', title: '', advisor: '', team_members: '', start_date: '', end_date: '', budget: 0, content: '', attachments: [] as string[] })
function svFileName(u: string) { try { return decodeURIComponent(u.split('/').pop() || u).split('?')[0] } catch { return u } }
function svTime(v?: string) { return (v || '').replace('T', ' ').slice(0, 16) }
function svLeaveTypeLabel(v?: string) {
  const m: Record<string, string> = { sick: '病假', personal: '事假 / 宿假', competition: '公假', other: '其他' }
  if (['课假', '公假', '宿假', '事假', '病假', '其他'].includes(String(v || ''))) return String(v)
  return m[v || ''] || v || '请假'
}
function svTicketTypeLabel(v?: string) {
  const m: Record<string, string> = { certificate: '证明', project: '项目', other: '其他' }
  return m[v || ''] || v || '工单'
}
function svToday() { return new Date().toISOString().slice(0, 10) }
function svDisableStart(d: Date) { return d.getTime() < new Date(svToday() + 'T00:00:00').getTime() }
function svDisableEnd(d: Date) { return svLeave.value.start_date ? d.getTime() < new Date(svLeave.value.start_date + 'T00:00:00').getTime() : svDisableStart(d) }
function svMapLeaveType(label: string): string {
  const m: Record<string, string> = { '课假': 'other', '公假': 'competition', '宿假': 'personal', '事假': 'personal', '病假': 'sick', '其他': 'other' }
  return m[label] || 'other'
}
function svResetLeave() { Object.assign(svLeave.value, { leave_type: '', start_date: '', end_date: '', reason: '', extra: '', dormitory_building: '', dormitory_room: '', parent_proof: '', attachments: [] }) }

async function svSubmitLeave() {
  const f = svLeave.value
  if (!f.leave_type || !f.start_date || !f.end_date || !f.reason.trim()) { ElMessage.warning('请填写所有必填项'); return }
  if (svLeaveExtra.value && !f.extra.trim()) { ElMessage.warning('请填写' + svLeaveExtra.value.label); return }
  if (f.leave_type === '宿假' && (!f.dormitory_building || !f.dormitory_room)) { ElMessage.warning('请填写宿舍楼与宿舍号'); return }
  if (!f.attachments.length) { ElMessage.warning('请上传' + svLeaveProofLabel.value); return }
  if (f.leave_type === '宿假' && !f.parent_proof) { ElMessage.warning('请上传家长知情同意证明'); return }
  if (f.start_date < svToday()) { ElMessage.error('开始日期不能早于今天'); return }
  if (f.end_date < f.start_date) { ElMessage.error('结束日期不能早于开始日期'); return }
  if ((new Date(f.end_date + 'T00:00:00').getTime() - new Date(f.start_date + 'T00:00:00').getTime()) / 86400000 > 14) { ElMessage.error('请假时长不能超过15天'); return }
  svSubmitting.value = true
  try {
    const extraText = svLeaveExtra.value && f.extra ? '（' + svLeaveExtra.value.label + '：' + f.extra + '）' : ''
    const dormText = f.leave_type === '宿假' ? '（' + f.dormitory_building + ' ' + f.dormitory_room + '）' : ''
    const proofText = '\n证明材料：' + f.attachments.join(' ')
    const parentText = f.parent_proof ? '\n家长知情证明：' + f.parent_proof : ''
    const created = await createLeave({
      start_date: f.start_date,
      end_date: f.end_date,
      reason: '[' + f.leave_type + '] ' + dormText + f.reason + extraText + proofText + parentText,
      leave_type: svMapLeaveType(f.leave_type),
    })
    ElMessage.success('请假申请已提交，等待管理员审批')
    svResetLeave()
    svFormVisible.value = false
    await loadServiceRecords()
    svSelectedKey.value = `leave-${created.id}`
    return true
  } catch (e: any) { ElMessage.error(e?.response?.data?.detail || '提交失败'); return false } finally { svSubmitting.value = false }
}
async function svSubmitCert() {
  const f = svCert.value
  if (!f.certificate_type || !f.content) { ElMessage.warning('请填写所有必填项'); return }
  svSubmitting.value = true
  try {
    const created = await createTicket({
      type: 'certificate', title: f.certificate_type, content: f.content,
      applicant_name: auth.userName || '', applicant_no: auth.user?.username || '', applicant_college: auth.user?.college || '',
      form_data: { certificate_type: f.certificate_type, quantity: f.quantity },
      attachments: f.attachments.length ? f.attachments : undefined,
    })
    ElMessage.success('证明申请已提交')
    Object.assign(f, { certificate_type: '', content: '', quantity: 1, attachments: [] })
    svFormVisible.value = false
    await loadServiceRecords()
    svSelectedKey.value = `ticket-${created.id}`
    return true
  } catch (e: any) { ElMessage.error(e?.response?.data?.detail || '提交失败'); return false } finally { svSubmitting.value = false }
}
async function svSubmitProject() {
  const f = svProject.value
  if (!f.project_type || !f.title || !f.start_date || !f.end_date || !f.content) { ElMessage.warning('请填写所有必填项'); return }
  if (f.end_date < f.start_date) { ElMessage.error('结束日期不能早于开始日期'); return }
  svSubmitting.value = true
  try {
    const created = await createTicket({
      type: 'project', title: f.title, content: f.content,
      applicant_name: auth.userName || '', applicant_no: auth.user?.username || '', applicant_college: auth.user?.college || '',
      form_data: { project_type: f.project_type, advisor: f.advisor, team_members: f.team_members, start_date: f.start_date, end_date: f.end_date, budget: f.budget },
      attachments: f.attachments.length ? f.attachments : undefined,
    })
    ElMessage.success('项目申请已提交')
    Object.assign(f, { project_type: '', title: '', advisor: '', content: '', team_members: '', start_date: '', end_date: '', budget: 0, attachments: [] })
    svFormVisible.value = false
    await loadServiceRecords()
    svSelectedKey.value = `ticket-${created.id}`
    return true
  } catch (e: any) { ElMessage.error(e?.response?.data?.detail || '提交失败'); return false } finally { svSubmitting.value = false }
}

// ===== 请假服务 v5：美团订单流 + 申请/工单记录（「我的申请」「我的工单」分视图） =====
interface SvRecord {
  kind: 'leave' | 'ticket'
  key: string
  id: number
  title: string
  date: string
  dateText: string
  status: string
  note: string
  subtype: 'leave' | 'certificate' | 'project' | 'other'
  subtypeLabel: string
  createdAt: string
  updatedAt: string
  attachments: string[]
  formEntries: [string, string][]
  approver: string
  returnConfirmed: boolean
  returnConfirmedAt: string | null
  bodyText: string
  amountText: string
  startDate: string
  endDate: string
  sortKey: string
  detail: Record<string, any>
}
const svRecordsLoading = ref(false)
const svRecords = ref<SvRecord[]>([])
const svShowForms = ref(false)
const svDetailVisible = ref(false)
const svDetail = ref<SvRecord | null>(null)
const svCancelBusy = ref('')
const svSelectedKey = ref('')
const svStatusFilter = ref<'all' | 'pending' | 'approved' | 'rejected'>('all')
const svTypeFilter = ref<'all' | 'leave' | 'certificate' | 'project'>('all')
const svKeyword = ref('')

/* 服务记录搜索：最近搜索 + 最近几条申请 */
const {
  items: svHistory,
  add: addSvHistory,
  remove: removeSvHistory,
  clear: clearSvHistory,
} = useSearchHistory('service-records')
const svAssistOpen = ref(false)
const svRecommendations = computed(() =>
  svRecords.value.slice(0, 4).map((r) => ({
    id: r.key,
    title: r.title,
    subtitle: `${r.subtypeLabel} · ${r.dateText}`,
    icon: '申',
  })),
)
function submitSvSearch() {
  addSvHistory(svKeyword.value)
  svAssistOpen.value = false
}
function pickSvSearch(word: string) {
  svKeyword.value = word
  addSvHistory(word)
  svAssistOpen.value = false
}
function closeSvAssist() {
  window.setTimeout(() => { svAssistOpen.value = false }, 120)
}
const svFormVisible = ref(false)

const SV_STATUS_FILTERS: { key: 'all' | 'pending' | 'approved' | 'rejected'; label: string }[] = [
  { key: 'all', label: '全部' },
  { key: 'pending', label: '审批中' },
  { key: 'approved', label: '已通过' },
  { key: 'rejected', label: '已退回' },
]
const SV_TYPE_FILTERS: { key: 'all' | 'leave' | 'certificate' | 'project'; label: string }[] = [
  { key: 'all', label: '全部' },
  { key: 'leave', label: '请假' },
  { key: 'certificate', label: '证明' },
  { key: 'project', label: '项目' },
]

function svFmtTime(value?: string | null) {
  return value ? String(value).replace('T', ' ').slice(0, 16) : '—'
}
function svDayCount(start?: string | null, end?: string | null) {
  if (!start || !end) return 1
  const a = new Date(`${start}T00:00:00`).getTime()
  const b = new Date(`${end}T00:00:00`).getTime()
  return Math.max(1, Math.round((b - a) / 86400000) + 1)
}
function svParseLeaveReason(reason?: string | null) {
  let text = String(reason || '')
  let subtypeLabel = ''
  const prefix = text.match(/^\[([^\]]+)\]\s*/)
  if (prefix) {
    subtypeLabel = prefix[1].trim()
    text = text.slice(prefix[0].length)
  }
  const attachments: string[] = []
  const extras: [string, string][] = []
  const body: string[] = []
  for (const rawLine of text.split('\n')) {
    const line = rawLine.trim()
    if (!line) continue
    const proof = line.match(/^(证明材料|家长知情证明)[：:]\s*(.*)$/)
    if (proof) {
      attachments.push(...proof[2].split(/\s+/).filter(Boolean))
      continue
    }
    const extra = line.match(/^（([^：:]+)[：:](.*)）$/)
    if (extra) {
      extras.push([extra[1].trim(), extra[2].trim()])
      continue
    }
    body.push(line)
  }
  return { subtypeLabel, attachments, extras, bodyText: body.join('\n') }
}
function svTicketEntries(ticket: ServiceTicket): [string, string][] {
  const form = (ticket.form_data || {}) as Record<string, any>
  if (ticket.type === 'certificate') {
    return [
      ['证明类型', form.certificate_type || ticket.title || '—'],
      ['份数', `${form.quantity || 1} 份`],
    ]
  }
  if (ticket.type === 'project') {
    return [
      ['项目类型', form.project_type || '—'],
      ['指导老师', form.advisor || '—'],
      ['团队', form.team_members || '—'],
      ['预算', form.budget ? `¥${form.budget}` : '—'],
    ]
  }
  return []
}

const svCounts = computed(() => ({
  all: svRecords.value.length,
  pending: svRecords.value.filter(r => ['pending', 'processing'].includes(r.status)).length,
  approved: svRecords.value.filter(r => r.status === 'approved').length,
  rejected: svRecords.value.filter(r => r.status === 'rejected').length,
}))
const svFilteredRecords = computed(() => {
  const keyword = svKeyword.value.trim().toLowerCase()
  return svRecords.value.filter(r => {
    if (svStatusFilter.value !== 'all') {
      if (svStatusFilter.value === 'pending') {
        if (!['pending', 'processing'].includes(r.status)) return false
      } else if (r.status !== svStatusFilter.value) {
        return false
      }
    }
    if (svTypeFilter.value === 'leave' && r.kind !== 'leave') return false
    if (svTypeFilter.value !== 'all' && svTypeFilter.value !== 'leave' && r.subtype !== svTypeFilter.value) return false
    if (keyword && !`${r.title} ${r.bodyText} ${r.note}`.toLowerCase().includes(keyword)) return false
    return true
  })
})
const svSelected = computed(() => svRecords.value.find(r => r.key === svSelectedKey.value) || null)
type SvTimelineNode = {
  key: string
  title: string
  time?: string
  desc?: string
  type: 'primary' | 'success' | 'danger' | 'info' | 'warning'
  hollow?: boolean
}
const svTimeline = computed<SvTimelineNode[]>(() => {
  const record = svSelected.value
  if (!record) return []
  const nodes: SvTimelineNode[] = [
    { key: 'submit', title: '提交申请', time: svFmtTime(record.createdAt), type: 'primary' },
  ]
  if (record.status === 'pending') {
    nodes.push({ key: 'review', title: '审批中', desc: '等待管理员审批', type: 'primary', hollow: true })
  }
  if (record.status === 'processing') {
    nodes.push({ key: 'claim', title: '已受理', time: svFmtTime(record.updatedAt), desc: record.approver, type: 'primary' })
    nodes.push({ key: 'review', title: '审批中', desc: '等待管理员审批', type: 'primary', hollow: true })
  }
  if (record.status === 'approved') {
    nodes.push({
      key: 'approved',
      title: '审批通过',
      time: svFmtTime(record.updatedAt),
      desc: record.note || record.approver,
      type: 'success',
    })
  }
  if (record.status === 'rejected') {
    nodes.push({
      key: 'rejected',
      title: '审批退回',
      time: svFmtTime(record.updatedAt),
      desc: record.note || '申请未通过',
      type: 'danger',
    })
  }
  if (record.returnConfirmed) {
    nodes.push({ key: 'return', title: '已销假', time: svFmtTime(record.returnConfirmedAt), type: 'success' })
  } else if (record.kind === 'leave' && record.status === 'approved') {
    nodes.push({ key: 'return', title: '待销假', desc: '返校后点击“确认销假”', type: 'info', hollow: true })
  }
  return nodes
})

function svSelectRecord(record: SvRecord) {
  svSelectedKey.value = record.key
}
function openSvDetail(r: SvRecord) {
  if (isMobile.value) return
  svSelectedKey.value = r.key
  svDetail.value = r
  svDetailVisible.value = true
}
async function svCancelRecord(r: SvRecord) {
  if (r.status !== 'pending') return
  const ok = await actionConfirm(`确定撤销「${r.title}」吗？撤销后需重新提交。`, '撤销申请', {
    danger: true,
    confirmButtonText: '撤销',
  })
  if (!ok) return
  svCancelBusy.value = `${r.kind}-${r.id}`
  try {
    if (r.kind === 'leave') await deleteLeave(r.id)
    else await cancelTicket(r.id)
    ElMessage.success('已撤销')
    svDetailVisible.value = false
    await loadServiceRecords()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '撤销失败')
  } finally {
    svCancelBusy.value = ''
  }
}
async function svConfirmReturn(record: SvRecord) {
  if (record.kind !== 'leave') return
  const ok = await actionConfirm('确认已返校并完成销假？', '确认销假', { confirmButtonText: '确认销假' })
  if (!ok) return
  try {
    await confirmLeaveReturn(record.id)
    ElMessage.success('已确认销假')
    const key = record.key
    await loadServiceRecords()
    svSelectedKey.value = key
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '销假失败')
  }
}
function svOpenApply(record?: SvRecord) {
  if (record?.kind === 'leave') {
    svTab.value = 'leave'
    const type = record.subtypeLabel
    svLeave.value.leave_type = ['课假', '公假', '宿假', '事假', '病假', '其他'].includes(type) ? type : '其他'
    svLeave.value.start_date = record.startDate
    svLeave.value.end_date = record.endDate
    svLeave.value.reason = record.bodyText
  } else if (record?.subtype === 'certificate') {
    svTab.value = 'certificate'
    svCert.value.certificate_type = String(record.detail.title || '')
    svCert.value.content = record.bodyText
    svCert.value.quantity = Number(record.detail.form_data?.quantity || 1)
  } else if (record?.subtype === 'project') {
    svTab.value = 'project'
    const form = record.detail.form_data || {}
    Object.assign(svProject.value, {
      project_type: form.project_type || '',
      title: record.detail.title || '',
      advisor: form.advisor || '',
      team_members: form.team_members || '',
      start_date: form.start_date || '',
      end_date: form.end_date || '',
      budget: Number(form.budget || 0),
      content: record.bodyText,
      attachments: [],
    })
  }
  svFormVisible.value = true
}
const svCurrent = computed(() => svRecords.value.find(r => ['pending', 'processing'].includes(r.status)) || null)

/** 记录视图：all=全部，leave=我的申请（请假/证明/项目），ticket=我的工单 */
const SV_VIEWS = [
  { key: 'all', label: '全部' },
  { key: 'leave', label: '我的申请' },
  { key: 'ticket', label: '我的工单' },
] as const
type SvView = (typeof SV_VIEWS)[number]['key']
const initSvView = route.query.view === 'ticket' ? 'ticket' : route.query.view === 'leave' ? 'leave' : 'all'
const svView = ref<SvView>(initSvView)
const svVisibleRecords = computed(() =>
  svView.value === 'all' ? svRecords.value : svRecords.value.filter(r => r.kind === (svView.value === 'ticket' ? 'ticket' : 'leave'))
)

function svStatusLabel(st: string): string {
  const m: Record<string, string> = { pending: '审批中', processing: '处理中', approved: '已通过', rejected: '已退回', completed: '已办结', cancelled: '已取消' }
  return m[st] || st
}
function svStatusClass(st: string): string {
  return ['approved', 'completed'].includes(st) ? 'ok' : ['rejected', 'cancelled'].includes(st) ? 'no' : 'ing'
}

async function loadServiceRecords() {
  if (svRecordsLoading.value) return
  svRecordsLoading.value = true
  try {
    const [leaves, tickets] = await Promise.all([
      getMyLeaves(),
      getTickets().catch(() => [] as ServiceTicket[]),
    ])
    const leaveRows: SvRecord[] = (leaves as LeaveRequestOut[]).map(v => {
      const parsed = svParseLeaveReason(v.reason)
      const days = svDayCount(v.start_date, v.end_date)
      return {
        kind: 'leave',
        key: `leave-${v.id}`,
        id: v.id,
        title: parsed.subtypeLabel ? `${parsed.subtypeLabel} · ${v.start_date}` : `请假 · ${v.start_date}`,
        date: (v.updated_at || v.created_at || '').slice(0, 10),
        dateText: `${v.start_date} ~ ${v.end_date}`,
        status: v.status,
        note: v.reject_reason || '',
        subtype: 'leave',
        subtypeLabel: parsed.subtypeLabel || svLeaveTypeLabel(v.leave_type),
        createdAt: v.created_at || '',
        updatedAt: v.updated_at || '',
        attachments: parsed.attachments,
        formEntries: parsed.extras,
        approver: '管理员',
        returnConfirmed: !!v.return_confirmed,
        returnConfirmedAt: v.return_confirmed_at || null,
        bodyText: parsed.bodyText || v.reason,
        amountText: `${days} 天`,
        startDate: v.start_date,
        endDate: v.end_date,
        sortKey: v.updated_at || v.created_at || '',
        detail: v as unknown as Record<string, any>,
      }
    })
    const ticketRows: SvRecord[] = (tickets as ServiceTicket[])
      .filter(v => v.type !== 'leave')
      .map(v => {
        const form = (v.form_data || {}) as Record<string, any>
        const subtype = v.type === 'project' ? 'project' : v.type === 'certificate' ? 'certificate' : 'other'
        return {
          kind: 'ticket',
          key: `ticket-${v.id}`,
          id: v.id,
          title: v.title,
          date: (v.updated_at || v.created_at || '').slice(0, 10),
          dateText: form.start_date && form.end_date ? `${form.start_date} ~ ${form.end_date}` : (v.created_at || '').slice(0, 10),
          status: v.status,
          note: v.review_comment || '',
          subtype,
          subtypeLabel: svTicketTypeLabel(v.type),
          createdAt: v.created_at || '',
          updatedAt: v.updated_at || '',
          attachments: (v.attachments || []).filter(Boolean),
          formEntries: svTicketEntries(v),
          approver: v.approver_name || '管理员',
          returnConfirmed: false,
          returnConfirmedAt: null,
          bodyText: v.content || '',
          amountText: subtype === 'certificate' ? `${form.quantity || 1} 份` : subtype === 'project' ? (form.budget ? `预算 ¥${form.budget}` : '项目') : '工单',
          startDate: form.start_date || '',
          endDate: form.end_date || form.date || '',
          sortKey: v.updated_at || v.created_at || '',
          detail: v as unknown as Record<string, any>,
        }
      })
    svRecords.value = [...leaveRows, ...ticketRows].sort((a, b) => b.sortKey.localeCompare(a.sortKey))
    if (!svSelectedKey.value || !svRecords.value.some(r => r.key === svSelectedKey.value)) {
      svSelectedKey.value = svFilteredRecords.value[0]?.key || ''
    }
  } catch { /* 静默：失败时显示空态 */ } finally { svRecordsLoading.value = false }
}

/** 子页顶栏的滚动收起状态：监听 .content-row 的滚动（它是子页真正的滚动容器） */
const subpageScrolled = ref(false)
function onSubpageScroll(e: Event) {
  const next = ((e.target as HTMLElement)?.scrollTop ?? 0) > 24
  if (next !== subpageScrolled.value) subpageScrolled.value = next
}

// ===== 驾驶舱主页 ↔ 学业子页面：覆盖式滑入/滑出 =====
// 用全局 .subpage（styles/animations.css，全站唯一实现）：子页从右滑入盖住主页，
// 返回时原路向右滑出。主页放在 <Transition> **之外**（见模板），所以它全程静止、
// 不会有任何动画；只有子页在动 —— 与工作台子页、校园资讯阅读器结构一致。
const subpageTransitionName = computed(() => (isMobile.value ? 'subpage' : ''))

/** .schedule-page 是整页滚动容器；进出子页统一从顶部开始更符合移动端导航习惯
    （子页滑入时若沿用主页的滚动位置，新页会显示在中段，观感突兀） */
const pageEl = ref<HTMLElement | null>(null)
function resetPageScroll() { if (pageEl.value) pageEl.value.scrollTop = 0 }

// 下拉刷新（移动端）：手势逻辑与吉祥物指示器与教师端首页 / 学生工作台共用同一模块
const dashboardRef = ref<InstanceType<typeof GrowthDashboard> | null>(null)
const planRef = ref<InstanceType<typeof PlanView> | null>(null)

function openSubPage(tab: string) {
  if (activeTab.value === tab) return
  if (isMobile.value && activeTab.value === 'home') {
    resetPageScroll()
    // 驾驶舱里点卡片下钻：这一步不产生新的历史记录，
    // 所以「从别的页面进来」的标记在这里失效 —— 返回应当回驾驶舱主页。
    enteredSubPageByRoute.value = false
  }
  activeTab.value = tab
  // 子页状态同步进地址：刷新 / 分享 / 前进后退都能停在同一个子页。
  // 桌面端侧栏也通过 ?tab= 驱动本页，因此这里两端都要写地址。
  const query: Record<string, string> = {}
  for (const [k, v] of Object.entries(route.query)) {
    if (typeof v === 'string') query[k] = v
  }
  query.tab = tab
  if (tab !== 'service') delete query.view
  const targetPath = route.path.startsWith('/student/schedule') ? route.path : '/student/schedule'
  void router.replace({ path: targetPath, query })
}

/** 申请 / 工单视图切换：同步 ?view= 到地址，两个工作台入口各自落到独立视图 */
function switchSvView(v: SvView) {
  if (svView.value === v) return
  svView.value = v
  const query: Record<string, string> = {}
  for (const [k, val] of Object.entries(route.query)) {
    if (typeof val === 'string') query[k] = val
  }
  query.tab = 'service'
  if (v === 'all') delete query.view
  else query.view = v
  void router.replace({ path: route.path, query })
}

/**
 * 从「消息通知」卡片点进来（地址带 `from=msg-notice`）。
 * 本页是「一个页面装着一排子页」的形态，返回键默认只把 activeTab 拨回驾驶舱主页、
 * 地址一动不动 —— 从通知进来看明细的人会被丢进一个他没去过的页面。
 * 这种情况下返回应当整页退回来处，落到那条通知上。
 */
const cameFromNotice = computed(() => route.query.from === NOTICE_ORIGIN)

/**
 * 站内上一条地址（vue-router 会写进 history.state.back）。
 * 首屏进入 / 直接贴地址打开 / 跨站进来时拿不到，此时不允许退到应用外面。
 */
function inAppBackPath(): string | null {
  const back = (history.state as { back?: unknown } | null)?.back
  return typeof back === 'string' && back.startsWith('/') && !back.startsWith('//') ? back : null
}

/** 返回键语义（无障碍标签与行为必须一致，免得读屏念的和做的不一样） */
const backLabel = computed(() =>
  cameFromNotice.value
    ? '返回消息通知'
    : enteredSubPageByRoute.value && !!inAppBackPath()
      ? '返回上一页'
      : '返回主页',
)

function backToHome() {
  if (cameFromNotice.value) {
    // 站内进来才有上一条；直接贴地址打开时退回消息页，别把人甩出应用
    if (history.state?.back) router.back()
    else void router.replace(SYSTEM_NOTICE_ROUTE)
    return
  }
  if (activeTab.value === 'home') return

  // 动态判定：这一趟子页到底是「别的页面点进来」还是「本页驾驶舱点卡片下钻」。
  // 前者（个人中心「成长档案 / 学习计划」、工作台、消息等处 push 过来）返回应当
  // 整页退回来处；只有后者才该回到驾驶舱主页 —— 否则用户会被丢进一个他没去过的页面。
  //   1) 进页时地址上就带 ?tab=xxx —— 页内下钻不改地址，可据此区分入口；
  //   2) 站内确实还有上一条（首屏 / 分享链接直达时没有 back，只能回主页）；
  //   3) 上一条不是学业中心自己（含别的 tab），退过去等于原地打转，仍按回主页处理。
  const back = inAppBackPath()
  if (enteredSubPageByRoute.value && back && back.split('?')[0] !== route.path) {
    enteredSubPageByRoute.value = false
    router.back()
    return
  }

  if (isMobile.value) resetPageScroll()
  activeTab.value = 'home'
  // 地址上的 ?tab= / ?view= 只在「从别的页面点进来」时写入，回驾驶舱主页后一并抹掉：
  // 否则页面显示的是主页、地址还写着 tab=plan，刷新就又被丢回那个子页。
  if (isMobile.value) {
    const query: Record<string, string> = {}
    for (const [k, v] of Object.entries(route.query)) {
      if (typeof v === 'string' && k !== 'tab' && k !== 'view') query[k] = v
    }
    void router.replace({ path: route.path, query })
  }
  // 回首页时同步一次速览数据（待办/心情/打卡可能在子页里刚变过）
  if (isMobile.value) void dashboardRef.value?.refresh()
}

// ===== 移动端：课程画像折叠（默认收起，点击标题行展开；桌面端恒为展开） =====
const courseProfileOpen = ref(false)
/** 桌面端成绩页分区：概览 / 明细 / 目标，避免一个页面纵向铺太长 */
const gradeTab = ref<'overview' | 'details' | 'progress' | 'graduation' | 'exams' | 'goals'>('overview')
const gradeTabsWrap = ref<HTMLElement | null>(null)
const gradeSubtabsStuck = ref(false)

/** 成绩子页签吸顶：滚动到与滚动口内容上沿齐平时切换紧凑背景 */
function syncGradeSubtabsStuck() {
  const scroller = pageEl.value
  const wrap = gradeTabsWrap.value
  if (!scroller || !wrap || isMobile.value) {
    gradeSubtabsStuck.value = false
    return
  }
  const padTop = parseFloat(getComputedStyle(scroller).paddingTop) || 0
  const pinTop = scroller.getBoundingClientRect().top + padTop
  gradeSubtabsStuck.value = wrap.getBoundingClientRect().top <= pinTop + 0.5 && scroller.scrollTop > 0
}
watch([activeTab, gradeTab], () => nextTick(syncGradeSubtabsStuck))
function toggleCourseProfile() { courseProfileOpen.value = !courseProfileOpen.value }

// ===== 页签 =====

// ===== 成绩分析 =====
/** 成绩分析页签的数据是否已就绪（按需加载：首次进入该页签才请求；加载态由它统一承载） */
const gradesReady = ref(false)
const gradeAnalysis = ref<GradeAnalysis>({
  stats: { total_courses: 0, total_credits: 0, avg_score: 0, avg_gpa: 0, highest_gpa: 0, lowest_gpa: 0, pass_rate: 0, gpa_rank: 0, total_students: 0 },
  semester_gpa: [], course_type_stats: [], score_distribution: [], top_courses: [], weak_courses: []
})

async function loadGradeAnalysis() {
  try {
    const data = await getGradeAnalysis(auth.user?.id || 0)
    /* 兜底合并：接口异常返回空对象/数组时直接赋值会让 gradeAnalysis.stats 变成 undefined，
       模板里任何 stats.avg_gpa 都会抛错并让整页白屏。这里用默认值兜住缺字段的部分。 */
    gradeAnalysis.value = { ...gradeAnalysis.value, ...(data && !Array.isArray(data) ? data : {}) }
  } catch (error) {
    console.error('加载成绩分析失败:', error)
  }
}

// ===== 成绩分析图表 =====
const hasScores = computed(() => gradeAnalysis.value.score_distribution.some(d => d.count > 0))
function shortSem(sem: string) {
  const parts = sem.split('-')
  if (parts.length < 3) return sem
  return `${parts[0].slice(2)}-${parts[1].slice(2)}·${parts[2]}`
}
/** 分数段配色（v3）：不再用「红黄蓝绿」四色并列，改成同一识别色的深浅梯度。
    分数段本身就是「好→更好」的有序关系，用梯度表达比用四个色相更准确，
    也让成绩页只保留青绿一个色系（避免图表五颜六色）。 */
function distColor(range: string) {
  if (range === '90-100') return '#0f7a58'
  if (range === '80-89') return '#2f9c76'
  if (range === '70-79') return '#7fc2a8'
  if (range === '60-69') return '#b8dccc'
  return '#dce9e3'
}
function barWidth(s?: number) { return Math.max(6, Math.min(100, s ?? 0)) + '%' }
/** 分数段分段条用色：沿用图表同一套青绿梯度，只有「不及格」段换成告警赭红。 */
function distSegColor(range: string) {
  if (range === '0-59' || range === '不及格') return '#c2410c'
  return distColor(range)
}
/* v3：成绩页三个图表全部改为「无轴 + 值标图上」的迷你样式，
   chartAxis / chartSplitLine 两个旧常量已无引用，删除以免 vue-tsc 报 TS6133。 */

/** hero 里的迷你走势：无轴、无网格，只留一条线与数据点（够看清楚「在涨」即可） */
const sparkOption = computed(() => {
  const rows = gradeAnalysis.value.semester_gpa
  const gpas = rows.map(s => Number(s.gpa) || 0)
  const hi = Math.max(...gpas, 0.01)
  const lo = Math.min(...gpas, hi - 0.01)
  const pad = Math.max(0.04, (hi - lo) * 0.7)
  return {
    /* 左右各留 22：首尾两个点的数值标签会画到网格外，不留就被 canvas 裁成 "i.21 / 3.4:" */
    grid: { left: 22, right: 22, top: 14, bottom: 6 },
    xAxis: { type: 'category', boundaryGap: false, show: false, data: rows.map(s => s.semester) },
    yAxis: { type: 'value', show: false, min: lo - pad, max: hi + pad },
    series: [{
      type: 'line', smooth: 0.4, data: gpas, clip: false,
      symbol: 'circle', symbolSize: 6,
      itemStyle: { color: chartTheme.value.series[1], borderColor: chartTheme.value.nodeBorder, borderWidth: 1.5 },
      lineStyle: { width: 2, color: chartTheme.value.series[1] },
      areaStyle: {
        color: {
          type: 'linear', x: 0, y: 0, x2: 0, y2: 1,
          colorStops: [{ offset: 0, color: 'rgba(15,122,88,.16)' }, { offset: 1, color: 'rgba(15,122,88,0)' }],
        },
      },
      label: {
        show: true, position: 'top', distance: 4,
        fontSize: 10, color: chartTheme.value.series[1],
        formatter: (pt: any) => Number(pt.value).toFixed(2),
      },
    }],
  }
})

const semGpaOption = computed(() => {
  const gpas = gradeAnalysis.value.semester_gpa.map(s => s.gpa)
  const hi = Math.max(...gpas, 0.01)
  const lo = Math.min(...gpas, hi - 0.01)
  /* y 轴不能写死 0–4：绩点基本都在 3.0–3.8 之间，0–4 的固定区间会把三个点压成一条直线，
     「趋势」就消失了。这里按实际数据上下各留 0.15 的余量，
     既让起伏看得见，又不会放大到把 0.03 的波动画成悬崖。
     刻度与网格线同时隐藏 —— 读者看的是形状，精确值已在点上标出。 */
  const pad = Math.max(0.12, (hi - lo) * 0.35)
  const yMin = Math.max(0, +(lo - pad).toFixed(2))
  const yMax = +Math.min(4, hi + pad * 1.4).toFixed(2)
  return {
    tooltip: {
      trigger: 'axis', confine: true,
      backgroundColor: chartTheme.value.tooltipBg, borderColor: chartTheme.value.tooltipBorder, borderWidth: 1,
      textStyle: { color: chartTheme.value.tooltipText, fontSize: 12 },
      formatter: (p: any) => isEn.value ? `${p[0]?.axisValue}: GPA <b>${p[0]?.value}</b>` : `${p[0]?.axisValue}：绩点 <b>${p[0]?.value}</b>`,
    },
    grid: { left: 4, right: 10, top: 18, bottom: 2, containLabel: true },
    xAxis: {
      type: 'category', boundaryGap: false,
      data: gradeAnalysis.value.semester_gpa.map(s => shortSem(s.semester)),
      axisLabel: { fontSize: 10, color: chartTheme.value.muted, interval: 0, margin: 6 },
      axisLine: { lineStyle: { color: chartTheme.value.axisLine } }, axisTick: { show: false },
    },
    yAxis: {
      type: 'value', min: yMin, max: yMax,
      axisLabel: { show: false }, axisLine: { show: false }, axisTick: { show: false },
      splitLine: { show: false },
    },
    series: [{
      type: 'line', smooth: true, symbol: 'circle', symbolSize: 5,
      data: gpas,
      lineStyle: { width: 2, color: chartTheme.value.series[1] },
      itemStyle: { color: chartTheme.value.series[1], borderColor: chartTheme.value.nodeBorder, borderWidth: 2 },
      areaStyle: { color: 'rgba(15, 122, 88, .10)' },
      label: { show: true, position: 'top', distance: 5, fontSize: 10, color: chartTheme.value.subtle, formatter: (p: any) => p.value },
      markLine: gradeAnalysis.value.stats.avg_gpa ? {
        silent: true, symbol: 'none',
        lineStyle: { color: chartTheme.value.axisLine, type: 'dashed' },
        label: { formatter: `${isEn.value ? 'Avg GPA' : '总均绩'} ${gradeAnalysis.value.stats.avg_gpa}`, fontSize: 10, color: chartTheme.value.muted, position: 'insideStartTop' },
        data: [{ yAxis: gradeAnalysis.value.stats.avg_gpa }]
      } : undefined
    }],
    animationDuration: 800
  }
})

const distOption = computed(() => ({
  tooltip: { trigger: 'axis', confine: true, formatter: (p: any) => isEn.value ? `${p[0]?.axisValue}: <b>${p[0]?.value}</b> courses` : `${p[0]?.axisValue}：<b>${p[0]?.value}</b> 门` },
  grid: { left: 4, right: 6, top: 18, bottom: 2, containLabel: true },
  xAxis: {
    type: 'category',
    data: gradeAnalysis.value.score_distribution.map(d => d.range.replace('0-59', '<60')),
    axisLabel: { fontSize: 10, color: chartTheme.value.muted, margin: 6 },
    axisLine: { lineStyle: { color: chartTheme.value.axisLine } }, axisTick: { show: false },
  },
  /* y 轴整条隐去：柱顶已标数值，读者要的是「哪档人多」的相对高低，不是刻度 */
  yAxis: { type: 'value', minInterval: 1, axisLabel: { show: false }, axisLine: { show: false }, axisTick: { show: false }, splitLine: { show: false } },
  series: [{
    type: 'bar', barWidth: '46%',
    data: gradeAnalysis.value.score_distribution.map(d => ({ value: d.count, itemStyle: { color: distColor(d.range), borderRadius: [4, 4, 0, 0] } })),
    label: { show: true, position: 'top', fontSize: 10, color: chartTheme.value.subtle, distance: 4 }
  }],
  animationDuration: 800
}))

const typeOption = computed(() => ({
  tooltip: { trigger: 'axis', confine: true, formatter: (p: any) => { const t = gradeAnalysis.value.course_type_stats[p[0]?.dataIndex]; return t ? (isEn.value ? `${t.type}: avg ${t.avg_score} / GPA ${t.avg_gpa} / ${t.count} courses` : `${t.type}：均分 ${t.avg_score} / 均绩 ${t.avg_gpa} / ${t.count} 门`) : '' } },
  grid: { left: 4, right: 6, top: 18, bottom: 2, containLabel: true },
  xAxis: {
    type: 'category', data: gradeAnalysis.value.course_type_stats.map(t => t.type),
    axisLabel: { fontSize: 10, color: chartTheme.value.muted, margin: 6, interval: 0 },
    axisLine: { lineStyle: { color: chartTheme.value.axisLine } }, axisTick: { show: false },
  },
  yAxis: {
    type: 'value', min: 0, max: 100,
    axisLabel: { show: false }, axisLine: { show: false }, axisTick: { show: false }, splitLine: { show: false },
  },
  series: [{
    type: 'bar', barWidth: '40%',
    data: gradeAnalysis.value.course_type_stats.map(t => ({ value: t.avg_score, itemStyle: { color: chartTheme.value.series[1], borderRadius: [4, 4, 0, 0] } })),
    label: { show: true, position: 'top', fontSize: 10, color: chartTheme.value.subtle, distance: 4 }
  }],
  animationDuration: 800
}))

// ===== 课程表 =====
const days = ['周一', '周二', '周三', '周四', '周五', '周六', '周日']
const periodTimes: Record<number, string> = {
  1: '08:30', 2: '09:20', 3: '10:25', 4: '11:15',
  5: '14:10', 6: '15:00', 7: '16:05', 8: '16:55',
  9: '18:30', 10: '19:20', 11: '20:10', 12: '21:00'
}
function periodTimeLabel(p: number) { return periodTimes[p] || '' }
const allCourses = ref<Course[]>([])
const courses = computed(() => allCourses.value.filter(c => !selectedScheduleSem.value || c.semester === selectedScheduleSem.value))
const weekOffset = ref(0)
const baseWeek = ref(1)
const slideDir = ref<'left' | 'right'>('left')
const scheduleReady = ref(false)
const currentWeek = computed(() => Math.max(1, baseWeek.value + weekOffset.value))
const maxPeriod = 12
const dayMap: Record<string, number> = { '周一': 1, '周二': 2, '周三': 3, '周四': 4, '周五': 5, '周六': 6, '周日': 7 }

/**
 * 本周要显示的星期列。桌面端与移动端都固定周一~周日（7 列全显示）。
 * 旧版移动端会在「周六周日都没课」时把两列砍掉——用户看不到周末，就没法确认
 * 周末到底有没有课（也会误以为课表坏了）。现在改成始终 7 列：
 * 390px 下节次列收到 40px，每天仍分到 ~46px，课程名 4 字可整行放下，
 * 周末列加一层极浅灰底把它和「工作日」区分开。
 */
const visibleDays = computed(() => days)
const isWeekendCol = (d: string) => d === '周六' || d === '周日'

const courseGrid = computed(() => {
  const wk = currentWeek.value
  const shownDays = visibleDays.value
  const segEnd = (p: number) => (p <= 4 ? 4 : p <= 8 ? 8 : 12)
  const dayBlocks: Record<number, { start: number; end: number; course: Course }[]> = {}
  for (const day of shownDays) {
    const dayN = dayMap[day]
    // 学期范围之外不上；被单次调课挪走的周也不上（补课是另一条 week_start==week_end 的记录）
    const list = courses.value.filter(c => c.day_of_week === dayN && wk >= c.week_start && wk <= c.week_end && !(c.skip_weeks ?? []).includes(wk))
    const blocks: { start: number; end: number; course: Course }[] = []
    for (const c of list) {
      let s = c.start_period
      while (s <= c.end_period) {
        const se = segEnd(s)
        const e = Math.min(c.end_period, se)
        blocks.push({ start: s, end: e, course: c })
        s = e + 1
      }
    }
    dayBlocks[dayN] = blocks
  }
  const rows = []
  /* v3 移动端：只渲染到「本周最后一节课结束的节次」，不再死板铺满 12 节。
     原来移动端固定 12 行 × 56px ≈ 672px，加上表头整块接近一整屏，
     一周只有 5~6 节课时下面全是空行，用户要滚很久才能看到下面内容。
     最少保留 8 节（上午 4 + 下午 4），保证表格看起来是「一天」而不是被截断。 */
  let lastUsed = 0
  for (const day of shownDays) {
    for (const b of dayBlocks[dayMap[day]] ?? []) lastUsed = Math.max(lastUsed, b.end)
  }
  // 桌面端同样只铺到本周最后一节课，最少保留 8 节；避免空周也渲染 12 行空白表格
  const rowCount = Math.min(maxPeriod, Math.max(8, lastUsed))
  for (let p = 1; p <= rowCount; p++) {
    const cells: any[] = []
    for (const day of shownDays) {
      const blocks = dayBlocks[dayMap[day]]
      const starts = blocks.filter(b => b.start === p)
      if (starts.length) {
        for (const b of starts) cells.push({ day, rowspan: b.end - b.start + 1, course: b.course, empty: false })
        continue
      }
      const covered = blocks.some(b => b.start < p && p <= b.end)
      if (covered) continue
      cells.push({ day, rowspan: 1, course: null, empty: true })
    }
    rows.push({ period: p, cells })
  }
  return rows
})

const todayCourseCount = computed(() => {
  const day = new Date().getDay()
  const dayN = day === 0 ? 7 : day
  const wk = currentWeek.value
  return courses.value.filter(c => c.day_of_week === dayN && wk >= c.week_start && wk <= c.week_end && !(c.skip_weeks ?? []).includes(wk)).length
})
const weekCourseCount = computed(() => {
  const wk = currentWeek.value
  return courses.value.filter(c => wk >= c.week_start && wk <= c.week_end && !(c.skip_weeks ?? []).includes(wk)).length
})
const weekHours = computed(() => {
  const wk = currentWeek.value
  return courses.value
    .filter(c => wk >= c.week_start && wk <= c.week_end && !(c.skip_weeks ?? []).includes(wk))
    .reduce((sum, c) => sum + Math.max(1, c.end_period - c.start_period + 1) * 0.75, 0)
})

function calcCurrentRealWeek() {
  return teachingWeek()
}

const semesterKey = computed(() => currentSemesterValue())
const currentSemester = computed(() => {
  const parts = semesterKey.value.split('-')
  return {
    label: calendarSemesterLabel(semesterKey.value),
    year: Number(parts[0]),
    term: Number(parts[2]),
    maxWeeks: SEMESTER_MAX_WEEKS,
  }
})
const isHoliday = computed(() => currentWeek.value > SEMESTER_MAX_WEEKS)

// ===== 学期切换（可回退查看历史学期） =====
const selectedScheduleSem = ref(semesterKey.value)
const scheduleSemesterOptions = computed(() => {
  const sems = [...new Set(allCourses.value.map(c => c.semester || ''))].filter(Boolean).sort().reverse()
  return (sems.includes(semesterKey.value) ? sems : [semesterKey.value, ...sems]).map(s => ({ value: s, label: semesterLabel(s) }))
})
const isRealtimeView = computed(() => selectedScheduleSem.value === semesterKey.value && currentWeek.value === calcCurrentRealWeek())
const showResetBtn = computed(() => selectedScheduleSem.value === semesterKey.value && !isRealtimeView.value)
watch(selectedScheduleSem, () => {
  slideDir.value = 'left'
  const list = allCourses.value.filter(c => c.semester === selectedScheduleSem.value)
  baseWeek.value = list.length ? Math.min(...list.map(c => c.week_start)) : 1
  weekOffset.value = 0
})

// ===== 今日课程列高亮 =====
const todayDayN = new Date().getDay() === 0 ? 7 : new Date().getDay()
function isTodayCol(day: string) { return isRealtimeView.value && dayMap[day] === todayDayN }
/* 今天列的课程块再淡一档。旧实现用 base.slice(0,7) 取 #RRGGBB 再加 '3d'，
   等于把 palette 的 8 位色值截成了不透明色 —— 今天列的色块反而比其它天更实。
   现在直接对整串色值追加 alpha 后缀，保持同样的「更淡」语义。 */
function courseCellBg(name: string, day: string) {
  const base = courseColor(name)
  return isTodayCol(day) ? (base.length === 9 ? base.slice(0, 7) + '06' : base) : base
}

const palette = ['#409eff', '#67c23a', '#e6a23c', '#f56c6c', '#9b59b6', '#1abc9c', '#e67e22', '#2ecc71', '#3498db', '#e74c3c']
const colorMap: Record<string, string> = {}
let colorIdx = 0
/* v3：课程块底色由 palette + '18'（约 9% 不透明度）降到 '0a'（约 4%）。
   一格 57px 宽、5 个色相铺满整屏时，「彩色」会盖过「课程名」本身；
   压到几乎白以后，颜色只在左侧 2px 色条上辨认，文字回到第一视觉层。 */
function courseColor(name: string) { if (!colorMap[name]) { colorMap[name] = palette[colorIdx % palette.length] + '0a'; colorIdx++ } return colorMap[name] }
function goPrevWeek() { if (currentWeek.value > 1) { slideDir.value = 'right'; weekOffset.value-- } }
function goNextWeek() { slideDir.value = 'left'; weekOffset.value++ }
function resetWeek() {
  const realWeek = calcCurrentRealWeek()
  if (currentWeek.value === realWeek) {
    ElMessage.info('已经在本周了')
    return
  }
  slideDir.value = currentWeek.value > realWeek ? 'right' : 'left'
  if (courses.value.length) {
    baseWeek.value = Math.min(...courses.value.map(c => c.week_start))
    weekOffset.value = realWeek - baseWeek.value
  } else {
    baseWeek.value = 1
    weekOffset.value = realWeek - 1
  }
}

// ===== 课程悬浮详情 =====
function dayName(d: number) { return ['周一', '周二', '周三', '周四', '周五', '周六', '周日'][d - 1] || '' }
function formatSemester(sem: string) {
  return sem ? semesterLabel(sem) : '--'
}
const isCoarse = ref(typeof window !== 'undefined' && window.matchMedia('(pointer: coarse)').matches)
const courseTipVisible = ref(false)
const hoverCourse = ref<(Course & { rowspan?: number }) | null>(null)
const tooltipPos = ref({ x: 0, y: 0 })
const tipColor = ref('#409eff')
const tipBg = ref('#f5f7fa')
let tipHideTimer: ReturnType<typeof setTimeout> | null = null

function lightenHex(hex: string, ratio = 0.9) {
  const n = parseInt(hex.slice(1), 16)
  if (Number.isNaN(n)) return '#f5f7fa'
  const r = (n >> 16) & 255
  const g = (n >> 8) & 255
  const b = n & 255
  const mix = (c: number) => Math.round(c + (255 - c) * ratio)
  return `rgb(${mix(r)}, ${mix(g)}, ${mix(b)})`
}

function hideCourseTip() {
  if (tipHideTimer) { clearTimeout(tipHideTimer); tipHideTimer = null }
  courseTipVisible.value = false
}

function showCourseTip(course: Course, e: Event) {
  hoverCourse.value = course
  const el = e.currentTarget as HTMLElement
  const r = el.getBoundingClientRect()
  // 气泡高约 200px：纵向也要夹取，否则下方第 8-12 节的课程信息会溢出视口、点不到也看不到
  const tipHeight = 210
  tooltipPos.value = {
    x: Math.min(r.right + 8, window.innerWidth - 236),
    y: Math.min(Math.max(8, r.top), Math.max(8, window.innerHeight - tipHeight))
  }
  const col = courseColor(course.name).slice(0, 7)
  tipColor.value = col
  tipBg.value = lightenHex(col)
  if (tipHideTimer) { clearTimeout(tipHideTimer); tipHideTimer = null }
  courseTipVisible.value = true
}

function onCourseEnter(course: Course, e: Event) {
  if (isCoarse.value) return
  showCourseTip(course, e)
}

function onCourseLeave() {
  if (isCoarse.value) return
  if (tipHideTimer) { clearTimeout(tipHideTimer) }
  tipHideTimer = setTimeout(() => { courseTipVisible.value = false }, 160)
}

function onCourseClick(course: Course, e: Event) {
  if (!isCoarse.value) return
  if (courseTipVisible.value && hoverCourse.value?.id === course.id) {
    hideCourseTip()
  } else {
    showCourseTip(course, e)
  }
}

function onTipEnter() {
  if (tipHideTimer) { clearTimeout(tipHideTimer); tipHideTimer = null }
}

function onTipLeave() {
  if (tipHideTimer) { clearTimeout(tipHideTimer) }
  tipHideTimer = setTimeout(() => { courseTipVisible.value = false }, 160)
}

function onDocClick(e: MouseEvent) {
  if (!courseTipVisible.value) return
  const target = e.target as HTMLElement
  if (target.closest('.schedule-course') || target.closest('.course-tip')) return
  hideCourseTip()
}

onMounted(() => {
  document.addEventListener('click', onDocClick)
  document.addEventListener('scroll', hideCourseTip, true)
  pageEl.value?.addEventListener('scroll', syncGradeSubtabsStuck, { passive: true })
  window.addEventListener('resize', syncGradeSubtabsStuck)
})
onUnmounted(() => {
  document.removeEventListener('click', onDocClick)
  document.removeEventListener('scroll', hideCourseTip, true)
  pageEl.value?.removeEventListener('scroll', syncGradeSubtabsStuck)
  window.removeEventListener('resize', syncGradeSubtabsStuck)
})

// ===== 考试成绩 =====
const grades = ref<Grade[]>([])
const exams = ref<Exam[]>([])
const selectedSem = ref('')
const allGradesVisible = ref(false)
const gradeGridRef = ref<HTMLElement | null>(null)

// ===== 修读进度（与管理员班级详情同一口径：已出分 / 未结束 / 未录入）=====
const courseProgress = ref<CourseProgress | null>(null)
const progressSem = ref(semesterKey.value)
const progressLoading = ref(false)
const academicWarnings = ref<AcademicWarning[]>([])
const creditAudit = ref<CreditAudit | null>(null)
const creditLoading = ref(false)
const progressRows = computed(() => courseProgress.value?.rows ?? [])
const progressGroups = computed(() => {
  const groups: { key: string; label: string; desc: string; rows: CourseProgress['rows'] }[] = [
    { key: 'graded', label: '已出分', desc: '成绩已录入，可在学期明细查看', rows: [] },
    { key: 'ongoing', label: '未结束', desc: '课程尚未结束，出分后会更新', rows: [] },
    { key: 'missing', label: '未录入', desc: '学期已结束但成绩尚未录入', rows: [] },
  ]
  const map = Object.fromEntries(groups.map(g => [g.key, g]))
  for (const row of progressRows.value) {
    map[row.status]?.rows.push(row)
  }
  return groups.filter(g => g.rows.length)
})
async function loadCourseProgress(sem?: string) {
  progressLoading.value = true
  try {
    const data = await getCourseProgress({ semester: sem || progressSem.value || semesterKey.value })
    courseProgress.value = data
    progressSem.value = data.semester
  } catch {
    ElMessage.error('修读进度加载失败')
  } finally {
    progressLoading.value = false
  }
}

async function loadAcademicWarnings() {
  try {
    academicWarnings.value = await getMyAcademicWarnings('active')
  } catch {
    academicWarnings.value = []
  }
}

async function ackWarning(warning: AcademicWarning) {
  try {
    const res = await ackAcademicWarning(warning.id)
    warning.student_ack_at = res.student_ack_at
    ElMessage.success('已确认，请按建议尽快处理')
  } catch {
    ElMessage.error('确认失败，请稍后再试')
  }
}

async function ackAllWarnings() {
  const pending = academicWarnings.value.filter(w => !w.student_ack_at)
  if (!pending.length) return
  try {
    const results = await Promise.all(pending.map(w => ackAcademicWarning(w.id)))
    pending.forEach((warning, index) => {
      warning.student_ack_at = results[index].student_ack_at
    })
    ElMessage.success(`已确认 ${pending.length} 条学业预警`)
  } catch {
    ElMessage.error('批量确认失败，请稍后再试')
  }
}

async function loadCreditAudit() {
  creditLoading.value = true
  try {
    creditAudit.value = await getMyCreditAudit()
  } catch {
    creditAudit.value = null
  } finally {
    creditLoading.value = false
  }
}

// ===== 考试安排：完整列表（即将开始 / 已结束），不再只显示未来考试 =====
const examTodayStart = new Date(new Date().toDateString()).getTime()
const upcomingExamRows = computed(() =>
  exams.value
    .filter(e => !e.exam_date || new Date(`${e.exam_date}T23:59:59`).getTime() >= examTodayStart)
    .slice()
    .sort((a, b) => `${a.exam_date} ${a.start_time}`.localeCompare(`${b.exam_date} ${b.start_time}`))
)
const pastExamRows = computed(() =>
  exams.value
    .filter(e => e.exam_date && new Date(`${e.exam_date}T23:59:59`).getTime() < examTodayStart)
    .slice()
    .sort((a, b) => `${b.exam_date} ${b.start_time}`.localeCompare(`${a.exam_date} ${a.start_time}`))
)
function examDaysLeft(e: Exam): number | null {
  if (!e.exam_date) return null
  const target = new Date(`${e.exam_date}T00:00:00`).getTime()
  return Math.round((target - examTodayStart) / (24 * 60 * 60 * 1000))
}
function examCountdown(e: Exam): string {
  const days = examDaysLeft(e)
  if (days == null) return ''
  if (days === 0) return '今天'
  if (days === 1) return '明天'
  if (days > 1) return `${days} 天后`
  return '已结束'
}

// ===== 成绩卡片两行截断逻辑 =====
const gradeCols = ref(4)
function updateGradeCols() {
  const el = gradeGridRef.value
  if (!el) return
  const w = el.offsetWidth
  const minCol = 160
  const gap = 10
  gradeCols.value = Math.max(1, Math.floor((w + gap) / (minCol + gap)))
}
const maxVisible = computed(() => gradeCols.value * 2)
const visibleGrades = computed(() => {
  const list = selectedSem.value ? gradesBySem.value[selectedSem.value] || [] : []
  return list.slice(0, maxVisible.value)
})

watch(selectedSem, () => nextTick(updateGradeCols))
onMounted(() => { updateGradeCols(); window.addEventListener('resize', updateGradeCols) })
onUnmounted(() => window.removeEventListener('resize', updateGradeCols))
const goals = ref<Record<string, number>>({})
const goalInputs = ref<Record<string, number>>({})

// ===== AI 学情分析 =====
const { loading: gradeLoading, rawResult: gradeRaw, fromCache: gradeFromCache, analyze: runGradeAnalysis, reset: resetGrade } = useAiAnalysis('grades')
const gradeHtml = computed(() => renderMarkdown(gradeRaw.value))

async function startAiAnalysis(opts?: { stream?: boolean }) {
  const gradesData = grades.value.map(g => ({ course: g.course_name, score: g.score, gpa: g.gpa, credit: g.credit, semester: g.semester }))
  const prompt = `请分析以下学生的成绩数据，给出学情分析报告：\n1. 整体学业表现评估\n2. 各学期绩点变化趋势分析\n3. 优势科目和薄弱科目识别\n4. 学习建议和改进方向\n\n要求：基于数据直接给出分析结论与建议，不要反问、不要向用户提问；行文紧凑，段落之间不留空行。\n\n成绩数据：\n${JSON.stringify(gradesData, null, 2)}\n\n当前学期：${semesters.value[0] || '未知'}\n目标绩点：${goals.value[semesters.value[0]] ?? '未设置'}`
  try { if (opts?.stream) resetGrade(); await runGradeAnalysis(prompt, opts?.stream ? { skipCache: true } : undefined) } catch (e: any) { ElMessage.error('AI 分析失败：' + (e.message || '请稍后重试')) }
}

const semesters = computed(() => [...new Set(grades.value.map(g => g.semester))].sort().reverse())
// 管理端可维护学期显示名：学生端下拉与成绩明细优先用配置名，未配置时按值生成
const academicSemesterLabels = ref<Record<string, string>>({})
async function loadAcademicSemesters() {
  try {
    const list = await getAcademicSemesters()
    academicSemesterLabels.value = Object.fromEntries(list.map(s => [s.value, s.label]))
  } catch { /* 学期配置取不到时退回本地格式化 */ }
}
function semesterLabel(sem?: string) {
  if (!sem) return ''
  return academicSemesterLabels.value[sem] || calendarSemesterLabel(sem)
}
// 移动端工具栏空间紧张：学期标签用紧凑写法（如 “25-26 第一学期”）
function semesterLabelCompact(sem?: string) {
  if (!sem) return ''
  const parts = sem.split('-')
  if (parts.length < 3) return sem
  return `${parts[0].slice(2)}-${parts[1].slice(2)} 第${parts[2] === '1' ? '一' : '二'}学期`
}
const gradesBySem = computed(() => { const map: Record<string, Grade[]> = {}; for (const g of grades.value) { if (!map[g.semester]) map[g.semester] = []; map[g.semester].push(g) } return map })
const semStats = computed(() => { const stats: Record<string, { count: number; avg: number; gpa: string; credits: number }> = {}; for (const [sem, gs] of Object.entries(gradesBySem.value)) { const scores = gs.filter(g => g.score != null).map(g => g.score); const avg = scores.length ? Math.round(scores.reduce((a, b) => a + b, 0) / scores.length) : 0; const gpa = gs.length ? (gs.reduce((s, g) => s + (g.gpa || 0), 0) / gs.length).toFixed(2) : '0.00'; const credits = gs.reduce((s, g) => s + (g.credit || 0), 0); stats[sem] = { count: gs.length, avg, gpa, credits } } return stats })
const upcomingExams = computed(() => { const now = new Date(); return exams.value.filter(e => !e.exam_date || new Date(e.exam_date) >= now).sort((a, b) => (a.exam_date || '').localeCompare(b.exam_date || '')) })
function scoreLevel(s: number) { if (s >= 90) return 'level-a'; if (s >= 80) return 'level-b'; if (s >= 70) return 'level-c'; if (s >= 60) return 'level-d'; return 'level-f' }
function avgColor(s?: number) { if (!s) return '#6b737c'; if (s >= 90) return '#0a5b41'; if (s >= 80) return '#0f7a58'; if (s >= 70) return '#4a5a54'; return '#c2410c' }
function formatDate(d: string) { if (!d) return ''; const parts = d.split('-'); return parts[1] + '/' + parts[2] }
async function loadGoals() {
  try {
    const rows = await getSemesterGoals()
    goals.value = Object.fromEntries(rows.map((row) => [row.semester, row.target_gpa]))
  } catch {
    try {
      const raw = localStorage.getItem('student_sem_goals')
      if (raw) goals.value = JSON.parse(raw)
    } catch {
      goals.value = {}
    }
  }
}
/* ===== 目标计划 v7（移动端）：目标圆环 =====
   达成度 = 实际绩点 / 目标绩点（上限 100%），比 v6 的 4 级刻度更直观；
   未设目标或暂无绩点时环为空态灰，并给出对应提示。 */
function glGpa(sem: string): number {
  return parseFloat(String(semStats.value[sem]?.gpa ?? '')) || 0
}
function glTarget(sem: string): number | null {
  const t = goals.value[sem]
  return t == null ? null : Number(t)
}
function glRate(sem: string): number {
  const t = glTarget(sem)
  const gpa = glGpa(sem)
  if (t == null || t <= 0 || gpa <= 0) return 0
  return Math.min(100, Math.round((gpa / t) * 100))
}
function glRateText(sem: string): string {
  return (glTarget(sem) == null || glGpa(sem) <= 0) ? '--' : `${glRate(sem)}%`
}
function glTargetText(sem: string): string {
  const t = glTarget(sem)
  return t == null ? '未设定' : t.toFixed(2)
}
function glDeltaText(sem: string): string {
  const t = glTarget(sem)
  if (t == null) return '还没有设定目标绩点'
  const gpa = glGpa(sem)
  if (!gpa) return '暂无绩点数据'
  if (gpa >= t) return `已达成，超出 ${(gpa - t).toFixed(2)}`
  return `还差 ${(t - gpa).toFixed(2)} 达标`
}
function glDone(sem: string): boolean {
  const t = glTarget(sem)
  return t != null && glGpa(sem) >= t
}
function stepGoal(sem: string, delta: number) {
  const cur = Number(goalInputs.value[sem] ?? 3.5)
  goalInputs.value[sem] = Math.min(4, Math.max(0, Math.round((cur + delta) * 10) / 10))
}
/** 目标环周长（r=31），供 SVG stroke-dasharray 使用 */
const GP_CIRC = 2 * Math.PI * 31
async function saveGoalForSem(sem: string) {
  const val = goalInputs.value[sem]
  if (val == null) return
  goals.value[sem] = val
  try {
    await saveSemesterGoal(sem, val)
    ElMessage.success(`${sem} 目标已保存`)
  } catch {
    // 后端不可用时仍保留本地兜底，避免正在输入的目标直接丢失
    localStorage.setItem('student_sem_goals', JSON.stringify(goals.value))
    ElMessage.warning('已暂存到本机，联网后可再保存')
  }
}

// ===== 成长轨迹 =====
const profile = ref<GrowthProfile | null>(null)
const growthRecords = ref<GrowthRecord[]>([])
const planStreak = ref<Streak | null>(null)
const dialogVisible = ref(false)
const allRecordsVisible = ref(false)
const recordDetailVisible = ref(false)
const recordDetail = ref<any>(null)
function showRecordDetail(r: any) { recordDetail.value = r; recordDetailVisible.value = true }
const showAllProjects = ref(false)
const form = ref<Record<string, any>>({ type: 'honor', title: '', description: '', date: '' })
const growthFormRef = ref()
const projectFormRef = ref()

const projectRules = {
  project_name: [{ required: true, message: '请输入项目名称', trigger: 'blur' }],
  start_date: [{ required: true, message: '请选择开始日期', trigger: 'change' }],
  team_members: [{ required: true, message: '请填写团队成员', trigger: 'blur' }],
}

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
const projects = ref<StudentProject[]>([])
const visibleProjects = computed(() => showAllProjects.value ? projects.value : projects.value.slice(0, 3))
const loaded = ref(false)
const growthLoaded = ref(false)
const projectDialogVisible = ref(false)
const editingProject = ref<StudentProject | null>(null)
const projectForm = ref<Record<string, any>>({ project_name: '', start_date: '', end_date: null, is_team: false, team_members: '', attachment_url: '' })

/** 技能与兴趣标签：由绵小城依据成长档案归纳，只读展示；每条标签带来源证据 */
const aiTags = computed(() => {
  const p = profile.value
  const items: GrowthTagItem[] = []
  if (p?.skill_items?.length) items.push(...p.skill_items)
  else if (p?.skills?.length) items.push(...p.skills.map(name => ({ name, kind: 'skill' as const, evidence: [] })))
  if (p?.interest_items?.length) items.push(...p.interest_items)
  else if (p?.interests?.length) items.push(...p.interests.map(name => ({ name, kind: 'interest' as const, evidence: [] })))
  return items.map(t => ({ ...t, key: `${t.kind}-${t.name}` }))
})
const activeTagKey = ref('')
const activeTag = computed(() => aiTags.value.find(t => t.key === activeTagKey.value) ?? null)
function toggleTagEvidence(key: string) { activeTagKey.value = activeTagKey.value === key ? '' : key }
function openProjectDialog() { editingProject.value = null; projectForm.value = { project_name: '', start_date: '', end_date: null, is_team: false, team_members: '', attachment_url: '' }; projectDialogVisible.value = true }
function editProject(p: StudentProject) { editingProject.value = p; projectForm.value = { ...p }; projectDialogVisible.value = true }
async function handleSaveProject() { if (projectFormRef.value) { try { await projectFormRef.value.validate() } catch { return } } try { if (editingProject.value) { await updateProject(editingProject.value.id, projectForm.value as any); ElMessage.success('项目已更新') } else { await createProject(projectForm.value as any); ElMessage.success('项目已添加') } projectDialogVisible.value = false; projects.value = await getProjects() } catch (e: any) { ElMessage.error(e?.response?.data?.detail || '操作失败') } }
async function handleDeleteProject(id: number) { try { const ok = await actionConfirm('确定删除该项目？', '确认', { danger: true, confirmButtonText: '删除' }); if (!ok) return; await deleteProject(id); ElMessage.success('已删除'); projects.value = await getProjects() } catch {} }
function typeLabel(t: string) { const labels: Record<string, string> = { honor: '荣誉', competition: '竞赛', practice: '实践', paper: '论文', achievement: '成果' }; return labels[t] || t }
function typeTagType(t: string) { const types: Record<string, string> = { honor: 'warning', competition: 'primary', practice: 'success', paper: 'danger', achievement: 'info' }; return types[t] || 'default' }
function dotColor(t: string) { const colors: Record<string, string> = { honor: '#e6a23c', competition: '#409eff', practice: '#67c23a', paper: '#f56c6c', achievement: '#909399' }; return colors[t] || '#bbb' }
function formatGrowthDate(d: string) { if (!d) return ''; return d.slice(0, 10) }
function onTypeChange() { form.value.title = ''; form.value.description = ''; form.value.honor_level = ''; form.value.organizer = ''; form.value.competition_level = ''; form.value.practice_type = ''; form.value.practice_certificate = ''; form.value.paper_type = ''; form.value.paper_name = ''; form.value.first_author = ''; form.value.second_author = ''; form.value.third_author = ''; form.value.achievement_type = ''; form.value.achievement_name = '' }
function openDialog(record?: any) {
  if (record) {
    form.value = { ...record }
    dialogVisible.value = true
    return
  }
  form.value = { type: 'honor', title: '', description: '', date: '' }
  onTypeChange()
  dialogVisible.value = true
}

async function refreshGrowthData() {
  growthRecords.value = await getGrowthRecords() as any
  profile.value = await getGrowthProfile() as any
}

async function handleAdd() {
  if (growthFormRef.value) {
    try { await growthFormRef.value.validate() } catch { return }
  }
  const payload: Record<string, any> = {}
  for (const k of Object.keys(form.value)) {
    if (['id', 'student_id'].includes(k)) continue
    if (form.value[k] !== '' && form.value[k] !== undefined && form.value[k] !== null) {
      payload[k] = form.value[k]
    }
  }
  if (!payload.title && payload.paper_name) payload.title = payload.paper_name
  if (!payload.title && payload.achievement_name) payload.title = payload.achievement_name
  try {
    if (form.value.id) {
      await updateGrowthRecord(form.value.id, payload as any)
      ElMessage.success('已保存修改')
    } else {
      await createGrowthRecord(payload as any)
      ElMessage.success('添加成功')
    }
    dialogVisible.value = false
    await refreshGrowthData()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || (form.value.id ? '保存失败' : '添加失败'))
  }
}

function editGrowthRecordFromDetail() {
  const record = recordDetail.value
  recordDetailVisible.value = false
  openDialog(record)
}

async function removeGrowthRecordFromDetail() {
  const record = recordDetail.value
  if (!record) return
  const ok = await actionConfirm('确认删除这条成长记录？删除后无法恢复。', '删除记录', {
    danger: true,
    confirmButtonText: '删除',
  })
  if (!ok) return
  try {
    await deleteGrowthRecord(record.id)
    recordDetailVisible.value = false
    ElMessage.success('已删除')
    await refreshGrowthData()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '删除失败')
  }
}

// ===== 计算公式说明弹窗 =====
const formulaDialogVisible = ref(false)
const formulaDialogType = ref<'gpa' | 'score'>('gpa')
const formulaDialogTitle = computed(() => formulaDialogType.value === 'gpa' ? '当前 GPA 计算说明' : '综合评分计算说明')

function openFormula(type: 'gpa' | 'score') { formulaDialogType.value = type; formulaDialogVisible.value = true }

// ===== 移动端：绵小城弹窗（AI 学情分析） =====
const mascotDialogVisible = ref(false)

const gpaFormulaCourses = computed(() => [...grades.value].sort((a, b) => (b.gpa ?? 0) - (a.gpa ?? 0)).map(g => ({
  course_name: g.course_name || '未知课程',
  gpa: g.gpa ?? 0,
  score: g.score,
  credit: g.credit ?? 0,
  semester: g.semester || ''
})))

const scoreDetail = computed(() => {
  const p = profile.value
  const records = p?.total_records ?? 0
  const skills = p?.total_skills ?? 0
  const interests = p?.interests?.length ?? 0
  const cnt = (n: string) => p?.stats_by_type?.find(s => s.name === n)?.value ?? 0
  const practice = cnt('实践')
  const competition = cnt('竞赛')
  const achievement = cnt('成果')
  const honor = cnt('荣誉')
  const paper = cnt('论文')
  const dims = [
    { name: '学术素养', value: Math.min(100, honor * 15 + paper * 30 + records * 3), formula: '荣誉数×15 + 论文数×30 + 成长记录数×3' },
    { name: '创新能力', value: Math.min(100, competition * 25 + achievement * 30), formula: '竞赛数×25 + 成果数×30' },
    { name: '实践能力', value: Math.min(100, records * 10 + skills * 8 + practice * 10), formula: '成长记录数×10 + 技能数×8 + 实践数×10' },
    { name: '社交素养', value: Math.min(100, interests * 15 + practice * 15), formula: '兴趣数×15 + 实践数×15' },
    { name: '综合素质', value: Math.min(100, (records + skills) * 8), formula: '(成长记录数 + 技能数)×8' },
  ]
  return { records, skills, interests, practice, competition, achievement, honor, paper, dims }
})

function fdColor(v: number) { if (v >= 80) return '#67c23a'; if (v >= 60) return '#409eff'; if (v >= 40) return '#e6a23c'; return '#f56c6c' }
function scoreSuggest(dims: { name: string; value: number }[]) { if (!dims.length) return '—'; const min = Math.min(...dims.map(d => d.value)); return dims.filter(d => d.value === min).map(d => d.name).join('、') }

/** 状态卡里的小评分环（r=25，周长 157.08） */
const gaugeLen = 2 * Math.PI * 25
const gaugeOffset = computed(() => {
  const s = Math.min(100, Math.max(0, profile.value?.total_score ?? 0))
  return gaugeLen - (gaugeLen * s) / 100
})
// ===== 成长页 v3：状态卡 / 热力日历 / 图表解读 =====
// 设计参考 Keep 9.0「数据概览」：状态卡先给一句人话评价和建议，指标放后面。
// 关键是**不煽情、不数落**——先承认现状，再给一个门槛极低的下一步。

/** 综合评分所在的档位：用于状态卡的标题与识别色 */
const growthTier = computed(() => {
  const s = profile.value?.total_score ?? 0
  if (s >= 85) return { key: 'high', label: '状态很好', tone: 'ok' as const, hint: '继续保持，可以把重心放在拔高上' }
  if (s >= 70) return { key: 'mid', label: '状态良好', tone: 'accent' as const, hint: '基础扎实，还有一两个方向可以再推一把' }
  if (s >= 50) return { key: 'low', label: '正在积累', tone: 'warning' as const, hint: '先把记录和标签补起来，评分会跟着动' }
  return { key: 'empty', label: '等待起步', tone: 'warning' as const, hint: '从一条成长记录开始，其它都会跟着长出来' }
})

/** 状态卡第二行：最低维度 + 具体可执行的一句话（对标 Keep「表达能力可再练」） */
const growthAdvice = computed(() => {
  const dims = profile.value?.radar ?? []
  if (!dims.length) return ''
  const low = dims.reduce((a, b) => (a.value <= b.value ? a : b))
  if (low.value >= 80) return '五个维度都在 80 分以上，很均衡'
  const tips: Record<string, string> = {
    学术素养: '补一篇论文或一份荣誉，这一项涨得最快',
    创新能力: '参加一次竞赛，或登记一个成果',
    实践能力: '再记一次实践，顺手补两个技能标签',
    社交素养: '补几项兴趣或多参加一次实践',
    综合素质: '成长记录和技能都还能再加一些',
  }
  return `${low.name} ${low.value} 分，${tips[low.name] ?? '这一项还有提升空间'}`
})

/** 最低维度的名字（用于在五维列表里点出警示色） */
const growthLowestDim = computed(() => {
  const dims = profile.value?.radar ?? []
  if (!dims.length) return ''
  return dims.reduce((a, b) => (a.value <= b.value ? a : b)).name
})

/** 紧凑数字网格：7 个数字改成 4 列 × 2 行，替代原来占半屏的横排大字 */
const growthMetrics = computed(() => {
  const p = profile.value
  const cnt = (n: string) => p?.stats_by_type?.find(s => s.name === n)?.value ?? 0
  return [
    { label: '成长记录', value: p?.total_records ?? 0 },
    { label: '技能', value: p?.total_skills ?? 0 },
    { label: '荣誉', value: cnt('荣誉') },
    { label: '竞赛', value: cnt('竞赛') },
    { label: '实践', value: cnt('实践') },
    { label: '论文', value: cnt('论文') },
    { label: '成果', value: cnt('成果') },
    { label: '兴趣', value: p?.interests?.length ?? 0 },
  ]
})

/**
 * 近 20 周热力日历（Duolingo / GitHub 贡献图的做法）。
 * 点亮规则：某一天有「学习动作」就点亮 —— 成长记录记一笔算 1 次，学习计划打卡一次也算 1 次。
 * 格子里存的不是布尔值而是当天的次数，颜色深浅按次数分 4 档：
 * 0 次=灰、1 次=浅、2~3 次=中、4 次及以上=深；连续天数同时参考成长记录与计划打卡的连击。
 * 按**自然周**分列（每列一周，周一到周日），20 列共 140 天；未来日期留白不渲染灰块。
 */
const HEAT_WEEKS = 20
const growthHeatmap = computed(() => {
  const counts = new Map<string, number>()
  const key = (d: Date) => `${d.getFullYear()}-${d.getMonth() + 1}-${d.getDate()}`
  const bump = (d: Date) => counts.set(key(d), (counts.get(key(d)) ?? 0) + 1)
  const parseDay = (raw: string) => {
    const m = /^(\d{4})-(\d{2})-(\d{2})/.exec(raw)
    return m ? new Date(Number(m[1]), Number(m[2]) - 1, Number(m[3])) : new Date(raw)
  }
  for (const r of growthRecords.value ?? []) {
    const raw = (r as any).date
    if (!raw) continue
    const d = parseDay(String(raw))
    if (Number.isNaN(d.getTime())) continue
    bump(d)
  }
  // 学习计划打卡同样点亮：坚持情况统计的是「这一天有没有学习动作」，不只是成长记录
  for (const day of planStreak.value?.days ?? []) {
    const d = parseDay(day)
    if (!Number.isNaN(d.getTime())) bump(d)
  }
  const today = new Date()
  today.setHours(0, 0, 0, 0)
  const todayKey = key(today)
  // 本周一为第 7 天，往前推 HEAT_WEEKS-1 周 → 共 HEAT_WEEKS 列
  const mondayOffset = (today.getDay() + 6) % 7
  const start = new Date(today)
  start.setDate(today.getDate() - mondayOffset - 7 * (HEAT_WEEKS - 1))
  start.setHours(0, 0, 0, 0)

  const weeks: { level: number; title: string; isToday: boolean; isFuture: boolean }[][] = []
  let totalInRange = 0
  let activeDays = 0
  for (let w = 0; w < HEAT_WEEKS; w++) {
    const col: { level: number; title: string; isToday: boolean; isFuture: boolean }[] = []
    for (let d = 0; d < 7; d++) {
      const cur = new Date(start)
      cur.setDate(start.getDate() + w * 7 + d)
      const c = key(cur)
      const isFuture = cur > today
      const n = counts.get(c) ?? 0
      if (!isFuture && n > 0) { totalInRange += n; activeDays += 1 }
      col.push({
        level: isFuture ? -1 : n === 0 ? 0 : n === 1 ? 1 : n <= 3 ? 2 : 3,
        title: `${cur.getMonth() + 1}月${cur.getDate()}日${n ? ` · ${n} 次` : ''}`,
        isToday: c === todayKey,
        isFuture,
      })
    }
    weeks.push(col)
  }

  const monthLabel = `${start.getMonth() + 1}月`
  return { weeks, totalInRange, activeDays, rangeWeeks: HEAT_WEEKS, monthLabel, hasAny: totalInRange > 0 }
})

/** 连续记录天数（Duolingo 式「别断了」的心理锚点），成长记录与计划打卡取较长者 */
const growthStreak = computed(() => {
  const days = new Set<string>()
  for (const r of growthRecords.value ?? []) {
    const raw = (r as any).date
    if (!raw) continue
    const d = new Date(raw)
    if (Number.isNaN(d.getTime())) continue
    days.add(`${d.getFullYear()}-${d.getMonth() + 1}-${d.getDate()}`)
  }
  let streak = 0
  const cur = new Date()
  cur.setHours(0, 0, 0, 0)
  // 今天还没记录不算断 —— 从昨天开始数，符合「今天还有机会」的直觉
  const started = days.has(`${cur.getFullYear()}-${cur.getMonth() + 1}-${cur.getDate()}`)
  if (!started) cur.setDate(cur.getDate() - 1)
  for (let i = 0; i < 400; i++) {
    const k = `${cur.getFullYear()}-${cur.getMonth() + 1}-${cur.getDate()}`
    if (!days.has(k)) break
    streak += 1
    cur.setDate(cur.getDate() - 1)
  }
  return Math.max(streak, planStreak.value?.current ?? 0)
})

/** 图表解读：每个迷你图配一句话（Keep 的核心做法，图表只是佐证） */
const growthBarInsight = computed(() => {
  const stats = profile.value?.stats_by_type ?? []
  if (!stats.length) return '还没有分类数据'
  const top = stats.reduce((a, b) => (a.value >= b.value ? a : b))
  const total = stats.reduce((s, x) => s + x.value, 0) || 1
  return `${top.name}最多，占 ${Math.round((top.value / total) * 100)}%`
})
const growthTrendInsight = computed(() => {
  const trend = profile.value?.monthly_trend ?? []
  if (trend.length < 1) return '暂无足够数据'
  const byMonth = new Map<string, number>()
  for (const t of trend) byMonth.set(t.month, (byMonth.get(t.month) ?? 0) + t.count)
  const keys = [...byMonth.keys()].sort()
  const last = byMonth.get(keys[keys.length - 1]) ?? 0
  const prev = keys.length > 1 ? (byMonth.get(keys[keys.length - 2]) ?? 0) : 0
  if (!prev) return `最近记录 ${last} 条`
  const diff = last - prev
  if (diff === 0) return `与上月持平，${last} 条`
  return diff > 0 ? `比上月多 ${diff} 条` : `比上月少 ${-diff} 条`
})

const radarOption = computed(() => {
  const rad = profile.value?.radar ?? []
  return {
    animationDuration: 700,
    animationEasing: 'cubicOut' as const,
    tooltip: { show: false },
    radar: {
      indicator: rad.map(d => ({ name: d.name, max: 100 })),
      shape: 'polygon',
      center: ['50%', '50%'],
      radius: '72%',
      axisName: { show: false },
      axisLine: { lineStyle: { color: chartTheme.value.axisLine } },
      splitLine: { lineStyle: { color: chartTheme.value.axisLine } },
      splitArea: { show: false },
    },
    series: [{
      type: 'radar',
      silent: true,
      symbol: 'circle',
      symbolSize: 3,
      data: [{
        value: rad.map(d => d.value),
        lineStyle: { color: chartTheme.value.series[0], width: 1.5 },
        itemStyle: { color: chartTheme.value.series[0] },
        areaStyle: { color: 'rgba(26, 79, 214, 0.14)' },
      }],
    }],
  }
})
const growthBarOption = computed(() => {
  const stats = profile.value?.stats_by_type ?? []
  const max = Math.max(1, ...stats.map(s => s.value))
  return {
    animationDuration: 700,
    animationEasing: 'cubicOut' as const,
    tooltip: { show: false },
    grid: { left: 0, right: 0, top: 14, bottom: 0, containLabel: true },
    xAxis: {
      type: 'category',
      data: stats.map(s => s.name),
      axisLine: { lineStyle: { color: chartTheme.value.axisLine } },
      axisTick: { show: false },
      axisLabel: { color: chartTheme.value.muted, fontSize: 10, interval: 0, margin: 5 },
    },
    yAxis: { type: 'value', show: false, max: max * 1.34 },
    series: [{
      type: 'bar',
      barWidth: '46%',
      data: stats.map(s => ({ value: s.value, itemStyle: { color: chartTheme.value.series[0], opacity: 0.36 + 0.5 * (s.value / max) } })),
      itemStyle: { borderRadius: [3, 3, 0, 0] },
      label: { show: true, position: 'top', color: chartTheme.value.subtle, fontSize: 10, distance: 2 },
    }],
  }
})
/**
 * 成长历程折线（v3）。
 * 旧版问题：月份用 [...new Set()].sort() 排序，「10月」按字符串排在「5月」前面，
 * 且 5 条分类型折线 + 底部图例把 110px 的图压得只剩骨架。现在：
 * - 月份按真实时间顺序排（解析「N月」的数字）；
 * - 只画一条「每月总记录数」主线，颜色用成长页识别色；
 * - 不显示图例（单序列不需要），x 轴不显示「月份」轴名（标题已说明）。
 */
const growthLineOption = computed(() => {
  const trend = profile.value?.monthly_trend ?? []
  const byMonth = new Map<string, number>()
  for (const t of trend) byMonth.set(t.month, (byMonth.get(t.month) ?? 0) + t.count)
  const monthNum = (m: string) => {
    const n = parseInt(m.replace(/[^0-9]/g, ''), 10)
    return Number.isNaN(n) ? 99 : n
  }
  const months = [...byMonth.keys()].sort((a, b) => monthNum(a) - monthNum(b))
  return {
    animationDuration: 700,
    animationEasing: 'cubicOut' as const,
    tooltip: {
      trigger: 'axis', confine: true,
      backgroundColor: chartTheme.value.tooltipBg, borderColor: chartTheme.value.tooltipBorder, borderWidth: 1,
      textStyle: { color: chartTheme.value.tooltipText, fontSize: 12 },
      formatter: (p: any) => isEn.value ? `${p[0]?.axisValue}: <b>${p[0]?.value}</b> records` : `${p[0]?.axisValue}：<b>${p[0]?.value}</b> 条记录`,
    },
    /* 折线卡片自带底部内边距，图表里就不再给 bottom，只留 2px 防止线条贴边。
       x 轴标签靠 containLabel 计算进内边距，这样「5月」不会被卡片下沿切掉。 */
    grid: { left: 0, right: 6, top: 16, bottom: 2, containLabel: true },
    xAxis: {
      type: 'category', boundaryGap: false, data: months,
      axisLine: { lineStyle: { color: chartTheme.value.axisLine } }, axisTick: { show: false },
      axisLabel: { color: chartTheme.value.muted, fontSize: 10, margin: 6 },
    },
    yAxis: {
      type: 'value', minInterval: 1, splitNumber: 2,
      axisLabel: { show: false }, axisLine: { show: false }, axisTick: { show: false },
      splitLine: { lineStyle: { color: chartTheme.value.splitLine } },
    },
    series: [{
      name: '记录数', type: 'line', smooth: true, symbol: 'circle', symbolSize: 4,
      data: months.map(m => byMonth.get(m) ?? 0),
      lineStyle: { width: 2, color: chartTheme.value.series[0] },
      itemStyle: { color: chartTheme.value.series[0] },
      areaStyle: { color: darkChartArea() },
      label: { show: true, position: 'top', fontSize: 10, color: chartTheme.value.subtle, distance: 4 },
    }],
  }
})

onMounted(() => {
  // 今日报告已并入「今天」页的 AI 提醒（桌面导航不再单列）；旧链接 / 书签落到今天页。
  // 移动端没有今天页，仍保留 ai 子页，由上方模板直接渲染报告组件。
  if (!isMobile.value && activeTab.value === 'ai') {
    void router.replace('/student/today')
    return
  }
  loadGoals()
  // 只拉当前页签需要的数据；移动端首页由 GrowthDashboard 自己取数，父组件不发任何请求
  void ensureTabData(activeTab.value)
  // 学期显示名由管理端维护，首屏并行拉一次；失败时各页面退回本地格式化
  void loadAcademicSemesters()
  // 课程数据随首屏立即并行加载：驾驶舱 Hero「下一节课」/今日课程时间线依赖它，
  // 加载期间由 GrowthDashboard 骨架占位（courses-loading），避免先闪空态再出内容
  void ensureTabData('schedule')
  // 其余子页内容后台预取：首屏让行后错峰拉成绩（含 AI 学情分析）与成长档案，进子页即读
  scheduleSubPagePrefetch()
})

/**
 * 下拉刷新：重拉课程（驾驶舱 Hero / 课表的数据源）、驾驶舱首页看板与当前页签数据。
 * 各加载器自带幂等守卫（只加载一次），这里绕过守卫直接取最新数据，缓存同步刷新。
 */
async function refreshAll() {
  const all = (await fetchCourses().catch(() => null)) as Course[] | null
  if (all) {
    studentDataCache.courses = all
    allCourses.value = all
    scheduleReady.value = true
    computeWeekBase()
  }
  const tab = activeTab.value
  if (tab === 'grades') {
    const [gradeList, examList] = await Promise.all([
      getGrades().catch(() => [] as any),
      getExams().catch(() => [] as any),
      loadGradeAnalysis(),
    ])
    grades.value = gradeList as Grade[]
    exams.value = examList as Exam[]
    void loadCourseProgress(progressSem.value || semesterKey.value)
  } else if (tab === 'growth') {
    const [p, recordList, projectList, streak] = await Promise.all([
      getGrowthProfile().catch(() => null),
      getGrowthRecords().catch(() => [] as any),
      getProjects().catch(() => [] as any),
      getStreak().catch(() => null),
    ])
    if (p) profile.value = p
    growthRecords.value = recordList as any
    projects.value = projectList as any
    if (streak) planStreak.value = streak
  } else if (tab === 'plan') {
    await planRef.value?.refreshAll?.()
  } else if (tab === 'service') {
    await loadServiceRecords()
  } else if (tab === 'home') {
    await dashboardRef.value?.refresh()
  }
  // schedule：课程已在上方刷新；study / ai 无额外数据源
}

// 下拉刷新：主页用根容器、子页用 .content-row 各自的滚动位置判定；
// 两端共用同一套手势逻辑与吉祥物指示器（与教师端首页 / 消息页一致）
const pull = usePullRefresh(refreshAll, { enabled: () => isMobile.value && activeTab.value === 'home' })
const subPull = usePullRefresh(refreshAll, { enabled: () => isMobile.value && activeTab.value !== 'home' })

/** 页签切换时补拉该页签的数据（每个页签只请求一次） */
watch(activeTab, (tab) => {
  void ensureTabData(tab)
})

/** 由当前课程集推导周次基准（缓存路径与网络路径都要算，否则 Hero 会先按第 1 周过滤而闪空态） */
function computeWeekBase() {
  const realWeek = calcCurrentRealWeek()
  if (courses.value.length) {
    baseWeek.value = Math.min(...courses.value.map(c => c.week_start))
    weekOffset.value = realWeek - baseWeek.value
  } else {
    baseWeek.value = 1
    weekOffset.value = realWeek - 1
  }
}

/** 课程表页签：只需要课程数据 */
async function loadScheduleData() {
  if (scheduleReady.value) return
  // 命中缓存先立即渲染（含空数组：上轮确实无课就直接显示空态），首帧即真实内容、不闪骨架，
  // 避免「骨架 → 内容」的高度跳变叠加在页面切换动画上（表现为下方卡片被推动的抽搐）
  if (studentDataCache.courses) {
    allCourses.value = studentDataCache.courses
    computeWeekBase()
    scheduleReady.value = true
  }
  // 请求失败时返回 null（不清空缓存、不把失败结果当成「确实无课」缓存下来）
  const all = (await fetchCourses().catch(() => null)) as Course[] | null
  if (all) {
    studentDataCache.courses = all
    allCourses.value = all
  }
  computeWeekBase()
  scheduleReady.value = true
}

/** 成绩分析页签：成绩 + 考试 + 成绩分析指标；进入后才发起 AI 学情分析 */
async function loadGradesData() {
  if (gradesReady.value) return
  const [gradeList, examList] = await Promise.all([
    getGrades().catch(() => [] as any),
    getExams().catch(() => [] as any),
    loadGradeAnalysis(),
    loadAcademicWarnings(),
    loadCreditAudit(),
    loadGoals(),
  ])
  grades.value = gradeList as Grade[]
  exams.value = examList as Exam[]
  void loadCourseProgress(semesterKey.value)
  if (semesters.value.length) selectedSem.value = semesters.value[0]
  for (const sem of semesters.value) {
    if (goalInputs.value[sem] == null) goalInputs.value[sem] = goals.value[sem] ?? 3.5
  }
  gradesReady.value = true
  // 流式 AI 分析只在这里触发（不再一进页面就打一次 LLM），不阻塞页签渲染
  if (grades.value.length) startAiAnalysis()
}

/** 成长轨迹页签：成长画像 + 成长记录 + 项目 + 计划打卡（热力图点亮依据） */
async function loadGrowthData() {
  if (growthLoaded.value) return
  const [p, recordList, projectList, streak] = await Promise.all([
    getGrowthProfile().catch(() => null),
    getGrowthRecords().catch(() => [] as any),
    getProjects().catch(() => [] as any),
    getStreak().catch(() => null),
  ])
  if (p) profile.value = p
  if (streak) planStreak.value = streak
  growthRecords.value = recordList as any
  projects.value = projectList as any
  loaded.value = true
  growthLoaded.value = true
}

/** 页签数据单飞（single-flight）：按需加载与后台预取并发时复用同一次请求，避免重复打接口。
    各加载器自带幂等守卫（scheduleReady / gradesReady / growthLoaded）且内部已吞错（总会 resolve），
    失败也不会悬挂后续调用 */
const tabLoadPromises: Partial<Record<'schedule' | 'grades' | 'growth', Promise<void>>> = {}
function ensureTabData(tab: string): Promise<void> {
  if (tab === 'schedule') return (tabLoadPromises.schedule ??= loadScheduleData())
  if (tab === 'grades') return (tabLoadPromises.grades ??= loadGradesData())
  if (tab === 'growth') return (tabLoadPromises.growth ??= loadGrowthData())
  if (tab === 'service') return loadServiceRecords()
  return Promise.resolve()
}

// ===== 子页内容后台预取 =====
// 课程数据已在 onMounted 随首屏立即加载（驾驶舱 Hero 依赖）；此处只错峰预取其余子页：
// 1.6s 成绩数据：loadGradesData 在数据就绪后自动触发 AI 学情分析（LLM 流式生成），
// 提前开始意味着用户进入成绩分析时内容已就绪或接近完成；同刻并行拉成长档案数据。
// 用户若抢在预取前点入子页，按需加载照常生效且与预取单飞复用，不会重复请求；
// 卸载时清理定时器，已在途的 AI 流会写入 useAiAnalysis 的模块级缓存，下次进入秒开。
const prefetchTimers: number[] = []
function scheduleSubPagePrefetch() {
  prefetchTimers.push(window.setTimeout(() => {
    void ensureTabData('grades')
    void ensureTabData('growth')
  }, 1600))
}
onUnmounted(() => {
  prefetchTimers.forEach(t => window.clearTimeout(t))
  prefetchTimers.length = 0
})

watch(semesters, (list) => {
  if (list.length && !list.includes(selectedSem.value)) { selectedSem.value = list[0] }
  for (const sem of list) { if (goalInputs.value[sem] == null) { goalInputs.value[sem] = goals.value[sem] ?? 3.5 } }
})

watch(() => route.query.tab, (val) => {
  if (val && typeof val === 'string') {
    const t = val as string
    if ((tabKeys as readonly string[]).includes(t)) openSubPage(t)
    else if (t === 'home' && isMobile.value) backToHome()
  }
})
</script>

<style scoped>
.schedule-page {
  height: 100%; width: 100%; padding: 12px 16px 0; display: flex; flex-direction: column; box-sizing: border-box;
  overflow-y: auto; overflow-x: hidden; scrollbar-width: none; -ms-overflow-style: none;
  /* 整屏推入/推出过渡：离场元素转绝对定位后的对齐基准（随移动端媒体查询同步覆盖） */
  position: relative; --sp-pad-t: 12px; --sp-pad-x: 16px;
  /* 下拉刷新接管顶部下拉手势，需屏蔽浏览器原生下拉刷新 */
  overscroll-behavior-y: contain;
}
.schedule-page::-webkit-scrollbar { display: none; }

/* AI 成长驾驶舱区块（学业中心移动端顶部） */
/* ===== 移动端：驾驶舱主页 ===== */
/* ===== 移动端：驾驶舱主页 ===== */
/* 主页同样铺不透明底：覆盖式滑入的 0.3s 内子页尚未盖满，若主页透明，
   会从子页右侧露出的缝隙里透出下层容器背景，出现闪色。
   （旧模型由 animations.css 统一给进场页铺底，统一后由调用方各自负责。） */
.dashboard-home { display: flex; flex-direction: column; gap: 12px; padding-bottom: 24px; background: var(--dt-bg, #f5f6f7); }

/* ===== 主页固定 Head（v4.2）===== 白底 + 永久发丝线，与浅灰页面底形成区分：
   Head 是唯一常驻的白色横条，滚动内容从它下面穿过（48px 以上被裁掉），边界始终清晰 */
.home-bar {
  position: fixed; top: 0; left: 0; right: 0; z-index: 100;
  /* 顶部安全区：白底铺进状态栏，标题让到状态栏/挖孔下方 */
  display: flex; align-items: center;
  height: calc(var(--sat, 0px) + var(--m-head-h, 48px));
  padding: var(--sat, 0px) 12px 0; box-sizing: border-box;
  background: var(--sp-surface, #ffffff);
  border-bottom: 1px solid var(--sp-border, #e9ebee);
}

/* ===== 子页去卡片化（v4.1）=====
   与主页同一步调：白卡改为扁平分区——透明底、无阴影无圆角，
   区与区之间用发丝线分隔；内边距保留，视觉密度不变。
   成绩面板 / 成长卡片 / 服务表单统一处理；课程表本身是表格不受影响。 */
@media (max-width: 767px) {
  /* 成绩面板保留去卡片化；请假服务表单（v6）重新设计为白卡，不再扁平化 */
  .grades-view .panel {
    background: transparent !important;
    box-shadow: none !important;
    border-radius: 0 !important;
  }
}
.grades-view .panel + .panel,
.service-view .sv-card + .sv-card {
  border-top: 1px solid var(--sp-border, #e9ebee);
}

/* ===== 移动端子页设计 token（v3：「中性底 + 模块识别色」） =====
   用户明确否掉了纯黑白灰：需要有色彩，但不能再回到大面积铺色。
   规则（对标 Apple Health「白卡片 + 少量强调色指路」）：
   - 底色、卡片、文字仍是中性灰白，不做彩底；
   - 每个子页只认领**一个**低饱和识别色，仅用于：小图标、圆点、
     迷你图表的填充、进度条、当前项指示 —— 不得用于卡片背景或整块区域；
   - 状态色只有两个：需要关注（赭红）/ 已达成（墨绿）。
   三页识别色：课程表=赭橙（时间/安排）→ 成绩=青绿（结果）→ 成长=靛蓝（长期） */
.schedule-page {
  --sp-bg: #f5f6f7;
  --sp-surface: #ffffff;
  --sp-surface-muted: #fafbfc;
  --sp-ink: #14171a;
  --sp-ink-2: #5b6470;
  --sp-ink-3: #6b737c;
  /* --sp-ink-quiet 仅用于装饰性元素（箭头图标、分隔线、图表网格），**不得承载文字**：
     它在白卡上的对比度只有 2.24:1，达不到 WCAG 2.2 AA 的 4.5:1。
     原来这一档被用作 11px 的辅助说明文字，已统一改到 --sp-ink-3（4.81:1）。 */
  --sp-ink-quiet: #a8aeb6;
  --sp-border: #e9ebee;
  --sp-border-strong: #dcdfe4;
  --sp-warning: #c2410c;
  --sp-warning-soft: #fdf4ee;
  --sp-ok: #15803d;
  --sp-ok-soft: #eef7f1;
  --sp-radius-lg: 14px;
  --sp-radius-md: 11px;
  --sp-radius-sm: 8px;
  --sp-shadow-card: 0 1px 2px rgba(20, 23, 26, 0.035);
}
/* 每页一个识别色：--sp-accent / --sp-accent-soft / --sp-accent-ink */
.schedule-view { --sp-accent: #b45309; --sp-accent-soft: #fdf3e4; --sp-accent-ink: #8a3f07; }
/* 课程表的「今天」列底色跟随识别色，而不是原来的青色 #E5F8FC —
   那是 v1 蓝绿配色的残留，和赭橙识别色放在一起会显脏 */
.schedule-page { --dt-today-bg: #fdf3e4; }
.grades-view { --sp-accent: #0f7a58; --sp-accent-soft: #e8f5ef; --sp-accent-ink: #0a5b41; }
.growth-view { --sp-accent: #1a4fd6; --sp-accent-soft: #edf2fd; --sp-accent-ink: #143da3; }
/* 请假服务：石墨灰蓝（事务/服务语义，去彩色化），#3d4a57 在白底对比度 ≈ 9.4:1，AA+ */
.service-view { --sp-accent: #3d4a57; --sp-accent-soft: #f1f3f5; --sp-accent-ink: #2b3440; }

/* ===== 深色：学业中心 token 覆盖（只桌面生效，移动端由 useTheme 强制浅色） ===== */
html.dark .schedule-page {
  --sp-bg: #14171c;
  --sp-surface: #1a1d23;
  --sp-surface-muted: #20242b;
  --sp-ink: #e8eaee;
  --sp-ink-2: #b6bcc4;
  --sp-ink-3: #9aa3ad;
  --sp-ink-quiet: #5f6672;
  --sp-border: #2a2f37;
  --sp-border-strong: #343a44;
  --sp-warning: #f0a35a;
  --sp-warning-soft: rgba(194, 65, 12, .18);
  --sp-ok: #4cc79a;
  --sp-ok-soft: rgba(21, 128, 61, .18);
  --sp-shadow-card: 0 1px 2px rgba(0, 0, 0, .35);
  --dt-today-bg: #2a2419;
}
html.dark .schedule-view { --sp-accent: #f0a35a; --sp-accent-soft: rgba(180, 83, 9, .2); --sp-accent-ink: #f6c189; }
html.dark .grades-view { --sp-accent: #4cc79a; --sp-accent-soft: rgba(15, 122, 88, .2); --sp-accent-ink: #9fe0c4; }
html.dark .growth-view { --sp-accent: #7d9cff; --sp-accent-soft: rgba(26, 79, 214, .2); --sp-accent-ink: #b9c8ff; }
html.dark .service-view { --sp-accent: #9aa7b8; --sp-accent-soft: rgba(61, 74, 87, .3); --sp-accent-ink: #c6d0dc; }

/* ===== 移动端：子页通用骨架（卡片 / 卡片头 / 图表容器） =====
   旧版每块各写一套圆角+阴影+渐变标题条，这组规则把它们收敛成一套。 */
@media (max-width: 767px) {
  /* 卡片：去描边改极淡阴影（描边多了页面会「发灰、发硬」） */
  .analytics-card,
  .content-card,
  .records-section {
    background: var(--sp-surface);
    border: 0;
    border-radius: var(--sp-radius-lg);
    box-shadow: var(--sp-shadow-card);
    margin-bottom: 10px;
  }
  /* 卡片头：色条 + 标题 + 副标题，去掉淡蓝渐变底 */
  .analytics-head {
    padding: 13px 14px 11px;
    gap: 7px;
    border-bottom: 0;
    background: transparent;
  }
  .analytics-head .head-bar {
    width: 3px;
    height: 13px;
    border-radius: 2px;
    background: var(--sp-accent);
  }
  .analytics-head .head-title { font-size: 14px; font-weight: 500; color: var(--sp-ink); }
  /* 副标题在移动端不是隐藏，而是降级为一行小字 —— Keep 式的「数据 + 一句解读」靠它 */
  .analytics-head .head-sub {
    display: block;
    font-size: 11px;
    color: var(--sp-ink-3);
    font-weight: 400;
    margin-left: auto;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
    max-width: 45%;
  }
  .analytics-body { padding: 0 14px 14px; }
  .analytics-body.duo { flex-direction: column; }
  .panel { flex: none; min-width: 0; }
  .panel-divider { display: none; }
  .panel-title { display: none; }
  .chart-unit { display: none; }

  /* 子页之间用 10px 的呼吸，而不是旧的 16~20px */
  .gv-col-main, .gv-col-side { display: contents; }
  .grades-view, .growth-view { display: flex; flex-direction: column; gap: 0; padding-bottom: 12px; }

  /* ───── 成长页 v3 组件 ─────
     统一命名 gv-*（growth view），只在移动端生效；桌面端沿用上面的旧版两栏结构。
     每个组件都遵循同一条约束：白卡 + 中性文字，色彩只出现在识别色的极小面积上。 */
  .gv-card,
  .gv-hero {
    background: var(--sp-surface);
    border: 1px solid var(--sp-border);
    border-radius: 14px;
    box-shadow: 0 1px 2px rgba(20, 23, 26, .04);
    margin-bottom: 10px;
  }
  .gv-card { padding: 13px 14px 14px; }

  /* 卡片头：标题 + 右侧一句结论（结论优先于图表，这是 Keep 的做法） */
  .gv-card-head { display: flex; align-items: center; gap: 8px; margin-bottom: 10px; min-height: 18px; }
  .gv-card-title {
    font-size: 14px; font-weight: 500; color: var(--sp-ink);
    margin: 0; line-height: 1.2; flex: none;
  }
  .gv-card-meta {
    font-size: 11px; color: var(--sp-ink-3); line-height: 1.2;
    margin-left: auto; text-align: right;
    overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
  }
  .gv-text-btn {
    margin-left: auto; padding: 2px 8px; border: 0; border-radius: 6px;
    background: transparent; color: var(--sp-accent);
    font-size: 12px; cursor: pointer;
    -webkit-tap-highlight-color: transparent;
  }
  .gv-text-btn:active { background: var(--sp-accent-soft); }
  .gv-card-meta + .gv-text-btn { margin-left: 2px; }

  /* ── 状态卡 ── */
  .gv-hero { padding: 14px; }
  .gv-hero-top { display: flex; align-items: flex-start; gap: 10px; }
  .gv-score { display: flex; align-items: center; gap: 11px; flex: 1; min-width: 0; }
  .gv-gauge { position: relative; width: 60px; height: 60px; flex: none; color: var(--sp-accent); }
  .gv-gauge-svg { width: 60px; height: 60px; display: block; transform: rotate(0deg); }
  .gv-gauge-svg circle { transition: stroke-dashoffset .7s cubic-bezier(.16,1,.3,1); }
  .gv-gauge-val {
    position: absolute; inset: 0; display: flex; align-items: center; justify-content: center;
    font-size: 17px; font-weight: 500; color: var(--sp-ink);
    font-variant-numeric: tabular-nums;
  }
  .gv-hero.tone-warning .gv-gauge { color: var(--sp-warning); }
  .gv-hero.tone-ok .gv-gauge { color: var(--sp-ok); }
  .gv-score-text { min-width: 0; }
  .gv-tier { font-size: 15px; font-weight: 500; color: var(--sp-ink); line-height: 1.25; }
  .gv-advice {
    font-size: 12px; color: var(--sp-ink-2); line-height: 1.45; margin-top: 3px;
    display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden;
  }
  .gv-add {
    display: inline-flex; align-items: center; gap: 3px; flex: none;
    height: 30px; padding: 0 11px; border: 0; border-radius: 15px;
    background: var(--sp-accent-soft); color: var(--sp-accent-ink);
    font-size: 12px; font-weight: 500; cursor: pointer;
    transition: transform .18s ease, opacity .18s ease;
    -webkit-tap-highlight-color: transparent;
  }
  .gv-add:active { transform: scale(.96); opacity: .85; }

  /* 紧凑数字网格：4 列 × 2 行，总计约 96px（原来 7 个横排大字要 120px+ 且换行错乱） */
  .gv-metrics {
    display: grid; grid-template-columns: repeat(4, minmax(0, 1fr));
    gap: 1px; margin-top: 14px;
    background: var(--sp-border); border-radius: var(--sp-radius-sm); overflow: hidden;
  }
  .gv-metric {
    display: flex; flex-direction: column; align-items: center; gap: 1px;
    padding: 8px 2px 7px; background: var(--sp-surface-muted);
  }
  .gv-metric-val {
    font-size: 16px; font-weight: 500; color: var(--sp-ink); line-height: 1.15;
    font-variant-numeric: tabular-nums;
  }
  .gv-metric-label { font-size: 10px; color: var(--sp-ink-3); line-height: 1.2; }

  /* ── 坚持日历（Duolingo / GitHub 贡献图） ──
     格子改成正方形：宽度跟随列等分但上限 14px，高度由 aspect-ratio 跟随宽度，
     20 列 × 7 行 = 140 天，比原来 8 列 56 格更密、更小，也更容易看出「哪周断了」。
     注意不要去掉 max-width：桌面端列宽富余时会撑成巨墙。 */
  .gv-heat-body { display: flex; flex-direction: column; gap: 8px; }
  .gv-heat-grid { display: flex; gap: 3px; }
  .gv-heat-week { display: flex; flex-direction: column; align-items: center; gap: 3px; flex: 1 1 0; min-width: 0; }
  .gv-heat-cell {
    display: block; width: 100%; max-width: 14px; aspect-ratio: 1 / 1;
    border-radius: 3px; background: #eef0f3; flex: none;
  }
  .gv-heat-cell.lv-0 { background: #eef0f3; }
  .gv-heat-cell.lv-1 { background: color-mix(in srgb, var(--sp-accent) 32%, #ffffff); }
  .gv-heat-cell.lv-2 { background: color-mix(in srgb, var(--sp-accent) 62%, #ffffff); }
  .gv-heat-cell.lv-3 { background: var(--sp-accent); }
  /* 未来日期不渲染成灰块（否则像「一片空白」），直接留白 */
  .gv-heat-cell.lv--1 { background: transparent; box-shadow: inset 0 0 0 1px #f2f3f5; }
  .gv-heat-cell.is-today { box-shadow: 0 0 0 1.5px var(--sp-surface), 0 0 0 2.5px var(--sp-ink-quiet); }
  .gv-heat-foot { display: flex; align-items: center; gap: 8px; font-size: 11px; color: var(--sp-ink-3); }
  .gv-heat-legend { display: flex; align-items: center; gap: 3px; margin-left: auto; }
  .gv-heat-legend .gv-heat-cell { width: 9px; height: 9px; max-width: none; aspect-ratio: auto; }

  /* ── 能力画像：小雷达与五维数字并排 ──
     雷达只占 96px 宽（原来 280px 高独占一屏），数字与横条在右侧读完。 */
  .gv-dim-body { display: flex; align-items: center; gap: 12px; }
  .gv-radar { width: 96px; height: 96px; flex: none; }
  .gv-radar-chart { width: 96px; height: 96px; }
  .gv-dim-list { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 5px; }
  .gv-dim-row { display: flex; flex-direction: column; gap: 3px; }
  .gv-dim-top { display: flex; align-items: baseline; gap: 6px; }
  .gv-dim-name { font-size: 11px; color: var(--sp-ink-2); line-height: 1.2; }
  .gv-dim-val {
    margin-left: auto; font-size: 12px; font-weight: 500; color: var(--sp-ink);
    line-height: 1.2; font-variant-numeric: tabular-nums;
  }
  .gv-dim-track { height: 3px; border-radius: 2px; background: #eff1f4; overflow: hidden; }
  .gv-dim-fill { height: 100%; border-radius: 2px; background: var(--sp-accent); transition: width .5s cubic-bezier(.16,1,.3,1); }
  /* 最低项用赭红点出来 —— 但只有真的低于 80 分才警示，避免「全员红字」 */
  .gv-dim-row.is-low .gv-dim-fill { background: var(--sp-warning); }
  .gv-dim-row.is-low .gv-dim-val { color: var(--sp-warning); }
  .gv-insight {
    margin: 10px 0 0; padding-left: 9px;
    border-left: 2px solid var(--sp-border-strong);
    font-size: 11px; color: var(--sp-ink-3); line-height: 1.5;
  }

  /* ── 迷你图表：56px / 104px，配一句解读在后面 ── */
  .gv-mini { height: 56px; }
  .gv-mini-chart { width: 100%; height: 56px; }
  /* 折线比柱状多一行 x 轴标签，容器比图表高 6px，
     否则「5月」这类底行标签会被卡片 padding 边缘裁掉一半 */
  .gv-mini.is-line { height: 110px; }
  .gv-line-chart { width: 100%; height: 110px; }

  /* ── 记录 / 项目：行式列表，比卡片网格省一半高度 ── */
  .gv-record-list, .gv-project-list { display: flex; flex-direction: column; }
  .gv-record, .gv-project {
    display: flex; align-items: center; gap: 10px; width: 100%;
    padding: 9px 0; border: 0; border-bottom: 1px solid var(--sp-border);
    background: transparent; text-align: left; cursor: pointer;
    -webkit-tap-highlight-color: transparent;
  }
  .gv-record:last-child, .gv-project:last-child { border-bottom: 0; }
  .gv-record:active, .gv-project:active { background: var(--sp-surface-muted); }
  .gv-record-dot { width: 6px; height: 6px; border-radius: 50%; flex: none; }
  .gv-record-main, .gv-project-main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 2px; }
  .gv-record-title, .gv-project-name {
    font-size: 13px; font-weight: 500; color: var(--sp-ink); line-height: 1.3;
    overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
  }
  .gv-record-sub, .gv-project-sub {
    font-size: 11px; color: var(--sp-ink-3); line-height: 1.3;
    overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
  }
  .gv-record-arrow { color: var(--sp-ink-quiet); flex: none; }
  .gv-project-icon {
    width: 28px; height: 28px; border-radius: 8px; flex: none;
    display: flex; align-items: center; justify-content: center;
  }
  .gv-project-icon.team { background: var(--sp-accent-soft); color: var(--sp-accent-ink); }
  .gv-project-icon.solo { background: #f2f4f6; color: var(--sp-ink-2); }
  .gv-empty-text { margin: 2px 0 10px; font-size: 12px; color: var(--sp-ink-3); line-height: 1.5; }
  .gv-add-block {
    display: flex; align-items: center; justify-content: center; gap: 4px; width: 100%;
    height: 34px; margin-top: 10px; border: 1px dashed var(--sp-border-strong);
    border-radius: var(--sp-radius-sm); background: transparent;
    color: var(--sp-ink-2); font-size: 12px; cursor: pointer;
    -webkit-tap-highlight-color: transparent;
  }
  .gv-add-block:active { background: var(--sp-surface-muted); }

  /* ── 技能与兴趣（移动端，v3 压缩版）──
     卡片只剩已选标签一行；预设区/自定义输入已移进编辑弹窗（桌面端同样生效）。 */
  .growth-view .skills-body { display: flex; flex-direction: column; gap: 10px; padding: 0; }
  .skills-body-compact { padding: 2px 14px 12px !important; gap: 0 !important; }
  .skills-body-compact .skills-tag-list { min-height: 26px; }
  .skills-body-compact .skills-tag { padding: 3px 10px; font-size: 11px; }
  .growth-view .skills-preset-section { background: var(--sp-surface-muted); border-radius: var(--sp-radius-sm); padding: 9px 10px; }
  .growth-view .skills-preset-label { font-size: 11px; font-weight: 400; color: var(--sp-ink-3); margin-bottom: 7px; }
  .growth-view .skills-tag-skill { background: var(--sp-accent-soft); color: var(--sp-accent-ink); border-color: transparent; }
  .growth-view .skills-tag-interest { background: #f2f4f6; color: var(--sp-ink-2); border-color: transparent; }
  .growth-view .skills-preset-tag { border-color: var(--sp-border); }
  .growth-view .skills-preset-tag.active { background: var(--sp-accent); border-color: var(--sp-accent); color: #fff; }

  /* ── AI 归纳标签：只读 + 点击展开来源证据 ── */
  .tag-cloud { display: flex; flex-wrap: wrap; gap: 6px; }
  .ai-tag {
    display: inline-flex; align-items: center; gap: 4px; padding: 4px 9px;
    border: 1px solid transparent; border-radius: 999px; font-size: 11px;
    line-height: 1.2; cursor: pointer; -webkit-tap-highlight-color: transparent;
    transition: background .15s, box-shadow .15s;
  }
  .ai-tag.is-skill { background: var(--sp-accent-soft); color: var(--sp-accent-ink); }
  .ai-tag.is-interest { background: #f2f4f6; color: var(--sp-ink-2); }
  .ai-tag.active { box-shadow: inset 0 0 0 1px var(--sp-ink-quiet); }
  .ai-tag-count {
    font-size: 10px; min-width: 14px; padding: 0 4px; border-radius: 999px;
    background: rgba(255, 255, 255, .75); color: inherit; text-align: center;
  }
  .tag-evidence {
    margin-top: 10px; padding: 9px 10px; border-radius: var(--sp-radius-sm);
    background: var(--sp-surface-muted);
  }
  .tag-evidence-head { display: flex; align-items: center; gap: 8px; margin-bottom: 6px; }
  .tag-evidence-head-title { font-size: 11px; color: var(--sp-ink-2); font-weight: 500; }
  .tag-evidence-close {
    margin-left: auto; border: 0; background: transparent; padding: 0;
    font-size: 11px; color: var(--sp-ink-3); cursor: pointer;
  }
  .tag-evidence-list { display: flex; flex-direction: column; }
  .tag-evidence-item {
    display: flex; align-items: flex-start; gap: 8px; padding: 6px 0;
    border-bottom: 1px solid var(--sp-border);
  }
  .tag-evidence-item:last-child { border-bottom: 0; padding-bottom: 0; }
  .tag-evidence-item:first-child { padding-top: 0; }
  .tag-evidence-label {
    flex: none; padding: 1px 6px; border-radius: 5px; font-size: 10px; line-height: 1.5;
    background: var(--sp-surface); border: 1px solid var(--sp-border); color: var(--sp-ink-3);
  }
  .tag-evidence-main { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
  .tag-evidence-title {
    font-size: 11px; color: var(--sp-ink); line-height: 1.3;
    overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
  }
  .tag-evidence-detail { font-size: 10px; color: var(--sp-ink-3); line-height: 1.4; }
  .tag-evidence-empty { margin: 0; font-size: 10px; color: var(--sp-ink-3); line-height: 1.5; }

  /* ───── 成绩页 v3 ───── */
  /* 四张彩色图标卡 → 一张卡内的 4 列指标；色块只留在图标底上。
     选择器带上 .grades-view 提高优先级：文件后半段的旧规则用同名选择器
     写了 repeat(2,1fr)，两者优先级相同、后定义的会赢，故此处必须更高。 */
  .grades-view .grade-stats-row {
    display: grid; grid-template-columns: repeat(4, minmax(0, 1fr));
    gap: 0; margin-bottom: 10px;
    background: var(--sp-surface); border-radius: var(--sp-radius-lg);
    box-shadow: var(--sp-shadow-card); overflow: hidden;
  }
  .grades-view .grade-stat-card {
    display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 1px;
    padding: 13px 3px 12px; background: transparent; border: 0; border-radius: 0;
    box-shadow: none; position: relative; min-height: 0;
  }
  .grades-view .grade-stat-card + .grade-stat-card::before {
    content: ''; position: absolute; left: 0; top: 50%; transform: translateY(-50%);
    width: 1px; height: 26px; background: var(--sp-border);
  }
  /* 模板结构是 .grade-stat-card > .stat-icon + .stat-info > (.stat-value + .stat-label)，
     旧规则按平铺选择器写会全部落空 —— 必须带上 .stat-info 这一层 */
  .grades-view .grade-stat-card .stat-icon { display: none; }
  .grades-view .grade-stat-card .stat-info {
    display: flex; flex-direction: column; align-items: center; gap: 1px; min-width: 0;
  }
  .grades-view .grade-stat-card .stat-value {
    font-size: 17px; font-weight: 500; color: var(--sp-ink); line-height: 1.2;
    font-variant-numeric: tabular-nums; white-space: nowrap;
  }
  .grades-view .grade-stat-card .stat-label {
    font-size: 10px; color: var(--sp-ink-3); line-height: 1.25;
    text-align: center; white-space: nowrap;
  }
  .grades-view .grade-stat-card .stat-help { display: none; }
  /* 触屏上点击不再浮起，改为轻微压暗 */
  .grades-view .grade-stat-card.stat-clickable:active { background: var(--sp-surface-muted); }
  /* 图表区：两栏并排 → 上下两块，每块 150px 高（原来各 200px） */
  .grades-view .chart { height: 118px; }

  /* 面板小标题（「学期绩点趋势」「分数段分布」）的图标默认是 Element 蓝，
     在青绿识别色的页里像一处漏色；统一到 --sp-accent，文字降到 11px / 500 字重，
     让标题不再和图表抢注意力。 */
  .grades-view .panel-title {
    display: flex; align-items: center; gap: 4px;
    margin-bottom: 2px;
    font-size: 11px; font-weight: 500; color: var(--sp-ink-3);
  }
  .grades-view .panel-title .el-icon { color: var(--sp-accent); font-size: 12px; }
  .grades-view .panel + .panel { margin-top: 0; }
  /* 移动端隐藏了 .panel-divider（竖分割线），两张图之间就只剩 0 间距，
     看起来像同一张图的两个区块。间距给到父容器的 gap 上更稳 ——
     因为 .panel 是 flex 子项，margin 在 flex 列布局里会被忽略。 */
  .grades-view .analytics-body.duo { gap: 14px; }
  .grades-view .analytics-card + .analytics-card { margin-top: 0; }
  /* 学期选择行 */
  .grades-view .sem-selector { gap: 9px; }
  .grades-view .sem-stats-inline { gap: 7px; }
  /* 成绩网格：更紧凑的行高 */
  .grade-card { border-radius: var(--sp-radius-sm); }
  .gc-name { font-size: 12px; }
}

/* ===== 移动端子页面：固定顶栏（Head） =====
   设计参考：Apple Health 分类详情页的导航栏（返回箭头 + 居中标题 + 极细分割线）
   + Keep 9.0 二级页（标题下带一行弱副标题）。
   硬约束：高度恒为 48px，三页一致；吸顶后**纹丝不动**，内容不得从它上下漏出来。

   三次修正的过程留在这里，避免以后又改回去：
   1) 旧版是 38px 圆角卡片、position: static，滚 600px 后 top 变成 -592，整条消失；
   2) 改成 sticky 后位置对了，但**父容器 .content-row 有 padding-top: 8px**，
      sticky 贴的是 padding 内边界，于是顶栏上方永远留一条 8px 缝，
      滚过去的卡片圆角从缝里露出来 —— 视觉上就是「顶栏悬空、没固定住」；
   3) 去掉父容器 padding 后仍有问题：sticky 只是「参与流的固定」，
      内容是从它**背后**滑过的，于是图表的「5月 / 6月」轴标签会贴着顶栏下沿露出来，
      像被裁了一半挂在标题底下。根因是滚动层只会裁到自己的边界，
      不会在顶栏底部多裁 48px。
   最终方案：**脱离滚动流**。顶栏改 position: fixed 钉在视口顶部，
   滚动内容用 padding-top 让出 48px，内容就永远滑不到它下面。
   底色改为实底（半透明会让内容从标题后透出来）。 */
.subpage-bar {
  position: fixed;
  top: 0;
  left: 0;
  right: 0;
  /* z-index 必须高于兄弟内容：父容器 .content-row 是 z-index:1500 的堆叠上下文，
     子元素的 z-index 只在**这个上下文内部**比较。
     写 20 时它低于同一上下文里创建了层叠的子页根节点（.growth-view 等有背景），
     结果滚动内容直接绘制到顶栏之上 —— 标题和下面的轴标签叠在一行，就是这个问题。
     抬到 100 后仍远低于 popup 基准（2000+），学期选择等弹层照常浮在上面。 */
  z-index: 100;
  display: flex;
  align-items: center;
  /* 顶部安全区：白底铺进状态栏，返回键/标题让到状态栏下方 */
  height: calc(var(--sat, 0px) + var(--m-head-h, 48px));
  padding: var(--sat, 0px) 12px 0;
  margin: 0;
  box-sizing: border-box;
  background: var(--sp-surface, #ffffff);
  border-bottom: 1px solid var(--sp-border, #e9ebee);
}
/* 滚动内容从顶栏下沿「切」过去时，48px 柱状的边界不够明确，
   加一层极淡的投影把顶栏与内容分开（固定头部有浮起感才不会读成同一块） */
.subpage-bar::after {
  content: '';
  position: absolute;
  left: 0; right: 0; top: calc(100% + 4px);
  height: 5px;
  pointer-events: none;
  opacity: 0;
  background: linear-gradient(to bottom, rgba(20, 23, 26, 0.055), transparent);
  transition: opacity 0.2s ease;
}
.subpage-bar.is-scrolled::after { opacity: 1; }
.sp-side { display: flex; align-items: center; width: 48px; flex: none; }
/* 左槽不加 padding：40px 的返回按钮本身已含 20px 图标 + 四周留白，
   再叠 padding 会让内容右移，中槽标题随之偏左（实测 -4px）。
   两槽等宽 48px，标题才在父容器里几何居中。 */
.sp-left { justify-content: flex-start; }
.sp-back {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 40px;
  height: 40px;
  padding: 0;
  border: 0;
  border-radius: 12px;
  background: transparent;
  color: var(--sp-ink, #14171a);
  cursor: pointer;
  transition: background 0.18s ease, transform 0.18s ease;
  -webkit-tap-highlight-color: transparent;
}
.sp-back:active { background: rgba(20, 23, 26, 0.06); transform: scale(0.94); }
.sp-back:focus-visible { outline: 2px solid var(--sp-accent, #1a4fd6); outline-offset: 1px; }
.sp-title-wrap { flex: 1; min-width: 0; display: flex; align-items: center; justify-content: center; gap: 7px; }
.sp-title { font-size: 16px; font-weight: 500; color: var(--sp-ink, #14171a); line-height: 1.15; letter-spacing: 0.01em; white-space: nowrap; }

/* ===== 页签切换动画 ===== */
.tab-fade-enter-active { transition: opacity .32s cubic-bezier(.16,1,.3,1), transform .32s cubic-bezier(.16,1,.3,1); }
.tab-fade-leave-active { transition: opacity .2s ease, transform .2s ease; }
.tab-fade-enter-from { opacity: 0; transform: translateY(14px) scale(.995); }
.tab-fade-leave-to { opacity: 0; transform: translateY(-8px) scale(.995); }

/* ===== 驾驶舱主页 ↔ 学业子页面（我的学业三个入口）：覆盖式滑入/滑出 =====
   动画实现已提取到 styles/animations.css 的 .subpage（全站唯一实现），本页无需再
   声明任何动画参数 —— 旧版的 --push-inset-t/--push-inset-x 是「传送带式」用来给
   离场页做内缩对齐的（离场页相对含 padding 的滚动容器 padding box 定位），
   新模型离场页用 inset:0 脱离文档流，不再需要这组变量，故一并移除。 */

/* ===== 右侧垂直标签栏 ===== */
.page-tabs { display: flex; flex-direction: column; gap: 6px; background: var(--bg-card); border-radius: 14px; border: 1px solid var(--border-color); box-shadow: var(--shadow-sm); padding: 8px; width: 96px; flex-shrink: 0; align-self: flex-start; position: sticky; top: 12px; }
.page-tab { position: relative; display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 6px; padding: 14px 6px; border-radius: 10px; font-size: 12px; font-weight: 500; color: var(--text-secondary); cursor: pointer; transition: all 0.2s ease; letter-spacing: 0.5px; }
.page-tab .el-icon { font-size: 20px; transition: transform 0.2s ease; }
.page-tab:hover { background: var(--hover-bg, rgba(64,158,255,.06)); color: var(--accent-blue, #409eff); }
.page-tab:hover .el-icon { transform: translateY(-1px); }
.page-tab.active { background: linear-gradient(160deg, rgba(64,158,255,.16), rgba(64,158,255,.05)); color: var(--accent-blue, #409eff); font-weight: 600; box-shadow: 0 2px 8px rgba(64,158,255,.18); }
.page-tab.active .el-icon { transform: scale(1.08); }

/* ===== 两栏布局 ===== */
/* 覆盖式滑入时进场的是本容器，必须铺不透明底盖住下面的主页 ——
   （旧版由 animations.css 的 .push-enter-active 统一铺 #f5f6f7，统一到 .subpage 后
   该职责回到调用方，见 animations.css 注释「滑动的元素必须不透明」）。
   桌面端不参与过渡，此背景同样无害。 */
.content-row { display: flex; gap: 16px; flex: 1; min-height: 0; background: var(--dt-bg, #f5f6f7); }
.content-main { flex: 1; min-width: 0; max-width: var(--stu-content-max, 1440px); width: 100%; margin: 0 auto; display: flex; flex-direction: column; }

/* ===== 通用卡片 ===== */
.content-card { background: var(--bg-card); border-radius: 12px; border: 1px solid var(--border-color); box-shadow: var(--shadow-sm); padding: 12px 16px 16px; }

/* ===== 课表工具栏 ===== */
.schedule-toolbar { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; margin-bottom: 12px; }
.schedule-toolbar-title { font-size: 16px; font-weight: 700; color: #1a1a2e; white-space: nowrap; }
/* ===== 学期选择器 ===== */
.semester-tag { font-size: 13px; font-weight: 500; margin-left: auto; }
.semester-select { width: 190px; }
.semester-select :deep(.el-select__wrapper) {
  border-radius: 8px;
  padding: 4px 12px;
  min-height: 32px;
  background: #f5f7fa;
  box-shadow: 0 0 0 1px var(--border-color, #dcdfe6) inset;
  transition: box-shadow .25s ease, background .25s ease, transform .2s ease;
}
.semester-select :deep(.el-select__wrapper:hover) {
  transform: translateY(-1px);
  background: #fff;
  box-shadow: 0 0 0 1px #c0c4cc inset, 0 3px 10px rgba(0,0,0,.06);
}
.semester-select :deep(.el-select__wrapper.is-focused) {
  background: #fff;
  box-shadow: 0 0 0 1.5px var(--accent-blue, #409eff) inset, 0 3px 10px rgba(64,158,255,.12);
}
.semester-select :deep(.el-select__placeholder) { font-weight: 600; color: #1a1a2e; }
.semester-select :deep(.el-select__caret) { color: #909399; transition: transform .3s cubic-bezier(.16,1,.3,1); }
.semester-select :deep(.el-select__caret.is-reverse) { transform: rotate(180deg); }
/* 移动端成绩页：学期选择器改「平铺一行 + 右侧细箭头」，
   不再是一个内嵌灰底胶囊（放进白卡里像输入框，且和下方的指标胶囊重复了「块」的语义）。
   对照 Apple Health 的分类切换行：无边框、无底色，只靠一条底部细线分隔。 */
.grades-view .sem-selector .semester-select :deep(.el-select__wrapper) {
  min-height: 26px;
  padding: 0 2px;
  background: transparent;
  box-shadow: none;
  border-radius: 0;
  font-size: 15px;
}
.grades-view .sem-selector .semester-select :deep(.el-select__wrapper:hover) {
  transform: none;
  background: transparent;
  box-shadow: none;
}
/* 键盘可达的焦点环不能删，这里改为描在行内文字下方的下划线 */
.grades-view .sem-selector .semester-select :deep(.el-select__wrapper.is-focused) {
  background: transparent;
  box-shadow: 0 1px 0 0 var(--sp-accent) inset;
}
.grades-view .sem-selector .semester-select :deep(.el-select__placeholder) {
  font-weight: 500;
  font-size: 15px;
  color: var(--sp-ink);
}
.grades-view .sem-selector .semester-select :deep(.el-select__caret) { color: var(--sp-ink-3); }
/* 门数/均分/均绩/学分：原为四个蓝色胶囊，改成一行极简标签，
   数值用深墨色 + 等宽数字，标签用 10px 灰字，读起来接近一句注释而不是四个按钮。 */
.grades-view .sem-stats-inline { gap: 0; }
.grades-view .sem-stats-inline > span {
  padding: 0;
  background: transparent;
  border-radius: 0;
  font-size: 10px;
  line-height: 16px;
  color: var(--sp-ink-3);
}
.grades-view .sem-stats-inline > span + span::before {
  content: '·';
  margin: 0 6px;
  color: var(--sp-border-strong);
}
.grades-view .sem-stats-inline b {
  margin-right: 2px;
  font-size: 12px;
  font-weight: 500;
  color: var(--sp-ink);
  font-variant-numeric: tabular-nums;
}
/* 当天列高亮 */
.schedule-table thead th.th-today { font-weight: 700; background: var(--dt-today-bg, #E5F8FC); }
.schedule-table .td-today { background: rgba(0,0,0,.025); }
.course-today { box-shadow: inset 0 0 0 1.5px rgba(180, 83, 9, .30); }
.week-nav { display: flex; align-items: center; gap: 6px; }
.week-nav-btn { width: 30px; height: 30px; border-radius: 8px; border: 1px solid var(--border-color); background: var(--bg-card); cursor: pointer; font-size: 16px; display: flex; align-items: center; justify-content: center; transition: all 0.2s; }
.week-nav-btn:hover { background: var(--accent-blue, #409eff); color: #fff; border-color: var(--accent-blue, #409eff); }
.week-label { font-size: 14px; font-weight: 600; color: #1a1a2e; min-width: 50px; text-align: center; }

/* ===== 课表表格 ===== */
.schedule-table { width: 100%; table-layout: fixed; border-collapse: collapse; }
.holiday-box { padding: 80px 20px; text-align: center; }
.holiday-box .holiday-icon { font-size: 56px; margin-bottom: 12px; }
.holiday-box .holiday-title { font-size: 20px; font-weight: 600; color: #303133; margin-bottom: 8px; }
.holiday-box .holiday-sub { font-size: 14px; color: #c0c4cc; }
.schedule-table th, .schedule-table td { border: 1px solid #ebeef5; text-align: center; vertical-align: middle; padding: 0; }
.schedule-table td { height: 60px; }
/* 课程格四周留白（原先是内联 padding：内联优先级高于媒体查询，移动端改不动它） */
.schedule-table td.cell-filled { padding: 4px; }
/* 节次列固定 76px（与表头内联宽度口径统一），星期列均分剩余宽度：
   周末无课时只渲染周一~周五，宽度自动分给这几列，不会留下空白 */
.schedule-table thead th:first-child, .schedule-table .period-cell { width: 76px; min-width: 76px; }
.schedule-table thead th { background: #f5f7fa; font-size: 14px; font-weight: 600; padding: 12px 8px; color: #303133; position: sticky; top: -12px; z-index: 2; }
.schedule-table .period-cell { background: #fafafa; padding: 12px 8px; font-size: 13px; }
.schedule-table .period-cell .period-name { font-weight: 700; font-size: 13px; color: #303133; }
.schedule-table .period-cell .period-time { font-size: 11px; color: #c0c4cc; margin-top: 2px; }
.schedule-course { height: 100%; box-sizing: border-box; border-radius: 6px; padding: 8px; margin: 0; border-left: 3px solid; text-align: left; display: flex; flex-direction: column; justify-content: center; }
.schedule-course .course-name,
  .schedule-course .course-teacher,
  .schedule-course .course-loc { max-width: 100%; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.schedule-course .course-name { font-weight: 600; font-size: 13px; margin-bottom: 2px; }
  .schedule-course .course-teacher,
  .schedule-course .course-loc { font-size: 11px; color: #909399; line-height: 1.4; }

/* ===== 课程悬浮详情 ===== */
.course-tip-layer { position: fixed; inset: 0; z-index: 2999; pointer-events: none; }
.course-tip { position: absolute; z-index: 3000; width: 220px; padding: 12px 14px; border-radius: 10px; border: 1px solid var(--border-color); border-left: 4px solid; box-shadow: 0 8px 24px rgba(0,0,0,.14); font-size: 13px; color: #303133; line-height: 1.6; text-align: left; overflow: hidden; transform-origin: left center; pointer-events: auto; }
.course-tip .ct-name { font-weight: 700; font-size: 14px; margin-bottom: 6px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.course-tip .ct-detail { display: flex; gap: 6px; margin: 2px 0; overflow: hidden; }
.course-tip .ct-detail > :last-child { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.course-tip .ct-label { flex-shrink: 0; color: #909399; }

.course-tip-enter-active, .course-tip-leave-active { transition: opacity .18s ease, transform .18s cubic-bezier(.4,0,.2,1); }
.course-tip-enter-from, .course-tip-leave-to { opacity: 0; transform: translateY(6px) scale(.96); }

/* ===== AI 分析结果 Markdown 样式 ===== */
.ai-result-card :deep(.md-h2),
.ai-result-content :deep(.md-h2) { font-size: 18px; font-weight: 700; color: #1a1a2e; margin: 16px 0 10px; padding-left: 10px; border-left: 4px solid #409eff; }
.ai-result-card :deep(.md-h3),
.ai-result-content :deep(.md-h3) { font-size: 16px; font-weight: 700; color: #1a1a2e; margin: 14px 0 8px; }
.ai-result-card :deep(.md-h4),
.ai-result-content :deep(.md-h4) { font-size: 15px; font-weight: 700; color: #1a1a2e; margin: 14px 0 8px; }
/* 成绩页右栏：考试 + AI 分析 */
.grades-side-col { display: flex; flex-direction: column; gap: 16px; min-width: 0; }
.side-exam-card { margin-bottom: 0 !important; }
.side-ai-card { flex: 1; min-height: 0; display: flex; flex-direction: column; }
.side-ai-card .ai-result-card { max-height: 340px; overflow-y: auto; scrollbar-width: thin; }
.side-ai-card .ai-result-card::-webkit-scrollbar { width: 4px; }
.side-ai-card .ai-result-card::-webkit-scrollbar-thumb { background: #d0d5dd; border-radius: 4px; }
.ai-side-body { padding: 14px 16px 16px !important; flex: 1; min-height: 0; display: flex; flex-direction: column; }
.ai-side-body .ai-placeholder { flex: 1; height: auto; }
.exam-list { display: flex; flex-direction: column; gap: 8px; padding-top: 14px !important; }
.ai-result-card :deep(.md-code-block code),
.ai-result-content :deep(.md-code-block code) { font-family: 'Consolas', 'Menlo', monospace; font-size: 13px; color: #333; }
.ai-result-card :deep(.md-inline-code),
.ai-result-content :deep(.md-inline-code) { background: #f0f2f5; border-radius: 4px; padding: 1px 6px; font-family: 'Consolas', 'Menlo', monospace; font-size: 13px; color: #c7254e; }
.ai-result-card :deep(.md-quote),
.ai-result-content :deep(.md-quote) { margin: 8px 0; padding: 8px 14px; border-left: 3px solid #e0e0e0; background: #fafafa; color: #909399; }
.ai-result-card :deep(.md-table),
.ai-result-content :deep(.md-table) { border-collapse: collapse; margin: 10px 0; width: 100%; }
.ai-result-card :deep(.md-table th),
.ai-result-card :deep(.md-table td),
.ai-result-content :deep(.md-table th),
.ai-result-content :deep(.md-table td) { border: 1px solid #e0e0e0; padding: 6px 10px; text-align: left; }
.ai-result-card :deep(.md-table th),
.ai-result-content :deep(.md-table th) { background: #f5f7fa; font-weight: 600; }
.ai-result-card :deep(strong),
.ai-result-content :deep(strong) { color: #1a1a2e; }

/* ===== 课程过渡动画 ===== */
.slide-left-enter-active, .slide-left-leave-active { transition: all .18s cubic-bezier(.4,0,.2,1); }
.slide-left-enter-from { opacity: 0; transform: translateX(30px); }
.slide-left-leave-to { opacity: 0; transform: translateX(-30px); }
.slide-right-enter-active, .slide-right-leave-active { transition: all .18s cubic-bezier(.4,0,.2,1); }
.slide-right-enter-from { opacity: 0; transform: translateX(-30px); }
.slide-right-leave-to { opacity: 0; transform: translateX(30px); }

/* ===== 成绩分析 ===== */
.grade-stats-row { display: grid; grid-template-columns: repeat(auto-fit, minmax(160px, 1fr)); gap: 12px; margin-bottom: 16px; }
.grade-stat-card { background: var(--bg-card); border-radius: 14px; padding: 14px 16px; display: flex; align-items: center; gap: 12px; border: 1px solid var(--border-color); box-shadow: var(--shadow-md); }
.grade-stat-card .stat-icon { width: 40px; height: 40px; border-radius: 10px; display: flex; align-items: center; justify-content: center; flex-shrink: 0; }
.grade-stat-card .stat-value { font-size: 20px; font-weight: 700; color: var(--text-primary); }
.grade-stat-card .stat-label { font-size: 12px; color: var(--text-muted); margin-top: 2px; white-space: nowrap; }
.grade-stat-card .stat-help { font-size: 12px; vertical-align: -2px; color: var(--text-placeholder); }
.grade-stat-card.stat-clickable { cursor: pointer; transition: all .2s; }
.grade-stat-card.stat-clickable:hover { border-color: var(--accent-blue); box-shadow: 0 4px 14px rgba(64,158,255,.12); transform: translateY(-2px); }
.grade-stat-card.stat-clickable:hover .stat-help { color: var(--accent-blue); }
.grades-detail-row { display: grid; grid-template-columns: minmax(0, 2fr) minmax(280px, 1fr); gap: 16px; margin-bottom: 16px; align-items: stretch; }
.course-rank-scroll { display: flex; flex-direction: column; gap: 8px; max-height: 264px; overflow-y: auto; scrollbar-width: thin; }
.course-rank-scroll::-webkit-scrollbar { width: 4px; }
.course-rank-scroll::-webkit-scrollbar-thumb { background: #d0d5dd; border-radius: 4px; }
.cr-group-label { font-size: 12px; font-weight: 600; color: var(--text-secondary); margin: 4px 0 2px; }
.cr-group-label.good { color: #67c23a; }
.cr-group-label.weak { color: #f56c6c; margin-top: 12px; }
.course-rank-item { display: flex; align-items: center; gap: 10px; }
.cr-name { font-size: 13px; color: var(--text-primary); width: 110px; flex-shrink: 0; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.cr-bar { flex: 1; height: 8px; background: var(--border-light); border-radius: 4px; overflow: hidden; }
.cr-bar-inner { height: 100%; border-radius: 4px; transition: width .5s ease; }
.cr-bar-inner.good { background: linear-gradient(90deg, #67c23a, #95d475); }
.cr-bar-inner.weak { background: linear-gradient(90deg, #f56c6c, #fab6b6); }
.cr-score { font-size: 13px; font-weight: 700; width: 36px; text-align: right; flex-shrink: 0; }
.cr-score.good { color: #67c23a; }
.cr-score.weak { color: #f56c6c; }
.cr-empty { font-size: 12px; color: var(--text-placeholder); padding: 4px 0; }
.goal-list { display: flex; flex-direction: column; gap: 10px; }
/* ===== 修读进度 / 考试安排 ===== */
.progress-sem { width: 190px; margin-left: auto; }
.stat-value-of { font-size: 13px; font-style: normal; color: var(--text-secondary, #6b7280); font-weight: 500; }
.mobile-credit-card { background: #fff; border-radius: 14px; padding: 14px 16px; margin: 6px 0 12px; box-shadow: 0 1px 2px rgba(17, 19, 24, .04); }
.mcc-head { display: flex; align-items: baseline; justify-content: space-between; gap: 10px; }
.mcc-head b { font-size: 13.5px; color: #111318; }
.mcc-head span { font-size: 12px; color: #6b7280; }
.mcc-bar { height: 7px; border-radius: 999px; background: #eef0f2; overflow: hidden; margin: 9px 0 6px; }
.mcc-bar i { display: block; height: 100%; border-radius: 999px; background: #4d6bfe; }
.mobile-credit-card p { margin: 0; font-size: 11px; color: #9ca3af; }
.grad-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 16px; }
.grad-head b { font-size: 16px; color: #111318; }
.grad-head span { display: block; margin-top: 4px; font-size: 12px; color: #9ca3af; }
.grad-rate { text-align: right; flex: none; }
.grad-rate b { display: block; font-size: 24px; color: #4d6bfe; line-height: 1; }
.grad-rate span { font-size: 11px; color: #9ca3af; }
.grad-bar { height: 9px; border-radius: 999px; background: #eef0f2; overflow: hidden; margin: 14px 0 14px; }
.grad-bar i { display: block; height: 100%; border-radius: 999px; background: linear-gradient(90deg, #4d6bfe, #7c5cff); }
.grad-kpis { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 10px; margin-bottom: 18px; }
.grad-kpis > div { background: var(--bg-page, #f7f8fa); border: 1px solid var(--border-light, #eef0f2); border-radius: 10px; padding: 10px 12px; display: flex; flex-direction: column; gap: 4px; }
.grad-kpis span { font-size: 11px; color: #9ca3af; }
.grad-kpis b { font-size: 16px; color: #111318; }
.grad-types { display: flex; flex-direction: column; gap: 12px; margin-bottom: 18px; }
.grad-type-head { display: flex; align-items: baseline; justify-content: space-between; gap: 10px; margin-bottom: 6px; }
.grad-type-head b { font-size: 13px; color: #111318; }
.grad-type-head span { font-size: 11px; color: #9ca3af; }
.grad-type-bar { height: 7px; border-radius: 999px; background: #eef0f2; overflow: hidden; }
.grad-type-bar i { display: block; height: 100%; border-radius: 999px; background: #4d6bfe; }
.grad-list-title { margin: 18px 0 8px; font-size: 13px; color: #111318; }
.grad-list-title small { margin-left: 6px; font-size: 11px; font-weight: 400; color: #9ca3af; }
.grad-list { display: flex; flex-direction: column; }
.grad-row { display: flex; align-items: center; gap: 10px; padding: 9px 0; border-top: 1px solid var(--border-light, #eef0f2); font-size: 12px; }
.grad-row:first-child { border-top: 0; }
.grad-row-name { flex: 1; min-width: 0; color: #111318; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.grad-row-type { width: 56px; color: #6b7280; }
.grad-row-term { width: 110px; color: #9ca3af; }
.grad-row-credit { width: 66px; text-align: right; color: #6b7280; }
.grad-row-status { width: 64px; text-align: right; color: #9ca3af; }
.grad-row-status.is-failed { color: #dc2626; }
.grad-row-status.is-completed { color: #16a34a; }
.grad-row.is-extra { opacity: .72; }
.progress-kpis { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 10px; margin-bottom: 16px; }
.progress-kpis > div { background: var(--bg-page); border: 1px solid var(--border-light); border-radius: 12px; padding: 12px 14px; display: flex; flex-direction: column; gap: 4px; }
.progress-kpis span { font-size: 12px; color: var(--text-secondary); }
.progress-kpis b { font-size: 22px; line-height: 1; color: #1a1a2e; }
.progress-kpis b.is-graded { color: #16a34a; }
.progress-kpis b.is-ongoing { color: #409eff; }
.progress-kpis b.is-missing { color: #e6a23c; }
.progress-groups { display: flex; flex-direction: column; gap: 14px; }
.progress-group { border: 1px solid var(--border-light); border-radius: 12px; overflow: hidden; }
.progress-group-head { display: flex; align-items: baseline; gap: 10px; padding: 10px 14px; background: var(--bg-page); }
.progress-group-head b { font-size: 13px; color: #1a1a2e; }
.progress-group-head small { font-size: 12px; color: var(--text-secondary); }
.progress-group-head em { margin-left: auto; font-style: normal; font-size: 12px; color: var(--text-secondary); }
.progress-row { display: flex; align-items: center; gap: 10px; padding: 10px 14px; border-top: 1px solid var(--border-light); }
.progress-name { flex: 1; min-width: 0; font-size: 13.5px; color: var(--text-primary); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.progress-credit { font-size: 12px; color: var(--text-secondary); white-space: nowrap; }
.progress-score { font-size: 13px; color: var(--text-primary); white-space: nowrap; }
.progress-score i { font-style: normal; color: var(--text-secondary); font-size: 12px; }
.exam-body { display: flex; flex-direction: column; gap: 18px; }
.exam-section-head { font-size: 13px; font-weight: 700; color: #1a1a2e; margin-bottom: 8px; }
.exam-row { display: flex; align-items: center; gap: 12px; padding: 10px 0; border-top: 1px solid var(--border-light); }
.exam-row:first-of-type { border-top: 0; }
.exam-date { width: 52px; flex-shrink: 0; display: flex; flex-direction: column; align-items: center; }
.exam-date b { font-size: 13px; color: #1a1a2e; }
.exam-date small { font-size: 11px; color: var(--text-secondary); }
.exam-main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 2px; }
.exam-main b { font-size: 13.5px; color: var(--text-primary); }
.exam-main small { font-size: 12px; color: var(--text-secondary); }
.exam-countdown { font-size: 12px; color: #409eff; white-space: nowrap; }
.exam-countdown.is-past { color: var(--text-placeholder); }
.exam-row.is-past { opacity: .68; }
.goal-item { background: var(--bg-page); border-radius: 12px; padding: 14px 18px; border: 1px solid var(--border-light); transition: transform .15s; }
.goal-item:hover { transform: translateY(-1px); }
.goal-item.is-current { border-left: 4px solid #67c23a; }
.goal-item-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 10px; }
.goal-sem-name { font-size: 14px; font-weight: 700; color: #1a1a2e; }
.goal-item-body { display: flex; justify-content: space-between; align-items: center; flex-wrap: wrap; gap: 8px; }
.goal-item-left { display: flex; align-items: center; gap: 10px; }
.goal-item-right { display: flex; align-items: center; gap: 12px; font-size: 13px; color: #666; }
/* 移动端专属：右下角绵小城（桌面隐藏） */
.grades-mascot { display: none; }
/* ===== 学期成绩明细：学期选择行（选择器 + 统计胶囊 + 查询链接） ===== */
.sem-selector { display: flex; align-items: center; flex-wrap: wrap; gap: 12px; margin-bottom: 14px; }
/* 宽度必须写死：el-select 默认 width:100% 会撑满整行，而 width:auto 在 flex 里会塌缩
   （内部 .el-select__selection 是 flex:1/min-width:0/overflow:hidden，按内容测量时为 0，
   整条只剩尾部箭头）。240px 足够容纳「2025-2026学年 第一学期」不被省略号截断 */
.sem-selector .semester-tag.semester-select { width: 240px; min-width: 0; margin-left: 0; flex: 0 0 auto; }
/* 门数/均分/均绩/学分：胶囊分组，避免四个指标连成一串裸文本 */
.sem-stats-inline { display: inline-flex; align-items: center; flex-wrap: wrap; gap: 8px; }
.sem-stats-inline > span { display: inline-flex; align-items: baseline; gap: 4px; padding: 3px 10px; border-radius: 999px; background: rgba(64,158,255,.07); font-size: 12px; line-height: 18px; color: var(--text-secondary, #6b7280); white-space: nowrap; }
.sem-stats-inline b { color: #1a1a2e; font-weight: 700; }
.grade-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(160px, 1fr)); gap: 10px; margin-bottom: 20px; }
.grade-card { background: #fff; border-radius: 10px; padding: 14px 16px; border: 1px solid rgba(0,0,0,.04); box-shadow: 0 1px 6px rgba(0,0,0,.02); transition: transform .15s; border-left: 4px solid #ddd; }
.grade-card:hover { transform: translateY(-2px); }
/* 移动端（.grades-view 作用域）：科目卡的 4px 左侧色条原来是
   绿/蓝/橙/红四色并列，视觉上像四个互不相关的标签，且色相与「分数高低」没有直觉关联。
   v3 改成同一个青绿识别色的深浅梯度 —— 分数越高色条越深、越实，
   色相不跳，只在「深/浅」一个维度上承载有序信息。 */
.grades-view .grade-card { border-left-width: 3px; }
.grades-view .grade-card.level-a { border-left-color: #0f7a58; }
.grades-view .grade-card.level-b { border-left-color: #5aae8d; }
.grades-view .grade-card.level-c { border-left-color: #a8cdbd; }
.grades-view .grade-card.level-d { border-left-color: #d9e8e2; }
.grades-view .grade-card.level-f { border-left-color: #c2410c; }
.grades-view .grade-card-more {
  background: #f3f8f6; border: 1px dashed #cfe3db;
  border-left: 3px solid #0f7a58;
}
.grades-view .grade-card-more .more-text,
.grades-view .grade-card-more .more-icon { color: #0a5b41; }
.grades-view .grade-card-more .more-arrow { color: #a8cdbd; }
.grade-card-more { background: linear-gradient(135deg, #f0f5ff 0%, #e8f0fe 100%); border: 1.5px solid #d0e0f5; cursor: pointer; transition: all .25s ease; border-left: 4px solid #409eff; }
.grade-card-more:hover { background: linear-gradient(135deg, #e0ecff 0%, #d4e6ff 100%); border-color: #409eff; border-left-color: #409eff; box-shadow: 0 4px 14px rgba(64,158,255,.18); transform: translateY(-2px); }
.grade-card-more .more-text { color: #409eff; }
.grade-card-more .more-icon { color: #409eff; margin-right: 4px; }
.grade-card-more .more-arrow { color: #a0c4ff; transition: transform .2s; }
.grade-card-more:hover .more-arrow { transform: translateX(3px); color: #409eff; }
.grade-grid-all { grid-template-columns: repeat(4, minmax(160px, 1fr)) !important; max-height: 60vh; overflow-y: auto; padding: 4px; }
.gc-top { display: flex; justify-content: space-between; align-items: center; margin-bottom: 6px; }
.gc-name { font-size: 14px; font-weight: 600; color: #1a1a2e; flex: 1; min-width: 0; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.gc-score { font-size: 22px; font-weight: 700; flex-shrink: 0; margin-left: 8px; }
/* 分数数字的配色（v3）。
   旧版：≥90 绿 / ≥80 蓝 / ≥70 橙 / 不及格红 —— 四种色相混在同一张网格里，
   既与青绿识别色冲突，又让「80 分的蓝」和旁边卡片的蓝色图标读起来是同一件事。
   现在同一个色相里用「深→浅」表达高低，只有不及格保留赭红（颜色之外还有边框与分数本身）。
   移动端用 .grades-view 前缀覆盖，桌面端保持原样。 */
.level-a .gc-score { color: #67c23a; }
.level-b .gc-score { color: #409eff; }
.level-c .gc-score { color: #e6a23c; }
.level-d .gc-score { color: #f56c6c; }
.level-f .gc-score { color: #c03636; }
.grades-view .level-a .gc-score { color: #0a5b41; }
.grades-view .level-b .gc-score { color: #0f7a58; }
/* 70-79 段用中墨色而不是浅灰：浅灰在白卡上读起来像「被禁用」，
   而 78 分在现实语境里是需要被看见的分数，只是不必和 92 分抢眼。 */
.grades-view .level-c .gc-score { color: #4a5a54; }
.grades-view .level-d .gc-score { color: #7c8a84; }
.grades-view .level-f .gc-score { color: #c2410c; }
/* 即将考试卡的日期数字：原为品牌蓝，与青绿识别色冲突，改用墨色靠字重区分 */
.grades-view .ec-date { color: var(--sp-ink); font-weight: 500; font-size: 18px; }
.gc-meta { display: flex; gap: 12px; font-size: 12px; color: #999; }
.exam-card { display: flex; gap: 16px; background: var(--bg-page); border-radius: 12px; padding: 12px 16px; border: 1px solid var(--border-light); transition: transform .15s; }
.exam-card:hover { transform: translateY(-1px); }
.ec-left { text-align: center; flex-shrink: 0; width: 80px; padding: 4px 0; }
.ec-date { font-size: 20px; font-weight: 700; color: #409eff; }
.ec-time { font-size: 12px; color: #999; margin-top: 2px; }
.ec-body { flex: 1; display: flex; flex-direction: column; justify-content: center; gap: 4px; }
.ec-name { font-size: 15px; font-weight: 600; color: #1a1a2e; }
.ec-location { font-size: 13px; color: #888; display: flex; align-items: center; gap: 4px; }

/* ===== 成长轨迹 ===== */
/* .growth-view 的排布分两处定义：移动端在 max-width:767 块里纵向 flex，
   桌面端在文件末尾的非 scoped 块里排成两栏 grid。这里不能再写 display，
   否则 scoped 选择器（.growth-view[data-v]）会压过桌面端的 .growth-view。 */
.score-header { display: flex; align-items: center; justify-content: space-between; padding: 20px 28px; margin-bottom: 20px; background: var(--gradient-card); border-radius: 16px; border: 1px solid var(--border-color); }
.score-ring-group { display: flex; align-items: center; gap: 16px; flex-shrink: 0; }
.score-ring { position: relative; width: 110px; height: 110px; flex-shrink: 0; }
.score-svg { width: 110px; height: 110px; display: block; }
.score-center { position: absolute; top: 0; left: 0; width: 100%; height: 100%; display: flex; flex-direction: column; align-items: center; justify-content: center; }
.score-value { font-size: 28px; font-weight: 700; color: var(--accent-blue); line-height: 1; }
.score-label { font-size: 11px; color: var(--text-muted); margin-top: 4px; }
.score-stats { display: grid; grid-template-columns: repeat(7, max-content); gap: 20px 28px; }
.stat-item { display: flex; flex-direction: column; align-items: center; min-width: 0; }
.stat-num { font-size: 26px; font-weight: 700; color: var(--text-primary); }
.stat-label { font-size: 11px; color: var(--text-muted); margin-top: 2px; }
.score-mascot { position: relative; flex-shrink: 0; width: 96px; height: 96px; display: flex; align-items: center; justify-content: center; }
.score-mascot img { width: 100%; height: 100%; object-fit: contain; pointer-events: none; user-select: none; -webkit-user-select: none; -webkit-user-drag: none; }
.growth-two-col { display: flex; gap: 16px; }
.growth-left-col { flex: 1; min-width: 0; }
.growth-right-col { width: 360px; flex-shrink: 0; }
.analytics-card {
  background: var(--bg-card);
  border-radius: 18px;
  border: 1px solid var(--border-color);
  box-shadow: var(--shadow-md);
  margin-bottom: 16px;
  overflow: hidden;
}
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
/* 折叠开关箭头：仅移动端的「课程画像」使用，桌面端卡片恒为展开态 */
.head-toggle { display: none; }
.head-sub {
  font-size: 12px;
  color: var(--text-muted);
  line-height: 1;
  margin-left: 2px;
}
.head-save { margin-left: auto; }
/* 学期选择行右侧的轻量链接 */
.sem-link-action { display: inline-flex; align-items: center; gap: 5px; margin-left: auto; padding: 6px 12px; border-radius: 8px; font-size: 12px; font-weight: 500; color: var(--accent-blue, #409eff); background: var(--hover-bg, rgba(64,158,255,.06)); text-decoration: none; white-space: nowrap; transition: all .2s ease; flex-shrink: 0; }
.sem-link-action:hover { background: rgba(64,158,255,.12); color: #337ecc; transform: translateY(-1px); }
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
.chart-unit {
  font-size: 12px;
  color: var(--text-placeholder, #909399);
  line-height: 1;
  margin: -6px 0 8px 20px;
}
.radar-chart { height: 280px; }
.line-chart { height: 230px; }
.pie-chart { height: 230px; }
.chart { width: 100%; height: 220px; }
/* 标签删除动画 */
.tag-fade-leave-active { transition: all .25s ease; }
.tag-fade-leave-to { opacity: 0; transform: scale(.85); }
/* 空状态文字淡入 */
.empty-fade-enter-active { transition: all .3s ease; }
.empty-fade-enter-from { opacity: 0; transform: translateY(-6px); }
.section-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 16px; font-size: 15px; font-weight: 600; color: var(--text-primary); }
.section-header-title { display: flex; align-items: center; line-height: 1; }
/* 技能与兴趣（重设计）。v3 起移动端卡片压缩为「已选标签一行」，
   预设与自定义输入移入编辑弹窗；紧凑态 .skills-body-compact 的内边距
   以 3 个类的优先级压过本条（详见移动端块内注释）。 */
.skills-card .skills-body { display: flex; flex-direction: column; gap: 14px; padding: 14px 16px !important; }
.skills-card .skills-body.skills-body-compact { gap: 0 !important; padding: 2px 14px 12px !important; }
.skills-selected-title { font-size: 12px; font-weight: 600; color: var(--text-muted); margin-bottom: 8px; }
.skills-tag-list { display: flex; flex-wrap: wrap; gap: 8px; min-height: 28px; }
.skills-tag { display: inline-flex; align-items: center; gap: 4px; padding: 4px 12px; border-radius: 16px; font-size: 12px; font-weight: 500; cursor: pointer; transition: all .2s; }
.skills-tag-skill { background: #ecf5ff; color: #409eff; border: 1px solid #d9ecff; }
.skills-tag-skill:hover { background: #d9ecff; }
.skills-tag-interest { background: #f0f9eb; color: #67c23a; border: 1px solid #e1f3d8; }
.skills-tag-interest:hover { background: #e1f3d8; }
.skills-tag-close { font-size: 11px; opacity: .5; transition: opacity .15s; }
.skills-tag:hover .skills-tag-close { opacity: 1; }
.skills-empty { font-size: 12px; color: var(--text-placeholder); line-height: 28px; }
.skills-preset-group { display: flex; flex-direction: column; gap: 10px; }
.skills-preset-section { background: var(--hover-bg); border-radius: 10px; padding: 10px 12px; }
.skills-preset-label { display: flex; align-items: center; font-size: 12px; font-weight: 600; color: var(--text-primary); margin-bottom: 8px; line-height: 1; }
.skills-preset-label .el-icon { font-size: 14px; vertical-align: middle; }
.skills-preset-tags { display: flex; flex-wrap: wrap; gap: 6px; }
.skills-preset-tag { padding: 3px 10px; border-radius: 12px; font-size: 12px; color: #909399; background: #fff; border: 1px solid #e4e7ed; cursor: pointer; transition: all .15s; user-select: none; }
.skills-preset-tag:hover { color: #409eff; border-color: #b3d8ff; background: #ecf5ff; }
.skills-preset-tag.active { color: #fff; background: #409eff; border-color: #409eff; }
.skills-custom { display: flex; align-items: center; gap: 8px; }
.skills-custom :deep(.el-input__wrapper) { border-radius: 8px; box-shadow: 0 0 0 1px #dcdfe6 inset; transition: box-shadow .2s; }
.skills-custom :deep(.el-input__wrapper:hover) { box-shadow: 0 0 0 1px #c0c4cc inset; }
.skills-custom :deep(.el-input__wrapper.is-focus) { box-shadow: 0 0 0 1px #409eff inset; }
.skills-custom :deep(.el-radio-button__inner) { font-size: 12px; padding: 5px 12px; }
/* 成长记录详情弹窗 */
.record-detail-dialog .rd-header { display: flex; align-items: center; gap: 10px; margin-bottom: 14px; }
.record-detail-dialog .rd-date { font-size: 13px; color: #909399; }
.record-detail-dialog .rd-desc { font-size: 14px; color: #606266; line-height: 1.7; margin-bottom: 16px; padding: 12px 14px; background: #f5f7fa; border-radius: 8px; }
.record-detail-dialog .rd-fields { display: flex; flex-direction: column; gap: 10px; }
.record-detail-dialog .rd-field { display: flex; align-items: center; gap: 8px; }
.record-detail-dialog .rd-label { font-size: 13px; color: #909399; min-width: 64px; flex-shrink: 0; }
.record-detail-dialog .rd-value { font-size: 14px; color: #303133; font-weight: 500; }
.records-section { margin-bottom: 24px; background: var(--bg-card); border-radius: 18px; border: 1px solid var(--border-color); box-shadow: var(--shadow-md); padding: 18px 20px; }
.records-list { display: flex; flex-direction: column; gap: 8px; }
.records-scroll { max-height: 420px; overflow-y: auto; scrollbar-width: thin; }
.records-scroll::-webkit-scrollbar { width: 4px; }
.records-scroll::-webkit-scrollbar-thumb { background: #d0d5dd; border-radius: 4px; }
.record-card { display: flex; gap: 14px; padding: 14px 16px; background: var(--bg-page); border-radius: 12px; border: 1px solid var(--border-light); transition: all 0.2s; }
.record-card-clickable { cursor: pointer; }
.record-card-clickable:hover { transform: translateY(-2px); box-shadow: 0 4px 12px rgba(0,0,0,.08); border-color: rgba(64,158,255,.2); }
.record-card:hover { transform: translateY(-2px); box-shadow: 0 4px 12px rgba(0,0,0,.08); }
.record-left { display: flex; flex-direction: column; align-items: center; width: 12px; flex-shrink: 0; padding-top: 6px; }
.record-dot { width: 10px; height: 10px; border-radius: 50%; flex-shrink: 0; }
.record-body { flex: 1; min-width: 0; }
.record-top { display: flex; align-items: center; gap: 10px; margin-bottom: 4px; }
.record-date { font-size: 11px; color: var(--text-placeholder); }
.record-title { font-size: 14px; font-weight: 600; color: var(--text-primary); margin-bottom: 2px; }
.record-meta { font-size: 13px; color: var(--text-secondary); line-height: 1.5; margin-bottom: 4px; }
.record-details { display: flex; gap: 8px; flex-wrap: wrap; }
.detail-item { font-size: 12px; color: var(--text-muted); }
.projects-section { margin-bottom: 24px; background: var(--bg-card); border-radius: 18px; border: 1px solid var(--border-color); box-shadow: var(--shadow-md); padding: 18px 20px; }
.project-grid { display: grid; grid-template-columns: 1fr; gap: 14px; }
.project-card { background: var(--bg-page); border-radius: 12px; padding: 16px 18px; border: 1px solid var(--border-light); transition: all 0.2s; }
.project-card:hover { transform: translateY(-2px); box-shadow: 0 4px 12px rgba(0,0,0,.08); }
.project-top { display: flex; align-items: center; gap: 12px; margin-bottom: 10px; }
.project-icon { width: 40px; height: 40px; border-radius: 10px; display: flex; align-items: center; justify-content: center; flex-shrink: 0; }
.project-icon.team { background: rgba(64,158,255,.1); color: var(--accent-blue); }
.project-icon.solo { background: rgba(103,194,58,.1); color: var(--accent-green); }
.project-info { flex: 1; min-width: 0; }
.project-name { font-size: 14px; font-weight: 600; color: var(--text-primary); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.project-date { font-size: 11px; color: var(--text-placeholder); margin-top: 2px; }
.project-members { font-size: 12px; color: var(--text-muted); margin-bottom: 6px; }
.project-attach { margin-bottom: 8px; }
.project-actions { display: flex; gap: 4px; margin-top: 6px; padding-top: 8px; border-top: 1px solid var(--border-light); }

/* ===== AI 相关 ===== */
.ai-result-card { background: linear-gradient(135deg, #f8f9ff 0%, #f0f5ff 100%); border-radius: 12px; padding: 20px 24px; border: 1px solid rgba(64,158,255,.15); box-shadow: 0 2px 12px rgba(64,158,255,.08); max-height: 420px; overflow-y: auto; }
.ai-result-content { font-size: 14px; line-height: 1.8; color: #333; word-break: break-word; }
.ai-result-content :deep(p.md-p) { margin: 6px 0; }
.ai-result-content :deep(h1), .ai-result-content :deep(h2), .ai-result-content :deep(h3), .ai-result-content :deep(h4) { font-weight: 600; color: #1a1a2e; margin: 16px 0 8px; padding-bottom: 8px; border-bottom: 1px solid rgba(64,158,255,.1); }
.ai-result-content :deep(h1) { font-size: 20px; }
.ai-result-content :deep(h2) { font-size: 18px; }
.ai-result-content :deep(h3) { font-size: 16px; }
.ai-result-content :deep(h4) { font-size: 15px; }
.ai-result-content :deep(h1:first-child), .ai-result-content :deep(h2:first-child), .ai-result-content :deep(h3:first-child), .ai-result-content :deep(h4:first-child) { margin-top: 0; }
.ai-result-content :deep(strong) { color: #409eff; font-weight: 600; }
.ai-result-content :deep(em) { font-style: italic; color: #555; }
.ai-result-content :deep(del) { text-decoration: line-through; color: #999; }
.ai-result-content :deep(ul.md-ul), .ai-result-content :deep(ol.md-ol) { margin: 8px 0; padding-left: 24px; }
.ai-result-content :deep(li.md-li) { margin: 4px 0; color: #555; line-height: 1.7; }
.ai-result-content :deep(a.md-link) { color: #409eff; text-decoration: none; border-bottom: 1px dashed rgba(64,158,255,.4); }
.ai-result-content :deep(a.md-link:hover) { border-bottom-color: #409eff; }
.ai-result-content :deep(code.md-inline-code) { background: rgba(64,158,255,.08); color: #e6a23c; padding: 2px 6px; border-radius: 4px; font-size: 13px; font-family: 'Consolas', 'Monaco', monospace; }
.ai-result-content :deep(pre.md-code-block) { background: #1e1e2e; color: #cdd6f4; padding: 14px 18px; border-radius: 8px; overflow-x: auto; margin: 10px 0; font-size: 13px; line-height: 1.6; }
.ai-result-content :deep(pre.md-code-block code) { background: none; color: inherit; padding: 0; font-family: 'Consolas', 'Monaco', monospace; }
.ai-result-content :deep(blockquote.md-blockquote) { border-left: 4px solid #409eff; margin: 10px 0; padding: 8px 16px; background: rgba(64,158,255,.05); border-radius: 0 8px 8px 0; color: #555; }
.ai-result-content :deep(hr.md-hr) { border: none; border-top: 1px solid #e8e8e8; margin: 16px 0; }
.ai-result-content :deep(table.md-table) { width: 100%; border-collapse: collapse; margin: 10px 0; font-size: 13px; }
.ai-result-content :deep(th.md-th), .ai-result-content :deep(td.md-td) { border: 1px solid #e8e8e8; padding: 8px 12px; text-align: left; }
.ai-result-content :deep(th.md-th) { background: #f5f7fa; font-weight: 600; color: #1a1a2e; }
.ai-result-content :deep(tr.md-tr:hover) { background: rgba(64,158,255,.03); }
.ai-result-content :deep(img.md-image) { max-width: 100%; border-radius: 8px; margin: 8px 0; }
.ai-placeholder { display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 12px; padding: 40px 20px; background: #fafafa; border-radius: 12px; border: 1px dashed #e0e0e0; height: calc(100% - 60px); }
.ai-placeholder p { font-size: 14px; color: #999; margin: 0; text-align: center; }
.ai-placeholder-small { display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 8px; padding: 20px; background: #fafafa; border-radius: 12px; border: 1px dashed #e0e0e0; }
.ai-placeholder-small p { font-size: 13px; color: #999; margin: 0; }
.ai-loading-card { background: linear-gradient(135deg, #f8f9ff 0%, #f0f5ff 100%); border-radius: 12px; padding: 20px 24px; border: 1px solid rgba(64,158,255,.15); }
.ai-loading-header { display: flex; align-items: center; gap: 8px; font-size: 14px; color: #409eff; font-weight: 500; margin-bottom: 16px; }
.ai-loading-skeleton { display: flex; flex-direction: column; gap: 10px; }
.skeleton-line { height: 14px; border-radius: 7px; background: linear-gradient(90deg, #e8edf3 25%, #d5dce6 50%, #e8edf3 75%); background-size: 200% 100%; animation: shimmer 1.5s ease-in-out infinite; }
.ai-refresh-bar { display: flex; align-items: center; gap: 6px; padding: 6px 12px; margin-bottom: 10px; background: rgba(64,158,255,.06); border-radius: 8px; font-size: 12px; color: #409eff; }
.loading-box { display: flex; align-items: center; justify-content: center; gap: 8px; padding: 40px; color: #409eff; }

@keyframes shimmer { 0% { background-position: 200% 0; } 100% { background-position: -200% 0; } }

/* ===== Dialog ===== */
:deep(.el-dialog__body) { padding: 20px 24px; }
.formula-dialog { max-height: 86vh; display: flex; flex-direction: column; }
.formula-dialog :deep(.el-dialog__header) { padding: 12px 20px 8px; flex-shrink: 0; }
.formula-dialog :deep(.el-dialog__footer) { padding: 8px 20px 12px; flex-shrink: 0; }
.formula-dialog :deep(.el-dialog__body) { flex: 1; min-height: 0; max-height: 42vh; overflow-y: auto; padding: 10px 20px; scrollbar-width: thin; }
.formula-dialog :deep(.el-dialog__body::-webkit-scrollbar) { width: 6px; }
.formula-dialog :deep(.el-dialog__body::-webkit-scrollbar-thumb) { background: #d0d5dd; border-radius: 4px; }
.formula-tip { display: flex; align-items: flex-start; gap: 6px; font-size: 12px; line-height: 1.6; color: var(--text-secondary); background: rgba(64,158,255,.06); border-radius: 8px; padding: 8px 10px; margin-bottom: 10px; }
.formula-tip .el-icon { color: #409eff; margin-top: 3px; flex-shrink: 0; }
.formula-tip b { color: #1a1a2e; }
.formula-block { background: #f8f9fa; border: 1px solid #ebeef5; border-radius: 10px; padding: 10px 12px; margin-bottom: 10px; }
.formula-title { font-size: 13px; font-weight: 700; color: #1a1a2e; margin-bottom: 6px; }
.formula-line { background: #fff; border: 1px dashed #d0d7e2; border-radius: 8px; padding: 6px 10px; font-size: 12px; color: #303133; line-height: 1.6; word-break: break-all; }
.formula-sub { font-size: 12px; color: var(--text-muted); margin-top: 8px; }
.formula-sub b { color: #409eff; }
/* 计算规则弹窗：课程明细表 + 维度卡（原本夹在两个媒体块之间被误删，这里按原样补回） */
.formula-table-wrap { max-height: 150px; overflow-y: auto; scrollbar-width: thin; }
.formula-table-wrap::-webkit-scrollbar { width: 4px; }
.formula-table-wrap::-webkit-scrollbar-thumb { background: #d0d5dd; border-radius: 4px; }
.formula-table { width: 100%; border-collapse: collapse; font-size: 12px; background: #fff; }
.formula-table th, .formula-table td { border: 1px solid #ebeef5; padding: 5px 8px; text-align: left; }
.formula-table thead th { background: #f5f7fa; font-weight: 600; color: #606266; }
.formula-table .ft-name { font-weight: 600; color: #303133; max-width: 180px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.formula-table .ft-gpa { font-weight: 700; color: #409eff; }
.formula-table .ft-gpa.low { color: #f56c6c; }
.formula-dims { display: grid; grid-template-columns: 1fr 1fr; gap: 6px; }
.formula-dim { background: #fff; border: 1px solid #ebeef5; border-radius: 8px; padding: 6px 10px; }
.fd-top { display: flex; justify-content: space-between; align-items: center; margin-bottom: 4px; }
.fd-name { font-size: 12px; font-weight: 600; color: #1a1a2e; }
.fd-value { font-size: 12px; font-weight: 700; color: #409eff; }
.fd-bar { height: 6px; background: #f0f2f5; border-radius: 3px; overflow: hidden; margin-bottom: 4px; }
.fd-bar-inner { height: 100%; border-radius: 3px; transition: width .5s ease; }
.fd-formula { font-size: 11px; color: var(--text-muted); word-break: break-all; }
.all-records-scroll { max-height: 60vh; overflow-y: auto; display: flex; flex-direction: column; gap: 8px; scrollbar-width: thin; }
.all-records-scroll::-webkit-scrollbar { width: 4px; }
.all-records-scroll::-webkit-scrollbar-thumb { background: #d0d5dd; border-radius: 4px; }

/* ===== 移动端适配 =====
   原先被拆成两个 @media (max-width: 767px) 块且有 22 条完全重复的声明，
   这里合并为一块：只在该媒体块生效的规则（v-if="!isMobile" 的 .page-tabs、
   已废弃的 .semester-link / .semester-action-card 等）已删除。 */
  /* ── 请假服务子页（v3）──
     分段控制：三枚等宽按钮，选中态用识别色胶囊；表单全部收进一张白卡。
     Element 表单控件在此前的全局主题里偏桌面（32px 高、16px 字），这里统一压到移动尺寸。 */
  /* 请假服务页：内容自带 16px 左右留白（此前依赖 .content-main，去掉后文字会贴边） */
  .service-view { display: flex; flex-direction: column; gap: 10px; padding: 2px 16px 16px; }

  /* 记录区：标题与过滤胶囊之间收紧一点，空态不显得散 */
  .sv-records { margin-top: 2px; }
  .sv-segment {
    display: grid; grid-template-columns: repeat(3, 1fr); gap: 4px;
    background: #ececef; border-radius: 10px; padding: 3px;
  }
  .sv-seg-item {
    height: 34px; border: 0; border-radius: 8px; background: transparent;
    font-size: 13px; font-weight: 500; color: var(--sp-ink-2); cursor: pointer;
    transition: background .18s ease, color .18s ease, box-shadow .18s ease;
    -webkit-tap-highlight-color: transparent;
  }
  .sv-seg-item:active { transform: scale(.97); }
  .sv-seg-item.active {
    background: var(--sp-surface); color: var(--sp-accent-ink); font-weight: 600;
    box-shadow: 0 1px 3px rgba(20, 23, 26, .10);
  }
  .sv-seg-item:focus-visible { outline: 2px solid var(--sp-accent); outline-offset: 1px; }
  .sv-rec-switch { display: flex; gap: 8px; margin: 10px 0 2px; }
  .sv-rec-switch-item {
    height: 30px; padding: 0 14px; border: 1px solid var(--sp-line-2, #e6e8eb); border-radius: 15px;
    background: var(--sp-surface, #fff); font-size: 12.5px; color: var(--sp-ink-2);
    cursor: pointer; -webkit-tap-highlight-color: transparent;
    transition: background .18s ease, color .18s ease, border-color .18s ease;
  }
  .sv-rec-switch-item.active {
    background: var(--sp-accent-soft); border-color: var(--sp-accent-soft); color: var(--sp-accent-ink);
    font-weight: 600;
  }
  .sv-rec-switch-item:focus-visible { outline: 2px solid var(--sp-accent); outline-offset: 1px; }
  /* ── 请假服务表单（v6 美化）──
     白卡 + 细描边 + 40px 控件 + 灰底输入：标签小一档、控件统一高度、
     聚焦态用识别色描边，主按钮 46px 通栏，整体按 8px 节奏排布。 */
  .sv-card {
    background: var(--sp-surface, #ffffff);
    border: 1px solid #eef0f3;
    border-radius: 14px;
    box-shadow: 0 1px 2px rgba(20, 23, 26, .03);
    padding: 16px 14px;
    display: flex; flex-direction: column; gap: 14px;
  }
  .sv-tip {
    display: flex; align-items: center; gap: 6px;
    padding: 9px 11px; border-radius: 9px;
    background: var(--sp-accent-soft);
    font-size: 11.5px; line-height: 1.5; color: var(--sp-accent-ink);
  }
  .sv-tip .el-icon { flex: none; }
  .sv-field { display: flex; flex-direction: column; gap: 6px; }
  .sv-row2 { display: grid; grid-template-columns: 1fr 1fr; gap: 10px; }
  .sv-label {
    font-size: 12.5px; font-weight: 500; line-height: 1.2;
    color: #4b5563; letter-spacing: .1px;
  }
  /* 必填星号：红色、贴标签右侧，不撑行高 */
  .sv-req {
    margin-left: 2px; font-style: normal;
    font-size: 12px; font-weight: 600; color: #e5484d;
  }
  .sv-hint-text { margin: 0; font-size: 11px; line-height: 1.5; color: #9aa1ab; }
  .sv-files { display: flex; flex-wrap: wrap; gap: 6px; margin-top: 2px; }
  /* Element 控件：统一 40px 高、灰底无描边，聚焦时白底 + 识别色描边 */
  .sv-card :deep(.el-input__wrapper),
  .sv-card :deep(.el-select__wrapper) {
    min-height: 40px; padding: 1px 12px;
    border-radius: 10px; background: #f6f7f9; box-shadow: none;
    transition: background .16s ease, box-shadow .16s ease;
  }
  .sv-card :deep(.el-textarea__inner) {
    border-radius: 10px; padding: 10px 12px;
    background: #f6f7f9; box-shadow: none;
    font-size: 13.5px; line-height: 1.5;
  }
  .sv-card :deep(.el-input__wrapper.is-focus),
  .sv-card :deep(.el-select__wrapper.is-focused),
  .sv-card :deep(.el-textarea__inner:focus) {
    background: #fff;
    box-shadow: 0 0 0 1.5px var(--sp-accent) inset;
  }
  .sv-card :deep(.el-input__inner) { font-size: 13.5px; }
  .sv-card :deep(.el-select__placeholder) { font-size: 13.5px; color: #9aa1ab; }
  .sv-card :deep(.el-input-number) { width: 100%; }
  .sv-card :deep(.el-input-number .el-input__inner) { text-align: left; }
  .sv-card :deep(.el-date-editor) { width: 100%; }
  .sv-submit {
    height: 46px; border: 0; border-radius: 12px;
    background: var(--sp-accent); color: #fff;
    font-size: 15px; font-weight: 600; letter-spacing: .5px;
    box-shadow: 0 6px 16px -6px rgba(61, 74, 87, .45);
    cursor: pointer;
    transition: transform .15s ease, opacity .15s ease;
    -webkit-tap-highlight-color: transparent;
  }
  .sv-submit:active { transform: scale(.985); opacity: .94; }

@media (max-width: 767px) {
  .schedule-page {
    padding: 8px 0 0;
    --sp-pad-t: 8px;
    --sp-pad-x: 0px;
    /* 标题栏高度按屏宽自适应（320px → 34px，390px → 约 36px，430px+ → 42px），
       配合顶部安全区使「状态栏 → 标题」的留白在不同机型上观感一致且更紧凑 */
    --m-head-h: clamp(34px, 9.2vw, 42px);
  }
  /* 主页：整页滚动容器给固定 Head 让出高度（Head 48 + 4 遮罩带） */
  .schedule-page:not(.has-subpage) { padding-top: calc(var(--sat, 0px) + var(--m-head-h, 48px)); }
  .dashboard-home { gap: 0; }
  .content-main { max-width: 100%; }
  .content-row { flex-direction: column; }
  /* 移动端覆盖式布局（仅在子页激活时生效，见下方 .has-subpage 条件）。
     - 显示主页时：主页留在流内撑起 .schedule-page 的滚动高度，仪表盘正常滚动；
     - 显示子页时：子页（.content-row）整屏覆盖 —— 与资讯搜索/详情子页同一形式，
       滑入/滑出时连顶部页头与底部导航一起盖住。子页脱离整页滚动容器后自成滚动区
       （overflow-y:auto），长内容（课程表/成绩列表）在子页内滚动。
     注意 fixed 规则**不能**挂在 .has-subpage 下：返回时 activeTab 先变、has-subpage
     先移除，而滑出动画还在播 —— 挂在条件下会让子页在动画第一帧从整屏跳回流内。
     该元素本身只在子页态渲染（模板 v-if），不加条件等价且动画期间保持整屏。
     主页滑出时绝对定位垫在下层（见下），被完全盖住不需要滚动，原地露出即可。
     z-index 1500：盖过底部导航(1000)，低于 Element Plus 弹层基准(2000+)，
     学期选择/日期等弹出层仍浮在子页之上。 */
  .schedule-page.has-subpage .dashboard-home {
    position: absolute;
    top: var(--sp-pad-t, 8px);
    left: var(--sp-pad-x, 12px);
    right: var(--sp-pad-x, 12px);
    z-index: 1;
  }
  /* 顶栏 fixed 后不占流内空间。滚动区必须**自己**让出 48px：
     只给内容加 padding-top 是不够的 —— 内容滚到顶时第一个像素仍在 y=0，
     紧接着「5月 / 6月」这行轴标签会穿过顶栏下沿露在标题下面（这就是「顶栏没固定住」的观感来源）。
     把 top 设成 48px 后，滚动区从顶栏下沿开始，内容被真正裁在顶栏之上。
     水平 12px 交给 .content-main，顶栏自己负责左右内边距。 */
  .content-row {
    position: fixed;
    top: calc(var(--sat, 0px) + var(--m-head-h, 48px));
    right: 0;
    bottom: 0;
    left: 0;
    z-index: 1500;
    overflow-y: auto;
    -webkit-overflow-scrolling: touch;
    padding: 0;
    box-sizing: border-box;
  }
  .content-row { overflow-x: hidden; }
  .content-row .content-main { padding: 0; }
  /* 顶部留白给到 14px：滚动时上一张卡的圆角顶边会从这个缝里划过，
     8px 时露出一条白色弧线，看着像顶栏底部有毛边。加宽后弧线落在阴影带里，不再显眼。 */
  .content-row .content-main > .schedule-view,
  .content-row .content-main > .grades-view,
  .content-row .content-main > .growth-view,
  .content-row .content-main > .service-view,
  .content-row .content-main > .plan-view-wrap { padding-top: 14px; }

  /* ── 学习计划子页（v4）：PlanView 以 embedded 模式流进本页滚动区 ── */
  .plan-view-wrap { padding-bottom: 16px; }
  .plan-view-wrap :deep(.plan-page) {
    max-width: 100%; height: auto; overflow: visible;
    background: transparent; padding: 0 0 8px;
  }

  .sv-submit:active { transform: scale(.98); opacity: .92; }
  .sv-submit:disabled { opacity: .55; cursor: default; }
  .sv-submit:focus-visible { outline: 2px solid var(--sp-accent-ink); outline-offset: 2px; }

  /* ── 教学安排工具栏 ── */
  .schedule-toolbar { flex-direction: row; flex-wrap: wrap; align-items: center; row-gap: 8px; }
  .schedule-toolbar .schedule-toolbar-title { flex: 1 0 100%; }
  /* 标题独占一行；学期选择器紧贴周次导航右侧。
     wrap 容器是否换行只看 flex-basis：basis 用小值(100px)保证通过换行判定，
     grow:1 拉伸填满剩余空间——标签已缩短，拉伸后宽度 ≈ 内容宽，无明显空白；空间不足时收缩省略 */
  .schedule-toolbar .semester-tag.semester-select { width: auto; min-width: 0; margin-left: 0; flex: 1 1 100px; }
  .schedule-toolbar .semester-tag.semester-select :deep(.el-select__selected-item) { white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  /* 「回到本周」浮到卡片右上角（标题行右侧空位），脱流不占行宽、不撑行高，周次 + 学期独占一行 */
  .schedule-toolbar .reset-week-btn { position: absolute; top: 12px; right: 16px; margin: 0; height: 24px; line-height: 24px; padding: 0 8px; }
  /* 30px 的周次按钮在触屏上太小，放大到 40px */
  .week-nav-btn { width: 40px; height: 40px; }

  /* ── 移动端课表 ──
     v7：周六周日**始终显示**（旧版无课就隐藏，用户以为课表缺列）。
     390px 下：节次列 40px + 7 天 × ~46px = 366px，正好铺满，不用横向滚动；
     周末列压一层极浅灰底，和周一~周五区分开。
     v6 起格高 76px、课名字号 11.5px，一格能容下「课名 2~4 行 + 教室」。 */
  /* v7 起 7 列常显，横向像素要省出来：卡片左右内边距 16 → 6，
     表格可宽 354px（节次 40 + 7×44.9），课名一行能放 3 个字 */
  .schedule-view .content-card { padding: 12px 6px 10px !important; }
  .schedule-view .schedule-toolbar { padding: 0 8px 0; }
  .schedule-table thead th { padding: 10px 0; font-size: 12px; font-weight: 600; }
  .schedule-table thead th.th-weekend { color: #8b929c; background: #f7f8f9; }
  .schedule-table td { height: 76px; }
  .schedule-table td.td-weekend { background: rgba(15, 23, 42, .018); }
  .schedule-table td.cell-filled { padding: 3px; }
  .schedule-table .period-cell, .schedule-table thead th:first-child { width: 40px !important; min-width: 40px; padding: 8px 1px; }
  .schedule-table .period-cell .period-name { font-size: 10px; white-space: nowrap; letter-spacing: -.3px; }
  .schedule-table .period-cell .period-time { font-size: 9px; margin-top: 1px; letter-spacing: -.2px; }
  .schedule-course { padding: 5px 2px 4px; border-left-width: 3px; border-radius: 6px; justify-content: flex-start; }
  .schedule-course .course-name { font-size: 11px; line-height: 1.22; letter-spacing: -.2px; margin-bottom: 2px; white-space: normal; word-break: break-all; display: -webkit-box; -webkit-line-clamp: 5; -webkit-box-orient: vertical; overflow: hidden; }
  .schedule-course .course-teacher { display: none; }
  .schedule-course .course-loc {
    font-size: 9px; line-height: 1.2; letter-spacing: -.2px; opacity: .78;
    white-space: nowrap; overflow: hidden; text-overflow: ellipsis;
  }

  /* ── 成绩分析 ──
     v3：四张彩色图标卡合并为一张卡内的 4 列指标（样式在文件前面的「子页通用骨架」块里）。
     这里只保留必须留在本媒体块的布局规则，避免和后定义的同名规则互相覆盖。 */
  .grades-detail-row { grid-template-columns: 1fr; }
  .grade-grid { grid-template-columns: repeat(2, 1fr); gap: 8px; }
  .grade-card { padding: 10px 12px; }
  .gc-score { font-size: 18px; }
  .sem-selector { flex-direction: column; align-items: flex-start; gap: 12px; }
  .sem-selector .semester-tag { margin-left: 0; }
  /* 选择器占满一行便于点选，统计胶囊收紧字号，查询链接回到左侧与胶囊对齐 */
  .sem-selector .semester-tag.semester-select { width: 100%; flex: 1 1 auto; min-width: 0; }
  .sem-stats-inline { flex-wrap: wrap; gap: 8px; }
  .sem-stats-inline > span { padding: 2px 9px; font-size: 11px; }
  .sem-link-action { margin-left: 0; }
  /* 成绩分析页统一纵向流式布局，便于末尾 el-empty 排序 */
  .grades-view { display: flex; flex-direction: column; }
  /* 子项禁止收缩：容器高度受视口约束，卡片又带 overflow:hidden（min-height:auto → 0），
     展开「课程画像」撑高时空间不足会把上方卡片压扁，而不是交给页面滚动。
     固定为自然高度后，多出的高度由 .schedule-page 的 overflow-y 接管 */
  .grades-view > * { flex-shrink: 0; }
  /* 一项一行四等分只针对环形图下方的统计项；.grades-detail-row 是 grid 行，不参与该 flex 分配 */
  .score-stats { display: flex; flex-wrap: wrap; gap: 16px 12px; justify-content: center; }
  .score-stats .stat-item { flex: 0 0 calc((100% - 36px) / 4); min-width: 0; }
  .score-stats .stat-num { font-size: 18px !important; }
  .stat-num { font-size: 20px; }
  .score-mascot { width: 72px; height: 72px; }
  .score-header { flex-direction: column; align-items: center; gap: 16px; padding: 16px; }
  .grades-view > .el-empty { order: 6; }
  /* AI 学情分析改由右下角绵小城入口承载，隐藏侧栏卡片（桌面端保留） */
  .side-ai-card { display: none; }
  /* 课程画像折叠（点击标题行展开/收起，箭头旋转提示状态） */
  .course-profile-card .analytics-head { cursor: pointer; -webkit-tap-highlight-color: transparent; transition: background .2s ease, border-color .3s ease; }
  .course-profile-card .analytics-head:active { background: rgba(64,158,255,.08); }
  /* 收起时抹掉标题行下边框，否则卡片底部会多出一条悬空的线 */
  .course-profile-card:not(.is-open) .analytics-head { border-bottom-color: transparent; }
  .course-profile-card .head-toggle { display: inline-flex; margin-left: auto; font-size: 15px; color: var(--text-muted, #909399); transition: transform .3s ease; }
  .course-profile-card.is-open .head-toggle { transform: rotate(180deg); }
  /* 过渡期间裁剪内容：组件只在下一帧才写 overflow，补这条避免首帧溢出一闪 */
  .course-profile-card .el-collapse-transition-enter-active,
  .course-profile-card .el-collapse-transition-leave-active { overflow: hidden; }
  .analytics-head { flex-wrap: wrap; row-gap: 6px; padding: 12px 16px; }
  .head-sub { display: none; }
  .chart { height: 200px; }
  .radar-chart { height: 240px; }
  .line-chart { height: 200px; }
  .analytics-body.duo { flex-direction: column; }
  .panel { flex: none; }
  .panel-divider { width: 100%; height: 1px; margin: 14px 12px; }
  /* 右下角绵小城（点击弹出 AI 学情分析） */
  .grades-mascot { display: block; position: fixed; right: 12px; bottom: 68px; width: 64px; height: 64px; z-index: 50; cursor: pointer; animation: mascot-bob 3s ease-in-out infinite; }
  .grades-mascot:active { transform: scale(.92); }
  .grades-mascot img { width: 100%; height: 100%; object-fit: contain; user-select: none; -webkit-user-select: none; -webkit-user-drag: none; filter: drop-shadow(0 4px 8px rgba(0,0,0,.12)); pointer-events: none; }
  @keyframes mascot-bob { 0%, 100% { transform: translateY(0); } 50% { transform: translateY(-6px); } }

  /* ── 成长轨迹 ── */
  .growth-two-col { flex-direction: column; }
  .growth-right-col { width: 100%; }
  .goal-item-body { flex-direction: column; align-items: flex-start; }
  .goal-input-wrap { flex-wrap: wrap; }
  .record-card { padding: 12px; }
  .record-title { font-size: 13px; }
}

@media (max-width: 767px) {
.semester-select-popper .el-select-dropdown__item {
  border-radius: 6px;
  margin: 2px 6px;
  transition: background .2s ease;
  font-size: 13px;
  padding: 0 10px;
  height: 30px;
  line-height: 30px;
}
.semester-select-popper .el-select-dropdown__item:hover {
  background: #f5f7fa;
}
.semester-select-popper .el-select-dropdown__item.is-selected {
  color: #409eff;
  font-weight: 600;
  background: #ecf5ff;
}
.semester-select-popper .el-popper__arrow::before {
  border: 1px solid #e4e7ed;
  background: #fff;
}

/* 移动端绵小城 AI 弹窗（挂 body 下，全局样式） */
.mascot-ai-dialog.el-dialog {
  border-radius: 16px;
}
.mascot-ai-dialog .mascot-ai-head {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 4px 4px 12px;
}
.mascot-ai-dialog .mascot-ai-head img { width: 48px; height: 48px; object-fit: contain; user-select: none; -webkit-user-drag: none; }
.mascot-ai-dialog .mascot-ai-head-text { flex: 1; min-width: 0; }
.mascot-ai-dialog .mascot-ai-title { font-size: 15px; font-weight: 700; color: #1a1a2e; }
.mascot-ai-dialog .mascot-ai-sub { font-size: 12px; color: #999; margin-top: 2px; }
.mascot-ai-dialog .mascot-ai-head .el-button { margin-left: auto; }
.mascot-ai-dialog .mascot-ai-body { max-height: 62vh; overflow-y: auto; -webkit-overflow-scrolling: touch; }

/* ===== 请假服务 v5（美团订单流，少图标） ===== */
.sv-current {
  background: var(--sp-surface, #fff); border-radius: 16px; padding: 15px 16px 13px;
  box-shadow: 0 1px 2px rgba(20,23,26,.04);
}
.svc-cap { font-size: 11.5px; color: var(--sp-ink-3, #9aa0a8); }
.svc-title { margin: 6px 0 0; font-size: 15px; color: var(--sp-ink, #14171a); }
.svc-steps { display: flex; margin-top: 14px; }
.svc-step { flex: 1; text-align: center; position: relative; }
.svc-step::before { content: ''; position: absolute; top: 10px; left: -50%; width: 100%; height: 2px; background: #e9ebee; }
.svc-step:first-child::before { display: none; }
.svc-step.done::before { background: #3d4a57; }
.svc-step.cur::before { background: linear-gradient(90deg, #3d4a57 0%, #3d4a57 50%, #e9ebee 50%, #e9ebee 100%); }
.svc-step i {
  width: 20px; height: 20px; box-sizing: border-box; border-radius: 50%; margin: 0 auto;
  display: flex; align-items: center; justify-content: center;
  font-size: 11px; color: #fff; font-style: normal; position: relative; z-index: 1;
}
.svc-step.done i { background: #3d4a57; }
.svc-step.cur i { background: #fff; border: 2px solid #3d4a57; box-shadow: 0 0 0 3px rgba(61,74,87,.12); }
.svc-step p { font-size: 10.5px; color: var(--sp-ink-3, #9aa0a8); margin: 6px 0 0; }
.svc-step.cur p { color: #3d4a57; font-weight: 600; }
.svc-hint { margin: 10px 0 0; font-size: 11px; color: var(--sp-ink-3, #9aa0a8); line-height: 16px; }
.sv-cta {
  display: block; width: 100%; padding: 12px 0; margin-top: 2px;
  border: none; border-radius: 12px; cursor: pointer;
  background: #1f2328; color: #fff;
  font-family: inherit; font-size: 14.5px; font-weight: 600;
  -webkit-tap-highlight-color: transparent;
}

/* 失物招领入口已挪到交流社区（校园资讯「交流社区」页签内的一个视图），
   服务子页底部不再挂入口，对应 .sv-entry* 样式一并删除。 */
.sv-cta:active { transform: scale(0.99); }
.svr-row {
  display: flex; align-items: center; gap: 10px;
  padding: 12px 13px;
  background: var(--sp-surface, #fff);
  border: 1px solid var(--sp-border, #e9ebee);
  border-radius: 12px;
}
.svr-row + .svr-row { margin-top: 8px; }
.svr-reject { margin: 4px 0 0; color: #d14343; font-size: 11.5px; line-height: 1.5; }
.svr-main { flex: 1; min-width: 0; }
.svr-main h5 { margin: 0; font-size: 12.5px; font-weight: 500; color: var(--sp-ink, #14171a); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.svr-main small { font-size: 10.5px; color: var(--sp-ink-3, #9aa0a8); }
.svr-st { font-size: 11px; font-weight: 600; flex: none; }
.svr-st.ing { color: #b45309; }
.svr-st.ok { color: #2f9e63; }
.svr-st.no { color: #b6bac1; }
.svr-row.is-clickable { cursor: pointer; transition: border-color .15s, background .15s; }
.svr-row.is-clickable:hover { border-color: #d8dce1; background: #fafbfc; }
.svr-actions { display: flex; align-items: center; gap: 8px; flex: none; }
.svr-cancel { border: 0; background: transparent; color: #d14343; font-size: 11px; cursor: pointer; padding: 2px 0; }
.svr-cancel:disabled { color: #b6bac1; cursor: default; }
.sv-detail { display: flex; flex-direction: column; gap: 18px; }
.sv-detail-head { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.sv-detail-head h4 { margin: 0; font-size: 16px; color: #14171a; }
.sv-detail-meta { display: flex; flex-direction: column; gap: 8px; }
.sv-detail-meta p { margin: 0; display: flex; gap: 12px; font-size: 13px; }
.sv-detail-meta span { width: 72px; color: #9aa0a8; flex: none; }
.sv-detail-meta b { font-weight: 500; color: #14171a; }
.sv-detail-block span { display: block; font-size: 12px; color: #9aa0a8; margin-bottom: 6px; }
.sv-detail-block p { margin: 0; font-size: 13px; line-height: 1.7; color: #14171a; white-space: pre-wrap; word-break: break-word; }
.sv-detail-block a { display: block; font-size: 12.5px; color: #2563eb; margin-top: 4px; word-break: break-all; }
.sv-detail-block.is-reject p { color: #d14343; }
.sv-detail-actions { display: flex; gap: 10px; padding-top: 8px; border-top: 1px solid #eef0f2; }
.sv-detail-close { border: 1px solid #e2e5e9; background: #fff; border-radius: 9px; padding: 7px 16px; font-size: 12.5px; color: #14171a; cursor: pointer; }

/* ===== 成绩分析 v5：结论 hero ===== */
.gr-hero { padding: 2px 2px 12px; }
.gr-hero-big { margin: 0; font-size: 17px; color: var(--sp-ink, #14171a); font-weight: 600; }
.gr-hero-big b { font-size: 22px; color: #0f7a58; }
.gr-hero-of { font-size: 12px; color: var(--sp-ink-3, #9aa0a8); font-weight: 400; }
.gr-hero-sub { margin: 4px 0 0; font-size: 11.5px; color: var(--sp-ink-3, #9aa0a8); }
}


@media (max-width: 767px) {
  /* ============================================================
     学习计划 v8（仅移动端）
     v5~v7 曾在这一层用几十条 :deep 覆盖把 PlanView 的桌面结构「掰」成移动布局，
     层级脆弱（改一处模板就要跟着调覆盖）。v8 起移动端由 PlanView 自己的
     .pm-* 结构渲染（v-if="isMobile"），这里只留最外层容器的最小约束。
     评测基准：Forest（今日工作量）/ Duolingo（闯关节点）/ 滴答清单（今日清单）
     ============================================================ */
  .plan-view-wrap { padding-bottom: 16px; }
}

@media (max-width: 767px) {
/* ============================================================
   成绩分析 v7（仅移动端）：白卡分组 + 信息去重
   参考：Apple Health「摘要卡」+ Strava 分段数据条 + 滴答清单紧列表
   设计约束：
   ① 一个数字只出现一次 —— hero 已含 绩点/排名/均分/学分/门数，
     原来那排四连 stat 卡（第 8 名 / 3.42 / 84.5 / 38）是纯重复，移动端整块删掉；
   ② 每个主题一张白卡（14px 圆角 + 1px 描边 + 10px 间距），不再用发丝线把
     一整条长内容切成七八段，滚动时看不清「哪里是新的一块」；
   ③ 分数段分布不再单开第二张柱状图，压成一条分段进度条：信息不丢，高度 1/4；
   ④ 学期成绩回到 2 列小卡（比一行一条的长列表更好扫读，也更像「卡片」）。
   ============================================================ */
  .grades-view { --gr-ink: #14171a; --gr-ink2: #5b6472; --gr-ink3: #9aa0a8; --gr-line: #e9ebee; gap: 10px; }

/* ── 统一卡壳 ── */
  .grades-view .analytics-card {
    background: #fff !important;
    border: 1px solid var(--gr-line) !important;
    border-radius: 14px !important;
    box-shadow: 0 1px 2px rgba(15, 23, 42, .04) !important;
    margin: 0 !important;
    padding: 0 14px !important;
  }
  .grades-view .analytics-head { padding: 13px 0 6px; }
  .grades-view .analytics-head .head-bar { display: none; }
  .grades-view .analytics-head .head-title { font-size: 14px; font-weight: 600; color: var(--gr-ink); }
  .grades-view .analytics-head .head-sub { display: none; }
  .grades-view .analytics-body { padding: 0 0 12px; gap: 0; }
  .grades-view .analytics-body.duo { flex-direction: column; gap: 8px; }
  .grades-view .panel { background: transparent !important; border: 0 !important; box-shadow: none !important; padding: 0 !important; min-height: 0 !important; }
  .grades-view .panel + .panel { margin-top: 0; }
  .grades-view .panel-divider { display: none; }
  .grades-view .panel-title { display: none; }

/* ── hero 卡：一个结论 + 三枚数字格 ── */
  .grades-view .gr-hero {
    background: #fff;
    border: 1px solid var(--gr-line);
    border-radius: 14px;
    box-shadow: 0 1px 2px rgba(15, 23, 42, .04);
    padding: 15px 14px;
    margin: 0 !important;
  }
  .grades-view .gr-hero-big { margin: 0; font-size: 13px; color: var(--gr-ink2); font-weight: 500; line-height: 1.2; }
  .grades-view .gr-hero-big b { font-size: 31px; font-weight: 700; color: #0f7a58; letter-spacing: -1px; vertical-align: -2px; }
  .grades-view .gr-hero-of { font-size: 12px; color: var(--gr-ink3); font-weight: 400; }
  .grades-view .gr-hero-sub { display: none; }
  /* v8：三枚灰格子改成 grades-1 那种行内统计（3 门 · 均分 89 · 学分 10） */
  .grades-view .gr-inline-stats {
    display: flex; flex-wrap: wrap; gap: 6px 14px;
    margin: 10px 0 0; font-size: 11.5px; color: var(--gr-ink3);
  }
  .grades-view .gr-inline-stats b { font-weight: 600; color: var(--gr-ink2); font-variant-numeric: tabular-nums; }

  /* 迷你走势：56px 一条线，替掉整张趋势卡 */
  .grades-view .gr-spark-wrap { margin-top: 12px; padding-top: 10px; border-top: 1px solid #f0f3f2; }
  .grades-view .gr-spark { height: 56px; width: 100%; }
  .grades-view .gr-spark-foot {
    display: flex; align-items: center; justify-content: space-between;
    margin-top: 2px; font-size: 10px; color: var(--gr-ink3);
  }

/* ── 四连 stat 卡：数字与 hero 完全重复，移动端不显示 ── */
  .grades-view .grade-stats-row,
  .grades-view .grade-stats-row > .grade-stat-card { display: none !important; }

/* ── 趋势卡：折线 96px + 分段条 ── */
  .grades-view .chart { height: 96px !important; width: 100%; }
  .grades-view .trend-card .analytics-body.duo .panel:nth-child(3) { display: none; }
  .grades-view .gr-dist { padding: 0 0 13px; }
  .grades-view .gr-dist-bar { display: flex; gap: 2px; height: 8px; }
  .grades-view .gr-dist-bar span { border-radius: 3px; min-width: 5px; }
  /* 分段颜色由 distSegColor() 内联给出，与折线图共用同一套青绿梯度 */
  .grades-view .gr-dist-legend { display: flex; flex-wrap: wrap; gap: 5px 13px; margin-top: 9px; }
  .grades-view .gr-dist-legend span { display: inline-flex; align-items: center; gap: 4px; font-size: 11px; color: var(--gr-ink3); }
  .grades-view .gr-dist-legend i { width: 7px; height: 7px; border-radius: 2px; flex: none; }
  .grades-view .gr-dist-legend b { font-weight: 600; color: var(--gr-ink2); font-variant-numeric: tabular-nums; }

/* ── 成绩分析空图表：不上插画，只留一行灰字 ── */
  .grades-view :deep(.el-empty) {
    padding: 6px 0 !important; margin: 0 !important;
    display: block !important; height: auto !important; min-height: 0 !important;
  }
  .grades-view :deep(.el-empty__image) { display: none !important; height: 0 !important; width: 0 !important; }
  .grades-view :deep(.el-empty__description) { margin: 0 !important; height: auto !important; }
  .grades-view :deep(.el-empty__description p) { font-size: 11.5px !important; line-height: 16px !important; color: var(--gr-ink3) !important; margin: 0 !important; }

/* ── 课程画像：折叠头 + 两列细条 ── */
  .grades-view .course-profile-card .analytics-head { padding: 13px 0; }
  .grades-view .course-profile-card.is-open .analytics-head { padding-bottom: 4px; }
  .grades-view .course-rank-item { padding: 7px 0; }
  .grades-view .cr-group-label { font-size: 11px; margin: 8px 0 2px; }
  .grades-view .cr-name { font-size: 12.5px; color: var(--gr-ink); }
  .grades-view .cr-bar { height: 4px; }
  .grades-view .cr-score { font-size: 12.5px; font-weight: 600; }

/* ── 学期明细：学期胶囊 + 2 列课程小卡 ── */
  .grades-view .detail-card .analytics-head { padding-bottom: 4px; }
  .grades-view .sem-selector { padding: 2px 0 11px; gap: 8px; }
  .grades-view .semester-select { max-width: 100%; }
  .grades-view .sem-stats-inline { font-size: 11.5px; color: var(--gr-ink2); padding: 2px 0 0; }
  .grades-view .sem-link-action {
    font-size: 11.5px; font-weight: 500;
    color: var(--gr-ink2); background: #f4f6f7;
    padding: 6px 10px; border-radius: 8px;
  }
  .grades-view .sem-link-action .el-icon { color: #0f7a58; }
  .grades-view .grade-grid {
    display: grid !important;
    grid-template-columns: repeat(2, minmax(0, 1fr)) !important;
    gap: 8px !important;
    padding-bottom: 13px;
    margin: 0 !important;
  }
  .grades-view .grade-card {
    display: block !important;
    background: #fff !important;
    border: 1px solid var(--gr-line) !important;
    border-left: 3px solid #d9e8e2 !important;
    border-radius: 10px !important;
    box-shadow: none !important;
    padding: 10px 11px 9px !important;
    position: relative;
  }
  .grades-view .grade-card.level-a { border-left-color: #0f7a58 !important; }
  .grades-view .grade-card.level-b { border-left-color: #5aae8d !important; }
  .grades-view .grade-card.level-c { border-left-color: #a8cdbd !important; }
  .grades-view .grade-card.level-d { border-left-color: #cfd8d4 !important; }
  .grades-view .grade-card.level-f { border-left-color: #c2410c !important; }
  .grades-view .grade-card:active { background: #fafbfb !important; }
  .grades-view .gc-top { display: flex !important; align-items: baseline !important; gap: 6px !important; margin: 0 !important; }
  .grades-view .gc-name { flex: 1; min-width: 0; font-size: 12.5px; font-weight: 500; color: var(--gr-ink); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  .grades-view .gc-score { font-size: 19px; font-weight: 700; font-variant-numeric: tabular-nums; line-height: 1; }
  .grades-view .gc-meta {
    display: flex !important; flex-direction: row !important;
    justify-content: flex-start !important; align-items: center !important;
    gap: 8px !important; margin: 5px 0 0 !important;
    font-size: 10.5px; color: var(--gr-ink3); line-height: 1.2;
  }
  .grades-view .grade-card-more { display: flex !important; align-items: center; justify-content: center; flex-direction: column; gap: 4px; }
  .grades-view .grade-card-more .gc-top { justify-content: center; }
  .grades-view .grade-card-more .gc-name { flex: none; color: #0f7a58; font-size: 12.5px; }
  .grades-view .grade-card-more .gc-meta { justify-content: center !important; }

/* 分数等级色：只染分数本身 */
  .grades-view .grade-card.excellent .gc-score { color: #0f7a58; }
  .grades-view .grade-card.good .gc-score { color: #0369a1; }
  .grades-view .grade-card.pass .gc-score { color: #b45309; }
  .grades-view .grade-card.fail .gc-score { color: #c0392b; }

/* ── 即将考试：单条卡（保持白卡 + 日期块） ── */
  .grades-view .exam-card { border-radius: 10px; }
  .grades-view .side-exam-card .analytics-body { padding-bottom: 12px; }

/* 移动端隐藏吉祥物（由右下角悬浮入口承载 AI 报告） */
  .grades-view .grades-mascot { display: none !important; }

  /* ── 目标计划 v7：目标圆环卡（参考 Apple Fitness / Keep 的目标达成卡） ──
     左侧环形达成度，右侧当前 / 目标两项数字 + 一句差值结论；
     当前学期下方是一条轻量步进器（− / + 调整 0.1），保存走中性实心按钮。 */
  .gp-item { padding-bottom: 14px; }
  .gp-item + .gp-item {
    border-top: 1px solid var(--sp-border, #e9ebee);
    padding-top: 14px;
  }
  .gp-head { display: flex; align-items: center; gap: 8px; margin-bottom: 12px; }
  .gp-sem { font-size: 13.5px; font-weight: 600; color: var(--sp-ink, #14171a); letter-spacing: -.2px; }
  .gp-badge {
    font-size: 10.5px; line-height: 1; padding: 3px 7px; border-radius: 999px;
    background: #eef1f4; color: #5b6470; font-weight: 500;
  }
  .gp-badge.is-past { background: transparent; color: #9aa0a8; padding-left: 0; }
  .gp-badge.is-ok { color: #0f7a58; }

  .gp-body { display: flex; align-items: center; gap: 18px; }
  .gp-ring { position: relative; width: 84px; height: 84px; flex: none; }
  .gp-ring-svg { position: absolute; inset: 0; width: 100%; height: 100%; }
  .gp-ring-bg { fill: none; stroke: #eef0f2; stroke-width: 7; }
  .gp-ring-fg {
    fill: none; stroke: #0f7a58; stroke-width: 7; stroke-linecap: round;
    transition: stroke-dashoffset .6s cubic-bezier(.16, 1, .3, 1);
  }
  .gp-ring.is-empty .gp-ring-fg { stroke: #d8dde3; }
  .gp-ring-val {
    position: absolute; inset: 0; display: flex; flex-direction: column;
    align-items: center; justify-content: center; gap: 1px;
  }
  .gp-ring-val b {
    font-size: 16px; line-height: 18px; font-weight: 650; color: var(--sp-ink, #14171a);
    font-variant-numeric: tabular-nums;
  }
  .gp-ring-val span { font-size: 9.5px; color: var(--sp-ink-3, #6b737c); }
  .gp-ring.is-done .gp-ring-val b { color: #0f7a58; }

  .gp-figs { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 6px; }
  .gp-fig { display: flex; align-items: baseline; justify-content: space-between; gap: 10px; }
  .gp-fig span { font-size: 11.5px; color: var(--sp-ink-3, #6b737c); }
  .gp-fig b {
    font-size: 15px; font-weight: 600; color: var(--sp-ink, #14171a);
    font-variant-numeric: tabular-nums;
  }
  .gp-delta { margin: 4px 0 0; font-size: 11.5px; line-height: 1.5; color: var(--sp-ink-3, #6b737c); }
  .gp-delta.is-ok { color: #0f7a58; }
  .gp-delta.is-todo { color: #b45309; }

  .gp-edit {
    display: flex; align-items: center; gap: 10px; margin-top: 12px;
    padding-top: 12px; border-top: 1px dashed #eef0f2;
  }
  .gp-edit-label { font-size: 11.5px; color: var(--sp-ink-3, #6b737c); }
  .gp-stepper {
    display: flex; align-items: center;
    border: 1px solid var(--sp-border-strong, #dcdfe4); border-radius: 8px;
    background: #fff; overflow: hidden;
  }
  .gp-stepper button {
    width: 28px; height: 28px; border: none; background: transparent;
    color: var(--sp-ink-2, #5b6470); font-size: 15px; line-height: 1;
    font-family: inherit; cursor: pointer;
  }
  .gp-stepper button:active { background: #f2f4f6; }
  .gp-stepper b {
    min-width: 42px; text-align: center; font-size: 13px; font-weight: 600;
    color: var(--sp-ink, #14171a); font-variant-numeric: tabular-nums;
  }
  .gp-save {
    margin-left: auto; height: 28px; padding: 0 14px;
    border: none; border-radius: 8px;
    background: var(--sp-ink, #14171a); color: #fff;
    font-family: inherit; font-size: 12px; font-weight: 600; cursor: pointer;
  }
  .gp-save:active { opacity: .85; }
}

/* ── 学期选择下拉（teleport 到 body，随父作用域带 data-v 命中） ── */
.semester-select-popper .el-select-dropdown { overflow: visible; }
.semester-select-popper .el-select-dropdown__item {
  border-radius: 6px;
  margin: 2px 6px;
  transition: background .2s ease;
  font-size: 13px;
  padding: 0 10px;
  height: 30px;
  line-height: 30px;
}
.semester-select-popper .el-select-dropdown__item:hover { background: #f5f7fa; }
.semester-select-popper .el-select-dropdown__item.is-selected { color: #409eff; font-weight: 600; background: #ecf5ff; }

/* ===== 网页端页头：侧栏驱动子页后，内容区自己提供标题与说明 ===== */
.academic-page-head { margin: 0 0 14px; }
.academic-page-head h1 {
  margin: 0;
  color: var(--stu-ink, #111318);
  font-size: 26px;
  line-height: 1.2;
  font-weight: 750;
  letter-spacing: -.03em;
}
.academic-page-head p {
  margin: 5px 0 0;
  color: var(--stu-muted, #6b7280);
  font-size: 12px;
  line-height: 1.55;
}

/* ===== 课程表网页端紧凑统计 ===== */
@media (min-width: 768px) {
  .schedule-table td { height: 52px; }
  .schedule-table thead th { padding: 9px 6px; font-size: 12.5px; }
  .schedule-table .period-cell { padding: 8px 6px; }
  .schedule-stats {
    display: grid;
    grid-template-columns: repeat(4, minmax(0, 1fr));
    gap: 10px;
    margin-bottom: 12px;
  }
  .schedule-stat {
    display: flex;
    align-items: center;
    gap: 10px;
    height: 68px;
    padding: 0 12px;
    border: 1px solid var(--stu-border, #e9ebee);
    border-radius: 12px;
    background: #fff;
    box-shadow: var(--stu-shadow-sm, 0 1px 2px rgba(17, 19, 24, .04));
  }
  .ss-icon {
    flex: 0 0 31px;
    width: 31px;
    height: 31px;
    display: grid;
    place-items: center;
    border-radius: 8px;
    font-size: 11px;
    font-weight: 700;
  }
  .ss-icon.blue { background: var(--stu-primary-weak, #eef2ff); color: var(--stu-primary, #4d6bfe); }
  .ss-icon.green { background: var(--stu-success-weak, #ecfdf3); color: var(--stu-success, #16a34a); }
  .ss-icon.amber { background: var(--stu-warning-weak, #fffaeb); color: var(--stu-warning, #d97706); }
  .ss-icon.pink { background: #fdf2f8; color: #db2777; }
  .schedule-stat > div { min-width: 0; }
  .ss-label { display: block; color: var(--stu-muted, #6b7280); font-size: 10px; line-height: 1.3; }
  .schedule-stat b { display: block; margin-top: 2px; color: var(--stu-ink, #111318); font-size: 21px; line-height: 1; font-weight: 750; letter-spacing: -.03em; font-variant-numeric: tabular-nums; }
  .schedule-stat b em { color: var(--stu-subtle, #9aa0a6); font-size: 9px; font-style: normal; font-weight: 500; letter-spacing: 0; }
  .schedule-stat small { display: block; overflow: hidden; margin-top: 3px; color: var(--stu-subtle, #9aa0a6); font-size: 8.5px; text-overflow: ellipsis; white-space: nowrap; }
}

/* ===== 成绩页网页端紧凑化 ===== */
@media (min-width: 768px) {
  /* 切页签时短内容不会把页面压矮、导致吸顶条被顶回原位：
     始终保留一屏 + 320px 的可滚动高度，足以维持页签吸顶位置 */
  .grades-view { min-height: calc(100vh + 320px); }
  .grades-view .grade-subtabs-wrap {
    position: sticky;
    top: -24px;
    z-index: 30;
    margin: -6px 0 6px;
    padding: 6px 0;
    background: transparent;
  }
  .grades-view .grade-subtabs-wrap.is-stuck {
    width: calc(100% + var(--stu-gutter, 32px) * 2);
    margin-left: calc(-1 * var(--stu-gutter, 32px));
    padding: 6px var(--stu-gutter, 32px);
    box-sizing: border-box;
    background: #fff;
    box-shadow: inset 0 -1px 0 #eef0f3;
  }
  .grades-view .grade-subtabs-wrap.is-stuck .grade-subtabs {
    width: 100%;
    gap: clamp(16px, 2.6vw, 36px);
    padding: 0;
    border: 0;
    border-radius: 0;
    background: transparent;
    box-shadow: none;
  }
  .grades-view .grade-subtabs-wrap.is-stuck .grade-subtabs button {
    position: relative;
    height: 36px;
    padding: 0 2px;
    border-radius: 0;
    background: transparent;
    color: #6b7280;
    font-size: 12.5px;
    font-weight: 500;
  }
  .grades-view .grade-subtabs-wrap.is-stuck .grade-subtabs button:hover { background: transparent; color: #111318; }
  .grades-view .grade-subtabs-wrap.is-stuck .grade-subtabs button.is-active { background: transparent; color: #111318; font-weight: 700; }
  .grades-view .grade-subtabs-wrap.is-stuck .grade-subtabs button.is-active::after {
    content: '';
    position: absolute;
    bottom: 0;
    left: 50%;
    width: 18px;
    height: 3px;
    border-radius: 2px;
    background: #fb7299;
    transform: translateX(-50%);
  }
  .grades-view .grade-subtabs {
    display: inline-flex;
    align-items: center;
    gap: 2px;
    width: fit-content;
    margin-bottom: 0;
    padding: 4px;
    border: 1px solid var(--stu-border, #e9ebee);
    border-radius: 10px;
    background: #fff;
    box-shadow: var(--stu-shadow-sm, 0 1px 2px rgba(17, 19, 24, .04));
    transition: box-shadow .18s ease;
  }
  .grades-view .grade-subtabs button {
    height: 28px;
    padding: 0 12px;
    border: 0;
    border-radius: 7px;
    background: transparent;
    color: var(--stu-muted, #6b7280);
    font-family: inherit;
    font-size: 11px;
    font-weight: 550;
    cursor: pointer;
  }
  .grades-view .grade-subtabs button:hover { background: #f5f6f8; color: var(--stu-ink, #111318); }
  .grades-view .grade-subtabs button.is-active { background: var(--stu-ink, #111318); color: #fff; }
  html.dark .grades-view .grade-subtabs { background: var(--stu-surface, #1a1d23); border-color: var(--stu-border, #2a2f39); }
  html.dark .grades-view .grade-subtabs button { color: #aeb6c2; }
  html.dark .grades-view .grade-subtabs button:hover { background: #262b34; color: #e8eaee; }
  html.dark .grades-view .grade-subtabs button.is-active { background: #e8eaee; color: #14171a; }
  html.dark .grades-view .grade-subtabs-wrap.is-stuck { background: var(--stu-bg, #121418); box-shadow: inset 0 -1px 0 #2a2f39; }
  html.dark .grades-view .grade-subtabs-wrap.is-stuck .grade-subtabs button { color: #9aa2ae; }
  html.dark .grades-view .grade-subtabs-wrap.is-stuck .grade-subtabs button:hover,
  html.dark .grades-view .grade-subtabs-wrap.is-stuck .grade-subtabs button.is-active { background: transparent; color: #fff; }
  .grades-view .gr-hero { display: none; }
  .grades-view .grade-stats-row { gap: 10px; margin-bottom: 12px; }
  .grades-view .grade-stat-card {
    height: 68px;
    padding: 0 12px;
    border-radius: 12px;
    box-shadow: var(--stu-shadow-sm, 0 1px 2px rgba(17, 19, 24, .04));
  }
  .grades-view .grade-stat-card .stat-icon { width: 31px; height: 31px; border-radius: 8px; }
  .grades-view .grade-stat-card .stat-value { font-size: 21px; line-height: 1; }
  .grades-view .grade-stat-card .stat-label { margin-top: 3px; font-size: 10px; }
  .grades-view .analytics-card {
    border-radius: 14px;
    box-shadow: var(--stu-shadow-sm, 0 1px 2px rgba(17, 19, 24, .04));
  }
  .grades-view .course-profile-card .analytics-head { cursor: pointer; }
  .grades-view .course-profile-card .head-toggle {
    display: inline-flex;
    margin-left: auto;
    font-size: 15px;
    color: var(--stu-subtle, #9aa0a6);
    transition: transform .25s ease;
  }
  .grades-view .course-profile-card.is-open .head-toggle { transform: rotate(180deg); }
  .grades-view .analytics-card + .analytics-card { margin-top: 12px; }
  .grades-view .trend-card { margin-bottom: 12px; }
}

/* ===== 网页端外壳对齐（2026-12）=====
   学业中心内部仍是原有的课程表/成绩/计划逻辑，这里只改「壳」：
   内容轴与今天/资源/社区一致到 1280px，侧栏从 96px 的旧蓝渐变卡改为
   黑色胶囊页签 + 16px 白卡；课程表、成绩等内部面板只统一圆角与描边。
   移动端媒体查询不受影响。 */
@media (min-width: 768px) {
  .schedule-page {
    padding: 24px var(--stu-gutter, 32px) 24px;
    background: var(--stu-bg, #f7f8fa);
    box-sizing: border-box;
  }
  .content-row {
    background: transparent;
    gap: 20px;
  }
  .content-main { max-width: var(--stu-content-max, 1440px); }
  .page-tabs {
    width: 128px;
    padding: 6px;
    gap: 4px;
    border-radius: 18px;
    border-color: var(--stu-border, #e9ebee);
    background: var(--stu-surface, #fff);
    box-shadow: var(--stu-shadow-sm, 0 1px 2px rgba(17, 19, 24, .04));
    top: 0;
  }
  .page-tab {
    padding: 12px 8px;
    border-radius: 13px;
    font-size: 12.5px;
    font-weight: 550;
    color: var(--stu-muted, #6b7280);
  }
  .page-tab:hover {
    background: #f3f4f6;
    color: var(--stu-ink, #111318);
  }
  .page-tab.active {
    background: var(--stu-ink, #111318);
    color: #fff;
    box-shadow: 0 6px 16px rgba(17, 19, 24, .16);
  }
  .page-tab.active .el-icon { color: #fff; }
  .content-card {
    border-radius: 18px;
    border-color: var(--stu-border, #e9ebee);
    box-shadow: var(--stu-shadow-sm, 0 1px 2px rgba(17, 19, 24, .04));
  }
}
</style>

<!-- 下拉面板挂载在 body 下，需用全局样式覆盖 -->
<style>
.semester-select-popper.el-popper {
  border-radius: 8px;
  border: 1px solid #e4e7ed;
  box-shadow: 0 6px 18px rgba(0,0,0,.1);
}

/* ===== 请假服务（移动端）：发起新申请按钮 =====
   基础 .sv-cta 是通栏深色大按钮（padding 12px、约 45px 高），且在文件里位置更靠后；
   这里追加一段同媒体查询的覆盖，改成左侧紧凑胶囊：36px 高、宽度随文字，
   既保持主操作的可点性，又不再一屏占掉一大块深色。 */
@media (max-width: 767px) {
  /* 该段落在非 scoped 样式块中，用 !important 压过 scoped 的基础 .sv-cta 规则 */
  .service-view .sv-cta {
    display: inline-flex !important;
    align-items: center !important;
    justify-content: center !important;
    width: auto !important;
    align-self: flex-start !important;
    height: 36px !important;
    padding: 0 16px !important;
    margin: 2px 0 !important;
    border-radius: 10px !important;
    font-size: 13.5px !important;
    font-weight: 600 !important;
    line-height: 36px !important;
  }
  .service-view .sv-cta:active { transform: scale(.98); }
}

/* ===== 成长轨迹网页端 =====
   移动端的 gv-* 组件全部定义在 max-width:767 块里，桌面端原先没有任何尺寸约束：
   评分圆环的 SVG 没有宽高，会被撑成一整屏的黑色圆弧。这里补齐桌面样式，
   并把卡片排成与成长档案页同构的主/侧两栏。 */
@media (min-width: 768px) {
  .growth-view {
    display: grid;
    grid-template-columns: minmax(0, 1.55fr) minmax(330px, .9fr);
    gap: 16px;
    align-items: start;
    padding-bottom: 8px;
  }
  .gv-col-main, .gv-col-side { display: flex; flex-direction: column; gap: 16px; min-width: 0; }
  /* 固定格位：弹窗 overlay 也是 .growth-view 的子节点，避免它们参与自动排布把侧栏挤到下一行 */
  .gv-col-main { grid-column: 1; grid-row: 1; }
  .gv-col-side { grid-column: 2; grid-row: 1; align-self: start; }

  .gv-card, .gv-hero {
    margin: 0;
    background: var(--stu-surface, #fff);
    border: 1px solid #f0f1f3;
    border-radius: var(--stu-radius-card, 16px);
    box-shadow: var(--stu-shadow-sm, 0 1px 2px rgba(17, 19, 24, .04));
  }
  .gv-card { padding: 16px 18px; }

  .gv-card-head { display: flex; align-items: center; gap: 8px; margin-bottom: 12px; min-height: 18px; }
  .gv-card-title { margin: 0; font-size: 14px; font-weight: 650; color: var(--stu-ink, #111318); line-height: 1.3; }
  .gv-card-meta {
    margin-left: auto; font-size: 11.5px; color: var(--stu-muted, #6b7280); line-height: 1.3;
    overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
  }
  .gv-text-btn {
    margin-left: auto; padding: 2px 8px; border: 0; border-radius: 6px;
    background: transparent; color: var(--stu-primary, #4d6bfe);
    font-size: 12px; cursor: pointer;
  }
  .gv-text-btn:hover { background: var(--stu-primary-weak, #eef2ff); }
  .gv-card-meta + .gv-text-btn { margin-left: 2px; }

  /* ── 状态卡 ── */
  .gv-hero { padding: 16px 18px; }
  .gv-hero-top { display: flex; align-items: flex-start; gap: 12px; }
  .gv-score { display: flex; align-items: center; gap: 14px; flex: 1; min-width: 0; }
  .gv-gauge { position: relative; width: 64px; height: 64px; flex: none; color: var(--stu-primary, #4d6bfe); }
  .gv-gauge-svg { width: 64px; height: 64px; display: block; }
  .gv-gauge-svg circle { transition: stroke-dashoffset .7s cubic-bezier(.16, 1, .3, 1); }
  .gv-gauge-val {
    position: absolute; inset: 0; display: flex; align-items: center; justify-content: center;
    font-size: 18px; font-weight: 700; color: var(--stu-ink, #111318);
    font-variant-numeric: tabular-nums;
  }
  .gv-hero.tone-warning .gv-gauge { color: var(--stu-warning, #d97706); }
  .gv-hero.tone-ok .gv-gauge { color: var(--stu-success, #16a34a); }
  .gv-score-text { min-width: 0; }
  .gv-tier { font-size: 16px; font-weight: 650; color: var(--stu-ink, #111318); line-height: 1.3; }
  .gv-advice { margin-top: 4px; font-size: 12.5px; color: var(--stu-muted, #6b7280); line-height: 1.55; }
  .gv-add {
    display: inline-flex; align-items: center; gap: 4px; flex: none;
    height: 30px; padding: 0 12px; border: 0; border-radius: 999px;
    background: var(--stu-primary-weak, #eef2ff); color: #3247c4;
    font-size: 12px; font-weight: 600; cursor: pointer;
  }
  .gv-add:hover { background: #e2e8ff; }

  .gv-metrics { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 8px; margin-top: 16px; }
  .gv-metric { display: flex; flex-direction: column; gap: 3px; padding: 10px 12px; background: #f7f8fa; border-radius: 10px; }
  .gv-metric-val { font-size: 19px; font-weight: 700; color: var(--stu-ink, #111318); line-height: 1.2; font-variant-numeric: tabular-nums; }
  .gv-metric-label { font-size: 11px; color: var(--stu-muted, #6b7280); }

  /* ── 坚持热力图 ── */
  .gv-heat-body { display: flex; flex-direction: column; gap: 10px; }
  .gv-heat-grid { display: flex; gap: 3px; }
  .gv-heat-week { display: flex; flex-direction: column; align-items: center; gap: 3px; flex: 1 1 0; min-width: 0; }
  .gv-heat-cell { display: block; width: 100%; max-width: 14px; aspect-ratio: 1 / 1; border-radius: 3px; background: #eef0f3; flex: none; }
  .gv-heat-cell.lv-0 { background: #eef0f3; }
  .gv-heat-cell.lv-1 { background: color-mix(in srgb, var(--stu-primary, #4d6bfe) 32%, #fff); }
  .gv-heat-cell.lv-2 { background: color-mix(in srgb, var(--stu-primary, #4d6bfe) 62%, #fff); }
  .gv-heat-cell.lv-3 { background: var(--stu-primary, #4d6bfe); }
  .gv-heat-cell.lv--1 { background: transparent; box-shadow: inset 0 0 0 1px #f2f3f5; }
  .gv-heat-cell.is-today { box-shadow: 0 0 0 1.5px #fff, 0 0 0 2.5px #c3cad4; }
  .gv-heat-foot { display: flex; align-items: center; gap: 8px; font-size: 11.5px; color: var(--stu-subtle, #9aa0a6); }
  .gv-heat-legend { display: flex; align-items: center; gap: 3px; margin-left: auto; }
  .gv-heat-legend .gv-heat-cell { width: 9px; height: 9px; max-width: none; aspect-ratio: auto; }

  /* ── 能力画像 ── */
  .gv-dim-body { display: flex; align-items: center; gap: 20px; }
  .gv-radar { width: 170px; height: 150px; flex: none; }
  .gv-radar-chart { width: 170px; height: 150px; }
  .gv-dim-list { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 9px; }
  .gv-dim-row { display: flex; flex-direction: column; gap: 4px; }
  .gv-dim-top { display: flex; align-items: baseline; gap: 6px; }
  .gv-dim-name { font-size: 12px; color: var(--stu-ink-2, #374151); }
  .gv-dim-val { margin-left: auto; font-size: 12.5px; font-weight: 650; color: var(--stu-ink, #111318); font-variant-numeric: tabular-nums; }
  .gv-dim-track { height: 5px; border-radius: 3px; background: #f1f3f5; overflow: hidden; }
  .gv-dim-fill { height: 100%; border-radius: 3px; background: linear-gradient(90deg, #4d6bfe, #7c5cff); transition: width .5s cubic-bezier(.16, 1, .3, 1); }
  .gv-dim-row.is-low .gv-dim-fill { background: var(--stu-warning, #d97706); }
  .gv-dim-row.is-low .gv-dim-val { color: #b45309; }
  .gv-insight {
    margin: 12px 0 0; padding-left: 10px;
    border-left: 2px solid #e5e7eb;
    font-size: 11.5px; color: var(--stu-muted, #6b7280); line-height: 1.6;
  }

  /* ── 迷你图表 ── */
  .gv-mini { height: 90px; }
  .gv-mini-chart { width: 100%; height: 90px; }
  .gv-mini.is-line { height: 130px; }
  .gv-line-chart { width: 100%; height: 130px; }

  /* ── 记录 / 项目 ── */
  .gv-record-list, .gv-project-list { display: flex; flex-direction: column; }
  .gv-record, .gv-project {
    display: flex; align-items: center; gap: 10px; width: 100%;
    padding: 9px 8px; border: 0; border-bottom: 1px solid #f1f2f4;
    border-radius: 8px; background: transparent; text-align: left; cursor: pointer;
  }
  .gv-record:last-child, .gv-project:last-child { border-bottom: 0; }
  .gv-record:hover, .gv-project:hover { background: #f7f8fa; }
  .gv-record-dot { width: 6px; height: 6px; border-radius: 50%; flex: none; }
  .gv-record-main, .gv-project-main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 2px; }
  .gv-record-title, .gv-project-name {
    font-size: 13px; font-weight: 600; color: var(--stu-ink, #111318); line-height: 1.35;
    overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
  }
  .gv-record-sub, .gv-project-sub {
    font-size: 11.5px; color: var(--stu-muted, #6b7280); line-height: 1.35;
    overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
  }
  .gv-record-arrow { color: var(--stu-subtle, #9aa0a6); flex: none; }
  .gv-project-icon {
    width: 30px; height: 30px; border-radius: 8px; flex: none;
    display: flex; align-items: center; justify-content: center;
  }
  .gv-project-icon.team { background: var(--stu-primary-weak, #eef2ff); color: #3247c4; }
  .gv-project-icon.solo { background: #f2f4f6; color: var(--stu-ink-2, #374151); }
  .gv-empty-text { margin: 2px 0 10px; font-size: 12px; color: var(--stu-subtle, #9aa0a6); line-height: 1.5; }
  .gv-add-block {
    display: flex; align-items: center; justify-content: center; gap: 4px; width: 100%;
    height: 34px; margin-top: 10px; border: 1px dashed #dfe3e8; border-radius: 10px;
    background: transparent; color: var(--stu-ink-2, #374151); font-size: 12px; cursor: pointer;
  }
  .gv-add-block:hover { border-color: #b9c2d0; background: #f7f8fa; }

  /* ── 技能与兴趣：外卡已给内边距，body 不再叠一层 ── */
  .growth-view .skills-card .skills-body { padding: 0 !important; }
  .tag-cloud { display: flex; flex-wrap: wrap; gap: 6px; }
  .ai-tag {
    display: inline-flex; align-items: center; gap: 4px; padding: 4px 9px;
    border: 1px solid transparent; border-radius: 999px; font-size: 11.5px;
    line-height: 1.25; cursor: pointer;
    transition: background .15s, box-shadow .15s;
  }
  .ai-tag.is-skill { background: var(--stu-primary-weak, #eef2ff); color: #3247c4; }
  .ai-tag.is-interest { background: #f2f4f6; color: var(--stu-ink-2, #374151); }
  .ai-tag.active { box-shadow: inset 0 0 0 1px #c3cad4; }
  .ai-tag-count { font-size: 10px; min-width: 14px; padding: 0 4px; border-radius: 999px; background: rgba(255, 255, 255, .75); text-align: center; }
  .tag-evidence { margin-top: 12px; padding: 10px 12px; border-radius: 10px; background: #f7f8fa; }
  .tag-evidence-head { display: flex; align-items: center; gap: 8px; margin-bottom: 6px; }
  .tag-evidence-head-title { font-size: 11.5px; color: var(--stu-ink-2, #374151); font-weight: 600; }
  .tag-evidence-close { margin-left: auto; border: 0; background: transparent; padding: 0; font-size: 11.5px; color: var(--stu-subtle, #9aa0a6); cursor: pointer; }
  .tag-evidence-list { display: flex; flex-direction: column; }
  .tag-evidence-item { display: flex; align-items: flex-start; gap: 8px; padding: 7px 0; border-bottom: 1px solid #eceef1; }
  .tag-evidence-item:last-child { border-bottom: 0; padding-bottom: 0; }
  .tag-evidence-item:first-child { padding-top: 0; }
  .tag-evidence-label { flex: none; padding: 1px 6px; border-radius: 5px; font-size: 10px; line-height: 1.5; background: #fff; border: 1px solid #e5e7eb; color: var(--stu-subtle, #9aa0a6); }
  .tag-evidence-main { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
  .tag-evidence-title { font-size: 11.5px; color: var(--stu-ink, #111318); line-height: 1.35; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  .tag-evidence-detail { font-size: 10.5px; color: var(--stu-muted, #6b7280); line-height: 1.45; }
  .tag-evidence-empty { margin: 0; font-size: 10.5px; color: var(--stu-muted, #6b7280); line-height: 1.5; }
  .skills-empty { margin: 0; font-size: 12px; color: var(--stu-subtle, #9aa0a6); line-height: 1.6; }

  /* ── 深色：指标块 / 热力图 / 列表分隔线跟随主题 ── */
  html.dark .gv-metric { background: #22272f; }
  html.dark .gv-gauge-svg circle:first-child { stroke: #2a2f39; }
  html.dark .gv-heat-cell.lv-0 { background: #262b34; }
  html.dark .gv-heat-cell.lv-1 { background: color-mix(in srgb, #7f96ff 36%, #1a1d23); }
  html.dark .gv-heat-cell.lv-2 { background: color-mix(in srgb, #7f96ff 64%, #1a1d23); }
  html.dark .gv-heat-cell.lv-3 { background: #7f96ff; }
  html.dark .gv-heat-cell.lv--1 { box-shadow: inset 0 0 0 1px #2a2f39; }
  html.dark .gv-heat-cell.is-today { box-shadow: 0 0 0 1.5px #1a1d23, 0 0 0 2.5px #5d6470; }
  html.dark .gv-dim-track { background: #262b34; }
  html.dark .gv-insight { border-left-color: #2f3540; }
  html.dark .gv-record,
  html.dark .gv-project { border-bottom-color: #262b34; }
  html.dark .gv-record:hover,
  html.dark .gv-project:hover { background: #22272f; }
  html.dark .gv-record-arrow { color: #727b87; }
  html.dark .gv-project-icon.solo { background: #262b34; color: #c6ccd5; }
  html.dark .gv-add-block { border-color: #2f3540; color: #c6ccd5; }
  html.dark .gv-add-block:hover { background: #22272f; border-color: #3a4150; }
  html.dark .ai-tag.is-interest { background: #262b34; color: #c6ccd5; }
  html.dark .ai-tag.active { box-shadow: inset 0 0 0 1px #5d6470; }
  html.dark .ai-tag-count { background: rgba(255, 255, 255, .12); }
  html.dark .tag-evidence { background: #22272f; }
  html.dark .tag-evidence-item { border-bottom-color: #2a2f39; }
  html.dark .tag-evidence-label { background: #1a1d23; border-color: #2a2f39; }
}
</style>

<style>
/* el-drawer 通过 teleport 挂到 body，scoped 样式匹配不到抽屉内容，
   详情抽屉的排版单独放在全局层（类名仅本页使用）。 */
.sv-detail { display: flex; flex-direction: column; gap: 18px; padding: 0 2px 12px; }
.sv-detail-head { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.sv-detail-head h4 { margin: 0; font-size: 16px; color: #14171a; line-height: 1.4; }
.sv-detail .svr-st { font-size: 12px; font-weight: 600; flex: none; }
.sv-detail .svr-st.ing { color: #b45309; }
.sv-detail .svr-st.ok { color: #2f9e63; }
.sv-detail .svr-st.no { color: #b6bac1; }
.sv-detail-meta { display: flex; flex-direction: column; gap: 10px; }
.sv-detail-meta p { margin: 0; display: flex; align-items: baseline; gap: 12px; font-size: 13px; line-height: 1.6; }
.sv-detail-meta span { width: 76px; color: #9aa0a8; flex: none; }
.sv-detail-meta b { font-weight: 500; color: #14171a; }
.sv-detail-block span { display: block; font-size: 12px; color: #9aa0a8; margin-bottom: 6px; }
.sv-detail-block p { margin: 0; font-size: 13px; line-height: 1.75; color: #14171a; white-space: pre-wrap; word-break: break-word; }
.sv-detail-block a { display: block; font-size: 12.5px; color: #2563eb; margin-top: 4px; word-break: break-all; }
.sv-detail-block.is-reject p { color: #d14343; }
.sv-detail-actions { display: flex; gap: 10px; padding-top: 14px; border-top: 1px solid #eef0f2; }
.sv-detail .svr-cancel { border: 1px solid #f0c9c9; background: #fff; color: #d14343; border-radius: 9px; padding: 7px 16px; font-size: 12.5px; cursor: pointer; }
.sv-detail .svr-cancel:disabled { color: #b6bac1; border-color: #e5e7eb; cursor: default; }
.sv-detail-close { border: 1px solid #e2e5e9; background: #fff; border-radius: 9px; padding: 7px 16px; font-size: 12.5px; color: #14171a; cursor: pointer; }
</style>
<style>
/* ===== 请假服务 OA 桌面端 ===== */
.sv-oa-toolbar { display: flex; align-items: flex-end; justify-content: space-between; gap: 16px; margin-bottom: 14px; }
.sv-oa-kicker { font-family: ui-monospace, Consolas, monospace; font-size: 9px; letter-spacing: .14em; color: #8b939e; }
.sv-oa-toolbar p { margin: 4px 0 0; font-size: 12px; color: #6b7280; }
.sv-oa-toolbar-actions { display: flex; gap: 8px; }
.sv-oa-toolbar-actions button { border: 1px solid #e5e7eb; background: #fff; border-radius: 9px; padding: 7px 12px; font-size: 12px; color: #374151; cursor: pointer; }
.sv-oa-toolbar-actions button.is-primary { background: #3d4a57; border-color: #3d4a57; color: #fff; }
.sv-oa { display: grid; grid-template-columns: minmax(320px, 380px) minmax(0, 1fr); gap: 14px; align-items: start; }
.sv-oa-side { background: #fff; border: 1px solid #eef0f2; border-radius: 16px; padding: 14px; position: sticky; top: 16px; max-height: calc(100vh - 140px); display: flex; flex-direction: column; }
.sv-oa-side-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 8px; margin-bottom: 10px; }
.sv-oa-side-head h3 { margin: 0; font-size: 14px; color: #111318; }
.sv-oa-side-head p { margin: 3px 0 0; font-size: 10.5px; color: #9ca3af; }
.sv-oa-side-head > span { font-size: 10.5px; color: #9ca3af; }
.sv-oa-status { display: flex; gap: 4px; overflow-x: auto; padding-bottom: 2px; }
.sv-oa-chip { flex: none; border: 0; background: transparent; border-radius: 999px; padding: 5px 9px; font-size: 10.5px; color: #6b7280; cursor: pointer; }
.sv-oa-chip em { margin-left: 4px; font-style: normal; color: #9ca3af; }
.sv-oa-chip.is-active { background: #eef2f5; color: #3d4a57; font-weight: 600; }
.sv-oa-type { display: flex; gap: 4px; margin-top: 4px; flex-wrap: wrap; }
.sv-oa-type-chip { border: 0; background: transparent; padding: 4px 7px; font-size: 10px; color: #9ca3af; cursor: pointer; border-bottom: 1px solid transparent; }
.sv-oa-type-chip.is-active { color: #3d4a57; border-bottom-color: #3d4a57; }
.sv-oa-search { position: relative; display: flex; align-items: center; gap: 6px; margin: 10px 0 8px; padding: 0 9px; height: 32px; border: 1px solid #eef0f2; border-radius: 9px; background: #fafbfc; color: #9ca3af; }
.sv-oa-search input { flex: 1; min-width: 0; border: 0; outline: 0; background: transparent; font-size: 11.5px; color: #111318; }
.sv-oa-search button { border: 0; background: transparent; color: #9ca3af; font-size: 14px; cursor: pointer; }
.sv-oa-list { overflow-y: auto; margin: 0 -6px; padding: 0 6px; }
.sv-oa-row { display: block; width: 100%; text-align: left; border: 0; border-left: 3px solid transparent; background: transparent; border-radius: 8px; padding: 9px 10px; cursor: pointer; }
.sv-oa-row:hover { background: #f7f8fa; }
.sv-oa-row.is-active { border-left-color: #3d4a57; background: #f5f6f8; }
.sv-oa-row-top { display: flex; align-items: baseline; justify-content: space-between; gap: 8px; }
.sv-oa-row-top b { min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: 12px; color: #111318; font-weight: 500; }
.sv-oa-row-top i { flex: none; font-style: normal; font-size: 10px; font-weight: 600; }
.sv-oa-row-top i.ing { color: #b45309; }
.sv-oa-row-top i.ok { color: #16a34a; }
.sv-oa-row-top i.no { color: #b6bac1; }
.sv-oa-row-meta { display: block; margin-top: 3px; font-size: 10px; color: #9ca3af; }
.sv-oa-row-note { display: block; margin-top: 4px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: 10px; color: #d14343; }
.sv-oa-empty { margin: 24px 0; text-align: center; font-size: 11.5px; color: #9ca3af; }
.sv-oa-detail { background: #fff; border: 1px solid #eef0f2; border-radius: 16px; padding: 22px 24px; min-height: 560px; }
.sv-oa-detail-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 16px; padding-bottom: 14px; border-bottom: 1px solid #f0f1f3; }
.sv-oa-detail-kicker { margin: 0; font-family: ui-monospace, Consolas, monospace; font-size: 9px; letter-spacing: .08em; color: #9ca3af; }
.sv-oa-detail-head h2 { margin: 7px 0 5px; font-size: 21px; line-height: 1.25; color: #111318; }
.sv-oa-detail-sub { margin: 0; font-size: 11px; color: #9ca3af; }
.sv-oa-status-pill { flex: none; border-radius: 999px; padding: 4px 10px; font-size: 11px; font-weight: 600; background: #f5f6f8; color: #6b7280; }
.sv-oa-status-pill.ing { background: #fffaeb; color: #b45309; }
.sv-oa-status-pill.ok { background: #ecfdf3; color: #16a34a; }
.sv-oa-status-pill.no { background: #f5f6f8; color: #b6bac1; }
.sv-oa-meta { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 0 24px; padding: 8px 0; margin: 14px 0 0; border-bottom: 1px solid #f0f1f3; }
.sv-oa-meta > div { display: flex; gap: 12px; padding: 6px 0; font-size: 12px; line-height: 1.5; }
.sv-oa-meta span { width: 76px; flex: none; color: #9ca3af; }
.sv-oa-meta b { min-width: 0; font-weight: 500; color: #111318; word-break: break-word; }
.sv-oa-block { padding: 14px 0; border-bottom: 1px solid #f0f1f3; }
.sv-oa-block:last-of-type { border-bottom: 0; }
.sv-oa-block h4 { margin: 0 0 8px; font-size: 12px; font-weight: 600; color: #6b7280; }
.sv-oa-text { margin: 0; font-size: 13px; line-height: 1.8; color: #111318; white-space: pre-wrap; word-break: break-word; }
.sv-oa-block.is-reject .sv-oa-text { color: #d14343; }
.sv-oa-form-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 7px 18px; }
.sv-oa-form-grid p { margin: 0; display: flex; gap: 8px; font-size: 12px; line-height: 1.6; }
.sv-oa-form-grid span { width: 76px; flex: none; color: #9ca3af; }
.sv-oa-form-grid b { font-weight: 500; color: #111318; word-break: break-word; }
.sv-oa-files { display: flex; flex-wrap: wrap; gap: 8px; }
.sv-oa-files a { font-size: 11.5px; color: #2563eb; padding: 5px 9px; border-radius: 8px; background: #f5f8ff; text-decoration: none; }
.sv-oa-timeline { padding-left: 2px; }
.sv-oa-timeline .el-timeline-item { padding-bottom: 15px; }
.sv-oa-timeline .el-timeline-item__timestamp { font-size: 10px; color: #9ca3af; }
.sv-oa-node b { font-size: 12.5px; color: #111318; }
.sv-oa-node p { margin: 3px 0 0; font-size: 11px; line-height: 1.5; color: #6b7280; }
.sv-oa-foot { display: flex; gap: 8px; flex-wrap: wrap; padding-top: 14px; border-top: 1px solid #f0f1f3; }
.sv-oa-btn { border: 1px solid #e2e5e9; background: #fff; border-radius: 9px; padding: 7px 13px; font-size: 11.5px; color: #374151; cursor: pointer; }
.sv-oa-btn.is-primary { background: #3d4a57; border-color: #3d4a57; color: #fff; }
.sv-oa-btn.is-danger { border-color: #f0c9c9; color: #d14343; }
.sv-oa-btn.is-ghost { border-color: transparent; color: #9ca3af; margin-left: auto; }
.sv-oa-btn:disabled { opacity: .5; cursor: default; }
.sv-oa-empty-detail { min-height: 480px; display: flex; flex-direction: column; align-items: center; justify-content: center; text-align: center; }
.sv-oa-empty-detail > span { font-family: ui-monospace, Consolas, monospace; font-size: 11px; letter-spacing: .2em; color: #dfe3e8; }
.sv-oa-empty-detail h3 { margin: 10px 0 4px; font-size: 16px; color: #6b7280; }
.sv-oa-empty-detail p { margin: 0; font-size: 11.5px; color: #9ca3af; }

/* el-dialog teleport 到 body，表单样式必须放全局层 */
.sv-oa-dialog.el-dialog { border-radius: 16px; }
.sv-oa-dialog .el-dialog__body { padding-top: 2px; }
.sv-oa-form .sv-field { margin-bottom: 12px; }
.sv-oa-form .sv-label { display: block; margin-bottom: 6px; font-size: 12px; color: #6b7280; }
.sv-oa-form .sv-req { margin-left: 3px; color: #d14343; font-style: normal; }
.sv-oa-form .sv-row2 { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; }
.sv-oa-form .sv-tip { display: flex; align-items: center; gap: 6px; margin-bottom: 14px; padding: 8px 10px; border-radius: 8px; background: #f7f8fa; font-size: 11px; color: #6b7280; }
.sv-oa-form .sv-submit { width: 100%; height: 40px; border: 0; border-radius: 9px; background: #3d4a57; color: #fff; font-size: 12.5px; font-weight: 600; cursor: pointer; }
.sv-oa-form .sv-submit:disabled { opacity: .6; }
.sv-oa-form .sv-hint-text { margin: 6px 0 0; font-size: 10.5px; color: #9ca3af; }
.sv-oa-form .sv-files { display: flex; flex-wrap: wrap; gap: 6px; margin-top: 6px; }
.sv-oa-static { padding: 8px 10px; border-radius: 8px; background: #f7f8fa; font-size: 12px; color: #6b7280; }
@media (max-width: 1180px) {
  .sv-oa { grid-template-columns: 300px minmax(0, 1fr); }
  .sv-oa-side { padding: 12px; }
  .sv-oa-detail { padding: 18px; }
}

/* ===== 深色：课程表表格 / 节次列 / 今天与周末 ===== */
html.dark .schedule-table th,
html.dark .schedule-table td { border-color: #2a2f37; }
html.dark .schedule-table thead th { background: #20242b; color: #c9ced6; }
html.dark .schedule-table .period-cell { background: #191d23; }
html.dark .period-name { color: #c9ced6; }
html.dark .period-time { color: #6b7280; }
html.dark .th-weekend { background: #1d2128; }
html.dark .td-weekend { background: rgba(255, 255, 255, .02); }
html.dark .td-today { background: rgba(240, 163, 90, .08); }
html.dark .week-label { color: #e8eaee; }
html.dark .holiday-box,
html.dark .holiday-title { color: #c9ced6; }
html.dark .course-tip { background: #1a1d23; color: #e8eaee; box-shadow: 0 10px 30px rgba(0, 0, 0, .45); }
</style>
