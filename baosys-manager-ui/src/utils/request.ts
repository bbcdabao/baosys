import { AxiosError } from 'axios'
import emitter from '@/event-bus'
import { createRequests, reportFailure } from '@baosys/common-ui/request'
import { changeLogin, refreshLogin, LoginExpiredError } from './authCoordinator'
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
  csrfPath: '/api/baosys-manager/csrf',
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
export const { get, post, put, remove } = requests
export const invalidateRequests = requests.invalidate
export const logout = (): Promise<void> =>
  changeLogin('logout', () =>
    requests.perform<void>({ method: 'POST', url: authPrefix + '/logout', data: {} }, true)
  ).catch(reportFailure)
export const login = (username: string, password: string, redirectUrl?: string) =>
  changeLogin('login', () =>
    requests.perform<{ redirectUrl: string }>(
      { method: 'POST', url: authPrefix + '/login', data: { username, password, redirectUrl } },
      true
    )
  ).catch(reportFailure)
