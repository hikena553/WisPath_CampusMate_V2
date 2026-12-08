<template>
  <div class="grades-page">
    <div class="grades-head">
      <div>
        <h1>成绩与考试</h1>
        <p>导入教务成绩、维护考试安排；学生端成绩/GPA 分析会立即使用这些数据</p>
      </div>
      <div class="grades-head-actions">
        <input ref="gradeFileRef" type="file" accept=".xlsx,.xls,.csv" hidden @change="onGradeFile" />
        <input ref="examFileRef" type="file" accept=".xlsx,.xls,.csv" hidden @change="onExamFile" />
        <el-button :loading="importing" @click="gradeFileRef?.click()">导入成绩</el-button>
        <el-button :loading="importing" @click="examFileRef?.click()">导入考试</el-button>
        <el-button type="primary" :icon="Plus" @click="openExam()">新增考试</el-button>
      </div>
    </div>

    <div class="grades-toolbar">
      <el-input v-model="semester" placeholder="学期筛选，如 2026-2027-1" clearable style="width: 230px" />
      <el-input v-model="keyword" placeholder="学号 / 姓名 / 课程" clearable style="width: 230px" />
      <el-button @click="loadGrades">查询</el-button>
      <span class="grades-count">{{ tab === 'grades' ? grades.length : exams.length }} 条</span>
    </div>

    <el-tabs v-model="tab" class="grades-tabs">
      <el-tab-pane label="成绩" name="grades">
        <el-table :data="grades" v-loading="loading" stripe empty-text="暂无成绩数据，先导入 Excel">
          <el-table-column prop="student_no" label="学号" width="120" />
          <el-table-column prop="student_name" label="姓名" width="100" />
          <el-table-column prop="course_name" label="课程" min-width="180" />
          <el-table-column prop="semester" label="学期" width="140" />
          <el-table-column prop="score" label="成绩" width="80" />
          <el-table-column prop="credit" label="学分" width="80" />
          <el-table-column prop="gpa" label="绩点" width="80" />
          <el-table-column label="操作" width="90" fixed="right">
            <template #default="{ row }">
              <el-button link type="danger" @click="removeGrade(row)">删除</el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-tab-pane>

      <el-tab-pane label="考试" name="exams">
        <el-table :data="exams" v-loading="loading" stripe empty-text="暂无考试安排，先导入或新增">
          <el-table-column prop="student_no" label="学号" width="120" />
          <el-table-column prop="student_name" label="姓名" width="100" />
          <el-table-column prop="course_name" label="课程" min-width="180" />
          <el-table-column prop="exam_date" label="日期" width="120" />
          <el-table-column label="时间" width="130">
            <template #default="{ row }">{{ row.start_time }} - {{ row.end_time }}</template>
          </el-table-column>
          <el-table-column prop="location" label="地点" min-width="140" />
          <el-table-column label="操作" width="130" fixed="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="openExam(row)">编辑</el-button>
              <el-button link type="danger" @click="removeExam(row)">删除</el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-tab-pane>
    </el-tabs>

    <el-dialog v-model="examDialog" :title="examForm.id ? '编辑考试' : '新增考试'" width="480px">
      <el-form label-width="82px">
        <el-form-item label="学生 ID">
          <el-input-number v-model="examForm.student_id" :min="1" :disabled="Boolean(examForm.id)" style="width: 100%" />
        </el-form-item>
        <el-form-item label="课程">
          <el-input v-model="examForm.course_name" placeholder="课程名称" />
        </el-form-item>
        <el-form-item label="考试日期">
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
        <el-button type="primary" :loading="saving" @click="saveExam">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus } from '@element-plus/icons-vue'
import {
  adminCreateExam,
  adminDeleteExam,
  adminDeleteGrade,
  adminGetExams,
  adminGetGrades,
  adminImportExams,
  adminImportGrades,
  adminUpdateExam,
  type AdminExam,
  type AdminGrade,
  type ImportResult,
} from '@/api/academic'

const tab = ref<'grades' | 'exams'>('grades')
const grades = ref<AdminGrade[]>([])
const exams = ref<AdminExam[]>([])
const loading = ref(false)
const importing = ref(false)
const saving = ref(false)
const semester = ref('')
const keyword = ref('')
const gradeFileRef = ref<HTMLInputElement | null>(null)
const examFileRef = ref<HTMLInputElement | null>(null)
const examDialog = ref(false)

