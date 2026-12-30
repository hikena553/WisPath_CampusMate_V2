<template>
  <!-- data-no-translate：卡片自带中英对照/译文，避免整页英文化把译文二次改写 -->
  <div v-if="url" class="aaf-root" data-no-translate>
    <!-- ① AI 摘要卡 -->
    <section class="aaf-card art-summary-card" aria-label="AI 摘要">
      <header class="aaf-head">
        <div class="aaf-head-left">
          <span class="aaf-icon aaf-icon-summary" aria-hidden="true">
            <svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="2">
              <path d="M12 3l1.9 5.1L19 10l-5.1 1.9L12 17l-1.9-5.1L5 10l5.1-1.9L12 3z" stroke-linejoin="round" />
            </svg>
          </span>
          <h3 class="aaf-title">摘要速览</h3>
          <span v-if="summaryData?.ai_generated" class="aaf-badge">AI 生成</span>
        </div>
        <button type="button" class="aaf-collapse aaf-summary-toggle" @click="summaryOpen = !summaryOpen">
          {{ summaryOpen ? '收起' : '展开' }}
        </button>
      </header>
      <div v-if="summaryOpen" class="aaf-body">
        <div v-if="summaryLoading" class="aaf-skeleton" aria-label="摘要加载中">
          <span /><span /><span class="short" />
        </div>
        <template v-else-if="summaryData?.summary">
          <p class="aaf-summary-text">{{ summaryData.summary }}</p>
          <p class="aaf-foot-note">智能提炼核心要点，详细内容以正文原文为准</p>
        </template>
        <div v-else class="aaf-error">
          <span>{{ summaryError || '摘要暂不可用' }}</span>
          <button type="button" class="aaf-retry-btn" @click="loadSummary">重试</button>
        </div>
      </div>
    </section>

    <!-- ② 全文译文卡 -->
    <section class="aaf-card art-translation-card" aria-label="全文译文">
      <header class="aaf-head">
        <div class="aaf-head-left">
          <span class="aaf-icon aaf-icon-trans" aria-hidden="true">
            <svg viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="2">
              <path d="M4 5h9M8.5 3v2m2 0c-.6 3.5-2.8 6.4-6.5 7.5M6 9c1 2.2 3 4 5.5 4.8M12 21l4-9 4 9m-6.8-3h5.6" stroke-linecap="round" stroke-linejoin="round" />
            </svg>
          </span>
          <h3 class="aaf-title">全文译文</h3>
          <span class="aaf-lang-hint">{{ langPairLabel }}</span>
        </div>
        <button type="button" class="aaf-collapse aaf-tr-toggle" @click="trOpen = !trOpen">
          {{ trOpen ? '收起' : '展开' }}
        </button>
      </header>

      <div class="aaf-tr-toolbar">
        <div class="aaf-seg" role="group" aria-label="译文语言">
          <button
            type="button"
            class="aaf-seg-btn"
            :class="{ 'is-on': targetLang === 'en' }"
            data-target="en"
            :disabled="trLoading"
            @click="switchTarget('en')"
          >English</button>
          <button
            type="button"
            class="aaf-seg-btn"
            :class="{ 'is-on': targetLang === 'zh' }"
            data-target="zh"
            :disabled="trLoading"
            @click="switchTarget('zh')"
          >中文</button>
        </div>
        <div class="aaf-seg aaf-mode-seg" role="group" aria-label="显示方式">
          <button
            type="button"
            class="aaf-seg-btn"
            :class="{ 'is-on': !bilingual }"
            @click="bilingual = false"
          >仅译文</button>
          <button
            type="button"
            class="aaf-seg-btn aaf-mode-btn"
            :class="{ 'is-on': bilingual }"
            @click="bilingual = true"
          >中英对照</button>
        </div>
      </div>

      <div v-if="trOpen" class="aaf-body">
        <div v-if="trLoading" class="aaf-tr-loading" role="status">
          <div class="aaf-skeleton"><span /><span /><span class="short" /></div>
          <p class="aaf-loading-text">正在逐段翻译全文，长文可能需要十几秒…</p>
        </div>
        <template v-else-if="trData && trData.pairs.length">
          <p v-if="trData.title_translated" class="aaf-tr-title">{{ trData.title_translated }}</p>
          <div class="aaf-pairs">
            <div v-for="(p, i) in trData.pairs" :key="i" class="aaf-pair">
              <p v-if="bilingual" class="aaf-pair-source">{{ p.source }}</p>
              <p class="aaf-pair-target">{{ p.translated }}</p>
            </div>
          </div>
          <p class="aaf-foot-note">{{ providerLabel }} · 机器翻译仅供参考</p>
        </template>
        <div v-else class="aaf-error">
          <span>{{ trError || '译文暂不可用' }}</span>
          <button type="button" class="aaf-retry-btn" @click="loadTranslation()">重新翻译</button>
        </div>
      </div>
    </section>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import {
  getCampusArticleSummary,
  translateCampusArticle,
  type CampusArticleSummary,
  type CampusArticleTranslation,
} from '@/api/campus'

