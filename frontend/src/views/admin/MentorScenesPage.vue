<template>
  <div class="ms-page" :class="{ 'is-embedded': embedded }">
    <header v-if="!embedded" class="ms-head">
      <div>
        <h1>AI 成长导师</h1>
        <p>配置学生端导师场景、提示词与知识分类；保存后学生网页端场景入口立即生效</p>
      </div>
      <el-button type="primary" :icon="Plus" @click="openDialog()">新增场景</el-button>
    </header>
    <div v-else class="ms-embed-bar">
      <span>共 {{ list.length }} 个场景，配置保存后学生网页端立即生效</span>
      <el-button type="primary" :icon="Plus" @click="openDialog()">新增场景</el-button>
    </div>

    <el-table :data="list" v-loading="loading" stripe empty-text="暂无导师场景">
      <el-table-column label="场景" min-width="200">
        <template #default="{ row }">
          <div class="ms-scene">
            <span class="ms-glyph" :style="{ color: row.color, background: row.tint }">{{ row.glyph }}</span>
            <div><b>{{ row.title }}</b><em>{{ row.key }}</em></div>
          </div>
        </template>
      </el-table-column>
      <el-table-column prop="description" label="说明" min-width="200" show-overflow-tooltip />
      <el-table-column prop="knowledge_categories" label="知识分类" width="180" show-overflow-tooltip />
      <el-table-column prop="version" label="版本" width="80" />
      <el-table-column prop="sort_order" label="排序" width="80" />
      <el-table-column prop="enabled" label="启用" width="80">
        <template #default="{ row }">
          <el-tag :type="row.enabled ? 'success' : 'info'" size="small">{{ row.enabled ? '启用' : '停用' }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="210" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" @click="openDialog(row)">编辑</el-button>
          <el-button link @click="showVersions(row)">版本</el-button>
          <el-button link type="danger" @click="remove(row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-dialog v-model="dialog" :title="form.id ? '编辑导师场景' : '新增导师场景'" width="600px">
      <el-form label-width="86px">
        <el-form-item label="场景 Key"><el-input v-model="form.key" maxlength="30" placeholder="plan / major / career..." /></el-form-item>
        <el-form-item label="标题"><el-input v-model="form.title" maxlength="50" /></el-form-item>
        <el-form-item label="说明"><el-input v-model="form.description" maxlength="120" /></el-form-item>
        <el-form-item label="图标字"><el-input v-model="form.glyph" maxlength="4" style="width: 120px" /></el-form-item>
        <el-form-item label="主色/底色">
          <el-input v-model="form.color" style="width: 130px; margin-right: 8px" />
          <el-input v-model="form.tint" style="width: 130px" />
        </el-form-item>
        <el-form-item label="提示词">
          <el-input v-model="form.prompt" type="textarea" :rows="6" maxlength="2000" show-word-limit />
        </el-form-item>
        <el-form-item label="知识分类">
          <el-input v-model="form.knowledge_categories" placeholder="逗号分隔，如：学习方法,就业政策,考研" />
        </el-form-item>
        <el-form-item label="排序"><el-input-number v-model="form.sort_order" :min="0" :max="999" /></el-form-item>
        <el-form-item label="启用"><el-switch v-model="form.enabled" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialog = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="versionsOpen" title="提示词版本" width="560px">
      <div v-if="versions.length" class="ms-versions">
        <div v-for="v in versions" :key="v.id" class="ms-version">
          <div class="ms-version-head">
            <b>v{{ v.version }}</b>
            <span>{{ v.created_at?.slice(0, 16).replace('T', ' ') }}</span>
          </div>
          <p>{{ v.prompt }}</p>
        </div>
      </div>
      <el-empty v-else description="暂无版本记录" />
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus } from '@element-plus/icons-vue'
import {
  adminCreateMentorScene, adminDeleteMentorScene, adminGetMentorScenes, adminGetMentorVersions,
  adminUpdateMentorScene, type MentorPromptVersion, type MentorScene,
} from '@/api/mentor'

/** 以页签内容嵌入「AI 与模型」时隐藏自带页头与外边距 */
defineProps<{ embedded?: boolean }>()

