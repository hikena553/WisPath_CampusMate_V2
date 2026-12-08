<template>
  <button
    type="button"
    class="stu-btn"
    :class="[`is-${variant}`, `is-${size}`, { 'is-block': block }]"
    :disabled="disabled || loading"
    @click="$emit('click', $event)"
  >
    <span v-if="loading" class="stu-btn-spin" aria-hidden="true" />
    <slot />
  </button>
</template>

<script setup lang="ts">
withDefaults(defineProps<{
  variant?: 'primary' | 'soft' | 'ghost' | 'danger'
  size?: 'sm' | 'md' | 'lg'
  block?: boolean
  disabled?: boolean
  loading?: boolean
}>(), {
  variant: 'primary',
  size: 'md',
  block: false,
  disabled: false,
  loading: false,
})
defineEmits<{ click: [event: MouseEvent] }>()
</script>

<style scoped>
.stu-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  border: 1px solid transparent;
  border-radius: var(--stu-radius-pill, 999px);
  font-family: var(--stu-font, inherit);
  font-weight: 650;
  cursor: pointer;
  transition: background .18s var(--stu-ease, ease), color .18s var(--stu-ease, ease), border-color .18s var(--stu-ease, ease), opacity .18s;
  white-space: nowrap;
}
.stu-btn.is-sm { height: 30px; padding: 0 12px; font-size: 12px; }
.stu-btn.is-md { height: 38px; padding: 0 16px; font-size: 13px; }
.stu-btn.is-lg { height: 46px; padding: 0 22px; font-size: 14.5px; }
.stu-btn.is-block { width: 100%; }
.stu-btn.is-primary { background: var(--stu-ink, #111318); color: #fff; }
.stu-btn.is-primary:hover { background: #262a33; }
.stu-btn.is-soft { background: var(--stu-primary-weak, #eef2ff); color: var(--stu-primary, #4d6bfe); }
.stu-btn.is-soft:hover { background: #e2e8ff; }
.stu-btn.is-ghost { background: transparent; border-color: var(--stu-border-strong, #dfe3e8); color: var(--stu-ink-2, #374151); }
.stu-btn.is-ghost:hover { background: #f7f8fa; }
.stu-btn.is-danger { background: var(--stu-danger-weak, #fef3f2); color: var(--stu-danger, #dc2626); }
.stu-btn:disabled { opacity: .5; cursor: not-allowed; }
.stu-btn-spin {
  width: 12px; height: 12px; border-radius: 50%;
  border: 2px solid currentColor; border-right-color: transparent;
  animation: stu-spin .7s linear infinite;
}
@keyframes stu-spin { to { transform: rotate(360deg); } }
</style>