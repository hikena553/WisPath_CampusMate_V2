<template>
  <PlanView v-if="!isMobile" />
</template>

<script setup lang="ts">
import { onMounted } from 'vue'
import { useRouter } from 'vue-router'
import PlanView from '@/views/student/PlanView.vue'
import { useResponsive } from '@/composables/useResponsive'

const router = useRouter()
const { isMobile } = useResponsive()

onMounted(() => {
  // 移动端保持原有「学业中心 · 学习计划」tab 行为
  if (isMobile.value) void router.replace('/student/schedule?tab=plan')
})
</script>