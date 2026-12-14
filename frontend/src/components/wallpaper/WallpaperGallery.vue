<template>
  <Teleport to="body">
    <Transition name="wp-fade">
      <div v-if="open" class="wp-overlay">
        <header class="wp-top">
          <div class="wp-brand">
            <span class="wp-logo">壁纸</span>
            <span class="wp-sub">校园风光 · 共 {{ filtered.length }} 张</span>
          </div>
          <div class="wp-tools">
            <div class="wp-type" @click.stop>
              <button
                type="button"
                class="wp-type-btn"
                aria-haspopup="menu"
                :aria-expanded="typeOpen"
                @click="typeOpen = !typeOpen"
              >
                {{ currentLabel }}
                <ChevronDown :size="14" :stroke-width="1.8" />
              </button>
              <Transition name="wp-pop">
                <div v-if="typeOpen" class="wp-type-menu" role="menu">
                  <button
                    v-for="f in filters"
                    :key="f.key"
                    type="button"
                    role="menuitem"
                    :class="{ 'is-active': filter === f.key }"
                    @click="pickFilter(f.key)"
                  >{{ f.label }}</button>
                </div>
              </Transition>
            </div>
            <button type="button" class="wp-close" aria-label="关闭壁纸" @click="close">
              <X :size="22" :stroke-width="1.8" />
            </button>
          </div>
        </header>

        <div class="wp-body">
          <div v-if="!filtered.length" class="wp-empty">
            <ImageIcon :size="30" :stroke-width="1.5" />
            <p>暂时没有壁纸</p>
            <span>校园图库更新后会出现在这里</span>
          </div>
          <div v-else class="wp-grid">
            <article
              v-for="item in filtered"
              :key="item.key"
              class="wp-card"
              role="button"
              tabindex="0"
              :title="`${item.title} · ${item.areaLabel}`"
              @click="preview = item"
              @keydown.enter.prevent="preview = item"
              @keydown.space.prevent="preview = item"
            >
              <img :src="item.url" :alt="item.title" loading="lazy" />
              <span class="wp-card-area">{{ item.areaLabel }}</span>
              <button
                type="button"
                class="wp-card-download"
                aria-label="下载壁纸"
                @click.stop="download(item)"
              >
                <Download :size="15" :stroke-width="1.8" />
              </button>
              <div class="wp-card-meta">
                <b>{{ item.title }}</b>
                <span>静态壁纸 · 点击预览</span>
              </div>
            </article>
          </div>
        </div>

        <Transition name="wp-fade">
          <div v-if="preview" class="wp-preview" @click.self="preview = null">
            <button type="button" class="wp-preview-close" aria-label="关闭预览" @click="preview = null">
              <X :size="22" :stroke-width="1.8" />
            </button>
            <button
              v-if="filtered.length > 1"
              type="button"
              class="wp-nav is-prev"
              aria-label="上一张"
              @click.stop="step(-1)"
            >
              <ChevronLeft :size="26" :stroke-width="1.6" />
            </button>
            <figure class="wp-preview-stage">
              <img :src="preview.url" :alt="preview.title" />
            </figure>
            <button
              v-if="filtered.length > 1"
              type="button"
              class="wp-nav is-next"
              aria-label="下一张"
              @click.stop="step(1)"
            >
              <ChevronRight :size="26" :stroke-width="1.6" />
            </button>
            <div class="wp-preview-bar">
              <div>
                <b>{{ preview.title }}</b>
                <span>{{ preview.areaLabel }} · 静态壁纸 · {{ previewIndex + 1 }}/{{ filtered.length }}</span>
              </div>
              <button type="button" class="wp-download" @click="download(preview)">
                <Download :size="16" :stroke-width="1.8" />下载原图
              </button>
            </div>
          </div>
        </Transition>
      </div>
    </Transition>
  </Teleport>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { ChevronDown, ChevronLeft, ChevronRight, Download, Image as ImageIcon, X } from 'lucide-vue-next'
