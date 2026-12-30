<template>
  <div class="wf-editor-shell">
    <!-- Top Action Bar -->
    <div class="editor-topbar">
      <div class="topbar-left">
        <a-button
          size="small"
          @click="goBack"
        >
          <template #icon><icon-left /></template>
          {{ t('workflow.backToList') }}
        </a-button>
        <div class="wf-title-block">
          <span class="wf-title">{{ metaForm.name || detail?.name || '-' }}</span>
          <a-tag
            size="small"
            color="arcoblue"
          >
            {{ detail?.workflowCode }}
          </a-tag>
          <a-tag
            v-if="detail?.publishedVersion"
            size="small"
            color="cyan"
          >
            v{{ detail.publishedVersion }}
          </a-tag>
          <a-tag
            v-else
            size="small"
            color="gray"
          >
            {{ t('workflow.unpublished') }}
          </a-tag>
          <a-tag
            size="small"
            :color="effectiveMode === 'TOOL' ? 'green' : 'purple'"
          >
            {{ effectiveMode }}
          </a-tag>
        </div>
      </div>

      <a-space size="small">
        <a-button-group size="small">
          <a-tooltip :content="`${t('workflow.undo')} (Ctrl+Z)`">
            <a-button
              :disabled="!canUndo"
              @click="undo"
            >
              <template #icon><icon-undo /></template>
            </a-button>
          </a-tooltip>
          <a-tooltip :content="`${t('workflow.redo')} (Ctrl+Y)`">
            <a-button
              :disabled="!canRedo"
              @click="redo"
            >
              <template #icon><icon-redo /></template>
            </a-button>
          </a-tooltip>
        </a-button-group>

        <a-button
          size="small"
          @click="handleAutoLayout"
        >
          <template #icon><icon-apps /></template>
          {{ t('workflow.autoLayout') }}
        </a-button>
        <a-button
          size="small"
          @click="handleFitView"
        >
          {{ t('workflow.fitView') }}
        </a-button>
        <a-button
          size="small"
          :loading="validating"
          @click="handleValidate"
        >
          <template #icon><icon-check-circle /></template>
          {{ t('workflow.validate') }}
        </a-button>
        <a-button
          v-if="canTest"
          size="small"
          @click="dryRunVisible = true"
        >
          <template #icon><icon-play-arrow /></template>
          {{ t('workflow.dryRun') }}
        </a-button>
        <a-button
          size="small"
          @click="openRunsDrawer"
        >
          <template #icon><icon-history /></template>
          {{ t('workflow.runsButton') }}
        </a-button>
        <a-button
          v-if="replayedRunId || liveDryRunResult"
          size="small"
          status="warning"
          @click="clearOverlayTraces"
        >
          {{ t('workflow.runsClearReplay') }}
        </a-button>
        <a-button
          v-if="canUpdate"
          size="small"
          type="outline"
          :loading="saving"
          @click="handleSave"
        >
          <template #icon><icon-save /></template>
          {{ t('workflow.saveDraft') }}
        </a-button>
        <a-button
          v-if="canPublish"
          size="small"
          type="primary"
          @click="openPublishModal"
        >
          <template #icon><icon-send /></template>
          {{ t('workflow.publish') }}
        </a-button>
      </a-space>
    </div>

    <div
      v-if="validationErrors.length > 0"
      class="validation-banner"
    >
      <a-alert
        type="error"
        closable
        @close="validationErrors = []"
      >
        <template #title>
          {{ t('workflow.validateFailed', { count: validationErrors.length }) }}
        </template>
        <ul class="err-list">
          <li
            v-for="(err, idx) in validationErrors"
            :key="idx"
          >
            {{ err }}
          </li>
        </ul>
      </a-alert>
    </div>

    <!-- Main 3-Pane Studio -->
    <a-spin
      :loading="loading"
      class="studio-spin"
    >
      <div class="studio-body">
        <!-- Left Node Palette (Drag or Click) -->
        <aside class="node-palette">
          <div class="panel-heading">{{ t('workflow.paletteTitle') }}</div>
          <div class="palette-list">
            <div
              v-for="item in NODE_PALETTE"
              :key="item.type"
              class="palette-item"
              :style="{ borderLeftColor: item.color }"
              draggable="true"
              @dragstart="onPaletteDragStart($event, item.type)"
              @click="addNode(item.type)"
            >
              <div class="palette-item-title">
                <span
                  class="type-pill"
                  :style="{ background: item.color }"
                >
                  {{ item.badge }}
                </span>
                <span>{{ t(`workflow.nodeTypes.${item.type}`) }}</span>
              </div>
              <div class="palette-item-sub">{{ item.type }}</div>
            </div>
          </div>
          <div class="palette-tip">{{ t('workflow.canvasHint') }}</div>
        </aside>

        <!-- Center Vue Flow Canvas -->
        <section
          class="vf-canvas-viewport"
          @dragover.prevent="onCanvasDragOver"
          @drop="onCanvasDrop"
        >
          <VueFlow
            :id="flowInstanceId"
            :nodes="flowNodes"
            :edges="flowEdges"
            :min-zoom="0.35"
            :max-zoom="1.8"
            :default-viewport="{ x: 40, y: 40, zoom: 0.95 }"
            :snap-to-grid="true"
            :snap-grid="[16, 16]"
            :delete-key-code="null"
            class="baosys-vue-flow"
            @connect="onConnect"
            @node-drag-stop="onNodeDragStop"
            @node-click="onNodeClick"
            @edge-click="onEdgeClick"
            @pane-click="clearSelection"
          >
            <Background
              :gap="20"
              :size="1.2"
              pattern-color="var(--color-border-3)"
            />
            <Controls position="top-left" />
            <MiniMap
              position="bottom-right"
              :pannable="true"
              :zoomable="true"
              :node-color="minimapNodeColor"
            />

            <template #node-workflowNode="nodeProps">
              <WorkflowNodeCard
                :data="nodeProps.data"
                :selected="nodeProps.selected"
              />
            </template>
          </VueFlow>
        </section>

        <!-- Right Property Inspector -->
        <NodeInspectorPanel
          v-model:active-tab="inspectorTab"
          v-model:samples-text="samplesText"
          v-model:recursion-limit="recursionLimit"
          :selected-node="selectedNode"
          :selected-edge="selectedEdge"
          :all-nodes="dsl.nodes"
          :all-edges="dsl.edges"
          :current-workflow-id="workflowId"
          :knowledge-bases="knowledgeBases"
          :target-services="targetServices"
          :api-templates="apiTemplates"
          :workflows="allWorkflows"
          :meta-form="metaForm"
          @remove-node="removeNode"
          @remove-edge="removeEdge"
          @patch-node-label="patchNodeLabel"
          @patch-node-config="patchNodeConfig"
          @patch-edge="patchEdge"
          @patch-meta="patchMeta"
        />
      </div>
    </a-spin>

    <!-- Publish Modal -->
    <a-modal
      v-model:visible="publishVisible"
      :title="t('workflow.publishTitle')"
      :ok-loading="publishing"
      @ok="handlePublish"
    >
      <a-textarea
        v-model="publishSummary"
        :auto-size="{ minRows: 3, maxRows: 5 }"
        :placeholder="t('workflow.publishSummaryPlaceholder')"
      />
    </a-modal>

    <!-- Interactive Dry-Run Sandbox Drawer -->
    <WorkflowDryRunDrawer
      v-model:visible="dryRunVisible"
      :workflow-id="workflowId"
      :default-sample-query="detail?.sampleUtterances?.[0] || ''"
      :build-dsl="buildCurrentDslPayload"
      @result-change="onDryRunResultChange"
    />

    <!-- Execution Runs & Canvas Replay Drawer -->
    <a-drawer
      v-model:visible="runsVisible"
      :title="t('workflow.runsDrawerTitle')"
      width="min(620px, 100vw)"
      :footer="false"
      unmount-on-close
    >
      <a-spin
        :loading="runsLoading"
        style="width: 100%"
      >
        <a-empty
          v-if="!runsLoading && runsList.length === 0"
          :description="t('workflow.runsEmpty')"
        />
        <div
          v-else
          class="runs-list"
        >
          <div
            v-for="run in runsList"
            :key="run.id"
            class="run-row"
            :class="{ active: selectedRunDetail?.id === run.id }"
            @click="inspectRun(run.id)"
          >
            <div class="run-row-top">
              <a-space size="mini">
                <strong>#{{ run.id }}</strong>
                <a-tag
                  size="small"
                  :color="run.dryRun ? 'orange' : 'arcoblue'"
                >
                  {{ run.dryRun ? t('workflow.runsModeDryRun') : t('workflow.runsModeProd') }}
                </a-tag>
                <a-tag
                  size="small"
                  :color="traceColor(run.status)"
                >
                  {{ run.status }}
                </a-tag>
                <a-tag size="small">v{{ run.workflowVersion }}</a-tag>
              </a-space>
              <span class="trace-ms">{{ run.latencyMs }}ms</span>
            </div>
            <div class="run-row-meta">
              <span>TraceId: {{ run.traceId || '-' }}</span>
              <span>{{ run.startedAt ? run.startedAt.replace('T', ' ').slice(0, 19) : '-' }}</span>
            </div>
          </div>
        </div>

        <div
          v-if="selectedRunDetail"
          class="run-detail-pane"
        >
          <a-divider />
          <div class="run-detail-head">
            <strong>#{{ selectedRunDetail.id }} · {{ selectedRunDetail.status }}</strong>
            <a-button
              size="mini"
              type="primary"
              @click="replayRunOnCanvas(selectedRunDetail)"
            >
              {{ t('workflow.runsReplayOnCanvas') }}
            </a-button>
          </div>
          <a-alert
            v-if="selectedRunDetail.errorMessage"
            type="error"
            style="margin-bottom: 10px"
          >
            {{ selectedRunDetail.errorMessage }}
          </a-alert>
          <a-timeline>
            <a-timeline-item
              v-for="nr in selectedRunDetail.nodeRuns"
              :key="nr.id"
              :dot-color="nr.status === 'ERROR' || nr.status === 'FAILED' ? '#f53f3f' : '#165dff'"
            >
              <div class="trace-item">
                <div class="trace-head">
                  <strong>{{ nr.nodeLabel || nr.nodeId }} ({{ nr.nodeType }})</strong>
                  <a-space size="mini">
                    <a-tag
                      size="small"
                      :color="traceColor(nr.status)"
                    >
                      {{ nr.status }}
                    </a-tag>
                    <span class="trace-ms">{{ nr.latencyMs }}ms</span>
                  </a-space>
                </div>
                <pre
                  v-if="nr.maskedOutput"
                  class="trace-json"
                  >{{ JSON.stringify(nr.maskedOutput, null, 2) }}</pre
                >
              </div>
            </a-timeline-item>
          </a-timeline>
        </div>
      </a-spin>
    </a-drawer>
  </div>
