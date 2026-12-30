<script setup lang="ts">
import { Loading } from '@element-plus/icons-vue'
import AiMascotMark from '@/components/common/AiMascotMark.vue'

/**
 * AI 学情分析面板（卡片内容，三态：结果 / 加载 / 占位）。
 * 由 SchedulePage 注入分析结果与加载状态，点击「重新分析」向上抛事件。
 */
defineProps<{
  /** AI 原始返回文本（非空表示已有结果） */
  raw: string
  /** 是否正在分析 */
  loading: boolean
  /** 结果是否来自缓存（用于展示「正在更新」条） */
  fromCache: boolean
  /** 渲染后的 HTML 内容 */
  html: string
}>()

const emit = defineEmits<{
  (e: 'reanalyze'): void
}>()
</script>

<template>
  <div class="analytics-card ai-panel">
    <div class="analytics-head">
      <span class="head-bar"></span>
      <span class="head-title">AI 学情分析</span>
      <span class="head-sub">个性化学习建议</span>
      <el-button
        type="primary"
        size="small"
        class="head-save"
        :loading="loading && !raw"
        @click="emit('reanalyze')"
      >
        <AiMascotMark v-if="!loading" :size="14" style="margin-right:4px" />
        {{ loading && !raw ? '分析中...' : '重新分析' }}
      </el-button>
    </div>
    <div class="analytics-body ai-side-body">
      <div v-if="raw" class="ai-result-card">
        <div v-if="loading && fromCache" class="ai-refresh-bar">
          <el-icon class="is-loading" :size="14"><Loading /></el-icon>
          <span>正在更新...</span>
        </div>
        <div class="ai-result-content" v-html="html"></div>
      </div>
      <div v-else-if="loading" class="ai-loading-card">
        <div class="ai-loading-header">
          <el-icon class="is-loading" :size="20"><Loading /></el-icon>
          <span>AI 正在分析您的学情数据...</span>
        </div>
        <div class="ai-loading-skeleton">
          <div class="skeleton-line" style="width:80%"></div>
          <div class="skeleton-line" style="width:60%"></div>
          <div class="skeleton-line" style="width:90%"></div>
        </div>
      </div>
      <div v-else class="ai-placeholder">
        <AiMascotMark :size="40" />
        <p>点击"重新分析"按钮，AI 将为您分析学情数据</p>
      </div>
    </div>
  </div>
</template>

<style scoped>
.ai-panel { display: flex; flex-direction: column; min-height: 0; width: 100%; margin-bottom: 0; }
.ai-side-body { padding: 14px 16px 16px !important; flex: 1; min-height: 0; display: flex; flex-direction: column; }
.head-save { margin-left: auto; }
.head-sub { flex: 1; min-width: 0; }

.ai-result-card {
  width: 100%;
  background: linear-gradient(135deg, #f8f9ff 0%, #f0f5ff 100%);
  border-radius: 12px;
  padding: 20px 24px;
  border: 1px solid rgba(64, 158, 255, .15);
  box-shadow: 0 2px 12px rgba(64, 158, 255, .08);
  max-height: 420px;
  overflow-y: auto;
  scrollbar-width: thin;
}
.ai-result-content { font-size: 14px; line-height: 1.8; color: #333; word-break: break-word; }
.ai-refresh-bar {
  display: flex; align-items: center; gap: 6px; padding: 6px 12px; margin-bottom: 10px;
  background: rgba(64, 158, 255, .06); border-radius: 8px; font-size: 12px; color: #409eff;
}
.ai-loading-card {
  width: 100%;
  background: linear-gradient(135deg, #f8f9ff 0%, #f0f5ff 100%);
  border-radius: 12px; padding: 20px 24px; border: 1px solid rgba(64, 158, 255, .15);
}
.ai-loading-header { display: flex; align-items: center; gap: 8px; font-size: 14px; color: #409eff; font-weight: 500; margin-bottom: 16px; }
.ai-loading-skeleton { display: flex; flex-direction: column; gap: 10px; }
.skeleton-line {
  height: 14px; border-radius: 7px;
  background: linear-gradient(90deg, #e8edf3 25%, #d5dce6 50%, #e8edf3 75%);
  background-size: 200% 100%; animation: shimmer 1.5s ease-in-out infinite;
}
.ai-placeholder {
  width: 100%;
  display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 12px;
  padding: 40px 20px; background: #fafafa; border-radius: 12px; border: 1px dashed #e0e0e0; flex: 1;
}
.ai-placeholder p { font-size: 14px; color: #999; margin: 0; text-align: center; }

@keyframes shimmer {
  0% { background-position: 200% 0; }
  100% { background-position: -200% 0; }
}
</style>
