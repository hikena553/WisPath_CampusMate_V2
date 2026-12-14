<template>
  <div
    class="material-page"
    :class="{ 'is-web': !isMobile }"
    @touchstart.passive="pull.onStart"
    @touchmove="pull.onMove"
    @touchend="pull.onEnd"
    @touchcancel="pull.onCancel"
  >
    <!-- 网页端页头：与成长档案页同一套 StuPageHeader；移动端仍是返回头 -->
    <StuPageHeader
      v-if="!isMobile"
      title="材料档案"
      subtitle="证件、证明、成绩单与学籍材料统一归档，随时可查可下载"
    >
      <template #actions>
        <StuButton variant="primary" size="sm" @click="openUpload">上传材料</StuButton>
      </template>
    </StuPageHeader>
    <SubPageHeader v-else title="材料档案" fallback="/student">
      <template #right>
        <div class="add" @click="openUpload">
          <el-icon :size="18"><Plus /></el-icon>
        </div>
      </template>
    </SubPageHeader>
    <!-- 移动端下拉刷新：指示器放在吸顶头之后，头部保持不动 -->
    <PullRefreshIndicator v-if="isMobile" :indicator-style="pull.indicatorStyle" :active="pull.active" />

    <div v-if="loading" class="ps-overlay"><PageSkeleton variant="cards" :rows="4" :columns="2" /></div>
    <!-- 网页端：归档概览 -->
    <div v-if="!isMobile" class="mat-stats">
      <StuStat label="材料总数" :value="allMaterials.length" unit="份" hint="证件 / 证明 / 成绩单 / 学籍" tone="primary" />
      <StuStat label="已归档" :value="countByStatus('approved')" unit="份" hint="管理员已确认" tone="success" />
      <StuStat label="归档中" :value="countByStatus('pending')" unit="份" hint="等待审核" tone="warning" />
      <StuStat label="未通过" :value="countByStatus('rejected')" unit="份" hint="需重新提交" />
    </div>

    <!-- 分类筛选：移动端横向滚动，网页端是普通胶囊行 -->
    <div class="cat-row">
      <span class="cat-chip" :class="{ on: !filterCat }" @click="setCat('')">全部</span>
      <span v-for="c in categories" :key="c.value" class="cat-chip" :class="{ on: filterCat === c.value }" @click="setCat(c.value)">
        {{ c.label }}
      </span>
    </div>

    <!-- 列表 -->
    <div class="group">
      <div v-if="list.length" class="mat-list">
        <div v-for="m in list" :key="m.id" class="mat-card">
          <div class="mat-ico" :style="{ background: catColor(m.category) + '1f', color: catColor(m.category) }">{{ catEmoji(m.category) }}</div>
          <div class="mat-info">
            <div class="mat-title">{{ m.title }}
              <el-tag :type="m.status === 'approved' ? 'success' : m.status === 'rejected' ? 'danger' : 'warning'" size="small" effect="plain" style="margin-left:6px">
                {{ statusLabel(m.status) }}
              </el-tag>
            </div>
            <div class="mat-sub">
              {{ m.category_label }} · {{ m.file_name || '附件' }} ·
              {{ m.created_at ? m.created_at.slice(0, 10) : '' }}
            </div>
            <div v-if="m.status === 'rejected' && m.reject_reason" class="mat-reject">驳回原因：{{ m.reject_reason }}</div>
          </div>
          <div class="mat-actions">
            <el-button text size="small" @click="preview(m)">查看</el-button>
            <el-button text size="small" type="danger" @click="remove(m)">删除</el-button>
          </div>
        </div>
      </div>
      <StuEmpty
        v-else-if="!isMobile"
        title="还没有材料"
        description="录取通知书、成绩单、在读证明都可以归档到这里，项目与简历需要时随取随用。"
      >
        <template #action>
          <StuButton variant="soft" size="sm" @click="openUpload">上传第一份材料</StuButton>
        </template>
      </StuEmpty>
      <el-empty v-else description="还没有材料，点击右上角 + 上传归档" :image-size="90" />
    </div>

    <!-- 上传材料（4 字段小表单：移动端=底部动作面板 / 桌面端=弹窗） -->
    <ActionSheet v-model="uploadVisible" title="上传材料" width="480px">
      <el-form label-position="top">
        <el-form-item label="材料标题" required>
          <el-input v-model="form.title" placeholder="如：录取通知书、英语四级成绩单" maxlength="60" />
        </el-form-item>
        <el-form-item label="分类">
          <el-select v-model="form.category" style="width:100%">
            <el-option v-for="c in categories" :key="c.value" :label="c.label" :value="c.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="材料文件" required>
          <el-upload
            :auto-upload="false"
            :show-file-list="true"
            :limit="1"
            :on-change="handleFileChange"
            drag
            style="width:100%"
          >
            <div style="padding:14px 0;font-size:13px;color:#909399;">
              <el-icon :size="26"><UploadFilled /></el-icon>
              <div>点击选择文件（jpg / png / pdf / doc 等）</div>
            </div>
          </el-upload>
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="form.remark" type="textarea" :rows="2" placeholder="选填，材料说明" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="uploadVisible = false">取消</el-button>
        <el-button type="primary" :loading="uploading" @click="submit">上传归档</el-button>
      </template>
    </ActionSheet>
  </div>
