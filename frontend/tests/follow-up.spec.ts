import { expect, test } from '@playwright/test'
import type { Account, FollowUpIssue, FollowUpQueue, FollowUpStore, IssueDetail } from '../src/api'

const asOf = '2026-12-10T04:15:00Z'
const businessDate = '2026-12-08'
const north: FollowUpStore = {
  storeId: 'north', storeName: '北街店', storeZoneId: 'Asia/Shanghai',
  openCount: 31, overdueCount: 31, awaitingAcceptance: 0, inProgress: 31, awaitingReview: 0, maxOverdueMinutes: 1495,
}
const south: FollowUpStore = {
  storeId: 'south', storeName: '南街店', storeZoneId: 'Asia/Shanghai',
  openCount: 1, overdueCount: 0, awaitingAcceptance: 0, inProgress: 0, awaitingReview: 1, maxOverdueMinutes: 0,
}
const owner = { id: 'staff-1', displayName: '林晓' }
const accounts = {
  HQ: { id: 'hq', username: 'hq', displayName: '运营总部', role: 'HQ' },
  MANAGER: { id: 'manager', username: 'manager', displayName: '周明', role: 'MANAGER' },
  STAFF: { ...owner, username: 'night', role: 'STAFF' },
} satisfies Record<Exclude<Account['role'], 'SUPERVISOR'>, Account>
const first: FollowUpIssue = {
  id: 'north-issue', source: 'INSPECTION', code: 'YC-0042', title: '后门门垫异常', storeId: north.storeId, storeName: north.storeName,
  storeZoneId: north.storeZoneId, businessDate, status: 'IN_PROGRESS', assignee: owner,
  dueAt: '2026-12-09T03:20:00Z', overdue: true, overdueMinutes: 1495,
}
const second: FollowUpIssue = {
  id: 'south-issue', source: 'AD_HOC', code: 'YC-0043', title: '烘干设备复核', storeId: south.storeId, storeName: south.storeName,
  storeZoneId: south.storeZoneId, businessDate, status: 'AWAITING_REVIEW', assignee: owner,
  dueAt: '2026-12-10T06:00:00Z', overdue: false, overdueMinutes: 0,
}
const csrf = { headerName: 'X-CSRF-TOKEN', token: 'fixture-csrf' }
const workspace = { businessDate, stores: [], inspections: [], issues: [] }

test('总部查看各店逾期积压，按页和状态筛选', async ({ page }) => {
  const all = [first, ...Array.from({ length: 30 }, (_, index) => ({
    ...first, id: `north-${index}`, code: `YC-01${index}`, title: `北街待处理 ${index}`,
  })), second]

  await page.route('**/api/**', async (route) => {
    const url = new URL(route.request().url())
    if (url.pathname === '/api/csrf') return route.fulfill({ json: csrf })
    if (url.pathname === '/api/session') return route.fulfill({ json: accounts.HQ })
    if (url.pathname === '/api/workspace') return route.fulfill({ json: workspace })
    expect(url.pathname).toBe('/api/follow-up')
    const store = url.searchParams.get('storeId')
    const status = url.searchParams.get('status')
    const overdueOnly = url.searchParams.get('overdueOnly') === 'true'
    const pageNumber = Number(url.searchParams.get('page'))
    const filtered = all.filter(issue => (!store || issue.storeId === store) && (!status || issue.status === status)
      && (!overdueOnly || issue.overdue))
    const pageSize = 30
    const queue: FollowUpQueue = {
      asOf, stores: [north, south], total: filtered.length, page: pageNumber, pageSize,
      issues: filtered.slice((pageNumber - 1) * pageSize, pageNumber * pageSize),
    }
    return route.fulfill({ json: queue })
  })

  await page.goto('/')
  await page.getByRole('link', { name: '异常跟进', exact: true }).click()
  await expect(page.getByRole('heading', { name: '各店积压' })).toBeVisible()
  await expect(page.getByText('最长逾期 1 天')).toBeVisible()
  await expect(page.getByRole('heading', { name: second.title })).toHaveCount(0)
  await expect(page.getByRole('heading', { name: first.title })).toBeVisible()
  await page.getByRole('button', { name: '下一页' }).click()
  await expect(page.getByText('第 2 / 2 页')).toBeVisible()
  await expect(page.getByRole('heading', { name: '北街待处理 29' })).toBeVisible()

  await page.getByLabel('门店', { exact: true }).selectOption('south')
  await expect(page.getByText('当前筛选条件下暂无逾期异常')).toBeVisible()
  await page.getByLabel('仅看逾期').uncheck()
  await page.getByLabel('处理状态').selectOption('AWAITING_REVIEW')
  await expect(page.getByRole('heading', { name: second.title })).toBeVisible()
  await expect(page.getByText(/YC-0043 · 随手报 · 南街店/)).toBeVisible()
  await expect(page.getByRole('heading', { name: north.storeName })).toBeVisible()
  await expect(page.getByText('负责人 林晓 · 截止 2026/12/10 14:00')).toBeVisible()
})

