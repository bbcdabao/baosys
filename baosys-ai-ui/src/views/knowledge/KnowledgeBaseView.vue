<template>
  <PageContainer>
    <PageHeader :description="t('kb.description')">
      <template #actions>
        <a-space>
          <a-button
            :loading="loadingKbs"
            @click="loadKnowledgeBases"
          >
            {{ t('common.refresh') }}
          </a-button>
          <a-button
            v-if="canManage"
            type="primary"
            @click="openCreateKb"
          >
            {{ t('kb.createButton') }}
          </a-button>
        </a-space>
      </template>
    </PageHeader>

    <div class="kb-layout">
      <!-- 左侧知识库列表 -->
      <aside class="kb-sidebar">
        <a-input-search
          v-model="keyword"
          :placeholder="t('kb.searchPlaceholder')"
          allow-clear
          style="margin-bottom: 12px"
          @search="loadKnowledgeBases"
          @clear="loadKnowledgeBases"
          @press-enter="loadKnowledgeBases"
        />

        <PageState
          v-if="kbLoadError"
          :error="true"
          :message="kbLoadError"
          :retry-label="t('common.retry')"
          @retry="loadKnowledgeBases"
        />

        <div
          v-else-if="knowledgeBases.length === 0 && !loadingKbs"
          class="kb-empty"
        >
          {{ t('kb.emptyKbs') }}
        </div>

        <div
          v-else
          class="kb-list"
        >
          <div
            v-for="kb in knowledgeBases"
            :key="kb.id"
            class="kb-card"
            :class="{ active: kb.id === selectedKbId }"
            @click="selectKb(kb.id)"
          >
            <div class="kb-card-top">
              <span class="kb-card-name">{{ kb.name }}</span>
              <a-tag
                size="small"
                :color="kb.enabled ? 'green' : 'gray'"
              >
                {{ kb.enabled ? t('common.enabled') : t('common.disabled') }}
              </a-tag>
            </div>
            <div class="kb-card-meta">
              <a-tag
                size="small"
                :color="scopeColor(kb.visibilityScope)"
              >
                {{ scopeLabel(kb.visibilityScope, kb.requiredPermission) }}
              </a-tag>
              <span class="kb-stat">
                {{ t('kb.statSummary', { docs: kb.documentCount, chunks: kb.chunkCount }) }}
              </span>
            </div>
            <div class="kb-card-desc">{{ kb.description || kb.kbCode }}</div>
            <div
              v-if="canManage"
              class="kb-card-actions"
              @click.stop
            >
              <a-button
                size="mini"
                type="text"
                @click="openEditKb(kb)"
              >
                {{ t('common.edit') }}
              </a-button>
              <a-button
                size="mini"
                type="text"
                status="danger"
                @click="confirmDeleteKb(kb)"
              >
                {{ t('common.delete') }}
              </a-button>
            </div>
          </div>
        </div>
      </aside>

      <!-- 右侧文档管理 & 在线召回命中测试 -->
      <section class="kb-main">
        <PageCard :bordered="false">
          <a-tabs v-model:active-key="activeTab">
            <a-tab-pane
              key="docs"
              :title="t('kb.tabDocuments')"
            >
              <div
                v-if="!selectedKb"
                class="kb-empty-pane"
              >
                {{ t('kb.selectKbHint') }}
              </div>
              <template v-else>
                <div class="doc-toolbar">
                  <div class="doc-toolbar-info">
                    <strong>{{ selectedKb.name }}</strong>
                    <span class="doc-toolbar-sub">
                      {{ selectedKb.kbCode }} ·
                      {{
                        t('kb.chunkParamsLabel', {
                          size: selectedKb.chunkSize,
                          overlap: selectedKb.chunkOverlap
                        })
                      }}
                    </span>
                  </div>
                  <a-space v-if="canManage">
                    <a-button
                      size="small"
                      @click="openTextModal"
                    >
                      {{ t('kb.addTextDoc') }}
                    </a-button>
                    <a-button
                      size="small"
                      type="primary"
                      :loading="uploadingFile"
                      @click="triggerFilePicker"
                    >
                      {{ t('kb.uploadFile') }}
                    </a-button>
                    <input
                      ref="fileInputRef"
                      type="file"
                      accept=".md,.markdown,.txt,.pdf,.docx,.html,.htm,.json,.csv"
                      style="display: none"
                      @change="handleFileSelected"
                    />
                  </a-space>
                </div>

                <PageState
                  v-if="docLoadError"
                  :error="true"
                  :message="docLoadError"
                  :retry-label="t('common.retry')"
                  @retry="selectedKbId !== null && loadDocuments(selectedKbId)"
                />

                <a-table
                  v-else
                  table-layout-fixed
                  :data="documents"
                  :loading="loadingDocs"
                  :pagination="false"
                  row-key="id"
                  size="small"
                >
                  <template #columns>
                    <a-table-column
                      :title="t('kb.docTitle')"
                      ellipsis
                      tooltip
                    >
                      <template #cell="{ record }">
                        <button
                          type="button"
                          class="table-detail-link"
                          @click="openDocDetails(record)"
                        >
                          {{ record.title }}
                        </button>
                      </template>
                    </a-table-column>
                    <a-table-column
                      :title="t('kb.docStatus')"
                      :width="120"
                    >
                      <template #cell="{ record }">
                        <a-tooltip
                          v-if="record.errorMessage"
                          :content="record.errorMessage"
                        >
                          <a-tag :color="docStatusColor(record.status)">
                            {{ record.status }}
                          </a-tag>
                        </a-tooltip>
                        <a-tag
                          v-else
                          :color="docStatusColor(record.status)"
                        >
                          {{ record.status }}
                        </a-tag>
                      </template>
                    </a-table-column>
                    <a-table-column
                      :title="t('kb.chunkCount')"
                      data-index="chunkCount"
                      :width="90"
                    />
                  </template>
                </a-table>
              </template>
            </a-tab-pane>

            <a-tab-pane
              v-if="canSearch"
              key="search"
              :title="t('kb.tabSearchTest')"
            >
              <div class="search-panel">
                <a-space
                  direction="vertical"
                  fill
                  size="medium"
                >
                  <div class="search-controls">
                    <a-input-search
                      v-model="searchQuery"
                      :placeholder="t('kb.searchTestPlaceholder')"
                      :loading="searching"
                      search-button
                      @search="handleSearchTest"
                      @press-enter="handleSearchTest"
                    />
                    <a-space style="margin-top: 8px">
                      <span>{{ t('kb.searchScopeLabel') }}:</span>
                      <a-select
                        v-model="searchKbIds"
                        multiple
                        allow-clear
                        :placeholder="t('kb.searchScopeAll')"
                        style="width: 280px"
                        size="small"
                      >
                        <a-option
                          v-for="kb in knowledgeBases"
                          :key="kb.id"
                          :value="kb.id"
                          :label="kb.name"
                        />
                      </a-select>
                      <span>TopK:</span>
                      <a-input-number
                        v-model="searchTopK"
                        :min="1"
                        :max="15"
                        size="small"
                        style="width: 80px"
                      />
                      <a-checkbox v-model="searchUseRerank">{{ t('kb.useRerank') }}</a-checkbox>
                    </a-space>
                  </div>

                  <div
                    v-if="searchResult"
                    class="search-result-meta"
                  >
                    <a-tag color="arcoblue">{{ searchResult.engine }}</a-tag>
                    <span>
                      {{
                        t('kb.searchResultSummary', {
                          count: searchResult.hits.length,
                          ms: searchResult.latencyMs
                        })
                      }}
                    </span>
                  </div>

                  <div
                    v-if="searchResult && searchResult.hits.length === 0"
                    class="kb-empty-pane"
                  >
                    {{ t('kb.searchNoHits') }}
                  </div>

                  <div
                    v-for="hit in searchResult?.hits ?? []"
                    :key="`${hit.documentId}-${hit.chunkId}`"
                    class="hit-card"
                  >
                    <div class="hit-header">
                      <a-space size="small">
                        <a-tag color="purple">[{{ hit.index }}]</a-tag>
                        <strong>{{ hit.documentTitle }}</strong>
                        <a-tag size="small">{{ hit.knowledgeBaseName }}</a-tag>
                        <span
                          v-if="hit.sectionTitle"
                          class="hit-section"
                        >
                          # {{ hit.sectionTitle }}
                        </span>
                      </a-space>
                      <a-tag
                        color="green"
                        size="small"
                      >
                        {{ t('kb.scoreLabel') }}: {{ hit.score.toFixed(3) }}
                      </a-tag>
                    </div>
                    <div class="hit-snippet">{{ hit.snippet }}</div>
                  </div>
                </a-space>
              </div>
            </a-tab-pane>
          </a-tabs>
        </PageCard>
      </section>
    </div>

    <!-- 文档详情抽屉 -->
    <DetailsDrawer
      v-model:visible="docDetailsVisible"
      :title="t('kb.docDetailsTitle')"
    >
      <template v-if="selectedDoc">
        <a-descriptions
          :column="1"
          layout="vertical"
          size="small"
          bordered
        >
          <a-descriptions-item :label="t('kb.docTitle')">
            {{ selectedDoc.title }}
          </a-descriptions-item>
          <a-descriptions-item :label="t('kb.fileName')">
            {{ selectedDoc.fileName || '-' }}
          </a-descriptions-item>
          <a-descriptions-item :label="t('kb.docStatus')">
            <a-tag :color="docStatusColor(selectedDoc.status)">
              {{ selectedDoc.status }}
            </a-tag>
            <div
              v-if="selectedDoc.errorMessage"
              style="margin-top: 4px; color: rgb(var(--danger-6)); font-size: 12px"
            >
              {{ selectedDoc.errorMessage }}
            </div>
          </a-descriptions-item>
          <a-descriptions-item :label="t('kb.chunkCount')">
            {{ selectedDoc.chunkCount }}
          </a-descriptions-item>
        </a-descriptions>

        <a-space
          wrap
          class="detail-actions"
        >
          <a-button
            size="small"
            type="text"
            @click="openChunksFromDocDetails(selectedDoc)"
          >
            {{ t('kb.previewChunks') }}
          </a-button>
          <a-button
            v-if="canManage"
            size="small"
            type="text"
            :loading="reindexingId === selectedDoc.id"
            @click="handleReindex(selectedDoc.id)"
          >
            {{ t('kb.reindex') }}
          </a-button>
          <a-button
            v-if="canManage"
            size="small"
            type="text"
            status="danger"
            @click="confirmDeleteDoc(selectedDoc)"
          >
            {{ t('common.delete') }}
          </a-button>
        </a-space>
      </template>
    </DetailsDrawer>

    <!-- 新建 / 编辑知识库抽屉 -->
    <a-drawer
      v-model:visible="kbModalVisible"
      :title="editingKbId === null ? t('kb.createTitle') : t('kb.editTitle')"
      width="min(600px, 100vw)"
      unmount-on-close
    >
      <a-form
        :model="kbForm"
        layout="vertical"
      >
        <a-row :gutter="16">
          <a-col :span="12">
            <a-form-item
              :label="t('kb.kbCode')"
              required
            >
              <a-input
                v-model="kbForm.kbCode"
                :disabled="editingKbId !== null"
                placeholder="e.g. it-security-policy"
              />
            </a-form-item>
          </a-col>
          <a-col :span="12">
            <a-form-item
              :label="t('kb.kbName')"
              required
            >
              <a-input
                v-model="kbForm.name"
                :placeholder="t('kb.kbNamePlaceholder')"
              />
            </a-form-item>
          </a-col>
        </a-row>

        <a-form-item :label="t('kb.kbDesc')">
          <a-textarea
            v-model="kbForm.description"
            :auto-size="{ minRows: 2, maxRows: 4 }"
            :placeholder="t('kb.kbDescPlaceholder')"
          />
        </a-form-item>

        <a-row :gutter="16">
          <a-col :span="12">
            <a-form-item :label="t('kb.visibilityScope')">
              <a-select v-model="kbForm.visibilityScope">
                <a-option value="ALL_AI_USERS">{{ t('kb.scopeAll') }}</a-option>
                <a-option value="PERMISSION_REQUIRED">{{ t('kb.scopePermission') }}</a-option>
                <a-option value="OWNER_ONLY">{{ t('kb.scopeOwner') }}</a-option>
              </a-select>
            </a-form-item>
          </a-col>
          <a-col :span="12">
            <a-form-item
              v-if="kbForm.visibilityScope === 'PERMISSION_REQUIRED'"
              :label="t('kb.requiredPermission')"
              required
            >
              <a-input
                v-model="kbForm.requiredPermission"
                placeholder="e.g. MGR:user:list"
              />
            </a-form-item>
          </a-col>
        </a-row>

        <a-row :gutter="16">
          <a-col :span="12">
            <a-form-item :label="t('kb.embeddingModel')">
              <a-select
                v-model="kbForm.embeddingModelId"
                allow-clear
                :placeholder="t('kb.useDefaultModel')"
              >
                <a-option
                  v-for="m in embeddingModels"
                  :key="m.id"
                  :value="m.id"
                  :label="`${m.name} (${m.modelName})`"
                />
              </a-select>
            </a-form-item>
          </a-col>
          <a-col :span="12">
            <a-form-item :label="t('kb.rerankModel')">
              <a-select
                v-model="kbForm.rerankModelId"
                allow-clear
                :placeholder="t('kb.useDefaultModel')"
              >
                <a-option
                  v-for="m in rerankModels"
                  :key="m.id"
                  :value="m.id"
                  :label="`${m.name} (${m.modelName})`"
                />
              </a-select>
            </a-form-item>
          </a-col>
        </a-row>

        <a-row :gutter="16">
          <a-col :span="8">
            <a-form-item :label="t('kb.chunkSize')">
              <a-input-number
                v-model="kbForm.chunkSize"
                :min="100"
                :max="4000"
              />
            </a-form-item>
          </a-col>
          <a-col :span="8">
            <a-form-item :label="t('kb.chunkOverlap')">
              <a-input-number
                v-model="kbForm.chunkOverlap"
                :min="0"
                :max="1000"
              />
            </a-form-item>
          </a-col>
          <a-col :span="8">
            <a-form-item :label="t('common.status')">
              <a-switch v-model="kbForm.enabled" />
            </a-form-item>
          </a-col>
        </a-row>
      </a-form>
      <template #footer>
        <a-space>
          <a-button @click="kbModalVisible = false">{{ t('common.cancel') }}</a-button>
          <a-button
            type="primary"
            :loading="savingKb"
            @click="handleSaveKb"
          >
            {{ t('common.save') }}
          </a-button>
        </a-space>
      </template>
    </a-drawer>

    <!-- 在线粘贴文本/Markdown 抽屉 -->
    <a-drawer
      v-model:visible="textModalVisible"
      :title="t('kb.addTextDoc')"
      width="min(640px, 100vw)"
      unmount-on-close
    >
      <a-form
        :model="textForm"
        layout="vertical"
      >
        <a-form-item
          :label="t('kb.docTitle')"
          required
        >
          <a-input
            v-model="textForm.title"
            :placeholder="t('kb.docTitlePlaceholder')"
          />
        </a-form-item>
        <a-form-item
          :label="t('kb.docContent')"
          required
        >
          <a-textarea
            v-model="textForm.content"
            :auto-size="{ minRows: 8, maxRows: 16 }"
            :placeholder="t('kb.docContentPlaceholder')"
          />
        </a-form-item>
      </a-form>
      <template #footer>
        <a-space>
          <a-button @click="textModalVisible = false">{{ t('common.cancel') }}</a-button>
          <a-button
            type="primary"
            :loading="savingTextDoc"
            @click="handleSaveTextDoc"
          >
            {{ t('common.save') }}
          </a-button>
        </a-space>
      </template>
    </a-drawer>

    <!-- 切片预览抽屉 -->
    <a-drawer
      v-model:visible="chunksDrawerVisible"
      :title="t('kb.chunksDrawerTitle', { title: activeDocTitle })"
      width="min(640px, 100vw)"
      :footer="false"
      unmount-on-close
    >
      <a-spin
        :loading="loadingChunks"
        style="width: 100%"
      >
        <div
          v-if="chunks.length === 0 && !loadingChunks"
          class="kb-empty-pane"
        >
          {{ t('common.empty') }}
        </div>
        <div
          v-for="ch in chunks"
          :key="ch.id"
          class="chunk-item"
        >
          <div class="chunk-item-head">
            <a-space size="small">
              <a-tag
                size="small"
                color="arcoblue"
              >
                #{{ ch.chunkIndex + 1 }}
              </a-tag>
              <strong v-if="ch.sectionTitle">{{ ch.sectionTitle }}</strong>
            </a-space>
            <span class="chunk-tokens">
              ~{{ ch.tokenEstimate }} tokens
              <template v-if="ch.embeddingDim"> · vec {{ ch.embeddingDim }}d</template>
            </span>
          </div>
          <div class="chunk-item-body">{{ ch.content }}</div>
        </div>
      </a-spin>
    </a-drawer>
  </PageContainer>
