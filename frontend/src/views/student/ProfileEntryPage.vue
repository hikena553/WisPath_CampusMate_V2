<template>
  <!-- 移动端继续使用原个人中心；桌面端默认使用新版“我的”主页。
       旧桌面深链（?page=settings 等）仍回落到原页面，避免书签失效；
       只认 ProfilePage 真正支持的子页，未知 ?page 仍走新版桌面页。 -->
  <ProfilePage v-if="isMobile || isLegacySubpage" />
  <ProfileWebPage v-else />
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import ProfilePage from '@/views/student/ProfilePage.vue'
import ProfileWebPage from '@/views/student/ProfileWebPage.vue'
import { useResponsive } from '@/composables/useResponsive'

const LEGACY_PAGES = new Set([
  'settings', 'profile', 'badges', 'favorites', 'myposts',
  'password', 'feedback', 'help', 'theme', 'about', 'banner',
])

const route = useRoute()
const { isMobile } = useResponsive()
const isLegacySubpage = computed(() =>
  typeof route.query.page === 'string' && LEGACY_PAGES.has(route.query.page),
)
</script>