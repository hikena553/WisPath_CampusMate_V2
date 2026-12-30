// 阶段四页面冒烟（Playwright）：今日达标工作流 + 学业中心精简（4 页签 / 自习并入计划 / 旧页签重定向）。
//
// 用法：BASE_URL=http://localhost:5173 node scripts/acceptance/java-stage4-page-smoke.mjs
import { chromium } from 'playwright'
import { existsSync, mkdirSync } from 'node:fs'

const BASE = process.env.BASE_URL || 'http://localhost:5173'
const SHOT_DIR = 'logs/stage4-page-smoke'
mkdirSync(SHOT_DIR, { recursive: true })

let failures = 0
function check(name, cond, detail = '') {
  console.log(`${cond ? 'PASS' : 'FAIL'} ${name}${detail ? ' :: ' + detail : ''}`)
  if (!cond) failures++
}

async function login(page, username, password) {
  await page.goto(`${BASE}/login`, { waitUntil: 'domcontentloaded', timeout: 30000 })
  await page.waitForSelector('input[placeholder="学号 / 工号"]', { timeout: 20000 })
  const agree = page.locator('input[type="checkbox"]').first()
  if (await agree.count()) await agree.check({ force: true })
  await page.fill('input[placeholder="学号 / 工号"]', username)
  await page.fill('input[placeholder="密码"]', password)
  const resp = page.waitForResponse((r) => r.url().includes('/api/auth/login') && r.request().method() === 'POST', { timeout: 20000 })
  await page.click('button[type="submit"].btn-primary')
  const r = await resp
  check(`login ${username} -> 200`, r.status() === 200, `status=${r.status()}`)
  await page.waitForURL((u) => !u.pathname.startsWith('/login'), { timeout: 20000 })
  await page.waitForTimeout(1200)
}

const exeCandidates = [
  process.env.CHROME_PATH,
  'C:/Users/29199/AppData/Local/ms-playwright/chromium-1223/chrome-win64/chrome.exe',
  'C:/Program Files/Google/Chrome/Application/chrome.exe',
  'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe',
].filter(Boolean)
const executablePath = exeCandidates.find((p) => existsSync(p))
const browser = await chromium.launch({ headless: true, ...(executablePath ? { executablePath } : {}) })

// ---------- 桌面端：今日工作台 ----------
const sctx = await browser.newContext({ viewport: { width: 1440, height: 960 } })
await sctx.addInitScript(() => { try { localStorage.setItem('mian02_welcome_seen', '1') } catch {} })
const spage = await sctx.newPage()
const sErrors = []
const sBad = []
spage.on('console', (m) => { if (m.type() === 'error') sErrors.push(m.text()) })
spage.on('pageerror', (e) => sErrors.push(String(e)))
spage.on('response', (r) => {
  if (r.url().includes('/api/') && r.status() >= 400 && !r.url().includes('/api/auth/me')) {
    sBad.push(`${r.status()} ${r.request().method()} ${r.url()}`)
  }
})

