<template>
  <a-drawer
    :visible="visible"
    :title="editingId ? t('template.editTitle') : t('template.createTitle')"
    :width="860"
    :ok-loading="submitting"
    :ok-text="t('common.save')"
    :cancel-text="t('common.cancel')"
    unmount-on-close
    @cancel="emit('update:visible', false)"
    @before-ok="handleSave"
  >
    <div
      v-if="!editingId"
      class="preset-bar"
    >
      <div class="preset-label">{{ t('template.quickPresetLabel') }}</div>
      <a-space wrap>
        <a-button
          v-for="preset in MANAGER_TEMPLATE_PRESETS"
          :key="preset.templateCode"
          size="mini"
          @click="applyPreset(preset)"
        >
          {{ preset.templateCode }} · {{ preset.name }}
        </a-button>
      </a-space>
    </div>

    <a-tabs v-model:active-key="activeTab">
      <a-tab-pane
        key="basic"
        :title="t('template.tabBasic')"
      >
        <a-form
          :model="form"
          layout="vertical"
        >
          <a-row :gutter="16">
            <a-col :span="12">
              <a-form-item
                :label="t('template.templateCode')"
                required
              >
                <a-input
                  v-model="form.templateCode"
                  :disabled="editingId !== null"
                  :placeholder="t('template.templateCodePlaceholder')"
                />
              </a-form-item>
            </a-col>
            <a-col :span="12">
              <a-form-item
                :label="t('template.name')"
                required
              >
                <a-input
                  v-model="form.name"
                  :placeholder="t('template.namePlaceholder')"
                />
              </a-form-item>
            </a-col>
          </a-row>

          <a-row :gutter="16">
            <a-col :span="8">
              <a-form-item
                :label="t('template.targetSystemCode')"
                required
              >
                <a-input
                  v-model="form.targetSystemCode"
                  placeholder="MGR"
                />
              </a-form-item>
            </a-col>
            <a-col :span="16">
              <a-form-item
                :label="t('template.targetService')"
                required
              >
                <a-select
                  v-model="form.targetServiceId"
                  :placeholder="t('template.targetServicePlaceholder')"
                >
                  <a-option
                    v-for="svc in targetServices"
                    :key="svc.id"
                    :value="svc.id"
                  >
                    {{ svc.serviceCode }} · {{ svc.name }} ({{ svc.baseUrl }})
                  </a-option>
                </a-select>
              </a-form-item>
            </a-col>
          </a-row>

          <a-row :gutter="16">
            <a-col :span="12">
              <a-form-item :label="t('template.requiredPermission')">
                <a-input
                  v-model="form.requiredPermission"
                  :placeholder="t('template.requiredPermissionPlaceholder')"
                />
              </a-form-item>
            </a-col>
            <a-col :span="12">
              <a-form-item :label="t('template.riskFilterPlaceholder')">
                <a-select v-model="form.riskLevel">
                  <a-option value="READ">{{ t('template.riskRead') }}</a-option>
                  <a-option value="WRITE">{{ t('template.riskWrite') }}</a-option>
                  <a-option value="DANGEROUS">{{ t('template.riskDangerous') }}</a-option>
                </a-select>
              </a-form-item>
            </a-col>
          </a-row>

          <a-form-item
            :label="t('template.intentDescription')"
            required
          >
            <a-textarea
              v-model="form.intentDescription"
              :auto-size="{ minRows: 3, maxRows: 6 }"
              :placeholder="t('template.intentDescriptionPlaceholder')"
            />
          </a-form-item>

          <a-form-item :label="t('template.sampleUtterances')">
            <a-textarea
              v-model="sampleUtterancesText"
              :auto-size="{ minRows: 3, maxRows: 6 }"
              :placeholder="t('template.sampleUtterancesPlaceholder')"
            />
          </a-form-item>

          <a-checkbox v-model="form.enabled">{{ t('common.enabled') }}</a-checkbox>
        </a-form>
      </a-tab-pane>

      <a-tab-pane
        key="http"
        :title="t('template.tabHttp')"
      >
        <a-form
          :model="form"
          layout="vertical"
        >
          <a-row :gutter="16">
            <a-col :span="6">
              <a-form-item
                :label="t('template.httpMethod')"
                required
              >
                <a-select v-model="form.httpMethod">
                  <a-option value="GET">GET</a-option>
                  <a-option value="POST">POST</a-option>
                  <a-option value="PUT">PUT</a-option>
                  <a-option value="DELETE">DELETE</a-option>
                  <a-option value="PATCH">PATCH</a-option>
                </a-select>
              </a-form-item>
            </a-col>
            <a-col :span="18">
              <a-form-item
                :label="t('template.pathTemplate')"
                required
              >
                <a-input
                  v-model="form.pathTemplate"
                  :placeholder="t('template.pathTemplatePlaceholder')"
                />
              </a-form-item>
            </a-col>
          </a-row>

          <a-row :gutter="16">
            <a-col :span="12">
              <a-form-item :label="t('template.authMode')">
                <a-select v-model="form.authMode">
                  <a-option value="USER_JWT_PASSTHROUGH">{{
                    t('service.authPassthrough')
                  }}</a-option>
                  <a-option value="STATIC_HEADER">{{ t('service.authStaticHeader') }}</a-option>
                  <a-option value="NONE">{{ t('service.authNone') }}</a-option>
                </a-select>
              </a-form-item>
            </a-col>
            <a-col :span="12">
              <a-form-item :label="t('template.responseExtractPath')">
                <a-input
                  v-model="form.responseExtractPath"
                  :placeholder="t('template.responseExtractPathPlaceholder')"
                />
              </a-form-item>
            </a-col>
          </a-row>

          <a-form-item
            :label="t('template.queryParams')"
            :extra="t('template.queryParamsHint')"
          >
            <a-textarea
              v-model="queryTemplateJson"
              :auto-size="{ minRows: 2, maxRows: 5 }"
              placeholder='{"name": "{{name}}"}'
            />
          </a-form-item>

          <a-form-item
            :label="t('template.bodyTemplate')"
            :extra="t('template.bodyTemplateHint')"
          >
            <a-textarea
              v-model="form.bodyTemplate"
              :auto-size="{ minRows: 4, maxRows: 10 }"
              placeholder='{"name": "{{name}}", "enabled": {{enabled}}}'
            />
          </a-form-item>

          <a-form-item :label="t('template.replyMode')">
            <a-radio-group v-model="form.replyMode">
              <a-radio value="LLM_SUMMARY">{{ t('template.replyLlmSummary') }}</a-radio>
              <a-radio value="DIRECT_TEMPLATE">{{ t('template.replyDirectTemplate') }}</a-radio>
            </a-radio-group>
          </a-form-item>

          <a-form-item
            v-if="form.replyMode === 'LLM_SUMMARY'"
            :label="t('template.answerPrompt')"
          >
            <a-textarea
              v-model="form.answerPrompt"
              :auto-size="{ minRows: 2, maxRows: 4 }"
            />
          </a-form-item>
          <a-form-item
            v-else
            :label="t('template.directReplyTemplate')"
          >
            <a-textarea
              v-model="form.directReplyTemplate"
              :auto-size="{ minRows: 2, maxRows: 4 }"
            />
          </a-form-item>
        </a-form>
      </a-tab-pane>

      <a-tab-pane
        key="slots"
        :title="`${t('template.tabSlots')} (${slots.length})`"
      >
        <div class="slot-toolbar">
          <a-space>
            <span>{{ t('template.collectionStrategy') }}:</span>
            <a-select
              v-model="form.collectionStrategy"
              style="width: 240px"
            >
              <a-option value="ONE_BY_ONE">{{ t('template.strategyOneByOne') }}</a-option>
              <a-option value="BATCH_MISSING">{{ t('template.strategyBatchMissing') }}</a-option>
              <a-option value="AUTO_SMART">{{ t('template.strategyAutoSmart') }}</a-option>
            </a-select>
          </a-space>
          <a-button
            type="primary"
            size="small"
            @click="addSlot"
          >
            {{ t('template.addSlot') }}
          </a-button>
        </div>

        <a-empty
          v-if="slots.length === 0"
          :description="t('template.slotEmpty')"
        />

        <div
          v-for="(slot, idx) in slots"
          :key="idx"
          class="slot-card"
        >
          <div class="slot-card-header">
            <a-space>
              <a-tag color="arcoblue">#{{ idx + 1 }}</a-tag>
              <strong>{{ slot.slotKey || 'newSlot' }}</strong>
              <a-tag
                v-if="slot.required"
                color="red"
                size="small"
              >
                {{ t('template.slotRequired') }}
              </a-tag>
              <a-tag
                v-if="slot.sensitive || slot.valueType === 'PASSWORD'"
                color="orange"
                size="small"
              >
                {{ t('template.slotSensitive') }}
              </a-tag>
            </a-space>
            <a-space size="mini">
              <a-button
                size="mini"
                :disabled="idx === 0"
                @click="moveSlot(idx, -1)"
              >
                {{ t('template.moveUp') }}
              </a-button>
              <a-button
                size="mini"
                :disabled="idx === slots.length - 1"
                @click="moveSlot(idx, 1)"
              >
                {{ t('template.moveDown') }}
              </a-button>
              <a-button
                size="mini"
                status="danger"
                @click="removeSlot(idx)"
              >
                {{ t('common.delete') }}
              </a-button>
            </a-space>
          </div>

          <a-row :gutter="12">
            <a-col :span="8">
              <div class="mini-label">{{ t('template.slotKey') }}</div>
              <a-input
                v-model="slot.slotKey"
                size="small"
                placeholder="name"
              />
            </a-col>
            <a-col :span="8">
              <div class="mini-label">{{ t('template.slotLabel') }}</div>
              <a-input
                v-model="slot.label"
                size="small"
                placeholder="账户名称"
              />
            </a-col>
            <a-col :span="8">
              <div class="mini-label">{{ t('template.slotType') }}</div>
              <a-select
                v-model="slot.valueType"
                size="small"
                @change="onSlotTypeChange(slot)"
              >
                <a-option value="STRING">STRING</a-option>
                <a-option value="PASSWORD">PASSWORD (敏感)</a-option>
                <a-option value="INTEGER">INTEGER</a-option>
                <a-option value="NUMBER">NUMBER</a-option>
                <a-option value="BOOLEAN">BOOLEAN</a-option>
                <a-option value="ENUM">ENUM</a-option>
                <a-option value="STRING_ARRAY">STRING_ARRAY</a-option>
              </a-select>
            </a-col>
          </a-row>

          <a-row
            :gutter="12"
            style="margin-top: 8px"
          >
            <a-col :span="16">
              <div class="mini-label">{{ t('template.slotPromptQuestion') }}</div>
              <a-input
                v-model="slot.promptQuestion"
                size="small"
              />
            </a-col>
            <a-col :span="8">
              <div class="mini-label">{{ t('template.slotDefaultValue') }}</div>
              <a-input
                v-model="slot.defaultValueText"
                size="small"
                placeholder='true / 10 / ["AI"]'
              />
            </a-col>
          </a-row>

          <a-row
            :gutter="12"
            style="margin-top: 8px"
          >
            <a-col :span="14">
              <div class="mini-label">{{ t('template.slotExtractHint') }}</div>
              <a-input
                v-model="slot.extractHint"
                size="small"
              />
            </a-col>
            <a-col :span="10">
              <div class="mini-label">{{ t('template.slotEnumOptions') }}</div>
              <a-input
                v-model="slot.enumOptionsText"
                size="small"
                placeholder="MGR, AI"
              />
            </a-col>
          </a-row>

          <a-row
            :gutter="12"
            style="margin-top: 8px"
          >
            <a-col :span="6">
              <div class="mini-label">{{ t('template.slotMinLength') }}</div>
              <a-input-number
                v-model="slot.minLength"
                size="small"
                :min="0"
              />
            </a-col>
            <a-col :span="6">
              <div class="mini-label">{{ t('template.slotMaxLength') }}</div>
              <a-input-number
                v-model="slot.maxLength"
                size="small"
                :min="1"
              />
            </a-col>
            <a-col :span="12">
              <div class="mini-label">{{ t('template.slotErrorPrompt') }}</div>
              <a-input
                v-model="slot.errorPrompt"
                size="small"
              />
            </a-col>
          </a-row>

          <a-row
            :gutter="12"
            style="margin-top: 8px"
          >
            <a-col :span="12">
              <div class="mini-label">{{ t('template.slotLookupTemplate') }}</div>
              <a-input
                v-model="slot.lookupTemplateCode"
                size="small"
                placeholder="MGR_SESSION_LIST"
              />
            </a-col>
            <a-col :span="12">
              <div class="mini-label">{{ t('template.slotLookupQueryParam') }}</div>
              <a-input
                v-model="slot.lookupQueryParamKey"
                size="small"
                placeholder="userName"
              />
            </a-col>
          </a-row>

          <a-space style="margin-top: 8px">
            <a-checkbox v-model="slot.required">{{ t('template.slotRequired') }}</a-checkbox>
            <a-checkbox
              v-model="slot.sensitive"
              :disabled="slot.valueType === 'PASSWORD'"
            >
              {{ t('template.slotSensitive') }}
            </a-checkbox>
          </a-space>
        </div>
      </a-tab-pane>

      <a-tab-pane
        key="safety"
        :title="t('template.tabSafety')"
      >
        <a-form
          :model="form"
          layout="vertical"
        >
          <a-form-item>
            <a-checkbox v-model="form.confirmRequired">
              {{ t('template.confirmRequired') }}
            </a-checkbox>
          </a-form-item>

          <a-form-item
            v-if="form.confirmRequired"
            :label="t('template.confirmPromptTemplate')"
          >
            <a-textarea
              v-model="form.confirmPromptTemplate"
              :auto-size="{ minRows: 2, maxRows: 5 }"
            />
          </a-form-item>

          <a-divider />

          <div class="slot-toolbar">
            <strong>{{ t('template.errorRecoveryTitle') }}</strong>
            <a-button
              size="small"
              @click="addRecoveryRule"
            >
              {{ t('template.addRecoveryRule') }}
            </a-button>
          </div>

          <div
            v-for="(rule, rIdx) in recoveryRules"
            :key="rIdx"
            class="slot-card"
          >
            <a-row :gutter="12">
              <a-col :span="6">
                <div class="mini-label">{{ t('template.recoveryHttpStatus') }}</div>
                <a-input-number
                  v-model="rule.httpStatus"
                  size="small"
                  :min="400"
                  :max="599"
                />
              </a-col>
              <a-col :span="8">
                <div class="mini-label">{{ t('template.recoveryBizCode') }}</div>
                <a-input
                  v-model="rule.bizCode"
                  size="small"
                />
              </a-col>
              <a-col :span="8">
                <div class="mini-label">{{ t('template.recoveryTargetSlot') }}</div>
                <a-input
                  v-model="rule.targetSlotKey"
                  size="small"
                  placeholder="name"
                />
              </a-col>
              <a-col :span="2">
                <a-button
                  size="mini"
                  status="danger"
                  style="margin-top: 20px"
                  @click="recoveryRules.splice(rIdx, 1)"
                >
                  {{ t('common.delete') }}
                </a-button>
              </a-col>
            </a-row>
            <div
              class="mini-label"
              style="margin-top: 8px"
            >
              {{ t('template.recoveryRetryPrompt') }}
            </div>
            <a-input
              v-model="rule.retryPrompt"
              size="small"
            />
          </div>
        </a-form>
      </a-tab-pane>
    </a-tabs>
  </a-drawer>
