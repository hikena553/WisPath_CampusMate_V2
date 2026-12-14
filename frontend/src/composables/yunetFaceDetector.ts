import * as ort from 'onnxruntime-web/wasm'
import type { FaceBox } from './yoloFaceDetector'

/**
 * OpenCV YuNet 人脸检测器（浏览器端 ONNX 推理，MIT 许可）。
 *
 * 为什么替换 YOLOv8n：
 *   - 现用 face_yolov8n.onnx 的 YOLOv8 权重来自 AGPL-3.0 系训练链路，毕设/商用有许可风险；
 *   - YuNet 2023mar 为 OpenCV Zoo 官方模型，MIT，约 0.23MB，320×320 输入，CPU wasm 足够快。
 *
 * 解码与 OpenCV FaceDetectorYN 对齐：
 *   输入 BGR 0-255，输出 cls/obj/bbox 三组特征图（8/16/32 三个步长）；
 *   score=sqrt(cls*obj)，cx=(col+bbox[0])*stride，w=exp(bbox[2])*stride。
 *   这里只取 bbox 与 score，关键点不参与情绪裁剪。
 */
export interface YuNetOptions {
  /** 输入边长，必须能被 32 整除 */
  size?: number
  scoreThreshold?: number
  iouThreshold?: number
  maxFaces?: number
}

const YUNET_ONNX_URL = '/models/face_detection_yunet_2023mar.onnx'
const ORT_WASM_PATH = '/ort/'
const DEFAULT_SIZE = 320
const DEFAULT_SCORE = 0.7
const DEFAULT_IOU = 0.3
const DEFAULT_MAX_FACES = 20

let yunetPromise: Promise<ort.InferenceSession> | null = null
let detCanvas: HTMLCanvasElement | null = null

function loadYuNet(): Promise<ort.InferenceSession> {
  if (!yunetPromise) {
    yunetPromise = (async () => {
      // 与 yoloFaceDetector 共用同一套本地 wasm 运行时配置
      ort.env.wasm.wasmPaths = ORT_WASM_PATH
      ort.env.wasm.numThreads = 1
      ort.env.wasm.proxy = false
      ort.env.logLevel = 'error'
      return ort.InferenceSession.create(YUNET_ONNX_URL, { executionProviders: ['wasm'] })
    })().catch((e) => {
      yunetPromise = null
      throw e
    })
  }
  return yunetPromise
}

/** 预热（仅加载模型，不做推理）。 */
export function prewarmYuNetDetector(): Promise<boolean> {
  return loadYuNet()
    .then(() => true)
    .catch(() => false)
}

function iou(a: FaceBox, b: FaceBox): number {
  const x0 = Math.max(a.x, b.x)
  const y0 = Math.max(a.y, b.y)
  const x1 = Math.min(a.x + a.width, b.x + b.width)
  const y1 = Math.min(a.y + a.height, b.y + b.height)
  const inter = Math.max(0, x1 - x0) * Math.max(0, y1 - y0)
  const union = a.width * a.height + b.width * b.height - inter
  return union > 0 ? inter / union : 0
}

function buildInput(video: HTMLVideoElement, size: number): ort.Tensor | null {
  const vw = video.videoWidth
  const vh = video.videoHeight
  if (!vw || !vh) return null
  if (!detCanvas) detCanvas = document.createElement('canvas')
  detCanvas.width = size
  detCanvas.height = size
  const ctx = detCanvas.getContext('2d')
  if (!ctx) return null
  ctx.imageSmoothingEnabled = true
  // 与 OpenCV FaceDetectorYN 的输入 resize 口径一致：直接缩放到 size×size
  ctx.drawImage(video, 0, 0, vw, vh, 0, 0, size, size)
  const { data } = ctx.getImageData(0, 0, size, size)
  const area = size * size
  const out = new Float32Array(3 * area)
  // OpenCV DNN blobFromImage 默认不 swapRB：输入是 BGR
  for (let p = 0; p < area; p++) {
    out[p] = data[p * 4 + 2] / 255
    out[area + p] = data[p * 4 + 1] / 255
    out[2 * area + p] = data[p * 4] / 255
  }
  return new ort.Tensor('float32', out, [1, 3, size, size])
}

function pickOutput(out: Record<string, ort.Tensor>, name: string): Float32Array | null {
  const tensor = out[name] ?? out[`${name}_output`]
  if (!tensor) return null
  const data = tensor.data as Float32Array
  return data?.length ? data : null
}

/** 检测一帧中的所有（经 NMS 后的）人脸，坐标已还原到视频像素坐标系。 */
export async function detectFacesYuNet(
  video: HTMLVideoElement,
  options: YuNetOptions = {},
): Promise<FaceBox[]> {
  const size = options.size ?? DEFAULT_SIZE
  const scoreThreshold = options.scoreThreshold ?? DEFAULT_SCORE
  const iouThreshold = options.iouThreshold ?? DEFAULT_IOU
  const maxFaces = options.maxFaces ?? DEFAULT_MAX_FACES

  const session = await loadYuNet()
  const input = buildInput(video, size)
  if (!input) return []
  const out = await session.run({ input })

  const vw = video.videoWidth
  const vh = video.videoHeight
  const sx = vw / size
  const sy = vh / size
  const boxes: FaceBox[] = []

  for (const stride of [8, 16, 32]) {
    const cls = pickOutput(out, `cls_${stride}`)
    const obj = pickOutput(out, `obj_${stride}`)
    const bbox = pickOutput(out, `bbox_${stride}`)
    if (!cls || !obj || !bbox) continue
    const cols = Math.floor(size / stride)
    const rows = Math.floor(size / stride)
    for (let r = 0; r < rows; r++) {
      for (let c = 0; c < cols; c++) {
        const idx = r * cols + c
        const clsScore = Math.min(1, Math.max(0, cls[idx]))
        const objScore = Math.min(1, Math.max(0, obj[idx]))
        const score = Math.sqrt(clsScore * objScore)
        if (score < scoreThreshold) continue
        const cx = (c + bbox[idx * 4]) * stride
        const cy = (r + bbox[idx * 4 + 1]) * stride
        const w = Math.exp(bbox[idx * 4 + 2]) * stride
        const h = Math.exp(bbox[idx * 4 + 3]) * stride
        const x0 = (cx - w / 2) * sx
        const y0 = (cy - h / 2) * sy
        const bw = w * sx
        const bh = h * sy
        if (!Number.isFinite(x0) || !Number.isFinite(y0) || bw <= 1 || bh <= 1) continue
        boxes.push({ x: x0, y: y0, width: bw, height: bh, score })
      }
    }
  }

  boxes.sort((a, b) => b.score - a.score)
  const keep: FaceBox[] = []
  for (const b of boxes) {
    if (keep.length >= maxFaces) break
    if (keep.every((k) => iou(k, b) <= iouThreshold)) keep.push(b)
  }
  return keep
}

/** 取"主要目标人脸"：面积占比 0.6 + 置信度 0.4，与 YOLO 选择策略一致。 */
export async function detectPrimaryFaceYuNet(
  video: HTMLVideoElement,
  options: YuNetOptions = {},
): Promise<FaceBox | null> {
  const faces = await detectFacesYuNet(video, options)
  if (faces.length === 0) return null
  const frameArea = video.videoWidth * video.videoHeight || 1
  let best = faces[0]
  let bestScore = -1
  for (const f of faces) {
    const s = ((f.width * f.height) / frameArea) * 0.6 + f.score * 0.4
    if (s > bestScore) {
      bestScore = s
      best = f
    }
  }
  return best
}