/**
 * 学生端/管理端逐页巡检脚本（收尾验收用）
 *
 * 用法：
 *   node scripts/acceptance/audit-pages.cjs student [--theme=light|dark] [--locale=zh|en]
 *   node scripts/acceptance/audit-pages.cjs admin
 *   node scripts/acceptance/audit-pages.cjs guest
 *
 * 前置：前端 5173、后端 8000 已启动；账号见 README。
 * 产物：docs/acceptance/shots/<role>/<name>.png 与 docs/acceptance/audit-<role>.json
 */
const fs = require('fs');
const path = require('path');
const { chromium } = require('playwright');

const BASE = 'http://127.0.0.1:5173';
const OUT_DIR = path.resolve(__dirname, '../../docs/acceptance/shots');
const ACCOUNTS = {
  student: { username: '2024001', password: '123456' },
  admin: { username: 'admin', password: 'admin123' },
};

const STUDENT_PAGES = [
  ['today', '/student/today'],
  ['ai', '/student/ai'],
  ['schedule', '/student/schedule'],
  ['grades', '/student/schedule?tab=grades'],
  ['leave', '/student/schedule?tab=service'],
  ['plan', '/student/schedule?tab=plan'],
  ['study', '/student/schedule?tab=study'],
  ['growth', '/student/growth'],
  ['portfolio', '/student/portfolio'],
  ['resources', '/student/news?tab=resources'],
  ['news', '/student/news'],
  ['community', '/student/community'],
  ['messages', '/student/messages'],
  ['profile', '/student/profile'],
  ['emotion', '/student/emotion'],
  ['surveys', '/student/surveys'],
  ['care', '/student/care'],
  ['materials', '/student/materials'],
  ['files', '/student/files'],
  ['feedback', '/student/feedback'],
];

const ADMIN_PAGES = [
  ['home', '/admin'],
  ['knowledge', '/admin/knowledge'],
  ['content', '/admin/content'],
  ['announcements', '/admin/announcements'],
  ['students', '/admin/students'],
  ['approvals', '/admin/approvals'],
  ['care', '/admin/care'],
  ['surveys', '/admin/surveys'],
  ['feedbacks', '/admin/feedbacks'],
  ['organizations', '/admin/organizations'],
  ['courses', '/admin/courses'],
  ['curriculum', '/admin/curriculum'],
  ['retakes', '/admin/retakes'],
  ['platforms', '/admin/platforms'],
  ['ai', '/admin/ai'],
  ['system', '/admin/system-ops'],
  ['settings', '/admin/settings'],
];

const GUEST_PAGES = [['landing', '/'], ['login', '/login'], ['download', '/download'], ['campus', '/student/campus']];

function arg(name, fallback) {
  const hit = process.argv.find((a) => a.startsWith(`--${name}=`));
  return hit ? hit.split('=')[1] : fallback;
}

async function login(page, role) {
  const acc = ACCOUNTS[role];
  if (!acc) return;
  await page.goto(BASE + '/', { waitUntil: 'domcontentloaded' });
  const ok = await page.evaluate(async (a) => {
    const r = await fetch('/api/auth/login', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(a),
    });
    const d = await r.json();
    if (!r.ok) return { ok: false, status: r.status, detail: d.detail };
    localStorage.setItem('token', d.access_token);
    if (d.user) localStorage.setItem('user', JSON.stringify(d.user));
    return { ok: true };
  }, acc);
  if (!ok.ok) throw new Error(`login failed: ${JSON.stringify(ok)}`);
}

(async () => {
  const role = process.argv[2] || 'student';
  const theme = arg('theme', 'light');
  const locale = arg('locale', 'zh');
  const pages = role === 'admin' ? ADMIN_PAGES : role === 'guest' ? GUEST_PAGES : STUDENT_PAGES;
  fs.mkdirSync(path.join(OUT_DIR, role), { recursive: true });

  const browser = await chromium.launch();
  const page = await browser.newPage({ viewport: { width: 1440, height: 900 } });
  const issues = [];
  let current = '';
  page.on('console', (m) => {
    if (m.type() === 'error') issues.push({ page: current, kind: 'console', text: m.text().slice(0, 300) });
  });
  page.on('pageerror', (e) => issues.push({ page: current, kind: 'pageerror', text: String(e).slice(0, 300) }));
  page.on('response', (r) => {
    if (r.status() >= 400 && r.url().includes('/api/')) {
      issues.push({ page: current, kind: 'http', text: `${r.status()} ${r.url()}` });
    }
  });

  await page.goto(BASE + '/', { waitUntil: 'domcontentloaded' });
  await page.evaluate(({ theme, locale }) => {
    localStorage.setItem('mian-theme', theme);
    localStorage.setItem('mian-locale', locale);
  }, { theme, locale });
  if (role !== 'guest') {
    await login(page, role);
    await page.evaluate(({ theme, locale }) => {
      localStorage.setItem('mian-theme', theme);
      localStorage.setItem('mian-locale', locale);
    }, { theme, locale });
  }

  for (const [name, url] of pages) {
    current = name;
    issues.length = 0;
    try {
      await page.goto(BASE + url, { waitUntil: 'domcontentloaded' });
      await page.waitForTimeout(2600);
      await page.evaluate(() => document.fonts?.ready);
      await page.screenshot({ path: path.join(OUT_DIR, role, `${name}.png`) });
      const meta = await page.evaluate(() => ({
        title: document.title,
        h1: document.querySelector('h1')?.innerText?.trim() || '',
        url: location.pathname + location.search,
      }));
      console.log(`[${role}] ${name} -> ${meta.url} h1=${JSON.stringify(meta.h1)} issues=${issues.length}`);
    } catch (e) {
      issues.push({ page: name, kind: 'visit', text: String(e).slice(0, 300) });
      console.log(`[${role}] ${name} FAILED ${String(e).slice(0, 120)}`);
    }
    if (issues.length) console.log('  ', JSON.stringify(issues.slice(0, 4)));
  }

  fs.writeFileSync(
    path.resolve(__dirname, `../../docs/acceptance/audit-${role}-${theme}-${locale}.json`),
    JSON.stringify(issues, null, 2),
  );
  await browser.close();
})();
