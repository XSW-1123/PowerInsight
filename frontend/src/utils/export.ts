/** 前端 CSV 导出：无需后端改动，浏览器直接下载。 */

function escapeCell(value: unknown): string {
  if (value === null || value === undefined) return ''
  let s = String(value)
  // 防 CSV 公式注入：Excel 会把以 = + - @ 开头的单元格当公式执行
  if (/^[=+\-@]/.test(s)) s = `'` + s
  // 含逗号、引号或换行时用双引号包裹，并转义内部引号
  if (/[",\n\r]/.test(s)) return `"${s.replace(/"/g, '""')}"`
  return s
}

/**
 * 导出为 CSV 文件。
 *
 * @param filename 文件名（不含扩展名）
 * @param headers  表头，形如 `[{ key: 'deviceCode', label: '设备编号' }]`
 * @param rows     数据行
 */
export function exportCsv(
  filename: string,
  headers: Array<{ key: string; label: string }>,
  rows: Array<Record<string, unknown>>
): void {
  const head = headers.map(h => escapeCell(h.label)).join(',')
  const body = rows
    .map(row => headers.map(h => escapeCell(row[h.key])).join(','))
    .join('\r\n')
  // 加 BOM，保证 Excel 正确识别 UTF-8 中文
  const content = `\uFEFF${head}\r\n${body}`
  const blob = new Blob([content], { type: 'text/csv;charset=utf-8;' })
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = `${filename}-${new Date().toISOString().slice(0, 10)}.csv`
  document.body.appendChild(a)
  a.click()
  document.body.removeChild(a)
  URL.revokeObjectURL(url)
}