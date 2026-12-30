<template>
  <a-drawer
    :visible="visible"
    :title="t('workflow.dryRunTitle')"
    width="min(580px, 100vw)"
    :footer="false"
    unmount-on-close
    @cancel="emit('update:visible', false)"
  >
    <div class="dryrun-shell">
      <a-form
        :model="formModel"
        layout="vertical"
        size="small"
      >
        <a-form-item
          :label="t('workflow.dryRunQuery')"
          required
        >
          <a-textarea
            v-model="queryText"
            :disabled="Boolean(activeDryRunId && result?.interrupted)"
            :auto-size="{ minRows: 2, maxRows: 4 }"
            :placeholder="t('workflow.dryRunQueryPlaceholder')"
          />
        </a-form-item>

        <a-collapse :bordered="false">
          <a-collapse-item
            key="adv"
            header="高级调试选项（初始输入 JSON / 真实调用开关）"
          >
            <a-form-item :label="t('workflow.dryRunInputs')">
              <a-textarea
                v-model="inputsJsonText"
                :disabled="Boolean(activeDryRunId && result?.interrupted)"
                :auto-size="{ minRows: 2, maxRows: 4 }"
                placeholder="{}"
              />
            </a-form-item>
            <a-form-item style="margin-bottom: 0">
              <a-checkbox v-model="executeHttp">{{ t('workflow.dryRunExecuteHttp') }}</a-checkbox>
            </a-form-item>
          </a-collapse-item>
        </a-collapse>

        <div class="dryrun-actions">
          <a-button
            type="primary"
            :loading="running"
            style="flex: 1"
            @click="startFreshDryRun"
          >
            <template #icon><icon-play-arrow /></template>
            {{ activeDryRunId ? t('workflow.dryRunRestart') : t('workflow.dryRunStart') }}
          </a-button>
        </div>
      </a-form>

      <!-- Interactive Interrupt Resume Card -->
      <div
        v-if="result && result.success && result.interrupted && activeDryRunId"
        class="interrupt-card"
      >
        <div class="interrupt-head">
          <a-tag color="orange">人机交互断点 · {{ interruptNodeId || 'human_input' }}</a-tag>
          <span class="interrupt-session-id">{{ activeDryRunId.slice(0, 14) }}</span>
        </div>
        <div class="interrupt-prompt">{{ result.replyText || '请完成以下输入后继续执行' }}</div>

        <!-- CONFIRM_CARD -->
        <template v-if="interruptType === 'CONFIRM'">
          <pre
            v-if="confirmMaskedParams"
            class="trace-json"
            >{{ JSON.stringify(confirmMaskedParams, null, 2) }}</pre
          >
          <div class="interrupt-btn-row">
            <a-button
              type="primary"
              status="success"
              :loading="running"
              @click="resumeConfirm(true)"
            >
              {{ t('workflow.dryRunResumeConfirm') }}
            </a-button>
            <a-button
              status="danger"
              :loading="running"
              @click="resumeConfirm(false)"
            >
              {{ t('workflow.dryRunResumeCancel') }}
            </a-button>
          </div>
        </template>

        <!-- Full GenUI Widget / Mini-Form Card (supports all 12 widgets incl. TREE_SELECT & PASSWORD) -->
        <template v-else-if="interruptActiveWidget">
          <WorkflowWidgetCard
            :widget="interruptActiveWidget"
            :busy="running"
            compact
            @submit="resumeFromWidgetCard"
          />
          <div
            class="interrupt-btn-row"
            style="margin-top: 8px"
          >
            <a-button
              size="small"
              status="danger"
              :loading="running"
              @click="resumeCancel"
            >
              {{ t('workflow.dryRunResumeCancel') }}
            </a-button>
          </div>
        </template>

        <!-- Fallback Plain Input -->
        <template v-else>
          <div class="interrupt-input-wrap">
            <a-input
              v-model="resumeValueStr"
              :placeholder="`请输入「${interruptField?.label || '内容'}」`"
              @press-enter="resumeWidgetInput"
            />
          </div>
          <div class="interrupt-btn-row">
            <a-button
              type="primary"
              :loading="running"
              @click="resumeWidgetInput"
            >
              {{ t('workflow.dryRunResumeSubmit') }}
            </a-button>
            <a-button
              status="danger"
              :loading="running"
              @click="resumeCancel"
            >
              {{ t('workflow.dryRunResumeCancel') }}
            </a-button>
          </div>
        </template>
      </div>

      <!-- Result & Execution Traces -->
      <div
        v-if="result"
        class="dryrun-result"
      >
        <a-divider style="margin: 12px 0" />
        <a-alert :type="result.success ? (result.interrupted ? 'warning' : 'success') : 'error'">
          <template #title>
            {{
              !result.success
                ? result.errorMessage
                : result.interrupted
                  ? t('workflow.dryRunInterrupted')
                  : t('workflow.dryRunCompleted')
            }}
          </template>
          <div class="dryrun-reply">{{ result.replyText || '-' }}</div>
          <div class="dryrun-engine">
            Engine: {{ result.engine }} · 本轮耗时 {{ result.totalLatencyMs }}ms
          </div>
        </a-alert>

        <div class="traces-heading">
          {{
            t('workflow.dryRunTraces', {
              count: result.nodeTraces.length,
              ms: totalTraceLatencyMs
            })
          }}
        </div>

        <a-timeline>
          <a-timeline-item
            v-for="(tr, idx) in result.nodeTraces"
            :key="`${tr.nodeId}-${idx}`"
            :dot-color="traceDotColor(tr.state)"
          >
            <div class="trace-item">
              <div class="trace-head">
                <strong>{{ tr.label }} ({{ tr.nodeId }})</strong>
                <a-space size="mini">
                  <a-tag
                    size="small"
                    :color="traceTagColor(tr.state)"
                  >
                    {{ tr.state }}
                  </a-tag>
                  <span class="trace-ms">{{ tr.latencyMs }}ms</span>
                </a-space>
              </div>
              <pre
                v-if="tr.outputPreview"
                class="trace-json"
                >{{ JSON.stringify(tr.outputPreview, null, 2) }}</pre
              >
            </div>
          </a-timeline-item>
        </a-timeline>

        <div
          v-if="result.citations && result.citations.length > 0"
          class="citations-box"
        >
          <div class="traces-heading">命中知识库引用（{{ result.citations.length }} 条）</div>
          <div
            v-for="(cit, idx) in result.citations"
            :key="idx"
            class="citation-card"
          >
            <div class="citation-title">
              [{{ cit.index ?? idx + 1 }}] 《{{ cit.documentTitle }}》
              <span class="trace-ms">score: {{ Number(cit.score || 0).toFixed(3) }}</span>
            </div>
            <div class="citation-snippet">{{ cit.snippet }}</div>
          </div>
        </div>
      </div>
    </div>
  </a-drawer>