const props = defineProps<{
  url: string
  title?: string
}>()

const summaryOpen = ref(true)
const trOpen = ref(true)
const bilingual = ref(false)
const targetLang = ref<'zh' | 'en'>('en')

const summaryLoading = ref(false)
const summaryData = ref<CampusArticleSummary | null>(null)
const summaryError = ref('')

const trLoading = ref(false)
const trData = ref<CampusArticleTranslation | null>(null)
const trError = ref('')

let seq = 0

const langPairLabel = computed(() => {
  const src = trData.value?.source_lang || guessSourceLang()
  const dst = trData.value?.target_lang || targetLang.value
  const srcLabel = src === 'zh' ? '中文' : 'English'
  const dstLabel = dst === 'zh' ? '中文' : 'English'
  return `${srcLabel} → ${dstLabel}`
})

const providerLabel = computed(() => {
  const p = trData.value?.provider
  if (!p || p === '缓存') return '智能译文'
  if (p === 'Google') return '在线翻译引擎'
  if (p === '公共翻译源') return '在线翻译引擎'
  return p
})

function guessSourceLang(): string {
  return (props.title || '').match(/[\u4e00-\u9fff]/) ? 'zh' : 'zh'
}

async function loadSummary() {
  const url = props.url
  if (!url) return
  const mySeq = seq
  summaryLoading.value = true
  summaryError.value = ''
  try {
    const res = await getCampusArticleSummary(url)
    if (mySeq !== seq || url !== props.url) return
    summaryData.value = res
  } catch (e: any) {
    if (mySeq !== seq) return
    summaryData.value = null
    summaryError.value = e?.response?.data?.detail || '摘要生成失败，请稍后重试'
  } finally {
    if (mySeq === seq) summaryLoading.value = false
  }
}

async function loadTranslation(target?: 'zh' | 'en') {
  const url = props.url
  if (!url) return
  const mySeq = seq
  trLoading.value = true
  trError.value = ''
  try {
    const res = await translateCampusArticle(url, target || targetLang.value)
    if (mySeq !== seq || url !== props.url) return
    trData.value = res
    targetLang.value = res.target_lang === 'zh' ? 'zh' : 'en'
  } catch (e: any) {
    if (mySeq !== seq) return
    trData.value = null
    trError.value = e?.response?.data?.detail || '全文翻译失败，请稍后重试'
  } finally {
    if (mySeq === seq) trLoading.value = false
  }
}

function switchTarget(next: 'zh' | 'en') {
  if (trLoading.value || next === targetLang.value) return
  targetLang.value = next
  // 切回源语言时直接给回原文，无需再发翻译请求
  if (trData.value && next === trData.value.source_lang) {
    trData.value = {
      ...trData.value,
      target_lang: next,
      title_translated: trData.value.title,
      pairs: trData.value.pairs.map((p) => ({ source: p.source, translated: p.source })),
      translation_text: trData.value.pairs.map((p) => p.source).join('\n\n'),
    }
    return
  }
  void loadTranslation(next)
}

watch(
  () => props.url,
  (u) => {
    seq++
    summaryData.value = null
    trData.value = null
    if (!u) return
    // 中文资讯默认英文译文；若后续返回英文正文，后端也会自动纠正 target_lang
    targetLang.value = 'en'
    void loadSummary()
    void loadTranslation()
  },
  { immediate: true },
)

onBeforeUnmount(() => {
  seq++
})
</script>

