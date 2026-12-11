import { expect, test, type Page } from '@playwright/test'
import type { Account, IssueArchive, IssueArchiveEntry, IssueDetail } from '../src/api'

const hq: Account = { id: 'hq', username: 'hq', displayName: '运营总部', role: 'HQ' }
const manager: Account = { id: 'manager', username: 'manager', displayName: '北街店长', role: 'MANAGER' }
const staff: Account = { id: 'night', username: 'night', displayName: '夜班店员', role: 'STAFF' }
const at = '2026-12-10T14:00:00Z'
const businessDate = '2026-12-10'
const north = { id: 'north', name: '北街店' }
const south = { id: 'south', name: '南街店' }
const csrf = { token: 'fixture-csrf', headerName: 'X-CSRF-TOKEN' }
const image = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVQIHWP4z8DwHwAFgAI/ScLttAAAAABJRU5ErkJggg==', 'base64')
const first: IssueArchiveEntry = {
  id: 'ice', code: 'YC-0042', title: '冷冻柜温度超限', area: '后厨', storeId: north.id, storeName: north.name,
  storeZoneId: 'Asia/Shanghai', businessDate, foundAt: at, severity: 'CRITICAL', source: 'INSPECTION', status: 'CLOSED',
}
const second: IssueArchiveEntry = {
  ...first, id: 'floor', code: 'YC-0043', title: '前厅积水', area: '前厅', storeId: south.id, storeName: south.name,
  severity: 'NORMAL', source: 'AD_HOC', status: 'IN_PROGRESS',
}
const ice: IssueDetail = {
  ...first, assignee: staff, reworkRequired: false, allowedActions: [], dueAt: '2026-12-10T16:00:00Z',
  inspection: { id: 'check', itemId: 'temperature', itemTitle: '冷冻柜温度', reading: '-17.999', unit: '°C', minValue: '-25', maxValue: '-18' },
  found: { by: staff, at, note: '温度超限', attachmentId: 'found-photo' },
  handover: null, handoverTargets: [],
  attempts: [
    { id: 'a2', sequence: 2, submittedAt: '2026-12-10T15:00:00Z', submittedBy: staff, note: '已更换温控器', attachmentId: 'fix-2',
      review: { decision: 'APPROVE', reason: '复测正常', reviewedBy: manager, reviewedAt: '2026-12-10T15:15:00Z' } },
    { id: 'a1', sequence: 1, submittedAt: '2026-12-10T14:15:00Z', submittedBy: staff, note: '已调整温控', attachmentId: 'fix-1',
      review: { decision: 'RETURN', reason: '复测仍超限', reviewedBy: manager, reviewedAt: '2026-12-10T14:30:00Z' } },
  ],
  timeline: [
    { type: 'CREATED', by: staff, at, note: '记录冰柜读数' },
    { type: 'HANDOVER_REQUESTED', by: staff, at, note: '交给下一班复测' },
    { type: 'RETURNED', by: manager, at, note: '整改退回' },
    { type: 'CLOSED', by: manager, at, note: '店长确认复测结果' },
  ],
}
const floor: IssueDetail = {
  ...ice, ...second, inspection: null, found: { by: staff, at, note: '前厅积水待处理', attachmentId: null }, attempts: [], timeline: [],
}