</template>

<script setup lang="ts">
import { dryRunWorkflow } from '@/api/workflow'
import type { WorkflowDsl, WorkflowDryRunResult } from '@/types/workflow'
import { Message } from '@arco-design/web-vue'
import { IconPlayArrow } from '@arco-design/web-vue/es/icon'
import {
  WorkflowWidgetCard,
  type AiSubmitWidgetInputPayload,
  type AiWorkflowActiveWidget
} from '@baosys/common-ui/ai'
import { computed, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'

interface InterruptWidgetField {
  slotKey: string
  label: string
  widgetType?: string
  sensitive?: boolean
  options?: Array<{ label: string; value: string }>
}

const props = defineProps<{
  visible: boolean
  workflowId: number
  defaultSampleQuery: string
  buildDsl: () => WorkflowDsl
}>()

const emit = defineEmits<{
  'update:visible': [value: boolean]
  'result-change': [result: WorkflowDryRunResult | null]
}>()

const { t } = useI18n()

const queryText = ref('')
const inputsJsonText = ref('{}')
const executeHttp = ref(false)
const running = ref(false)
const result = ref<WorkflowDryRunResult | null>(null)
const activeDryRunId = ref<string | null>(null)

const resumeValueStr = ref('')

const formModel = computed(() => ({
  userQuery: queryText.value,
  inputs: inputsJsonText.value,
  executeHttp: executeHttp.value
}))

watch(
  () => props.visible,
  (open) => {
    if (open && !queryText.value && props.defaultSampleQuery) {
      queryText.value = props.defaultSampleQuery
    }
  }
)

const interruptPayload = computed<Record<string, unknown> | null>(
  () => result.value?.interruptPayload ?? null
)

const interruptType = computed(() =>
  String(interruptPayload.value?.type || 'USER_INPUT').toUpperCase()
)
const interruptNodeId = computed(() => String(interruptPayload.value?.nodeId || ''))

const interruptWorkflow = computed<Record<string, unknown> | null>(() => {
  const wf = interruptPayload.value?.workflow
  return wf && typeof wf === 'object' ? (wf as Record<string, unknown>) : null
})

const interruptActiveWidget = computed<AiWorkflowActiveWidget | null>(() => {
  const activeWidget = interruptWorkflow.value?.activeWidget
  if (activeWidget && typeof activeWidget === 'object') {
    const w = activeWidget as AiWorkflowActiveWidget
    if (Array.isArray(w.fields) && w.fields.length > 0) {
      return w
    }
  }
  return null
})

const interruptField = computed<InterruptWidgetField | null>(() => {
  const fields = interruptActiveWidget.value?.fields
  if (Array.isArray(fields) && fields.length > 0) {
    return fields[0] as unknown as InterruptWidgetField
  }
  return null
})

const confirmMaskedParams = computed(() => {
  const pending = interruptWorkflow.value?.pendingConfirmation as
    | Record<string, unknown>
    | undefined
  return pending?.maskedParams ?? null
})

const totalTraceLatencyMs = computed(() =>
  (result.value?.nodeTraces ?? []).reduce((acc, item) => acc + Math.max(0, item.latencyMs || 0), 0)
)

const resetResumeInputs = () => {
  resumeValueStr.value = ''
}

const parseInitialInputs = (): Record<string, unknown> | null => {
  if (!inputsJsonText.value.trim()) return {}
  try {
    return JSON.parse(inputsJsonText.value.trim()) as Record<string, unknown>
  } catch {
    Message.warning('初始输入 JSON 格式不正确')
    return null
  }
}

const applyDryRunResponse = (res: WorkflowDryRunResult) => {
  result.value = res
  activeDryRunId.value = res.interrupted ? (res.dryRunId ?? activeDryRunId.value) : null
  resetResumeInputs()
  emit('result-change', res)
}

const startFreshDryRun = async () => {
  if (!queryText.value.trim()) {
    Message.warning(t('kb.requiredFieldsHint'))
    return
  }
  const parsedInputs = parseInitialInputs()
  if (parsedInputs === null) return

  running.value = true
  try {
    const res = await dryRunWorkflow(props.workflowId, {
      userQuery: queryText.value.trim(),
      inputs: parsedInputs,
      draftDslOverride: props.buildDsl(),
      executeHttp: executeHttp.value
    })
    applyDryRunResponse(res)
  } finally {
    running.value = false
  }
}

const resumeConfirm = async (approved: boolean) => {
  if (!activeDryRunId.value) return
  running.value = true
  try {
    const res = await dryRunWorkflow(props.workflowId, {
      userQuery: queryText.value.trim(),
      draftDslOverride: props.buildDsl(),
      executeHttp: executeHttp.value,
      dryRunId: activeDryRunId.value,
      resumeAction: approved ? 'CONFIRM' : 'CANCEL'
    })
    applyDryRunResponse(res)
  } finally {
    running.value = false
  }
}

const resumeCancel = async () => {
  await resumeConfirm(false)
}

const resumeFromWidgetCard = async (payload: AiSubmitWidgetInputPayload) => {
  if (!activeDryRunId.value) return
  const sensitiveEntries = Object.entries(payload.sensitiveValues || {}).filter(
    ([, v]) => typeof v === 'string' && v.trim().length > 0
  )
  const isSinglePassword =
    interruptActiveWidget.value?.mode === 'SINGLE' &&
    interruptField.value?.sensitive &&
    sensitiveEntries.length === 1 &&
    Object.keys(payload.values || {}).length === 0

  running.value = true
  try {
    const res = await dryRunWorkflow(props.workflowId, {
      userQuery: queryText.value.trim(),
      draftDslOverride: props.buildDsl(),
      executeHttp: executeHttp.value,
      dryRunId: activeDryRunId.value,
      resumeAction: isSinglePassword ? 'SECURE_SLOT' : 'WIDGET_INPUT',
      resumeSlotKey: isSinglePassword ? sensitiveEntries[0][0] : interruptField.value?.slotKey,
      resumeValues: payload.values || {},
      resumeSensitiveValues: payload.sensitiveValues || {}
    })
    applyDryRunResponse(res)
  } finally {
    running.value = false
  }
}

const resumeWidgetInput = async () => {
  if (!activeDryRunId.value) return
  const slotKey = interruptField.value?.slotKey || 'value'
  running.value = true
  try {
    const res = await dryRunWorkflow(props.workflowId, {
      userQuery: queryText.value.trim(),
      draftDslOverride: props.buildDsl(),
      executeHttp: executeHttp.value,
      dryRunId: activeDryRunId.value,
      resumeAction: 'WIDGET_INPUT',
      resumeSlotKey: slotKey,
      resumeValues: { [slotKey]: resumeValueStr.value }
    })
    applyDryRunResponse(res)
  } finally {
    running.value = false
  }
}

const traceDotColor = (state: string) => {
  const s = (state || '').toUpperCase()
  if (s === 'ERROR' || s === 'FAILED' || s === 'CANCELLED') return '#f53f3f'
  if (s === 'DRY_RUN_PREVIEW' || s === 'INTERRUPTED') return '#ff7d00'
  return '#00b42a'
}

const traceTagColor = (state: string) => {
  const s = (state || '').toUpperCase()
  if (s === 'DONE' || s === 'COMPLETED') return 'green'
  if (s === 'DRY_RUN_PREVIEW' || s === 'INTERRUPTED') return 'orange'
  if (s === 'ERROR' || s === 'FAILED' || s === 'CANCELLED') return 'red'
  return 'arcoblue'
}
</script>

<style scoped>
.dryrun-shell {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.dryrun-actions {
  display: flex;
  gap: 8px;
  margin-top: 10px;
}

.interrupt-card {
  padding: 12px;
  border-radius: 8px;
  background: var(--color-fill-1);
  border: 1.5px solid #ff7d00;
}

.interrupt-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 6px;
}

.interrupt-session-id {
  font-size: 11px;
  color: var(--color-text-3);
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
}

.interrupt-prompt {
  font-size: 13px;
  font-weight: 500;
  color: var(--color-text-1);
  margin-bottom: 10px;
  white-space: pre-wrap;
}

.interrupt-input-wrap {
  margin-bottom: 10px;
}

.interrupt-btn-row {
  display: flex;
  gap: 8px;
}

.dryrun-reply {
  white-space: pre-wrap;
  margin-top: 4px;
}

.dryrun-engine {
  margin-top: 4px;
  font-size: 12px;
  color: var(--color-text-3);
}

.traces-heading {
  margin: 12px 0 8px;
  font-weight: 600;
  font-size: 13px;
}

.trace-item {
  padding: 8px 10px;
  border-radius: 6px;
  background: var(--color-fill-1);
}

.trace-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
}

.trace-ms {
  font-size: 12px;
  color: var(--color-text-3);
}

.trace-json {
  margin: 6px 0 8px;
  font-size: 11px;
  max-height: 160px;
  overflow: auto;
  background: var(--color-bg-1);
  padding: 6px;
  border-radius: 4px;
}

.citations-box {
  margin-top: 8px;
}

.citation-card {
  padding: 8px 10px;
  border-radius: 6px;
  background: var(--color-fill-1);
  margin-bottom: 6px;
}

.citation-title {
  display: flex;
  justify-content: space-between;
  font-size: 12px;
  font-weight: 600;
  margin-bottom: 4px;
}

.citation-snippet {
  font-size: 12px;
  color: var(--color-text-2);
}
</style>
