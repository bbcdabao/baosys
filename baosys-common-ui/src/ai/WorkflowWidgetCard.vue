<template>
  <div
    class="bao-widget-card"
    :class="{ 'is-secure': hasSensitiveField, 'is-compact': compact }"
  >
    <div class="bao-widget-header">
      <div class="bao-widget-title-row">
        <span class="bao-widget-title">{{ widget.title }}</span>
        <ATag
          v-if="widget.mode === 'MINI_FORM'"
          size="small"
          color="arcoblue"
        >
          {{ labels.miniFormTag }}
        </ATag>
        <ATag
          v-if="hasSensitiveField"
          size="small"
          color="orange"
        >
          {{ labels.secureTag }}
        </ATag>
      </div>
      <div
        v-if="widget.description"
        class="bao-widget-desc"
      >
        {{ widget.description }}
      </div>
    </div>

    <div class="bao-widget-fields">
      <div
        v-for="field in widget.fields"
        :key="field.slotKey"
        class="bao-widget-field"
      >
        <div
          v-if="widget.mode === 'MINI_FORM' || field.widgetType === 'TREE_SELECT'"
          class="bao-field-label"
        >
          <span>{{ field.label }}</span>
          <span
            v-if="field.required"
            class="bao-field-required"
          >
            *
          </span>
          <ATag
            v-if="field.sensitive"
            size="small"
            color="orange"
          >
            {{ labels.encrypted }}
          </ATag>
        </div>

        <!-- 敏感密码 / 密钥输入 -->
        <AInputPassword
          v-if="field.sensitive || field.widgetType === 'PASSWORD'"
          :model-value="stringValue(field.slotKey)"
          :placeholder="field.placeholder || field.label"
          :disabled="busy"
          allow-clear
          @update:model-value="(val: string) => setFieldValue(field.slotKey, val)"
          @press-enter="handleSingleEnter"
        />

        <!-- 布尔开关 -->
        <div
          v-else-if="field.widgetType === 'SWITCH'"
          class="bao-switch-row"
        >
          <ASwitch
            :model-value="booleanValue(field.slotKey)"
            :disabled="busy"
            @change="(val) => setFieldValue(field.slotKey, Boolean(val))"
          />
          <span class="bao-switch-text">
            {{ booleanValue(field.slotKey) ? labels.yes : labels.no }}
          </span>
        </div>

        <!-- 单选胶囊 -->
        <div
          v-else-if="field.widgetType === 'RADIO'"
          class="bao-radio-grid"
        >
          <button
            v-for="opt in field.options"
            :key="opt.value"
            type="button"
            class="bao-radio-chip"
            :class="{ 'is-selected': stringValue(field.slotKey) === opt.value }"
            :disabled="busy"
            @click="setFieldValue(field.slotKey, opt.value)"
          >
            <span class="bao-radio-chip-label">{{ opt.label }}</span>
            <span
              v-if="opt.description && opt.description !== opt.label"
              class="bao-radio-chip-desc"
            >
              {{ opt.description }}
            </span>
          </button>
        </div>

        <!-- 下拉单选 -->
        <ASelect
          v-else-if="field.widgetType === 'SELECT'"
          :model-value="stringValue(field.slotKey) || undefined"
          :placeholder="field.placeholder || field.label"
          :disabled="busy"
          allow-search
          allow-clear
          :allow-create="field.allowCustomInput"
          @change="(val) => setFieldValue(field.slotKey, val ?? '')"
        >
          <AOption
            v-for="opt in field.options"
            :key="opt.value"
            :value="opt.value"
          >
            {{ opt.label }}
          </AOption>
        </ASelect>

        <!-- 多选复选框组 -->
        <ACheckboxGroup
          v-else-if="field.widgetType === 'CHECKBOX_GROUP'"
          :model-value="arrayValue(field.slotKey)"
          :disabled="busy"
          @change="
            (vals) =>
              setFieldValue(
                field.slotKey,
                vals.map((v) => String(v))
              )
          "
        >
          <div class="bao-checkbox-grid">
            <ACheckbox
              v-for="opt in field.options"
              :key="opt.value"
              :value="opt.value"
            >
              {{ opt.label }}
            </ACheckbox>
          </div>
        </ACheckboxGroup>

        <!-- 多选下拉 / 自由标签 -->
        <ASelect
          v-else-if="field.widgetType === 'MULTI_SELECT'"
          :model-value="arrayValue(field.slotKey)"
          :placeholder="field.placeholder || field.label"
          :disabled="busy"
          multiple
          allow-search
          allow-clear
          :allow-create="field.allowCustomInput || field.options.length === 0"
          @change="(vals) => setFieldValue(field.slotKey, normalizeStringArray(vals))"
        >
          <AOption
            v-for="opt in field.options"
            :key="opt.value"
            :value="opt.value"
          >
            {{ opt.label }}
          </AOption>
        </ASelect>

        <!-- 树形 / 分组权限勾选器 -->
        <div
          v-else-if="field.widgetType === 'TREE_SELECT'"
          class="bao-tree-box"
        >
          <div class="bao-tree-toolbar">
            <AInput
              v-model="treeSearch[field.slotKey]"
              size="small"
              :placeholder="labels.searchTree"
              allow-clear
            />
            <span class="bao-tree-count">
              {{ labels.selectedCount(arrayValue(field.slotKey).length) }}
            </span>
            <AButton
              v-if="arrayValue(field.slotKey).length > 0"
              size="mini"
              type="text"
              :disabled="busy"
              @click="setFieldValue(field.slotKey, [])"
            >
              {{ labels.clear }}
            </AButton>
          </div>

          <div
            v-if="filteredTreeOptions(field).length === 0"
            class="bao-tree-empty"
          >
            {{ labels.noOptions }}
          </div>

          <div
            v-else
            class="bao-tree-groups"
          >
            <div
              v-for="group in filteredTreeOptions(field)"
              :key="group.value"
              class="bao-tree-group"
            >
              <div class="bao-tree-group-head">
                <ACheckbox
                  :model-value="isGroupChecked(field, group)"
                  :indeterminate="isGroupIndeterminate(field, group)"
                  :disabled="busy"
                  @change="(checked) => toggleTreeGroup(field, group, Boolean(checked))"
                >
                  <strong>{{ group.label }}</strong>
                  <span class="bao-tree-code">({{ group.value }})</span>
                </ACheckbox>
                <span
                  v-if="group.children && group.children.length > 0"
                  class="bao-tree-group-stat"
                >
                  {{ countGroupSelected(field, group) }}/{{ group.children.length }}
                </span>
              </div>

              <div
                v-if="group.children && group.children.length > 0"
                class="bao-tree-children"
              >
                <label
                  v-for="child in group.children"
                  :key="child.value"
                  class="bao-tree-leaf"
                  :class="{ 'is-checked': arrayValue(field.slotKey).includes(child.value) }"
                >
                  <ACheckbox
                    :model-value="arrayValue(field.slotKey).includes(child.value)"
                    :disabled="busy"
                    @change="
                      (checked) => toggleTreeChild(field, group, child.value, Boolean(checked))
                    "
                  >
                    <span class="bao-tree-leaf-label">{{ child.label }}</span>
                    <span
                      v-if="child.value !== child.label"
                      class="bao-tree-code"
                    >
                      {{ child.value }}
                    </span>
                  </ACheckbox>
                </label>
              </div>
            </div>
          </div>
        </div>

        <!-- 日期 / 日期时间选择 -->
        <ADatePicker
          v-else-if="field.widgetType === 'DATE' || field.widgetType === 'DATE_TIME'"
          :model-value="stringValue(field.slotKey) || undefined"
          :show-time="field.widgetType === 'DATE_TIME'"
          :format="field.widgetType === 'DATE_TIME' ? 'YYYY-MM-DD HH:mm:ss' : 'YYYY-MM-DD'"
          :value-format="field.widgetType === 'DATE_TIME' ? 'YYYY-MM-DD HH:mm:ss' : 'YYYY-MM-DD'"
          :placeholder="field.placeholder || field.label"
          :disabled="busy"
          style="width: 100%"
          @change="(val) => setFieldValue(field.slotKey, val ? String(val) : '')"
        />

        <!-- 数值输入 -->
        <AInputNumber
          v-else-if="field.widgetType === 'NUMBER'"
          :model-value="numberValue(field.slotKey)"
          :placeholder="field.placeholder || field.label"
          :disabled="busy"
          @change="(val) => setFieldValue(field.slotKey, val)"
        />

        <!-- 默认文本输入 -->
        <AInput
          v-else
          :model-value="stringValue(field.slotKey)"
          :placeholder="field.placeholder || field.label"
          :disabled="busy"
          allow-clear
          @update:model-value="(val: string) => setFieldValue(field.slotKey, val)"
          @press-enter="handleSingleEnter"
        />

        <div
          v-if="fieldErrors[field.slotKey]"
          class="bao-field-error"
        >
          {{ fieldErrors[field.slotKey] }}
        </div>
      </div>
    </div>

    <div class="bao-widget-footer">
      <ASpace>
        <AButton
          type="primary"
          size="small"
          :loading="busy"
          @click="handleSubmit"
        >
          {{ widget.submitLabel || labels.submit }}
        </AButton>
      </ASpace>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, reactive, watch } from 'vue'
