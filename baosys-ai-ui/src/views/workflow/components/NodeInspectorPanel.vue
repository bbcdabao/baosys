<template>
  <aside
    class="inspector-panel"
    @focusin="onFocusIn"
  >
    <a-tabs
      :active-key="activeTab"
      size="small"
      @update:active-key="(k) => emit('update:activeTab', String(k))"
    >
      <a-tab-pane
        key="props"
        :title="t('workflow.nodePropsTab')"
      >
        <!-- Selected Node Inspector -->
        <div
          v-if="selectedNode"
          class="inspector-body"
        >
          <div class="inspector-head-row">
            <a-space size="mini">
              <a-tag :color="getNodeColor(selectedNode.type)">
                {{ t(`workflow.nodeTypes.${selectedNode.type}`) }}
              </a-tag>
              <span class="mono-id">{{ selectedNode.id }}</span>
            </a-space>
            <a-button
              v-if="selectedNode.type !== 'start'"
              size="mini"
              status="danger"
              @click="emit('remove-node', selectedNode.id)"
            >
              {{ t('workflow.deleteNode') }}
            </a-button>
          </div>

          <a-alert
            v-if="nodeIssues.length > 0"
            type="warning"
            class="issue-alert"
          >
            {{ nodeIssues.join('；') }}
          </a-alert>

          <a-form
            :model="selectedNode"
            layout="vertical"
            size="small"
          >
            <a-form-item :label="t('workflow.name')">
              <a-input
                :model-value="selectedNode.label"
                @input="(v) => emit('patch-node-label', selectedNode!.id, String(v))"
              />
            </a-form-item>

            <!-- Upstream Variable Picker -->
            <div
              v-if="upstreamVars.length > 0"
              class="var-chips-box"
            >
              <div class="var-chips-title">{{ t('workflow.upstreamVars') }}</div>
              <div class="var-chips-list">
                <a-tooltip
                  v-for="v in upstreamVars"
                  :key="v.token"
                  :content="`${v.nodeLabel} · ${v.description} (${v.token})`"
                >
                  <a-tag
                    size="small"
                    :color="v.isAncestor ? 'arcoblue' : 'gray'"
                    class="var-chip"
                    @mousedown.prevent="insertVariable(v.token)"
                  >
                    {{ v.nodeId }}.{{ v.field }}
                  </a-tag>
                </a-tooltip>
              </div>
            </div>

            <!-- LLM Node -->
            <template v-if="selectedNode.type === 'llm'">
              <a-form-item label="模型角色 (modelRole)">
                <a-select
                  :model-value="strCfg(selectedNode, 'modelRole', 'DEFAULT')"
                  @change="(v) => setCfg(selectedNode!, 'modelRole', v)"
                >
                  <a-option value="DEFAULT">DEFAULT (主推理模型)</a-option>
                  <a-option value="FAST">FAST (高速轻量模型)</a-option>
                </a-select>
              </a-form-item>

              <a-row :gutter="8">
                <a-col :span="12">
                  <a-form-item label="结构化 JSON 输出">
                    <a-switch
                      :model-value="boolCfg(selectedNode, 'jsonMode', false)"
                      @change="(v) => setCfg(selectedNode!, 'jsonMode', Boolean(v))"
                    />
                  </a-form-item>
                </a-col>
                <a-col :span="12">
                  <a-form-item label="强制流式输出给用户">
                    <a-switch
                      :disabled="boolCfg(selectedNode, 'jsonMode', false)"
                      :model-value="boolCfg(selectedNode, 'streamToUser', false)"
                      @change="(v) => setCfg(selectedNode!, 'streamToUser', Boolean(v))"
                    />
                  </a-form-item>
                </a-col>
              </a-row>

              <a-form-item
                v-if="boolCfg(selectedNode, 'jsonMode', false)"
                label="声明 JSON 输出字段（回车添加，下游可直接点选）"
              >
                <a-input-tag
                  :model-value="strArrayCfg(selectedNode, 'outputFields')"
                  placeholder="如 username、displayName、expireDays"
                  allow-clear
                  @change="(v) => setCfg(selectedNode!, 'outputFields', Array.isArray(v) ? v : [])"
                />
              </a-form-item>

              <a-form-item label="System Prompt（可选）">
                <a-textarea
                  :model-value="strCfg(selectedNode, 'systemPrompt', '')"
                  :auto-size="{ minRows: 2, maxRows: 4 }"
                  @input="(v) => setCfg(selectedNode!, 'systemPrompt', v)"
                />
              </a-form-item>
              <a-form-item label="Prompt 模板（支持 {{节点ID.字段}}）">
                <a-textarea
                  :model-value="strCfg(selectedNode, 'prompt', '')"
                  :auto-size="{ minRows: 4, maxRows: 8 }"
                  @input="(v) => setCfg(selectedNode!, 'prompt', v)"
                />
              </a-form-item>
            </template>

            <!-- Knowledge Retrieval Node -->
            <template v-else-if="selectedNode.type === 'knowledge_retrieval'">
              <a-form-item label="限定知识库（留空检索全部有权知识库）">
                <a-select
                  v-if="knowledgeBases.length > 0"
                  :model-value="numArrayCfg(selectedNode, 'knowledgeBaseIds')"
                  multiple
                  allow-clear
                  allow-search
                  placeholder="选择 1 个或多个知识库"
                  @change="
                    (v) =>
                      setCfg(
                        selectedNode!,
                        'knowledgeBaseIds',
                        Array.isArray(v) ? v.map(Number) : []
                      )
                  "
                >
                  <a-option
                    v-for="kb in knowledgeBases"
                    :key="kb.id"
                    :value="kb.id"
                    :label="`${kb.name} (${kb.kbCode})`"
                  >
                    <div class="opt-row">
                      <span>{{ kb.name }}</span>
                      <span class="opt-sub">{{ kb.kbCode }} · {{ kb.documentCount }}文档</span>
                    </div>
                  </a-option>
                </a-select>
                <a-input
                  v-else
                  :model-value="numArrayCfg(selectedNode, 'knowledgeBaseIds').join(',')"
                  placeholder="暂无知识库列表，可手填 ID 如 1,2"
                  @input="(v) => setNumListFromCsv(selectedNode!, 'knowledgeBaseIds', v)"
                />
              </a-form-item>

              <a-form-item label="检索词模板 (queryTemplate)">
                <a-textarea
                  :model-value="strCfg(selectedNode, 'queryTemplate', '{{n_start.userQuery}}')"
                  :auto-size="{ minRows: 2, maxRows: 4 }"
                  @input="(v) => setCfg(selectedNode!, 'queryTemplate', v)"
                />
              </a-form-item>

              <a-row :gutter="8">
                <a-col :span="12">
                  <a-form-item label="Top-K">
                    <a-input-number
                      :model-value="numCfg(selectedNode, 'topK', 4)"
                      :min="1"
                      :max="12"
                      @change="(v) => setCfg(selectedNode!, 'topK', Number(v || 4))"
                    />
                  </a-form-item>
                </a-col>
                <a-col :span="12">
                  <a-form-item label="启用 Rerank">
                    <a-switch
                      :model-value="boolCfg(selectedNode, 'useRerank', true)"
                      @change="(v) => setCfg(selectedNode!, 'useRerank', Boolean(v))"
                    />
                  </a-form-item>
                </a-col>
              </a-row>
            </template>

            <!-- Human Input Node -->
            <template v-else-if="selectedNode.type === 'human_input'">
              <a-form-item label="交互组件类型 (widgetType)">
                <a-select
                  :model-value="strCfg(selectedNode, 'widgetType', 'TEXT')"
                  @change="(v) => onWidgetTypeChange(selectedNode!, String(v))"
                >
                  <a-option
                    v-for="opt in HUMAN_INPUT_WIDGET_OPTIONS"
                    :key="opt.value"
                    :value="opt.value"
                    :label="opt.label"
                  />
                </a-select>
              </a-form-item>

              <template v-if="strCfg(selectedNode, 'widgetType', 'TEXT') === 'MINI_FORM'">
                <a-form-item label="关联接口定义（自动复用 12 种小组件与权限树）">
                  <a-select
                    :model-value="numOrUndefCfg(selectedNode, 'templateId')"
                    allow-clear
                    allow-search
                    placeholder="选择已登记的 API 接口（可选）"
                    @change="(v) => onSelectFormTemplate(selectedNode!, v)"
                  >
                    <a-option
                      v-for="tpl in apiTemplates"
                      :key="tpl.id"
                      :value="tpl.id"
                      :label="`${tpl.name} (${tpl.templateCode})`"
                    >
                      <div class="opt-row">
                        <span>{{ tpl.name }}</span>
                        <span class="opt-sub">
                          {{ tpl.templateCode }} · {{ tpl.slotCount }} 参数
                        </span>
                      </div>
                    </a-option>
                  </a-select>
                </a-form-item>

                <a-form-item label="表单标题 (label)">
                  <a-input
                    :model-value="strCfg(selectedNode, 'label', '参数采集表单')"
                    @input="(v) => setCfg(selectedNode!, 'label', v)"
                  />
                </a-form-item>
                <a-form-item label="引导提示语 (prompt)">
                  <a-textarea
                    :model-value="strCfg(selectedNode, 'prompt', '')"
                    :auto-size="{ minRows: 2, maxRows: 4 }"
                    @input="(v) => setCfg(selectedNode!, 'prompt', v)"
                  />
                </a-form-item>

                <a-form-item
                  v-if="numOrUndefCfg(selectedNode, 'templateId')"
                  label="采集槽位列表 (slotKeys，回车增删)"
                >
                  <a-input-tag
                    :model-value="strArrayCfg(selectedNode, 'slotKeys')"
                    allow-clear
                    @change="(v) => setCfg(selectedNode!, 'slotKeys', Array.isArray(v) ? v : [])"
                  />
                </a-form-item>

                <div
                  v-else
                  class="kv-section"
                >
                  <div class="kv-header">
                    <span>自定义表单字段</span>
                    <a-button
                      size="mini"
                      type="text"
                      @click="addMiniFormField"
                    >
                      + 添加字段
                    </a-button>
                  </div>
                  <div
                    v-for="(fld, idx) in miniFormFields"
                    :key="idx"
                    class="kv-row"
                  >
                    <a-input
                      v-model="fld.slotKey"
                      size="mini"
                      placeholder="字段键"
                      @input="syncMiniFormFields"
                    />
                    <a-input
                      v-model="fld.label"
                      size="mini"
                      placeholder="标签"
                      @input="syncMiniFormFields"
                    />
                    <a-select
                      v-model="fld.widgetType"
                      size="mini"
                      style="width: 96px; flex-shrink: 0"
                      @change="syncMiniFormFields"
                    >
                      <a-option value="TEXT">TEXT</a-option>
                      <a-option value="PASSWORD">PWD</a-option>
                      <a-option value="NUMBER">NUM</a-option>
                      <a-option value="SWITCH">BOOL</a-option>
                      <a-option value="DATE">DATE</a-option>
                    </a-select>
                    <a-button
                      size="mini"
                      type="text"
                      status="danger"
                      @click="removeMiniFormField(idx)"
                    >
                      删
                    </a-button>
                  </div>
                </div>
              </template>

              <template v-else-if="strCfg(selectedNode, 'widgetType', 'TEXT') !== 'CONFIRM_CARD'">
                <a-row :gutter="8">
                  <a-col :span="12">
                    <a-form-item label="槽位键名 (slotKey)">
                      <a-input
                        :model-value="strCfg(selectedNode, 'slotKey', 'userInput')"
                        @input="(v) => setCfg(selectedNode!, 'slotKey', v)"
                      />
                    </a-form-item>
                  </a-col>
                  <a-col :span="12">
                    <a-form-item label="展示标签 (label)">
                      <a-input
                        :model-value="strCfg(selectedNode, 'label', '参数')"
                        @input="(v) => setCfg(selectedNode!, 'label', v)"
                      />
                    </a-form-item>
                  </a-col>
                </a-row>

                <a-form-item label="引导提示语 (prompt)">
                  <a-textarea
                    :model-value="strCfg(selectedNode, 'prompt', '')"
                    :auto-size="{ minRows: 2, maxRows: 4 }"
                    @input="(v) => setCfg(selectedNode!, 'prompt', v)"
                  />
                </a-form-item>

                <!-- Static Options Editor for SELECT / RADIO -->
                <div
                  v-if="supportsStaticOptions(strCfg(selectedNode, 'widgetType', 'TEXT'))"
                  class="kv-section"
                >
                  <div class="kv-header">
                    <span>可选项列表 (options)</span>
                    <a-button
                      size="mini"
                      type="text"
                      @click="addWidgetOption"
                    >
                      + 添加选项
                    </a-button>
                  </div>
                  <div
                    v-for="(opt, idx) in widgetOptions"
                    :key="idx"
                    class="kv-row"
                  >
                    <a-input
                      v-model="opt.label"
                      size="mini"
                      placeholder="显示名"
                      @input="syncWidgetOptions"
                    />
                    <a-input
                      v-model="opt.value"
                      size="mini"
                      placeholder="提交值"
                      @input="syncWidgetOptions"
                    />
                    <a-button
                      size="mini"
                      type="text"
                      status="danger"
                      @click="removeWidgetOption(idx)"
                    >
                      删
                    </a-button>
                  </div>
                </div>
              </template>

              <template v-else>
                <a-form-item label="风险级别 (riskLevel)">
                  <a-select
                    :model-value="strCfg(selectedNode, 'riskLevel', 'WRITE')"
                    @change="(v) => setCfg(selectedNode!, 'riskLevel', v)"
                  >
                    <a-option value="WRITE">WRITE（普通写操作）</a-option>
                    <a-option value="DANGEROUS">DANGEROUS（高危变更）</a-option>
                  </a-select>
                </a-form-item>
                <a-form-item label="二次确认播报文案 (promptTemplate)">
                  <a-textarea
                    :model-value="strCfg(selectedNode, 'promptTemplate', '')"
                    :auto-size="{ minRows: 3, maxRows: 6 }"
                    @input="(v) => setCfg(selectedNode!, 'promptTemplate', v)"
                  />
                </a-form-item>
              </template>
            </template>

            <!-- HTTP API Node -->
            <template v-else-if="selectedNode.type === 'http_api'">
              <a-form-item label="接口配置方式">
                <a-radio-group
                  :model-value="httpBindingMode"
                  type="button"
                  size="small"
                  @change="(v) => onHttpBindingModeChange(selectedNode!, String(v))"
                >
                  <a-radio value="TEMPLATE">绑定已登记接口</a-radio>
                  <a-radio value="CUSTOM">自定义 HTTP</a-radio>
                </a-radio-group>
              </a-form-item>

              <template v-if="httpBindingMode === 'TEMPLATE'">
                <a-form-item label="选择已登记 API 接口">
                  <a-select
                    :model-value="numOrUndefCfg(selectedNode, 'apiTemplateId')"
                    allow-search
                    placeholder="选择 API 接口库中的接口"
                    @change="(v) => onSelectHttpTemplate(selectedNode!, v)"
                  >
                    <a-option
                      v-for="tpl in apiTemplates"
                      :key="tpl.id"
                      :value="tpl.id"
                      :label="`${tpl.name} (${tpl.templateCode})`"
                    >
                      <div class="opt-row">
                        <span>{{ tpl.name }} · {{ tpl.httpMethod }} {{ tpl.pathTemplate }}</span>
                        <span class="opt-sub">
                          {{ tpl.templateCode }} · {{ tpl.targetSystemCode }}
                        </span>
                      </div>
                    </a-option>
                  </a-select>
                </a-form-item>

                <div class="kv-section">
                  <div class="kv-header">
                    <span>接口入参映射 (slotMappings)</span>
                    <a-button
                      size="mini"
                      type="text"
                      @click="addSlotMappingRow"
                    >
                      + 添加映射
                    </a-button>
                  </div>
                  <a-empty
                    v-if="slotMappingRows.length === 0"
                    description="该接口无必填入参，或点击右上角手动添加映射"
                  />
                  <div
                    v-for="(row, idx) in slotMappingRows"
                    :key="`sm-${idx}`"
                    class="kv-row"
                  >
                    <a-input
                      v-model="row.key"
                      size="mini"
                      placeholder="接口槽位名"
                      style="width: 112px; flex-shrink: 0"
                      @input="syncSlotMappingsToCfg"
                    />
                    <a-input
                      v-model="row.value"
                      size="mini"
                      placeholder="映射变量，如 {{n_form.username}}"
                      @input="syncSlotMappingsToCfg"
                    />
                    <a-button
                      size="mini"
                      type="text"
                      status="danger"
                      @click="removeSlotMappingRow(idx)"
                    >
                      删
                    </a-button>
                  </div>
                </div>
              </template>

              <template v-else>
                <a-row :gutter="8">
                  <a-col :span="14">
                    <a-form-item label="目标白名单服务">
                      <a-select
                        :model-value="strCfg(selectedNode, 'targetServiceCode', 'MGR')"
                        allow-create
                        allow-search
                        placeholder="选择已登记目标服务"
                        @change="(v) => setCfg(selectedNode!, 'targetServiceCode', String(v || ''))"
                      >
                        <a-option
                          v-for="svc in targetServices"
                          :key="svc.id"
                          :value="svc.serviceCode"
                          :label="`${svc.serviceCode} · ${svc.name}`"
                        >
                          <div class="opt-row">
                            <span>{{ svc.serviceCode }} · {{ svc.name }}</span>
                            <span class="opt-sub">{{ svc.displayEndpoint || svc.baseUrl }}</span>
                          </div>
                        </a-option>
                      </a-select>
                    </a-form-item>
                  </a-col>
                  <a-col :span="10">
                    <a-form-item label="HTTP 方法">
                      <a-select
                        :model-value="strCfg(selectedNode, 'method', 'GET')"
                        @change="(v) => setCfg(selectedNode!, 'method', v)"
                      >
                        <a-option value="GET">GET</a-option>
                        <a-option value="POST">POST</a-option>
                        <a-option value="PUT">PUT</a-option>
                        <a-option value="PATCH">PATCH</a-option>
                        <a-option value="DELETE">DELETE</a-option>
                      </a-select>
                    </a-form-item>
                  </a-col>
                </a-row>

                <a-form-item label="请求路径 (path)">
                  <a-input
                    :model-value="strCfg(selectedNode, 'path', '/api/baosys-manager/v1/users')"
                    placeholder="/api/baosys-manager/v1/users/{{n_extract.id}}"
                    @input="(v) => setCfg(selectedNode!, 'path', v)"
                  />
                </a-form-item>

                <a-form-item label="响应提取路径 (responseExtractPath)">
                  <a-input
                    :model-value="strCfg(selectedNode, 'responseExtractPath', '')"
                    placeholder="留空取完整响应，如 data 或 data.items"
                    @input="(v) => setCfg(selectedNode!, 'responseExtractPath', v)"
                  />
                </a-form-item>

                <!-- Query Key-Value Editor -->
                <div class="kv-section">
                  <div class="kv-header">
                    <span>Query 参数</span>
                    <a-button
                      size="mini"
                      type="text"
                      @click="addKvRow('query')"
                    >
                      + 添加
                    </a-button>
                  </div>
                  <div
                    v-for="(row, idx) in queryRows"
                    :key="`q-${idx}`"
                    class="kv-row"
                  >
                    <a-input
                      v-model="row.key"
                      size="mini"
                      placeholder="参数名"
                      @input="syncKvToCfg('query')"
                    />
                    <a-input
                      v-model="row.value"
                      size="mini"
                      placeholder="值或 {{变量}}"
                      @input="syncKvToCfg('query')"
                    />
                    <a-button
                      size="mini"
                      type="text"
                      status="danger"
                      @click="removeKvRow('query', idx)"
                    >
                      删
                    </a-button>
                  </div>
                </div>

                <!-- Headers Key-Value Editor -->
                <div class="kv-section">
                  <div class="kv-header">
                    <span>自定义 Headers（可选）</span>
                    <a-button
                      size="mini"
                      type="text"
                      @click="addKvRow('headers')"
                    >
                      + 添加
                    </a-button>
                  </div>
                  <div
                    v-for="(row, idx) in headerRows"
                    :key="`h-${idx}`"
                    class="kv-row"
                  >
                    <a-input
                      v-model="row.key"
                      size="mini"
                      placeholder="Header 名"
                      @input="syncKvToCfg('headers')"
                    />
                    <a-input
                      v-model="row.value"
                      size="mini"
                      placeholder="Header 值"
                      @input="syncKvToCfg('headers')"
                    />
                    <a-button
                      size="mini"
                      type="text"
                      status="danger"
                      @click="removeKvRow('headers', idx)"
                    >
                      删
                    </a-button>
                  </div>
                </div>

                <a-form-item label="敏感脱敏字段 (sensitiveKeys)">
                  <a-input-tag
                    :model-value="strArrayCfg(selectedNode, 'sensitiveKeys')"
                    placeholder="回车添加，如 password"
                    allow-clear
                    @change="
                      (v) => setCfg(selectedNode!, 'sensitiveKeys', Array.isArray(v) ? v : [])
                    "
                  />
                </a-form-item>

                <a-form-item
                  v-if="strCfg(selectedNode, 'method', 'GET') !== 'GET'"
                  label="Body JSON 模板"
                  :validate-status="httpBodyJsonError ? 'error' : undefined"
                  :help="httpBodyJsonError || undefined"
                >
                  <a-textarea
                    v-model="httpBodyJsonText"
                    :auto-size="{ minRows: 4, maxRows: 8 }"
                    placeholder='{"name": "{{n_extract.username}}", "password": "{{n_pwd.vaultTicket}}"}'
                    @input="onHttpBodyInput"
                  />
                </a-form-item>
              </template>
            </template>

            <!-- Sub-Workflow Node -->
            <template v-else-if="selectedNode.type === 'sub_workflow'">
              <a-form-item label="目标已发布子工作流">
                <a-select
                  :model-value="strCfg(selectedNode, 'subWorkflowCode', '')"
                  allow-create
                  allow-search
                  placeholder="选择要复用的子工作流"
                  @change="(v) => setCfg(selectedNode!, 'subWorkflowCode', String(v || ''))"
                >
                  <a-option
                    v-for="wf in availableSubWorkflows"
                    :key="wf.id"
                    :value="wf.workflowCode"
                    :label="`${wf.name} (${wf.workflowCode})`"
                  >
                    <div class="opt-row">
                      <span>{{ wf.name }}</span>
                      <span class="opt-sub">
                        {{ wf.workflowCode }} ·
                        {{ wf.publishedVersion ? `v${wf.publishedVersion}` : '未发布' }}
                      </span>
                    </div>
                  </a-option>
                </a-select>
              </a-form-item>
              <a-form-item label="传递话术模板 (queryTemplate)">
                <a-input
                  :model-value="strCfg(selectedNode, 'queryTemplate', '{{n_start.userQuery}}')"
                  @input="(v) => setCfg(selectedNode!, 'queryTemplate', v)"
                />
              </a-form-item>
            </template>

            <!-- Condition Node: Inline IF / ELSE Branch Builder -->
            <template v-else-if="selectedNode.type === 'condition'">
              <div class="branches-section">
                <div class="kv-header">
                  <span>分支路由规则（共 {{ conditionOutgoingEdges.length }} 条出边）</span>
                </div>
                <a-empty
                  v-if="conditionOutgoingEdges.length === 0"
                  description="请从本节点右侧圆点拖线连接到各个分支目标节点"
                />
                <div
                  v-for="(edge, idx) in conditionOutgoingEdges"
                  :key="edge.id"
                  class="branch-card"
                >
                  <div class="branch-card-head">
                    <a-space size="mini">
                      <a-tag
                        size="small"
                        :color="edge.isDefault ? 'gray' : 'orange'"
                      >
                        {{ edge.isDefault ? 'ELSE' : idx === 0 ? 'IF' : 'ELSE IF' }}
                      </a-tag>
                      <strong class="branch-target">→ {{ nodeLabelById(edge.target) }}</strong>
                    </a-space>
                    <a-button
                      size="mini"
                      type="text"
                      status="danger"
                      @click="emit('remove-edge', edge.id)"
                    >
                      删线
                    </a-button>
                  </div>
                  <a-input
                    :model-value="edge.label || ''"
                    size="mini"
                    placeholder="分支展示标签（如：已确认 / 取消）"
                    style="margin-bottom: 8px"
                    @input="(v) => emit('patch-edge', edge.id, { label: String(v) })"
                  />
                  <ConditionEdgeEditor
                    :edge="edge"
                    :upstream-vars="upstreamVars"
                    @patch-edge="(p) => emit('patch-edge', edge.id, p)"
                  />
                </div>
              </div>
            </template>

            <!-- End Node -->
            <template v-else-if="selectedNode.type === 'end'">
              <a-form-item label="最终回复模板 (replyTemplate)">
                <a-textarea
                  :model-value="strCfg(selectedNode, 'replyTemplate', '')"
                  :auto-size="{ minRows: 4, maxRows: 8 }"
                  placeholder="支持变量如 {{n_llm.text}}，留空则自动取上游最新 LLM 文本"
                  @input="(v) => setCfg(selectedNode!, 'replyTemplate', v)"
                />
              </a-form-item>
            </template>

            <!-- Start Node -->
            <template v-else-if="selectedNode.type === 'start'">
              <a-alert type="info">
                工作流唯一入口，自动向后续节点注入 <code>{{ startUserQueryToken }}</code> 与
                <code>{{ startPageContextToken }}</code
                >。
              </a-alert>
            </template>
          </a-form>
        </div>

        <!-- Selected Edge Inspector -->
        <div
          v-else-if="selectedEdge"
          class="inspector-body"
        >
          <div class="inspector-head-row">
            <a-tag color="arcoblue">
              {{ nodeLabelById(selectedEdge.source) }} → {{ nodeLabelById(selectedEdge.target) }}
            </a-tag>
            <a-button
              size="mini"
              status="danger"
              @click="emit('remove-edge', selectedEdge.id)"
            >
              {{ t('workflow.deleteEdge') }}
            </a-button>
          </div>

          <a-form
            :model="selectedEdge"
            layout="vertical"
            size="small"
          >
            <a-form-item :label="t('workflow.edgeLabel')">
              <a-input
                :model-value="selectedEdge.label || ''"
                placeholder="如：用户确认 / 取消"
                @input="(v) => emit('patch-edge', selectedEdge!.id, { label: String(v) })"
              />
            </a-form-item>

            <a-form-item label="分支条件规则">
              <ConditionEdgeEditor
                :edge="selectedEdge"
                :upstream-vars="edgeUpstreamVars"
                @patch-edge="(p) => emit('patch-edge', selectedEdge!.id, p)"
              />
            </a-form-item>
          </a-form>
        </div>

        <a-empty
          v-else
          :description="t('workflow.canvasHint')"
        />
      </a-tab-pane>

      <!-- Workflow Metadata Tab -->
      <a-tab-pane
        key="meta"
        :title="t('workflow.workflowMetaTab')"
      >
        <div class="inspector-body">
          <a-form
            :model="metaForm"
            layout="vertical"
            size="small"
          >
            <a-form-item
              :label="t('workflow.name')"
              required
            >
              <a-input
                :model-value="metaForm.name"
                @input="(v) => emit('patch-meta', { name: String(v) })"
              />
            </a-form-item>
            <a-form-item :label="t('workflow.desc')">
              <a-textarea
                :model-value="metaForm.description"
                :auto-size="{ minRows: 2, maxRows: 4 }"
                @input="(v) => emit('patch-meta', { description: String(v) })"
              />
            </a-form-item>
            <a-form-item :label="t('workflow.targetSystem')">
              <a-input
                :model-value="metaForm.targetSystemCode"
                @input="(v) => emit('patch-meta', { targetSystemCode: String(v) })"
              />
            </a-form-item>
            <a-form-item :label="t('workflow.exposureMode')">
              <a-select
                :model-value="metaForm.exposureMode"
                @change="(v) => emit('patch-meta', { exposureMode: v as WorkflowExposureMode })"
              >
                <a-option value="AUTO">{{ t('workflow.exposureAuto') }}</a-option>
                <a-option value="TOOL">{{ t('workflow.exposureTool') }}</a-option>
                <a-option value="SUBGRAPH">{{ t('workflow.exposureSubgraph') }}</a-option>
              </a-select>
            </a-form-item>
            <a-form-item :label="t('workflow.requiredPermission')">
              <a-input
                :model-value="metaForm.requiredPermission"
                placeholder="留空表示所有 AI 用户可用"
                @input="(v) => emit('patch-meta', { requiredPermission: String(v) })"
              />
            </a-form-item>
            <a-form-item :label="t('workflow.samples')">
              <a-textarea
                :model-value="samplesText"
                :auto-size="{ minRows: 3, maxRows: 5 }"
                @input="(v) => emit('update:samplesText', v)"
              />
            </a-form-item>
            <a-row :gutter="8">
              <a-col :span="12">
                <a-form-item label="最大步数 (recursionLimit)">
                  <a-input-number
                    :model-value="recursionLimit"
                    :min="5"
                    :max="100"
                    @change="(v) => emit('update:recursionLimit', Number(v || 25))"
                  />
                </a-form-item>
              </a-col>
              <a-col :span="12">
                <a-form-item :label="t('common.status')">
                  <a-switch
                    :model-value="metaForm.enabled"
                    @change="(v) => emit('patch-meta', { enabled: Boolean(v) })"
                  />
                </a-form-item>
              </a-col>
            </a-row>
          </a-form>
        </div>
      </a-tab-pane>
    </a-tabs>
  </aside>