</template>

<script setup lang="ts">
import '@vue-flow/controls/dist/style.css'
import '@vue-flow/core/dist/style.css'
import '@vue-flow/core/dist/theme-default.css'
import '@vue-flow/minimap/dist/style.css'

import { listKnowledgeBases } from '@/api/knowledge'
import { listTargetServices } from '@/api/targetService'
import { listTemplates } from '@/api/template'
import {
  getWorkflow,
  getWorkflowRunDetail,
  listWorkflowRuns,
  listWorkflows,
  publishWorkflow,
  updateWorkflowDraft,
  validateWorkflow
} from '@/api/workflow'
import { useAuthStore } from '@/store/auth'
import type { KnowledgeBaseItem } from '@/types/knowledge'
import type { TargetService } from '@/types/targetService'
import type { ApiTemplateSummary } from '@/types/template'
import type {
  WorkflowDetailItem,
  WorkflowDsl,
  WorkflowDryRunNodeTrace,
  WorkflowDryRunResult,
  WorkflowExposureMode,
  WorkflowNode,
  WorkflowNodeType,
  WorkflowRunDetailItem,
  WorkflowRunSummaryItem,
  WorkflowSummaryItem
} from '@/types/workflow'
import NodeInspectorPanel from '@/views/workflow/components/NodeInspectorPanel.vue'
import WorkflowDryRunDrawer from '@/views/workflow/components/WorkflowDryRunDrawer.vue'
import WorkflowNodeCard from '@/views/workflow/components/WorkflowNodeCard.vue'
import {
  NODE_PALETTE,
  computeDagreLayout,
  createDefaultNodeConfig,
  getNodeColor
} from '@/views/workflow/nodeRegistry'
import { Message } from '@arco-design/web-vue'
import {
  IconApps,
  IconCheckCircle,
  IconHistory,
  IconLeft,
  IconPlayArrow,
  IconRedo,
  IconSave,
  IconSend,
  IconUndo
} from '@arco-design/web-vue/es/icon'
import { Background } from '@vue-flow/background'
import { Controls } from '@vue-flow/controls'
import {
  MarkerType,
  VueFlow,
  useVueFlow,
  type Connection,
  type Edge,
  type EdgeMouseEvent,
  type GraphNode,
  type Node,
  type NodeDragEvent,
  type NodeMouseEvent
} from '@vue-flow/core'
import { MiniMap } from '@vue-flow/minimap'
import { computed, nextTick, onMounted, onUnmounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRoute, useRouter } from 'vue-router'

