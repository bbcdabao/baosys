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

/** Lightweight request-sequence guard for views managing multiple custom async operations. */
export function useRequestSequence() {
  let latestId = 0
  let disposed = false

  onScopeDispose(() => {
    disposed = true
    latestId++
  })

  const begin = (): number => ++latestId
  const isCurrent = (id: number): boolean => !disposed && id === latestId
  const isAlive = (): boolean => !disposed

  return { begin, isCurrent, isAlive }
}
