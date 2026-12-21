<template>
  <div class="workflow-list-page">
    <a-card
      :bordered="false"
      class="header-card"
    >
      <div class="header-row">
        <div>
          <h2 class="page-title">{{ t('workflow.title') }}</h2>
          <p class="page-desc">{{ t('workflow.description') }}</p>
        </div>
        <a-space>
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
            @click="openCreateModal"
          >
            <template #icon><icon-plus /></template>
            {{ t('workflow.createButton') }}
          </a-button>
        </a-space>
      </div>

      <div class="toolbar-row">
        <a-input-search
          v-model="keyword"
          :placeholder="t('workflow.searchPlaceholder')"
          allow-clear
          style="width: 320px"
          @search="loadList"
          @clear="loadList"
          @press-enter="loadList"
        />
        <a-button
          :loading="loading"
          @click="loadList"
        >
          <template #icon><icon-refresh /></template>
          {{ t('common.refresh') }}
        </a-button>
      </div>
    </a-card>

    <a-card
      :bordered="false"
      class="table-card"
    >
      <a-table
        :data="workflows"
        :loading="loading"
        :pagination="false"
        row-key="id"
        :bordered="false"
      >
        <template #empty>
          <a-empty :description="t('workflow.empty')" />
        </template>
        <template #columns>
          <a-table-column
            :title="t('workflow.name')"
            :width="260"
          >
            <template #cell="{ record }">
              <div class="wf-name-cell">
                <a-link @click="goEditor(record.id)">{{ record.name }}</a-link>
                <div class="wf-code">{{ record.workflowCode }}</div>
              </div>
            </template>
          </a-table-column>

          <a-table-column
            :title="t('workflow.desc')"
            ellipsis
            tooltip
          >
            <template #cell="{ record }">
              <span>{{ record.description || '-' }}</span>
            </template>
          </a-table-column>

          <a-table-column
            :title="t('workflow.targetSystem')"
            :width="110"
            align="center"
          >
            <template #cell="{ record }">
              <a-tag color="arcoblue">{{ record.targetSystemCode }}</a-tag>
            </template>
          </a-table-column>

          <a-table-column
            :title="t('workflow.exposureMode')"
            :width="140"
            align="center"
          >
            <template #cell="{ record }">
              <a-tag :color="record.effectiveExposureMode === 'TOOL' ? 'green' : 'purple'">
                {{ record.effectiveExposureMode }}
              </a-tag>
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
                >{{ t('workflow.unpublished') }}</a-tag
              >
            </template>
          </a-table-column>

          <a-table-column
            :title="t('workflow.nodeCount')"
            :width="90"
            align="center"
          >
            <template #cell="{ record }">
              {{ record.nodeCount }}
            </template>
          </a-table-column>

          <a-table-column
            :title="t('common.status')"
            :width="95"
            align="center"
          >
            <template #cell="{ record }">
              <a-tag :color="record.enabled ? 'green' : 'red'">
                {{ record.enabled ? t('common.enabled') : t('common.disabled') }}
              </a-tag>
            </template>
          </a-table-column>

          <a-table-column
            :title="t('common.actions')"
            :width="250"
            align="right"
          >
            <template #cell="{ record }">
              <a-space size="mini">
                <a-button
                  type="primary"
                  size="small"
                  @click="goEditor(record.id)"
                >
                  {{ t('workflow.openEditor') }}
                </a-button>
                <a-button
                  size="small"
                  @click="openVersionsDrawer(record)"
                >
                  {{ t('workflow.versions') }}
                </a-button>
                <a-popconfirm
                  v-if="canDelete"
                  :content="t('workflow.deleteConfirm', { name: record.name })"
                  type="warning"
                  @ok="handleDelete(record)"
                >
                  <a-button
                    size="small"
                    status="danger"
                    >{{ t('common.delete') }}</a-button
                  >
                </a-popconfirm>
              </a-space>
            </template>
          </a-table-column>
        </template>
      </a-table>
    </a-card>

    <a-modal
      v-model:visible="createVisible"
      :title="t('workflow.createButton')"
      :ok-loading="creating"
      width="560px"
      @ok="handleCreate"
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
            placeholder="例如：外包人员入职建号审批流"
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
                placeholder="如 MGR:user:add"
              />
            </a-form-item>
          </a-col>
        </a-row>

        <a-form-item :label="t('workflow.samples')">
          <a-textarea
            v-model="createSamplesText"
            :auto-size="{ minRows: 2, maxRows: 4 }"
            placeholder="每行输入一条示例话术"
          />
        </a-form-item>
      </a-form>
    </a-modal>

    <a-drawer
      v-model:visible="versionsVisible"
      :title="t('workflow.versionsTitle', { name: activeWorkflow?.name ?? '' })"
      width="560px"
      :footer="false"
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
                <a-popconfirm
                  v-if="canPublish && ver.status !== 'PUBLISHED'"
                  :content="t('workflow.rollbackConfirm', { version: ver.version })"
                  type="warning"
                  @ok="handleRollback(ver)"
                >
                  <a-button
                    size="mini"
                    type="outline"
                    >{{ t('workflow.rollback') }}</a-button
                  >
                </a-popconfirm>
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
  </div>
