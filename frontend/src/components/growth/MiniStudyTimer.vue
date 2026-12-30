<template>
  <div v-if="visible" class="mini-timer" :class="{ 'is-running': store.running }">
    <button type="button" class="mini-main" @click="openStudy">
      <span class="mini-dot"></span>
      <span class="mini-time">{{ clock }}</span>
      <span class="mini-task">{{ store.title || (store.mode === 'free' ? '自由计时' : '专注中') }}</span>
    </button>
    <button v-if="store.running" type="button" class="mini-btn" @click.stop="store.pause()">暂停</button>
    <button v-else type="button" class="mini-btn" @click.stop="store.start()">继续</button>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useStudyTimerStore } from '@/stores/studyTimer'
import { useResponsive } from '@/composables/useResponsive'

const store = useStudyTimerStore()
const route = useRoute()
const router = useRouter()
const { isMobile } = useResponsive()

const onStudyPage = computed(() =>
  route.path.startsWith('/student/schedule') && route.query.tab === 'study',
)
const visible = computed(() => !isMobile.value && store.miniVisible && !onStudyPage.value)
const clock = computed(() => {
  const total = Math.floor(store.elapsed)
  const h = Math.floor(total / 3600)
  const m = Math.floor((total % 3600) / 60)
  const s = total % 60
  return h > 0
    ? `${h}:${String(m).padStart(2, '0')}:${String(s).padStart(2, '0')}`
    : `${String(m).padStart(2, '0')}:${String(s).padStart(2, '0')}`
})
function openStudy() {
  void router.push('/student/schedule?tab=plan&study=1')
}
</script>

<style scoped>
.mini-timer {
  position: fixed;
  right: 22px;
  bottom: 88px;
  z-index: 1600;
  display: flex;
  align-items: center;
  gap: 4px;
  padding: 6px;
  border-radius: 999px;
  background: #111318;
  color: #fff;
  box-shadow: 0 10px 30px rgba(17, 19, 24, .22);
}
.mini-main {
  display: flex;
  align-items: center;
  gap: 8px;
  border: 0;
  background: transparent;
  color: inherit;
  cursor: pointer;
  padding: 4px 6px;
  max-width: 280px;
}
.mini-dot { width: 7px; height: 7px; border-radius: 50%; background: #e8590c; flex: none; }
.mini-timer.is-running .mini-dot { animation: mini-pulse 1.4s ease-in-out infinite; }
.mini-time { font-size: 13px; font-weight: 700; font-variant-numeric: tabular-nums; }
.mini-task { font-size: 11px; color: rgba(255, 255, 255, .68); max-width: 150px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.mini-btn { border: 0; border-radius: 999px; background: rgba(255, 255, 255, .14); color: #fff; font-size: 11px; padding: 6px 10px; cursor: pointer; }
.mini-btn:hover { background: rgba(255, 255, 255, .22); }
@keyframes mini-pulse {
  0%, 100% { opacity: 1; transform: scale(1); }
  50% { opacity: .45; transform: scale(.8); }
}
</style>
