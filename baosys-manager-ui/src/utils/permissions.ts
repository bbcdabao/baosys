/**
 * 按当前系统目录成员从扁平权限中派生系统入口，仅用于展示和表单分组；接口权限不隐式授予入口。
 */
export const systemTypesFromPermissions = (
  permissions: readonly string[],
  knownSystems: readonly string[]
): string[] => {
  const catalogTypes = new Set(knownSystems)
  return [...new Set(permissions.filter((permission) => catalogTypes.has(permission)))].sort()
}

export const utf8ByteLength = (value: string): number => new TextEncoder().encode(value).length

export const MAX_PASSWORD_UTF8_BYTES = 72
export const MIN_PASSWORD_LENGTH = 8
