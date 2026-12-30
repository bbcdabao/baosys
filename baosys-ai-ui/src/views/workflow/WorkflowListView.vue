<template>
  <PageContainer>
    <PageHeader :description="t('workflow.description')">
      <template #actions>
        <a-space>
          <a-button
            :loading="loading"
            @click="loadList"
          >
            {{ t('common.refresh') }}
          </a-button>
          <a-button
            v-if="canImportPresets"
            :loading="importing"
            @click="handleImportPresets"
          >
            <template #icon><icon-download /></template>
            {{ t('workflow.importPresets') }}
          </a-button>
          <a-button
            v-if="canCreate"
            type="primary"
            @click="openCreateDrawer"
          >
            <template #icon><icon-plus /></template>
            {{ t('workflow.createButton') }}
          </a-button>
        </a-space>
      </template>
    </PageHeader>

    <PageCard :bordered="false">
      <FilterToolbar :model="filterModel">
        <a-form-item hide-label>
          <a-input-search
            v-model="filterModel.keyword"
            :placeholder="t('workflow.searchPlaceholder')"
            allow-clear
            style="width: 320px"
            @search="loadList"
            @clear="loadList"
            @press-enter="loadList"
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
        :data="workflows"
        :loading="loading"
        :pagination="false"
        row-key="id"
      >
        <template #empty>
          <a-empty :description="t('workflow.empty')" />
        </template>
        <template #columns>
          <a-table-column :title="t('workflow.name')">
            <template #cell="{ record }">
              <div class="wf-name-cell">
                <button
                  type="button"
                  class="table-detail-link"
                  @click="openDetails(record)"
                >
                  {{ record.name }}
                </button>
                <div class="wf-code">{{ record.workflowCode }}</div>
              </div>
            </template>
          </a-table-column>

          <a-table-column
            :title="t('workflow.targetSystem')"
            :width="115"
            align="center"
          >
            <template #cell="{ record }">
              <a-tag color="arcoblue">{{ record.targetSystemCode }}</a-tag>
            </template>
          </a-table-column>

          <a-table-column
            :title="t('workflow.publishedVersion')"
            :width="120"
            align="center"
          >
            <template #cell="{ record }">
              <a-tag
                v-if="record.publishedVersion"
                color="cyan"
              >
                v{{ record.publishedVersion }}
              </a-tag>
              <a-tag
                v-else
                color="gray"
              >
                {{ t('workflow.unpublished') }}
              </a-tag>
            </template>
          </a-table-column>

          <a-table-column
            :title="t('common.status')"
            :width="95"
            align="center"
          >
            <template #cell="{ record }">
              <a-tag :color="record.enabled ? 'green' : 'gray'">
                {{ record.enabled ? t('common.enabled') : t('common.disabled') }}
              </a-tag>
            </template>
          </a-table-column>
        </template>
      </a-table>
    </PageCard>

    <DetailsDrawer
      v-model:visible="detailsVisible"
      :title="t('workflow.detailsTitle')"
    >
      <template v-if="selectedWorkflow">
        <a-descriptions
          :column="1"
          layout="vertical"
          size="small"
          bordered
        >
          <a-descriptions-item :label="t('workflow.name')">
            {{ selectedWorkflow.name }}
          </a-descriptions-item>
          <a-descriptions-item :label="t('workflow.code')">
            {{ selectedWorkflow.workflowCode }}
          </a-descriptions-item>
          <a-descriptions-item :label="t('workflow.desc')">
            {{ selectedWorkflow.description || '-' }}
          </a-descriptions-item>
          <a-descriptions-item :label="t('workflow.targetSystem')">
            <a-tag color="arcoblue">{{ selectedWorkflow.targetSystemCode }}</a-tag>
          </a-descriptions-item>
          <a-descriptions-item :label="t('workflow.exposureMode')">
            <a-tag :color="selectedWorkflow.effectiveExposureMode === 'TOOL' ? 'green' : 'purple'">
              {{ selectedWorkflow.effectiveExposureMode }}
            </a-tag>
          </a-descriptions-item>
          <a-descriptions-item :label="t('workflow.publishedVersion')">
            <a-tag
              v-if="selectedWorkflow.publishedVersion"
              color="cyan"
            >
              v{{ selectedWorkflow.publishedVersion }}
            </a-tag>
            <a-tag
              v-else
              color="gray"
            >
              {{ t('workflow.unpublished') }}
            </a-tag>
          </a-descriptions-item>
          <a-descriptions-item :label="t('workflow.nodeCount')">
            {{ selectedWorkflow.nodeCount }}
          </a-descriptions-item>
          <a-descriptions-item :label="t('common.status')">
            <a-tag :color="selectedWorkflow.enabled ? 'green' : 'gray'">
              {{ selectedWorkflow.enabled ? t('common.enabled') : t('common.disabled') }}
            </a-tag>
          </a-descriptions-item>
        </a-descriptions>

        <a-space
          wrap
          class="detail-actions"
        >
          <a-button
            type="primary"
            size="small"
            @click="goEditor(selectedWorkflow.id)"
          >
            {{ t('workflow.openEditor') }}
          </a-button>
          <a-button
            size="small"
            type="text"
            @click="openVersionsFromDetails(selectedWorkflow)"
          >
            {{ t('workflow.versions') }}
          </a-button>
          <a-button
            v-if="canDelete"
            size="small"
            type="text"
            status="danger"
            @click="confirmDelete(selectedWorkflow)"
          >
            {{ t('common.delete') }}
          </a-button>
        </a-space>
      </template>
    </DetailsDrawer>

    <a-drawer
      v-model:visible="createVisible"
      :title="t('workflow.createButton')"
      width="min(560px, 100vw)"
      unmount-on-close
    >
      <a-form
        :model="createForm"
        layout="vertical"
      >
        <a-row :gutter="12">
          <a-col :span="12">
            <a-form-item
              :label="t('workflow.code')"
              required
            >
              <a-input
                v-model="createForm.workflowCode"
                placeholder="wf_order_approval"
              />
            </a-form-item>
          </a-col>
          <a-col :span="12">
            <a-form-item :label="t('workflow.targetSystem')">
              <a-input
                v-model="createForm.targetSystemCode"
                placeholder="AI / MGR"
              />
            </a-form-item>
          </a-col>
        </a-row>

        <a-form-item
          :label="t('workflow.name')"
          required
        >
          <a-input
            v-model="createForm.name"
            :placeholder="t('workflow.namePlaceholder')"
          />
        </a-form-item>

        <a-form-item :label="t('workflow.desc')">
          <a-textarea
            v-model="createForm.description"
            :auto-size="{ minRows: 2, maxRows: 4 }"
          />
        </a-form-item>

        <a-row :gutter="12">
          <a-col :span="12">
            <a-form-item :label="t('workflow.exposureMode')">
              <a-select v-model="createForm.exposureMode">
                <a-option value="AUTO">{{ t('workflow.exposureAuto') }}</a-option>
                <a-option value="TOOL">{{ t('workflow.exposureTool') }}</a-option>
                <a-option value="SUBGRAPH">{{ t('workflow.exposureSubgraph') }}</a-option>
              </a-select>
            </a-form-item>
          </a-col>
          <a-col :span="12">
            <a-form-item :label="t('workflow.requiredPermission')">
              <a-input
                v-model="createForm.requiredPermission"
                :placeholder="t('workflow.requiredPermissionPlaceholder')"
              />
            </a-form-item>
          </a-col>
        </a-row>

        <a-form-item :label="t('workflow.samples')">
          <a-textarea
            v-model="createSamplesText"
            :auto-size="{ minRows: 2, maxRows: 4 }"
            :placeholder="t('workflow.samplesPlaceholder')"
          />
        </a-form-item>
      </a-form>
      <template #footer>
        <a-space>
          <a-button @click="createVisible = false">{{ t('common.cancel') }}</a-button>
          <a-button
            type="primary"
            :loading="creating"
            @click="handleCreate"
          >
            {{ t('common.save') }}
          </a-button>
        </a-space>
      </template>
    </a-drawer>

    <a-drawer
      v-model:visible="versionsVisible"
      :title="t('workflow.versionsTitle', { name: activeWorkflow?.name ?? '' })"
      width="min(560px, 100vw)"
      :footer="false"
      unmount-on-close
    >
      <a-spin
        :loading="versionsLoading"
        style="width: 100%"
      >
        <a-empty
          v-if="!versionsLoading && versions.length === 0"
          :description="t('workflow.unpublished')"
        />
        <a-timeline v-else>
          <a-timeline-item
            v-for="ver in versions"
            :key="ver.id"
            :dot-color="ver.status === 'PUBLISHED' ? '#00b42a' : '#86909c'"
          >
            <div class="version-card">
              <div class="version-card-head">
                <a-space>
                  <strong>v{{ ver.version }}</strong>
                  <a-tag
                    :color="ver.status === 'PUBLISHED' ? 'green' : 'gray'"
                    size="small"
                  >
                    {{ ver.status }}
                  </a-tag>
                  <span class="version-time">{{ formatTime(ver.publishedAt) }}</span>
                </a-space>
                <a-button
                  v-if="canPublish && ver.status !== 'PUBLISHED'"
                  size="mini"
                  type="outline"
                  @click="confirmRollback(ver)"
                >
                  {{ t('workflow.rollback') }}
                </a-button>
              </div>
              <div class="version-summary">{{ ver.changeSummary || '-' }}</div>
              <div class="version-meta">
                {{ t('workflow.nodeCount') }}: {{ ver.dsl?.nodes?.length ?? 0 }}
              </div>
            </div>
          </a-timeline-item>
        </a-timeline>
      </a-spin>
    </a-drawer>
  </PageContainer>
