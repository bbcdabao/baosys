<template>
  <PageContainer>
    <PageHeader
      :title="t('service.title')"
      :subtitle="t('service.description')"
    >
      <template #actions>
        <a-space>
          <a-button
            :loading="loading"
            @click="loadList"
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

    <PageCard>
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
        :data="items"
        :loading="loading"
        :pagination="pagination"
        :scroll="{ x: 960 }"
        row-key="id"
        @page-change="handlePageChange"
      >
        <template #columns>
          <a-table-column
            :title="t('service.name')"
            :width="220"
          >
            <template #cell="{ record }">
              <div class="service-name">{{ record.name }}</div>
              <div class="service-code-sub">{{ record.serviceCode }}</div>
            </template>
          </a-table-column>

          <a-table-column
            :title="t('service.systemCode')"
            :width="120"
          >
            <template #cell="{ record }">
              <a-tag color="arcoblue">{{ record.systemCode }}</a-tag>
            </template>
          </a-table-column>

          <a-table-column
            :title="t('service.baseUrl')"
            :width="260"
            data-index="baseUrl"
            ellipsis
            tooltip
          />

          <a-table-column
            :title="t('service.defaultAuthMode')"
            :width="190"
          >
            <template #cell="{ record }">
              {{ authModeLabel(record.defaultAuthMode) }}
            </template>
          </a-table-column>

          <a-table-column
            :title="t('service.timeoutMs')"
            :width="120"
          >
            <template #cell="{ record }"> {{ record.timeoutMs }} ms </template>
          </a-table-column>

          <a-table-column
            :title="t('common.status')"
            :width="95"
          >
            <template #cell="{ record }">
              <a-tag :color="record.enabled ? 'green' : 'gray'">
                {{ record.enabled ? t('common.enabled') : t('common.disabled') }}
              </a-tag>
            </template>
          </a-table-column>

          <a-table-column
            v-if="canManage"
            :title="t('common.actions')"
            :width="140"
            fixed="right"
          >
            <template #cell="{ record }">
              <a-space size="mini">
                <a-button
                  size="small"
                  type="text"
                  @click="openEdit(record)"
                >
                  {{ t('common.edit') }}
                </a-button>
                <a-button
                  size="small"
                  type="text"
                  status="danger"
                  @click="confirmDelete(record)"
                >
                  {{ t('common.delete') }}
                </a-button>
              </a-space>
            </template>
          </a-table-column>
        </template>
      </a-table>
    </PageCard>

    <a-modal
      v-model:visible="modalVisible"
      :title="editingId ? t('service.editTitle') : t('service.createTitle')"
      :width="560"
      :ok-loading="submitting"
      :ok-text="t('common.save')"
      :cancel-text="t('common.cancel')"
      @before-ok="handleSubmit"
    >
      <div
        v-if="!editingId"
        class="preset-bar"
      >
        <a-button
          size="mini"
          @click="applyManagerPreset"
        >
          {{ t('service.presetManager') }}
        </a-button>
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

        <a-form-item
          :label="t('service.baseUrl')"
          required
        >
          <a-input
            v-model="form.baseUrl"
            :placeholder="t('service.baseUrlPlaceholder')"
          />
        </a-form-item>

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

        <a-checkbox v-model="form.enabled">
          {{ t('common.enabled') }}
        </a-checkbox>
      </a-form>
    </a-modal>
  </PageContainer>
</template>

<script setup lang="ts">
import { Message, Modal } from '@arco-design/web-vue'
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
import {
  createTargetService,
  deleteTargetService,
  listTargetServices,
  updateTargetService
} from '@/api/targetService'
import { useLatestRequest } from '@/composables/useLatestRequest'
import { useAuthStore } from '@/store/auth'
import type { TargetAuthMode, TargetService } from '@/types/targetService'
import { RequestError } from '@/utils/request'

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

const modalVisible = ref(false)
const submitting = ref(false)
const editingId = ref<number | null>(null)

const form = reactive({
  serviceCode: '',
  name: '',
  systemCode: '',
  baseUrl: '',
  defaultAuthMode: 'USER_JWT_PASSTHROUGH' as TargetAuthMode,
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

const formatActionError = (error: unknown): string => {
  const base = formatErrorMessage(error, t, t('common.serviceUnavailable'))
  if (error instanceof RequestError && error.traceId) {
    return `${base} (${t('common.traceIdLabel')}: ${error.traceId})`
  }
  return base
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

const handleFilterChange = (): void => {
  page.value = 0
  void loadList()
}

const handlePageChange = (current: number): void => {
  page.value = Math.max(0, current - 1)
  void loadList()
}

const applyManagerPreset = (): void => {
  form.serviceCode = 'MGR_GATEWAY'
  form.name = 'BaoSys Manager 网关'
  form.systemCode = 'MGR'
  form.baseUrl = 'http://127.0.0.1:8080'
  form.defaultAuthMode = 'USER_JWT_PASSTHROUGH'
  form.timeoutMs = 10_000
}

const openCreate = (): void => {
  editingId.value = null
  applyManagerPreset()
  form.enabled = true
  modalVisible.value = true
}

const openEdit = (record: TargetService): void => {
  editingId.value = record.id
  form.serviceCode = record.serviceCode
  form.name = record.name
  form.systemCode = record.systemCode
  form.baseUrl = record.baseUrl
  form.defaultAuthMode = record.defaultAuthMode
  form.timeoutMs = record.timeoutMs
  form.enabled = record.enabled
  modalVisible.value = true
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
  if (!form.baseUrl.trim()) {
    Message.warning(t('service.baseUrlRequired'))
    return false
  }

  submitting.value = true
  try {
    if (editingId.value === null) {
      await createTargetService({
        serviceCode: form.serviceCode.trim(),
        name: form.name.trim(),
        systemCode: form.systemCode.trim(),
        baseUrl: form.baseUrl.trim(),
        defaultAuthMode: form.defaultAuthMode,
        timeoutMs: form.timeoutMs,
        enabled: form.enabled
      })
    } else {
      await updateTargetService(editingId.value, {
        name: form.name.trim(),
        systemCode: form.systemCode.trim(),
        baseUrl: form.baseUrl.trim(),
        defaultAuthMode: form.defaultAuthMode,
        timeoutMs: form.timeoutMs,
        enabled: form.enabled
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
        void loadList()
        return true
      } catch (error) {
        if (latest.isAlive()) Message.error(formatActionError(error))
        return false
      }
    }
  })
}

onMounted(loadList)
</script>

<style scoped>
.service-name {
  font-weight: 500;
}

.service-code-sub {
  font-size: 12px;
  color: var(--color-text-3);
}

.preset-bar {
  margin-bottom: 14px;
}
</style>
