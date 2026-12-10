import { expect, test } from '@playwright/test'
import type { InspectionDetail, PlanningWorkspace } from '../src/api'

const hq = { id: 'hq', displayName: '总部运营', username: 'hq', role: 'HQ' }
const csrf = { token: 'test-csrf', headerName: 'X-CSRF-TOKEN' }
const businessDate = '2026-12-10'
const tomorrow = '2026-12-11'
const workspace = { businessDate, stores: [], inspections: [], issues: [] }

test('总部可为新店发布检查计划，并安排使用新版和停用', async ({ page }) => {
  const planning: PlanningWorkspace = {
    stores: [{ id: 'north', name: '北街店', businessDate }, { id: 'south', name: '南街店', businessDate }],
    shifts: [{ id: 'north-night', storeId: 'north', name: '北街晚班' }, { id: 'south-night', storeId: 'south', name: '南街晚班' }],
    templates: [],
    plans: [],
  }
  const item = { title: '检查冷柜温度', area: '后厨', createsIssue: true, requiresPhotoOnFailure: true }

  await page.route('**/api/**', async (route) => {
    const request = route.request()
    const path = new URL(request.url()).pathname
    const method = request.method()
    if (path === '/api/csrf') return route.fulfill({ json: csrf })
    if (path === '/api/session') return route.fulfill({ json: hq })
    if (path === '/api/workspace') return route.fulfill({ json: workspace })
    if (path === '/api/planning' && method === 'GET') return route.fulfill({ json: planning })

    expect(request.headers()['x-csrf-token']).toBe(csrf.token)
    switch (path) {
      case '/api/planning/templates': {
        expect(method).toBe('POST')
        const body = request.postDataJSON()
        expect(body).toEqual({ title: '门店闭店', items: [item] })
        planning.templates.push({ id: 'closing', version: 1, ...body })
        break
      }
      case '/api/planning/plans':
        expect(method).toBe('POST')
        expect(request.postDataJSON()).toEqual({
          templateId: 'closing', templateVersion: 1, storeId: 'south', shiftId: 'south-night', startsOn: businessDate,
          inspectionType: 'CLOSING',
        })
        planning.plans.push({
          id: 'south-closing', templateId: 'closing', title: '门店闭店', version: 1, storeId: 'south',
          shiftId: 'south-night', startsOn: businessDate, revisionStartsOn: businessDate, endsBefore: null,
          inspectionType: 'CLOSING',
        })
        break
      case '/api/planning/templates/closing':
        expect(method).toBe('PUT')
        expect(request.postDataJSON()).toEqual({ title: '门店闭店', items: [{ ...item, title: '记录冷柜温度' }], expectedVersion: 1 })
        planning.templates[0] = { ...planning.templates[0]!, version: 2, items: [{ ...item, title: '记录冷柜温度' }] }
        break
      case '/api/planning/plans/south-closing/version':
        expect(method).toBe('PUT')
        expect(request.postDataJSON()).toEqual({ templateVersion: 2 })
        planning.plans[0] = { ...planning.plans[0]!, version: 2, revisionStartsOn: tomorrow }
        break
      case '/api/planning/plans/south-closing/stop':
        expect(method).toBe('POST')
        planning.plans[0] = { ...planning.plans[0]!, version: 1, revisionStartsOn: businessDate, endsBefore: tomorrow }
        break
      default:
        throw new Error('Unexpected API request ' + path)
    }
    return route.fulfill({ status: 204 })
  })

  await page.goto('/')
  await page.getByRole('link', { name: '检查计划', exact: true }).click()
  await expect(page.getByRole('heading', { name: '检查模板与计划' })).toBeVisible()

  const dialog = page.getByRole('dialog')
  await page.getByRole('button', { name: '新建模板' }).click()
  await dialog.getByLabel('模板名称').fill('门店闭店')
  await dialog.getByLabel('检查内容').fill(item.title)
  await dialog.getByLabel('所属区域').fill(item.area)
  await dialog.getByLabel('异常时必拍照').check()
  await dialog.getByRole('button', { name: '保存模板' }).click()
  await expect(page.getByRole('region', { name: '模板列表' }).getByRole('row', { name: /门店闭店.*第 1 版/ })).toBeVisible()

  await page.getByRole('button', { name: '发布计划' }).click()
  await dialog.getByLabel('门店', { exact: true }).selectOption('south')
  await expect(dialog.getByRole('option', { name: '北街晚班' })).toHaveCount(0)
  await expect(dialog.getByLabel('执行班次')).toHaveValue('south-night')
  await dialog.getByRole('button', { name: '确认' }).click()

  const plan = page.getByRole('region', { name: '计划列表' }).getByRole('row', { name: /门店闭店/ })
  await expect(plan).toContainText('执行中')
  await expect(plan.getByRole('cell', { name: '闭店检查', exact: true })).toBeVisible()
  await page.getByRole('button', { name: '编辑模板 门店闭店' }).click()
  await dialog.getByLabel('检查内容').fill('记录冷柜温度')
  await dialog.getByRole('button', { name: '保存模板' }).click()
  await expect(plan).toContainText('第 1 版')
  await plan.getByRole('button', { name: '切换新版' }).click()
  await dialog.getByRole('button', { name: '确认' }).click()
  await expect(plan).toContainText('第 2 版')
  await expect(plan).toContainText(tomorrow + ' 生效')

  await plan.getByRole('button', { name: '停用', exact: true }).click()
  await dialog.getByRole('button', { name: '确认' }).click()
  await expect(plan).toContainText('待停用')
  await expect(plan).toContainText(tomorrow + ' 起停止下发')
  await expect(plan).toContainText('第 1 版')
})

