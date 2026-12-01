import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import { useAuthStore } from '@/store/auth'
import type { SystemDefinition } from '@/types/system'
import { systemHomeUrl } from '@/utils/systemHomeUrl'

export const useSystemCatalog = () => {
  const { locale } = useI18n()
  const auth = useAuthStore()
  const systems = computed(() => auth.systems)
  const systemTypes = computed(() => systems.value.map((system) => system.systemType))
  const label = (names: SystemDefinition['name'] | undefined, fallback: string): string =>
    names?.[locale.value] || fallback
  const systemOptions = computed(() =>
    systems.value.map((system) => ({
      value: system.systemType,
      homeUrl: systemHomeUrl(system.uiBaseUrl, system.homePath),
      label: label(system.name, system.systemType)
    }))
  )
  const systemLabel = (type: string): string =>
    label(systems.value.find((system) => system.systemType === type)?.name, type)
  const permissionOptionsFor = (type: string) =>
    (systems.value.find((system) => system.systemType === type)?.permissions || []).map(
      (permission) => ({ code: permission.code, label: label(permission.name, permission.code) })
    )
  const permissionLabel = (code: string): string => {
    const system = systems.value.find((item) => item.systemType === code)
    if (system) {
      return label(system.name, code)
    }
    const permission = systems.value
      .flatMap((system) => system.permissions)
      .find((permission) => permission.code === code)
    return permission ? label(permission.name, code) : code
  }
  return { systemTypes, systemOptions, systemLabel, permissionOptionsFor, permissionLabel }
}
