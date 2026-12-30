<template>
  <div
    class="emotion-page"
    @touchstart.passive="pull.onStart"
    @touchmove="pull.onMove"
    @touchend="pull.onEnd"
    @touchcancel="pull.onCancel"
  >
    <SubPageHeader title="情绪树洞" fallback="/student" />
    <!-- 网页端页头：与成长/今天页同一套 -->
    <StuPageHeader
      v-if="!isMobile"
      title="情绪树洞"
      subtitle="倾倒 → 粉碎 → 变成一件小事；情绪在这里被看见，也被回收"
    >
      <template #actions>
        <StuButton variant="soft" size="sm" @click="panelRef?.openHelp()">发起求助</StuButton>
      </template>
    </StuPageHeader>
    <!-- 移动端下拉刷新：指示器放在吸顶头之后，头部保持不动 -->
    <PullRefreshIndicator :indicator-style="pull.indicatorStyle" :active="pull.active" />
    <EmotionTrashPanel ref="panelRef" />
  </div>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import SubPageHeader from '@/components/common/SubPageHeader.vue'
import StuPageHeader from '@/components/student/ui/StuPageHeader.vue'
import StuButton from '@/components/student/ui/StuButton.vue'
import EmotionTrashPanel from '@/components/emotion/EmotionTrashPanel.vue'
import PullRefreshIndicator from '@/components/common/PullRefreshIndicator.vue'
import { useResponsive } from '@/composables/useResponsive'
import { usePullRefresh } from '@/composables/usePullRefresh'

const panelRef = ref<InstanceType<typeof EmotionTrashPanel>>()

const { isMobile } = useResponsive()
// 下拉刷新（移动端）：复用树洞数据加载，失败静默
const pull = usePullRefresh(async () => { await panelRef.value?.refresh() }, { enabled: () => isMobile.value })
</script>

<style scoped>
.emotion-page {
  height: 100%;
  overflow-y: auto;
  -webkit-overflow-scrolling: touch;
  /* 与「材料档案 / 我的申请」等移动端子页同一套浅灰底 */
  background: #f5f7fb;
  /* 下拉刷新接管顶部下拉手势，需屏蔽浏览器原生下拉刷新 */
  overscroll-behavior-y: contain;
}
@media (min-width: 768px) {
  .emotion-page {
    width: 100%;
    max-width: var(--stu-content-max, 1440px);
    margin: 0 auto;
    padding: 24px var(--stu-gutter, 32px) 32px;
    box-sizing: border-box;
    background: transparent;
  }
}

/* 移动端：整屏覆盖子页（与资讯搜索/详情子页同一形式）——
   滑入/滑出时连顶栏与底部导航一起盖住，返回走页面顶部的 SubPageHeader。
   z-index 1500：盖过顶栏(100)/底部导航(1000)，低于 Element Plus 弹层基准(2000+)。 */
@media (max-width: 767px) {
  .emotion-page {
    position: fixed;
    inset: 0;
    z-index: 1500;
  }
  html.dark .emotion-page { background: #14171c; }
  .emotion-page > .tui-appbar {
    position: sticky;
    top: 0;
    z-index: 5;
  }
  /* 整屏子页没有底部导航，末行要自己让出手势条 */
  .emotion-page { padding-bottom: env(safe-area-inset-bottom, 0px); }
}
</style>
