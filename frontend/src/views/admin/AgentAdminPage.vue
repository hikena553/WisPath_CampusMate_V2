<template>
  <div class="admin-service-page" :class="{ 'is-embedded': embedded }">
    <header class="page-head" :class="{ 'is-embedded': embedded }">
      <div v-if="!embedded">
        <h1>AI 服务 · 多 Agent</h1>
        <p>主控 Agent 负责分派，学习规划 / 资源推荐 / 专业发展 / 成长反馈四个子 Agent 各自配置提示词、工具与模型参数。</p>
      </div>
      <el-button :loading="loading" @click="loadAll">刷新</el-button>
    </header>

    <el-tabs v-model="tab">
      <el-tab-pane label="Agent 配置" name="config">
        <div class="agent-layout">
          <aside class="agent-list">
            <button
              v-for="a in agents" :key="a.code"
              type="button" class="agent-item" :class="{ active: current?.code === a.code }"
              @click="selectAgent(a)"
            >
              <span class="agent-name">{{ a.name }}</span>
              <span class="agent-code">{{ a.code }}</span>
              <el-tag v-if="a.is_router" size="small" type="warning">主控</el-tag>
              <el-tag v-else-if="!a.enabled" size="small" type="info">停用</el-tag>
            </button>
          </aside>

          <section v-if="current" class="agent-form">
            <el-form label-width="110px">
              <el-form-item label="名称">
                <el-input v-model="form.name" maxlength="50" />
              </el-form-item>
              <el-form-item label="职责说明">
                <el-input v-model="form.description" maxlength="200" />
              </el-form-item>
              <el-form-item label="系统提示词">
                <el-input v-model="form.system_prompt" type="textarea" :rows="10" maxlength="8000" show-word-limit />
              </el-form-item>
              <el-form-item label="可用工具">
                <el-input v-model="form.tools_json" type="textarea" :rows="3" placeholder='JSON 数组，如 ["query_resources","query_knowledge"]；留空=全部学生工具' />
              </el-form-item>
              <el-form-item label="知识分类">
                <el-input v-model="form.knowledge_categories" placeholder="逗号分隔，如 就业,考研,考公；留空=全部" />
              </el-form-item>
              <el-form-item label="模型">
                <el-input v-model="form.model" placeholder="留空=全局模型" />
              </el-form-item>
              <el-form-item label="温度 / Tokens">
                <div class="inline-fields">
                  <el-input-number v-model="form.temperature" :min="0" :max="2" :step="0.1" />
                  <el-input-number v-model="form.max_tokens" :min="256" :max="16000" :step="256" />
                </div>
              </el-form-item>
              <el-form-item label="启用">
                <el-switch v-model="form.enabled" />
              </el-form-item>
              <el-form-item>
                <el-button type="primary" :loading="saving" @click="save">保存配置</el-button>
                <el-button @click="loadVersions">查看版本</el-button>
              </el-form-item>
            </el-form>

            <el-card v-if="versions.length" shadow="never" class="version-card">
              <template #header><b>提示词版本</b></template>
              <div v-for="v in versions" :key="v.id" class="version-row">
                <span>v{{ v.version }} · {{ v.created_at || '' }}</span>
                <el-button link type="primary" @click="rollback(v.version)">回滚到此版本</el-button>
              </div>
            </el-card>
          </section>
        </div>
      </el-tab-pane>

      <el-tab-pane label="调用记录" name="runs">
        <div class="toolbar">
          <el-select v-model="runAgent" clearable placeholder="全部 Agent" style="width: 180px" @change="loadRuns">
            <el-option v-for="a in agents" :key="a.code" :label="a.name" :value="a.code" />
          </el-select>
          <el-button :loading="runsLoading" @click="loadRuns">刷新</el-button>
        </div>
        <el-table v-loading="runsLoading" :data="runs" stripe>
          <el-table-column prop="agent_code" label="Agent" width="110" />
          <el-table-column prop="user_name" label="学生" width="110" />
          <el-table-column prop="input_text" label="输入" min-width="260" show-overflow-tooltip />
          <el-table-column prop="output_text" label="输出" min-width="320" show-overflow-tooltip />
          <el-table-column prop="duration_ms" label="耗时(ms)" width="100" />
          <el-table-column prop="success" label="结果" width="90">
            <template #default="{ row }">
              <el-tag size="small" :type="row.success ? 'success' : 'danger'">{{ row.success ? '成功' : '失败' }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="created_at" label="时间" width="180">
            <template #default="{ row }">{{ fmtTime(row.created_at) }}</template>
          </el-table-column>
          <template #empty><el-empty description="暂无调用记录" /></template>
        </el-table>
      </el-tab-pane>
    </el-tabs>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import {
  getAgentDefinitions, getAgentRuns, getAgentVersions, rollbackAgentPrompt,
  updateAgentDefinition, type AgentDefinitionItem, type AgentRunItem,
} from '@/api/adminService'

/** 以页签内容嵌入「AI 与模型」时隐藏自带页头与外边距 */
defineProps<{ embedded?: boolean }>()

const tab = ref('config')
const agents = ref<AgentDefinitionItem[]>([])
const current = ref<AgentDefinitionItem | null>(null)
const versions = ref<{ id: number; version: number; system_prompt: string; created_at?: string }[]>([])
const loading = ref(false)
const saving = ref(false)
const runs = ref<AgentRunItem[]>([])
const runsLoading = ref(false)
const runAgent = ref('')

const form = reactive({
  name: '',
  description: '',
  system_prompt: '',
  tools_json: '',
  knowledge_categories: '',
  model: '',
  temperature: 0.5,
  max_tokens: 2600,
  enabled: true,
})

function fmtTime(v?: string) {
  if (!v) return '—'
  const d = new Date(v)
  return Number.isNaN(d.getTime()) ? v : d.toLocaleString('zh-CN', { hour12: false })
}

function selectAgent(a: AgentDefinitionItem) {
  current.value = a
  form.name = a.name
  form.description = a.description || ''
  form.system_prompt = a.system_prompt
  form.tools_json = a.tools_json || ''
  form.knowledge_categories = a.knowledge_categories || ''
  form.model = a.model || ''
  form.temperature = a.temperature ?? 0.5
  form.max_tokens = a.max_tokens ?? 2600
  form.enabled = a.enabled
  versions.value = []
}

async function loadAll() {
  loading.value = true
  try {
    agents.value = await getAgentDefinitions()
    if (!current.value && agents.value.length) selectAgent(agents.value[0])
  } catch {
    ElMessage.error('Agent 配置加载失败')
  } finally {
    loading.value = false
  }
}

async function save() {
  if (!current.value) return
  saving.value = true
  try {
    const updated = await updateAgentDefinition(current.value.code, {
      name: form.name,
      description: form.description,
      system_prompt: form.system_prompt,
      tools_json: form.tools_json,
      knowledge_categories: form.knowledge_categories,
      model: form.model || null,
      temperature: form.temperature,
      max_tokens: form.max_tokens,
      enabled: form.enabled,
    })
    ElMessage.success('已保存')
    const idx = agents.value.findIndex(a => a.code === updated.code)
    if (idx >= 0) agents.value[idx] = updated
    current.value = updated
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '保存失败')
  } finally {
    saving.value = false
  }
}