try {
  await login(spage, '2024001', '123456')
  sErrors.length = 0

  const achResp = spage.waitForResponse((r) => r.url().includes('/api/plan/achievement') && r.request().method() === 'GET', { timeout: 20000 })
  await spage.goto(`${BASE}/student/today`, { waitUntil: 'domcontentloaded', timeout: 30000 })
  const ar = await achResp
  check('今日页请求 /api/plan/achievement -> 200', ar.status() === 200, `status=${ar.status()}`)
  await spage.waitForSelector('.today-achievement .ach-head', { timeout: 15000 })
  await spage.waitForTimeout(1200)
  const achText = await spage.locator('.today-achievement').innerText()
  check('今日达标卡片渲染（标题 / 达标分 / 目标分）',
    achText.includes('今日达标') && achText.includes('达标分') && achText.includes('目标 60 分'))
  check('五项指标完整', ['今日课程', '待办完成', '专注投入', '情绪签到', '计划推进'].every((t) => achText.includes(t)))
  check('工作流五步完整', ['晨间规划', '学习 / 上课', '任务收尾', '晚间复盘', '生成今日报告'].every((t) => achText.includes(t)))
  check('显示连续达标天数', achText.includes('连续达标'))
  const achItems = await spage.locator('.today-achievement .ach-item').count()
  const achSteps = await spage.locator('.today-achievement .ach-step').count()
  check('指标 5 项 / 步骤 5 步', achItems === 5 && achSteps === 5, `items=${achItems} steps=${achSteps}`)
  await spage.screenshot({ path: `${SHOT_DIR}/today-achievement-desktop.png`, fullPage: true })

  // 点击一个未完成步骤：情绪复盘 → 打开情绪树洞弹窗（验证交互）
  const reviewStep = spage.locator('.ach-step', { hasText: '晚间复盘' })
  await reviewStep.click()
  await spage.waitForTimeout(700)
  const dialogVisible = await spage.locator('.today-trash-dialog').isVisible().catch(() => false)
  if (!(await reviewStep.evaluate((el) => el.classList.contains('is-done')))) {
    check('点击未完成步骤可触发对应动作（情绪树洞 / 或已完成跳过）', dialogVisible)
  }
  if (dialogVisible) {
    await spage.keyboard.press('Escape')
    await spage.waitForTimeout(400)
  }

  // ---------- 桌面端：学业中心 4 页签 ----------
  await spage.goto(`${BASE}/student/schedule?tab=schedule`, { waitUntil: 'domcontentloaded', timeout: 30000 })
  await spage.waitForTimeout(1500)
  const sideItems = await spage.locator('.side-sub .side-sub-item, .side-sub a, .side-sub button').allInnerTexts()
  const sideJoined = sideItems.map((x) => x.replace(/\s+/g, '')).join('|')
  check('侧边栏学业子菜单包含 课程表/成绩分析/学习计划/请假服务',
    ['课程表', '成绩分析', '学习计划', '请假服务'].every((t) => sideJoined.includes(t)), sideJoined)
  check('侧边栏学业子菜单不再含「自习室」', !sideJoined.includes('自习室'), sideJoined)

  // 学习计划页内提供自习室入口
  await spage.goto(`${BASE}/student/schedule?tab=plan`, { waitUntil: 'domcontentloaded', timeout: 30000 })
  await spage.waitForTimeout(1800)
  const planText = await spage.locator('.schedule-page').innerText()
  check('学习计划内嵌页正常渲染', planText.includes('学习计划') || planText.includes('今日'))
  const studyBtn = (await spage.locator('.plan-focus .pf-study-btn').count())
    ? spage.locator('.plan-focus .pf-study-btn')
    : spage.locator('.plan-page .hero-add', { hasText: '自习室' })
  const hasStudyBtn = await studyBtn.count()
  check('学习计划页头提供「自习室」入口按钮', hasStudyBtn > 0)
  if (hasStudyBtn) {
    const ovResp = spage.waitForResponse((r) => r.url().includes('/api/study-room/overview') && r.request().method() === 'GET', { timeout: 15000 }).catch(() => null)
    await studyBtn.first().click()
    await spage.waitForSelector('.plan-study-dialog .study-room-v2', { timeout: 10000 })
    const ovr = await ovResp
    check('点击自习室打开页内弹窗并加载自习室数据', !!ovr && ovr.status() === 200, `status=${ovr ? ovr.status() : 'none'}`)
    const dlgText = await spage.locator('.plan-study-dialog').innerText()
    check('自习室弹窗包含专注自习室', dlgText.includes('专注自习室'))
    await spage.screenshot({ path: `${SHOT_DIR}/plan-study-dialog-desktop.png`, fullPage: true })
    await spage.keyboard.press('Escape')
    await spage.waitForTimeout(500)
  }

  // 旧页签 study → 学习计划 + 自动打开自习室
  const studyResp = spage.waitForResponse((r) => r.url().includes('/api/study-room/overview') && r.request().method() === 'GET', { timeout: 15000 }).catch(() => null)
  await spage.goto(`${BASE}/student/schedule?tab=study`, { waitUntil: 'domcontentloaded', timeout: 30000 })
  await spage.waitForSelector('.plan-study-dialog .study-room-v2', { timeout: 12000 })
  await spage.waitForTimeout(700)
  check('旧地址 ?tab=study 重定向到学习计划并自动打开自习室',
    spage.url().includes('tab=plan') && spage.url().includes('study=1'), spage.url())
  const sr = await studyResp
  check('旧 study 入口加载 /api/study-room/overview -> 200', !!sr && sr.status() === 200, `status=${sr ? sr.status() : 'none'}`)
  await spage.keyboard.press('Escape')
  await spage.waitForTimeout(500)

  // 旧页签 growth → 成长档案页
  await spage.goto(`${BASE}/student/schedule?tab=growth`, { waitUntil: 'domcontentloaded', timeout: 30000 })
  await spage.waitForURL((u) => u.pathname === '/student/growth', { timeout: 10000 }).catch(() => null)
  await spage.waitForTimeout(1200)
  check('桌面端旧地址 ?tab=growth 重定向到成长档案页', spage.url().includes('/student/growth') && !spage.url().includes('tab=growth'), spage.url())
  const growthVisible = await spage.locator('.stu-growth').isVisible().catch(() => false)
  check('成长档案页正常渲染', growthVisible)

  // 旧页签 ai → 今天页
  await spage.goto(`${BASE}/student/schedule?tab=ai`, { waitUntil: 'domcontentloaded', timeout: 30000 })
  await spage.waitForURL((u) => u.pathname === '/student/today', { timeout: 10000 }).catch(() => null)
  await spage.waitForTimeout(800)
  check('桌面端旧地址 ?tab=ai 重定向到今天页', spage.url().includes('/student/today'), spage.url())

  const realErrors = sErrors.filter((x) => !x.includes('401') && !x.includes('favicon'))
  check('桌面端页面无 console/page error', realErrors.length === 0, realErrors.slice(0, 3).join(' | '))
  check('桌面端访问 /api 无 4xx/5xx', sBad.length === 0, sBad.slice(0, 5).join(' | '))
} catch (e) {
  check('桌面端阶段四冒烟异常', false, String(e).slice(0, 300))
}

