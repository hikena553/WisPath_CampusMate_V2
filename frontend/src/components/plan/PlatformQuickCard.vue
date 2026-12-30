<template>
  <section v-if="platforms.length" class="pc" :class="`is-${variant}`">
    <header class="pc-head">
      <div>
        <h3>{{ variant === 'strip' ? '外部平台' : '外部学习平台' }}</h3>
        <p>{{ variant === 'strip' ? '点卡片在应用内打开 · 学完可补录' : '点卡片在应用内弹窗打开；学完可补录，计入学习周报' }}</p>
      </div>
      <div class="pc-actions">
        <button type="button" class="pc-add" title="接入更多平台" @click="$emit('add')">＋</button>
        <button type="button" class="pc-record" @click="$emit('record')">补录</button>
      </div>
    </header>

    <!-- 搜索框：覆盖全部平台（不受 limit 限制），可按名称/分类/域名/描述检索 -->
    <div class="pc-search">
      <el-icon :size="14"><Search /></el-icon>
      <input
        v-model="keyword"
        type="text"
        :placeholder="`搜索 ${platforms.length} 个平台（名称 / 分类 / 域名）…`"
      />
      <button v-if="keyword" type="button" class="pc-clear" @click="keyword = ''">×</button>
    </div>

    <!-- 分类筛选 chips（仅 grid 形态） -->
    <div v-if="variant === 'grid'" class="pc-cats">
      <button
        type="button" class="pc-cat" :class="{ on: category === '' }"
        @click="category = ''"
      >全部</button>
      <button
        v-for="c in categories" :key="c.key"
        type="button" class="pc-cat" :class="{ on: category === c.key }"
        @click="category = c.key"
      >{{ c.label }}</button>
    </div>

    <div class="pc-list">
      <button
        v-for="platform in shown"
        :key="platform.id"
        type="button"
        class="pc-item"
        :title="platform.description || platform.name"
        @click="$emit('open', platform)"
      >
        <span class="pc-logo">{{ initial(platform.name) }}</span>
        <span class="pc-meta">
          <b>{{ platform.name }}</b>
          <small>{{ categoryLabel(platform.category) }}<template v-if="minutesById[platform.id]"> · {{ minutesById[platform.id] }}′</template></small>
        </span>
      </button>
    </div>

    <div v-if="!matched.length" class="pc-noresult">
      没有找到「{{ keyword }}」相关平台
      <button type="button" @click="$emit('add')">接入这个平台</button>
    </div>

    <el-pagination
      v-else-if="variant === 'grid' && matched.length > pageSize"
      class="pc-pager"
      layout="prev, pager, next"
      :total="matched.length"
      :page-size="pageSize"
      :current-page="page"
      small
      @current-change="onPageChange"
    />
    <p v-else-if="variant === 'grid'" class="pc-count">共 {{ matched.length }} 个平台 · 不止这些，可搜索或接入新平台</p>
  </section>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { Search } from '@element-plus/icons-vue'
import type { ExternalPlatform } from '@/api/platform'

const props = withDefaults(defineProps<{
  platforms: ExternalPlatform[]
  minutesById?: Record<number, number>
  variant?: 'grid' | 'strip'
  limit?: number
}>(), {
  minutesById: () => ({}),
  variant: 'grid',
  limit: 12,
})

defineEmits<{
  (e: 'open', platform: ExternalPlatform): void
  (e: 'record'): void
  (e: 'add'): void
}>()

const keyword = ref('')
const category = ref('')
const page = ref(1)
const pageSize = props.limit

const CATEGORY_MAP: Record<string, string> = {
  mooc: '慕课', coding: '算法', english: '英语', exam: '考试', task: '待办', other: '综合',
}
const categories = computed(() => {
  const keys = Array.from(new Set(props.platforms.map(p => p.category).filter(Boolean)))
  return keys.map(key => ({ key, label: CATEGORY_MAP[key] || key }))
})

const matched = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  return props.platforms.filter(p => {
    if (category.value && p.category !== category.value) return false
    if (!kw) return true
    const hay = [p.name, p.domain, p.description, CATEGORY_MAP[p.category] || p.category]
      .filter(Boolean).join(' ').toLowerCase()
    return hay.includes(kw)
  })
})
const shown = computed(() => {
  if (props.variant === 'strip') return matched.value
  const start = (page.value - 1) * pageSize
  return matched.value.slice(start, start + pageSize)
})

watch([keyword, category], () => { page.value = 1 })

function onPageChange(p: number) { page.value = p }

function initial(name: string) {
  return (name || '平').slice(0, 1)
}
function categoryLabel(c: string) {
  return CATEGORY_MAP[c] || '平台'
}
</script>

