<template>
  <div class="wf-editor-shell">
    <!-- Top action bar -->
    <div class="editor-topbar">
      <div class="topbar-left">
        <a-button
          size="small"
          @click="goBack"
        >
          <template #icon><icon-left /></template>
          {{ t('workflow.backToList') }}
        </a-button>
        <div class="wf-title-block">
          <span class="wf-title">{{ metaForm.name || detail?.name || '-' }}</span>
          <a-tag
            size="small"
            color="arcoblue"
            >{{ detail?.workflowCode }}</a-tag
          >
          <a-tag
            v-if="detail?.publishedVersion"
            size="small"
            color="cyan"
          >
            v{{ detail.publishedVersion }}
          </a-tag>
          <a-tag
            v-else
            size="small"
            color="gray"
            >{{ t('workflow.unpublished') }}</a-tag
          >
          <a-tag
            size="small"
            :color="effectiveMode === 'TOOL' ? 'green' : 'purple'"
          >
            {{ effectiveMode }}
          </a-tag>
        </div>
      </div>

      <a-space>
        <a-button
          size="small"
          @click="autoLayout"
        >
          <template #icon><icon-apps /></template>
          {{ t('workflow.autoLayout') }}
        </a-button>
        <a-button
          size="small"
          :loading="validating"
          @click="handleValidate"
        >
          <template #icon><icon-check-circle /></template>
          {{ t('workflow.validate') }}
        </a-button>
        <a-button
          v-if="canTest"
          size="small"
          @click="openDryRun"
        >
          <template #icon><icon-play-arrow /></template>
          {{ t('workflow.dryRun') }}
        </a-button>
        <a-button
          size="small"
          @click="openRunsDrawer"
        >
          <template #icon><icon-history /></template>
          {{ t('workflow.runsButton') }}
        </a-button>
        <a-button
          v-if="replayedRunId"
          size="small"
          status="warning"
          @click="clearReplay"
        >
          {{ t('workflow.runsClearReplay') }}
        </a-button>
        <a-button
          v-if="canUpdate"
          size="small"
          type="outline"
          :loading="saving"
          @click="handleSave"
        >
          <template #icon><icon-save /></template>
          {{ t('workflow.saveDraft') }}
        </a-button>
        <a-button
          v-if="canPublish"
          size="small"
          type="primary"
          @click="openPublishModal"
        >
          <template #icon><icon-send /></template>
          {{ t('workflow.publish') }}
        </a-button>
      </a-space>
    </div>

    <div
      v-if="validationErrors.length > 0"
      class="validation-banner"
    >
      <a-alert
        type="error"
        closable
        @close="validationErrors = []"
      >
        <template #title>{{
          t('workflow.validateFailed', { count: validationErrors.length })
        }}</template>
        <ul class="err-list">
          <li
            v-for="(err, idx) in validationErrors"
            :key="idx"
          >
            {{ err }}
          </li>
        </ul>
      </a-alert>
    </div>

    <!-- Main 3-pane studio -->
    <a-spin
      :loading="loading"
      class="studio-spin"
    >
      <div class="studio-body">
        <!-- Left Palette -->
        <aside class="node-palette">
          <div class="panel-heading">{{ t('workflow.paletteTitle') }}</div>
          <div class="palette-list">
            <div
              v-for="item in NODE_PALETTE"
              :key="item.type"
              class="palette-item"
              :style="{ borderLeftColor: item.color }"
              @click="addNode(item.type)"
            >
              <div class="palette-item-title">
                <span
                  class="type-dot"
                  :style="{ background: item.color }"
                />
                <span>{{ t(`workflow.nodeTypes.${item.type}`) }}</span>
              </div>
              <div class="palette-item-sub">{{ item.type }}</div>
            </div>
          </div>
          <div class="palette-tip">{{ t('workflow.canvasHint') }}</div>
        </aside>

        <!-- Center Interactive DAG Canvas -->
        <section
          ref="canvasViewportRef"
          class="dag-canvas-viewport"
          @click="clearSelection"
          @mousemove="onCanvasMouseMove"
          @mouseup="onCanvasMouseUp"
          @mouseleave="onCanvasMouseUp"
        >
          <div
            class="canvas-controls"
            @click.stop
          >
            <a-button-group size="mini">
              <a-button @click="adjustZoom(-0.1)">-</a-button>
              <a-button @click="zoom = 1">{{ Math.round(zoom * 100) }}%</a-button>
              <a-button @click="adjustZoom(0.1)">+</a-button>
            </a-button-group>
          </div>

          <div
            v-if="connectingFromId"
            class="connecting-banner"
            @click.stop="connectingFromId = null"
          >
            {{ t('workflow.connectCancel', { node: findNodeLabel(connectingFromId) }) }}
          </div>

          <div
            class="dag-stage"
            :style="{
              width: `${stageSize.width}px`,
              height: `${stageSize.height}px`,
              transform: `scale(${zoom})`,
              transformOrigin: '0 0'
            }"
          >
            <!-- SVG edges -->
            <svg
              class="dag-svg"
              :width="stageSize.width"
              :height="stageSize.height"
            >
              <defs>
                <marker
                  id="wf-arrow"
                  markerWidth="10"
                  markerHeight="8"
                  refX="8"
                  refY="4"
                  orient="auto"
                >
                  <polygon
                    points="0 0, 10 4, 0 8"
                    fill="#86909c"
                  />
                </marker>
                <marker
                  id="wf-arrow-active"
                  markerWidth="10"
                  markerHeight="8"
                  refX="8"
                  refY="4"
                  orient="auto"
                >
                  <polygon
                    points="0 0, 10 4, 0 8"
                    fill="#165dff"
                  />
                </marker>
              </defs>

              <g
                v-for="edge in edgeGeometries"
                :key="edge.id"
                class="svg-edge-group"
                @click.stop="selectEdge(edge.id)"
              >
                <path
                  :d="edge.path"
                  class="edge-hit-area"
                />
                <path
                  :d="edge.path"
                  class="edge-line"
                  :class="{ selected: selectedEdgeId === edge.id }"
                  :marker-end="
                    selectedEdgeId === edge.id ? 'url(#wf-arrow-active)' : 'url(#wf-arrow)'
                  "
                />
                <g
                  v-if="edge.badgeText"
                  :transform="`translate(${edge.midX}, ${edge.midY})`"
                  class="edge-label-group"
                >
                  <rect
                    :x="-edge.badgeWidth / 2"
                    y="-11"
                    :width="edge.badgeWidth"
                    height="22"
                    rx="11"
                    :fill="selectedEdgeId === edge.id ? '#e8f3ff' : '#ffffff'"
                    :stroke="selectedEdgeId === edge.id ? '#165dff' : '#c9cdd4'"
                  />
                  <text
                    text-anchor="middle"
                    y="4"
                    class="edge-label-text"
                  >
                    {{ edge.badgeText }}
                  </text>
                </g>
              </g>
            </svg>

            <!-- Nodes -->
            <div
              v-for="node in dsl.nodes"
              :key="node.id"
              class="dag-node"
              :class="{
                selected: selectedNodeId === node.id,
                'connect-source': connectingFromId === node.id,
                'connect-target': Boolean(connectingFromId && connectingFromId !== node.id)
              }"
              :style="{
                left: `${node.position?.x ?? 80}px`,
                top: `${node.position?.y ?? 120}px`,
                borderTopColor: nodeColor(node.type)
              }"
              @mousedown.stop="onNodeMouseDown($event, node)"
              @click.stop="onNodeClick(node)"
            >
              <div class="node-head">
                <span
                  class="node-type-badge"
                  :style="{ background: nodeColor(node.type) }"
                >
                  {{ t(`workflow.nodeTypes.${node.type}`) }}
                </span>
                <span class="node-id">{{ node.id }}</span>
              </div>
              <div class="node-title">{{ node.label || node.id }}</div>
              <div class="node-summary">{{ summarizeNode(node) }}</div>

              <!-- Dry-run trace overlay badge -->
              <div
                v-if="traceByNodeId[node.id]"
                class="node-trace-badge"
              >
                <a-tag
                  size="small"
                  :color="traceColor(traceByNodeId[node.id].state)"
                >
                  {{ traceByNodeId[node.id].state }} · {{ traceByNodeId[node.id].latencyMs }}ms
                </a-tag>
              </div>

              <!-- Input anchor -->
              <span
                v-if="node.type !== 'start'"
                class="handle handle-in"
                title="入口"
              />
              <!-- Output connect handle -->
              <span
                v-if="node.type !== 'end'"
                class="handle handle-out"
                title="点击连线至下游节点"
                @mousedown.stop
                @click.stop="startConnect(node.id)"
              />
            </div>
          </div>
        </section>

        <!-- Right Property Inspector -->
        <aside class="inspector-panel">
          <a-tabs
            v-model:active-key="inspectorTab"
            size="small"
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
                  <a-tag :color="nodeColor(selectedNode.type)">
                    {{ t(`workflow.nodeTypes.${selectedNode.type}`) }}
                  </a-tag>
                  <a-button
                    v-if="selectedNode.type !== 'start'"
                    size="mini"
                    status="danger"
                    @click="removeNode(selectedNode.id)"
                  >
                    {{ t('workflow.deleteNode') }}
                  </a-button>
                </div>

                <a-form
                  :model="selectedNode"
                  layout="vertical"
                  size="small"
                >
                  <a-form-item label="Node ID">
                    <a-input
                      :model-value="selectedNode.id"
                      disabled
                    />
                  </a-form-item>
                  <a-form-item :label="t('workflow.name')">
                    <a-input v-model="selectedNode.label" />
                  </a-form-item>

                  <!-- Upstream Variable Chips -->
                  <div
                    v-if="upstreamVariableChips.length > 0"
                    class="var-chips-box"
                  >
                    <div class="var-chips-title">{{ t('workflow.upstreamVars') }}</div>
                    <div class="var-chips-list">
                      <a-tag
                        v-for="chip in upstreamVariableChips"
                        :key="chip"
                        size="small"
                        color="arcoblue"
                        class="var-chip"
                        @click="copyOrInsertVariable(chip)"
                      >
                        {{ chip }}
                      </a-tag>
                    </div>
                  </div>

                  <!-- LLM node config -->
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
                    <a-form-item label="结构化 JSON 输出 (jsonMode)">
                      <a-switch
                        :model-value="boolCfg(selectedNode, 'jsonMode', false)"
                        @change="(v) => setCfg(selectedNode!, 'jsonMode', Boolean(v))"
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

                  <!-- Knowledge Retrieval config -->
                  <template v-else-if="selectedNode.type === 'knowledge_retrieval'">
                    <a-form-item label="检索词模板 (queryTemplate)">
                      <a-textarea
                        :model-value="
                          strCfg(selectedNode, 'queryTemplate', '{{n_start.userQuery}}')
                        "
                        :auto-size="{ minRows: 2, maxRows: 4 }"
                        @input="(v) => setCfg(selectedNode!, 'queryTemplate', v)"
                      />
                    </a-form-item>
                    <a-form-item label="限定知识库 ID（逗号分隔，留空搜全部有权知识库）">
                      <a-input
                        :model-value="numListCfg(selectedNode, 'knowledgeBaseIds')"
                        placeholder="如 1,2"
                        @input="(v) => setNumListCfg(selectedNode!, 'knowledgeBaseIds', v)"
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

                  <!-- Human Input (HITL) config -->
                  <template v-else-if="selectedNode.type === 'human_input'">
                    <a-form-item label="交互组件类型 (widgetType)">
                      <a-select
                        :model-value="strCfg(selectedNode, 'widgetType', 'TEXT')"
                        @change="(v) => onWidgetTypeChange(selectedNode!, String(v))"
                      >
                        <a-option value="PASSWORD">PASSWORD（安全密码保险箱）</a-option>
                        <a-option value="CONFIRM_CARD">CONFIRM_CARD（高危操作二次确认卡）</a-option>
                        <a-option value="TEXT">TEXT（普通文本反问）</a-option>
                      </a-select>
                    </a-form-item>
                    <template v-if="strCfg(selectedNode, 'widgetType', 'TEXT') !== 'CONFIRM_CARD'">
                      <a-form-item label="槽位键名 (slotKey)">
                        <a-input
                          :model-value="strCfg(selectedNode, 'slotKey', 'userInput')"
                          @input="(v) => setCfg(selectedNode!, 'slotKey', v)"
                        />
                      </a-form-item>
                      <a-form-item label="展示标签 (label)">
                        <a-input
                          :model-value="strCfg(selectedNode, 'label', '参数')"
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

                  <!-- HTTP API config -->
                  <template v-else-if="selectedNode.type === 'http_api'">
                    <a-row :gutter="8">
                      <a-col :span="12">
                        <a-form-item label="白名单服务码">
                          <a-input
                            :model-value="strCfg(selectedNode, 'targetServiceCode', 'MGR')"
                            @input="(v) => setCfg(selectedNode!, 'targetServiceCode', v)"
                          />
                        </a-form-item>
                      </a-col>
                      <a-col :span="12">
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
                        @input="(v) => setCfg(selectedNode!, 'path', v)"
                      />
                    </a-form-item>
                    <a-form-item label="敏感字段名（逗号分隔，自动脱敏）">
                      <a-input
                        :model-value="strListCfg(selectedNode, 'sensitiveKeys')"
                        placeholder="password,token"
                        @input="(v) => setStrListCfg(selectedNode!, 'sensitiveKeys', v)"
                      />
                    </a-form-item>
                    <a-form-item label="Body JSON 模板">
                      <a-textarea
                        v-model="httpBodyJsonText"
                        :auto-size="{ minRows: 4, maxRows: 8 }"
                        placeholder='{"username": "{{n_extract.username}}"}'
                        @blur="syncHttpBodyJson"
                      />
                    </a-form-item>
                  </template>

                  <!-- Sub-Workflow config -->
                  <template v-else-if="selectedNode.type === 'sub_workflow'">
                    <a-form-item label="子工作流编码 (subWorkflowCode)">
                      <a-input
                        :model-value="strCfg(selectedNode, 'subWorkflowCode', '')"
                        placeholder="wf_session_inspection"
                        @input="(v) => setCfg(selectedNode!, 'subWorkflowCode', v)"
                      />
                    </a-form-item>
                    <a-form-item label="传递话术模板 (queryTemplate)">
                      <a-input
                        :model-value="
                          strCfg(selectedNode, 'queryTemplate', '{{n_start.userQuery}}')
                        "
                        @input="(v) => setCfg(selectedNode!, 'queryTemplate', v)"
                      />
                    </a-form-item>
                  </template>

                  <!-- End node config -->
                  <template v-else-if="selectedNode.type === 'end'">
                    <a-form-item label="最终回复模板 (replyTemplate)">
                      <a-textarea
                        :model-value="strCfg(selectedNode, 'replyTemplate', '')"
                        :auto-size="{ minRows: 4, maxRows: 8 }"
                        placeholder="支持变量如 {{n_llm.text}}"
                        @input="(v) => setCfg(selectedNode!, 'replyTemplate', v)"
                      />
                    </a-form-item>
                  </template>

                  <!-- Condition / Start info -->
                  <template v-else-if="selectedNode.type === 'condition'">
                    <a-alert type="info">
                      请在画布中点击从本节点发出的各条连线，在右侧配置每条分支的安全条件表达式；留空连线将作为默认兜底分支。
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
                    {{ selectedEdge.source }} → {{ selectedEdge.target }}
                  </a-tag>
                  <a-button
                    size="mini"
                    status="danger"
                    @click="removeEdge(selectedEdge.id)"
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
                      v-model="selectedEdge.label"
                      placeholder="如：用户确认 / 取消"
                    />
                  </a-form-item>
                  <a-form-item :label="t('workflow.edgeCondition')">
                    <a-textarea
                      v-model="selectedEdge.condition"
                      :auto-size="{ minRows: 3, maxRows: 5 }"
                      :placeholder="t('workflow.edgeConditionPlaceholder')"
                    />
                  </a-form-item>
                </a-form>
              </div>

              <a-empty
                v-else
                :description="t('workflow.canvasHint')"
              />
            </a-tab-pane>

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
                    <a-input v-model="metaForm.name" />
                  </a-form-item>
                  <a-form-item :label="t('workflow.desc')">
                    <a-textarea
                      v-model="metaForm.description"
                      :auto-size="{ minRows: 2, maxRows: 4 }"
                    />
                  </a-form-item>
                  <a-form-item :label="t('workflow.targetSystem')">
                    <a-input v-model="metaForm.targetSystemCode" />
                  </a-form-item>
                  <a-form-item :label="t('workflow.exposureMode')">
                    <a-select v-model="metaForm.exposureMode">
                      <a-option value="AUTO">{{ t('workflow.exposureAuto') }}</a-option>
                      <a-option value="TOOL">{{ t('workflow.exposureTool') }}</a-option>
                      <a-option value="SUBGRAPH">{{ t('workflow.exposureSubgraph') }}</a-option>
                    </a-select>
                  </a-form-item>
                  <a-form-item :label="t('workflow.requiredPermission')">
                    <a-input
                      v-model="metaForm.requiredPermission"
                      placeholder="留空表示所有 AI 用户可用"
                    />
                  </a-form-item>
                  <a-form-item :label="t('workflow.samples')">
                    <a-textarea
                      v-model="samplesText"
                      :auto-size="{ minRows: 3, maxRows: 5 }"
                    />
                  </a-form-item>
                  <a-row :gutter="8">
                    <a-col :span="12">
                      <a-form-item label="最大步数 (recursionLimit)">
                        <a-input-number
                          v-model="recursionLimit"
                          :min="5"
                          :max="100"
                        />
                      </a-form-item>
                    </a-col>
                    <a-col :span="12">
                      <a-form-item :label="t('common.status')">
                        <a-switch v-model="metaForm.enabled" />
                      </a-form-item>
                    </a-col>
                  </a-row>
                </a-form>
              </div>
            </a-tab-pane>
          </a-tabs>
        </aside>
      </div>
    </a-spin>

    <!-- Publish Modal -->
    <a-modal
      v-model:visible="publishVisible"
      :title="t('workflow.publishTitle')"
      :ok-loading="publishing"
      @ok="handlePublish"
    >
      <a-textarea
        v-model="publishSummary"
        :auto-size="{ minRows: 3, maxRows: 5 }"
        :placeholder="t('workflow.publishSummaryPlaceholder')"
      />
    </a-modal>

    <!-- Dry-Run Sandbox Drawer -->
    <a-drawer
      v-model:visible="dryRunVisible"
      :title="t('workflow.dryRunTitle')"
      width="560px"
      :footer="false"
    >
      <a-form
        :model="dryRunFormModel"
        layout="vertical"
        size="small"
      >
        <a-form-item
          :label="t('workflow.dryRunQuery')"
          required
        >
          <a-textarea
            v-model="dryRunQuery"
            :auto-size="{ minRows: 2, maxRows: 4 }"
            :placeholder="t('workflow.dryRunQueryPlaceholder')"
          />
        </a-form-item>
        <a-form-item :label="t('workflow.dryRunInputs')">
          <a-textarea
            v-model="dryRunInputsText"
            :auto-size="{ minRows: 2, maxRows: 4 }"
            placeholder="{}"
          />
        </a-form-item>
        <a-form-item>
          <a-checkbox v-model="dryRunExecuteHttp">{{ t('workflow.dryRunExecuteHttp') }}</a-checkbox>
        </a-form-item>
        <a-button
          type="primary"
          long
          :loading="dryRunning"
          @click="handleDryRun"
        >
          <template #icon><icon-play-arrow /></template>
          {{ t('workflow.dryRunStart') }}
        </a-button>
      </a-form>

      <div
        v-if="dryRunResult"
        class="dryrun-result"
      >
        <a-divider />
        <a-alert
          :type="
            dryRunResult.success ? (dryRunResult.interrupted ? 'warning' : 'success') : 'error'
          "
        >
          <template #title>
            {{
              !dryRunResult.success
                ? dryRunResult.errorMessage
                : dryRunResult.interrupted
                  ? t('workflow.dryRunInterrupted')
                  : t('workflow.dryRunCompleted')
            }}
          </template>
          <div class="dryrun-reply">{{ dryRunResult.replyText || '-' }}</div>
          <div class="dryrun-engine">Engine: {{ dryRunResult.engine }}</div>
        </a-alert>

        <div class="traces-heading">
          {{
            t('workflow.dryRunTraces', {
              count: dryRunResult.nodeTraces.length,
              ms: dryRunResult.totalLatencyMs
            })
          }}
        </div>
        <a-timeline>
          <a-timeline-item
            v-for="tr in dryRunResult.nodeTraces"
            :key="`${tr.nodeId}-${tr.latencyMs}`"
            :dot-color="tr.state === 'ERROR' ? '#f53f3f' : '#165dff'"
          >
            <div class="trace-item">
              <div class="trace-head">
                <strong>{{ tr.label }}</strong>
                <a-space size="mini">
                  <a-tag
                    size="small"
                    :color="traceColor(tr.state)"
                    >{{ tr.state }}</a-tag
                  >
                  <span class="trace-ms">{{ tr.latencyMs }}ms</span>
                </a-space>
              </div>
              <pre
                v-if="tr.outputPreview"
                class="trace-json"
                >{{ JSON.stringify(tr.outputPreview, null, 2) }}</pre
              >
            </div>
          </a-timeline-item>
        </a-timeline>
      </div>
    </a-drawer>

    <!-- Execution Runs & Canvas Replay Drawer -->
    <a-drawer
      v-model:visible="runsVisible"
      :title="t('workflow.runsDrawerTitle')"
      width="620px"
      :footer="false"
    >
      <a-spin
        :loading="runsLoading"
        style="width: 100%"
      >
        <a-empty
          v-if="!runsLoading && runsList.length === 0"
          :description="t('workflow.runsEmpty')"
        />
        <div
          v-else
          class="runs-list"
        >
          <div
            v-for="run in runsList"
            :key="run.id"
            class="run-row"
            :class="{ active: selectedRunDetail?.id === run.id }"
            @click="inspectRun(run.id)"
          >
            <div class="run-row-top">
              <a-space size="mini">
                <strong>#{{ run.id }}</strong>
                <a-tag
                  size="small"
                  :color="run.dryRun ? 'orange' : 'arcoblue'"
                >
                  {{ run.dryRun ? t('workflow.runsModeDryRun') : t('workflow.runsModeProd') }}
                </a-tag>
                <a-tag
                  size="small"
                  :color="traceColor(run.status)"
                  >{{ run.status }}</a-tag
                >
                <a-tag size="small">v{{ run.workflowVersion }}</a-tag>
              </a-space>
              <span class="trace-ms">{{ run.latencyMs }}ms</span>
            </div>
            <div class="run-row-meta">
              <span>TraceId: {{ run.traceId || '-' }}</span>
              <span>{{ run.startedAt ? run.startedAt.replace('T', ' ').slice(0, 19) : '-' }}</span>
            </div>
          </div>
        </div>

        <div
          v-if="selectedRunDetail"
          class="run-detail-pane"
        >
          <a-divider />
          <div class="run-detail-head">
            <strong>#{{ selectedRunDetail.id }} · {{ selectedRunDetail.status }}</strong>
            <a-button
              size="mini"
              type="primary"
              @click="replayRunOnCanvas(selectedRunDetail)"
            >
              {{ t('workflow.runsReplayOnCanvas') }}
            </a-button>
          </div>
          <a-alert
            v-if="selectedRunDetail.errorMessage"
            type="error"
            style="margin-bottom: 10px"
          >
            {{ selectedRunDetail.errorMessage }}
          </a-alert>
          <a-timeline>
            <a-timeline-item
              v-for="nr in selectedRunDetail.nodeRuns"
              :key="nr.id"
              :dot-color="nr.status === 'ERROR' || nr.status === 'FAILED' ? '#f53f3f' : '#165dff'"
            >
              <div class="trace-item">
                <div class="trace-head">
                  <strong>{{ nr.nodeLabel || nr.nodeId }} ({{ nr.nodeType }})</strong>
                  <a-space size="mini">
                    <a-tag
                      size="small"
                      :color="traceColor(nr.status)"
                      >{{ nr.status }}</a-tag
                    >
                    <span class="trace-ms">{{ nr.latencyMs }}ms</span>
                  </a-space>
                </div>
                <pre
                  v-if="nr.maskedOutput"
                  class="trace-json"
                  >{{ JSON.stringify(nr.maskedOutput, null, 2) }}</pre
                >
              </div>
            </a-timeline-item>
          </a-timeline>
        </div>
      </a-spin>
    </a-drawer>
  </div>
