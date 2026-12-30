<template>
  <PageContainer>
    <PageHeader :description="t('service.description')">
      <template #actions>
        <a-space>
          <a-button
            :loading="loading"
            @click="refreshAll"
          >
            {{ t('common.refresh') }}
          </a-button>
          <a-button
            v-if="canManage"
            type="primary"
            @click="openCreate"
          >
            {{ t('service.createButton') }}
          </a-button>
        </a-space>
      </template>
    </PageHeader>

    <!-- 顶部轻量出站调用统计概览 -->
    <PageCard
      :bordered="false"
      class="stats-card"
    >
      <div class="stats-header">
        <div class="stats-title-group">
          <span class="stats-title">{{ t('service.statsTitle') }}</span>
          <a-radio-group
            v-model="statsDays"
            type="button"
            size="mini"
            @change="handleStatsDaysChange"
          >
            <a-radio :value="1">{{ t('service.statsDays1') }}</a-radio>
            <a-radio :value="7">{{ t('service.statsDays7') }}</a-radio>
            <a-radio :value="30">{{ t('service.statsDays30') }}</a-radio>
          </a-radio-group>
        </div>
        <div
          v-if="stats && stats.totalCalls > 0"
          class="stats-summary"
        >
          <span>
            {{ t('service.statsTotalCalls') }}: <strong>{{ stats.totalCalls }}</strong>
          </span>
          <span>
            {{ t('service.statsSuccessRate') }}: <strong>{{ stats.successRate }}%</strong>
          </span>
          <span>
            {{ t('service.statsAvgLatency') }}: <strong>{{ stats.avgLatencyMs }} ms</strong>
          </span>
        </div>
      </div>

      <div
        v-if="stats && stats.systems.length > 0"
        class="stats-systems"
      >
        <a-tag
          v-for="sys in stats.systems"
          :key="sys.targetSystemCode"
          :color="sys.failedCalls === 0 ? 'arcoblue' : 'orangered'"
          class="stats-system-tag"
          @click="filterBySystem(sys.targetSystemCode)"
        >
          <strong>{{ sys.targetSystemCode }}</strong>
          · {{ sys.totalCalls }} ({{ sys.successRate }}%, {{ sys.avgLatencyMs }}ms)
        </a-tag>
      </div>
      <div
        v-else-if="!statsLoading"
        class="stats-empty"
      >
        {{ t('service.statsEmpty') }}
      </div>
    </PageCard>

    <PageCard :bordered="false">
      <FilterToolbar :model="filterModel">
        <a-form-item hide-label>
          <a-input
            v-model="filterModel.systemCode"
            :placeholder="t('service.systemCodeFilterPlaceholder')"
            allow-clear
            style="width: 220px"
            @clear="handleFilterChange"
            @press-enter="handleFilterChange"
          />
        </a-form-item>
        <a-form-item hide-label>
          <a-input-search
            v-model="filterModel.keyword"
            :placeholder="t('service.searchPlaceholder')"
            allow-clear
            style="width: 280px"
            @search="handleFilterChange"
            @clear="handleFilterChange"
            @press-enter="handleFilterChange"
          />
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
        table-layout-fixed
        :data="items"
        :loading="loading"
        :pagination="pagination"
        row-key="id"
        @page-change="handlePageChange"
      >
        <template #columns>
          <a-table-column
            :title="t('service.name')"
            :width="280"
          >
            <template #cell="{ record }">
              <button
                type="button"
                class="table-detail-link"
                @click="openDetails(record)"
              >
                {{ record.name }}
              </button>
              <div class="service-code-sub">{{ record.serviceCode }}</div>
            </template>
          </a-table-column>

          <a-table-column
            :title="t('service.systemCode')"
            :width="110"
          >
            <template #cell="{ record }">
              <a-tag color="arcoblue">{{ record.systemCode }}</a-tag>
            </template>
          </a-table-column>

          <a-table-column :title="t('service.endpointColumn')">
            <template #cell="{ record }">
              <div class="endpoint-cell">
                <a-tag
                  size="small"
                  :color="record.routeMode === 'SERVICE_DISCOVERY' ? 'purple' : 'cyan'"
                >
                  {{
                    record.routeMode === 'SERVICE_DISCOVERY'
                      ? t('service.routeServiceDiscovery')
                      : t('service.routeStaticUrl')
                  }}
                </a-tag>
                <a-tooltip :content="record.displayEndpoint || record.baseUrl || ''">
                  <span class="endpoint-text">{{ record.displayEndpoint || record.baseUrl }}</span>
                </a-tooltip>
              </div>
            </template>
          </a-table-column>

          <a-table-column
            :title="t('common.status')"
            :width="95"
          >
            <template #cell="{ record }">
              <a-switch
                v-if="canManage"
                :model-value="record.enabled"
                :loading="togglingId === record.id"
                size="small"
                @change="(val) => handleToggleEnabled(record, Boolean(val))"
              />
              <a-tag
                v-else
                :color="record.enabled ? 'green' : 'gray'"
              >
                {{ record.enabled ? t('common.enabled') : t('common.disabled') }}
              </a-tag>
            </template>
          </a-table-column>
        </template>
      </a-table>
    </PageCard>

    <DetailsDrawer
      v-model:visible="detailsVisible"
      :title="t('service.detailsTitle')"
    >
      <template v-if="selectedService">
        <a-descriptions
          :column="1"
          layout="vertical"
          size="small"
          bordered
        >
          <a-descriptions-item :label="t('service.name')">
            {{ selectedService.name }}
          </a-descriptions-item>
          <a-descriptions-item :label="t('service.serviceCode')">
            {{ selectedService.serviceCode }}
          </a-descriptions-item>
          <a-descriptions-item :label="t('service.systemCode')">
            <a-tag color="arcoblue">{{ selectedService.systemCode }}</a-tag>
          </a-descriptions-item>
          <a-descriptions-item :label="t('service.routeMode')">
            <a-tag :color="selectedService.routeMode === 'SERVICE_DISCOVERY' ? 'purple' : 'cyan'">
              {{
                selectedService.routeMode === 'SERVICE_DISCOVERY'
                  ? t('service.routeServiceDiscovery')
                  : t('service.routeStaticUrl')
              }}
            </a-tag>
          </a-descriptions-item>
          <a-descriptions-item :label="t('service.endpointColumn')">
            {{ selectedService.displayEndpoint || selectedService.baseUrl }}
          </a-descriptions-item>
          <a-descriptions-item :label="t('service.defaultAuthMode')">
            <div>{{ authModeLabel(selectedService.defaultAuthMode) }}</div>
            <div
              v-if="selectedService.hasStaticHeaders"
              class="saved-mask-list"
            >
              <div
                v-for="(val, key) in selectedService.staticHeadersMask"
                :key="key"
                class="saved-mask-item"
              >
                <code>{{ key }}: {{ val }}</code>
              </div>
            </div>
          </a-descriptions-item>
          <a-descriptions-item :label="t('service.responseProtocol')">
            {{ protocolLabel(selectedService.responseProtocol) }}
            <span v-if="selectedService.successCodes"> ({{ selectedService.successCodes }}) </span>
          </a-descriptions-item>
          <a-descriptions-item
            v-if="selectedService.allowedPathPrefixes?.length"
            :label="t('service.allowedPathPrefixes')"
          >
            <a-space wrap>
              <a-tag
                v-for="prefix in selectedService.allowedPathPrefixes"
                :key="prefix"
                size="small"
              >
                {{ prefix }}
              </a-tag>
            </a-space>
          </a-descriptions-item>
          <a-descriptions-item
            v-if="selectedService.healthCheckPath"
            :label="t('service.healthCheckPath')"
          >
            {{ selectedService.healthCheckPath }}
          </a-descriptions-item>
          <a-descriptions-item :label="t('service.timeoutMs')">
            {{ selectedService.timeoutMs }} ms
          </a-descriptions-item>
          <a-descriptions-item
            v-if="selectedService.description"
            :label="t('service.remark')"
          >
            {{ selectedService.description }}
          </a-descriptions-item>
          <a-descriptions-item :label="t('common.status')">
            <a-tag :color="selectedService.enabled ? 'green' : 'gray'">
              {{ selectedService.enabled ? t('common.enabled') : t('common.disabled') }}
            </a-tag>
          </a-descriptions-item>
        </a-descriptions>

        <a-space
          v-if="canManage"
          wrap
          class="detail-actions"
        >
          <a-button
            size="small"
            type="text"
            :loading="testingId === selectedService.id"
            @click="handleTestConnectivity(selectedService)"
          >
            {{ t('service.testButton') }}
          </a-button>
          <a-button
            size="small"
            type="text"
            @click="openEditFromDetails(selectedService)"
          >
            {{ t('common.edit') }}
          </a-button>
          <a-button
            size="small"
            type="text"
            status="danger"
            @click="confirmDelete(selectedService)"
          >
            {{ t('common.delete') }}
          </a-button>
        </a-space>
      </template>
    </DetailsDrawer>

    <a-drawer
      v-model:visible="modalVisible"
      :title="editingId ? t('service.editTitle') : t('service.createTitle')"
      width="min(600px, 100vw)"
      unmount-on-close
    >
      <div
        v-if="!editingId"
        class="preset-bar"
      >
        <a-space wrap>
          <a-button
            size="mini"
            @click="applyManagerStaticPreset"
          >
            {{ t('service.presetManager') }}
          </a-button>
          <a-button
            size="mini"
            @click="applyManagerDiscoveryPreset"
          >
            {{ t('service.presetManagerDiscovery') }}
          </a-button>
          <a-button
            size="mini"
            @click="applyExternalApiPreset"
          >
            {{ t('service.presetExternalApi') }}
          </a-button>
        </a-space>
      </div>

      <a-form
        :model="form"
        layout="vertical"
      >
        <a-row :gutter="16">
          <a-col :span="12">
            <a-form-item
              :label="t('service.serviceCode')"
              required
            >
              <a-input
                v-model="form.serviceCode"
                :disabled="editingId !== null"
                :placeholder="t('service.serviceCodePlaceholder')"
              />
            </a-form-item>
          </a-col>
          <a-col :span="12">
            <a-form-item
              :label="t('service.systemCode')"
              required
            >
              <a-input
                v-model="form.systemCode"
                :placeholder="t('service.systemCodePlaceholder')"
              />
            </a-form-item>
          </a-col>
        </a-row>

        <a-form-item
          :label="t('service.name')"
          required
        >
          <a-input
            v-model="form.name"
            :placeholder="t('service.namePlaceholder')"
          />
        </a-form-item>

        <a-form-item :label="t('service.routeMode')">
          <a-radio-group
            v-model="form.routeMode"
            type="button"
            @change="handleRouteModeChange"
          >
            <a-radio value="STATIC_URL">{{ t('service.routeStaticUrl') }}</a-radio>
            <a-radio value="SERVICE_DISCOVERY">{{ t('service.routeServiceDiscovery') }}</a-radio>
          </a-radio-group>
        </a-form-item>

        <a-form-item
          v-if="form.routeMode === 'STATIC_URL'"
          :label="t('service.baseUrl')"
          required
        >
          <a-input
            v-model="form.baseUrl"
            :placeholder="t('service.baseUrlPlaceholder')"
          />
        </a-form-item>

        <template v-else>
          <a-alert
            v-if="discoveredLoaded && !discoveryAvailable"
            type="info"
            class="discovery-alert"
          >
            {{ t('service.discoveryUnavailableHint') }}
          </a-alert>

          <a-row :gutter="16">
            <a-col :span="14">
              <a-form-item
                :label="t('service.discoveryServiceId')"
                required
              >
                <a-select
                  v-model="form.discoveryServiceId"
                  :placeholder="t('service.discoveryServiceIdPlaceholder')"
                  allow-create
                  allow-search
                  @change="handleDiscoveredSelected"
                >
                  <a-option
                    v-for="svc in discoveredServices"
                    :key="svc.serviceId"
                    :value="svc.serviceId"
                  >
                    {{ svc.serviceId }}
                    ({{ t('service.discoveryInstancesBadge', { count: svc.instanceCount }) }})
                  </a-option>
                </a-select>
              </a-form-item>
            </a-col>
            <a-col :span="10">
              <a-form-item :label="t('service.discoveryScheme')">
                <a-select v-model="form.discoveryScheme">
                  <a-option value="http">http</a-option>
                  <a-option value="https">https</a-option>
                </a-select>
              </a-form-item>
            </a-col>
          </a-row>

          <a-form-item :label="t('service.contextPath')">
            <a-input
              v-model="form.contextPath"
              :placeholder="t('service.contextPathPlaceholder')"
            />
          </a-form-item>
        </template>

        <a-row :gutter="16">
          <a-col :span="14">
            <a-form-item :label="t('service.defaultAuthMode')">
              <a-select v-model="form.defaultAuthMode">
                <a-option value="USER_JWT_PASSTHROUGH">
                  {{ t('service.authPassthrough') }}
                </a-option>
                <a-option value="STATIC_HEADER">
                  {{ t('service.authStaticHeader') }}
                </a-option>
                <a-option value="NONE">
                  {{ t('service.authNone') }}
                </a-option>
              </a-select>
            </a-form-item>
          </a-col>
          <a-col :span="10">
            <a-form-item :label="t('service.timeoutMs')">
              <a-input-number
                v-model="form.timeoutMs"
                :min="1000"
                :max="120000"
                :step="1000"
              />
            </a-form-item>
          </a-col>
        </a-row>

        <!-- 服务级加密静态头区域：仅在 STATIC_HEADER 模式下展开 -->
        <div
          v-if="form.defaultAuthMode === 'STATIC_HEADER'"
          class="static-headers-box"
        >
          <div class="static-headers-title">
            <span>{{ t('service.staticHeaders') }}</span>
            <a-button
              size="mini"
              type="outline"
              @click="addHeaderRow"
            >
              {{ t('service.addHeaderRow') }}
            </a-button>
          </div>
          <div class="field-hint">{{ t('service.staticHeadersHint') }}</div>

          <div
            v-if="editingId !== null && existingStaticHeadersMaskKeys.length > 0"
            class="saved-mask-box"
          >
            <div class="saved-mask-label">{{ t('service.staticHeadersConfiguredMask') }}</div>
            <div
              v-for="key in existingStaticHeadersMaskKeys"
              :key="key"
              class="saved-mask-item"
            >
              <code>{{ key }}: {{ existingStaticHeadersMask[key] }}</code>
            </div>
            <a-checkbox
              v-model="form.clearStaticHeaders"
              style="margin-top: 6px"
            >
              {{ t('service.clearStaticHeaders') }}
            </a-checkbox>
          </div>

          <div
            v-for="(row, idx) in form.staticHeaderRows"
            :key="idx"
            class="header-row"
          >
            <a-input
              v-model="row.key"
              :placeholder="t('service.headerKeyPlaceholder')"
              style="width: 42%"
            />
            <a-input-password
              v-model="row.value"
              :placeholder="t('service.headerValuePlaceholder')"
              style="width: 50%"
            />
            <a-button
              size="small"
              type="text"
              status="danger"
              @click="removeHeaderRow(idx)"
            >
              ×
            </a-button>
          </div>
        </div>

        <!-- 高级治理折叠面板 -->
        <a-collapse
          v-model:active-key="advancedOpenKeys"
          :bordered="false"
          class="advanced-collapse"
        >
          <a-collapse-item
            key="advanced"
            :header="t('service.advancedTitle')"
          >
            <a-row :gutter="16">
              <a-col :span="12">
                <a-form-item :label="t('service.responseProtocol')">
                  <a-select v-model="form.responseProtocol">
                    <a-option value="BAOSYS_STANDARD">
                      {{ t('service.protocolBaosys') }}
                    </a-option>
                    <a-option value="HTTP_STATUS_ONLY">
                      {{ t('service.protocolHttpOnly') }}
                    </a-option>
                    <a-option value="CUSTOM_SUCCESS_CODE">
                      {{ t('service.protocolCustomCode') }}
                    </a-option>
                  </a-select>
                </a-form-item>
              </a-col>
              <a-col :span="12">
                <a-form-item
                  v-if="form.responseProtocol === 'CUSTOM_SUCCESS_CODE'"
                  :label="t('service.successCodes')"
                  required
                >
                  <a-input
                    v-model="form.successCodes"
                    :placeholder="t('service.successCodesPlaceholder')"
                  />
                </a-form-item>
                <a-form-item
                  v-else
                  :label="t('service.healthCheckPath')"
                >
                  <a-input
                    v-model="form.healthCheckPath"
                    :placeholder="t('service.healthCheckPathPlaceholder')"
                  />
                </a-form-item>
              </a-col>
            </a-row>

            <a-form-item
              v-if="form.responseProtocol === 'CUSTOM_SUCCESS_CODE'"
              :label="t('service.healthCheckPath')"
            >
              <a-input
                v-model="form.healthCheckPath"
                :placeholder="t('service.healthCheckPathPlaceholder')"
              />
            </a-form-item>

            <a-form-item :label="t('service.allowedPathPrefixes')">
              <a-input-tag
                v-model="form.allowedPathPrefixes"
                :placeholder="t('service.allowedPathPrefixesPlaceholder')"
                allow-clear
              />
            </a-form-item>

            <a-form-item :label="t('service.remark')">
              <a-input
                v-model="form.description"
                :placeholder="t('service.remarkPlaceholder')"
              />
            </a-form-item>
          </a-collapse-item>
        </a-collapse>

        <a-checkbox v-model="form.enabled">
          {{ t('common.enabled') }}
        </a-checkbox>
      </a-form>
      <template #footer>
        <a-space>
          <a-button @click="modalVisible = false">{{ t('common.cancel') }}</a-button>
          <a-button
            type="primary"
            :loading="submitting"
            @click="submitDrawer"
          >
            {{ t('common.save') }}
          </a-button>
        </a-space>
      </template>
    </a-drawer>
  </PageContainer>