<style scoped>
.aaf-root {
  margin-top: 28px;
  display: flex;
  flex-direction: column;
  gap: 14px;
  text-align: left;
}
.aaf-card {
  background: #f8faff;
  border: 1px solid #e3ecfb;
  border-radius: 14px;
  padding: 16px 18px;
  color: #1f2937;
}
.aaf-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}
.aaf-head-left {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.aaf-icon {
  width: 26px;
  height: 26px;
  border-radius: 8px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}
.aaf-icon-summary {
  background: linear-gradient(135deg, #e8f0ff, #f0eaff);
  color: #4f46e5;
}
.aaf-icon-trans {
  background: #e6f6f2;
  color: #0d9488;
}
.aaf-title {
  margin: 0;
  font-size: 15px;
  font-weight: 600;
  color: #111827;
}
.aaf-badge {
  font-size: 11px;
  line-height: 1;
  padding: 4px 7px;
  border-radius: 999px;
  background: #eef2ff;
  color: #4f46e5;
  font-weight: 500;
}
.aaf-lang-hint {
  font-size: 12px;
  color: #64748b;
}
.aaf-collapse {
  border: none;
  background: transparent;
  color: #64748b;
  font-size: 13px;
  cursor: pointer;
  padding: 4px 6px;
  border-radius: 6px;
}
.aaf-collapse:hover {
  background: #eef4ff;
  color: #2563eb;
}
.aaf-body {
  margin-top: 12px;
}
.aaf-summary-text {
  margin: 0;
  font-size: 14.5px;
  line-height: 1.8;
  color: #1f2937;
}
.aaf-foot-note {
  margin: 10px 0 0;
  font-size: 12px;
  color: #94a3b8;
}
.aaf-tr-toolbar {
  margin-top: 12px;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.aaf-seg {
  display: inline-flex;
  background: #edf2fa;
  border-radius: 8px;
  padding: 2px;
}
.aaf-seg-btn {
  border: none;
  background: transparent;
  padding: 5px 12px;
  font-size: 12.5px;
  color: #475569;
  border-radius: 6px;
  cursor: pointer;
  transition: all 0.15s ease;
}
.aaf-seg-btn.is-on {
  background: #ffffff;
  color: #1d4ed8;
  font-weight: 600;
  box-shadow: 0 1px 3px rgba(15, 23, 42, 0.08);
}
.aaf-seg-btn:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}
.aaf-loading-text {
  margin: 8px 0 0;
  font-size: 12.5px;
  color: #64748b;
}
.aaf-skeleton {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.aaf-skeleton span {
  display: block;
  height: 13px;
  border-radius: 6px;
  background: linear-gradient(90deg, #edf2fa 25%, #e2e8f0 50%, #edf2fa 75%);
  background-size: 200% 100%;
  animation: aaf-shimmer 1.4s infinite;
}
.aaf-skeleton span.short {
  width: 55%;
}
@keyframes aaf-shimmer {
  0% { background-position: 200% 0; }
  100% { background-position: -200% 0; }
}
.aaf-tr-title {
  margin: 0 0 12px;
  font-size: 15px;
  font-weight: 600;
  line-height: 1.6;
  color: #0f172a;
}
.aaf-pairs {
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.aaf-pair-target {
  margin: 0;
  font-size: 14.5px;
  line-height: 1.8;
  color: #1e293b;
}
.aaf-pair-source {
  margin: 0 0 4px;
  padding-left: 9px;
  border-left: 2px solid #cbd5e1;
  font-size: 12.5px;
  line-height: 1.65;
  color: #64748b;
}
.aaf-error {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  font-size: 13px;
  color: #64748b;
}
.aaf-retry-btn {
  border: 1px solid #bfdbfe;
  background: #ffffff;
  color: #2563eb;
  border-radius: 7px;
  padding: 4px 12px;
  font-size: 12.5px;
  cursor: pointer;
  flex-shrink: 0;
}
.aaf-retry-btn:hover {
  background: #eff6ff;
}
@media (max-width: 640px) {
  .aaf-card { padding: 14px; border-radius: 12px; }
  .aaf-root { margin-top: 22px; }
  .aaf-summary-text, .aaf-pair-target { font-size: 14px; }
}
</style>
