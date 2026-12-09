<template>
  <div class="sr-page">
    <header class="sr-head">
      <div>
        <h1>学习资源</h1>
        <p>维护专业课程、学习资料与时政信息；学生端网页资源页会直接展示</p>
      </div>
      <el-button type="primary" :icon="Plus" @click="openDialog()">新增资源</el-button>
    </header>

    <div class="sr-toolbar">
      <el-select v-model="category" clearable placeholder="全部分类" style="width: 180px" @change="load">
        <el-option v-for="c in categories" :key="c" :label="c" :value="c" />
      </el-select>
      <span class="sr-count">{{ list.length }} 条</span>
    </div>

    <el-table :data="list" v-loading="loading" stripe empty-text="暂无学习资源">
      <el-table-column prop="title" label="标题" min-width="220" />
      <el-table-column prop="category" label="分类" width="110" />
      <el-table-column prop="resource_type" label="类型" width="100">
        <template #default="{ row }">{{ typeLabel(row.resource_type) }}</template>
      </el-table-column>
      <el-table-column prop="course_id" label="课程 ID" width="90" />
      <el-table-column prop="description" label="简介" min-width="220" show-overflow-tooltip />
      <el-table-column prop="status" label="状态" width="90">
        <template #default="{ row }">
          <el-tag :type="row.status === 'published' ? 'success' : 'info'" size="small">
            {{ row.status === 'published' ? '已发布' : '草稿' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="130" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" @click="openDialog(row)">编辑</el-button>
          <el-button link type="danger" @click="remove(row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-dialog v-model="dialog" :title="form.id ? '编辑资源' : '新增资源'" width="520px">
      <el-form label-width="82px">
        <el-form-item label="标题"><el-input v-model="form.title" maxlength="200" /></el-form-item>
        <el-form-item label="分类">
          <el-select v-model="form.category" style="width: 100%">
            <el-option v-for="c in categories" :key="c" :label="c" :value="c" />
          </el-select>
        </el-form-item>
        <el-form-item label="类型">
          <el-select v-model="form.resource_type" style="width: 100%">
            <el-option v-for="t in typeOptions" :key="t.value" :label="t.label" :value="t.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="课程 ID"><el-input v-model="form.course_id" placeholder="可留空" /></el-form-item>
        <el-form-item label="简介"><el-input v-model="form.description" type="textarea" :rows="3" maxlength="500" show-word-limit /></el-form-item>
        <el-form-item label="文件地址"><el-input v-model="form.file_url" placeholder="上传后文件 URL，可留空" /></el-form-item>
        <el-form-item label="外链地址"><el-input v-model="form.link_url" placeholder="课程/文章外链，可留空" /></el-form-item>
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
        <el-button type="primary" :loading="saving" @click="save">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus } from '@element-plus/icons-vue'
import {
  adminCreateStudyResource, adminDeleteStudyResource, adminGetStudyResources, adminUpdateStudyResource,
  type StudyResource, type StudyResourceCategory, type StudyResourceType,
} from '@/api/resources'

const categories: StudyResourceCategory[] = ['专业课程', '学习资料', '时政信息']
const typeOptions: { label: string; value: StudyResourceType }[] = [
  { label: '课程', value: 'course' },
  { label: '文档', value: 'document' },
  { label: '视频', value: 'video' },
  { label: '外链', value: 'link' },
]
const list = ref<StudyResource[]>([])
const loading = ref(false)
const saving = ref(false)
const dialog = ref(false)
const category = ref('')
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

function typeLabel(t: string) { return typeOptions.find((x) => x.value === t)?.label || t }

async function load() {
  loading.value = true
  try {
    list.value = await adminGetStudyResources({ category: category.value || undefined })
  } catch { ElMessage.error('资源加载失败') } finally { loading.value = false }
}

function openDialog(row?: StudyResource) {
  if (row) {
    Object.assign(form, {
      id: row.id,
      title: row.title,
      category: row.category,
      resource_type: row.resource_type,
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

async function save() {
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
  } finally { saving.value = false }
}

async function remove(row: StudyResource) {
  try {
    await ElMessageBox.confirm(`删除学习资源「${row.title}」？`, '删除确认', { type: 'warning' })
    await adminDeleteStudyResource(row.id)
    ElMessage.success('已删除')
    await load()
  } catch { /* 用户取消 */ }
}

onMounted(load)
</script>

<style scoped>
.sr-page { padding: 24px; max-width: 1280px; margin: 0 auto; }
.sr-head { display: flex; justify-content: space-between; align-items: flex-end; gap: 16px; margin-bottom: 16px; }
.sr-head h1 { margin: 0; font-size: 24px; color: #14171a; }
.sr-head p { margin: 6px 0 0; font-size: 13px; color: #6b7280; }
.sr-toolbar { display: flex; align-items: center; gap: 10px; margin-bottom: 10px; }
.sr-count { margin-left: auto; font-size: 12px; color: #9aa0a6; }
</style>