</template>

<script setup lang="ts">
import { Message, Modal } from '@arco-design/web-vue'
import { computed, h, nextTick, onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import {
  DetailsDrawer,
  FilterToolbar,
  PageCard,
  PageContainer,
  PageHeader,
  PageState
} from '@baosys/common-ui/components'
import { getAuditStats } from '@/api/audit'
import {
  createTargetService,
  deleteTargetService,
  listDiscoveredServices,
  listTargetServices,
  setTargetServiceEnabled,
  testTargetService,
  updateTargetService
} from '@/api/targetService'
import { useLatestRequest } from '@/composables/useLatestRequest'
import { useAuthStore } from '@/store/auth'
import type {
  DiscoveredServiceItem,
  InvocationAuditStats,
  TargetAuthMode,
  TargetResponseProtocol,
  TargetRouteMode,
  TargetService
} from '@/types/targetService'
import { formatActionError as formatErrorWithTrace } from '@/utils/error'

interface HeaderRow {
  key: string
  value: string
}

const { t } = useI18n()
const auth = useAuthStore()
const latest = useLatestRequest()

const canManage = computed(
  () => auth.currentUser?.permissions.includes('AI:service:manage') === true
)

const filterModel = reactive({
  systemCode: '',
  keyword: ''
})
const loading = ref(false)
const loadError = ref('')
const items = ref<TargetService[]>([])
const total = ref(0)
const page = ref(0)
const pageSize = 20

const statsDays = ref(7)
const statsLoading = ref(false)
const stats = ref<InvocationAuditStats | null>(null)

const discoveredLoaded = ref(false)
const discoveryAvailable = ref(false)
const discoveredServices = ref<DiscoveredServiceItem[]>([])

const modalVisible = ref(false)
const submitting = ref(false)
const editingId = ref<number | null>(null)
const detailsVisible = ref(false)
const selectedService = ref<TargetService | null>(null)
const togglingId = ref<number | null>(null)

const openDetails = (record: TargetService): void => {
  selectedService.value = record
  detailsVisible.value = true
}

const openEditFromDetails = (record: TargetService): void => {
  openEdit(record)
  void nextTick(() => {
    detailsVisible.value = false
  })
}

const submitDrawer = async (): Promise<void> => {
  const ok = await handleSubmit()
  if (ok) modalVisible.value = false
}
const testingId = ref<number | null>(null)
const advancedOpenKeys = ref<string[]>([])
const existingStaticHeadersMask = ref<Record<string, string>>({})

const existingStaticHeadersMaskKeys = computed(() =>
  Object.keys(existingStaticHeadersMask.value || {})
)

const form = reactive({
  serviceCode: '',
  name: '',
  systemCode: '',
  routeMode: 'STATIC_URL' as TargetRouteMode,
  baseUrl: '',
  discoveryServiceId: '',
  discoveryScheme: 'http',
  contextPath: '',
  defaultAuthMode: 'USER_JWT_PASSTHROUGH' as TargetAuthMode,
  staticHeaderRows: [] as HeaderRow[],
  clearStaticHeaders: false,
  responseProtocol: 'BAOSYS_STANDARD' as TargetResponseProtocol,
  successCodes: '0,200,OK',
  allowedPathPrefixes: [] as string[],
  healthCheckPath: '',
  description: '',
  timeoutMs: 10_000,
  enabled: true
})

const pagination = computed(() => ({
  total: total.value,
  current: page.value + 1,
  pageSize,
  showTotal: true
}))

const authModeLabel = (mode: TargetAuthMode): string => {
  switch (mode) {
    case 'USER_JWT_PASSTHROUGH':
      return t('service.authPassthrough')
    case 'STATIC_HEADER':
      return t('service.authStaticHeader')
    default:
      return t('service.authNone')
  }
}

const protocolLabel = (protocol: TargetResponseProtocol): string => {
  switch (protocol) {
    case 'HTTP_STATUS_ONLY':
      return t('service.protocolHttpOnly')
    case 'CUSTOM_SUCCESS_CODE':
      return t('service.protocolCustomCode')
    default:
      return t('service.protocolBaosys')
  }
}

const formatActionError = (error: unknown): string => formatErrorWithTrace(error, t)

const loadStats = async (): Promise<void> => {
  statsLoading.value = true
  try {
    const res = await getAuditStats(statsDays.value)
    if (latest.isAlive()) stats.value = res
  } catch {
    if (latest.isAlive()) stats.value = null
  } finally {
    if (latest.isAlive()) statsLoading.value = false
  }
}

const loadDiscovered = async (): Promise<void> => {
  try {
    const res = await listDiscoveredServices()
    if (!latest.isAlive()) return
    discoveryAvailable.value = res.discoveryAvailable
    discoveredServices.value = res.services || []
    discoveredLoaded.value = true
  } catch {
    if (!latest.isAlive()) return
    discoveryAvailable.value = false
    discoveredServices.value = []
    discoveredLoaded.value = true
  }
}

const loadList = async (): Promise<void> => {
  const reqId = latest.begin()
  loading.value = true
  loadError.value = ''
  try {
    const result = await listTargetServices({
      systemCode: filterModel.systemCode.trim() || undefined,
      keyword: filterModel.keyword.trim() || undefined,
      page: page.value,
      size: pageSize
    })
    if (!latest.isCurrent(reqId)) return
    items.value = result.items
    total.value = result.total
  } catch (error) {
    if (!latest.isCurrent(reqId)) return
    loadError.value = formatActionError(error)
  } finally {
    if (latest.isCurrent(reqId)) loading.value = false
  }
}

const refreshAll = (): void => {
  void loadList()
  void loadStats()
}

const handleStatsDaysChange = (): void => {
  void loadStats()
}

const filterBySystem = (code: string): void => {
  filterModel.systemCode = filterModel.systemCode === code ? '' : code
  handleFilterChange()
}

const handleFilterChange = (): void => {
  page.value = 0
  void loadList()
}

const handlePageChange = (current: number): void => {
  page.value = Math.max(0, current - 1)
  void loadList()
}

const resetAdvancedFields = (): void => {
  form.staticHeaderRows = []
  form.clearStaticHeaders = false
  existingStaticHeadersMask.value = {}
  form.responseProtocol = 'BAOSYS_STANDARD'
  form.successCodes = '0,200,OK'
  form.allowedPathPrefixes = []
  form.healthCheckPath = ''
  form.description = ''
  advancedOpenKeys.value = []
}

const applyManagerStaticPreset = (): void => {
  resetAdvancedFields()
  form.serviceCode = 'MGR_GATEWAY'
  form.name = 'BaoSys Manager 网关'
  form.systemCode = 'MGR'
  form.routeMode = 'STATIC_URL'
  form.baseUrl = 'http://127.0.0.1:8080'
  form.discoveryServiceId = ''
  form.discoveryScheme = 'http'
  form.contextPath = ''
  form.defaultAuthMode = 'USER_JWT_PASSTHROUGH'
  form.timeoutMs = 10_000
}

const applyManagerDiscoveryPreset = (): void => {
  resetAdvancedFields()
  form.serviceCode = 'MGR_SERVICE'
  form.name = 'BaoSys Manager 微服务'
  form.systemCode = 'MGR'
  form.routeMode = 'SERVICE_DISCOVERY'
  form.baseUrl = ''
  form.discoveryServiceId = 'baosys-manager'
  form.discoveryScheme = 'http'
  form.contextPath = '/baosys-manager'
  form.defaultAuthMode = 'USER_JWT_PASSTHROUGH'
  form.healthCheckPath = '/actuator/health'
  form.timeoutMs = 10_000
  void loadDiscovered()
}

const applyExternalApiPreset = (): void => {
  resetAdvancedFields()
  form.serviceCode = 'EXT_API'
  form.name = '外部业务 REST API'
  form.systemCode = 'EXT'
  form.routeMode = 'STATIC_URL'
  form.baseUrl = 'https://api.example.com'
  form.discoveryServiceId = ''
  form.discoveryScheme = 'https'
  form.contextPath = ''
  form.defaultAuthMode = 'STATIC_HEADER'
  form.staticHeaderRows = [{ key: 'Authorization', value: '' }]
  form.responseProtocol = 'HTTP_STATUS_ONLY'
  form.timeoutMs = 15_000
  advancedOpenKeys.value = ['advanced']
}

const handleRouteModeChange = (): void => {
  if (form.routeMode === 'SERVICE_DISCOVERY' && !discoveredLoaded.value) {
    void loadDiscovered()
  }
}

const handleDiscoveredSelected = (val: unknown): void => {
  const id = String(val || '').trim()
  const matched = discoveredServices.value.find((s) => s.serviceId === id)
  if (!matched) return
  if (matched.suggestedSystemCode && !form.systemCode.trim()) {
    form.systemCode = matched.suggestedSystemCode
  }
  if (matched.suggestedContextPath && !form.contextPath.trim()) {
    form.contextPath = matched.suggestedContextPath
  }
  if (matched.suggestedScheme) {
    form.discoveryScheme = matched.suggestedScheme
  }
}

const addHeaderRow = (): void => {
  form.staticHeaderRows.push({ key: '', value: '' })
}

const removeHeaderRow = (idx: number): void => {
  form.staticHeaderRows.splice(idx, 1)
}

const openCreate = (): void => {
  editingId.value = null
  applyManagerStaticPreset()
  form.enabled = true
  modalVisible.value = true
}

const openEdit = (record: TargetService): void => {
  editingId.value = record.id
  form.serviceCode = record.serviceCode
  form.name = record.name
  form.systemCode = record.systemCode
  form.routeMode = record.routeMode || 'STATIC_URL'
  form.baseUrl = record.baseUrl || ''
  form.discoveryServiceId = record.discoveryServiceId || ''
  form.discoveryScheme = record.discoveryScheme || 'http'
  form.contextPath = record.contextPath || ''
  form.defaultAuthMode = record.defaultAuthMode
  form.staticHeaderRows = []
  form.clearStaticHeaders = false
  existingStaticHeadersMask.value = record.staticHeadersMask || {}
  form.responseProtocol = record.responseProtocol || 'BAOSYS_STANDARD'
  form.successCodes = record.successCodes || '0,200,OK'
  form.allowedPathPrefixes = [...(record.allowedPathPrefixes || [])]
  form.healthCheckPath = record.healthCheckPath || ''
  form.description = record.description || ''
  form.timeoutMs = record.timeoutMs
  form.enabled = record.enabled

  const hasAdvanced =
    form.responseProtocol !== 'BAOSYS_STANDARD' ||
    form.allowedPathPrefixes.length > 0 ||
    Boolean(form.healthCheckPath) ||
    Boolean(form.description)
  advancedOpenKeys.value = hasAdvanced ? ['advanced'] : []

  if (form.routeMode === 'SERVICE_DISCOVERY' && !discoveredLoaded.value) {
    void loadDiscovered()
  }
  modalVisible.value = true
}

const collectStaticHeaders = (): Record<string, string> | undefined => {
  if (form.defaultAuthMode !== 'STATIC_HEADER') {
    return undefined
  }
  const result: Record<string, string> = {}
  for (const row of form.staticHeaderRows) {
    const k = row.key.trim()
    const v = row.value.trim()
    if (k && v) {
      result[k] = v
    }
  }
  return Object.keys(result).length > 0 ? result : undefined
}

const handleSubmit = async (): Promise<boolean> => {
  if (!form.serviceCode.trim()) {
    Message.warning(t('service.codeRequired'))
    return false
  }
  if (!form.name.trim()) {
    Message.warning(t('service.nameRequired'))
    return false
  }
  if (!form.systemCode.trim()) {
    Message.warning(t('service.systemCodeRequired'))
    return false
  }
  if (form.routeMode === 'STATIC_URL' && !form.baseUrl.trim()) {
    Message.warning(t('service.baseUrlRequired'))
    return false
  }
  if (form.routeMode === 'SERVICE_DISCOVERY' && !form.discoveryServiceId.trim()) {
    Message.warning(t('service.discoveryServiceIdRequired'))
    return false
  }
  if (form.responseProtocol === 'CUSTOM_SUCCESS_CODE' && !form.successCodes.trim()) {
    Message.warning(t('service.successCodesRequired'))
    return false
  }

  const staticHeaders = collectStaticHeaders()
  const commonPayload = {
    name: form.name.trim(),
    systemCode: form.systemCode.trim(),
    routeMode: form.routeMode,
    baseUrl: form.routeMode === 'STATIC_URL' ? form.baseUrl.trim() : null,
    discoveryServiceId:
      form.routeMode === 'SERVICE_DISCOVERY' ? form.discoveryServiceId.trim() : null,
    discoveryScheme: form.routeMode === 'SERVICE_DISCOVERY' ? form.discoveryScheme : 'http',
    contextPath:
      form.routeMode === 'SERVICE_DISCOVERY' && form.contextPath.trim()
        ? form.contextPath.trim()
        : null,
    defaultAuthMode: form.defaultAuthMode,
    staticHeaders,
    responseProtocol: form.responseProtocol,
    successCodes: form.responseProtocol === 'CUSTOM_SUCCESS_CODE' ? form.successCodes.trim() : null,
    allowedPathPrefixes: form.allowedPathPrefixes,
    healthCheckPath: form.healthCheckPath.trim() || null,
    description: form.description.trim() || null,
    timeoutMs: form.timeoutMs,
    enabled: form.enabled
  }

  submitting.value = true
  try {
    if (editingId.value === null) {
      await createTargetService({
        serviceCode: form.serviceCode.trim(),
        ...commonPayload
      })
    } else {
      await updateTargetService(editingId.value, {
        ...commonPayload,
        clearStaticHeaders: form.clearStaticHeaders
      })
    }
    if (!latest.isAlive()) return false
    Message.success(t('common.saveSuccess'))
    void loadList()
    return true
  } catch (error) {
    if (latest.isAlive()) Message.error(formatActionError(error))
    return false
  } finally {
    if (latest.isAlive()) submitting.value = false
  }
}

const doSetEnabled = async (record: TargetService, enabled: boolean): Promise<void> => {
  togglingId.value = record.id
  try {
    const updated = await setTargetServiceEnabled(record.id, enabled)
    if (!latest.isAlive()) return
    const idx = items.value.findIndex((item) => item.id === record.id)
    if (idx >= 0) items.value[idx] = updated
    if (selectedService.value?.id === updated.id) selectedService.value = updated
    Message.success(enabled ? t('service.toggleEnableSuccess') : t('service.toggleDisableSuccess'))
  } catch (error) {
    if (latest.isAlive()) Message.error(formatActionError(error))
  } finally {
    if (latest.isAlive()) togglingId.value = null
  }
}

const handleToggleEnabled = (record: TargetService, nextEnabled: boolean): void => {
  if (!nextEnabled) {
    Modal.confirm({
      title: t('common.status'),
      content: t('service.toggleDisableConfirm', { name: record.name }),
      okButtonProps: { status: 'warning' },
      onOk: () => doSetEnabled(record, false)
    })
    return
  }
  void doSetEnabled(record, true)
}

const handleTestConnectivity = async (record: TargetService): Promise<void> => {
  testingId.value = record.id
  try {
    const res = await testTargetService(record.id)
    if (!latest.isAlive()) return
    const lines = [
      h('p', `${t('service.testTarget')}: ${res.resolvedTarget}`),
      ...(res.discoveredInstanceCount !== null
        ? [h('p', `${t('service.testInstances')}: ${res.discoveredInstanceCount}`)]
        : []),
      ...(res.httpStatus !== null
        ? [h('p', `${t('service.testHttpStatus')}: ${res.httpStatus}`)]
        : []),
      h('p', `${t('service.testLatency')}: ${res.latencyMs} ms`),
      h('p', `${t('service.testMessage')}: ${res.message}`)
    ]
    if (res.reachable) {
      Modal.success({
        title: t('service.testSuccessTitle'),
        content: () => h('div', lines)
      })
    } else {
      Modal.error({
        title: t('service.testFailedTitle'),
        content: () => h('div', lines)
      })
    }
  } catch (error) {
    if (latest.isAlive()) Message.error(formatActionError(error))
  } finally {
    if (latest.isAlive()) testingId.value = null
  }
}

const confirmDelete = (record: TargetService): void => {
  Modal.confirm({
    title: t('common.confirmDeleteTitle'),
    content: t('service.deleteConfirm', { name: record.name }),
    okButtonProps: { status: 'danger' },
    onBeforeOk: async () => {
      try {
        await deleteTargetService(record.id)
        if (!latest.isAlive()) return false
        Message.success(t('common.deleteSuccess'))
        if (selectedService.value?.id === record.id) {
          detailsVisible.value = false
          selectedService.value = null
        }
        void loadList()
        return true
      } catch (error) {
        if (latest.isAlive()) Message.error(formatActionError(error))
        return false
      }
    }
  })
}

onMounted(() => {
  void loadList()
  void loadStats()
})
</script>

<style scoped>
.stats-card {
  margin-bottom: 16px;
}

.stats-header {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.stats-title-group {
  display: flex;
  align-items: center;
  gap: 12px;
}

.stats-title {
  font-weight: 600;
  font-size: 14px;
}

.stats-summary {
  display: flex;
  gap: 16px;
  font-size: 13px;
  color: var(--color-text-2);
}

.stats-systems {
  margin-top: 10px;
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.stats-system-tag {
  cursor: pointer;
}

.stats-empty {
  margin-top: 8px;
  font-size: 12px;
  color: var(--color-text-3);
}

.saved-mask-list {
  margin-top: 6px;
}

.service-code-sub {
  font-size: 12px;
  color: var(--color-text-3);
}

.endpoint-cell {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}

.endpoint-text {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.preset-bar {
  margin-bottom: 14px;
}

.discovery-alert {
  margin-bottom: 12px;
}

.static-headers-box {
  margin-bottom: 14px;
  padding: 12px;
  border-radius: 6px;
  background: var(--color-fill-1);
  border: 1px solid var(--color-border-2);
}

.static-headers-title {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-weight: 500;
  margin-bottom: 4px;
}

.field-hint {
  font-size: 12px;
  color: var(--color-text-3);
  margin-bottom: 8px;
}

.saved-mask-box {
  margin-bottom: 10px;
  padding: 8px 10px;
  border-radius: 4px;
  background: var(--color-bg-2);
  border: 1px dashed var(--color-border-3);
  font-size: 12px;
}

.saved-mask-label {
  color: var(--color-text-2);
  margin-bottom: 4px;
}

.saved-mask-item {
  font-family: monospace;
  color: var(--color-text-1);
}

.header-row {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 8px;
}

.advanced-collapse {
  margin-bottom: 12px;
}
</style>
