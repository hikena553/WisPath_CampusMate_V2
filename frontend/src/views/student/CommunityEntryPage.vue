<template>
  <div class="entry-redirect" />
</template>

<script setup lang="ts">
import { onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { useResponsive } from '@/composables/useResponsive'

const router = useRouter()
const { isMobile } = useResponsive()

onMounted(() => {
  // 网页端交流社区已独立成顶层页；移动端继续用原交流社区页签
  void router.replace(isMobile.value ? '/student/campus?tab=community' : '/student/community')
})
</script>

<style scoped>
.entry-redirect { width: 100%; height: 100%; }
</style>