const MAX_HISTORY = 40

const { t } = useI18n()
const route = useRoute()
const router = useRouter()
const authStore = useAuthStore()

const workflowId = computed(() => Number(route.params.id))
const flowInstanceId = computed(() => `baosys-wf-${workflowId.value}`)
const { fitView, screenToFlowCoordinate } = useVueFlow(flowInstanceId.value)

const hasPerm = (perm: string) => authStore.currentUser?.permissions.includes(perm) === true
const canUpdate = computed(() => hasPerm('AI:workflow:update'))
const canPublish = computed(() => hasPerm('AI:workflow:publish'))
const canTest = computed(() => hasPerm('AI:workflow:test'))

const loading = ref(false)
const saving = ref(false)
const validating = ref(false)
const publishing = ref(false)

const detail = ref<WorkflowDetailItem | null>(null)
const dsl = reactive<WorkflowDsl>({
  schemaVersion: '1.0',
  settings: { recursionLimit: 25, timeoutSeconds: 120 },
  nodes: [],
  edges: []
})

const metaForm = reactive<{
  name: string
  description: string
  targetSystemCode: string
  exposureMode: WorkflowExposureMode
  requiredPermission: string
  enabled: boolean
}>({
  name: '',
  description: '',
  targetSystemCode: 'AI',
  exposureMode: 'AUTO',
  requiredPermission: '',
  enabled: true
})

