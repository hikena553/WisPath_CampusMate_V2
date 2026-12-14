<!-- 管理端「内容管理」：学习资源与外部资讯统一列表 + 资讯源/账号维护 -->
<template>
  <div class="content-admin-page">
    <header class="page-head">
      <div>
        <h1>内容管理</h1>
        <p>学习资源与外部资讯统一列表，可按类型筛选；资讯源与发布账号在第二个页签维护。</p>
      </div>
    </header>

    <el-tabs v-model="tab">
      <el-tab-pane label="内容列表" name="list" lazy>
        <ContentListPanel :initial-type="contentType" />
      </el-tab-pane>
      <el-tab-pane label="资讯源与账号" name="sources" lazy>
        <FeedSourcesPage embedded hide-items />
      </el-tab-pane>
    </el-tabs>
  </div>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import ContentListPanel from './ContentListPanel.vue'
import FeedSourcesPage from './FeedSourcesPage.vue'

type ContentFilter = 'all' | 'study' | 'feed'

const route = useRoute()
const CONTENT_FILTERS: ContentFilter[] = ['all', 'study', 'feed']

function tabFromQuery(v: unknown) {
  return v === 'sources' ? 'sources' : 'list'
}
function typeFromQuery(v: unknown): ContentFilter {
  return typeof v === 'string' && CONTENT_FILTERS.includes(v as ContentFilter)
    ? (v as ContentFilter)
    : 'all'
}

// 旧「学习资源 / 资讯管理」路由分别带 ?tab=list&type=study / ?tab=list&type=feed 重定向进来
const tab = ref(tabFromQuery(route.query.tab))
const contentType = computed(() => typeFromQuery(route.query.type))
watch(() => route.query.tab, (v) => { tab.value = tabFromQuery(v) })
</script>

<style scoped>
.content-admin-page { padding: 20px 24px; }
.page-head { margin-bottom: 4px; }
.page-head h1 { margin: 0 0 4px; font-size: 22px; color: #111318; }
.page-head p { margin: 0; color: #6b7280; font-size: 13px; }
</style>