</template>

<script setup lang="ts">
import {
  dryRunWorkflow,
  getWorkflow,
  getWorkflowRunDetail,
  listWorkflowRuns,
  publishWorkflow,
  updateWorkflowDraft,
  validateWorkflow
} from '@/api/workflow'
import { useAuthStore } from '@/store/auth'
import type {
  WorkflowDetailItem,
  WorkflowDsl,
  WorkflowDryRunNodeTrace,
  WorkflowDryRunResult,
  WorkflowExposureMode,
  WorkflowNode,
  WorkflowNodeType,
  WorkflowRunDetailItem,
  WorkflowRunSummaryItem
} from '@/types/workflow'
import { Message } from '@arco-design/web-vue'
import {
  IconApps,
  IconCheckCircle,
  IconHistory,
  IconLeft,
  IconPlayArrow,
  IconSave,
  IconSend
} from '@arco-design/web-vue/es/icon'
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRoute, useRouter } from 'vue-router'

const NODE_WIDTH = 210
const NODE_HEIGHT = 86

const NODE_PALETTE: Array<{ type: WorkflowNodeType; color: string }> = [
  { type: 'start', color: '#00b42a' },
  { type: 'llm', color: '#165dff' },
  { type: 'knowledge_retrieval', color: '#0fc6c2' },
  { type: 'condition', color: '#ff7d00' },
  { type: 'human_input', color: '#722ed1' },
  { type: 'http_api', color: '#f5319d' },
  { type: 'sub_workflow', color: '#3491fa' },
  { type: 'end', color: '#4e5969' }
]

