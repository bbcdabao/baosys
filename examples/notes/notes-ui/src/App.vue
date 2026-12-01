<template>
  <a-config-provider :locale="arcoLocale">
    <router-view />
  </a-config-provider>
</template>

<script setup lang="ts">
import { onMounted, onUnmounted } from 'vue'
import { useLocale } from '@baosys/common-ui/i18n'
import { onAccountChange } from '@baosys/common-ui/authCoordinator'
import emitter from '@/event-bus'
import { router } from '@/router'
import { useAuthStore } from '@/store/auth'
import { goToManagerLogin } from '@/utils/loginRedirect'

const authStore = useAuthStore()
const { arcoLocale } = useLocale()

const goLogin = (): void => {
  authStore.clearSession('expired')
  goToManagerLogin(window.location.href)
}

const checkIdentity = async (): Promise<void> => {
  if (document.visibilityState !== 'visible' || !router.currentRoute.value.matched.length) {
    return
  }
  try {
    await authStore.restoreSession(true)
  } catch {
    // DemoLayout displays recoverable errors; confirmed expiry emits go-login.
  }
}

onMounted(() => document.addEventListener('visibilitychange', checkIdentity))

const stopAccountChanges = onAccountChange((version) => {
  const expired = version.lastOperation === 'logout' || version.lastOperation === 'invalid'
  authStore.clearSession(expired ? 'expired' : 'idle')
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
