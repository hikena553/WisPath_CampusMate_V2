/**
 * 交流社区封面 / 原文链接的共用口径。
 *
 * 卡片（CampusHubPage 瀑布流）和详情页（PostDetailPage）必须用同一套规则：
 * 同一张封面图、同一段封面文字、同样的「原文链接」抽取结果。
 * 任何一边单独改，都会出现「点进去图和外面不一样」。
 */
import type { CommunityPost } from '@/api/community'

export interface CommunitySourceLink {
  title: string
  url: string
}

/** 去标签 / 去裸链接 / 收拢空行，用于封面文字与正文预览 */
export function communityPreviewText(text: string) {
  return (text || '')
    // 只删到行尾：被截断的 <img src="… 没有闭合 >，跨行匹配会吞掉后面几段正文
    .replace(/<[a-zA-Z/!][^>\n]*>?/g, ' ')
    .replace(/https?:\/\/\S+/gi, '')
    .replace(/原文链接[：:]\s*/g, '')
    .replace(/[ \t]+/g, ' ')
    .replace(/\n{3,}/g, '\n\n')
    .trim()
}

/**
 * 不适合当封面的图：社交平台自动生成的宽幅分享卡（GitHub OG 卡等）。
 * 这类图裁进 4:5 封面只会剩半截字，宁可退回文字封面。
 */
const BAD_COMMUNITY_IMAGE_RE =
  /(opengraph\.githubassets|social[-_]?preview|social[-_]?card|githubassets\.com|githubusercontent\.com|github\.com\/[^/]+\/[^/]+\/raw\/)/i

export function isUsableCommunityImage(url: string) {
  return !!url && !BAD_COMMUNITY_IMAGE_RE.test(url)
}

/** 封面图：服务端算好的 cover_image 优先，保证列表与详情同源 */
export function communityCoverImage(p: CommunityPost) {
  // 注意 null 是有效值：服务端明确判定「这张帖子用文字封面」；
  // 若在这里回退去正文里找图，会被列表接口 120 字的截断影响，详情又会找到别的图。
  if (p.cover_image !== undefined) return p.cover_image || ''
  const uploaded = (p.images || []).find(isUsableCommunityImage)
  if (uploaded) return uploaded
  const m = /<img[^>]+src=["']([^"']+)["']/i.exec(p.content || '')
  const inline = m?.[1] || ''
  return isUsableCommunityImage(inline) ? inline : ''
}

/** 文字封面：自定义文案优先；否则只取正文第一段，并截到 56 字 */
export function communityCoverText(p: CommunityPost) {
  const custom = (p.cover_text || '').trim()
  if (custom) return custom
  const text = communityPreviewText(p.content)
  const first = text.split(/\n+/).map((s) => s.trim()).find(Boolean) || ''
  const base = first || p.title
  if (!base || /^来源[：:]/.test(base)) return p.title
  return base.length > 56 ? `${base.slice(0, 56)}…` : base
}

/** 文字封面配色：按分类+标题做稳定散列，避免同分类帖子全是同一个颜色 */
export function communityCoverTone(p: CommunityPost) {
  const s = `${p.category}|${p.title}`
  let h = 0
  for (let i = 0; i < s.length; i++) h = (h * 31 + s.charCodeAt(i)) >>> 0
  return h % 5
}

/**
 * 从正文里抽「原文链接」，规则与后端 community_summary.extract_source_links 对齐：
 * - 转发帖：`原文链接：https://…`
 * - 汇总帖：`1. 标题 / 来源：… / 原文：https://…`
 * 被截断、尾部带省略号的 URL 丢弃（点了也打不开）。
 */
export function extractCommunitySourceLinks(content: string, fallbackTitle = ''): CommunitySourceLink[] {
  const lines = (content || '').split(/\n+/)
  const links: CommunitySourceLink[] = []
  const seen = new Set<string>()
  let currentTitle = ''
  for (const raw of lines) {
    const line = raw.trim()
    if (!line) continue
    const numbered = /^\d+[.、]\s*(.+)$/.exec(line)
    if (numbered) {
      currentTitle = numbered[1].trim()
      continue
    }
    if (!/^(来源|原文链接|原文)[：:]/.test(line)) continue
    const urls = line.match(/https?:\/\/[^\s，。；;、）)\]】"'<>]+/g) || []
    for (let url of urls) {
      url = url.replace(/[.,;:!?)\]}>，。；：！？）】]+$/, '')
      if (url.includes('…') || url.length < 12 || seen.has(url)) continue
      seen.add(url)
      links.push({ title: currentTitle || fallbackTitle, url })
    }
  }
  return links.slice(0, 8)
}

/** 详情正文里去掉来源行 / 原文链接行 / 自动整理落款，链接统一交给底部「原文链接」区 */
export function stripCommunitySourceLines(text: string) {
  return text
    .split('\n')
    .filter((line) => {
      const s = line.trim()
      if (!s) return true
      if (/^(来源|原文链接|原文)[：:]/.test(s)) return false
      return !s.startsWith('—— 以上内容由')
    })
    .join('\n')
    .replace(/\n{3,}/g, '\n\n')
    .trim()
}