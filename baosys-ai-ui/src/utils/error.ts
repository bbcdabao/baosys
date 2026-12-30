import { formatErrorMessage } from '@baosys/common-ui/i18n'
import { RequestError } from '@/utils/request'

type TranslateFn = (key: string, named?: Record<string, unknown>) => string

export function formatActionError(error: unknown, t: TranslateFn): string {
  const base = formatErrorMessage(error, t, t('common.serviceUnavailable'))
  if (error instanceof RequestError && error.traceId) {
    return `${base} (${t('common.traceIdLabel')}: ${error.traceId})`
  }
  return base
}
