<script setup lang="ts">
import { computed, nextTick, onMounted, ref } from 'vue'
import {
  api, messageFor, type ChecklistItem, type ChecklistPlan, type ChecklistTemplate,
  type PlanBatchResult, type PlanFields, type PlanningWorkspace, type Role, type RoutineRound, type StoreExemption,
} from '../api'
import { INSPECTION_DECIMAL_PATTERN, ISSUE_SEVERITY_NAMES, inspectionTypeName } from '../presentation'

type Editor = 'checklist' | 'publish' | 'version' | 'stop' | 'exemption' | 'remove-exemption' | 'batch-publish' | 'batch-version'
type DraftItem = ChecklistItem & { key: number }
type BatchStore = Pick<PlanFields, 'storeId' | 'shiftId' | 'startsOn'> & { businessDate: string; selected: boolean }

const props = defineProps<{ role: Extract<Role, 'HQ' | 'SUPERVISOR'> }>()
const MAX_ITEMS = 100
const MAX_TEXT_LENGTH = 100
const MAX_UNIT_LENGTH = 16
const MAX_ISSUE_SLA_HOURS = 720
const MAX_ROUNDS = 12
const MAX_ROUND_NAME_LENGTH = 60
const MAX_MONTH_DAY = 31
const MAX_BATCH_SIZE = 50
const WEEKDAYS = ['一', '二', '三', '四', '五', '六', '日']
const EXEMPTION_NAMES: Record<StoreExemption['kind'], string> = { CLOSED: '停业', EXEMPT: '免检' }
const emit = defineEmits<{ changed: [] }>()
const workspace = ref<PlanningWorkspace>()
const loading = ref(false)
const saving = ref(false)
const loadError = ref('')
const saveError = ref('')
const feedback = ref('')
const dialog = ref<HTMLDialogElement>()
const editor = ref<Editor>('checklist')
const templateToEdit = ref<ChecklistTemplate>()
const planToEdit = ref<ChecklistPlan>()
const exemptionToEdit = ref<StoreExemption>()
const templateTitle = ref('')
const items = ref<DraftItem[]>([])
const rounds = ref<(RoutineRound & { key: number })[]>([])
const weekdays = ref<number[]>([])
const monthDay = ref<number | ''>('')
const groupId = ref('')
const batchStores = ref<BatchStore[]>([])
const selectedPlans = ref<string[]>([])
const batchResults = ref<PlanBatchResult['plans']>([])
const exemptionFields = ref<StoreExemption>({ storeId: '', businessDate: '', kind: 'CLOSED' })
let nextItemKey = 0
const planFields = ref<Omit<PlanFields, 'templateVersion' | 'weekdays' | 'monthDay'>>({
  storeId: '', shiftId: '', templateId: '', startsOn: '', inspectionType: 'CLOSING', frequency: 'DAILY',
})

const activeStore = computed(() => workspace.value?.stores.find(store => store.id === planFields.value.storeId))
const canManagePlans = computed(() => props.role === 'HQ')
const availableShifts = computed(() => shiftsForStore(planFields.value.storeId))
const selectedTemplate = computed(() => workspace.value?.templates.find(template => template.id === planFields.value.templateId))
const latestPlanTemplate = computed(() => workspace.value?.templates.find(template => template.id === planToEdit.value?.templateId))
const eligibleStores = computed(() => workspace.value?.stores.filter(store =>
  workspace.value?.shifts.some(shift => shift.storeId === store.id)) ?? [])
const exemptionStore = computed(() => workspace.value?.stores.find(store => store.id === exemptionFields.value.storeId))
const groups = computed(() => workspace.value?.groups ?? [])
const selectedGroup = computed(() => groups.value.find(group => group.id === groupId.value))
const selectedBatchStores = computed(() => batchStores.value.filter(store => store.selected))
const versionCandidates = computed(() => workspace.value?.plans.filter(plan =>
  plan.templateId === selectedTemplate.value?.id && selectedGroup.value?.storeIds.includes(plan.storeId)
  && !plan.endsBefore && plan.version !== selectedTemplate.value?.version) ?? [])
const dialogTitle = computed(() => {
  if (editor.value === 'checklist') return templateToEdit.value ? '保存模板新版本' : '新建模板'
  if (editor.value === 'publish') return '发布计划'
  if (editor.value === 'batch-publish') return '批量发布计划'
  if (editor.value === 'batch-version') return '批量切换模板版本'
  if (editor.value === 'version') return '切换模板版本'
  if (editor.value === 'exemption') return exemptionToEdit.value ? '修改免检日' : '登记免检日'
  if (editor.value === 'remove-exemption') return '撤销免检日'
  return '停用计划'
})

