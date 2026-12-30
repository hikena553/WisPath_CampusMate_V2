// 个人简历 UI 重构 + 每日热榜 + 站内弹窗投递 页面冒烟（Playwright）：
// 1. 招考公告独立放在个人简历之外形成「每日热榜」，简历页签内不再出现招考公告；
// 2. 就业平台一排展示、多余横向滚动，点击平台在弹窗中展示热榜岗位，选择简历直接投递且不打开外部页面；
// 3. 兼职接单形成热榜（兼职热榜页签），可通过搜索找到对应兼职并在弹窗投递；
// 4. 桌面端、移动端与管理端均通过。
//
// 用法：BASE_URL=http://localhost:5173 node scripts/acceptance/java-career-page-smoke.mjs
import { chromium } from 'playwright'
import { existsSync, mkdirSync } from 'node:fs'

const BASE = process.env.BASE_URL || 'http://localhost:5173'
const SHOT_DIR = 'logs/career-page-smoke'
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

// ---------- 学生端桌面：成长档案 → 个人简历 + 独立招考每日热榜 ----------
const sctx = await browser.newContext({ viewport: { width: 1440, height: 900 } })
await sctx.addInitScript(() => { try { localStorage.setItem('mian02_welcome_seen', '1') } catch {} })
const spage = await sctx.newPage()
let externalPages = 0
sctx.on('page', (p) => { if (p !== spage) externalPages++ })
const sErrors = []
const sBad = []
spage.on('console', (m) => { if (m.type() === 'error') sErrors.push(m.text()) })
spage.on('pageerror', (e) => sErrors.push(String(e)))
spage.on('response', (r) => {
  if (r.url().includes('/api/') && r.status() >= 400 && !r.url().includes('/api/auth/me') && !r.url().includes('/api/realtime/stream')) {
    sBad.push(`${r.status()} ${r.request().method()} ${r.url()}`)
  }
})