</template>

<script setup lang="ts">
import { Message } from '@arco-design/web-vue'
import { reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { formatErrorMessage } from '@baosys/common-ui/i18n'
import { createTemplate, updateTemplate } from '@/api/template'
import {
  MANAGER_TEMPLATE_PRESETS,
  type ManagerTemplatePreset
} from '@/constants/managerTemplatePresets'
import type { TargetAuthMode, TargetService } from '@/types/targetService'
import type {
  ApiTemplateDetail,
  CollectionStrategy,
  ErrorRecoveryRuleItem,
  HttpMethodType,
  ReplyMode,
  RiskLevel,
  SaveApiTemplatePayload,
  SlotValueType,
  TemplateSlotItem
} from '@/types/template'
import { RequestError } from '@/utils/request'

interface EditableSlot {
  slotKey: string
  label: string
  valueType: SlotValueType
  required: boolean
  extractHint: string
  promptQuestion: string
  defaultValueText: string
  sensitive: boolean
  minLength?: number
  maxLength?: number
  maxUtf8Bytes?: number
  enumOptionsText: string
  errorPrompt: string
  lookupTemplateCode: string
  lookupQueryParamKey: string
  lookupValuePath: string
  lookupLabelPath: string
}

interface EditableRule {
  httpStatus?: number
  bizCode: string
  messageRegex: string
  targetSlotKey: string
  retryPrompt: string
}

const props = defineProps<{
  visible: boolean
  editingDetail: ApiTemplateDetail | null
  targetServices: TargetService[]
}>()

const emit = defineEmits<{
  'update:visible': [value: boolean]
  saved: []
}>()

const { t } = useI18n()
const activeTab = ref('basic')
const submitting = ref(false)
const editingId = ref<number | null>(null)
const sampleUtterancesText = ref('')
const queryTemplateJson = ref('{}')
const slots = ref<EditableSlot[]>([])
const recoveryRules = ref<EditableRule[]>([])

const form = reactive({
  templateCode: '',
  name: '',
  targetSystemCode: 'MGR',
  targetServiceId: undefined as number | undefined,
  intentDescription: '',
  requiredPermission: '',
  httpMethod: 'GET' as HttpMethodType,
  pathTemplate: '/api/baosys-manager/v1/users',
  bodyTemplate: '',
  authMode: 'USER_JWT_PASSTHROUGH' as TargetAuthMode,
  collectionStrategy: 'ONE_BY_ONE' as CollectionStrategy,
  riskLevel: 'READ' as RiskLevel,
  confirmRequired: false,
  confirmPromptTemplate: '',
  responseExtractPath: '$.data',
  replyMode: 'LLM_SUMMARY' as ReplyMode,
  answerPrompt: '',
  directReplyTemplate: '',
  enabled: true
})

const toEditableSlots = (items: TemplateSlotItem[]): EditableSlot[] =>
  items.map((item) => {
    const val = item.validation ?? {}
    const lookup = item.lookupConfig ?? {}
    const enumOpts = Array.isArray(val.enumOptions)
      ? val.enumOptions.map((x) => String(x)).join(', ')
      : ''
    return {
      slotKey: item.slotKey,
      label: item.label,
      valueType: item.valueType,
      required: item.required,
      extractHint: item.extractHint ?? '',
      promptQuestion: item.promptQuestion ?? '',
      defaultValueText:
        item.defaultValue === null || item.defaultValue === undefined
          ? ''
          : typeof item.defaultValue === 'string'
            ? item.defaultValue
            : JSON.stringify(item.defaultValue),
      sensitive: item.sensitive || item.valueType === 'PASSWORD',
      minLength: typeof val.minLength === 'number' ? val.minLength : undefined,
      maxLength: typeof val.maxLength === 'number' ? val.maxLength : undefined,
      maxUtf8Bytes: typeof val.maxUtf8Bytes === 'number' ? val.maxUtf8Bytes : undefined,
      enumOptionsText: enumOpts,
      errorPrompt: typeof val.errorPrompt === 'string' ? val.errorPrompt : '',
      lookupTemplateCode:
        typeof lookup.lookupTemplateCode === 'string' ? lookup.lookupTemplateCode : '',
      lookupQueryParamKey: typeof lookup.queryParamKey === 'string' ? lookup.queryParamKey : '',
      lookupValuePath: typeof lookup.valuePath === 'string' ? lookup.valuePath : '',
      lookupLabelPath: typeof lookup.labelPath === 'string' ? lookup.labelPath : ''
    }
  })

const applyPreset = (preset: ManagerTemplatePreset): void => {
  form.templateCode = preset.templateCode
  form.name = preset.name
  form.targetSystemCode = preset.targetSystemCode
  const mgrSvc = props.targetServices.find((s) => s.systemCode === preset.targetSystemCode)
  if (mgrSvc) form.targetServiceId = mgrSvc.id
  form.intentDescription = preset.intentDescription
  sampleUtterancesText.value = preset.sampleUtterances.join('\n')
  form.requiredPermission = preset.requiredPermission ?? ''
  form.httpMethod = preset.httpMethod
  form.pathTemplate = preset.pathTemplate
  queryTemplateJson.value = JSON.stringify(preset.queryTemplate ?? {}, null, 2)
  form.bodyTemplate = preset.bodyTemplate ?? ''
  form.authMode = preset.authMode
  form.collectionStrategy = preset.collectionStrategy
  form.riskLevel = preset.riskLevel
  form.confirmRequired = preset.confirmRequired
  form.confirmPromptTemplate = preset.confirmPromptTemplate ?? ''
  form.responseExtractPath = preset.responseExtractPath ?? ''
  form.replyMode = preset.replyMode
  form.answerPrompt = preset.answerPrompt ?? ''
  form.directReplyTemplate = preset.directReplyTemplate ?? ''
  form.enabled = preset.enabled
  slots.value = toEditableSlots(preset.slots)
  recoveryRules.value = preset.errorRecoveryRules.map((r) => ({
    httpStatus: r.httpStatus ?? undefined,
    bizCode: r.bizCode ?? '',
    messageRegex: r.messageRegex ?? '',
    targetSlotKey: r.targetSlotKey,
    retryPrompt: r.retryPrompt
  }))
}

watch(
  () => props.visible,
  (open) => {
    if (!open) return
    activeTab.value = 'basic'
    if (props.editingDetail) {
      const d = props.editingDetail
      editingId.value = d.id
      form.templateCode = d.templateCode
      form.name = d.name
      form.targetSystemCode = d.targetSystemCode
      form.targetServiceId = d.targetServiceId
      form.intentDescription = d.intentDescription
      sampleUtterancesText.value = (d.sampleUtterances ?? []).join('\n')
      form.requiredPermission = d.requiredPermission ?? ''
      form.httpMethod = d.httpMethod
      form.pathTemplate = d.pathTemplate
      queryTemplateJson.value = JSON.stringify(d.queryTemplate ?? {}, null, 2)
      form.bodyTemplate = d.bodyTemplate ?? ''
      form.authMode = d.authMode
      form.collectionStrategy = d.collectionStrategy
      form.riskLevel = d.riskLevel
      form.confirmRequired = d.confirmRequired
      form.confirmPromptTemplate = d.confirmPromptTemplate ?? ''
      form.responseExtractPath = d.responseExtractPath ?? ''
      form.replyMode = d.replyMode
      form.answerPrompt = d.answerPrompt ?? ''
      form.directReplyTemplate = d.directReplyTemplate ?? ''
      form.enabled = d.enabled
      slots.value = toEditableSlots(d.slots ?? [])
      recoveryRules.value = (d.errorRecoveryRules ?? []).map((r) => ({
        httpStatus: r.httpStatus ?? undefined,
        bizCode: r.bizCode ?? '',
        messageRegex: r.messageRegex ?? '',
        targetSlotKey: r.targetSlotKey,
        retryPrompt: r.retryPrompt
      }))
    } else {
      editingId.value = null
      applyPreset(MANAGER_TEMPLATE_PRESETS[0])
      if (!form.targetServiceId && props.targetServices.length > 0) {
        form.targetServiceId = props.targetServices[0].id
      }
    }
  }
)

const addSlot = (): void => {
  slots.value.push({
    slotKey: '',
    label: '',
    valueType: 'STRING',
    required: true,
    extractHint: '',
    promptQuestion: '',
    defaultValueText: '',
    sensitive: false,
    enumOptionsText: '',
    errorPrompt: '',
    lookupTemplateCode: '',
    lookupQueryParamKey: '',
    lookupValuePath: '',
    lookupLabelPath: ''
  })
}

const removeSlot = (index: number): void => {
  slots.value.splice(index, 1)
}

const moveSlot = (index: number, delta: number): void => {
  const next = index + delta
  if (next < 0 || next >= slots.value.length) return
  const [moved] = slots.value.splice(index, 1)
  slots.value.splice(next, 0, moved)
}

const onSlotTypeChange = (slot: EditableSlot): void => {
  if (slot.valueType === 'PASSWORD') {
    slot.sensitive = true
  }
}

const addRecoveryRule = (): void => {
  recoveryRules.value.push({
    httpStatus: 409,
    bizCode: '',
    messageRegex: '',
    targetSlotKey: '',
    retryPrompt: ''
  })
}

const parseDefaultValue = (text: string, type: SlotValueType): unknown => {
  const trimmed = text.trim()
  if (!trimmed) return null
  if (type === 'BOOLEAN') return trimmed === 'true' || trimmed === '1'
  if (type === 'INTEGER' || type === 'NUMBER') {
    const n = Number(trimmed)
    return Number.isNaN(n) ? trimmed : n
  }
  if (type === 'STRING_ARRAY') {
    if (trimmed.startsWith('[')) {
      try {
        return JSON.parse(trimmed)
      } catch {
        return trimmed
          .split(/[,，]/)
          .map((s) => s.trim())
          .filter(Boolean)
      }
    }
    return trimmed
      .split(/[,，]/)
      .map((s) => s.trim())
      .filter(Boolean)
  }
  return trimmed
}

const handleSave = async (): Promise<boolean> => {
  if (
    !form.templateCode.trim() ||
    !form.name.trim() ||
    !form.targetSystemCode.trim() ||
    !form.targetServiceId ||
    !form.intentDescription.trim() ||
    !form.pathTemplate.trim()
  ) {
    Message.warning(t('template.requiredFieldsMissing'))
    return false
  }

  let parsedQuery: Record<string, string> = {}
  const qText = queryTemplateJson.value.trim()
  if (qText) {
    try {
      const obj = JSON.parse(qText) as unknown
      if (typeof obj !== 'object' || obj === null || Array.isArray(obj)) {
        throw new Error('not object')
      }
      for (const [k, v] of Object.entries(obj as Record<string, unknown>)) {
        parsedQuery[k] = String(v ?? '')
      }
    } catch {
      Message.warning(t('template.invalidQueryJson'))
      activeTab.value = 'http'
      return false
    }
  }

  const slotPayloads: TemplateSlotItem[] = slots.value.map((s, idx) => {
    const validation: Record<string, unknown> = {}
    if (s.minLength !== undefined) validation.minLength = s.minLength
    if (s.maxLength !== undefined) validation.maxLength = s.maxLength
    if (s.maxUtf8Bytes !== undefined) validation.maxUtf8Bytes = s.maxUtf8Bytes
    if (s.enumOptionsText.trim()) {
      validation.enumOptions = s.enumOptionsText
        .split(/[,，]/)
        .map((x) => x.trim())
        .filter(Boolean)
    }
    if (s.errorPrompt.trim()) validation.errorPrompt = s.errorPrompt.trim()

    const lookupConfig = s.lookupTemplateCode.trim()
      ? {
          lookupTemplateCode: s.lookupTemplateCode.trim(),
          queryParamKey: s.lookupQueryParamKey.trim(),
          valuePath: s.lookupValuePath.trim(),
          labelPath: s.lookupLabelPath.trim()
        }
      : null

    return {
      slotKey: s.slotKey.trim(),
      label: s.label.trim() || s.slotKey.trim(),
      valueType: s.valueType,
      required: s.required,
      askOrder: (idx + 1) * 10,
      extractHint: s.extractHint.trim(),
      promptQuestion: s.promptQuestion.trim(),
      validation,
      defaultValue: parseDefaultValue(s.defaultValueText, s.valueType),
      sensitive: s.valueType === 'PASSWORD' || s.sensitive,
      lookupConfig
    }
  })

  const rulePayloads: ErrorRecoveryRuleItem[] = recoveryRules.value
    .filter((r) => r.targetSlotKey.trim() && r.retryPrompt.trim())
    .map((r) => ({
      httpStatus: r.httpStatus ?? null,
      bizCode: r.bizCode.trim(),
      messageRegex: r.messageRegex.trim(),
      targetSlotKey: r.targetSlotKey.trim(),
      retryPrompt: r.retryPrompt.trim()
    }))

  const payload: SaveApiTemplatePayload = {
    templateCode: editingId.value === null ? form.templateCode.trim() : undefined,
    name: form.name.trim(),
    targetSystemCode: form.targetSystemCode.trim(),
    targetServiceId: form.targetServiceId,
    intentDescription: form.intentDescription.trim(),
    sampleUtterances: sampleUtterancesText.value
      .split('\n')
      .map((s) => s.trim())
      .filter(Boolean),
    requiredPermission: form.requiredPermission.trim() || undefined,
    httpMethod: form.httpMethod,
    pathTemplate: form.pathTemplate.trim(),
    queryTemplate: parsedQuery,
    headersTemplate: {},
    bodyTemplate: form.bodyTemplate.trim() || undefined,
    authMode: form.authMode,
    collectionStrategy: form.collectionStrategy,
    riskLevel: form.riskLevel,
    confirmRequired: form.confirmRequired,
    confirmPromptTemplate: form.confirmPromptTemplate.trim() || undefined,
    errorRecoveryRules: rulePayloads,
    responseExtractPath: form.responseExtractPath.trim() || undefined,
    replyMode: form.replyMode,
    answerPrompt: form.answerPrompt.trim() || undefined,
    directReplyTemplate: form.directReplyTemplate.trim() || undefined,
    enabled: form.enabled,
    slots: slotPayloads
  }

  submitting.value = true
  try {
    if (editingId.value === null) {
      await createTemplate(payload)
    } else {
      await updateTemplate(editingId.value, payload)
    }
    Message.success(t('common.saveSuccess'))
    emit('update:visible', false)
    emit('saved')
    return true
  } catch (error) {
    const base = formatErrorMessage(error, t, t('common.serviceUnavailable'))
    const detail =
      error instanceof RequestError && error.traceId
        ? `${base} (${t('common.traceIdLabel')}: ${error.traceId})`
        : base
    Message.error(detail)
    return false
  } finally {
    submitting.value = false
  }
}
</script>

<style scoped>
.preset-bar {
  margin-bottom: 14px;
  padding: 10px 12px;
  border-radius: 6px;
  background-color: var(--color-fill-2);
}

.preset-label {
  margin-bottom: 8px;
  font-size: 12px;
  color: var(--color-text-2);
}

.slot-toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 12px;
}

.slot-card {
  margin-bottom: 12px;
  padding: 12px;
  border: 1px solid var(--color-border-2);
  border-radius: 6px;
  background-color: var(--color-fill-1);
}

.slot-card-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 10px;
}

.mini-label {
  margin-bottom: 4px;
  font-size: 12px;
  color: var(--color-text-2);
}
</style>