</template>

<script setup lang="ts">
import { Message, Modal } from '@arco-design/web-vue'
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import {
  DetailsDrawer,
  PageCard,
  PageContainer,
  PageHeader,
  PageState
} from '@baosys/common-ui/components'
import {
  createKnowledgeBase,
  createTextKnowledgeDocument,
  deleteKnowledgeBase,
  deleteKnowledgeDocument,
  listKnowledgeBases,
  listKnowledgeChunks,
  listKnowledgeDocuments,
  reindexKnowledgeDocument,
  searchKnowledgeBases,
  updateKnowledgeBase,
  uploadKnowledgeDocumentFile
} from '@/api/knowledge'
import { listModels } from '@/api/model'
import { useLatestRequest } from '@/composables/useLatestRequest'
import { useAuthStore } from '@/store/auth'
import type {
  KnowledgeBaseItem,
  KnowledgeChunkItem,
  KnowledgeDocumentItem,
  KnowledgeDocumentStatus,
  KnowledgeSearchResult,
  KnowledgeVisibilityScope
} from '@/types/knowledge'
import type { ModelProvider } from '@/types/model'
import { formatActionError } from '@/utils/error'

const { t } = useI18n()
const auth = useAuthStore()
const kbLatest = useLatestRequest()
const docLatest = useLatestRequest()
const chunksLatest = useLatestRequest()

