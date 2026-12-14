<template>
  <ResponsivePopup
    :model-value="modelValue"
    title="接入外部学习平台"
    width="560px"
    @update:model-value="close"
  >
    <div class="apd">
      <div class="apd-row">
        <el-input
          v-model="url"
          placeholder="粘贴平台网址，如 https://leetcode.cn/problemset/"
          clearable
          @keyup.enter="check"
        />
        <el-button type="primary" :loading="checking" @click="check">检测</el-button>
      </div>
      <p class="apd-hint">只支持 http/https。系统按域名识别平台；未收录的平台可添加为自定义平台，手动回填记录。</p>

      <div v-if="result" class="apd-result" :class="result.supported ? 'is-ok' : 'is-warn'">
        <template v-if="result.supported">
          <div class="apd-result-head">
            <b>{{ matchedName }}</b>
            <span class="apd-tag">{{ result.match_type === 'existing' ? '已收录' : '目录支持' }}</span>
          </div>
          <p>{{ result.reason }}</p>
          <p class="apd-metrics">
            可记录：
            <span v-for="m in result.metrics" :key="m">{{ metricLabel(m) }}</span>
          </p>
        </template>
        <template v-else>
          <div class="apd-result-head"><b>暂未收录</b></div>
          <p>{{ result.reason }}</p>
        </template>
      </div>

      <div v-if="result && !result.supported && result.can_add_manual" class="apd-manual">
        <el-input v-model="manualName" maxlength="60" placeholder="给平台起个名字（默认用域名）" />
        <p>自定义平台只能手动回填分钟、题数、成绩或次数，不能自动同步。</p>
      </div>

      <div class="apd-catalog">
        <div class="apd-catalog-head">
          <h4>已支持的平台</h4>
          <span>{{ catalog.platforms.length }} 个</span>
        </div>
        <div v-if="catalog.platforms.length" class="apd-chips">
          <button
            v-for="p in catalog.platforms"
            :key="p.key"
            type="button"
            class="apd-chip"
            :title="p.description || p.name"
            @click="pickSpec(p)"
          >
            {{ p.name }}
          </button>
        </div>
        <p v-else class="apd-empty">目录加载中…</p>
      </div>
    </div>

    <template #footer>
      <el-button @click="close">关闭</el-button>
      <el-button
        v-if="result?.match_type === 'existing'"
        type="primary"
        @click="useExisting"
      >使用该平台</el-button>
      <el-button
        v-else-if="result?.supported && result.match_type === 'catalog'"
        type="primary"
        :loading="saving"
        @click="addCatalog"
      >添加并关联</el-button>
      <el-button
        v-else-if="result && !result.supported && result.can_add_manual"
        type="primary"
        :loading="saving"
        @click="addManual"
      >添加自定义平台</el-button>
    </template>
  </ResponsivePopup>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import ResponsivePopup from '@/components/common/ResponsivePopup.vue'
import {
  addMyPlatform,
  getPlatformCatalog,
  validatePlatformUrl,
  type ExternalPlatform,
  type PlatformCatalog,
  type PlatformMetric,
  type PlatformSpec,
  type PlatformValidation,
} from '@/api/platform'

const props = defineProps<{ modelValue: boolean }>()
const emit = defineEmits<{
  (e: 'update:modelValue', value: boolean): void
  (e: 'saved', platform: ExternalPlatform): void
}>()

const url = ref('')
const manualName = ref('')
const checking = ref(false)
const saving = ref(false)
const result = ref<PlatformValidation | null>(null)
const catalog = ref<PlatformCatalog>({ metrics: [], categories: [], platforms: [] })

const matchedName = computed(() => {
  if (!result.value) return ''
  return result.value.matched_platform?.name || result.value.spec?.name || ''
})

const METRIC_FALLBACK: Record<string, string> = {
  minutes: '分钟', count: '题数', score: '得分', progress: '进度', times: '次数',
}
function metricLabel(metric: PlatformMetric | string) {
  return catalog.value.metrics.find(m => m.key === metric)?.label || METRIC_FALLBACK[metric] || metric
}

async function loadCatalog() {
  if (catalog.value.platforms.length) return
  try {
    catalog.value = await getPlatformCatalog()
  } catch {
    // 目录加载失败不影响“检测网址”主流程
  }
}