const { t } = useI18n()
const route = useRoute()
const router = useRouter()
const authStore = useAuthStore()

const workflowId = computed(() => Number(route.params.id))
const hasPerm = (perm: string) => authStore.currentUser?.permissions.includes(perm) === true
const canUpdate = computed(() => hasPerm('AI:workflow:update'))
const canPublish = computed(() => hasPerm('AI:workflow:publish'))
const canTest = computed(() => hasPerm('AI:workflow:test'))

const loading = ref(false)
const saving = ref(false)
const validating = ref(false)
const publishing = ref(false)
const dryRunning = ref(false)

const detail = ref<WorkflowDetailItem | null>(null)
const dsl = reactive<WorkflowDsl>({
  schemaVersion: '1.0',
  settings: { recursionLimit: 25, timeoutSeconds: 120 },
  nodes: [],
  edges: []
})

const metaForm = reactive<{
  name: string
  description: string
  targetSystemCode: string
  exposureMode: WorkflowExposureMode
  requiredPermission: string
  enabled: boolean
}>({
  name: '',
  description: '',
  targetSystemCode: 'AI',
  exposureMode: 'AUTO',
  requiredPermission: '',
  enabled: true
})

const samplesText = ref('')
const recursionLimit = ref(25)

const zoom = ref(1)
const inspectorTab = ref('props')
const selectedNodeId = ref<string | null>(null)
const selectedEdgeId = ref<string | null>(null)
const connectingFromId = ref<string | null>(null)
const validationErrors = ref<string[]>([])
const httpBodyJsonText = ref('{}')

