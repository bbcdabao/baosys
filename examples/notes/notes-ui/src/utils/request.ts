import { AxiosError } from 'axios'
import { refreshLogin, LoginExpiredError } from '@baosys/common-ui/authCoordinator'
import { createRequests } from '@baosys/common-ui/request'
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

const authPrefix = '/api/baosys-manager/v1/browser-auth'

const requests = createRequests({
  csrfPath: '/api/baosys-notes/csrf',
  authCsrfPath: '/api/baosys-manager/csrf',
  authPrefix,
  async recoverSession(sent, assertActive) {
    try {
      await refreshLogin(
        sent,
        async () => {
          assertActive()
          try {
            await requests.perform<void>(
              { method: 'POST', url: authPrefix + '/refresh', data: {} },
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

export const { get, post } = requests
export const invalidateRequests = requests.invalidate
