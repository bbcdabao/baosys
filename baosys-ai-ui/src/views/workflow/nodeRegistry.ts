import dagre from '@dagrejs/dagre'
import type { WorkflowEdge, WorkflowNode, WorkflowNodeType } from '@/types/workflow'

export interface NodeTypeMeta {
  type: WorkflowNodeType
  color: string
  badge: string
  createDefaultConfig: () => Record<string, unknown>
}

export interface UpstreamVariableOption {
  token: string
  nodeId: string
  nodeLabel: string
  nodeColor: string
  field: string
  description: string
  isAncestor: boolean
}

export type ConditionOperator =
  | '=='
  | '!='
  | '>'
  | '>='
  | '<'
  | '<='
  | 'contains'
  | 'not_contains'
  | 'is_empty'
  | 'is_not_empty'

export interface ConditionClause {
  variable: string
  operator: ConditionOperator
  value: string
}

export interface ParsedCondition {
  visualCompatible: boolean
  combinator: 'AND' | 'OR'
  clauses: ConditionClause[]
}

export const CONDITION_OPERATORS: Array<{
  value: ConditionOperator
  label: string
  needsValue: boolean
}> = [
  { value: '==', label: '等于 (==)', needsValue: true },
  { value: '!=', label: '不等于 (!=)', needsValue: true },
  { value: '>', label: '大于 (>)', needsValue: true },
  { value: '>=', label: '大于等于 (>=)', needsValue: true },
  { value: '<', label: '小于 (<)', needsValue: true },
  { value: '<=', label: '小于等于 (<=)', needsValue: true },
  { value: 'contains', label: '包含 (contains)', needsValue: true },
  { value: 'not_contains', label: '不包含 (not_contains)', needsValue: true },
  { value: 'is_empty', label: '为空 (is_empty)', needsValue: false },
  { value: 'is_not_empty', label: '非空 (is_not_empty)', needsValue: false }
]

export const NODE_PALETTE: NodeTypeMeta[] = [
  {
    type: 'start',
    color: '#00b42a',
    badge: 'IN',
    createDefaultConfig: () => ({})
  },
  {
    type: 'llm',
    color: '#165dff',
    badge: 'AI',
    createDefaultConfig: () => ({
      modelRole: 'DEFAULT',
      jsonMode: false,
      outputFields: [],
      streamToUser: false,
      prompt: '{{n_start.userQuery}}'
    })
  },
  {
    type: 'knowledge_retrieval',
    color: '#0fc6c2',
    badge: 'KB',
    createDefaultConfig: () => ({
      knowledgeBaseIds: [],
      queryTemplate: '{{n_start.userQuery}}',
      topK: 4,
      useRerank: true
    })
  },
  {
    type: 'condition',
    color: '#ff7d00',
    badge: 'IF',
    createDefaultConfig: () => ({})
  },
  {
    type: 'human_input',
    color: '#722ed1',
    badge: 'UI',
    createDefaultConfig: () => ({
      widgetType: 'CONFIRM_CARD',
      riskLevel: 'WRITE',
      promptTemplate: '请确认是否继续执行当前操作？'
    })
  },
  {
    type: 'http_api',
    color: '#f5319d',
    badge: 'API',
    createDefaultConfig: () => ({
      targetServiceCode: 'MGR',
      method: 'GET',
      path: '/api/baosys-manager/v1/users',
      query: {},
      headers: {},
      responseExtractPath: 'data',
      sensitiveKeys: [],
      bodyTemplate: {}
    })
  },
  {
    type: 'sub_workflow',
    color: '#3491fa',
    badge: 'SUB',
    createDefaultConfig: () => ({
      subWorkflowCode: '',
      queryTemplate: '{{n_start.userQuery}}'
    })
  },
  {
    type: 'end',
    color: '#4e5969',
    badge: 'OUT',
    createDefaultConfig: () => ({
      replyTemplate: ''
    })
  }
]

