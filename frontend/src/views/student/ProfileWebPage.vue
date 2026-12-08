<template>
  <div class="stu-profile stu-page">
    <section class="profile-hero">
      <div class="profile-hero-main">
        <el-avatar :size="76" :src="user?.avatar || ''" class="profile-avatar">{{ user?.name?.[0] }}</el-avatar>
        <div class="profile-copy">
          <div class="profile-name-row">
            <h1>{{ user?.name || '同学' }}</h1>
            <StuChip tone="primary">{{ roleLabel }}</StuChip>
            <StuChip v-if="badgeLevel" tone="warning">Lv.{{ badgeLevel }}</StuChip>
          </div>
          <p class="profile-sign">{{ user?.signature || '写一句签名，让老师同学更了解你。' }}</p>
          <div class="profile-meta">
            <span>{{ user?.username }}</span>
            <span v-if="user?.college">{{ user.college }}</span>
            <span v-if="user?.class_name">{{ user.class_name }}</span>
          </div>
        </div>
      </div>
      <div class="profile-actions">
        <StuButton variant="ghost" size="sm" @click="go('/student/files')">我的文件</StuButton>
        <StuButton variant="ghost" size="sm" @click="go('/change-password')">账号安全</StuButton>
        <StuButton variant="primary" size="sm" @click="openEdit">编辑资料</StuButton>
      </div>
    </section>

    <div class="profile-stats">
      <StuStat label="成长值" :value="growth?.total_score ?? 0" hint="综合成长评分" tone="primary" />
      <StuStat label="勋章" :value="badgeWall?.earned_count ?? 0" :unit="`/ ${badgeWall?.total_count ?? 0}`" hint="已点亮" tone="warning" />
      <StuStat label="项目" :value="projectCount" unit="个" hint="作品集项目" tone="success" />
      <StuStat label="简历" :value="resumes.length" unit="份" hint="已生成简历" />
    </div>

    <div class="profile-grid">
      <div class="profile-col">
        <StuCard>
          <StuSectionHeader title="基本信息" subtitle="账号与学籍信息">
            <template #actions>
              <button type="button" class="profile-link" @click="openEdit">编辑 →</button>
            </template>
          </StuSectionHeader>
          <dl class="info-list">
            <div><dt>学号 / 工号</dt><dd>{{ user?.username || '—' }}</dd></div>
            <div><dt>姓名</dt><dd>{{ user?.name || '—' }}</dd></div>
            <div><dt>学院</dt><dd>{{ user?.college || '—' }}</dd></div>
            <div><dt>班级</dt><dd>{{ user?.class_name || '—' }}</dd></div>
            <div><dt>手机号</dt><dd>{{ maskedPhone }}</dd></div>
            <div><dt>QQ</dt><dd>{{ user?.qq || '未绑定' }}</dd></div>
          </dl>
        </StuCard>

        <StuCard>
          <StuSectionHeader title="成长速览" subtitle="五维能力与技能标签">
            <template #actions>
              <button type="button" class="profile-link" @click="go('/student/growth')">成长档案 →</button>
            </template>
          </StuSectionHeader>
          <div class="radar-list">
            <div v-for="r in growth?.radar || []" :key="r.name" class="radar-row">
              <div class="radar-top"><span>{{ r.name }}</span><b>{{ Math.round(r.value) }}</b></div>
              <div class="radar-track"><i :style="{ width: `${Math.min(100, Math.max(0, r.value))}%` }" /></div>
            </div>
          </div>
          <div class="tag-wrap">
            <StuChip v-for="s in (growth?.skills || []).slice(0, 8)" :key="s" tone="neutral">{{ s }}</StuChip>
            <span v-if="!(growth?.skills || []).length" class="profile-quiet">暂无技能标签</span>
          </div>
        </StuCard>
      </div>

      <aside class="profile-col">
        <StuCard>
          <StuSectionHeader title="勋章墙" :subtitle="`${badgeWall?.earned_count ?? 0} / ${badgeWall?.total_count ?? 0}`">
            <template #actions>
              <button type="button" class="profile-link" @click="go('/student/profile?page=badges')">全部 →</button>
            </template>
          </StuSectionHeader>
          <div v-if="badgeWall?.earned?.length" class="badge-grid">
            <div v-for="b in badgeWall.earned.slice(0, 6)" :key="b.code" class="badge-item">
              <span class="badge-icon">{{ b.icon || '🏅' }}</span>
              <span>{{ b.name }}</span>
            </div>
          </div>
          <StuEmpty v-else title="还没有勋章" description="完成学习任务与成长记录即可点亮。" />
        </StuCard>

        <StuCard>
          <StuSectionHeader title="我的简历" :subtitle="`${resumes.length} 份`">
            <template #actions>
              <button type="button" class="profile-link" @click="go('/student/portfolio')">作品集 →</button>
            </template>
          </StuSectionHeader>
          <div v-if="resumes.length" class="resume-list">
            <div v-for="r in resumes.slice(0, 4)" :key="r.id" class="resume-row">
              <span class="resume-name">{{ r.filename }}</span>
              <StuChip v-if="r.is_current" tone="success">当前</StuChip>
            </div>
          </div>
          <StuEmpty v-else title="还没有简历" description="在作品集里使用简历向导生成。" />
        </StuCard>

        <StuCard>
          <StuSectionHeader title="快捷入口" subtitle="常用功能" />
          <div class="quick-grid">
            <button v-for="q in quickLinks" :key="q.path" type="button" class="quick-item" @click="go(q.path)">
              <span class="quick-icon" :style="{ background: q.tint, color: q.color }">{{ q.glyph }}</span>
              <span>{{ q.label }}</span>
            </button>
          </div>
        </StuCard>

        <StuCard flat>
          <div class="account-actions">
            <button type="button" @click="go('/student/notifications')">通知中心</button>
            <button type="button" @click="go('/student/care')">我的关怀</button>
            <button type="button" @click="go('/student/feedback')">意见反馈</button>
            <button type="button" class="is-danger" @click="logout">退出登录</button>
          </div>
        </StuCard>
      </aside>
    </div>

    <el-dialog v-model="editOpen" title="编辑资料" width="440px">
      <el-form label-width="76px">
        <el-form-item label="姓名">
          <el-input v-model="form.name" maxlength="30" />
        </el-form-item>
        <el-form-item label="个性签名">
          <el-input v-model="form.signature" maxlength="80" show-word-limit />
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
import { ElMessage } from 'element-plus'
import StuCard from '@/components/student/ui/StuCard.vue'
import StuSectionHeader from '@/components/student/ui/StuSectionHeader.vue'
import StuButton from '@/components/student/ui/StuButton.vue'
import StuStat from '@/components/student/ui/StuStat.vue'
import StuChip from '@/components/student/ui/StuChip.vue'
import StuEmpty from '@/components/student/ui/StuEmpty.vue'
import { useAuthStore } from '@/stores/auth'
import { updateProfile } from '@/api/user'
import { getGrowthProfile, getProjects, type GrowthProfile } from '@/api/growth'
import { getMyBadgeWall, type BadgeWall } from '@/api/badge'
import { getResumes, type Resume } from '@/api/portfolio'
import { confirmLogout } from '@/utils/logout'

