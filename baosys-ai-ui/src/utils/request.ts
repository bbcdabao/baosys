import { AxiosError } from 'axios'
import { refreshLogin, LoginExpiredError } from '@baosys/common-ui/authCoordinator'
import { createRequests } from '@baosys/common-ui/request'
import { AI_CSRF_PATH, BROWSER_AUTH_PREFIX, MANAGER_CSRF_PATH } from '@/constants/api'
import emitter from '@/event-bus'

export {
  RequestError,
  UnauthorizedRequestError,
  ForbiddenRequestError,
  RequestTimeoutError,
  ServiceUnavailableError,
  InvalidResponseError,
  RequestFailedError
} from '@baosys/common-ui/request'

const requests = createRequests({
  csrfPath: AI_CSRF_PATH,
  authCsrfPath: MANAGER_CSRF_PATH,
  authPrefix: BROWSER_AUTH_PREFIX,
  async recoverSession(sent, assertActive) {
    try {
      await refreshLogin(
        sent,
        async () => {
          assertActive()
          try {
            await requests.perform<void>(
              { method: 'POST', url: `${BROWSER_AUTH_PREFIX}/refresh`, data: {} },
              true
            )
          } catch (failure) {
            assertActive()
            throw failure
          }
          assertActive()
        },
        (failure) => failure instanceof AxiosError && failure.response?.status === 401
      )
    } catch (failure) {
      assertActive()
      if (failure instanceof LoginExpiredError) emitter.emit('go-login')
      throw failure
    }
  }
})

export const { get, post, put, remove } = requests
export const invalidateRequests = requests.invalidate
