<template>
  <PageContainer>
    <PageHeader :description="t('model.description')">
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
            {{ t('model.createButton') }}
          </a-button>
        </a-space>
      </template>
    </PageHeader>

    <PageCard :bordered="false">
      <FilterToolbar :model="filterModel">
        <a-form-item hide-label>
          <a-radio-group
            v-model="filterModel.activeType"
            type="button"
            @change="handleFilterChange"
          >
            <a-radio value="ALL">{{ t('model.typeAll') }}</a-radio>
            <a-radio value="LLM">{{ t('model.typeLlm') }}</a-radio>
            <a-radio value="ASR">{{ t('model.typeAsr') }}</a-radio>
            <a-radio value="TTS">{{ t('model.typeTts') }}</a-radio>
            <a-radio value="EMBEDDING">{{ t('model.typeEmbedding') }}</a-radio>
            <a-radio value="RERANK">{{ t('model.typeRerank') }}</a-radio>
          </a-radio-group>
        </a-form-item>

        <a-form-item hide-label>
          <a-input-search
            v-model="filterModel.keyword"
            :placeholder="t('model.searchPlaceholder')"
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
            :title="t('model.name')"
            :width="380"
          >
            <template #cell="{ record }">
              <div class="model-name-cell">
                <button
                  type="button"
                  class="table-detail-link"
                  @click="openDetails(record)"
                >
                  {{ record.name }}
                </button>
                <a-tag
                  v-if="record.isDefault"
                  color="arcoblue"
                  size="small"
                >
                  {{ t('model.defaultTag') }}
                </a-tag>
              </div>
              <div class="model-code-sub">{{ record.providerCode }}</div>
            </template>
          </a-table-column>

          <a-table-column
            :title="t('model.modelType')"
            :width="120"
          >
            <template #cell="{ record }">
              <a-tag :color="typeTagColor(record.modelType)">
                {{ record.modelType }}
              </a-tag>
            </template>
          </a-table-column>

          <a-table-column
            :title="t('model.modelName')"
            data-index="modelName"
            ellipsis
            tooltip
          />

          <a-table-column
            :title="t('common.status')"
            :width="100"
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
      :title="t('model.detailsTitle')"
    >
      <template v-if="selectedModel">
        <a-descriptions
          :column="1"
          layout="vertical"
          size="small"
          bordered
        >
          <a-descriptions-item :label="t('model.name')">
            <a-space size="small">
              <span>{{ selectedModel.name }}</span>
              <a-tag
                v-if="selectedModel.isDefault"
                color="arcoblue"
                size="small"
              >
                {{ t('model.defaultTag') }}
              </a-tag>
            </a-space>
          </a-descriptions-item>
          <a-descriptions-item :label="t('model.providerCode')">
            {{ selectedModel.providerCode }}
          </a-descriptions-item>
          <a-descriptions-item :label="t('model.modelType')">
            <a-tag :color="typeTagColor(selectedModel.modelType)">
              {{ selectedModel.modelType }}
            </a-tag>
          </a-descriptions-item>
          <a-descriptions-item :label="t('model.protocol')">
            {{ selectedModel.protocol }}
          </a-descriptions-item>
          <a-descriptions-item :label="t('model.modelName')">
            {{ selectedModel.modelName }}
          </a-descriptions-item>
          <a-descriptions-item :label="t('model.baseUrl')">
            {{ selectedModel.baseUrl }}
          </a-descriptions-item>
          <a-descriptions-item :label="t('model.apiKey')">
            <span v-if="selectedModel.hasApiKey">
              {{ selectedModel.apiKeyMask || t('model.apiKeyConfigured') }}
            </span>
            <a-tag
              v-else
              color="gray"
              size="small"
            >
              {{ t('model.apiKeyUnset') }}
            </a-tag>
          </a-descriptions-item>
          <a-descriptions-item :label="t('model.priority')">
            {{ selectedModel.priority }}
          </a-descriptions-item>
          <a-descriptions-item :label="t('common.status')">
            <a-tag :color="selectedModel.enabled ? 'green' : 'gray'">
              {{ selectedModel.enabled ? t('common.enabled') : t('common.disabled') }}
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
            :loading="testingId === selectedModel.id"
            @click="handleTest(selectedModel)"
          >
            {{ testingId === selectedModel.id ? t('model.testing') : t('model.testConnection') }}
          </a-button>
          <a-button
            v-if="selectedModel.modelType === 'TTS'"
            size="small"
            type="text"
            :loading="previewingId === selectedModel.id"
            @click="handlePreviewVoice(selectedModel)"
          >
            {{ t('model.previewVoice') }}
          </a-button>
          <a-button
            v-if="!selectedModel.isDefault"
            size="small"
            type="text"
            @click="handleSetDefault(selectedModel)"
          >
            {{ t('model.setDefault') }}
          </a-button>
          <a-button
            size="small"
            type="text"
            @click="openEditFromDetails(selectedModel)"
          >
            {{ t('common.edit') }}
          </a-button>
          <a-button
            size="small"
            type="text"
            status="danger"
            @click="confirmDelete(selectedModel)"
          >
            {{ t('common.delete') }}
          </a-button>
        </a-space>
      </template>
    </DetailsDrawer>

    <a-drawer
      v-model:visible="modalVisible"
      :title="editingId ? t('model.editTitle') : t('model.createTitle')"
      width="min(620px, 100vw)"
      unmount-on-close
    >
      <div
        v-if="!editingId"
        class="preset-bar"
      >
        <div class="preset-label">{{ t('model.quickPresets') }}</div>
        <a-space wrap>
          <a-button
            v-for="preset in modelPresets"
            :key="preset.key"
            size="mini"
            class="preset-btn"
            @click="applyPreset(preset.key)"
          >
            <template #icon>
              <ModelBrandIcon
                :brand="preset.brand"
                :size="14"
              />
            </template>
            {{ t(preset.labelKey) }}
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
              :label="t('model.providerCode')"
              required
            >
              <a-input
                v-model="form.providerCode"
                :disabled="editingId !== null"
                :placeholder="t('model.providerCodePlaceholder')"
              />
            </a-form-item>
          </a-col>
          <a-col :span="12">
            <a-form-item
              :label="t('model.name')"
              required
            >
              <a-input
                v-model="form.name"
                :placeholder="t('model.namePlaceholder')"
              />
            </a-form-item>
          </a-col>
        </a-row>

        <a-row :gutter="16">
          <a-col :span="12">
            <a-form-item
              :label="t('model.modelType')"
              required
            >
              <a-select
                v-model="form.modelType"
                :disabled="editingId !== null"
                @change="handleModelTypeChange"
              >
                <a-option value="LLM">{{ t('model.typeLlm') }}</a-option>
                <a-option value="ASR">{{ t('model.typeAsr') }}</a-option>
                <a-option value="TTS">{{ t('model.typeTts') }}</a-option>
                <a-option value="EMBEDDING">{{ t('model.typeEmbedding') }}</a-option>
                <a-option value="RERANK">{{ t('model.typeRerank') }}</a-option>
              </a-select>
            </a-form-item>
          </a-col>
          <a-col :span="12">
            <a-form-item
              :label="t('model.protocol')"
              required
            >
              <a-select v-model="form.protocol">
                <a-option
                  v-for="item in compatibleProtocols"
                  :key="item"
                  :value="item"
                >
                  {{ item }}
                </a-option>
              </a-select>
            </a-form-item>
          </a-col>
        </a-row>

        <a-form-item
          :label="t('model.baseUrl')"
          required
        >
          <a-input
            v-model="form.baseUrl"
            :placeholder="t('model.baseUrlPlaceholder')"
          />
        </a-form-item>

        <a-row :gutter="16">
          <a-col :span="12">
            <a-form-item
              :label="t('model.modelName')"
              required
            >
              <a-input
                v-model="form.modelName"
                :placeholder="t('model.modelNamePlaceholder')"
              />
            </a-form-item>
          </a-col>
          <a-col :span="12">
            <a-form-item
              :label="t('model.priority')"
              :extra="t('model.priorityHint')"
            >
              <a-input-number
                v-model="form.priority"
                :min="1"
                :max="10000"
              />
            </a-form-item>
          </a-col>
        </a-row>

        <a-form-item :label="t('model.apiKey')">
          <a-input-password
            v-model="form.apiKey"
            :disabled="form.clearApiKey"
            :placeholder="
              editingId ? t('model.apiKeyEditPlaceholder') : t('model.apiKeyPlaceholder')
            "
            allow-clear
          />
          <template
            v-if="editingId !== null"
            #extra
          >
            <a-checkbox v-model="form.clearApiKey">
              {{ t('model.clearApiKey') }}
            </a-checkbox>
          </template>
        </a-form-item>

        <a-row
          v-if="form.modelType === 'TTS'"
          :gutter="16"
        >
          <a-col :span="12">
            <a-form-item :label="t('model.voiceParam')">
              <a-input
                v-model="form.voice"
                :placeholder="t('model.voiceParamPlaceholder')"
              />
            </a-form-item>
          </a-col>
          <a-col :span="12">
            <a-form-item :label="t('model.languageParam')">
              <a-input
                v-model="form.languageType"
                :placeholder="t('model.languageParamPlaceholder')"
              />
            </a-form-item>
          </a-col>
        </a-row>

        <a-space size="large">
          <a-checkbox
            v-if="form.modelType === 'LLM'"
            v-model="form.supportsToolCalling"
          >
            {{ t('model.supportsToolCalling') }}
          </a-checkbox>
          <a-checkbox v-model="form.enabled">
            {{ t('common.enabled') }}
          </a-checkbox>
          <a-checkbox
            v-model="form.isDefault"
            :disabled="!form.enabled"
          >
            {{ t('model.isDefault') }}
          </a-checkbox>
        </a-space>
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
import { computed, nextTick, onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import {
  DetailsDrawer,
  FilterToolbar,
  PageCard,
  PageContainer,
  PageHeader,
  PageState
} from '@baosys/common-ui/components'
import {
  createModel,
  deleteModel,
  listModels,
  setDefaultModel,
  testModelConnection,
  updateModel
} from '@/api/model'
import ModelBrandIcon from '@/components/ModelBrandIcon.vue'
import type { ModelBrand } from '@/components/ModelBrandIcon.vue'
import { useLatestRequest } from '@/composables/useLatestRequest'
import { useVoicePlayer } from '@/composables/useVoicePlayer'
import { useAuthStore } from '@/store/auth'
import type { ModelProtocol, ModelProvider, ModelType } from '@/types/model'
import { formatActionError as formatErrorWithTrace } from '@/utils/error'

const { t } = useI18n()
const auth = useAuthStore()
const latest = useLatestRequest()
const voicePlayer = useVoicePlayer()
const previewingId = ref<number | null>(null)

const canManage = computed(() => auth.currentUser?.permissions.includes('AI:model:manage') === true)

const filterModel = reactive({
  activeType: 'ALL' as 'ALL' | ModelType,
  keyword: ''
})
const loading = ref(false)
const loadError = ref('')
const items = ref<ModelProvider[]>([])
const total = ref(0)
const page = ref(0)
const pageSize = 20
const testingId = ref<number | null>(null)

const modalVisible = ref(false)
const submitting = ref(false)
const editingId = ref<number | null>(null)
const detailsVisible = ref(false)
const selectedModel = ref<ModelProvider | null>(null)

const openDetails = (record: ModelProvider): void => {
  selectedModel.value = record
  detailsVisible.value = true
}

const openEditFromDetails = (record: ModelProvider): void => {
  openEdit(record)
  void nextTick(() => {
    detailsVisible.value = false
  })
}

const submitDrawer = async (): Promise<void> => {
  const ok = await handleSubmit()
  if (ok) modalVisible.value = false
}

const form = reactive({
  providerCode: '',
  name: '',
  modelType: 'LLM' as ModelType,
  protocol: 'OPENAI_COMPATIBLE' as ModelProtocol,
  baseUrl: 'https://dashscope.aliyuncs.com/compatible-mode/v1',
  modelName: 'qwen-plus',
  apiKey: '',
  clearApiKey: false,
  supportsToolCalling: true,
  voice: 'Cherry',
  languageType: 'Chinese',
  priority: 100,
  enabled: true,
  isDefault: false
})

const protocolsByType: Record<ModelType, ModelProtocol[]> = {
  LLM: ['OPENAI_COMPATIBLE'],
  EMBEDDING: ['OPENAI_COMPATIBLE'],
  RERANK: ['OPENAI_COMPATIBLE'],
  ASR: ['DASHSCOPE_CHAT_AUDIO', 'OPENAI_WHISPER', 'BROWSER_WEB_SPEECH'],
  TTS: ['DASHSCOPE_QWEN_TTS', 'OPENAI_AUDIO_SPEECH', 'BROWSER_WEB_SPEECH']
}

const compatibleProtocols = computed(() => protocolsByType[form.modelType])

const pagination = computed(() => ({
  total: total.value,
  current: page.value + 1,
  pageSize,
  showTotal: true
}))

const typeTagColor = (type: ModelType): string => {
  switch (type) {
    case 'LLM':
      return 'arcoblue'
    case 'ASR':
      return 'purple'
    case 'TTS':
      return 'orangered'
    case 'RERANK':
      return 'magenta'
    default:
      return 'cyan'
  }
}

const formatActionError = (error: unknown): string => formatErrorWithTrace(error, t)

const loadList = async (): Promise<void> => {
  const reqId = latest.begin()
  loading.value = true
  loadError.value = ''
  try {
    const result = await listModels({
      modelType: filterModel.activeType === 'ALL' ? undefined : filterModel.activeType,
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

const handleModelTypeChange = (): void => {
  const allowed = protocolsByType[form.modelType]
  if (!allowed.includes(form.protocol)) {
    form.protocol = allowed[0]
  }
}

type ModelPresetKey =
  | 'qwen-llm'
  | 'qwen-asr'
  | 'qwen-tts'
  | 'deepseek'
  | 'zhipu-llm'
  | 'ollama'
  | 'qwen-embedding'
  | 'qwen-rerank'
  | 'browser-tts'

const modelPresets: ReadonlyArray<{
  key: ModelPresetKey
  brand: ModelBrand
  labelKey: string
}> = [
  { key: 'qwen-llm', brand: 'qwen', labelKey: 'model.presetQwenLlm' },
  { key: 'qwen-asr', brand: 'qwen', labelKey: 'model.presetQwenAsr' },
  { key: 'qwen-tts', brand: 'qwen', labelKey: 'model.presetQwenTts' },
  { key: 'deepseek', brand: 'deepseek', labelKey: 'model.presetDeepSeek' },
  { key: 'zhipu-llm', brand: 'zhipu', labelKey: 'model.presetZhipuLlm' },
  { key: 'ollama', brand: 'ollama', labelKey: 'model.presetOllama' },
  { key: 'qwen-embedding', brand: 'qwen', labelKey: 'model.presetQwenEmbedding' },
  { key: 'qwen-rerank', brand: 'qwen', labelKey: 'model.presetQwenRerank' },
  { key: 'browser-tts', brand: 'browser-voice', labelKey: 'model.presetBrowserVoice' }
]

const applyPreset = (preset: ModelPresetKey): void => {
  if (preset === 'qwen-llm') {
    form.providerCode = 'qwen-plus-default'
    form.name = '通义千问 Plus（阿里云百炼）'
    form.modelType = 'LLM'
    form.protocol = 'OPENAI_COMPATIBLE'
    form.baseUrl = 'https://dashscope.aliyuncs.com/compatible-mode/v1'
    form.modelName = 'qwen-plus'
    form.supportsToolCalling = true
  } else if (preset === 'qwen-asr') {
    form.providerCode = 'qwen3-asr-default'
    form.name = '通义千问语音识别（Qwen3 ASR）'
    form.modelType = 'ASR'
    form.protocol = 'DASHSCOPE_CHAT_AUDIO'
    form.baseUrl = 'https://dashscope.aliyuncs.com/compatible-mode/v1'
    form.modelName = 'qwen3-asr-flash'
  } else if (preset === 'qwen-tts') {
    form.providerCode = 'qwen3-tts-default'
    form.name = '通义千问语音合成（Qwen3 TTS）'
    form.modelType = 'TTS'
    form.protocol = 'DASHSCOPE_QWEN_TTS'
    form.baseUrl =
      'https://dashscope.aliyuncs.com/api/v1/services/aigc/multimodal-generation/generation'
    form.modelName = 'qwen3-tts-flash'
    form.voice = 'Cherry'
    form.languageType = 'Chinese'
  } else if (preset === 'qwen-embedding') {
    form.providerCode = 'qwen-embedding-v3'
    form.name = '通义千问向量嵌入 (text-embedding-v3)'
    form.modelType = 'EMBEDDING'
    form.protocol = 'OPENAI_COMPATIBLE'
    form.baseUrl = 'https://dashscope.aliyuncs.com/compatible-mode/v1'
    form.modelName = 'text-embedding-v3'
  } else if (preset === 'qwen-rerank') {
    form.providerCode = 'qwen-gte-rerank'
    form.name = '通义千问精排模型 (gte-rerank-v2)'
    form.modelType = 'RERANK'
    form.protocol = 'OPENAI_COMPATIBLE'
    form.baseUrl = 'https://dashscope.aliyuncs.com/compatible-mode/v1'
    form.modelName = 'gte-rerank-v2'
  } else if (preset === 'deepseek') {
    form.providerCode = 'deepseek-chat'
    form.name = 'DeepSeek Chat'
    form.modelType = 'LLM'
    form.protocol = 'OPENAI_COMPATIBLE'
    form.baseUrl = 'https://api.deepseek.com/v1'
    form.modelName = 'deepseek-chat'
    form.supportsToolCalling = true
  } else if (preset === 'zhipu-llm') {
    form.providerCode = 'zhipu-glm-default'
    form.name = '智谱 GLM-4 Plus（智谱 AI）'
    form.modelType = 'LLM'
    form.protocol = 'OPENAI_COMPATIBLE'
    form.baseUrl = 'https://open.bigmodel.cn/api/paas/v4'
    form.modelName = 'glm-4-plus'
    form.supportsToolCalling = true
  } else if (preset === 'ollama') {
    form.providerCode = 'ollama-local'
    form.name = '本地 Ollama（Qwen）'
    form.modelType = 'LLM'
    form.protocol = 'OPENAI_COMPATIBLE'
    form.baseUrl = 'http://127.0.0.1:11434/v1'
    form.modelName = 'qwen2.5:7b'
    form.supportsToolCalling = true
  } else {
    form.providerCode = 'browser-web-speech-tts'
    form.name = '浏览器原生语音播报（兜底）'
    form.modelType = 'TTS'
    form.protocol = 'BROWSER_WEB_SPEECH'
    form.baseUrl = 'browser://web-speech'
    form.modelName = 'web-speech'
  }
}

const openCreate = (): void => {
  editingId.value = null
  applyPreset('qwen-llm')
  form.apiKey = ''
  form.clearApiKey = false
  form.priority = 100
  form.enabled = true
  form.isDefault = items.value.length === 0
  modalVisible.value = true
}

const openEdit = (record: ModelProvider): void => {
  editingId.value = record.id
  form.providerCode = record.providerCode
  form.name = record.name
  form.modelType = record.modelType
  form.protocol = record.protocol
  form.baseUrl = record.baseUrl
  form.modelName = record.modelName
  form.apiKey = ''
  form.clearApiKey = false
  form.supportsToolCalling = record.capabilities?.supportsToolCalling !== false
  form.voice = String(record.defaultParams?.voice ?? 'Cherry')
  form.languageType = String(record.defaultParams?.languageType ?? 'Chinese')
  form.priority = record.priority
  form.enabled = record.enabled
  form.isDefault = record.isDefault
  modalVisible.value = true
}

const handleSubmit = async (): Promise<boolean> => {
  if (!form.providerCode.trim()) {
    Message.warning(t('model.codeRequired'))
    return false
  }
  if (!form.name.trim()) {
    Message.warning(t('model.nameRequired'))
    return false
  }
  if (!form.baseUrl.trim()) {
    Message.warning(t('model.baseUrlRequired'))
    return false
  }
  if (!form.modelName.trim()) {
    Message.warning(t('model.modelNameRequired'))
    return false
  }

  const capabilities: Record<string, unknown> =
    form.modelType === 'LLM' ? { supportsToolCalling: form.supportsToolCalling } : {}
  const defaultParams: Record<string, unknown> =
    form.modelType === 'TTS'
      ? {
          voice: form.voice.trim() || 'Cherry',
          languageType: form.languageType.trim() || 'Chinese'
        }
      : {}

  submitting.value = true
  try {
    if (editingId.value === null) {
      await createModel({
        providerCode: form.providerCode.trim(),
        name: form.name.trim(),
        modelType: form.modelType,
        protocol: form.protocol,
        baseUrl: form.baseUrl.trim(),
        modelName: form.modelName.trim(),
        apiKey: form.apiKey.trim() || undefined,
        capabilities,
        defaultParams,
        priority: form.priority,
        enabled: form.enabled,
        isDefault: form.enabled && form.isDefault
      })
    } else {
      await updateModel(editingId.value, {
        name: form.name.trim(),
        protocol: form.protocol,
        baseUrl: form.baseUrl.trim(),
        modelName: form.modelName.trim(),
        apiKey: form.clearApiKey ? undefined : form.apiKey.trim() || undefined,
        clearApiKey: form.clearApiKey,
        capabilities,
        defaultParams,
        priority: form.priority,
        enabled: form.enabled,
        isDefault: form.enabled && form.isDefault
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

const handleSetDefault = async (record: ModelProvider): Promise<void> => {
  try {
    await setDefaultModel(record.id)
    if (!latest.isAlive()) return
    Message.success(t('model.setDefaultSuccess'))
    detailsVisible.value = false
    void loadList()
  } catch (error) {
    if (latest.isAlive()) Message.error(formatActionError(error))
  }
}

const handleTest = async (record: ModelProvider): Promise<void> => {
  testingId.value = record.id
  try {
    const result = await testModelConnection(record.id)
    if (!latest.isAlive()) return
    if (result.success) {
      Modal.success({
        title: t('model.testSuccessTitle'),
        content: `${t('model.latency')}: ${result.latencyMs}ms | ${t('model.httpStatus')}: ${result.httpStatus ?? '-'}\n${t('model.replyPreview')}: ${result.replyPreview ?? 'OK'}`
      })
    } else {
      Modal.error({
        title: t('model.testFailedTitle'),
        content: `${t('model.latency')}: ${result.latencyMs}ms | ${t('model.httpStatus')}: ${result.httpStatus ?? '-'}\n${result.errorMessage ?? ''}`
      })
    }
  } catch (error) {
    if (latest.isAlive()) Message.error(formatActionError(error))
  } finally {
    if (latest.isAlive() && testingId.value === record.id) {
      testingId.value = null
    }
  }
}

const handlePreviewVoice = async (record: ModelProvider): Promise<void> => {
  previewingId.value = record.id
  try {
    await voicePlayer.speak(t('model.previewVoiceSample'), {
      mode: record.protocol === 'BROWSER_WEB_SPEECH' ? 'BROWSER' : 'SERVER',
      ttsModelId: record.id
    })
  } catch (error) {
    if (latest.isAlive()) Message.error(formatActionError(error))
  } finally {
    if (latest.isAlive() && previewingId.value === record.id) {
      previewingId.value = null
    }
  }
}

const confirmDelete = (record: ModelProvider): void => {
  Modal.confirm({
    title: t('common.confirmDeleteTitle'),
    content: t('model.deleteConfirm', { name: record.name }),
    okButtonProps: { status: 'danger' },
    onBeforeOk: async () => {
      try {
        await deleteModel(record.id)
        if (!latest.isAlive()) return false
        Message.success(t('common.deleteSuccess'))
        if (selectedModel.value?.id === record.id) {
          detailsVisible.value = false
          selectedModel.value = null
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

onMounted(loadList)
</script>

<style scoped>
.model-name-cell {
  display: flex;
  align-items: center;
  gap: 6px;
}

.model-name-cell :deep(.arco-tag) {
  flex-shrink: 0;
}

.model-code-sub {
  font-size: 12px;
  color: var(--color-text-3);
}

.preset-bar {
  margin-bottom: 16px;
  padding: 10px 12px;
  border-radius: 6px;
  background-color: var(--color-fill-2);
}

.preset-label {
  margin-bottom: 8px;
  font-size: 12px;
  color: var(--color-text-2);
}

.preset-btn {
  display: inline-flex;
  align-items: center;
}
</style>
