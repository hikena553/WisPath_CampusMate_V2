<template>
  <div class="students-page">
    <div class="page-header">
      <h2>学生管理</h2>
      <div class="header-actions">
        <el-upload
          :show-file-list="false"
          :before-upload="handleImport"
          accept=".xlsx,.xls"
        >
          <el-button type="primary" plain :loading="importing">导入学生</el-button>
        </el-upload>
      </div>
    </div>

    <div class="stats-cards">
      <div class="stat-card total">
        <span class="stat-label">学生总数</span>
        <span class="stat-value">{{ stats?.total ?? 0 }}</span>
      </div>
      <div class="stat-card college" v-for="cs in (stats?.college_stats ?? [])" :key="cs.college">
        <span class="stat-label">{{ cs.college }}</span>
        <span class="stat-value">{{ cs.count }}</span>
      </div>
    </div>

    <div class="charts-row">
      <div class="chart-box">
        <h4>学院分布</h4>
        <VChart v-if="collegePieOptions" :option="collegePieOptions" autoresize style="height:200px" />
      </div>
      <div class="chart-box">
        <h4>危机等级分布</h4>
        <VChart v-if="crisisPieOptions" :option="crisisPieOptions" autoresize style="height:200px" />
      </div>
    </div>

    <div class="filter-bar">
      <el-input v-model="searchText" placeholder="搜索学号或姓名" clearable style="width:220px">
        <template #prefix><el-icon><Search /></el-icon></template>
      </el-input>
      <el-select v-model="collegeFilter" placeholder="学院" clearable style="width:150px">
        <el-option v-for="c in collegeList" :key="c" :label="c" :value="c" />
      </el-select>
      <el-select v-model="classFilter" placeholder="班级" clearable style="width:150px">
        <el-option v-for="c in classList" :key="c" :label="c" :value="c" />
      </el-select>
    </div>

    <el-table :data="paginatedStudents" style="width:100%" v-loading="loading">
      <el-table-column prop="username" label="学号" width="120" />
      <el-table-column prop="name" label="姓名" width="120">
        <template #default="{ row }">
          <div class="student-name-cell">
            <el-avatar :size="32" :src="row.avatar || ''">{{ row.name?.[0] }}</el-avatar>
            <span>{{ row.name }}</span>
          </div>
        </template>
      </el-table-column>
      <el-table-column prop="college" label="学院" width="120" />
      <el-table-column prop="class_name" label="班级" min-width="100">
        <template #default="{ row }">
          <el-tag v-if="row.class_name" size="small" effect="plain">{{ row.class_name }}</el-tag>
          <span v-else class="text-muted">--</span>
        </template>
      </el-table-column>
      <el-table-column prop="score" label="综合评分" width="100" align="center" />
      <el-table-column prop="crisis_level" label="危机等级" width="100" align="center">
        <template #default="{ row }">
          <el-tag v-if="row.crisis_level" :type="crisisTag(row.crisis_level)" size="small">
            {{ crisisLabel(row.crisis_level) }}
          </el-tag>
          <span v-else class="text-muted">无</span>
        </template>
      </el-table-column>
      <el-table-column label="账号" width="90" align="center">
        <template #default="{ row }">
          <el-switch :model-value="row.is_active !== false" @change="(v: any) => toggleStatus(row, !!v)" />
        </template>
      </el-table-column>
      <el-table-column label="操作" width="170" fixed="right">
        <template #default="{ row }">
          <div class="table-actions">
            <el-tooltip content="详情" placement="top">
              <el-button class="action-btn primary" circle @click.stop="router.push(`/admin/students/${row.id}`)">
                <el-icon><UserRoundSearch /></el-icon>
              </el-button>
            </el-tooltip>
            <el-tooltip content="编辑" placement="top">
              <el-button class="action-btn edit" circle @click.stop="openEdit(row)">
                <el-icon><PenLine /></el-icon>
              </el-button>
            </el-tooltip>
            <ActionButtons :user-id="row.id" :user-name="row.name" @reset-success="loadStudents" />
          </div>
        </template>
      </el-table-column>
    </el-table>

    <div class="pagination-wrapper" v-if="total > 0">
      <el-pagination
        v-model:current-page="currentPage"
        v-model:page-size="pageSize"
        :page-sizes="[50, 100, 200]"
        :total="total"
        layout="total, sizes, prev, pager, next, jumper"
        @size-change="handleSizeChange"
        @current-change="handleCurrentChange"
      />
    </div>

    <el-dialog v-model="editVisible" title="编辑学生信息" width="680px">
      <el-form v-if="editForm" :model="editForm" label-width="100px">
        <el-row :gutter="20">
          <el-col :span="12">
            <el-form-item label="学号"><el-input v-model="editForm.username" disabled /></el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="姓名"><el-input v-model="editForm.name" disabled /></el-form-item>
          </el-col>
        </el-row>
        <el-form-item label="学院"><el-input v-model="editForm.college" placeholder="请输入学院" /></el-form-item>
        <el-row :gutter="20">
          <el-col :span="12">
            <el-form-item label="班级">
              <el-select v-model="editForm.class_group_id" placeholder="选择班级" filterable clearable style="width:100%">
                <el-option v-for="c in classGroups" :key="c.id" :label="c.name" :value="c.id" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="辅导员">
              <el-select v-model="editForm.tutor_id" placeholder="选择辅导员" filterable clearable style="width:100%">
                <el-option v-for="t in teachers" :key="t.id" :label="`${t.name}`" :value="t.id" />
              </el-select>
            </el-form-item>
          </el-col>
        </el-row>
        <el-row :gutter="20">
          <el-col :span="12">
            <el-form-item label="性别">
              <el-select v-model="editForm.gender" placeholder="请选择" style="width:100%">
                <el-option label="男" value="男" />
                <el-option label="女" value="女" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="年龄">
              <el-input-number v-model="editForm.age" :min="1" :max="120" style="width:100%" />
            </el-form-item>
          </el-col>
        </el-row>
        <el-row :gutter="20">
          <el-col :span="12">
            <el-form-item label="联系电话"><el-input v-model="editForm.phone" placeholder="请输入联系电话" /></el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="籍贯"><el-input v-model="editForm.hometown" placeholder="请输入籍贯" /></el-form-item>
          </el-col>
        </el-row>
      </el-form>
      <template #footer>
        <el-button @click="editVisible = false">取消</el-button>
        <el-button type="primary" @click="handleSaveEdit" :loading="saving">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, computed, onMounted, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Search, PenLine, UserRoundSearch } from 'lucide-vue-next'