export const HUMAN_INPUT_WIDGET_OPTIONS: Array<{
  value: string
  label: string
  supportsOptions?: boolean
}> = [
  { value: 'CONFIRM_CARD', label: 'CONFIRM_CARD（二次确认卡）' },
  { value: 'MINI_FORM', label: 'MINI_FORM（多字段微表单 / 权限树 / 12种控件）' },
  { value: 'PASSWORD', label: 'PASSWORD（安全密码保险箱）' },
  { value: 'TEXT', label: 'TEXT（文本输入）' },
  { value: 'NUMBER', label: 'NUMBER（数字输入）' },
  { value: 'SELECT', label: 'SELECT（下拉单选）', supportsOptions: true },
  { value: 'MULTI_SELECT', label: 'MULTI_SELECT（下拉多选）', supportsOptions: true },
  { value: 'RADIO', label: 'RADIO（单选按钮组）', supportsOptions: true },
  { value: 'CHECKBOX_GROUP', label: 'CHECKBOX_GROUP（多选框组）', supportsOptions: true },
  { value: 'TREE_SELECT', label: 'TREE_SELECT（树形选择）' },
  { value: 'SWITCH', label: 'SWITCH（布尔开关）' },
  { value: 'DATE', label: 'DATE（日期选择）' },
  { value: 'DATE_TIME', label: 'DATE_TIME（日期时间选择）' }
]

export function getNodeColor(type: WorkflowNodeType): string {
  return NODE_PALETTE.find((item) => item.type === type)?.color ?? '#165dff'
}

export function getNodeBadge(type: WorkflowNodeType): string {
  return NODE_PALETTE.find((item) => item.type === type)?.badge ?? 'N'
}

export function createDefaultNodeConfig(type: WorkflowNodeType): Record<string, unknown> {
  const found = NODE_PALETTE.find((item) => item.type === type)
  return found ? found.createDefaultConfig() : {}
}

/**
 * 返回节点静态配置缺失提示，用于画布卡片实时预警。
 */
export function getNodeConfigIssues(node: WorkflowNode): string[] {
  const cfg = node.config || {}
  const issues: string[] = []
  if (node.type === 'llm') {
    if (!String(cfg.prompt || '').trim()) {
      issues.push('缺少 Prompt 提示词')
    }
  } else if (node.type === 'http_api') {
    const boundTemplateId = cfg.apiTemplateId || cfg.templateId
    if (!boundTemplateId) {
      if (!String(cfg.targetServiceCode || '').trim()) {
        issues.push('未选择目标服务或绑定接口')
      }
      if (!String(cfg.path || '').trim()) {
        issues.push('未填写接口路径')
      }
    }
  } else if (node.type === 'sub_workflow') {
    if (!String(cfg.subWorkflowCode || '').trim() && !cfg.subWorkflowId) {
      issues.push('未选择目标子工作流')
    }
  } else if (node.type === 'human_input') {
    const wt = String(cfg.widgetType || 'TEXT').toUpperCase()
    if (wt === 'MINI_FORM') {
      const hasTpl = Boolean(cfg.templateId || cfg.apiTemplateId)
      const hasFields = Array.isArray(cfg.fields) && cfg.fields.length > 0
      if (!hasTpl && !hasFields) {
        issues.push('微表单需关联接口模板或添加至少 1 个字段')
      }
    } else if (wt !== 'CONFIRM_CARD' && !String(cfg.slotKey || '').trim()) {
      issues.push('未填写槽位键名 slotKey')
    }
    if (
      (wt === 'SELECT' || wt === 'RADIO' || wt === 'MULTI_SELECT' || wt === 'CHECKBOX_GROUP') &&
      (!Array.isArray(cfg.options) || cfg.options.length === 0)
    ) {
      issues.push('请至少配置 1 个可选项')
    }
  }
  return issues
}

