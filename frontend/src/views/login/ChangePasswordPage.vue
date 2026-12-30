<template>
  <div class="pwd-page">
    <div class="pwd-card">
      <div class="pwd-brand">
        <span class="pwd-tag">WisPath CampusMate</span>
        <h1 class="pwd-title">{{ isInitial ? '修改初始密码' : '修改密码' }}</h1>
        <p class="pwd-tip">
          <template v-if="isInitial">
            检测到当前账号仍在使用初始密码。为保障账号安全，
            <b>建议尽快修改</b>（不影响其他功能使用）。
          </template>
          <template v-else>
            定期修改密码可以更好地保护账号安全，新密码需与原密码不同。
          </template>
        </p>
      </div>

      <el-form class="pwd-form" :model="form" label-position="top" @submit.prevent>
        <el-form-item label="旧密码" required>
          <el-input v-model="form.old_password" type="password" show-password placeholder="请输入当前密码" />
        </el-form-item>
        <el-form-item label="新密码" required>
          <el-input v-model="form.new_password" type="password" show-password placeholder="至少 8 位，需同时包含字母和数字" />
        </el-form-item>
        <el-form-item label="确认新密码" required>
          <el-input
            v-model="form.confirm_password"
            type="password"
            show-password
            placeholder="再次输入新密码"
          />
        </el-form-item>
        <el-form-item label="验证码" required>
          <div class="captcha-row">
            <el-input
              v-model="form.captcha_code"
              maxlength="4"
              placeholder="输入图中字符"
              @keyup.enter="submit"
            />
            <button
              type="button"
              class="captcha-img-btn"
              :class="{ loading: captchaLoading }"
              aria-label="刷新验证码"
              :disabled="captchaLoading"
              @click="loadCaptcha"
            >
              <img v-if="captcha?.image" :src="captcha.image" alt="验证码" />
              <span v-else>{{ captchaLoading ? '加载中' : '点击获取' }}</span>
            </button>
          </div>
        </el-form-item>
      </el-form>

      <el-button type="primary" class="pwd-submit" :loading="submitting" @click="submit">
        确认修改
      </el-button>

      <div class="pwd-foot">
        <span class="pwd-user">{{ auth.userName || '当前账号' }}</span>
        <button type="button" class="pwd-logout" @click="onLogout">退出登录</button>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { changePassword } from '@/api/user'
import { getCaptcha } from '@/api/auth'
import type { CaptchaChallenge } from '@/api/auth'
import { useAuthStore } from '@/stores/auth'
import { useResponsive } from '@/composables/useResponsive'
import { confirmLogout } from '@/utils/logout'
import { roleHomeRoute } from '@/utils/home'

const router = useRouter()
const auth = useAuthStore()
const { isMobile } = useResponsive()

const submitting = ref(false)
const form = reactive({ old_password: '', new_password: '', confirm_password: '', captcha_code: '' })
const captcha = ref<CaptchaChallenge | null>(null)
const captchaLoading = ref(false)
/** 仅在账号仍未修改过初始密码时展示对应提示 */
const isInitial = computed(() => auth.user?.password_changed === false)

onMounted(() => { loadCaptcha() })

async function loadCaptcha() {
  captchaLoading.value = true
  try {
    captcha.value = await getCaptcha()
    form.captcha_code = ''
  } catch {
    captcha.value = null
  } finally {
    captchaLoading.value = false
  }
}

/** 与后端 /api/auth/change-password 的校验规则保持一致，避免提交后才报错 */
function validate(): string | null {
  if (!form.old_password || !form.new_password || !form.confirm_password || !form.captcha_code) {
    return '请填写所有字段'
  }
  if (form.new_password !== form.confirm_password) return '两次输入的新密码不一致'
  if (form.new_password.length < 8) return '新密码至少 8 位'
  if (!/[A-Za-z]/.test(form.new_password) || !/\d/.test(form.new_password)) return '新密码必须同时包含字母和数字'
  if (form.new_password === form.old_password) return '新密码不能与旧密码相同'
  return null
}

async function submit() {
  const invalid = validate()
  if (invalid) {
    ElMessage.warning(invalid)
    return
  }
  if (!captcha.value) {
    ElMessage.warning('验证码未加载，请点击图片重试')
    return
  }
  submitting.value = true
  try {
    await changePassword(form.old_password, form.new_password, captcha.value.captcha_id, form.captcha_code)
    // 同步缓存里的 password_changed，避免路由守卫再次把人送回本页
    if (auth.user) auth.updateUser({ ...auth.user, password_changed: true })
    ElMessage.success('密码修改成功')
    router.replace(roleHomeRoute(auth.user?.role, isMobile.value))
  } catch (e: any) {
    const detail = e?.response?.data?.detail || '修改失败，请重试'
    ElMessage.error(detail)
    if (detail.includes('验证码')) loadCaptcha()
  } finally {
    submitting.value = false
  }
}

function onLogout() {
  confirmLogout()
}
</script>

