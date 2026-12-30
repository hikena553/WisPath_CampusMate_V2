<template>
  <div class="page-container">
    <input ref="gradeFileRef" type="file" accept=".xlsx,.csv" hidden @change="onGradeFile" />
    <input ref="examFileRef" type="file" accept=".xlsx,.csv" hidden @change="onExamFile" />

    <!-- ══════════ 顶级页签：课程安排 / 培养方案 / 重修意向 / 学习平台 ══════════ -->
    <div class="page-tabs">
      <button
        v-for="t in PAGE_TABS"
        :key="t.value"
        class="page-tab"
        :class="{ active: pageTab === t.value }"
        @click="switchPageTab(t.value)"
      >{{ t.label }}</button>
    </div>

    <template v-if="pageTab === 'courses'">
    <!-- ══════════ 顶级工具栏：单行，标题 + 统计 + 操作（仅总览模式显示） ══════════ -->
    <div v-if="!activeClassId" class="toolbar">
      <div class="toolbar-left">
        <h2>课程与成绩</h2>
        <span v-if="!loadingSummary" class="toolbar-summary">
          共 <b>{{ totalSchedules }}</b> 个课程表 · <b>{{ totalCourses }}</b> 门课程
        </span>
      </div>
      <div class="toolbar-actions">
        <el-input
          v-model="searchKeyword"
          placeholder="搜索班级"
          clearable
          :prefix-icon="Search"
          class="search-input"
        />
        <el-select v-model="filterCollegeId" placeholder="学院" clearable style="width: 120px" @change="onCollegeChange">
          <el-option v-for="c in colleges" :key="c.id" :label="c.name" :value="c.id" />
        </el-select>
        <el-select v-model="filterMajorId" placeholder="专业" clearable style="width: 130px" @change="onMajorChange" :disabled="!filterCollegeId">
          <el-option v-for="m in filteredMajors" :key="m.id" :label="m.name" :value="m.id" />
        </el-select>
        <el-button type="primary" plain @click="showImportDialog">导入课程表</el-button>
        <el-button :loading="gradeImporting" @click="gradeFileRef?.click()">导入成绩</el-button>
        <el-button type="success" plain :icon="Plug" @click="showXiqueDialog">喜鹊儿同步</el-button>
        <el-button type="warning" plain :icon="Settings" @click="showSemesterDialog">学期管理</el-button>
      </div>
    </div>

    <!-- ══════════ 总览模式：学期分页 + 课程表卡片 ══════════ -->
    <template v-if="!activeClassId">
      <div v-if="semesterTabs.length" class="semester-tabs">
        <button
          v-for="t in semesterTabs"
          :key="t.value"
          class="sem-tab"
          :class="{ active: filterSemester === t.value }"
          @click="onSemesterChange(t.value)"
        >
          {{ t.label }}
          <span class="sem-count">{{ t.schedule_count }}</span>
        </button>
      </div>

      <div v-if="loadingSummary && !schedules.length" class="card-skeleton">
        <el-skeleton :rows="6" />
      </div>

      <template v-else>
        <!-- 已编排课程表 -->
        <section v-if="scheduledList.length" class="schedule-section">
          <div class="section-head">
            <span class="section-title">已编排课程表</span>
            <span class="section-count">{{ scheduledList.length }}</span>
          </div>
          <div class="card-grid">
            <div
              v-for="s in scheduledList"
              :key="s.class_group_id"
              class="schedule-card"
              @click="openSchedule(s)"
            >
              <div class="card-top">
                <span class="class-name">{{ s.class_name }}</span>
                <span class="course-badge">{{ s.course_count }} 门课</span>
              </div>
              <div class="card-meta">
                {{ s.college_name }}<template v-if="s.major_name"> · {{ s.major_name }}</template>
              </div>
              <div class="card-progress">
                <div class="progress-track">
                  <div class="progress-fill" :style="{ width: progressPct(s) + '%' }"></div>
                </div>
                <span class="progress-text">{{ s.filled_slots }}/{{ s.total_slots }} 节次已占用</span>
              </div>
              <div class="card-foot">
                <span>{{ s.grade }} 级</span>
                <span v-if="s.student_count">{{ s.student_count }} 人</span>
              </div>
            </div>
          </div>
        </section>

        <!-- 未编排班级 -->
        <section v-if="unscheduledList.length" class="schedule-section">
          <div class="section-head">
            <span class="section-title">未编排班级</span>
            <span class="section-count muted">{{ unscheduledList.length }}</span>
          </div>
          <div class="unscheduled-list">
            <div v-for="s in unscheduledList" :key="s.class_group_id" class="unscheduled-item">
              <span class="u-name">{{ s.class_name }}</span>
              <span class="u-meta">{{ s.college_name }} · {{ s.major_name }} · {{ s.grade }} 级</span>
              <el-button size="small" type="primary" plain @click="openSchedule(s)">去编排</el-button>
            </div>
          </div>
        </section>

        <!-- 无任何数据 -->
        <div v-if="!scheduledList.length && !unscheduledList.length" class="empty-wrap">
          <el-empty description="还没有任何课程表数据">
            <el-button type="primary" @click="showImportDialog">导入课程表</el-button>
            <el-button type="success" plain @click="showXiqueDialog">喜鹊儿同步</el-button>
          </el-empty>
        </div>
      </template>
    </template>

    <!-- ══════════ 详情模式：单个班级课程表网格 ══════════ -->
    <template v-else>
      <div class="detail-bar">
        <el-button text :icon="ArrowLeft" @click="backToList">返回</el-button>
        <div class="detail-title">
          <span class="detail-class">{{ currentClassName }}</span>
          <span class="detail-sem">
            {{ semesterLabel }} · <b>{{ courses.length }}</b> 门课程
          </span>
        </div>
        <div class="detail-actions">
          <el-select v-model="activeClassId" style="width: 150px" @change="loadCourses">
            <el-option v-for="s in schedules" :key="s.class_group_id" :label="s.class_name" :value="s.class_group_id" />
          </el-select>
          <el-button :loading="gradeImporting" @click="gradeFileRef?.click()">导入成绩</el-button>
          <el-button :disabled="!teaching?.students.length" @click="exportClassGrades">导出成绩</el-button>
          <el-button
            type="success"
            plain
            :disabled="!selectedStudentIds.length"
            :loading="sendingGrades"
            @click="sendGrades"
          >发送成绩{{ selectedStudentIds.length ? `(${selectedStudentIds.length})` : '' }}</el-button>
          <el-button type="primary" :icon="Plus" @click="showAddDialog()">添加课程</el-button>
        </div>
      </div>

      <div class="grid-card" v-loading="loadingCourses">
        <div v-if="!courses.length" class="grid-hint">
          该班级本学期暂无课程，点击下方空白格子或右上角「添加课程」开始编排
        </div>

        <div class="schedule-grid">
          <!-- 表头 -->
          <div class="grid-row header">
            <div class="cell period-header">节次</div>
            <div class="cell day-header" v-for="d in WEEKDAY_OPTIONS" :key="d.value">{{ d.label }}</div>
          </div>
          <!-- 课表行 -->
          <div class="grid-row" v-for="p in periods" :key="p">
            <div class="cell period-cell">{{ p }}-{{ p+1 }}</div>
            <div
              class="cell day-cell"
              v-for="d in 7" :key="d"
              @click="onCellClick(d, p)"
            >
              <div v-if="getCourseAt(d, p)" class="course-card" @click.stop="showEditDialog(getCourseAt(d, p)!)">
                <div class="course-name">{{ getCourseAt(d, p)!.name }}</div>
                <div class="course-info">{{ getCourseAt(d, p)!.teacher }} | {{ getCourseAt(d, p)!.location }}</div>
                <div class="course-weeks">第{{ getCourseAt(d, p)!.week_start }}-{{ getCourseAt(d, p)!.week_end }}周</div>
                <el-icon class="delete-icon" @click.stop="handleDelete(getCourseAt(d, p)!.id)"><Trash2 /></el-icon>
              </div>
              <div v-else class="empty-cell">+</div>
            </div>
          </div>
        </div>
      </div>

      <section class="teaching-section" v-loading="teachingLoading">
        <div class="teaching-head">
          <div class="teaching-tabs">
            <button :class="{ active: detailTab === 'students' }" @click="detailTab = 'students'">
              学生与成绩
            </button>
            <button :class="{ active: detailTab === 'exams' }" @click="detailTab = 'exams'">
              考试安排
            </button>
          </div>
          <span v-if="teaching" class="teaching-meta">
            {{ teaching.semester_label }} ·
            <el-tag size="small" :type="teaching.semester_ended ? 'info' : 'success'" effect="plain">
              {{ teaching.semester_ended ? '学期已结束' : '学期进行中' }}
            </el-tag>
            · {{ teaching.students.length }} 名学生 · {{ teaching.course_count }} 门课程
          </span>
        </div>

        <template v-if="detailTab === 'students'">
          <div class="student-toolbar">
            <el-checkbox :model-value="allSelected" :indeterminate="someSelected" @change="toggleAll">
              全选
            </el-checkbox>
            <el-input
              v-model="studentKeyword"
              placeholder="搜索学生"
              clearable
              :prefix-icon="Search"
              style="width: 200px"
            />
            <span class="student-summary">
              已出分 <b>{{ gradedTotal }}</b> · 未结束 <b>{{ ongoingTotal }}</b> · 未录入 <b>{{ missingTotal }}</b>
            </span>
          </div>
          <el-table
            :data="filteredStudents"
            size="small"
            empty-text="该班级暂无学生"
            @row-click="openStudent"
          >
            <el-table-column width="46">
              <template #default="{ row }">
                <el-checkbox v-model="selectedStudentIds" :value="row.student_id" @click.stop />
              </template>
            </el-table-column>
            <el-table-column label="学生" min-width="180">
              <template #default="{ row }">
                <div class="stu-cell">
                  <span class="stu-avatar">{{ row.name?.slice(0, 1) }}</span>
                  <button
                    type="button"
                    class="stu-name stu-name-link"
                    @click.stop="openStudentProfile(row)"
                  >{{ row.name }}</button>
                  <span class="stu-no">{{ row.username }}</span>
                </div>
              </template>
            </el-table-column>
            <el-table-column label="已出分" width="80">
              <template #default="{ row }"><b class="num is-graded">{{ row.graded_count }}</b></template>
            </el-table-column>
            <el-table-column label="未结束" width="80">
              <template #default="{ row }"><b class="num is-ongoing">{{ row.ongoing_count }}</b></template>
            </el-table-column>
            <el-table-column label="未录入" width="80">
              <template #default="{ row }"><b class="num is-missing">{{ row.missing_count }}</b></template>
            </el-table-column>
            <el-table-column label="平均分" width="90">
              <template #default="{ row }">
                <span v-if="row.average_score != null" class="avg-chip">{{ row.average_score }}</span>
                <span v-else class="muted">—</span>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="110">
              <template #default="{ row }">
                <el-button link type="primary" @click.stop="openStudent(row)">查看学期成绩</el-button>
              </template>
            </el-table-column>
          </el-table>
        </template>

        <template v-else>
          <div class="student-toolbar">
            <el-button type="primary" size="small" @click="openExam()">新增考试</el-button>
            <el-button size="small" :loading="examImporting" @click="examFileRef?.click()">导入考试</el-button>
            <span class="student-summary">共 {{ classExams.length }} 场考试</span>
          </div>
          <el-table :data="classExams" size="small" v-loading="examsLoading" empty-text="暂无考试安排">
            <el-table-column prop="student_name" label="学生" width="100" />
            <el-table-column prop="course_name" label="课程" min-width="140" show-overflow-tooltip />
            <el-table-column prop="exam_date" label="日期" width="110" />
            <el-table-column label="时间" width="120">
              <template #default="{ row }">{{ row.start_time }} - {{ row.end_time }}</template>
            </el-table-column>
            <el-table-column prop="location" label="地点" min-width="120" show-overflow-tooltip />
            <el-table-column label="操作" width="110">
              <template #default="{ row }">
                <el-button link type="primary" @click="openExam(row)">编辑</el-button>
                <el-button link type="danger" @click="removeExam(row)">删除</el-button>
              </template>
            </el-table-column>
          </el-table>
        </template>
      </section>
    </template>

    <!-- 新增/编辑弹窗 -->
    </template>

    <!-- ══════════ 培养方案 / 重修意向 / 学习平台（原独立页面，页签化整合） ══════════ -->
    <template v-else-if="pageTab === 'curriculum'">
      <CurriculumPage embedded />
    </template>
    <template v-else-if="pageTab === 'retakes'">
      <RetakesPage embedded />
    </template>
    <template v-else-if="pageTab === 'platforms'">
      <PlatformsPage embedded />
    </template>

    <el-dialog v-model="dialogVisible" :title="editingCourse ? '编辑课程' : '新增课程'" width="600px" top="6vh">
      <el-form :model="courseForm" label-width="100px">
        <el-form-item label="课程名称" required><el-input v-model="courseForm.name" placeholder="如：高等数学" /></el-form-item>
        <el-form-item label="授课教师" required><el-input v-model="courseForm.teacher" placeholder="如：张老师" /></el-form-item>
        <el-form-item label="上课地点" required><el-input v-model="courseForm.location" placeholder="如：教学楼A-301" /></el-form-item>
        <el-form-item label="星期" required>
          <el-select v-model="courseForm.day_of_week" placeholder="请选择星期" style="width: 100%">
            <!-- 网格本身是 7 天，下拉也必须给满 7 天：旧版只给周一到周五，
                 周六周日的课在网格里显示得出来、却没法在这里新增或改过去 -->
            <el-option v-for="d in WEEKDAY_OPTIONS" :key="d.value" :label="d.label" :value="d.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="节次">
          <el-select v-model="courseForm.start_period" placeholder="开始节次" style="width: 45% !important; margin-right: 5%">
            <el-option v-for="p in 10" :key="p" :label="`第${p}节`" :value="p" />
          </el-select>
          <span style="line-height: 32px">~</span>
          <el-select v-model="courseForm.end_period" placeholder="结束节次" style="width: 45% !important">
            <el-option v-for="p in 10" :key="p" :label="`第${p}节`" :value="p" />
          </el-select>
        </el-form-item>
        <el-form-item label="周数范围">
          <el-input-number v-model="courseForm.week_start" :min="1" :max="20" style="width: 45% !important; margin-right: 5%" />
          <span style="line-height: 32px">~</span>
          <el-input-number v-model="courseForm.week_end" :min="1" :max="20" style="width: 45% !important" />
        </el-form-item>
        <el-form-item label="学分"><el-input-number v-model="courseForm.credit" :min="0" :max="10" :step="0.5" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" @click="handleSave">保存</el-button>
      </template>
    </el-dialog>

    <!-- 导入弹窗 -->
    <el-dialog v-model="importDialogVisible" title="导入课程表" width="640px">
      <el-form label-width="100px">
        <el-form-item label="目标学院" required>
          <el-select v-model="importCollegeId" placeholder="选择学院" style="width: 100%">
            <el-option v-for="c in colleges" :key="c.id" :label="c.name" :value="c.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="学期" required>
          <el-select v-model="importSemester" placeholder="选择学期" style="width: 100%">
            <el-option v-for="s in semesters" :key="s.value" :label="s.label" :value="s.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="上传文件" required>
          <el-upload
            ref="uploadRef"
            :auto-upload="false"
            :limit="1"
            accept=".xlsx"
            :on-change="onFileChange"
            :on-remove="onFileRemove"
            drag
          >
            <el-icon class="el-icon--upload"><Upload /></el-icon>
            <div class="el-upload__text">拖拽 Excel 文件到此处 或 <em>点击上传</em></div>
            <template #tip>
              <div class="el-upload__tip" style="margin-top: 8px">
                仅支持 .xlsx 格式。表头需包含：班级名称、课程名称、授课教师、上课地点、星期、开始节次、结束节次、开始周、结束周、学分
              </div>
            </template>
          </el-upload>
        </el-form-item>
      </el-form>

      <!-- 导入结果 -->
      <div v-if="importResult" class="import-result">
        <el-alert
          :type="importResult.errors.length > 0 ? 'warning' : 'success'"
          :closable="false"
          show-icon
        >
          <template #title>
            共 {{ importResult.total }} 条，成功 {{ importResult.created }} 条，跳过 {{ importResult.skipped }} 条
            <span v-if="importResult.errors.length">，异常 {{ importResult.errors.length }} 条</span>
          </template>
        </el-alert>
        <div v-if="importResult.unmatched_classes.length" style="margin-top: 8px">
          <span style="color: #e6a23c">未匹配班级：</span>
          <el-tag v-for="cls in importResult.unmatched_classes" :key="cls" size="small" type="warning" style="margin: 2px 4px">{{ cls }}</el-tag>
        </div>
        <div v-if="importResult.errors.length" style="margin-top: 8px; max-height: 150px; overflow-y: auto">
          <div v-for="(err, i) in importResult.errors" :key="i" style="font-size: 12px; color: #f56c6c; margin: 2px 0">
            第{{ err.row }}行: {{ err.msg }}
          </div>
        </div>
      </div>

      <template #footer>
        <el-button @click="importDialogVisible = false">关闭</el-button>
        <el-button type="primary" @click="handleImport" :loading="importLoading">开始导入</el-button>
      </template>
    </el-dialog>

    <!-- 喜鹊儿同步弹窗 -->
    <el-dialog v-model="xiqueDialogVisible" title="喜鹊儿课表同步" width="660px">
      <el-alert
        type="info"
        :closable="false"
        show-icon
        style="margin-bottom: 16px"
        title="从喜鹊儿（青果教务）账号一键拉取课表，自动匹配学号对应的班级并写入课程表"
      />
      <el-form :model="xiqueForm" label-width="100px">
        <el-form-item label="教务地址" required>
          <el-input v-model="xiqueForm.root_url" placeholder="如：https://jwgl.mycc.edu.cn" />
        </el-form-item>
        <el-form-item label="学号" required>
          <el-input v-model="xiqueForm.username" placeholder="喜鹊儿登录学号" />
        </el-form-item>
        <el-form-item label="密码">
          <el-input
            v-model="xiqueForm.password"
            type="password"
            show-password
            :placeholder="xiquePasswordSet ? '已设置密码，留空则保持不变' : '喜鹊儿登录密码'"
          />
        </el-form-item>
        <el-form-item label="学年" required>
          <el-input-number v-model="xiqueForm.school_year" :min="2000" :max="2100" style="width: 160px" />
          <span style="margin-left: 10px; color: #909399; font-size: 12px">起始年份，如 2024 表示 2024-2025 学年</span>
        </el-form-item>
        <el-form-item label="学期">
          <el-radio-group v-model="xiqueForm.term">
            <el-radio :value="0">第一学期</el-radio>
            <el-radio :value="1">第二学期</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item v-if="xiqueSemester" label="目标学期">
          <el-tag type="success" effect="light">{{ xiqueSemester }}</el-tag>
        </el-form-item>
      </el-form>

      <!-- 同步结果 -->
      <div v-if="xiqueResult" style="margin-top: 4px">
        <el-alert :type="xiqueResult.success ? 'success' : 'error'" :closable="false" show-icon>
          <template #title>
            <div style="white-space: pre-line">{{ xiqueResult.message || xiqueResult.error }}</div>
          </template>
        </el-alert>
        <div v-if="xiqueResult.success && xiqueResult.total" style="margin-top: 10px; display: flex; gap: 8px; flex-wrap: wrap">
          <el-tag type="primary">共 {{ xiqueResult.total }} 条</el-tag>
          <el-tag type="success">新增 {{ xiqueResult.created }}</el-tag>
          <el-tag type="warning">更新 {{ xiqueResult.updated }}</el-tag>
          <el-tag type="info">跳过 {{ xiqueResult.skipped }}</el-tag>
        </div>
      </div>

      <template #footer>
        <el-button @click="xiqueDialogVisible = false">关闭</el-button>
        <el-button type="success" plain @click="handleSaveXiqueConfig" :loading="xiqueSaving">保存配置</el-button>
        <el-button type="primary" :loading="xiqueSyncing" @click="handleSyncXique">一键同步</el-button>
      </template>
    </el-dialog>

    <!-- 学期管理弹窗 -->
    <el-dialog v-model="semesterDialogVisible" title="学期管理" width="720px">
      <div class="sem-manage-tip">
        手工配置的学期（含无课程数据）会显示在课程表总览中；已有课程数据的学期自动纳入管理，删除前需先移除其中课程
      </div>

      <!-- 新增表单 -->
      <div class="sem-add-row">
        <el-input v-model="semForm.year" placeholder="学年，如 2026-2027" style="width: 150px" />
        <el-select v-model="semForm.term" style="width: 120px">
          <el-option label="第一学期" :value="1" />
          <el-option label="第二学期" :value="2" />
        </el-select>
        <el-input v-model="semForm.label" placeholder="显示名称（可选，默认自动生成）" style="flex: 1" />
        <el-button type="primary" :loading="semSaving" @click="handleCreateSemester">新增学期</el-button>
      </div>

      <!-- 学期列表 -->
      <el-table v-loading="semLoading" :data="managedSemesters" size="small" class="sem-table">
        <el-table-column label="学期" min-width="120">
          <template #default="{ row }">
            <b>{{ row.value }}</b>
          </template>
        </el-table-column>
        <el-table-column label="显示名称" min-width="180">
          <template #default="{ row }">
            <el-input
              v-if="editingSemId === row.id"
              v-model="semEditLabel"
              size="small"
              style="width: 160px"
            />
            <span v-else>{{ row.label }}</span>
          </template>
        </el-table-column>
        <el-table-column label="课程数" width="86" align="center">
          <template #default="{ row }">
            <el-tag v-if="row.course_count" type="primary" size="small">{{ row.course_count }} 门</el-tag>
            <span v-else style="color: #c0c4cc">—</span>
          </template>
        </el-table-column>
        <el-table-column label="来源" width="104" align="center">
          <template #default="{ row }">
            <el-tag :type="row.managed ? 'success' : 'info'" size="small" effect="plain">
              {{ row.managed ? '手工配置' : '课程数据' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="120" align="right">
          <template #default="{ row }">
            <template v-if="editingSemId === row.id">
              <el-button link type="primary" size="small" @click="handleUpdateSemester(row)">保存</el-button>
              <el-button link size="small" @click="cancelEditSemester">取消</el-button>
            </template>
            <template v-else>
              <el-button v-if="row.managed" link type="primary" size="small" @click="startEditSemester(row)">编辑</el-button>
              <el-button v-if="row.managed" link type="danger" size="small" @click="handleDeleteSemester(row)">删除</el-button>
              <span v-else style="color: #c0c4cc; font-size: 12px">自动</span>
            </template>
          </template>
        </el-table-column>
      </el-table>
    </el-dialog>

    <!-- 学生学期成绩 -->
    <el-drawer
      v-model="studentDrawer"
      :title="activeStudent ? `${activeStudent.name} · 学期成绩` : '学期成绩'"
      size="min(620px, 94vw)"
      append-to-body
    >
      <div v-if="activeStudent" class="student-detail">
        <header class="sd-head">
          <div class="sd-person">
            <span class="sd-avatar">{{ activeStudent.name?.slice(0, 1) }}</span>
            <div>
              <h3>{{ activeStudent.name }}</h3>
              <p>{{ activeStudent.username }} · {{ activeStudent.class_name }}</p>
            </div>
          </div>
          <el-tag :type="teaching?.semester_ended ? 'info' : 'success'" effect="plain">
            {{ teaching?.semester_label }} · {{ teaching?.semester_ended ? '学期已结束' : '学期进行中' }}
          </el-tag>
        </header>

        <div class="sd-kpis">
          <div><span>已出分</span><b>{{ activeStudent.graded_count }}</b></div>
          <div><span>未结束</span><b>{{ activeStudent.ongoing_count }}</b></div>
          <div><span>未录入</span><b>{{ activeStudent.missing_count }}</b></div>
          <div><span>平均分</span><b>{{ activeStudent.average_score ?? '—' }}</b></div>
        </div>

        <div class="sd-section">
          <div class="sd-label">本学期课程</div>
          <div
            v-for="c in activeStudent.courses"
            :key="c.course_name"
            class="sd-course"
            :class="`is-${c.status}`"
          >
            <div class="sd-course-main">
              <b>{{ c.course_name }}</b>
              <span v-if="c.credit">{{ c.credit }} 学分</span>
            </div>
            <div class="sd-course-right">
              <template v-if="c.status === 'graded'">
                <b>{{ c.score }}</b><em>分</em>
                <span v-if="c.gpa">绩点 {{ c.gpa }}</span>
                <span v-if="c.grade_id" class="sd-course-actions">
                  <el-button link type="primary" size="small" @click="openGradeEdit(c)">编辑</el-button>
                  <el-button link type="danger" size="small" @click="removeGrade(c)">删除</el-button>
                </span>
              </template>
              <el-tag v-else :type="c.status === 'ongoing' ? 'success' : 'warning'" effect="plain">
                {{ c.status_label }}
              </el-tag>
            </div>
          </div>
          <el-empty
            v-if="!activeStudent.courses.length"
            description="本学期暂无课程"
            :image-size="50"
          />
        </div>

        <div class="sd-actions">
          <el-button type="primary" :loading="sendingGrades" @click="sendGradesForStudent">
            发送该生成绩
          </el-button>
        </div>
      </div>
    </el-drawer>

    <!-- 单条成绩纠错 -->
    <el-dialog v-model="gradeDialog" title="编辑成绩" width="420px" append-to-body>
      <el-form label-width="72px">
        <el-form-item label="课程">
          <el-input :model-value="gradeForm.course_name" disabled />
        </el-form-item>
        <el-form-item label="分数" required>
          <el-input-number v-model="gradeForm.score" :min="0" :max="100" :precision="1" style="width: 100%" />
        </el-form-item>
        <el-form-item label="学分">
          <el-input-number v-model="gradeForm.credit" :min="0" :max="30" :step="0.5" style="width: 100%" />
        </el-form-item>
        <el-form-item label="绩点">
          <el-input-number v-model="gradeForm.gpa" :min="0" :max="5" :step="0.1" :precision="2" style="width: 100%" />
          <p class="grade-gpa-hint">绩点可随分数手动修正，保存后学生端立即更新</p>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="gradeDialog = false">取消</el-button>
        <el-button type="primary" :loading="gradeSaving" @click="saveGradeEdit">保存</el-button>
      </template>
    </el-dialog>

    <!-- 考试新增/编辑 -->
    <el-dialog
      v-model="examDialog"
      :title="examForm.id ? '编辑考试' : '新增考试'"
      width="500px"
      append-to-body
    >
      <el-form label-width="82px">
        <el-form-item label="学生" required>
          <el-select v-model="examForm.student_id" filterable style="width: 100%">
            <el-option
              v-for="s in teaching?.students || []"
              :key="s.student_id"
              :label="`${s.name} · ${s.username}`"
              :value="s.student_id"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="课程" required>
          <el-input v-model="examForm.course_name" placeholder="课程名称" />
        </el-form-item>
        <el-form-item label="考试日期" required>
          <el-date-picker v-model="examForm.exam_date" type="date" value-format="YYYY-MM-DD" style="width: 100%" />
        </el-form-item>
        <el-form-item label="开始时间">
          <el-time-picker v-model="examForm.start_time" value-format="HH:mm" format="HH:mm" style="width: 100%" />
        </el-form-item>
        <el-form-item label="结束时间">
          <el-time-picker v-model="examForm.end_time" value-format="HH:mm" format="HH:mm" style="width: 100%" />
        </el-form-item>
        <el-form-item label="地点">
          <el-input v-model="examForm.location" placeholder="考场 / 教室" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="examDialog = false">取消</el-button>
        <el-button type="primary" :loading="examSaving" @click="saveExam">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, computed, onMounted, reactive, watch } from 'vue'
import { useRouter, useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Trash2, Upload, Plug, Search, ArrowLeft, Plus, Settings } from 'lucide-vue-next'
import type { College, Major, Course } from '@/types'
import type { UploadFile, UploadInstance } from 'element-plus'
import { getColleges, getMajors } from '@/api/organization'
import CurriculumPage from './CurriculumPage.vue'
import RetakesPage from './RetakesPage.vue'
import PlatformsPage from './PlatformsPage.vue'
import {
  adminGetCourses, adminCreateCourse, adminUpdateCourse, adminDeleteCourse,
  adminGetSemesters, adminImportCourses, adminGetCoursesSummary,
  adminGetXiqueConfig, adminSaveXiqueConfig, adminSyncXique,
  adminGetManagedSemesters, adminCreateSemester, adminUpdateSemester, adminDeleteSemester,
  adminGetClassTeaching, adminNotifyGrades, adminImportGrades,
  adminUpdateGrade, adminDeleteGrade,
  adminGetExams, adminCreateExam, adminUpdateExam, adminDeleteExam, adminImportExams,
  type ScheduleSummaryItem, type ManagedSemester, type ClassTeaching,
  type ClassStudentTeaching, type AdminExam, type ImportResult, type StudentCourseRow,
} from '@/api/academic'


// ─── 组织数据 ─────────────────────────────────────────────
const router = useRouter()
const route = useRoute()
const colleges = ref<College[]>([])
const majors = ref<Major[]>([])
const semesters = ref<{ value: string; label: string }[]>([])

// ─── 筛选与总览 ───────────────────────────────────────────
const filterCollegeId = ref<number | null>(null)
const filterMajorId = ref<number | null>(null)
const filterSemester = ref('')
const searchKeyword = ref('')

const semesterTabs = ref<{ value: string; label: string; schedule_count: number; course_count: number }[]>([])
const schedules = ref<ScheduleSummaryItem[]>([])
const loadingSummary = ref(false)

// ─── 详情模式 ─────────────────────────────────────────────
const activeClassId = ref<number | null>(null)

// ─── 顶级页签：课程安排 / 培养方案 / 重修意向 / 学习平台 ───
const PAGE_TABS = [
  { value: 'courses', label: '课程安排' },
  { value: 'curriculum', label: '培养方案' },
  { value: 'retakes', label: '重修意向' },
  { value: 'platforms', label: '学习平台' },
] as const
type PageTab = (typeof PAGE_TABS)[number]['value']

function resolveInitialPageTab(): PageTab {
  const v = route.query.tab
  return PAGE_TABS.some((t) => t.value === v) ? (v as PageTab) : 'courses'
}

const pageTab = ref<PageTab>(resolveInitialPageTab())

function switchPageTab(v: PageTab) {
  pageTab.value = v
  router.replace({ query: v === 'courses' ? {} : { tab: v } })
}
const courses = ref<Course[]>([])
const loadingCourses = ref(false)

// ─── 班级学生 / 成绩 / 考试 ───────────────────────────────
const teaching = ref<ClassTeaching | null>(null)
const teachingLoading = ref(false)
const detailTab = ref<'students' | 'exams'>('students')
const studentKeyword = ref('')
const selectedStudentIds = ref<number[]>([])
const studentDrawer = ref(false)
const activeStudent = ref<ClassStudentTeaching | null>(null)
const gradeFileRef = ref<HTMLInputElement | null>(null)
const examFileRef = ref<HTMLInputElement | null>(null)
const gradeImporting = ref(false)
const examImporting = ref(false)
const sendingGrades = ref(false)
const classExams = ref<AdminExam[]>([])
const examsLoading = ref(false)
const examDialog = ref(false)
const examSaving = ref(false)
const examForm = reactive({
  id: 0,
  student_id: 0,
  course_name: '',
  exam_date: '',
  start_time: '09:00',
  end_time: '11:00',
  location: '待定',
})

// ─── 单条成绩纠错（学生学期成绩抽屉） ─────────────────────
const gradeDialog = ref(false)
const gradeSaving = ref(false)
const gradeForm = reactive({
  id: 0,
  course_name: '',
  score: 0,
  credit: 0,
  gpa: 0,
})

const periods = [1, 3, 5, 7, 9]

const filteredMajors = computed(() =>
  filterCollegeId.value ? majors.value.filter(m => m.college_id === filterCollegeId.value) : majors.value
)

const keyword = computed(() => searchKeyword.value.trim().toLowerCase())
const matchKeyword = (s: ScheduleSummaryItem) => {
  if (!keyword.value) return true
  const text = `${s.class_name} ${s.college_name || ''} ${s.major_name || ''}`.toLowerCase()
  return text.includes(keyword.value)
}

const scheduledList = computed(() => schedules.value.filter(s => s.course_count > 0 && matchKeyword(s)))
const unscheduledList = computed(() => schedules.value.filter(s => s.course_count === 0 && matchKeyword(s)))
const totalSchedules = computed(() => schedules.value.filter(s => s.course_count > 0).length)
const totalCourses = computed(() => schedules.value.reduce((sum, s) => sum + s.course_count, 0))

const currentClassName = computed(() =>
  schedules.value.find(s => s.class_group_id === activeClassId.value)?.class_name || ''
)
const semesterLabel = computed(() => {
  const t = semesterTabs.value.find(t => t.value === filterSemester.value)
  return t ? t.label : filterSemester.value
})

const filteredStudents = computed(() => {
  const list = teaching.value?.students || []
  const kw = studentKeyword.value.trim().toLowerCase()
  if (!kw) return list
  return list.filter((s) => `${s.name} ${s.username}`.toLowerCase().includes(kw))
})
const allSelected = computed(
  () =>
    filteredStudents.value.length > 0 &&
    filteredStudents.value.every((s) => selectedStudentIds.value.includes(s.student_id)),
)
const someSelected = computed(
  () => selectedStudentIds.value.length > 0 && !allSelected.value,
)
const gradedTotal = computed(() =>
  (teaching.value?.students || []).reduce((sum, s) => sum + s.graded_count, 0),
)
const ongoingTotal = computed(() =>
  (teaching.value?.students || []).reduce((sum, s) => sum + s.ongoing_count, 0),
)
const missingTotal = computed(() =>
  (teaching.value?.students || []).reduce((sum, s) => sum + s.missing_count, 0),
)

function progressPct(s: ScheduleSummaryItem) {
  return Math.round((s.filled_slots / Math.max(s.total_slots, 1)) * 100)
}

// ─── 总览交互 ─────────────────────────────────────────────
async function loadSummary() {
  loadingSummary.value = true
  try {
    const data = await adminGetCoursesSummary({
      semester: filterSemester.value || undefined,
      college_id: filterCollegeId.value || undefined,
      major_id: filterMajorId.value || undefined,
    })
    semesterTabs.value = data.semesters
    schedules.value = data.schedules
    if (data.semesters.length) {
      // 选中的学期不在已有列表中时，跳到最新的一个有数据的学期
      if (!filterSemester.value || !data.semesters.some(t => t.value === filterSemester.value)) {
        filterSemester.value = data.semesters[0].value
        loadingSummary.value = false
        await loadSummary()
        return
      }
    }
  } finally {
    loadingSummary.value = false
  }
}

function onSemesterChange(v: string) {
  if (v === filterSemester.value) return
  filterSemester.value = v
  activeClassId.value = null
  loadSummary()
}

function onCollegeChange() {
  filterMajorId.value = null
  activeClassId.value = null
  loadSummary()
}

function onMajorChange() {
  activeClassId.value = null
  loadSummary()
}

function openSchedule(s: ScheduleSummaryItem) {
  activeClassId.value = s.class_group_id
  courses.value = []
  teaching.value = null
  selectedStudentIds.value = []
  studentKeyword.value = ''
  detailTab.value = 'students'
  studentDrawer.value = false
  activeStudent.value = null
  classExams.value = []
  void loadCourses()
  void loadTeaching()
  void loadClassExams()
}

function backToList() {
  activeClassId.value = null
  teaching.value = null
  selectedStudentIds.value = []
  studentDrawer.value = false
  activeStudent.value = null
  loadSummary()
}

// ─── 课表网格 ─────────────────────────────────────────────
function getCourseAt(day: number, period: number) {
  return courses.value.find(c => c.day_of_week === day && c.start_period <= period && c.end_period >= period)
}

async function loadCourses() {
  if (!activeClassId.value || !filterSemester.value) { courses.value = []; return }
  loadingCourses.value = true
  try {
    const data = await adminGetCourses({ class_group_id: activeClassId.value, semester: filterSemester.value })
    courses.value = data as any
  } finally {
    loadingCourses.value = false
  }
}

async function loadTeaching() {
  if (!activeClassId.value || !filterSemester.value) {
    teaching.value = null
    return
  }
  teachingLoading.value = true
  try {
    const data = await adminGetClassTeaching(activeClassId.value, filterSemester.value)
    teaching.value = data
    const ids = new Set(data.students.map((s) => s.student_id))
    selectedStudentIds.value = selectedStudentIds.value.filter((id) => ids.has(id))
    if (activeStudent.value) {
      activeStudent.value =
        data.students.find((s) => s.student_id === activeStudent.value?.student_id) || null
    }
  } catch {
    ElMessage.error('班级学生与成绩加载失败')
    teaching.value = null
  } finally {
    teachingLoading.value = false
  }
}

async function loadClassExams() {
  if (!activeClassId.value) {
    classExams.value = []
    return
  }
  examsLoading.value = true
  try {
    classExams.value = await adminGetExams({ class_group_id: activeClassId.value })
  } catch {
    ElMessage.error('考试安排加载失败')
    classExams.value = []
  } finally {
    examsLoading.value = false
  }
}

function toggleAll(value: boolean | string | number) {
  selectedStudentIds.value = value
    ? filteredStudents.value.map((s) => s.student_id)
    : []
}

function openStudent(row: ClassStudentTeaching) {
  activeStudent.value = row
  studentDrawer.value = true
}

/** 点击学生姓名进入学生详情页 */
function openStudentProfile(row: ClassStudentTeaching) {
  router.push(`/admin/students/${row.student_id}`)
}

watch(detailTab, (tab) => {
  if (tab === 'exams' && activeClassId.value) void loadClassExams()
})

// ─── 成绩导入 / 导出 / 发送 ───────────────────────────────
function showImportResult(result: ImportResult, label: string) {
  const summary = `共 ${result.total} 行，新增 ${result.created}，更新 ${result.updated}，跳过 ${result.skipped}`
  const warningText = result.warnings_created
    ? `\n学业预警：新增 ${result.warnings_created} 条，更新 ${result.warnings_updated || 0} 条，自动关闭 ${result.warnings_dismissed || 0} 条`
    : ''
  if (result.errors.length) {
    const lines = result.errors.slice(0, 8).map((e) => `第 ${e.row} 行：${e.msg}`).join('\n')
    ElMessageBox.alert(
      `${summary}${warningText}\n\n${lines}${result.errors.length > 8 ? '\n…' : ''}`,
      `${label}完成（有错误）`,
      { confirmButtonText: '知道了' },
    )
  } else {
    ElMessage.success(
      `${label}完成：${summary}${result.warnings_created ? `；学业预警新增 ${result.warnings_created} 条` : ''}`,
    )
  }
}

async function onGradeFile(e: Event) {
  const input = e.target as HTMLInputElement
  const file = input.files?.[0]
  if (!file) return
  const form = new FormData()
  form.append('file', file)
  gradeImporting.value = true
  try {
    const result = await adminImportGrades(form, filterSemester.value || undefined)
    showImportResult(result, '成绩导入')
    await loadSummary()
    if (activeClassId.value) {
      await Promise.all([loadCourses(), loadTeaching()])
    }
  } catch (err: any) {
    ElMessage.error(err?.response?.data?.detail || '成绩导入失败')
  } finally {
    gradeImporting.value = false
    input.value = ''
  }
}

function csvCell(value: unknown) {
  const text = String(value ?? '')
  return /[",\n\r]/.test(text) ? `"${text.replace(/"/g, '""')}"` : text
}

function exportClassGrades() {
  const data = teaching.value
  if (!data) return
  const selected = new Set(selectedStudentIds.value)
  const students = selected.size
    ? data.students.filter((student) => selected.has(student.student_id))
    : data.students
  const lines: string[] = []
  const push = (...cells: unknown[]) => lines.push(cells.map(csvCell).join(','))

  push('学号', '姓名', '班级', '学期', '课程', '成绩', '绩点', '学分', '状态')
  students.forEach((student) => {
    if (!student.courses.length) {
      push(student.username, student.name, student.class_name, data.semester_label, '—', '', '', '', '本学期暂无课程')
      return
    }
    student.courses.forEach((course) => {
      push(
        student.username,
        student.name,
        student.class_name,
        data.semester_label,
        course.course_name,
        course.score ?? '',
        course.gpa ?? '',
        course.credit ?? '',
        course.status_label,
      )
    })
  })

  const blob = new Blob(['\uFEFF' + lines.join('\r\n')], {
    type: 'text/csv;charset=utf-8;',
  })
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  const safeClass = data.class.name.replace(/[\\/:*?"<>|]/g, '_')
  link.href = url
  link.download = `成绩_${safeClass}_${data.semester}.csv`
  link.click()
  URL.revokeObjectURL(url)
}

async function notifyStudents(ids: number[]) {
  if (!ids.length || !filterSemester.value) return
  sendingGrades.value = true
  try {
    const res = await adminNotifyGrades({
      student_ids: ids,
      semester: filterSemester.value,
    })
    ElMessage.success(
      `已发送 ${res.sent} 名学生${res.skipped ? `，跳过 ${res.skipped} 名` : ''}`,
    )
  } catch (err: any) {
    ElMessage.error(err?.response?.data?.detail || '成绩发送失败')
  } finally {
    sendingGrades.value = false
  }
}

async function sendGrades() {
  if (!selectedStudentIds.value.length) {
    ElMessage.warning('请先勾选学生')
    return
  }
  const label = teaching.value?.semester_label || filterSemester.value
  try {
    await ElMessageBox.confirm(
      `将向已选 ${selectedStudentIds.value.length} 名学生发送 ${label} 成绩通知，是否继续？`,
      '发送成绩',
      { type: 'info', confirmButtonText: '发送' },
    )
  } catch {
    return
  }
  await notifyStudents([...selectedStudentIds.value])
}

async function sendGradesForStudent() {
  const student = activeStudent.value
  if (!student) return
  try {
    await ElMessageBox.confirm(
      `向 ${student.name} 发送 ${teaching.value?.semester_label || ''} 成绩通知？`,
      '发送成绩',
      { type: 'info', confirmButtonText: '发送' },
    )
  } catch {
    return
  }
  await notifyStudents([student.student_id])
}

// ─── 成绩纠错：单条编辑 / 删除 ───────────────────────────
function openGradeEdit(row: StudentCourseRow) {
  if (!row.grade_id) return
  Object.assign(gradeForm, {
    id: row.grade_id,
    course_name: row.course_name,
    score: row.score ?? 0,
    credit: row.credit ?? 0,
    gpa: row.gpa ?? 0,
  })
  gradeDialog.value = true
}

async function saveGradeEdit() {
  if (!gradeForm.id) return
  if (!Number.isFinite(gradeForm.score) || gradeForm.score < 0 || gradeForm.score > 100) {
    ElMessage.warning('分数需在 0–100 之间')
    return
  }
  gradeSaving.value = true
  try {
    await adminUpdateGrade(gradeForm.id, {
      score: gradeForm.score,
      credit: Number.isFinite(gradeForm.credit) ? gradeForm.credit : undefined,
      gpa: gradeForm.gpa,
    })
    ElMessage.success('成绩已更新，学生端立即可见')
    gradeDialog.value = false
    await loadTeaching()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '保存失败')
  } finally {
    gradeSaving.value = false
  }
}

async function removeGrade(row: StudentCourseRow) {
  if (!row.grade_id) return
  try {
    await ElMessageBox.confirm(
      `确认删除「${row.course_name}」的成绩记录？删除后学生端将显示为未录入/未结束。`,
      '删除成绩',
      { type: 'warning', confirmButtonText: '删除' },
    )
  } catch {
    return
  }
  try {
    await adminDeleteGrade(row.grade_id)
    ElMessage.success('成绩已删除')
    await loadTeaching()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '删除失败')
  }
}

// ─── 考试 ─────────────────────────────────────────────────
function todayLocal() {
  const d = new Date()
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
}

function openExam(row?: AdminExam) {
  if (row) {
    Object.assign(examForm, {
      id: row.id,
      student_id: row.student_id,
      course_name: row.course_name,
      exam_date: row.exam_date,
      start_time: row.start_time,
      end_time: row.end_time,
      location: row.location,
    })
  } else {
    Object.assign(examForm, {
      id: 0,
      student_id: teaching.value?.students[0]?.student_id || 0,
      course_name: '',
      exam_date: todayLocal(),
      start_time: '09:00',
      end_time: '11:00',
      location: '待定',
    })
  }
  examDialog.value = true
}

async function saveExam() {
  if (!examForm.student_id || !examForm.course_name.trim() || !examForm.exam_date) {
    ElMessage.warning('请填写学生、课程和考试日期')
    return
  }
  examSaving.value = true
  try {
    const payload = {
      student_id: examForm.student_id,
      course_name: examForm.course_name.trim(),
      exam_date: examForm.exam_date,
      start_time: examForm.start_time,
      end_time: examForm.end_time,
      location: examForm.location || '待定',
    }
    if (examForm.id) await adminUpdateExam(examForm.id, payload)
    else await adminCreateExam(payload)
    ElMessage.success('已保存')
    examDialog.value = false
    await loadClassExams()
  } catch (err: any) {
    ElMessage.error(err?.response?.data?.detail || '保存失败')
  } finally {
    examSaving.value = false
  }
}

async function removeExam(row: AdminExam) {
  try {
    await ElMessageBox.confirm(
      `删除 ${row.student_name || row.student_no} 的「${row.course_name}」考试安排？`,
      '删除确认',
      { type: 'warning' },
    )
  } catch {
    return
  }
  try {
    await adminDeleteExam(row.id)
    ElMessage.success('已删除')
    await loadClassExams()
  } catch (err: any) {
    ElMessage.error(err?.response?.data?.detail || '删除失败')
  }
}

async function onExamFile(e: Event) {
  const input = e.target as HTMLInputElement
  const file = input.files?.[0]
  if (!file) return
  const form = new FormData()
  form.append('file', file)
  examImporting.value = true
  try {
    const result = await adminImportExams(form)
    showImportResult(result, '考试导入')
    await loadClassExams()
  } catch (err: any) {
    ElMessage.error(err?.response?.data?.detail || '考试导入失败')
  } finally {
    examImporting.value = false
    input.value = ''
  }
}

// ─── 新增/编辑 ─────────────────────────────────────────────
/** 星期下拉选项：与网格表头（一~日）保持同一份定义，避免两处各写一遍导致不一致 */
const WEEKDAY_OPTIONS = [
  { value: 1, label: '周一' },
  { value: 2, label: '周二' },
  { value: 3, label: '周三' },
  { value: 4, label: '周四' },
  { value: 5, label: '周五' },
  { value: 6, label: '周六' },
  { value: 7, label: '周日' },
]
const dialogVisible = ref(false)
const editingCourse = ref<Course | null>(null)
const courseForm = ref({
  name: '', teacher: '', location: '',
  day_of_week: 1, start_period: 1, end_period: 2,
  week_start: 1, week_end: 16, credit: 2,
})

function showAddDialog(day?: number, period?: number) {
  editingCourse.value = null
  courseForm.value = {
    name: '', teacher: '', location: '',
    day_of_week: day || 1, start_period: period || 1, end_period: (period || 1) + 1,
    week_start: 1, week_end: 16, credit: 2,
  }
  dialogVisible.value = true
}

function showEditDialog(course: Course) {
  editingCourse.value = course
  courseForm.value = {
    name: course.name, teacher: course.teacher, location: course.location,
    day_of_week: course.day_of_week, start_period: course.start_period, end_period: course.end_period,
    week_start: course.week_start, week_end: course.week_end, credit: course.credit || 2,
  }
  dialogVisible.value = true
}

function onCellClick(day: number, period: number) {
  if (!getCourseAt(day, period)) {
    showAddDialog(day, period)
  }
}

async function handleSave() {
  if (!activeClassId.value) return
  const data = {
    ...courseForm.value,
    class_group_id: activeClassId.value,
    semester: filterSemester.value,
  }
  try {
    if (editingCourse.value) {
      await adminUpdateCourse(editingCourse.value.id, data)
      ElMessage.success('修改成功')
    } else {
      await adminCreateCourse(data)
      ElMessage.success('新增成功')
    }
    dialogVisible.value = false
    loadCourses()
    loadSummary()
  } catch (e: any) {
    ElMessage.error(e.response?.data?.detail || '操作失败')
  }
}

async function handleDelete(id: number) {
  try {
    await ElMessageBox.confirm('确认删除该课程？', '提示', { type: 'warning' })
    await adminDeleteCourse(id)
    ElMessage.success('删除成功')
    loadCourses()
    loadSummary()
  } catch (e: any) {
    if (e !== 'cancel' && e !== 'close') ElMessage.error(e.response?.data?.detail || '删除失败')
  }
}

// ─── 导入 ─────────────────────────────────────────────
const importDialogVisible = ref(false)
const importCollegeId = ref<number | null>(null)
const importSemester = ref('')
const importFile = ref<File | null>(null)
const importLoading = ref(false)
const importResult = ref<any>(null)
const uploadRef = ref<UploadInstance>()

function showImportDialog() {
  importCollegeId.value = filterCollegeId.value
  importSemester.value = filterSemester.value
  importFile.value = null
  importResult.value = null
  uploadRef.value?.clearFiles()
  importDialogVisible.value = true
}

function onFileChange(file: UploadFile) {
  importFile.value = file.raw || null
}

function onFileRemove() {
  importFile.value = null
}

async function handleImport() {
  if (!importCollegeId.value) { ElMessage.warning('请选择目标学院'); return }
  if (!importSemester.value) { ElMessage.warning('请选择学期'); return }
  if (!importFile.value) { ElMessage.warning('请上传课程表文件'); return }

  importLoading.value = true
  importResult.value = null
  try {
    const fd = new FormData()
    fd.append('file', importFile.value)
    const res = await adminImportCourses(fd, {
      college_id: importCollegeId.value,
      semester: importSemester.value,
    })
    importResult.value = res
    ElMessage.success(`导入完成：成功 ${(res as any).created} 条`)
    loadSummary()
    if (filterSemester.value && activeClassId.value) {
      loadCourses()
    }
  } catch (e: any) {
    ElMessage.error(e.response?.data?.detail || '导入失败')
  } finally {
    importLoading.value = false
  }
}

// ─── 喜鹊儿同步 ─────────────────────────────────────
const xiqueDialogVisible = ref(false)
const xiqueSaving = ref(false)
const xiqueSyncing = ref(false)
const xiquePasswordSet = ref(false)
const xiqueSemester = ref('')
const xiqueResult = ref<{ success: boolean; message?: string; error?: string; total?: number; created?: number; updated?: number; skipped?: number } | null>(null)
const xiqueForm = ref({
  root_url: '',
  username: '',
  password: '',
  school_year: new Date().getFullYear(),
  term: new Date().getMonth() >= 7 ? 1 : 0,
})

async function showXiqueDialog() {
  xiqueResult.value = null
  xiqueForm.value.password = ''
  try {
    const cfg = await adminGetXiqueConfig()
    xiqueForm.value.root_url = cfg.root_url
    xiqueForm.value.username = cfg.username
    xiquePasswordSet.value = cfg.password_set
    xiqueSemester.value = cfg.semester
    if (cfg.school_year >= 2000) xiqueForm.value.school_year = cfg.school_year
    if (cfg.term === 0 || cfg.term === 1) xiqueForm.value.term = cfg.term
    if (cfg.hint && !cfg.root_url) ElMessage.info(cfg.hint)
  } catch (e: any) {
    ElMessage.error(e.response?.data?.detail || '读取配置失败')
  }
  xiqueDialogVisible.value = true
}

async function handleSaveXiqueConfig() {
  if (!xiqueForm.value.root_url.trim()) { ElMessage.warning('请填写教务地址'); return }
  if (!xiqueForm.value.username.trim()) { ElMessage.warning('请填写学号'); return }
  xiqueSaving.value = true
  try {
    const payload: any = {
      root_url: xiqueForm.value.root_url,
      username: xiqueForm.value.username,
      school_year: xiqueForm.value.school_year,
      term: xiqueForm.value.term,
    }
    if (xiqueForm.value.password) payload.password = xiqueForm.value.password
    const cfg = await adminSaveXiqueConfig(payload)
    xiquePasswordSet.value = cfg.password_set
    xiqueSemester.value = cfg.semester
    xiqueForm.value.password = ''
    ElMessage.success('配置已保存')
  } catch (e: any) {
    ElMessage.error(e.response?.data?.detail || '保存失败')
  } finally {
    xiqueSaving.value = false
  }
}

async function handleSyncXique() {
  if (!xiqueForm.value.root_url.trim()) { ElMessage.warning('请填写教务地址'); return }
  if (!xiqueForm.value.username.trim()) { ElMessage.warning('请填写学号'); return }
  if (!xiquePasswordSet.value && !xiqueForm.value.password) { ElMessage.warning('请填写密码'); return }
  xiqueSyncing.value = true
  xiqueResult.value = null
  try {
    const payload: any = {
      root_url: xiqueForm.value.root_url,
      username: xiqueForm.value.username,
      school_year: xiqueForm.value.school_year,
      term: xiqueForm.value.term,
    }
    if (xiqueForm.value.password) payload.password = xiqueForm.value.password
    const res = await adminSyncXique(payload)
    xiqueResult.value = { success: true, message: res.message, total: res.total, created: res.created, updated: res.updated, skipped: res.skipped }
    xiqueSemester.value = res.semester
    xiquePasswordSet.value = true
    xiqueForm.value.password = ''
    // 同步成功后刷新总览与当前课表
    loadSummary()
    if (filterSemester.value && activeClassId.value) loadCourses()
  } catch (e: any) {
    xiqueResult.value = { success: false, error: e.response?.data?.detail || '同步失败，请检查网络或教务信息' }
  } finally {
    xiqueSyncing.value = false
  }
}

// ─── 学期管理 ─────────────────────────────────────
const semesterDialogVisible = ref(false)
const managedSemesters = ref<ManagedSemester[]>([])
const semLoading = ref(false)
const semSaving = ref(false)
const semForm = ref({ year: '', term: 1, label: '' })
const editingSemId = ref(-1)  // -1 表示当前无编辑；null 与课程数据行（id=null）冲突，故不可用
const semEditLabel = ref('')

async function showSemesterDialog() {
  semesterDialogVisible.value = true
  semForm.value = { year: '', term: 1, label: '' }
  editingSemId.value = -1
  await loadManagedSemesters()
}

async function loadManagedSemesters() {
  semLoading.value = true
  try {
    managedSemesters.value = await adminGetManagedSemesters()
  } catch (e: any) {
    ElMessage.error(e.response?.data?.detail || '加载学期列表失败')
  } finally {
    semLoading.value = false
  }
}

async function handleCreateSemester() {
  const year = semForm.value.year.trim()
  if (!/^\d{4}-\d{4}$/.test(year)) { ElMessage.warning('学年格式不正确，示例：2026-2027'); return }
  semSaving.value = true
  try {
    const payload: { year: string; term: number; label?: string } = { year, term: semForm.value.term }
    if (semForm.value.label.trim()) payload.label = semForm.value.label.trim()
    await adminCreateSemester(payload)
    ElMessage.success('新增学期成功')
    semForm.value = { year: '', term: 1, label: '' }
    await loadManagedSemesters()
    loadSummary()
  } catch (e: any) {
    ElMessage.error(e.response?.data?.detail || '新增失败')
  } finally {
    semSaving.value = false
  }
}

function startEditSemester(row: ManagedSemester) {
  editingSemId.value = row.id!
  semEditLabel.value = row.label
}

function cancelEditSemester() {
  editingSemId.value = -1
}

async function handleUpdateSemester(row: ManagedSemester) {
  if (!semEditLabel.value.trim()) { ElMessage.warning('显示名称不能为空'); return }
  try {
    await adminUpdateSemester(row.id!, { label: semEditLabel.value.trim() })
    ElMessage.success('保存成功')
    editingSemId.value = -1
    await loadManagedSemesters()
    loadSummary()
  } catch (e: any) {
    ElMessage.error(e.response?.data?.detail || '保存失败')
  }
}

async function handleDeleteSemester(row: ManagedSemester) {
  try {
    await ElMessageBox.confirm(
      `确认删除学期「${row.value}」？删除后其将不再出现在课程表总览的学期列表中。`,
      '提示', { type: 'warning' }
    )
    await adminDeleteSemester(row.id!)
    ElMessage.success('删除成功')
    await loadManagedSemesters()
    loadSummary()
  } catch (e: any) {
    if (e !== 'cancel' && e !== 'close') ElMessage.error(e.response?.data?.detail || '删除失败')
  }
}

// ─── 加载 ─────────────────────────────────────────────
async function loadSemesters() {
  try {
    const data = await adminGetSemesters()
    semesters.value = data as any
    if (semesters.value.length > 0 && !filterSemester.value) {
      filterSemester.value = semesters.value[0].value
    }
  } catch {
    semesters.value = [
      { value: '2025-2026-1', label: '2025-2026 第一学期' },
      { value: '2025-2026-2', label: '2025-2026 第二学期' },
    ]
    filterSemester.value = semesters.value[0].value
  }
}

onMounted(async () => {
  const [c, m] = await Promise.all([getColleges(), getMajors()])
  colleges.value = c as any
  majors.value = m as any
  loadSemesters()
  loadSummary()
})
</script>

<style scoped>
/* ══════════ 顶级页签：课程安排 / 培养方案 / 重修意向 / 学习平台 ══════════ */
.page-tabs {
  display: inline-flex; gap: 4px; padding: 4px; margin-bottom: 12px;
  background: #f1f5f9; border-radius: 10px;
}
.page-tab {
  padding: 6px 16px; border: 0; border-radius: 8px; background: transparent;
  color: #64748b; font-family: inherit; font-size: 13px; cursor: pointer;
  transition: background 0.15s ease, color 0.15s ease;
}
.page-tab:hover { color: #2563eb; }
.page-tab.active { background: #fff; color: #111318; font-weight: 600; box-shadow: 0 1px 3px rgba(15, 23, 42, 0.08); }

/* ══════════ 顶级工具栏：紧凑单行 ══════════ */
.toolbar {
  display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap;
  background: #fff; border: 1px solid #eef2f7; border-radius: 10px;
  padding: 6px 16px; margin-bottom: 0;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.04);
}
.toolbar-left { display: flex; align-items: baseline; gap: 10px; min-width: 0; }
.toolbar h2 { margin: 0; font-size: 16px; color: #1e293b; white-space: nowrap; }
.toolbar-summary { font-size: 12px; color: #64748b; white-space: nowrap; }
.toolbar-summary b { color: #2563eb; font-weight: 600; }
.toolbar-actions { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.search-input { width: 170px; }

/* ══════════ 学期分页 ══════════ */
.semester-tabs { display: flex; gap: 8px; flex-wrap: wrap; margin-bottom: 4px; }
.sem-tab {
  display: inline-flex; align-items: center; gap: 6px;
  padding: 6px 14px; border-radius: 999px;
  border: 1px solid #e2e8f0; background: #fff;
  color: #475569; font-size: 13px; cursor: pointer;
  transition: all 0.15s ease;
}
.sem-tab:hover { border-color: #bfdbfe; color: #2563eb; }
.sem-tab.active { background: #2563eb; border-color: #2563eb; color: #fff; font-weight: 600; }
.sem-count {
  font-size: 11px; line-height: 1; padding: 3px 6px; border-radius: 999px;
  background: #eef2f7; color: #64748b;
}
.sem-tab.active .sem-count { background: rgba(255, 255, 255, 0.22); color: #fff; }

/* ══════════ 总览区块 ══════════ */
.schedule-section { margin-bottom: 18px; }
.section-head { display: flex; align-items: center; gap: 8px; margin-bottom: 10px; }
.section-title { font-size: 14px; font-weight: 600; color: #334155; }
.section-count {
  font-size: 12px; font-weight: 600; color: #2563eb;
  background: #eff6ff; border: 1px solid #dbeafe;
  padding: 0 8px; border-radius: 999px;
}
.section-count.muted { color: #64748b; background: #f1f5f9; border-color: #e2e8f0; }

.card-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(250px, 1fr)); gap: 12px; }
.schedule-card {
  background: #fff; border: 1px solid #eef2f7; border-radius: 10px;
  padding: 14px 16px; cursor: pointer;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.04);
  transition: all 0.18s ease;
}
.schedule-card:hover {
  transform: translateY(-2px);
  box-shadow: 0 8px 20px rgba(15, 23, 42, 0.09);
  border-color: #bfdbfe;
}
.card-top { display: flex; justify-content: space-between; align-items: center; gap: 8px; }
.class-name { font-size: 15px; font-weight: 700; color: #1e293b; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.course-badge {
  font-size: 12px; font-weight: 600; color: #2563eb;
  background: #eff6ff; border: 1px solid #dbeafe;
  padding: 1px 8px; border-radius: 999px; flex-shrink: 0;
}
.card-meta {
  font-size: 12px; color: #64748b; margin-top: 4px;
  overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
}
.card-progress { display: flex; align-items: center; gap: 10px; margin-top: 12px; }
.progress-track { flex: 1; height: 6px; border-radius: 3px; background: #eef2f7; overflow: hidden; }
.progress-fill { height: 100%; border-radius: 3px; background: #3b82f6; transition: width 0.3s ease; }
.progress-text { font-size: 11px; color: #94a3b8; flex-shrink: 0; }
.card-foot { display: flex; justify-content: space-between; margin-top: 8px; font-size: 11px; color: #94a3b8; }

/* 未编排班级 */
.unscheduled-list {
  background: #fff; border: 1px solid #eef2f7; border-radius: 10px; overflow: hidden;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.04);
}
.unscheduled-item {
  display: flex; align-items: center; gap: 12px;
  padding: 10px 16px; border-bottom: 1px solid #f1f5f9;
}
.unscheduled-item:last-child { border-bottom: none; }
.u-name { font-size: 13px; font-weight: 600; color: #334155; min-width: 110px; flex-shrink: 0; }
.u-meta {
  flex: 1; font-size: 12px; color: #94a3b8;
  overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
}

.card-skeleton, .empty-wrap {
  background: #fff; border: 1px solid #eef2f7; border-radius: 10px;
  padding: 20px; box-shadow: 0 1px 2px rgba(15, 23, 42, 0.04);
}

/* ══════════ 详情模式 ══════════ */
.detail-bar {
  display: flex; align-items: center; gap: 4px;
  background: #fff; border: 1px solid #eef2f7; border-radius: 10px;
  padding: 8px 14px; margin-bottom: 12px;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.04);
  flex-wrap: wrap; row-gap: 8px;
}
.detail-title { display: flex; align-items: baseline; gap: 10px; flex: 1; min-width: 0; margin-left: 4px; }
.detail-class { font-size: 16px; font-weight: 700; color: #1e293b; white-space: nowrap; }
.detail-sem { font-size: 12px; color: #64748b; white-space: nowrap; }
.detail-sem b { color: #2563eb; }
.detail-actions { display: flex; align-items: center; gap: 8px; flex-shrink: 0; flex-wrap: wrap; justify-content: flex-end; }

.grid-card {
  background: #fff; border: 1px solid #eef2f7; border-radius: 10px;
  padding: 16px; box-shadow: 0 1px 2px rgba(15, 23, 42, 0.04);
}

/* 班级学生 / 成绩 / 考试 */
.teaching-section {
  margin-top: 14px;
  padding: 16px;
  background: #fff;
  border: 1px solid #eef2f7;
  border-radius: 12px;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.04);
}
.teaching-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 12px;
  flex-wrap: wrap;
}
.teaching-tabs {
  display: inline-flex;
  padding: 3px;
  border-radius: 999px;
  background: #f1f5f9;
}
.teaching-tabs button {
  padding: 5px 14px;
  border: 0;
  border-radius: 999px;
  background: transparent;
  color: #64748b;
  font-family: inherit;
  font-size: 12px;
  cursor: pointer;
}
.teaching-tabs button.active {
  background: #fff;
  color: #111318;
  font-weight: 600;
  box-shadow: 0 1px 3px rgba(15, 23, 42, 0.08);
}
.teaching-meta { color: #94a3b8; font-size: 11px; }
.student-toolbar {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 10px;
  flex-wrap: wrap;
}
.student-summary { margin-left: auto; color: #94a3b8; font-size: 11px; }
.student-summary b { color: #111318; }
.stu-cell { display: flex; align-items: center; gap: 8px; }
.stu-avatar {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 26px;
  height: 26px;
  border-radius: 50%;
  background: #eff4ff;
  color: #2563eb;
  font-size: 11px;
  font-weight: 600;
}
.stu-name { color: #1f2937; font-size: 12.5px; font-weight: 600; }
.stu-name-link {
  padding: 0;
  border: 0;
  background: transparent;
  font-family: inherit;
  cursor: pointer;
}
.stu-name-link:hover { color: #2563eb; text-decoration: underline; }
.stu-no { color: #9aa0a6; font-size: 10.5px; }
.num { font-size: 13px; }
.num.is-graded { color: #16a34a; }
.num.is-ongoing { color: #2563eb; }
.num.is-missing { color: #d97706; }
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
.muted { color: #b0b8c4; font-size: 11px; }

/* 学生学期成绩 */
.student-detail { padding: 0 4px 12px; }
.sd-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 14px;
}
.sd-person { display: flex; align-items: center; gap: 10px; }
.sd-avatar {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 42px;
  height: 42px;
  border-radius: 50%;
  background: linear-gradient(135deg, #4d6bfe, #60a5fa);
  color: #fff;
  font-size: 17px;
  font-weight: 600;
}
.sd-person h3 { margin: 0; color: #111318; font-size: 17px; }
.sd-person p { margin: 4px 0 0; color: #8a94a6; font-size: 11px; }
.sd-kpis {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  padding: 10px 0;
  border-top: 1px solid #f1f5f9;
  border-bottom: 1px solid #f1f5f9;
  margin-bottom: 14px;
}
.sd-kpis > div {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 0 12px;
  border-left: 1px solid #f1f5f9;
}
.sd-kpis > div:first-child { padding-left: 0; border-left: 0; }
.sd-kpis span { color: #9aa0a6; font-size: 9.5px; }
.sd-kpis b { color: #111318; font-size: 18px; line-height: 1.1; }
.sd-label { margin-bottom: 8px; color: #9aa0a6; font-size: 10px; }
.sd-course {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 10px 0;
  border-bottom: 1px solid #f5f7fa;
}
.sd-course:last-child { border-bottom: 0; }
.sd-course-main { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.sd-course-main b { color: #1f2937; font-size: 12.5px; }
.sd-course-main span { color: #9aa0a6; font-size: 10px; }
.sd-course-right { display: flex; align-items: baseline; gap: 4px; flex-shrink: 0; }
.sd-course-right b { color: #111318; font-size: 16px; }
.sd-course-right em { color: #6b7280; font-size: 10px; font-style: normal; }
.sd-course-right span { margin-left: 6px; color: #9aa0a6; font-size: 10px; }
.sd-course-actions { display: inline-flex; align-items: center; gap: 2px; margin-left: 8px; }
.sd-course-actions :deep(.el-button) { font-size: 11px; }
.sd-course-actions > span { margin-left: 0; }
.grade-gpa-hint { margin: 4px 0 0; font-size: 11px; color: #9aa0a6; line-height: 1.3; }
.sd-actions { display: flex; justify-content: flex-end; margin-top: 14px; }
.sd-actions :deep(.el-button) { border-radius: 999px; }
.grid-hint {
  display: flex; align-items: center; gap: 6px;
  font-size: 12px; color: #94a3b8; margin-bottom: 12px;
}
.grid-hint::before { content: ''; width: 6px; height: 6px; border-radius: 50%; background: #93c5fd; flex-shrink: 0; }

/* 课表网格 */
.schedule-grid { border: 1px solid #e4e7ed; border-radius: 8px; overflow: hidden; }
.grid-row { display: flex; }
.grid-row.header { background: #f5f7fa; font-weight: 600; }
.cell {
  flex: 1; min-height: 40px;
  display: flex; align-items: center; justify-content: center;
  border-right: 1px solid #e4e7ed; border-bottom: 1px solid #e4e7ed; padding: 3px;
}
.cell:last-child { border-right: none; }
.period-header, .period-cell { width: 64px; flex: none; font-size: 12px; color: #666; }
.day-header { font-size: 13px; }
.day-cell { cursor: pointer; position: relative; min-height: 64px; align-items: stretch; justify-content: stretch; }
.day-cell:hover { background: #f0f9ff; }
.empty-cell { color: #cbd5e1; font-size: 16px; width: 100%; text-align: center; padding-top: 14px; }
.course-card {
  background: #3b82f6;
  color: #fff; border-radius: 4px; padding: 4px 6px;
  width: 100%; cursor: pointer; position: relative;
}
.course-name { font-weight: 600; font-size: 12px; margin-bottom: 1px; }
.course-info { font-size: 10px; opacity: 0.9; }
.course-weeks { font-size: 10px; opacity: 0.7; margin-top: 1px; }
.delete-icon { position: absolute; top: 1px; right: 1px; cursor: pointer; opacity: 0; transition: opacity 0.2s; }
.course-card:hover .delete-icon { opacity: 1; }

.import-result { margin-top: 12px; }

/* ══════════ 学期管理弹窗 ══════════ */
.sem-manage-tip {
  font-size: 12px; color: #64748b; background: #f8fafc;
  border: 1px solid #eef2f7; border-radius: 8px;
  padding: 8px 12px; margin-bottom: 12px;
}
.sem-add-row {
  display: flex; align-items: center; gap: 8px; flex-wrap: wrap;
  background: #f8fafc; border: 1px solid #eef2f7; border-radius: 8px;
  padding: 10px 12px;
}
.sem-table { margin-top: 12px; }

/* ══════════ 响应式 ══════════ */
@media (max-width: 768px) {
  .toolbar { padding: 10px 12px; }
  .toolbar-summary { display: none; }
  .search-input { width: 120px; }
  .detail-title { flex-direction: column; align-items: flex-start; gap: 2px; }
  .detail-actions { flex-direction: column; align-items: stretch; }
}

/* ══════════ 调课 / 增课审批面板 ══════════ */
.change-panel {
  background: #fff; border: 1px solid #fde3c8; border-radius: 10px;
  padding: 10px 16px 12px; margin-bottom: 4px;
}
.change-panel.is-empty { border-color: #eef2f7; }
.cp-head { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.cp-title { font-size: 14px; font-weight: 600; color: #1e293b; display: inline-flex; align-items: center; gap: 6px; }
.cp-badge {
  min-width: 18px; height: 18px; padding: 0 5px; border-radius: 99px;
  background: #f97316; color: #fff; font-size: 11px; font-weight: 700;
  display: inline-flex; align-items: center; justify-content: center;
}
.cp-sub { font-size: 12px; color: #94a3b8; }
.cp-actions { margin-left: auto; display: flex; gap: 4px; }
.cp-list { display: flex; flex-direction: column; gap: 8px; margin-top: 10px; }
.cp-item {
  display: flex; align-items: flex-start; gap: 12px;
  border: 1px solid #f1f5f9; border-radius: 8px; padding: 10px 12px; background: #fffdfa;
}
.cp-item-main { flex: 1; min-width: 0; }
.cp-item-hd { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.cp-kind {
  font-size: 11px; font-weight: 700; border-radius: 4px; padding: 1px 6px;
  background: #eff6ff; color: #2563eb; white-space: nowrap;
}
.cp-kind.is-add { background: #ecfdf5; color: #059669; }
.cp-name { font-size: 13.5px; color: #1e293b; }
.cp-class { font-size: 12px; color: #64748b; }
.cp-when { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; margin-top: 5px; font-size: 12.5px; color: #475569; }
.cp-origin { text-decoration: line-through; color: #94a3b8; }
.cp-arrow { color: #cbd5e1; }
.cp-target { font-weight: 600; color: #1e293b; }
.cp-loc { color: #64748b; }
.cp-meta { margin-top: 4px; font-size: 11.5px; color: #94a3b8; }
.cp-reason { margin-top: 5px; font-size: 12px; color: #475569; line-height: 1.6; }
.cp-conflict {
  margin-top: 6px; font-size: 12px; color: #b45309;
  background: #fffbeb; border: 1px solid #fde68a; border-radius: 6px; padding: 5px 8px; line-height: 1.6;
}
.cp-item-ops { display: flex; gap: 6px; flex: 0 0 auto; }
.cp-table-wrap { margin-top: 10px; }

@media (max-width: 767px) {
  .cp-item { flex-direction: column; }
  .cp-item-ops { width: 100%; justify-content: flex-end; }
}
</style>