<style scoped>
.pc { border-radius: 16px; }
.pc.is-grid { background: var(--stu-surface, #fff); padding: 16px 18px; box-shadow: var(--stu-shadow-sm, 0 1px 2px rgba(17, 19, 24, .04)); }
.pc-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 12px; margin-bottom: 10px; }
.pc-head h3 { margin: 0; font-size: 14px; color: var(--stu-ink, #14171a); }
.pc-head p { margin: 3px 0 0; font-size: 10.5px; color: var(--stu-muted, #8b939e); }
.pc-actions { display: flex; align-items: center; gap: 6px; flex: none; }
.pc-add { width: 26px; height: 26px; border: 1px solid var(--stu-border, #e9ebee); background: transparent; border-radius: 8px; padding: 0; font-size: 15px; line-height: 1; color: var(--stu-ink-2, #5b6470); cursor: pointer; }
.pc-add:hover { border-color: var(--stu-primary, #4d6bfe); color: var(--stu-primary, #4d6bfe); }
.pc-record { flex: none; border: 1px solid var(--stu-border, #e9ebee); background: transparent; border-radius: 999px; padding: 5px 10px; font-size: 10.5px; color: var(--stu-ink-2, #5b6470); cursor: pointer; }
.pc-search { display: flex; align-items: center; gap: 6px; border: 1px solid var(--stu-border, #e9ebee); background: var(--stu-surface-soft, #fbfcfe); border-radius: 9px; padding: 0 9px; height: 32px; margin-bottom: 10px; color: var(--stu-muted, #8b939e); }
.pc-search:focus-within { border-color: var(--stu-primary, #4d6bfe); }
.pc-search input { flex: 1; min-width: 0; border: 0; outline: 0; background: transparent; font-size: 11.5px; color: var(--stu-ink, #14171a); }
.pc-search input::placeholder { color: var(--stu-muted, #8b939e); }
.pc-clear { border: 0; background: transparent; color: var(--stu-muted, #8b939e); font-size: 16px; line-height: 1; cursor: pointer; padding: 0 2px; }
.pc-cats { display: flex; flex-wrap: wrap; gap: 5px; margin-bottom: 10px; }
.pc-cat { border: 1px solid var(--stu-border, #e9ebee); background: transparent; border-radius: 999px; padding: 3px 9px; font-size: 10.5px; color: var(--stu-ink-2, #5b6470); cursor: pointer; }
.pc-cat.on { border-color: var(--stu-primary, #4d6bfe); background: var(--stu-primary, #4d6bfe); color: #fff; }
.pc-list { display: grid; grid-template-columns: repeat(auto-fill, minmax(150px, 1fr)); gap: 8px; }
.pc-item { display: flex; align-items: center; gap: 8px; min-width: 0; padding: 8px 9px; border: 1px solid var(--stu-border, #eef0f2); border-radius: 11px; background: var(--stu-surface-soft, #fbfcfe); text-align: left; cursor: pointer; }
.pc-item:hover { border-color: var(--stu-primary, #4d6bfe); background: var(--stu-surface, #fff); }
.pc-logo { width: 30px; height: 30px; border-radius: 9px; background: rgba(77, 107, 254, .1); color: var(--stu-primary, #4d6bfe); display: flex; align-items: center; justify-content: center; font-size: 13px; font-weight: 700; flex: none; }
.pc-meta { min-width: 0; display: flex; flex-direction: column; gap: 2px; }
.pc-meta b { font-size: 11.5px; color: var(--stu-ink, #14171a); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.pc-meta small { font-size: 9.5px; color: var(--stu-muted, #8b939e); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.pc-noresult { display: flex; align-items: center; justify-content: space-between; gap: 8px; font-size: 11.5px; color: var(--stu-muted, #8b939e); padding: 10px 2px; }
.pc-noresult button { border: 1px solid var(--stu-primary, #4d6bfe); background: transparent; color: var(--stu-primary, #4d6bfe); border-radius: 999px; padding: 4px 10px; font-size: 11px; cursor: pointer; flex: none; }
.pc-pager { margin-top: 12px; display: flex; justify-content: flex-end; }
.pc-pager :deep(.el-pagination) { --el-pagination-font-size: 12.5px; }
.pc-count { margin: 10px 0 0; font-size: 10px; color: var(--stu-muted, #8b939e); text-align: center; }

.pc.is-strip { border-top: 1px solid var(--pm-line, #e7eeea); padding-top: 10px; margin-top: 10px; }
.pc.is-strip .pc-head { align-items: center; margin-bottom: 7px; }
.pc.is-strip .pc-head h3 { font-size: 12px; color: var(--pm-ink, #141a17); }
.pc.is-strip .pc-head p { font-size: 9.5px; color: var(--pm-ink3, #98a29c); }
.pc.is-strip .pc-record { border-color: var(--pm-line, #e7eeea); color: var(--pm-green, #1f7a4d); padding: 4px 8px; font-size: 10px; }
.pc.is-strip .pc-add { width: 22px; height: 22px; border-color: var(--pm-line, #e7eeea); color: var(--pm-green, #1f7a4d); font-size: 13px; border-radius: 7px; }
.pc.is-strip .pc-search { height: 30px; margin-bottom: 8px; border-color: var(--pm-line, #e7eeea); background: #fff; }
.pc.is-strip .pc-list { display: flex; gap: 8px; overflow-x: auto; scrollbar-width: none; -webkit-overflow-scrolling: touch; padding-bottom: 2px; }
.pc.is-strip .pc-list::-webkit-scrollbar { display: none; }
.pc.is-strip .pc-item { flex: 0 0 auto; width: 108px; padding: 7px 8px; border-radius: 11px; border-color: var(--pm-line, #e7eeea); background: var(--stu-surface, #fff); }
.pc.is-strip .pc-logo { width: 26px; height: 26px; border-radius: 8px; background: #f1f7f3; color: var(--pm-green, #1f7a4d); font-size: 11px; }
.pc.is-strip .pc-meta b { font-size: 10.5px; color: var(--pm-ink, #141a17); }
.pc.is-strip .pc-meta small { font-size: 9px; color: var(--pm-ink3, #98a29c); }
html.dark .pc-search, html.dark .pc-item, html.dark .pc-cat, html.dark .pc-field { border-color: #2a2f39; background: #1a1d23; }
html.dark .pc-search input, html.dark .pc-head h3, html.dark .pc-meta b { color: #e8ecf2; }
</style>