const publishVisible = ref(false)
const publishSummary = ref('')

const dryRunVisible = ref(false)
const dryRunQuery = ref('')
const dryRunInputsText = ref('{}')
const dryRunExecuteHttp = ref(false)
const dryRunResult = ref<WorkflowDryRunResult | null>(null)
const dryRunFormModel = computed(() => ({
  userQuery: dryRunQuery.value,
  inputs: dryRunInputsText.value,
  executeHttp: dryRunExecuteHttp.value
}))

const runsVisible = ref(false)
const runsLoading = ref(false)
const runsList = ref<WorkflowRunSummaryItem[]>([])
const selectedRunDetail = ref<WorkflowRunDetailItem | null>(null)
const replayedRunId = ref<number | null>(null)
const replayedTraces = ref<WorkflowDryRunNodeTrace[]>([])

// Drag state
const draggingNodeId = ref<string | null>(null)
const dragOffset = reactive({ x: 0, y: 0 })
const canvasViewportRef = ref<HTMLElement | null>(null)

const selectedNode = computed(() => dsl.nodes.find((n) => n.id === selectedNodeId.value) ?? null)
const selectedEdge = computed(() => dsl.edges.find((e) => e.id === selectedEdgeId.value) ?? null)

const effectiveMode = computed(() => {
  if (metaForm.exposureMode !== 'AUTO') return metaForm.exposureMode
  return dsl.nodes.some((n) => n.type === 'human_input') ? 'SUBGRAPH' : 'TOOL'
})

