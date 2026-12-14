<!-- 管理端「AI 配置」：入口场景 → 主控分派 → 子 Agent 执行的层级画布 -->
<template>
  <div class="ai-config-page">
    <header class="page-head">
      <div>
        <h1>AI 配置</h1>
        <p>学生选择场景 → 主控 Agent 识别意图并分派 → 子 Agent 调用工具与知识执行；点击任意节点打开配置。</p>
      </div>
      <div class="head-actions">
        <el-button :loading="loading" @click="loadAll">刷新</el-button>
      </div>
    </header>

    <section class="ai-canvas">
      <div class="canvas-top">
        <div class="canvas-title">
          <b>AI 能力编排</b>
          <span>入口 → 调度 → 执行</span>
        </div>
        <div class="canvas-meta">
          <span>{{ scenes.length }} 个场景</span>
          <span>{{ agents.length }} 个 Agent</span>
          <em>点击节点配置</em>
        </div>
      </div>

      <div class="canvas-grid">
        <!-- 01 学生端场景 -->
        <section class="canvas-layer">
          <div class="layer-panel">
            <header class="layer-head">
              <div><span class="layer-no">01</span><b>学生端入口</b></div>
              <em>{{ scenes.length }} 个场景</em>
            </header>
            <div class="node-stack">
              <button
                v-for="scene in scenes"
                :key="scene.id"
                type="button"
                class="arch-node scene-node"
                :class="{ selected: editorVisible && activeSceneId === scene.id }"
                @click="openScene(scene)"
              >
                <span class="node-glyph" :style="{ color: scene.color, background: scene.tint }">
                  {{ scene.glyph }}
                </span>
                <span class="node-main">
                  <b>{{ scene.title }}</b>
                  <em>{{ scene.key }} · 版本 {{ scene.version }}</em>
                </span>
                <i class="node-dot" :class="{ on: scene.enabled }"></i>
              </button>
              <p v-if="!scenes.length" class="node-empty">暂无场景</p>
            </div>
            <button type="button" class="layer-add" @click="openCreateScene">
              <el-icon><Plus /></el-icon>新增场景
            </button>
          </div>
        </section>

        <div class="canvas-link">
          <span>选择场景</span>
          <i>→</i>
        </div>

        <!-- 02 主控 Agent -->
        <section class="canvas-layer router-layer">
          <div class="layer-panel router-panel">
            <header class="layer-head">
              <div><span class="layer-no">02</span><b>调度中枢</b></div>
              <em>意图识别</em>
            </header>
            <button
              v-if="routerAgent"
              type="button"
              class="arch-node router-node"
              :class="{ selected: editorVisible && activeAgentCode === routerAgent.code }"
              @click="openAgent(routerAgent)"
            >
              <div class="router-top">
                <span class="router-avatar">主</span>
                <span class="router-id">
                  <b>{{ routerAgent.name }}</b>
                  <span class="router-badge">调度核心</span>
                </span>
              </div>
              <em>{{ routerAgent.description || '负责意图识别与任务分派' }}</em>
              <span class="router-status">
                <i class="node-dot" :class="{ on: routerAgent.enabled }"></i>
                {{ routerAgent.enabled ? '运行中' : '已停用' }}
              </span>
              <div class="router-stats">
                <div><b>{{ subAgents.length }}</b><span>子 Agent</span></div>
                <div><b>{{ runsTotal }}</b><span>最近调用</span></div>
              </div>
            </button>
            <p v-else class="node-empty">未配置主控 Agent</p>
          </div>
        </section>

        <div class="canvas-link">
          <span>任务分派</span>
          <i>→</i>
        </div>

        <!-- 03 子 Agent -->
        <section class="canvas-layer">
          <div class="layer-panel">
            <header class="layer-head">
              <div><span class="layer-no">03</span><b>专业执行</b></div>
              <em>{{ subAgents.length }} 个子 Agent</em>
            </header>
            <div class="node-stack">
              <button
                v-for="agent in subAgents"
                :key="agent.code"
                type="button"
                class="arch-node agent-node"
                :class="{ selected: editorVisible && activeAgentCode === agent.code }"
                @click="openAgent(agent)"
              >
                <span class="node-glyph is-agent">{{ agent.name.slice(0, 1) }}</span>
                <span class="node-main">
                  <b>{{ agent.name }}</b>
                  <em>{{ agent.code }} · {{ agent.model || '全局模型' }}</em>
                </span>
                <i class="node-dot" :class="{ on: agent.enabled }"></i>
              </button>
            </div>
            <button type="button" class="layer-add" @click="openCreateAgent">
              <el-icon><Plus /></el-icon>新增 Agent
            </button>
          </div>
        </section>
      </div>

      <footer class="canvas-foot">
        <div class="canvas-legend">
          <span><i class="legend-dot on"></i>启用</span>
          <span><i class="legend-dot"></i>停用</span>
          <span>节点可点击配置</span>
        </div>
        <span class="canvas-tip">配置保存后立即生效</span>
      </footer>
    </section>

    <section class="provider-card">
      <header class="provider-head">
        <div>
          <b>AI 服务商</b>
          <span>配置官方 / 兼容 API 接入，按能力一键切换（类 ccswitch）</span>
        </div>
        <el-button type="primary" size="small" :icon="Plus" @click="openCreateProvider">新增服务商</el-button>
      </header>

      <div class="cap-routes">
        <div v-for="cap in capabilityList" :key="cap.key" class="cap-route">
          <span class="cap-name">{{ cap.label }}</span>
          <el-select v-model="routeSelection[cap.key]" size="small" class="cap-select" @change="saveRoutes(cap.key)">
            <el-option :value="0" label="未指定（沿用系统设置）" />
            <el-option v-for="p in providers" :key="p.id" :value="p.id" :label="p.name" />
          </el-select>
        </div>
      </div>

      <el-table v-loading="providersLoading" :data="providers" size="small" empty-text="暂无服务商配置">
        <el-table-column label="名称" min-width="170">
          <template #default="{ row }">
            <b>{{ row.name }}</b>
            <el-tag size="small" class="proto-tag">{{ protocolLabel(row.protocol) }}</el-tag>
            <el-tag v-if="!row.enabled" size="small" type="info">停用</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="base_url" label="Base URL" min-width="220" show-overflow-tooltip />
        <el-table-column label="API Key" width="130">
          <template #default="{ row }">{{ row.has_api_key ? row.api_key_masked : '未配置' }}</template>
        </el-table-column>
        <el-table-column label="能力路由" min-width="170">
          <template #default="{ row }">
            <el-tag v-for="c in row.capabilities" :key="c" size="small" class="cap-hit">{{ capabilityLabel(c) }}</el-tag>
            <span v-if="!row.capabilities || !row.capabilities.length" class="muted">—</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="240" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" size="small" @click="openEditProvider(row)">编辑</el-button>
            <el-button link type="primary" size="small" :loading="testingId === row.id" @click="testProvider(row)">测试</el-button>
            <el-button link type="success" size="small" @click="activateProvider(row)">启用</el-button>
            <el-button link type="danger" size="small" @click="removeProvider(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
    </section>

    <section class="recent-card">
      <header class="recent-head">
        <div>
          <b><el-icon><Activity /></el-icon>最近调用</b>
          <span>近 7 天 Agent 执行记录，按时间倒序</span>
        </div>
        <el-pagination
          v-model:current-page="runPage"
          v-model:page-size="runPageSize"
          class="recent-pagination"
          :total="runsTotal"
          :page-sizes="[10, 20, 50]"
          layout="total, sizes, prev, pager, next"
          small
          background
          @current-change="loadRuns"
          @size-change="handleRunSizeChange"
        />
      </header>
      <el-table v-loading="runsLoading" :data="runs" size="small" empty-text="暂无调用记录">
        <el-table-column prop="agent_code" label="Agent" width="110" />
        <el-table-column prop="user_name" label="学生" width="100" />
        <el-table-column prop="input_text" label="输入" min-width="260" show-overflow-tooltip />
        <el-table-column prop="duration_ms" label="耗时(ms)" width="100" />
        <el-table-column label="结果" width="90">
          <template #default="{ row }">
            <el-tag size="small" :type="row.success ? 'success' : 'danger'">
              {{ row.success ? '成功' : '失败' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="时间" width="170">
          <template #default="{ row }">{{ fmtTime(row.created_at) }}</template>
        </el-table-column>
      </el-table>
    </section>

    <!-- 节点配置抽屉 -->
    <el-drawer
      v-model="editorVisible"
      :title="editorTitle"
      size="min(680px, 94vw)"
      append-to-body
      destroy-on-close
    >
      <div class="editor-drawer">
        <div class="editor-meta">
          <span class="type-pill" :class="{ 'is-router': editorKind === 'agent' && agentForm.is_router }">
            {{ editorKind === 'scene' ? '导师场景' : agentForm.is_router ? '主控 Agent' : '子 Agent' }}
          </span>
          <span class="editor-key">{{ editorKind === 'scene' ? sceneForm.key : agentForm.code }}</span>
          <el-switch
            v-if="editorKind === 'scene'"
            v-model="sceneForm.enabled"
            active-text="启用"
            class="editor-switch"
          />
          <el-switch
            v-else
            v-model="agentForm.enabled"
            active-text="启用"
            class="editor-switch"
          />
        </div>

        <el-form v-if="editorKind === 'scene'" label-width="90px" class="editor-form">
          <div class="form-grid">
            <el-form-item label="场景 Key">
              <el-input v-model="sceneForm.key" maxlength="30" placeholder="plan / major / career..." />
            </el-form-item>
            <el-form-item label="标题">
              <el-input v-model="sceneForm.title" maxlength="50" />
            </el-form-item>
          </div>
          <el-form-item label="说明">
            <el-input v-model="sceneForm.description" maxlength="120" />
          </el-form-item>
          <el-form-item label="提示词">
            <el-input v-model="sceneForm.prompt" type="textarea" :rows="8" maxlength="2000" show-word-limit />
          </el-form-item>
          <div class="form-grid">
            <el-form-item label="知识分类">
              <el-input v-model="sceneForm.knowledge_categories" placeholder="逗号分隔" />
            </el-form-item>
            <el-form-item label="排序">
              <el-input-number v-model="sceneForm.sort_order" :min="0" :max="999" />
            </el-form-item>
          </div>
          <div class="form-grid three">
            <el-form-item label="图标字">
              <el-input v-model="sceneForm.glyph" maxlength="4" style="width: 110px" />
            </el-form-item>
            <el-form-item label="主色">
              <el-color-picker v-model="sceneForm.color" />
            </el-form-item>
            <el-form-item label="底色">
              <el-color-picker v-model="sceneForm.tint" />
            </el-form-item>
          </div>
        </el-form>

        <el-form v-else label-width="96px" class="editor-form">
          <div class="form-grid">
            <el-form-item label="名称">
              <el-input v-model="agentForm.name" maxlength="50" />
            </el-form-item>
            <el-form-item label="模型">
              <el-input v-model="agentForm.model" placeholder="留空=全局模型" />
            </el-form-item>
          </div>
          <el-form-item label="职责说明">
            <el-input v-model="agentForm.description" maxlength="200" />
          </el-form-item>
          <el-form-item label="触发关键词">
            <el-input v-model="agentForm.trigger_keywords" placeholder="逗号分隔，如 心理,情绪,压力；主控按这些词分派" />
          </el-form-item>
          <el-form-item label="系统提示词">
            <el-input v-model="agentForm.system_prompt" type="textarea" :rows="10" maxlength="8000" show-word-limit />
          </el-form-item>
          <el-form-item label="可用工具">
            <el-input
              v-model="agentForm.tools_json"
              class="mono-input"
              type="textarea"
              :rows="3"
              placeholder='JSON 数组，如 ["query_resources","query_knowledge"]；留空=全部学生工具'
            />
          </el-form-item>
          <div class="form-grid">
            <el-form-item label="知识分类">
              <el-input v-model="agentForm.knowledge_categories" placeholder="逗号分隔；留空=全部" />
            </el-form-item>
            <el-form-item label="温度 / Tokens">
              <div class="inline-fields">
                <el-input-number v-model="agentForm.temperature" :min="0" :max="2" :step="0.1" />
                <el-input-number v-model="agentForm.max_tokens" :min="256" :max="16000" :step="256" />
              </div>
            </el-form-item>
          </div>
        </el-form>
      </div>

      <template #footer>
        <div class="editor-footer">
          <el-button
            v-if="editorKind === 'scene' || (!agentForm.is_router && !agentForm.is_builtin)"
            type="danger"
            plain
            @click="removeActive"
          >删除</el-button>
          <el-button @click="openVersions">版本</el-button>
          <el-button @click="editorVisible = false">取消</el-button>
          <el-button type="primary" :loading="saving" @click="saveActive">保存</el-button>
        </div>
      </template>
    </el-drawer>

    <!-- 新增导师场景 -->
    <el-dialog v-model="createVisible" title="新增导师场景" width="600px" append-to-body>
      <el-form label-width="86px">
        <div class="form-grid">
          <el-form-item label="场景 Key">
            <el-input v-model="createForm.key" maxlength="30" placeholder="plan / major / career..." />
          </el-form-item>
          <el-form-item label="标题">
            <el-input v-model="createForm.title" maxlength="50" />
          </el-form-item>
        </div>
        <el-form-item label="说明">
          <el-input v-model="createForm.description" maxlength="120" />
        </el-form-item>
        <el-form-item label="提示词">
          <el-input v-model="createForm.prompt" type="textarea" :rows="6" maxlength="2000" show-word-limit />
        </el-form-item>
        <el-form-item label="知识分类">
          <el-input v-model="createForm.knowledge_categories" placeholder="逗号分隔" />
        </el-form-item>
        <div class="form-grid three">
          <el-form-item label="图标字">
            <el-input v-model="createForm.glyph" maxlength="4" style="width: 100px" />
          </el-form-item>
          <el-form-item label="主色">
            <el-color-picker v-model="createForm.color" />
          </el-form-item>
          <el-form-item label="底色">
            <el-color-picker v-model="createForm.tint" />
          </el-form-item>
        </div>
        <div class="form-grid">
          <el-form-item label="排序">
            <el-input-number v-model="createForm.sort_order" :min="0" :max="999" />
          </el-form-item>
          <el-form-item label="启用">
            <el-switch v-model="createForm.enabled" />
          </el-form-item>
        </div>
      </el-form>
      <template #footer>
        <el-button @click="createVisible = false">取消</el-button>
        <el-button type="primary" :loading="creating" @click="createScene">创建</el-button>
      </template>
    </el-dialog>

    <!-- 新增子 Agent -->
    <el-dialog v-model="createAgentVisible" title="新增子 Agent" width="640px" append-to-body>
      <el-form label-width="96px">
        <div class="form-grid">
          <el-form-item label="Agent Key">
            <el-input v-model="createAgentForm.code" maxlength="30" placeholder="如 psychology" />
          </el-form-item>
          <el-form-item label="名称">
            <el-input v-model="createAgentForm.name" maxlength="50" placeholder="如 心理支持 Agent" />
          </el-form-item>
        </div>
        <el-form-item label="职责说明">
          <el-input v-model="createAgentForm.description" maxlength="200" placeholder="一句话说明它负责什么" />
        </el-form-item>
        <el-form-item label="触发关键词">
          <el-input v-model="createAgentForm.trigger_keywords" placeholder="逗号分隔，如 心理,情绪,压力；主控按这些词分派" />
        </el-form-item>
        <el-form-item label="系统提示词">
          <el-input
            v-model="createAgentForm.system_prompt"
            type="textarea"
            :rows="6"
            maxlength="8000"
            show-word-limit
            placeholder="描述该 Agent 的角色、可用资料与回答要求"
          />
        </el-form-item>
        <el-form-item label="可用工具">
          <el-input
            v-model="createAgentForm.tools_json"
            class="mono-input"
            type="textarea"
            :rows="3"
            placeholder='JSON 数组，如 ["query_resources","query_knowledge"]；留空=全部学生工具'
          />
        </el-form-item>
        <div class="form-grid">
          <el-form-item label="知识分类">
            <el-input v-model="createAgentForm.knowledge_categories" placeholder="逗号分隔；留空=全部" />
          </el-form-item>
          <el-form-item label="模型">
            <el-input v-model="createAgentForm.model" placeholder="留空=全局模型" />
          </el-form-item>
        </div>
        <div class="form-grid">
          <el-form-item label="温度">
            <el-input-number v-model="createAgentForm.temperature" :min="0" :max="2" :step="0.1" />
          </el-form-item>
          <el-form-item label="Tokens">
            <el-input-number v-model="createAgentForm.max_tokens" :min="256" :max="16000" :step="256" />
          </el-form-item>
        </div>
        <div class="form-grid">
          <el-form-item label="排序">
            <el-input-number v-model="createAgentForm.sort_order" :min="0" :max="999" />
          </el-form-item>
          <el-form-item label="启用">
            <el-switch v-model="createAgentForm.enabled" />
          </el-form-item>
        </div>
      </el-form>
      <template #footer>
        <el-button @click="createAgentVisible = false">取消</el-button>
        <el-button type="primary" :loading="creatingAgent" @click="createAgent">创建</el-button>
      </template>
    </el-dialog>

    <!-- 版本记录 -->
    <el-dialog v-model="versionsVisible" title="版本记录" width="560px" append-to-body>
      <div v-loading="versionsLoading" class="versions-body">
        <div v-if="versionTarget" class="versions-head">
          <b>{{ versionTarget.name }}</b>
          <el-tag size="small" effect="plain">
            {{ versionTarget.type === 'scene' ? '导师场景' : 'Agent' }}
          </el-tag>
        </div>
        <div v-if="versions.length" class="version-list">
          <article v-for="version in versions" :key="version.id" class="version-item">
            <header>
              <b>v{{ version.version }}</b>
              <span>{{ fmtTime(version.created_at) }}</span>
              <el-button
                v-if="versionTarget?.type === 'agent'"
                link
                type="primary"
                @click="rollbackVersion(version)"
              >回滚</el-button>
            </header>
            <p>{{ version.prompt || version.system_prompt || '—' }}</p>
          </article>
        </div>
        <el-empty v-else description="暂无版本记录" />
      </div>
    </el-dialog>
  </div>

    <el-dialog v-model="providerDialogVisible" :title="providerForm.id ? '编辑服务商' : '新增服务商'" width="580px">
      <el-form :model="providerForm" label-width="96px" class="provider-form">
        <el-form-item label="名称">
          <el-input v-model="providerForm.name" placeholder="如 阿里云百炼 / DeepSeek 官方" />
        </el-form-item>
        <el-form-item label="协议">
          <el-select v-model="providerForm.protocol" style="width: 100%">
            <el-option value="OPENAI_COMPATIBLE" label="OpenAI 兼容（百炼 / DeepSeek / MaaS）" />
            <el-option value="DASHSCOPE" label="DashScope 原生" />
            <el-option value="ANTHROPIC" label="Anthropic" />
          </el-select>
        </el-form-item>
        <el-form-item label="Base URL">
          <el-input v-model="providerForm.base_url" placeholder="https://.../compatible-mode/v1" />
        </el-form-item>
        <el-form-item label="API Key">
          <el-input
            v-model="providerForm.api_key"
            type="password"
            show-password
            :placeholder="providerForm.hasApiKey ? '已配置，留空表示保持不变' : '请输入 API Key'"
          />
        </el-form-item>
        <el-form-item label="对话模型">
          <el-input v-model="providerForm.chat_model" placeholder="如 qwen3.8-27b" />
        </el-form-item>
        <el-form-item label="向量模型">
          <el-input v-model="providerForm.embedding_model" placeholder="如 qwen3.7-text-embedding" />
        </el-form-item>
        <el-form-item label="视觉模型">
          <el-input v-model="providerForm.vision_model" placeholder="如 qwen3.8-max" />
        </el-form-item>
        <el-form-item label="图像模型">
          <el-input v-model="providerForm.image_model" placeholder="如 wanx2.1-t2i-turbo" />
        </el-form-item>
        <el-form-item label="语音模型">
          <div class="voice-models">
            <el-input v-model="providerForm.asr_model" placeholder="ASR 模型" />
            <el-input v-model="providerForm.tts_model" placeholder="TTS 模型" />
          </div>
        </el-form-item>
        <el-form-item label="启用">
          <el-switch v-model="providerForm.enabled" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="providerDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="savingProvider" @click="saveProvider">保存</el-button>
      </template>
    </el-dialog>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Activity, Plus } from 'lucide-vue-next'
import request from '@/utils/request'
import {
  adminCreateMentorScene, adminDeleteMentorScene, adminGetMentorScenes,
  adminGetMentorVersions, adminUpdateMentorScene,
  type MentorScene,
} from '@/api/mentor'
import {
  createAgentDefinition, deleteAgentDefinition, getAgentDefinitions, getAgentRunPage,
  getAgentVersions, rollbackAgentPrompt,
  updateAgentDefinition, type AgentDefinitionItem, type AgentRunItem,
} from '@/api/adminService'

interface VersionItem {
  id: number
  version: number
  prompt?: string
  system_prompt?: string
  created_at?: string | null
}

const route = useRoute()
const loading = ref(false)
const saving = ref(false)
const creating = ref(false)
const scenes = ref<MentorScene[]>([])
const agents = ref<AgentDefinitionItem[]>([])
const runs = ref<AgentRunItem[]>([])
const runsLoading = ref(false)
const runsTotal = ref(0)
const runPage = ref(1)
const runPageSize = ref(10)

const activeSceneId = ref<number | null>(null)
const activeAgentCode = ref<string | null>(null)
const editorVisible = ref(false)
const editorKind = ref<'scene' | 'agent'>('scene')

const sceneForm = reactive({
  id: 0,
  key: '',
  title: '',
  description: '',
  glyph: '导',
  color: '#4d6bfe',
  tint: '#eef2ff',
  prompt: '',
  knowledge_categories: '',
  enabled: true,
  sort_order: 0,
})

const createForm = reactive({
  key: '',
  title: '',
  description: '',
  glyph: '导',
  color: '#4d6bfe',
  tint: '#eef2ff',
  prompt: '',
  knowledge_categories: '',
  enabled: true,
  sort_order: 0,
})

const agentForm = reactive({
  code: '',
  name: '',
  description: '',
  system_prompt: '',
  tools_json: '',
  knowledge_categories: '',
  trigger_keywords: '',
  model: '',
  temperature: 0.5,
  max_tokens: 2600,
  enabled: true,
  is_router: false,
  is_builtin: false,
})

const createAgentForm = reactive({
  code: '',
  name: '',
  description: '',
  system_prompt: '',
  tools_json: '',
  knowledge_categories: '',
  trigger_keywords: '',
  model: '',
  temperature: 0.5,
  max_tokens: 2600,
  enabled: true,
  sort_order: 5,
})

const createVisible = ref(false)
const creatingAgent = ref(false)
const createAgentVisible = ref(false)
const versionsVisible = ref(false)
const versionsLoading = ref(false)
const versions = ref<VersionItem[]>([])
const versionTarget = ref<{ type: 'scene' | 'agent'; name: string; code?: string } | null>(null)

const routerAgent = computed(() => agents.value.find((a) => a.is_router))
const subAgents = computed(() => agents.value.filter((a) => !a.is_router))
const editorTitle = computed(() => {
  if (editorKind.value === 'scene') return `导师场景 · ${sceneForm.title || '未命名场景'}`
  return `Agent · ${agentForm.name || '未命名 Agent'}`
})

function fmtTime(value?: string | null) {
  if (!value) return '—'
  const date = new Date(value)
  return Number.isNaN(date.getTime())
    ? value
    : date.toLocaleString('zh-CN', { hour12: false })
}

function fillSceneForm(scene: MentorScene) {
  Object.assign(sceneForm, {
    id: scene.id,
    key: scene.key,
    title: scene.title,
    description: scene.description || '',
    glyph: scene.glyph || '导',
    color: scene.color || '#4d6bfe',
    tint: scene.tint || '#eef2ff',
    prompt: scene.prompt,
    knowledge_categories: scene.knowledge_categories || '',
    enabled: scene.enabled,
    sort_order: scene.sort_order,
  })
}

function fillAgentForm(agent: AgentDefinitionItem) {
  Object.assign(agentForm, {
    code: agent.code,
    name: agent.name,
    description: agent.description || '',
    system_prompt: agent.system_prompt,
    tools_json: agent.tools_json || '',
    knowledge_categories: agent.knowledge_categories || '',
    trigger_keywords: agent.trigger_keywords || '',
    model: agent.model || '',
    temperature: agent.temperature,
    max_tokens: agent.max_tokens,
    enabled: agent.enabled,
    is_router: agent.is_router,
    is_builtin: agent.is_builtin ?? false,
  })
}

function openScene(scene: MentorScene) {
  fillSceneForm(scene)
  editorKind.value = 'scene'
  activeSceneId.value = scene.id
  activeAgentCode.value = null
  editorVisible.value = true
}

function openAgent(agent: AgentDefinitionItem) {
  fillAgentForm(agent)
  editorKind.value = 'agent'
  activeAgentCode.value = agent.code
  activeSceneId.value = null
  editorVisible.value = true
}

async function loadRuns() {
  runsLoading.value = true
  try {
    const data = await getAgentRunPage({
      days: 7,
      page: runPage.value,
      page_size: runPageSize.value,
    })
    runs.value = data.items
    runsTotal.value = data.total
  } catch {
    ElMessage.error('调用记录加载失败')
    runs.value = []
    runsTotal.value = 0
  } finally {
    runsLoading.value = false
  }
}

function handleRunSizeChange() {
  runPage.value = 1
  void loadRuns()
}

async function loadAll() {
  loading.value = true
  try {
    const [sceneList, agentList] = await Promise.all([
      adminGetMentorScenes(),
      getAgentDefinitions(),
    ])
    scenes.value = sceneList
    agents.value = agentList

    if (editorVisible.value) {
      if (editorKind.value === 'scene' && activeSceneId.value) {
        const scene = scenes.value.find((s) => s.id === activeSceneId.value)
        if (scene) fillSceneForm(scene)
        else editorVisible.value = false
      } else if (editorKind.value === 'agent' && activeAgentCode.value) {
        const agent = agents.value.find((a) => a.code === activeAgentCode.value)
        if (agent) fillAgentForm(agent)
        else editorVisible.value = false
      }
    }
  } catch {
    ElMessage.error('AI 配置加载失败')
  } finally {
    loading.value = false
  }
  await loadRuns()
}

function openCreateScene() {
  Object.assign(createForm, {
    key: '',
    title: '',
    description: '',
    glyph: '导',
    color: '#4d6bfe',
    tint: '#eef2ff',
    prompt: '',
    knowledge_categories: '',
    enabled: true,
    sort_order: scenes.value.length,
  })
  createVisible.value = true
}

async function createScene() {
  if (!createForm.key.trim() || !createForm.title.trim() || !createForm.prompt.trim()) {
    ElMessage.warning('Key、标题、提示词不能为空')
    return
  }
  creating.value = true
  try {
    const created = await adminCreateMentorScene({
      key: createForm.key.trim(),
      title: createForm.title.trim(),
      description: createForm.description.trim() || null,
      glyph: createForm.glyph || '导',
      color: createForm.color || '#4d6bfe',
      tint: createForm.tint || '#eef2ff',
      prompt: createForm.prompt.trim(),
      knowledge_categories: createForm.knowledge_categories.trim() || null,
      enabled: createForm.enabled,
      sort_order: createForm.sort_order,
    })
    createVisible.value = false
    ElMessage.success('场景已创建')
    await loadAll()
    openScene(created)
  } catch (error: any) {
    ElMessage.error(error?.response?.data?.detail || '创建失败')
  } finally {
    creating.value = false
  }
}

function openCreateAgent() {
  Object.assign(createAgentForm, {
    code: '',
    name: '',
    description: '',
    system_prompt: '',
    tools_json: '',
    knowledge_categories: '',
    trigger_keywords: '',
    model: '',
    temperature: 0.5,
    max_tokens: 2600,
    enabled: true,
    sort_order: subAgents.value.length + 1,
  })
  createAgentVisible.value = true
}

async function createAgent() {
  const code = createAgentForm.code.trim().toLowerCase()
  if (!/^[a-z][a-z0-9_]{1,29}$/.test(code)) {
    ElMessage.warning('Agent Key 需以小写字母开头，仅含小写字母、数字和下划线')
    return
  }
  if (!createAgentForm.name.trim() || !createAgentForm.system_prompt.trim()) {
    ElMessage.warning('名称和系统提示词不能为空')
    return
  }
  const toolsText = createAgentForm.tools_json.trim()
  if (toolsText) {
    try {
      const tools = JSON.parse(toolsText)
      if (!Array.isArray(tools) || tools.some((item) => typeof item !== 'string')) throw new Error()
    } catch {
      ElMessage.warning('可用工具必须是 JSON 字符串数组')
      return
    }
  }
  creatingAgent.value = true
  try {
    const created = await createAgentDefinition({
      code,
      name: createAgentForm.name.trim(),
      description: createAgentForm.description.trim() || null,
      system_prompt: createAgentForm.system_prompt.trim(),
      tools_json: toolsText || null,
      knowledge_categories: createAgentForm.knowledge_categories.trim() || null,
      trigger_keywords: createAgentForm.trigger_keywords.trim() || null,
      model: createAgentForm.model.trim() || null,
      temperature: createAgentForm.temperature,
      max_tokens: createAgentForm.max_tokens,
      enabled: createAgentForm.enabled,
      sort_order: createAgentForm.sort_order,
    })
    createAgentVisible.value = false
    ElMessage.success('子 Agent 已创建')
    await loadAll()
    openAgent(created)
  } catch (error: any) {
    ElMessage.error(error?.response?.data?.detail || '创建失败')
  } finally {
    creatingAgent.value = false
  }
}

async function saveScene() {
  if (!sceneForm.id) return
  if (!sceneForm.key.trim() || !sceneForm.title.trim() || !sceneForm.prompt.trim()) {
    ElMessage.warning('Key、标题、提示词不能为空')
    return
  }
  saving.value = true
  try {
    await adminUpdateMentorScene(sceneForm.id, {
      key: sceneForm.key.trim(),
      title: sceneForm.title.trim(),
      description: sceneForm.description.trim() || null,
      glyph: sceneForm.glyph || '导',
      color: sceneForm.color || '#4d6bfe',
      tint: sceneForm.tint || '#eef2ff',
      prompt: sceneForm.prompt.trim(),
      knowledge_categories: sceneForm.knowledge_categories.trim() || null,
      enabled: sceneForm.enabled,
      sort_order: sceneForm.sort_order,
    })
    ElMessage.success('场景已保存')
    editorVisible.value = false
    await loadAll()
  } catch (error: any) {
    ElMessage.error(error?.response?.data?.detail || '保存失败')
  } finally {
    saving.value = false
  }
}

async function saveAgent() {
  if (!agentForm.code) return
  if (!agentForm.name.trim() || !agentForm.system_prompt.trim()) {
    ElMessage.warning('名称和系统提示词不能为空')
    return
  }
  saving.value = true
  try {
    await updateAgentDefinition(agentForm.code, {
      name: agentForm.name.trim(),
      description: agentForm.description.trim() || null,
      system_prompt: agentForm.system_prompt.trim(),
      tools_json: agentForm.tools_json.trim() || null,
      knowledge_categories: agentForm.knowledge_categories.trim() || null,
      trigger_keywords: agentForm.trigger_keywords.trim() || null,
      model: agentForm.model.trim() || null,
      temperature: agentForm.temperature,
      max_tokens: agentForm.max_tokens,
      enabled: agentForm.enabled,
    })
    ElMessage.success('Agent 配置已保存')
    editorVisible.value = false
    await loadAll()
  } catch (error: any) {
    ElMessage.error(error?.response?.data?.detail || '保存失败')
  } finally {
    saving.value = false
  }
}

function saveActive() {
  if (editorKind.value === 'scene') void saveScene()
  else void saveAgent()
}

async function removeScene() {
  if (!sceneForm.id) return
  try {
    await ElMessageBox.confirm(
      `确定删除导师场景「${sceneForm.title}」？`,
      '删除场景',
      { type: 'warning', confirmButtonText: '删除' },
    )
  } catch {
    return
  }
  try {
    await adminDeleteMentorScene(sceneForm.id)
    ElMessage.success('场景已删除')
    editorVisible.value = false
    activeSceneId.value = null
    await loadAll()
  } catch (error: any) {
    ElMessage.error(error?.response?.data?.detail || '删除失败')
  }
}

async function removeAgent() {
  if (!agentForm.code || agentForm.is_router || agentForm.is_builtin) return
  try {
    await ElMessageBox.confirm(
      `确定删除子 Agent「${agentForm.name}」？它的提示词版本会一并删除。`,
      '删除 Agent',
      { type: 'warning', confirmButtonText: '删除' },
    )
  } catch {
    return
  }
  try {
    await deleteAgentDefinition(agentForm.code)
    ElMessage.success('Agent 已删除')
    editorVisible.value = false
    activeAgentCode.value = null
    await loadAll()
  } catch (error: any) {
    ElMessage.error(error?.response?.data?.detail || '删除失败')
  }
}

function removeActive() {
  if (editorKind.value === 'scene') void removeScene()
  else void removeAgent()
}

async function openVersions() {
  versions.value = []
  if (editorKind.value === 'scene' && sceneForm.id) {
    versionTarget.value = { type: 'scene', name: sceneForm.title }
    versionsVisible.value = true
    versionsLoading.value = true
    try {
      versions.value = await adminGetMentorVersions(sceneForm.id)
    } catch {
      ElMessage.error('版本加载失败')
    } finally {
      versionsLoading.value = false
    }
  } else if (editorKind.value === 'agent' && agentForm.code) {
    versionTarget.value = { type: 'agent', name: agentForm.name, code: agentForm.code }
    versionsVisible.value = true
    versionsLoading.value = true
    try {
      versions.value = await getAgentVersions(agentForm.code)
    } catch {
      ElMessage.error('版本加载失败')
    } finally {
      versionsLoading.value = false
    }
  }
}

async function rollbackVersion(version: VersionItem) {
  if (!versionTarget.value?.code) return
  try {
    await ElMessageBox.confirm(
      `回滚到 v${version.version}？当前提示词会被覆盖。`,
      '版本回滚',
      { type: 'warning', confirmButtonText: '回滚' },
    )
  } catch {
    return
  }
  try {
    await rollbackAgentPrompt(versionTarget.value.code, version.version)
    ElMessage.success(`已回滚到 v${version.version}`)
    await loadAll()
    await openVersions()
  } catch (error: any) {
    ElMessage.error(error?.response?.data?.detail || '回滚失败')
  }
}

function openFirstScene() {
  if (scenes.value.length) openScene(scenes.value[0])
}

function openFirstAgent() {
  if (agents.value.length) openAgent(agents.value[0])
}


// ==================== AI 服务商（类 ccswitch） ====================
interface ProviderProfileItem {
  id: number
  name: string
  protocol: string
  base_url: string
  api_key_masked?: string
  has_api_key?: boolean
  chat_model?: string
  embedding_model?: string
  vision_model?: string
  asr_model?: string
  tts_model?: string
  image_model?: string
  enabled: boolean
  sort_order?: number
  capabilities?: string[]
}

const capabilityList = [
  { key: 'CHAT', label: '对话' },
  { key: 'EMBEDDING', label: '向量' },
  { key: 'VISION', label: '视觉' },
  { key: 'ASR', label: '语音识别' },
  { key: 'TTS', label: '语音合成' },
  { key: 'IMAGE', label: '图像生成' },
]

const providers = ref<ProviderProfileItem[]>([])
const providersLoading = ref(false)
const providerDialogVisible = ref(false)
const savingProvider = ref(false)
const testingId = ref<number | null>(null)
const routeSelection = reactive<Record<string, number>>({ CHAT: 0, EMBEDDING: 0, VISION: 0, ASR: 0, TTS: 0, IMAGE: 0 })
const providerForm = reactive({
  id: 0, name: '', protocol: 'OPENAI_COMPATIBLE', base_url: '', api_key: '',
  chat_model: '', embedding_model: '', vision_model: '', asr_model: '', tts_model: '', image_model: '',
  enabled: true, hasApiKey: false, sort_order: 0,
})

async function loadProviders() {
  providersLoading.value = true
  try {
    providers.value = await request.get<ProviderProfileItem[]>('/admin/ai/providers')
  } catch (error: any) {
    ElMessage.error(error?.response?.data?.detail || '加载服务商失败')
  } finally {
    providersLoading.value = false
  }
}

async function loadRoutes() {
  try {
    const routes: any = await request.get('/admin/ai/routes')
    for (const c of capabilityList) {
      const hit = routes?.[c.key]
      routeSelection[c.key] = hit?.source === 'profile' ? Number(hit.profile_id) : 0
    }
  } catch {
    // 路由读取失败不阻塞页面
  }
}

function protocolLabel(protocol: string) {
  if (protocol === 'OPENAI_COMPATIBLE') return 'OpenAI 兼容'
  if (protocol === 'DASHSCOPE') return 'DashScope'
  if (protocol === 'ANTHROPIC') return 'Anthropic'
  return protocol || '未知'
}

function capabilityLabel(key: string) {
  return capabilityList.find((c) => c.key === key)?.label || key
}

function openCreateProvider() {
  Object.assign(providerForm, {
    id: 0, name: '', protocol: 'OPENAI_COMPATIBLE', base_url: '', api_key: '',
    chat_model: '', embedding_model: '', vision_model: '', asr_model: '', tts_model: '', image_model: '',
    enabled: true, hasApiKey: false, sort_order: 0,
  })
  providerDialogVisible.value = true
}

function openEditProvider(row: ProviderProfileItem) {
  Object.assign(providerForm, {
    id: row.id, name: row.name, protocol: row.protocol, base_url: row.base_url || '', api_key: '',
    chat_model: row.chat_model || '', embedding_model: row.embedding_model || '',
    vision_model: row.vision_model || '', asr_model: row.asr_model || '',
    tts_model: row.tts_model || '', image_model: row.image_model || '',
    enabled: !!row.enabled, hasApiKey: !!row.has_api_key, sort_order: row.sort_order || 0,
  })
  providerDialogVisible.value = true
}

async function saveProvider() {
  if (!providerForm.name.trim()) {
    ElMessage.warning('请填写服务商名称')
    return
  }
  savingProvider.value = true
  try {
    const payload: any = {
      name: providerForm.name.trim(),
      protocol: providerForm.protocol,
      base_url: providerForm.base_url.trim(),
      api_key: providerForm.api_key,
      chat_model: providerForm.chat_model.trim(),
      embedding_model: providerForm.embedding_model.trim(),
      vision_model: providerForm.vision_model.trim(),
      asr_model: providerForm.asr_model.trim(),
      tts_model: providerForm.tts_model.trim(),
      image_model: providerForm.image_model.trim(),
      enabled: providerForm.enabled,
      sort_order: providerForm.sort_order,
    }
    if (providerForm.id) {
      await request.put(`/admin/ai/providers/${providerForm.id}`, payload)
    } else {
      await request.post('/admin/ai/providers', payload)
    }
    ElMessage.success('服务商已保存')
    providerDialogVisible.value = false
    await Promise.all([loadProviders(), loadRoutes()])
  } catch (error: any) {
    ElMessage.error(error?.response?.data?.detail || '保存失败')
  } finally {
    savingProvider.value = false
  }
}

async function testProvider(row: ProviderProfileItem) {
  testingId.value = row.id
  try {
    const res: any = await request.post(`/admin/ai/providers/${row.id}/test`, {})
    if (res?.ok) ElMessage.success(`连通正常（${res.latency_ms}ms）：${res.detail || ''}`)
    else ElMessage.warning(`测试未通过：${res?.detail || '请检查配置'}`)
  } catch (error: any) {
    ElMessage.error(error?.response?.data?.detail || '测试失败')
  } finally {
    testingId.value = null
  }
}

async function activateProvider(row: ProviderProfileItem) {
  try {
    await request.post(`/admin/ai/providers/${row.id}/activate`, {})
    ElMessage.success(`已启用：${row.name}`)
    await Promise.all([loadProviders(), loadRoutes()])
  } catch (error: any) {
    ElMessage.error(error?.response?.data?.detail || '启用失败')
  }
}

async function removeProvider(row: ProviderProfileItem) {
  try {
    await ElMessageBox.confirm(`确定删除服务商「${row.name}」？相关能力路由会一并清除。`, '删除服务商',
      { type: 'warning', confirmButtonText: '删除' })
  } catch {
    return
  }
  try {
    await request.delete(`/admin/ai/providers/${row.id}`)
    ElMessage.success('已删除')
    await Promise.all([loadProviders(), loadRoutes()])
  } catch (error: any) {
    ElMessage.error(error?.response?.data?.detail || '删除失败')
  }
}

async function saveRoutes(capability: string) {
  try {
    await request.put('/admin/ai/routes', { routes: { [capability]: routeSelection[capability] || null } })
    ElMessage.success('能力路由已更新')
    await Promise.all([loadProviders(), loadRoutes()])
  } catch (error: any) {
    ElMessage.error(error?.response?.data?.detail || '更新路由失败')
    await loadRoutes()
  }
}

onMounted(async () => {
  await loadAll()
  loadProviders()
  loadRoutes()
  const tab = route.query.tab
  if (tab === 'agents') openFirstAgent()
  else if (tab === 'mentor') openFirstScene()
  else if (tab === 'runs') document.querySelector('.recent-card')?.scrollIntoView({ behavior: 'smooth' })
})

watch(() => route.query.tab, (tab) => {
  if (tab === 'agents') openFirstAgent()
  else if (tab === 'mentor') openFirstScene()
  else if (tab === 'runs') document.querySelector('.recent-card')?.scrollIntoView({ behavior: 'smooth' })
})
</script>

<style scoped>
.ai-config-page { padding: 20px 24px; }
.page-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 14px;
}
.page-head h1 { margin: 0 0 4px; color: #111318; font-size: 22px; }
.page-head p { margin: 0; color: #6b7280; font-size: 13px; line-height: 1.5; }
.head-actions { display: flex; gap: 8px; flex-shrink: 0; }
.head-actions :deep(.el-button) { border-radius: 999px; }
.head-actions b { color: #2563eb; }

.ai-canvas {
  padding: 16px 18px 12px;
  border: 1px solid #eef2f7;
  border-radius: 16px;
  background-color: #fbfcfe;
  background-image: radial-gradient(#e2e8f0 1px, transparent 1px);
  background-size: 18px 18px;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.03);
}
.canvas-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 14px;
  flex-wrap: wrap;
}
.canvas-title { display: flex; align-items: baseline; gap: 8px; }
.canvas-title b { color: #111318; font-size: 13px; }
.canvas-title span { color: #9aa0a6; font-size: 10px; }
.canvas-meta { display: flex; align-items: center; gap: 8px; color: #9aa0a6; font-size: 9.5px; }
.canvas-meta span {
  padding: 2px 8px;
  border: 1px solid #eef2f7;
  border-radius: 999px;
  background: #fff;
}
.canvas-meta em { color: #b0b8c4; font-style: normal; }
.canvas-grid {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 58px minmax(0, 0.88fr) 58px minmax(0, 1fr);
  align-items: stretch;
}
.canvas-layer { display: flex; min-width: 0; }
.layer-panel {
  display: flex;
  flex-direction: column;
  width: 100%;
  padding: 10px;
  border: 1px solid rgba(226, 232, 240, 0.85);
  border-radius: 12px;
  background: rgba(255, 255, 255, 0.72);
}
.router-panel {
  border-color: #dbeafe;
  background: linear-gradient(180deg, #f5f9ff, #fff);
}
.layer-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 10px;
  padding: 0 2px;
}
.layer-head > div { display: flex; align-items: center; gap: 6px; }
.layer-head b { color: #374151; font-size: 12px; }
.layer-head em { color: #9aa0a6; font-size: 9.5px; font-style: normal; white-space: nowrap; }
.layer-no {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 18px;
  height: 18px;
  border-radius: 50%;
  background: #111318;
  color: #fff;
  font-size: 9px;
  font-weight: 700;
}
.node-stack { display: flex; flex: 1; flex-direction: column; gap: 8px; }
.arch-node {
  display: flex;
  align-items: center;
  gap: 9px;
  width: 100%;
  min-height: 48px;
  padding: 8px 11px;
  border: 1px solid #eef2f7;
  border-radius: 11px;
  background: #fff;
  font-family: inherit;
  text-align: left;
  cursor: pointer;
  transition: border-color 0.16s ease, box-shadow 0.16s ease, transform 0.16s ease;
}
.arch-node:hover {
  border-color: #c7d7fe;
  box-shadow: 0 5px 14px rgba(37, 99, 235, 0.07);
  transform: translateY(-1px);
}
.arch-node.selected {
  border-color: #4d6bfe;
  box-shadow: 0 0 0 2px rgba(77, 107, 254, 0.13);
}
.node-glyph {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 30px;
  height: 30px;
  border-radius: 9px;
  font-size: 13px;
  font-weight: 600;
  flex-shrink: 0;
}
.node-glyph.is-agent { background: #f1f5f9; color: #475569; font-size: 11px; }
.node-main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 2px; }
.node-main b {
  overflow: hidden;
  color: #1f2937;
  font-size: 12px;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.node-main em {
  overflow: hidden;
  color: #9aa0a6;
  font-size: 9px;
  font-style: normal;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.node-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #cbd5e1;
  flex-shrink: 0;
}
.node-dot.on { background: #22c55e; }
.layer-add {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 3px;
  width: 100%;
  margin-top: 8px;
  padding: 7px;
  border: 1px dashed #dbe3ef;
  border-radius: 9px;
  background: transparent;
  color: #64748b;
  font-family: inherit;
  font-size: 10px;
  cursor: pointer;
}
.layer-add:hover { border-color: #93b4f8; color: #2563eb; }

.canvas-link {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 4px;
}
.canvas-link span { color: #94a3b8; font-size: 9px; white-space: nowrap; }
.canvas-link i { color: #94a3b8; font-size: 20px; font-style: normal; }

.router-node {
  flex-direction: column;
  align-items: flex-start;
  gap: 7px;
  margin: auto 0;
  padding: 16px;
  border-color: #dbeafe;
  background: linear-gradient(135deg, #f5f9ff, #fff);
}
.router-top { display: flex; align-items: center; gap: 9px; width: 100%; }
.router-id {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 2px;
  min-width: 0;
}
.router-id b { color: #111318; font-size: 15px; }
.router-avatar {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 34px;
  height: 34px;
  border-radius: 50%;
  background: linear-gradient(135deg, #4d6bfe, #60a5fa);
  color: #fff;
  font-size: 14px;
  font-weight: 600;
  flex-shrink: 0;
}
.router-badge {
  padding: 1px 7px;
  border-radius: 999px;
  background: #fff7ed;
  color: #b45309;
  font-size: 9px;
}
.router-node > em {
  color: #6b7280;
  font-size: 10.5px;
  font-style: normal;
  line-height: 1.55;
}
.router-status {
  display: flex;
  align-items: center;
  gap: 5px;
  color: #9aa0a6;
  font-size: 9.5px;
}
.router-stats {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 6px;
  width: 100%;
  margin-top: 3px;
}
.router-stats > div {
  display: flex;
  flex-direction: column;
  gap: 1px;
  padding: 7px 8px;
  border-radius: 8px;
  background: rgba(255, 255, 255, 0.85);
}
.router-stats b { color: #111318; font-size: 15px; }
.router-stats span { color: #9aa0a6; font-size: 9px; }
.node-empty {
  margin: 8px 0;
  padding: 18px 10px;
  border: 1px dashed #e2e8f0;
  border-radius: 11px;
  color: #b0b8c4;
  font-size: 10.5px;
  text-align: center;
}

.canvas-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-top: 16px;
  padding-top: 12px;
  border-top: 1px dashed #e2e8f0;
  flex-wrap: wrap;
}
.canvas-legend { display: flex; align-items: center; gap: 12px; color: #9aa0a6; font-size: 9.5px; }
.canvas-legend span { display: flex; align-items: center; gap: 4px; }
.legend-dot { width: 6px; height: 6px; border-radius: 50%; background: #cbd5e1; }
.legend-dot.on { background: #22c55e; }
.canvas-tip { color: #b0b8c4; font-size: 9.5px; }

.recent-card {
  padding: 14px 18px 8px;
  margin-top: 14px;
  border-radius: 14px;
  background: #fff;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.03);
}
.recent-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 8px;
  flex-wrap: wrap;
}
.recent-head b {
  display: flex;
  align-items: center;
  gap: 5px;
  color: #111318;
  font-size: 13px;
}
.recent-head span { display: block; margin-top: 3px; color: #9aa0a6; font-size: 10px; }
.recent-pagination { flex-shrink: 0; }
.recent-pagination :deep(.el-pagination__total) { color: #9aa0a6; font-size: 10.5px; }

/* 编辑抽屉 */
.editor-drawer { padding: 0 4px 8px; }
.editor-meta { display: flex; align-items: center; gap: 8px; margin-bottom: 16px; }
.type-pill {
  padding: 2px 9px;
  border-radius: 999px;
  background: #eff4ff;
  color: #2563eb;
  font-size: 9.5px;
  white-space: nowrap;
}
.type-pill.is-router { background: #fff7ed; color: #b45309; }
.editor-key {
  color: #b0b8c4;
  font-family: ui-monospace, Consolas, monospace;
  font-size: 10.5px;
}
.editor-switch { margin-left: auto; }
.editor-form { max-width: 100%; }
.editor-footer { display: flex; justify-content: flex-end; gap: 8px; }
.editor-footer :deep(.el-button) { border-radius: 999px; }
.form-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 0 18px; }
.form-grid.three { grid-template-columns: 1.1fr 1fr 1fr; }
.inline-fields { display: flex; gap: 8px; }
.mono-input :deep(textarea) {
  font-family: ui-monospace, Consolas, monospace;
  font-size: 12px;
}

/* 版本 */
.versions-body { padding: 0 2px; }
.versions-head { display: flex; align-items: center; gap: 8px; margin-bottom: 12px; }
.versions-head b { color: #111318; font-size: 15px; }
.version-list { display: flex; flex-direction: column; gap: 10px; }
.version-item {
  padding: 11px 13px;
  border: 1px solid #eef2f7;
  border-radius: 10px;
  background: #fff;
}
.version-item header { display: flex; align-items: baseline; gap: 8px; }
.version-item header b { color: #111318; font-size: 12px; }
.version-item header span { color: #9aa0a6; font-size: 10px; }
.version-item header :deep(.el-button) { margin-left: auto; }
.version-item p {
  margin: 6px 0 0;
  color: #4b5563;
  font-size: 11.5px;
  line-height: 1.65;
  white-space: pre-wrap;
}

@media (max-width: 900px) {
  .canvas-grid { grid-template-columns: 1fr; gap: 14px; }
  .canvas-link { display: none; }
  .form-grid,
  .form-grid.three { grid-template-columns: 1fr; gap: 0; }
}

.provider-card {
  margin-top: 14px;
  padding: 16px 18px 12px;
  border: 1px solid #eef2f7;
  border-radius: 16px;
  background: #fff;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.03);
}
.provider-head { display: flex; align-items: center; justify-content: space-between; gap: 12px; margin-bottom: 12px; }
.provider-head b { font-size: 15px; color: #111318; margin-right: 10px; }
.provider-head span { color: #6b7280; font-size: 12px; }
.cap-routes { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 8px 14px; margin-bottom: 12px; padding: 10px 12px; border-radius: 12px; background: #f7f9fc; }
.cap-route { display: flex; align-items: center; gap: 8px; }
.cap-name { width: 56px; flex-shrink: 0; color: #4b5563; font-size: 12px; }
.cap-select { flex: 1; }
.proto-tag { margin-left: 6px; }
.cap-hit { margin-right: 4px; }
.muted { color: #9ca3af; }
.voice-models { display: flex; gap: 8px; width: 100%; }
</style>