export function summarizeNodeConfig(
  node: WorkflowNode,
  kbNameById?: Map<number, string>
): string {
  const cfg = node.config || {}
  if (node.type === 'llm') {
    const role = String(cfg.modelRole || 'DEFAULT')
    const jsonMode = Boolean(cfg.jsonMode)
    const fields = Array.isArray(cfg.outputFields) ? cfg.outputFields.filter(Boolean) : []
    return jsonMode
      ? `${role} · JSON${fields.length > 0 ? ` (${fields.length}字段)` : ''}`
      : `${role} · 文本推理`
  }
  if (node.type === 'knowledge_retrieval') {
    const kbIds = Array.isArray(cfg.knowledgeBaseIds) ? cfg.knowledgeBaseIds : []
    const scopeText =
      kbIds.length === 0
        ? '全部有权知识库'
        : kbIds.length === 1 && kbNameById?.get(Number(kbIds[0]))
          ? kbNameById.get(Number(kbIds[0]))!
          : `已选 ${kbIds.length} 个知识库`
    return `${scopeText} · Top-${cfg.topK ?? 4}`
  }
  if (node.type === 'human_input') {
    const wt = String(cfg.widgetType || 'TEXT')
    if (wt === 'CONFIRM_CARD') return `确认卡 · ${cfg.riskLevel || 'WRITE'}`
    if (wt === 'MINI_FORM') {
      const count = Array.isArray(cfg.slotKeys)
        ? cfg.slotKeys.length
        : Array.isArray(cfg.fields)
          ? cfg.fields.length
          : 0
      return `微表单 · ${count > 0 ? `${count} 项参数` : '动态控件'}`
    }
    if (wt === 'PASSWORD') return `密码保险箱 · ${cfg.slotKey || 'password'}`
    return `${wt} · ${cfg.slotKey || 'input'}`
  }
  if (node.type === 'http_api') {
    if (cfg.apiTemplateId || cfg.templateId) {
      const code = String(cfg.apiTemplateCode || `#${cfg.apiTemplateId || cfg.templateId}`)
      return `绑定接口 · ${code}`
    }
    const method = String(cfg.method || 'GET').toUpperCase()
    const svc = String(cfg.targetServiceCode || '').trim()
    const path = String(cfg.path || '').trim()
    return `${method} ${svc ? `[${svc}] ` : ''}${path || '/'}`
  }
  if (node.type === 'sub_workflow') {
    return String(cfg.subWorkflowCode || '未指定子流程')
  }
  if (node.type === 'condition') {
    return 'IF / ELSE 条件路由'
  }
  if (node.type === 'start') {
    return '会话入口 · userQuery'
  }
  return cfg.replyTemplate ? '模板汇总回复' : '自动取上游回复'
}

/**
 * 反向遍历边集合，精准推导位于 targetNodeId 拓扑上游的全部可用输出变量。
 */
