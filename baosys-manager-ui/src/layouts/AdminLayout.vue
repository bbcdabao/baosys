<template>
  <RoutedAdminLayout
    system-permission="MGR"
    :can="can"
    :user-name="auth.currentUser?.displayName"
    :sign-out="goToManagerSignOut"
    app-short-name="B"
  >
    <router-view v-if="auth.isAuthenticated && allowed" />
    <PageState
      v-else
      :loading="auth.state !== 'error'"
      :error="auth.state === 'error'"
      :message="message"
      :retry-label="t('common.retry')"
      @retry="restore"
    />
  </RoutedAdminLayout>
</template>
<script setup lang="ts">
import { computed, onMounted, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRoute, useRouter } from 'vue-router'
import { PageState } from '@baosys/common-ui/components'
import { formatErrorMessage } from '@baosys/common-ui/i18n'
import { RoutedAdminLayout } from '@baosys/common-ui/layout'

import { useAuthStore } from '@/store/auth'
import { goToManagerSignOut } from '@/utils/loginRedirect'
const auth = useAuthStore()
const { t } = useI18n()
const route = useRoute()
const router = useRouter()
const can = (permission: string) => auth.currentUser?.permissions.includes(permission) === true
const allowed = computed(
  () =>
    route.name === 'authorized-systems' ||
    (can('MGR') && (!route.meta.requiredPermission || can(String(route.meta.requiredPermission))))
)
const message = computed(() =>
  auth.state === 'error'
    ? formatErrorMessage(auth.failure, t, t('auth.checkFailed'))
    : t('auth.checking')
)
const restore = async (): Promise<void> => {
  try {
    await auth.restoreSession()
  } catch {
    // PageState owns this failure; do not also toast or abort the target navigation.
  }
}
watch(
  () => auth.isAuthenticated && !allowed.value,
  (denied) => {
    if (denied) void router.replace({ name: 'authorized-systems' })
  },
  { immediate: true }
)
onMounted(restore)
</script>
