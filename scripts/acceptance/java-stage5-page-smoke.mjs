// 阶段五页面冒烟（Playwright）：智能体全面接管
// 1) 今天页 AI 提醒：一键代办 / 忽略按钮（接口用 route 拦截，避免污染数据）
// 2) 对话接管 UI：确认条（忽略 / 允许）→ 路由跳转 / 打开弹窗 / 预填表单
// 3) 移动端：对话接管 → 情绪树洞
//
// 用法：BASE_URL=http://localhost:5173 node scripts/acceptance/java-stage5-page-smoke.mjs
import { chromium } from 'playwright'
import { existsSync, mkdirSync } from 'node:fs'

const BASE = process.env.BASE_URL || 'http://localhost:5173'
const SHOT_DIR = 'logs/stage5-page-smoke'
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

/** 若桌面端公告弹窗挡住页面，先关闭 */
async function closeAnnounce(page) {
  const dlg = page.locator('.announce-dialog')
  if (await dlg.isVisible().catch(() => false)) {
    await page.keyboard.press('Escape')
    await page.waitForTimeout(500)
  }
}

/** 在 AI 对话页发送一条消息（不等待回复，由调用方等 ui_action 确认条） */
async function sendChat(page, text) {
  await page.waitForSelector('.chat-textarea', { timeout: 20000 })
  await page.fill('.chat-textarea', text)
  await page.locator('.send-btn').click()
}

const exeCandidates = [
  process.env.CHROME_PATH,
  'C:/Users/29199/AppData/Local/ms-playwright/chromium-1223/chrome-win64/chrome.exe',
  'C:/Program Files/Google/Chrome/Application/chrome.exe',
  'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe',
].filter(Boolean)
const executablePath = exeCandidates.find((p) => existsSync(p))
const browser = await chromium.launch({ headless: true, ...(executablePath ? { executablePath } : {}) })

