import { expect, test } from '@playwright/test'
import type { InspectionDetail, PlanningWorkspace } from '../src/api'

const hq = { id: 'hq', displayName: '总部运营', username: 'hq', role: 'HQ' }
const csrf = { token: 'test-csrf', headerName: 'X-CSRF-TOKEN' }
const businessDate = '2026-12-10'
const tomorrow = '2026-12-11'
const workspace = { businessDate, stores: [], inspections: [], issues: [] }
const daily = { frequency: 'DAILY' as const, weekdays: [], monthDay: null }

test('总部可为新店发布检查计划，并安排使用新版和停用', async ({ page }) => {
  const planning: PlanningWorkspace = {
    stores: [{ id: 'north', name: '北街店', businessDate }, { id: 'south', name: '南街店', businessDate }],
    shifts: [{ id: 'north-night', storeId: 'north', name: '北街晚班' }, { id: 'south-night', storeId: 'south', name: '南街晚班' }],
    templates: [],
    plans: [],
    exemptions: [],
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
          inspectionType: 'CLOSING', ...daily,
        })
        planning.plans.push({
          id: 'south-closing', templateId: 'closing', title: '门店闭店', version: 1, storeId: 'south',
          shiftId: 'south-night', startsOn: businessDate, revisionStartsOn: businessDate, endsBefore: null,
          inspectionType: 'CLOSING', ...daily,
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

  await page.getByRole('button', { name: '发布计划', exact: true }).click()
  await dialog.getByLabel('门店', { exact: true }).selectOption('south')
  await expect(dialog.getByRole('option', { name: '北街晚班' })).toHaveCount(0)
  await expect(dialog.getByLabel('执行班次')).toHaveValue('south-night')
  await dialog.getByRole('button', { name: '确认' }).click()

  const plan = page.getByRole('region', { name: '计划列表' }).getByRole('row', { name: /门店闭店/ })
  await expect(plan).toContainText('执行中')
  await expect(plan.getByRole('cell', { name: /每日/ })).toBeVisible()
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

test('总部配置读数限值、允许不适用和异常时限', async ({ page }) => {
  const planning: PlanningWorkspace = { stores: [], shifts: [], templates: [], plans: [], exemptions: [] }
  const title = '设备温度检查'
  const item = {
    title: '冷柜温度', area: '后厨', inputType: 'NUMERIC', unit: '°C', minValue: '-25', maxValue: '-18',
    createsIssue: true, requiresPhotoOnFailure: false, allowNotApplicable: true, severity: 'HIGH', issueSlaHours: 2,
  }
  await page.route('**/api/**', async route => {
    const request = route.request()
    const path = new URL(request.url()).pathname
    if (path === '/api/csrf') return route.fulfill({ json: csrf })
    if (path === '/api/session') return route.fulfill({ json: hq })
    if (path === '/api/workspace') return route.fulfill({ json: workspace })
    if (path === '/api/planning') return route.fulfill({ json: planning })
    if (path === '/api/planning/templates') {
      expect(request.method()).toBe('POST')
      const body = request.postDataJSON()
      expect(body).toEqual({ title, items: [item] })
      planning.templates.push({ ...body, id: 'temperature', version: 1 })
    } else {
      expect(path).toBe('/api/planning/templates/temperature')
      expect(request.method()).toBe('PUT')
      const body = request.postDataJSON()
      expect(body).toEqual({ title, expectedVersion: 1, items: [{
        title: item.title, area: item.area, createsIssue: false, requiresPhotoOnFailure: false, allowNotApplicable: true,
        severity: 'NORMAL', issueSlaHours: null,
      }] })
      planning.templates[0] = { id: 'temperature', version: 2, title, items: body.items }
    }
    return route.fulfill({ status: 204 })
  })

  await page.goto('/planning')
  await page.getByRole('button', { name: '新建模板' }).click()
  const dialog = page.getByRole('dialog')
  await dialog.getByLabel('模板名称').fill(title)
  await dialog.getByLabel('检查内容').fill(item.title)
  await dialog.getByLabel('所属区域').fill(item.area)
  await dialog.getByLabel('填报方式').selectOption('NUMERIC')
  const createIssue = dialog.getByLabel('异常时建单')
  await expect(createIssue).toBeChecked()
  await expect(createIssue).toBeDisabled()
  await dialog.getByLabel('计量单位').fill(item.unit)
  await dialog.getByLabel('允许填不适用').check()
  await dialog.getByLabel('异常等级').selectOption(item.severity)
  await dialog.getByLabel('处理时限（小时）').fill(String(item.issueSlaHours))
  const save = dialog.getByRole('button', { name: '保存模板' })
  await save.click()
  await expect(dialog.getByRole('alert')).toContainText('请至少填写一个数值限值')
  const min = dialog.getByLabel('合格下限')
  await min.fill('-17')
  await dialog.getByLabel('合格上限').fill(item.maxValue)
  await save.click()
  await expect(dialog.getByRole('alert')).toContainText('合格下限不能大于上限')
  await min.fill(item.minValue)
  await save.click()

  await page.getByRole('button', { name: `编辑模板 ${title}` }).click()
  await expect(min).toHaveValue(item.minValue)
  await expect(dialog.getByLabel('异常等级')).toHaveValue(item.severity)
  await dialog.getByLabel('填报方式').selectOption('PASS_FAIL')
  await createIssue.uncheck()
  await expect(dialog.getByLabel('异常等级')).toHaveCount(0)
  await save.click()
  await expect(page.getByRole('region', { name: '模板列表' })).toContainText('第 2 版')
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
      startsOn: businessDate, revisionStartsOn: businessDate, endsBefore: null, inspectionType: 'CLOSING', ...daily,
    }],
    exemptions: [],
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
    if (path === '/api/notifications/unread-count') return reply({ unreadCount: 0 })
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
        inspectionType: 'OPENING', ...daily,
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
  await page.getByRole('button', { name: '发布计划', exact: true }).click()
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
    if (path === '/api/notifications/unread-count') return route.fulfill({ json: { unreadCount: 0 } })
    expect(path).toBe('/api/workspace')
    return route.fulfill({ json: workspace })
  })
  await page.goto('/planning')
  await expect(page.getByRole('alert')).toContainText('总部账号可以配置检查模板和计划')
  await expect(page.getByRole('link', { name: '检查计划', exact: true })).toHaveCount(0)
})

