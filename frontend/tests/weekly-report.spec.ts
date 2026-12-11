import { expect, test, type Page } from '@playwright/test'
import type { Account, IssueDetail, WeeklyReport, WeeklyStats } from '../src/api'

const accounts = {
  HQ: { id: 'hq', username: 'hq', displayName: '运营总部', role: 'HQ' },
  MANAGER: { id: 'manager', username: 'manager', displayName: '周明', role: 'MANAGER' },
  STAFF: { id: 'staff', username: 'night', displayName: '林晓', role: 'STAFF' },
} satisfies Record<Exclude<Account['role'], 'SUPERVISOR'>, Account>
const north = { id: 'north', name: '北街店' }
const south = { id: 'south', name: '南街店' }
const empty = { onTimeCount: 0, lateCount: 0, missedCount: 0, pendingCount: 0, issueCount: 0, openIssueCount: 0, adHocIssueCount: 0, openAdHocIssueCount: 0 }
const northStats = { onTimeCount: 3, lateCount: 1, missedCount: 2, pendingCount: 2, issueCount: 3, openIssueCount: 1, adHocIssueCount: 4, openAdHocIssueCount: 2 }
const southStats = { ...empty, onTimeCount: 1, missedCount: 1 }
const asOf = '2026-12-10T04:15:00Z'
const weekStart = '2026-12-07'
const businessDate = '2026-12-08'
const currentReport = {
  asOf, weekStart, weekEnd: '2026-12-13', stores: [north, south],
  summary: { ...northStats, onTimeCount: 4, missedCount: 3 },
  byStore: [
    { storeId: north.id, storeName: north.name, stats: northStats },
    { storeId: south.id, storeName: south.name, stats: southStats },
  ],
  daily: ['07', '08', '09', '10', '11', '12', '13'].map(day => ({
    date: '2026-12-' + day, stats: day === '08' ? { ...northStats, onTimeCount: 4, missedCount: 3 } : empty,
  })),
  recurring: [{ title: '后门门垫异常', area: '后门', occurrences: 3, affectedStores: 1, openCount: 1, latestIssueId: 'north-issue' }],
} satisfies WeeklyReport
const issue: IssueDetail = {
  id: 'north-issue', code: 'YC-0042', title: '后门门垫异常', storeId: north.id, storeName: north.name,
  businessDate, status: 'IN_PROGRESS', assignee: accounts.STAFF, reworkRequired: false, allowedActions: [],
  source: 'INSPECTION', area: null, inspection: { id: 'check-1', itemId: 'mat', itemTitle: '后门门垫异常' },
  found: { note: '门垫翘起', attachmentId: null, by: accounts.STAFF, at: asOf },
  handover: null, handoverTargets: [], attempts: [], timeline: [],
}

async function mockReport(page: Page, role: keyof typeof accounts, response?: (url: URL) => WeeklyReport) {
  await page.route('**/api/**', async route => {
    const url = new URL(route.request().url())
    switch (url.pathname) {
      case '/api/csrf': return route.fulfill({ json: { headerName: 'X-CSRF-TOKEN', token: 'fixture-csrf' } })
      case '/api/session': return route.fulfill({ json: accounts[role] })
      case '/api/notifications/unread-count': return route.fulfill({ json: { unreadCount: 0 } })
      case '/api/workspace': return route.fulfill({ json: { businessDate, stores: [], inspections: [], issues: [] } })
      case '/api/reports/weekly':
        if (response) return route.fulfill({ json: response(url) })
        break
      case '/api/reports/weekly/export':
        return route.fulfill({ body: '周报下载测试', contentType: route.request().headers().accept?.split(',')[0] })
      case '/api/issues/north-issue': return route.fulfill({ json: issue })
    }
    throw new Error('Unexpected API request ' + url.pathname)
  })
}

test.use({ timezoneId: 'America/Los_Angeles' })

