<template>
  <div class="admin-service-page curriculum-page">
    <header v-if="!props.embedded" class="page-head">
      <div class="head-left">
        <h1>培养方案</h1>
        <p>按「专业 + 入学年级」维护毕业学分要求与课程条目；学生端据此计算毕业进度。</p>
      </div>
      <div class="head-actions">
        <el-button :loading="loading" @click="load">刷新</el-button>
        <el-button type="primary" @click="openCreatePlan">新建方案</el-button>
      </div>
    </header>

    <div v-if="props.embedded" class="cur-embedded-bar">
      <el-button :loading="loading" @click="load">刷新</el-button>
      <el-button type="primary" @click="openCreatePlan">新建方案</el-button>
    </div>

    <div class="cur-filter">
      <el-select v-model="filterCollegeId" clearable placeholder="全部学院" style="width: 180px" @change="onCollegeChange">
        <el-option v-for="c in colleges" :key="c.id" :label="c.name" :value="c.id" />
      </el-select>
      <el-select v-model="filterMajorId" clearable placeholder="全部专业" style="width: 200px" @change="load">
        <el-option v-for="m in filteredMajors" :key="m.id" :label="m.name" :value="m.id" />
      </el-select>
      <el-input-number v-model="filterYear" :min="2000" :max="2100" placeholder="入学年份" style="width: 150px" @change="load" />
      <el-select v-model="filterStatus" clearable placeholder="全部状态" style="width: 130px" @change="load">
        <el-option label="草稿" value="draft" />
        <el-option label="已发布" value="published" />
        <el-option label="已归档" value="archived" />
      </el-select>
      <el-button @click="load">查询</el-button>
    </div>

    <el-table :data="plans" v-loading="loading" stripe empty-text="还没有培养方案">
      <el-table-column label="方案" min-width="230">
        <template #default="{ row }">
          <b class="cur-name">{{ row.name }}</b>
          <div class="cur-sub">{{ majorName(row.major_id) }} · {{ row.enroll_year }} 级 · {{ row.version }}</div>
        </template>
      </el-table-column>
      <el-table-column label="总学分" width="90">
        <template #default="{ row }">{{ row.total_credits || '—' }}</template>
      </el-table-column>
      <el-table-column label="课程条目" width="90">
        <template #default="{ row }">{{ row.item_count ?? 0 }}</template>
      </el-table-column>
      <el-table-column label="状态" width="90">
        <template #default="{ row }">
          <el-tag :type="row.status === 'published' ? 'success' : row.status === 'archived' ? 'info' : 'warning'" effect="plain" size="small">
            {{ statusLabel(row.status) }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="发布时间" width="120">
        <template #default="{ row }">{{ (row.published_at || '').slice(0, 10) || '—' }}</template>
      </el-table-column>
      <el-table-column label="操作" width="190" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" @click="openPlan(row)">查看/编辑</el-button>
          <el-button v-if="row.status !== 'published'" link type="success" @click="publish(row)">发布</el-button>
          <el-button v-if="row.status !== 'published'" link type="danger" @click="removePlan(row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <!-- 方案详情/条目维护 -->
    <el-drawer v-model="planDrawer" :title="currentPlan?.name || '培养方案'" size="min(980px, 96vw)" append-to-body>
      <div v-if="currentPlan" v-loading="detailLoading" class="cur-detail">
        <div class="cur-detail-head">
          <div>
            <h3>{{ currentPlan.name }}</h3>
            <p>{{ majorName(currentPlan.major_id) }} · {{ currentPlan.enroll_year }} 级 · {{ currentPlan.version }} · {{ statusLabel(currentPlan.status) }}</p>
          </div>
          <div class="cur-detail-actions">
            <el-button size="small" @click="openEditPlan(currentPlan)">编辑方案</el-button>
            <el-button v-if="currentPlan.status !== 'published'" type="success" size="small" @click="publish(currentPlan)">发布</el-button>
          </div>
        </div>

        <div class="cur-stats">
          <div><span>毕业总学分</span><b>{{ currentPlan.total_credits || '—' }}</b></div>
          <div><span>必修要求</span><b>{{ currentPlan.required_credits ?? '—' }}</b></div>
          <div><span>选修要求</span><b>{{ currentPlan.elective_credits ?? '—' }}</b></div>
          <div><span>实践要求</span><b>{{ currentPlan.practice_credits ?? '—' }}</b></div>
        </div>

        <div class="cur-items-head">
          <div>
            <b>课程条目</b>
            <span>共 {{ items.length }} 门，合计 {{ itemCreditTotal }} 学分</span>
          </div>
          <div class="cur-items-actions">
            <el-button size="small" @click="downloadTemplate">下载模板</el-button>
            <el-button size="small" :loading="importing" @click="fileRef?.click()">导入 Excel</el-button>
            <el-button size="small" type="primary" @click="openItem()">添加课程</el-button>
          </div>
        </div>

        <el-table :data="items" size="small" stripe empty-text="还没有课程条目">
          <el-table-column prop="course_name" label="课程" min-width="180" show-overflow-tooltip />
          <el-table-column label="类型" width="86">
            <template #default="{ row }">{{ row.course_type_label || typeLabel(row.course_type) }}</template>
          </el-table-column>
          <el-table-column prop="credit" label="学分" width="76" />
          <el-table-column prop="suggested_term" label="建议学期" width="90">
            <template #default="{ row }">{{ row.suggested_term ? `第 ${row.suggested_term} 学期` : '—' }}</template>
          </el-table-column>
          <el-table-column prop="requirement_group" label="要求组" width="110" show-overflow-tooltip />
          <el-table-column prop="course_code" label="课程代码" width="110" show-overflow-tooltip />
          <el-table-column label="操作" width="110" fixed="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="openItem(row)">编辑</el-button>
              <el-button link type="danger" @click="removeItem(row)">删除</el-button>
            </template>
          </el-table-column>
        </el-table>
      </div>
    </el-drawer>

    <!-- 新建/编辑方案 -->
    <el-dialog v-model="planDialog" :title="planForm.id ? '编辑培养方案' : '新建培养方案'" width="520px" append-to-body>
      <el-form label-width="100px">
        <el-form-item label="专业" required>
          <el-select v-model="planForm.major_id" placeholder="选择专业" style="width: 100%">
            <el-option v-for="m in majors" :key="m.id" :label="`${m.name}（${m.code}）`" :value="m.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="入学年份" required>
          <el-input-number v-model="planForm.enroll_year" :min="2000" :max="2100" style="width: 100%" />
        </el-form-item>
        <el-form-item label="方案名称" required>
          <el-input v-model="planForm.name" placeholder="如：2024级软件工程专业培养方案" />
        </el-form-item>
        <el-form-item label="版本">
          <el-input v-model="planForm.version" placeholder="v1" />
        </el-form-item>
        <el-form-item label="总学分">
          <el-input-number v-model="planForm.total_credits" :min="0" :max="500" :step="1" style="width: 100%" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="planDialog = false">取消</el-button>
        <el-button type="primary" :loading="savingPlan" @click="savePlan">保存</el-button>
      </template>
    </el-dialog>

    <!-- 课程条目 -->
    <el-dialog v-model="itemDialog" :title="itemForm.id ? '编辑课程条目' : '添加课程条目'" width="520px" append-to-body>
      <el-form label-width="96px">
        <el-form-item label="课程名称" required><el-input v-model="itemForm.course_name" /></el-form-item>
        <el-form-item label="课程类型">
          <el-select v-model="itemForm.course_type" style="width: 100%">
            <el-option label="必修" value="required" />
            <el-option label="选修" value="elective" />
            <el-option label="实践" value="practice" />
            <el-option label="通识" value="general" />
          </el-select>
        </el-form-item>
        <el-form-item label="学分"><el-input-number v-model="itemForm.credit" :min="0" :max="50" :step="0.5" style="width: 100%" /></el-form-item>
        <el-form-item label="建议学期"><el-input-number v-model="itemForm.suggested_term" :min="1" :max="20" style="width: 100%" /></el-form-item>
        <el-form-item label="要求组"><el-input v-model="itemForm.requirement_group" placeholder="如：专业核心 / 通识必修" /></el-form-item>
        <el-form-item label="课程代码"><el-input v-model="itemForm.course_code" /></el-form-item>
        <el-form-item label="备注"><el-input v-model="itemForm.note" /></el-form-item>
        <el-form-item label="实践环节"><el-switch v-model="itemForm.is_practice" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="itemDialog = false">取消</el-button>
        <el-button type="primary" :loading="savingItem" @click="saveItem">保存</el-button>
      </template>
    </el-dialog>

    <input ref="fileRef" type="file" accept=".xlsx,.csv" hidden @change="onImport" />
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { getColleges, getMajors } from '@/api/organization'
import type { College, Major } from '@/types'
import {
  adminCreateCurriculumItem, adminCreateCurriculumPlan, adminDeleteCurriculumItem,
  adminDeleteCurriculumPlan, adminGetCurriculumPlan, adminGetCurriculumPlans,
  adminImportCurriculumItems, adminPublishCurriculumPlan, adminUpdateCurriculumItem,
  adminUpdateCurriculumPlan,
  type CurriculumItem, type CurriculumPlan,
} from '@/api/curriculum'

const props = withDefaults(defineProps<{ embedded?: boolean }>(), { embedded: false })

const loading = ref(false)
const detailLoading = ref(false)
const importing = ref(false)
const plans = ref<CurriculumPlan[]>([])
const colleges = ref<College[]>([])
const majors = ref<Major[]>([])
const items = ref<CurriculumItem[]>([])
const currentPlan = ref<CurriculumPlan | null>(null)
const planDrawer = ref(false)

const filterCollegeId = ref<number | null>(null)
const filterMajorId = ref<number | null>(null)
const filterYear = ref<number | null>(null)
const filterStatus = ref('')

const filteredMajors = computed(() =>
  filterCollegeId.value ? majors.value.filter((m) => m.college_id === filterCollegeId.value) : majors.value,
)
const itemCreditTotal = computed(() =>
  Math.round(items.value.reduce((sum, item) => sum + (item.credit || 0), 0) * 100) / 100,
)

const planDialog = ref(false)
const savingPlan = ref(false)
const planForm = reactive({
  id: 0,
  major_id: 0,
  enroll_year: new Date().getFullYear(),
  name: '',
  version: 'v1',
  total_credits: 0,
})

const itemDialog = ref(false)
const savingItem = ref(false)
const itemForm = reactive<Partial<CurriculumItem>>({
  id: 0,
  course_name: '',
  course_type: 'required',
  credit: 0,
  suggested_term: undefined,
  requirement_group: '',
  course_code: '',
  note: '',
  is_practice: false,
})
const fileRef = ref<HTMLInputElement | null>(null)

function statusLabel(status: string) {
  const map: Record<string, string> = { draft: '草稿', published: '已发布', archived: '已归档' }
  return map[status] || status
}
function typeLabel(type: string) {
  const map: Record<string, string> = { required: '必修', elective: '选修', practice: '实践', general: '通识' }
  return map[type] || type
}
function majorName(id: number) {
  return majors.value.find((m) => m.id === id)?.name || `专业 #${id}`
}

async function load() {
  loading.value = true
  try {
    plans.value = await adminGetCurriculumPlans({
      major_id: filterMajorId.value || undefined,
      enroll_year: filterYear.value || undefined,
      status: filterStatus.value || undefined,
    })
  } catch {
    ElMessage.error('培养方案加载失败')
  } finally {
    loading.value = false
  }
}

async function loadOrg() {
  try {
    const [c, m] = await Promise.all([getColleges(), getMajors()])
    colleges.value = c
    majors.value = m
  } catch {
    ElMessage.error('学院/专业加载失败')
  }
}

function onCollegeChange() {
  filterMajorId.value = null
  void load()
}

function openCreatePlan() {
  Object.assign(planForm, {
    id: 0,
    major_id: filterMajorId.value || 0,
    enroll_year: filterYear.value || new Date().getFullYear(),
    name: '',
    version: 'v1',
    total_credits: 0,
  })
  planDialog.value = true
}

function openEditPlan(plan: CurriculumPlan) {
  Object.assign(planForm, {
    id: plan.id,
    major_id: plan.major_id,
    enroll_year: plan.enroll_year,
    name: plan.name,
    version: plan.version,
    total_credits: plan.total_credits,
  })
  planDialog.value = true
}

async function savePlan() {
  if (!planForm.major_id || !planForm.name.trim()) {
    ElMessage.warning('请选择专业并填写方案名称')
    return
  }
  savingPlan.value = true
  try {
    if (planForm.id) {
      await adminUpdateCurriculumPlan(planForm.id, {
        major_id: planForm.major_id,
        enroll_year: planForm.enroll_year,
        name: planForm.name.trim(),
        version: planForm.version || 'v1',
        total_credits: planForm.total_credits,
      })
    } else {
      await adminCreateCurriculumPlan({
        major_id: planForm.major_id,
        enroll_year: planForm.enroll_year,
        name: planForm.name.trim(),
        version: planForm.version || 'v1',
        total_credits: planForm.total_credits,
      })
    }
    ElMessage.success('方案已保存')
    planDialog.value = false
    await load()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '保存失败')
  } finally {
    savingPlan.value = false
  }
}

