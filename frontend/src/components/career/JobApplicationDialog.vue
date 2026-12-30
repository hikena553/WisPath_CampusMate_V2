<template>
  <el-dialog
    v-model="visible"
    :title="editing ? '编辑投递记录' : '补记投递记录'"
    width="560px"
    append-to-body
    destroy-on-close
    class="job-app-dialog"
    @closed="reset"
  >
    <div class="jad-body">
      <div class="jad-tip">
        <b>站内投递记录</b>：保存后直接计入「我的投递」，可在列表中随时更新查看、面试、录用状态，不会自动跳转外部平台。若要从热榜选岗投递，请点击「热榜选岗投递」。
      </div>

      <el-form label-position="top" :model="form">
        <el-form-item label="目标平台" required>
          <el-select
            v-model="form.platform_id"
            placeholder="选择就业平台"
            filterable
            style="width: 100%"
          >
            <el-option
              v-for="p in platforms"
              :key="p.id"
              :label="p.name"
              :value="p.id"
            >
              <span>{{ p.name }}</span>
              <span class="jad-opt-cat">{{ categoryLabel(p.category) }}</span>
            </el-option>
          </el-select>
        </el-form-item>

        <div class="jad-row">
          <el-form-item label="岗位名称" required>
            <el-input v-model="form.job_title" maxlength="120" placeholder="如：Java 后端开发工程师" />
          </el-form-item>
          <el-form-item label="企业名称">
            <el-input v-model="form.company" maxlength="120" placeholder="如：中国移动" />
          </el-form-item>
        </div>

        <div class="jad-row">
          <el-form-item label="工作城市">
            <el-input v-model="form.city" maxlength="60" placeholder="如：成都" />
          </el-form-item>
          <el-form-item label="投递状态">
            <el-select v-model="form.status" style="width: 100%">
              <el-option v-for="s in statusOptions" :key="s.value" :label="s.label" :value="s.value" />
            </el-select>
          </el-form-item>
        </div>

        <el-form-item label="使用的简历">
          <el-select v-model="form.resume_filename" clearable placeholder="从我的简历中选择（可选）" style="width: 100%">
            <el-option
              v-for="r in resumes"
              :key="r.id"
              :label="r.is_current ? `${r.filename}（当前使用）` : r.filename"
              :value="r.filename"
            />
          </el-select>
          <div v-if="!resumes.length" class="jad-platform-hint">
            还没有简历？先关闭弹窗，在「求职中心」顶部点击「用成长档案生成简历」。
          </div>
        </el-form-item>

        <el-form-item label="备注">
          <el-input
            v-model="form.note"
            type="textarea"
            :rows="2"
            maxlength="500"
            show-word-limit
            placeholder="如：内推码、截止日期、面试安排等"
          />
        </el-form-item>
      </el-form>
    </div>

    <template #footer>
      <div class="jad-footer">
        <el-button @click="visible = false">取消</el-button>
        <el-button v-if="!editing" type="primary" plain :loading="saving" @click="submit">保存投递记录</el-button>
        <el-button v-if="editing" type="primary" :loading="saving" @click="submit">保存修改</el-button>
      </div>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import {
  createJobApplication,
  updateJobApplication,
  type ApplicationStatus,
  type JobApplication,
  type JobPlatform,
  type JobApplicationPayload,
} from '@/api/career'
import type { Resume } from '@/api/portfolio'

const props = defineProps<{
  modelValue: boolean
  platforms: JobPlatform[]
  resumes: Resume[]
  editing?: JobApplication | null
  preset?: Partial<JobApplicationPayload> | null
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', v: boolean): void
  (e: 'saved', app: JobApplication): void
}>()

const visible = computed({
  get: () => props.modelValue,
  set: (v: boolean) => emit('update:modelValue', v),
})

const saving = ref(false)

const statusOptions: { value: ApplicationStatus; label: string }[] = [
  { value: 'todo', label: '待投递' },
  { value: 'applied', label: '已投递' },
  { value: 'viewed', label: '已查看' },
  { value: 'interview', label: '面试中' },
  { value: 'offer', label: '已录用' },
  { value: 'rejected', label: '未通过' },
  { value: 'archived', label: '已归档' },
]

