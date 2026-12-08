<template>
  <div class="stu-empty">
    <span class="stu-empty-icon"><slot name="icon">✦</slot></span>
    <p class="stu-empty-title">{{ title }}</p>
    <p v-if="description" class="stu-empty-desc">{{ description }}</p>
    <div v-if="$slots.action" class="stu-empty-action"><slot name="action" /></div>
  </div>
</template>

<script setup lang="ts">
defineProps<{ title: string; description?: string }>()
</script>

<style scoped>
.stu-empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 6px;
  padding: 44px 20px;
  text-align: center;
}
.stu-empty-icon {
  display: inline-flex;
  width: 42px; height: 42px;
  align-items: center; justify-content: center;
  border-radius: 14px;
  background: var(--stu-bg, #f7f8fa);
  color: var(--stu-subtle, #9aa0a6);
  font-size: 18px;
}
.stu-empty-title { margin: 6px 0 0; font-size: 14px; font-weight: 650; color: var(--stu-ink-2, #374151); }
.stu-empty-desc { margin: 0; font-size: 12.5px; line-height: 1.6; color: var(--stu-muted, #6b7280); }
.stu-empty-action { margin-top: 10px; }
</style>