import * as api from '@/utils/request'
import { createUser } from '@/api/user'
import { reportFailure } from '@baosys/common-ui/request'

const harness = { api, createUser, reportFailure }

declare global {
  interface Window {
    requestHarness: typeof harness
  }
}

window.requestHarness = harness