</template>

<script setup lang="ts">
import { getTemplate } from '@/api/template'
import type { KnowledgeBaseItem } from '@/types/knowledge'
import type { TargetService } from '@/types/targetService'
import type { ApiTemplateSummary } from '@/types/template'
import type {
  WorkflowEdge,
  WorkflowExposureMode,
  WorkflowNode,
  WorkflowSummaryItem
} from '@/types/workflow'
import ConditionEdgeEditor from '@/views/workflow/components/ConditionEdgeEditor.vue'
import {
  HUMAN_INPUT_WIDGET_OPTIONS,
  getNodeColor,
  getNodeConfigIssues,
  resolveUpstreamVariables
} from '@/views/workflow/nodeRegistry'
import { Message } from '@arco-design/web-vue'
import { computed, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'

interface KvRow {
  key: string
  value: string
}

interface WidgetOptionRow {
  label: string
  value: string
}

interface MiniFormFieldRow {
  slotKey: string
  label: string
  widgetType: string
}

const props = defineProps<{
  activeTab: string
  selectedNode: WorkflowNode | null
  selectedEdge: WorkflowEdge | null
  allNodes: WorkflowNode[]
  allEdges: WorkflowEdge[]
  currentWorkflowId: number
  knowledgeBases: KnowledgeBaseItem[]
  targetServices: TargetService[]
  apiTemplates: ApiTemplateSummary[]
  workflows: WorkflowSummaryItem[]
  metaForm: {
    name: string
    description: string
    targetSystemCode: string
    exposureMode: WorkflowExposureMode
    requiredPermission: string
    enabled: boolean
  }
  samplesText: string
  recursionLimit: number
}>()

const emit = defineEmits<{
  'update:activeTab': [value: string]
  'update:samplesText': [value: string]
  'update:recursionLimit': [value: number]
  'remove-node': [id: string]
  'remove-edge': [id: string]
  'patch-node-label': [id: string, label: string]
  'patch-node-config': [id: string, key: string, value: unknown]
  'patch-edge': [id: string, patch: Partial<WorkflowEdge>]
  'patch-meta': [
    patch: Partial<{
      name: string
      description: string
      targetSystemCode: string
      exposureMode: WorkflowExposureMode
      requiredPermission: string
      enabled: boolean
    }>
  ]
}>()

const { t } = useI18n()

const lastFocusedInput = ref<HTMLInputElement | HTMLTextAreaElement | null>(null)
const httpBodyJsonText = ref('{}')
const httpBodyJsonError = ref('')
const queryRows = ref<KvRow[]>([])
const headerRows = ref<KvRow[]>([])
const slotMappingRows = ref<KvRow[]>([])
const widgetOptions = ref<WidgetOptionRow[]>([])
const miniFormFields = ref<MiniFormFieldRow[]>([])
const httpBindingMode = ref<'TEMPLATE' | 'CUSTOM'>('CUSTOM')

const startUserQueryToken = computed(() =>
  props.selectedNode ? `{{${props.selectedNode.id}.userQuery}}` : '{{n_start.userQuery}}'
)
const startPageContextToken = computed(() =>
  props.selectedNode ? `{{${props.selectedNode.id}.pageContext}}` : '{{n_start.pageContext}}'
)

const nodeIssues = computed(() =>
  props.selectedNode ? getNodeConfigIssues(props.selectedNode) : []
)

const upstreamVars = computed(() => {
  if (!props.selectedNode) return []
  return resolveUpstreamVariables(props.selectedNode.id, props.allNodes, props.allEdges)
})

const edgeUpstreamVars = computed(() => {
  if (!props.selectedEdge) return []
  const sourceNode = props.allNodes.find((n) => n.id === props.selectedEdge!.source)
  if (!sourceNode) return []
  const fromAncestors = resolveUpstreamVariables(sourceNode.id, props.allNodes, props.allEdges)
  // 如果边直接连在非 condition 节点（如 human_input / llm）后面，把 sourceNode 自身输出也加入
  if (sourceNode.type !== 'condition') {
    const withSource = resolveUpstreamVariables(
      props.selectedEdge.target,
      props.allNodes,
      props.allEdges
    )
    return withSource.length > 0 ? withSource : fromAncestors
  }
  return fromAncestors
})

const conditionOutgoingEdges = computed(() => {
  if (!props.selectedNode || props.selectedNode.type !== 'condition') return []
  return props.allEdges.filter((e) => e.source === props.selectedNode!.id)
})

const availableSubWorkflows = computed(() =>
  props.workflows.filter((w) => w.id !== props.currentWorkflowId)
)

const nodeLabelById = (id: string) => {
  const found = props.allNodes.find((n) => n.id === id)
  return found ? `${found.label || found.id} (${found.id})` : id
}

const hydrateNodeEditors = (node: WorkflowNode | null) => {
  httpBodyJsonError.value = ''
  if (!node) return
  if (node.type === 'http_api') {
    const boundId = node.config?.apiTemplateId || node.config?.templateId
    httpBindingMode.value = boundId ? 'TEMPLATE' : 'CUSTOM'
    slotMappingRows.value = mapToKvRows(node.config?.slotMappings)
    const body = node.config?.bodyTemplate
    httpBodyJsonText.value =
      body && typeof body === 'object'
        ? JSON.stringify(body, null, 2)
        : typeof body === 'string'
          ? body
          : '{}'
    queryRows.value = mapToKvRows(node.config?.query)
    headerRows.value = mapToKvRows(node.config?.headers)
  } else if (node.type === 'human_input') {
    const rawOpts = node.config?.options
    widgetOptions.value = Array.isArray(rawOpts)
      ? rawOpts.map((item) => {
          if (typeof item === 'object' && item !== null) {
            const obj = item as Record<string, unknown>
            return {
              label: String(obj.label ?? obj.value ?? ''),
              value: String(obj.value ?? obj.label ?? '')
            }
          }
          return { label: String(item), value: String(item) }
        })
      : []
    const rawFields = node.config?.fields
    miniFormFields.value = Array.isArray(rawFields)
      ? rawFields.map((item) => {
          const obj = (typeof item === 'object' && item !== null ? item : {}) as Record<
            string,
            unknown
          >
          return {
            slotKey: String(obj.slotKey || ''),
            label: String(obj.label || ''),
            widgetType: String(obj.widgetType || 'TEXT')
          }
        })
      : []
  }
}

watch(
  () => props.selectedNode?.id,
  () => hydrateNodeEditors(props.selectedNode),
  { immediate: true }
)

const mapToKvRows = (raw: unknown): KvRow[] => {
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) return []
  return Object.entries(raw as Record<string, unknown>).map(([key, value]) => ({
    key,
    value: value === null || value === undefined ? '' : String(value)
  }))
}

