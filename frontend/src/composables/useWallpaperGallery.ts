import { ref } from 'vue'

/** 顶栏「壁纸」画廊的全局开关 */
const open = ref(false)

export function useWallpaperGallery() {
  return {
    open,
    show: () => { open.value = true },
    toggle: () => { open.value = !open.value },
    close: () => { open.value = false },
  }
}
