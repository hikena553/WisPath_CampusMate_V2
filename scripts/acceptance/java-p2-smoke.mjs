// P2 端到端冒烟（Playwright）：管理端 AI 配置（服务商区块）与知识库页面经绞杀代理命中 Java。
// 用法：node scripts/acceptance/java-p2-smoke.mjs（需 Vite 5174 + Java 8081）
import { chromium } from 'playwright'

const BASE = process.env.BASE_URL || 'http://localhost:5174'
let failures = 0
function check(name, cond, detail = '') {
  console.log(`${cond ? 'PASS' : 'FAIL'} ${name}${detail ? ' :: ' + detail : ''}`)
  if (!cond) failures++
}

const browser = await chromium.launch({ headless: true })
try {
  const context = await browser.newContext({ viewport: { width: 1440, height: 900 } })
  await context.addInitScript(() => {
    try { localStorage.setItem('mian02_welcome_seen', '1') } catch {}
  })
  const page = await context.newPage()
  const events = []
  page.on('response', (resp) => {
    const url = resp.url()
    if (!url.includes('/api/')) return
    const server = (resp.headers()['server'] || '').toLowerCase()
    events.push({
      url: url.replace(BASE, ''), status: resp.status(), method: resp.request().method(),
      backend: server.includes('uvicorn') ? 'python' : 'java',
    })
  })

  await page.goto(`${BASE}/login`, { waitUntil: 'domcontentloaded', timeout: 30000 })
  await page.waitForSelector('input[placeholder="学号 / 工号"]', { timeout: 20000 })
  const agree = page.locator('input[type="checkbox"]').first()
  if (await agree.count()) await agree.check({ force: true })
  await page.fill('input[placeholder="学号 / 工号"]', 'admin')
  await page.fill('input[placeholder="密码"]', 'admin123')
  const loginPromise = page.waitForResponse((r) => r.url().includes('/api/auth/login') && r.request().method() === 'POST', { timeout: 20000 })
  await page.click('button[type="submit"].btn-primary')
  const loginResp = await loginPromise
  check('admin login via Java', loginResp.status() === 200, `status=${loginResp.status()}`)
  await page.waitForURL((u) => !u.pathname.startsWith('/login'), { timeout: 20000 })
  await page.waitForTimeout(1500)
  events.length = 0

  // ---------- /admin/ai：服务商区块 ----------
  await page.goto(`${BASE}/admin/ai`, { waitUntil: 'domcontentloaded', timeout: 30000 })
  await page.waitForSelector('.provider-card', { timeout: 20000 })
  await page.waitForTimeout(2500)
  const hasSection = await page.locator('.provider-card').isVisible()
  check('AI page provider section rendered', hasSection)
  const hasAddBtn = await page.getByRole('button', { name: /新增服务商/ }).count()
  check('provider add button present', hasAddBtn > 0, `count=${hasAddBtn}`)
  const capSelects = await page.locator('.cap-routes .el-select').count()
  check('6 capability route selectors', capSelects === 6, `count=${capSelects}`)
  const aiEvents = events.slice()
  const aiBad = aiEvents.filter((e) => e.status >= 400)
  check('admin/ai page: no 4xx/5xx', aiBad.length === 0,
    `requests=${aiEvents.length}${aiBad.length ? ' first=' + aiBad[0].method + ' ' + aiBad[0].url + ' -> ' + aiBad[0].status : ''}`)
  const providerHit = aiEvents.find((e) => e.url.startsWith('/api/admin/ai/providers'))
  check('providers API hit Java 200', !!providerHit && providerHit.status === 200 && providerHit.backend === 'java',
    JSON.stringify(providerHit))
  const agentsHit = aiEvents.find((e) => e.url.startsWith('/api/admin/agents'))
  check('agents API hit Java 200', !!agentsHit && agentsHit.status === 200 && agentsHit.backend === 'java',
    JSON.stringify(agentsHit))

  // ---------- /admin/knowledge：知识库页面 ----------
  events.length = 0
  await page.goto(`${BASE}/admin/knowledge`, { waitUntil: 'domcontentloaded', timeout: 30000 })
  await page.waitForTimeout(3500)
  const knEvents = events.slice()
  const knBad = knEvents.filter((e) => e.status >= 400)
  check('admin/knowledge page: no 4xx/5xx', knBad.length === 0,
    `requests=${knEvents.length}${knBad.length ? ' first=' + knBad[0].method + ' ' + knBad[0].url + ' -> ' + knBad[0].status : ''}`)
  const knHit = knEvents.filter((e) => e.url.startsWith('/api/admin/knowledge') && e.backend === 'java' && e.status === 200)
  check('knowledge APIs hit Java 200', knHit.length >= 2, `java_hits=${knHit.length}`)
  const knList = knHit.find((e) => e.url === '/api/admin/knowledge' || e.url.startsWith('/api/admin/knowledge?'))
  check('knowledge list via Java', !!knList, JSON.stringify(knList))

  await page.screenshot({ path: 'backend-java/logs/playwright-p2-knowledge.png', fullPage: false })
  await context.close()
} catch (e) {
  console.error('SMOKE ERROR:', e)
  failures++
} finally {
  await browser.close()
}

console.log(failures === 0 ? '\nALL PASS' : `\n${failures} FAILURE(S)`)
process.exit(failures === 0 ? 0 : 1)