</template>

<script setup lang="ts">
import { Message, Modal } from '@arco-design/web-vue'
import { IconDownload, IconPlus } from '@arco-design/web-vue/es/icon'
import { computed, onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRouter } from 'vue-router'
import {
  DetailsDrawer,
  FilterToolbar,
  PageCard,
  PageContainer,
  PageHeader,
  PageState
} from '@baosys/common-ui/components'
import {
  createWorkflow,
  deleteWorkflow,
  importPresetWorkflows,
  listWorkflowVersions,
  listWorkflows,
  rollbackWorkflow
} from '@/api/workflow'
import { useLatestRequest } from '@/composables/useLatestRequest'
import { useAuthStore } from '@/store/auth'
import type {
  WorkflowExposureMode,
  WorkflowSummaryItem,
  WorkflowVersionItem
} from '@/types/workflow'
import { formatActionError } from '@/utils/error'

const { t } = useI18n()
const router = useRouter()
const authStore = useAuthStore()
const latest = useLatestRequest()
const versionsLatest = useLatestRequest()

const hasPerm = (perm: string) => authStore.currentUser?.permissions.includes(perm) === true
const canCreate = computed(() => hasPerm('AI:workflow:create'))
const canDelete = computed(() => hasPerm('AI:workflow:delete'))
const canPublish = computed(() => hasPerm('AI:workflow:publish'))
const canImportPresets = computed(() => canCreate.value && canPublish.value)