// ---------- 桌面端 ----------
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

  // ── 1) 今天页 AI 提醒：一键代办 / 忽略 ──
  const proactiveResp = spage.waitForResponse(
    (r) => r.url().includes('/api/agent/proactive') && r.request().method() === 'GET',
    { timeout: 20000 },
  ).catch(() => null)
  await spage.goto(`${BASE}/student/today`, { waitUntil: 'domcontentloaded', timeout: 30000 })
  const pr = await proactiveResp
  check('今天页请求 /api/agent/proactive -> 200', !!pr && pr.status() === 200, `status=${pr ? pr.status() : 'none'}`)
  await spage.waitForSelector('.today-ai-banner', { timeout: 15000 })
  await spage.waitForTimeout(1300)
  const bannerText = await spage.locator('.today-ai-banner').innerText()
  check('AI 提醒块正常渲染', bannerText.includes('AI 提醒'), bannerText.slice(0, 40).replace(/\n/g, ' '))

  const items = spage.locator('.ai-banner-item')
  const itemCount = await items.count()
  check('AI 提醒渲染 1~3 条（含文本）', itemCount >= 1 && itemCount <= 3, `count=${itemCount}`)
  if (itemCount > 0) {
    const firstText = await items.first().innerText()
    check('提醒卡片含「一键代办」按钮（按钮文案非空）',
      await items.first().locator('.ai-act-btn').isVisible().catch(() => false)
      && (await items.first().locator('.ai-act-btn').innerText()).trim().length > 0, firstText.replace(/\n/g, ' ').slice(0, 80))
    check('提醒卡片含「忽略」按钮',
      await items.first().locator('.ai-dismiss-btn').isVisible().catch(() => false)
      && (await items.first().locator('.ai-dismiss-btn').innerText()).includes('忽略'))

    // route 拦截代办接口：校验请求体并返回固定回执（避免写脏数据）
    const actBodies = []
    let mode = 'act'
    await spage.route('**/api/agent-actions/proactive/act', async (route) => {
      const body = route.request().postDataJSON()
      actBodies.push(body)
      if (mode === 'act') {
        await route.fulfill({
          status: 200,
          contentType: 'application/json',
          body: JSON.stringify({
            success: true,
            message: '已把「今天先完成一件小事（15 分钟）」排进今天的学习计划，完成后来打个卡吧',
            receipt_id: null,
            status: 'acted',
            ui_action: { type: 'navigate', target: '/student/plan', label: '打开「学习计划」', reason: '冒烟测试', payload: {} },
          }),
        })
      } else {
        await route.fulfill({
          status: 200,
          contentType: 'application/json',
          body: JSON.stringify({ success: true, message: '已忽略这条提醒，之后需要时可以再来今天页查看', receipt_id: null, status: 'dismissed', ui_action: null }),
        })
      }
    })

    // 一键代办 → 调用接口 → 执行 ui_action 跳到学习计划
    await items.first().locator('.ai-act-btn').click()
    await spage.waitForURL((u) => u.pathname === '/student/schedule' && u.search.includes('tab=plan'), { timeout: 10000 }).catch(() => null)
    check('点击一键代办：请求带 rule_code / decision=act',
      actBodies.length === 1 && !!actBodies[0]?.rule_code && actBodies[0]?.decision === 'act'
      && typeof actBodies[0]?.title === 'string' && actBodies[0].title.length > 0,
      JSON.stringify(actBodies[0] || {}).slice(0, 140))
    check('一键代办回执后按 ui_action 跳转学习计划',
      spage.url().includes('/student/schedule') && spage.url().includes('tab=plan'), spage.url())
    await spage.waitForTimeout(1200)

    // 「忽略」：再次进今天页，隐藏该条且不跳转
    await spage.goto(`${BASE}/student/today`, { waitUntil: 'domcontentloaded', timeout: 30000 })
    await spage.waitForSelector('.ai-banner-item', { timeout: 15000 })
    await spage.waitForTimeout(800)
    mode = 'dismiss'
    const before = await spage.locator('.ai-banner-item').count()
    await spage.locator('.ai-banner-item').first().locator('.ai-dismiss-btn').click()
    await spage.waitForTimeout(900)
    const after = await spage.locator('.ai-banner-item').count()
    check('点击忽略：提醒本地隐藏且停留今天页（不跳转）',
      after === before - 1 && spage.url().includes('/student/today'), `before=${before} after=${after} url=${spage.url()}`)
    check('忽略请求 decision=dismiss', actBodies.length === 2 && actBodies[1]?.decision === 'dismiss',
      JSON.stringify(actBodies[1] || {}).slice(0, 100))
    await spage.screenshot({ path: `${SHOT_DIR}/today-proactive-desktop.png`, fullPage: false })
    await spage.unroute('**/api/agent-actions/proactive/act')
  }

  // ── 2) 对话接管 UI：确认条 → 允许 → 跳转情绪树洞 ──
  await spage.goto(`${BASE}/student/ai`, { waitUntil: 'domcontentloaded', timeout: 30000 })
  await spage.waitForSelector('.chat-textarea', { timeout: 20000 })
  await closeAnnounce(spage)
  await spage.waitForTimeout(800)

  await sendChat(spage, '帮我打开情绪树洞')
  await spage.waitForSelector('.ui-action-bar', { timeout: 20000 })
  const barText = await spage.locator('.ui-action-bar').innerText()
  check('SSE ui_action 弹出确认条（AI 接管 + 动作名）',
    barText.includes('AI 接管') && barText.includes('情绪树洞'), barText.replace(/\n/g, ' ').slice(0, 80))
  check('确认条含「允许 / 忽略」两个按钮',
    await spage.locator('.ui-action-allow').isVisible().catch(() => false)
    && await spage.locator('.ui-action-deny').isVisible().catch(() => false))
  await spage.screenshot({ path: `${SHOT_DIR}/chat-ui-action-bar-desktop.png`, fullPage: false })

  // 点「忽略」：不执行、确认条消失、留在 AI 页
  await spage.locator('.ui-action-deny').click()
  await spage.waitForTimeout(600)
  check('点忽略：确认条消失且不跳转',
    !(await spage.locator('.ui-action-bar').isVisible().catch(() => false)) && spage.url().includes('/student/ai'), spage.url())

  // 再发一次，点「允许」：跳转到情绪树洞
  await sendChat(spage, '帮我打开情绪树洞')
  await spage.waitForSelector('.ui-action-bar', { timeout: 20000 })
  await spage.locator('.ui-action-allow').click()
  await spage.waitForURL((u) => u.pathname === '/student/emotion', { timeout: 10000 }).catch(() => null)
  await spage.waitForTimeout(1500)
  check('点允许：按 ui_action 跳转到情绪树洞', spage.url().includes('/student/emotion'), spage.url())
  const emoVisible = await spage.locator('.emotion-page').isVisible().catch(() => false)
  const emoCards = await spage.locator('.emotion-page .em-card, .emotion-page .card').count()
  const heroCount = await spage.locator('.emotion-hero').count()
  check('情绪树洞页正常渲染且无粉紫主视觉', emoVisible && emoCards >= 2 && heroCount === 0,
    `visible=${emoVisible} cards=${emoCards} hero=${heroCount}`)
  await spage.screenshot({ path: `${SHOT_DIR}/emotion-after-takeover-desktop.png`, fullPage: false })

  // ── 3) 对话接管 UI：预填投递助手 ──
  await spage.goto(`${BASE}/student/ai`, { waitUntil: 'domcontentloaded', timeout: 30000 })
  await spage.waitForSelector('.chat-textarea', { timeout: 20000 })
  await closeAnnounce(spage)
  await spage.waitForTimeout(800)
  await sendChat(spage, '帮我填一条投递：Java 后端开发 @ BOSS直聘')
  await spage.waitForSelector('.ui-action-bar', { timeout: 20000 })
  const bar2 = await spage.locator('.ui-action-bar').innerText()
  check('投递预填确认条文案为「投递助手」', bar2.includes('投递助手'), bar2.replace(/\n/g, ' ').slice(0, 80))
  await spage.locator('.ui-action-allow').click()
  await spage.waitForURL((u) => u.pathname === '/student/growth', { timeout: 10000 }).catch(() => null)
  await spage.waitForSelector('.job-app-dialog', { timeout: 15000 })
  await spage.waitForTimeout(900)
  check('点允许：跳到成长档案并打开投递弹窗', spage.url().includes('/student/growth'), spage.url())
  const titleVal = await spage.locator('.job-app-dialog input[placeholder="如：Java 后端开发工程师"]').inputValue().catch(() => '')
  check('岗位名称已预填（Java 后端开发）', titleVal === 'Java 后端开发', `value=${titleVal}`)
  const dlgText = await spage.locator('.job-app-dialog').innerText()
  check('平台按名称匹配并选中 BOSS直聘', dlgText.includes('BOSS直聘'), dlgText.slice(0, 120).replace(/\n/g, ' '))
  await spage.screenshot({ path: `${SHOT_DIR}/job-dialog-prefill-desktop.png`, fullPage: false })
  await spage.keyboard.press('Escape')
  await spage.waitForTimeout(800)
  check('一次性 dialog / prefill_* 参数已从地址栏清理',
    !spage.url().includes('dialog=') && !spage.url().includes('prefill_'), spage.url())

  // ── 4) 对话接管 UI：打开简历导出向导 ──
  await spage.goto(`${BASE}/student/ai`, { waitUntil: 'domcontentloaded', timeout: 30000 })
  await spage.waitForSelector('.chat-textarea', { timeout: 20000 })
  await closeAnnounce(spage)
  await spage.waitForTimeout(800)
  await sendChat(spage, '打开简历导出向导')
  await spage.waitForSelector('.ui-action-bar', { timeout: 20000 })
  await spage.locator('.ui-action-allow').click()
  await spage.waitForSelector('.rw-panel', { timeout: 15000 })
  const rwText = await spage.locator('.rw-panel').innerText()
  check('点允许：成长档案内打开简历导出向导面板',
    spage.url().includes('/student/growth') && rwText.length > 0
    && (rwText.includes('简历') || rwText.includes('导出')), rwText.replace(/\n/g, ' ').slice(0, 80))
  await spage.screenshot({ path: `${SHOT_DIR}/resume-wizard-takeover-desktop.png`, fullPage: false })
  await spage.locator('.rw-close').click()
  await spage.waitForTimeout(600)

  const realErrors = sErrors.filter((x) => !x.includes('401') && !x.includes('favicon'))
  check('桌面端页面无 console/page error', realErrors.length === 0, realErrors.slice(0, 3).join(' | '))
  check('桌面端访问 /api 无 4xx/5xx', sBad.length === 0, sBad.slice(0, 5).join(' | '))
} catch (e) {
  check('桌面端阶段五冒烟异常', false, String(e).slice(0, 300))
}

