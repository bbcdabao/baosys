import { computed } from 'vue'
import { createI18n, useI18n } from 'vue-i18n'
import enUS from '@arco-design/web-vue/es/locale/lang/en-us'
import zhCN from '@arco-design/web-vue/es/locale/lang/zh-cn'
import { AccountChangedError, AuthTimeoutError, LoginExpiredError } from '../authCoordinator'
import { readPreference, writePreference } from '../preferences/storage'
import {
  ForbiddenRequestError,
  InvalidResponseError,
  RequestError,
  RequestFailedError,
  RequestTimeoutError,
  ServiceUnavailableError,
  UnauthorizedRequestError
} from '../request'

export type AppLocale = 'zh-CN' | 'en-US'
export const LOCALE_STORAGE_KEY = 'baosys-locale'
export const localeOptions = [
  { value: 'zh-CN', label: '中文' },
  { value: 'en-US', label: 'English' }
]
export const isAppLocale = (value: unknown): value is AppLocale =>
  value === 'zh-CN' || value === 'en-US'
const commonMessages = {
  'zh-CN': {
    expandSidebar: '展开菜单',
    collapseSidebar: '收起菜单',
    language: '语言',
    light: '亮色模式',
    dark: '暗黑模式',
    fullscreen: '进入全屏',
    exitFullscreen: '退出全屏',
    fullscreenUnavailable: '无法切换全屏，请检查浏览器是否支持或允许全屏',
    logout: '退出登录',
    errorUnauthorized: '凭据无效或登录已过期，请重新登录',
    errorForbidden: '无权限执行此操作，请检查权限或刷新后重试',
    errorTimeout: '请求超时，请稍后重试',
    errorUnavailable: '服务暂不可用，请稍后重试',
    errorInvalidResponse: '服务响应格式异常，请稍后重试',
    errorRequestFailed: '请求失败，请稍后重试',
    errorAccountChanged: '当前登录账号已变更，请重试',
    errorLoginExpired: '登录已过期，请重新登录',
    errorAuthTimeout: '认证操作超时，请重试'
  },
  'en-US': {
    expandSidebar: 'Expand sidebar',
    collapseSidebar: 'Collapse sidebar',
    language: 'Language',
    light: 'Light mode',
    dark: 'Dark mode',
    fullscreen: 'Enter fullscreen',
    exitFullscreen: 'Exit fullscreen',
    fullscreenUnavailable:
      'Unable to toggle fullscreen. Check whether your browser supports and allows it.',
    logout: 'Sign out',
    errorUnauthorized: UnauthorizedRequestError.defaultMessage,
    errorForbidden: ForbiddenRequestError.defaultMessage,
    errorTimeout: RequestTimeoutError.defaultMessage,
    errorUnavailable: ServiceUnavailableError.defaultMessage,
    errorInvalidResponse: InvalidResponseError.defaultMessage,
    errorRequestFailed: RequestFailedError.defaultMessage,
    errorAccountChanged: AccountChangedError.defaultMessage,
    errorLoginExpired: LoginExpiredError.defaultMessage,
    errorAuthTimeout: AuthTimeoutError.defaultMessage
  }
}
type Messages = Record<string, unknown> & {
  common?: Record<string, unknown>
}
let detachLocaleStorageSync: (() => void) | null = null

export function createAppI18n(
  messages: Record<AppLocale, Messages>,
  legacyLocale?: () => AppLocale | undefined
) {
  const saved = readPreference(LOCALE_STORAGE_KEY)
  const locale = isAppLocale(saved)
    ? saved
    : (legacyLocale?.() ?? (navigator.language.toLowerCase().startsWith('zh') ? 'zh-CN' : 'en-US'))
  document.documentElement.lang = locale
  const i18n = createI18n({
    legacy: false,
    locale,
    fallbackLocale: 'zh-CN',
    messages: {
      'zh-CN': {
        ...messages['zh-CN'],
        common: { ...commonMessages['zh-CN'], ...messages['zh-CN'].common }
      },
      'en-US': {
        ...messages['en-US'],
        common: { ...commonMessages['en-US'], ...messages['en-US'].common }
      }
    }
  })

  if (typeof window !== 'undefined') {
    detachLocaleStorageSync?.()
    const syncFromStorage = (event: StorageEvent) => {
      if (event.key !== LOCALE_STORAGE_KEY && event.key !== null) return
      const next = readPreference(LOCALE_STORAGE_KEY)
      if (!isAppLocale(next) || i18n.global.locale.value === next) return
      i18n.global.locale.value = next
      document.documentElement.lang = next
    }
    window.addEventListener('storage', syncFromStorage)
    detachLocaleStorageSync = () => window.removeEventListener('storage', syncFromStorage)
  }

  return i18n
}
/** Call in setup, using the application's installed i18n instance. */
export function useLocale() {
  const { locale: currentLocale } = useI18n({ useScope: 'global' })
  const locale = computed<AppLocale>({
    get: () => (isAppLocale(currentLocale.value) ? currentLocale.value : 'zh-CN'),
    set: (value) => {
      if (!isAppLocale(value)) return
      currentLocale.value = value
      writePreference(LOCALE_STORAGE_KEY, value)
      document.documentElement.lang = value
    }
  })
  const arcoLocale = computed(() => (locale.value === 'zh-CN' ? zhCN : enUS))
  return { locale, arcoLocale }
}

export type ErrorTranslator = (key: string) => string

/** Format request and auth exceptions into localized user-facing messages while preferring server messages. */
export function formatErrorMessage(error: unknown, t: ErrorTranslator, fallback?: string): string {
  if (error instanceof AccountChangedError) return t('common.errorAccountChanged')
  if (error instanceof LoginExpiredError) return t('common.errorLoginExpired')
  if (error instanceof AuthTimeoutError) return t('common.errorAuthTimeout')
  if (error instanceof RequestError) {
    if (error.fromServer) return error.message
    if (error instanceof UnauthorizedRequestError) return t('common.errorUnauthorized')
    if (error instanceof ForbiddenRequestError) return t('common.errorForbidden')
    if (error instanceof RequestTimeoutError) return t('common.errorTimeout')
    if (error instanceof ServiceUnavailableError) return t('common.errorUnavailable')
    if (error instanceof InvalidResponseError) return t('common.errorInvalidResponse')
    if (error instanceof RequestFailedError) return t('common.errorRequestFailed')
    if (error.message.trim()) return error.message
  }
  if (error instanceof Error && error.message.trim()) return error.message
  return fallback ?? t('common.errorUnavailable')
}
