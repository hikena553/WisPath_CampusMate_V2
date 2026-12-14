import { onUnmounted, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { translateTexts } from '@/api/community'
import { useLocale } from './useLocale'
import { useResponsive } from './useResponsive'

/**
 * 桌面端「English 全文」：把 .main-area 里当前渲染出的中文文本节点与
 * placeholder / title / aria-label 批量翻成英文。
 *
 * 为什么做 DOM 层而不是逐页 i18n：学生端有 30+ 个页面、四千多条中文文案，
 * 逐页改造成本极高；这里在语言切换时收集当前可见文本，交给后端 LLM 批量翻译，
 * 结果缓存到 localStorage，切回中文时按原文恢复。
 *
 * 约束：
 * - 只在桌面端启用（移动端有自己的一套页面与主题，不动）
 * - 跳过 script/style/textarea/code/pre 与 contenteditable
 * - 翻译失败时保留中文，不阻塞页面
 */

// v2：页面文案批次更新后旧译文会“卡住”，换 key 让缓存自然失效
const CACHE_KEY = 'mian-page-en-cache-v2'
const CACHE_LIMIT = 3000
const SKIP_TAGS = new Set(['SCRIPT', 'STYLE', 'NOSCRIPT', 'TEXTAREA', 'CODE', 'PRE'])
const ATTRS = ['placeholder', 'title', 'aria-label'] as const
const ZH_RE = /[\u4e00-\u9fff]/

function loadCache(): Map<string, string> {
  try {
    const raw = localStorage.getItem(CACHE_KEY)
    if (!raw) return new Map()
    const obj = JSON.parse(raw) as Record<string, string>
    return new Map(Object.entries(obj).slice(-CACHE_LIMIT))
  } catch {
    return new Map()
  }
}

const cache = loadCache()
let saveTimer = 0
function saveCache() {
  window.clearTimeout(saveTimer)
  saveTimer = window.setTimeout(() => {
    try {
      const entries = Array.from(cache.entries()).slice(-CACHE_LIMIT)
      localStorage.setItem(CACHE_KEY, JSON.stringify(Object.fromEntries(entries)))
    } catch {
      // 配额满时忽略，内存缓存仍然有效
    }
  }, 400)
}

type TextHit = { node: Text; raw: string; text: string; applied?: string }
type AttrHit = { el: Element; attr: string; raw: string; text: string; applied?: string }

function collect(root: HTMLElement): { texts: TextHit[]; attrs: AttrHit[] } {
  const texts: TextHit[] = []
  const attrs: AttrHit[] = []
  const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT)
  let current = walker.nextNode()
  while (current) {
    const node = current as Text
    const parent = node.parentElement
    const raw = node.nodeValue || ''
    if (
      parent &&
      !SKIP_TAGS.has(parent.tagName) &&
      !parent.isContentEditable &&
      !parent.closest('[data-no-translate]') &&
      ZH_RE.test(raw)
    ) {
      const text = raw.trim()
      if (text) texts.push({ node, raw, text })
    }
    current = walker.nextNode()
  }

  const elements = root.querySelectorAll<HTMLElement>('*')
  for (const el of elements) {
    if (SKIP_TAGS.has(el.tagName) || el.isContentEditable) continue
    if (el.closest('[data-no-translate]')) continue
    for (const attr of ATTRS) {
      const raw = el.getAttribute(attr)
      if (!raw || !ZH_RE.test(raw)) continue
      const text = raw.trim()
      if (text) attrs.push({ el, attr, raw, text })
    }
  }
  return { texts, attrs }
}

function splitBatches(items: string[], maxCount = 24, maxChars = 2500): string[][] {
  const batches: string[][] = []
  let current: string[] = []
  let chars = 0
  for (const item of items) {
    if (current.length >= maxCount || (current.length && chars + item.length > maxChars)) {
      batches.push(current)
      current = []
      chars = 0
    }
    current.push(item)
    chars += item.length
  }
  if (current.length) batches.push(current)
  return batches
}