const traceByNodeId = computed<Record<string, WorkflowDryRunNodeTrace>>(() => {
  const map: Record<string, WorkflowDryRunNodeTrace> = {}
  const active =
    replayedTraces.value.length > 0 ? replayedTraces.value : (dryRunResult.value?.nodeTraces ?? [])
  for (const tr of active) {
    map[tr.nodeId] = tr
  }
  return map
})

const stageSize = computed(() => {
  let maxX = 1200
  let maxY = 680
  for (const n of dsl.nodes) {
    maxX = Math.max(maxX, (n.position?.x ?? 0) + NODE_WIDTH + 220)
    maxY = Math.max(maxY, (n.position?.y ?? 0) + NODE_HEIGHT + 220)
  }
  return { width: maxX, height: maxY }
})

const edgeGeometries = computed(() => {
  const nodeMap = new Map(dsl.nodes.map((n) => [n.id, n]))
  return dsl.edges
    .map((e) => {
      const src = nodeMap.get(e.source)
      const tgt = nodeMap.get(e.target)
      if (!src || !tgt) return null
      const x1 = (src.position?.x ?? 80) + NODE_WIDTH
      const y1 = (src.position?.y ?? 120) + NODE_HEIGHT / 2
      const x2 = tgt.position?.x ?? 80
      const y2 = (tgt.position?.y ?? 120) + NODE_HEIGHT / 2
      const dx = Math.max(60, Math.abs(x2 - x1) * 0.45)
      const path = `M ${x1} ${y1} C ${x1 + dx} ${y1}, ${x2 - dx} ${y2}, ${x2} ${y2}`
      const badgeRaw = e.label?.trim() || e.condition?.trim() || ''
      const badgeText = badgeRaw.length > 22 ? `${badgeRaw.slice(0, 20)}…` : badgeRaw
      return {
        id: e.id,
        path,
        midX: (x1 + x2) / 2,
        midY: (y1 + y2) / 2,
        badgeText,
        badgeWidth: Math.max(56, badgeText.length * 8 + 18)
      }
    })
    .filter((item): item is NonNullable<typeof item> => item !== null)
})

const upstreamVariableChips = computed(() => {
  if (!selectedNode.value) return []
  const chips: string[] = []
  for (const n of dsl.nodes) {
    if (n.id === selectedNode.value.id) continue
    if (n.type === 'start') {
      chips.push(`{{${n.id}.userQuery}}`)
    } else if (n.type === 'llm') {
      chips.push(`{{${n.id}.text}}`)
    } else if (n.type === 'knowledge_retrieval') {
      chips.push(`{{${n.id}.context}}`)
    } else if (n.type === 'human_input') {
      const wt = String(n.config?.widgetType || 'TEXT')
      if (wt === 'PASSWORD') chips.push(`{{${n.id}.ticket}}`)
      else if (wt === 'CONFIRM_CARD') chips.push(`{{${n.id}.confirmed}}`)
      else chips.push(`{{${n.id}.value}}`)
    } else if (n.type === 'http_api') {
      chips.push(`{{${n.id}.data}}`, `{{${n.id}.success}}`)
    } else if (n.type === 'sub_workflow') {
      chips.push(`{{${n.id}.replyText}}`)
    }
  }
  return chips
})

watch(selectedNode, (node) => {
  if (node && node.type === 'http_api') {
    const body = node.config?.bodyTemplate
    httpBodyJsonText.value = body ? JSON.stringify(body, null, 2) : '{}'
  }
})

const nodeColor = (type: WorkflowNodeType) =>
  NODE_PALETTE.find((p) => p.type === type)?.color ?? '#165dff'

const traceColor = (state: string) => {
  const upper = (state || '').toUpperCase()
  if (upper === 'DONE' || upper === 'COMPLETED') return 'green'
  if (upper === 'INTERRUPTED') return 'orange'
  if (upper === 'ERROR' || upper === 'FAILED') return 'red'
  return 'arcoblue'
}

const findNodeLabel = (id: string) => dsl.nodes.find((n) => n.id === id)?.label ?? id