async function fixture(page: Page, account: Account = hq) {
  let releasePhoto: () => void = () => {}
  const state = {
    account, reportInputs: [] as string[][], archiveQueries: [] as Record<string, string>[], holdPhoto: Promise.resolve(), failPhoto: false,
    extraIssues: [] as IssueArchiveEntry[],
    holdLastPhoto() { this.holdPhoto = new Promise<void>(resolve => { releasePhoto = resolve }) },
    releaseLastPhoto() { releasePhoto() },
  }
  await page.route('**/api/**', async route => {
    const request = route.request()
    const url = new URL(request.url())
    switch (url.pathname) {
      case '/api/session': return route.fulfill({ json: state.account })
      case '/api/csrf': return route.fulfill({ json: csrf })
      case '/api/workspace': return route.fulfill({ json: { businessDate, stores: [], inspections: [], issues: [] } })
      case '/api/notifications/unread-count': return route.fulfill({ json: { unreadCount: 0 } })
      case '/api/issues/ice': return route.fulfill({ json: ice })
      case '/api/issue-archive': {
        expect(state.account.role).not.toBe('STAFF')
        state.archiveQueries.push(Object.fromEntries(url.searchParams))
        const narrowed = state.account.role === 'MANAGER' || url.searchParams.has('q')
        const page = Number(url.searchParams.get('page') || '1')
        const issues = narrowed ? [first] : [first, second, ...state.extraIssues]
        const result: IssueArchive = {
          stores: state.account.role === 'MANAGER' ? [north] : [north, south],
          issues: issues.slice((page - 1) * 30, page * 30), total: issues.length, page, pageSize: 30,
        }
        return route.fulfill({ json: result })
      }
      case '/api/issue-archive/report': {
        expect(state.account.role).not.toBe('STAFF')
        expect(request.method()).toBe('POST')
        expect(request.headers()['x-csrf-token']).toBe(csrf.token)
        const ids: string[] = request.postDataJSON().issueIds
        state.reportInputs.push(ids)
        return route.fulfill({ json: { asOf: at, issues: ids.map(id => id === ice.id ? ice : floor) } })
      }
    }
    if (url.pathname.startsWith('/api/attachments/')) {
      if (url.pathname.includes('/fix-2/')) {
        await state.holdPhoto
        if (state.failPhoto) return route.fulfill({ status: 404, headers: { 'Cache-Control': 'no-store' } })
      }
      return route.fulfill({ body: image, contentType: 'image/png', headers: { 'Cache-Control': 'no-store' } })
    }
    throw new Error('Unexpected API request ' + url.pathname)
  })
  return state
}

test('总部按营业日和异常条件筛选档案，从原单进入单条整改报告', async ({ page }) => {
  const state = await fixture(page)
  await page.goto('/')
  await page.getByRole('link', { name: '异常档案', exact: true }).click()
  await expect(page.getByRole('heading', { name: '异常档案' })).toBeVisible()
  const filters = page.getByRole('form', { name: '档案筛选' })
  await filters.getByLabel('门店', { exact: true }).selectOption('north')
  await filters.getByLabel('起始营业日').fill(businessDate)
  await filters.getByLabel('结束营业日').fill(businessDate)
  await filters.getByLabel('处理状态').selectOption('CLOSED')
  await filters.getByLabel('来源').selectOption({ label: '检查发现' })
  await filters.getByLabel('异常等级').selectOption('CRITICAL')
  await filters.getByLabel('搜索关键词').fill('  冷冻柜  ')
  await filters.getByRole('button', { name: '查询' }).click()
  await expect(page.getByText('共 1 单')).toBeVisible()
  expect(state.archiveQueries.at(-1)).toEqual({
    storeId: 'north', from: businessDate, through: businessDate, status: 'CLOSED', source: 'INSPECTION', severity: 'CRITICAL', q: '冷冻柜',
  })

  await page.getByRole('link', { name: '查看异常单' }).click()
  await page.getByRole('link', { name: '查看整改报告' }).click()
  await expect(page.getByRole('heading', { name: '异常整改报告', exact: true })).toBeVisible()
  await expect(page.getByRole('heading', { name: `${first.code} · ${first.title}` })).toBeVisible()
  expect(state.reportInputs).toEqual([[first.id]])
  await page.getByRole('link', { name: /返回异常单/ }).click()
  await page.getByRole('link', { name: /返回异常档案/ }).click()
  await expect(filters.getByLabel('搜索关键词')).toHaveValue('冷冻柜')
  await expect(filters.getByLabel('起始营业日')).toHaveValue(businessDate)
})