const list = ref<MentorScene[]>([])
const loading = ref(false)
const saving = ref(false)
const dialog = ref(false)
const versionsOpen = ref(false)
const versions = ref<MentorPromptVersion[]>([])
const form = reactive({
  id: 0, key: '', title: '', description: '', glyph: '导', color: '#4d6bfe', tint: '#eef2ff',
  prompt: '', knowledge_categories: '', enabled: true, sort_order: 0,
})

async function load() {
  loading.value = true
  try { list.value = await adminGetMentorScenes() } catch { ElMessage.error('场景加载失败') } finally { loading.value = false }
}

function openDialog(row?: MentorScene) {
  if (row) {
    Object.assign(form, {
      id: row.id, key: row.key, title: row.title, description: row.description || '',
      glyph: row.glyph, color: row.color, tint: row.tint, prompt: row.prompt,
      knowledge_categories: row.knowledge_categories || '', enabled: row.enabled, sort_order: row.sort_order,
    })
  } else {
    Object.assign(form, {
      id: 0, key: '', title: '', description: '', glyph: '导', color: '#4d6bfe', tint: '#eef2ff',
      prompt: '', knowledge_categories: '', enabled: true, sort_order: list.value.length,
    })
  }
  dialog.value = true
}

async function save() {
  if (!form.key.trim() || !form.title.trim() || !form.prompt.trim()) {
    ElMessage.warning('Key、标题、提示词不能为空')
    return
  }
  saving.value = true
  try {
    const payload = {
      key: form.key.trim(), title: form.title.trim(), description: form.description.trim() || null,
      glyph: form.glyph || '导', color: form.color || '#4d6bfe', tint: form.tint || '#eef2ff',
      prompt: form.prompt.trim(), knowledge_categories: form.knowledge_categories.trim() || null,
      enabled: form.enabled, sort_order: form.sort_order,
    }
    if (form.id) await adminUpdateMentorScene(form.id, payload)
    else await adminCreateMentorScene(payload)
    ElMessage.success('已保存')
    dialog.value = false
    await load()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '保存失败')
  } finally { saving.value = false }
}

async function showVersions(row: MentorScene) {
  versions.value = await adminGetMentorVersions(row.id).catch(() => [])
  versionsOpen.value = true
}

async function remove(row: MentorScene) {
  try {
    await ElMessageBox.confirm(`删除导师场景「${row.title}」？`, '删除确认', { type: 'warning' })
    await adminDeleteMentorScene(row.id)
    ElMessage.success('已删除')
    await load()
  } catch { /* 用户取消 */ }
}

onMounted(load)
</script>

<style scoped>
.ms-page { padding: 24px; max-width: 1280px; margin: 0 auto; }
.ms-page.is-embedded { padding: 4px 0 0; max-width: none; }
.ms-head { display: flex; justify-content: space-between; align-items: flex-end; gap: 16px; margin-bottom: 16px; }
.ms-head h1 { margin: 0; font-size: 24px; color: #14171a; }
.ms-head p { margin: 6px 0 0; font-size: 13px; color: #6b7280; }
.ms-embed-bar { display: flex; align-items: center; justify-content: space-between; gap: 16px; margin-bottom: 12px; font-size: 13px; color: #6b7280; }
.ms-scene { display: flex; align-items: center; gap: 10px; }
.ms-glyph { width: 30px; height: 30px; display: inline-flex; align-items: center; justify-content: center; border-radius: 9px; font-size: 12px; font-weight: 700; }
.ms-scene b { display: block; font-size: 13px; }
.ms-scene em { display: block; font-style: normal; font-size: 11px; color: #9aa0a6; }
.ms-versions { display: flex; flex-direction: column; gap: 10px; max-height: 420px; overflow: auto; }
.ms-version { border: 1px solid #eef0f3; border-radius: 10px; padding: 10px; }
.ms-version-head { display: flex; justify-content: space-between; font-size: 12px; color: #6b7280; }
.ms-version p { margin: 6px 0 0; font-size: 12px; line-height: 1.6; color: #374151; white-space: pre-wrap; }
</style>