const summarizeNode = (node: WorkflowNode): string => {
  const cfg = node.config || {}
  if (node.type === 'llm')
    return `${cfg.modelRole || 'DEFAULT'} · ${cfg.jsonMode ? 'JSON' : 'Text'}`
  if (node.type === 'knowledge_retrieval')
    return `Top-${cfg.topK ?? 4} · ${cfg.useRerank ? 'Rerank' : 'Hybrid'}`
  if (node.type === 'human_input') return String(cfg.widgetType || 'TEXT')
  if (node.type === 'http_api') return `${cfg.method || 'GET'} ${cfg.targetServiceCode || ''}`
  if (node.type === 'sub_workflow') return String(cfg.subWorkflowCode || '未指定子流程')
  if (node.type === 'condition') return '条件分支路由'
  if (node.type === 'start') return '接收对话输入'
  return '汇总最终回复'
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

const numListCfg = (node: WorkflowNode, key: string): string => {
  const val = node.config?.[key]
  return Array.isArray(val) ? val.join(',') : ''
}

const strListCfg = (node: WorkflowNode, key: string): string => {
  const val = node.config?.[key]
  return Array.isArray(val) ? val.join(',') : ''
}

const setCfg = (node: WorkflowNode, key: string, value: unknown) => {
  if (!node.config) node.config = {}
  node.config[key] = value
}

const setNumListCfg = (node: WorkflowNode, key: string, raw: string) => {
  const nums = raw
    .split(',')
    .map((s) => Number(s.trim()))
    .filter((n) => Number.isFinite(n) && n > 0)
  setCfg(node, key, nums)
}

const setStrListCfg = (node: WorkflowNode, key: string, raw: string) => {
  const items = raw
    .split(',')
    .map((s) => s.trim())
    .filter(Boolean)
  setCfg(node, key, items)
}

const onWidgetTypeChange = (node: WorkflowNode, widgetType: string) => {
  setCfg(node, 'widgetType', widgetType)
  if (widgetType === 'PASSWORD') {
    setCfg(node, 'sensitive', true)
  } else {
    setCfg(node, 'sensitive', false)
  }
}

const syncHttpBodyJson = () => {
  if (!selectedNode.value || selectedNode.value.type !== 'http_api') return
  const raw = httpBodyJsonText.value.trim()
  if (!raw) {
    setCfg(selectedNode.value, 'bodyTemplate', {})
    return
  }
  try {
    const parsed = JSON.parse(raw)
    setCfg(selectedNode.value, 'bodyTemplate', parsed)
  } catch {
    Message.warning('Body 模板不是合法的 JSON 格式')
  }
}

const copyOrInsertVariable = async (chip: string) => {
  try {
    await navigator.clipboard.writeText(chip)
    Message.success(`已复制变量引用 ${chip}`)
  } catch {
    Message.info(chip)
  }
}

const loadDetail = async () => {
  loading.value = true
  try {
    const res = await getWorkflow(workflowId.value)
    detail.value = res
    metaForm.name = res.name
    metaForm.description = res.description || ''
    metaForm.targetSystemCode = res.targetSystemCode || 'AI'
    metaForm.exposureMode = res.exposureMode || 'AUTO'
    metaForm.requiredPermission = res.requiredPermission || ''
    metaForm.enabled = res.enabled
    samplesText.value = (res.sampleUtterances || []).join('\n')

    const incoming = res.draftDsl || { nodes: [], edges: [] }
    dsl.schemaVersion = incoming.schemaVersion || '1.0'
    recursionLimit.value = incoming.settings?.recursionLimit ?? 25
    dsl.settings = {
      recursionLimit: recursionLimit.value,
      timeoutSeconds: incoming.settings?.timeoutSeconds ?? 120
    }
    dsl.nodes = (incoming.nodes || []).map((n, idx) => ({
      ...n,
      position: n.position ?? { x: 80 + idx * 250, y: 180 },
      config: { ...(n.config || {}) }
    }))
    dsl.edges = (incoming.edges || []).map((e) => ({ ...e }))

    if (dsl.nodes.length > 0 && !selectedNodeId.value) {
      selectedNodeId.value = dsl.nodes[0].id
    }
  } finally {
    loading.value = false
  }
}

const addNode = (type: WorkflowNodeType) => {
  if (type === 'start' && dsl.nodes.some((n) => n.type === 'start')) {
    Message.warning('工作流只能包含一个开始节点')
    return
  }
  const seq = dsl.nodes.length + 1
  const id = `n_${type.split('_')[0]}_${seq}`
  const last = dsl.nodes[dsl.nodes.length - 1]
  const pos = last?.position ? { x: last.position.x + 250, y: last.position.y } : { x: 80, y: 180 }

  const defaultConfigs: Record<WorkflowNodeType, Record<string, unknown>> = {
    start: {},
    llm: { modelRole: 'DEFAULT', jsonMode: false, prompt: '{{n_start.userQuery}}' },
    knowledge_retrieval: {
      knowledgeBaseIds: [],
      queryTemplate: '{{n_start.userQuery}}',
      topK: 4,
      useRerank: true
    },
    condition: {},
    human_input: {
      widgetType: 'CONFIRM_CARD',
      riskLevel: 'WRITE',
      promptTemplate: '请确认是否继续执行当前操作？'
    },
    http_api: {
      targetServiceCode: 'MGR',
      method: 'GET',
      path: '/api/baosys-manager/v1/users',
      sensitiveKeys: [],
      bodyTemplate: {}
    },
    sub_workflow: { subWorkflowCode: '', queryTemplate: '{{n_start.userQuery}}' },
    end: { replyTemplate: '' }
  }

  dsl.nodes.push({
    id,
    type,
    label: t(`workflow.nodeTypes.${type}`),
    position: pos,
    config: defaultConfigs[type]
  })
  selectedNodeId.value = id
  selectedEdgeId.value = null
  inspectorTab.value = 'props'
}

const removeNode = (id: string) => {
  dsl.nodes = dsl.nodes.filter((n) => n.id !== id)
  dsl.edges = dsl.edges.filter((e) => e.source !== id && e.target !== id)
  if (selectedNodeId.value === id) selectedNodeId.value = null
  if (connectingFromId.value === id) connectingFromId.value = null
}

const removeEdge = (id: string) => {
  dsl.edges = dsl.edges.filter((e) => e.id !== id)
  if (selectedEdgeId.value === id) selectedEdgeId.value = null
}

const startConnect = (sourceId: string) => {
  connectingFromId.value = connectingFromId.value === sourceId ? null : sourceId
}

const onNodeClick = (node: WorkflowNode) => {
  if (connectingFromId.value && connectingFromId.value !== node.id) {
    if (node.type === 'start') {
      Message.warning('开始节点不能作为连线目标')
      connectingFromId.value = null
      return
    }
    const exists = dsl.edges.some(
      (e) => e.source === connectingFromId.value && e.target === node.id
    )
    if (!exists) {
      const edgeId = `e_${Date.now().toString(36)}`
      dsl.edges.push({
        id: edgeId,
        source: connectingFromId.value,
        target: node.id
      })
      selectedEdgeId.value = edgeId
      selectedNodeId.value = null
    }
    connectingFromId.value = null
    inspectorTab.value = 'props'
    return
  }
  selectedNodeId.value = node.id
  selectedEdgeId.value = null
  inspectorTab.value = 'props'
}

const selectEdge = (edgeId: string) => {
  connectingFromId.value = null
  selectedEdgeId.value = edgeId
  selectedNodeId.value = null
  inspectorTab.value = 'props'
}

const clearSelection = () => {
  connectingFromId.value = null
  selectedNodeId.value = null
  selectedEdgeId.value = null
}

const onNodeMouseDown = (event: MouseEvent, node: WorkflowNode) => {
  if (event.button !== 0 || connectingFromId.value) return
  const viewport = canvasViewportRef.value
  if (!viewport) return
  const rect = viewport.getBoundingClientRect()
  const pointerX = (event.clientX - rect.left + viewport.scrollLeft) / zoom.value
  const pointerY = (event.clientY - rect.top + viewport.scrollTop) / zoom.value
  draggingNodeId.value = node.id
  dragOffset.x = pointerX - (node.position?.x ?? 80)
  dragOffset.y = pointerY - (node.position?.y ?? 120)
}

const onCanvasMouseMove = (event: MouseEvent) => {
  if (!draggingNodeId.value) return
  const viewport = canvasViewportRef.value
  if (!viewport) return
  const node = dsl.nodes.find((n) => n.id === draggingNodeId.value)
  if (!node) return
  const rect = viewport.getBoundingClientRect()
  const pointerX = (event.clientX - rect.left + viewport.scrollLeft) / zoom.value
  const pointerY = (event.clientY - rect.top + viewport.scrollTop) / zoom.value
  node.position = {
    x: Math.max(24, Math.round(pointerX - dragOffset.x)),
    y: Math.max(24, Math.round(pointerY - dragOffset.y))
  }
}

const onCanvasMouseUp = () => {
  draggingNodeId.value = null
}

const adjustZoom = (delta: number) => {
  zoom.value = Math.min(1.5, Math.max(0.6, Number((zoom.value + delta).toFixed(2))))
}

const autoLayout = () => {
  const startNode = dsl.nodes.find((n) => n.type === 'start') ?? dsl.nodes[0]
  if (!startNode) return
  const depth = new Map<string, number>()
  const queue: string[] = [startNode.id]
  depth.set(startNode.id, 0)
  while (queue.length > 0) {
    const curr = queue.shift()!
    const d = depth.get(curr) ?? 0
    for (const e of dsl.edges) {
      if (e.source === curr && !depth.has(e.target)) {
        depth.set(e.target, d + 1)
        queue.push(e.target)
      }
    }
  }
  const columns = new Map<number, WorkflowNode[]>()
  for (const n of dsl.nodes) {
    const col = depth.get(n.id) ?? 0
    const list = columns.get(col) ?? []
    list.push(n)
    columns.set(col, list)
  }
  for (const [col, list] of columns.entries()) {
    list.forEach((node, idx) => {
      node.position = {
        x: 60 + col * 260,
        y: 100 + idx * 140
      }
    })
  }
}

const buildCurrentDslPayload = (): WorkflowDsl => ({
  schemaVersion: dsl.schemaVersion || '1.0',
  settings: {
    recursionLimit: recursionLimit.value || 25,
    timeoutSeconds: dsl.settings?.timeoutSeconds ?? 120
  },
  nodes: dsl.nodes.map((n) => ({
    id: n.id,
    type: n.type,
    label: n.label,
    position: n.position ?? { x: 80, y: 160 },
    config: { ...(n.config || {}) }
  })),
  edges: dsl.edges.map((e) => ({
    id: e.id,
    source: e.source,
    target: e.target,
    ...(e.condition?.trim() ? { condition: e.condition.trim() } : {}),
    ...(e.label?.trim() ? { label: e.label.trim() } : {})
  }))
})

const handleSave = async (): Promise<boolean> => {
  if (!metaForm.name.trim()) {
    Message.warning(t('kb.requiredFieldsHint'))
    return false
  }
  saving.value = true
  try {
    const samples = samplesText.value
      .split('\n')
      .map((s) => s.trim())
      .filter(Boolean)
    const updated = await updateWorkflowDraft(workflowId.value, {
      name: metaForm.name.trim(),
      description: metaForm.description.trim(),
      targetSystemCode: metaForm.targetSystemCode.trim() || 'AI',
      exposureMode: metaForm.exposureMode,
      requiredPermission: metaForm.requiredPermission.trim() || null,
      sampleUtterances: samples,
      draftDsl: buildCurrentDslPayload(),
      enabled: metaForm.enabled
    })
    detail.value = updated
    Message.success(t('common.saveSuccess'))
    return true
  } finally {
    saving.value = false
  }
}

const handleValidate = async () => {
  if (canUpdate.value) {
    const ok = await handleSave()
    if (!ok) return
  }
  validating.value = true
  try {
    const res = await validateWorkflow(workflowId.value)
    validationErrors.value = res.errors || []
    if (res.valid) {
      Message.success(
        t('workflow.validatePassed', {
          nodes: res.nodeCount,
          edges: res.edgeCount,
          mode: res.effectiveExposureMode
        })
      )
    } else {
      Message.error(t('workflow.validateFailed', { count: res.errors.length }))
    }
  } finally {
    validating.value = false
  }
}

const openPublishModal = () => {
  publishSummary.value = ''
  publishVisible.value = true
}

const handlePublish = async () => {
  if (canUpdate.value) {
    const ok = await handleSave()
    if (!ok) return
  }
  publishing.value = true
  try {
    const ver = await publishWorkflow(workflowId.value, publishSummary.value.trim())
    Message.success(t('workflow.publishSuccess', { version: ver.version }))
    publishVisible.value = false
    validationErrors.value = []
    await loadDetail()
  } finally {
    publishing.value = false
  }
}

const openDryRun = () => {
  if (!dryRunQuery.value) {
    dryRunQuery.value = detail.value?.sampleUtterances?.[0] || ''
  }
  dryRunVisible.value = true
}

const handleDryRun = async () => {
  if (!dryRunQuery.value.trim()) {
    Message.warning(t('kb.requiredFieldsHint'))
    return
  }
  let parsedInputs: Record<string, unknown> = {}
  if (dryRunInputsText.value.trim()) {
    try {
      parsedInputs = JSON.parse(dryRunInputsText.value.trim())
    } catch {
      Message.warning('初始输入 JSON 格式不正确')
      return
    }
  }
  dryRunning.value = true
  try {
    replayedRunId.value = null
    replayedTraces.value = []
    dryRunResult.value = await dryRunWorkflow(workflowId.value, {
      userQuery: dryRunQuery.value.trim(),
      inputs: parsedInputs,
      draftDslOverride: buildCurrentDslPayload(),
      executeHttp: dryRunExecuteHttp.value
    })
  } finally {
    dryRunning.value = false
  }
}

const openRunsDrawer = async () => {
  runsVisible.value = true
  runsLoading.value = true
  try {
    runsList.value = await listWorkflowRuns({ workflowId: workflowId.value, limit: 30 })
    if (runsList.value.length > 0) {
      await inspectRun(runsList.value[0].id)
    } else {
      selectedRunDetail.value = null
    }
  } finally {
    runsLoading.value = false
  }
}

const inspectRun = async (runId: number) => {
  selectedRunDetail.value = await getWorkflowRunDetail(runId)
}

const replayRunOnCanvas = (run: WorkflowRunDetailItem) => {
  replayedRunId.value = run.id
  replayedTraces.value = run.nodeRuns.map((nr) => ({
    nodeId: nr.nodeId,
    nodeType: nr.nodeType,
    label: nr.nodeLabel || nr.nodeId,
    state: nr.status,
    latencyMs: nr.latencyMs,
    outputPreview: nr.maskedOutput,
    errorMessage: nr.errorMessage
  }))
  runsVisible.value = false
  Message.success(t('workflow.runsReplayingHint', { id: run.id }))
}

const clearReplay = () => {
  replayedRunId.value = null
  replayedTraces.value = []
}

const goBack = () => {
  router.push({ name: 'workflows' })
}

onMounted(() => {
  loadDetail()
})
</script>

<style scoped>
.wf-editor-shell {
  display: flex;
  flex-direction: column;
  height: calc(100vh - 96px);
  min-height: 620px;
  background: var(--color-bg-1);
  border-radius: 8px;
  overflow: hidden;
  border: 1px solid var(--color-border-2);
}

.editor-topbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 10px 16px;
  border-bottom: 1px solid var(--color-border-2);
  background: var(--color-bg-2);
}