try {
  await login(spage, '2024001', '123456')
  sErrors.length = 0

  const hotResp = spage.waitForResponse((r) => r.url().includes('/api/career/hot-rank') && r.status() === 200, { timeout: 20000 })
  await spage.goto(`${BASE}/student/growth?tab=hunter`, { waitUntil: 'domcontentloaded', timeout: 30000 })
  await spage.waitForSelector('.resume-studio .career-workspace', { timeout: 20000 })
  await spage.waitForSelector('.career-rank-standalone .hrb-board.is-career', { timeout: 20000 })
  await spage.waitForTimeout(1500)
  await hotResp.catch(() => null)

  // 1. 页签与招考热榜独立布局
  const tabLabels = (await spage.locator('.career-workspace .cw-tab').allInnerTexts()).map((s) => s.replace(/\d+/g, '').trim())
  check('简历工作台页签精简为 智能投递 / 我的投递 / 兼职热榜',
    tabLabels.join(',') === '智能投递,我的投递,兼职热榜', tabLabels.join(','))
  check('招考公告不再出现在简历工作台页签中', !tabLabels.some((t) => t.includes('招考')))
  check('个人简历之外存在独立的「招考公告 · 每日热榜」区块', await spage.locator('.career-rank-standalone').count() === 1)
  check('个人简历工作台内部不再嵌套招考热榜', await spage.locator('.resume-studio .hrb-board.is-career').count() === 0)
  const rankItems = await spage.locator('.career-rank-standalone .hrb-item').count()
  check('招考每日热榜展示热榜条目（>=6 条）与排名', rankItems >= 6, `items=${rankItems}`)
  const rankText = await spage.locator('.career-rank-standalone').innerText()
  check('招考每日热榜含每日更新标识与热度数值', rankText.includes('招考公告 · 每日热榜') && rankText.includes('每日更新'))

  // 招考热榜弹窗选岗
  await spage.locator('.career-rank-standalone .hrb-primary-btn', { hasText: '弹窗选岗投递' }).click()
  await spage.waitForSelector('.hot-apply-dialog', { timeout: 10000 })
  await spage.waitForTimeout(900)
  const dlgCareerJobs = await spage.locator('.hot-apply-dialog .had-job').count()
  check('招考热榜「弹窗选岗投递」打开弹窗并展示热榜岗位（>=5）', dlgCareerJobs >= 5, `jobs=${dlgCareerJobs}`)
  await spage.screenshot({ path: `${SHOT_DIR}/student-hots-dialog-career.png`, fullPage: false })
  await spage.locator('.hot-apply-dialog button', { hasText: '关闭弹窗' }).first().click()
  await spage.waitForTimeout(500)

  // 2. 就业平台一排展示 + 横向滚动
  const oneRow = await spage.locator('.cw-platform-rail').evaluate((rail) => {
    const cards = Array.from(rail.querySelectorAll('.cw-platform-card'))
    if (cards.length < 5) return { ok: false, reason: `cards=${cards.length}` }
    const tops = cards.map((c) => c.offsetTop)
    const maxTopDiff = Math.max(...tops) - Math.min(...tops)
    const hOverflow = rail.scrollWidth > rail.clientWidth
    return { ok: maxTopDiff < 3 && hOverflow, maxTopDiff, hOverflow, sw: rail.scrollWidth, cw: rail.clientWidth }
  })
  check('就业平台一排展示（所有卡片同一行）且超出宽度可横向滚动', oneRow.ok, JSON.stringify(oneRow))
  const beforeScroll = await spage.locator('.cw-platform-rail').evaluate((r) => r.scrollLeft)
  await spage.locator('.cw-rail-btn[aria-label="向右滚动平台"]').click()
  await spage.waitForTimeout(600)
  const afterScroll = await spage.locator('.cw-platform-rail').evaluate((r) => r.scrollLeft)
  check('点击右箭头平台横向滚动查看多余卡片', afterScroll > beforeScroll, `scrollLeft ${beforeScroll} -> ${afterScroll}`)
  await spage.screenshot({ path: `${SHOT_DIR}/student-platform-rail-desktop.png`, fullPage: false })

  // 3. 点击平台卡片 -> 弹窗展示热榜岗位 -> 选择简历直接投递（不跳外部平台）
  await spage.locator('.cw-platform-card', { hasText: 'BOSS直聘' }).click()
  await spage.waitForSelector('.hot-apply-dialog', { timeout: 10000 })
  await spage.waitForTimeout(1200)
  const dlgTitle = await spage.locator('.hot-apply-dialog').innerText()
  check('平台卡片打开弹窗展示当前热榜岗位与简历选择', dlgTitle.includes('BOSS直聘') && dlgTitle.includes('选择投递简历'))
  const pfFilteredJobs = await spage.locator('.hot-apply-dialog .had-job').count()
  check('弹窗内展示 BOSS直聘 热榜岗位（>=1）', pfFilteredJobs >= 1, `jobs=${pfFilteredJobs}`)

  const createResp = spage.waitForResponse(
    (r) => r.url().includes('/api/career/applications') && r.request().method() === 'POST',
    { timeout: 20000 },
  )
  await spage.locator('.hot-apply-dialog .had-apply-btn').first().click()
  const cr = await createResp
  const cbody = await cr.json().catch(() => ({}))
  check('点击立即投递直接返回 200 且状态为 applied（选简历投递成功）',
    cr.status() === 200 && cbody.status === 'applied' && !!cbody.resume_filename, `status=${cr.status()} body=${JSON.stringify(cbody).slice(0, 140)}`)
  await spage.waitForTimeout(600)
  check('投递后弹窗内对应岗位显示「已投递」标记，且不关闭弹窗可继续选岗',
    await spage.locator('.hot-apply-dialog .had-applied-pill').count() >= 1)
  check('整个投递过程未打开任何外部平台新页面', externalPages === 0, `externalPages=${externalPages}`)

  await spage.locator('.hot-apply-dialog .had-footer-btns button', { hasText: '查看我的投递' }).click()
  await spage.waitForTimeout(1000)
  const appPanelText = await spage.locator('.career-workspace').innerText()
  check('投递后可跳转「我的投递」查看记录与统计', appPanelText.includes('投递总数') && appPanelText.includes('我的投递'))

  // 4. 智能投递页签仍可正常使用
  await spage.locator('.cw-tab', { hasText: '智能投递' }).click()
  await spage.waitForSelector('.hunter-panel', { timeout: 10000 })
  await spage.waitForTimeout(600)
  const hText = await spage.locator('.hunter-panel').innerText()
  check('「智能投递」页签保留 BossHunter 安全智能投递工作台', hText.includes('一键求职工作台') && hText.includes('投递速度'))
  await spage.screenshot({ path: `${SHOT_DIR}/student-career-desktop.png`, fullPage: true })
  await spage.locator('.career-rank-standalone').scrollIntoViewIfNeeded()
  await spage.waitForTimeout(300)
  await spage.screenshot({ path: `${SHOT_DIR}/student-career-daily-rank.png`, fullPage: false })

  // 5. 兼职热榜：搜索 → 弹窗投递
  await spage.locator('.cw-tab', { hasText: '兼职热榜' }).click()
  await spage.waitForSelector('.cw-panel-gig .hrb-board.is-gig', { timeout: 10000 })
  await spage.waitForTimeout(800)
  const gigBefore = await spage.locator('.cw-panel-gig .hrb-item').count()
  check('兼职热榜页签以热榜形式展示兼职条目（>=5）', gigBefore >= 5, `count=${gigBefore}`)
  await spage.locator('.cw-panel-gig .hrb-search input').fill('Python')
  await spage.waitForTimeout(1200)
  const gigFilteredText = await spage.locator('.cw-panel-gig .hrb-list').innerText()
  const gigAfter = await spage.locator('.cw-panel-gig .hrb-item').count()
  check('兼职热榜搜索「Python」返回匹配兼职并可选择简历投递',
    gigAfter >= 1 && /Python/i.test(gigFilteredText) && (await spage.locator('.cw-panel-gig .hrb-go-btn').count()) >= 1,
    `before=${gigBefore} after=${gigAfter}`)
  await spage.screenshot({ path: `${SHOT_DIR}/student-gig-hot-rank-search.png`, fullPage: true })

  check('学生端页面无 console/page error（忽略已知旧问题）', sErrors.length === 0, sErrors.slice(0, 3).join(' | '))
  check('学生端访问 /api 无新增 4xx/5xx', sBad.length === 0, sBad.slice(0, 5).join(' | '))
} catch (e) {
  check('学生端桌面冒烟异常', false, String(e).slice(0, 400))
}

