<template>
  <span class="stu-chip" :class="`is-${tone}`"><slot /></span>
</template>

<script setup lang="ts">
withDefaults(defineProps<{ tone?: 'primary' | 'success' | 'warning' | 'danger' | 'neutral' }>(), {
  tone: 'primary',
})
</script>

<style scoped>
.stu-chip {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  border-radius: 999px;
  padding: 3px 9px;
  font-size: 11.5px;
  line-height: 18px;
  font-weight: 600;
  background: var(--stu-primary-weak, #eef2ff);
  color: var(--stu-primary, #4d6bfe);
}
.stu-chip.is-success { background: var(--stu-success-weak, #ecfdf3); color: var(--stu-success, #16a34a); }
.stu-chip.is-warning { background: var(--stu-warning-weak, #fffaeb); color: var(--stu-warning, #d97706); }
.stu-chip.is-danger { background: var(--stu-danger-weak, #fef3f2); color: var(--stu-danger, #dc2626); }
.stu-chip.is-neutral { background: var(--stu-surface-soft, #f2f3f5); color: var(--stu-muted, #6b7280); }
</style>