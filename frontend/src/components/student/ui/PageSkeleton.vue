<template>
  <div class="page-skeleton" :class="['is-' + variant, { 'is-dense': dense }]" aria-hidden="true">
    <div v-if="withHeader" class="ps-head">
      <span class="ps-bar is-title"></span>
      <span class="ps-bar is-sub"></span>
    </div>

    <div v-if="variant === 'list'" class="ps-list">
      <div v-for="i in rows" :key="i" class="ps-row">
        <span class="ps-thumb"></span>
        <span class="ps-lines"><i></i><i class="is-short"></i></span>
      </div>
    </div>

    <div v-else-if="variant === 'cards'" class="ps-cards" :style="{ '--ps-cols': columns }">
      <div v-for="i in rows * columns" :key="i" class="ps-card">
        <span class="ps-bar is-title"></span>
        <span class="ps-bar"></span>
        <span class="ps-bar is-short"></span>
      </div>
    </div>

    <div v-else-if="variant === 'grid'" class="ps-grid" :style="{ '--ps-cols': columns }">
      <div v-for="i in rows * columns" :key="i" class="ps-tile"></div>
    </div>

    <div v-else-if="variant === 'chart'" class="ps-chart">
      <div class="ps-plot"></div>
      <div class="ps-legend">
        <span v-for="i in 3" :key="i" class="ps-bar is-short"></span>
      </div>
    </div>

    <div v-else-if="variant === 'detail'" class="ps-detail">
      <span class="ps-hero"></span>
      <span v-for="i in rows" :key="i" class="ps-bar" :class="{ 'is-short': i % 3 === 0 }"></span>
    </div>

    <div v-else class="ps-chat">
      <div v-for="i in rows" :key="i" class="ps-bubble" :class="{ 'is-right': i % 2 === 0 }"></div>
    </div>
  </div>
</template>

<script setup lang="ts">
export type PageSkeletonVariant = 'list' | 'cards' | 'grid' | 'chart' | 'detail' | 'chat'

withDefaults(defineProps<{
  variant?: PageSkeletonVariant
  rows?: number
  columns?: number
  withHeader?: boolean
  dense?: boolean
}>(), {
  variant: 'cards',
  rows: 4,
  columns: 2,
  withHeader: true,
  dense: false,
})
</script>

<style scoped>
.page-skeleton { display: flex; flex-direction: column; gap: 14px; padding: 2px 0; }
.ps-head { display: flex; flex-direction: column; gap: 8px; margin-bottom: 4px; }
.ps-bar,
.ps-thumb,
.ps-lines i,
.ps-card,
.ps-tile,
.ps-plot,
.ps-hero,
.ps-bubble {
  display: block;
  border-radius: 8px;
  background: linear-gradient(90deg, var(--stu-skeleton-base, #eef0f3) 25%, var(--stu-skeleton-highlight, #f6f7f9) 37%, var(--stu-skeleton-base, #eef0f3) 63%);
  background-size: 400% 100%;
  animation: ps-shimmer 1.4s ease-in-out infinite;
}
.ps-bar { height: 12px; }
.ps-bar.is-title { width: 180px; height: 24px; }
.ps-bar.is-sub { width: 260px; height: 12px; }
.ps-bar.is-short { width: 55%; }

.ps-list { display: flex; flex-direction: column; gap: 10px; }
.ps-row {
  display: flex; align-items: center; gap: 12px;
  padding: 12px; border-radius: 14px;
  background: var(--stu-surface, #fff);
  border: 1px solid var(--stu-border, #e9ebee);
}
.ps-thumb { width: 40px; height: 40px; border-radius: 10px; flex: none; }
.ps-lines { flex: 1; display: flex; flex-direction: column; gap: 8px; }
.ps-lines i { height: 12px; }
.ps-lines i.is-short { width: 60%; }

.ps-cards { display: grid; grid-template-columns: repeat(var(--ps-cols, 2), minmax(0, 1fr)); gap: 14px; }
.ps-card {
  display: flex; flex-direction: column; gap: 10px;
  padding: 16px; min-height: 132px;
  border-radius: 16px;
  background: var(--stu-surface, #fff);
  border: 1px solid var(--stu-border, #e9ebee);
}
.ps-card .ps-bar { width: 100%; }
.ps-card .ps-bar.is-title { width: 60%; height: 16px; }

.ps-grid { display: grid; grid-template-columns: repeat(var(--ps-cols, 4), minmax(0, 1fr)); gap: 12px; }
.ps-tile { aspect-ratio: 1 / 1; border-radius: 16px; }

.ps-chart { display: flex; flex-direction: column; gap: 12px; }
.ps-plot { height: 220px; border-radius: 14px; }
.ps-legend { display: flex; gap: 16px; }

.ps-detail { display: flex; flex-direction: column; gap: 12px; }
.ps-hero { height: 120px; border-radius: 16px; }

.ps-chat { display: flex; flex-direction: column; gap: 14px; }
.ps-bubble { width: 60%; height: 44px; border-radius: 14px; }
.ps-bubble.is-right { align-self: flex-end; width: 42%; }

.page-skeleton.is-dense { gap: 10px; }
.page-skeleton.is-dense .ps-card { min-height: 96px; padding: 12px; }

@keyframes ps-shimmer {
  0% { background-position: 100% 50%; }
  100% { background-position: 0 50%; }
}
@media (max-width: 767px) {
  .ps-cards, .ps-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .ps-bar.is-title { width: 140px; }
}
</style>
