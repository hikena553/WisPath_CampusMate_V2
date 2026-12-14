import { ref } from 'vue'

/** 顶栏通知面板的全局开关：顶栏铃铛和左侧「通知」共用同一份状态 */
const open = ref(false)
/** 悬停打开的实例：指针离开铃铛/面板后延时收起；点击打开则保持常驻 */
const hoverDriven = ref(false)
let closeTimer: number | null = null

function clearCloseTimer() {
  if (closeTimer !== null) {
    window.clearTimeout(closeTimer)
    closeTimer = null
  }
}

export function useNotificationPanel() {
  /** 打开面板：hover = 抖音式鼠标移上即弹；click = 点开并常驻 */
  function show(source: 'hover' | 'click' = 'click') {
    clearCloseTimer()
    // 已经开着时不再改来源：常驻状态不会因为鼠标移回来就被改成悬停态
    if (!open.value) hoverDriven.value = source === 'hover'
    open.value = true
  }

  /** 把悬停打开的面板钉住（点击铃铛），之后移出鼠标也不收起 */
  function pin() {
    clearCloseTimer()
    if (open.value) hoverDriven.value = false
  }

  function close() {
    clearCloseTimer()
    open.value = false
    hoverDriven.value = false
  }

  function toggle() {
    if (open.value) close()
    else show('click')
  }

  /** 指针进入铃铛或面板：取消待收起 */
  function keep() {
    if (hoverDriven.value) clearCloseTimer()
  }

  /** 指针离开铃铛或面板：留出宽限期，够从铃铛挪进面板 */
  function leaveHover(delay = 180) {
    if (!open.value || !hoverDriven.value) return
    clearCloseTimer()
    closeTimer = window.setTimeout(() => {
      closeTimer = null
      if (hoverDriven.value) close()
    }, delay)
  }

  return { open, hoverDriven, show, pin, toggle, close, keep, leaveHover }
}
