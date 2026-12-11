import { expect, test } from '@playwright/test'
import type { Account, AdminDirectory, InspectionDetail, PlanningWorkspace, SpotInspectionRequest, Workspace } from '../src/api'

const csrf = { token: 'fixture-csrf', headerName: 'X-CSRF-TOKEN' }
const hq: Account = { id: 'hq', displayName: '总部管理员', username: 'hq', role: 'HQ', canManage: true }
const supervisor: Account = { id: 'regional', displayName: '片区值班督导', username: 'regional', role: 'SUPERVISOR' }
const today = '2026-12-10'
const tomorrow = '2026-12-11'
const north = { id: 'north', name: '北街店', businessDate: today }
const south = { id: 'south', name: '南街店', businessDate: tomorrow }
const west = { id: 'west', name: '西街店', businessDate: today }
const group = { id: 'river', name: '沿河片区', storeIds: [north.id, south.id] }
const template = { id: 'cold', title: '冷链检查', version: 2, items: [{
  title: '冷藏柜温度', area: '后厨', createsIssue: true, requiresPhotoOnFailure: true,
  inputType: 'NUMERIC' as const, unit: '°C', maxValue: '8',
}] }
const shifts = [
  { id: 'north-night', storeId: 'north', name: '北街晚班' },
  { id: 'south-day', storeId: 'south', name: '南街早班' },
  { id: 'south-night', storeId: 'south', name: '南街晚班' },
]
const workspace: Workspace = { businessDate: today, stores: [north, south], inspections: [], issues: [] }

test('总部维护片区完整名单并给督导指定片区', async ({ page }) => {
  const directory: AdminDirectory = {
    stores: [north, south, west].map(({ id, name }) => ({ id, name, zoneId: 'Asia/Shanghai', businessDayStart: '06:00' })),
    groups: [{ id: 'hills', name: '山南片区', storeIds: [south.id] }], shifts: [], users: [],
  }
  await page.route('**/api/**', async route => {
    const request = route.request()
    const path = new URL(request.url()).pathname
    if (path === '/api/csrf') return route.fulfill({ json: csrf })
    if (path === '/api/session') return route.fulfill({ json: hq })
    if (path === '/api/workspace') return route.fulfill({ json: workspace })
    if (path === '/api/admin') return route.fulfill({ json: directory })
    expect(request.headers()['x-csrf-token']).toBe(csrf.token)
    const body = request.postDataJSON()
    if (path === '/api/admin/store-groups') {
      expect(request.method()).toBe('POST')
      expect(body).toEqual({ name: group.name, storeIds: [north.id] })
      directory.groups?.push({ id: group.id, ...body })
    } else if (path === '/api/admin/store-groups/river') {
      expect(request.method()).toBe('PUT')
      expect(body).toEqual({ name: group.name, storeIds: [north.id, west.id] })
      directory.groups![1] = { id: group.id, ...body }
    } else {
      expect(path).toBe('/api/admin/users')
      expect(body).toEqual({ username: 'regional', displayName: '值班督导', role: 'SUPERVISOR', storeId: null, groupId: group.id,
        shiftIds: [], canManage: false, password: 'FixturePassword123' })
      directory.users.push({ ...body, id: 'regional', enabled: true })
    }
    return route.fulfill({ status: 204 })
  })

  await page.goto('/admin')
  const dialog = page.getByRole('dialog')
  await page.getByRole('button', { name: '新增片区' }).click()
  await dialog.getByLabel('片区名称').fill(group.name)
  await expect(dialog.getByRole('checkbox', { name: /南街店/ })).toBeDisabled()
  await dialog.getByRole('checkbox', { name: north.name, exact: true }).check()
  await dialog.getByRole('button', { name: '保存' }).click()
  await page.getByRole('button', { name: `编辑片区 ${group.name}` }).click()
  await expect(dialog.getByRole('checkbox', { name: north.name, exact: true })).toBeChecked()
  await dialog.getByRole('checkbox', { name: west.name, exact: true }).check()
  await dialog.getByRole('button', { name: '保存' }).click()
  await expect(page.getByRole('region', { name: '片区列表' })).toContainText('北街店、西街店')

  await page.getByRole('button', { name: '新增账号' }).click()
  await dialog.getByLabel('账号', { exact: true }).fill('regional')
  await dialog.getByLabel('姓名').fill('值班督导')
  await dialog.getByLabel('角色').selectOption('SUPERVISOR')
  await dialog.getByLabel('所属片区').selectOption(group.id)
  await expect(dialog.getByLabel('所属门店')).toHaveCount(0)
  await dialog.getByLabel('临时密码').fill('FixturePassword123')
  await dialog.getByRole('button', { name: '保存' }).click()
  await expect(page.getByRole('row', { name: /值班督导/ })).toContainText(group.name)
})