const samplesText = ref('')
const recursionLimit = ref(25)

// Metadata catalogs for zero-handwriting inspector dropdowns
const knowledgeBases = ref<KnowledgeBaseItem[]>([])
const targetServices = ref<TargetService[]>([])
const apiTemplates = ref<ApiTemplateSummary[]>([])
const allWorkflows = ref<WorkflowSummaryItem[]>([])

const kbNameById = computed(() => {
  const map = new Map<number, string>()
  for (const kb of knowledgeBases.value) {
    map.set(kb.id, kb.name)
  }
  return map
})

const inspectorTab = ref('props')
const selectedNodeId = ref<string | null>(null)
const selectedEdgeId = ref<string | null>(null)
const validationErrors = ref<string[]>([])

const publishVisible = ref(false)
const publishSummary = ref('')

const dryRunVisible = ref(false)
const liveDryRunResult = ref<WorkflowDryRunResult | null>(null)

const runsVisible = ref(false)
const runsLoading = ref(false)
const runsList = ref<WorkflowRunSummaryItem[]>([])
const selectedRunDetail = ref<WorkflowRunDetailItem | null>(null)
const replayedRunId = ref<number | null>(null)
const replayedTraces = ref<WorkflowDryRunNodeTrace[]>([])

// Undo / Redo snapshot stack
const historyStack = ref<string[]>([])
const historyIndex = ref(-1)
let historyTimer: ReturnType<typeof setTimeout> | null = null

const canUndo = computed(() => historyIndex.value > 0)
const canRedo = computed(
  () => historyIndex.value >= 0 && historyIndex.value < historyStack.value.length - 1
)

const pushHistorySnapshot = () => {
  const serialized = JSON.stringify({ nodes: dsl.nodes, edges: dsl.edges })
  if (historyStack.value[historyIndex.value] === serialized) return
  if (historyIndex.value < historyStack.value.length - 1) {
    historyStack.value = historyStack.value.slice(0, historyIndex.value + 1)
  }
  historyStack.value.push(serialized)
  if (historyStack.value.length > MAX_HISTORY) {
    historyStack.value.shift()
  }
  historyIndex.value = historyStack.value.length - 1
}

const recordHistoryDebounced = () => {
  if (historyTimer) clearTimeout(historyTimer)
  historyTimer = setTimeout(() => {
    pushHistorySnapshot()
  }, 320)
}

const restoreSnapshot = (idx: number) => {
  const raw = historyStack.value[idx]
  if (!raw) return
  const parsed = JSON.parse(raw) as { nodes: WorkflowNode[]; edges: WorkflowDsl['edges'] }
  dsl.nodes = parsed.nodes
  dsl.edges = parsed.edges
  historyIndex.value = idx
  if (selectedNodeId.value && !dsl.nodes.some((n) => n.id === selectedNodeId.value)) {
    selectedNodeId.value = null
  }
  if (selectedEdgeId.value && !dsl.edges.some((e) => e.id === selectedEdgeId.value)) {
    selectedEdgeId.value = null
  }
}

const undo = () => {
  if (!canUndo.value) return
  restoreSnapshot(historyIndex.value - 1)
}

const redo = () => {
  if (!canRedo.value) return
  restoreSnapshot(historyIndex.value + 1)
}

const selectedNode = computed(() => dsl.nodes.find((n) => n.id === selectedNodeId.value) ?? null)
const selectedEdge = computed(() => dsl.edges.find((e) => e.id === selectedEdgeId.value) ?? null)

const effectiveMode = computed(() => {
  if (metaForm.exposureMode !== 'AUTO') return metaForm.exposureMode
  return dsl.nodes.some((n) => n.type === 'human_input') ? 'SUBGRAPH' : 'TOOL'
})

const traceByNodeId = computed<Record<string, WorkflowDryRunNodeTrace>>(() => {
  const map: Record<string, WorkflowDryRunNodeTrace> = {}
  const active =
    replayedTraces.value.length > 0
      ? replayedTraces.value
      : (liveDryRunResult.value?.nodeTraces ?? [])
  for (const tr of active) {
    map[tr.nodeId] = tr
  }
  return map
})

const interruptedNodeId = computed<string | null>(() => {
  if (replayedTraces.value.length > 0) return null
  if (!liveDryRunResult.value?.interrupted) return null
  const nid = liveDryRunResult.value.interruptPayload?.nodeId
  return typeof nid === 'string' && nid ? nid : null
})

const flowNodes = computed<Node[]>(() =>
  dsl.nodes.map((n) => ({
    id: n.id,
    type: 'workflowNode',
    position: {
      x: n.position?.x ?? 80,
      y: n.position?.y ?? 160
    },
    selected: selectedNodeId.value === n.id,
    data: {
      node: n,
      trace: traceByNodeId.value[n.id] ?? null,
      interruptedNodeId: interruptedNodeId.value,
      kbNameById: kbNameById.value
    }
  }))
)

