<template>
  <!-- 移动端继续使用原资源空间；网页端并入校园资讯的「学习资源」页签 -->
  <ResourcesPage v-if="isMobile" />
</template>

<script setup lang="ts">
import { onMounted } from 'vue'
import { useRouter } from 'vue-router'
import ResourcesPage from '@/views/student/ResourcesPage.vue'
import { useResponsive } from '@/composables/useResponsive'

const router = useRouter()
const { isMobile } = useResponsive()

onMounted(() => {
  // 网页端学习资源统一收在校园资讯里，旧入口直达资源页签
  if (!isMobile.value) void router.replace('/student/news?tab=resources')
})
</script>