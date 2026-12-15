export type TargetAuthMode = 'USER_JWT_PASSTHROUGH' | 'STATIC_HEADER' | 'NONE'

export interface TargetService {
  id: number
  serviceCode: string
  name: string
  systemCode: string
  baseUrl: string
  defaultAuthMode: TargetAuthMode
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
  baseUrl: string
  defaultAuthMode?: TargetAuthMode
  timeoutMs?: number
  enabled?: boolean
}

export interface UpdateTargetServicePayload {
  name: string
  systemCode: string
  baseUrl: string
  defaultAuthMode?: TargetAuthMode
  timeoutMs?: number
  enabled?: boolean
}