// ---------- 移动端：自习并入计划 + growth/ai 仍为驾驶舱下钻子页 ----------
const mctx = await browser.newContext({ viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true })
await mctx.addInitScript(() => { try { localStorage.setItem('mian02_welcome_seen', '1') } catch {} })
const mpage = await mctx.newPage()
const mErrors = []
mpage.on('console', (m) => { if (m.type() === 'error') mErrors.push(m.text()) })
mpage.on('pageerror', (e) => mErrors.push(String(e)))
try {
  await login(mpage, '2024001', '123456')
  mErrors.length = 0

  // 移动端学习计划页内自习入口
  await mpage.goto(`${BASE}/student/schedule?tab=plan`, { waitUntil: 'domcontentloaded', timeout: 30000 })
  await mpage.waitForTimeout(1800)
  const pmEntry = mpage.locator('.pm-study-entry')
  const hasPmEntry = await pmEntry.count()
  check('移动端学习计划包含「专注自习室」入口', hasPmEntry > 0)
  if (hasPmEntry) {
    await pmEntry.first().click()
    await mpage.waitForSelector('.plan-study-dialog .study-room-v2', { timeout: 10000 })
    const t = await mpage.locator('.plan-study-dialog').innerText()
    check('移动端打开自习室弹窗', t.includes('专注自习室'))
    await mpage.screenshot({ path: `${SHOT_DIR}/plan-study-dialog-mobile.png`, fullPage: false })
    await mpage.keyboard.press('Escape')
    await mpage.waitForTimeout(500)
  }

  // 旧 study 地址移动端也落到计划+自习
  await mpage.goto(`${BASE}/student/schedule?tab=study`, { waitUntil: 'domcontentloaded', timeout: 30000 })
  await mpage.waitForSelector('.plan-study-dialog .study-room-v2', { timeout: 12000 })
  check('移动端 ?tab=study 重定向到计划页自习室',
    mpage.url().includes('tab=plan') && mpage.url().includes('study=1'), mpage.url())
  await mpage.keyboard.press('Escape')
  await mpage.waitForTimeout(500)

  // 移动端 growth 仍可作为驾驶舱下钻子页
  await mpage.goto(`${BASE}/student/schedule?tab=growth`, { waitUntil: 'domcontentloaded', timeout: 30000 })
  await mpage.waitForTimeout(1800)
  const mt = await mpage.locator('.schedule-page').innerText()
  check('移动端 growth 子页仍可用（成长轨迹）', mt.includes('成长轨迹') || mt.includes('成长分') || mt.includes('成长记录'))
  check('移动端不再出现独立「自习室」页签文本', !(await mpage.locator('.sp-title', { hasText: '自习室' }).count()))

  const realMErrors = mErrors.filter((x) => !x.includes('401') && !x.includes('favicon'))
  check('移动端无 console/page error', realMErrors.length === 0, realMErrors.slice(0, 3).join(' | '))
} catch (e) {
  check('移动端阶段四冒烟异常', false, String(e).slice(0, 300))
}

await mctx.close()
await sctx.close()
await browser.close()

console.log(failures ? `\n${failures} FAILED` : '\nALL PASS')
process.exit(failures ? 1 : 0)