async function load() {
  loading.value = true
  loadError.value = ''
  try {
    workspace.value = await api.planning()
  } catch (error) {
    loadError.value = messageFor(error)
  } finally {
    loading.value = false
  }
}

function storeName(id: string) {
  return workspace.value?.stores.find(store => store.id === id)?.name ?? '未知门店'
}

function shiftName(id: string) {
  return workspace.value?.shifts.find(shift => shift.id === id)?.name ?? '未知班次'
}

function shiftsForStore(storeId: string) {
  return workspace.value?.shifts.filter(shift => shift.storeId === storeId) ?? []
}

function planStatus(plan: ChecklistPlan) {
  if (!plan.templateId) return '演示计划'
  const businessDate = workspace.value?.stores.find(store => store.id === plan.storeId)?.businessDate ?? ''
  if (plan.endsBefore && (plan.endsBefore <= businessDate || plan.endsBefore <= plan.startsOn)) return '已停用'
  if (plan.endsBefore) return '待停用'
  return plan.startsOn > businessDate ? '待生效' : '执行中'
}

function planFrequency(plan: ChecklistPlan) {
  if (plan.frequency === 'WEEKLY') return `每周${plan.weekdays.map(day => WEEKDAYS[day - 1]).join('、')}`
  if (plan.frequency === 'MONTHLY') return `每月 ${plan.monthDay} 日`
  return '每日'
}

function canRemoveExemption(entry: StoreExemption) {
  const store = workspace.value?.stores.find(store => store.id === entry.storeId)
  return store !== undefined && entry.businessDate > store.businessDate
}

function hasNewVersion(plan: ChecklistPlan) {
  return workspace.value?.templates.some(template => template.id === plan.templateId && template.version !== plan.version)
}

async function open(mode: Editor) {
  editor.value = mode
  saveError.value = ''
  feedback.value = ''
  batchResults.value = []
  await nextTick()
  dialog.value?.showModal()
}

function addItem() {
  items.value.push({
    key: nextItemKey++, title: '', area: '', createsIssue: true, requiresPhotoOnFailure: false,
    inputType: 'PASS_FAIL', severity: 'NORMAL',
  })
}

function editTemplate(template?: ChecklistTemplate) {
  templateToEdit.value = template
  templateTitle.value = template?.title ?? ''
  items.value = template?.items.map(item => ({
    ...item, key: nextItemKey++, inputType: item.inputType ?? 'PASS_FAIL', severity: item.severity ?? 'NORMAL',
  })) ?? []
  if (!items.value.length) addItem()
  void open('checklist')
}

function updateItemIssueRule(item: DraftItem) {
  if (item.inputType === 'NUMERIC') item.createsIssue = true
  if (!item.createsIssue) {
    item.severity = 'NORMAL'
    item.issueSlaHours = null
  }
}

function selectStore() {
  planFields.value.shiftId = availableShifts.value[0]?.id ?? ''
  planFields.value.startsOn = activeStore.value?.businessDate ?? ''
}

function addRound() {
  rounds.value.push({ key: nextItemKey++, name: '', startsAt: '', endsAt: '' })
}

function openPlan(batch = false) {
  planFields.value.templateId = workspace.value?.templates[0]?.id ?? ''
  planFields.value.storeId = eligibleStores.value[0]?.id ?? ''
  planFields.value.inspectionType = 'CLOSING'
  planFields.value.frequency = 'DAILY'
  weekdays.value = []
  monthDay.value = ''
  rounds.value = []
  addRound()
  selectStore()
  if (batch) {
    groupId.value = groups.value[0]?.id ?? ''
    selectBatchGroup()
  }
  void open(batch ? 'batch-publish' : 'publish')
}

function selectBatchGroup() {
  batchStores.value = (workspace.value?.stores ?? [])
    .filter(store => selectedGroup.value?.storeIds.includes(store.id))
    .map(store => ({
      storeId: store.id, shiftId: shiftsForStore(store.id)[0]?.id ?? '', businessDate: store.businessDate,
      startsOn: store.businessDate, selected: false,
    }))
  selectedPlans.value = []
}

function openBatchVersion() {
  groupId.value = groups.value[0]?.id ?? ''
  planFields.value.templateId = workspace.value?.templates[0]?.id ?? ''
  selectedPlans.value = []
  void open('batch-version')
}