test('总部按周和门店查看统计，打开重复异常并返回原筛选', async ({ page }) => {
  await mockReport(page, 'HQ', url => {
    const storeId = url.searchParams.get('storeId')
    const date = url.searchParams.get('weekStart')
    if (date && date !== weekStart) {
      expect(date).toBe('2026-11-30')
      return { ...currentReport, weekStart: date, weekEnd: '2026-12-06', summary: empty, daily: [], recurring: [] }
    }
    if (storeId) {
      expect(storeId).toBe(north.id)
      return { ...currentReport, summary: northStats, byStore: [currentReport.byStore[0]!] }
    }
    return currentReport
  })
  await page.goto('/')
  await page.getByRole('link', { name: '门店周报', exact: true }).click()
  await expect(page.getByText('2026-12-07 至 2026-12-13')).toBeVisible()
  await expect(page.getByText('63%', { exact: true })).toBeVisible()
  await expect(page.getByText('已提交 5 / 8')).toBeVisible()
  const adHocMetric = page.locator('dl > div').filter({ has: page.getByText('随手报', { exact: true }) })
  await expect(adHocMetric.locator('dd')).toHaveText('4')
  await expect(adHocMetric).toContainText('当前未结 2')
  await expect(page.getByRole('region', { name: '门店对比' }).getByRole('columnheader', { name: '随手报未结' })).toBeVisible()
  await expect(page.getByRole('region', { name: '按日明细' }).getByRole('columnheader', { name: '随手报未结' })).toBeVisible()
  await expect(page.getByRole('region', { name: '按日明细' }).getByRole('row')).toHaveCount(8)
  await expect(page.getByRole('region', { name: '门店对比' }).getByRole('row')).toHaveCount(3)

  await page.getByRole('button', { name: '上一周' }).click()
  await expect(page).toHaveURL(/weekStart=2026-11-30/)
  await expect(page.getByText('2026-11-30 至 2026-12-06')).toBeVisible()
  await page.getByRole('button', { name: '下一周' }).click()
  await expect(page).toHaveURL(/weekStart=2026-12-07/)
  await page.getByRole('button', { name: '本周', exact: true }).click()
  await expect(page).toHaveURL(/\/reports\/weekly$/)

  await page.getByLabel('门店', { exact: true }).selectOption(north.id)
  await expect(page).toHaveURL(/storeId=north/)
  await expect(page.getByText('67%', { exact: true })).toBeVisible()
  await expect(page.getByRole('region', { name: '门店对比' }).getByRole('row')).toHaveCount(2)
  await page.getByRole('link', { name: '查看最近异常 后门门垫异常' }).click()
  await expect(page.getByRole('heading', { name: '后门门垫异常' })).toBeVisible()
  await page.getByRole('link', { name: '返回门店周报' }).click()
  await expect(page.getByLabel('门店', { exact: true })).toHaveValue(north.id)
  await expect(page.getByText('67%', { exact: true })).toBeVisible()
})

test('总部导出当前周与选中门店，切换筛选后二次导出使用新值', async ({ page }) => {
  await mockReport(page, 'HQ', url => {
    if (url.searchParams.get('weekStart') === '2026-12-03') {
      return { ...currentReport, weekStart: '2026-11-30', weekEnd: '2026-12-06' }
    }
    return currentReport
  })
  await page.goto('/reports/weekly?storeId=north')
  await expect(page.getByText('2026-12-07 至 2026-12-13')).toBeVisible()
  const firstRequest = page.waitForRequest('**/api/reports/weekly/export?*')
  const csv = page.waitForEvent('download')
  await page.getByRole('button', { name: '导出 CSV' }).click()
  expect((await csv).suggestedFilename()).toBe('weekly-report-2026-12-07.csv')
  expect(Object.fromEntries(new URL((await firstRequest).url()).searchParams)).toEqual({
    format: 'csv', weekStart: '2026-12-07', storeId: north.id,
  })
  await page.getByLabel('门店', { exact: true }).selectOption(south.id)
  await page.getByLabel('周内日期').fill('2026-12-03')
  await expect(page.getByText('2026-11-30 至 2026-12-06')).toBeVisible()
  const secondRequest = page.waitForRequest('**/api/reports/weekly/export?*')
  const excel = page.waitForEvent('download')
  await page.getByRole('button', { name: '导出 Excel' }).click()
  expect((await excel).suggestedFilename()).toBe('weekly-report-2026-11-30.xlsx')
  expect(Object.fromEntries(new URL((await secondRequest).url()).searchParams)).toEqual({
    format: 'xlsx', weekStart: '2026-11-30', storeId: south.id,
  })
})

test('店长查看本店周报，无计入任务时完成率留空', async ({ page }) => {
  const stats: WeeklyStats = { ...empty, pendingCount: 3 }
  await mockReport(page, 'MANAGER', url => {
    expect(url.searchParams.has('storeId')).toBeFalsy()
    return { ...currentReport, stores: [north], summary: stats, recurring: [] }
  })
  await page.setViewportSize({ width: 390, height: 844 })
  await page.goto('/reports/weekly?storeId=south')
  await expect(page.getByRole('heading', { name: '门店周报' })).toBeVisible()
  await expect(page.getByText(north.name, { exact: true })).toBeVisible()
  await expect(page.getByText('—', { exact: true })).toBeVisible()
  await expect(page.getByRole('heading', { name: '门店对比' })).toHaveCount(0)
  await expect(page.getByLabel('门店', { exact: true })).toHaveCount(0)
  await expect(page.getByText('所选周暂无重复异常。')).toBeVisible()
  const exportRequest = page.waitForRequest('**/api/reports/weekly/export?*')
  const download = page.waitForEvent('download')
  await page.getByRole('button', { name: '导出 CSV' }).click()
  expect((await download).suggestedFilename()).toBe('weekly-report-2026-12-07.csv')
  expect(Object.fromEntries(new URL((await exportRequest).url()).searchParams)).toEqual({ format: 'csv', weekStart })
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true)
})

test('店员直接访问门店周报时显示权限提示', async ({ page }) => {
  await mockReport(page, 'STAFF')
  await page.goto('/reports/weekly')
  await expect(page.getByRole('alert')).toContainText('总部和店长可以查看门店周报')
  await expect(page.getByRole('link', { name: '门店周报', exact: true })).toHaveCount(0)
})