const filterModel = reactive({ keyword: '' })
const loading = ref(false)
const loadError = ref('')
const importing = ref(false)
const workflows = ref<WorkflowSummaryItem[]>([])

const detailsVisible = ref(false)
const selectedWorkflow = ref<WorkflowSummaryItem | null>(null)

const createVisible = ref(false)
const creating = ref(false)
const createSamplesText = ref('')
const createForm = reactive<{
  workflowCode: string
  name: string
  description: string
  targetSystemCode: string
  exposureMode: WorkflowExposureMode
  requiredPermission: string
}>({
  workflowCode: '',
  name: '',
  description: '',
  targetSystemCode: 'AI',
  exposureMode: 'AUTO',
  requiredPermission: ''
})

const versionsVisible = ref(false)
const versionsLoading = ref(false)
const activeWorkflow = ref<WorkflowSummaryItem | null>(null)
const versions = ref<WorkflowVersionItem[]>([])

const loadList = async (): Promise<void> => {
  const reqId = latest.begin()
  loading.value = true
  loadError.value = ''
  try {
    const res = await listWorkflows(filterModel.keyword.trim() || undefined)
    if (!latest.isCurrent(reqId)) return
    workflows.value = res
  } catch (error) {
    if (!latest.isCurrent(reqId)) return
    loadError.value = formatActionError(error, t)
  } finally {
    if (latest.isCurrent(reqId)) loading.value = false
  }
}

const openDetails = (record: WorkflowSummaryItem) => {
  selectedWorkflow.value = record
  detailsVisible.value = true
}

const goEditor = (id: number) => {
  detailsVisible.value = false
  void router.push({ name: 'workflow-editor', params: { id } })
}

const openCreateDrawer = () => {
  createForm.workflowCode = ''
  createForm.name = ''
  createForm.description = ''
  createForm.targetSystemCode = 'AI'
  createForm.exposureMode = 'AUTO'
  createForm.requiredPermission = ''
  createSamplesText.value = ''
  createVisible.value = true
}