const flowEdges = computed<Edge[]>(() =>
  dsl.edges.map((e) => {
    const isSelected = selectedEdgeId.value === e.id
    const isTraversed = Boolean(traceByNodeId.value[e.source] && traceByNodeId.value[e.target])
    const labelText = e.label?.trim() || (e.isDefault ? 'ELSE (默认)' : e.condition?.trim() || '')
    const displayLabel = labelText.length > 26 ? `${labelText.slice(0, 24)}…` : labelText
    const strokeColor = isSelected ? '#165dff' : isTraversed ? '#00b42a' : '#86909c'

    return {
      id: e.id,
      source: e.source,
      target: e.target,
      type: 'smoothstep',
      selected: isSelected,
      animated: isTraversed,
      label: displayLabel || undefined,
      labelStyle: {
        fontSize: '11px',
        fontWeight: isSelected ? 600 : 500,
        fill: isSelected ? '#165dff' : '#1d2129'
      },
      labelBgStyle: {
        fill: isSelected ? '#e8f3ff' : '#ffffff',
        stroke: isSelected ? '#165dff' : '#c9cdd4',
        strokeWidth: 1
      },
      labelBgPadding: [6, 4],
      labelBgBorderRadius: 10,
      style: {
        stroke: strokeColor,
        strokeWidth: isSelected ? 3 : isTraversed ? 2.5 : 2
      },
      markerEnd: {
        type: MarkerType.ArrowClosed,
        color: strokeColor,
        width: 18,
        height: 18
      }
    }
  })
)

const minimapNodeColor = (n: GraphNode): string => {
  const wfNode = (n.data as { node?: WorkflowNode } | undefined)?.node
  return wfNode ? getNodeColor(wfNode.type) : '#165dff'
}

const traceColor = (state: string) => {
  const upper = (state || '').toUpperCase()
  if (upper === 'DONE' || upper === 'COMPLETED') return 'green'
  if (upper === 'INTERRUPTED' || upper === 'DRY_RUN_PREVIEW') return 'orange'
  if (upper === 'ERROR' || upper === 'FAILED' || upper === 'CANCELLED') return 'red'
  return 'arcoblue'
}

const loadMetadataCatalogs = async () => {
  const tasks: Array<Promise<void>> = []
  if (hasPerm('AI:kb:list')) {
    tasks.push(
      listKnowledgeBases()
        .then((res) => {
          knowledgeBases.value = res
        })
        .catch(() => {
          knowledgeBases.value = []
        })
    )
  }
  if (hasPerm('AI:service:list')) {
    tasks.push(
      listTargetServices({ enabled: true, page: 0, size: 100 })
        .then((res) => {
          targetServices.value = res.items ?? []
        })
        .catch(() => {
          targetServices.value = []
        })
    )
  }
  if (hasPerm('AI:template:list')) {
    tasks.push(
      listTemplates({ enabled: true, page: 0, size: 100 })
        .then((res) => {
          apiTemplates.value = res.items ?? []
        })
        .catch(() => {
          apiTemplates.value = []
        })
    )
  }
  if (hasPerm('AI:workflow:list')) {
    tasks.push(
      listWorkflows()
        .then((res) => {
          allWorkflows.value = res
        })
        .catch(() => {
          allWorkflows.value = []
        })
    )
  }
  await Promise.all(tasks)
}

const loadDetail = async () => {
  loading.value = true
  try {
    const res = await getWorkflow(workflowId.value)
    detail.value = res
    metaForm.name = res.name
    metaForm.description = res.description || ''
    metaForm.targetSystemCode = res.targetSystemCode || 'AI'
    metaForm.exposureMode = res.exposureMode || 'AUTO'
    metaForm.requiredPermission = res.requiredPermission || ''
    metaForm.enabled = res.enabled
    samplesText.value = (res.sampleUtterances || []).join('\n')

    const incoming = res.draftDsl || { nodes: [], edges: [] }
    dsl.schemaVersion = incoming.schemaVersion || '1.0'
    recursionLimit.value = incoming.settings?.recursionLimit ?? 25
    dsl.settings = {
      recursionLimit: recursionLimit.value,
      timeoutSeconds: incoming.settings?.timeoutSeconds ?? 120
    }
    dsl.nodes = (incoming.nodes || []).map((n, idx) => ({
      ...n,
      position: n.position ?? { x: 80 + idx * 280, y: 180 },
      config: { ...(n.config || {}) }
    }))
    dsl.edges = (incoming.edges || []).map((e) => ({ ...e }))

    historyStack.value = []
    historyIndex.value = -1
    pushHistorySnapshot()

    if (dsl.nodes.length > 0 && !selectedNodeId.value) {
      selectedNodeId.value = dsl.nodes[0].id
    }
    await nextTick()
    void fitView({ padding: 0.22, duration: 200 })
  } finally {
    loading.value = false
  }
}

const generateNodeId = (type: WorkflowNodeType): string => {
  const prefix = `n_${type.split('_')[0]}`
  let seq = dsl.nodes.length + 1
  while (dsl.nodes.some((n) => n.id === `${prefix}_${seq}`)) {
    seq += 1
  }
  return `${prefix}_${seq}`
}

