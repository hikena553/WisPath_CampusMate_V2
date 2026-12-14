import type { Directive } from 'vue'

/**
 * 苹果风指针特效：卡片随鼠标做低角度 3D 倾斜，光斑跟随（CSS 变量 --fx-x/--fx-y）。
 *
 * 只在「精确指针 + 可悬停」的鼠标设备启用，触屏与 prefers-reduced-motion 下直接早退；
 * hover 抬升、按压缩放由页面 CSS 完成，指令只负责 transform 与光斑坐标。
 */
export interface PointerFxOptions {
  /** 最大倾斜角度，默认 4°；传 0 等于关闭 */
  max?: number
  /** 是否显示跟随光斑，默认 true */
  glare?: boolean
  /** hover 抬升 px，默认 2 */
  lift?: number
  /** hover 缩放，默认 1.005 */
  scale?: number
}

type FxOptions = Required<PointerFxOptions>

interface FxState {
  raf: number
  x: number
  y: number
  opts: FxOptions
  hover: boolean
}

const states = new WeakMap<HTMLElement, FxState>()

function pointerFxAvailable() {
  if (typeof window === 'undefined' || !window.matchMedia) return false
  const hover = window.matchMedia('(hover: hover) and (pointer: fine)').matches
  const reduce = window.matchMedia('(prefers-reduced-motion: reduce)').matches
  return hover && !reduce
}

function normalize(binding: { value?: PointerFxOptions }): FxOptions {
  const v = binding.value ?? {}
  return {
    max: typeof v.max === 'number' ? v.max : 4,
    glare: v.glare !== false,
    lift: typeof v.lift === 'number' ? v.lift : 2,
    scale: typeof v.scale === 'number' ? v.scale : 1.005,
  }
}

export const fx: Directive<HTMLElement, PointerFxOptions> = {
  mounted(el, binding) {
    const opts = normalize(binding)
    if (!opts.max || !pointerFxAvailable()) return

    const state: FxState = { raf: 0, x: 0, y: 0, opts, hover: false }
    states.set(el, state)
    el.classList.add('fx-tilt')
    if (opts.glare) el.classList.add('fx-glare')

    const apply = () => {
      state.raf = 0
      if (!state.hover) return
      const rx = (-state.y * state.opts.max).toFixed(2)
      const ry = (state.x * state.opts.max).toFixed(2)
      el.style.transform =
        `perspective(900px) translateY(-${state.opts.lift}px) ` +
        `rotateX(${rx}deg) rotateY(${ry}deg) scale(${state.opts.scale})`
      el.style.setProperty('--fx-x', `${((state.x + 0.5) * 100).toFixed(1)}%`)
      el.style.setProperty('--fx-y', `${((state.y + 0.5) * 100).toFixed(1)}%`)
    }

    const onMove = (e: PointerEvent) => {
      if (e.pointerType && e.pointerType !== 'mouse') return
      const r = el.getBoundingClientRect()
      if (!r.width || !r.height) return
      state.x = Math.max(-0.5, Math.min(0.5, (e.clientX - r.left) / r.width - 0.5))
      state.y = Math.max(-0.5, Math.min(0.5, (e.clientY - r.top) / r.height - 0.5))
      if (!state.raf) state.raf = requestAnimationFrame(apply)
    }

    const onEnter = (e: PointerEvent) => {
      if (e.pointerType && e.pointerType !== 'mouse') return
      state.hover = true
      el.classList.add('is-fx-hover')
      el.style.willChange = 'transform'
      onMove(e)
    }

    const onLeave = () => {
      state.hover = false
      if (state.raf) cancelAnimationFrame(state.raf)
      state.raf = 0
      el.classList.remove('is-fx-hover')
      el.style.transform = ''
      el.style.willChange = ''
      el.style.removeProperty('--fx-x')
      el.style.removeProperty('--fx-y')
    }

    el.addEventListener('pointerenter', onEnter)
    el.addEventListener('pointermove', onMove)
    el.addEventListener('pointerleave', onLeave)
    ;(el as any).__fx = { onEnter, onMove, onLeave }
  },
  unmounted(el) {
    const handlers = (el as any).__fx
    if (handlers) {
      el.removeEventListener('pointerenter', handlers.onEnter)
      el.removeEventListener('pointermove', handlers.onMove)
      el.removeEventListener('pointerleave', handlers.onLeave)
      delete (el as any).__fx
    }
    const state = states.get(el)
    if (state?.raf) cancelAnimationFrame(state.raf)
    states.delete(el)
    el.classList.remove('fx-tilt', 'fx-glare', 'is-fx-hover')
    el.style.removeProperty('--fx-x')
    el.style.removeProperty('--fx-y')
  },
}

/** 兼容旧用法：CampusPage 的 v-tilt 直接复用新指令 */
export const tilt = fx
