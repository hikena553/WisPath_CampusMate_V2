<template>
  <div class="sap" role="listbox" aria-label="搜索建议">
    <section v-if="history.length" class="sap-sec">
      <header class="sap-head">
        <span>最近搜索</span>
        <button type="button" class="sap-clear" @click.stop="$emit('clear-history')">清空</button>
      </header>
      <div class="sap-history">
        <span v-for="word in history" :key="word" class="sap-chip">
          <button type="button" class="sap-chip-text" @click.stop="$emit('pick', word)">{{ word }}</button>
          <button type="button" class="sap-chip-x" :aria-label="`删除记录 ${word}`" @click.stop="$emit('remove-history', word)">×</button>
        </span>
      </div>
    </section>

    <section v-if="recommendations.length" class="sap-sec">
      <header class="sap-head"><span>{{ recommendTitle }}</span></header>
      <button
        v-for="item in recommendations"
        :key="item.id"
        type="button"
        class="sap-row"
        @click.stop="$emit('pick', item.title)"
      >
        <span class="sap-row-icon" aria-hidden="true">{{ item.icon || '搜' }}</span>
        <span class="sap-row-main">
          <b>{{ item.title }}</b>
          <small v-if="item.subtitle">{{ item.subtitle }}</small>
        </span>
        <span class="sap-row-arrow" aria-hidden="true">↗</span>
      </button>
    </section>
  </div>
</template>

<script setup lang="ts">
withDefaults(defineProps<{
  history: string[]
  recommendations?: { id: string; title: string; subtitle?: string; icon?: string }[]
  recommendTitle?: string
}>(), {
  recommendations: () => [],
  recommendTitle: '为我推荐',
})

defineEmits<{
  pick: [word: string]
  'remove-history': [word: string]
  'clear-history': []
}>()
</script>

<style scoped>
.sap {
  position: absolute;
  left: 0;
  right: 0;
  top: calc(100% + 8px);
  z-index: 80;
  padding: 12px 12px 10px;
  border-radius: 14px;
  border: 1px solid var(--stu-border, #e9ebee);
  background: #fff;
  box-shadow: 0 18px 44px rgba(17, 19, 24, .14);
  max-height: 380px;
  overflow-y: auto;
  text-align: left;
}
.sap-sec + .sap-sec { margin-top: 10px; padding-top: 10px; border-top: 1px solid #f0f1f4; }
.sap-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 8px;
  font-size: 11px;
  color: #9aa0a6;
  letter-spacing: .02em;
}
.sap-clear { border: 0; background: transparent; color: #9aa0a6; font-size: 11px; cursor: pointer; }
.sap-clear:hover { color: #4d6bfe; }
.sap-history { display: flex; flex-wrap: wrap; gap: 6px; }
.sap-chip {
  display: inline-flex;
  align-items: center;
  border-radius: 999px;
  background: #f4f5f7;
  overflow: hidden;
}
.sap-chip-text {
  border: 0; background: transparent; cursor: pointer;
  padding: 6px 4px 6px 11px;
  font-size: 12px; color: #3f444d;
}
.sap-chip-text:hover { color: #4d6bfe; }
.sap-chip-x {
  border: 0; background: transparent; cursor: pointer;
  padding: 6px 9px 6px 2px;
  font-size: 13px; line-height: 1; color: #b0b5bd;
}
.sap-chip-x:hover { color: #dc2626; }
.sap-row {
  width: 100%;
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 8px 8px;
  border: 0;
  border-radius: 10px;
  background: transparent;
  cursor: pointer;
  text-align: left;
}
.sap-row:hover { background: #f6f7f9; }
.sap-row-icon {
  flex: 0 0 auto;
  width: 28px; height: 28px;
  display: grid; place-items: center;
  border-radius: 9px;
  background: #eef2ff;
  color: #4d6bfe;
  font-size: 12px;
}
.sap-row-main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 2px; }
.sap-row-main b {
  font-size: 12.5px; font-weight: 600; color: #1f2329;
  overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
}
.sap-row-main small {
  font-size: 10.5px; color: #9aa0a6;
  overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
}
.sap-row-arrow { flex: none; font-size: 11px; color: #c4c8cf; }

html.dark .sap { background: #1a1d23; border-color: #2a2f39; box-shadow: 0 18px 44px rgba(0, 0, 0, .5); }
html.dark .sap-sec + .sap-sec { border-top-color: #2a2f39; }
html.dark .sap-chip { background: #23272f; }
html.dark .sap-chip-text { color: #c9ced6; }
html.dark .sap-row:hover { background: #23272f; }
html.dark .sap-row-main b { color: #e8eaee; }
html.dark .sap-row-icon { background: rgba(77, 107, 254, .16); color: #aab9ff; }
</style>
