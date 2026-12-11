/**
 * 由根目录 baosys-systems.yml 声明、后端校验的业务系统标识。
 */
export type SystemType = string

export interface UserSummary {
  id: number
  name: string
  permissions: string[]
  defaultSystemType: SystemType
  enabled: boolean
  status: boolean
}

export interface UserCreateRequest {
  name: string
  pass: string
  permissions: string[]
  defaultSystemType: SystemType
  enabled: boolean
}

export interface UserUpdateRequest {
  id: number
  pass: string
  permissions: string[]
  defaultSystemType: SystemType
  enabled: boolean
}