const handleCreate = async () => {
  if (!createForm.workflowCode.trim() || !createForm.name.trim()) {
    Message.warning(t('kb.requiredFieldsHint'))
    return
  }
  creating.value = true
  try {
    const samples = createSamplesText.value
      .split('\n')
      .map((s) => s.trim())
      .filter(Boolean)
    const created = await createWorkflow({
      workflowCode: createForm.workflowCode.trim(),
      name: createForm.name.trim(),
      description: createForm.description.trim(),
      targetSystemCode: createForm.targetSystemCode.trim() || 'AI',
      exposureMode: createForm.exposureMode,
      requiredPermission: createForm.requiredPermission.trim() || null,
      sampleUtterances: samples,
      enabled: true
    })
    if (!latest.isAlive()) return
    Message.success(t('common.saveSuccess'))
    createVisible.value = false
    goEditor(created.id)
  } catch (error) {
    if (latest.isAlive()) Message.error(formatActionError(error, t))
  } finally {
    if (latest.isAlive()) creating.value = false
  }
}

const handleImportPresets = async (): Promise<void> => {
  importing.value = true
  try {
    const imported = await importPresetWorkflows()
    if (!latest.isAlive()) return
    if (imported.length > 0) {
      Message.success(t('workflow.importPresetsSuccess', { count: imported.length }))
    } else {
      Message.info(t('workflow.importPresetsNone'))
    }
    await loadList()
  } catch (error) {
    if (latest.isAlive()) Message.error(formatActionError(error, t))
  } finally {
    if (latest.isAlive()) importing.value = false
  }
}

const confirmDelete = (record: WorkflowSummaryItem): void => {
  Modal.confirm({
    title: t('common.confirmDeleteTitle'),
    content: t('workflow.deleteConfirm', { name: record.name }),
    okButtonProps: { status: 'danger' },
    onBeforeOk: async () => {
      try {
        await deleteWorkflow(record.id)
        if (!latest.isAlive()) return false
        Message.success(t('common.deleteSuccess'))
        if (selectedWorkflow.value?.id === record.id) {
          detailsVisible.value = false
          selectedWorkflow.value = null
        }
        void loadList()
        return true
      } catch (error) {
        if (latest.isAlive()) Message.error(formatActionError(error, t))
        return false
      }
    }
  })
}

const openVersionsFromDetails = (record: WorkflowSummaryItem): void => {
  detailsVisible.value = false
  void openVersionsDrawer(record)
}

const openVersionsDrawer = async (record: WorkflowSummaryItem): Promise<void> => {
  const reqId = versionsLatest.begin()
  activeWorkflow.value = record
  versionsVisible.value = true
  versionsLoading.value = true
  try {
    const list = await listWorkflowVersions(record.id)
    if (!versionsLatest.isCurrent(reqId)) return
    versions.value = list
  } catch (error) {
    if (versionsLatest.isCurrent(reqId)) Message.error(formatActionError(error, t))
  } finally {
    if (versionsLatest.isCurrent(reqId)) versionsLoading.value = false
  }
}

const confirmRollback = (ver: WorkflowVersionItem): void => {
  if (!activeWorkflow.value) return
  const targetWorkflow = activeWorkflow.value
  Modal.confirm({
    title: t('workflow.rollback'),
    content: t('workflow.rollbackConfirm', { version: ver.version }),
    okButtonProps: { status: 'warning' },
    onBeforeOk: async () => {
      try {
        const rolled = await rollbackWorkflow(targetWorkflow.id, ver.version)
        if (!latest.isAlive()) return false
        Message.success(t('workflow.rollbackSuccess', { version: rolled.version }))
        versions.value = await listWorkflowVersions(targetWorkflow.id)
        void loadList()
        return true
      } catch (error) {
        if (latest.isAlive()) Message.error(formatActionError(error, t))
        return false
      }
    }
  })
}

const formatTime = (value?: string) => {
  if (!value) return '-'
  return value.replace('T', ' ').slice(0, 19)
}

onMounted(() => {
  void loadList()
})
</script>

<style scoped>
.wf-name-cell {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.wf-code {
  font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace;
  font-size: 12px;
  color: var(--color-text-3);
}

.version-card {
  padding: 10px 12px;
  border-radius: 6px;
  background: var(--color-fill-1);
}

.version-card-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 6px;
}

.version-time {
  font-size: 12px;
  color: var(--color-text-3);
}

.version-summary {
  font-size: 13px;
  color: var(--color-text-1);
}

.version-meta {
  margin-top: 4px;
  font-size: 12px;
  color: var(--color-text-3);
}
</style>