import {
  Button as AButton,
  Checkbox as ACheckbox,
  CheckboxGroup as ACheckboxGroup,
  DatePicker as ADatePicker,
  Input as AInput,
  InputNumber as AInputNumber,
  InputPassword as AInputPassword,
  Option as AOption,
  Select as ASelect,
  Space as ASpace,
  Switch as ASwitch,
  Tag as ATag
} from '@arco-design/web-vue'
import '@arco-design/web-vue/es/button/style/css.js'
import '@arco-design/web-vue/es/checkbox/style/css.js'
import '@arco-design/web-vue/es/date-picker/style/css.js'
import '@arco-design/web-vue/es/input/style/css.js'
import '@arco-design/web-vue/es/input-number/style/css.js'
import '@arco-design/web-vue/es/select/style/css.js'
import '@arco-design/web-vue/es/space/style/css.js'
import '@arco-design/web-vue/es/switch/style/css.js'
import '@arco-design/web-vue/es/tag/style/css.js'
import { useLocale } from '@baosys/common-ui/i18n'
import type {
  AiSubmitWidgetInputPayload,
  AiWidgetOptionItem,
  AiWorkflowActiveWidget,
  AiWorkflowWidgetField
} from './types'

const props = withDefaults(
  defineProps<{
    widget: AiWorkflowActiveWidget
    busy?: boolean
    compact?: boolean
  }>(),
  {
    busy: false,
    compact: false
  }
)

