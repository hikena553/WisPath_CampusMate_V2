<template>
  <div class="entry-redirect" />
</template>

<script setup lang="ts">
import { onMounted } from 'vue'
import { useRouter } from 'vue-router'

const router = useRouter()

onMounted(() => {
  // 学习计划已收进学业中心侧栏；旧地址统一落到对应子页，避免出现独立旧壳
  void router.replace('/student/schedule?tab=plan')
})
</script>

<style scoped>
.entry-redirect { width: 100%; height: 100%; }
</style>