test('督导逐店指定班次批量发布，带当前版本基线批量换版', async ({ page }) => {
  const planning: PlanningWorkspace = { stores: [north, south], shifts, templates: [{ ...template }], groups: [group], plans: [], exemptions: [] }
  const common = {
    templateId: template.id, templateVersion: template.version, inspectionType: 'ROUTINE', frequency: 'WEEKLY', weekdays: [1, 4], monthDay: null,
    rounds: [{ name: '晚高峰前检查', startsAt: '16:00', endsAt: '17:00' }],
  }
  const dates = [today, '2026-12-12']
  await page.route('**/api/**', async route => {
    const request = route.request()
    const path = new URL(request.url()).pathname
    if (path === '/api/csrf') return route.fulfill({ json: csrf })
    if (path === '/api/session') return route.fulfill({ json: supervisor })
    if (path === '/api/workspace') return route.fulfill({ json: workspace })
    if (path === '/api/planning') return route.fulfill({ json: planning })
    expect(request.headers()['x-csrf-token']).toBe(csrf.token)
    if (path === '/api/planning/plans/batch') {
      expect(request.method()).toBe('POST')
      const { plans } = request.postDataJSON()
      expect(request.postDataJSON()).toEqual({ groupId: group.id, plans: [
        { ...common, storeId: north.id, shiftId: 'north-night', startsOn: dates[0] },
        { ...common, storeId: south.id, shiftId: 'south-night', startsOn: dates[1] },
      ] })
      planning.plans = plans.map((plan: typeof plans[number]) => ({
        ...plan, id: `${plan.storeId}-plan`, title: template.title, version: template.version, revisionStartsOn: plan.startsOn, endsBefore: null,
      }))
      planning.templates[0]!.version++
      return route.fulfill({ json: { plans: planning.plans.map(plan => ({ planId: plan.id, storeId: plan.storeId, effectiveOn: plan.startsOn })) } })
    }
    expect(path).toBe('/api/planning/plans/batch/version')
    expect(request.method()).toBe('PUT')
    expect(request.postDataJSON()).toEqual({ groupId: group.id, templateId: template.id, templateVersion: 3, targets: [
      { planId: 'north-plan', expectedVersion: 2, expectedRevisionStartsOn: dates[0] },
      { planId: 'south-plan', expectedVersion: 2, expectedRevisionStartsOn: dates[1] },
    ] })
    const plans = planning.plans.map((plan, index) => ({ planId: plan.id, storeId: plan.storeId, effectiveOn: index ? '2026-12-13' : tomorrow }))
    planning.plans.forEach((plan, index) => Object.assign(plan, { version: 3, revisionStartsOn: plans[index]!.effectiveOn }))
    return route.fulfill({ json: { plans } })
  })

  await page.goto('/planning')
  await expect(page.getByRole('button', { name: '发布计划', exact: true })).toHaveCount(0)
  await expect(page.getByRole('button', { name: '新建模板' })).toHaveCount(0)
  await expect(page.getByRole('heading', { name: '门店停业与免检' })).toHaveCount(0)
  await page.getByRole('button', { name: '批量发布计划' }).click()
  const dialog = page.getByRole('dialog')
  await expect(dialog.getByLabel('片区')).toHaveValue(group.id)
  await dialog.getByLabel('检查类型').selectOption('ROUTINE')
  await dialog.getByLabel('派单周期').selectOption('WEEKLY')
  await dialog.getByLabel('周一', { exact: true }).check()
  await dialog.getByLabel('周四', { exact: true }).check()
  const round = dialog.getByRole('group', { name: '巡检轮次 1' })
  await round.getByLabel('轮次名称').fill(common.rounds[0]!.name)
  await round.getByLabel('开始时间').fill(common.rounds[0]!.startsAt)
  await round.getByLabel('截止时间').fill(common.rounds[0]!.endsAt)
  for (const store of [north, south]) {
    await dialog.getByRole('checkbox', { name: `选择 ${store.name}` }).check()
    await expect(dialog.getByRole('group', { name: store.name, exact: true }).getByLabel('开始营业日')).toHaveValue(store.businessDate)
  }
  const southFields = dialog.getByRole('group', { name: south.name, exact: true })
  await southFields.getByLabel('执行班次').selectOption('south-night')
  await southFields.getByLabel('开始营业日').fill(dates[1]!)
  await dialog.getByRole('button', { name: '确认' }).click()
  await expect(page.getByRole('status')).toContainText('批量计划已发布')
  await expect(page.getByRole('region', { name: '计划列表' })).toContainText('南街店 · 南街晚班')
  await expect(page.getByRole('button', { name: '停用', exact: true })).toHaveCount(0)

  await page.getByRole('button', { name: '批量切换模板版本' }).click()
  await dialog.getByRole('checkbox', { name: /北街店.*第 2 版/ }).check()
  await dialog.getByRole('checkbox', { name: /南街店.*第 2 版/ }).check()
  await dialog.getByRole('button', { name: '确认' }).click()
  const result = page.getByRole('status')
  await expect(result).toContainText(`北街店 · ${tomorrow} 生效`)
  await expect(result).toContainText('南街店 · 2026-12-13 生效')
})

