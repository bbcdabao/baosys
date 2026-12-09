<template>
  <PageContainer>
    <PageHeader :description="t('notes.description')">
      <template #actions>
        <a-button
          :loading="loading"
          @click="loadNotes"
        >
          {{ t('common.refresh') }}
        </a-button>
      </template>
    </PageHeader>

    <PageCard
      v-if="canCreate"
      :bordered="false"
    >
      <a-form
        :model="form"
        layout="vertical"
        @submit-success="submitNote"
      >
        <a-form-item
          field="title"
          :label="t('notes.fieldTitle')"
          :rules="[{ required: true, message: t('notes.titleRequired') }]"
        >
          <a-input
            v-model="form.title"
            :max-length="120"
            :placeholder="t('notes.fieldTitlePlaceholder')"
          />
        </a-form-item>
        <a-form-item
          field="content"
          :label="t('notes.fieldContent')"
        >
          <a-textarea
            v-model="form.content"
            :max-length="2000"
            :placeholder="t('notes.fieldContentPlaceholder')"
          />
        </a-form-item>
        <a-alert
          v-if="submitError"
          type="error"
          data-testid="note-submit-error"
          class="error-banner"
        >
          <div>{{ submitError.message }}</div>
          <div
            v-if="submitError.code || submitError.traceId"
            class="error-meta"
          >
            <span
              v-if="submitError.code"
              data-testid="note-error-code"
              >{{ submitError.code }}</span
            >
            <span
              v-if="submitError.traceId"
              data-testid="note-error-trace-id"
              >{{ submitError.traceId }}</span
            >
          </div>
        </a-alert>
        <a-button
          type="primary"
          html-type="submit"
          data-testid="note-create-submit"
          :loading="submitting"
        >
          {{ t('common.create') }}
        </a-button>
      </a-form>
    </PageCard>

    <PageCard :bordered="false">
      <PageState
        v-if="loadFailure !== undefined"
        error
        :message="loadErrorMessage"
        :retry-label="t('common.retry')"
        @retry="loadNotes"
      />
      <PageState
        v-else-if="loading && notes.length === 0"
        loading
        :message="t('auth.checking')"
      />
      <PageState
        v-else-if="notes.length === 0"
        :message="t('common.empty')"
      />
      <a-list
        v-else
        :bordered="false"
        data-testid="notes-list"
      >
        <a-list-item
          v-for="note in notes"
          :key="note.id"
          data-testid="note-item"
        >
          <a-list-item-meta
            :title="note.title"
            :description="note.content"
          />
          <template #extra>
            <span class="owner-meta">{{ t('notes.ownerLabel') }}: {{ note.ownerAccountId }}</span>
          </template>
        </a-list-item>
      </a-list>
    </PageCard>
  </PageContainer>
</template>

<script setup lang="ts">
import { computed, onMounted, onScopeDispose, reactive, ref, shallowRef } from 'vue'
import { useI18n } from 'vue-i18n'
import { Message } from '@arco-design/web-vue'
import '@arco-design/web-vue/es/message/style/css.js'
import { PageContainer, PageHeader, PageCard, PageState } from '@baosys/common-ui/components'
import { formatErrorMessage } from '@baosys/common-ui/i18n'
import { createNote, listNotes, type NoteItem } from '@/api/notes'
import { useAuthStore } from '@/store/auth'
import { RequestError } from '@/utils/request'

const { t } = useI18n()
const auth = useAuthStore()

let active = true
let requestSeq = 0
onScopeDispose(() => {
  active = false
  requestSeq++
})

const notes = ref<NoteItem[]>([])
const loading = ref(false)
const loadFailure = shallowRef<unknown>()
const loadErrorMessage = computed(() =>
  loadFailure.value !== undefined
    ? formatErrorMessage(loadFailure.value, t, t('common.serviceUnavailable'))
    : ''
)
const submitting = ref(false)
const submitFailure = shallowRef<unknown>()
const submitError = computed(() => {
  const error = submitFailure.value
  if (error === undefined) return null
  const message = formatErrorMessage(error, t, t('common.serviceUnavailable'))
  return error instanceof RequestError
    ? { message, code: error.code, traceId: error.traceId }
    : { message }
})
const form = reactive({ title: '', content: '' })

const canCreate = computed(
  () => auth.currentUser?.permissions.includes('DEMO:note:create') === true
)

const loadNotes = async (): Promise<void> => {
  const seq = ++requestSeq
  loading.value = true
  loadFailure.value = undefined
  try {
    const items = await listNotes()
    if (!active || seq !== requestSeq) return
    notes.value = items
  } catch (error) {
    if (!active || seq !== requestSeq) return
    loadFailure.value = error
  } finally {
    if (active && seq === requestSeq) loading.value = false
  }
}

const submitNote = async (): Promise<void> => {
  if (submitting.value || !active || !auth.isAuthenticated) return
  submitting.value = true
  submitFailure.value = undefined
  try {
    await createNote({ title: form.title, content: form.content })
    if (!active || !auth.isAuthenticated) return
    form.title = ''
    form.content = ''
    Message.success(t('notes.created'))
    await loadNotes()
  } catch (error) {
    if (!active || !auth.isAuthenticated) return
    submitFailure.value = error
  } finally {
    if (active) submitting.value = false
  }
}

onMounted(loadNotes)
</script>

<style scoped>
.error-banner {
  margin-bottom: 16px;
}
.error-meta {
  display: flex;
  gap: 12px;
  margin-top: 4px;
  font-size: 12px;
  font-family: monospace;
}
.owner-meta {
  color: var(--color-text-3);
  font-size: 12px;
}
</style>
