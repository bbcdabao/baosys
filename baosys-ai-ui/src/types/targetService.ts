export type TargetAuthMode = 'USER_JWT_PASSTHROUGH' | 'STATIC_HEADER' | 'NONE'

export type TargetRouteMode = 'STATIC_URL' | 'SERVICE_DISCOVERY'

export type TargetResponseProtocol = 'BAOSYS_STANDARD' | 'HTTP_STATUS_ONLY' | 'CUSTOM_SUCCESS_CODE'

export interface TargetService {
  id: number
  serviceCode: string
  name: string
  systemCode: string
  routeMode: TargetRouteMode
  baseUrl: string | null
  discoveryServiceId: string | null
  discoveryScheme: string
  contextPath: string | null
  displayEndpoint: string
  defaultAuthMode: TargetAuthMode
  hasStaticHeaders: boolean
  staticHeadersMask: Record<string, string>
  responseProtocol: TargetResponseProtocol
  successCodes: string | null
  allowedPathPrefixes: string[]
  healthCheckPath: string | null
  description: string | null
  timeoutMs: number
  enabled: boolean
  createdBy: number
  createdAt: string
  updatedAt: string
}

export interface CreateTargetServicePayload {
  serviceCode: string
  name: string
  systemCode: string
  routeMode?: TargetRouteMode
  baseUrl?: string | null
  discoveryServiceId?: string | null
  discoveryScheme?: string | null
  contextPath?: string | null
  defaultAuthMode?: TargetAuthMode
  staticHeaders?: Record<string, string> | null
  responseProtocol?: TargetResponseProtocol
  successCodes?: string | null
  allowedPathPrefixes?: string[] | null
  healthCheckPath?: string | null
  description?: string | null
  timeoutMs?: number
  enabled?: boolean
}

export interface UpdateTargetServicePayload {
  name: string
  systemCode: string
  routeMode?: TargetRouteMode
  baseUrl?: string | null
  discoveryServiceId?: string | null
  discoveryScheme?: string | null
  contextPath?: string | null
  defaultAuthMode?: TargetAuthMode
  staticHeaders?: Record<string, string> | null
  clearStaticHeaders?: boolean
  responseProtocol?: TargetResponseProtocol
  successCodes?: string | null
  allowedPathPrefixes?: string[] | null
  healthCheckPath?: string | null
  description?: string | null
  timeoutMs?: number
  enabled?: boolean
}

export interface TargetServiceTestResult {
  reachable: boolean
  routeMode: TargetRouteMode
  resolvedTarget: string
  discoveredInstanceCount: number | null
  httpStatus: number | null
  latencyMs: number
  message: string
}

export interface DiscoveredServiceItem {
  serviceId: string
  instanceCount: number
  suggestedSystemCode: string | null
  suggestedContextPath: string | null
  suggestedScheme: string | null
}

export interface DiscoveredServicesResponse {
  discoveryAvailable: boolean
  services: DiscoveredServiceItem[]
}

export interface SystemInvocationStat {
  targetSystemCode: string
  totalCalls: number
  successCalls: number
  failedCalls: number
  successRate: number
  avgLatencyMs: number
  maxLatencyMs: number
  totalPromptTokens: number
  totalCompletionTokens: number
  lastCalledAt: string | null
}

export interface InvocationAuditStats {
  days: number
  totalCalls: number
  successCalls: number
  failedCalls: number
  successRate: number
  avgLatencyMs: number
  totalPromptTokens: number
  totalCompletionTokens: number
  systems: SystemInvocationStat[]
}