const addNode = (type: WorkflowNodeType, explicitPos?: { x: number; y: number }) => {
  if (type === 'start' && dsl.nodes.some((n) => n.type === 'start')) {
    Message.warning('工作流只能包含一个开始节点')
    return
  }
  const id = generateNodeId(type)
  const last = dsl.nodes[dsl.nodes.length - 1]
  const pos =
    explicitPos ??
    (last?.position ? { x: last.position.x + 280, y: last.position.y } : { x: 80, y: 180 })

  dsl.nodes.push({
    id,
    type,
    label: t(`workflow.nodeTypes.${type}`),
    position: { x: Math.round(pos.x), y: Math.round(pos.y) },
    config: createDefaultNodeConfig(type)
  })
  selectedNodeId.value = id
  selectedEdgeId.value = null
  inspectorTab.value = 'props'
  pushHistorySnapshot()
}

const onPaletteDragStart = (event: DragEvent, type: WorkflowNodeType) => {
  if (!event.dataTransfer) return
  event.dataTransfer.setData('application/baosys-node-type', type)
  event.dataTransfer.effectAllowed = 'move'
}

const onCanvasDragOver = (event: DragEvent) => {
  if (event.dataTransfer) {
    event.dataTransfer.dropEffect = 'move'
  }
}

const onCanvasDrop = (event: DragEvent) => {
  const rawType = event.dataTransfer?.getData('application/baosys-node-type') as
    | WorkflowNodeType
    | ''
  if (!rawType) return
  const pos = screenToFlowCoordinate({ x: event.clientX, y: event.clientY })
  addNode(rawType, { x: pos.x - 118, y: pos.y - 46 })
}

const onConnect = (conn: Connection) => {
  if (!conn.source || !conn.target) return
  if (conn.source === conn.target) {
    Message.warning('禁止节点自环连线')
    return
  }
  const targetNode = dsl.nodes.find((n) => n.id === conn.target)
  if (targetNode?.type === 'start') {
    Message.warning('开始节点不能作为连线目标')
    return
  }
  const exists = dsl.edges.some((e) => e.source === conn.source && e.target === conn.target)
  if (exists) {
    Message.info('这两个节点之间已存在连线')
    return
  }
  const edgeId = `e_${Date.now().toString(36)}`
  dsl.edges.push({
    id: edgeId,
    source: conn.source,
    target: conn.target
  })
  selectedEdgeId.value = edgeId
  selectedNodeId.value = null
  inspectorTab.value = 'props'
  pushHistorySnapshot()
}

const onNodeDragStop = (event: NodeDragEvent) => {
  const dragged = dsl.nodes.find((n) => n.id === event.node.id)
  if (!dragged) return
  dragged.position = {
    x: Math.round(event.node.position.x),
    y: Math.round(event.node.position.y)
  }
  pushHistorySnapshot()
}

const onNodeClick = (event: NodeMouseEvent) => {
  selectedNodeId.value = event.node.id
  selectedEdgeId.value = null
  inspectorTab.value = 'props'
}

const onEdgeClick = (event: EdgeMouseEvent) => {
  selectedEdgeId.value = event.edge.id
  selectedNodeId.value = null
  inspectorTab.value = 'props'
}

const clearSelection = () => {
  selectedNodeId.value = null
  selectedEdgeId.value = null
}

const removeNode = (id: string) => {
  const target = dsl.nodes.find((n) => n.id === id)
  if (target?.type === 'start') {
    Message.warning('开始节点不可删除')
    return
  }
  dsl.nodes = dsl.nodes.filter((n) => n.id !== id)
  dsl.edges = dsl.edges.filter((e) => e.source !== id && e.target !== id)
  if (selectedNodeId.value === id) selectedNodeId.value = null
  pushHistorySnapshot()
}

const removeEdge = (id: string) => {
  dsl.edges = dsl.edges.filter((e) => e.id !== id)
  if (selectedEdgeId.value === id) selectedEdgeId.value = null
  pushHistorySnapshot()
}

const patchNodeLabel = (id: string, label: string) => {
  const node = dsl.nodes.find((n) => n.id === id)
  if (!node) return
  node.label = label
  recordHistoryDebounced()
}

const patchNodeConfig = (id: string, key: string, value: unknown) => {
  const node = dsl.nodes.find((n) => n.id === id)
  if (!node) return
  if (!node.config) node.config = {}
  node.config[key] = value
  recordHistoryDebounced()
}

const patchEdge = (id: string, patch: Partial<WorkflowDsl['edges'][number]>) => {
  const edge = dsl.edges.find((e) => e.id === id)
  if (!edge) return
  Object.assign(edge, patch)
  recordHistoryDebounced()
}

const patchMeta = (
  patch: Partial<{
    name: string
    description: string
    targetSystemCode: string
    exposureMode: WorkflowExposureMode
    requiredPermission: string
    enabled: boolean
  }>
) => {
  Object.assign(metaForm, patch)
}