async function openPlan(plan: CurriculumPlan) {
  planDrawer.value = true
  detailLoading.value = true
  try {
    const data = await adminGetCurriculumPlan(plan.id)
    currentPlan.value = data
    items.value = data.items || []
  } catch {
    ElMessage.error('方案详情加载失败')
  } finally {
    detailLoading.value = false
  }
}

async function refreshPlan() {
  if (!currentPlan.value) return
  const data = await adminGetCurriculumPlan(currentPlan.value.id)
  currentPlan.value = data
  items.value = data.items || []
}

async function publish(plan: CurriculumPlan) {
  try {
    await ElMessageBox.confirm(`发布「${plan.name}」后学生端即可看到毕业进度，是否继续？`, '发布方案', {
      type: 'info', confirmButtonText: '发布',
    })
  } catch {
    return
  }
  try {
    await adminPublishCurriculumPlan(plan.id)
    ElMessage.success('方案已发布')
    await load()
    if (currentPlan.value?.id === plan.id) await refreshPlan()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '发布失败')
  }
}

async function removePlan(plan: CurriculumPlan) {
  try {
    await ElMessageBox.confirm(`确认删除「${plan.name}」？课程条目会一并删除。`, '删除方案', {
      type: 'warning', confirmButtonText: '删除',
    })
  } catch {
    return
  }
  try {
    await adminDeleteCurriculumPlan(plan.id)
    ElMessage.success('已删除')
    await load()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '删除失败')
  }
}