<style scoped>
/* 与登录 / 找回密码页统一的浅色极简主题：浅灰底 + 白卡 + 黑色主按钮 */
.pwd-page {
  position: fixed;
  inset: 0;
  overflow-y: auto;
  display: flex;
  justify-content: center;
  padding: calc(env(safe-area-inset-top, 0px) + 10px) 22px calc(env(safe-area-inset-bottom, 0px) + 28px);
  background: #f2f2f4;
  color: #16161a;
  font-family: -apple-system, BlinkMacSystemFont, 'PingFang SC', 'Microsoft YaHei', sans-serif;
}

.pwd-card {
  width: 100%;
  max-width: 400px;
  display: flex;
  flex-direction: column;
  padding-top: clamp(26px, 6vh, 52px);
}

.pwd-brand {
  text-align: center;
  padding-bottom: 22px;
}

.pwd-tag {
  display: inline-block;
  padding: 4px 12px;
  margin-bottom: 14px;
  border-radius: 20px;
  font-size: 11px;
  letter-spacing: 2px;
  color: #6f6f78;
  border: 1px solid #e4e4e9;
  background: #ffffff;
}

.pwd-title {
  margin: 0 0 10px;
  font-size: 24px;
  font-weight: 700;
  letter-spacing: 0.4px;
  color: #16161a;
}

.pwd-tip {
  margin: 0;
  font-size: 13px;
  line-height: 1.7;
  color: #8a8a8f;
}

.pwd-tip b {
  color: #16161a;
  font-weight: 600;
}

/* 表单白卡分组，弱化输入框边框，与找回密码页表单一致 */
.pwd-form {
  padding: 14px 20px 4px;
  border-radius: 18px;
  background: #ffffff;
  box-shadow: 0 1px 2px rgba(20, 20, 25, 0.03);
}

.pwd-form :deep(.el-form-item) {
  margin-bottom: 16px;
}

.pwd-form :deep(.el-form-item__label) {
  color: #8a8a8f;
  font-size: 13px;
  line-height: 1.4;
  padding-bottom: 6px;
}

.pwd-form :deep(.el-form-item.is-required .el-form-item__label::before) {
  color: #b42318;
  margin-right: 2px;
}

.pwd-form :deep(.el-input__wrapper) {
  min-height: 46px;
  padding: 0 12px;
  background: #f6f6f7;
  border: 1px solid #ececf0;
  border-radius: 10px;
  box-shadow: none;
  transition: border-color 0.16s ease, background 0.16s ease;
}

.pwd-form :deep(.el-input__wrapper:hover) {
  border-color: #dcdce1;
}

.pwd-form :deep(.el-input__wrapper.is-focus) {
  background: #ffffff;
  border-color: #111111;
  box-shadow: 0 0 0 3px rgba(17, 17, 17, 0.06);
}

.pwd-form :deep(.el-input__inner) {
  color: #16161a;
  font-size: 15px;
}

.pwd-form :deep(.el-input__inner::placeholder) {
  color: #a4a4ac;
  font-size: 14px;
}

.pwd-form :deep(.el-input__password) {
  color: #a1a1a6;
}

.captcha-row {
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
}
.captcha-row .el-input { flex: 1; }
.captcha-img-btn {
  flex-shrink: 0;
  width: 116px;
  height: 46px;
  padding: 0;
  border: 1px solid #ececf0;
  border-radius: 10px;
  background: #f6f6f7;
  cursor: pointer;
  overflow: hidden;
  display: flex;
  align-items: center;
  justify-content: center;
  transition: opacity 0.15s ease;
}
.captcha-img-btn:hover:not(:disabled) { opacity: 0.85; }
.captcha-img-btn:disabled { cursor: not-allowed; opacity: 0.6; }
.captcha-img-btn img { width: 100%; height: 100%; object-fit: fill; display: block; }
.captcha-img-btn span { font-size: 13px; color: #6f6f78; }

.pwd-submit {
  width: 100%;
  height: 56px;
  margin-top: 22px;
  border: none;
  border-radius: 28px;
  font-size: 16.5px;
  font-weight: 600;
  letter-spacing: 1.5px;
  background: #111111;
  color: #ffffff;
  transition: background 0.16s ease, transform 0.16s ease;
}

.pwd-submit:hover,
.pwd-submit:focus {
  background: #000000;
  color: #ffffff;
}

.pwd-submit:active:not(:disabled) {
  background: #000000;
  transform: scale(0.99);
}

.pwd-submit:disabled {
  opacity: 0.6;
}

.pwd-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-top: 16px;
  padding: 0 4px;
  font-size: 12px;
  color: #9a9aa3;
}

.pwd-user {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.pwd-logout {
  border: none;
  background: transparent;
  padding: 4px 0;
  color: #6f6f78;
  font-size: 12px;
  font-family: inherit;
  cursor: pointer;
}

.pwd-logout:active {
  color: #111111;
}
</style>