export function usePageTranslation() {
  const { locale } = useLocale()
  const { isMobile } = useResponsive()
  const translating = ref(false)
  let observer: MutationObserver | null = null
  let timer = 0
  let applying = false
  let warned = false

  // 已翻译节点 → 原文（切回中文时恢复）
  let translatedNodes: TextHit[] = []
  let translatedAttrs: AttrHit[] = []

  /** 把已缓存的译文落到当前节点；跳过已脱离文档/已被二次改写的节点 */
  function applyHits(texts: TextHit[], attrs: AttrHit[]) {
    applying = true
    for (const hit of texts) {
      if (!hit.node.isConnected) continue
      if (hit.node.nodeValue !== hit.raw) continue
      const value = cache.get(hit.text)
      if (!value) continue
      const lead = hit.raw.match(/^\s*/)?.[0] || ''
      const trail = hit.raw.match(/\s*$/)?.[0] || ''
      const applied = lead + value + trail
      hit.node.nodeValue = applied
      hit.applied = applied
      translatedNodes.push(hit)
    }
    for (const hit of attrs) {
      if (!hit.el.isConnected) continue
      if (hit.el.getAttribute(hit.attr) !== hit.raw) continue
      const value = cache.get(hit.text)
      if (!value) continue
      hit.el.setAttribute(hit.attr, value)
      hit.applied = value
      translatedAttrs.push(hit)
    }
    applying = false
  }

  async function translateRoot(el: HTMLElement) {
    const { texts, attrs } = collect(el)
    if (!texts.length && !attrs.length) return
    const unique = Array.from(new Set([...texts, ...attrs].map((i) => i.text)))
    const missing = unique.filter((t) => !cache.has(t))
    if (missing.length) {
      translating.value = true
      let failed = false
      // 小批 + 逐批应用：单批失败不再拖垮整页（今天/成长这种大页面此前会整页保持中文）
      for (const batch of splitBatches(missing)) {
        let translations: string[] | null = null
        for (let attempt = 0; attempt < 2 && !translations; attempt++) {
          try {
            translations = (await translateTexts(batch)).translations
          } catch {
            translations = null
          }
        }
        if (!translations) { failed = true; continue }
        batch.forEach((source, i) => {
          const value = (translations as string[])[i]?.trim() || ''
          if (value && value !== source) cache.set(source, value)
        })
        saveCache()
        applyHits(texts, attrs)
      }
      translating.value = false
      if (failed && !warned) {
        warned = true
        ElMessage.warning('部分内容翻译服务暂不可用，已翻译部分保留英文')
      }
    }

    applyHits(texts, attrs)
  }

  function schedule(el: HTMLElement) {
    window.clearTimeout(timer)
    timer = window.setTimeout(() => { void translateRoot(el) }, 260)
  }

  function enable(el: HTMLElement) {
    if (isMobile.value) return
    if (!observer) {
      observer = new MutationObserver((mutations) => {
        if (applying) return
        const hasNew = mutations.some((m) => m.type === 'childList' || m.type === 'characterData')
        if (hasNew) schedule(el)
      })
      observer.observe(el, { childList: true, subtree: true, characterData: true })
    }
    void translateRoot(el)
  }
  function disable() {
    observer?.disconnect()
    observer = null
    window.clearTimeout(timer)
    applying = true
    for (const hit of translatedNodes) {
      if (hit.node.isConnected && hit.node.nodeValue === hit.applied) hit.node.nodeValue = hit.raw
    }
    for (const hit of translatedAttrs) {
      if (hit.el.isConnected && hit.el.getAttribute(hit.attr) === hit.applied) hit.el.setAttribute(hit.attr, hit.raw)
    }
    translatedNodes = []
    translatedAttrs = []
    translating.value = false
    requestAnimationFrame(() => { applying = false })
  }

  watch(
    [locale, isMobile],
    ([loc, mobile]) => {
      if (loc === 'en' && !mobile && typeof document !== 'undefined') enable(document.body)
      else disable()
    },
    { immediate: true, flush: 'post' },
  )

  onUnmounted(disable)

  /** 路由切换后页面还在陆续渲染：显式再跑一次，避免静态标题错过第一次翻译 */
  function retranslate(el: HTMLElement) {
    if (locale.value !== 'en' || isMobile.value) return
    schedule(el)
  }

  return { translating, retranslate }
}
