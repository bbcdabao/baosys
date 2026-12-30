<template>
  <PageContainer>
    <PageHeader :description="t('template.description')">
      <template #actions>
        <a-space>
          <a-button
            :loading="loading"
            @click="loadList"
          >
            {{ t('common.refresh') }}
          </a-button>
          <a-button
            v-if="canCreate"
            :loading="importing"
            @click="handleImportManagerPresets"
          >
            {{ t('template.importPresetsButton') }}
          </a-button>
          <a-button
            v-if="canCreate"
            type="primary"
            @click="openCreate"
          >
            {{ t('template.createButton') }}
          </a-button>
        </a-space>
      </template>
    </PageHeader>

    <PageCard :bordered="false">
      <FilterToolbar :model="filterModel">
        <a-form-item hide-label>
          <a-input
            v-model="filterModel.targetSystemCode"
            :placeholder="t('template.systemFilterPlaceholder')"
            allow-clear
            style="width: 180px"
            @clear="handleFilterChange"
            @press-enter="handleFilterChange"
          />
        </a-form-item>
        <a-form-item hide-label>
          <a-select
            v-model="filterModel.riskLevel"
            :placeholder="t('template.riskFilterPlaceholder')"
            allow-clear
            style="width: 160px"
            @change="handleFilterChange"
          >
            <a-option value="READ">{{ t('template.riskRead') }}</a-option>
            <a-option value="WRITE">{{ t('template.riskWrite') }}</a-option>
            <a-option value="DANGEROUS">{{ t('template.riskDangerous') }}</a-option>
          </a-select>
        </a-form-item>
        <a-form-item hide-label>
          <a-input-search
            v-model="filterModel.keyword"
            :placeholder="t('template.searchPlaceholder')"
            allow-clear
            style="width: 260px"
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
            :title="t('template.name')"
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
              <div class="tpl-code">{{ record.templateCode }}</div>
            </template>
          </a-table-column>

          <a-table-column
            :title="t('template.systemAndRisk')"
            :width="175"
          >
            <template #cell="{ record }">
              <a-space
                size="mini"
                wrap
              >
                <a-tag color="arcoblue">{{ record.targetSystemCode }}</a-tag>
                <a-tag :color="riskColor(record.riskLevel)">
                  {{ record.riskLevel }}
                </a-tag>
              </a-space>
            </template>
          </a-table-column>

          <a-table-column
            :title="t('template.pathTemplate')"
            ellipsis
            tooltip
          >
            <template #cell="{ record }">
              <a-tag
                size="small"
                :color="methodColor(record.httpMethod)"
              >
                {{ record.httpMethod }}
              </a-tag>
              <span style="margin-left: 6px">{{ record.pathTemplate }}</span>
            </template>
          </a-table-column>

          <a-table-column
            :title="t('common.status')"
            :width="95"
          >
            <template #cell="{ record }">
              <a-switch
                :model-value="record.enabled"
                :disabled="!canUpdate"
                size="small"
                @change="(val) => handleToggleEnabled(record, Boolean(val))"
              />
            </template>
          </a-table-column>
        </template>
      </a-table>
    </PageCard>

    <DetailsDrawer
      v-model:visible="detailsVisible"
      :title="t('template.detailsTitle')"
    >
      <template v-if="selectedTemplate">
        <a-descriptions
          :column="1"
          layout="vertical"
          size="small"
          bordered
        >
          <a-descriptions-item :label="t('template.name')">
            {{ selectedTemplate.name }}
          </a-descriptions-item>
          <a-descriptions-item :label="t('template.templateCode')">
            {{ selectedTemplate.templateCode }}
          </a-descriptions-item>
          <a-descriptions-item :label="t('template.targetSystemCode')">
            <a-tag color="arcoblue">{{ selectedTemplate.targetSystemCode }}</a-tag>
          </a-descriptions-item>
          <a-descriptions-item :label="t('template.pathTemplate')">
            <a-tag
              size="small"
              :color="methodColor(selectedTemplate.httpMethod)"
            >
              {{ selectedTemplate.httpMethod }}
            </a-tag>
            <span style="margin-left: 6px">{{ selectedTemplate.pathTemplate }}</span>
          </a-descriptions-item>
          <a-descriptions-item :label="t('template.riskFilterPlaceholder')">
            <a-tag :color="riskColor(selectedTemplate.riskLevel)">
              {{ selectedTemplate.riskLevel }}
            </a-tag>
          </a-descriptions-item>
          <a-descriptions-item :label="t('template.stepCountLabel')">
            <a-tag
              size="small"
              :color="(selectedTemplate.stepCount ?? 1) > 1 ? 'purple' : 'gray'"
            >
              {{
                (selectedTemplate.stepCount ?? 1) > 1
                  ? t('template.multiStepBadge', { count: selectedTemplate.stepCount })
                  : t('template.singleStepBadge')
              }}
            </a-tag>
          </a-descriptions-item>
          <a-descriptions-item :label="t('template.slotCountLabel')">
            {{ selectedTemplate.slotCount }}
          </a-descriptions-item>
          <a-descriptions-item :label="t('template.versionLabel')">
            v{{ selectedTemplate.version }}
          </a-descriptions-item>
          <a-descriptions-item :label="t('common.status')">
            <a-tag :color="selectedTemplate.enabled ? 'green' : 'gray'">
              {{ selectedTemplate.enabled ? t('common.enabled') : t('common.disabled') }}
            </a-tag>
          </a-descriptions-item>
        </a-descriptions>

        <a-space
          wrap
          class="detail-actions"
        >
          <a-button
            v-if="canCreateWorkflow"
            size="small"
            type="text"
            :loading="generatingWfId === selectedTemplate.id"
            @click="handleGenerateWorkflow(selectedTemplate)"
          >
            {{ t('template.generateWorkflowButton') }}
          </a-button>
          <a-button
            v-if="canTest"
            size="small"
            type="text"
            @click="openDryRunFromDetails(selectedTemplate)"
          >
            {{ t('template.dryRunButton') }}
          </a-button>
          <a-button
            v-if="canUpdate"
            size="small"
            type="text"
            @click="openEditFromDetails(selectedTemplate)"
          >
            {{ t('common.edit') }}
          </a-button>
          <a-button
            v-if="canCreate"
            size="small"
            type="text"
            @click="handleClone(selectedTemplate)"
          >
            {{ t('template.cloneButton') }}
          </a-button>
          <a-button
            v-if="canDelete"
            size="small"
            type="text"
            status="danger"
            @click="confirmDelete(selectedTemplate)"
          >
            {{ t('common.delete') }}
          </a-button>
        </a-space>
      </template>
    </DetailsDrawer>

    <TemplateEditorDrawer
      v-model:visible="editorVisible"
      :editing-detail="editingDetail"
      :target-services="targetServices"
      @saved="loadList"
    />

    <TemplateDryRunDrawer
      v-model:visible="dryRunVisible"
      :detail="dryRunDetail"
    />
  </PageContainer>
