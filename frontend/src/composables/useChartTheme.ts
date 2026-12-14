import { computed } from 'vue'
import { useTheme } from '@/composables/useTheme'

/**
 * ECharts 主题令牌：跟随桌面深色模式。
 * 所有 option 计算属性里读取 dark.value，切换主题时 option 重建、图表自动重绘。
 */
export function useChartTheme() {
  const { isDark } = useTheme()
  const dark = computed(() => isDark.value)

  return computed(() => {
    const d = dark.value
    return {
      dark: d,
      text: d ? '#e8eaee' : '#14171a',
      muted: d ? '#9aa3ad' : '#6b737c',
      subtle: d ? '#8a9099' : '#5b6470',
      axisLine: d ? '#2a2f37' : '#e9ebee',
      splitLine: d ? '#23272f' : '#f2f3f5',
      surface: d ? '#1a1d23' : '#ffffff',
      nodeBorder: d ? '#1a1d23' : '#ffffff',
      tooltipBg: d ? 'rgba(26, 29, 35, .97)' : 'rgba(255, 255, 255, .97)',
      tooltipBorder: d ? '#343a44' : '#e9ebee',
      tooltipText: d ? '#e8eaee' : '#14171a',
      track: d ? '#2a2f37' : '#eef1f7',
      series: d ? ['#6f8aff', '#4cc79a', '#f0a35a', '#f08a8a'] : ['#1a4fd6', '#0f7a58', '#b45309', '#c2410c'],
    }
  })
}