const onFocusIn = (e: FocusEvent) => {
  const el = e.target
  if (el instanceof HTMLInputElement || el instanceof HTMLTextAreaElement) {
    lastFocusedInput.value = el
  }
}

const insertVariable = async (token: string) => {
  const el = lastFocusedInput.value
  if (el && document.contains(el) && !el.disabled && !el.readOnly) {
    const start = el.selectionStart ?? el.value.length
    const end = el.selectionEnd ?? el.value.length
    const nextVal = el.value.slice(0, start) + token + el.value.slice(end)
    el.value = nextVal
    el.dispatchEvent(new Event('input', { bubbles: true }))
    el.focus()
    const cursor = start + token.length
    el.setSelectionRange(cursor, cursor)
    Message.success(`已插入变量 ${token}`)
    return
  }
  try {
    await navigator.clipboard.writeText(token)
    Message.success(`已复制变量 ${token}`)
  } catch {
    Message.info(token)
  }
}

const strCfg = (node: WorkflowNode, key: string, fallback = ''): string => {
  const val = node.config?.[key]
  return typeof val === 'string' ? val : fallback
}

const boolCfg = (node: WorkflowNode, key: string, fallback = false): boolean => {
  const val = node.config?.[key]
  return typeof val === 'boolean' ? val : fallback
}

