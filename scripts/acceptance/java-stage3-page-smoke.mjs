// 阶段三页面冒烟（Playwright）：多身份注册 / 学校管理 / 企业工作台 / 资讯源学校字段
// 1) 注册页：三种身份卡片；学生切换学校（本校有院系 → 外校隐藏院系）；校外身份表单；
//    企业身份真实注册 → 自动进入企业工作台；
// 2) 企业工作台：公司信息 / 投递统计 / 外派占位 / 编辑企业资料；
// 3) 管理端：学校管理列表（内置标识）→ 新增 → 删除；内容管理资讯源弹窗「归属学校」字段。
// 测试注册的企业账号会在结束时清理。
//
// 用法：BASE_URL=http://localhost:5173 node scripts/acceptance/java-stage3-page-smoke.mjs
import { chromium } from 'playwright'
import { existsSync, mkdirSync } from 'node:fs'
import { execFileSync } from 'node:child_process'

const BASE = process.env.BASE_URL || 'http://localhost:5173'
const SHOT_DIR = 'logs/stage3-page-smoke'
mkdirSync(SHOT_DIR, { recursive: true })
const REDIS = 'D:/Redis/Redis-8.0.1/redis-cli.exe'
const PY = 'C:/Users/29199/.workbuddy/binaries/python/envs/default/Scripts/python.exe'
const TS = String(Date.now()).slice(-8)
const createdPhones = []

let failures = 0
function check(name, cond, detail = '') {
  console.log(`${cond ? 'PASS' : 'FAIL'} ${name}${detail ? ' :: ' + detail : ''}`)
  if (!cond) failures++
}

function redisGet(key) {
  for (let i = 0; i < 5; i++) {
    const v = execFileSync(REDIS, ['-p', '6379', 'GET', key], { encoding: 'utf8' }).trim()
    if (v) return v
  }
  return ''
}

function cleanupUsers(phones) {
  if (!phones.length) return
  const py = [
    'import re, sys, pymysql',
    'from pathlib import Path',
    'env = {}',
    "for line in (Path(r'D:/StudyNote/Mian02/backend/.env')).read_text(encoding='utf-8').splitlines():",
    "    if '=' in line and not line.strip().startswith('#'):",
    "        k, v = line.split('=', 1); env[k.strip()] = v.strip().strip('\"').strip(\"'\")",
    "m = re.match(r'mysql\\+pymysql://([^:]+):([^@]+)@([^:/]+):(\\d+)/([^?]+)', env['DATABASE_URL'])",
    "u, p, h, port, db = m.groups()",
    "c = pymysql.connect(host=h, port=int(port), user=u, password=p, database=db.split('?')[0], charset='utf8mb4', autocommit=True)",
    'for ph in sys.argv[1:]:',
    '    with c.cursor() as cur:',
    "        cur.execute('DELETE FROM users WHERE phone=%s OR username=%s', (ph, ph))",
    'c.close()',
  ].join('\n')
  execFileSync(PY, ['-c', py, ...phones], { encoding: 'utf8' })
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
  await page.waitForTimeout(1000)
}

const exeCandidates = [
  process.env.CHROME_PATH,
  'C:/Users/29199/AppData/Local/ms-playwright/chromium-1223/chrome-win64/chrome.exe',
  'C:/Program Files/Google/Chrome/Application/chrome.exe',
  'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe',
].filter(Boolean)
const executablePath = exeCandidates.find((p) => existsSync(p))
const browser = await chromium.launch({ headless: true, ...(executablePath ? { executablePath } : {}) })

