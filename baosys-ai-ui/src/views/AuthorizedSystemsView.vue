<template>
  <AuthorizedSystems
    :systems="catalog.systems"
    :permissions="auth.currentUser?.permissions ?? []"
    :permission-label="catalog.permissionLabel"
    :labels="labels"
  />
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import { AuthorizedSystems, describeSystemCatalog } from '@baosys/common-ui/pages'
import { useAuthStore } from '@/store/auth'

const { t, locale } = useI18n()
const auth = useAuthStore()
const catalog = computed(() => describeSystemCatalog(auth.systems, locale.value))
const labels = computed(() => ({
  title: t('user.authorizedSystems'),
  empty: t('user.noSystemAccess'),
  entryOnly: t('user.entryOnly'),
  hint: t('user.systemAccessHint')
}))
</script>
