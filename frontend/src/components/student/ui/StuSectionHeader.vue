<template>
  <header class="stu-sec-head">
    <div class="stu-sec-main">
      <h2>{{ title }}</h2>
      <p v-if="subtitle">{{ subtitle }}</p>
    </div>
    <div v-if="$slots.actions" class="stu-sec-actions">
      <slot name="actions" />
    </div>
  </header>
</template>

<script setup lang="ts">
defineProps<{ title: string; subtitle?: string }>()
</script>

<style scoped>
.stu-sec-head {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 12px;
}
.stu-sec-main h2 {
  margin: 0;
  font-size: 16px;
  font-weight: 680;
  color: var(--stu-ink, #111318);
  letter-spacing: -0.01em;
}
.stu-sec-main p {
  margin: 4px 0 0;
  font-size: 12.5px;
  color: var(--stu-muted, #6b7280);
}
.stu-sec-actions { display: flex; align-items: center; gap: 8px; }
</style>