async function loadVersions() {
  if (!current.value) return
  try {
    versions.value = await getAgentVersions(current.value.code)
  } catch {
    ElMessage.error('版本加载失败')
  }
}

async function rollback(version: number) {
  if (!current.value) return
  try {
    const updated = await rollbackAgentPrompt(current.value.code, version)
    ElMessage.success(`已回滚到 v${version}`)
    selectAgent(updated)
    await loadAll()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '回滚失败')
  }
}

async function loadRuns() {
  runsLoading.value = true
  try {
    runs.value = await getAgentRuns({ agent_code: runAgent.value || undefined, days: 30, limit: 200 })
  } catch {
    ElMessage.error('调用记录加载失败')
  } finally {
    runsLoading.value = false
  }
}

onMounted(async () => {
  await loadAll()
  await loadRuns()
})
</script>

<style scoped>
.admin-service-page { padding: 20px 24px; }
.admin-service-page.is-embedded { padding: 4px 0 0; }
.page-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 16px; margin-bottom: 8px; }
.page-head.is-embedded { align-items: center; margin-bottom: 10px; }
.page-head.is-embedded .el-button { margin-left: auto; }
.page-head h1 { margin: 0 0 4px; font-size: 22px; color: #111318; }
.page-head p { margin: 0; color: #6b7280; font-size: 13px; }
.embed-tip { margin: 0; color: #6b7280; font-size: 13px; }
.agent-layout { display: grid; grid-template-columns: 220px minmax(0, 1fr); gap: 18px; margin-top: 8px; }
.agent-list { display: flex; flex-direction: column; gap: 6px; }
.agent-item { text-align: left; background: #fff; border: 1px solid #eef0f3; border-radius: 10px; padding: 10px 12px; cursor: pointer; display: flex; align-items: center; gap: 8px; }
.agent-item.active { border-color: #4d6bfe; box-shadow: 0 0 0 2px rgba(77,107,254,.12); }
.agent-name { font-weight: 600; color: #111318; }
.agent-code { color: #9ca3af; font-size: 12px; font-family: ui-monospace, Consolas, monospace; }
.agent-form { background: #fff; border: 1px solid #eef0f3; border-radius: 12px; padding: 16px 18px; }
.inline-fields { display: flex; gap: 12px; }
.version-card { margin-top: 8px; }
.version-row { display: flex; align-items: center; justify-content: space-between; padding: 6px 0; border-bottom: 1px dashed #eef0f3; font-size: 13px; }
.toolbar { display: flex; gap: 8px; margin-bottom: 10px; }
</style>