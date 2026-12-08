<template>
  <div class="stu-stat" :class="`is-${tone}`">
    <span class="stu-stat-label">{{ label }}</span>
    <span class="stu-stat-value">{{ value }}<small v-if="unit">{{ unit }}</small></span>
    <span v-if="hint" class="stu-stat-hint">{{ hint }}</span>
  </div>
</template>

<script setup lang="ts">
withDefaults(defineProps<{
  label: string
  value: string | number
  unit?: string
  hint?: string
  tone?: 'default' | 'primary' | 'success' | 'warning'
}>(), { tone: 'default' })
</script>

<style scoped>
.stu-stat {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 14px 16px;
  border-radius: var(--stu-radius-md, 14px);
  background: var(--stu-surface, #fff);
  border: 1px solid var(--stu-border, #e9ebee);
}
.stu-stat-label { font-size: 12px; color: var(--stu-muted, #6b7280); }
.stu-stat-value { font-size: 24px; line-height: 1.1; font-weight: 720; color: var(--stu-ink, #111318); letter-spacing: -0.02em; }
.stu-stat-value small { margin-left: 3px; font-size: 12px; font-weight: 600; color: var(--stu-muted, #6b7280); }
.stu-stat-hint { font-size: 11.5px; color: var(--stu-subtle, #9aa0a6); }
.stu-stat.is-primary { background: var(--stu-primary-weak, #eef2ff); border-color: transparent; }
.stu-stat.is-primary .stu-stat-value { color: var(--stu-primary, #4d6bfe); }
.stu-stat.is-success { background: var(--stu-success-weak, #ecfdf3); border-color: transparent; }
.stu-stat.is-success .stu-stat-value { color: var(--stu-success, #16a34a); }
.stu-stat.is-warning { background: var(--stu-warning-weak, #fffaeb); border-color: transparent; }
.stu-stat.is-warning .stu-stat-value { color: var(--stu-warning, #d97706); }
</style>