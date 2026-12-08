<template>
  <!-- 移动端继续使用原资源空间；网页端使用新版学习资源页 -->
  <ResourcesPage v-if="isMobile" />
  <ResourcesWebPage v-else />
</template>

<script setup lang="ts">
import ResourcesPage from '@/views/student/ResourcesPage.vue'
import ResourcesWebPage from '@/views/student/ResourcesWebPage.vue'
import { useResponsive } from '@/composables/useResponsive'

const { isMobile } = useResponsive()
</script>