import { CAMPUS_GALLERY } from '@/utils/campusGallery'
import { useWallpaperGallery } from '@/composables/useWallpaperGallery'

interface WallpaperItem {
  key: string
  title: string
  url: string
  area: 'anzhou' | 'youxian' | 'other'
  areaLabel: string
}

type FilterKey = 'all' | 'anzhou' | 'youxian'

const { open, close } = useWallpaperGallery()
/** 直接用本地真实校园图库，避免后端 sceneries 里失效的占位路径 */
const items = ref<WallpaperItem[]>(
  CAMPUS_GALLERY.map((photo) => ({
    key: `c-${photo.image_url}`,
    title: photo.title,
    url: photo.image_url,
    ...normalizeArea(photo.campus),
  })),
)
const filter = ref<FilterKey>('all')
const preview = ref<WallpaperItem | null>(null)
const typeOpen = ref(false)

const filters: { key: FilterKey; label: string }[] = [
  { key: 'all', label: '全部类型' },
  { key: 'anzhou', label: '安州校区' },
  { key: 'youxian', label: '游仙校区' },
]

const currentLabel = computed(() => filters.find((f) => f.key === filter.value)?.label || '全部类型')
const filtered = computed(() =>
  filter.value === 'all' ? items.value : items.value.filter((i) => i.area === filter.value),
)
const previewIndex = computed(() => {
  if (!preview.value) return 0
  return filtered.value.findIndex((i) => i.key === preview.value!.key)
})

function normalizeArea(raw: string): { area: WallpaperItem['area']; areaLabel: string } {
  if (raw.includes('安州') || raw === 'anzhou') return { area: 'anzhou', areaLabel: '安州校区' }
  if (raw.includes('游仙') || raw === 'youxian') return { area: 'youxian', areaLabel: '游仙校区' }
  return { area: 'other', areaLabel: '校园' }
}

function pickFilter(key: FilterKey) {
  filter.value = key
  typeOpen.value = false
  preview.value = null
}

function step(dir: number) {
  const list = filtered.value
  if (list.length < 2 || !preview.value) return
  const index = list.findIndex((i) => i.key === preview.value!.key)
  const next = (index + dir + list.length) % list.length
  preview.value = list[next]
}

/** 本地图库都是同源静态图，用 a[download] 直接落盘；外部图保留新窗口兜底 */
function download(item: WallpaperItem) {
  if (!item.url.startsWith('/')) {
    window.open(item.url, '_blank', 'noopener,noreferrer')
    return
  }
  const ext = item.url.split('.').pop()?.split('?')[0] || 'jpg'
  const link = document.createElement('a')
  link.href = item.url
  link.download = `${item.title}.${ext}`
  document.body.appendChild(link)
  link.click()
  link.remove()
}

function onDocumentClick() {
  typeOpen.value = false
}

watch(typeOpen, (visible) => {
  if (visible) document.addEventListener('click', onDocumentClick)
  else document.removeEventListener('click', onDocumentClick)
})

function onKeydown(e: KeyboardEvent) {
  if (!open.value) return
  if (e.key === 'Escape') {
    if (preview.value) preview.value = null
    else close()
    return
  }
  if (!preview.value) return
  if (e.key === 'ArrowLeft') step(-1)
  if (e.key === 'ArrowRight') step(1)
}

onMounted(() => window.addEventListener('keydown', onKeydown))
onUnmounted(() => {
  window.removeEventListener('keydown', onKeydown)
  document.removeEventListener('click', onDocumentClick)
})

watch(open, () => {
  typeOpen.value = false
  preview.value = null
})
</script>