const router = useRouter()
const auth = useAuthStore()
const user = computed(() => auth.user)
const growth = ref<GrowthProfile | null>(null)
const badgeWall = ref<BadgeWall | null>(null)
const resumes = ref<Resume[]>([])
const projectCount = ref(0)
const editOpen = ref(false)
const saving = ref(false)
const form = reactive({ name: '', signature: '', phone: '', qq: '' })

const roleLabel = computed(() => ({ student: '学生', teacher: '教师', admin: '管理员' } as Record<string, string>)[user.value?.role || ''] || '用户')
const badgeLevel = computed(() => badgeWall.value?.level?.level || 0)
const maskedPhone = computed(() => {
  const p = user.value?.phone || ''
  return p.length >= 7 ? `${p.slice(0, 3)}****${p.slice(-4)}` : (p || '未绑定')
})

const quickLinks = [
  { label: '成长档案', path: '/student/growth', glyph: '成', tint: '#eef2ff', color: '#4d6bfe' },
  { label: '学习计划', path: '/student/plan', glyph: '计', tint: '#ecfdf3', color: '#16a34a' },
  { label: '学习资源', path: '/student/resources', glyph: '资', tint: '#fffaeb', color: '#d97706' },
  { label: '问卷评价', path: '/student/surveys', glyph: '卷', tint: '#fef3f2', color: '#dc2626' },
  { label: '学生求助', path: '/student/emotion', glyph: '助', tint: '#f3efff', color: '#7c5cff' },
  { label: '我的消息', path: '/student/messages', glyph: '信', tint: '#ecfeff', color: '#0891b2' },
]

function go(path: string) { void router.push(path) }