// ---------- 移动端：我的 → 求职投递 + 招考每日热榜独立区 ----------
const mctx = await browser.newContext({ viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true })
await mctx.addInitScript(() => { try { localStorage.setItem('mian02_welcome_seen', '1') } catch {} })
const mpage = await mctx.newPage()
const mErrors = []
mpage.on('console', (m) => { if (m.type() === 'error' && !m.text().includes('realtime')) mErrors.push(m.text()) })
mpage.on('pageerror', (e) => mErrors.push(String(e)))
try {
  await login(mpage, '2024001', '123456')
  mErrors.length = 0
  await mpage.goto(`${BASE}/student/profile?page=career`, { waitUntil: 'domcontentloaded', timeout: 30000 })
  await mpage.waitForSelector('.pf-career-page .career-workspace', { timeout: 20000 })
  await mpage.waitForSelector('.pf-career-page .pf-career-rank-wrap .hrb-board.is-career', { timeout: 20000 })
  await mpage.waitForTimeout(1200)
  const mtabs = (await mpage.locator('.pf-career-page .cw-tab').allInnerTexts()).map((s) => s.replace(/\d+/g, '').trim())
  check('移动端简历页签为 智能投递 / 我的投递 / 兼职热榜', mtabs.join(',') === '智能投递,我的投递,兼职热榜', mtabs.join(','))
  check('移动端招考公告每日热榜独立展示在下方',
    (await mpage.locator('.pf-career-page .pf-career-rank-wrap .hrb-item').count()) >= 4)
  const mRail = await mpage.locator('.pf-career-page .cw-platform-rail').evaluate((rail) => {
    const tops = Array.from(rail.querySelectorAll('.cw-platform-card')).map((c) => c.offsetTop)
    return { diff: Math.max(...tops) - Math.min(...tops), scrollable: rail.scrollWidth > rail.clientWidth }
  })
  check('移动端就业平台同样一排展示并横向滚动', mRail.diff < 3 && mRail.scrollable, JSON.stringify(mRail))
  await mpage.screenshot({ path: `${SHOT_DIR}/student-career-mobile.png`, fullPage: true })

  // 移动端平台点击 -> 弹窗
  await mpage.locator('.pf-career-page .cw-platform-card').first().click()
  await mpage.waitForSelector('.hot-apply-dialog', { timeout: 10000 })
  await mpage.waitForTimeout(800)
  check('移动端平台弹窗展示热榜岗位与简历选择', await mpage.locator('.hot-apply-dialog .had-job').count() >= 1)
  await mpage.screenshot({ path: `${SHOT_DIR}/student-hot-dialog-mobile.png`, fullPage: false })
  await mpage.locator('.hot-apply-dialog .el-dialog__close').first().click({ force: true }).catch(() => {})
  await mpage.keyboard.press('Escape')
  check('移动端页面无 page error', mErrors.length === 0, mErrors.slice(0, 3).join(' | '))
} catch (e) {
  check('移动端冒烟异常', false, String(e).slice(0, 300))
}
await mctx.close()

// ---------- 管理端（保持就业平台管控可用） ----------
const actx = await browser.newContext({ viewport: { width: 1440, height: 900 } })
await actx.addInitScript(() => { try { localStorage.setItem('mian02_welcome_seen', '1') } catch {} })
const apage = await actx.newPage()
try {
  await login(apage, 'admin', 'admin123')
  await apage.goto(`${BASE}/admin/career`, { waitUntil: 'domcontentloaded', timeout: 30000 })
  await apage.waitForSelector('.career-admin-page', { timeout: 15000 })
  await apage.waitForTimeout(1200)
  check('管理端「就业平台管控」仍正常渲染', (await apage.locator('.career-admin-page').innerText()).includes('就业平台管控'))
} catch (e) {
  check('管理端冒烟异常', false, String(e).slice(0, 300))
}

await browser.close()
console.log(failures === 0 ? '\nALL PASS' : `\nFAILED: ${failures}`)
process.exit(failures === 0 ? 0 : 1)