</template>

<script setup lang="ts">
import { ref, computed, onMounted } from 'vue'
import SubPageHeader from '@/components/common/SubPageHeader.vue'
import { ElMessage } from 'element-plus'
// v6.1 弹窗减负：上传小表单走底部动作面板，删除确认用 actionConfirm
import ActionSheet from '@/components/common/ActionSheet.vue'
import { actionConfirm } from '@/composables/useActionSheet'
import { Plus, UploadFilled } from '@element-plus/icons-vue'
import StuPageHeader from '@/components/student/ui/StuPageHeader.vue'
import StuButton from '@/components/student/ui/StuButton.vue'
import StuStat from '@/components/student/ui/StuStat.vue'
import StuEmpty from '@/components/student/ui/StuEmpty.vue'
import { getMyMaterials, createMaterial, deleteMaterial } from '@/api/material'
import { useResponsive } from '@/composables/useResponsive'
import PageSkeleton from '@/components/student/ui/PageSkeleton.vue'
import { usePullRefresh } from '@/composables/usePullRefresh'
import PullRefreshIndicator from '@/components/common/PullRefreshIndicator.vue'
import type { Material } from '@/types'

const allMaterials = ref<Material[]>([])
const filterCat = ref('')
const uploadVisible = ref(false)
const uploading = ref(false)
const form = ref({ title: '', category: 'other', remark: '' })
let pendingFile: File | null = null

/** 切换分类只在前端过滤，不重复请求；统计始终基于全部材料 */
const list = computed(() =>
  filterCat.value ? allMaterials.value.filter((m) => m.category === filterCat.value) : allMaterials.value,
)

const categories = [
  { value: 'identity', label: '证件' },
  { value: 'statement', label: '证明' },
  { value: 'grade', label: '成绩单' },
  { value: 'register', label: '学籍' },
  { value: 'other', label: '其他' },
]
const statusLabel = (s: string) => ({ pending: '归档中', approved: '已归档', rejected: '未通过' }[s] || s)
const catColor = (c: string) => ({ identity: '#5b8def', statement: '#34b37a', grade: '#e6a23c', register: '#a78bfa', other: '#909399' }[c] || '#909399')
const catEmoji = (c: string) => ({ identity: '🪪', statement: '📄', grade: '📊', register: '🗂️', other: '📎' }[c] || '📎')
function countByStatus(s: string) {
  return allMaterials.value.filter((m) => m.status === s).length
}

const loading = ref(true)
async function load() {
  loading.value = true
  try { allMaterials.value = await getMyMaterials() } catch { allMaterials.value = [] }
  finally { loading.value = false }
}
function setCat(c: string) { filterCat.value = c }
function openUpload() {
  form.value = { title: '', category: 'other', remark: '' }
  pendingFile = null
  uploadVisible.value = true
}
function handleFileChange(file: any) {
  pendingFile = file.raw || file
}
async function submit() {
  if (!form.value.title.trim()) return ElMessage.warning('请填写材料标题')
  if (!pendingFile) return ElMessage.warning('请选择材料文件')
  uploading.value = true
  try {
    const fd = new FormData()
    fd.append('file', pendingFile)
    const up: any = await (await import('@/utils/request')).default.post('/upload', fd, {
      headers: { 'Content-Type': 'multipart/form-data' },
    })
    await createMaterial({
      title: form.value.title.trim(),
      category: form.value.category,
      file_url: up.url,
      file_name: up.filename || pendingFile.name,
      file_type: (pendingFile.name.split('.').pop() || '').toLowerCase(),
      remark: form.value.remark,
    })
    ElMessage.success('已上传，等待管理员归档')
    uploadVisible.value = false
    load()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '上传失败')
  } finally { uploading.value = false }
}
function preview(m: Material) {
  window.open(m.file_url, '_blank')
}
async function remove(m: Material) {
  if (!(await actionConfirm('确定删除这条材料吗？', '删除材料', { danger: true, confirmButtonText: '删除' }))) return
  try { await deleteMaterial(m.id); ElMessage.success('已删除'); load() } catch { ElMessage.error('删除失败') }
}
onMounted(load)

// 下拉刷新（移动端）：复用材料列表加载，失败静默
async function refreshAll() {
  await load()
}

const { isMobile } = useResponsive()
const pull = usePullRefresh(refreshAll, { enabled: () => isMobile.value })
</script>

