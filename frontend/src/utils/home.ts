/** 移动视口断点（与 useResponsive 的 MOBILE_BREAKPOINT 768px 保持一致） */
const MOBILE_MAX_WIDTH = 767

/** 当前是否处于移动视口（<768px）。SSR / 无 matchMedia 环境按桌面处理。 */
export function isMobileViewport(): boolean {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return false
  return window.matchMedia(`(max-width: ${MOBILE_MAX_WIDTH}px)`).matches
}

/**
 * 登录 / 改密 / 兜底跳转后的落地首页路由。
 *
 * 网页端学生首页 = 新「今天」工作台（/student/today）；移动端仍沿用原 AI 对话首页（/student）。
 * admin / enterprise 角色各自回到角色首页，不做分流。
 *
 * @param role   当前用户角色（student / admin / enterprise）
 * @param mobile 是否处于移动视口；缺省由 isMobileViewport() 实时判定
 */
export function roleHomeRoute(role: string | null | undefined, mobile?: boolean): string {
  if (role === 'admin') return '/admin'
  if (role === 'enterprise') return '/enterprise'
  return (mobile ?? isMobileViewport()) ? '/student' : '/student/today'
}
