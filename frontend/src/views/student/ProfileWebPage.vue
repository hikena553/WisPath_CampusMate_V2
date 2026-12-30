<template>
  <div class="stu-profile stu-page">
    <div v-if="loading" class="ps-overlay"><PageSkeleton variant="cards" :rows="2" :columns="2" /></div>
    <!-- 顶部资料：白底一张卡，信息用字重和留白分层，不用彩色标签 -->
    <section class="pf-hero">
      <div class="pf-hero-main">
        <el-avatar :size="80" :src="user?.avatar || ''" class="pf-avatar">{{ user?.name?.[0] }}</el-avatar>
        <div class="pf-copy">
          <div class="pf-name-row">
            <h1>{{ user?.name || '同学' }}</h1>
            <span class="pf-tag is-role">{{ roleLabel }}</span>
            <span v-if="badgeLevel" class="pf-tag">Lv.{{ badgeLevel }}</span>
          </div>
          <p class="pf-sign">{{ user?.signature || '写一句签名，让老师同学更了解你。' }}</p>
          <div class="pf-meta">
            <span>{{ user?.username }}</span>
            <span v-if="user?.college">{{ user.college }}</span>
            <span v-if="user?.class_name">{{ user.class_name }}</span>
          </div>
        </div>
      </div>
      <div class="pf-actions">
        <StuButton variant="ghost" size="sm" @click="go('/change-password')">账号安全</StuButton>
        <StuButton variant="primary" size="sm" @click="openEdit">编辑资料</StuButton>
      </div>
    </section>

    <!-- 数据条：白卡 + 发丝分隔，指标前放浅色图标块（飞书式指标卡） -->
    <section class="pf-stats">
      <div class="pf-stat">
        <span class="pf-stat-icon is-blue"><el-icon :size="17"><TrendCharts /></el-icon></span>
        <div class="pf-stat-body">
          <span class="pf-stat-label">成长值</span>
          <span class="pf-stat-value">{{ growth?.total_score ?? 0 }}</span>
          <span class="pf-stat-hint">综合成长评分</span>
        </div>
      </div>
      <div class="pf-stat">
        <span class="pf-stat-icon is-amber"><el-icon :size="17"><Medal /></el-icon></span>
        <div class="pf-stat-body">
          <span class="pf-stat-label">勋章</span>
          <span class="pf-stat-value">
            {{ badgeWall?.earned_count ?? 0 }}<small> / {{ badgeWall?.total_count ?? 0 }}</small>
          </span>
          <span class="pf-stat-hint">已点亮</span>
        </div>
      </div>
      <div class="pf-stat">
        <span class="pf-stat-icon is-green"><el-icon :size="17"><Collection /></el-icon></span>
        <div class="pf-stat-body">
          <span class="pf-stat-label">项目</span>
          <span class="pf-stat-value">{{ projectCount }}<small>个</small></span>
          <span class="pf-stat-hint">作品集项目</span>
        </div>
      </div>
      <div class="pf-stat">
        <span class="pf-stat-icon is-violet"><el-icon :size="17"><Document /></el-icon></span>
        <div class="pf-stat-body">
          <span class="pf-stat-label">简历</span>
          <span class="pf-stat-value">{{ resumes.length }}<small>份</small></span>
          <span class="pf-stat-hint">已生成简历</span>
        </div>
      </div>
    </section>

    <div class="pf-grid">
      <div class="pf-col">
        <StuCard>
          <StuSectionHeader title="基本信息" subtitle="账号与学籍信息">
            <template #actions>
              <button type="button" class="pf-link" @click="openEdit">编辑</button>
            </template>
          </StuSectionHeader>
          <dl class="pf-info">
            <div><dt>学号</dt><dd>{{ user?.username || '—' }}</dd></div>
            <div><dt>姓名</dt><dd>{{ user?.name || '—' }}</dd></div>
            <div><dt>学院</dt><dd>{{ user?.college || '—' }}</dd></div>
            <div><dt>专业</dt><dd>{{ user?.department || '—' }}</dd></div>
            <div><dt>年级</dt><dd>{{ user?.grade || '—' }}</dd></div>
            <div><dt>学历</dt><dd>{{ user?.education || '—' }}</dd></div>
            <div><dt>班级</dt><dd>{{ user?.class_name || '—' }}</dd></div>
            <div><dt>手机号</dt><dd>{{ maskedPhone }}</dd></div>
            <div><dt>QQ</dt><dd>{{ user?.qq || '未绑定' }}</dd></div>
          </dl>
        </StuCard>

        <StuCard>
          <StuSectionHeader title="成长速览" subtitle="五维能力与技能标签">
            <template #actions>
              <button type="button" class="pf-link" @click="go('/student/growth')">成长档案</button>
            </template>
          </StuSectionHeader>
          <div class="pf-radar">
            <div v-for="r in growth?.radar || []" :key="r.name" class="pf-radar-row">
              <div class="pf-radar-top"><span>{{ r.name }}</span><b>{{ Math.round(r.value) }}</b></div>
              <div class="pf-radar-track"><i :style="{ width: `${Math.min(100, Math.max(0, r.value))}%` }" /></div>
            </div>
          </div>
          <div class="pf-skills">
            <span v-for="s in (growth?.skills || []).slice(0, 8)" :key="s" class="pf-skill">{{ s }}</span>
            <span v-if="!(growth?.skills || []).length" class="pf-quiet">暂无技能标签</span>
          </div>
        </StuCard>
      </div>

      <aside class="pf-col">
        <!-- 勋章：与移动端共用 BadgeMedal，点开在弹窗里看完整勋章墙（BadgeWall） -->
        <StuCard>
          <StuSectionHeader
            title="勋章墙"
            :subtitle="`${badgeWall?.earned_count ?? 0} / ${badgeWall?.total_count ?? 0} 枚`"
          >
            <template #actions>
              <button type="button" class="pf-link" @click="badgeOpen = true">全部</button>
            </template>
          </StuSectionHeader>
          <div v-if="badgeWall?.earned?.length" class="pf-badges">
            <button
              v-for="b in badgeWall.earned.slice(0, 6)"
              :key="b.code"
              type="button"
              class="pf-badge"
              :title="b.name"
              @click="badgeOpen = true"
            >
              <BadgeMedal :icon="b.icon || '🏅'" :tier="b.tier" :size="44" />
              <span class="pf-badge-name">{{ b.name }}</span>
            </button>
          </div>
          <p v-else class="pf-empty">还没有勋章，完成学习任务即可点亮。</p>
        </StuCard>

        <StuCard>
          <StuSectionHeader title="我的简历" :subtitle="`${resumes.length} 份`">
            <template #actions>
              <button type="button" class="pf-link" @click="go('/student/portfolio')">作品集</button>
            </template>
          </StuSectionHeader>
          <div v-if="resumes.length" class="pf-resumes">
            <div v-for="r in resumes.slice(0, 4)" :key="r.id" class="pf-resume">
              <el-icon :size="15" class="pf-resume-icon"><Document /></el-icon>
              <span class="pf-resume-name">{{ r.filename }}</span>
              <span v-if="r.is_current" class="pf-resume-current">当前</span>
            </div>
          </div>
          <p v-else class="pf-empty">还没有简历，可在作品集里生成。</p>
        </StuCard>

        <StuCard>
          <StuSectionHeader title="快捷入口" subtitle="常用功能" />
          <div class="pf-quick">
            <button v-for="q in quickLinks" :key="q.path" type="button" class="pf-quick-item" @click="go(q.path)">
              <span class="pf-quick-icon"><el-icon :size="16"><component :is="q.icon" /></el-icon></span>
              <span>{{ q.label }}</span>
            </button>
          </div>
        </StuCard>

        <StuCard flat>
          <div class="pf-account">
            <button type="button" @click="toggleNotifications">通知</button>
            <button type="button" @click="go('/student/care')">我的关怀</button>
            <button type="button" @click="go('/student/feedback')">意见反馈</button>
            <button type="button" class="is-danger" @click="logout">退出登录</button>
          </div>
        </StuCard>
      </aside>
    </div>

    <!-- 完整勋章墙：网页端直接复用移动端组件，避免两套勋章外观 -->
    <el-dialog
      v-model="badgeOpen"
      class="pf-badge-dialog"
      title="我的勋章"
      width="760px"
      align-center
      append-to-body
      :z-index="1100"
    >
      <BadgeWall
        v-if="badgeWall"
        :earned="badgeWall.earned"
        :locked="badgeWall.locked"
        :level="badgeWall.level"
      />
    </el-dialog>

    <el-dialog v-model="editOpen" title="编辑资料" width="460px" align-center>
      <el-form label-width="76px">
        <el-form-item label="头像">
          <div class="pf-ava-edit">
            <div class="pf-ava-row">
              <el-avatar :size="64" :src="form.avatar || ''" class="pf-ava-preview" @click="triggerAvatarPick">
                {{ form.name?.[0] }}
              </el-avatar>
              <el-button size="small" :loading="avatarUploading" @click="triggerAvatarPick">更换头像</el-button>
            </div>
            <span class="pf-ava-hint">点击头像或按钮选择，JPG / PNG，5MB 以内</span>
          </div>
          <input ref="avatarInputRef" type="file" accept="image/*" style="display:none" @change="onAvatarPick" />
        </el-form-item>
        <el-form-item label="姓名">
          <el-input v-model="form.name" maxlength="30" />
        </el-form-item>
        <el-form-item label="个性签名">
          <el-input v-model="form.signature" maxlength="80" show-word-limit />
        </el-form-item>
        <el-form-item label="年级">
          <el-input v-model="form.grade" maxlength="20" placeholder="如 2024级" />
        </el-form-item>
        <el-form-item label="学历">
          <el-input v-model="form.education" maxlength="20" placeholder="本科 / 专科 / 研究生" />
        </el-form-item>
        <el-form-item label="手机号">
          <el-input v-model="form.phone" maxlength="20" />
        </el-form-item>
        <el-form-item label="QQ">
          <el-input v-model="form.qq" maxlength="20" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="editOpen = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { useNotificationPanel } from '@/composables/useNotificationPanel'