const canManage = computed(() => auth.currentUser?.permissions.includes('AI:kb:manage') === true)
const canSearch = computed(() => auth.currentUser?.permissions.includes('AI:kb:search') === true)

const keyword = ref('')
const loadingKbs = ref(false)
const kbLoadError = ref('')
const knowledgeBases = ref<KnowledgeBaseItem[]>([])
const selectedKbId = ref<number | null>(null)
const activeTab = ref('docs')

const embeddingModels = ref<ModelProvider[]>([])
const rerankModels = ref<ModelProvider[]>([])

const loadingDocs = ref(false)
const docLoadError = ref('')
const documents = ref<KnowledgeDocumentItem[]>([])
const uploadingFile = ref(false)
const reindexingId = ref<number | null>(null)
const fileInputRef = ref<HTMLInputElement | null>(null)

const kbModalVisible = ref(false)
const savingKb = ref(false)
const editingKbId = ref<number | null>(null)
const kbForm = reactive({
  kbCode: '',
  name: '',
  description: '',
  embeddingModelId: undefined as number | undefined,
  rerankModelId: undefined as number | undefined,
  chunkSize: 600,
  chunkOverlap: 100,
  visibilityScope: 'ALL_AI_USERS' as KnowledgeVisibilityScope,
  requiredPermission: '',
  enabled: true
})

