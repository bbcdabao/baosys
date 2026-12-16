import * as api from '@/utils/request'
import { createUser } from '@/api/user'
import {
  AccountChangedError,
  AuthTimeoutError,
  LoginExpiredError
} from '@baosys/common-ui/authCoordinator'
import { createAppI18n, formatErrorMessage } from '@baosys/common-ui/i18n'
import { createRequests, reportFailure } from '@baosys/common-ui/request'

const harness = {
  api,
  createUser,
  createRequests,
  reportFailure,
  createAppI18n,
  formatErrorMessage,
  AccountChangedError,
  LoginExpiredError,
  AuthTimeoutError
}

declare global {
  interface Window {
    requestHarness: typeof harness
  }
}

window.requestHarness = harness
