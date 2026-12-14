<template>
  <header class="stu-page-head">
    <div class="stu-page-head-main">
      <h1>{{ title }}</h1>
      <p v-if="subtitle">{{ subtitle }}</p>
    </div>
    <div v-if="$slots.actions" class="stu-page-head-actions">
      <slot name="actions" />
    </div>
  </header>
</template>

<script setup lang="ts">
defineProps<{ title: string; subtitle?: string }>()
</script>

<style scoped>
.stu-page-head {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 20px;
}
.stu-page-head-main h1 {
  margin: 0;
  font-size: var(--stu-title-page, 28px);
  line-height: 1.25;
  font-weight: 720;
  letter-spacing: -0.02em;
  color: var(--stu-ink, #111318);
}
.stu-page-head-main p {
  margin: 6px 0 0;
  font-size: 13.5px;
  line-height: 1.6;
  color: var(--stu-muted, #6b7280);
}
.stu-page-head-actions { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
@media (max-width: 767px) {
  .stu-page-head { flex-direction: column; align-items: stretch; }
  .stu-page-head-main h1 { font-size: 21px; }
}
</style>