import { ElMessage } from 'element-plus'
import {
  Calendar,
  ChatDotRound,
  Collection,
  Document,
  FolderOpened,
  Medal,
  Service,
  Tickets,
  TrendCharts,
} from '@element-plus/icons-vue'
import StuCard from '@/components/student/ui/StuCard.vue'
import StuSectionHeader from '@/components/student/ui/StuSectionHeader.vue'
import StuButton from '@/components/student/ui/StuButton.vue'
import BadgeMedal from '@/components/profile/BadgeMedal.vue'
import BadgeWall from '@/components/profile/BadgeWall.vue'
import { useAuthStore } from '@/stores/auth'
import { updateProfile } from '@/api/user'
import { uploadFile } from '@/api/upload'
import { getGrowthProfile, getProjects, type GrowthProfile } from '@/api/growth'
import { getMyBadgeWall, type BadgeWall as BadgeWallData } from '@/api/badge'
import { getResumes, type Resume } from '@/api/portfolio'
import { confirmLogout } from '@/utils/logout'

const router = useRouter()
const { toggle: toggleNotifications } = useNotificationPanel()
const auth = useAuthStore()
const user = computed(() => auth.user)
const growth = ref<GrowthProfile | null>(null)
const badgeWall = ref<BadgeWallData | null>(null)
const resumes = ref<Resume[]>([])
const projectCount = ref(0)
const editOpen = ref(false)
const badgeOpen = ref(false)
const saving = ref(false)
const avatarInputRef = ref<HTMLInputElement>()
const avatarUploading = ref(false)
const form = reactive({ name: '', avatar: '', signature: '', phone: '', qq: '', grade: '', education: '' })