const numCfg = (node: WorkflowNode, key: string, fallback = 4): number => {
  const val = node.config?.[key]
  return typeof val === 'number' ? val : fallback
}

const numOrUndefCfg = (node: WorkflowNode, key: string): number | undefined => {
  const val = node.config?.[key]
  const n = Number(val)
  return val !== null && val !== undefined && val !== '' && Number.isFinite(n) && n > 0
    ? n
    : undefined
}

const numArrayCfg = (node: WorkflowNode, key: string): number[] => {
  const val = node.config?.[key]
  return Array.isArray(val) ? val.map(Number).filter((n) => Number.isFinite(n) && n > 0) : []
}

const strArrayCfg = (node: WorkflowNode, key: string): string[] => {
  const val = node.config?.[key]
  return Array.isArray(val) ? val.map(String).filter(Boolean) : []
}

const setCfg = (node: WorkflowNode, key: string, value: unknown) => {
  emit('patch-node-config', node.id, key, value)
}

const setNumListFromCsv = (node: WorkflowNode, key: string, raw: string) => {
  const nums = raw
    .split(',')
    .map((s) => Number(s.trim()))
    .filter((n) => Number.isFinite(n) && n > 0)
  setCfg(node, key, nums)
}

const supportsStaticOptions = (widgetType: string): boolean => {
  const wt = widgetType.toUpperCase()
  return wt === 'SELECT' || wt === 'RADIO' || wt === 'MULTI_SELECT' || wt === 'CHECKBOX_GROUP'
}

