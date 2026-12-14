<template>
  <section class="stu-card" :class="{ 'is-flat': flat, 'is-hover': hover, 'is-padded': padded }">
    <slot />
  </section>
</template>

<script setup lang="ts">
withDefaults(defineProps<{
  padded?: boolean
  flat?: boolean
  hover?: boolean
}>(), {
  padded: true,
  flat: false,
  hover: false,
})
</script>

<style scoped>
.stu-card {
  background: var(--stu-surface, #fff);
  border: 1px solid #f0f1f3;
  border-radius: var(--stu-radius-card, 16px);
  box-shadow: var(--stu-shadow-sm, 0 1px 2px rgba(17,19,24,.04));
  transition: box-shadow .2s var(--stu-ease, ease), transform .2s var(--stu-ease, ease);
}
.stu-card.is-padded { padding: var(--stu-card-pad, 16px); }
.stu-card.is-flat { box-shadow: none; }
.stu-card.is-hover:hover { box-shadow: var(--stu-shadow-md, 0 8px 24px rgba(17,19,24,.06)); transform: translateY(-1px); }
</style>