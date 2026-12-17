<template>
  <div class="bao-steps-card">
    <div class="bao-steps-title">{{ labels.title }} ({{ steps.length }})</div>
    <div
      v-for="(step, idx) in steps"
      :key="`${step.stepKey}-${idx}`"
      class="bao-step-item"
    >
      <div class="bao-step-head">
        <ASpace size="mini">
          <ATag
            size="small"
            :color="stepColor(step)"
          >
            {{ stepBadge(step, idx) }}
          </ATag>
          <strong class="bao-step-name">{{ step.name }}</strong>
          <ATag size="small">{{ step.httpMethod }}</ATag>
          <ATag
            v-if="step.httpStatus"
            size="small"
            :color="step.success ? 'green' : 'red'"
          >
            HTTP {{ step.httpStatus }}
          </ATag>
          <span
            v-if="step.executed"
            class="bao-step-meta"
          >
            {{ step.latencyMs }}ms
          </span>
        </ASpace>
      </div>
      <div class="bao-step-url">{{ step.maskedUrl }}</div>
      <div
        v-if="step.errorMessage"
        class="bao-step-error"
      >
        {{ step.errorMessage }}
      </div>
      <div
        v-if="step.outputVariables && Object.keys(step.outputVariables).length > 0"
        class="bao-step-vars"
      >
        <span class="bao-step-meta">{{ labels.outputs }}:</span>
        <ATag
          v-for="(val, key) in step.outputVariables"
          :key="key"
          size="small"
          color="purple"
        >
          {{ key }} = {{ val }}
        </ATag>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { Space as ASpace, Tag as ATag } from '@arco-design/web-vue'
import '@arco-design/web-vue/es/space/style/css.js'
import '@arco-design/web-vue/es/tag/style/css.js'
import { useLocale } from '@baosys/common-ui/i18n'
import type { AiWorkflowStepExecution } from './types'

defineProps<{
  steps: AiWorkflowStepExecution[]
}>()

const { locale } = useLocale()
const labels = computed(() =>
  locale.value === 'en-US'
    ? {
        title: 'Multi-Step REST Workflow Trace',
        skipped: 'Skipped',
        preview: 'Preview',
        outputs: 'Outputs'
      }
    : {
        title: '多步 REST 工作流执行轨迹',
        skipped: '已跳过',
        preview: '预览',
        outputs: '传递变量'
      }
)

function stepColor(step: AiWorkflowStepExecution): string {
  if (step.skipped) {
    return 'gray'
  }
  if (!step.executed) {
    return 'arcoblue'
  }
  return step.success ? 'green' : 'red'
}

function stepBadge(step: AiWorkflowStepExecution, idx: number): string {
  if (step.skipped) {
    return `#${idx + 1} ${labels.value.skipped}`
  }
  if (!step.executed) {
    return `#${idx + 1} ${labels.value.preview}`
  }
  return `#${idx + 1} ${step.success ? 'OK' : 'FAIL'}`
}
</script>

<style scoped>
.bao-steps-card {
  margin-top: 8px;
  padding: 8px 10px;
  border-radius: 8px;
  border: 1px solid var(--color-border-2);
  background: var(--color-bg-1);
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.bao-steps-title {
  font-size: 12px;
  font-weight: 600;
  color: var(--color-text-2);
}

.bao-step-item {
  padding: 6px 8px;
  border-radius: 6px;
  background: var(--color-fill-1);
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.bao-step-name {
  font-size: 12px;
  color: var(--color-text-1);
}

.bao-step-meta {
  font-size: 11px;
  color: var(--color-text-3);
}

.bao-step-url {
  font-size: 11px;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  color: var(--color-text-2);
  word-break: break-all;
}

.bao-step-error {
  font-size: 12px;
  color: rgb(var(--danger-6));
}

.bao-step-vars {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 4px;
}
</style>
