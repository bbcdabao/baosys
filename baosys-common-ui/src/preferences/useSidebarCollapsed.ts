import { computed, ref } from 'vue'
import { readPreference, writePreference } from './storage'

export const SIDEBAR_COLLAPSED_STORAGE_KEY = 'baosys-sidebar-collapsed'

const preferredCollapsed = (): boolean => readPreference(SIDEBAR_COLLAPSED_STORAGE_KEY) === 'true'
const state = ref<boolean>(preferredCollapsed())

// Storage events synchronize other documents on this origin without echo writes.
window.addEventListener('storage', (event) => {
  if (event.key === SIDEBAR_COLLAPSED_STORAGE_KEY || event.key === null) {
    state.value = preferredCollapsed()
  }
})

export const useSidebarCollapsed = () => {
  const collapsed = computed<boolean>({
    get: () => state.value,
    set: (value) => {
      state.value = value
      writePreference(SIDEBAR_COLLAPSED_STORAGE_KEY, String(value))
    }
  })
  return { collapsed }
}
