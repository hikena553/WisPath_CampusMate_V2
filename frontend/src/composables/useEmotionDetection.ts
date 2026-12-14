import { ref, shallowRef } from 'vue'
// 使用 wasm-only 入口：只需 ort-wasm-simd-threaded.mjs/.wasm（约 14MB），
// 若用默认入口（all/jsep）浏览器会去取 ort-wasm-simd-threaded.jsep.*（约 28MB），
// 本地静态目录里没有该文件就会报 "no available backend found"，模型直接加载失败。
import * as ort from 'onnxruntime-web/wasm'
import { detectPrimaryFaceYolo, prewarmYoloDetector, type FaceBox } from './yoloFaceDetector'
import { detectPrimaryFaceYuNet, prewarmYuNetDetector } from './yunetFaceDetector'

/**
 * 人脸情绪检测组合式函数
 *
 * 架构（2026-12 接入 YuNet 后）：
 *   1) 人脸检测：优先 OpenCV YuNet 2023mar（MIT，0.23MB，320×320）→
 *      回退 YOLOv8n（自训练，许可风险，保留兼容）→ 再回退 face-api.js tinyFaceDetector。
 *   2) 表情分类：本项目自训练的 FaceExpressionNet（strong64 / improved）
 *      —— 通过 ONNX Runtime Web 在浏览器端本地推理。
 *
 * 表情模型 A/B（backend/ml/ab_emotion.py，RAF-DB 3068 张）：
 *   rafmix4 81.42% vs HSEmotion-B0 71.35%（RGB）/69.33%（BGR），
 *   因此默认仍用 rafmix4；HSEmotion 权重保留，可在报告中复现对比。
 */
export interface EmotionSnapshot {
  emotion: string
  label: string
  confidence: number
}

/** 类序必须与训练/导出时严格一致（backend/ml/architectures.py 的 CLASS_NAMES） */
export const EMOTION_CLASS_NAMES = [
  'angry',
  'disgusted',
  'fearful',
  'happy',
  'neutral',
  'sad',
  'surprised',
] as const

export const EMOTION_LABELS: Record<string, string> = {
  neutral: '平静',
  happy: '开心',
  sad: '难过',
  angry: '生气',
  fearful: '害怕',
  disgusted: '厌恶',
  surprised: '惊讶',
}

export const EMOTION_EMOJI: Record<string, string> = {
  neutral: '😐',
  happy: '😄',
  sad: '😢',
  angry: '😡',
  fearful: '😨',
  disgusted: '😖',
  surprised: '😲',
}

const MODELS_PATH = '/models'
/** 自训练表情模型（ONNX，输入 1×3×80×80，输出 7 类 logits，类序见 EMOTION_CLASS_NAMES）
 *  rafmix4 = FER2013(去噪) + RAF-DB 真实场景 联合训练，输入 80。
 *  真实链路（浏览器 + 伪摄像头 A/B）实测 0.8517，是当前最好的一版。
 *  注：FER+ 清洗标签版本（ferplus）在同一 A/B 中只有 0.646 —— 它把"害怕"从 4,097 张砍到
 *  1,042 张，稀有类先验被摧毁，在真实输入域上塌缩为"平静"，因此**不采用**（见报告第五轮）。
 */
const EMOTION_ONNX_URL = '/models/emotion_se80_rafmix4.onnx'
/** ONNX Runtime 的 wasm 运行时目录（离线本地加载，不依赖 CDN） */
const ORT_WASM_PATH = '/ort/'
const INPUT_SIZE = 80
/** 推理节流：表情只需秒级粒度，避免每帧都跑一遍占用 CPU。
 *  从 250ms 收紧到 160ms —— 检测/推理本身远快于这个间隔，收紧后
 *  单位时间内多拿几次判别，配合下面的"快攻"切换，变化响应更快。 */
const INFER_INTERVAL = 160

let modelsLoaded = false
let faceapiPromise: Promise<any> | null = null
let sessionPromise: Promise<ort.InferenceSession> | null = null
/** YOLOv8n 检测器是否就绪（YuNet 不可用时回退） */
let yoloReady = false
/** OpenCV YuNet 检测器是否就绪（优先使用） */
let yuNetReady = false