export function resolveUpstreamVariables(
  targetNodeId: string,
  nodes: WorkflowNode[],
  edges: WorkflowEdge[]
): UpstreamVariableOption[] {
  const incomingMap = new Map<string, string[]>()
  for (const e of edges) {
    const list = incomingMap.get(e.target) ?? []
    list.push(e.source)
    incomingMap.set(e.target, list)
  }

  const ancestors = new Set<string>()
  const queue: string[] = [...(incomingMap.get(targetNodeId) ?? [])]
  while (queue.length > 0) {
    const cur = queue.shift()!
    if (cur === targetNodeId || ancestors.has(cur)) continue
    ancestors.add(cur)
    for (const prev of incomingMap.get(cur) ?? []) {
      if (!ancestors.has(prev)) queue.push(prev)
    }
  }

  const candidateNodes =
    ancestors.size > 0
      ? nodes.filter((n) => ancestors.has(n.id))
      : nodes.filter((n) => n.id !== targetNodeId && n.type !== 'end')

  const result: UpstreamVariableOption[] = []
  for (const n of candidateNodes) {
    const isAncestor = ancestors.has(n.id)
    const color = getNodeColor(n.type)
    const pushVar = (field: string, description: string) => {
      result.push({
        token: `{{${n.id}.${field}}}`,
        nodeId: n.id,
        nodeLabel: n.label || n.id,
        nodeColor: color,
        field,
        description,
        isAncestor
      })
    }

    if (n.type === 'start') {
      pushVar('userQuery', '用户原始输入')
      pushVar('pageContext', '当前页面上下文')
    } else if (n.type === 'llm') {
      pushVar('text', '模型输出文本')
      if (n.config?.jsonMode) {
        const declared = Array.isArray(n.config?.outputFields)
          ? (n.config.outputFields as unknown[])
              .map((f) => String(f || '').trim())
              .filter(Boolean)
          : []
        // 同时兼容从 prompt 中自动嗅探到的 JSON 键名（例如 {"username": string}）
        const inferred = extractDeclaredJsonKeysFromPrompt(String(n.config?.prompt || ''))
        const merged = Array.from(new Set([...declared, ...inferred]))
        for (const f of merged) {
          pushVar(f, `JSON 字段 ${f}`)
        }
      }
    } else if (n.type === 'knowledge_retrieval') {
      pushVar('context', '命中知识片段上下文')
      pushVar('hitCount', '命中片段条数')
      pushVar('query', '实际检索词')
    } else if (n.type === 'human_input') {
      const wt = String(n.config?.widgetType || 'TEXT').toUpperCase()
      if (wt === 'PASSWORD') {
        pushVar('vaultTicket', '安全密码票据')
        pushVar('filled', '是否已录入密码')
      } else if (wt === 'CONFIRM_CARD') {
        pushVar('approved', '是否确认执行 (true/false)')
        pushVar('cancelled', '是否已取消')
      } else if (wt === 'MINI_FORM') {
        const slotKeys = Array.isArray(n.config?.slotKeys)
          ? (n.config.slotKeys as unknown[]).map(String).filter(Boolean)
          : []
        const fields = Array.isArray(n.config?.fields)
          ? (n.config.fields as Array<Record<string, unknown>>)
              .map((f) => String(f?.slotKey || '').trim())
              .filter(Boolean)
          : []
        const keys = Array.from(new Set([...slotKeys, ...fields]))
        for (const k of keys) {
          pushVar(k, `微表单字段 ${k}`)
        }
        pushVar('values', '全部表单值对象')
      } else {
        pushVar('value', '用户输入值')
        const sk = String(n.config?.slotKey || '').trim()
        if (sk && sk !== 'value') {
          pushVar(sk, `槽位 ${sk}`)
        }
      }
    } else if (n.type === 'http_api') {
      pushVar('data', '接口提取数据')
      pushVar('success', '调用是否成功')
      pushVar('httpStatus', 'HTTP 状态码')
      pushVar('bizCode', '业务错误码')
      pushVar('auditId', '审计记录 ID')
      pushVar('errorMessage', '错误信息')
    } else if (n.type === 'sub_workflow') {
      pushVar('replyText', '子工作流回复文本')
      pushVar('output', '子工作流结构化输出')
    }
  }
  return result
}

function extractDeclaredJsonKeysFromPrompt(prompt: string): string[] {
  if (!prompt) return []
  const keys: string[] = []
  const re = /"([A-Za-z][A-Za-z0-9_]{0,40})"\s*:/g
  let m: RegExpExecArray | null = re.exec(prompt)
  while (m !== null) {
    if (!keys.includes(m[1])) keys.push(m[1])
    m = re.exec(prompt)
  }
  return keys.slice(0, 12)
}

const SINGLE_CLAUSE_RE =
  /^\s*(\{\{\s*[A-Za-z][A-Za-z0-9_.-]*\s*\}\})\s+(==|!=|>=|<=|>|<|contains|not_contains|is_empty|is_not_empty)\s*(.*?)\s*$/i