test('督导在当前门店发起抽检，复用请求键和原检查填报', async ({ page }) => {
  const inspection: InspectionDetail = {
    id: 'spot-check', storeId: south.id, storeName: south.name, storeZoneId: 'Asia/Shanghai', businessDate: tomorrow,
    shiftName: '南街晚班', title: template.title, inspectionType: 'SPOT', dueAt: '2026-12-12T06:00:00+08:00',
    status: 'PENDING', submittedAt: null, allowedActions: ['SUBMIT'], items: [{
      ...template.items[0]!, id: 'temp', result: null, note: null, attachmentId: null, issueId: null,
    }],
  }
  const starts: SpotInspectionRequest[] = []
  await page.route('**/api/**', async route => {
    const request = route.request()
    const url = new URL(request.url())
    if (url.pathname === '/api/csrf') return route.fulfill({ json: csrf })
    if (url.pathname === '/api/session') return route.fulfill({ json: supervisor })
    if (url.pathname === '/api/workspace') return route.fulfill({ json: workspace })
    if (url.pathname === '/api/planning') return route.fulfill({ json: { ...workspace, templates: [template] } })
    if (url.pathname === '/api/spot-inspections/options') {
      expect(url.searchParams.get('storeId')).toBe(south.id)
      return route.fulfill({ json: { targets: [{ accountId: 'south-employee', displayName: '南街店员', shiftId: 'south-night', shiftName: '南街晚班' }] } })
    }
    if (url.pathname === '/api/spot-inspections') {
      const body = request.postDataJSON() as SpotInspectionRequest
      starts.push(body)
      expect(body).toEqual({ requestId: expect.stringMatching(/^[\da-f]{8}-[\da-f]{4}-4[\da-f]{3}-[89ab][\da-f]{3}-[\da-f]{12}$/),
        storeId: south.id, templateId: template.id, templateVersion: template.version, accountId: 'south-employee', shiftId: 'south-night' })
      if (starts.length === 1) return route.fulfill({ status: 503 })
      expect(body).toEqual(starts[0])
      return route.fulfill({ status: 201, json: inspection })
    }
    if (url.pathname === '/api/inspections/spot-check') return route.fulfill({ json: inspection })
    expect(url.pathname).toBe('/api/inspections/spot-check/submit')
    expect(request.postDataJSON()).toEqual({ items: [{ itemId: 'temp', reading: '8', note: null, attachmentId: null }] })
    Object.assign(inspection, { status: 'SUBMITTED', submittedAt: `${tomorrow}T15:30:00+08:00`, allowedActions: [] })
    Object.assign(inspection.items[0]!, { reading: '8', result: 'PASS' })
    return route.fulfill({ json: inspection })
  })

  await page.goto('/')
  await expect(page.getByRole('heading', { name: '区域督导工作台' })).toBeVisible()
  await expect(page.getByRole('link', { name: '检查计划' })).toBeVisible()
  for (const label of ['异常跟进', '异常档案', '门店周报', '消息', '随手报异常', '门店与账号']) {
    await expect(page.getByRole('link', { name: label, exact: true })).toHaveCount(0)
  }
  await page.getByRole('combobox', { name: '门店' }).selectOption(south.id)
  await page.getByRole('button', { name: '发起专项抽检' }).click()
  const dialog = page.getByRole('dialog')
  await expect(dialog.getByLabel('门店')).toHaveValue(south.id)
  await expect(dialog.getByRole('option', { name: '南街店员 · 南街晚班' })).toHaveCount(1)
  await dialog.getByRole('button', { name: '创建并开始抽检' }).click()
  await expect(dialog.getByRole('alert')).toContainText('抽检创建结果待确认')
  await expect(dialog.getByLabel('门店')).toBeDisabled()
  await dialog.getByRole('button', { name: '重试打开原单' }).click()
  await expect(page).toHaveURL(/\/inspections\/spot-check$/)
  expect(starts).toHaveLength(2)
  await expect(page.getByText(/专项抽检.*南街店.*整改班次 南街晚班/)).toBeVisible()
  await page.getByLabel('读数（°C）').fill('8')
  await page.getByRole('button', { name: '提交专项抽检' }).click()
  await expect(page.getByText('原读数 8 °C')).toBeVisible()
  await page.goto('/issue-archive')
  await expect(page.getByRole('alert')).toContainText('总部和店长可以查看异常档案')
})