.topbar-left {
  display: flex;
  align-items: center;
  gap: 12px;
}

.wf-title-block {
  display: flex;
  align-items: center;
  gap: 8px;
}

.wf-title {
  font-weight: 600;
  font-size: 15px;
}

.validation-banner {
  padding: 8px 16px 0;
}

.err-list {
  margin: 4px 0 0;
  padding-left: 18px;
}

.studio-spin {
  flex: 1;
  min-height: 0;
  width: 100%;
}

.studio-spin :deep(.arco-spin-children) {
  height: 100%;
}

.studio-body {
  display: flex;
  height: 100%;
  min-height: 0;
}

.node-palette {
  width: 210px;
  flex-shrink: 0;
  border-right: 1px solid var(--color-border-2);
  padding: 12px;
  display: flex;
  flex-direction: column;
  background: var(--color-bg-2);
  overflow-y: auto;
}

.panel-heading {
  font-size: 13px;
  font-weight: 600;
  margin-bottom: 10px;
  color: var(--color-text-1);
}

.palette-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.palette-item {
  padding: 8px 10px;
  border-radius: 6px;
  border: 1px solid var(--color-border-2);
  border-left: 4px solid #165dff;
  background: var(--color-bg-1);
  cursor: pointer;
  transition: all 0.15s ease;
}

