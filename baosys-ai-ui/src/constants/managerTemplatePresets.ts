import type { SaveApiTemplatePayload } from '@/types/template'

export type ManagerTemplatePreset = Omit<SaveApiTemplatePayload, 'targetServiceId'> & {
  templateCode: string
}

export const MANAGER_TEMPLATE_PRESETS: ManagerTemplatePreset[] = [
  {
    templateCode: 'MGR_USER_LIST',
    name: '查询后台用户列表',
    targetSystemCode: 'MGR',
    intentDescription: '查询 BaoSys 后台管理系统中的用户账号列表，可按用户名或子系统编码筛选',
    sampleUtterances: ['帮我查一下后台有哪些用户', '查一下名字里带 admin 的账号', '列出所有用户'],
    requiredPermission: 'MGR:user:list',
    httpMethod: 'GET',
    pathTemplate: '/api/baosys-manager/v1/users',
    queryTemplate: {
      name: '{{name}}',
      systemType: '{{systemType}}',
      page: '{{page}}',
      size: '{{size}}'
    },
    headersTemplate: {},
    bodyTemplate: '',
    authMode: 'USER_JWT_PASSTHROUGH',
    collectionStrategy: 'AUTO_SMART',
    riskLevel: 'READ',
    confirmRequired: false,
    confirmPromptTemplate: '',
    errorRecoveryRules: [],
    responseExtractPath: '$.data',
    replyMode: 'LLM_SUMMARY',
    answerPrompt: '请用简洁口语播报查询到的用户总数，以及前几名用户的名称、启用状态与默认子系统。',
    directReplyTemplate: '',
    enabled: true,
    slots: [
      {
        slotKey: 'name',
        label: '用户名关键词',
        valueType: 'STRING',
        required: false,
        askOrder: 10,
        extractHint: '按用户名模糊筛选，如用户未提及则留空',
        promptQuestion: '需要按哪个用户名关键词筛选吗？',
        validation: {},
        defaultValue: null,
        sensitive: false,
        lookupConfig: null
      },
      {
        slotKey: 'systemType',
        label: '子系统编码',
        valueType: 'STRING',
        required: false,
        askOrder: 20,
        extractHint: '筛选拥有某子系统权限的用户，例如 MGR 或 AI',
        promptQuestion: '需要按子系统编码筛选吗？',
        validation: {},
        defaultValue: null,
        sensitive: false,
        lookupConfig: null
      },
      {
        slotKey: 'page',
        label: '页码',
        valueType: 'INTEGER',
        required: false,
        askOrder: 30,
        extractHint: '从 0 开始的页码',
        promptQuestion: '',
        validation: { min: 0 },
        defaultValue: 0,
        sensitive: false,
        lookupConfig: null
      },
      {
        slotKey: 'size',
        label: '每页条数',
        valueType: 'INTEGER',
        required: false,
        askOrder: 40,
        extractHint: '每页返回条数，默认 10',
        promptQuestion: '',
        validation: { min: 1, max: 200 },
        defaultValue: 10,
        sensitive: false,
        lookupConfig: null
      }
    ]
  },
  {
    templateCode: 'MGR_USER_CREATE',
    name: '创建后台账户（多轮引导工作流）',
    targetSystemCode: 'MGR',
    intentDescription:
      '在 BaoSys 后台管理系统创建一个新登录账户。若用户未提供完整信息，按槽位顺序引导反问账户名称、初始密码、默认登录子系统及权限集合，并在创建前二次确认。',
    sampleUtterances: ['帮我创建一个账户', '新建一个叫 zhangsan 的用户', '开一个测试账号'],
    requiredPermission: 'MGR:user:add',
    httpMethod: 'POST',
    pathTemplate: '/api/baosys-manager/v1/users',
    queryTemplate: {},
    headersTemplate: {},
    bodyTemplate:
      '{\n  "name": "{{name}}",\n  "pass": "{{pass}}",\n  "permissions": {{permissions}},\n  "enabled": {{enabled}},\n  "defaultSystemType": "{{defaultSystemType}}"\n}',
    authMode: 'USER_JWT_PASSTHROUGH',
    collectionStrategy: 'ONE_BY_ONE',
    riskLevel: 'WRITE',
    confirmRequired: true,
    confirmPromptTemplate:
      '即将创建新账户「{{name}}」，默认登录子系统为「{{defaultSystemType}}」，分配权限 {{permissions}}，启用状态 {{enabled}}，密码已安全加密录入。请问确认创建吗？',
    errorRecoveryRules: [
      {
        httpStatus: 409,
        bizCode: '',
        messageRegex: '',
        targetSlotKey: 'name',
        retryPrompt: '该账户名称已存在，请换一个新的账户名称。'
      }
    ],
    responseExtractPath: '$.data',
    replyMode: 'LLM_SUMMARY',
    answerPrompt: '请简短告知用户新账户已创建成功，并播报账户名和编号，切勿提及密码。',
    directReplyTemplate: '',
    enabled: true,
    slots: [
      {
        slotKey: 'name',
        label: '账户名称',
        valueType: 'STRING',
        required: true,
        askOrder: 10,
        extractHint: '提取新账户的登录用户名，最多 32 个字符',
        promptQuestion: '请问新账户的登录名称叫什么？（最多 32 个字符）',
        validation: {
          maxLength: 32,
          errorPrompt: '账户名称不能为空且不能超过 32 个字符，请重新告诉我。'
        },
        defaultValue: null,
        sensitive: false,
        lookupConfig: null
      },
      {
        slotKey: 'pass',
        label: '初始密码',
        valueType: 'PASSWORD',
        required: true,
        askOrder: 20,
        extractHint:
          '初始登录密码，至少 8 位且不超过 72 字节；属于敏感字段，请引导用户在安全输入框填写',
        promptQuestion: '请设置初始登录密码（至少 8 位），建议在下方安全输入框中填写。',
        validation: {
          minLength: 8,
          maxUtf8Bytes: 72,
          errorPrompt: '密码至少需要 8 个字符且不超过 72 字节，请重新设置。'
        },
        defaultValue: null,
        sensitive: true,
        lookupConfig: null
      },
      {
        slotKey: 'defaultSystemType',
        label: '默认子系统',
        valueType: 'ENUM',
        required: true,
        askOrder: 30,
        extractHint: '将“后台管理”映射为 MGR，“AI中台/语音助手”映射为 AI',
        promptQuestion: '请问该账户的默认登录子系统是什么？（可选：MGR 后台管理、AI 智能中台）',
        validation: {
          enumOptions: ['MGR', 'AI'],
          errorPrompt: '默认子系统必须为已注册编码（如 MGR 或 AI），请重新选择。'
        },
        defaultValue: null,
        sensitive: false,
        lookupConfig: null
      },
      {
        slotKey: 'permissions',
        label: '权限集合',
        valueType: 'STRING_ARRAY',
        required: true,
        askOrder: 40,
        extractHint:
          '提取权限编码数组，如仅 AI 助手为 ["AI","AI:chat:use"]，管理后台查看用户为 ["MGR","MGR:user:list"]',
        promptQuestion: '需要为该账户分配哪些权限？（例如仅使用 AI 助手，或授予后台管理权限）',
        validation: {},
        defaultValue: ['AI', 'AI:chat:use'],
        sensitive: false,
        lookupConfig: null
      },
      {
        slotKey: 'enabled',
        label: '是否启用',
        valueType: 'BOOLEAN',
        required: false,
        askOrder: 50,
        extractHint: '是否立即启用账户，默认 true',
        promptQuestion: '创建后是否立即启用该账户？',
        validation: {},
        defaultValue: true,
        sensitive: false,
        lookupConfig: null
      }
    ]
  },
  {
    templateCode: 'MGR_SESSION_LIST',
    name: '查看在线登录会话',
    targetSystemCode: 'MGR',
    intentDescription: '查询当前系统中活跃的登录会话列表，可按用户名或用户 ID 筛选',
    sampleUtterances: ['现在有谁在线', '查一下 admin 的登录会话', '查看在线会话列表'],
    requiredPermission: 'MGR:user:session:list',
    httpMethod: 'GET',
    pathTemplate: '/api/baosys-manager/v1/login-sessions',
    queryTemplate: {
      userId: '{{userId}}',
      userName: '{{userName}}',
      page: '{{page}}',
      size: '{{size}}'
    },
    headersTemplate: {},
    bodyTemplate: '',
    authMode: 'USER_JWT_PASSTHROUGH',
    collectionStrategy: 'AUTO_SMART',
    riskLevel: 'READ',
    confirmRequired: false,
    confirmPromptTemplate: '',
    errorRecoveryRules: [],
    responseExtractPath: '$.data',
    replyMode: 'LLM_SUMMARY',
    answerPrompt: '请简洁播报当前在线会话总数，并按用户名和登录端概括前几条记录。',
    directReplyTemplate: '',
    enabled: true,
    slots: [
      {
        slotKey: 'userName',
        label: '用户名',
        valueType: 'STRING',
        required: false,
        askOrder: 10,
        extractHint: '按登录用户名筛选在线会话',
        promptQuestion: '要查哪位用户的在线会话？',
        validation: {},
        defaultValue: null,
        sensitive: false,
        lookupConfig: null
      },
      {
        slotKey: 'userId',
        label: '用户编号',
        valueType: 'INTEGER',
        required: false,
        askOrder: 20,
        extractHint: '精确用户 ID，优先级高于 userName',
        promptQuestion: '',
        validation: { min: 1 },
        defaultValue: null,
        sensitive: false,
        lookupConfig: null
      },
      {
        slotKey: 'page',
        label: '页码',
        valueType: 'INTEGER',
        required: false,
        askOrder: 30,
        extractHint: '从 0 开始',
        promptQuestion: '',
        validation: { min: 0 },
        defaultValue: 0,
        sensitive: false,
        lookupConfig: null
      },
      {
        slotKey: 'size',
        label: '每页条数',
        valueType: 'INTEGER',
        required: false,
        askOrder: 40,
        extractHint: '默认 10',
        promptQuestion: '',
        validation: { min: 1, max: 200 },
        defaultValue: 10,
        sensitive: false,
        lookupConfig: null
      }
    ]
  },
  {
    templateCode: 'MGR_SESSION_KICK',
    name: '强制下线指定登录会话',
    targetSystemCode: 'MGR',
    intentDescription:
      '强制撤销某用户的指定登录会话。若用户只说了用户名，可通过前置联动查询模板 MGR_SESSION_LIST 获取 userId 和 loginId 后确认执行。',
    sampleUtterances: ['把张三踢下线', '强制下线某个登录会话', '撤销会话 105'],
    requiredPermission: 'MGR:user:session:kick',
    httpMethod: 'DELETE',
    pathTemplate: '/api/baosys-manager/v1/users/{{userId}}/login-clients/{{loginId}}',
    queryTemplate: {},
    headersTemplate: {},
    bodyTemplate: '',
    authMode: 'USER_JWT_PASSTHROUGH',
    collectionStrategy: 'ONE_BY_ONE',
    riskLevel: 'DANGEROUS',
    confirmRequired: true,
    confirmPromptTemplate:
      '即将强制下线用户编号 {{userId}} 的登录会话 {{loginId}}，该会话将立即失效。确认执行吗？',
    errorRecoveryRules: [],
    responseExtractPath: '$',
    replyMode: 'DIRECT_TEMPLATE',
    answerPrompt: '',
    directReplyTemplate: '已成功将用户 {{userId}} 的会话 {{loginId}} 强制下线。',
    enabled: true,
    slots: [
      {
        slotKey: 'userId',
        label: '用户编号',
        valueType: 'INTEGER',
        required: true,
        askOrder: 10,
        extractHint: '目标账户 ID；如用户仅说出用户名，请先通过 MGR_SESSION_LIST 联动查询获取',
        promptQuestion: '请问要强制下线哪位用户？（可提供用户名或用户编号）',
        validation: { min: 1 },
        defaultValue: null,
        sensitive: false,
        lookupConfig: {
          lookupTemplateCode: 'MGR_SESSION_LIST',
          queryParamKey: 'userName',
          valuePath: '$.items[*].userId',
          labelPath: '$.items[*].userName'
        }
      },
      {
        slotKey: 'loginId',
        label: '会话编号',
        valueType: 'INTEGER',
        required: true,
        askOrder: 20,
        extractHint: '待撤销的登录会话记录 ID',
        promptQuestion: '请指定要强制下线的会话编号（loginId）',
        validation: { min: 1 },
        defaultValue: null,
        sensitive: false,
        lookupConfig: {
          lookupTemplateCode: 'MGR_SESSION_LIST',
          queryParamKey: 'userName',
          valuePath: '$.items[*].id',
          labelPath: '$.items[*].loginClient'
        }
      }
    ]
  }
]
