import { onUnmounted } from 'vue'

export function useLatestRequest() {
  let latestId = 0
  let disposed = false

  onUnmounted(() => {
    disposed = true
    latestId++
  })

  const begin = (): number => ++latestId
  const isCurrent = (id: number): boolean => !disposed && id === latestId
  const isAlive = (): boolean => !disposed

  return { begin, isCurrent, isAlive }
}