function openItem(row?: CurriculumItem) {
  if (row) {
    Object.assign(itemForm, { ...row })
  } else {
    Object.assign(itemForm, {
      id: 0, course_name: '', course_type: 'required', credit: 0,
      suggested_term: undefined, requirement_group: '', course_code: '', note: '', is_practice: false,
    })
  }
  itemDialog.value = true
}

async function saveItem() {
  if (!currentPlan.value || !itemForm.course_name?.trim()) {
    ElMessage.warning('请填写课程名称')
    return
  }
  savingItem.value = true
  try {
    const payload = {
      course_name: itemForm.course_name.trim(),
      course_type: itemForm.course_type || 'required',
      credit: Number(itemForm.credit) || 0,
      suggested_term: itemForm.suggested_term || null,
      requirement_group: itemForm.requirement_group || null,
      course_code: itemForm.course_code || null,
      note: itemForm.note || null,
      is_practice: !!itemForm.is_practice,
    }
    if (itemForm.id) await adminUpdateCurriculumItem(itemForm.id, payload)
    else await adminCreateCurriculumItem(currentPlan.value.id, payload)
    ElMessage.success('课程条目已保存')
    itemDialog.value = false
    await refreshPlan()
    await load()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '保存失败')
  } finally {
    savingItem.value = false
  }
}

