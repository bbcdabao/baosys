import { computed, ref, shallowRef } from 'vue'
import { defineStore } from 'pinia'

import { logout as logoutApi } from '@/api/auth'
import { getCurrentUser } from '@/api/user'
import { getSystemCatalog } from '@/api/system'
import emitter from '@/event-bus'
import type { CurrentUser } from '@/types/auth'
import type { SystemDefinition } from '@/types/system'
import { AccountChangedError, LoginExpiredError } from '@/utils/authCoordinator'
import { invalidateRequests, RequestError } from '@/utils/request'

type SessionState = 'idle' | 'checking' | 'ready' | 'error' | 'expired'

export const useAuthStore = defineStore('auth', () => {
  const snapshot = shallowRef<{ user: CurrentUser; systems: SystemDefinition[] } | null>(null)
  const state = ref<SessionState>('idle')
  const failure = shallowRef<unknown>()
  const currentUser = computed(() => snapshot.value?.user ?? null)
  const systems = computed(() => snapshot.value?.systems ?? [])
  const isAuthenticated = computed(() => state.value === 'ready')
  let restorePromise: Promise<CurrentUser> | null = null
  let generation = 0

  const clearSession = (next: 'idle' | 'expired' = 'idle'): void => {
    generation++
    invalidateRequests()
    restorePromise = null
    snapshot.value = null
    failure.value = undefined
    state.value = next
  }

  const restoreSession = (force = false): Promise<CurrentUser> => {
    if (restorePromise) return restorePromise
    if (!force && isAuthenticated.value && currentUser.value)
      return Promise.resolve(currentUser.value)

    const started = ++generation
    invalidateRequests()
    state.value = 'checking'
    failure.value = undefined
    const assertCurrent = (): void => {
      if (started !== generation) throw new AccountChangedError()
    }
    // Only publish the user and catalog together; a failed recheck keeps a display-only snapshot.
    restorePromise = getCurrentUser()
      .then(async (user) => {
        assertCurrent()
        const catalog = await getSystemCatalog()
        assertCurrent()
        snapshot.value = { user, systems: catalog }
        state.value = 'ready'
        return user
      })
      .catch((error: unknown) => {
        if (started === generation) {
          if (
            error instanceof LoginExpiredError ||
            (error instanceof RequestError && error.status === 401)
          ) {
            clearSession('expired')
            emitter.emit('go-login')
          } else {
            failure.value = error
            state.value = 'error'
          }
        }
        throw error
      })
      .finally(() => {
        if (started === generation) restorePromise = null
      })
    return restorePromise
  }

  const logout = async (): Promise<void> => {
    await logoutApi()
    clearSession()
  }

  return {
    currentUser,
    systems,
    state,
    failure,
    isAuthenticated,
    restoreSession,
    clearSession,
    logout
  }
})