</template>

<script setup lang="ts">
import { Message, Modal } from '@arco-design/web-vue'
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
import { listTargetServices } from '@/api/targetService'
import {
  cloneTemplate,
  createTemplate,
  deleteTemplate,
  getTemplate,
  listTemplates,
  setTemplateEnabled
} from '@/api/template'
import { createWorkflowFromTemplate } from '@/api/workflow'
import { useLatestRequest } from '@/composables/useLatestRequest'
import { MANAGER_TEMPLATE_PRESETS } from '@/constants/managerTemplatePresets'
import { useAuthStore } from '@/store/auth'
import type { TargetService } from '@/types/targetService'
import type {
  ApiTemplateDetail,
  ApiTemplateSummary,
  HttpMethodType,
  RiskLevel
} from '@/types/template'
import { formatActionError as formatErrorWithTrace } from '@/utils/error'
import { RequestError } from '@/utils/request'
import TemplateDryRunDrawer from './TemplateDryRunDrawer.vue'
import TemplateEditorDrawer from './TemplateEditorDrawer.vue'

const { t } = useI18n()
const router = useRouter()
const auth = useAuthStore()
const latest = useLatestRequest()

const hasPerm = (code: string) => auth.currentUser?.permissions.includes(code) === true
const canCreate = computed(() => hasPerm('AI:template:create'))
const canUpdate = computed(() => hasPerm('AI:template:update'))
const canDelete = computed(() => hasPerm('AI:template:delete'))
const canTest = computed(() => hasPerm('AI:template:test'))
const canCreateWorkflow = computed(() => hasPerm('AI:workflow:create'))

const generatingWfId = ref<number | null>(null)

const filterModel = reactive({
  targetSystemCode: '',
  riskLevel: undefined as RiskLevel | undefined,
  keyword: ''
})

const loading = ref(false)
const importing = ref(false)
const loadError = ref('')
const items = ref<ApiTemplateSummary[]>([])
const targetServices = ref<TargetService[]>([])
const total = ref(0)
const page = ref(0)
const pageSize = 20

const detailsVisible = ref(false)
const selectedTemplate = ref<ApiTemplateSummary | null>(null)
const editorVisible = ref(false)
const editingDetail = ref<ApiTemplateDetail | null>(null)
const dryRunVisible = ref(false)
const dryRunDetail = ref<ApiTemplateDetail | null>(null)

const openDetails = (record: ApiTemplateSummary): void => {
  selectedTemplate.value = record
  detailsVisible.value = true
}

const openEditFromDetails = (record: ApiTemplateSummary): void => {
  detailsVisible.value = false
  void openEdit(record)
}

const openDryRunFromDetails = (record: ApiTemplateSummary): void => {
  detailsVisible.value = false
  void openDryRun(record)
}

const pagination = computed(() => ({
  total: total.value,
  current: page.value + 1,
  pageSize,
  showTotal: true
}))

