<template>
  <PageContainer>
    <PageHeader
      :title="t('audit.title')"
      :subtitle="t('audit.description')"
    >
      <template #actions>
        <a-button
          :loading="loading"
          @click="loadList"
        >
          {{ t('common.refresh') }}
        </a-button>
      </template>
    </PageHeader>

    <PageCard>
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
    </PageCard>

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
import { useLatestRequest } from '@/composables/useLatestRequest'
import type { InvocationAudit } from '@/types/template'
import { RequestError } from '@/utils/request'

const { t } = useI18n()
const latest = useLatestRequest()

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
</style>
