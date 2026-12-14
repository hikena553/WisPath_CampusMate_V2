<template>
  <section class="as-card">
    <header class="as-head">
      <div>
        <span class="as-kicker">教务服务</span>
        <h3>选课与重修</h3>
        <p>选课、重修、缓考需登录教务系统完成；这里只登记重修意向，最终结果以教务为准。</p>
      </div>
      <button type="button" class="as-primary" @click="dialogVisible = true">登记重修意向</button>
    </header>

    <div class="as-links">
      <a href="https://jwgl.mycc.edu.cn" target="_blank" rel="noopener" class="as-link">
        <b>教务系统</b><span>选课 / 重修 / 缓考（新窗口）</span>
      </a>
      <a href="https://jwgl.mycc.edu.cn" target="_blank" rel="noopener" class="as-link">
        <b>成绩与学籍</b><span>成绩查询 / 证明下载（新窗口）</span>
      </a>
    </div>

    <div v-if="intents.length" class="as-list">
      <div v-for="item in intents" :key="item.id" class="as-row">
        <div>
          <b>{{ item.course_name }}</b>
          <span>{{ item.semester }} · {{ item.status_label }}</span>
        </div>
        <button
          v-if="item.status === 'pending'"
          type="button"
          class="as-cancel"
          :disabled="cancelling === item.id"
          @click="cancel(item)"
        >{{ cancelling === item.id ? '撤销中' : '撤销' }}</button>
      </div>
    </div>
    <el-empty v-else description="还没有重修意向" :image-size="46" />

    <el-dialog v-model="dialogVisible" title="登记重修意向" width="440px" append-to-body>
      <el-form label-width="76px">
        <el-form-item label="课程" required>
          <el-input v-model="form.course_name" placeholder="如：高等数学(上)" />
        </el-form-item>
        <el-form-item label="学期" required>
          <el-select v-model="form.semester" style="width: 100%">
            <el-option v-for="s in semesterOptions" :key="s.value" :label="s.label" :value="s.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="原因">
          <el-input v-model="form.reason" type="textarea" :rows="3" placeholder="如：本学期未通过，计划下学期重修" />
        </el-form-item>
      </el-form>
      <p class="as-hint">提交后由管理员审核；即使受理，也需到教务系统正式选课。</p>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submit">提交登记</el-button>
      </template>
    </el-dialog>
  </section>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { cancelRetakeIntent, createRetakeIntent, getMyRetakeIntents, type RetakeIntent } from '@/api/retake'
import { getAcademicSemesters, type AcademicSemester } from '@/api/academic'
import { currentSemesterValue } from '@/utils/academicCalendar'

const intents = ref<RetakeIntent[]>([])
const semesters = ref<AcademicSemester[]>([])
const dialogVisible = ref(false)
const saving = ref(false)
const cancelling = ref<number | null>(null)
const form = reactive({ course_name: '', semester: currentSemesterValue(), reason: '' })

const semesterOptions = computed(() =>
  semesters.value.length
    ? semesters.value
    : [{ value: currentSemesterValue(), label: currentSemesterValue(), current: true }],
)

async function load() {
  try {
    const [rows, list] = await Promise.all([
      getMyRetakeIntents(),
      getAcademicSemesters().catch(() => [] as AcademicSemester[]),
    ])
    intents.value = rows
    semesters.value = list
  } catch {
    intents.value = []
  }
}

async function submit() {
  if (!form.course_name.trim() || !form.semester) {
    ElMessage.warning('请填写课程与学期')
    return
  }
  saving.value = true
  try {
    await createRetakeIntent({
      course_name: form.course_name.trim(),
      semester: form.semester,
      reason: form.reason.trim() || undefined,
    })
    ElMessage.success('重修意向已登记')
    dialogVisible.value = false
    form.course_name = ''
    form.reason = ''
    await load()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '登记失败')
  } finally {
    saving.value = false
  }
}

async function cancel(item: RetakeIntent) {
  cancelling.value = item.id
  try {
    await cancelRetakeIntent(item.id)
    ElMessage.success('已撤销')
    await load()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '撤销失败')
  } finally {
    cancelling.value = null
  }
}

onMounted(load)
</script>

<style scoped>
.as-card { background: #fff; border-radius: 16px; padding: 18px 20px; box-shadow: 0 1px 2px rgba(17, 19, 24, .04); }
.as-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 14px; margin-bottom: 14px; }
.as-kicker { font-size: 11px; font-weight: 600; letter-spacing: .08em; color: #2563eb; text-transform: uppercase; }
.as-head h3 { margin: 4px 0 4px; font-size: 17px; color: #111318; }
.as-head p { margin: 0; font-size: 12px; line-height: 1.6; color: #6b7280; }
.as-primary { border: 0; border-radius: 9px; background: #111318; color: #fff; font-size: 12.5px; padding: 8px 14px; cursor: pointer; flex: none; }
.as-links { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 10px; margin-bottom: 14px; }
.as-link { display: flex; flex-direction: column; gap: 3px; padding: 12px 14px; border-radius: 12px; background: #f7f8fa; text-decoration: none; }
.as-link b { font-size: 13px; color: #111318; }
.as-link span { font-size: 11px; color: #6b7280; }
.as-list { display: flex; flex-direction: column; gap: 8px; }
.as-row { display: flex; align-items: center; justify-content: space-between; gap: 10px; padding: 10px 12px; border-radius: 10px; background: #fafbfc; }
.as-row b { font-size: 13px; color: #111318; }
.as-row span { margin-left: 8px; font-size: 11px; color: #9ca3af; }
.as-cancel { border: 0; background: transparent; color: #d14343; font-size: 12px; cursor: pointer; }
.as-cancel:disabled { color: #b6bac1; cursor: default; }
.as-hint { margin: 6px 0 0; font-size: 11px; color: #9ca3af; line-height: 1.5; }
@media (max-width: 767px) {
  .as-head { flex-direction: column; }
  .as-links { grid-template-columns: 1fr; }
}
</style>