const form = reactive({
  platform_id: undefined as number | undefined,
  job_title: '',
  company: '',
  city: '',
  status: 'applied' as ApplicationStatus,
  resume_filename: '',
  note: '',
})

function categoryLabel(c: string) {
  return { comprehensive: '综合招聘', soe: '央国企', campus: '就业服务', gig: '兼职外包' }[c] || c
}

function reset() {
  form.platform_id = undefined
  form.job_title = ''
  form.company = ''
  form.city = ''
  form.status = 'applied'
  form.resume_filename = ''
  form.note = ''
}

function fill() {
  reset()
  const src: Partial<JobApplicationPayload> | undefined = props.editing
    ? {
        platform_id: props.editing.platform_id ?? undefined,
        job_title: props.editing.job_title,
        company: props.editing.company || '',
        city: props.editing.city || '',
        status: props.editing.status,
        resume_filename: props.editing.resume_filename || '',
        note: props.editing.note || '',
      }
    : props.preset || undefined
  if (!src) {
    const current = props.resumes.find((r) => r.is_current)
    if (current) form.resume_filename = current.filename
    return
  }
  if (src.platform_id) form.platform_id = src.platform_id
  else if (src.platform_name) {
    // 智能体只给了平台名（如 BOSS直聘）：按名称模糊匹配内置平台
    const key = src.platform_name.trim().toLowerCase()
    const hit = props.platforms.find((p) => p.name.toLowerCase().includes(key) || key.includes(p.name.toLowerCase()))
    if (hit) form.platform_id = hit.id
  }
  if (src.job_title) form.job_title = src.job_title
  if (src.company) form.company = src.company
  if (src.city) form.city = src.city
  if (src.status) form.status = src.status
  if (src.resume_filename) form.resume_filename = src.resume_filename
  if (src.note) form.note = src.note
}

watch(
  () => props.modelValue,
  (open) => {
    if (open) fill()
  },
)

async function submit() {
  if (!form.platform_id) {
    ElMessage.warning('请选择目标平台')
    return
  }
  if (!form.job_title.trim()) {
    ElMessage.warning('请填写岗位名称')
    return
  }
  saving.value = true
  try {
    const payload: JobApplicationPayload = {
      platform_id: form.platform_id,
      job_title: form.job_title.trim(),
      company: form.company.trim() || undefined,
      city: form.city.trim() || undefined,
      status: form.status,
      resume_filename: form.resume_filename || undefined,
      note: form.note.trim() || undefined,
      source: props.editing ? undefined : props.preset?.source || 'manual',
      notice_id: props.editing ? undefined : props.preset?.notice_id ?? undefined,
    }
    const app = props.editing
      ? await updateJobApplication(props.editing.id, payload)
      : await createJobApplication(payload)
    ElMessage.success(props.editing ? '投递记录已更新' : '投递记录已保存')
    emit('saved', app)
    visible.value = false
  } catch (e) {
    console.error(e)
  } finally {
    saving.value = false
  }
}
</script>

<style scoped>
.jad-body { padding: 0 4px; }
.jad-tip {
  font-size: 12.5px;
  line-height: 1.7;
  color: var(--text-secondary, #666);
  background: var(--bg-primary, #f8f9fc);
  border: 1px solid var(--border-color, rgba(0, 0, 0, .06));
  border-radius: 10px;
  padding: 10px 12px;
  margin-bottom: 14px;
}
.jad-tip b { color: var(--text-primary, #1a1a2e); }
.jad-row { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; }
.jad-opt-cat { float: right; font-size: 11px; color: #909399; margin-left: 8px; }
.jad-platform-hint {
  font-size: 12px;
  color: #909399;
  margin-top: 4px;
  word-break: break-all;
  line-height: 1.5;
}
.jad-platform-hint a { color: #5b8def; }
.jad-footer { display: flex; justify-content: flex-end; gap: 8px; }
@media (max-width: 640px) {
  .jad-row { grid-template-columns: 1fr; gap: 0; }
}
</style>
