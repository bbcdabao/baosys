<template>
  <div
    class="bao-confirm-card"
    :class="{ 'is-compact': compact }"
  >
    <div class="bao-confirm-head">
      <span class="bao-confirm-title"> {{ labels.title }} · {{ confirmation.templateName }} </span>
      <ATag
        size="small"
        :color="riskColor"
      >
        {{ confirmation.riskLevel }}
      </ATag>
    </div>

    <div
      v-if="paramEntries.length > 0"
      class="bao-confirm-params"
    >
      <div
        v-for="entry in paramEntries"
        :key="entry.key"
        class="bao-confirm-row"
      >
        <div class="bao-confirm-label">{{ entry.label }}</div>
        <div class="bao-confirm-val">{{ entry.display }}</div>
        <AButton
          v-if="allowEdit"
          size="mini"
          type="text"
          :disabled="busy"
          @click="emit('edit-slot', entry.key)"
        >
          {{ labels.edit }}
        </AButton>
      </div>
    </div>

    <div
      v-if="confirmation.stepSummaries && confirmation.stepSummaries.length > 1"
      class="bao-confirm-steps"
    >
      <div class="bao-confirm-steps-title">{{ labels.stepsTitle }}</div>
      <div
        v-for="(step, idx) in confirmation.stepSummaries"
        :key="idx"
        class="bao-confirm-step-item"
      >
        <ATag
          size="small"
          color="arcoblue"
        >
          {{ idx + 1 }}
        </ATag>
        <span>{{ step }}</span>
      </div>
    </div>

    <ASpace>
      <AButton
        type="primary"
        status="warning"
        size="small"
        :loading="busy"
        @click="emit('confirm')"
      >
        {{ labels.confirm }}
      </AButton>
      <AButton
        size="small"
        :disabled="busy"
        @click="emit('cancel')"
      >
        {{ labels.cancel }}
      </AButton>
    </ASpace>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { Button as AButton, Space as ASpace, Tag as ATag } from '@arco-design/web-vue'
import '@arco-design/web-vue/es/button/style/css.js'
import '@arco-design/web-vue/es/space/style/css.js'
import '@arco-design/web-vue/es/tag/style/css.js'
import { useLocale } from '@baosys/common-ui/i18n'
import type { AiPendingConfirmation } from './types'

const props = withDefaults(
  defineProps<{
    confirmation: AiPendingConfirmation
    busy?: boolean
    compact?: boolean
    allowEdit?: boolean
  }>(),
  {
    busy: false,
    compact: false,
    allowEdit: true
  }
)

const emit = defineEmits<{
  confirm: []
  cancel: []
  'edit-slot': [slotKey: string]
}>()

const { locale } = useLocale()
const labels = computed(() =>
  locale.value === 'en-US'
    ? {
        title: 'Confirm Execution',
        stepsTitle: 'REST Workflow Steps to Run:',
        edit: 'Edit',
        confirm: 'Confirm & Execute',
        cancel: 'Cancel',
        yes: 'Yes',
        no: 'No'
      }
    : {
        title: '高危/写操作执行确认',
        stepsTitle: '即将依次执行的 REST 接口步骤：',
        edit: '修改',
        confirm: '确认执行',
        cancel: '取消',
        yes: '是',
        no: '否'
      }
)

const riskColor = computed(() => {
  if (props.confirmation.riskLevel === 'DANGEROUS') {
    return 'red'
  }
  if (props.confirmation.riskLevel === 'WRITE') {
    return 'orange'
  }
  return 'arcoblue'
})

const paramEntries = computed(() => {
  const slotLabels = props.confirmation.slotLabels || {}
  return Object.entries(props.confirmation.maskedParams || {}).map(([key, val]) => ({
    key,
    label: slotLabels[key] || key,
    display: formatValue(val)
  }))
})

function formatValue(val: unknown): string {
  if (val === null || val === undefined) {
    return '-'
  }
  if (typeof val === 'boolean') {
    return val ? labels.value.yes : labels.value.no
  }
  if (Array.isArray(val)) {
    return val.map((item) => String(item)).join(', ')
  }
  if (typeof val === 'object') {
    return JSON.stringify(val)
  }
  return String(val)
}
</script>

<style scoped>
.bao-confirm-card {
  align-self: flex-start;
  width: 100%;
  max-width: 640px;
  padding: 12px 14px;
  border-radius: 10px;
  border: 1px solid rgb(var(--danger-5));
  background: var(--color-bg-2);
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.bao-confirm-card.is-compact {
  max-width: 100%;
  padding: 10px 12px;
}

.bao-confirm-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.bao-confirm-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--color-text-1);
}

.bao-confirm-params {
  border: 1px solid var(--color-border-1);
  border-radius: 8px;
  background: var(--color-bg-1);
  overflow: hidden;
}

.bao-confirm-row {
  display: grid;
  grid-template-columns: 110px 1fr auto;
  align-items: center;
  gap: 8px;
  padding: 6px 10px;
  border-bottom: 1px solid var(--color-border-1);
  font-size: 12px;
}

.bao-confirm-row:last-child {
  border-bottom: none;
}

.bao-confirm-label {
  color: var(--color-text-3);
  font-weight: 500;
}

.bao-confirm-val {
  color: var(--color-text-1);
  word-break: break-all;
}

.bao-confirm-steps {
  display: flex;
  flex-direction: column;
  gap: 5px;
  padding: 8px 10px;
  border-radius: 8px;
  background: var(--color-fill-1);
  font-size: 12px;
}

.bao-confirm-steps-title {
  font-weight: 600;
  color: var(--color-text-2);
}

.bao-confirm-step-item {
  display: flex;
  align-items: center;
  gap: 6px;
  color: var(--color-text-2);
  word-break: break-all;
}
</style>
