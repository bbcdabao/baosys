<template>
  <div
    class="vf-node-card"
    :class="{
      'is-selected': selected,
      'is-interrupted': isInterruptedNode,
      'is-error': traceStateUpper === 'ERROR' || traceStateUpper === 'FAILED',
      'is-done': traceStateUpper === 'DONE' || traceStateUpper === 'COMPLETED'
    }"
    :style="{ '--node-accent': accentColor }"
  >
    <Handle
      v-if="node.type !== 'start'"
      type="target"
      :position="Position.Left"
      class="vf-handle vf-handle-in"
    />

    <div class="vf-node-head">
      <div class="vf-node-head-left">
        <span
          class="vf-type-pill"
          :style="{ background: accentColor }"
        >
          {{ badge }}
        </span>
        <span class="vf-type-name">{{ typeLabel }}</span>
      </div>

      <div class="vf-node-head-right">
        <a-tooltip
          v-if="issues.length > 0"
          :content="issues.join('；')"
        >
          <span class="vf-issue-dot" />
        </a-tooltip>
        <span class="vf-node-id">{{ node.id }}</span>
      </div>
    </div>

    <div
      class="vf-node-title"
      :title="node.label || node.id"
    >
      {{ node.label || node.id }}
    </div>

    <div
      class="vf-node-summary"
      :title="summary"
    >
      {{ summary }}
    </div>

    <div
      v-if="trace || isInterruptedNode"
      class="vf-node-trace-row"
    >
      <a-tag
        v-if="isInterruptedNode"
        size="small"
        color="orange"
      >
        暂停等待输入
      </a-tag>
      <a-tag
        v-else-if="trace"
        size="small"
        :color="traceColor"
      >
        {{ trace.state }} · {{ trace.latencyMs }}ms
      </a-tag>
    </div>

    <Handle
      v-if="node.type !== 'end'"
      type="source"
      :position="Position.Right"
      class="vf-handle vf-handle-out"
    />
  </div>
</template>

<script setup lang="ts">
import type { WorkflowDryRunNodeTrace, WorkflowNode } from '@/types/workflow'
import {
  getNodeBadge,
  getNodeColor,
  getNodeConfigIssues,
  summarizeNodeConfig
} from '@/views/workflow/nodeRegistry'
import { Handle, Position } from '@vue-flow/core'
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'

const props = defineProps<{
  data: {
    node: WorkflowNode
    trace?: WorkflowDryRunNodeTrace | null
    interruptedNodeId?: string | null
    kbNameById?: Map<number, string>
  }
  selected?: boolean
}>()

const { t } = useI18n()

const node = computed(() => props.data.node)
const trace = computed(() => props.data.trace ?? null)
const accentColor = computed(() => getNodeColor(node.value.type))
const badge = computed(() => getNodeBadge(node.value.type))
const typeLabel = computed(() => t(`workflow.nodeTypes.${node.value.type}`))
const summary = computed(() => summarizeNodeConfig(node.value, props.data.kbNameById))
const issues = computed(() => getNodeConfigIssues(node.value))
const isInterruptedNode = computed(() => props.data.interruptedNodeId === node.value.id)
const traceStateUpper = computed(() => (trace.value?.state || '').toUpperCase())

const traceColor = computed(() => {
  const s = traceStateUpper.value
  if (s === 'DONE' || s === 'COMPLETED') return 'green'
  if (s === 'INTERRUPTED' || s === 'DRY_RUN_PREVIEW') return 'orange'
  if (s === 'ERROR' || s === 'FAILED' || s === 'CANCELLED') return 'red'
  return 'arcoblue'
})
</script>

<style scoped>
.vf-node-card {
  width: 236px;
  min-height: 92px;
  padding: 10px 12px;
  border-radius: 10px;
  background: var(--color-bg-2);
  border: 1.5px solid var(--color-border-2);
  border-top: 4px solid var(--node-accent, #165dff);
  box-shadow: 0 3px 10px rgba(0, 0, 0, 0.06);
  transition:
    box-shadow 0.16s ease,
    border-color 0.16s ease,
    transform 0.16s ease;
  cursor: grab;
}

.vf-node-card:hover {
  border-color: var(--node-accent, #165dff);
  box-shadow: 0 6px 16px rgba(0, 0, 0, 0.1);
}

.vf-node-card.is-selected {
  border-color: #165dff;
  box-shadow: 0 0 0 3px rgba(22, 93, 255, 0.22);
}

.vf-node-card.is-done {
  border-color: #00b42a;
}

.vf-node-card.is-error {
  border-color: #f53f3f;
  box-shadow: 0 0 0 3px rgba(245, 63, 63, 0.2);
}

.vf-node-card.is-interrupted {
  border-color: #ff7d00;
  box-shadow: 0 0 0 3px rgba(255, 125, 0, 0.28);
}

.vf-node-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 6px;
  margin-bottom: 6px;
}

.vf-node-head-left {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}

.vf-node-head-right {
  display: flex;
  align-items: center;
  gap: 5px;
  flex-shrink: 0;
}

.vf-type-pill {
  color: #ffffff;
  font-size: 10px;
  font-weight: 700;
  padding: 1px 5px;
  border-radius: 4px;
  letter-spacing: 0.4px;
}

.vf-type-name {
  font-size: 11px;
  font-weight: 600;
  color: var(--color-text-2);
  white-space: nowrap;
}

.vf-node-id {
  font-size: 10px;
  color: var(--color-text-3);
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
}

.vf-issue-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: #ff7d00;
  box-shadow: 0 0 0 2px rgba(255, 125, 0, 0.22);
  display: inline-block;
}

.vf-node-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--color-text-1);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.vf-node-summary {
  margin-top: 4px;
  font-size: 11px;
  color: var(--color-text-3);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.vf-node-trace-row {
  margin-top: 8px;
  display: flex;
  align-items: center;
}

.vf-handle {
  width: 12px !important;
  height: 12px !important;
  border: 2px solid #ffffff !important;
  border-radius: 50% !important;
  transition: transform 0.15s ease;
}

.vf-handle-in {
  background: #86909c !important;
}

.vf-handle-out {
  background: var(--node-accent, #165dff) !important;
}

.vf-handle:hover {
  transform: scale(1.25);
}
</style>
