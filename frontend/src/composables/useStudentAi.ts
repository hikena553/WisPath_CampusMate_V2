import { ref } from 'vue'

/** 学生端全局 AI 悬浮助手开关（跨页面共用一份实例） */
const open = ref(false)

export function useStudentAi() {
  return {
    open,
    openAi: () => { open.value = true },
    closeAi: () => { open.value = false },
    toggleAi: () => { open.value = !open.value },
  }
}
