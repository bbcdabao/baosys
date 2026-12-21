<template>
  <PageContainer>
    <PageHeader
      :title="t('audit.title')"
      :subtitle="t('audit.description')"
    >
      <template #actions>
        <a-button
          :loading="activeTab === 'api' ? loading : runsLoading"
          @click="activeTab === 'api' ? loadList() : loadWorkflowRunsList()"
        >
          {{ t('common.refresh') }}
        </a-button>
      </template>
    </PageHeader>

    <PageCard>
      <a-tabs
        v-model:active-key="activeTab"
        @change="onTabChange"
      >
        <a-tab-pane
          key="api"
          :title="t('workflow.apiAuditTabTitle')"
        >
          <FilterToolbar :model="filterModel">
            <a-form-item hide-label>
              <a-input
                v-model="filterModel.templateCode"
                :placeholder="t('audit.templateCodePlaceholder')"
                allow-clear
                style="width: 200px"
                @clear="handleFilterChange"
                @press-enter="handleFilterChange"
              />
            </a-form-item>
            <a-form-item hide-label>
              <a-input
                v-model="filterModel.targetSystemCode"
                :placeholder="t('audit.systemCodePlaceholder')"
                allow-clear
                style="width: 160px"
                @clear="handleFilterChange"
                @press-enter="handleFilterChange"
              />
            </a-form-item>
            <a-form-item hide-label>
              <a-select
                v-model="filterModel.result"
                style="width: 140px"
                @change="handleFilterChange"
              >
                <a-option value="ALL">{{ t('audit.resultAll') }}</a-option>
                <a-option value="SUCCESS">{{ t('audit.resultSuccess') }}</a-option>
                <a-option value="FAILED">{{ t('audit.resultFailed') }}</a-option>
              </a-select>
            </a-form-item>
          </FilterToolbar>

          <PageState
            v-if="loadError"
            :error="true"
            :message="loadError"
            :retry-label="t('common.retry')"
            @retry="loadList"
          />

          <a-table
            v-else
            :data="items"
            :loading="loading"
            :pagination="pagination"
            :scroll="{ x: 1120 }"
            row-key="id"
            @page-change="handlePageChange"
          >
            <template #columns>
              <a-table-column
                :title="t('audit.templateCode')"
                :width="180"
                data-index="templateCode"
              />
              <a-table-column
                :title="t('audit.targetSystem')"
                :width="100"
              >
                <template #cell="{ record }">
                  <a-tag color="arcoblue">{{ record.targetSystemCode }}</a-tag>
                </template>
              </a-table-column>
              <a-table-column
                :title="t('audit.methodUrl')"
                :width="320"
                ellipsis
                tooltip
              >
                <template #cell="{ record }">
                  <a-tag size="small">{{ record.httpMethod }}</a-tag>
                  <span style="margin-left: 6px">{{ record.resolvedUrl }}</span>
                </template>
              </a-table-column>
              <a-table-column
                :title="t('audit.httpStatus')"
                :width="100"
              >
                <template #cell="{ record }">{{ record.httpStatus ?? '-' }}</template>
              </a-table-column>
              <a-table-column
                :title="t('audit.result')"
                :width="90"
              >
                <template #cell="{ record }">
                  <a-tag :color="record.success ? 'green' : 'red'">
                    {{ record.success ? t('audit.resultSuccess') : t('audit.resultFailed') }}
                  </a-tag>
                </template>
              </a-table-column>
              <a-table-column
                :title="t('audit.latency')"
                :width="95"
              >
                <template #cell="{ record }">{{ record.latencyMs }} ms</template>
              </a-table-column>
              <a-table-column
                :title="t('audit.accountId')"
                :width="110"
                data-index="accountId"
              />
              <a-table-column
                :title="t('audit.createdAt')"
                :width="180"
              >
                <template #cell="{ record }">
                  {{ new Date(record.createdAt).toLocaleString() }}
                </template>
              </a-table-column>
              <a-table-column
                :title="t('common.actions')"
                :width="90"
                fixed="right"
              >
                <template #cell="{ record }">
                  <a-button
                    size="small"
                    type="text"
                    @click="openDetail(record)"
                  >
                    {{ t('audit.viewDetail') }}
                  </a-button>
                </template>
              </a-table-column>
            </template>
          </a-table>
        </a-tab-pane>

        <a-tab-pane
          key="workflowRuns"
          :title="t('workflow.runsTabTitle')"
        >
          <FilterToolbar :model="runFilter">
            <a-form-item hide-label>
              <a-input
                v-model="runFilter.workflowCode"
                :placeholder="t('workflow.code')"
                allow-clear
                style="width: 220px"
                @clear="loadWorkflowRunsList"
                @press-enter="loadWorkflowRunsList"
              />
            </a-form-item>
            <a-form-item hide-label>
              <a-select
                v-model="runFilter.status"
                style="width: 150px"
                @change="loadWorkflowRunsList"
              >
                <a-option value="ALL">{{ t('audit.resultAll') }}</a-option>
                <a-option value="COMPLETED">COMPLETED</a-option>
                <a-option value="INTERRUPTED">INTERRUPTED</a-option>
                <a-option value="FAILED">FAILED</a-option>
              </a-select>
            </a-form-item>
          </FilterToolbar>

          <a-table
            :data="workflowRuns"
            :loading="runsLoading"
            :pagination="false"
            row-key="id"
          >
            <template #columns>
              <a-table-column
                title="ID"
                :width="70"
                data-index="id"
              />
              <a-table-column
                :title="t('workflow.code')"
                :width="210"
                data-index="workflowCode"
              />
              <a-table-column
                :title="t('workflow.publishedVersion')"
                :width="90"
                align="center"
              >
                <template #cell="{ record }">v{{ record.workflowVersion }}</template>
              </a-table-column>
              <a-table-column
                :title="t('common.status')"
                :width="130"
              >
                <template #cell="{ record }">
                  <a-space size="mini">
                    <a-tag
                      size="small"
                      :color="record.dryRun ? 'orange' : 'arcoblue'"
                    >
                      {{
                        record.dryRun ? t('workflow.runsModeDryRun') : t('workflow.runsModeProd')
                      }}
                    </a-tag>
                    <a-tag
                      size="small"
                      :color="runStatusColor(record.status)"
                    >
                      {{ record.status }}
                    </a-tag>
                  </a-space>
                </template>
              </a-table-column>
              <a-table-column
                :title="t('audit.latency')"
                :width="100"
              >
                <template #cell="{ record }">{{ record.latencyMs }} ms</template>
              </a-table-column>
              <a-table-column
                :title="t('audit.traceId')"
                :width="180"
                ellipsis
                tooltip
              >
                <template #cell="{ record }">{{ record.traceId ?? '-' }}</template>
              </a-table-column>
              <a-table-column
                :title="t('audit.createdAt')"
                :width="180"
              >
                <template #cell="{ record }">
                  {{ record.startedAt ? new Date(record.startedAt).toLocaleString() : '-' }}
                </template>
              </a-table-column>
              <a-table-column
                :title="t('common.actions')"
                :width="110"
                fixed="right"
              >
                <template #cell="{ record }">
                  <a-button
                    size="small"
                    type="text"
                    @click="openRunDetail(record.id)"
                  >
                    {{ t('audit.viewDetail') }}
                  </a-button>
                </template>
              </a-table-column>
            </template>
          </a-table>
        </a-tab-pane>
      </a-tabs>
    </PageCard>

    <a-drawer
      v-model:visible="runDetailVisible"
      :title="t('workflow.runsDetailTitle')"
      :width="680"
      :footer="false"
    >
      <a-spin
        :loading="runDetailLoading"
        style="width: 100%"
      >
        <div v-if="selectedRun">
          <a-descriptions
            :column="1"
            bordered
            size="small"
          >
            <a-descriptions-item :label="t('workflow.code')">
              {{ selectedRun.workflowCode }} (v{{ selectedRun.workflowVersion }})
            </a-descriptions-item>
            <a-descriptions-item :label="t('common.status')">
              <a-tag :color="runStatusColor(selectedRun.status)">{{ selectedRun.status }}</a-tag>
              <span style="margin-left: 8px">{{ selectedRun.latencyMs }} ms</span>
            </a-descriptions-item>
            <a-descriptions-item :label="t('audit.traceId')">
              {{ selectedRun.traceId ?? '-' }}
            </a-descriptions-item>
            <a-descriptions-item
              v-if="selectedRun.errorMessage"
              :label="t('audit.errorInfo')"
            >
              {{ selectedRun.errorMessage }}
            </a-descriptions-item>
          </a-descriptions>

          <div class="json-label">逐节点耗时轨迹 ({{ selectedRun.nodeRuns.length }})</div>
          <a-timeline>
            <a-timeline-item
              v-for="nr in selectedRun.nodeRuns"
              :key="nr.id"
              :dot-color="nr.status === 'ERROR' || nr.status === 'FAILED' ? '#f53f3f' : '#165dff'"
            >
              <div class="node-run-head">
                <strong>{{ nr.nodeLabel || nr.nodeId }} ({{ nr.nodeType }})</strong>
                <a-space size="mini">
                  <a-tag
                    size="small"
                    :color="runStatusColor(nr.status)"
                    >{{ nr.status }}</a-tag
                  >
                  <span>{{ nr.latencyMs }} ms</span>
                </a-space>
              </div>
              <pre class="json-block">{{ JSON.stringify(nr.maskedOutput ?? {}, null, 2) }}</pre>
            </a-timeline-item>
          </a-timeline>
        </div>
      </a-spin>
    </a-drawer>

    <a-drawer
      v-model:visible="detailVisible"
      :title="t('audit.detailTitle')"
      :width="640"
      :footer="false"
    >
      <div v-if="selectedAudit">
        <a-descriptions
          :column="1"
          bordered
          size="small"
        >
          <a-descriptions-item :label="t('audit.traceId')">
            {{ selectedAudit.traceId ?? '-' }}
          </a-descriptions-item>
          <a-descriptions-item :label="t('audit.templateCode')">
            {{ selectedAudit.templateCode }}
          </a-descriptions-item>
          <a-descriptions-item :label="t('audit.methodUrl')">
            {{ selectedAudit.httpMethod }} {{ selectedAudit.resolvedUrl }}
          </a-descriptions-item>
          <a-descriptions-item :label="t('audit.httpStatus')">
            {{ selectedAudit.httpStatus ?? '-' }} ({{ selectedAudit.latencyMs }} ms)
          </a-descriptions-item>
          <a-descriptions-item
            v-if="selectedAudit.errorMessage"
            :label="t('audit.errorInfo')"
          >
            {{ selectedAudit.errorCode ? `[${selectedAudit.errorCode}] ` : '' }}
            {{ selectedAudit.errorMessage }}
          </a-descriptions-item>
        </a-descriptions>

        <div class="json-label">{{ t('audit.maskedRequest') }}</div>
        <pre class="json-block">{{ JSON.stringify(selectedAudit.maskedRequest, null, 2) }}</pre>
      </div>
    </a-drawer>
  </PageContainer>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import {
  FilterToolbar,
  PageCard,
  PageContainer,
  PageHeader,
  PageState
} from '@baosys/common-ui/components'
import { formatErrorMessage } from '@baosys/common-ui/i18n'
import { listAudits } from '@/api/audit'
import { getWorkflowRunDetail, listWorkflowRuns } from '@/api/workflow'
import { useLatestRequest } from '@/composables/useLatestRequest'
import type { InvocationAudit } from '@/types/template'
import type { WorkflowRunDetailItem, WorkflowRunSummaryItem } from '@/types/workflow'
import { RequestError } from '@/utils/request'