// ---------- 移动端 ----------
const mctx = await browser.newContext({ viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true })
await mctx.addInitScript(() => { try { localStorage.setItem('mian02_welcome_seen', '1') } catch {} })
const mpage = await mctx.newPage()
const mErrors = []
const mBad = []
mpage.on('console', (m) => { if (m.type() === 'error') mErrors.push(m.text()) })
mpage.on('pageerror', (e) => mErrors.push(String(e)))
mpage.on('response', (r) => {
  if (r.url().includes('/api/') && r.status() >= 400 && !r.url().includes('/api/auth/me')) {
    mBad.push(`${r.status()} ${r.request().method()} ${r.url()}`)
  }
})
try {
  await login(mpage, '2024001', '123456')
  mErrors.length = 0

  // 移动端 AI 首页（/student）：发指令 → 确认条 → 允许 → 情绪树洞
  await mpage.goto(`${BASE}/student`, { waitUntil: 'domcontentloaded', timeout: 30000 })
  await mpage.waitForSelector('.chat-textarea', { timeout: 20000 })
  await mpage.waitForTimeout(1000)
  await sendChat(mpage, '帮我打开情绪树洞')
  await mpage.waitForSelector('.ui-action-bar', { timeout: 20000 })
  const mBar = await mpage.locator('.ui-action-bar').innerText()
  check('移动端弹出 ui_action 确认条',
    mBar.includes('AI 接管') && mBar.includes('情绪树洞'), mBar.replace(/\n/g, ' ').slice(0, 80))
  await mpage.screenshot({ path: `${SHOT_DIR}/chat-ui-action-bar-mobile.png`, fullPage: false })
  await mpage.locator('.ui-action-allow').click()
  await mpage.waitForURL((u) => u.pathname === '/student/emotion', { timeout: 10000 }).catch(() => null)
  await mpage.waitForTimeout(1500)
  check('移动端允许后跳转情绪树洞', mpage.url().includes('/student/emotion'), mpage.url())
  const mEmoVisible = await mpage.locator('.emotion-page').isVisible().catch(() => false)
  const mCards = await mpage.locator('.emotion-page .card').count()
  const mHero = await mpage.locator('.emotion-hero').count()
  check('移动端情绪树洞正常渲染且无粉紫主视觉', mEmoVisible && mCards >= 2 && mHero === 0,
    `visible=${mEmoVisible} cards=${mCards} hero=${mHero}`)
  await mpage.screenshot({ path: `${SHOT_DIR}/emotion-after-takeover-mobile.png`, fullPage: false })

  const realMErrors = mErrors.filter((x) => !x.includes('401') && !x.includes('favicon'))
  check('移动端无 console/page error', realMErrors.length === 0, realMErrors.slice(0, 3).join(' | '))
  check('移动端访问 /api 无 4xx/5xx', mBad.length === 0, mBad.slice(0, 5).join(' | '))
} catch (e) {
  check('移动端阶段五冒烟异常', false, String(e).slice(0, 300))
}

await mctx.close()
await sctx.close()
await browser.close()

console.log(failures ? `\n${failures} FAILED` : '\nALL PASS')
process.exit(failures ? 1 : 0)