<style scoped>
.wp-overlay {
  position: fixed;
  inset: 0;
  z-index: 3000;
  display: flex;
  flex-direction: column;
  background: #0b0b0d;
  color: #fff;
  overflow-y: auto;
  scrollbar-width: thin;
  scrollbar-color: #333 transparent;
}
.wp-top {
  position: sticky;
  top: 0;
  z-index: 3;
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: space-between;
  height: 68px;
  padding: 0 clamp(20px, 4vw, 56px);
  background: rgba(11, 11, 13, .86);
  border-bottom: 1px solid rgba(255, 255, 255, .08);
  backdrop-filter: blur(14px);
}
.wp-brand { display: flex; align-items: baseline; gap: 10px; }
.wp-logo {
  padding: 3px 10px;
  border-radius: 8px;
  background: #fe2c55;
  color: #fff;
  font-size: 15px;
  font-weight: 800;
  letter-spacing: .5px;
}
.wp-sub { color: rgba(255, 255, 255, .58); font-size: 12px; }
.wp-tools { display: flex; align-items: center; gap: 12px; }

/* 类型筛选：抖音式「全部类型」下拉 */
.wp-type { position: relative; }
.wp-type-btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 34px;
  padding: 0 14px;
  border: 1px solid rgba(255, 255, 255, .16);
  border-radius: 999px;
  background: transparent;
  color: rgba(255, 255, 255, .78);
  font-family: inherit;
  font-size: 13px;
  cursor: pointer;
  transition: border-color .16s ease, color .16s ease;
}
.wp-type-btn:hover { border-color: rgba(255, 255, 255, .34); color: #fff; }
.wp-type-menu {
  position: absolute;
  top: calc(100% + 8px);
  right: 0;
  min-width: 132px;
  padding: 5px;
  border: 1px solid rgba(255, 255, 255, .08);
  border-radius: 12px;
  background: #18181d;
  box-shadow: 0 16px 40px rgba(0, 0, 0, .45);
}
.wp-type-menu button {
  display: block;
  width: 100%;
  padding: 9px 10px;
  border: 0;
  border-radius: 8px;
  background: none;
  color: rgba(255, 255, 255, .72);
  font-family: inherit;
  font-size: 13px;
  text-align: left;
  cursor: pointer;
}
.wp-type-menu button:hover { background: rgba(255, 255, 255, .08); color: #fff; }
.wp-type-menu button.is-active { background: #fe2c55; color: #fff; font-weight: 600; }
.wp-close {
  width: 38px;
  height: 38px;
  display: grid;
  place-items: center;
  border: 0;
  border-radius: 50%;
  background: rgba(255, 255, 255, .08);
  color: #fff;
  cursor: pointer;
}
.wp-close:hover { background: rgba(255, 255, 255, .16); }

.wp-body { width: 100%; max-width: 1440px; margin: 0 auto; padding: 24px clamp(16px, 3vw, 40px) 64px; }
/* 9:16 竖版卡片流，和抖音壁纸合集同构图 */
.wp-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(210px, 1fr));
  gap: 16px;
}
.wp-card {
  position: relative;
  aspect-ratio: 9 / 16;
  border-radius: 14px;
  overflow: hidden;
  background: #17171b;
  cursor: zoom-in;
}
.wp-card img {
  display: block;
  width: 100%;
  height: 100%;
  object-fit: cover;
  transition: transform 1.4s cubic-bezier(.22, .61, .36, 1);
}
/* 静态图用缓慢推近模拟「动态壁纸」预览 */
.wp-card:hover img { transform: scale(1.06); }
.wp-card-area {
  position: absolute;
  top: 10px;
  left: 10px;
  padding: 2px 8px;
  border-radius: 999px;
  background: rgba(0, 0, 0, .45);
  color: rgba(255, 255, 255, .9);
  font-size: 10.5px;
  font-weight: 500;
  backdrop-filter: blur(4px);
}
.wp-card-download {
  position: absolute;
  top: 10px;
  right: 10px;
  width: 30px;
  height: 30px;
  display: grid;
  place-items: center;
  border: 0;
  border-radius: 50%;
  background: rgba(0, 0, 0, .48);
  color: #fff;
  opacity: 0;
  cursor: pointer;
  backdrop-filter: blur(4px);
  transition: opacity .2s ease, background .2s ease;
}
.wp-card:hover .wp-card-download { opacity: 1; }
.wp-card-download:hover { background: #fe2c55; }
.wp-card-meta {
  position: absolute;
  left: 0;
  right: 0;
  bottom: 0;
  padding: 34px 12px 12px;
  background: linear-gradient(transparent, rgba(0, 0, 0, .76));
  opacity: 0;
  transform: translateY(4px);
  transition: opacity .2s ease, transform .2s ease;
}
.wp-card:hover .wp-card-meta { opacity: 1; transform: translateY(0); }
.wp-card-meta b {
  display: block;
  overflow: hidden;
  font-size: 12.5px;
  font-weight: 600;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.wp-card-meta span { color: rgba(255, 255, 255, .62); font-size: 10.5px; }

.wp-empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 6px;
  padding: 120px 20px;
  color: rgba(255, 255, 255, .45);
  font-size: 12.5px;
}
.wp-empty p { margin: 4px 0 0; color: rgba(255, 255, 255, .8); font-size: 15px; }

.wp-preview {
  position: fixed;
  inset: 0;
  z-index: 3010;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 14px;
  padding: 56px 88px 20px;
  background: rgba(0, 0, 0, .93);
}
.wp-preview-stage {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 100%;
  min-height: 0;
  margin: 0;
}
.wp-preview-stage img {
  max-width: min(84vw, 1100px);
  max-height: calc(100vh - 180px);
  object-fit: contain;
  border-radius: 10px;
}
.wp-preview-close {
  position: absolute;
  top: 18px;
  right: 22px;
  width: 38px;
  height: 38px;
  display: grid;
  place-items: center;
  border: 0;
  border-radius: 50%;
  background: rgba(255, 255, 255, .1);
  color: #fff;
  cursor: pointer;
  z-index: 2;
}
.wp-preview-close:hover { background: rgba(255, 255, 255, .18); }
.wp-nav {
  position: absolute;
  top: 50%;
  width: 46px;
  height: 46px;
  display: grid;
  place-items: center;
  border: 0;
  border-radius: 50%;
  background: rgba(255, 255, 255, .1);
  color: #fff;
  cursor: pointer;
  transform: translateY(-50%);
  transition: background .16s ease;
  z-index: 2;
}
.wp-nav:hover { background: rgba(255, 255, 255, .2); }
.wp-nav.is-prev { left: 24px; }
.wp-nav.is-next { right: 24px; }
.wp-preview-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 24px;
  width: min(84vw, 1100px);
}
.wp-preview-bar b { display: block; font-size: 15px; }
.wp-preview-bar span { color: rgba(255, 255, 255, .55); font-size: 12px; }
.wp-download {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 38px;
  padding: 0 18px;
  border: 0;
  border-radius: 999px;
  background: #fe2c55;
  color: #fff;
  font-family: inherit;
  font-size: 13px;
  font-weight: 600;
  cursor: pointer;
}
.wp-download:hover { background: #e6244b; }

.wp-fade-enter-active, .wp-fade-leave-active { transition: opacity .18s ease; }
.wp-fade-enter-from, .wp-fade-leave-to { opacity: 0; }
.wp-pop-enter-active, .wp-pop-leave-active { transition: opacity .14s ease, transform .14s ease; }
.wp-pop-enter-from, .wp-pop-leave-to { opacity: 0; transform: translateY(-4px); }

@media (max-width: 767px) {
  .wp-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 10px; }
  .wp-top { height: 58px; }
  .wp-preview { padding: 50px 12px 16px; }
  .wp-preview-bar { width: 92vw; }
  .wp-nav { width: 38px; height: 38px; }
  .wp-nav.is-prev { left: 8px; }
  .wp-nav.is-next { right: 8px; }
}
</style>