export function parseConditionExpression(expr?: string | null): ParsedCondition {
  const raw = (expr || '').trim()
  if (!raw) {
    return { visualCompatible: true, combinator: 'AND', clauses: [] }
  }

  const hasOr = /\s+OR\s+|\s*\|\|\s*/i.test(raw)
  const hasAnd = /\s+AND\s+|\s*&&\s*/i.test(raw)
  if (hasOr && hasAnd) {
    return { visualCompatible: false, combinator: 'AND', clauses: [] }
  }

  const combinator: 'AND' | 'OR' = hasOr ? 'OR' : 'AND'
  const parts = hasOr
    ? raw.split(/\s+OR\s+|\s*\|\|\s*/i)
    : raw.split(/\s+AND\s+|\s*&&\s*/i)

  const clauses: ConditionClause[] = []
  for (const part of parts) {
    const m = SINGLE_CLAUSE_RE.exec(part.trim())
    if (!m) {
      return { visualCompatible: false, combinator, clauses: [] }
    }
    const operator = m[2].toLowerCase() as ConditionOperator
    let val = (m[3] || '').trim()
    if ((val.startsWith('"') && val.endsWith('"')) || (val.startsWith("'") && val.endsWith("'"))) {
      val = val.slice(1, -1)
    }
    clauses.push({
      variable: m[1].replace(/\s+/g, ''),
      operator,
      value: val
    })
  }
  return { visualCompatible: true, combinator, clauses }
}

export function serializeConditionClauses(
  clauses: ConditionClause[],
  combinator: 'AND' | 'OR'
): string {
  const valid = clauses.filter((c) => c.variable.trim())
  if (valid.length === 0) return ''
  const sep = combinator === 'OR' ? ' OR ' : ' AND '
  return valid
    .map((c) => {
      if (c.operator === 'is_empty' || c.operator === 'is_not_empty') {
        return `${c.variable.trim()} ${c.operator}`
      }
      const formattedVal = formatConditionValue(c.value)
      return `${c.variable.trim()} ${c.operator} ${formattedVal}`
    })
    .join(sep)
}

function formatConditionValue(raw: string): string {
  const trimmed = raw.trim()
  if (!trimmed) return '""'
  if (/^\{\{\s*[A-Za-z][A-Za-z0-9_.-]*\s*\}\}$/.test(trimmed)) return trimmed
  if (/^(true|false|null)$/i.test(trimmed)) return trimmed.toLowerCase()
  if (/^-?\d+(\.\d+)?$/.test(trimmed)) return trimmed
  return `"${trimmed.replace(/"/g, '\\"')}"`
}

/**
 * 基于 Dagre 的专业从左到右有向分层自动布局。
 */
export function computeDagreLayout(
  nodes: WorkflowNode[],
  edges: WorkflowEdge[]
): Record<string, { x: number; y: number }> {
  const g = new dagre.graphlib.Graph()
  g.setDefaultEdgeLabel(() => ({}))
  g.setGraph({
    rankdir: 'LR',
    nodesep: 56,
    ranksep: 96,
    marginx: 48,
    marginy: 48
  })

  const nodeW = 240
  const nodeH = 104
  for (const n of nodes) {
    g.setNode(n.id, { width: nodeW, height: nodeH })
  }
  for (const e of edges) {
    if (g.hasNode(e.source) && g.hasNode(e.target)) {
      g.setEdge(e.source, e.target)
    }
  }
  dagre.layout(g)

  const positions: Record<string, { x: number; y: number }> = {}
  for (const n of nodes) {
    const pos = g.node(n.id)
    if (pos) {
      positions[n.id] = {
        x: Math.round(pos.x - nodeW / 2),
        y: Math.round(pos.y - nodeH / 2)
      }
    }
  }
  return positions
}