function editPlan(mode: 'version' | 'stop', plan: ChecklistPlan) {
  planToEdit.value = plan
  void open(mode)
}

function editExemption(entry?: StoreExemption, remove = false) {
  exemptionToEdit.value = entry
  exemptionFields.value = entry ? { ...entry } : {
    storeId: workspace.value?.stores[0]?.id ?? '', businessDate: '', kind: 'CLOSED',
  }
  void open(remove ? 'remove-exemption' : 'exemption')
}

async function save() {
  if (saving.value) return
  saving.value = true
  saveError.value = ''
  try {
    switch (editor.value) {
      case 'checklist': {
        const fields: ChecklistItem[] = []
        for (const item of items.value) {
          const { title, area, createsIssue, requiresPhotoOnFailure } = item
          const field: ChecklistItem = { title, area, createsIssue, requiresPhotoOnFailure }
          if (item.inputType === 'NUMERIC') {
            const minValue = item.minValue?.trim() || null
            const maxValue = item.maxValue?.trim() || null
            if (minValue == null && maxValue == null) {
              saveError.value = `${title} · 请至少填写一个数值限值。`
              return
            }
            if (minValue != null && maxValue != null && Number(minValue) > Number(maxValue)) {
              saveError.value = `${title} · 合格下限不能大于上限。`
              return
            }
            Object.assign(field, { inputType: item.inputType, unit: item.unit?.trim(), minValue, maxValue, createsIssue: true })
          }
          if (item.allowNotApplicable === true) field.allowNotApplicable = true
          if (field.createsIssue) {
            if (item.severity && item.severity !== 'NORMAL') field.severity = item.severity
            if (item.issueSlaHours) field.issueSlaHours = item.issueSlaHours
          } else {
            field.severity = 'NORMAL'
            field.issueSlaHours = null
          }
          fields.push(field)
        }
        const payload = { title: templateTitle.value, items: fields }
        const original = templateToEdit.value
        if (original) await api.reviseChecklist(original.id, { ...payload, expectedVersion: original.version })
        else await api.createChecklist(payload)
        feedback.value = '模板版本已保存。'
        break
      }
      case 'publish':
      case 'batch-publish': {
        if (!selectedTemplate.value) return
        const { frequency } = planFields.value
        if (frequency === 'WEEKLY' && !weekdays.value.length) {
          saveError.value = '请至少选择一个派单星期。'
          return
        }
        const payload: PlanFields = {
          ...planFields.value,
          templateVersion: selectedTemplate.value.version,
          weekdays: frequency === 'WEEKLY' ? [...weekdays.value].sort((a, b) => a - b) : [],
          monthDay: frequency === 'MONTHLY' && typeof monthDay.value === 'number' ? monthDay.value : null,
        }
        if (payload.inspectionType === 'ROUTINE') {
          payload.rounds = rounds.value.map(({ name, startsAt, endsAt }) => ({ name, startsAt, endsAt }))
        }
        if (editor.value === 'batch-publish') {
          if (!selectedBatchStores.value.length) {
            saveError.value = '请至少选择一家门店。'
            return
          }
          const plans = selectedBatchStores.value.map(({ storeId, shiftId, startsOn }) => ({ ...payload, storeId, shiftId, startsOn }))
          batchResults.value = (await api.publishPlanBatch({ groupId: groupId.value, plans })).plans
          feedback.value = '批量计划已发布。'
        } else {
          await api.publishPlan(payload)
          feedback.value = '计划已发布。'
        }
        break
      }
      case 'batch-version': {
        if (!selectedTemplate.value) return
        if (!selectedPlans.value.length) {
          saveError.value = '请至少选择一份计划。'
          return
        }
        const targets = versionCandidates.value.filter(plan => selectedPlans.value.includes(plan.id))
          .map(plan => ({ planId: plan.id, expectedVersion: plan.version, expectedRevisionStartsOn: plan.revisionStartsOn }))
        batchResults.value = (await api.updatePlanVersionBatch({
          groupId: groupId.value, templateId: selectedTemplate.value.id, templateVersion: selectedTemplate.value.version, targets,
        })).plans
        feedback.value = '批量模板换版已安排。'
        break
      }
      case 'version':
        if (!planToEdit.value || !latestPlanTemplate.value) return
        await api.updatePlanVersion(planToEdit.value.id, latestPlanTemplate.value.version)
        feedback.value = '模板版本切换已安排。'
        break
      case 'stop':
        if (!planToEdit.value) return
        await api.stopPlan(planToEdit.value.id)
        feedback.value = '计划停用已安排。'
        break
      case 'exemption':
        await api.saveExemption(exemptionFields.value)
        feedback.value = '免检日已保存。'
        break
      case 'remove-exemption':
        await api.removeExemption(exemptionFields.value)
        feedback.value = '免检日已撤销。'
        break
    }
    dialog.value?.close()
    emit('changed')
    await load()
  } catch (error) {
    saveError.value = messageFor(error)
  } finally {
    saving.value = false
  }
}

