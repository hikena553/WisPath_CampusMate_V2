<template>
  <div class="stu-skel" :style="{ gap: `${gap}px` }">
    <div v-for="i in rows" :key="i" class="stu-skel-row" :style="{ height: `${height}px` }" />
  </div>
</template>

<script setup lang="ts">
withDefaults(defineProps<{ rows?: number; height?: number; gap?: number }>(), {
  rows: 3,
  height: 64,
  gap: 10,
})
</script>

<style scoped>
.stu-skel { display: flex; flex-direction: column; }
.stu-skel-row {
  border-radius: var(--stu-radius-md, 14px);
  background: linear-gradient(90deg, var(--stu-skeleton-base, #eef0f3) 25%, var(--stu-skeleton-highlight, #f6f7f9) 37%, var(--stu-skeleton-base, #eef0f3) 63%);
  background-size: 400% 100%;
  animation: stu-skel 1.4s ease infinite;
}
@keyframes stu-skel { 0% { background-position: 100% 0; } 100% { background-position: 0 0; } }
</style>