const methodColor = (method: HttpMethodType): string => {
  switch (method) {
    case 'GET':
      return 'green'
    case 'POST':
      return 'arcoblue'
    case 'PUT':
    case 'PATCH':
      return 'orange'
    case 'DELETE':
      return 'red'
  }
}

const riskColor = (risk: RiskLevel): string => {
  if (risk === 'READ') return 'green'
  if (risk === 'WRITE') return 'orange'
  return 'red'
}

const formatActionError = (error: unknown): string => formatErrorWithTrace(error, t)

const loadTargetServicesIfAllowed = async (): Promise<void> => {
  if (!hasPerm('AI:service:list')) return
  try {
    const res = await listTargetServices({ page: 0, size: 200 })
    if (latest.isAlive()) targetServices.value = res.items
  } catch {
    // Non-fatal; user will see selector empty if lacking permission.
  }
}

const loadList = async (): Promise<void> => {
  const reqId = latest.begin()
  loading.value = true
  loadError.value = ''
  try {
    const result = await listTemplates({
      targetSystemCode: filterModel.targetSystemCode.trim() || undefined,
      riskLevel: filterModel.riskLevel,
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

const openCreate = async (): Promise<void> => {
  await loadTargetServicesIfAllowed()
  editingDetail.value = null
  editorVisible.value = true
}

const openEdit = async (record: ApiTemplateSummary): Promise<void> => {
  try {
    await loadTargetServicesIfAllowed()
    editingDetail.value = await getTemplate(record.id)
    if (latest.isAlive()) editorVisible.value = true
  } catch (error) {
    if (latest.isAlive()) Message.error(formatActionError(error))
  }
}

const openDryRun = async (record: ApiTemplateSummary): Promise<void> => {
  try {
    dryRunDetail.value = await getTemplate(record.id)
    if (latest.isAlive()) dryRunVisible.value = true
  } catch (error) {
    if (latest.isAlive()) Message.error(formatActionError(error))
  }
}

const handleToggleEnabled = async (record: ApiTemplateSummary, next: boolean): Promise<void> => {
  try {
    await setTemplateEnabled(record.id, next)
    if (!latest.isAlive()) return
    record.enabled = next
    Message.success(t('common.saveSuccess'))
  } catch (error) {
    if (latest.isAlive()) Message.error(formatActionError(error))
  }
}

const handleClone = async (record: ApiTemplateSummary): Promise<void> => {
  try {
    await cloneTemplate(record.id)
    if (!latest.isAlive()) return
    Message.success(t('template.cloneSuccess'))
    void loadList()
  } catch (error) {
    if (latest.isAlive()) Message.error(formatActionError(error))
  }
}

const handleGenerateWorkflow = async (record: ApiTemplateSummary): Promise<void> => {
  generatingWfId.value = record.id
  try {
    const wf = await createWorkflowFromTemplate(record.id, false)
    if (!latest.isAlive()) return
    Message.success(t('template.generateWorkflowSuccess', { name: wf.name }))
    void router.push({ name: 'workflow-editor', params: { id: wf.id } })
  } catch (error) {
    if (latest.isAlive()) Message.error(formatActionError(error))
  } finally {
    if (latest.isAlive()) generatingWfId.value = null
  }
}

const confirmDelete = (record: ApiTemplateSummary): void => {
  Modal.confirm({
    title: t('common.confirmDeleteTitle'),
    content: t('template.deleteConfirm', { name: record.name }),
    okButtonProps: { status: 'danger' },
    onBeforeOk: async () => {
      try {
        await deleteTemplate(record.id)
        if (!latest.isAlive()) return false
        Message.success(t('common.deleteSuccess'))
        if (selectedTemplate.value?.id === record.id) {
          detailsVisible.value = false
          selectedTemplate.value = null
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

const handleImportManagerPresets = async (): Promise<void> => {
  await loadTargetServicesIfAllowed()
  const mgrSvc = targetServices.value.find((s) => s.systemCode === 'MGR')
  if (!mgrSvc) {
    Message.warning(t('template.needManagerServiceFirst'))
    return
  }
  importing.value = true
  let created = 0
  let skipped = 0
  try {
    for (const preset of MANAGER_TEMPLATE_PRESETS) {
      try {
        await createTemplate({ ...preset, targetServiceId: mgrSvc.id })
        created++
      } catch (error) {
        if (error instanceof RequestError && error.code === 'AI_409_101') {
          skipped++
        } else {
          throw error
        }
      }
    }
    if (!latest.isAlive()) return
    Message.success(t('template.importSuccess', { created, skipped }))
    void loadList()
  } catch (error) {
    if (latest.isAlive()) Message.error(formatActionError(error))
  } finally {
    if (latest.isAlive()) importing.value = false
  }
}

onMounted(() => {
  void loadTargetServicesIfAllowed()
  void loadList()
})
</script>

<style scoped>
.tpl-code {
  font-size: 12px;
  color: var(--color-text-3);
}
</style>