const textModalVisible = ref(false)
const savingTextDoc = ref(false)
const textForm = reactive({
  title: '',
  content: ''
})

const chunksDrawerVisible = ref(false)
const activeDocTitle = ref('')
const loadingChunks = ref(false)
const chunks = ref<KnowledgeChunkItem[]>([])
const docDetailsVisible = ref(false)
const selectedDoc = ref<KnowledgeDocumentItem | null>(null)

const openDocDetails = (doc: KnowledgeDocumentItem): void => {
  selectedDoc.value = doc
  docDetailsVisible.value = true
}

const openChunksFromDocDetails = (doc: KnowledgeDocumentItem): void => {
  docDetailsVisible.value = false
  void openChunksDrawer(doc)
}

const searchQuery = ref('')
const searchKbIds = ref<number[]>([])
const searchTopK = ref(5)
const searchUseRerank = ref(true)
const searching = ref(false)
const searchResult = ref<KnowledgeSearchResult | null>(null)

const selectedKb = computed(
  () => knowledgeBases.value.find((k) => k.id === selectedKbId.value) ?? null
)

const scopeColor = (scope: KnowledgeVisibilityScope): string => {
  if (scope === 'PERMISSION_REQUIRED') return 'orange'
  if (scope === 'OWNER_ONLY') return 'purple'
  return 'arcoblue'
}

