export type UserRole = 'student' | 'teacher' | 'admin' | 'enterprise'

export interface UserInfo {
  id: number
  username: string
  name: string
  role: UserRole
  college?: string
  avatar?: string
  skills_json?: { skills: { name: string; context: string }[]; interests: string[] }
  tutor_id?: number | null
  gender?: string | null
  age?: number | null
  political_status?: string | null
  title?: string | null
  hometown?: string | null
  phone?: string | null
  qq?: string | null
  /** QQ 互联 OAuth 是否已授权绑定（真实 QQ 登录凭据） */
  qq_bound?: boolean
  qq_nickname?: string | null
  department?: string | null
  major_id?: number | null
  grade?: string | null
  education?: string | null
  class_name?: string | null
  is_active?: boolean
  last_active_at?: string | null
  password_changed?: boolean
  /** 个性签名：个人中心可编辑，他人点开个人主页时展示 */
  signature?: string | null
  /** 阶段三：所属学校（空 = 校外人员 / 企业） */
  school_id?: number | null
  school_name?: string | null
  /** 企业名称（企业账号） */
  company_name?: string | null
  /** 企业官网地址（管理员后台维护） */
  website_url?: string | null
  /** 身份标签：student / external / enterprise / admin / media */
  identity?: string
}

export interface LoginRequest {
  username: string
  password: string
}

export interface LoginResponse {
  access_token: string
  token_type: string
  user: UserInfo
  /** 已绑定手机号/QQ 时下发的本设备一键登录凭证 */
  quick_token?: string | null
  quick_channels?: string[]
}

export interface MessageCitation {
  id?: number
  source_type: 'qa' | 'document' | string
  source_id?: number | null
  title: string
  score?: number | null
  url?: string | null
}

export interface ChatMessage {
  id: string
  role: 'user' | 'assistant'
  content: string
  thinking?: string
  suggestions?: Suggestion[]
  citations?: MessageCitation[]
  leaveData?: LeaveRequestOut
  timestamp: string
}

export interface Suggestion {
  text: string
  link?: string
  action?: string
}

export interface LeaveRequestCreate {
  start_date: string
  end_date: string
  reason: string
  leave_type: string
}

export interface LeaveRequestOut {
  id: number
  student_id: number
  student_name: string
  start_date: string
  end_date: string
  reason: string
  leave_type: string
  status: string
  reject_reason: string | null
  /** 销假：审批通过后学生确认返校 */
  return_confirmed?: boolean
  return_confirmed_at?: string | null
  created_at: string
  /** 审批处理时间（通过 / 拒绝会刷新），台账按它倒序排 */
  updated_at?: string
}

export interface CrisisAlert {
  id: number
  student_id: number
  student_name: string
  summary: string
  level: string
  keywords_matched: string | null
  resolved: boolean
  created_at: string
  intervention_type?: string | null
  intervention_note?: string | null
  resolved_by?: number | null
  resolved_at?: string | null
  follow_up_date?: string | null
}

export interface GrowthRecord {
  id: number
  student_id: number
  type: 'honor' | 'competition' | 'practice' | 'paper' | 'achievement'
  title: string
  description: string | null
  date: string
  attachment_url?: string | null
  honor_level?: string | null
  organizer?: string | null
  competition_level?: string | null
  practice_type?: string | null
  practice_certificate?: string | null
  paper_type?: string | null
  paper_name?: string | null
  first_author?: string | null
  second_author?: string | null
  third_author?: string | null
  achievement_type?: string | null
  achievement_name?: string | null
}

export interface CampusScenery {
  id: number
  title: string
  image_url: string
  description: string
  location: string
  area: string
}

export interface Announcement {
  title: string
  date: string | null
  url: string | null
}

export interface ImpressionItem {
  source: string
  college_key: string | null
  title: string
  image_url: string | null
  url: string
  date: string | null
  fetched_at: string
}

export interface Course {
  id: number
  name: string
  teacher: string
  location: string
  day_of_week: number
  start_period: number
  end_period: number
  week_start: number
  week_end: number
  semester: string
  credit: number | null
  class_group_id: number
  /** 被单次调课挪走的教学周：这几周不上（补课是另一条记录） */
  skip_weeks?: number[]
  /** 由哪张调课申请补出来的单次补课 */
  source_change_id?: number | null
}

export interface College {
  id: number
  name: string
  code: string
  description: string | null
}

export interface Major {
  id: number
  college_id: number
  name: string
  code: string
  description: string | null
  college_name: string | null
}

export interface ClassGroup {
  id: number
  major_id: number
  name: string
  grade: number
  student_count: number | null
  major_name: string | null
  college_name: string | null
}

export interface Grade {
  id: number
  course_name: string
  score: number
  credit: number
  gpa: number
  semester: string
}

export interface Exam {
  id: number
  course_name: string
  exam_date: string
  start_time: string
  end_time: string
  location: string
}

export interface ServiceTicket {
  id: number
  type: string
  title: string
  content: string
  status: string
  created_at: string
  updated_at: string
  applicant_name: string
  applicant_no: string
  applicant_college: string
  form_data: Record<string, any> | null
  attachments: string[] | null
  review_comment: string | null
  approver_name: string | null
}

export interface Material {
  id: number
  student_id: number
  title: string
  category: string
  category_label: string
  file_url: string
  file_name: string
  file_type: string
  remark: string | null
  status: string
  reject_reason: string | null
  created_at: string
}

export interface LostFoundComment {
  id: number
  item_id: number
  user_id: number
  user_name: string | null
  content: string
  created_at: string
}

export interface LostFoundItem {
  id: number
  user_id: number
  user_name: string | null
  type: 'lost' | 'found'
  title: string
  description: string
  location: string
  contact: string
  image_url: string | null
  status: 'open' | 'claimed' | 'closed'
  created_at: string
  /** 留言数（列表接口直接返回；「最热」排序与行右侧计数都用它） */
  comment_count?: number
  comments?: LostFoundComment[] | null
}