test('总部为同一营业日发布多轮巡检，店员到点后可以填报', async ({ page }) => {
  await page.clock.install()
  const store = { id: 'lunch', name: '港湾店', businessDate }
  const shift = { id: 'day', storeId: store.id, name: '营业班' }
  const template = {
    id: 'routine', title: '营业卫生检查', version: 1,
    items: [{ title: '确认台面清洁', area: '前厅', createsIssue: true, requiresPhotoOnFailure: false }],
  }
  const rounds = [
    { name: '午餐前', startsAt: '10:00', endsAt: '11:00' },
    { name: '下午巡检', startsAt: '13:30', endsAt: '14:00' },
  ]
  const planning: PlanningWorkspace = { stores: [store], shifts: [shift], templates: [template], plans: [], exemptions: [] }
  const early: InspectionDetail = {
    id: 'routine-1', storeId: store.id, storeName: store.name, storeZoneId: 'America/New_York',
    businessDate, shiftName: shift.name, title: template.title, inspectionType: 'ROUTINE',
    roundNumber: 1, roundName: '午餐前', availableAt: `${businessDate}T15:00:00Z`, dueAt: `${businessDate}T16:00:00Z`,
    status: 'OVERDUE', submittedAt: null, allowedActions: [],
    items: [{ ...template.items[0]!, id: 'counter', result: null, note: null, attachmentId: null, issueId: null }],
  }
  const late: InspectionDetail = {
    ...early, id: 'routine-2', roundNumber: 2, roundName: '下午巡检',
    availableAt: `${businessDate}T18:30:00Z`, dueAt: `${businessDate}T19:00:00Z`, status: 'UPCOMING',
  }
  let account = hq

  await page.route('**/api/**', async (route) => {
    const request = route.request()
    const requestPath = new URL(request.url()).pathname
    if (requestPath === '/api/csrf') return route.fulfill({ json: csrf })
    if (requestPath === '/api/session') return route.fulfill({ json: account })
    if (requestPath === '/api/notifications/unread-count') return route.fulfill({ json: { unreadCount: 0 } })
    if (requestPath === '/api/planning') return route.fulfill({ json: planning })
    if (requestPath === '/api/workspace') {
      return route.fulfill({ json: { ...workspace, stores: [store], inspections: planning.plans.length ? [early, late] : [] } })
    }
    if (requestPath === '/api/inspections/routine-2') return route.fulfill({ json: late })
    if (requestPath === '/api/planning/plans' && request.method() === 'POST') {
      const body = request.postDataJSON()
      expect(body).toEqual({
        templateId: template.id, templateVersion: 1, storeId: store.id, shiftId: shift.id,
        inspectionType: 'ROUTINE', startsOn: businessDate, rounds, ...daily,
      })
      planning.plans.push({ ...body, id: 'routine', title: template.title, version: 1, revisionStartsOn: businessDate, endsBefore: null })
      return route.fulfill({ status: 204 })
    }
    if (requestPath === '/api/inspections/routine-2/submit' && request.method() === 'POST') {
      expect(request.postDataJSON()).toEqual({ items: [{ itemId: 'counter', result: 'PASS', note: null, attachmentId: null }] })
      late.items = [{ ...late.items[0]!, result: 'PASS' }]
      Object.assign(late, { status: 'SUBMITTED', submittedAt: late.dueAt, allowedActions: [] })
      return route.fulfill({ json: late })
    }
    throw new Error('Unexpected API request ' + requestPath)
  })

  await page.goto('/planning')
  await page.getByRole('button', { name: '发布计划', exact: true }).click()
  const dialog = page.getByRole('dialog')
  await dialog.getByLabel('检查类型').selectOption('ROUTINE')
  await dialog.getByRole('button', { name: '添加轮次' }).click()
  for (const [index, round] of rounds.entries()) {
    const row = dialog.getByRole('group', { name: `巡检轮次 ${index + 1}` })
    await row.getByLabel('轮次名称').fill(round.name)
    await row.getByLabel('开始时间').fill(round.startsAt)
    await row.getByLabel('截止时间').fill(round.endsAt)
  }
  await dialog.getByRole('button', { name: '确认' }).click()
  await expect(page.getByRole('region', { name: '计划列表' })).toContainText('下午巡检 · 13:30–14:00')

  await page.getByRole('link', { name: '巡班工作台' }).click()
  await expect(page.getByText('待开始', { exact: true })).toBeVisible()
  await expect(page.getByText('逾期未交', { exact: true })).toBeVisible()

  account = { id: 'staff', displayName: '当班员工', username: 'staff', role: 'STAFF' }
  early.allowedActions = ['SUBMIT']
  await page.reload()
  await expect(page.getByRole('link', { name: '开始营业中巡检' })).toHaveCount(1)
  await page.getByRole('link', { name: '查看检查单' }).click()
  await expect(page.getByText('待开始', { exact: true })).toBeVisible()
  await expect(page.getByText(/开始 .*13:30 · 截止 .*14:00/)).toBeVisible()
  await expect(page.getByRole('button', { name: '提交营业中巡检' })).toHaveCount(0)

  Object.assign(late, { status: 'PENDING', allowedActions: ['SUBMIT'] })
  await page.clock.fastForward(30_000)
  await page.getByRole('radio', { name: '正常' }).check()
  await page.getByRole('button', { name: '提交营业中巡检' }).click()
  await expect(page.getByText('已提交', { exact: true })).toBeVisible()

  account = { id: 'manager', displayName: '本店店长', username: 'manager', role: 'MANAGER' }
  await page.goto('/')
  const historical = page.waitForRequest((request) =>
    new URL(request.url()).searchParams.get('businessDate') === '2026-12-09')
  await page.getByLabel('营业日').fill('2026-12-09')
  await historical
  await expect(page.getByRole('heading', { name: '本店检查' })).toBeVisible()
})