try {
  // ==================== 1. 注册页：身份选择 / 学校联动 / 企业注册 ====================
  const rctx = await browser.newContext({ viewport: { width: 1440, height: 960 } })
  await rctx.addInitScript(() => { try { localStorage.setItem('mian02_welcome_seen', '1') } catch {} })
  const rpage = await rctx.newPage()
  const rErrors = []
  const rBad = []
  rpage.on('console', (m) => { if (m.type() === 'error') rErrors.push(m.text()) })
  rpage.on('pageerror', (e) => rErrors.push(String(e)))
  rpage.on('response', (r) => {
    if (r.url().includes('/api/') && r.status() >= 400) {
      rBad.push(`${r.status()} ${r.request().method()} ${r.url()}`)
    }
  })
  let lastCaptchaId = ''
  rpage.on('response', async (r) => {
    if (r.url().includes('/api/auth/captcha') && r.request().method() === 'GET') {
      try { lastCaptchaId = (await r.json()).captcha_id || '' } catch {}
    }
  })

  await rpage.goto(`${BASE}/register`, { waitUntil: 'domcontentloaded', timeout: 30000 })
  await rpage.waitForSelector('.role-card', { timeout: 20000 })
  const roleCards = rpage.locator('.role-card')
  check('注册页展示三种身份卡片', (await roleCards.count()) === 3, `count=${await roleCards.count()}`)
  check('身份卡片含学生 / 校外人员 / 企业',
    (await rpage.locator('.role-card[data-role="student"]').innerText()).includes('学生')
    && (await rpage.locator('.role-card[data-role="external"]').innerText()).includes('校外人员')
    && (await rpage.locator('.role-card[data-role="enterprise"]').innerText()).includes('企业'))
  await rpage.screenshot({ path: `${SHOT_DIR}/01-register-roles.png` })

  // 学生：默认本校（有院系）→ 切换外校后隐藏院系字段
  await rpage.locator('.role-card[data-role="student"]').click()
  await rpage.waitForSelector('#reg-account', { timeout: 10000 })
  check('学生注册表单展示学号与学校', await rpage.locator('#reg-account').isVisible())
  const schoolField = rpage.locator('.field').filter({ has: rpage.locator('label.field-label', { hasText: /^学校/ }) })
  check('学生默认学校为绵阳城市学院', (await schoolField.innerText()).includes('绵阳城市学院'), (await schoolField.innerText()).slice(0, 40))
  check('本校（有院系数据）显示学院字段', (await rpage.locator('label.field-label', { hasText: /^学院/ }).count()) > 0)
  await schoolField.locator('.rs-trigger').click()
  await rpage.locator('.rs-option', { hasText: '西南科技大学' }).click()
  await rpage.waitForTimeout(400)
  check('切换外校后隐藏学院字段', (await rpage.locator('label.field-label', { hasText: /^学院/ }).count()) === 0)
  check('切换外校后提示无需选择院系', (await rpage.locator('.role-tip').innerText()).includes('院系'))
  await rpage.screenshot({ path: `${SHOT_DIR}/02-register-student-school.png` })

  // 校外人员表单
  await rpage.locator('.role-back').click()
  await rpage.waitForSelector('.role-card[data-role="external"]', { timeout: 10000 })
  await rpage.locator('.role-card[data-role="external"]').click()
  await rpage.waitForSelector('.reg-form', { timeout: 10000 })
  check('校外人员注册不显示学号输入', (await rpage.locator('#reg-account').count()) === 0)
  const extText = await rpage.locator('.reg-form').innerText()
  check('校外人员手机号作为登录账号提示', extText.includes('将作为登录账号') && extText.includes('学历'))
  await rpage.screenshot({ path: `${SHOT_DIR}/03-register-external.png` })

  // 企业身份真实注册 → 进入企业工作台
  await rpage.locator('.role-back').click()
  await rpage.waitForSelector('.role-card[data-role="enterprise"]', { timeout: 10000 })
  await rpage.locator('.role-card[data-role="enterprise"]').click()
  await rpage.waitForSelector('#reg-company', { timeout: 10000 })
  const company = `页面冒烟企业${TS}`
  const entPhone = `135${TS}${Math.floor(Math.random() * 10)}`
  createdPhones.push(entPhone)
  await rpage.fill('#reg-name', '页面冒烟联系人')
  await rpage.fill('#reg-company', company)
  await rpage.fill('#reg-password', 'PageSmoke1')
  await rpage.fill('#reg-confirm', 'PageSmoke1')
  await rpage.fill('#reg-phone', entPhone)
  for (let i = 0; i < 20 && !lastCaptchaId; i++) await rpage.waitForTimeout(150)
  const code = redisGet(`auth:captcha:${lastCaptchaId}`)
  await rpage.fill('#reg-captcha', code)
  const regResp = rpage.waitForResponse(
    (r) => r.url().includes('/api/auth/register') && r.request().method() === 'POST',
    { timeout: 20000 },
  )
  await rpage.locator('.submit-btn').click()
  const rr = await regResp
  const regBody = await rr.json().catch(() => ({}))
  check('企业身份通过注册页提交成功', rr.status() === 200 && regBody?.user?.role === 'enterprise',
    `status=${rr.status()} role=${regBody?.user?.role || '?'}`)
  await rpage.waitForURL((u) => u.pathname.startsWith('/enterprise'), { timeout: 15000 }).catch(() => null)
  check('企业注册后跳转企业工作台', rpage.url().includes('/enterprise'), rpage.url())

  await rpage.waitForFunction(
    (c) => (document.querySelector('.ent-brand h1')?.textContent || '').includes(c),
    company,
    { timeout: 15000 },
  ).catch(() => null)
  const entHeading = await rpage.locator('.ent-brand h1').innerText().catch(() => '')
  check('企业工作台展示企业名称与联系人', entHeading.includes(company) && (await rpage.locator('.ent-brand p').innerText()).includes('页面冒烟联系人'),
    entHeading)
  const entBody = await rpage.locator('.ent-page').innerText()
  check('企业工作台展示投递统计与外派占位', entBody.includes('收到投递') && entBody.includes('外派') && entBody.includes('投递状态分布'))
  const statCount = await rpage.locator('.ent-stat').count()
  check('企业工作台统计卡 4 项', statCount === 4, `count=${statCount}`)
  await rpage.screenshot({ path: `${SHOT_DIR}/04-enterprise-workbench.png` })

  // 编辑企业资料
  await rpage.getByRole('button', { name: /编辑企业资料/ }).click()
  await rpage.waitForSelector('.el-dialog', { timeout: 10000 })
  await rpage.fill('.el-dialog input[placeholder="请输入联系人姓名"]', '更新联系人')
  const saveResp = rpage.waitForResponse((r) => r.url().includes('/api/enterprise/profile') && r.request().method() === 'PUT', { timeout: 15000 })
  await rpage.locator('.el-dialog').getByRole('button', { name: '保存' }).click()
  const sr = await saveResp
  check('企业工作台可保存资料', sr.status() === 200, `status=${sr.status()}`)
  await rpage.waitForTimeout(800)
  check('保存后页面联系人已更新', (await rpage.locator('.ent-brand p').innerText()).includes('更新联系人'))
  const realRBad = rBad.filter((s) => !s.includes('/api/auth/me') && !s.includes('/api/enterprise/profile'))
  check('企业工作台正常流程无 4xx/5xx 接口', realRBad.length === 0, realRBad.slice(0, 3).join(' | '))
  // 注册前页面可能做一次未登录探活（401），浏览器会据此打印加载失败，属预期噪音
  const realRErrors = rErrors.filter((s) => !s.includes('favicon') && !/401/.test(s))
  check('企业工作台无控制台报错', realRErrors.length === 0, realRErrors.slice(0, 2).join(' | '))
  await rctx.close()

  // ==================== 2. 管理端：学校管理 / 资讯源学校字段 ====================
  const actx = await browser.newContext({ viewport: { width: 1440, height: 960 } })
  await actx.addInitScript(() => { try { localStorage.setItem('mian02_welcome_seen', '1') } catch {} })
  const apage = await actx.newPage()
  const aErrors = []
  apage.on('console', (m) => { if (m.type() === 'error') aErrors.push(m.text()) })
  apage.on('pageerror', (e) => aErrors.push(String(e)))
  await login(apage, 'admin', 'admin123')
  aErrors.length = 0

  await apage.goto(`${BASE}/admin/schools`, { waitUntil: 'domcontentloaded', timeout: 30000 })
  await apage.waitForSelector('.schools-page', { timeout: 20000 })
  await apage.waitForTimeout(1200)
  const schoolText = await apage.locator('.schools-page').innerText()
  check('学校管理页正常渲染', schoolText.includes('学校管理') && schoolText.includes('绵阳城市学院'))
  check('学校管理页展示内置标识与用户数', schoolText.includes('内置') && schoolText.includes('覆盖用户'))
  const statValues = await apage.locator('.stat-value').allInnerTexts()
  check('学校管理统计卡渲染', statValues.length === 4, statValues.join(','))
  await apage.screenshot({ path: `${SHOT_DIR}/05-admin-schools.png` })

  // 新增 → 删除学校
  const newName = `页面冒烟大学${TS}`
  const newCode = `pg${TS}`
  await apage.getByRole('button', { name: /新增学校/ }).click()
  await apage.waitForSelector('.el-dialog', { timeout: 10000 })
  await apage.fill('.el-dialog input[placeholder="如：西南科技大学"]', newName)
  await apage.fill('.el-dialog input[placeholder*="小写字母"]', newCode)
  await apage.fill('.el-dialog input[placeholder="如：绵阳"]', '绵阳')
  const createResp = apage.waitForResponse((r) => r.url().includes('/api/admin/schools') && r.request().method() === 'POST', { timeout: 15000 })
  await apage.locator('.el-dialog').getByRole('button', { name: '保存' }).click()
  const cr = await createResp
  check('管理端新增学校成功', cr.status() === 200, `status=${cr.status()}`)
  await apage.waitForTimeout(1000)
  const afterAdd = await apage.locator('.schools-page').innerText()
  check('学校列表出现新建学校', afterAdd.includes(newName), newName)

  const row = apage.locator('.el-table__row', { hasText: newName }).first()
  await row.getByRole('button', { name: '删除' }).click()
  await apage.waitForSelector('.el-message-box', { timeout: 10000 })
  const delResp = apage.waitForResponse((r) => /\/api\/admin\/schools\/\d+$/.test(new URL(r.url()).pathname) && r.request().method() === 'DELETE', { timeout: 15000 })
  await apage.locator('.el-message-box').getByRole('button', { name: '确定' }).click()
  const dr = await delResp
  check('管理端删除学校成功', dr.status() === 200, `status=${dr.status()}`)
  await apage.waitForTimeout(1000)
  check('删除后学校从列表消失', !(await apage.locator('.schools-page').innerText()).includes(newName))
  await apage.screenshot({ path: `${SHOT_DIR}/06-admin-schools-crud.png` })

  // 内容管理 → 资讯源弹窗「归属学校」
  await apage.goto(`${BASE}/admin/content?tab=sources`, { waitUntil: 'domcontentloaded', timeout: 30000 })
  await apage.waitForTimeout(1500)
  await apage.getByRole('button', { name: /新增资讯源/ }).click()
  await apage.waitForSelector('.el-dialog', { timeout: 10000 })
  const dlgText = await apage.locator('.el-dialog').last().innerText()
  check('资讯源弹窗包含归属学校配置', dlgText.includes('归属学校') && dlgText.includes('通用源'))
  await apage.screenshot({ path: `${SHOT_DIR}/07-feed-source-school-field.png` })
  const adminConsoleErrors = aErrors.filter((s) => !s.includes('favicon'))
  check('管理端页面无控制台报错', adminConsoleErrors.length === 0, adminConsoleErrors.slice(0, 2).join(' | '))
  await actx.close()
} finally {
  await browser.close()
  try {
    cleanupUsers(createdPhones)
    console.log('cleaned test enterprise users:', createdPhones.join(','))
  } catch (e) {
    console.log('cleanup failed:', String(e).slice(0, 200))
  }
}

console.log(`\n== STAGE3 PAGE SMOKE: ${failures === 0 ? 'ALL PASS' : failures + ' FAILED'} ==`)
process.exit(failures === 0 ? 0 : 1)