const roleLabel = computed(() => ({ student: '学生', teacher: '教师', admin: '管理员' } as Record<string, string>)[user.value?.role || ''] || '用户')
const badgeLevel = computed(() => badgeWall.value?.level?.level || 0)
const maskedPhone = computed(() => {
  const p = user.value?.phone || ''
  return p.length >= 7 ? `${p.slice(0, 3)}****${p.slice(-4)}` : (p || '未绑定')
})

const quickLinks = [
  { label: '成长档案', path: '/student/growth', icon: TrendCharts },
  { label: '个人计划', path: '/student/plan', icon: Calendar },
  { label: '学习资源', path: '/student/resources', icon: FolderOpened },
  { label: '问卷评价', path: '/student/surveys', icon: Tickets },
  { label: '学生求助', path: '/student/emotion', icon: Service },
  { label: '我的消息', path: '/student/messages', icon: ChatDotRound },
]

function go(path: string) { void router.push(path) }

function openEdit() {
  form.name = user.value?.name || ''
  form.avatar = user.value?.avatar || ''
  form.signature = user.value?.signature || ''
  form.phone = user.value?.phone || ''
  form.qq = user.value?.qq || ''
  form.grade = user.value?.grade || ''
  form.education = user.value?.education || ''
  editOpen.value = true
}

