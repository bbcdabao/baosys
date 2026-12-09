<template>
  <PageContainer>
    <PageHeader :description="t('session.description')">
      <template #actions>
        <a-popconfirm
          v-if="exactUserId && canKick"
          :content="t('session.kickAllConfirm')"
          @ok="kickAll"
        >
          <a-button status="danger">{{ t('session.kickAll') }}</a-button>
        </a-popconfirm>
      </template>
    </PageHeader>

    <PageCard :bordered="false">
      <FilterToolbar
        :model="filters"
        layout="inline"
        class="filter-form"
      >
        <a-form-item
          field="userName"
          :label="t('session.userName')"
        >
          <a-input
            v-model="filters.userName"
            allow-clear
            :placeholder="t('session.userNamePlaceholder')"
            @press-enter="search"
          />
        </a-form-item>
        <a-form-item>
          <a-space>
            <a-button
              type="primary"
              :loading="loading"
              @click="search"
            >
              <template #icon><icon-search /></template>
              {{ t('common.query') }}
            </a-button>
            <a-button @click="reset">{{ t('common.reset') }}</a-button>
          </a-space>
        </a-form-item>
      </FilterToolbar>

      <PageState
        v-if="loadFailure"
        error
        :message="errorMessage(loadFailure)"
        :retry-label="t('common.retry')"
        @retry="loadSessions"
      />
      <ManagementTable
        v-else
        table-layout-fixed
        row-key="id"
        :columns="columns"
        :data="sessions"
        :loading="loading"
        :pagination="pagination"
        @page-change="changePage"
      >
        <template #userName="{ record }">
          <button
            class="table-detail-link"
            :aria-label="`${t('common.details')}: ${record.userName}`"
            @click="openDetails(record)"
          >
            {{ record.userName }}
          </button>
        </template>
        <template #loginAt="{ record }">{{ formatTime(record.loginAt) }}</template>
        <template #expiresAt="{ record }">{{ formatTime(record.expiresAt) }}</template>
      </ManagementTable>
    </PageCard>
    <DetailsDrawer
      v-model:visible="detailsVisible"
      :title="t('session.detailsTitle')"
      :footer="false"
      unmount-on-close
    >
      <div
        v-if="selectedSession"
        class="record-details"
      >
        <a-descriptions
          :column="1"
          layout="vertical"
          bordered
        >
          <a-descriptions-item :label="t('session.userName')">{{
            selectedSession.userName
          }}</a-descriptions-item>
          <a-descriptions-item :label="t('user.systemType')"
            ><a-space wrap
              ><a-tag
                v-for="type in systemTypesFromPermissions(selectedSession.permissions, systemTypes)"
                :key="type"
                >{{ systemLabel(type) }}</a-tag
              ></a-space
            ></a-descriptions-item
          >
          <a-descriptions-item :label="t('session.client')">{{
            selectedSession.loginClient
          }}</a-descriptions-item>
          <a-descriptions-item :label="t('session.loginAt')">{{
            formatTime(selectedSession.loginAt)
          }}</a-descriptions-item>
          <a-descriptions-item :label="t('session.expiresAt')">{{
            formatTime(selectedSession.expiresAt)
          }}</a-descriptions-item>
        </a-descriptions>
        <a-popconfirm
          v-if="canKick"
          :content="t('session.kickConfirm')"
          @ok="kickOne(selectedSession)"
        >
          <a-button
            type="text"
            status="danger"
            size="small"
          >
            {{ t('session.kick') }}
          </a-button>
        </a-popconfirm>
      </div>
    </DetailsDrawer>
  </PageContainer>
</template>

<script setup lang="ts">
import ManagementTable from '@/components/user/ManagementTable.vue'
import {
  PageContainer,
  PageHeader,
  PageCard,
  FilterToolbar,
  DetailsDrawer,
  PageState
} from '@baosys/common-ui/components'
import { formatErrorMessage } from '@baosys/common-ui/i18n'
import type { TableColumnData } from '@arco-design/web-vue'
import { Message } from '@arco-design/web-vue'
import '@arco-design/web-vue/es/message/style/css.js'
import { computed, onScopeDispose, reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRoute, useRouter } from 'vue-router'