import { getStudentList, getStudentStats, updateStudent, importData, type StudentBrief, type StudentStats } from '@/api/admin'
import { setUserStatus, getStudentDetail } from '@/api/adminService'
import { getClassGroups } from '@/api/organization'
import { getTeachers } from '@/api/user'
import { use } from 'echarts/core'
import { CanvasRenderer } from 'echarts/renderers'
import { PieChart } from 'echarts/charts'
import { TooltipComponent, LegendComponent } from 'echarts/components'
import VChart from 'vue-echarts'
import ActionButtons from './components/ActionButtons.vue'

use([CanvasRenderer, PieChart, TooltipComponent, LegendComponent])

const route = useRoute()
const router = useRouter()
const loading = ref(false)
const students = ref<StudentBrief[]>([])
// 顶栏消息点击「密码重置申请」时通过 ?focus=学号 直达该学生，自动填入搜索条件
const searchText = ref(typeof route.query.focus === 'string' ? route.query.focus : '')
const collegeFilter = ref('')
const classFilter = ref('')
const importing = ref(false)
const editVisible = ref(false)
const saving = ref(false)
const editForm = ref<any>(null)
const teachers = ref<any[]>([])
const classGroups = ref<{ id: number; name: string; major_id: number }[]>([])

// 分页相关状态
const currentPage = ref(1)
const pageSize = ref(50)
const total = ref(0)

const stats = ref<StudentStats | null>(null)