const onWidgetTypeChange = (node: WorkflowNode, widgetType: string) => {
  setCfg(node, 'widgetType', widgetType)
  setCfg(node, 'sensitive', widgetType === 'PASSWORD')
}

const onSelectFormTemplate = async (node: WorkflowNode, rawVal: unknown) => {
  const id = Number(rawVal)
  if (!rawVal || !Number.isFinite(id) || id <= 0) {
    setCfg(node, 'templateId', null)
    setCfg(node, 'slotKeys', [])
    return
  }
  setCfg(node, 'templateId', id)
  try {
    const detail = await getTemplate(id)
    const keys = (detail.slots || []).map((s) => s.slotKey)
    setCfg(node, 'slotKeys', keys)
    if (!strCfg(node, 'label')) {
      setCfg(node, 'label', `补全「${detail.name}」参数`)
    }
  } catch {
    // Non-fatal fallback
  }
}

const addMiniFormField = () => {
  miniFormFields.value.push({ slotKey: '', label: '', widgetType: 'TEXT' })
}

const removeMiniFormField = (idx: number) => {
  miniFormFields.value.splice(idx, 1)
  syncMiniFormFields()
}

const syncMiniFormFields = () => {
  if (!props.selectedNode || props.selectedNode.type !== 'human_input') return
  const cleaned = miniFormFields.value
    .filter((f) => f.slotKey.trim())
    .map((f) => ({
      slotKey: f.slotKey.trim(),
      label: f.label.trim() || f.slotKey.trim(),
      widgetType: f.widgetType || 'TEXT',
      sensitive: f.widgetType === 'PASSWORD',
      required: true
    }))
  setCfg(props.selectedNode, 'fields', cleaned)
}

