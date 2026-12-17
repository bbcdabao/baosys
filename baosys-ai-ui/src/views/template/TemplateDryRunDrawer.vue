<template>
  <a-drawer
    :visible="visible"
    :title="`${t('template.dryRunTitle')} · ${detail?.templateCode ?? ''}`"
    :width="720"
    :footer="false"
    unmount-on-close
    @cancel="emit('update:visible', false)"
  >
    <div v-if="detail">
      <a-alert
        type="info"
        style="margin-bottom: 14px"
      >
        {{ detail.httpMethod }} {{ detail.targetServiceBaseUrl }}{{ detail.pathTemplate }}
      </a-alert>

      <div class="section-title">{{ t('template.dryRunSlotInputs') }}</div>
      <a-empty
        v-if="detail.slots.length === 0"
        :description="t('template.dryRunNoSlots')"
      />

      <a-form
        v-else
        :model="slotInputs"
        layout="vertical"
      >
        <a-row :gutter="12">
          <a-col
            v-for="slot in detail.slots"
            :key="slot.slotKey"
            :span="12"
          >
            <a-form-item
              :label="`${slot.label} (${slot.slotKey})`"
              :required="slot.required"
            >
              <a-input-password
                v-if="slot.sensitive || slot.valueType === 'PASSWORD'"
                v-model="slotInputs[slot.slotKey]"
                :placeholder="slot.promptQuestion || slot.slotKey"
                allow-clear
              />
              <a-input
                v-else
                v-model="slotInputs[slot.slotKey]"
                :placeholder="slot.promptQuestion || slot.slotKey"
                allow-clear
              />
            </a-form-item>
          </a-col>
        </a-row>
      </a-form>

      <a-space style="margin-bottom: 16px">
        <a-button
          :loading="running && !executeMode"
          @click="run(false)"
        >
          {{ t('template.dryRunPreviewBtn') }}
        </a-button>
        <a-button
          type="primary"
          :loading="running && executeMode"
          @click="run(true)"
        >
          {{ t('template.dryRunExecuteBtn') }}
        </a-button>
      </a-space>

      <div
        v-if="result"
        class="result-box"
      >
        <div class="section-title">
          {{ t('template.dryRunResultTitle') }}
          <a-tag
            :color="result.success ? 'green' : 'red'"
            style="margin-left: 8px"
          >
            {{
              result.executed
                ? `HTTP ${result.httpStatus ?? 'ERR'}`
                : result.success
                  ? 'READY'
                  : 'INVALID'
            }}
          </a-tag>
          <span
            v-if="result.executed"
            class="latency-text"
          >
            {{ result.latencyMs }} ms
          </span>
          <span
            v-if="result.auditId"
            class="latency-text"
          >
            {{ t('template.dryRunAuditId') }}: #{{ result.auditId }}
          </span>
        </div>

        <a-alert
          v-if="result.missingRequiredSlots.length > 0"
          type="warning"
          style="margin-bottom: 10px"
        >
          {{ t('template.dryRunMissingSlots') }}: {{ result.missingRequiredSlots.join(', ') }}
        </a-alert>

        <a-alert
          v-if="Object.keys(result.validationErrors).length > 0"
          type="error"
          style="margin-bottom: 10px"
        >
          <div
            v-for="(msg, key) in result.validationErrors"
            :key="key"
          >
            {{ key }}: {{ msg }}
          </div>
        </a-alert>

        <a-alert
          v-if="result.errorMessage"
          type="error"
          style="margin-bottom: 10px"
        >
          {{ result.errorMessage }}
        </a-alert>

        <WorkflowStepTimeline
          v-if="result.stepResults && result.stepResults.length > 0"
          :steps="result.stepResults"
          style="margin-bottom: 12px"
        />

        <div class="code-label">{{ t('template.dryRunResolvedUrl') }}</div>
        <pre class="code-block">{{ result.resolvedMethod }} {{ result.resolvedUrl }}</pre>

        <div class="code-label">{{ t('template.dryRunHeaders') }}</div>
        <pre class="code-block">{{ JSON.stringify(result.maskedHeaders, null, 2) }}</pre>

        <template v-if="result.maskedBody">
          <div class="code-label">{{ t('template.dryRunBody') }}</div>
          <pre class="code-block">{{ result.maskedBody }}</pre>
        </template>

        <template v-if="result.executed">
          <div class="code-label">{{ t('template.dryRunExtractedResponse') }}</div>
          <pre class="code-block">{{ JSON.stringify(result.extractedResponse, null, 2) }}</pre>

          <div
            v-if="result.rawResponsePreview"
            class="code-label"
          >
            {{ t('template.dryRunRawResponse') }}
          </div>
          <pre
            v-if="result.rawResponsePreview"
            class="code-block"
            >{{ result.rawResponsePreview }}</pre
          >
        </template>
      </div>
    </div>
  </a-drawer>