function preventCancelWhileSaving(event: Event) {
  if (saving.value) event.preventDefault()
}

onMounted(load)
</script>

<template>
  <div class="planning-view">
    <header class="page-heading">
      <h1>检查模板与计划</h1>
      <p>按门店营业日和班次发布开店、营业中和闭店检查。</p>
    </header>

    <div v-if="feedback" class="notice" role="status">
      {{ feedback }}
      <ul v-if="batchResults.length" class="round-list">
        <li v-for="result in batchResults" :key="result.planId">{{ storeName(result.storeId) }} · {{ result.effectiveOn }} 生效</li>
      </ul>
    </div>
    <div v-if="loadError" class="notice error" role="alert">
      {{ loadError }}
      <button class="btn" type="button" :disabled="loading" @click="load">重试</button>
    </div>
    <p v-if="loading && !workspace" class="surface empty" role="status">正在读取检查计划…</p>

    <template v-if="workspace">
      <section v-if="canManagePlans" class="surface planning-panel" aria-labelledby="checklists-title">
        <div class="panel-heading">
          <h2 id="checklists-title">检查模板</h2>
          <button class="btn primary" type="button" :disabled="loading" @click="editTemplate()">新建模板</button>
        </div>
        <div v-if="workspace.templates.length" class="table-wrap" role="region" aria-label="模板列表" tabindex="0">
          <table>
            <thead><tr><th scope="col">模板名称</th><th scope="col">最新版本</th><th scope="col">检查项目</th><th scope="col">操作</th></tr></thead>
            <tbody>
              <tr v-for="template in workspace.templates" :key="template.id">
                <th scope="row">{{ template.title }}</th>
                <td>第 {{ template.version }} 版</td>
                <td>{{ template.items.length }} 项</td>
                <td>
                  <button class="btn" type="button" :disabled="loading" :aria-label="'编辑模板 ' + template.title" @click="editTemplate(template)">编辑</button>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <p v-else class="empty">暂无模板。新建模板后可安排门店执行。</p>
      </section>

      <section class="surface planning-panel" aria-labelledby="plans-title">
        <div class="panel-heading">
          <h2 id="plans-title">派单计划</h2>
          <div class="row-actions">
            <button v-if="canManagePlans" class="btn primary" type="button" :disabled="loading || !workspace.templates.length || !eligibleStores.length" @click="openPlan()">发布计划</button>
            <button class="btn" type="button" :disabled="loading || !workspace.templates.length || !groups.some(group => group.storeIds.length)" @click="openPlan(true)">批量发布计划</button>
            <button class="btn" type="button" :disabled="loading || !workspace.templates.length || !workspace.plans.length || !groups.length" @click="openBatchVersion">批量切换模板版本</button>
          </div>
        </div>
        <p v-if="!eligibleStores.length" class="panel-hint">请先在「门店与账号」配置至少一个门店班次。</p>
        <div v-if="workspace.plans.length" class="table-wrap" role="region" aria-label="计划列表" tabindex="0">
          <table>
            <thead><tr><th scope="col">模板名称</th><th scope="col">检查类型</th><th scope="col">门店与班次</th><th scope="col">派单周期</th><th scope="col">模板版本</th><th scope="col">状态</th><th v-if="canManagePlans" scope="col">操作</th></tr></thead>
            <tbody>
              <tr v-for="plan in workspace.plans" :key="plan.id">
                <th scope="row">{{ plan.title }}</th>
                <td>
                  {{ inspectionTypeName(plan.inspectionType) }}
                  <ul v-if="plan.rounds?.length" class="round-list">
                    <li v-for="round in plan.rounds" :key="round.startsAt"><small>{{ round.name }} · {{ round.startsAt.slice(0, 5) }}–{{ round.endsAt.slice(0, 5) }}</small></li>
                  </ul>
                </td>
                <td>{{ storeName(plan.storeId) }} · {{ shiftName(plan.shiftId) }}</td>
                <td>
                  <div>{{ planFrequency(plan) }}</div>
                  <div><small>{{ plan.startsOn }} 起</small></div>
                  <div v-if="plan.endsBefore"><small>{{ plan.endsBefore }} 起停止下发</small></div>
                </td>
                <td>第 {{ plan.version }} 版<small v-if="plan.revisionStartsOn > plan.startsOn"> · {{ plan.revisionStartsOn }} 生效</small></td>
                <td><span class="badge">{{ planStatus(plan) }}</span></td>
                <td v-if="canManagePlans">
                  <div v-if="plan.templateId && !plan.endsBefore" class="row-actions">
                    <button v-if="hasNewVersion(plan)" class="btn" type="button" :disabled="loading" @click="editPlan('version', plan)">切换新版</button>
                    <button class="btn" type="button" :disabled="loading" @click="editPlan('stop', plan)">停用</button>
                  </div>
                  <span v-else>—</span>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <p v-else class="empty">暂无派单计划。</p>
      </section>

      <section v-if="canManagePlans" class="surface planning-panel" aria-labelledby="exemptions-title">
        <div class="panel-heading">
          <h2 id="exemptions-title">门店停业与免检</h2>
          <button class="btn primary" type="button" :disabled="loading || !workspace.stores.length" @click="editExemption()">登记免检日</button>
        </div>
        <div v-if="workspace.exemptions?.length" class="table-wrap" role="region" aria-label="免检日列表" tabindex="0">
          <table>
            <thead><tr><th scope="col">门店</th><th scope="col">营业日</th><th scope="col">类型</th><th scope="col">操作</th></tr></thead>
            <tbody>
              <tr v-for="entry in workspace.exemptions" :key="entry.storeId + ':' + entry.businessDate">
                <th scope="row">{{ storeName(entry.storeId) }}</th>
                <td>{{ entry.businessDate }}</td>
                <td>{{ EXEMPTION_NAMES[entry.kind] }}</td>
                <td>
                  <div class="row-actions">
                    <button class="btn" type="button" :disabled="loading" @click="editExemption(entry)">修改类型</button>
                    <button v-if="canRemoveExemption(entry)" class="btn" type="button" :disabled="loading" @click="editExemption(entry, true)">撤销</button>
                  </div>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <p v-else class="empty">暂无当前或未来的免检日。</p>
      </section>
    </template>

    <dialog ref="dialog" class="surface planning-dialog" aria-labelledby="planning-dialog-title" @cancel="preventCancelWhileSaving">
      <form @submit.prevent="save">
        <h2 id="planning-dialog-title">{{ dialogTitle }}</h2>
        <fieldset class="planning-fields" :disabled="saving">
          <template v-if="editor === 'batch-publish' || editor === 'batch-version'">
            <label for="plan-group">片区</label>
            <select id="plan-group" v-model="groupId" required @change="selectBatchGroup">
              <option v-for="group in groups" :key="group.id" :value="group.id">{{ group.name }}</option>
            </select>
          </template>
          <template v-if="editor === 'checklist'">
            <label for="checklist-title">模板名称</label>
            <input id="checklist-title" v-model.trim="templateTitle" :maxlength="MAX_TEXT_LENGTH" required>
            <p v-if="templateToEdit" class="field-hint">当前第 {{ templateToEdit.version }} 版。保存后，可在派单计划中切换到新版本。</p>
            <fieldset v-for="(item, index) in items" :key="item.key" class="checklist-item">
              <legend>检查项 {{ index + 1 }}</legend>
              <div class="item-fields">
                <label>
                  检查内容
                  <input v-model.trim="item.title" :maxlength="MAX_TEXT_LENGTH" required>
                </label>
                <label>
                  所属区域
                  <input v-model.trim="item.area" :maxlength="MAX_TEXT_LENGTH" required>
                </label>
                <label>
                  填报方式
                  <select v-model="item.inputType" @change="updateItemIssueRule(item)">
                    <option value="PASS_FAIL">正常／异常</option>
                    <option value="NUMERIC">数值读数</option>
                  </select>
                </label>
              </div>
              <div v-if="item.inputType === 'NUMERIC'" class="item-fields item-options">
                <label>
                  计量单位
                  <input v-model.trim="item.unit" :maxlength="MAX_UNIT_LENGTH" placeholder="如 °C" required>
                </label>
                <label>
                  合格下限
                  <input v-model.trim="item.minValue" :pattern="INSPECTION_DECIMAL_PATTERN" title="最多 9 位整数和 3 位小数">
                </label>
                <label>
                  合格上限
                  <input v-model.trim="item.maxValue" :pattern="INSPECTION_DECIMAL_PATTERN" title="最多 9 位整数和 3 位小数">
                </label>
              </div>
              <p v-if="item.inputType === 'NUMERIC'" class="field-hint item-options">至少填写一个限值，达到限值时判定为正常。</p>
              <div class="row-actions item-options">
                <label class="checkbox-row">
                  <input v-model="item.createsIssue" type="checkbox" :disabled="item.inputType === 'NUMERIC'" @change="updateItemIssueRule(item)"> 异常时建单
                </label>
                <label class="checkbox-row"><input v-model="item.requiresPhotoOnFailure" type="checkbox"> 异常时必拍照</label>
                <label class="checkbox-row"><input v-model="item.allowNotApplicable" type="checkbox"> 允许填不适用</label>
                <button class="btn remove-item" type="button" :disabled="items.length === 1"
                  :aria-label="'移除检查项 ' + (index + 1)" @click="items.splice(index, 1)">移除</button>
              </div>
              <div v-if="item.createsIssue" class="item-fields item-options">
                <label>
                  异常等级
                  <select v-model="item.severity">
                    <option v-for="(name, severity) in ISSUE_SEVERITY_NAMES" :key="severity" :value="severity">{{ name }}</option>
                  </select>
                </label>
                <label>
                  处理时限（小时）
                  <input v-model.number="item.issueSlaHours" type="number" min="1" :max="MAX_ISSUE_SLA_HOURS" placeholder="留空沿用全局时限">
                </label>
              </div>
            </fieldset>
            <button class="btn add-item" type="button" :disabled="items.length >= MAX_ITEMS" @click="addItem">添加检查项</button>
          </template>
          <template v-else-if="editor === 'publish' || editor === 'batch-publish'">
            <label for="plan-type">检查类型</label>
            <select id="plan-type" v-model="planFields.inspectionType" aria-describedby="plan-deadline">
              <option value="CLOSING">闭店检查</option>
              <option value="OPENING">开店检查</option>
              <option value="ROUTINE">营业中巡检</option>
            </select>
            <label for="plan-template">检查模板</label>
            <select id="plan-template" v-model="planFields.templateId" required>
              <option v-for="template in workspace?.templates" :key="template.id" :value="template.id">{{ template.title }} · 第 {{ template.version }} 版</option>
            </select>
            <template v-if="editor === 'publish'">
              <label for="plan-store">门店</label>
              <select id="plan-store" v-model="planFields.storeId" required @change="selectStore">
                <option v-for="store in eligibleStores" :key="store.id" :value="store.id">{{ store.name }}</option>
              </select>
              <label for="plan-shift">执行班次</label>
              <select id="plan-shift" v-model="planFields.shiftId" required>
                <option v-for="shift in availableShifts" :key="shift.id" :value="shift.id">{{ shift.name }}</option>
              </select>
              <label for="plan-start">开始营业日</label>
              <input id="plan-start" v-model="planFields.startsOn" required type="date" :min="activeStore?.businessDate">
            </template>
            <template v-else>
              <p class="field-hint">已选 {{ selectedBatchStores.length }} / {{ MAX_BATCH_SIZE }} 家门店</p>
              <p v-if="!batchStores.length" class="field-hint">此片区暂无可用门店。</p>
              <fieldset v-for="entry in batchStores" :key="entry.storeId" class="checklist-item">
                <legend>{{ storeName(entry.storeId) }}</legend>
                <label class="checkbox-row">
                  <input v-model="entry.selected" type="checkbox" :disabled="!entry.shiftId || (!entry.selected && selectedBatchStores.length >= MAX_BATCH_SIZE)">
                  选择 {{ storeName(entry.storeId) }}
                </label>
                <p v-if="!shiftsForStore(entry.storeId).length" class="field-hint">该门店暂无班次。</p>
                <div v-if="entry.selected" class="item-fields">
                  <div class="batch-field">
                    <label :for="`batch-shift-${entry.storeId}`">执行班次</label>
                    <select :id="`batch-shift-${entry.storeId}`" v-model="entry.shiftId" required>
                      <option v-for="shift in shiftsForStore(entry.storeId)" :key="shift.id" :value="shift.id">{{ shift.name }}</option>
                    </select>
                  </div>
                  <div class="batch-field">
                    <label :for="`batch-start-${entry.storeId}`">开始营业日</label>
                    <input :id="`batch-start-${entry.storeId}`" v-model="entry.startsOn" type="date" required :min="entry.businessDate">
                  </div>
                </div>
              </fieldset>
            </template>
            <p v-if="planFields.inspectionType === 'ROUTINE'" id="plan-deadline" class="field-hint">按所选门店的当地时间填写每轮的开始和截止时间，同一计划内的时段不能重叠。</p>
            <p v-else id="plan-deadline" class="field-hint">{{ inspectionTypeName(planFields.inspectionType) }}以班次{{ planFields.inspectionType === 'OPENING' ? '开始' : '结束' }}时间为截止。</p>
            <label for="plan-frequency">派单周期</label>
            <select id="plan-frequency" v-model="planFields.frequency">
              <option value="DAILY">每日</option>
              <option value="WEEKLY">每周指定星期</option>
              <option value="MONTHLY">每月指定日期</option>
            </select>
            <fieldset v-if="planFields.frequency === 'WEEKLY'" class="checklist-item">
              <legend>派单星期（可多选）</legend>
              <div class="row-actions">
                <label v-for="(day, index) in WEEKDAYS" :key="day" class="checkbox-row">
                  <input v-model="weekdays" type="checkbox" :value="index + 1"> 周{{ day }}
                </label>
              </div>
            </fieldset>
            <template v-else-if="planFields.frequency === 'MONTHLY'">
              <label for="plan-month-day">每月第几日</label>
              <input id="plan-month-day" v-model.number="monthDay" type="number" min="1" :max="MAX_MONTH_DAY" required aria-describedby="plan-month-day-hint">
              <p id="plan-month-day-hint" class="field-hint">当月没有指定日期时跳过该月。</p>
            </template>
            <template v-if="planFields.inspectionType === 'ROUTINE'">
              <fieldset v-for="(round, index) in rounds" :key="round.key" class="checklist-item">
                <legend>巡检轮次 {{ index + 1 }}</legend>
                <div class="item-fields">
                  <label>
                    轮次名称
                    <input v-model.trim="round.name" :maxlength="MAX_ROUND_NAME_LENGTH" required>
                  </label>
                  <label>
                    开始时间
                    <input v-model="round.startsAt" type="time" required>
                  </label>
                  <label>
                    截止时间
                    <input v-model="round.endsAt" type="time" required>
                  </label>
                </div>
                <div class="row-actions item-options">
                  <button class="btn remove-item" type="button" :disabled="rounds.length === 1"
                    :aria-label="'移除轮次 ' + (index + 1)" @click="rounds.splice(index, 1)">移除</button>
                </div>
              </fieldset>
              <button class="btn add-item" type="button" :disabled="rounds.length >= MAX_ROUNDS" @click="addRound">添加轮次</button>
            </template>
          </template>
          <template v-else-if="editor === 'batch-version'">
            <label for="batch-version-template">检查模板</label>
            <select id="batch-version-template" v-model="planFields.templateId" required @change="selectedPlans = []">
              <option v-for="template in workspace?.templates" :key="template.id" :value="template.id">{{ template.title }} · 第 {{ template.version }} 版</option>
            </select>
            <fieldset class="checklist-item">
              <legend>待换版计划</legend>
              <p v-if="!versionCandidates.length" class="field-hint">该片区内暂无待换版的同模板计划。</p>
              <label v-for="plan in versionCandidates" :key="plan.id" class="checkbox-row">
                <input v-model="selectedPlans" type="checkbox" :value="plan.id" :disabled="!selectedPlans.includes(plan.id) && selectedPlans.length >= MAX_BATCH_SIZE">
                {{ storeName(plan.storeId) }} · {{ shiftName(plan.shiftId) }} · {{ inspectionTypeName(plan.inspectionType) }} · 第 {{ plan.version }} 版
              </label>
              <p class="field-hint">已选 {{ selectedPlans.length }} / {{ MAX_BATCH_SIZE }} 份计划。提交后显示各店生效日。</p>
            </fieldset>
          </template>
          <template v-else-if="editor === 'exemption'">
            <p v-if="exemptionToEdit" class="plan-context">{{ storeName(exemptionFields.storeId) }} · {{ exemptionFields.businessDate }}</p>
            <template v-else>
              <label for="exemption-store">门店</label>
              <select id="exemption-store" v-model="exemptionFields.storeId" required>
                <option v-for="store in workspace?.stores" :key="store.id" :value="store.id">{{ store.name }}</option>
              </select>
              <label for="exemption-date">营业日</label>
              <input id="exemption-date" v-model="exemptionFields.businessDate" type="date" required :min="exemptionStore?.businessDate">
            </template>
            <label for="exemption-kind">免检类型</label>
            <select id="exemption-kind" v-model="exemptionFields.kind">
              <option v-for="(name, kind) in EXEMPTION_NAMES" :key="kind" :value="kind">{{ name }}</option>
            </select>
            <p class="field-hint">该店当天尚未派发的检查将跳过。已派发的检查继续执行并计入周报。</p>
          </template>
          <template v-else-if="editor === 'remove-exemption'">
            <p class="plan-context">{{ storeName(exemptionFields.storeId) }} · {{ exemptionFields.businessDate }}</p>
            <p class="field-hint">撤销后，该门店当天恢复按计划派发检查。</p>
          </template>
          <template v-else-if="planToEdit">
            <p class="plan-context">{{ planToEdit.title }} · {{ inspectionTypeName(planToEdit.inspectionType) }} · {{ storeName(planToEdit.storeId) }} · {{ shiftName(planToEdit.shiftId) }}</p>
            <p v-if="editor === 'version'" class="field-hint">切换至第 {{ latestPlanTemplate?.version }} 版后，从下一营业日开始的新任务采用此版本。尚未开始的计划从计划开始日采用新版本。</p>
            <p v-else class="field-hint">从下一营业日起停止下发任务。尚未开始的计划从计划开始日停用。门店可以继续处理已下发的任务。</p>
          </template>
        </fieldset>
        <p v-if="saveError" class="notice error" role="alert">{{ saveError }}</p>
        <div class="row-actions dialog-actions">
          <button class="btn" type="button" :disabled="saving" @click="dialog?.close()">取消</button>
          <button class="btn primary" type="submit" :disabled="saving">{{ saving ? '正在提交…' : editor === 'checklist' ? '保存模板' : '确认' }}</button>
        </div>
      </form>
    </dialog>
  </div>