import { listLoginSessions } from '@/api/loginSession'
import { kickAllLoginClients, kickLoginClient } from '@/api/user'
import { useSystemCatalog } from '@/composables/useSystemCatalog'
import { useLatestRequest } from '@/composables/useLatestRequest'
import { systemTypesFromPermissions } from '@/utils/permissions'
import { useLocale } from '@/composables/useLocale'
import { useAuthStore } from '@/store/auth'
import type { LoginSession } from '@/types/loginSession'

const { t } = useI18n()
const { systemTypes, systemLabel } = useSystemCatalog()
const { locale } = useLocale()
const route = useRoute()
const router = useRouter()
const authStore = useAuthStore()
let active = true
onScopeDispose(() => {
  active = false
})
const detailsVisible = ref(false)
const selectedSession = ref<LoginSession | null>(null)
const openDetails = (record: LoginSession): void => {
  selectedSession.value = record
  detailsVisible.value = true
}
const currentPage = ref(1)
const pageSize = 20
const exactUserId = ref<number>()
const exactUserName = ref('')
const filters = reactive({ userName: '' })
const {
  data,
  failure: loadFailure,
  loading,
  execute: loadSessions
} = useLatestRequest(() =>
  listLoginSessions(exactUserId.value, filters.userName.trim(), currentPage.value - 1, pageSize)
)
const sessions = computed(() => data.value?.items ?? [])
const total = computed(() => data.value?.total ?? 0)

const canKick = computed(
  () => authStore.currentUser?.permissions.includes('MGR:user:session:kick') === true
)
const columns = computed<TableColumnData[]>(() => [
  { title: t('session.userName'), slotName: 'userName' },
  { title: t('session.loginAt'), slotName: 'loginAt' },
  { title: t('session.expiresAt'), slotName: 'expiresAt' }
])
const pagination = computed(() => ({
  current: currentPage.value,
  pageSize,
  total: total.value,
  showTotal: true
}))

const errorMessage = (error: unknown): string =>
  formatErrorMessage(error, t, t('common.serviceUnavailable'))

const formatTime = (value: string): string =>
  new Intl.DateTimeFormat(locale.value, {
    dateStyle: 'medium',
    timeStyle: 'medium'
  }).format(new Date(value))

const syncFromRoute = async (): Promise<void> => {
  const userId = Number(route.query.userId)
  exactUserId.value = Number.isSafeInteger(userId) && userId > 0 ? userId : undefined
  exactUserName.value = typeof route.query.userName === 'string' ? route.query.userName : ''
  filters.userName = exactUserName.value
  currentPage.value = 1
  await loadSessions()
}

const search = async (): Promise<void> => {
  const normalized = filters.userName.trim()
  const keepExactUser = exactUserId.value && normalized === exactUserName.value
  await router.replace({
    name: 'login-management',
    query: keepExactUser
      ? { userId: String(exactUserId.value), userName: exactUserName.value }
      : normalized
        ? { userName: normalized }
        : {}
  })
}

const reset = async (): Promise<void> => {
  await router.replace({ name: 'login-management' })
}

const changePage = async (page: number): Promise<void> => {
  currentPage.value = page
  await loadSessions()
}

const kickOne = async (session: LoginSession): Promise<void> => {
  if (!active || !authStore.isAuthenticated) return
  try {
    await kickLoginClient(session.userId, session.id)
    if (!active || !authStore.isAuthenticated) return
    detailsVisible.value = false
    // 删除当前页唯一记录时先回退，避免停留在空页。
    if (sessions.value.length === 1 && currentPage.value > 1) {
      currentPage.value--
    }
    Message.success(t('session.kicked'))
    await loadSessions()
  } catch (error) {
    if (active && authStore.isAuthenticated) Message.error(errorMessage(error))
  }
}

const kickAll = async (): Promise<void> => {
  if (!exactUserId.value || !active || !authStore.isAuthenticated) {
    return
  }
  try {
    await kickAllLoginClients(exactUserId.value)
    if (!active || !authStore.isAuthenticated) return
    detailsVisible.value = false
    currentPage.value = 1
    Message.success(t('session.kickedAll'))
    await loadSessions()
  } catch (error) {
    if (active && authStore.isAuthenticated) Message.error(errorMessage(error))
  }
}

// URL 是筛选状态的唯一来源，菜单无 query 导航会可靠地恢复“全部登录”。
watch(
  () => route.fullPath,
  () => {
    if (route.name === 'login-management') void syncFromRoute()
  },
  { immediate: true }
)
</script>

<style scoped>
.filter-form :deep(.arco-input-wrapper) {
  width: 260px;
}
</style>
