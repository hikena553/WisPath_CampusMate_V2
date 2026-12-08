<template>
  <CommunityWebPage v-if="!isMobile" />
</template>

<script setup lang="ts">
import { onMounted } from 'vue'
import { useRouter } from 'vue-router'
import CommunityWebPage from '@/views/student/CommunityWebPage.vue'
import { useResponsive } from '@/composables/useResponsive'

const router = useRouter()
const { isMobile } = useResponsive()

onMounted(() => {
  // 移动端继续用原交流社区页签，不进入新版圈子页
  if (isMobile.value) void router.replace('/student/campus?tab=community')
})
</script>