test('总部发布每周和每月的检查计划', async ({ page }) => {
  const stores = [{ id: 'north', name: '北街店', businessDate }, { id: 'south', name: '南街店', businessDate }]
  const template = { id: 'ice', title: '清洗制冰机', version: 1, items: [] }
  const planning: PlanningWorkspace = {
    stores, templates: [template], plans: [], exemptions: [],
    shifts: stores.map(store => ({ id: `${store.id}-night`, storeId: store.id, name: '晚班' })),
  }
  await page.route('**/api/**', async route => {
    const request = route.request()
    const path = new URL(request.url()).pathname
    if (path === '/api/csrf') return route.fulfill({ json: csrf })
    if (path === '/api/session') return route.fulfill({ json: hq })
    if (path === '/api/workspace') return route.fulfill({ json: workspace })
    if (path === '/api/planning') return route.fulfill({ json: planning })
    if (path === '/api/planning/plans') {
      expect(request.method()).toBe('POST')
      expect(request.headers()['x-csrf-token']).toBe(csrf.token)
      const body = request.postDataJSON()
      const weekly = planning.plans.length === 0
      expect(body).toEqual({
        templateId: template.id, templateVersion: 1, startsOn: businessDate, inspectionType: 'CLOSING',
        ...(weekly ? { storeId: 'north', shiftId: 'north-night', frequency: 'WEEKLY', weekdays: [1, 4], monthDay: null }
          : { storeId: 'south', shiftId: 'south-night', frequency: 'MONTHLY', weekdays: [], monthDay: 31 }),
      })
      planning.plans.push({
        ...body, id: `${body.storeId}-ice`, title: template.title, version: 1, revisionStartsOn: businessDate, endsBefore: null,
      })
      return route.fulfill({ status: 204 })
    }
    throw new Error('Unexpected API request ' + path)
  })

  await page.goto('/planning')
  const dialog = page.getByRole('dialog')
  const plans = page.getByRole('region', { name: '计划列表' })
  await page.getByRole('button', { name: '发布计划', exact: true }).click()
  await expect(dialog.getByLabel('派单周期')).toHaveValue('DAILY')
  await dialog.getByLabel('派单周期').selectOption('WEEKLY')
  await dialog.getByRole('button', { name: '确认' }).click()
  await expect(dialog.getByRole('alert')).toHaveText('请至少选择一个派单星期。')
  await dialog.getByLabel('周四', { exact: true }).check()
  await dialog.getByLabel('周一', { exact: true }).check()
  await dialog.getByRole('button', { name: '确认' }).click()
  await expect(plans.getByRole('row', { name: /北街店/ })).toContainText('每周一、四')

  await page.getByRole('button', { name: '发布计划', exact: true }).click()
  await dialog.getByLabel('门店', { exact: true }).selectOption('south')
  await dialog.getByLabel('派单周期').selectOption('WEEKLY')
  await dialog.getByLabel('周一', { exact: true }).check()
  await dialog.getByLabel('派单周期').selectOption('MONTHLY')
  await dialog.getByLabel('每月第几日').fill('31')
  await expect(dialog.getByText('当月没有指定日期时跳过该月。')).toBeVisible()
  await dialog.getByRole('button', { name: '确认' }).click()
  await expect(plans.getByRole('row', { name: /南街店/ })).toContainText('每月 31 日')
})