.palette-item:hover {
  border-color: #165dff;
  transform: translateX(2px);
}

.palette-item-title {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 13px;
  font-weight: 500;
}

.type-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
}

.palette-item-sub {
  margin-top: 2px;
  font-size: 11px;
  color: var(--color-text-3);
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
}

.palette-tip {
  margin-top: auto;
  padding-top: 12px;
  font-size: 12px;
  line-height: 1.5;
  color: var(--color-text-3);
}

.dag-canvas-viewport {
  flex: 1;
  position: relative;
  overflow: auto;
  background-color: var(--color-fill-1);
  background-image: radial-gradient(var(--color-border-3) 1px, transparent 1px);
  background-size: 20px 20px;
}

.canvas-controls {
  position: sticky;
  top: 10px;
  left: 12px;
  z-index: 20;
  display: inline-block;
}

.connecting-banner {
  position: sticky;
  top: 10px;
  left: 50%;
  transform: translateX(-50%);
  z-index: 25;
  display: inline-block;
  background: #165dff;
  color: #ffffff;
  padding: 6px 14px;
  border-radius: 16px;
  font-size: 12px;
  cursor: pointer;
  box-shadow: 0 4px 12px rgba(22, 93, 255, 0.3);
}

.dag-stage {
  position: relative;
}

.dag-svg {
  position: absolute;
  top: 0;
  left: 0;
  pointer-events: none;
}

.svg-edge-group {
  pointer-events: auto;
  cursor: pointer;
}

.edge-hit-area {
  fill: none;
  stroke: transparent;
  stroke-width: 14;
}

.edge-line {
  fill: none;
  stroke: #86909c;
  stroke-width: 2;
  transition: stroke 0.15s ease;
}

.edge-line.selected {
  stroke: #165dff;
  stroke-width: 3;
}

.edge-label-text {
  font-size: 11px;
  fill: #1d2129;
}

.dag-node {
  position: absolute;
  width: 210px;
  min-height: 86px;
  padding: 8px 10px;
  border-radius: 8px;
  background: var(--color-bg-2);
  border: 1px solid var(--color-border-2);
  border-top: 4px solid #165dff;
  box-shadow: 0 2px 8px rgba(0, 0, 0, 0.06);
  cursor: grab;
  user-select: none;
  transition:
    box-shadow 0.15s ease,
    border-color 0.15s ease;
}

.dag-node:active {
  cursor: grabbing;
}

.dag-node.selected {
  border-color: #165dff;
  box-shadow: 0 0 0 2px rgba(22, 93, 255, 0.25);
}

.dag-node.connect-source {
  box-shadow: 0 0 0 3px rgba(22, 93, 255, 0.4);
}

.dag-node.connect-target:hover {
  border-color: #00b42a;
  box-shadow: 0 0 0 3px rgba(0, 180, 42, 0.3);
}

.node-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 4px;
}

.node-type-badge {
  color: #ffffff;
  font-size: 11px;
  padding: 1px 6px;
  border-radius: 4px;
}

.node-id {
  font-size: 11px;
  color: var(--color-text-3);
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
}

.node-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--color-text-1);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.node-summary {
  margin-top: 3px;
  font-size: 11px;
  color: var(--color-text-3);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.node-trace-badge {
  margin-top: 6px;
}

.handle {
  position: absolute;
  top: 50%;
  width: 12px;
  height: 12px;
  border-radius: 50%;
  transform: translateY(-50%);
  border: 2px solid #ffffff;
}

.handle-in {
  left: -7px;
  background: #86909c;
}

.handle-out {
  right: -7px;
  background: #165dff;
  cursor: crosshair;
}

.handle-out:hover {
  transform: translateY(-50%) scale(1.25);
}

.inspector-panel {
  width: 340px;
  flex-shrink: 0;
  border-left: 1px solid var(--color-border-2);
  background: var(--color-bg-2);
  overflow-y: auto;
  padding: 6px 12px 16px;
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

.var-chips-box {
  margin-bottom: 10px;
  padding: 8px;
  border-radius: 6px;
  background: var(--color-fill-1);
}

.var-chips-title {
  font-size: 11px;
  color: var(--color-text-3);
  margin-bottom: 6px;
}

.var-chips-list {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
}

.var-chip {
  cursor: pointer;
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
}

.dryrun-result {
  margin-top: 8px;
}

.dryrun-reply {
  white-space: pre-wrap;
  margin-top: 4px;
}

.dryrun-engine {
  margin-top: 4px;
  font-size: 12px;
  color: var(--color-text-3);
}

.traces-heading {
  margin: 14px 0 10px;
  font-weight: 600;
  font-size: 13px;
}

.trace-item {
  padding: 8px 10px;
  border-radius: 6px;
  background: var(--color-fill-1);
}

.trace-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
}

.trace-ms {
  font-size: 12px;
  color: var(--color-text-3);
}

.trace-json {
  margin: 6px 0 0;
  font-size: 11px;
  max-height: 160px;
  overflow: auto;
  background: var(--color-bg-1);
  padding: 6px;
  border-radius: 4px;
}

.runs-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.run-row {
  padding: 10px 12px;
  border-radius: 6px;
  border: 1px solid var(--color-border-2);
  cursor: pointer;
  transition: border-color 0.15s ease;
}

.run-row:hover,
.run-row.active {
  border-color: #165dff;
  background: var(--color-fill-1);
}

.run-row-top,
.run-row-meta,
.run-detail-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
}

.run-row-meta {
  margin-top: 4px;
  font-size: 12px;
  color: var(--color-text-3);
}

.run-detail-head {
  margin-bottom: 10px;
}
</style>