const scopeLabel = (scope: KnowledgeVisibilityScope, perm: string | null): string => {
  if (scope === 'PERMISSION_REQUIRED')
    return perm ? `${t('kb.scopePermShort')}: ${perm}` : t('kb.scopePermShort')
  if (scope === 'OWNER_ONLY') return t('kb.scopeOwner')
  return t('kb.scopeAll')
}

const docStatusColor = (status: KnowledgeDocumentStatus): string => {
  if (status === 'READY') return 'green'
  if (status === 'FAILED') return 'red'
  if (status === 'INDEXING') return 'arcoblue'
  return 'orange'
}

const formatErr = (error: unknown): string => formatActionError(error, t)

const loadModelsForSelect = async (): Promise<void> => {
  try {
    const [emb, rerank] = await Promise.all([
      listModels({ modelType: 'EMBEDDING', page: 0, size: 50 }),
      listModels({ modelType: 'RERANK', page: 0, size: 50 })
    ])
    if (!kbLatest.isAlive()) return
    embeddingModels.value = emb.items
    rerankModels.value = rerank.items
  } catch {
    // Non-fatal if user lacks AI:model:list.
  }
}

const loadKnowledgeBases = async (): Promise<void> => {
  const reqId = kbLatest.begin()
  loadingKbs.value = true
  kbLoadError.value = ''
  try {
    const list = await listKnowledgeBases(keyword.value.trim() || undefined)
    if (!kbLatest.isCurrent(reqId)) return
    knowledgeBases.value = list
    if (list.length > 0 && !list.some((k) => k.id === selectedKbId.value)) {
      selectedKbId.value = list[0].id
      await loadDocuments(list[0].id)
    } else if (list.length === 0) {
      selectedKbId.value = null
      documents.value = []
      docLoadError.value = ''
    }
  } catch (error) {
    if (!kbLatest.isCurrent(reqId)) return
    kbLoadError.value = formatErr(error)
  } finally {
    if (kbLatest.isCurrent(reqId)) loadingKbs.value = false
  }
}