test('总部登记、修改与撤销门店免检日', async ({ page }) => {
  const planning: PlanningWorkspace = {
    stores: [{ id: 'north', name: '北街店', businessDate }, { id: 'south', name: '南街店', businessDate: tomorrow }],
    shifts: [], templates: [], plans: [], exemptions: [{ storeId: 'south', businessDate: tomorrow, kind: 'EXEMPT' }],
  }
  await page.route('**/api/**', async route => {
    const request = route.request()
    const path = new URL(request.url()).pathname
    if (path === '/api/csrf') return route.fulfill({ json: csrf })
    if (path === '/api/session') return route.fulfill({ json: hq })
    if (path === '/api/workspace') return route.fulfill({ json: workspace })
    if (path === '/api/planning') return route.fulfill({ json: planning })
    expect(path).toBe(`/api/planning/stores/north/exemptions/${tomorrow}`)
    expect(request.headers()['x-csrf-token']).toBe(csrf.token)
    const existing = planning.exemptions.find(entry => entry.storeId === 'north')
    if (request.method() === 'PUT') {
      const kind = existing ? 'EXEMPT' : 'CLOSED'
      expect(request.postDataJSON()).toEqual({ kind })
      if (existing) existing.kind = kind
      else planning.exemptions.push({ storeId: 'north', businessDate: tomorrow, kind })
    } else {
      expect(request.method()).toBe('DELETE')
      expect(request.postData()).toBeNull()
      planning.exemptions = planning.exemptions.filter(entry => entry.storeId !== 'north')
    }
    return route.fulfill({ status: 204 })
  })

  await page.setViewportSize({ width: 390, height: 844 })
  await page.goto('/planning')
  const dialog = page.getByRole('dialog')
  const list = page.getByRole('region', { name: '免检日列表' })
  const north = list.getByRole('row', { name: /北街店/ })
  const south = list.getByRole('row', { name: /南街店/ })
  await expect(south.getByRole('button', { name: '撤销' })).toHaveCount(0)
  await expect(south.getByRole('button', { name: '修改类型' })).toBeVisible()

  await page.getByRole('button', { name: '登记免检日' }).click()
  const date = dialog.getByLabel('营业日')
  await dialog.getByLabel('门店').selectOption('south')
  await expect(date).toHaveAttribute('min', tomorrow)
  await dialog.getByLabel('门店').selectOption('north')
  await expect(date).toHaveAttribute('min', businessDate)
  await date.fill(tomorrow)
  await expect(dialog.getByText(/已派发的检查继续执行并计入周报/)).toBeVisible()
  await dialog.getByRole('button', { name: '确认' }).click()
  await expect(north.getByRole('cell', { name: '停业', exact: true })).toBeVisible()

  await north.getByRole('button', { name: '修改类型' }).click()
  await dialog.getByLabel('免检类型').selectOption('EXEMPT')
  await dialog.getByRole('button', { name: '确认' }).click()
  await expect(north.getByRole('cell', { name: '免检', exact: true })).toBeVisible()

  await north.getByRole('button', { name: '撤销' }).click()
  await expect(dialog.getByText('撤销后，该门店当天恢复按计划派发检查。')).toBeVisible()
  await dialog.getByRole('button', { name: '确认' }).click()
  await expect(north).toHaveCount(0)
  await expect(south).toBeVisible()
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true)
})