function openEdit() {
  form.name = user.value?.name || ''
  form.signature = user.value?.signature || ''
  form.phone = user.value?.phone || ''
  form.qq = user.value?.qq || ''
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
      signature: form.signature.trim(),
      phone: form.phone.trim() || null,
      qq: form.qq.trim() || null,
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

function logout() { confirmLogout() }

async function load() {
  const [g, b, r, p] = await Promise.allSettled([
    getGrowthProfile(), getMyBadgeWall(), getResumes(), getProjects(),
  ])
  if (g.status === 'fulfilled') growth.value = g.value
  if (b.status === 'fulfilled') badgeWall.value = b.value
  if (r.status === 'fulfilled') resumes.value = r.value
  if (p.status === 'fulfilled') projectCount.value = p.value.length
}

onMounted(load)
</script>

<style scoped>
.stu-profile { padding-top: 28px; }
.profile-hero { display: flex; justify-content: space-between; gap: 20px; align-items: center; padding: 22px; background: #fff; border: 1px solid var(--stu-border, #e9ebee); border-radius: var(--stu-radius-lg, 20px); margin-bottom: 16px; }
.profile-hero-main { display: flex; align-items: center; gap: 18px; min-width: 0; }
.profile-avatar { flex: 0 0 auto; background: var(--stu-primary-weak, #eef2ff); color: var(--stu-primary, #4d6bfe); font-size: 28px; font-weight: 700; }
.profile-copy { min-width: 0; }
.profile-name-row { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.profile-name-row h1 { margin: 0; font-size: 25px; font-weight: 740; letter-spacing: -0.02em; color: var(--stu-ink, #111318); }
.profile-sign { margin: 6px 0 0; font-size: 13px; color: var(--stu-muted, #6b7280); }
.profile-meta { display: flex; flex-wrap: wrap; gap: 12px; margin-top: 8px; font-size: 11.5px; color: var(--stu-subtle, #9aa0a6); }
.profile-actions { display: flex; gap: 8px; flex-wrap: wrap; }
.profile-stats { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 12px; margin-bottom: 16px; }
.profile-grid { display: grid; grid-template-columns: minmax(0, 1.35fr) minmax(320px, .85fr); gap: 16px; align-items: start; }
.profile-col { display: flex; flex-direction: column; gap: 16px; }
.profile-link { border: 0; background: none; color: var(--stu-primary, #4d6bfe); font-size: 12px; cursor: pointer; }
.info-list { margin: 0; display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px 20px; }
.info-list div { display: flex; flex-direction: column; gap: 3px; }
.info-list dt { font-size: 11.5px; color: var(--stu-subtle, #9aa0a6); }
.info-list dd { margin: 0; font-size: 13px; color: var(--stu-ink, #111318); word-break: break-all; }
.radar-list { display: flex; flex-direction: column; gap: 10px; }
.radar-top { display: flex; justify-content: space-between; font-size: 12px; color: var(--stu-ink-2, #374151); margin-bottom: 5px; }
.radar-track { height: 6px; border-radius: 999px; background: #f1f3f5; overflow: hidden; }
.radar-track i { display: block; height: 100%; border-radius: inherit; background: linear-gradient(90deg, #4d6bfe, #7c5cff); }
.tag-wrap { display: flex; flex-wrap: wrap; gap: 6px; margin-top: 12px; }
.profile-quiet { font-size: 12px; color: var(--stu-subtle, #9aa0a6); }
.badge-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 8px; }
.badge-item { display: flex; flex-direction: column; align-items: center; gap: 4px; padding: 10px 6px; border-radius: 12px; background: #fafbfc; font-size: 11px; color: var(--stu-ink-2, #374151); text-align: center; }
.badge-icon { font-size: 22px; }
.resume-list { display: flex; flex-direction: column; }
.resume-row { display: flex; align-items: center; justify-content: space-between; gap: 8px; padding: 9px 0; border-top: 1px solid #f1f2f4; }
.resume-row:first-child { border-top: 0; }
.resume-name { font-size: 12.5px; color: var(--stu-ink-2, #374151); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.quick-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 8px; }
.quick-item { display: flex; flex-direction: column; align-items: flex-start; gap: 6px; padding: 10px; border: 0; border-radius: 12px; background: #fafbfc; cursor: pointer; font-size: 11.5px; color: var(--stu-ink-2, #374151); }
.quick-item:hover { background: var(--stu-primary-weak, #eef2ff); }
.quick-icon { width: 26px; height: 26px; display: inline-flex; align-items: center; justify-content: center; border-radius: 8px; font-size: 11px; font-weight: 700; }
.account-actions { display: flex; flex-wrap: wrap; gap: 8px; }
.account-actions button { border: 0; background: none; padding: 2px 0; font-size: 12px; color: var(--stu-muted, #6b7280); cursor: pointer; }
.account-actions button:hover { color: var(--stu-primary, #4d6bfe); }
.account-actions .is-danger { color: var(--stu-danger, #dc2626); }
@media (max-width: 1023px) {
  .profile-grid { grid-template-columns: 1fr; }
  .profile-stats { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .profile-hero { flex-direction: column; align-items: flex-start; }
}
</style>