let docsPollTimer: ReturnType<typeof setTimeout> | null = null

const stopDocsPolling = (): void => {
  if (docsPollTimer !== null) {
    clearTimeout(docsPollTimer)
    docsPollTimer = null
  }
}

const scheduleDocsPollingIfNeeded = (kbId: number): void => {
  stopDocsPolling()
  const hasInFlight = documents.value.some((d) => d.status === 'INDEXING' || d.status === 'PENDING')
  if (!hasInFlight) return
  docsPollTimer = setTimeout(async () => {
    if (selectedKbId.value !== kbId) return
    try {
      const refreshed = await listKnowledgeDocuments(kbId)
      if (selectedKbId.value !== kbId) return
      documents.value = refreshed
      if (refreshed.some((d) => d.status === 'INDEXING' || d.status === 'PENDING')) {
        scheduleDocsPollingIfNeeded(kbId)
      } else {
        void loadKnowledgeBases()
      }
    } catch {
      // Non-fatal: stop polling on transient failure; user can manually refresh.
    }
  }, 2500)
}

const loadDocuments = async (kbId: number): Promise<void> => {
  stopDocsPolling()
  const reqId = docLatest.begin()
  loadingDocs.value = true
  docLoadError.value = ''
  try {
    const list = await listKnowledgeDocuments(kbId)
    if (!docLatest.isCurrent(reqId) || selectedKbId.value !== kbId) return
    documents.value = list
    scheduleDocsPollingIfNeeded(kbId)
  } catch (error) {
    if (!docLatest.isCurrent(reqId)) return
    docLoadError.value = formatErr(error)
  } finally {
    if (docLatest.isCurrent(reqId)) loadingDocs.value = false
  }
}

const selectKb = (id: number): void => {
  selectedKbId.value = id
  void loadDocuments(id)
}

const openCreateKb = (): void => {
  editingKbId.value = null
  kbForm.kbCode = ''
  kbForm.name = ''
  kbForm.description = ''
  kbForm.embeddingModelId = undefined
  kbForm.rerankModelId = undefined
  kbForm.chunkSize = 600
  kbForm.chunkOverlap = 100
  kbForm.visibilityScope = 'ALL_AI_USERS'
  kbForm.requiredPermission = ''
  kbForm.enabled = true
  kbModalVisible.value = true
}

const openEditKb = (kb: KnowledgeBaseItem): void => {
  editingKbId.value = kb.id
  kbForm.kbCode = kb.kbCode
  kbForm.name = kb.name
  kbForm.description = kb.description
  kbForm.embeddingModelId = kb.embeddingModelId ?? undefined
  kbForm.rerankModelId = kb.rerankModelId ?? undefined
  kbForm.chunkSize = kb.chunkSize
  kbForm.chunkOverlap = kb.chunkOverlap
  kbForm.visibilityScope = kb.visibilityScope
  kbForm.requiredPermission = kb.requiredPermission ?? ''
  kbForm.enabled = kb.enabled
  kbModalVisible.value = true
}