// face-api.js 的 ESM 构建（vite 优先取 module 字段）只有命名导出、没有 default 导出，
// 而 CJS 互操作场景下 .default 指向整个模块对象。这里同时兼容两种形态，
// 并缓存同一个 Promise 供加载与推理循环复用，避免重复初始化。
function loadFaceapi(): Promise<any> {
  if (!faceapiPromise) {
    faceapiPromise = import('face-api.js').then((m) => {
      const ns = (m as any).default ?? m
      if (!ns || !ns.tf) throw new Error('face-api.js 初始化失败：缺少 tf 命名空间')
      return ns
    })
  }
  return faceapiPromise
}

/** 加载自训练表情模型（ONNX Runtime Web）。 */
function loadEmotionSession(): Promise<ort.InferenceSession> {
  if (!sessionPromise) {
    sessionPromise = (async () => {
      // 单线程 + 本地 wasm 路径：无需 cross-origin isolation（SharedArrayBuffer）即可运行
      ort.env.wasm.wasmPaths = ORT_WASM_PATH
      ort.env.wasm.numThreads = 1
      ort.env.wasm.proxy = false
      ort.env.logLevel = 'error'
      return ort.InferenceSession.create(EMOTION_ONNX_URL, { executionProviders: ['wasm'] })
    })().catch((e) => {
      sessionPromise = null
      throw e
    })
  }
  return sessionPromise
}

async function loadModels(): Promise<boolean> {
  if (modelsLoaded) return true
  // 表情模型是硬依赖
  try {
    await loadEmotionSession()
  } catch (e) {
    console.warn('[emotion] 表情模型加载失败：', e)
    return false
  }
  // 人脸检测：优先 YuNet（MIT，体积小、许可干净）；失败回退 YOLOv8n；再回退 face-api.js
  yuNetReady = await prewarmYuNetDetector()
  if (yuNetReady) {
    modelsLoaded = true
    return true
  }
  yoloReady = await prewarmYoloDetector()
  if (yoloReady) {
    modelsLoaded = true
    return true
  }
  // 回退 face-api.js tinyFaceDetector
  try {
    const faceapi = await loadFaceapi()
    try {
      await faceapi.tf.setBackend('webgl')
    } catch {
      /* webgl 后端不可用时回退默认（cpu）后端 */
    }
    await faceapi.tf.ready()
    await faceapi.nets.tinyFaceDetector.loadFromUri(MODELS_PATH)
    modelsLoaded = true
    return true
  } catch (e) {
    console.warn('[emotion] 人脸检测模型加载失败：', e)
    return false
  }
}

/**
 * 情绪稳定器："快攻慢放"滞回滤波 + 相对优势判定。
 *
 * 演进过程（每一步都由离线实测驱动，脚本见 backend/ml/smoother_eval.py）：
 *   ① 早期：最近 5 次**原始标签**硬多数票 → 切一次要攒 3 票（0.86 秒），响应明显滞后；
 *   ② 上一版：按绝对置信度分档（≥0.75 一票即切 / ≥0.55 连续 2 次即切）→ 响应快了，
 *      但**细微表情变化**上反而变差："弱信号帧跟随率"只有 0.6316 —— 因为轻微变化时
 *      新标签的置信度常只有 0.4 左右，永远够不到 0.55/0.75 的门槛，界面就不动；
 *   ③ 本版：新增**相对优势**判定 —— 不再只看新标签的绝对置信度，而是比较
 *      p(新标签) − p(当前显示标签)，只要相对优势 ≥ 0.12 并连续 2 次即切换。
 *
 * 离线实测（同一模型、同一序列，21 段 × 8 帧）：
 *   策略                    切换滞后    稳定期准确率   标签翻转   弱信号跟随率
 *   完全不平滑              0.16 秒     0.6583         92         —
 *   ① 5 帧硬多数票          0.82 秒     0.8333         34         0.8947
 *   ② 绝对置信度分档        0.46 秒     0.7833         29         0.6316
 *   ③ 本版（相对优势）      0.34 秒     0.8083         34         0.8947
 * 即：微变化跟随率 0.6316 → 0.8947（+26.3 个百分点），同时响应最快、稳定期准确率也更高。
 */
