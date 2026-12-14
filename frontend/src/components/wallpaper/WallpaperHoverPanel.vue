<template>
  <div class="wp-hover" role="dialog" aria-label="校园壁纸">
    <header class="wp-hover-head">
      <b>校园壁纸</b>
      <span>安州 · 游仙 · {{ total }} 张</span>
    </header>

    <div class="wp-hover-grid">
      <button
        v-for="item in displayed"
        :key="item.key"
        type="button"
        class="wp-hover-cell"
        :title="item.title"
        @click="emit('open')"
      >
        <img :src="item.url" :alt="item.title" loading="lazy" />
      </button>
    </div>

    <button type="button" class="wp-hover-all" @click="emit('open')">
      <ImageIcon :size="14" :stroke-width="1.8" />
      打开壁纸库
    </button>
  </div>
</template>

<script setup lang="ts">
import { Image as ImageIcon } from 'lucide-vue-next'
import { CAMPUS_GALLERY, type CampusGalleryPhoto } from '@/utils/campusGallery'

const emit = defineEmits<{ open: [] }>()

const total = CAMPUS_GALLERY.length
const youxian = CAMPUS_GALLERY.find((p) => p.campus === '游仙')
/** 3 张竖版预览：两个校区各取几张，首屏就能看到真实图库 */
const displayed = [CAMPUS_GALLERY[0], youxian, CAMPUS_GALLERY[1]]
  .filter((p): p is CampusGalleryPhoto => !!p)
  .map((p) => ({ key: p.image_url, title: p.title, url: p.image_url }))
</script>

<style scoped>
.wp-hover {
  width: 396px;
  padding: 14px;
  border: 1px solid rgba(255, 255, 255, .07);
  border-radius: 14px;
  background: #141519;
  box-shadow: 0 18px 48px rgba(17, 19, 24, .28);
  color: #fff;
}
.wp-hover-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  margin-bottom: 10px;
}
.wp-hover-head b { font-size: 13.5px; font-weight: 700; }
.wp-hover-head span { color: rgba(255, 255, 255, .48); font-size: 11px; }
.wp-hover-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
}
.wp-hover-cell {
  aspect-ratio: 9 / 16;
  padding: 0;
  border: 0;
  border-radius: 8px;
  background: #1d1d22;
  overflow: hidden;
  cursor: zoom-in;
}
.wp-hover-cell img {
  display: block;
  width: 100%;
  height: 100%;
  object-fit: cover;
  transition: transform 1.4s cubic-bezier(.22, .61, .36, 1);
}
.wp-hover-cell:hover img { transform: scale(1.06); }
.wp-hover-all {
  width: 100%;
  height: 34px;
  margin-top: 10px;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  border: 0;
  border-radius: 8px;
  background: rgba(255, 255, 255, .08);
  color: #fff;
  font-family: inherit;
  font-size: 12.5px;
  font-weight: 600;
  cursor: pointer;
  transition: background .16s ease;
}
.wp-hover-all:hover { background: rgba(255, 255, 255, .16); }
</style>