</template>

<style scoped>
.planning-view { display: grid; gap: 14px; }
.planning-view .page-heading, .planning-view .notice { margin-bottom: 0; }
.planning-panel { min-width: 0; overflow: hidden; }
.panel-heading, .row-actions { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.panel-heading { justify-content: space-between; padding: 12px 16px; }
.panel-heading h2, .planning-dialog h2 { margin: 0; font-size: 17px; }
.table-wrap { overflow-x: auto; }
table { width: 100%; border-collapse: collapse; }
thead { background: var(--bg-subtle); }
th, td { padding: 9px 16px; border-top: 1px solid var(--border-subtle); text-align: start; }
th { font-weight: 650; }
td, small { color: var(--ink-secondary); }
.round-list { padding: 0; margin: 4px 0 0; list-style: none; }
.row-actions .btn { white-space: nowrap; }
.planning-dialog { width: min(560px, calc(100% - 24px)); max-height: calc(100% - 24px); padding: 18px; }
.planning-dialog::backdrop { background: #18212b8c; }
.planning-dialog form, .planning-fields { display: grid; gap: 12px; }
.planning-fields { min-width: 0; margin: 0; padding: 0; border: 0; }
.planning-fields label, .checklist-item legend { font-weight: 650; }
.checklist-item { min-width: 0; margin: 0; padding: 10px; border: 1px solid var(--border-subtle); border-radius: var(--radius-sm); }
.item-fields { display: grid; grid-template-columns: repeat(auto-fit, minmax(150px, 1fr)); gap: 8px; }
.item-fields label { display: grid; gap: 4px; min-width: 0; }
.batch-field { display: grid; gap: 4px; min-width: 0; }
.item-fields input { width: 100%; }
.item-options { margin-top: 8px; }
.checkbox-row { display: flex; align-items: center; gap: 6px; min-height: 32px; }
.field-hint, .panel-hint { margin: 0; color: var(--ink-secondary); font-size: 13px; }
.panel-hint { padding: 0 16px; }
.plan-context { margin: 0; font-weight: 650; }
.remove-item { margin-inline-start: auto; }
.add-item { justify-self: start; }
.dialog-actions { justify-content: flex-end; }
</style>