const { t } = useI18n()
const latest = useLatestRequest()

const activeTab = ref('api')
const runFilter = reactive({
  workflowCode: '',
  status: 'ALL'
})
const runsLoading = ref(false)
const workflowRuns = ref<WorkflowRunSummaryItem[]>([])
const runDetailVisible = ref(false)
const runDetailLoading = ref(false)
const selectedRun = ref<WorkflowRunDetailItem | null>(null)

const filterModel = reactive({
  templateCode: '',
  targetSystemCode: '',
  result: 'ALL' as 'ALL' | 'SUCCESS' | 'FAILED'
})

const loading = ref(false)
const loadError = ref('')
const items = ref<InvocationAudit[]>([])
const total = ref(0)
const page = ref(0)
const pageSize = 20

const detailVisible = ref(false)
const selectedAudit = ref<InvocationAudit | null>(null)

const pagination = computed(() => ({
  total: total.value,
  current: page.value + 1,
  pageSize,
  showTotal: true
}))

const loadList = async (): Promise<void> => {
  const reqId = latest.begin()
  loading.value = true
  loadError.value = ''
  try {
    const res = await listAudits({
      templateCode: filterModel.templateCode.trim() || undefined,
      targetSystemCode: filterModel.targetSystemCode.trim() || undefined,
      success: filterModel.result === 'ALL' ? undefined : filterModel.result === 'SUCCESS',
      page: page.value,
      size: pageSize
    })
    if (!latest.isCurrent(reqId)) return
    items.value = res.items
    total.value = res.total
  } catch (error) {
    if (!latest.isCurrent(reqId)) return
    const base = formatErrorMessage(error, t, t('common.serviceUnavailable'))
    loadError.value =
      error instanceof RequestError && error.traceId
        ? `${base} (${t('common.traceIdLabel')}: ${error.traceId})`
        : base
  } finally {
    if (latest.isCurrent(reqId)) loading.value = false
  }
}