</template>

<script setup lang="ts">
import {
  createWorkflow,
  deleteWorkflow,
  importPresetWorkflows,
  listWorkflowVersions,
  listWorkflows,
  rollbackWorkflow
} from '@/api/workflow'
import { useAuthStore } from '@/store/auth'
import type {
  WorkflowExposureMode,
  WorkflowSummaryItem,
  WorkflowVersionItem
} from '@/types/workflow'
import { Message } from '@arco-design/web-vue'
import { IconDownload, IconPlus, IconRefresh } from '@arco-design/web-vue/es/icon'
import { computed, onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRouter } from 'vue-router'

const { t } = useI18n()
const router = useRouter()
const authStore = useAuthStore()

const hasPerm = (perm: string) => authStore.currentUser?.permissions.includes(perm) === true
const canCreate = computed(() => hasPerm('AI:workflow:create'))
const canDelete = computed(() => hasPerm('AI:workflow:delete'))
const canPublish = computed(() => hasPerm('AI:workflow:publish'))
const canImportPresets = computed(() => canCreate.value && canPublish.value)

const keyword = ref('')
const loading = ref(false)
const importing = ref(false)
const workflows = ref<WorkflowSummaryItem[]>([])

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

const loadList = async () => {
  loading.value = true
  try {
    workflows.value = await listWorkflows(keyword.value.trim() || undefined)
  } finally {
    loading.value = false
  }
}

const goEditor = (id: number) => {
  router.push({ name: 'workflow-editor', params: { id } })
}

const openCreateModal = () => {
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
    Message.success(t('common.saveSuccess'))
    createVisible.value = false
    goEditor(created.id)
  } finally {
    creating.value = false
  }
}

const handleImportPresets = async () => {
  importing.value = true
  try {
    const imported = await importPresetWorkflows()
    if (imported.length > 0) {
      Message.success(t('workflow.importPresetsSuccess', { count: imported.length }))
    } else {
      Message.info(t('workflow.importPresetsNone'))
    }
    await loadList()
  } finally {
    importing.value = false
  }
}

const handleDelete = async (record: WorkflowSummaryItem) => {
  await deleteWorkflow(record.id)
  Message.success(t('common.deleteSuccess'))
  await loadList()
}

const openVersionsDrawer = async (record: WorkflowSummaryItem) => {
  activeWorkflow.value = record
  versionsVisible.value = true
  versionsLoading.value = true
  try {
    versions.value = await listWorkflowVersions(record.id)
  } finally {
    versionsLoading.value = false
  }
}

const handleRollback = async (ver: WorkflowVersionItem) => {
  if (!activeWorkflow.value) return
  const rolled = await rollbackWorkflow(activeWorkflow.value.id, ver.version)
  Message.success(t('workflow.rollbackSuccess', { version: rolled.version }))
  versions.value = await listWorkflowVersions(activeWorkflow.value.id)
  await loadList()
}

const formatTime = (value?: string) => {
  if (!value) return '-'
  return value.replace('T', ' ').slice(0, 19)
}

onMounted(() => {
  loadList()
})
</script>

<style scoped>
.workflow-list-page {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.header-row {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 16px;
}

.page-title {
  margin: 0 0 6px;
  font-size: 20px;
  font-weight: 600;
}

.page-desc {
  margin: 0;
  color: var(--color-text-3);
  font-size: 13px;
}

.toolbar-row {
  margin-top: 16px;
  display: flex;
  gap: 12px;
  align-items: center;
}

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