const handleSaveKb = async (): Promise<void> => {
  if (!kbForm.name.trim() || (editingKbId.value === null && !kbForm.kbCode.trim())) {
    Message.warning(t('kb.requiredFieldsHint'))
    return
  }
  savingKb.value = true
  try {
    if (editingKbId.value === null) {
      const created = await createKnowledgeBase({
        kbCode: kbForm.kbCode.trim(),
        name: kbForm.name.trim(),
        description: kbForm.description.trim(),
        embeddingModelId: kbForm.embeddingModelId ?? null,
        rerankModelId: kbForm.rerankModelId ?? null,
        chunkSize: kbForm.chunkSize,
        chunkOverlap: kbForm.chunkOverlap,
        visibilityScope: kbForm.visibilityScope,
        requiredPermission: kbForm.requiredPermission.trim() || null,
        enabled: kbForm.enabled
      })
      selectedKbId.value = created.id
    } else {
      await updateKnowledgeBase(editingKbId.value, {
        name: kbForm.name.trim(),
        description: kbForm.description.trim(),
        embeddingModelId: kbForm.embeddingModelId ?? null,
        rerankModelId: kbForm.rerankModelId ?? null,
        chunkSize: kbForm.chunkSize,
        chunkOverlap: kbForm.chunkOverlap,
        visibilityScope: kbForm.visibilityScope,
        requiredPermission: kbForm.requiredPermission.trim() || null,
        enabled: kbForm.enabled
      })
    }
    Message.success(t('common.saveSuccess'))
    kbModalVisible.value = false
    await loadKnowledgeBases()
  } catch (error) {
    Message.error(formatErr(error))
  } finally {
    savingKb.value = false
  }
}

const confirmDeleteKb = (kb: KnowledgeBaseItem): void => {
  Modal.confirm({
    title: t('common.confirmDeleteTitle'),
    content: t('kb.deleteKbConfirm', { name: kb.name }),
    okButtonProps: { status: 'danger' },
    onBeforeOk: async () => {
      try {
        await deleteKnowledgeBase(kb.id)
        if (!kbLatest.isAlive()) return false
        Message.success(t('common.deleteSuccess'))
        await loadKnowledgeBases()
        return true
      } catch (error) {
        if (kbLatest.isAlive()) Message.error(formatErr(error))
        return false
      }
    }
  })
}

const openTextModal = (): void => {
  textForm.title = ''
  textForm.content = ''
  textModalVisible.value = true
}

const handleSaveTextDoc = async (): Promise<void> => {
  if (!selectedKbId.value || !textForm.title.trim() || !textForm.content.trim()) {
    Message.warning(t('kb.requiredFieldsHint'))
    return
  }
  savingTextDoc.value = true
  try {
    await createTextKnowledgeDocument(selectedKbId.value, {
      title: textForm.title.trim(),
      content: textForm.content
    })
    Message.success(t('common.saveSuccess'))
    textModalVisible.value = false
    await Promise.all([loadDocuments(selectedKbId.value), loadKnowledgeBases()])
  } catch (error) {
    Message.error(formatErr(error))
  } finally {
    savingTextDoc.value = false
  }
}

const triggerFilePicker = (): void => {
  fileInputRef.value?.click()
}

const handleFileSelected = async (event: Event): Promise<void> => {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file || !selectedKbId.value) return

  uploadingFile.value = true
  try {
    const uploaded = await uploadKnowledgeDocumentFile(selectedKbId.value, file)
    if (uploaded.status === 'INDEXING' || uploaded.status === 'PENDING') {
      Message.info(t('kb.uploadAsyncHint'))
    } else {
      Message.success(t('kb.uploadSuccess'))
    }
    await Promise.all([loadDocuments(selectedKbId.value), loadKnowledgeBases()])
  } catch (error) {
    Message.error(formatErr(error))
  } finally {
    uploadingFile.value = false
  }
}

const handleReindex = async (docId: number): Promise<void> => {
  if (!selectedKbId.value) return
  reindexingId.value = docId
  try {
    const updated = await reindexKnowledgeDocument(selectedKbId.value, docId)
    if (updated.status === 'INDEXING' || updated.status === 'PENDING') {
      Message.info(t('kb.reindexAsyncHint'))
    } else {
      Message.success(t('kb.reindexSuccess'))
    }
    await Promise.all([loadDocuments(selectedKbId.value), loadKnowledgeBases()])
  } catch (error) {
    Message.error(formatErr(error))
  } finally {
    reindexingId.value = null
  }
}