const onHttpBindingModeChange = (node: WorkflowNode, mode: string) => {
  if (mode === 'TEMPLATE') {
    httpBindingMode.value = 'TEMPLATE'
  } else {
    httpBindingMode.value = 'CUSTOM'
    setCfg(node, 'apiTemplateId', null)
    setCfg(node, 'apiTemplateCode', '')
    setCfg(node, 'slotMappings', {})
    slotMappingRows.value = []
  }
}

const onSelectHttpTemplate = async (node: WorkflowNode, rawVal: unknown) => {
  const id = Number(rawVal)
  if (!rawVal || !Number.isFinite(id) || id <= 0) return
  const summary = props.apiTemplates.find((item) => item.id === id)
  setCfg(node, 'apiTemplateId', id)
  if (summary) {
    setCfg(node, 'apiTemplateCode', summary.templateCode)
    setCfg(node, 'method', summary.httpMethod)
    setCfg(node, 'path', summary.pathTemplate)
  }
  try {
    const detail = await getTemplate(id)
    const existingMap =
      node.config?.slotMappings && typeof node.config.slotMappings === 'object'
        ? (node.config.slotMappings as Record<string, unknown>)
        : {}
    slotMappingRows.value = (detail.slots || []).map((s) => ({
      key: s.slotKey,
      value: existingMap[s.slotKey] ? String(existingMap[s.slotKey]) : ''
    }))
    syncSlotMappingsToCfg()
  } catch {
    // Keep manual mapping rows if detail fetch fails
  }
}

