<template>
  <section v-if="warnings.length" class="aw-card">
    <header class="aw-head">
      <div class="aw-head-main">
        <span class="aw-ico"><el-icon :size="17"><WarningFilled /></el-icon></span>
        <div class="aw-head-copy">
          <h3>学业预警 <em>{{ warnings.length }}</em></h3>
          <p>{{ severeCount ? `先处理 ${severeCount} 条严重预警，避免影响毕业学分` : '暂未发现严重风险，按提示逐条确认即可' }}</p>
        </div>
      </div>
      <button type="button" class="aw-link" @click="$emit('view-progress')">
        查看修读进度
        <el-icon :size="12"><ArrowRight /></el-icon>
      </button>
    </header>

    <div class="aw-meter">
      <div class="aw-meter-bar">
        <i v-if="severeCount" class="is-severe" :style="{ flexGrow: severeCount }"></i>
        <i v-if="moderateCount" class="is-moderate" :style="{ flexGrow: moderateCount }"></i>
        <i v-if="mildCount" class="is-mild" :style="{ flexGrow: mildCount }"></i>
      </div>
      <div class="aw-legend">
        <span class="aw-stat is-severe"><i></i>严重 <b>{{ severeCount }}</b></span>
        <span class="aw-stat is-moderate"><i></i>中度 <b>{{ moderateCount }}</b></span>
        <span class="aw-stat is-mild"><i></i>提示 <b>{{ mildCount }}</b></span>
        <span class="aw-legend-right">
          <template v-if="unackedCount">
            <span>已确认 {{ ackCount }}/{{ warnings.length }}</span>
            <button type="button" class="aw-ack-all" @click="$emit('ack-all')">全部知道了</button>
          </template>
          <span v-else class="aw-all-acked"><el-icon :size="12"><CircleCheckFilled /></el-icon>已全部确认</span>
        </span>
      </div>
    </div>

    <div class="aw-list">
      <article
        v-for="item in warnings.slice(0, 3)"
        :key="item.id"
        class="aw-row"
        :class="`is-${item.severity}`"
        role="button"
        tabindex="0"
        :title="item.detail"
        @click="$emit('view-details')"
        @keyup.enter="$emit('view-details')"
      >
        <span class="aw-badge">{{ item.severity_label }}</span>
        <div class="aw-main">
          <div class="aw-row-head">
            <b>{{ item.title }}</b>
            <span v-if="item.student_ack_at" class="aw-acked"><el-icon :size="11"><CircleCheckFilled /></el-icon>已确认</span>
            <small>{{ item.rule_label }} · {{ item.semester }}</small>
          </div>
          <p>{{ item.detail }}</p>
        </div>
        <el-icon class="aw-arrow" :size="13"><ArrowRight /></el-icon>
      </article>
    </div>

    <footer class="aw-foot">
      <span v-if="warnings.length > 3">还有 {{ warnings.length - 3 }} 条预警未展开</span>
      <span v-else>共 {{ warnings.length }} 条，均已在上方列出</span>
      <button type="button" @click="$emit('view-details')">
        查看成绩明细
        <el-icon :size="11"><ArrowRight /></el-icon>
      </button>
    </footer>
  </section>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { ArrowRight, CircleCheckFilled, WarningFilled } from '@element-plus/icons-vue'
import type { AcademicWarning } from '@/api/academicWarning'

const props = defineProps<{ warnings: AcademicWarning[] }>()
defineEmits<{
  (e: 'ack', warning: AcademicWarning): void
  (e: 'ack-all'): void
  (e: 'view-details'): void
  (e: 'view-progress'): void
}>()

const severeCount = computed(() => props.warnings.filter(w => w.severity === 'severe').length)
const moderateCount = computed(() => props.warnings.filter(w => w.severity === 'moderate').length)
const mildCount = computed(() => props.warnings.filter(w => w.severity === 'mild' || !['severe', 'moderate'].includes(w.severity)).length)
const ackCount = computed(() => props.warnings.filter(w => !!w.student_ack_at).length)
const unackedCount = computed(() => props.warnings.length - ackCount.value)
</script>