const SMOOTH_WINDOW = 3
const INSTANT_SWITCH_CONF = 0.75
const FAST_SWITCH_CONF = 0.55
const FAST_SWITCH_STREAK = 2
const NORMAL_SWITCH_RATIO = 0.67
/** 相对优势阈值：新标签概率 − 当前显示标签概率 ≥ 该值且连续出现即切换（微变化专用） */
const MARGIN_SWITCH_ADVANTAGE = 0.12
const MARGIN_SWITCH_STREAK = 2

export interface SmoothState {
  label: string
  window: string[]
  streakLabel: string
  streak: number
  advLabel: string
  advCount: number
}

export function newSmoothState(): SmoothState {
  return { label: '', window: [], streakLabel: '', streak: 0, advLabel: '', advCount: 0 }
}

/** 纯函数实现：状态之外无副作用，便于离线复现与对比。入参为 7 类概率向量。 */
export function stabiliseEmotion(state: SmoothState, proba: ArrayLike<number>): string {
  let best = 0
  for (let i = 1; i < proba.length; i += 1) if (proba[i] > proba[best]) best = i
  const emotion = EMOTION_CLASS_NAMES[best]
  const confidence = proba[best]

  if (emotion === state.streakLabel) state.streak += 1
  else {
    state.streakLabel = emotion
    state.streak = 1
  }

  if (!state.label) {
    state.label = emotion
    return emotion
  }
  if (emotion === state.label) {
    state.advLabel = ''
    state.advCount = 0
    return state.label
  }

  // 0) 相对优势：弱信号也能切换（细微表情变化的关键路径）
  const curIdx = (EMOTION_CLASS_NAMES as readonly string[]).indexOf(state.label)
  if (curIdx >= 0 && confidence < INSTANT_SWITCH_CONF) {
    const advantage = proba[best] - proba[curIdx]
    if (advantage >= MARGIN_SWITCH_ADVANTAGE) {
      if (state.advLabel === emotion) state.advCount += 1
      else {
        state.advLabel = emotion
        state.advCount = 1
      }
      if (state.advCount >= MARGIN_SWITCH_STREAK) {
        state.label = emotion
        state.window = [emotion]
        state.streakLabel = emotion
        state.streak = 1
        state.advLabel = ''
        state.advCount = 0
        return emotion
      }
    } else {
      state.advLabel = ''
      state.advCount = 0
    }
  }

  // 1) 一票即切：置信度足够高时不再等待
  if (confidence >= INSTANT_SWITCH_CONF) {
    state.label = emotion
    state.window = [emotion]
    return emotion
  }

  // 2) 中等置信度 + 连续出现
  if (confidence >= FAST_SWITCH_CONF && state.streak >= FAST_SWITCH_STREAK) {
    state.label = emotion
    state.window = [emotion]
    return emotion
  }

  // 3) 慢放：窗口内需达到多数比例
  state.window.push(emotion)
  if (state.window.length > SMOOTH_WINDOW) state.window.shift()
  const counts: Record<string, number> = {}
  for (const e of state.window) counts[e] = (counts[e] || 0) + 1
  const top = Object.entries(counts).sort((a, b) => b[1] - a[1])[0]
  if (top[1] / state.window.length >= NORMAL_SWITCH_RATIO) {
    state.label = top[0]
    state.window = [top[0]]
  }
  return state.label
}