function crisisLabel(level: string) {
  return ({ severe: '严重', moderate: '中等', mild: '轻微', normal: '正常', none: '未评估' } as Record<string, string>)[level] || level
}
function crisisTag(level: string) {
  if (level === 'severe') return 'danger'
  if (level === 'moderate') return 'warning'
  if (level === 'mild') return 'primary'
  if (level === 'normal') return 'success'
  return 'info'
}
const collegePieOptions = computed(() => {
  if (!stats.value?.college_stats.length) return null
  return {
    tooltip: { trigger: 'item' },
    color: ['#2563eb', '#3b82f6', '#60a5fa', '#93c5fd', '#38bdf8', '#67c23a', '#e6a23c'],
      series: [{
      type: 'pie',
      radius: ['30%', '70%'],
      data: stats.value.college_stats.map(c => ({ name: c.college, value: c.count })),
      label: { show: true, formatter: '{b}: {c}' },
      emphasis: { itemStyle: { shadowBlur: 10, shadowOffsetX: 0, shadowColor: 'rgba(0,0,0,0.5)' } },
    }],
  }
})
const crisisPieOptions = computed(() => {
  if (!stats.value?.crisis_stats.length) return null
  const colorMap: Record<string, string> = { severe: '#f56c6c', moderate: '#e6a23c', mild: '#409eff', normal: '#67c23a', none: '#c0c4cc' }
  const labelMap: Record<string, string> = { severe: '严重', moderate: '中等', mild: '轻微', normal: '正常', none: '未评估' }
  return {
    tooltip: { trigger: 'item' },
    color: stats.value.crisis_stats.map(c => colorMap[c.level] || '#909399'),
    series: [{
      type: 'pie',
      radius: ['30%', '70%'],
      data: stats.value.crisis_stats.map(c => ({ name: labelMap[c.level] || c.level, value: c.count })),
      label: { show: true, formatter: '{b}: {c}' },
      emphasis: { itemStyle: { shadowBlur: 10, shadowOffsetX: 0, shadowColor: 'rgba(0,0,0,0.5)' } },
    }],
  }
})

// 从后端返回的数据中提取当前页的学生列表
const paginatedStudents = computed(() => students.value)

// 学院和班级列表（从当前页数据中提取，用于筛选）
const collegeList = computed(() => [...new Set(students.value.map(s => s.college).filter(Boolean) as string[])])
const classList = computed(() => [...new Set(students.value.map(s => s.class_name).filter(Boolean) as string[])])

// 当筛选条件变化时，重置到第一页并重新加载
watch([searchText, collegeFilter, classFilter], () => {
  currentPage.value = 1
  loadStudents()
})

// 已停留在此页时，再次点击顶栏消息中的另一个学生，也能切换到对应账号
watch(() => route.query.focus, (focus) => {
  if (typeof focus === 'string' && focus) searchText.value = focus
})

// 当页码或每页条数变化时，重新加载
watch([currentPage, pageSize], () => {
  loadStudents()
})

function handleSizeChange() {
  currentPage.value = 1
}

function handleCurrentChange() {
  // 页码变化时自动更新表格数据（通过 watch 自动响应）
}

async function toggleStatus(row: StudentBrief, active: boolean) {
  try {
    await setUserStatus(row.id, active)
    row.is_active = active
    ElMessage.success(active ? '账号已启用' : '账号已禁用')
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '操作失败')
  }
}

async function openEdit(row: StudentBrief) {
  editForm.value = { ...row }
  editVisible.value = true
  try {
    const detail = await getStudentDetail(row.id)
    editForm.value = {
      ...editForm.value,
      ...detail,
      class_group_id: (detail.class_group_id as number | null) ?? row.class_group_id ?? null,
    }
  } catch {
    // 详情加载失败时仍可编辑列表已有字段
  }
}

