<template>
  <section v-if="platforms.length" class="pc" :class="`is-${variant}`">
    <header class="pc-head">
      <div>
        <h3>{{ variant === 'strip' ? '外部平台' : '外部学习平台' }}</h3>
        <p>{{ variant === 'strip' ? '学完可补录' : '点卡片打开；学完可手动补录，计入学习周报' }}</p>
      </div>
      <div class="pc-actions">
        <button type="button" class="pc-add" title="接入更多平台" @click="$emit('add')">＋</button>
        <button type="button" class="pc-record" @click="$emit('record')">补录</button>
      </div>
    </header>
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
  </section>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { ExternalPlatform } from '@/api/platform'

const props = withDefaults(defineProps<{
  platforms: ExternalPlatform[]
  minutesById?: Record<number, number>
  variant?: 'grid' | 'strip'
  limit?: number
}>(), {
  minutesById: () => ({}),
  variant: 'grid',
  limit: 8,
})

defineEmits<{
  (e: 'open', platform: ExternalPlatform): void
  (e: 'record'): void
  (e: 'add'): void
}>()

const shown = computed(() => props.platforms.slice(0, props.limit))
function initial(name: string) {
  return (name || '平').slice(0, 1)
}
function categoryLabel(category: string) {
  const map: Record<string, string> = {
    mooc: '慕课', coding: '算法', english: '英语', exam: '考试', task: '待办', other: '平台',
  }
  return map[category] || '平台'
}
</script>

<style scoped>
.pc { border-radius: 16px; }
.pc.is-grid { background: var(--stu-surface, #fff); padding: 16px 18px; box-shadow: var(--stu-shadow-sm, 0 1px 2px rgba(17, 19, 24, .04)); }
.pc-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 12px; margin-bottom: 12px; }
.pc-head h3 { margin: 0; font-size: 14px; color: var(--stu-ink, #14171a); }
.pc-head p { margin: 3px 0 0; font-size: 10.5px; color: var(--stu-muted, #8b939e); }
.pc-actions { display: flex; align-items: center; gap: 6px; flex: none; }
.pc-add { width: 26px; height: 26px; border: 1px solid var(--stu-border, #e9ebee); background: transparent; border-radius: 8px; padding: 0; font-size: 15px; line-height: 1; color: var(--stu-ink-2, #5b6470); cursor: pointer; }
.pc-add:hover { border-color: var(--stu-primary, #4d6bfe); color: var(--stu-primary, #4d6bfe); }
.pc-record { flex: none; border: 1px solid var(--stu-border, #e9ebee); background: transparent; border-radius: 999px; padding: 5px 10px; font-size: 10.5px; color: var(--stu-ink-2, #5b6470); cursor: pointer; }
.pc-list { display: grid; grid-template-columns: repeat(auto-fill, minmax(150px, 1fr)); gap: 8px; }
.pc-item { display: flex; align-items: center; gap: 8px; min-width: 0; padding: 8px 9px; border: 1px solid var(--stu-border, #eef0f2); border-radius: 11px; background: var(--stu-bg-soft, #fafbfc); text-align: left; cursor: pointer; }
.pc-item:hover { border-color: var(--stu-primary, #4d6bfe); background: var(--stu-surface, #fff); }
.pc-logo { width: 30px; height: 30px; border-radius: 9px; background: rgba(77, 107, 254, .1); color: var(--stu-primary, #4d6bfe); display: flex; align-items: center; justify-content: center; font-size: 13px; font-weight: 700; flex: none; }
.pc-meta { min-width: 0; display: flex; flex-direction: column; gap: 2px; }
.pc-meta b { font-size: 11.5px; color: var(--stu-ink, #14171a); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.pc-meta small { font-size: 9.5px; color: var(--stu-muted, #8b939e); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }

.pc.is-strip { border-top: 1px solid var(--pm-line, #e7eeea); padding-top: 10px; margin-top: 10px; }
.pc.is-strip .pc-head { align-items: center; margin-bottom: 7px; }
.pc.is-strip .pc-head h3 { font-size: 12px; color: var(--pm-ink, #141a17); }
.pc.is-strip .pc-head p { font-size: 9.5px; color: var(--pm-ink3, #98a29c); }
.pc.is-strip .pc-record { border-color: var(--pm-line, #e7eeea); color: var(--pm-green, #1f7a4d); padding: 4px 8px; font-size: 10px; }
.pc.is-strip .pc-add { width: 22px; height: 22px; border-color: var(--pm-line, #e7eeea); color: var(--pm-green, #1f7a4d); font-size: 13px; border-radius: 7px; }
.pc.is-strip .pc-list { display: flex; gap: 8px; overflow-x: auto; scrollbar-width: none; -webkit-overflow-scrolling: touch; padding-bottom: 2px; }
.pc.is-strip .pc-list::-webkit-scrollbar { display: none; }
.pc.is-strip .pc-item { flex: 0 0 auto; width: 108px; padding: 7px 8px; border-radius: 11px; border-color: var(--pm-line, #e7eeea); background: #fff; }
.pc.is-strip .pc-logo { width: 26px; height: 26px; border-radius: 8px; background: #f1f7f3; color: var(--pm-green, #1f7a4d); font-size: 11px; }
.pc.is-strip .pc-meta b { font-size: 10.5px; color: var(--pm-ink, #141a17); }
.pc.is-strip .pc-meta small { font-size: 9px; color: var(--pm-ink3, #98a29c); }
</style>
