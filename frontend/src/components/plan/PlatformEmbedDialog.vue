<template>
  <el-dialog
    :model-value="modelValue"
    class="ped-dialog"
    :width="isMobile ? '96%' : '1080px'"
    top="4vh"
    append-to-body
    destroy-on-close
    :close-on-click-modal="false"
    @update:model-value="$emit('update:modelValue', $event)"
  >
    <template #header>
      <div class="ped-head">
        <span class="ped-logo">{{ initial(platform?.name) }}</span>
        <div class="ped-head-copy">
          <b>{{ platform?.name || '外部学习平台' }}</b>
          <small>{{ platform?.description || platform?.domain || '在内置窗口中学习，完成后可补录计入周报' }}</small>
        </div>
      </div>
    </template>

    <div class="ped-body">
      <!-- 工具条：登录辅助开关 + 刷新 / 新窗口 / 补录 -->
      <div class="ped-toolbar">
        <label class="ped-login-toggle">
          <input v-model="useIdentity" type="checkbox" />
          <span>使用本系统登录信息辅助登录</span>
        </label>
        <span class="ped-spacer"></span>
        <button type="button" class="ped-tool" @click="reloadFrame" title="刷新页面">刷新</button>
        <button type="button" class="ped-tool" @click="openExternal" title="在浏览器新标签打开">新窗口打开</button>
        <button type="button" class="ped-tool is-primary" @click="$emit('record', platform)">补录学习记录</button>
      </div>

      <!-- 用户主动勾选后，才展示本系统已有的身份信息供复制/填充；不存储第三方账号密码 -->
      <div v-if="useIdentity" class="ped-identity">
        <div class="ped-identity-tip">
          下面是本系统已登记的账号信息，可手动复制填写到外部平台。本系统不会保存第三方平台的账号密码，也不会代你自动登录。
        </div>
        <div class="ped-identity-fields">
          <span v-for="f in identityFields" :key="f.label" class="ped-field" @click="copyValue(f.value)">
            <em>{{ f.label }}</em>
            <b>{{ f.value }}</b>
            <span class="ped-copy">复制</span>
          </span>
        </div>
      </div>

      <!-- 内嵌 iframe；被外站 X-Frame-Options/CSP 拒绝时给出降级提示 -->
      <div class="ped-frame-wrap">
        <iframe
          v-if="platform?.deep_link && !frameBroken"
          ref="frameRef"
          :key="frameKey"
          :src="platform.deep_link"
          class="ped-frame"
          referrerpolicy="no-referrer"
          sandbox="allow-same-origin allow-scripts allow-forms allow-popups allow-popups-to-escape-sandbox allow-downloads"
          @load="onFrameLoad"
          @error="frameBroken = true"
        />
        <div v-if="frameBroken" class="ped-broken">
          <div class="ped-broken-ico">↗</div>
          <b>该平台不允许在应用内嵌入打开</b>
          <p>部分网站出于安全策略禁止被内嵌，请在新标签页中打开完成学习，回来后点「补录学习记录」计入周报。</p>
          <button type="button" class="ped-broken-btn" @click="openExternal">在新窗口打开</button>
        </div>
      </div>
      <p class="ped-footnote">
        提示：外部平台内容由对应网站提供；若页面空白或提示拒绝嵌入，点「新窗口打开」即可。
      </p>
    </div>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import type { ExternalPlatform } from '@/api/platform'
import { useAuthStore } from '@/stores/auth'
import { useResponsive } from '@/composables/useResponsive'

const props = defineProps<{
  modelValue: boolean
  platform: ExternalPlatform | null
}>()
defineEmits<{
  (e: 'update:modelValue', v: boolean): void
  (e: 'record', platform: ExternalPlatform | null): void
}>()

const { isMobile } = useResponsive()
const auth = useAuthStore()
const useIdentity = ref(false)
const frameBroken = ref(false)
const frameKey = ref(0)
const frameRef = ref<HTMLIFrameElement | null>(null)

const identityFields = computed(() => {
  const u = auth.user
  if (!u) return []
  const list: { label: string; value: string }[] = [
    { label: '姓名', value: u.name || '' },
    { label: '账号 / 学号', value: u.username || '' },
  ]
  if (u.phone) list.push({ label: '手机号', value: u.phone })
  if (u.qq) list.push({ label: 'QQ', value: u.qq })
  return list.filter(f => f.value)
})

watch(() => props.modelValue, (open) => {
  if (open) {
    frameBroken.value = false
    frameKey.value += 1
  }
})