test('批量报告保留提交顺序，等待三张照片，失败时阻止原生打印并可重试', async ({ page }) => {
  const state = await fixture(page)
  await page.addInitScript(() => {
    window.print = () => { document.body.dataset.printCalled = 'true' }
  })
  await page.goto('/issue-archive')
  const batch = page.getByRole('button', { name: '查看所选报告' })
  await expect(batch).toBeDisabled()
  await page.getByRole('checkbox', { name: '选择异常 YC-0043' }).check()
  await page.getByRole('checkbox', { name: '选择异常 YC-0042' }).check()
  state.failPhoto = true
  state.holdLastPhoto()
  await batch.click()
  const report = page.locator('.report-sheet')
  await expect(report.getByRole('heading', { level: 2 })).toHaveText([`${second.code} · ${second.title}`, `${first.code} · ${first.title}`])
  expect(state.reportInputs).toEqual([[second.id, first.id]])
  const print = page.getByRole('button', { name: '打印／另存 PDF' })
  await expect(page.getByText('正在加载报告照片（2 / 3）…')).toBeVisible()
  await expect(print).toBeDisabled()
  await page.emulateMedia({ media: 'print' })
  await expect(report.first()).toBeHidden()
  await expect(page.getByText(/^报告暂不可打印/)).toBeVisible()
  await page.emulateMedia({ media: 'screen' })

  state.releaseLastPhoto()
  await expect(page.getByRole('alert')).toContainText('已登记的照片无法读取')
  await expect(print).toBeDisabled()
  await page.emulateMedia({ media: 'print' })
  await expect(report.first()).toBeHidden()
  await expect(page.getByText(/^报告暂不可打印/)).toBeVisible()
  await page.emulateMedia({ media: 'screen' })

  state.failPhoto = false
  await page.getByRole('button', { name: '重新读取报告' }).click()
  const illustrated = report.last()
  await expect(print).toBeEnabled()
  await expect(illustrated.getByRole('img')).toHaveCount(3)
  await expect(illustrated.getByRole('heading', { level: 4 })).toHaveText(['第 1 轮整改', '第 2 轮整改'])
  for (const name of ['发现照', '第 1 轮整改照', '第 2 轮整改照']) {
    const photo = illustrated.getByRole('img', { name, exact: true })
    await expect(photo).toHaveAttribute('loading', 'eager')
    expect(await photo.evaluate((img: HTMLImageElement) => img.naturalWidth)).toBeGreaterThan(0)
  }
  await expect(illustrated.getByText('退回原因 复测仍超限')).toBeVisible()
  await expect(illustrated.getByText('通过备注 复测正常')).toBeVisible()
  await expect(illustrated.getByText('店长确认复测结果')).toBeVisible()
  await expect(illustrated.getByText('-17.999 °C', { exact: true })).toBeVisible()
  await expect(report.first().getByText('未上传照片')).toBeVisible()
  await print.click()
  await expect(page.locator('body')).toHaveAttribute('data-print-called', 'true')
  await page.emulateMedia({ media: 'print' })
  await expect(illustrated).toBeVisible()
  expect(await illustrated.evaluate(sheet => getComputedStyle(sheet).breakBefore)).toBe('page')
  await expect(print).toBeHidden()
})

test('档案每次最多选十张，翻页清空选择', async ({ page }) => {
  const state = await fixture(page)
  state.extraIssues = Array.from({ length: 29 }, (_, index) => ({ ...second, id: `i-${index}`, code: `YC-01${index}` }))
  await page.goto('/issue-archive')
  const selection = page.getByRole('checkbox', { name: /选择异常/ })
  await expect(selection).toHaveCount(30)
  for (let index = 0; index < 10; index++) await selection.nth(index).check()
  await expect(selection.nth(10)).toBeDisabled()
  await expect(page.getByRole('button', { name: '查看所选报告' })).toBeEnabled()
  await page.getByRole('button', { name: '下一页' }).click()
  await expect(page.getByText('第 2 / 2 页')).toBeVisible()
  await expect(selection).toHaveCount(1)
  await expect(selection.first()).not.toBeChecked()
  await expect(page.getByRole('button', { name: '查看所选报告' })).toBeDisabled()
  expect(state.archiveQueries.at(-1)).toEqual({ page: '2' })
})

test('店长仅看本店，店员无法载入档案或打印报告', async ({ page }) => {
  const state = await fixture(page, manager)
  await page.goto('/issue-archive?storeId=south')
  await expect(page.getByRole('heading', { name: '异常档案' })).toBeVisible()
  await expect(page.getByLabel('门店', { exact: true })).toHaveCount(0)
  await expect(page.getByRole('heading', { name: first.title })).toBeVisible()
  expect(state.archiveQueries).toEqual([{}])
  state.account = staff
  await page.goto('/issue-archive')
  await expect(page.getByRole('alert')).toContainText('总部和店长可以查看异常档案与整改报告')
  await page.goto('/issue-archive/report?ids=ice')
  await expect(page.getByRole('alert')).toContainText('总部和店长可以查看异常档案与整改报告')
  await expect(page.getByRole('link', { name: '异常档案', exact: true })).toHaveCount(0)
  expect(state.archiveQueries).toHaveLength(1)
  expect(state.reportInputs).toEqual([])
})