async function removeItem(row: CurriculumItem) {
  try {
    await ElMessageBox.confirm(`确认删除课程「${row.course_name}」？`, '删除条目', {
      type: 'warning', confirmButtonText: '删除',
    })
  } catch {
    return
  }
  try {
    await adminDeleteCurriculumItem(row.id)
    ElMessage.success('已删除')
    await refreshPlan()
    await load()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '删除失败')
  }
}

async function onImport(e: Event) {
  const file = (e.target as HTMLInputElement).files?.[0]
  if (!file || !currentPlan.value) return
  importing.value = true
  try {
    const form = new FormData()
    form.append('file', file)
    const res = await adminImportCurriculumItems(currentPlan.value.id, form)
    ElMessage.success(`导入完成：新增 ${res.created}，更新 ${res.updated}`)
    if (res.errors?.length) {
      ElMessage.warning(`有 ${res.errors.length} 行未导入，请检查模板列名`)
    }
    await refreshPlan()
    await load()
  } catch (err: any) {
    ElMessage.error(err?.response?.data?.detail || '导入失败')
  } finally {
    importing.value = false
    if (fileRef.value) fileRef.value.value = ''
  }
}

function downloadTemplate() {
  const csv = [
    ['课程名称', '课程类型', '学分', '建议学期', '课程代码', '要求组', '实践'],
    ['高等数学(上)', '必修', '4', '1', 'MATH101', '通识必修', '否'],
    ['数据结构', '必修', '4', '3', 'CS201', '专业核心', '否'],
  ]
    .map((cols) => cols.map((c) => `"${c}"`).join(','))
    .join('\n')
  const blob = new Blob(['\ufeff' + csv], { type: 'text/csv;charset=utf-8' })
  const link = document.createElement('a')
  link.href = URL.createObjectURL(blob)
  link.download = '培养方案课程条目模板.csv'
  link.click()
  URL.revokeObjectURL(link.href)
}

