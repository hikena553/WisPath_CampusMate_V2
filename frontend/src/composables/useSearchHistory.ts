import { ref } from 'vue'

const PREFIX = 'mian-search-history:'

export interface SearchHistoryOptions {
  /** 最多保留条数，默认 8 */
  max?: number
  /** 旧版存储 key：首次读取新 key 为空时自动迁移（按顺序取第一个非空） */
  legacyKeys?: string[]
}

function readRaw(key: string): string[] {
  if (typeof localStorage === 'undefined') return []
  try {
    const raw = localStorage.getItem(key)
    if (!raw) return []
    const parsed = JSON.parse(raw)
    if (!Array.isArray(parsed)) return []
    return parsed.filter((x): x is string => typeof x === 'string' && !!x.trim())
  } catch {
    return []
  }
}

/**
 * 搜索历史（localStorage）：
 * - 每个搜索上下文一个 key（`mian-search-history:<scope>`），互不串味；
 * - 去重、最近置顶、可单删/清空；
 * - 旧 key 首次读取时自动迁移，兼容历史版本留下的记录。
 */
export function useSearchHistory(scope: string, options: SearchHistoryOptions = {}) {
  const max = options.max ?? 8
  const key = PREFIX + scope

  function read(): string[] {
    let items = readRaw(key)
    if (!items.length && options.legacyKeys?.length) {
      for (const legacy of options.legacyKeys) {
        const old = readRaw(legacy)
        if (old.length) {
          items = old
          break
        }
      }
      if (items.length) persist(items)
    }
    return items.slice(0, max)
  }

  function persist(items: string[]) {
    if (typeof localStorage === 'undefined') return
    try {
      localStorage.setItem(key, JSON.stringify(items))
    } catch {
      // 隐私模式/配额满：不影响本次搜索
    }
  }

  const items = ref<string[]>(read())

  function add(word: string) {
    const text = word.trim()
    if (!text) return
    items.value = [text, ...items.value.filter((x) => x !== text)].slice(0, max)
    persist(items.value)
  }

  function remove(word: string) {
    items.value = items.value.filter((x) => x !== word)
    persist(items.value)
  }

  function clear() {
    items.value = []
    persist([])
  }

  return { items, add, remove, clear }
}