test('本店店长在原单添加跟进备注并保留队列筛选', async ({ page }) => {
  const readingIssue: FollowUpIssue = { ...first, title: '冷冻柜温度超限', severity: 'CRITICAL' }
  const detail: IssueDetail = {
    ...readingIssue, area: null, reworkRequired: false, allowedActions: ['REASSIGN', 'FOLLOW_UP'],
    inspection: { id: 'check-1', itemId: 'freezer', itemTitle: '冷冻柜温度', reading: '-17.999', unit: '°C', minValue: '-25', maxValue: '-18' },
    found: { note: '复测仍高于上限', attachmentId: null, by: owner, at: '2026-12-08T03:20:00Z' },
    handover: null, handoverTargets: [], attempts: [], timeline: [],
    reassignmentTargets: [{ accountId: 'staff-2', displayName: '李晨', shiftId: 'day', shiftName: '白班' }],
  }

  await page.route('**/api/**', async (route) => {
    const request = route.request()
    const url = new URL(request.url())
    if (url.pathname === '/api/csrf') return route.fulfill({ json: csrf })
    if (url.pathname === '/api/session') return route.fulfill({ json: accounts.MANAGER })
    if (url.pathname === '/api/notifications/unread-count') return route.fulfill({ json: { unreadCount: 0 } })
    if (url.pathname === '/api/workspace') return route.fulfill({ json: workspace })
    if (url.pathname === '/api/follow-up') {
      expect(url.searchParams.has('storeId')).toBeFalsy()
      expect(url.searchParams.get('status')).toBe('IN_PROGRESS')
      const queue: FollowUpQueue = { asOf, stores: [north], issues: [readingIssue], total: 1, page: 1, pageSize: 30 }
      return route.fulfill({ json: queue })
    }
    if (url.pathname === '/api/issues/north-issue') return route.fulfill({ json: detail })
    expect(url.pathname).toBe('/api/issues/north-issue/follow-ups')
    expect(request.method()).toBe('POST')
    expect(request.headers()['x-csrf-token']).toBe(csrf.token)
    expect(request.postDataJSON()).toEqual({ note: '维修后请复测温度并上传照片' })
    detail.timeline.push({ type: 'FOLLOW_UP_NOTED', by: accounts.MANAGER, at: asOf, note: request.postDataJSON().note })
    return route.fulfill({ json: detail })
  })

  await page.setViewportSize({ width: 390, height: 844 })
  await page.goto('/follow-up?status=IN_PROGRESS')
  await expect(page.getByRole('heading', { name: '本店积压' })).toBeVisible()
  await expect(page.getByLabel('门店', { exact: true })).toHaveCount(0)
  await expect(page.getByText('等级 严重')).toBeVisible()
  await page.getByRole('link', { name: '查看并跟进' }).click()
  await expect(page.getByText('处理截止')).toBeVisible()
  await expect(page.getByText('严重', { exact: true })).toBeVisible()
  await expect(page.getByText('原读数', { exact: true })).toBeVisible()
  await expect(page.getByText('-17.999 °C', { exact: true })).toBeVisible()
  await expect(page.getByText('-25 至 -18 °C', { exact: true })).toBeVisible()
  await expect(page.getByRole('button', { name: '转派异常' })).toBeVisible()
  await page.getByRole('button', { name: '记录跟进' }).click()
  const dialog = page.getByRole('dialog', { name: '记录跟进' })
  await dialog.getByLabel('跟进备注').fill('  维修后请复测温度并上传照片  ')
  await dialog.getByRole('button', { name: '保存跟进' }).click()
  await expect(page.getByText('店长跟进', { exact: true })).toBeVisible()
  await expect(page.getByText('维修后请复测温度并上传照片')).toBeVisible()
  await expect(page.getByText('处理截止')).toBeVisible()
  await page.getByRole('link', { name: '返回异常跟进' }).click()
  await expect(page.getByLabel('处理状态')).toHaveValue('IN_PROGRESS')
})

test('店员直接打开异常跟进页会看到权限提示', async ({ page }) => {
  await page.route('**/api/**', async (route) => {
    const path = new URL(route.request().url()).pathname
    if (path === '/api/csrf') return route.fulfill({ json: csrf })
    if (path === '/api/session') return route.fulfill({ json: accounts.STAFF })
    if (path === '/api/notifications/unread-count') return route.fulfill({ json: { unreadCount: 0 } })
    expect(path).toBe('/api/workspace')
    return route.fulfill({ json: workspace })
  })
  await page.goto('/follow-up')
  await expect(page.getByRole('alert')).toContainText('总部和店长可以查看异常跟进')
  await expect(page.getByRole('link', { name: '异常跟进', exact: true })).toHaveCount(0)
})