const handleFilterChange = (): void => {
  page.value = 0
  void loadList()
}

const handlePageChange = (current: number): void => {
  page.value = Math.max(0, current - 1)
  void loadList()
}

const openDetail = (record: InvocationAudit): void => {
  selectedAudit.value = record
  detailVisible.value = true
}

const runStatusColor = (status: string): string => {
  const upper = (status || '').toUpperCase()
  if (upper === 'COMPLETED' || upper === 'DONE') return 'green'
  if (upper === 'INTERRUPTED') return 'orange'
  if (upper === 'FAILED' || upper === 'ERROR') return 'red'
  return 'arcoblue'
}

const loadWorkflowRunsList = async (): Promise<void> => {
  runsLoading.value = true
  try {
    workflowRuns.value = await listWorkflowRuns({
      workflowCode: runFilter.workflowCode.trim() || undefined,
      status: runFilter.status === 'ALL' ? undefined : runFilter.status,
      limit: 50
    })
  } finally {
    runsLoading.value = false
  }
}

const onTabChange = (key: string | number): void => {
  if (key === 'workflowRuns' && workflowRuns.value.length === 0) {
    void loadWorkflowRunsList()
  }
}

const openRunDetail = async (runId: number): Promise<void> => {
  runDetailVisible.value = true
  runDetailLoading.value = true
  try {
    selectedRun.value = await getWorkflowRunDetail(runId)
  } finally {
    runDetailLoading.value = false
  }
}

onMounted(loadList)
</script>

<style scoped>
.json-label {
  margin: 14px 0 6px;
  font-size: 13px;
  font-weight: 500;
}

.json-block {
  padding: 10px;
  border-radius: 6px;
  background-color: var(--color-fill-2);
  font-size: 12px;
  white-space: pre-wrap;
  word-break: break-all;
}

.node-run-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 6px;
}
</style>