const handleAutoLayout = async () => {
  if (dsl.nodes.length === 0) return
  const positions = computeDagreLayout(dsl.nodes, dsl.edges)
  for (const n of dsl.nodes) {
    if (positions[n.id]) {
      n.position = positions[n.id]
    }
  }
  pushHistorySnapshot()
  await nextTick()
  void fitView({ padding: 0.22, duration: 240 })
}

const handleFitView = () => {
  void fitView({ padding: 0.22, duration: 240 })
}

const buildCurrentDslPayload = (): WorkflowDsl => ({
  schemaVersion: dsl.schemaVersion || '1.0',
  settings: {
    recursionLimit: recursionLimit.value || 25,
    timeoutSeconds: dsl.settings?.timeoutSeconds ?? 120
  },
  nodes: dsl.nodes.map((n) => ({
    id: n.id,
    type: n.type,
    label: n.label,
    position: n.position ?? { x: 80, y: 160 },
    config: { ...(n.config || {}) }
  })),
  edges: dsl.edges.map((e) => ({
    id: e.id,
    source: e.source,
    target: e.target,
    ...(e.condition?.trim() ? { condition: e.condition.trim() } : {}),
    ...(e.label?.trim() ? { label: e.label.trim() } : {}),
    ...(e.isDefault ? { isDefault: true } : {})
  }))
})

const handleSave = async (): Promise<boolean> => {
  if (!metaForm.name.trim()) {
    Message.warning(t('kb.requiredFieldsHint'))
    return false
  }
  saving.value = true
  try {
    const samples = samplesText.value
      .split('\n')
      .map((s) => s.trim())
      .filter(Boolean)
    const updated = await updateWorkflowDraft(workflowId.value, {
      name: metaForm.name.trim(),
      description: metaForm.description.trim(),
      targetSystemCode: metaForm.targetSystemCode.trim() || 'AI',
      exposureMode: metaForm.exposureMode,
      requiredPermission: metaForm.requiredPermission.trim() || null,
      sampleUtterances: samples,
      draftDsl: buildCurrentDslPayload(),
      enabled: metaForm.enabled
    })
    detail.value = updated
    Message.success(t('common.saveSuccess'))
    return true
  } finally {
    saving.value = false
  }
}

const handleValidate = async () => {
  if (canUpdate.value) {
    const ok = await handleSave()
    if (!ok) return
  }
  validating.value = true
  try {
    const res = await validateWorkflow(workflowId.value)
    validationErrors.value = res.errors || []
    if (res.valid) {
      Message.success(
        t('workflow.validatePassed', {
          nodes: res.nodeCount,
          edges: res.edgeCount,
          mode: res.effectiveExposureMode
        })
      )
    } else {
      Message.error(t('workflow.validateFailed', { count: res.errors.length }))
    }
  } finally {
    validating.value = false
  }
}

const openPublishModal = () => {
  publishSummary.value = ''
  publishVisible.value = true
}

const handlePublish = async () => {
  if (canUpdate.value) {
    const ok = await handleSave()
    if (!ok) return
  }
  publishing.value = true
  try {
    const ver = await publishWorkflow(workflowId.value, publishSummary.value.trim())
    Message.success(t('workflow.publishSuccess', { version: ver.version }))
    publishVisible.value = false
    validationErrors.value = []
    await loadDetail()
  } finally {
    publishing.value = false
  }
}

const onDryRunResultChange = (res: WorkflowDryRunResult | null) => {
  replayedRunId.value = null
  replayedTraces.value = []
  liveDryRunResult.value = res
}

const openRunsDrawer = async () => {
  runsVisible.value = true
  runsLoading.value = true
  try {
    runsList.value = await listWorkflowRuns({ workflowId: workflowId.value, limit: 30 })
    if (runsList.value.length > 0) {
      await inspectRun(runsList.value[0].id)
    } else {
      selectedRunDetail.value = null
    }
  } finally {
    runsLoading.value = false
  }
}

const inspectRun = async (runId: number) => {
  selectedRunDetail.value = await getWorkflowRunDetail(runId)
}

const replayRunOnCanvas = (run: WorkflowRunDetailItem) => {
  liveDryRunResult.value = null
  replayedRunId.value = run.id
  replayedTraces.value = run.nodeRuns.map((nr) => ({
    nodeId: nr.nodeId,
    nodeType: nr.nodeType,
    label: nr.nodeLabel || nr.nodeId,
    state: nr.status,
    latencyMs: nr.latencyMs,
    outputPreview: nr.maskedOutput,
    errorMessage: nr.errorMessage
  }))
  runsVisible.value = false
  Message.success(t('workflow.runsReplayingHint', { id: run.id }))
}

const clearOverlayTraces = () => {
  replayedRunId.value = null
  replayedTraces.value = []
  liveDryRunResult.value = null
}