const emit = defineEmits<{
  submit: [payload: AiSubmitWidgetInputPayload]
}>()

const { locale } = useLocale()
const labels = computed(() =>
  locale.value === 'en-US'
    ? {
        miniFormTag: 'Mini Form',
        secureTag: 'Encrypted Vault',
        encrypted: 'Secure',
        yes: 'Yes',
        no: 'No',
        searchTree: 'Search options...',
        selectedCount: (count: number) => `${count} selected`,
        clear: 'Clear',
        noOptions: 'No options available',
        requiredError: (label: string) => `${label} is required`,
        submit: 'Submit'
      }
    : {
        miniFormTag: '微表单',
        secureTag: '加密保险箱',
        encrypted: '密文直传',
        yes: '是',
        no: '否',
        searchTree: '搜索权限或选项...',
        selectedCount: (count: number) => `已选 ${count} 项`,
        clear: '清空',
        noOptions: '暂无可选项',
        requiredError: (label: string) => `请填写或选择「${label}」`,
        submit: '确认提交'
      }
)

const formState = reactive<Record<string, unknown>>({})
const fieldErrors = reactive<Record<string, string>>({})
const treeSearch = reactive<Record<string, string>>({})

const hasSensitiveField = computed(() =>
  props.widget.fields.some((f) => f.sensitive || f.widgetType === 'PASSWORD')
)

function initFormState() {
  for (const key of Object.keys(formState)) {
    delete formState[key]
  }
  for (const key of Object.keys(fieldErrors)) {
    delete fieldErrors[key]
  }
  for (const field of props.widget.fields) {
    const initial = field.currentValue ?? field.defaultValue
    if (field.sensitive || field.widgetType === 'PASSWORD') {
      formState[field.slotKey] = ''
    } else if (field.widgetType === 'SWITCH' || field.valueType === 'BOOLEAN') {
      formState[field.slotKey] = initial === null || initial === undefined ? true : Boolean(initial)
    } else if (
      field.valueType === 'STRING_ARRAY' ||
      field.widgetType === 'MULTI_SELECT' ||
      field.widgetType === 'CHECKBOX_GROUP' ||
      field.widgetType === 'TREE_SELECT'
    ) {
      formState[field.slotKey] = Array.isArray(initial) ? initial.map((v) => String(v)) : []
    } else if (field.widgetType === 'NUMBER') {
      formState[field.slotKey] = typeof initial === 'number' ? initial : undefined
    } else {
      formState[field.slotKey] = initial === null || initial === undefined ? '' : String(initial)
    }
  }
}

watch(
  () => props.widget,
  () => {
    initFormState()
  },
  { immediate: true, deep: true }
)

function setFieldValue(slotKey: string, value: unknown) {
  formState[slotKey] = value
  if (fieldErrors[slotKey]) {
    delete fieldErrors[slotKey]
  }
}

