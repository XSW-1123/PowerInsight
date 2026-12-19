import { chromium } from 'playwright-core'
import { writeFileSync } from 'fs'
const CHROME = process.env.USERPROFILE + '\\AppData\\Local\\ms-playwright\\chromium-1234\\chrome-win64\\chrome.exe'
const b = await chromium.launch({ executablePath: CHROME })
const p = await b.newPage({ viewport: { width: 1600, height: 900 } })
await p.goto('http://localhost:5173/login', { waitUntil: 'networkidle' })
await p.click('text=一键演示进入'); await p.waitForTimeout(2000)
await p.goto('http://localhost:5173/defect', { waitUntil: 'networkidle' }); await p.waitForTimeout(2000)
const rows = await p.locator('.el-table__row').allInnerTexts()
await p.screenshot({ path: 'defect-sla.png' })
writeFileSync('probe.json', JSON.stringify({ rowSample: rows.slice(0, 3) }, null, 2))
await b.close()
console.log('PROBE_DONE')
