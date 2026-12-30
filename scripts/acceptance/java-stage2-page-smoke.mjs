// 阶段二页面冒烟（Playwright）：情绪树洞升级（触发标签 / 节律报告 / 智能体入口）+ 管理端实时关怀雷达。
//
// 用法：BASE_URL=http://localhost:5173 node scripts/acceptance/java-stage2-page-smoke.mjs
import { chromium } from 'playwright'
import { existsSync, mkdirSync } from 'node:fs'

const BASE = process.env.BASE_URL || 'http://localhost:5173'
const SHOT_DIR = 'logs/stage2-page-smoke'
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

// ---------- 学生端：情绪树洞 ----------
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

  const rhythmResp = spage.waitForResponse((r) => r.url().includes('/api/emotions/rhythm') && r.request().method() === 'GET', { timeout: 20000 })
  await spage.goto(`${BASE}/student/emotion`, { waitUntil: 'domcontentloaded', timeout: 30000 })
  const rr = await rhythmResp
  check('情绪树洞请求 /api/emotions/rhythm -> 200', rr.status() === 200, `status=${rr.status()}`)
  await spage.waitForSelector('.rhythm-card .rhythm-curve', { timeout: 15000 })
  await spage.waitForTimeout(1000)

  const rhythmText = await spage.locator('.rhythm-card').innerText()
  check('情绪节律卡渲染（标题 / 说明）', rhythmText.includes('情绪节律') && rhythmText.includes('情绪 × 生活习性'))
  const cols = await spage.locator('.rhythm-card .rhythm-col').count()
  check('节律曲线 14 天柱状', cols === 14, `cols=${cols}`)
  const chips = await spage.locator('.rhythm-card .rhythm-chip').count()
  check('习性标签 ≥ 4 个（作息/专注/打卡/社交/环比）', chips >= 4, `chips=${chips}`)
  check('节律规则小结非空', (await spage.locator('.rhythm-card .rhythm-summary').innerText()).trim().length > 8)
  const suggestions = await spage.locator('.rhythm-card .rhythm-sug').count()
  check('节律行动建议 ≥ 2 条', suggestions >= 2, `suggestions=${suggestions}`)
  await spage.locator('.rhythm-card').scrollIntoViewIfNeeded()
  await spage.waitForTimeout(400)
  await spage.screenshot({ path: `${SHOT_DIR}/emotion-rhythm-desktop.png`, fullPage: true })

  // 触发标签 + 粉碎提交流程
  const triggerBtn = spage.locator('.shred-trigger', { hasText: '学习压力' })
  check('粉碎机提供触发事件快捷标签', (await spage.locator('.shred-trigger').count()) >= 5)
  await triggerBtn.click()
  check('点击触发标签选中态', (await triggerBtn.evaluate((el) => el.classList.contains('on'))) === true)
  await spage.locator('.shred-mood', { hasText: '难过' }).first().click()
  await spage.locator('.shred-input').fill('SMOKE-STAGE2 页面冒烟：学习压力有点大')
  const recResp = spage.waitForResponse((r) => r.url().includes('/api/emotions/record') && r.request().method() === 'POST', { timeout: 15000 })
  await spage.locator('.shred-bin').click()
  const rec = await recResp
  check('粉碎提交带 trigger_tag 的情绪记录 -> 200', rec.status() === 200 && rec.url().includes('trigger_tag=study'),
    `status=${rec.status()} url=${rec.url()}`)
  await spage.waitForSelector('.shred-result', { timeout: 8000 })
  await spage.waitForTimeout(800)
  const hasTriggerChip = await spage.locator('.emo-trigger', { hasText: '学习压力' }).count()
  check('情绪流水回显触发标签「学习压力」', hasTriggerChip > 0, `count=${hasTriggerChip}`)

  // 和智能体聊一聊 → /student/ai?q=... 预填
  const chatBtn = spage.locator('.help-card .help-add', { hasText: '和智能体聊一聊' })
  check('提供「和智能体聊一聊」入口', (await chatBtn.count()) > 0)
  if (await chatBtn.count()) {
    await chatBtn.first().click()
    await spage.waitForURL((u) => u.pathname === '/student/ai' && String(u.search).includes('q='), { timeout: 10000 })
    await spage.waitForSelector('.chat-textarea', { timeout: 10000 })
    await spage.waitForTimeout(900)
    const prefilled = await spage.locator('.chat-textarea').inputValue()
    check('跳转智能体对话并预填情绪问题', prefilled.includes('情绪') || prefilled.includes('聊'), prefilled.slice(0, 40))
  }

  const realErrors = sErrors.filter((x) => !x.includes('401') && !x.includes('favicon'))
  check('学生端无 console/page error', realErrors.length === 0, realErrors.slice(0, 3).join(' | '))
  check('学生端访问 /api 无 4xx/5xx', sBad.length === 0, sBad.slice(0, 5).join(' | '))
} catch (e) {
  check('学生端阶段二冒烟异常', false, String(e).slice(0, 300))
}