const addSlotMappingRow = () => {
  slotMappingRows.value.push({ key: '', value: '' })
}

const removeSlotMappingRow = (idx: number) => {
  slotMappingRows.value.splice(idx, 1)
  syncSlotMappingsToCfg()
}

const syncSlotMappingsToCfg = () => {
  if (!props.selectedNode || props.selectedNode.type !== 'http_api') return
  const map: Record<string, string> = {}
  for (const row of slotMappingRows.value) {
    if (row.key.trim()) {
      map[row.key.trim()] = row.value
    }
  }
  setCfg(props.selectedNode, 'slotMappings', map)
}

const addWidgetOption = () => {
  widgetOptions.value.push({ label: '', value: '' })
  syncWidgetOptions()
}

const removeWidgetOption = (idx: number) => {
  widgetOptions.value.splice(idx, 1)
  syncWidgetOptions()
}

const syncWidgetOptions = () => {
  if (!props.selectedNode || props.selectedNode.type !== 'human_input') return
  const cleaned = widgetOptions.value
    .filter((o) => o.label.trim() || o.value.trim())
    .map((o) => ({
      label: o.label.trim() || o.value.trim(),
      value: o.value.trim() || o.label.trim()
    }))
  setCfg(props.selectedNode, 'options', cleaned)
}

