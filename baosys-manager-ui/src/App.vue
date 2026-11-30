<template>
  <a-config-provider :locale="arcoLocale">
    <router-view />
  </a-config-provider>
</template>

<script setup lang="ts">
import { onMounted, onUnmounted } from 'vue'

import { useLocale } from '@/composables/useLocale'
import emitter from '@/event-bus'
import { router } from '@/router'
import { useAuthStore } from '@/store/auth'
import { goToManagerLogin } from '@/utils/loginRedirect'
import { onAccountChange } from '@/utils/authCoordinator'

const authStore = useAuthStore()
const { arcoLocale } = useLocale()

const goLogin = (): void => {
  authStore.clearSession('expired')
  goToManagerLogin(window.location.href, (path) => {
    void router.push(path)
  })
}

// Cookies are shared across ports; recheck identity when returning to an already-open Manager tab.
const checkIdentity = async (): Promise<void> => {
  if (
    document.visibilityState !== 'visible' ||
    router.currentRoute.value.meta.public ||
    !router.currentRoute.value.matched.length
  ) {
    return
  }
  try {
    await authStore.restoreSession(true)
  } catch {
    // The protected layout renders the store's recoverable error; confirmed expiry goes to login.
  }
}
onMounted(() => document.addEventListener('visibilitychange', checkIdentity))

const stopAccountChanges = onAccountChange((version) => {
  const expired = version.lastOperation === 'logout' || version.lastOperation === 'invalid'
  authStore.clearSession(expired ? 'expired' : 'idle')
  if (router.currentRoute.value.meta.public) return
  if (expired) goLogin()
  else void checkIdentity()
})
emitter.on('go-login', goLogin)
onUnmounted(() => {
  stopAccountChanges()
  emitter.off('go-login', goLogin)
  document.removeEventListener('visibilitychange', checkIdentity)
})
</script>