const confirmDeleteDoc = (doc: KnowledgeDocumentItem): void => {
  if (!selectedKbId.value) return
  const kbId = selectedKbId.value
  Modal.confirm({
    title: t('common.confirmDeleteTitle'),
    content: t('kb.deleteDocConfirm', { title: doc.title }),
    okButtonProps: { status: 'danger' },
    onBeforeOk: async () => {
      try {
        await deleteKnowledgeDocument(kbId, doc.id)
        if (!docLatest.isAlive()) return false
        Message.success(t('common.deleteSuccess'))
        if (selectedDoc.value?.id === doc.id) {
          docDetailsVisible.value = false
          selectedDoc.value = null
        }
        await Promise.all([loadDocuments(kbId), loadKnowledgeBases()])
        return true
      } catch (error) {
        if (docLatest.isAlive()) Message.error(formatErr(error))
        return false
      }
    }
  })
}

const openChunksDrawer = async (doc: KnowledgeDocumentItem): Promise<void> => {
  if (!selectedKbId.value) return
  const reqId = chunksLatest.begin()
  activeDocTitle.value = doc.title
  chunksDrawerVisible.value = true
  loadingChunks.value = true
  try {
    const list = await listKnowledgeChunks(selectedKbId.value, doc.id, 100)
    if (!chunksLatest.isCurrent(reqId)) return
    chunks.value = list
  } catch (error) {
    if (chunksLatest.isCurrent(reqId)) Message.error(formatErr(error))
  } finally {
    if (chunksLatest.isCurrent(reqId)) loadingChunks.value = false
  }
}

const handleSearchTest = async (): Promise<void> => {
  const q = searchQuery.value.trim()
  if (!q) return
  searching.value = true
  try {
    searchResult.value = await searchKnowledgeBases({
      query: q,
      knowledgeBaseIds: searchKbIds.value.length > 0 ? searchKbIds.value : undefined,
      topK: searchTopK.value,
      useRerank: searchUseRerank.value
    })
  } catch (error) {
    Message.error(formatErr(error))
  } finally {
    searching.value = false
  }
}

onMounted(() => {
  void loadKnowledgeBases()
  void loadModelsForSelect()
})

onBeforeUnmount(() => {
  stopDocsPolling()
})
</script>

<style scoped>
.kb-layout {
  display: grid;
  grid-template-columns: 320px minmax(0, 1fr);
  gap: 16px;
  align-items: start;
}

.kb-sidebar {
  background-color: var(--color-bg-2);
  border: 1px solid var(--color-border-2);
  border-radius: 8px;
  padding: 12px;
}

.kb-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
  max-height: calc(100vh - 260px);
  overflow-y: auto;
}

.kb-card {
  padding: 10px 12px;
  border-radius: 6px;
  border: 1px solid var(--color-border-2);
  cursor: pointer;
  transition: all 0.15s ease;
}

.kb-card:hover {
  border-color: rgb(var(--primary-5));
}

.kb-card.active {
  border-color: rgb(var(--primary-6));
  background-color: var(--color-primary-light-1);
}

.kb-card-top {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 6px;
}

.kb-card-name {
  font-weight: 600;
  color: var(--color-text-1);
}

.kb-card-meta {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 6px;
  gap: 6px;
  flex-wrap: wrap;
}

.kb-stat {
  font-size: 12px;
  color: var(--color-text-3);
}

.kb-card-desc {
  font-size: 12px;
  color: var(--color-text-2);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.kb-card-actions {
  display: flex;
  justify-content: flex-end;
  margin-top: 4px;
}

.doc-toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 12px;
  gap: 12px;
  flex-wrap: wrap;
}

.doc-toolbar-sub {
  margin-left: 8px;
  font-size: 12px;
  color: var(--color-text-3);
}

.kb-empty,
.kb-empty-pane {
  padding: 36px 16px;
  text-align: center;
  color: var(--color-text-3);
}

.search-result-meta {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  color: var(--color-text-2);
}

.hit-card {
  border: 1px solid var(--color-border-2);
  border-radius: 8px;
  padding: 12px;
  background-color: var(--color-fill-1);
}

.hit-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 8px;
  gap: 8px;
  flex-wrap: wrap;
}

.hit-section {
  font-size: 12px;
  color: var(--color-text-3);
}

.hit-snippet {
  font-size: 13px;
  color: var(--color-text-1);
  white-space: pre-wrap;
  line-height: 1.6;
}

.chunk-item {
  border: 1px solid var(--color-border-2);
  border-radius: 6px;
  padding: 10px 12px;
  margin-bottom: 10px;
}

.chunk-item-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 6px;
}

.chunk-tokens {
  font-size: 12px;
  color: var(--color-text-3);
}

.chunk-item-body {
  font-size: 13px;
  white-space: pre-wrap;
  line-height: 1.6;
}
</style>