watch(() => props.modelValue, (visible) => {
  if (!visible) return
  url.value = ''
  manualName.value = ''
  result.value = null
  void loadCatalog()
})

async function check() {
  if (!url.value.trim()) {
    ElMessage.warning('请先粘贴平台网址')
    return
  }
  checking.value = true
  try {
    result.value = await validatePlatformUrl(url.value.trim())
    manualName.value = result.value.spec?.name || ''
    if (!result.value.supported && result.value.can_add_manual) {
      try {
        const host = new URL(result.value.normalized_url || url.value.trim()).hostname.replace(/^www\./, '')
        manualName.value = host
      } catch { /* 保留空值 */ }
    }
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '检测失败')
  } finally {
    checking.value = false
  }
}

function pickSpec(spec: PlatformSpec) {
  url.value = spec.deep_link
  void check()
}

function finish(platform: ExternalPlatform) {
  emit('saved', platform)
  emit('update:modelValue', false)
}

function useExisting() {
  if (result.value?.matched_platform) finish(result.value.matched_platform)
}

async function addCatalog() {
  if (!url.value.trim()) return
  saving.value = true
  try {
    const platform = await addMyPlatform({ url: url.value.trim() })
    ElMessage.success('平台已接入')
    finish(platform)
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '添加失败')
  } finally {
    saving.value = false
  }
}

async function addManual() {
  if (!url.value.trim()) return
  saving.value = true
  try {
    const platform = await addMyPlatform({
      url: url.value.trim(),
      name: manualName.value.trim() || undefined,
      allow_manual: true,
    })
    ElMessage.success('自定义平台已添加')
    finish(platform)
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '添加失败')
  } finally {
    saving.value = false
  }
}

function close() {
  emit('update:modelValue', false)
}
</script>

<style scoped>
.apd { display: flex; flex-direction: column; gap: 12px; }
.apd-row { display: flex; gap: 8px; }
.apd-row .el-input { flex: 1; }
.apd-hint { margin: 0; font-size: 11.5px; line-height: 1.55; color: var(--stu-subtle, #9aa0a6); }
.apd-result { padding: 12px 14px; border-radius: 12px; border: 1px solid #dbeafe; background: #f5f9ff; }
.apd-result.is-warn { border-color: #fde7c7; background: #fffaf2; }
.apd-result-head { display: flex; align-items: center; gap: 8px; margin-bottom: 4px; }
.apd-result-head b { font-size: 14px; color: var(--stu-ink, #14171a); }
.apd-tag { padding: 1px 7px; border-radius: 999px; background: #e8f0ff; color: #3563d9; font-size: 10px; }
.apd-result p { margin: 2px 0 0; font-size: 11.5px; line-height: 1.55; color: var(--stu-muted, #6b7280); }
.apd-metrics span { margin-left: 4px; padding: 1px 7px; border-radius: 999px; background: #eef3ff; color: #3563d9; font-size: 10.5px; }
.apd-manual { display: flex; flex-direction: column; gap: 6px; padding: 10px 12px; border: 1px dashed #e4e8ee; border-radius: 10px; }
.apd-manual p { margin: 0; font-size: 11px; color: var(--stu-subtle, #9aa0a6); }
.apd-catalog { border-top: 1px solid #eef0f4; padding-top: 10px; }
.apd-catalog-head { display: flex; align-items: baseline; justify-content: space-between; }
.apd-catalog-head h4 { margin: 0; font-size: 12.5px; color: var(--stu-ink, #14171a); }
.apd-catalog-head span { font-size: 10.5px; color: var(--stu-subtle, #9aa0a6); }
.apd-chips { display: flex; flex-wrap: wrap; gap: 6px; margin-top: 8px; max-height: 168px; overflow-y: auto; }
.apd-chip { padding: 5px 10px; border: 1px solid #eef0f4; border-radius: 999px; background: #fff; color: var(--stu-ink-2, #5b6470); font-size: 11px; cursor: pointer; }
.apd-chip:hover { border-color: var(--stu-primary, #4d6bfe); color: var(--stu-primary, #4d6bfe); }
.apd-empty { margin: 6px 0 0; font-size: 11px; color: var(--stu-subtle, #9aa0a6); }
</style>
