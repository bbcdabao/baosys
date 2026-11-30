import { onScopeDispose, ref, shallowRef } from 'vue'

/** Keep data, failure and loading tied to the newest request within this component's lifetime. */
export function useLatestRequest<T>(load: () => Promise<T>) {
  const data = shallowRef<T>()
  const failure = shallowRef<unknown>()
  const loading = ref(false)
  let sequence = 0
  let active = true
  onScopeDispose(() => {
    active = false
    sequence++
  })

  const execute = async (): Promise<void> => {
    if (!active) return
    const current = ++sequence
    failure.value = undefined
    loading.value = true
    try {
      const result = await load()
      if (current === sequence) data.value = result
    } catch (error) {
      if (current === sequence) failure.value = error
    } finally {
      if (current === sequence) loading.value = false
    }
  }

  return { data, failure, loading, execute }
}