function stringValue(slotKey: string): string {
  const val = formState[slotKey]
  return val === null || val === undefined ? '' : String(val)
}

function booleanValue(slotKey: string): boolean {
  return Boolean(formState[slotKey])
}

function numberValue(slotKey: string): number | undefined {
  const val = formState[slotKey]
  return typeof val === 'number' && !Number.isNaN(val) ? val : undefined
}

function arrayValue(slotKey: string): string[] {
  const val = formState[slotKey]
  return Array.isArray(val) ? val.map((v) => String(v)) : []
}

function normalizeStringArray(vals: unknown): string[] {
  if (!Array.isArray(vals)) {
    return []
  }
  return vals.map((v) => String(v).trim()).filter((v) => v.length > 0)
}

function filteredTreeOptions(field: AiWorkflowWidgetField): AiWidgetOptionItem[] {
  const keyword = (treeSearch[field.slotKey] || '').trim().toLowerCase()
  if (!keyword) {
    return field.options
  }
  const matched: AiWidgetOptionItem[] = []
  for (const group of field.options) {
    const groupHit =
      group.label.toLowerCase().includes(keyword) || group.value.toLowerCase().includes(keyword)
    const children = group.children || []
    if (groupHit) {
      matched.push(group)
      continue
    }
    const filteredChildren = children.filter(
      (c) => c.label.toLowerCase().includes(keyword) || c.value.toLowerCase().includes(keyword)
    )
    if (filteredChildren.length > 0) {
      matched.push({
        ...group,
        children: filteredChildren
      })
    }
  }
  return matched
}

function groupValues(field: AiWorkflowWidgetField, group: AiWidgetOptionItem): string[] {
  const children = (group.children || []).map((c) => c.value)
  if (children.length === 0) {
    return [group.value]
  }
  return field.includeParentValue ? [group.value, ...children] : children
}

function countGroupSelected(field: AiWorkflowWidgetField, group: AiWidgetOptionItem): number {
  const selected = new Set(arrayValue(field.slotKey))
  const children = group.children || []
  return children.filter((c) => selected.has(c.value)).length
}

function isGroupChecked(field: AiWorkflowWidgetField, group: AiWidgetOptionItem): boolean {
  const selected = new Set(arrayValue(field.slotKey))
  const targets = groupValues(field, group)
  return targets.length > 0 && targets.every((val) => selected.has(val))
}

function isGroupIndeterminate(field: AiWorkflowWidgetField, group: AiWidgetOptionItem): boolean {
  const selected = new Set(arrayValue(field.slotKey))
  const targets = groupValues(field, group)
  const hitCount = targets.filter((val) => selected.has(val)).length
  return hitCount > 0 && hitCount < targets.length
}

function toggleTreeGroup(
  field: AiWorkflowWidgetField,
  group: AiWidgetOptionItem,
  checked: boolean
) {
  const selected = new Set(arrayValue(field.slotKey))
  const targets = groupValues(field, group)
  if (checked) {
    for (const val of targets) {
      selected.add(val)
    }
  } else {
    selected.delete(group.value)
    for (const val of targets) {
      selected.delete(val)
    }
  }
  setFieldValue(field.slotKey, Array.from(selected))
}

function toggleTreeChild(
  field: AiWorkflowWidgetField,
  group: AiWidgetOptionItem,
  childValue: string,
  checked: boolean
) {
  const selected = new Set(arrayValue(field.slotKey))
  if (checked) {
    selected.add(childValue)
    if (field.includeParentValue) {
      selected.add(group.value)
    }
  } else {
    selected.delete(childValue)
    if (field.includeParentValue && group.children && group.children.length > 0) {
      const anySiblingSelected = group.children.some((c) => selected.has(c.value))
      if (!anySiblingSelected) {
        selected.delete(group.value)
      }
    }
  }
  setFieldValue(field.slotKey, Array.from(selected))
}

function handleSingleEnter() {
  if (props.widget.fields.length === 1) {
    handleSubmit()
  }
}

function handleSubmit() {
  if (props.busy) {
    return
  }
  const values: Record<string, unknown> = {}
  const sensitiveValues: Record<string, string> = {}
  let valid = true

  for (const field of props.widget.fields) {
    const raw = formState[field.slotKey]
    const isEmpty =
      raw === null ||
      raw === undefined ||
      (typeof raw === 'string' && raw.trim() === '') ||
      (Array.isArray(raw) && raw.length === 0)

    if (field.required && isEmpty) {
      fieldErrors[field.slotKey] = labels.value.requiredError(field.label)
      valid = false
      continue
    }

    if (field.sensitive || field.widgetType === 'PASSWORD') {
      if (!isEmpty) {
        sensitiveValues[field.slotKey] = String(raw)
      }
    } else if (!isEmpty || field.widgetType === 'SWITCH' || field.valueType === 'BOOLEAN') {
      values[field.slotKey] = raw
    }
  }

  if (!valid) {
    return
  }
  emit('submit', { values, sensitiveValues })
}
</script>