function initial(name?: string | null) {
  return (name || '平').slice(0, 1)
}
function reloadFrame() {
  frameBroken.value = false
  frameKey.value += 1
}
function openExternal() {
  if (!props.platform?.deep_link) return
  window.open(props.platform.deep_link, '_blank', 'noopener,noreferrer')
}
function onFrameLoad() {
  // sandbox 下跨域站点无法读取 contentDocument，load 事件即视为成功渲染
  frameBroken.value = false
}
async function copyValue(value: string) {
  try {
    await navigator.clipboard.writeText(value)
    ElMessage.success('已复制，可直接粘贴到外部平台')
  } catch {
    ElMessage.info('请手动选中复制')
  }
}
</script>

<style scoped>
.ped-head { display: flex; align-items: center; gap: 10px; min-width: 0; }
.ped-logo { width: 34px; height: 34px; border-radius: 10px; background: rgba(77, 107, 254, .12); color: var(--stu-primary, #4d6bfe); display: flex; align-items: center; justify-content: center; font-size: 15px; font-weight: 700; flex: none; }
.ped-head-copy { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.ped-head-copy b { font-size: 15px; color: var(--stu-ink, #14171a); }
.ped-head-copy small { font-size: 11px; color: var(--stu-muted, #8b939e); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.ped-toolbar { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; margin-bottom: 10px; }
.ped-login-toggle { display: inline-flex; align-items: center; gap: 6px; font-size: 12px; color: var(--stu-ink-2, #5b6470); cursor: pointer; user-select: none; }
.ped-login-toggle input { accent-color: var(--stu-primary, #4d6bfe); cursor: pointer; }
.ped-spacer { flex: 1; }
.ped-tool { border: 1px solid var(--stu-border, #e9ebee); background: transparent; border-radius: 8px; padding: 5px 11px; font-size: 11.5px; color: var(--stu-ink-2, #5b6470); cursor: pointer; }
.ped-tool:hover { border-color: var(--stu-primary, #4d6bfe); color: var(--stu-primary, #4d6bfe); }
.ped-tool.is-primary { border-color: var(--stu-primary, #4d6bfe); background: var(--stu-primary, #4d6bfe); color: #fff; }
.ped-identity { border: 1px solid var(--stu-border, #e9ebee); background: var(--stu-surface-soft, #fbfcfe); border-radius: 12px; padding: 10px 12px; margin-bottom: 10px; }
.ped-identity-tip { font-size: 11px; line-height: 1.5; color: var(--stu-muted, #8b939e); margin-bottom: 8px; }
.ped-identity-fields { display: flex; flex-wrap: wrap; gap: 8px; }
.ped-field { display: inline-flex; align-items: center; gap: 6px; border: 1px solid var(--stu-border, #e9ebee); background: var(--stu-surface, #fff); border-radius: 8px; padding: 5px 9px; cursor: pointer; font-size: 11.5px; }
.ped-field:hover { border-color: var(--stu-primary, #4d6bfe); }
.ped-field em { font-style: normal; color: var(--stu-muted, #8b939e); }
.ped-field b { color: var(--stu-ink, #14171a); font-weight: 600; }
.ped-copy { color: var(--stu-primary, #4d6bfe); font-size: 10.5px; }
.ped-frame-wrap { position: relative; height: min(70vh, 640px); border: 1px solid var(--stu-border, #e9ebee); border-radius: 12px; overflow: hidden; background: var(--stu-surface, #fff); }
.ped-frame { width: 100%; height: 100%; border: 0; display: block; }
.ped-broken { position: absolute; inset: 0; display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 8px; padding: 24px; text-align: center; background: var(--stu-surface, #fff); }
.ped-broken-ico { width: 48px; height: 48px; border-radius: 50%; background: rgba(77, 107, 254, .1); color: var(--stu-primary, #4d6bfe); display: flex; align-items: center; justify-content: center; font-size: 24px; }
.ped-broken b { font-size: 14px; color: var(--stu-ink, #14171a); }
.ped-broken p { font-size: 12px; line-height: 1.6; color: var(--stu-muted, #8b939e); max-width: 380px; margin: 0; }
.ped-broken-btn { border: 0; border-radius: 999px; background: var(--stu-primary, #4d6bfe); color: #fff; padding: 8px 18px; font-size: 12px; cursor: pointer; }
.ped-footnote { margin: 8px 0 0; font-size: 11px; color: var(--stu-muted, #8b939e); }
html.dark .ped-logo { background: rgba(122, 145, 255, .18); color: #aab9ff; }
html.dark .ped-frame-wrap, html.dark .ped-broken { background: #1a1d23; }
html.dark .ped-head-copy b, html.dark .ped-field b, html.dark .ped-broken b { color: #e8ecf2; }
html.dark .ped-tool, html.dark .ped-field, html.dark .ped-identity { border-color: #2a2f39; background: #1a1d23; color: #c6ccd6; }
</style>
