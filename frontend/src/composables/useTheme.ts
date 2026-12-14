import { ref } from 'vue'

export type ThemeMode = 'system' | 'light' | 'dark'

const STORAGE_KEY = 'mian-theme'
const saved = localStorage.getItem(STORAGE_KEY) as ThemeMode | null
const mode = ref<ThemeMode>(saved === 'light' || saved === 'dark' ? saved : 'system')
const isDark = ref(false)
const media = window.matchMedia('(prefers-color-scheme: dark)')

function computeDark() {
  return mode.value === 'dark' || (mode.value === 'system' && media.matches)
}

function applyTheme() {
  // 深色模式只服务桌面网页端；移动端有 ProfilePage 自己的主题设置，不能覆盖
  if (window.innerWidth < 768) {
    isDark.value = false
    document.documentElement.classList.remove('dark')
    document.documentElement.style.colorScheme = 'light'
    return
  }
  isDark.value = computeDark()
  document.documentElement.classList.toggle('dark', isDark.value)
  document.documentElement.style.colorScheme = isDark.value ? 'dark' : 'light'
}

function setMode(next: ThemeMode) {
  mode.value = next
  localStorage.setItem(STORAGE_KEY, next)
  applyTheme()
}

function toggle() {
  setMode(computeDark() ? 'light' : 'dark')
}

function setTheme(next: 'light' | 'dark') {
  setMode(next)
}

media.addEventListener('change', () => { if (mode.value === 'system') applyTheme() })
applyTheme()

export function useTheme() {
  return { mode, isDark, setMode, toggle, setTheme }
}