onMounted(async () => {
  await loadOrg()
  await load()
})
</script>

<style scoped>
.curriculum-page { padding: 20px 24px; }
.page-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 16px; margin-bottom: 16px; }
.cur-embedded-bar { display: flex; align-items: center; gap: 8px; margin-bottom: 12px; }
.head-left h1 { margin: 6px 0 4px; font-size: 22px; color: #111318; }
.head-left p { margin: 0; color: #6b7280; font-size: 13px; }
.head-actions { display: flex; gap: 8px; }
.cur-filter { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; margin-bottom: 14px; }
.cur-name { font-size: 13px; color: #111318; }
.cur-sub { margin-top: 2px; font-size: 11px; color: #9ca3af; }
.cur-detail { display: flex; flex-direction: column; gap: 18px; }
.cur-detail-head { display: flex; justify-content: space-between; align-items: flex-start; gap: 12px; }
.cur-detail-head h3 { margin: 0; font-size: 18px; color: #111318; }
.cur-detail-head p { margin: 4px 0 0; font-size: 12px; color: #6b7280; }
.cur-detail-actions { display: flex; gap: 8px; }
.cur-stats { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 10px; }
.cur-stats > div { background: #eef1f5; border: 1px solid #e5e9ef; border-radius: 10px; padding: 12px 14px; display: flex; flex-direction: column; gap: 4px; }
.cur-stats span { font-size: 11px; color: #9ca3af; }
.cur-stats b { font-size: 22px; color: #111318; }
.cur-items-head { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.cur-items-head > div:first-child { display: flex; align-items: baseline; gap: 10px; }
.cur-items-head b { font-size: 14px; color: #111318; }
.cur-items-head span { font-size: 12px; color: #9ca3af; }
.cur-items-actions { display: flex; gap: 8px; }
</style>