const addKvRow = (target: 'query' | 'headers') => {
  const list = target === 'query' ? queryRows : headerRows
  list.value.push({ key: '', value: '' })
}

const removeKvRow = (target: 'query' | 'headers', idx: number) => {
  const list = target === 'query' ? queryRows : headerRows
  list.value.splice(idx, 1)
  syncKvToCfg(target)
}

const syncKvToCfg = (target: 'query' | 'headers') => {
  if (!props.selectedNode || props.selectedNode.type !== 'http_api') return
  const list = target === 'query' ? queryRows.value : headerRows.value
  const map: Record<string, string> = {}
  for (const row of list) {
    if (row.key.trim()) {
      map[row.key.trim()] = row.value
    }
  }
  setCfg(props.selectedNode, target, map)
}

const onHttpBodyInput = (raw: string) => {
  httpBodyJsonText.value = raw
  if (!props.selectedNode || props.selectedNode.type !== 'http_api') return
  const trimmed = raw.trim()
  if (!trimmed) {
    httpBodyJsonError.value = ''
    setCfg(props.selectedNode, 'bodyTemplate', {})
    return
  }
  try {
    const parsed = JSON.parse(trimmed)
    httpBodyJsonError.value = ''
    setCfg(props.selectedNode, 'bodyTemplate', parsed)
  } catch {
    httpBodyJsonError.value = 'Body JSON 语法不合法，请检查引号或逗号'
  }
}
</script>

<style scoped>
.inspector-panel {
  width: 370px;
  flex-shrink: 0;
  border-left: 1px solid var(--color-border-2);
  background: var(--color-bg-2);
  overflow-y: auto;
  padding: 6px 14px 20px;
}

.inspector-body {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.inspector-head-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 4px;
}

.mono-id {
  font-size: 12px;
  color: var(--color-text-3);
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
}

.issue-alert {
  margin-bottom: 4px;
}

.var-chips-box {
  margin-bottom: 12px;
  padding: 8px 10px;
  border-radius: 6px;
  background: var(--color-fill-1);
  border: 1px dashed var(--color-border-3);
}

.var-chips-title {
  font-size: 11px;
  color: var(--color-text-3);
  margin-bottom: 6px;
}

.var-chips-list {
  display: flex;
  flex-wrap: wrap;
  gap: 5px;
}

.var-chip {
  cursor: pointer;
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
}

.opt-row {
  display: flex;
  flex-direction: column;
  line-height: 1.3;
}

.opt-sub {
  font-size: 11px;
  color: var(--color-text-3);
}

.kv-section {
  margin-bottom: 12px;
  padding: 8px;
  border-radius: 6px;
  background: var(--color-fill-1);
  border: 1px solid var(--color-border-2);
}

.kv-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  font-size: 12px;
  font-weight: 500;
  color: var(--color-text-2);
  margin-bottom: 6px;
}

.kv-row {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-bottom: 6px;
}

.kv-row:last-child {
  margin-bottom: 0;
}

.branches-section {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.branch-card {
  padding: 10px;
  border-radius: 8px;
  background: var(--color-fill-1);
  border: 1px solid var(--color-border-2);
}

.branch-card-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 8px;
}

.branch-target {
  font-size: 12px;
  color: var(--color-text-1);
}
</style>
