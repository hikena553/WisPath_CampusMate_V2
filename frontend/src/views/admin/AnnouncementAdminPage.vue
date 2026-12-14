<template>
  <div class="admin-service-page">
    <header class="page-head">
      <div>
        <h1>公告发布</h1>
        <p>面向全校或指定班级发布公告；发布后学生端立即可见并收到站内通知。</p>
      </div>
      <div class="head-actions">
        <el-button :loading="loading" @click="load">刷新</el-button>
        <el-button type="primary" @click="openCreate">发布公告</el-button>
      </div>
    </header>

    <div class="ann-toolbar">
      <div class="ann-filter" role="tablist" aria-label="公告状态">
        <button
          v-for="opt in statusOptions"
          :key="opt.value"
          type="button"
          role="tab"
          :aria-selected="statusFilter === opt.value"
          class="ann-filter-item"
          :class="{ active: statusFilter === opt.value }"
          @click="setStatus(opt.value)"
        >{{ opt.label }}<em>{{ counts[opt.value] }}</em></button>
      </div>
      <span class="ann-total">共 {{ total }} 条</span>
    </div>

    <el-table v-loading="loading" :data="items" stripe>
      <el-table-column label="标题" min-width="200" show-overflow-tooltip>
        <template #default="{ row }">
          <button type="button" class="ann-title" :title="row.title" @click="openDetail(row)">{{ row.title }}</button>
        </template>
      </el-table-column>
      <el-table-column label="紧急程度" width="90">
        <template #default="{ row }">
          <el-tag size="small" :type="urgencyType(row.urgency)">{{ urgencyLabel(row.urgency) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="范围" width="130">
        <template #default="{ row }">{{ row.class_name || '全校学生' }}</template>
      </el-table-column>
      <el-table-column label="阅读情况" width="150">
        <template #default="{ row }">
          <div class="ann-read">
            <div class="ann-read-line">
              <b>{{ row.read_count ?? 0 }}</b>/{{ row.target_count ?? 0 }}
              <span>{{ row.read_rate ?? 0 }}%</span>
            </div>
            <el-progress :percentage="row.read_rate ?? 0" :show-text="false" :stroke-width="4" />
          </div>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="90">
        <template #default="{ row }">
          <el-tag size="small" :type="statusType(row.status)" effect="light">{{ statusLabel(row.status) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="发布时间" width="160">
        <template #default="{ row }">{{ fmtTime(row.created_at) }}</template>
      </el-table-column>
      <el-table-column label="操作" width="230" fixed="right">
        <template #default="{ row }">
          <el-button type="primary" link size="small" @click="openDetail(row)">详情</el-button>
          <el-button type="primary" link size="small" @click="openEdit(row)">编辑</el-button>
          <el-button
            :type="row.status === 'withdrawn' ? 'success' : 'warning'"
            link
            size="small"
            @click="toggleStatus(row)"
          >{{ row.status === 'withdrawn' ? '重新发布' : '撤回' }}</el-button>
          <el-button type="danger" link size="small" @click="remove(row)">删除</el-button>
        </template>
      </el-table-column>
      <template #empty><el-empty description="暂无公告" /></template>
    </el-table>

    <div v-if="total > 0" class="ann-pagination">
      <el-pagination
        v-model:current-page="currentPage"
        v-model:page-size="pageSize"
        :total="total"
        :page-sizes="[10, 20, 50]"
        layout="total, sizes, prev, pager, next"
        background
        small
        @current-change="load"
        @size-change="handlePageSizeChange"
      />
    </div>

    <!-- 发布 / 编辑公告 -->
    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="560px">
      <el-form label-width="90px">
        <el-form-item label="标题" required>
          <el-input v-model="form.title" maxlength="100" show-word-limit placeholder="公告标题" />
        </el-form-item>
        <el-form-item label="内容" required>
          <el-input v-model="form.content" type="textarea" :rows="5" maxlength="2000" show-word-limit placeholder="公告正文" />
        </el-form-item>
        <el-form-item label="紧急程度">
          <el-radio-group v-model="form.urgency">
            <el-radio-button value="normal">普通</el-radio-button>
            <el-radio-button value="important">重要</el-radio-button>
            <el-radio-button value="urgent">紧急</el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="发布范围">
          <el-select v-model="form.class_group_id" clearable placeholder="全校学生" style="width:100%">
            <el-option
              v-for="c in classes" :key="c.id"
              :label="`${c.name}（${c.student_count} 人）`" :value="c.id"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="附件">
          <div class="ann-upload">
            <el-upload
              :auto-upload="false"
              :limit="1"
              accept=".pdf,.doc,.docx,.xls,.xlsx,.ppt,.pptx,.zip,.png,.jpg,.jpeg"
              :on-change="onAttachmentChange"
              :on-remove="onAttachmentRemove"
            >
              <el-button size="small">选择文件</el-button>
              <template #tip>
                <div class="ann-upload-tip">可选，支持 PDF / Office / 图片 / ZIP；重新上传会替换原附件</div>
              </template>
            </el-upload>
            <a
              v-if="editingId && form.existing_attachment_url && !attachmentFile"
              :href="form.existing_attachment_url"
              target="_blank"
              rel="noopener"
              class="ann-existing-file"
            >当前附件</a>
          </div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">{{ editingId ? '保存' : '发布' }}</el-button>
      </template>
    </el-dialog>

    <!-- 公告详情 -->
    <el-drawer v-model="detailOpen" title="公告详情" size="480px">
      <template v-if="detail">
        <div class="ann-tags">
          <el-tag size="small" :type="urgencyType(detail.urgency)">{{ urgencyLabel(detail.urgency) }}</el-tag>
          <el-tag size="small" effect="plain">{{ detail.class_name || '全校学生' }}</el-tag>
          <el-tag size="small" :type="statusType(detail.status)" effect="light">{{ statusLabel(detail.status) }}</el-tag>
        </div>
        <h3 class="ann-detail-title">{{ detail.title }}</h3>
        <p class="ann-detail-meta">发布时间：{{ fmtTime(detail.created_at) }}</p>

        <section class="ann-detail-section">
          <h4>阅读情况</h4>
          <div class="ann-read-detail">
            <div class="ann-read-line">
              已读 <b>{{ detail.read_count ?? 0 }}</b> / 应读 {{ detail.target_count ?? 0 }}
              <span>{{ detail.read_rate ?? 0 }}%</span>
            </div>
            <el-progress :percentage="detail.read_rate ?? 0" :show-text="false" :stroke-width="6" />
          </div>
        </section>

        <section class="ann-detail-section">
          <h4>公告内容</h4>
          <p class="ann-detail-content">{{ detail.content }}</p>
        </section>

        <section v-if="detail.attachment_url" class="ann-detail-section">
          <h4>附件</h4>
          <a :href="detail.attachment_url" target="_blank" rel="noopener" class="ann-attachment">下载附件</a>
        </section>
      </template>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  createAnnouncement, deleteAnnouncement, getAnnouncementClasses, getAnnouncementPage,
  republishAnnouncement, updateAnnouncement, withdrawAnnouncement,
  type AnnouncementItem,
} from '@/api/adminService'

type StatusFilter = 'all' | 'published' | 'withdrawn'

const items = ref<AnnouncementItem[]>([])
const classes = ref<{ id: number; name: string; student_count: number }[]>([])
const total = ref(0)
const counts = ref<Record<string, number>>({ all: 0, published: 0, withdrawn: 0 })
const currentPage = ref(1)
const pageSize = ref(10)
const attachmentFile = ref<File | null>(null)
const loading = ref(false)
const dialogVisible = ref(false)
const saving = ref(false)
const editingId = ref<number | null>(null)
const detailOpen = ref(false)
const detail = ref<AnnouncementItem | null>(null)
const statusFilter = ref<StatusFilter>('all')

const statusOptions: { label: string; value: StatusFilter }[] = [
  { label: '全部', value: 'all' },
  { label: '已发布', value: 'published' },
  { label: '已撤回', value: 'withdrawn' },
]

const form = reactive({
  title: '',
  content: '',
  urgency: 'normal' as 'normal' | 'important' | 'urgent',
  class_group_id: undefined as number | undefined,
  existing_attachment_url: '' as string,
})

const dialogTitle = computed(() => (editingId.value ? '编辑公告' : '发布公告'))
function setStatus(value: StatusFilter) {
  statusFilter.value = value
  currentPage.value = 1
  void load()
}

function handlePageSizeChange() {
  currentPage.value = 1
  void load()
}

function onAttachmentChange(file: any) {
  attachmentFile.value = file.raw || null
}

function onAttachmentRemove() {
  attachmentFile.value = null
}

function urgencyLabel(v: string) {
  return v === 'urgent' ? '紧急' : v === 'important' ? '重要' : '普通'
}
function urgencyType(v: string) {
  return v === 'urgent' ? 'danger' : v === 'important' ? 'warning' : 'info'
}
function statusLabel(v?: string) {
  return v === 'withdrawn' ? '已撤回' : '已发布'
}
function statusType(v?: string) {
  return v === 'withdrawn' ? 'info' : 'success'
}
function fmtTime(v?: string) {
  if (!v) return '—'
  const d = new Date(v)
  return Number.isNaN(d.getTime()) ? v : d.toLocaleString('zh-CN', { hour12: false })
}

async function load() {
  loading.value = true
  try {
    const [data, classList] = await Promise.all([
      getAnnouncementPage({
        status: statusFilter.value === 'all' ? undefined : statusFilter.value,
        page: currentPage.value,
        page_size: pageSize.value,
      }),
      getAnnouncementClasses(),
    ])
    items.value = data.items
    total.value = data.total
    counts.value = data.counts
    classes.value = classList
  } catch {
    ElMessage.error('公告加载失败')
  } finally {
    loading.value = false
  }
}

function openCreate() {
  editingId.value = null
  form.title = ''
  form.content = ''
  form.urgency = 'normal'
  form.class_group_id = undefined
  form.existing_attachment_url = ''
  attachmentFile.value = null
  dialogVisible.value = true
}

function openEdit(row: AnnouncementItem) {
  editingId.value = row.id
  form.title = row.title
  form.content = row.content
  form.urgency = row.urgency
  form.class_group_id = row.class_group_id ?? undefined
  form.existing_attachment_url = row.attachment_url || ''
  attachmentFile.value = null
  dialogVisible.value = true
}

function openDetail(row: AnnouncementItem) {
  detail.value = row
  detailOpen.value = true
}

async function save() {
  if (!form.title.trim()) return ElMessage.warning('请填写公告标题')
  if (!form.content.trim()) return ElMessage.warning('请填写公告内容')
  saving.value = true
  try {
    const fd = new FormData()
    fd.append('title', form.title.trim())
    fd.append('content', form.content.trim())
    fd.append('urgency', form.urgency)
    if (form.class_group_id) fd.append('class_group_id', String(form.class_group_id))
    if (attachmentFile.value) fd.append('file', attachmentFile.value)
    if (editingId.value) {
      await updateAnnouncement(editingId.value, fd)
      ElMessage.success('公告已更新')
    } else {
      await createAnnouncement(fd)
      ElMessage.success('公告已发布')
    }
    dialogVisible.value = false
    await load()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '保存失败')
  } finally {
    saving.value = false
  }
}

async function toggleStatus(row: AnnouncementItem) {
  const withdrawing = row.status !== 'withdrawn'
  try {
    await ElMessageBox.confirm(
      withdrawing
        ? `撤回公告「${row.title}」？撤回后学生端立即不可见，记录与阅读统计仍保留。`
        : `重新发布公告「${row.title}」？学生端将恢复可见。`,
      withdrawing ? '撤回公告' : '重新发布',
      { type: 'warning' },
    )
  } catch {
    return
  }
  try {
    if (withdrawing) await withdrawAnnouncement(row.id)
    else await republishAnnouncement(row.id)
    ElMessage.success(withdrawing ? '已撤回' : '已重新发布')
    await load()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '操作失败')
  }
}

async function remove(row: AnnouncementItem) {
  try {
    await ElMessageBox.confirm(`确认删除公告「${row.title}」？删除后不可恢复。`, '删除公告', { type: 'warning' })
  } catch {
    return
  }
  try {
    await deleteAnnouncement(row.id)
    ElMessage.success('已删除')
    await load()
  } catch {
    ElMessage.error('删除失败')
  }
}

onMounted(load)
</script>

<style scoped>
.admin-service-page { padding: 20px 24px; }
.page-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 16px; margin-bottom: 14px; }
.page-head h1 { margin: 0 0 4px; font-size: 22px; color: #111318; }
.page-head p { margin: 0; color: #6b7280; font-size: 13px; }
.head-actions { display: flex; gap: 8px; }

.ann-toolbar { display: flex; align-items: center; gap: 12px; margin-bottom: 12px; }
.ann-filter {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  padding: 3px;
  background: #f2f5f9;
  border: 1px solid #e8edf5;
  border-radius: 10px;
}
.ann-filter-item {
  border: 0;
  background: transparent;
  color: #64748b;
  font-family: inherit;
  font-size: 13px;
  font-weight: 500;
  line-height: 1;
  padding: 7px 12px;
  border-radius: 8px;
  cursor: pointer;
  transition: color 0.15s ease, background-color 0.15s ease, box-shadow 0.15s ease;
}
.ann-filter-item em {
  margin-left: 5px;
  font-style: normal;
  font-size: 11px;
  color: #9aa0a6;
}
.ann-filter-item:hover { color: #334155; background: rgba(255, 255, 255, 0.7); }
.ann-filter-item.active {
  color: #2563eb;
  background: #ffffff;
  font-weight: 600;
  box-shadow: 0 1px 3px rgba(15, 23, 42, 0.1);
}
.ann-filter-item.active em { color: #2563eb; }
.ann-pagination { display: flex; justify-content: flex-end; margin-top: 12px; }
.ann-upload { display: flex; align-items: center; gap: 12px; flex-wrap: wrap; }
.ann-upload-tip { color: #9aa0a6; font-size: 11px; line-height: 1.5; }
.ann-existing-file { color: #2563eb; font-size: 12px; }
.ann-total { color: #9aa0a6; font-size: 12px; }

.ann-title {
  border: 0;
  background: none;
  padding: 0;
  color: #111318;
  font: inherit;
  text-align: left;
  cursor: pointer;
}
.ann-title:hover { color: #4d6bfe; text-decoration: underline; text-underline-offset: 3px; }

.ann-read { display: flex; flex-direction: column; gap: 4px; }
.ann-read-line { font-size: 12px; color: #6b7280; }
.ann-read-line b { color: #111318; font-size: 13px; }
.ann-read-line span { margin-left: 6px; color: #2563eb; font-weight: 600; }
.ann-read :deep(.el-progress-bar__outer) { background: #eef2f7; }

/* ===== 公告详情抽屉 ===== */
.ann-tags { display: flex; align-items: center; gap: 6px; margin-bottom: 12px; }
.ann-detail-title { margin: 0 0 8px; font-size: 18px; line-height: 1.55; color: #111318; }
.ann-detail-meta { margin: 0 0 18px; color: #6b7280; font-size: 13px; }
.ann-detail-section { margin-top: 18px; }
.ann-detail-section h4 { margin: 0 0 8px; font-size: 13px; color: #374151; }
.ann-read-detail { display: flex; flex-direction: column; gap: 6px; }
.ann-detail-content {
  margin: 0;
  color: #374151;
  font-size: 14px;
  line-height: 1.9;
  white-space: pre-wrap;
  word-break: break-word;
}
.ann-attachment { color: #4d6bfe; font-size: 13px; }
</style>