export function useEmotionDetection() {
  const isSupported = ref(false)
  const isRunning = ref(false)
  const isReady = ref(false)
  const error = ref('')
  const current = shallowRef<EmotionSnapshot | null>(null)
  /** 实际生效的人脸检测后端：yunet | yolov8n | faceapi */
  const detectorBackend = ref('')
  /** 最新检测框（像素坐标，基于视频原始分辨率）——供演示/调试页把框画在画面上 */
  const faceBox = shallowRef<FaceBox | null>(null)
  /** 最新 7 类概率（顺序同 EMOTION_CLASS_NAMES）——供演示页展示"模型在犹豫什么" */
  const probs = shallowRef<Float32Array | null>(null)
  /** 运行统计：已处理帧数、检测耗时、表情推理耗时、处理帧率、未检出人脸次数 */
  const stats = ref({ frames: 0, detMs: 0, inferMs: 0, fps: 0, noFace: 0 })
  // 通话过程中的情绪时间线（供通话结束批量上报）
  const timeline = ref<EmotionSnapshot[]>([])

  let stream: MediaStream | null = null
  let videoEl: HTMLVideoElement | null = null
  let raf = 0
  let lastFire = 0
  let lastInfer = 0
  let cropCanvas: HTMLCanvasElement | null = null
  const FIRE_INTERVAL = 2000 // 每次表情变化至少间隔 2s 记录
  let onEmotion: ((s: EmotionSnapshot) => void) | null = null
  let trackHandle: (() => void) | null = null
  /** 情绪稳定器状态（"快攻慢放"滞回滤波） */
  const smoothState = newSmoothState()

  async function start(onChange?: (s: EmotionSnapshot) => void): Promise<boolean> {
    if (isRunning.value) return true
    onEmotion = onChange ?? null
    try {
      if (!navigator.mediaDevices?.getUserMedia) {
        error.value = '当前浏览器不支持摄像头'
        return false
      }
      stream = await navigator.mediaDevices.getUserMedia({
        video: { facingMode: 'user', width: 320, height: 240 },
        audio: false,
      })
      videoEl = document.createElement('video')
      videoEl.srcObject = stream
      videoEl.muted = true
      videoEl.playsInline = true
      await videoEl.play()

      if (!(await loadModels())) {
        error.value = '情绪模型加载失败'
        return false
      }
      detectorBackend.value = yuNetReady ? 'yunet' : yoloReady ? 'yolov8n' : 'faceapi'
      isReady.value = true
      isSupported.value = true
      isRunning.value = true
      runDetectionLoop()
      return true
    } catch (e) {
      error.value = e instanceof Error ? e.message : '摄像头启动失败'
      stop()
      return false
    }
  }

  /** 按检测框裁剪人脸并做方形补边，缩放到模型输入尺寸。 */
  function cropFace(
    video: HTMLVideoElement,
    box: { x: number; y: number; width: number; height: number },
  ): HTMLCanvasElement | null {
    const side = Math.max(box.width, box.height)
    if (!Number.isFinite(side) || side <= 0) return null
    const cx = box.x + box.width / 2
    const cy = box.y + box.height / 2
    const x0 = Math.max(0, Math.round(cx - side / 2))
    const y0 = Math.max(0, Math.round(cy - side / 2))
    const w = Math.min(Math.round(side), video.videoWidth - x0)
    const h = Math.min(Math.round(side), video.videoHeight - y0)
    if (w <= 0 || h <= 0) return null

    if (!cropCanvas) {
      cropCanvas = document.createElement('canvas')
      cropCanvas.width = INPUT_SIZE
      cropCanvas.height = INPUT_SIZE
    }
    const ctx = cropCanvas.getContext('2d')
    if (!ctx) return null
    ctx.imageSmoothingEnabled = true
    // 用 canvas 缩放天然完成 AREA/双线性重采样（与训练时的 resize 口径一致）
    ctx.drawImage(video, x0, y0, w, h, 0, 0, INPUT_SIZE, INPUT_SIZE)
    return cropCanvas
  }

  /**
   * 画布 -> 模型输入张量（同时生成水平翻转张量用于 TTA）。
   * 预处理与训练严格一致（backend/ml/dataset.py）：
   *   灰度化 -> x/255 -> (x-0.5)/0.5 -> 复制为 3 通道 -> CHW
   * TTA：原图与水平翻转图各前向一次并平均 logits，与训练侧评测口径一致。
   */
  function canvasToTensors(canvas: HTMLCanvasElement): { input: ort.Tensor; flip: ort.Tensor } | null {
    const ctx = canvas.getContext('2d')
    if (!ctx) return null
    const { data } = ctx.getImageData(0, 0, INPUT_SIZE, INPUT_SIZE)
    const area = INPUT_SIZE * INPUT_SIZE
    const out = new Float32Array(3 * area)
    const flip = new Float32Array(3 * area)
    for (let y = 0; y < INPUT_SIZE; y++) {
      for (let x = 0; x < INPUT_SIZE; x++) {
        const p = y * INPUT_SIZE + x
        const r = data[p * 4]
        const g = data[p * 4 + 1]
        const b = data[p * 4 + 2]
        const gray = (0.299 * r + 0.587 * g + 0.114 * b) / 255
        const v = (gray - 0.5) / 0.5
        out[p] = v
        out[area + p] = v
        out[2 * area + p] = v
        const fp = y * INPUT_SIZE + (INPUT_SIZE - 1 - x)
        flip[fp] = v
        flip[area + fp] = v
        flip[2 * area + fp] = v
      }
    }
    return {
      input: new ort.Tensor('float32', out, [1, 3, INPUT_SIZE, INPUT_SIZE]),
      flip: new ort.Tensor('float32', flip, [1, 3, INPUT_SIZE, INPUT_SIZE]),
    }
  }

  async function predict(
    canvas: HTMLCanvasElement,
  ): Promise<{ emotion: string; probs: Float32Array; best: number } | null> {
    const session = await loadEmotionSession()
    const tensors = canvasToTensors(canvas)
    if (!tensors) return null
    const n = EMOTION_CLASS_NAMES.length

    // TTA：原图与水平翻转图各前向一次，平均 logits
    const results = await Promise.all([
      session.run({ input: tensors.input }),
      session.run({ input: tensors.flip }),
    ])
    const la = results[0].logits?.data
    const lb = results[1].logits?.data
    if (!la || !lb || la.length !== n || lb.length !== n) return null
    const logits = new Float32Array(n)
    for (let i = 0; i < n; i++) logits[i] = 0.5 * ((la[i] as number) + (lb[i] as number))

    // softmax（数值稳定）
    let max = -Infinity
    for (let i = 0; i < n; i++) max = Math.max(max, logits[i])
    const probs = new Float32Array(n)
    let sum = 0
    for (let i = 0; i < n; i++) {
      const e = Math.exp(logits[i] - max)
      probs[i] = e
      sum += e
    }
    for (let i = 0; i < n; i++) probs[i] /= sum

    let best = 0
    for (let i = 1; i < n; i++) if (probs[i] > probs[best]) best = i
    return { emotion: EMOTION_CLASS_NAMES[best], probs, best }
  }

  /** 用当前生效的后端定位"主要目标人脸"：优先 YuNet，其次 YOLOv8n，最后 face-api。 */
  async function locateFace(video: HTMLVideoElement): Promise<FaceBox | null> {
    if (yuNetReady) {
      try {
        return await detectPrimaryFaceYuNet(video)
      } catch {
        return null // 单帧失败不影响后续帧
      }
    }
    if (yoloReady) {
      try {
        return await detectPrimaryFaceYolo(video)
      } catch {
        return null // 单帧失败不影响后续帧
      }
    }
    const faceapi = await loadFaceapi()
    if (!faceapi) return null
    const detections = await faceapi.detectAllFaces(
      video,
      new faceapi.TinyFaceDetectorOptions({ inputSize: 224 }),
    )
    if (!detections.length) return null
    const b = detections[0].box
    return { x: b.x, y: b.y, width: b.width, height: b.height, score: detections[0].score ?? 0 }
  }

  /**
   * 检测框时序平滑（EMA）。
   *
   * 为什么需要：检测器逐帧输出的框会有几像素抖动，而我们是用这个框去裁剪再缩放到 80×80 的。
   * 框一抖，裁剪窗口就位移，同一张脸在输入张量里会"抖"出肉眼级差异 —— 微小表情变化
   * （嘴角、眉梢的几个像素）就被这种裁剪噪声淹没，模型输出跟着来回小幅摆动，表现为"识别不到细变化"。
   * 对框做指数平滑后，裁剪窗口稳定，弱信号才能稳定累积到足以切换。
   * 目标大幅位移（换人、快速移动）时直接重置，避免"拖着旧位置"。
   */
  const BOX_EMA_ALPHA = 0.4
  const BOX_JUMP_RATIO = 0.5
  let boxEma: { x: number; y: number; width: number; height: number } | null = null

  function smoothBox<T extends { x: number; y: number; width: number; height: number }>(
    box: T | null,
  ): T | null {
    if (!box) {
      boxEma = null
      return null
    }
    if (!boxEma) {
      boxEma = { x: box.x, y: box.y, width: box.width, height: box.height }
      return box
    }
    const size = Math.max(boxEma.width, boxEma.height) || 1
    if (Math.abs(box.x - boxEma.x) + Math.abs(box.y - boxEma.y) > size * BOX_JUMP_RATIO) {
      boxEma = { x: box.x, y: box.y, width: box.width, height: box.height }
      return box
    }
    boxEma = {
      x: boxEma.x + (box.x - boxEma.x) * BOX_EMA_ALPHA,
      y: boxEma.y + (box.y - boxEma.y) * BOX_EMA_ALPHA,
      width: boxEma.width + (box.width - boxEma.width) * BOX_EMA_ALPHA,
      height: boxEma.height + (box.height - boxEma.height) * BOX_EMA_ALPHA,
    }
    return { ...box, ...boxEma }
  }

  function runDetectionLoop() {
    let frameCount = 0
    let noFaceCount = 0
    let emaFps = 0
    let lastLoopTs = 0
    const loop = async () => {
      if (!isRunning.value || !videoEl) return
      const now = Date.now()
      if (now - lastInfer >= INFER_INTERVAL) {
        lastInfer = now
        if (videoEl.readyState >= 2) {
          try {
            const tDet0 = performance.now()
            const box = smoothBox(await locateFace(videoEl))
            const detMs = performance.now() - tDet0
            faceBox.value = box
            let inferMs = 0
            if (box) {
              const canvas = cropFace(videoEl, box)
              const tInf0 = performance.now()
              const predicted = canvas ? await predict(canvas) : null
              inferMs = performance.now() - tInf0
              if (predicted) {
                const { probs: p, best } = predicted
                probs.value = p
                const smoothed = stabiliseEmotion(smoothState, p)
                const sIdx = EMOTION_CLASS_NAMES.indexOf(smoothed as (typeof EMOTION_CLASS_NAMES)[number])
                // 置信度取"平滑后标签"在本帧的概率，避免标签与置信度来自不同类别
                const confidence = sIdx >= 0 ? p[sIdx] : p[best]
                const snap: EmotionSnapshot = {
                  emotion: smoothed,
                  label: EMOTION_LABELS[smoothed] ?? smoothed,
                  confidence,
                }
                current.value = snap
                if (now - lastFire >= FIRE_INTERVAL) {
                  lastFire = now
                  timeline.value.push(snap)
                  onEmotion?.(snap)
                }
                frameCount++
              }
            } else {
              noFaceCount++
            }
            const ts = performance.now()
            const dt = lastLoopTs ? ts - lastLoopTs : 0
            lastLoopTs = ts
            if (dt > 0) emaFps = emaFps ? emaFps * 0.8 + (1000 / dt) * 0.2 : 1000 / dt
            stats.value = {
              frames: frameCount,
              detMs: Math.round(detMs),
              inferMs: Math.round(inferMs),
              fps: Math.round(emaFps * 10) / 10,
              noFace: noFaceCount,
            }
          } catch (e) {
            console.warn('[emotion] 推理失败：', e)
          }
        }
      }
      raf = requestAnimationFrame(loop)
    }
    raf = requestAnimationFrame(loop)
  }

  function getVideo(): HTMLVideoElement | null {
    return videoEl
  }

  function stop() {
    isRunning.value = false
    isReady.value = false
    current.value = null
    Object.assign(smoothState, newSmoothState())
    boxEma = null
    if (raf) cancelAnimationFrame(raf)
    raf = 0
    if (stream) {
      stream.getTracks().forEach((t) => t.stop())
      stream = null
    }
    if (videoEl) {
      videoEl.srcObject = null
      videoEl = null
    }
    trackHandle?.()
    trackHandle = null
  }

  function clearTimeline() {
    timeline.value = []
  }

  /** 预热模型（不开启摄像头）：提前加载 face-api / ONNX，缩短"接通后首帧表情"耗时 */
  function prewarm(): Promise<boolean> {
    return loadModels()
  }

  return { isSupported, isRunning, isReady, error, current, timeline, detectorBackend, faceBox, probs, stats,
           start, stop, getVideo, clearTimeline, prewarm }
}

/** 快速映射一个情绪标签为中文 */
export function emotionLabel(emotion: string): string {
  return EMOTION_LABELS[emotion] ?? emotion
}