async function save() {
  if (!form.name.trim()) {
    ElMessage.warning('姓名不能为空')
    return
  }
  saving.value = true
  try {
    const updated = await updateProfile({
      name: form.name.trim(),
      avatar: form.avatar || null,
      signature: form.signature.trim(),
      phone: form.phone.trim() || null,
      qq: form.qq.trim() || null,
      grade: form.grade.trim() || null,
      education: form.education.trim() || null,
    })
    auth.updateUser(updated)
    editOpen.value = false
    ElMessage.success('资料已更新')
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '保存失败')
  } finally {
    saving.value = false
  }
}

function triggerAvatarPick() {
  avatarInputRef.value?.click()
}

async function onAvatarPick(e: Event) {
  const input = e.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) return
  if (!/^image\//.test(file.type)) {
    ElMessage.warning('请选择图片文件（JPG / PNG）')
    return
  }
  if (file.size > 5 * 1024 * 1024) {
    ElMessage.warning('图片不能超过 5MB')
    return
  }
  avatarUploading.value = true
  try {
    const { url } = await uploadFile(file)
    form.avatar = url
    ElMessage.success('头像已更新，保存后生效')
  } catch (err: any) {
    ElMessage.error(err?.message || '头像上传失败')
  } finally {
    avatarUploading.value = false
  }
}

function logout() { confirmLogout() }

const loading = ref(true)
async function load() {
  loading.value = true
  try {
    const [g, b, r, p] = await Promise.allSettled([
      getGrowthProfile(), getMyBadgeWall(), getResumes(), getProjects(),
    ])
    if (g.status === 'fulfilled') growth.value = g.value
    if (b.status === 'fulfilled') badgeWall.value = b.value
    if (r.status === 'fulfilled') resumes.value = r.value
    if (p.status === 'fulfilled') projectCount.value = p.value.length
  } finally {
    loading.value = false
  }
}

onMounted(load)
</script>

<style scoped>
/* 网页端个人资料：浅灰页面 + 白卡 + 品牌蓝强调，参考飞书 / DeepSeek 的信息型界面（v2） */
.stu-profile {
  position: relative;
  height: 100%;
  overflow-y: auto;
  box-sizing: border-box;
  overscroll-behavior-y: contain;
  --pf-ink: #111318;
  --pf-2: #5f6673;
  --pf-3: #98a0ad;
  --pf-line: #eef0f4;
  --pf-fill: #f5f7fa;
  --pf-blue: #4d6bfe;
  --pf-blue-weak: #eef2ff;
}