const onGlobalKeyDown = (event: KeyboardEvent) => {
  const target = event.target as HTMLElement | null
  const isEditingInput =
    target instanceof HTMLInputElement ||
    target instanceof HTMLTextAreaElement ||
    Boolean(target?.isContentEditable)

  if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 's') {
    event.preventDefault()
    if (canUpdate.value && !saving.value) {
      void handleSave()
    }
    return
  }

  if (isEditingInput) return

  if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'z') {
    event.preventDefault()
    if (event.shiftKey) redo()
    else undo()
    return
  }

  if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'y') {
    event.preventDefault()
    redo()
    return
  }

  if (event.key === 'Delete' || event.key === 'Backspace') {
    if (selectedEdgeId.value) {
      event.preventDefault()
      removeEdge(selectedEdgeId.value)
    } else if (selectedNodeId.value) {
      event.preventDefault()
      removeNode(selectedNodeId.value)
    }
  }
}

const goBack = () => {
  router.push({ name: 'workflows' })
}

onMounted(() => {
  window.addEventListener('keydown', onGlobalKeyDown)
  void Promise.all([loadDetail(), loadMetadataCatalogs()])
})

onUnmounted(() => {
  window.removeEventListener('keydown', onGlobalKeyDown)
  if (historyTimer) clearTimeout(historyTimer)
})
</script>

<style scoped>
.wf-editor-shell {
  display: flex;
  flex-direction: column;
  height: calc(100vh - 96px);
  min-height: 620px;
  background: var(--color-bg-1);
  border-radius: 8px;
  overflow: hidden;
  border: 1px solid var(--color-border-2);
}

.editor-topbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  padding: 10px 16px;
  border-bottom: 1px solid var(--color-border-2);
  background: var(--color-bg-2);
}

.topbar-left {
  display: flex;
  align-items: center;
  gap: 12px;
}

.wf-title-block {
  display: flex;
  align-items: center;
  gap: 8px;
}

.wf-title {
  font-weight: 600;
  font-size: 15px;
}

.validation-banner {
  padding: 8px 16px 0;
}

.err-list {
  margin: 4px 0 0;
  padding-left: 18px;
}

.studio-spin {
  flex: 1;
  min-height: 0;
  width: 100%;
}

.studio-spin :deep(.arco-spin-children) {
  height: 100%;
}

.studio-body {
  display: flex;
  height: 100%;
  min-height: 0;
}

.node-palette {
  width: 214px;
  flex-shrink: 0;
  border-right: 1px solid var(--color-border-2);
  padding: 12px;
  display: flex;
  flex-direction: column;
  background: var(--color-bg-2);
  overflow-y: auto;
}

.panel-heading {
  font-size: 13px;
  font-weight: 600;
  margin-bottom: 10px;
  color: var(--color-text-1);
}

.palette-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.palette-item {
  padding: 8px 10px;
  border-radius: 7px;
  border: 1px solid var(--color-border-2);
  border-left: 4px solid #165dff;
  background: var(--color-bg-1);
  cursor: grab;
  transition: all 0.15s ease;
}

.palette-item:hover {
  border-color: #165dff;
  transform: translateX(2px);
}

.palette-item:active {
  cursor: grabbing;
}

.palette-item-title {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 13px;
  font-weight: 500;
}

.type-pill {
  color: #ffffff;
  font-size: 10px;
  font-weight: 700;
  padding: 1px 5px;
  border-radius: 4px;
}

.palette-item-sub {
  margin-top: 2px;
  font-size: 11px;
  color: var(--color-text-3);
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
}

.palette-tip {
  margin-top: auto;
  padding-top: 12px;
  font-size: 12px;
  line-height: 1.5;
  color: var(--color-text-3);
}

.vf-canvas-viewport {
  flex: 1;
  min-width: 0;
  height: 100%;
  background-color: var(--color-fill-1);
}

.baosys-vue-flow {
  width: 100%;
  height: 100%;
}

.baosys-vue-flow :deep(.vue-flow__minimap) {
  background: var(--color-bg-2);
  border: 1px solid var(--color-border-2);
  border-radius: 6px;
}

.baosys-vue-flow :deep(.vue-flow__controls) {
  box-shadow: 0 2px 8px rgba(0, 0, 0, 0.08);
  border-radius: 6px;
  overflow: hidden;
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
  margin: 6px 0 0;
  font-size: 11px;
  max-height: 160px;
  overflow: auto;
  background: var(--color-bg-1);
  padding: 6px;
  border-radius: 4px;
}

.runs-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.run-row {
  padding: 10px 12px;
  border-radius: 6px;
  border: 1px solid var(--color-border-2);
  cursor: pointer;
  transition: border-color 0.15s ease;
}

.run-row:hover,
.run-row.active {
  border-color: #165dff;
  background: var(--color-fill-1);
}

.run-row-top,
.run-row-meta,
.run-detail-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
}

.run-row-meta {
  margin-top: 4px;
  font-size: 12px;
  color: var(--color-text-3);
}

.run-detail-head {
  margin-bottom: 10px;
}
</style>
