interface LocalizedName {
  [locale: string]: string
}

export interface SystemDefinition {
  uiBaseUrl: string
  homePath: string
  systemType: string
  name: LocalizedName
  permissions: Array<{ code: string; name: LocalizedName }>
}