<style scoped>
.aw-card {
  padding: 17px 19px 12px;
  border: 1px solid #eef0f3;
  border-radius: 16px;
  background: #fff;
  box-shadow: 0 1px 2px rgba(17, 19, 24, .04);
}
.aw-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 14px; }
.aw-head-main { display: flex; align-items: center; gap: 11px; min-width: 0; }
.aw-ico {
  display: grid;
  flex: none;
  width: 34px;
  height: 34px;
  place-items: center;
  border-radius: 11px;
  background: linear-gradient(135deg, #fff4de, #ffe8bf);
  color: #b26a00;
}
.aw-head-copy h3 { display: flex; align-items: center; gap: 6px; margin: 0; color: #111318; font-size: 15.5px; font-weight: 700; letter-spacing: -.01em; }
.aw-head-copy h3 em { padding: 1px 7px; border-radius: 999px; background: #fff1d6; color: #b26a00; font-size: 10.5px; font-style: normal; font-weight: 700; }
.aw-head-copy p { margin: 3px 0 0; color: #8b939e; font-size: 11px; }
.aw-link {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  flex: none;
  margin-top: 5px;
  border: 0;
  background: transparent;
  padding: 0;
  color: #2563eb;
  font-size: 11.5px;
  cursor: pointer;
}
.aw-link:hover { text-decoration: underline; }

.aw-meter { margin: 14px 0 3px; }
.aw-meter-bar { display: flex; gap: 2px; height: 6px; overflow: hidden; border-radius: 999px; background: #f1f3f6; }
.aw-meter-bar i { display: block; min-width: 8px; border-radius: 999px; }
.aw-meter-bar i.is-severe { background: linear-gradient(90deg, #ef5350, #e5484d); }
.aw-meter-bar i.is-moderate { background: linear-gradient(90deg, #f6b73c, #f59e0b); }
.aw-meter-bar i.is-mild { background: #b6c0cc; }
.aw-legend { display: flex; align-items: center; gap: 13px; margin-top: 8px; }
.aw-stat { display: inline-flex; align-items: center; gap: 5px; color: #7b8494; font-size: 10.5px; }
.aw-stat i { width: 6px; height: 6px; border-radius: 50%; background: #94a3b8; }
.aw-stat b { color: #3f4752; font-size: 11px; font-variant-numeric: tabular-nums; }
.aw-stat.is-severe i { background: #e5484d; }
.aw-stat.is-severe b { color: #c43d42; }
.aw-stat.is-moderate i { background: #f59e0b; }
.aw-stat.is-moderate b { color: #b26a00; }
.aw-stat.is-mild i { background: #b6c0cc; }
.aw-legend-right { display: inline-flex; align-items: center; gap: 10px; margin-left: auto; color: #a0a7b1; font-size: 10.5px; }
.aw-ack-all { border: 0; background: transparent; padding: 0; color: #2563eb; font-size: 10.5px; cursor: pointer; }
.aw-ack-all:hover { text-decoration: underline; }
.aw-all-acked { display: inline-flex; align-items: center; gap: 3px; color: #16a34a; }

.aw-list { display: flex; flex-direction: column; margin-top: 4px; }
.aw-row {
  display: flex;
  align-items: flex-start;
  gap: 11px;
  padding: 11px 2px;
  border-bottom: 1px solid #f1f3f6;
  cursor: pointer;
  transition: background .15s;
}
.aw-row:last-child { border-bottom: 0; }
.aw-row:hover { background: #fafbfd; }
.aw-row:focus-visible { outline: 2px solid rgba(77, 107, 254, .35); outline-offset: -2px; border-radius: 8px; }
.aw-badge {
  flex: none;
  min-width: 38px;
  padding: 2px 7px;
  border-radius: 7px;
  background: #f3f5f8;
  color: #7b8494;
  font-size: 10px;
  font-weight: 650;
  text-align: center;
}
.aw-row.is-severe .aw-badge { background: #fff1f1; color: #c43d42; }
.aw-row.is-moderate .aw-badge { background: #fff7e8; color: #b26a00; }
.aw-main { flex: 1; min-width: 0; }
.aw-row-head { display: flex; align-items: center; gap: 8px; min-width: 0; }
.aw-row-head b { overflow: hidden; flex: 1; color: #111318; font-size: 12.5px; font-weight: 650; text-overflow: ellipsis; white-space: nowrap; }
.aw-row-head small { flex: none; color: #a0a7b1; font-size: 10px; }
.aw-acked { display: inline-flex; align-items: center; gap: 2px; flex: none; color: #16a34a; font-size: 10px; }
.aw-main p {
  overflow: hidden;
  margin: 3px 0 0;
  color: #5b6470;
  font-size: 11.5px;
  line-height: 1.5;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.aw-arrow { flex: none; margin-top: 3px; color: #c3c9d2; transition: transform .15s; }
.aw-row:hover .aw-arrow { transform: translateX(2px); color: #8b939e; }

.aw-foot { display: flex; align-items: center; justify-content: space-between; gap: 10px; margin-top: 3px; padding-top: 9px; border-top: 1px dashed #eef0f3; }
.aw-foot span { color: #9aa0a6; font-size: 10.5px; }
.aw-foot button { display: inline-flex; align-items: center; gap: 2px; flex: none; border: 0; background: transparent; padding: 0; color: #2563eb; font-size: 10.5px; cursor: pointer; }
.aw-foot button:hover { text-decoration: underline; }

html.dark .aw-card { background: var(--stu-surface, #1a1d23); border-color: var(--stu-border, #2a2f39); }
html.dark .aw-ico { background: linear-gradient(135deg, rgba(217, 119, 6, .22), rgba(217, 119, 6, .12)); color: #f3c77a; }
html.dark .aw-head-copy h3 { color: #e8eaee; }
html.dark .aw-head-copy h3 em { background: rgba(217, 119, 6, .18); color: #f3c77a; }
html.dark .aw-head-copy p { color: #9aa2ae; }
html.dark .aw-meter-bar { background: #262b34; }
html.dark .aw-stat { color: #9aa2ae; }
html.dark .aw-stat b { color: #d3d8df; }
html.dark .aw-stat.is-severe b { color: #ff9a9e; }
html.dark .aw-stat.is-moderate b { color: #f3c77a; }
html.dark .aw-legend-right { color: #7f8794; }
html.dark .aw-row { border-bottom-color: #262b34; }
html.dark .aw-row:hover { background: #20242c; }
html.dark .aw-badge { background: #2a2f39; color: #aeb6c2; }
html.dark .aw-row.is-severe .aw-badge { background: rgba(229, 72, 77, .16); color: #ff9a9e; }
html.dark .aw-row.is-moderate .aw-badge { background: rgba(245, 158, 11, .16); color: #f3c77a; }
html.dark .aw-row-head b { color: #e8eaee; }
html.dark .aw-row-head small { color: #7f8794; }
html.dark .aw-main p { color: #aeb6c2; }
html.dark .aw-foot { border-top-color: #2a2f39; }
html.dark .aw-foot span { color: #7f8794; }
html.dark .aw-link,
html.dark .aw-ack-all,
html.dark .aw-foot button { color: #8fa8ff; }

@media (max-width: 767px) {
  .aw-card { margin: 12px 12px 0; padding: 14px 14px 10px; border-radius: 14px; }
  .aw-head-copy h3 { font-size: 14px; }
  .aw-head-copy p { max-width: 210px; line-height: 1.45; }
  .aw-link { margin-top: 4px; font-size: 10.5px; }
  .aw-legend { flex-wrap: wrap; gap: 9px; }
  .aw-legend-right { width: 100%; margin-left: 0; justify-content: space-between; padding-top: 2px; }
  .aw-row { gap: 8px; }
  .aw-badge { min-width: 34px; padding: 2px 5px; }
  .aw-row-head { flex-wrap: wrap; gap: 4px; }
  .aw-row-head b { flex: 1 1 100%; white-space: normal; }
  .aw-row-head small { display: none; }
  .aw-main p { white-space: normal; display: -webkit-box; -webkit-box-orient: vertical; -webkit-line-clamp: 2; }
  .aw-arrow { display: none; }
}
</style>