async function handleSaveEdit() {
  saving.value = true
  try {
    const payload: any = {}
    for (const key of ['college', 'class_name', 'gender', 'phone', 'hometown']) {
      if (editForm.value[key] !== undefined) payload[key] = editForm.value[key] || null
    }
    if (editForm.value.class_group_id) payload.class_group_id = editForm.value.class_group_id
    if (editForm.value.age !== null && editForm.value.age !== undefined) payload.age = editForm.value.age
    if (editForm.value.tutor_id !== null && editForm.value.tutor_id !== undefined) payload.tutor_id = editForm.value.tutor_id
    await updateStudent(editForm.value.id, payload)
    ElMessage.success('保存成功')
    editVisible.value = false
    await Promise.all([loadStudents(), loadStats()])
  } catch (error) {
    console.error('保存失败:', error)
    ElMessage.error('保存失败')
  } finally {
    saving.value = false
  }
}

async function handleImport(file: File) {
  importing.value = true
  try {
    const result = await importData('student', file)
    ElMessage.success(`导入完成：新增 ${result.created} 条，跳过 ${result.skipped} 条`)
    if (result.errors.length) {
      ElMessage.warning(`有 ${result.errors.length} 条错误`)
    }
    await Promise.all([loadStudents(), loadStats()])
  } catch (error) {
    console.error('导入失败:', error)
    ElMessage.error('导入失败')
  } finally {
    importing.value = false
  }
  return false
}

async function loadStats() {
  try {
    stats.value = await getStudentStats()
  } catch (error) {
    console.error('加载统计失败:', error)
  }
}

async function loadStudents() {
  loading.value = true
  try {
    const response = await getStudentList({
      page: currentPage.value,
      page_size: pageSize.value,
      search: searchText.value || undefined,
      college: collegeFilter.value || undefined,
      class_name: classFilter.value || undefined,
    })
    students.value = response.items
    total.value = response.total
  } catch (error) {
    console.error('加载学生列表失败:', error)
    ElMessage.error('加载学生列表失败')
  } finally {
    loading.value = false
  }
}

onMounted(async () => {
  await Promise.all([loadStudents(), loadStats()])
  try {
    teachers.value = await getTeachers()
  } catch (error) {
    console.error('加载教师列表失败:', error)
  }
  try {
    classGroups.value = await getClassGroups()
  } catch (error) {
    console.error('加载班级列表失败:', error)
  }
})
</script>

<style scoped>
.students-page { padding: 16px; overflow-y: auto; height: 100%; }
.page-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 12px; }
.page-header h2 { font-size: 18px; font-weight: 600; color: #1e293b; margin: 0; }
.header-actions { display: flex; gap: 8px; }
.filter-bar { display: flex; gap: 8px; margin-bottom: 12px; }
.student-name-cell { display: flex; align-items: center; gap: 8px; }
.text-muted { color: #94a3b8; font-size: 12px; }

.stats-cards {
  display: flex; flex-wrap: wrap; gap: 8px; margin-bottom: 12px;
}
.stat-card {
  flex: 1; min-width: 100px; padding: 10px 12px; border-radius: 10px;
  display: flex; flex-direction: column; gap: 2px;
  cursor: default;
  transition: transform 0.2s ease, box-shadow 0.2s ease;
}
.stat-card:hover {
  transform: translateY(-2px);
  box-shadow: 0 6px 18px rgba(0,0,0,0.08);
}
.stat-card.total { background: #2563eb; color: #fff; }
.stat-card.college { background: #eff6ff; color: #334155; border: 1px solid #dbeafe; }
.stat-card.college:hover {
  background: #e2efff;
  border-color: #93c5fd;
}
.stat-label { font-size: 11px; opacity: 0.85; }
.stat-value { font-size: 24px; font-weight: 700; }

.charts-row {
  display: flex; gap: 10px; margin-bottom: 14px;
}
.chart-box {
  flex: 1; background: #fff; border-radius: 10px; padding: 12px;
  border: 1px solid #eef2f7;
}
.chart-box h4 { margin: 0 0 6px; font-size: 13px; color: #334155; }

.pagination-wrapper {
  display: flex;
  justify-content: flex-end;
  margin-top: 10px;
  padding: 8px 0;
}
</style>