<style scoped>
.material-page { position: relative; width: 100%; max-width: 480px; min-width: 0; margin: 0 auto; min-height: 100%; background: #f5f7fb; padding-bottom: 40px; }
html.dark .material-page { background: #14171c; }
/* 移动端：页面自身即滚动容器，下拉刷新才能接管顶部手势 */
@media (max-width: 767px) {
  .material-page { height: 100%; overflow-y: auto; overscroll-behavior-y: contain; padding-bottom: calc(40px + env(safe-area-inset-bottom, 0px)); }
}
.add { display: flex; align-items: center; justify-content: center; width: 32px; height: 32px; border-radius: 8px; background: #ecf5ff; color: #5b8def; cursor: pointer; }
.cat-row { display: flex; gap: 8px; overflow-x: auto; padding: 12px; background: #fff; }
.cat-chip { flex-shrink: 0; padding: 5px 14px; border-radius: 16px; font-size: 13px; background: #f1f3f8; color: #5a6478; cursor: pointer; }
.cat-chip.on { background: linear-gradient(135deg, #5b8def, #7c6cf0); color: #fff; font-weight: 600; }
.group { padding: 12px 12px 0; }
.mat-list { display: flex; flex-direction: column; gap: 10px; }
.mat-card { display: flex; align-items: center; gap: 12px; background: #fff; border-radius: 12px; padding: 12px 14px; box-shadow: 0 1px 5px rgba(0,0,0,.04); }
.mat-ico { width: 42px; height: 42px; border-radius: 10px; display: flex; align-items: center; justify-content: center; font-size: 20px; flex-shrink: 0; }
.mat-info { flex: 1; min-width: 0; }
.mat-title { font-size: 14px; font-weight: 600; color: #1a1a2e; display: flex; align-items: center; flex-wrap: wrap; }
.mat-sub { font-size: 12px; color: #909399; margin-top: 4px; }
.mat-reject { font-size: 12px; color: #f56c6c; margin-top: 4px; }
.mat-actions { display: flex; flex-direction: column; gap: 2px; flex-shrink: 0; }

/* ===== 网页端 =====
   页面自身是滚动容器（.main-area 是 overflow:hidden），内容轴与成长档案页对齐；
   清单从单列窄条改成两列卡片网格，顶部补归档概览。 */
@media (min-width: 768px) {
  .material-page {
    width: 100%;
    max-width: var(--stu-content-max, 1440px);
    height: 100%;
    margin: 0;
    padding: 24px var(--stu-gutter, 32px) 32px;
    box-sizing: border-box;
    overflow-y: auto;
    overscroll-behavior-y: contain;
    background: transparent;
  }
  .mat-stats { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 16px; margin-bottom: 18px; }

  .cat-row {
    gap: 8px;
    padding: 0;
    margin-bottom: 14px;
    background: transparent;
    overflow: visible;
  }
  .cat-chip {
    display: inline-flex;
    align-items: center;
    height: 32px;
    padding: 0 14px;
    border: 1px solid var(--stu-border, #e9ebee);
    border-radius: 999px;
    background: var(--stu-surface, #fff);
    color: var(--stu-ink-2, #374151);
    font-size: 12.5px;
    line-height: 1;
    transition: border-color .16s, background .16s, color .16s;
  }
  .cat-chip:hover { border-color: var(--stu-border-strong, #dfe3e8); }
  .cat-chip.on {
    border-color: var(--stu-ink, #111318);
    background: var(--stu-ink, #111318);
    color: #fff;
    font-weight: 600;
  }

  .group { padding: 0; }
  .mat-list {
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 12px;
  }
  .mat-card {
    gap: 14px;
    padding: 16px 18px;
    border: 1px solid #f0f1f3;
    border-radius: 14px;
    box-shadow: var(--stu-shadow-sm, 0 1px 2px rgba(17, 19, 24, .04));
    transition: box-shadow .18s var(--stu-ease, ease), transform .18s var(--stu-ease, ease);
  }
  .mat-card:hover {
    box-shadow: var(--stu-shadow-md, 0 8px 24px rgba(17, 19, 24, .06));
    transform: translateY(-1px);
  }
  .mat-ico { width: 44px; height: 44px; border-radius: 12px; font-size: 21px; }
  .mat-title { font-size: 14px; color: var(--stu-ink, #111318); }
  .mat-sub { font-size: 11.5px; color: var(--stu-muted, #6b7280); line-height: 1.5; }
  .mat-reject { font-size: 11.5px; color: var(--stu-danger, #dc2626); }
  .mat-actions { flex-direction: row; align-items: center; gap: 4px; }
  .mat-actions :deep(.el-button) { font-size: 12px; padding: 4px 6px; }

  /* 深色：卡片与筛选胶囊跟随主题 */
  html.dark .material-page { background: transparent; }
  html.dark .mat-card {
    background: var(--stu-surface, #1a1d23);
    border-color: var(--stu-border, #2a2f39);
  }
  html.dark .cat-chip {
    background: var(--stu-surface, #1a1d23);
    border-color: var(--stu-border, #2a2f39);
    color: var(--stu-ink-2, #c6ccd5);
  }
  html.dark .cat-chip.on {
    background: #4d6bfe;
    border-color: #4d6bfe;
    color: #fff;
  }
  html.dark .mat-title { color: var(--stu-ink, #e8eaee); }
}
</style>
