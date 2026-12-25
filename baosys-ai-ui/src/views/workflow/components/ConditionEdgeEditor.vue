<template>
  <div class="cond-editor">
    <div class="cond-head-row">
      <a-space size="mini">
        <a-switch
          size="small"
          :model-value="Boolean(edge.isDefault)"
          @change="onToggleDefault"
        />
        <span class="cond-default-label">默认兜底分支 (ELSE)</span>
      </a-space>
      <a-radio-group
        v-if="!edge.isDefault"
        v-model="mode"
        type="button"
        size="mini"
      >
        <a-radio value="visual">可视化</a-radio>
        <a-radio value="expr">表达式</a-radio>
      </a-radio-group>
    </div>

    <div
      v-if="edge.isDefault"
      class="cond-default-tip"
    >
      当同级其他条件分支均不满足时，自动走此兜底分支。
    </div>

    <template v-else-if="mode === 'visual'">
      <div
        v-if="clauses.length > 1"
        class="cond-combinator-row"
      >
        <span>满足以下</span>
        <a-select
          v-model="combinator"
          size="mini"
          style="width: 112px"
          @change="syncClausesToEdge"
        >
          <a-option value="AND">全部 (AND)</a-option>
          <a-option value="OR">任一 (OR)</a-option>
        </a-select>
        <span>条件：</span>
      </div>

      <div
        v-for="(clause, idx) in clauses"
        :key="idx"
        class="cond-clause-card"
      >
        <div class="cond-clause-row">
          <a-select
            v-model="clause.variable"
            size="mini"
            allow-create
            allow-search
            placeholder="选择或输入上游变量"
            @change="syncClausesToEdge"
          >
            <a-option
              v-for="v in upstreamVars"
              :key="v.token"
              :value="v.token"
              :label="`${v.nodeLabel}.${v.field}`"
            >
              <div class="var-opt-item">
                <span class="var-opt-main">{{ v.nodeLabel }}.{{ v.field }}</span>
                <span class="var-opt-token">{{ v.token }}</span>
              </div>
            </a-option>
          </a-select>
          <a-button
            size="mini"
            type="text"
            status="danger"
            @click="removeClause(idx)"
          >
            删
          </a-button>
        </div>

        <div class="cond-clause-row">
          <a-select
            v-model="clause.operator"
            size="mini"
            style="width: 132px; flex-shrink: 0"
            @change="syncClausesToEdge"
          >
            <a-option
              v-for="op in CONDITION_OPERATORS"
              :key="op.value"
              :value="op.value"
              :label="op.label"
            />
          </a-select>
          <a-input
            v-if="operatorNeedsValue(clause.operator)"
            v-model="clause.value"
            size="mini"
            placeholder="对比值，如 true / 90 / 文本"
            @input="syncClausesToEdge"
          />
        </div>
      </div>

      <div class="cond-actions-row">
        <a-button
          size="mini"
          type="dashed"
          long
          @click="addClause"
        >
          + 添加条件规则
        </a-button>
      </div>
    </template>

    <template v-else>
      <a-textarea
        :model-value="edge.condition || ''"
        :auto-size="{ minRows: 2, maxRows: 4 }"
        placeholder="例如 {{n_confirm.approved}} == true"
        @input="onRawExpressionInput"
      />
    </template>
  </div>
</template>

<script setup lang="ts">
import type { WorkflowEdge } from '@/types/workflow'
import {
  CONDITION_OPERATORS,
  parseConditionExpression,
  serializeConditionClauses,
  type ConditionClause,
  type ConditionOperator,
  type UpstreamVariableOption
} from '@/views/workflow/nodeRegistry'
import { ref, watch } from 'vue'

const props = defineProps<{
  edge: WorkflowEdge
  upstreamVars: UpstreamVariableOption[]
}>()

const emit = defineEmits<{
  'patch-edge': [patch: Partial<WorkflowEdge>]
}>()

const mode = ref<'visual' | 'expr'>('visual')
const combinator = ref<'AND' | 'OR'>('AND')
const clauses = ref<ConditionClause[]>([])

const hydrateFromEdge = () => {
  const parsed = parseConditionExpression(props.edge.condition)
  if (parsed.visualCompatible) {
    combinator.value = parsed.combinator
    clauses.value = parsed.clauses.map((c) => ({ ...c }))
    mode.value = 'visual'
  } else {
    clauses.value = []
    mode.value = 'expr'
  }
}

watch(
  () => props.edge.id,
  () => hydrateFromEdge(),
  { immediate: true }
)

const operatorNeedsValue = (op: ConditionOperator): boolean =>
  CONDITION_OPERATORS.find((item) => item.value === op)?.needsValue ?? true

const syncClausesToEdge = () => {
  const serialized = serializeConditionClauses(clauses.value, combinator.value)
  emit('patch-edge', {
    condition: serialized,
    isDefault: serialized ? false : props.edge.isDefault
  })
}

const addClause = () => {
  const defaultVar = props.upstreamVars[0]?.token ?? ''
  clauses.value.push({
    variable: defaultVar,
    operator: '==',
    value: 'true'
  })
  syncClausesToEdge()
}

const removeClause = (idx: number) => {
  clauses.value.splice(idx, 1)
  syncClausesToEdge()
}

const onToggleDefault = (val: string | number | boolean) => {
  const checked = Boolean(val)
  if (checked) {
    clauses.value = []
    emit('patch-edge', { isDefault: true, condition: '' })
  } else {
    emit('patch-edge', { isDefault: false })
  }
}

const onRawExpressionInput = (val: string) => {
  emit('patch-edge', {
    condition: val,
    isDefault: val.trim() ? false : props.edge.isDefault
  })
}
</script>

<style scoped>
.cond-editor {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.cond-head-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
}

.cond-default-label {
  font-size: 12px;
  color: var(--color-text-2);
}

.cond-default-tip {
  font-size: 12px;
  color: var(--color-text-3);
  padding: 6px 8px;
  border-radius: 4px;
  background: var(--color-fill-2);
}

.cond-combinator-row {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: var(--color-text-2);
}

.cond-clause-card {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 8px;
  border-radius: 6px;
  background: var(--color-fill-1);
  border: 1px solid var(--color-border-2);
}

.cond-clause-row {
  display: flex;
  align-items: center;
  gap: 6px;
}

.cond-actions-row {
  margin-top: 2px;
}

.var-opt-item {
  display: flex;
  flex-direction: column;
  line-height: 1.3;
}

.var-opt-main {
  font-size: 12px;
  font-weight: 500;
}

.var-opt-token {
  font-size: 11px;
  color: var(--color-text-3);
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
}
</style>
