<template>
  <div class="admin-service-page retakes-page">
    <header v-if="!props.embedded" class="page-head">
      <div class="head-left">
        <h1>重修意向</h1>
        <p>学生登记的重修意向，受理后仍需到教务系统完成正式选课；这里不写回教务。</p>
      </div>
      <el-button :loading="loading" @click="load">刷新</el-button>
    </header>

    <div class="rt-filter">
      <el-select v-model="filterStatus" clearable placeholder="全部状态" style="width: 130px" @change="load">
        <el-option label="待审核" value="pending" />
        <el-option label="已受理" value="accepted" />
        <el-option label="未受理" value="rejected" />
      </el-select>
      <el-input v-model="filterKeyword" clearable placeholder="学生 / 课程" style="width: 220px" @keyup.enter="load" @clear="load" />
      <el-button @click="load">查询</el-button>
      <el-button v-if="props.embedded" :loading="loading" @click="load">刷新</el-button>
      <span class="rt-hint">共 {{ total }} 条</span>
    </div>

    <el-table :data="rows" v-loading="loading" stripe empty-text="暂无重修意向">
      <el-table-column label="学生" min-width="150">
        <template #default="{ row }">
          <b class="rt-name">{{ row.student_name }}</b>
          <div class="rt-sub">{{ row.student_no }}<template v-if="row.class_name"> · {{ row.class_name }}</template></div>
        </template>
      </el-table-column>
      <el-table-column prop="course_name" label="课程" min-width="160" show-overflow-tooltip />
      <el-table-column prop="semester" label="学期" width="130" />
      <el-table-column prop="reason" label="原因" min-width="200" show-overflow-tooltip />
      <el-table-column label="状态" width="90">
        <template #default="{ row }">
          <el-tag :type="row.status === 'accepted' ? 'success' : row.status === 'rejected' ? 'info' : 'warning'" effect="plain" size="small">
            {{ row.status_label }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="提交时间" width="120">
        <template #default="{ row }">{{ (row.created_at || '').slice(0, 10) }}</template>
      </el-table-column>
      <el-table-column label="操作" width="120" fixed="right">
        <template #default="{ row }">
          <el-button v-if="row.status === 'pending'" link type="primary" @click="openReview(row)">审核</el-button>
          <span v-else class="rt-done">已处理</span>
        </template>
      </el-table-column>
    </el-table>

    <div class="rt-pager">
      <el-pagination v-model:current-page="page" :page-size="pageSize" :total="total" layout="prev, pager, next, total" @current-change="load" />
    </div>

    <el-dialog v-model="reviewVisible" title="审核重修意向" width="460px" append-to-body>
      <div v-if="active" class="rt-review">
        <p><span>学生</span><b>{{ active.student_name }}（{{ active.student_no }}）</b></p>
        <p><span>课程</span><b>{{ active.course_name }}</b></p>
        <p><span>学期</span><b>{{ active.semester }}</b></p>
        <p v-if="active.reason"><span>原因</span><b>{{ active.reason }}</b></p>
        <el-input v-model="reviewNote" type="textarea" :rows="3" placeholder="审核说明（可选）" />
      </div>
      <template #footer>
        <el-button @click="reviewVisible = false">取消</el-button>
        <el-button type="danger" plain :loading="reviewing" @click="review('reject')">不受理</el-button>
        <el-button type="primary" :loading="reviewing" @click="review('accept')">受理</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { adminGetRetakeIntents, adminReviewRetakeIntent, type RetakeIntent } from '@/api/retake'

const props = withDefaults(defineProps<{ embedded?: boolean }>(), { embedded: false })

const loading = ref(false)
const rows = ref<RetakeIntent[]>([])
const total = ref(0)
const page = ref(1)
const pageSize = 20
const filterStatus = ref('')
const filterKeyword = ref('')

const reviewVisible = ref(false)
const reviewing = ref(false)
const active = ref<RetakeIntent | null>(null)
const reviewNote = ref('')

async function load() {
  loading.value = true
  try {
    const data = await adminGetRetakeIntents({
      status: filterStatus.value || undefined,
      keyword: filterKeyword.value.trim() || undefined,
      page: page.value,
      page_size: pageSize,
    })
    rows.value = data.items
    total.value = data.total
  } catch {
    ElMessage.error('重修意向加载失败')
  } finally {
    loading.value = false
  }
}

function openReview(row: RetakeIntent) {
  active.value = row
  reviewNote.value = ''
  reviewVisible.value = true
}

async function review(action: 'accept' | 'reject') {
  if (!active.value) return
  reviewing.value = true
  try {
    await adminReviewRetakeIntent(active.value.id, { action, review_note: reviewNote.value.trim() || undefined })
    ElMessage.success(action === 'accept' ? '已受理' : '已标记为不受理')
    reviewVisible.value = false
    await load()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '审核失败')
  } finally {
    reviewing.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.retakes-page { padding: 20px 24px; }
.page-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 16px; margin-bottom: 16px; }
.head-left h1 { margin: 6px 0 4px; font-size: 22px; color: #111318; }
.head-left p { margin: 0; color: #6b7280; font-size: 13px; }
.rt-filter { display: flex; align-items: center; gap: 10px; margin-bottom: 14px; flex-wrap: wrap; }
.rt-hint { font-size: 12px; color: #9ca3af; }
.rt-name { font-size: 13px; color: #111318; }
.rt-sub { margin-top: 2px; font-size: 11px; color: #9ca3af; }
.rt-done { font-size: 12px; color: #b6bac1; }
.rt-pager { display: flex; justify-content: flex-end; margin-top: 12px; }
.rt-review { display: flex; flex-direction: column; gap: 10px; }
.rt-review p { margin: 0; display: flex; gap: 12px; font-size: 13px; }
.rt-review p span { width: 52px; color: #9ca3af; flex: none; }
.rt-review p b { font-weight: 500; color: #111318; }
</style>