<style scoped>
.bao-widget-card {
  align-self: flex-start;
  width: 100%;
  max-width: 640px;
  padding: 12px 14px;
  border-radius: 10px;
  border: 1px solid var(--color-border-2);
  background: var(--color-bg-2);
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.bao-widget-card.is-compact {
  max-width: 100%;
  padding: 10px 12px;
}

.bao-widget-card.is-secure {
  border-color: rgb(var(--orange-5));
  background: var(--color-bg-2);
}

.bao-widget-header {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.bao-widget-title-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
}

.bao-widget-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--color-text-1);
}

.bao-widget-desc {
  font-size: 12px;
  color: var(--color-text-3);
  line-height: 1.5;
}

.bao-widget-fields {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.bao-widget-field {
  display: flex;
  flex-direction: column;
  gap: 5px;
}

.bao-field-label {
  display: flex;
  align-items: center;
  gap: 4px;
  font-size: 12px;
  font-weight: 600;
  color: var(--color-text-2);
}

.bao-field-required {
  color: rgb(var(--danger-6));
}

.bao-field-error {
  font-size: 12px;
  color: rgb(var(--danger-6));
}

.bao-switch-row {
  display: flex;
  align-items: center;
  gap: 8px;
}

.bao-switch-text {
  font-size: 12px;
  color: var(--color-text-2);
}

.bao-radio-grid {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.bao-radio-chip {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 2px;
  padding: 7px 12px;
  border-radius: 8px;
  border: 1px solid var(--color-border-2);
  background: var(--color-bg-1);
  color: var(--color-text-1);
  cursor: pointer;
  transition: all 0.15s ease;
  text-align: left;
}

.bao-radio-chip:hover:not(:disabled) {
  border-color: rgb(var(--primary-5));
}

.bao-radio-chip.is-selected {
  border-color: rgb(var(--primary-6));
  background: var(--color-primary-light-1);
  color: rgb(var(--primary-6));
}

.bao-radio-chip-label {
  font-size: 13px;
  font-weight: 500;
}

.bao-radio-chip-desc {
  font-size: 11px;
  color: var(--color-text-3);
}

.bao-checkbox-grid {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 14px;
}

.bao-tree-box {
  border: 1px solid var(--color-border-2);
  border-radius: 8px;
  background: var(--color-bg-1);
  padding: 8px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.bao-tree-toolbar {
  display: flex;
  align-items: center;
  gap: 8px;
}

.bao-tree-count {
  font-size: 12px;
  color: var(--color-text-3);
  white-space: nowrap;
}

.bao-tree-empty {
  padding: 12px;
  text-align: center;
  font-size: 12px;
  color: var(--color-text-3);
}

.bao-tree-groups {
  display: flex;
  flex-direction: column;
  gap: 8px;
  max-height: 240px;
  overflow-y: auto;
  padding-right: 2px;
}

.bao-tree-group {
  border: 1px solid var(--color-border-1);
  border-radius: 6px;
  background: var(--color-bg-2);
  overflow: hidden;
}

.bao-tree-group-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 6px 10px;
  background: var(--color-fill-1);
  border-bottom: 1px solid var(--color-border-1);
}

.bao-tree-group-stat {
  font-size: 11px;
  color: var(--color-text-3);
}

.bao-tree-children {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  padding: 8px 10px;
}

.bao-tree-leaf {
  display: inline-flex;
  align-items: center;
  padding: 3px 8px;
  border-radius: 6px;
  border: 1px solid var(--color-border-1);
  background: var(--color-bg-1);
  font-size: 12px;
  cursor: pointer;
}

.bao-tree-leaf.is-checked {
  border-color: rgb(var(--primary-5));
  background: var(--color-primary-light-1);
}

.bao-tree-leaf-label {
  font-size: 12px;
  color: var(--color-text-1);
}

.bao-tree-code {
  margin-left: 4px;
  font-size: 11px;
  color: var(--color-text-3);
}

.bao-widget-footer {
  display: flex;
  justify-content: flex-end;
  padding-top: 2px;
}
</style>
