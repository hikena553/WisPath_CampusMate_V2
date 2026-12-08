<template>
  <!-- 移动端继续使用原个人中心；桌面端默认使用新版“我的”主页。
       旧桌面深链（?page=settings 等）仍回落到原页面，避免书签失效。 -->
  <ProfilePage v-if="isMobile || route.query.page" />
  <ProfileWebPage v-else />
</template>

<script setup lang="ts">
import { useRoute } from 'vue-router'
import ProfilePage from '@/views/student/ProfilePage.vue'
import ProfileWebPage from '@/views/student/ProfileWebPage.vue'
import { useResponsive } from '@/composables/useResponsive'

const route = useRoute()
const { isMobile } = useResponsive()
</script>