const examForm = reactive({
  id: 0,
  student_id: 1,
  course_name: '',
  exam_date: '',
  start_time: '09:00',
  end_time: '11:00',
  location: '待定',
})

async function loadGrades() {
  loading.value = true
  try {
    grades.value = await adminGetGrades({
      semester: semester.value || undefined,
      keyword: keyword.value || undefined,
    })
  } catch {
    ElMessage.error('成绩加载失败')
  } finally {
    loading.value = false
  }
}

async function loadExams() {
  loading.value = true
  try {
    exams.value = await adminGetExams()
  } catch {
    ElMessage.error('考试加载失败')
  } finally {
    loading.value = false
  }
}

function loadCurrent() {
  return tab.value === 'grades' ? loadGrades() : loadExams()
}

watch(tab, () => { void loadCurrent() })

function showResult(result: ImportResult, label: string) {
  const summary = `共 ${result.total} 行，新增 ${result.created}，更新 ${result.updated}，跳过 ${result.skipped}`
  if (result.errors.length) {
    const lines = result.errors.slice(0, 8).map((e) => `第 ${e.row} 行：${e.msg}`).join('\n')
    ElMessageBox.alert(`${summary}\n\n${lines}${result.errors.length > 8 ? '\n…' : ''}`, `${label}完成（有错误）`, {
      confirmButtonText: '知道了',
    })
  } else {
    ElMessage.success(`${label}完成：${summary}`)
  }
}

async function onGradeFile(e: Event) {
  const input = e.target as HTMLInputElement
  const file = input.files?.[0]
  if (!file) return
  const form = new FormData()
  form.append('file', file)
  importing.value = true
  try {
    const result = await adminImportGrades(form, semester.value || undefined)
    showResult(result, '成绩导入')
    await loadGrades()
  } catch (err: any) {
    ElMessage.error(err?.response?.data?.detail || '成绩导入失败')
  } finally {
    importing.value = false
    input.value = ''
  }
}

async function onExamFile(e: Event) {
  const input = e.target as HTMLInputElement
  const file = input.files?.[0]
  if (!file) return
  const form = new FormData()
  form.append('file', file)
  importing.value = true
  try {
    const result = await adminImportExams(form)
    showResult(result, '考试导入')
    await loadExams()
  } catch (err: any) {
    ElMessage.error(err?.response?.data?.detail || '考试导入失败')
  } finally {
    importing.value = false
    input.value = ''
  }
}

async function removeGrade(row: AdminGrade) {
  try {
    await ElMessageBox.confirm(`删除 ${row.student_name || row.student_no} 的「${row.course_name}」成绩？`, '删除确认', { type: 'warning' })
    await adminDeleteGrade(row.id)
    ElMessage.success('已删除')
    await loadGrades()
  } catch { /* 用户取消 */ }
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
      student_id: 1,
      course_name: '',
      exam_date: '',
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
  saving.value = true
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
    await loadExams()
  } catch (err: any) {
    ElMessage.error(err?.response?.data?.detail || '保存失败')
  } finally {
    saving.value = false
  }
}

async function removeExam(row: AdminExam) {
  try {
    await ElMessageBox.confirm(`删除 ${row.student_name || row.student_no} 的「${row.course_name}」考试安排？`, '删除确认', { type: 'warning' })
    await adminDeleteExam(row.id)
    ElMessage.success('已删除')
    await loadExams()
  } catch { /* 用户取消 */ }
}

onMounted(() => { void loadGrades() })
</script>

<style scoped>
.grades-page { padding: 24px; max-width: 1280px; margin: 0 auto; }
.grades-head { display: flex; justify-content: space-between; gap: 16px; align-items: flex-end; margin-bottom: 18px; }
.grades-head h1 { margin: 0; font-size: 24px; color: #14171a; }
.grades-head p { margin: 6px 0 0; font-size: 13px; color: #6b7280; }
.grades-head-actions { display: flex; gap: 8px; flex-wrap: wrap; }
.grades-toolbar { display: flex; gap: 10px; align-items: center; margin-bottom: 8px; flex-wrap: wrap; }
.grades-count { margin-left: auto; color: #9aa0a6; font-size: 12px; }
.grades-tabs { background: #fff; border: 1px solid #e9ebee; border-radius: 14px; padding: 4px 16px 16px; }
@media (max-width: 767px) {
  .grades-page { padding: 14px 12px 90px; }
  .grades-head { flex-direction: column; align-items: stretch; }
  .grades-head-actions { justify-content: flex-end; }
  .grades-head h1 { font-size: 20px; }
}
</style>