<template>
  <div class="admin-service-page cert-review-page">
    <header class="page-head">
      <div class="head-left">
        <h1>证书审核</h1>
        <p>学生作品集里提交的证书荣誉默认「待审核」；通过后学生端会收到通知并显示审核状态。</p>
      </div>
      <el-button :loading="loading" @click="load">刷新</el-button>
    </header>

    <div class="cr-filter">
      <el-radio-group v-model="filterStatus" @change="load">
        <el-radio-button value="">全部</el-radio-button>
        <el-radio-button value="pending">待审核</el-radio-button>
        <el-radio-button value="approved">已通过</el-radio-button>
        <el-radio-button value="rejected">已驳回</el-radio-button>
      </el-radio-group>
      <el-input
        v-model="filterKeyword" clearable placeholder="学生 / 学号 / 证书名称"
        style="width: 240px" @keyup.enter="load" @clear="load"
      />
      <el-button @click="load">查询</el-button>
      <span class="cr-hint">共 {{ rows.length }} 条</span>
    </div>

    <el-table :data="rows" v-loading="loading" stripe empty-text="暂无证书记录">
      <el-table-column label="学生" min-width="160">
        <template #default="{ row }">
          <b class="cr-name">{{ row.student_name || '—' }}</b>
          <div class="cr-sub">
            {{ row.student_username || row.student_id }}
            <template v-if="row.class_name"> · {{ row.class_name }}</template>
            <template v-else-if="row.college"> · {{ row.college }}</template>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="证书" min-width="220">
        <template #default="{ row }">
          <b class="cr-name">{{ row.title }}</b>
          <div class="cr-sub">
            {{ row.competition_name || '—' }}
            <template v-if="row.award_level"> · {{ awardLabel(row.award_level) }}</template>
            <template v-if="row.date"> · {{ row.date }}</template>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="附件" width="90">
        <template #default="{ row }">
          <el-image
            v-if="row.image_url"
            :src="row.image_url"
            :preview-src-list="[row.image_url]"
            preview-teleported
            fit="cover"
            class="cr-thumb"
          />
          <span v-else class="cr-sub">无</span>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="96">
        <template #default="{ row }">
          <el-tag :type="row.status === 'approved' ? 'success' : row.status === 'rejected' ? 'info' : 'warning'" effect="plain" size="small">
            {{ statusLabel(row.status) }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="提交时间" width="120">
        <template #default="{ row }">{{ (row.created_at || '').slice(0, 10) }}</template>
      </el-table-column>
      <el-table-column label="操作" width="120" fixed="right">
        <template #default="{ row }">
          <el-button v-if="row.status === 'pending'" link type="primary" @click="openReview(row)">审核</el-button>
          <el-button v-else link @click="openReview(row)">查看</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-dialog v-model="reviewVisible" :title="active?.status === 'pending' ? '审核证书' : '证书详情'" width="520px" append-to-body>
      <div v-if="active" class="cr-review">
        <p><span>学生</span><b>{{ active.student_name }}（{{ active.student_username }}）</b></p>
        <p><span>证书</span><b>{{ active.title }}</b></p>
        <p v-if="active.competition_name"><span>赛事</span><b>{{ active.competition_name }}</b></p>
        <p v-if="active.award_level"><span>级别</span><b>{{ awardLabel(active.award_level) }}</b></p>
        <p v-if="active.date"><span>日期</span><b>{{ active.date }}</b></p>
        <p v-if="active.description"><span>说明</span><b>{{ active.description }}</b></p>
        <el-image
          v-if="active.image_url" :src="active.image_url"
          :preview-src-list="[active.image_url]" preview-teleported fit="contain" class="cr-preview"
        />
        <el-input
          v-if="active.status === 'pending'"
          v-model="reviewNote" type="textarea" :rows="3" maxlength="200"
          show-word-limit placeholder="驳回时建议填写原因（学生端通知会带上）"
        />
        <p v-else class="cr-done">该证书已{{ statusLabel(active.status) }}，无需重复处理。</p>
      </div>
      <template #footer>
        <el-button @click="reviewVisible = false">关闭</el-button>
        <template v-if="active?.status === 'pending'">
          <el-button type="danger" plain :loading="reviewing" @click="review('reject')">驳回</el-button>
          <el-button type="primary" :loading="reviewing" @click="review('approve')">通过</el-button>
        </template>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import {
  getAdminCertificates, reviewCertificate, type AdminCertificate,
} from '@/api/portfolio'

const rows = ref<AdminCertificate[]>([])
const loading = ref(false)
const filterStatus = ref('')
const filterKeyword = ref('')

const reviewVisible = ref(false)
const active = ref<AdminCertificate | null>(null)
const reviewNote = ref('')
const reviewing = ref(false)

const AWARD_LABELS: Record<string, string> = {
  school: '校级', city: '市级', province: '省级', national: '国家级', international: '国际级',
}
function awardLabel(v: string) { return AWARD_LABELS[v] || v }
function statusLabel(v: string) {
  return v === 'approved' ? '已通过' : v === 'rejected' ? '已驳回' : '待审核'
}

async function load() {
  loading.value = true
  try {
    rows.value = await getAdminCertificates({
      status: filterStatus.value || undefined,
      keyword: filterKeyword.value.trim() || undefined,
    })
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '证书记录加载失败')
  } finally {
    loading.value = false
  }
}

function openReview(row: AdminCertificate) {
  active.value = row
  reviewNote.value = ''
  reviewVisible.value = true
}

async function review(action: 'approve' | 'reject') {
  if (!active.value) return
  reviewing.value = true
  try {
    await reviewCertificate(active.value.id, action, reviewNote.value.trim() || undefined)
    ElMessage.success(action === 'approve' ? '已通过并通知学生' : '已驳回并通知学生')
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
.page-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 16px; margin-bottom: 14px; }
.page-head h1 { margin: 0 0 4px; font-size: 20px; color: #111318; }
.page-head p { margin: 0; font-size: 12.5px; color: #6b7280; }
.cr-filter { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; margin-bottom: 12px; }
.cr-hint { font-size: 12px; color: #9aa0a6; }
.cr-name { font-size: 13px; color: #1f2329; }
.cr-sub { margin-top: 2px; font-size: 11.5px; color: #9aa0a6; }
.cr-thumb { width: 44px; height: 44px; border-radius: 8px; cursor: zoom-in; }
.cr-review p { display: flex; gap: 10px; margin: 0 0 8px; font-size: 12.5px; line-height: 1.6; }
.cr-review p > span { flex: 0 0 46px; color: #9aa0a6; }
.cr-review p > b { flex: 1; color: #1f2329; font-weight: 500; }
.cr-preview { width: 100%; max-height: 260px; margin: 6px 0 12px; border-radius: 10px; background: #f5f6f8; }
.cr-done { margin-top: 8px; font-size: 12px; color: #9aa0a6; }
</style>
