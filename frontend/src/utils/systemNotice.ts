/**
 * 「消息通知」会话的展示壳与时间格式。
 *
 * 通知内容一律来自后端 /api/notifications（审批、主动触达、求助回复、问卷等），
 * 这里只保留会话 key、路由和微信服务通知样式所需的结构类型，不再存放示例文案。
 */
export interface SystemNoticeField {
  label: string
  value: string
}

export interface SystemNoticeCard {
  id: number
  /** 通知来源：圆形图标里的一个字 + 底色（对应微信里那个小程序 logo） */
  app: { name: string; glyph: string; color: string }
  /** 卡片大标题，例如「期末考试安排通知」 */
  title: string
  /** 灰字标签 + 黑字值的若干行 */
  fields: SystemNoticeField[]
  created_at: string
}

/**
 * 「从消息通知点进来」的来处标记。
 *
 * 挂在目标页地址上（`?from=msg-notice`），业务页据此决定返回键往哪走：
 * 学业中心那类「一个页面装着一排子页」的页，返回键默认是回它自己的驾驶舱主页，
 * 从通知进来时那样退会把人丢进一个他压根没去过的页面。
 */
export const NOTICE_ORIGIN = 'msg-notice'

export const SYSTEM_NOTICE = {
  /** 会话 key：以 n- 开头，和私聊 s-<id>、群聊 g-<id> 区分开 */
  key: 'n-notice',
  name: '消息通知',
} as const

/** 「消息通知」会话的地址：消息页 onMounted 会读 chat 参数把会话重新打开 */
export const SYSTEM_NOTICE_ROUTE: { name: string; query: { chat: string } } = {
  name: 'student-messages',
  query: { chat: SYSTEM_NOTICE.key },
}

/**
 * 卡片顶部那行居中的时间：`11月2日 下午2:03`
 *
 * 微信里服务通知的时间永远是「日期 + 12 小时制」，不用「昨天 / 3 分钟前」——
 * 这类通知是对账凭据，用户往往要回头核对具体时刻。
 */
export function formatNoticeTime(iso: string): string {
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return ''
  const h = d.getHours()
  const period = h < 6 ? '凌晨' : h < 12 ? '上午' : h < 13 ? '中午' : h < 18 ? '下午' : '晚上'
  const hour12 = h % 12 || 12
  const min = String(d.getMinutes()).padStart(2, '0')
  return `${d.getMonth() + 1}月${d.getDate()}日 ${period}${hour12}:${min}`
}