// ---------- 移动端：情绪节律卡可见 ----------
const mctx = await browser.newContext({ viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true })
await mctx.addInitScript(() => { try { localStorage.setItem('mian02_welcome_seen', '1') } catch {} })
const mpage = await mctx.newPage()
const mErrors = []
mpage.on('console', (m) => { if (m.type() === 'error') mErrors.push(m.text()) })
mpage.on('pageerror', (e) => mErrors.push(String(e)))
try {
  await login(mpage, '2024001', '123456')
  mErrors.length = 0
  await mpage.goto(`${BASE}/student/emotion`, { waitUntil: 'domcontentloaded', timeout: 30000 })
  await mpage.waitForSelector('.rhythm-card .rhythm-curve', { timeout: 15000 })
  await mpage.waitForTimeout(800)
  const mCols = await mpage.locator('.rhythm-card .rhythm-col').count()
  check('移动端节律卡 14 天柱状可见', mCols === 14, `cols=${mCols}`)
  const mChips = await mpage.locator('.rhythm-card .rhythm-chip').count()
  check('移动端习性标签可见', mChips >= 4, `chips=${mChips}`)
  const mChat = await mpage.locator('.help-card .help-add', { hasText: '和智能体聊一聊' }).count()
  check('移动端提供「和智能体聊一聊」入口', mChat > 0, `count=${mChat}`)
  await mpage.screenshot({ path: `${SHOT_DIR}/emotion-rhythm-mobile.png`, fullPage: true })
  const mReal = mErrors.filter((x) => !x.includes('401') && !x.includes('favicon'))
  check('移动端无 console/page error', mReal.length === 0, mReal.slice(0, 3).join(' | '))
} catch (e) {
  check('移动端阶段二冒烟异常', false, String(e).slice(0, 300))
}

// ---------- 管理端：实时关怀雷达 ----------
const actx = await browser.newContext({ viewport: { width: 1440, height: 1000 } })
await actx.addInitScript(() => { try { localStorage.setItem('mian02_welcome_seen', '1') } catch {} })
const apage = await actx.newPage()
const aErrors = []
const aBad = []
apage.on('console', (m) => { if (m.type() === 'error') aErrors.push(m.text()) })
apage.on('pageerror', (e) => aErrors.push(String(e)))
apage.on('response', (r) => {
  if (r.url().includes('/api/') && r.status() >= 400 && !r.url().includes('/api/auth/me')) {
    aBad.push(`${r.status()} ${r.request().method()} ${r.url()}`)
  }
})

try {
  await login(apage, 'admin', 'admin123')
  aErrors.length = 0
  const sigResp = apage.waitForResponse((r) => r.url().includes('/api/care-center/realtime/signals') && r.request().method() === 'GET', { timeout: 20000 })
  const sseResp = apage.waitForResponse((r) => r.url().includes('/api/care-center/realtime/stream') && r.request().method() === 'GET', { timeout: 20000 }).catch(() => null)
  await apage.goto(`${BASE}/admin/care`, { waitUntil: 'domcontentloaded', timeout: 30000 })
  const sr = await sigResp
  check('管理端关怀页请求 /realtime/signals -> 200', sr.status() === 200, `status=${sr.status()}`)
  await apage.waitForSelector('.care-radar .radar-cols', { timeout: 15000 })
  await apage.waitForTimeout(1800)
  const sse = await sseResp
  check('SSE /realtime/stream 建连 200', !!sse && sse.status() === 200, `status=${sse ? sse.status() : 'none'}`)

  const radarText = await apage.locator('.care-radar').innerText()
  check('实时关怀雷达标题与三列信号', radarText.includes('实时关怀雷达')
    && radarText.includes('中高危预警') && radarText.includes('情绪连续波动') && radarText.includes('长期未活跃'))
  check('SSE 连接状态显示「实时在线」', await apage.locator('.radar-live.on').count() > 0)
  const metricCount = await apage.locator('.care-radar .radar-metrics .rm-item').count()
  check('闭环时效指标 6 项', metricCount === 6, `count=${metricCount}`)
  const colCount = await apage.locator('.care-radar .radar-cols .radar-col').count()
  check('三类信号卡片列', colCount === 3, `cols=${colCount}`)
  const soundSwitch = apage.locator('.care-radar .radar-sound .el-switch')
  check('提供声光提醒开关', (await soundSwitch.count()) > 0)
  // 开关持久化：切换后 localStorage 写入
  if (await soundSwitch.count()) {
    await soundSwitch.first().click()
    await apage.waitForTimeout(300)
    const stored = await apage.evaluate(() => localStorage.getItem('care_realtime_sound'))
    check('声光提醒开关状态持久化', stored === '0' || stored === '1', `stored=${stored}`)
    await soundSwitch.first().click()
  }
  const careButtons = await apage.locator('.care-radar .rc-card .el-button', { hasText: '一键发起关怀' }).count()
  check('信号卡片提供「一键发起关怀」按钮', careButtons > 0, `buttons=${careButtons}`)
  await apage.screenshot({ path: `${SHOT_DIR}/admin-care-radar.png`, fullPage: true })

  const realA = aErrors.filter((x) => !x.includes('401') && !x.includes('favicon') && !x.includes('ERR_ABORTED'))
  check('管理端无 console/page error', realA.length === 0, realA.slice(0, 3).join(' | '))
  const realBad = aBad.filter((x) => !x.includes('/realtime/stream'))
  check('管理端访问 /api 无 4xx/5xx', realBad.length === 0, realBad.slice(0, 5).join(' | '))
} catch (e) {
  check('管理端阶段二冒烟异常', false, String(e).slice(0, 300))
}

await browser.close()
console.log(failures === 0 ? '\nALL PASS' : `\n${failures} FAILURES`)
process.exit(failures === 0 ? 0 : 1)