</template>

<script setup lang="ts">
import { Message } from '@arco-design/web-vue'
import { reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { WorkflowStepTimeline } from '@baosys/common-ui/ai'
import { formatErrorMessage } from '@baosys/common-ui/i18n'
import { dryRunTemplate } from '@/api/template'
import type { ApiTemplateDetail, DryRunTemplateResult } from '@/types/template'
import { RequestError } from '@/utils/request'

const props = defineProps<{
  visible: boolean
  detail: ApiTemplateDetail | null
}>()

const emit = defineEmits<{
  'update:visible': [value: boolean]
}>()

const { t } = useI18n()
const slotInputs = reactive<Record<string, string>>({})
const running = ref(false)
const executeMode = ref(false)
const result = ref<DryRunTemplateResult | null>(null)

watch(
  () => props.visible,
  (open) => {
    if (!open || !props.detail) return
    result.value = null
    for (const key of Object.keys(slotInputs)) {
      delete slotInputs[key]
    }
    for (const slot of props.detail.slots) {
      if (slot.defaultValue !== null && slot.defaultValue !== undefined) {
        slotInputs[slot.slotKey] =
          typeof slot.defaultValue === 'string'
            ? slot.defaultValue
            : JSON.stringify(slot.defaultValue)
      } else {
        slotInputs[slot.slotKey] = ''
      }
    }
  }
)

const run = async (executeHttp: boolean): Promise<void> => {
  if (!props.detail) return
  running.value = true
  executeMode.value = executeHttp
  try {
    const values: Record<string, unknown> = {}
    for (const slot of props.detail.slots) {
      const raw = slotInputs[slot.slotKey]
      if (raw !== undefined && raw.trim() !== '') {
        values[slot.slotKey] = raw
      }
    }
    result.value = await dryRunTemplate({
      templateId: props.detail.id,
      slotValues: values,
      executeHttp
    })
  } catch (error) {
    const base = formatErrorMessage(error, t, t('common.serviceUnavailable'))
    const msg =
      error instanceof RequestError && error.traceId
        ? `${base} (${t('common.traceIdLabel')}: ${error.traceId})`
        : base
    Message.error(msg)
  } finally {
    running.value = false
  }
}
</script>

<style scoped>
.section-title {
  margin-bottom: 10px;
  font-weight: 600;
  font-size: 14px;
}

.result-box {
  padding-top: 12px;
  border-top: 1px solid var(--color-border-2);
}

.latency-text {
  margin-left: 10px;
  font-size: 12px;
  font-weight: 400;
  color: var(--color-text-3);
}

.code-label {
  margin: 8px 0 4px;
  font-size: 12px;
  color: var(--color-text-2);
}

.code-block {
  margin: 0 0 8px;
  padding: 10px;
  border-radius: 6px;
  background-color: var(--color-fill-2);
  font-size: 12px;
  white-space: pre-wrap;
  word-break: break-all;
  max-height: 260px;
  overflow: auto;
}
</style>