test('同一张模板可发布开店计划，店员从当班待办提交开店检查', async ({ page }) => {
  const store = { id: 'south', name: '南街店', businessDate }
  const template = {
    id: 'daily', title: '门店每日检查', version: 1,
    items: [{ title: '检查营业区域', area: '前厅', createsIssue: true, requiresPhotoOnFailure: false }],
  }
  const planning: PlanningWorkspace = {
    stores: [store], shifts: [{ id: 'day', storeId: store.id, name: '营业班' }], templates: [template],
    plans: [{
      id: 'closing', templateId: template.id, title: template.title, version: 1, storeId: store.id, shiftId: 'day',
      startsOn: businessDate, revisionStartsOn: businessDate, endsBefore: null, inspectionType: 'CLOSING',
    }],
  }
  const opening: InspectionDetail = {
    id: 'opening-check', storeId: store.id, storeName: store.name, businessDate, shiftName: '营业班',
    title: template.title, inspectionType: 'OPENING', dueAt: `${businessDate}T08:00:00+08:00`,
    status: 'PENDING', submittedAt: null, allowedActions: [],
    items: [{ ...template.items[0]!, id: 'entrance', result: null, note: null, attachmentId: null, issueId: null }],
  }
  const closing = { ...opening, id: 'closing-check', inspectionType: 'CLOSING' }
  let account = hq
  await page.route('**/api/**', async (route) => {
    const request = route.request()
    const path = new URL(request.url()).pathname
    const reply = (json: object) => route.fulfill({ json })
    if (path === '/api/csrf') return reply(csrf)
    if (path === '/api/session') return reply(account)
    if (path === '/api/planning') return reply(planning)
    if (path === '/api/workspace') {
      const released = planning.plans.length === 2
      return reply({ ...workspace, stores: [store], inspections: released ? [opening, closing] : [closing] })
    }
    if (path === '/api/inspections/opening-check') return reply(opening)
    expect(request.headers()['x-csrf-token']).toBe(csrf.token)
    if (path === '/api/planning/plans') {
      expect(request.method()).toBe('POST')
      expect(request.postDataJSON()).toEqual({
        templateId: template.id, templateVersion: 1, storeId: store.id, shiftId: 'day', startsOn: businessDate,
        inspectionType: 'OPENING',
      })
      planning.plans.push({ ...planning.plans[0]!, id: 'opening', inspectionType: 'OPENING' })
      return route.fulfill({ status: 204 })
    }
    if (path === '/api/inspections/opening-check/submit') {
      expect(request.method()).toBe('POST')
      expect(request.postDataJSON()).toEqual({
        items: [{ itemId: 'entrance', result: 'PASS', note: null, attachmentId: null }],
      })
      Object.assign(opening.items[0]!, { result: 'PASS' })
      Object.assign(opening, { status: 'SUBMITTED', submittedAt: opening.dueAt, allowedActions: [] })
      return reply(opening)
    }
    throw new Error('Unexpected API request ' + path)
  })

  await page.goto('/planning')
  await page.getByRole('button', { name: '发布计划' }).click()
  const dialog = page.getByRole('dialog')
  await expect(dialog.getByLabel('检查类型')).toHaveValue('CLOSING')
  await dialog.getByLabel('检查类型').selectOption('OPENING')
  await expect(dialog.getByText('开店检查以班次开始时间为截止。')).toBeVisible()
  await dialog.getByRole('button', { name: '确认' }).click()
  const plans = page.getByRole('region', { name: '计划列表' })
  await expect(plans.getByRole('cell', { name: '开店检查', exact: true })).toBeVisible()
  await expect(plans.getByRole('cell', { name: '闭店检查', exact: true })).toBeVisible()

  await page.getByRole('link', { name: '巡班工作台' }).click()
  await expect(page.getByRole('columnheader', { name: '检查任务' })).toBeVisible()
  await expect(page.getByText('开店检查 · 营业班', { exact: false })).toBeVisible()
  await expect(page.getByText('闭店检查 · 营业班', { exact: false })).toBeVisible()

  account = { id: 'staff', displayName: '当班员工', username: 'staff', role: 'STAFF' }
  opening.allowedActions = ['SUBMIT']
  await page.reload()
  await page.getByRole('link', { name: '开始开店检查' }).click()
  await expect(page.getByText(`开店检查 · 南街店 · ${businessDate} · 营业班`)).toBeVisible()
  await page.getByRole('radio', { name: '正常' }).check()
  await page.getByRole('button', { name: '提交开店检查' }).click()
  await expect(page.getByText('已提交', { exact: true })).toBeVisible()
})

test('店员直接访问检查计划时只看到权限提示', async ({ page }) => {
  await page.route('**/api/**', async (route) => {
    const path = new URL(route.request().url()).pathname
    if (path === '/api/csrf') return route.fulfill({ json: csrf })
    if (path === '/api/session') return route.fulfill({ json: { ...hq, role: 'STAFF' } })
    expect(path).toBe('/api/workspace')
    return route.fulfill({ json: workspace })
  })
  await page.goto('/planning')
  await expect(page.getByRole('alert')).toContainText('总部账号可以配置检查模板和计划')
  await expect(page.getByRole('link', { name: '检查计划', exact: true })).toHaveCount(0)
})