/* ===== 资料头 ===== */
.pf-hero {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 24px;
  padding: 26px 28px;
  background:
    radial-gradient(120% 160% at 100% 0%, #eef3ff 0%, rgba(255, 255, 255, 0) 56%),
    var(--stu-surface, #fff);
  border: 1px solid var(--stu-border, #e9ebee);
  border-radius: 16px;
  margin-bottom: 16px;
}
.pf-hero-main { display: flex; align-items: center; gap: 20px; min-width: 0; }
.pf-avatar {
  flex: 0 0 auto;
  background: var(--pf-blue-weak);
  color: var(--pf-blue);
  font-size: 30px;
  font-weight: 600;
}
.pf-ava-edit { display: flex; flex-direction: column; align-items: flex-start; gap: 8px; }
.pf-ava-preview { background: var(--pf-blue-weak); color: var(--pf-blue); cursor: pointer; }
.pf-ava-row { display: flex; align-items: center; gap: 14px; }
.pf-ava-hint { font-size: 10px; color: var(--pf-3); line-height: 1.4; }
.pf-copy { min-width: 0; }
.pf-name-row { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.pf-name-row h1 {
  margin: 0;
  font-size: 26px;
  line-height: 1.25;
  font-weight: 700;
  letter-spacing: -0.02em;
  color: var(--pf-ink);
}
.pf-tag {
  padding: 2px 8px;
  border-radius: 6px;
  background: var(--pf-fill);
  color: var(--pf-2);
  font-size: 11px;
  font-weight: 600;
  line-height: 17px;
}
.pf-tag.is-role { background: var(--pf-blue-weak); color: var(--pf-blue); }
.pf-sign { margin: 8px 0 0; font-size: 14px; color: var(--pf-2); }
.pf-meta { display: flex; flex-wrap: wrap; gap: 4px 14px; margin-top: 8px; font-size: 12px; color: var(--pf-3); }
.pf-actions { display: flex; gap: 8px; flex-wrap: wrap; flex-shrink: 0; }
/* 主操作走品牌蓝（StuButton 默认黑底是全局基线，这里只覆盖本页资料头） */
.pf-actions :deep(.stu-btn.is-primary) { background: var(--pf-blue); }
.pf-actions :deep(.stu-btn.is-primary:hover) { background: #3d56d6; }

/* ===== 指标条 ===== */
.pf-stats {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  background: var(--stu-surface, #fff);
  border: 1px solid var(--stu-border, #e9ebee);
  border-radius: 16px;
  margin-bottom: 16px;
  overflow: hidden;
}
.pf-stat { position: relative; display: flex; align-items: flex-start; gap: 12px; padding: 18px 22px; }
.pf-stat + .pf-stat::before {
  content: '';
  position: absolute;
  left: 0;
  top: 18px;
  bottom: 18px;
  width: 1px;
  background: var(--pf-line);
}
.pf-stat-icon {
  flex-shrink: 0;
  width: 34px;
  height: 34px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: 10px;
}
.pf-stat-icon.is-blue { background: #eef2ff; color: #4d6bfe; }
.pf-stat-icon.is-amber { background: #fff6e8; color: #d9820a; }
.pf-stat-icon.is-green { background: #eafaf1; color: #12a150; }
.pf-stat-icon.is-violet { background: #f3efff; color: #7c5cff; }
.pf-stat-body { display: flex; flex-direction: column; gap: 3px; min-width: 0; }
.pf-stat-label { font-size: 12px; color: var(--pf-3); }
.pf-stat-value {
  font-size: 24px;
  line-height: 1.15;
  font-weight: 700;
  letter-spacing: -0.02em;
  color: var(--pf-ink);
  font-variant-numeric: tabular-nums;
}
.pf-stat-value small { margin-left: 3px; font-size: 12px; font-weight: 600; color: var(--pf-3); }
.pf-stat-hint { font-size: 11px; color: var(--pf-3); }

/* ===== 内容栅格 ===== */
.pf-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.35fr) minmax(320px, 0.85fr);
  gap: 16px;
  align-items: start;
}
.pf-col { display: flex; flex-direction: column; gap: 16px; }
.stu-profile :deep(.stu-card) { border-radius: 16px; }
.pf-link {
  border: 0;
  background: none;
  padding: 0;
  color: var(--pf-blue);
  font-size: 12px;
  cursor: pointer;
}
.pf-link:hover { text-decoration: underline; }

/* ===== 基本信息 ===== */
.pf-info { margin: 0; display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 16px 24px; }
.pf-info div { min-width: 0; }
.pf-info dt { margin-bottom: 4px; font-size: 12px; color: var(--pf-3); }
.pf-info dd { margin: 0; font-size: 13.5px; color: var(--pf-ink); letter-spacing: -0.01em; word-break: break-all; }

/* ===== 成长速览 ===== */
.pf-radar { display: flex; flex-direction: column; gap: 12px; }
.pf-radar-top {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 6px;
  font-size: 12.5px;
  color: var(--pf-2);
}
.pf-radar-top b { color: var(--pf-ink); font-weight: 600; font-variant-numeric: tabular-nums; }
.pf-radar-track { height: 6px; border-radius: 999px; background: #eef1f7; overflow: hidden; }
.pf-radar-track i { display: block; height: 100%; border-radius: inherit; background: var(--pf-blue); transition: width 0.5s ease; }
.pf-skills {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 16px;
  padding-top: 14px;
  border-top: 1px solid var(--pf-line);
}
.pf-skill {
  padding: 3px 9px;
  border: 1px solid transparent;
  border-radius: 6px;
  font-size: 11.5px;
  color: #4059d8;
  background: #f4f7ff;
}
.pf-quiet { font-size: 12px; color: var(--pf-3); }

/* ===== 勋章墙：复用移动端金属勋章 ===== */
.pf-badges { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 10px 6px; }
.pf-badge {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 2px;
  min-width: 0;
  padding: 8px 2px 6px;
  border: 0;
  border-radius: 12px;
  background: none;
  font: inherit;
  cursor: pointer;
  transition: background 0.18s ease;
}
.pf-badge:hover { background: var(--pf-fill); }
.pf-badge:focus-visible { outline: 2px solid #c7ccd4; outline-offset: 1px; }
.pf-badge-name {
  max-width: 100%;
  font-size: 11px;
  line-height: 1.3;
  color: var(--pf-2);
  text-align: center;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

/* ===== 简历 ===== */
.pf-resumes { display: flex; flex-direction: column; }
.pf-resume {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 10px 0;
  border-top: 1px solid var(--pf-line);
}
.pf-resume:first-child { border-top: 0; padding-top: 0; }
.pf-resume-icon { flex-shrink: 0; color: var(--pf-3); }
.pf-resume-name {
  flex: 1;
  min-width: 0;
  font-size: 12.5px;
  color: var(--pf-ink);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.pf-resume-current { flex-shrink: 0; font-size: 11px; color: var(--pf-blue); }

/* ===== 快捷入口：浅色图标块 + 文字（飞书应用宫格） ===== */
.pf-quick { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 4px; }
.pf-quick-item {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 7px;
  padding: 10px 6px;
  border: 0;
  border-radius: 10px;
  background: transparent;
  color: var(--pf-2);
  font-size: 11.5px;
  cursor: pointer;
  transition: background 0.18s ease, color 0.18s ease;
}
.pf-quick-item:hover { background: #f6f8fc; color: var(--pf-ink); }
.pf-quick-icon {
  width: 30px;
  height: 30px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: 9px;
  background: #f2f5ff;
  color: var(--pf-blue);
}

/* ===== 账号操作 ===== */
.pf-account { display: flex; flex-wrap: wrap; gap: 6px 18px; }
.pf-account button {
  border: 0;
  background: none;
  padding: 2px 0;
  font-size: 12px;
  color: var(--pf-2);
  cursor: pointer;
}
.pf-account button:hover { color: var(--pf-ink); }
.pf-account .is-danger { color: #d70015; }
.pf-account .is-danger:hover { color: #b30012; }

/* 勋章墙弹窗：内容超高时弹窗内滚动，避免撑出视口 */
:global(.pf-badge-dialog .el-dialog__body) {
  max-height: min(68vh, 720px);
  overflow-y: auto;
}

/* 桌面改用整页等比缩放：1023 以下不再把栅格折成一列 */
</style>