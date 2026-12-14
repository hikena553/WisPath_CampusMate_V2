<!-- 管理端「内容管理 → 内容列表」：学习资源与外部资讯的统一列表 -->
<template>
  <div class="cl-panel">
    <div class="cl-toolbar">
      <div class="cl-filter" role="tablist" aria-label="内容类型">
        <button
          v-for="opt in typeOptions"
          :key="opt.value"
          type="button"
          role="tab"
          :aria-selected="type === opt.value"
          class="cl-filter-item"
          :class="{ active: type === opt.value }"
          @click="setType(opt.value)"
        >{{ opt.label }}</button>
      </div>
      <el-input
        v-model="keyword"
        clearable
        placeholder="搜索标题 / 简介"
        style="width: 240px"
        @keyup.enter="onFilterChange"
        @clear="onFilterChange"
      >
        <template #prefix><el-icon><Search /></el-icon></template>
      </el-input>
      <el-button :icon="RefreshCw" :loading="loading" @click="load">刷新</el-button>
      <span class="cl-total">共 {{ total }} 条</span>
      <button v-if="hasFilter" type="button" class="cl-clear-filter" @click="clearFilters">清除筛选</button>
      <span class="cl-spacer"></span>
      <el-button type="primary" :icon="Plus" @click="openStudy()">新增学习资源</el-button>
    </div>

    <el-table v-loading="loading" :data="rows" stripe empty-text="暂无内容">
      <el-table-column label="标题" min-width="240" show-overflow-tooltip>
        <template #default="{ row }">
          <div class="cl-title">
            <el-tag v-if="row.content_type === 'feed' && row.is_highlight" size="small" type="danger" effect="dark">置顶</el-tag>
            <button type="button" class="cl-title-btn" :title="row.title" @click="openDetail(row)">{{ row.title }}</button>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="类型" width="96">
        <template #default="{ row }">
          <el-tag size="small" :type="row.content_type === 'study' ? 'primary' : 'warning'" effect="light">
            {{ row.content_type === 'study' ? '学习资源' : '外部资讯' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="category_label" label="分类" width="110" />
      <el-table-column prop="source" label="来源" min-width="120" show-overflow-tooltip />
      <el-table-column label="状态" width="90">
        <template #default="{ row }">
          <el-tag size="small" :type="statusType(row)" effect="light">{{ row.status_label }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="时间" width="150">
        <template #default="{ row }">{{ fmtTime(row.published_at || row.created_at) }}</template>
      </el-table-column>
      <el-table-column label="操作" width="250" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" size="small" @click="openDetail(row)">详情</el-button>
          <template v-if="row.content_type === 'study'">
            <el-button link type="primary" size="small" @click="openStudy(row)">编辑</el-button>
            <el-button link type="danger" size="small" @click="removeStudy(row)">删除</el-button>
          </template>
          <template v-else>
            <el-button link type="primary" size="small" @click="toggleHighlight(row)">
              {{ row.is_highlight ? '取消置顶' : '置顶' }}
            </el-button>
            <el-button v-if="row.status !== 'approved'" link type="success" size="small" @click="review(row, 'approved')">通过</el-button>
            <el-button v-if="row.status !== 'rejected'" link type="warning" size="small" @click="review(row, 'rejected')">驳回</el-button>
            <el-button link type="danger" size="small" @click="removeFeed(row)">删除</el-button>
          </template>
        </template>
      </el-table-column>
    </el-table>

    <div v-if="total > 0" class="cl-pager">
      <el-pagination
        v-model:current-page="page"
        v-model:page-size="pageSize"
        :page-sizes="[20, 50, 100]"
        :total="total"
        layout="total, sizes, prev, pager, next, jumper"
        @size-change="onPageSizeChange"
        @current-change="load"
      />
    </div>

    <!-- 学习资源新增 / 编辑 -->
    <el-dialog v-model="dialog" :title="form.id ? '编辑学习资源' : '新增学习资源'" width="560px">
      <el-form label-width="82px">
        <el-form-item label="标题"><el-input v-model="form.title" maxlength="200" /></el-form-item>
        <el-form-item label="分类">
          <el-select v-model="form.category" style="width: 100%">
            <el-option v-for="c in categories" :key="c" :label="c" :value="c" />
          </el-select>
        </el-form-item>
        <el-form-item label="类型">
          <el-select v-model="form.resource_type" style="width: 100%">
            <el-option v-for="t in typeSelectOptions" :key="t.value" :label="t.label" :value="t.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="课程 ID"><el-input v-model="form.course_id" placeholder="可留空" /></el-form-item>
        <el-form-item label="简介">
          <el-input v-model="form.description" type="textarea" :rows="3" maxlength="300" show-word-limit placeholder="约 300 字" />
        </el-form-item>
        <el-form-item label="文件地址"><el-input v-model="form.file_url" placeholder="文件 URL，可留空" /></el-form-item>
        <el-form-item label="外链地址"><el-input v-model="form.link_url" placeholder="外链 URL，可留空" /></el-form-item>
        <el-form-item label="封面地址"><el-input v-model="form.cover_url" placeholder="可选" /></el-form-item>
        <el-form-item label="状态">
          <el-select v-model="form.status" style="width: 100%">
            <el-option label="已发布" value="published" />
            <el-option label="草稿" value="draft" />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialog = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="saveStudy">保存</el-button>
      </template>
    </el-dialog>

    <!-- 内容详情 -->
    <el-drawer v-model="detailOpen" title="内容详情" size="480px">
      <template v-if="detail">
        <div class="cl-detail-tags">
          <el-tag size="small" :type="detail.content_type === 'study' ? 'primary' : 'warning'" effect="light">
            {{ detail.content_type === 'study' ? '学习资源' : '外部资讯' }}
          </el-tag>
          <el-tag size="small" effect="plain">{{ detail.category_label }}</el-tag>
          <el-tag size="small" :type="statusType(detail)" effect="light">{{ detail.status_label }}</el-tag>
          <el-tag v-if="detail.is_highlight" size="small" type="danger" effect="dark">置顶</el-tag>
        </div>

        <h3 class="cl-detail-title">{{ detail.title }}</h3>
        <p class="cl-detail-meta">来源：{{ detail.source }} · {{ fmtTime(detail.published_at || detail.created_at) }}</p>
        <p v-if="detail.content_type === 'study'" class="cl-detail-meta">
          资源类型：{{ detail.sub_type_label || '—' }}
          <span v-if="detail.course_id"> · 关联课程 #{{ detail.course_id }}</span>
        </p>

        <img v-if="detail.cover_url" :src="detail.cover_url" class="cl-detail-cover" alt="封面" />

        <section class="cl-detail-section">
          <h4>简介 / 摘要</h4>
          <div v-if="summaryLoading" class="cl-detail-loading">
            <el-icon class="is-loading"><Loading /></el-icon>
            正在从原文提取约 300 字摘要…
          </div>
          <p v-else class="cl-detail-summary">
            {{ detail.summary || (detail.content_type === 'study' ? '该资源未填写简介。' : '该来源未提供摘要，可打开原文查看完整内容。') }}
          </p>
          <el-button
            v-if="!summaryLoading && needsSummary(detail)"
            link
            type="primary"
            size="small"
            class="cl-summary-btn"
            @click="loadSummary(detail)"
          >提取摘要（约 300 字）</el-button>
        </section>

        <section class="cl-detail-section">
          <h4>链接</h4>
          <a v-if="detail.link" :href="detail.link" target="_blank" rel="noopener" class="cl-detail-link">{{ detail.link }}</a>
          <span v-else class="cl-detail-empty">暂无链接</span>
        </section>

        <div class="cl-detail-actions">
          <a
            v-if="detail.link"
            :href="detail.link"
            target="_blank"
            rel="noopener"
            class="el-button el-button--primary cl-detail-open"
          >{{ detail.content_type === 'study' ? '打开资源' : '打开原文' }}</a>
          <el-button v-if="detail.content_type === 'study'" @click="editFromDetail">编辑</el-button>
          <template v-else>
            <el-button @click="detailAction('highlight')">{{ detail.is_highlight ? '取消置顶' : '置顶' }}</el-button>
            <el-button v-if="detail.status !== 'approved'" type="success" plain @click="detailAction('approved')">通过</el-button>
            <el-button v-if="detail.status !== 'rejected'" type="warning" plain @click="detailAction('rejected')">驳回</el-button>
          </template>
        </div>
      </template>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Loading } from '@element-plus/icons-vue'
import { Plus, RefreshCw, Search } from 'lucide-vue-next'
import {
  deleteAdminFeedItem, generateContentSummary, getAdminContents, updateAdminFeedItem,
  type AdminContentItem,
} from '@/api/admin'
import {
  adminCreateStudyResource, adminDeleteStudyResource, adminUpdateStudyResource,
  type StudyResourceCategory, type StudyResourceType,
} from '@/api/resources'

type ContentFilter = 'all' | 'study' | 'feed'

const props = withDefaults(defineProps<{ initialType?: ContentFilter }>(), { initialType: 'all' })

const route = useRoute()
const router = useRouter()

const typeOptions = [
  { label: '全部', value: 'all' },
  { label: '学习资源', value: 'study' },
  { label: '外部资讯', value: 'feed' },
]
const categories: StudyResourceCategory[] = ['专业课程', '学习资料', '行业资讯', '时政信息', '校园信息']
const typeSelectOptions: { label: string; value: StudyResourceType }[] = [
  { label: '课程', value: 'course' },
  { label: '文档', value: 'document' },
  { label: '视频', value: 'video' },
  { label: '外链', value: 'link' },
]

const type = ref<ContentFilter>(props.initialType)
const keyword = ref('')
const page = ref(1)
const pageSize = ref(20)
const total = ref(0)
const rows = ref<AdminContentItem[]>([])
const loading = ref(false)

const dialog = ref(false)
const saving = ref(false)
const detailOpen = ref(false)
const detail = ref<AdminContentItem | null>(null)
const summaryLoading = ref(false)
const summaryTried = new Set<number>()
const form = reactive({
  id: 0,
  title: '',
  category: '学习资料' as StudyResourceCategory,
  resource_type: 'link' as StudyResourceType,
  course_id: '',
  description: '',
  file_url: '',
  link_url: '',
  cover_url: '',
  status: 'published',
})

function fmtTime(v: string | null) {
  if (!v) return '—'
  const d = new Date(v)
  return Number.isNaN(d.getTime()) ? v.slice(0, 16).replace('T', ' ') : d.toLocaleString('zh-CN', { hour12: false })
}

function statusType(row: AdminContentItem): 'success' | 'warning' | 'danger' | 'info' {
  if (row.content_type === 'study') return row.status === 'published' ? 'success' : 'info'
  if (row.status === 'approved') return 'success'
  if (row.status === 'pending') return 'warning'
  return 'danger'
}

async function load() {
  loading.value = true
  try {
    const res = await getAdminContents({
      content_type: type.value,
      q: keyword.value.trim() || undefined,
      page: page.value,
      page_size: pageSize.value,
    })
    rows.value = res.items
    total.value = res.total
  } catch {
    ElMessage.error('内容列表加载失败')
  } finally {
    loading.value = false
  }
}

const hasFilter = computed(() => type.value !== 'all' || !!keyword.value.trim())

function clearFilters() {
  if (!hasFilter.value) return
  type.value = 'all'
  keyword.value = ''
  page.value = 1
  const query = { ...route.query }
  delete query.type
  void router.replace({ query })
  load()
}

function setType(v: string) {
  if (type.value === v) return
  type.value = v as ContentFilter
  onFilterChange()
  // 同步到地址栏，刷新后保持当前筛选
  if (route.query.type !== v) {
    void router.replace({ query: { ...route.query, type: v } })
  }
}

function onFilterChange() {
  page.value = 1
  load()
}

function onPageSizeChange() {
  page.value = 1
  load()
}

function openStudy(row?: AdminContentItem) {
  if (row) {
    Object.assign(form, {
      id: row.id,
      title: row.title,
      category: row.category as StudyResourceCategory,
      resource_type: (row.sub_type || 'link') as StudyResourceType,
      course_id: row.course_id ? String(row.course_id) : '',
      description: row.description || '',
      file_url: row.file_url || '',
      link_url: row.link_url || '',
      cover_url: row.cover_url || '',
      status: row.status,
    })
  } else {
    Object.assign(form, {
      id: 0, title: '', category: '学习资料', resource_type: 'link', course_id: '',
      description: '', file_url: '', link_url: '', cover_url: '', status: 'published',
    })
  }
  dialog.value = true
}

function needsSummary(row: AdminContentItem) {
  return row.content_type === 'feed' && (!row.summary || row.summary.length < 220)
}

async function loadSummary(row: AdminContentItem | null = detail.value) {
  if (!row || row.content_type !== 'feed' || summaryLoading.value) return
  summaryLoading.value = true
  summaryTried.add(row.id)
  try {
    const res = await generateContentSummary(row.id)
    row.summary = res.summary
    const inList = rows.value.find((r) => r.content_type === 'feed' && r.id === row.id)
    if (inList) inList.summary = res.summary
  } catch (e: any) {
    // 422 = 原文本身没有可提取的正文，静默回退到原文链接
    if (e?.response?.status !== 422) {
      ElMessage.error('摘要提取失败，可打开原文查看')
    }
  } finally {
    summaryLoading.value = false
  }
}

function openDetail(row: AdminContentItem) {
  detail.value = row
  detailOpen.value = true
  // 外部资讯缺摘要时自动尝试补全一次；失败后仍保留手动提取按钮
  if (needsSummary(row) && !summaryTried.has(row.id)) {
    void loadSummary(row)
  }
}

function editFromDetail() {
  if (!detail.value) return
  const row = detail.value
  detailOpen.value = false
  openStudy(row)
}

async function detailAction(action: 'highlight' | 'approved' | 'rejected') {
  const row = detail.value
  if (!row) return
  try {
    if (action === 'highlight') {
      await updateAdminFeedItem(row.id, { is_highlight: !row.is_highlight })
      row.is_highlight = !row.is_highlight
      ElMessage.success(row.is_highlight ? '已置顶' : '已取消置顶')
    } else {
      await updateAdminFeedItem(row.id, { review_status: action })
      row.status = action
      row.status_label = action === 'approved' ? '已通过' : '已驳回'
      ElMessage.success(action === 'approved' ? '已通过，学生端可见' : '已驳回，学生端不可见')
    }
    await load()
  } catch {
    ElMessage.error('操作失败')
  }
}

async function saveStudy() {
  if (!form.title.trim()) { ElMessage.warning('请填写标题'); return }
  if (!form.file_url.trim() && !form.link_url.trim()) { ElMessage.warning('文件地址或外链至少填一个'); return }
  saving.value = true
  try {
    const payload = {
      title: form.title.trim(),
      category: form.category,
      resource_type: form.resource_type,
      course_id: form.course_id ? Number(form.course_id) : null,
      description: form.description.trim() || null,
      file_url: form.file_url.trim() || null,
      link_url: form.link_url.trim() || null,
      cover_url: form.cover_url.trim() || null,
      status: form.status,
    }
    if (form.id) await adminUpdateStudyResource(form.id, payload)
    else await adminCreateStudyResource(payload)
    ElMessage.success('已保存')
    dialog.value = false
    await load()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '保存失败')
  } finally {
    saving.value = false
  }
}

async function removeStudy(row: AdminContentItem) {
  try {
    await ElMessageBox.confirm(`删除学习资源「${row.title}」？`, '删除确认', { type: 'warning' })
  } catch {
    return
  }
  try {
    await adminDeleteStudyResource(row.id)
    ElMessage.success('已删除')
    await load()
  } catch {
    ElMessage.error('删除失败')
  }
}

async function toggleHighlight(row: AdminContentItem) {
  try {
    await updateAdminFeedItem(row.id, { is_highlight: !row.is_highlight })
    ElMessage.success(row.is_highlight ? '已取消置顶' : '已置顶')
    await load()
  } catch {
    ElMessage.error('操作失败')
  }
}

async function review(row: AdminContentItem, status: 'approved' | 'rejected') {
  try {
    await updateAdminFeedItem(row.id, { review_status: status })
    ElMessage.success(status === 'approved' ? '已通过，学生端可见' : '已驳回，学生端不可见')
    await load()
  } catch {
    ElMessage.error('审核失败')
  }
}

async function removeFeed(row: AdminContentItem) {
  try {
    await ElMessageBox.confirm(`确认删除该条资讯「${row.title}」？`, '删除确认', { type: 'warning' })
  } catch {
    return
  }
  try {
    await deleteAdminFeedItem(row.id)
    ElMessage.success('已删除')
    await load()
  } catch {
    ElMessage.error('删除失败')
  }
}

watch(() => props.initialType, (v) => {
  if (v === type.value) return
  type.value = v
  page.value = 1
  load()
})

onMounted(load)
</script>

<style scoped>
.cl-panel { padding-top: 4px; }
.cl-toolbar {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 12px;
  flex-wrap: wrap;
}
.cl-filter {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  padding: 3px;
  background: #f2f5f9;
  border: 1px solid #e8edf5;
  border-radius: 10px;
}
.cl-filter-item {
  border: 0;
  background: transparent;
  color: #64748b;
  font-family: inherit;
  font-size: 13px;
  font-weight: 500;
  line-height: 1;
  padding: 7px 14px;
  border-radius: 8px;
  cursor: pointer;
  transition: color 0.15s ease, background-color 0.15s ease, box-shadow 0.15s ease;
}
.cl-filter-item:hover { color: #334155; background: rgba(255, 255, 255, 0.7); }
.cl-filter-item.active {
  color: #2563eb;
  background: #ffffff;
  font-weight: 600;
  box-shadow: 0 1px 3px rgba(15, 23, 42, 0.1);
}
.cl-total { color: #9aa0a6; font-size: 12px; }
.cl-clear-filter {
  border: 0;
  background: none;
  padding: 0;
  color: #4d6bfe;
  font-family: inherit;
  font-size: 12px;
  cursor: pointer;
}
.cl-clear-filter:hover { text-decoration: underline; text-underline-offset: 3px; }
.cl-spacer { flex: 1; }
.cl-title { display: flex; align-items: center; gap: 6px; min-width: 0; }
.cl-title-btn {
  min-width: 0;
  padding: 0;
  border: 0;
  background: none;
  color: #111318;
  font: inherit;
  text-align: left;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  cursor: pointer;
}
.cl-title-btn:hover { color: #4d6bfe; text-decoration: underline; text-underline-offset: 3px; }
.cl-pager { display: flex; justify-content: flex-end; margin-top: 14px; }

/* ===== 详情抽屉 ===== */
.cl-detail-tags { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; margin-bottom: 12px; }
.cl-detail-title { margin: 0 0 10px; font-size: 18px; line-height: 1.55; color: #111318; }
.cl-detail-meta { margin: 0 0 4px; color: #6b7280; font-size: 13px; }
.cl-detail-cover { width: 100%; border-radius: 10px; margin: 14px 0; }
.cl-detail-section { margin-top: 18px; }
.cl-detail-section h4 { margin: 0 0 8px; font-size: 13px; color: #374151; }
.cl-detail-summary {
  margin: 0;
  color: #374151;
  font-size: 13px;
  line-height: 1.8;
  white-space: pre-wrap;
  word-break: break-word;
}
.cl-detail-link { color: #4d6bfe; font-size: 12.5px; word-break: break-all; }
.cl-detail-empty { color: #9ca3af; font-size: 13px; }
.cl-detail-loading { display: flex; align-items: center; gap: 6px; color: #6b7280; font-size: 13px; }
.cl-summary-btn { margin-top: 6px; padding-left: 0; }
.cl-detail-actions {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
  margin-top: 24px;
  padding-top: 16px;
  border-top: 1px solid #eef0f3;
}
.cl-detail-open { text-decoration: none; }
</style>