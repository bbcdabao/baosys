<template>
  <a-drawer
    :visible="visible"
    :title="editingId ? t('template.editTitle') : t('template.createTitle')"
    width="min(860px, 100vw)"
    :ok-loading="submitting"
    :ok-text="t('common.save')"
    :cancel-text="t('common.cancel')"
    unmount-on-close
    @cancel="emit('update:visible', false)"
    @before-ok="handleSave"
  >
    <div
      v-if="!editingId"
      class="preset-bar"
    >
      <div class="preset-label">{{ t('template.quickPresetLabel') }}</div>
      <a-space wrap>
        <a-button
          v-for="preset in MANAGER_TEMPLATE_PRESETS"
          :key="preset.templateCode"
          size="mini"
          @click="applyPreset(preset)"
        >
          {{ preset.templateCode }} · {{ preset.name }}
        </a-button>
      </a-space>
    </div>

    <a-tabs v-model:active-key="activeTab">
      <a-tab-pane
        key="basic"
        :title="t('template.tabBasic')"
      >
        <a-form
          :model="form"
          layout="vertical"
        >
          <a-row :gutter="16">
            <a-col :span="12">
              <a-form-item
                :label="t('template.templateCode')"
                required
              >
                <a-input
                  v-model="form.templateCode"
                  :disabled="editingId !== null"
                  :placeholder="t('template.templateCodePlaceholder')"
                />
              </a-form-item>
            </a-col>
            <a-col :span="12">
              <a-form-item
                :label="t('template.name')"
                required
              >
                <a-input
                  v-model="form.name"
                  :placeholder="t('template.namePlaceholder')"
                />
              </a-form-item>
            </a-col>
          </a-row>

          <a-row :gutter="16">
            <a-col :span="8">
              <a-form-item
                :label="t('template.targetSystemCode')"
                required
              >
                <a-input
                  v-model="form.targetSystemCode"
                  placeholder="MGR"
                />
              </a-form-item>
            </a-col>
            <a-col :span="16">
              <a-form-item
                :label="t('template.targetService')"
                required
              >
                <a-select
                  v-model="form.targetServiceId"
                  :placeholder="t('template.targetServicePlaceholder')"
                >
                  <a-option
                    v-for="svc in targetServices"
                    :key="svc.id"
                    :value="svc.id"
                  >
                    {{ svc.serviceCode }} · {{ svc.name }} ({{
                      svc.displayEndpoint || svc.baseUrl
                    }})
                  </a-option>
                </a-select>
              </a-form-item>
            </a-col>
          </a-row>

          <a-row :gutter="16">
            <a-col :span="12">
              <a-form-item :label="t('template.requiredPermission')">
                <a-input
                  v-model="form.requiredPermission"
                  :placeholder="t('template.requiredPermissionPlaceholder')"
                />
              </a-form-item>
            </a-col>
            <a-col :span="12">
              <a-form-item :label="t('template.riskFilterPlaceholder')">
                <a-select v-model="form.riskLevel">
                  <a-option value="READ">{{ t('template.riskRead') }}</a-option>
                  <a-option value="WRITE">{{ t('template.riskWrite') }}</a-option>
                  <a-option value="DANGEROUS">{{ t('template.riskDangerous') }}</a-option>
                </a-select>
              </a-form-item>
            </a-col>
          </a-row>

          <a-form-item
            :label="t('template.intentDescription')"
            required
          >
            <a-textarea
              v-model="form.intentDescription"
              :auto-size="{ minRows: 3, maxRows: 6 }"
              :placeholder="t('template.intentDescriptionPlaceholder')"
            />
          </a-form-item>

          <a-form-item :label="t('template.sampleUtterances')">
            <a-textarea
              v-model="sampleUtterancesText"
              :auto-size="{ minRows: 3, maxRows: 6 }"
              :placeholder="t('template.sampleUtterancesPlaceholder')"
            />
          </a-form-item>

          <a-checkbox v-model="form.enabled">{{ t('common.enabled') }}</a-checkbox>
        </a-form>
      </a-tab-pane>

      <a-tab-pane
        key="http"
        :title="t('template.tabHttp')"
      >
        <a-form
          :model="form"
          layout="vertical"
        >
          <a-row :gutter="16">
            <a-col :span="6">
              <a-form-item
                :label="t('template.httpMethod')"
                required
              >
                <a-select v-model="form.httpMethod">
                  <a-option value="GET">GET</a-option>
                  <a-option value="POST">POST</a-option>
                  <a-option value="PUT">PUT</a-option>
                  <a-option value="DELETE">DELETE</a-option>
                  <a-option value="PATCH">PATCH</a-option>
                </a-select>
              </a-form-item>
            </a-col>
            <a-col :span="18">
              <a-form-item
                :label="t('template.pathTemplate')"
                required
              >
                <a-input
                  v-model="form.pathTemplate"
                  :placeholder="t('template.pathTemplatePlaceholder')"
                />
              </a-form-item>
            </a-col>
          </a-row>

          <a-row :gutter="16">
            <a-col :span="12">
              <a-form-item :label="t('template.authMode')">
                <a-select v-model="form.authMode">
                  <a-option value="USER_JWT_PASSTHROUGH">{{
                    t('service.authPassthrough')
                  }}</a-option>
                  <a-option value="STATIC_HEADER">{{ t('service.authStaticHeader') }}</a-option>
                  <a-option value="NONE">{{ t('service.authNone') }}</a-option>
                </a-select>
              </a-form-item>
            </a-col>
            <a-col :span="12">
              <a-form-item :label="t('template.responseExtractPath')">
                <a-input
                  v-model="form.responseExtractPath"
                  :placeholder="t('template.responseExtractPathPlaceholder')"
                />
              </a-form-item>
            </a-col>
          </a-row>

          <a-form-item
            :label="t('template.queryParams')"
            :extra="t('template.queryParamsHint')"
          >
            <a-textarea
              v-model="queryTemplateJson"
              :auto-size="{ minRows: 2, maxRows: 5 }"
              placeholder='{"name": "{{name}}"}'
            />
          </a-form-item>

          <a-form-item
            :label="t('template.bodyTemplate')"
            :extra="t('template.bodyTemplateHint')"
          >
            <a-textarea
              v-model="form.bodyTemplate"
              :auto-size="{ minRows: 4, maxRows: 10 }"
              placeholder='{"name": "{{name}}", "enabled": {{enabled}}}'
            />
          </a-form-item>

          <a-form-item :label="t('template.replyMode')">
            <a-radio-group v-model="form.replyMode">
              <a-radio value="LLM_SUMMARY">{{ t('template.replyLlmSummary') }}</a-radio>
              <a-radio value="DIRECT_TEMPLATE">{{ t('template.replyDirectTemplate') }}</a-radio>
            </a-radio-group>
          </a-form-item>

          <a-form-item
            v-if="form.replyMode === 'LLM_SUMMARY'"
            :label="t('template.answerPrompt')"
          >
            <a-textarea
              v-model="form.answerPrompt"
              :auto-size="{ minRows: 2, maxRows: 4 }"
            />
          </a-form-item>
          <a-form-item
            v-else
            :label="t('template.directReplyTemplate')"
          >
            <a-textarea
              v-model="form.directReplyTemplate"
              :auto-size="{ minRows: 2, maxRows: 4 }"
            />
          </a-form-item>

          <a-divider />

          <div class="slot-toolbar">
            <div>
              <strong>{{ t('template.workflowStepsTitle') }}</strong>
              <div class="step-hint">{{ t('template.workflowStepsHint') }}</div>
            </div>
            <a-button
              type="primary"
              size="small"
              @click="addWorkflowStep"
            >
              {{ t('template.addStep') }}
            </a-button>
          </div>

          <div
            v-if="workflowSteps.length > 0"
            class="step-flow-bar"
          >
            <template
              v-for="(step, sIdx) in workflowSteps"
              :key="`flow-${sIdx}`"
            >
              <a-tag color="purple">
                #{{ sIdx + 1 }} {{ step.name || step.stepKey || 'step' }} · {{ step.httpMethod }}
                {{ step.pathTemplate }}
              </a-tag>
              <span
                v-if="sIdx < workflowSteps.length - 1"
                class="step-flow-arrow"
              >
                →
              </span>
            </template>
          </div>

          <div
            v-for="(step, sIdx) in workflowSteps"
            :key="sIdx"
            class="slot-card"
          >
            <div class="slot-card-header">
              <a-space>
                <a-tag color="purple">Step #{{ sIdx + 1 }}</a-tag>
                <strong>{{ step.name || step.stepKey || 'new_step' }}</strong>
                <a-tag size="small">{{ step.httpMethod }}</a-tag>
              </a-space>
              <a-space size="mini">
                <a-button
                  size="mini"
                  :disabled="sIdx === 0"
                  @click="moveWorkflowStep(sIdx, -1)"
                >
                  {{ t('template.moveUp') }}
                </a-button>
                <a-button
                  size="mini"
                  :disabled="sIdx === workflowSteps.length - 1"
                  @click="moveWorkflowStep(sIdx, 1)"
                >
                  {{ t('template.moveDown') }}
                </a-button>
                <a-button
                  size="mini"
                  status="danger"
                  @click="removeWorkflowStep(sIdx)"
                >
                  {{ t('common.delete') }}
                </a-button>
              </a-space>
            </div>

            <a-row :gutter="12">
              <a-col :span="8">
                <div class="mini-label">{{ t('template.stepKey') }}</div>
                <a-input
                  v-model="step.stepKey"
                  size="small"
                  placeholder="create_user"
                />
              </a-col>
              <a-col :span="8">
                <div class="mini-label">{{ t('template.stepName') }}</div>
                <a-input
                  v-model="step.name"
                  size="small"
                  placeholder="创建账户"
                />
              </a-col>
              <a-col :span="8">
                <div class="mini-label">{{ t('template.stepTargetService') }}</div>
                <a-select
                  v-model="step.targetServiceId"
                  size="small"
                  allow-clear
                  :placeholder="t('template.targetServicePlaceholder')"
                >
                  <a-option
                    v-for="svc in targetServices"
                    :key="svc.id"
                    :value="svc.id"
                  >
                    {{ svc.serviceCode }} · {{ svc.name }}
                  </a-option>
                </a-select>
              </a-col>
            </a-row>

            <a-row
              :gutter="12"
              style="margin-top: 8px"
            >
              <a-col :span="6">
                <div class="mini-label">{{ t('template.httpMethod') }}</div>
                <a-select
                  v-model="step.httpMethod"
                  size="small"
                >
                  <a-option value="GET">GET</a-option>
                  <a-option value="POST">POST</a-option>
                  <a-option value="PUT">PUT</a-option>
                  <a-option value="DELETE">DELETE</a-option>
                  <a-option value="PATCH">PATCH</a-option>
                </a-select>
              </a-col>
              <a-col :span="12">
                <div class="mini-label">{{ t('template.stepPathTemplate') }}</div>
                <a-input
                  v-model="step.pathTemplate"
                  size="small"
                  placeholder="/api/baosys-manager/v1/users/{{createdUserId}}"
                />
              </a-col>
              <a-col :span="6">
                <div class="mini-label">{{ t('template.responseExtractPath') }}</div>
                <a-input
                  v-model="step.responseExtractPath"
                  size="small"
                  placeholder="$.data"
                />
              </a-col>
            </a-row>

            <a-row
              :gutter="12"
              style="margin-top: 8px"
            >
              <a-col :span="12">
                <div class="mini-label">{{ t('template.queryParams') }}</div>
                <a-textarea
                  v-model="step.queryTemplateJson"
                  :auto-size="{ minRows: 2, maxRows: 4 }"
                  placeholder="{}"
                />
              </a-col>
              <a-col :span="12">
                <div class="mini-label">{{ t('template.stepOutputMappings') }}</div>
                <a-textarea
                  v-model="step.outputMappingsJson"
                  :auto-size="{ minRows: 2, maxRows: 4 }"
                  placeholder='{"createdUserId": "$.id"}'
                />
              </a-col>
            </a-row>

            <div
              class="mini-label"
              style="margin-top: 8px"
            >
              {{ t('template.bodyTemplate') }}
            </div>
            <a-textarea
              v-model="step.bodyTemplate"
              :auto-size="{ minRows: 2, maxRows: 5 }"
            />

            <a-row
              :gutter="12"
              style="margin-top: 8px"
            >
              <a-col :span="8">
                <div class="mini-label">{{ t('template.stepConditionSlot') }}</div>
                <a-input
                  v-model="step.conditionSlotKey"
                  size="small"
                  placeholder="enabled"
                />
              </a-col>
              <a-col :span="8">
                <div class="mini-label">{{ t('template.stepConditionEquals') }}</div>
                <a-input
                  v-model="step.conditionEquals"
                  size="small"
                  placeholder="true"
                />
              </a-col>
              <a-col
                :span="8"
                style="padding-top: 20px"
              >
                <a-checkbox v-model="step.continueOnError">
                  {{ t('template.stepContinueOnError') }}
                </a-checkbox>
              </a-col>
            </a-row>
          </div>
        </a-form>
      </a-tab-pane>

      <a-tab-pane
        key="slots"
        :title="`${t('template.tabSlots')} (${slots.length})`"
      >
        <div class="slot-toolbar">
          <a-space>
            <span>{{ t('template.collectionStrategy') }}:</span>
            <a-select
              v-model="form.collectionStrategy"
              style="width: 240px"
            >
              <a-option value="ONE_BY_ONE">{{ t('template.strategyOneByOne') }}</a-option>
              <a-option value="BATCH_MISSING">{{ t('template.strategyBatchMissing') }}</a-option>
              <a-option value="AUTO_SMART">{{ t('template.strategyAutoSmart') }}</a-option>
            </a-select>
          </a-space>
          <a-button
            type="primary"
            size="small"
            @click="addSlot"
          >
            {{ t('template.addSlot') }}
          </a-button>
        </div>

        <a-empty
          v-if="slots.length === 0"
          :description="t('template.slotEmpty')"
        />

        <div
          v-for="(slot, idx) in slots"
          :key="idx"
          class="slot-card"
        >
          <div class="slot-card-header">
            <a-space>
              <a-tag color="arcoblue">#{{ idx + 1 }}</a-tag>
              <strong>{{ slot.slotKey || 'newSlot' }}</strong>
              <a-tag
                v-if="slot.required"
                color="red"
                size="small"
              >
                {{ t('template.slotRequired') }}
              </a-tag>
              <a-tag
                v-if="slot.sensitive || slot.valueType === 'PASSWORD'"
                color="orange"
                size="small"
              >
                {{ t('template.slotSensitive') }}
              </a-tag>
            </a-space>
            <a-space size="mini">
              <a-button
                size="mini"
                :disabled="idx === 0"
                @click="moveSlot(idx, -1)"
              >
                {{ t('template.moveUp') }}
              </a-button>
              <a-button
                size="mini"
                :disabled="idx === slots.length - 1"
                @click="moveSlot(idx, 1)"
              >
                {{ t('template.moveDown') }}
              </a-button>
              <a-button
                size="mini"
                status="danger"
                @click="removeSlot(idx)"
              >
                {{ t('common.delete') }}
              </a-button>
            </a-space>
          </div>

          <a-row :gutter="12">
            <a-col :span="8">
              <div class="mini-label">{{ t('template.slotKey') }}</div>
              <a-input
                v-model="slot.slotKey"
                size="small"
                placeholder="name"
              />
            </a-col>
            <a-col :span="8">
              <div class="mini-label">{{ t('template.slotLabel') }}</div>
              <a-input
                v-model="slot.label"
                size="small"
                placeholder="账户名称"
              />
            </a-col>
            <a-col :span="8">
              <div class="mini-label">{{ t('template.slotType') }}</div>
              <a-select
                v-model="slot.valueType"
                size="small"
                @change="onSlotTypeChange(slot)"
              >
                <a-option value="STRING">STRING</a-option>
                <a-option value="PASSWORD">PASSWORD (敏感)</a-option>
                <a-option value="INTEGER">INTEGER</a-option>
                <a-option value="NUMBER">NUMBER</a-option>
                <a-option value="BOOLEAN">BOOLEAN</a-option>
                <a-option value="ENUM">ENUM</a-option>
                <a-option value="STRING_ARRAY">STRING_ARRAY</a-option>
              </a-select>
            </a-col>
          </a-row>

          <a-row
            :gutter="12"
            style="margin-top: 8px"
          >
            <a-col :span="16">
              <div class="mini-label">{{ t('template.slotPromptQuestion') }}</div>
              <a-input
                v-model="slot.promptQuestion"
                size="small"
              />
            </a-col>
            <a-col :span="8">
              <div class="mini-label">{{ t('template.slotDefaultValue') }}</div>
              <a-input
                v-model="slot.defaultValueText"
                size="small"
                placeholder='true / 10 / ["AI"]'
              />
            </a-col>
          </a-row>

          <a-row
            :gutter="12"
            style="margin-top: 8px"
          >
            <a-col :span="14">
              <div class="mini-label">{{ t('template.slotExtractHint') }}</div>
              <a-input
                v-model="slot.extractHint"
                size="small"
              />
            </a-col>
            <a-col :span="10">
              <div class="mini-label">{{ t('template.slotEnumOptions') }}</div>
              <a-input
                v-model="slot.enumOptionsText"
                size="small"
                placeholder="MGR, AI"
              />
            </a-col>
          </a-row>

          <a-row
            :gutter="12"
            style="margin-top: 8px"
          >
            <a-col :span="6">
              <div class="mini-label">{{ t('template.slotMinLength') }}</div>
              <a-input-number
                v-model="slot.minLength"
                size="small"
                :min="0"
              />
            </a-col>
            <a-col :span="6">
              <div class="mini-label">{{ t('template.slotMaxLength') }}</div>
              <a-input-number
                v-model="slot.maxLength"
                size="small"
                :min="1"
              />
            </a-col>
            <a-col :span="12">
              <div class="mini-label">{{ t('template.slotErrorPrompt') }}</div>
              <a-input
                v-model="slot.errorPrompt"
                size="small"
              />
            </a-col>
          </a-row>

          <a-row
            :gutter="12"
            style="margin-top: 8px"
          >
            <a-col :span="12">
              <div class="mini-label">{{ t('template.slotLookupTemplate') }}</div>
              <a-input
                v-model="slot.lookupTemplateCode"
                size="small"
                placeholder="MGR_SESSION_LIST"
              />
            </a-col>
            <a-col :span="12">
              <div class="mini-label">{{ t('template.slotLookupQueryParam') }}</div>
              <a-input
                v-model="slot.lookupQueryParamKey"
                size="small"
                placeholder="userName"
              />
            </a-col>
          </a-row>

          <a-space style="margin-top: 8px">
            <a-checkbox v-model="slot.required">{{ t('template.slotRequired') }}</a-checkbox>
            <a-checkbox
              v-model="slot.sensitive"
              :disabled="slot.valueType === 'PASSWORD'"
            >
              {{ t('template.slotSensitive') }}
            </a-checkbox>
            <a-checkbox v-model="slot.widgetGroupInMiniForm">
              {{ t('template.widgetGroupMiniForm') }}
            </a-checkbox>
          </a-space>

          <div class="widget-config-box">
            <div class="widget-config-title">{{ t('template.widgetSectionTitle') }}</div>
            <a-row :gutter="12">
              <a-col :span="10">
                <div class="mini-label">{{ t('template.widgetType') }}</div>
                <a-select
                  v-model="slot.widgetType"
                  size="small"
                  :disabled="slot.valueType === 'PASSWORD' || slot.sensitive"
                >
                  <a-option value="AUTO">{{ t('template.widgetAuto') }}</a-option>
                  <a-option value="TEXT">{{ t('template.widgetText') }}</a-option>
                  <a-option value="PASSWORD">{{ t('template.widgetPassword') }}</a-option>
                  <a-option value="NUMBER">{{ t('template.widgetNumber') }}</a-option>
                  <a-option value="SWITCH">{{ t('template.widgetSwitch') }}</a-option>
                  <a-option value="RADIO">{{ t('template.widgetRadio') }}</a-option>
                  <a-option value="SELECT">{{ t('template.widgetSelect') }}</a-option>
                  <a-option value="MULTI_SELECT">{{ t('template.widgetMultiSelect') }}</a-option>
                  <a-option value="CHECKBOX_GROUP">
                    {{ t('template.widgetCheckboxGroup') }}
                  </a-option>
                  <a-option value="TREE_SELECT">{{ t('template.widgetTreeSelect') }}</a-option>
                  <a-option value="DATE">{{ t('template.widgetDate') }}</a-option>
                  <a-option value="DATE_TIME">{{ t('template.widgetDateTime') }}</a-option>
                </a-select>
              </a-col>
              <a-col :span="14">
                <div class="mini-label">{{ t('template.widgetPlaceholder') }}</div>
                <a-input
                  v-model="slot.widgetPlaceholder"
                  size="small"
                />
              </a-col>
            </a-row>

            <div
              class="mini-label"
              style="margin-top: 8px"
            >
              {{ t('template.widgetStaticOptions') }}
            </div>
            <a-textarea
              v-model="slot.widgetStaticOptionsText"
              :auto-size="{ minRows: 2, maxRows: 4 }"
              placeholder="MGR=后台管理系统&#10;AI=AI 智能中台"
            />

            <div style="margin-top: 8px">
              <a-checkbox v-model="slot.widgetRemoteEnabled">
                {{ t('template.widgetEnableRemote') }}
              </a-checkbox>
            </div>

            <template v-if="slot.widgetRemoteEnabled">
              <a-row
                :gutter="12"
                style="margin-top: 8px"
              >
                <a-col :span="14">
                  <div class="mini-label">{{ t('template.widgetRemotePath') }}</div>
                  <a-input
                    v-model="slot.widgetRemotePath"
                    size="small"
                    placeholder="/api/baosys-manager/v1/systems"
                  />
                </a-col>
                <a-col :span="10">
                  <div class="mini-label">{{ t('template.widgetRemoteItemsPath') }}</div>
                  <a-input
                    v-model="slot.widgetRemoteItemsPath"
                    size="small"
                    placeholder="$.data"
                  />
                </a-col>
              </a-row>
              <a-row
                :gutter="12"
                style="margin-top: 8px"
              >
                <a-col :span="8">
                  <div class="mini-label">{{ t('template.widgetRemoteValueField') }}</div>
                  <a-input
                    v-model="slot.widgetRemoteValueField"
                    size="small"
                    placeholder="systemType"
                  />
                </a-col>
                <a-col :span="8">
                  <div class="mini-label">{{ t('template.widgetRemoteLabelField') }}</div>
                  <a-input
                    v-model="slot.widgetRemoteLabelField"
                    size="small"
                    placeholder="name.zh-CN"
                  />
                </a-col>
                <a-col :span="8">
                  <div class="mini-label">{{ t('template.widgetRemoteChildrenPath') }}</div>
                  <a-input
                    v-model="slot.widgetRemoteChildrenPath"
                    size="small"
                    placeholder="permissions"
                  />
                </a-col>
              </a-row>
              <a-row
                v-if="slot.widgetRemoteChildrenPath.trim()"
                :gutter="12"
                style="margin-top: 8px"
              >
                <a-col :span="8">
                  <div class="mini-label">{{ t('template.widgetRemoteChildValueField') }}</div>
                  <a-input
                    v-model="slot.widgetRemoteChildValueField"
                    size="small"
                    placeholder="code"
                  />
                </a-col>
                <a-col :span="8">
                  <div class="mini-label">{{ t('template.widgetRemoteChildLabelField') }}</div>
                  <a-input
                    v-model="slot.widgetRemoteChildLabelField"
                    size="small"
                    placeholder="name.zh-CN"
                  />
                </a-col>
                <a-col
                  :span="8"
                  style="padding-top: 20px"
                >
                  <a-checkbox v-model="slot.widgetIncludeParentValue">
                    {{ t('template.widgetIncludeParentValue') }}
                  </a-checkbox>
                </a-col>
              </a-row>
            </template>
          </div>
        </div>
      </a-tab-pane>

      <a-tab-pane
        key="safety"
        :title="t('template.tabSafety')"
      >
        <a-form
          :model="form"
          layout="vertical"
        >
          <a-form-item>
            <a-checkbox v-model="form.confirmRequired">
              {{ t('template.confirmRequired') }}
            </a-checkbox>
          </a-form-item>

          <a-form-item
            v-if="form.confirmRequired"
            :label="t('template.confirmPromptTemplate')"
          >
            <a-textarea
              v-model="form.confirmPromptTemplate"
              :auto-size="{ minRows: 2, maxRows: 5 }"
            />
          </a-form-item>

          <a-divider />

          <div class="slot-toolbar">
            <strong>{{ t('template.errorRecoveryTitle') }}</strong>
            <a-button
              size="small"
              @click="addRecoveryRule"
            >
              {{ t('template.addRecoveryRule') }}
            </a-button>
          </div>

          <div
            v-for="(rule, rIdx) in recoveryRules"
            :key="rIdx"
            class="slot-card"
          >
            <a-row :gutter="12">
              <a-col :span="6">
                <div class="mini-label">{{ t('template.recoveryHttpStatus') }}</div>
                <a-input-number
                  v-model="rule.httpStatus"
                  size="small"
                  :min="400"
                  :max="599"
                />
              </a-col>
              <a-col :span="8">
                <div class="mini-label">{{ t('template.recoveryBizCode') }}</div>
                <a-input
                  v-model="rule.bizCode"
                  size="small"
                />
              </a-col>
              <a-col :span="8">
                <div class="mini-label">{{ t('template.recoveryTargetSlot') }}</div>
                <a-input
                  v-model="rule.targetSlotKey"
                  size="small"
                  placeholder="name"
                />
              </a-col>
              <a-col :span="2">
                <a-button
                  size="mini"
                  status="danger"
                  style="margin-top: 20px"
                  @click="recoveryRules.splice(rIdx, 1)"
                >
                  {{ t('common.delete') }}
                </a-button>
              </a-col>
            </a-row>
            <div
              class="mini-label"
              style="margin-top: 8px"
            >
              {{ t('template.recoveryRetryPrompt') }}
            </div>
            <a-input
              v-model="rule.retryPrompt"
              size="small"
            />
          </div>
        </a-form>
      </a-tab-pane>
    </a-tabs>
  </a-drawer>
</template>

<script setup lang="ts">
import { Message } from '@arco-design/web-vue'
import { reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { formatErrorMessage } from '@baosys/common-ui/i18n'
import { createTemplate, updateTemplate } from '@/api/template'
import {
  MANAGER_TEMPLATE_PRESETS,
  type ManagerTemplatePreset
} from '@/constants/managerTemplatePresets'
import type { TargetAuthMode, TargetService } from '@/types/targetService'
import type {
  ApiTemplateDetail,
  CollectionStrategy,
  ErrorRecoveryRuleItem,
  HttpMethodType,
  ReplyMode,
  RiskLevel,
  SaveApiTemplatePayload,
  SlotValueType,
  SlotWidgetConfig,
  SlotWidgetType,
  TemplateSlotItem,
  WidgetOptionItem,
  WorkflowStepItem
} from '@/types/template'
import { RequestError } from '@/utils/request'

interface EditableSlot {
  slotKey: string
  label: string
  valueType: SlotValueType
  required: boolean
  extractHint: string
  promptQuestion: string
  defaultValueText: string
  sensitive: boolean
  minLength?: number
  maxLength?: number
  maxUtf8Bytes?: number
  enumOptionsText: string
  errorPrompt: string
  lookupTemplateCode: string
  lookupQueryParamKey: string
  lookupValuePath: string
  lookupLabelPath: string
  widgetType: SlotWidgetType
  widgetPlaceholder: string
  widgetHelpText: string
  widgetStaticOptionsText: string
  widgetPreservedTreeOptions: WidgetOptionItem[] | null
  widgetGroupInMiniForm: boolean
  widgetRemoteEnabled: boolean
  widgetRemoteTargetServiceId?: number
  widgetRemotePath: string
  widgetRemoteItemsPath: string
  widgetRemoteValueField: string
  widgetRemoteLabelField: string
  widgetRemoteChildrenPath: string
  widgetRemoteChildValueField: string
  widgetRemoteChildLabelField: string
  widgetIncludeParentValue: boolean
}

interface EditableStep {
  stepKey: string
  name: string
  targetServiceId?: number
  httpMethod: HttpMethodType
  pathTemplate: string
  queryTemplateJson: string
  bodyTemplate: string
  responseExtractPath: string
  outputMappingsJson: string
  conditionSlotKey: string
  conditionEquals: string
  continueOnError: boolean
}

interface EditableRule {
  httpStatus?: number
  bizCode: string
  messageRegex: string
  targetSlotKey: string
  retryPrompt: string
}

const props = defineProps<{
  visible: boolean
  editingDetail: ApiTemplateDetail | null
  targetServices: TargetService[]
}>()

const emit = defineEmits<{
  'update:visible': [value: boolean]
  saved: []
}>()

const { t } = useI18n()
const activeTab = ref('basic')
const submitting = ref(false)
const editingId = ref<number | null>(null)
const sampleUtterancesText = ref('')
const queryTemplateJson = ref('{}')
const slots = ref<EditableSlot[]>([])
const workflowSteps = ref<EditableStep[]>([])
const recoveryRules = ref<EditableRule[]>([])

const form = reactive({
  templateCode: '',
  name: '',
  targetSystemCode: 'MGR',
  targetServiceId: undefined as number | undefined,
  intentDescription: '',
  requiredPermission: '',
  httpMethod: 'GET' as HttpMethodType,
  pathTemplate: '/api/baosys-manager/v1/users',
  bodyTemplate: '',
  authMode: 'USER_JWT_PASSTHROUGH' as TargetAuthMode,
  collectionStrategy: 'ONE_BY_ONE' as CollectionStrategy,
  riskLevel: 'READ' as RiskLevel,
  confirmRequired: false,
  confirmPromptTemplate: '',
  responseExtractPath: '$.data',
  replyMode: 'LLM_SUMMARY' as ReplyMode,
  answerPrompt: '',
  directReplyTemplate: '',
  enabled: true
})

const toEditableSteps = (items: WorkflowStepItem[] | undefined): EditableStep[] =>
  (items ?? []).map((step) => ({
    stepKey: step.stepKey,
    name: step.name,
    targetServiceId: step.targetServiceId ?? undefined,
    httpMethod: step.httpMethod,
    pathTemplate: step.pathTemplate,
    queryTemplateJson: JSON.stringify(step.queryTemplate ?? {}, null, 2),
    bodyTemplate: step.bodyTemplate ?? '',
    responseExtractPath: step.responseExtractPath ?? '$.data',
    outputMappingsJson: JSON.stringify(step.outputMappings ?? {}, null, 2),
    conditionSlotKey: step.conditionSlotKey ?? '',
    conditionEquals: step.conditionEquals ?? '',
    continueOnError: Boolean(step.continueOnError)
  }))

const formatStaticOptions = (options: WidgetOptionItem[] | undefined): string => {
  if (!options || options.length === 0) return ''
  const hasTree = options.some((o) => o.children && o.children.length > 0)
  if (hasTree) return ''
  return options
    .map((o) => (o.label && o.label !== o.value ? `${o.value}=${o.label}` : o.value))
    .join('\n')
}

const parseStaticOptions = (text: string): WidgetOptionItem[] =>
  text
    .split('\n')
    .map((line) => line.trim())
    .filter(Boolean)
    .map((line) => {
      const idx = line.indexOf('=')
      if (idx > 0) {
        const val = line.slice(0, idx).trim()
        const lbl = line.slice(idx + 1).trim()
        return { value: val, label: lbl || val }
      }
      return { value: line, label: line }
    })

const toEditableSlots = (items: TemplateSlotItem[]): EditableSlot[] =>
  items.map((item) => {
    const val = item.validation ?? {}
    const lookup = item.lookupConfig ?? {}
    const widget = item.widgetConfig ?? null
    const remote = widget?.remoteSource ?? null
    const hasTreeOpts = Boolean(widget?.options?.some((o) => o.children && o.children.length > 0))
    const enumOpts = Array.isArray(val.enumOptions)
      ? val.enumOptions.map((x) => String(x)).join(', ')
      : ''
    return {
      slotKey: item.slotKey,
      label: item.label,
      valueType: item.valueType,
      required: item.required,
      extractHint: item.extractHint ?? '',
      promptQuestion: item.promptQuestion ?? '',
      defaultValueText:
        item.defaultValue === null || item.defaultValue === undefined
          ? ''
          : typeof item.defaultValue === 'string'
            ? item.defaultValue
            : JSON.stringify(item.defaultValue),
      sensitive: item.sensitive || item.valueType === 'PASSWORD',
      minLength: typeof val.minLength === 'number' ? val.minLength : undefined,
      maxLength: typeof val.maxLength === 'number' ? val.maxLength : undefined,
      maxUtf8Bytes: typeof val.maxUtf8Bytes === 'number' ? val.maxUtf8Bytes : undefined,
      enumOptionsText: enumOpts,
      errorPrompt: typeof val.errorPrompt === 'string' ? val.errorPrompt : '',
      lookupTemplateCode:
        typeof lookup.lookupTemplateCode === 'string' ? lookup.lookupTemplateCode : '',
      lookupQueryParamKey: typeof lookup.queryParamKey === 'string' ? lookup.queryParamKey : '',
      lookupValuePath: typeof lookup.valuePath === 'string' ? lookup.valuePath : '',
      lookupLabelPath: typeof lookup.labelPath === 'string' ? lookup.labelPath : '',
      widgetType: widget?.widgetType ?? (item.valueType === 'PASSWORD' ? 'PASSWORD' : 'AUTO'),
      widgetPlaceholder: widget?.placeholder ?? '',
      widgetHelpText: widget?.helpText ?? '',
      widgetStaticOptionsText: formatStaticOptions(widget?.options),
      widgetPreservedTreeOptions: hasTreeOpts ? (widget?.options ?? null) : null,
      widgetGroupInMiniForm: widget?.groupInMiniForm ?? true,
      widgetRemoteEnabled: Boolean(remote && remote.path),
      widgetRemoteTargetServiceId: remote?.targetServiceId ?? undefined,
      widgetRemotePath: remote?.path ?? '',
      widgetRemoteItemsPath: remote?.itemsPath ?? '$.data',
      widgetRemoteValueField: remote?.valueField ?? '',
      widgetRemoteLabelField: remote?.labelField ?? '',
      widgetRemoteChildrenPath: remote?.childrenPath ?? '',
      widgetRemoteChildValueField: remote?.childValueField ?? '',
      widgetRemoteChildLabelField: remote?.childLabelField ?? '',
      widgetIncludeParentValue: Boolean(remote?.includeParentValue)
    }
  })

const applyPreset = (preset: ManagerTemplatePreset): void => {
  form.templateCode = preset.templateCode
  form.name = preset.name
  form.targetSystemCode = preset.targetSystemCode
  const mgrSvc = props.targetServices.find((s) => s.systemCode === preset.targetSystemCode)
  if (mgrSvc) form.targetServiceId = mgrSvc.id
  form.intentDescription = preset.intentDescription
  sampleUtterancesText.value = preset.sampleUtterances.join('\n')
  form.requiredPermission = preset.requiredPermission ?? ''
  form.httpMethod = preset.httpMethod
  form.pathTemplate = preset.pathTemplate
  queryTemplateJson.value = JSON.stringify(preset.queryTemplate ?? {}, null, 2)
  form.bodyTemplate = preset.bodyTemplate ?? ''
  form.authMode = preset.authMode
  form.collectionStrategy = preset.collectionStrategy
  form.riskLevel = preset.riskLevel
  form.confirmRequired = preset.confirmRequired
  form.confirmPromptTemplate = preset.confirmPromptTemplate ?? ''
  form.responseExtractPath = preset.responseExtractPath ?? ''
  form.replyMode = preset.replyMode
  form.answerPrompt = preset.answerPrompt ?? ''
  form.directReplyTemplate = preset.directReplyTemplate ?? ''
  form.enabled = preset.enabled
  slots.value = toEditableSlots(preset.slots)
  workflowSteps.value = toEditableSteps(preset.workflowSteps)
  recoveryRules.value = preset.errorRecoveryRules.map((r) => ({
    httpStatus: r.httpStatus ?? undefined,
    bizCode: r.bizCode ?? '',
    messageRegex: r.messageRegex ?? '',
    targetSlotKey: r.targetSlotKey,
    retryPrompt: r.retryPrompt
  }))
}

watch(
  () => props.visible,
  (open) => {
    if (!open) return
    activeTab.value = 'basic'
    if (props.editingDetail) {
      const d = props.editingDetail
      editingId.value = d.id
      form.templateCode = d.templateCode
      form.name = d.name
      form.targetSystemCode = d.targetSystemCode
      form.targetServiceId = d.targetServiceId
      form.intentDescription = d.intentDescription
      sampleUtterancesText.value = (d.sampleUtterances ?? []).join('\n')
      form.requiredPermission = d.requiredPermission ?? ''
      form.httpMethod = d.httpMethod
      form.pathTemplate = d.pathTemplate
      queryTemplateJson.value = JSON.stringify(d.queryTemplate ?? {}, null, 2)
      form.bodyTemplate = d.bodyTemplate ?? ''
      form.authMode = d.authMode
      form.collectionStrategy = d.collectionStrategy
      form.riskLevel = d.riskLevel
      form.confirmRequired = d.confirmRequired
      form.confirmPromptTemplate = d.confirmPromptTemplate ?? ''
      form.responseExtractPath = d.responseExtractPath ?? ''
      form.replyMode = d.replyMode
      form.answerPrompt = d.answerPrompt ?? ''
      form.directReplyTemplate = d.directReplyTemplate ?? ''
      form.enabled = d.enabled
      slots.value = toEditableSlots(d.slots ?? [])
      workflowSteps.value = toEditableSteps(d.workflowSteps)
      recoveryRules.value = (d.errorRecoveryRules ?? []).map((r) => ({
        httpStatus: r.httpStatus ?? undefined,
        bizCode: r.bizCode ?? '',
        messageRegex: r.messageRegex ?? '',
        targetSlotKey: r.targetSlotKey,
        retryPrompt: r.retryPrompt
      }))
    } else {
      editingId.value = null
      applyPreset(MANAGER_TEMPLATE_PRESETS[0])
      if (!form.targetServiceId && props.targetServices.length > 0) {
        form.targetServiceId = props.targetServices[0].id
      }
    }
  }
)

const addSlot = (): void => {
  slots.value.push({
    slotKey: '',
    label: '',
    valueType: 'STRING',
    required: true,
    extractHint: '',
    promptQuestion: '',
    defaultValueText: '',
    sensitive: false,
    enumOptionsText: '',
    errorPrompt: '',
    lookupTemplateCode: '',
    lookupQueryParamKey: '',
    lookupValuePath: '',
    lookupLabelPath: '',
    widgetType: 'AUTO',
    widgetPlaceholder: '',
    widgetHelpText: '',
    widgetStaticOptionsText: '',
    widgetPreservedTreeOptions: null,
    widgetGroupInMiniForm: true,
    widgetRemoteEnabled: false,
    widgetRemotePath: '',
    widgetRemoteItemsPath: '$.data',
    widgetRemoteValueField: '',
    widgetRemoteLabelField: '',
    widgetRemoteChildrenPath: '',
    widgetRemoteChildValueField: '',
    widgetRemoteChildLabelField: '',
    widgetIncludeParentValue: false
  })
}

const addWorkflowStep = (): void => {
  const idx = workflowSteps.value.length + 1
  workflowSteps.value.push({
    stepKey: `step_${idx}`,
    name: `步骤 ${idx}`,
    httpMethod: 'GET',
    pathTemplate: '/api/baosys-manager/v1/',
    queryTemplateJson: '{}',
    bodyTemplate: '',
    responseExtractPath: '$.data',
    outputMappingsJson: '{}',
    conditionSlotKey: '',
    conditionEquals: '',
    continueOnError: false
  })
}

const removeWorkflowStep = (index: number): void => {
  workflowSteps.value.splice(index, 1)
}

const moveWorkflowStep = (index: number, delta: number): void => {
  const next = index + delta
  if (next < 0 || next >= workflowSteps.value.length) return
  const [moved] = workflowSteps.value.splice(index, 1)
  workflowSteps.value.splice(next, 0, moved)
}

const removeSlot = (index: number): void => {
  slots.value.splice(index, 1)
}

const moveSlot = (index: number, delta: number): void => {
  const next = index + delta
  if (next < 0 || next >= slots.value.length) return
  const [moved] = slots.value.splice(index, 1)
  slots.value.splice(next, 0, moved)
}

const onSlotTypeChange = (slot: EditableSlot): void => {
  if (slot.valueType === 'PASSWORD') {
    slot.sensitive = true
    slot.widgetType = 'PASSWORD'
  }
}

const addRecoveryRule = (): void => {
  recoveryRules.value.push({
    httpStatus: 409,
    bizCode: '',
    messageRegex: '',
    targetSlotKey: '',
    retryPrompt: ''
  })
}

const parseDefaultValue = (text: string, type: SlotValueType): unknown => {
  const trimmed = text.trim()
  if (!trimmed) return null
  if (type === 'BOOLEAN') return trimmed === 'true' || trimmed === '1'
  if (type === 'INTEGER' || type === 'NUMBER') {
    const n = Number(trimmed)
    return Number.isNaN(n) ? trimmed : n
  }
  if (type === 'STRING_ARRAY') {
    if (trimmed.startsWith('[')) {
      try {
        return JSON.parse(trimmed)
      } catch {
        return trimmed
          .split(/[,，]/)
          .map((s) => s.trim())
          .filter(Boolean)
      }
    }
    return trimmed
      .split(/[,，]/)
      .map((s) => s.trim())
      .filter(Boolean)
  }
  return trimmed
}

const parseStringRecord = (raw: string): Record<string, string> => {
  const trimmed = raw.trim()
  if (!trimmed) return {}
  const obj = JSON.parse(trimmed) as unknown
  if (typeof obj !== 'object' || obj === null || Array.isArray(obj)) {
    throw new Error('not object')
  }
  const result: Record<string, string> = {}
  for (const [k, v] of Object.entries(obj as Record<string, unknown>)) {
    result[k] = String(v ?? '')
  }
  return result
}

const handleSave = async (): Promise<boolean> => {
  if (
    !form.templateCode.trim() ||
    !form.name.trim() ||
    !form.targetSystemCode.trim() ||
    !form.targetServiceId ||
    !form.intentDescription.trim() ||
    !form.pathTemplate.trim()
  ) {
    Message.warning(t('template.requiredFieldsMissing'))
    return false
  }

  let parsedQuery: Record<string, string> = {}
  const qText = queryTemplateJson.value.trim()
  if (qText) {
    try {
      const obj = JSON.parse(qText) as unknown
      if (typeof obj !== 'object' || obj === null || Array.isArray(obj)) {
        throw new Error('not object')
      }
      for (const [k, v] of Object.entries(obj as Record<string, unknown>)) {
        parsedQuery[k] = String(v ?? '')
      }
    } catch {
      Message.warning(t('template.invalidQueryJson'))
      activeTab.value = 'http'
      return false
    }
  }

  const slotPayloads: TemplateSlotItem[] = slots.value.map((s, idx) => {
    const validation: Record<string, unknown> = {}
    if (s.minLength !== undefined) validation.minLength = s.minLength
    if (s.maxLength !== undefined) validation.maxLength = s.maxLength
    if (s.maxUtf8Bytes !== undefined) validation.maxUtf8Bytes = s.maxUtf8Bytes
    if (s.enumOptionsText.trim()) {
      validation.enumOptions = s.enumOptionsText
        .split(/[,，]/)
        .map((x) => x.trim())
        .filter(Boolean)
    }
    if (s.errorPrompt.trim()) validation.errorPrompt = s.errorPrompt.trim()

    const lookupConfig = s.lookupTemplateCode.trim()
      ? {
          lookupTemplateCode: s.lookupTemplateCode.trim(),
          queryParamKey: s.lookupQueryParamKey.trim(),
          valuePath: s.lookupValuePath.trim(),
          labelPath: s.lookupLabelPath.trim()
        }
      : null

    const staticOpts = s.widgetStaticOptionsText.trim()
      ? parseStaticOptions(s.widgetStaticOptionsText)
      : (s.widgetPreservedTreeOptions ?? [])

    const remoteSource =
      s.widgetRemoteEnabled && s.widgetRemotePath.trim() && s.widgetRemoteValueField.trim()
        ? {
            targetServiceId: s.widgetRemoteTargetServiceId ?? null,
            path: s.widgetRemotePath.trim(),
            httpMethod: 'GET' as HttpMethodType,
            itemsPath: s.widgetRemoteItemsPath.trim() || '$.data',
            valueField: s.widgetRemoteValueField.trim(),
            labelField: s.widgetRemoteLabelField.trim() || undefined,
            childrenPath: s.widgetRemoteChildrenPath.trim() || undefined,
            childValueField: s.widgetRemoteChildValueField.trim() || undefined,
            childLabelField: s.widgetRemoteChildLabelField.trim() || undefined,
            includeParentValue: s.widgetIncludeParentValue
          }
        : null

    const hasWidgetConfig =
      s.widgetType !== 'AUTO' ||
      Boolean(s.widgetPlaceholder.trim()) ||
      Boolean(s.widgetHelpText.trim()) ||
      staticOpts.length > 0 ||
      remoteSource !== null ||
      !s.widgetGroupInMiniForm

    const widgetConfig: SlotWidgetConfig | null = hasWidgetConfig
      ? {
          widgetType: s.valueType === 'PASSWORD' || s.sensitive ? 'PASSWORD' : s.widgetType,
          placeholder: s.widgetPlaceholder.trim() || undefined,
          helpText: s.widgetHelpText.trim() || undefined,
          options: staticOpts.length > 0 ? staticOpts : undefined,
          remoteSource,
          groupInMiniForm: s.widgetGroupInMiniForm
        }
      : null

    return {
      slotKey: s.slotKey.trim(),
      label: s.label.trim() || s.slotKey.trim(),
      valueType: s.valueType,
      required: s.required,
      askOrder: (idx + 1) * 10,
      extractHint: s.extractHint.trim(),
      promptQuestion: s.promptQuestion.trim(),
      validation,
      defaultValue: parseDefaultValue(s.defaultValueText, s.valueType),
      sensitive: s.valueType === 'PASSWORD' || s.sensitive,
      lookupConfig,
      widgetConfig
    }
  })

  const stepPayloads: WorkflowStepItem[] = []
  for (let idx = 0; idx < workflowSteps.value.length; idx++) {
    const step = workflowSteps.value[idx]
    let stepQuery: Record<string, string> = {}
    let stepOutputs: Record<string, string> = {}
    try {
      stepQuery = parseStringRecord(step.queryTemplateJson)
      stepOutputs = parseStringRecord(step.outputMappingsJson)
    } catch {
      Message.warning(t('template.invalidStepJson', { index: idx + 1 }))
      activeTab.value = 'http'
      return false
    }
    stepPayloads.push({
      stepKey: step.stepKey.trim(),
      name: step.name.trim() || step.stepKey.trim(),
      targetServiceId: step.targetServiceId ?? null,
      httpMethod: step.httpMethod,
      pathTemplate: step.pathTemplate.trim(),
      queryTemplate: stepQuery,
      headersTemplate: {},
      bodyTemplate: step.bodyTemplate.trim() || undefined,
      responseExtractPath: step.responseExtractPath.trim() || undefined,
      outputMappings: stepOutputs,
      conditionSlotKey: step.conditionSlotKey.trim() || undefined,
      conditionEquals: step.conditionEquals.trim() || undefined,
      continueOnError: step.continueOnError
    })
  }

  const rulePayloads: ErrorRecoveryRuleItem[] = recoveryRules.value
    .filter((r) => r.targetSlotKey.trim() && r.retryPrompt.trim())
    .map((r) => ({
      httpStatus: r.httpStatus ?? null,
      bizCode: r.bizCode.trim(),
      messageRegex: r.messageRegex.trim(),
      targetSlotKey: r.targetSlotKey.trim(),
      retryPrompt: r.retryPrompt.trim()
    }))

  const payload: SaveApiTemplatePayload = {
    templateCode: editingId.value === null ? form.templateCode.trim() : undefined,
    name: form.name.trim(),
    targetSystemCode: form.targetSystemCode.trim(),
    targetServiceId: form.targetServiceId,
    intentDescription: form.intentDescription.trim(),
    sampleUtterances: sampleUtterancesText.value
      .split('\n')
      .map((s) => s.trim())
      .filter(Boolean),
    requiredPermission: form.requiredPermission.trim() || undefined,
    httpMethod: form.httpMethod,
    pathTemplate: form.pathTemplate.trim(),
    queryTemplate: parsedQuery,
    headersTemplate: {},
    bodyTemplate: form.bodyTemplate.trim() || undefined,
    authMode: form.authMode,
    collectionStrategy: form.collectionStrategy,
    riskLevel: form.riskLevel,
    confirmRequired: form.confirmRequired,
    confirmPromptTemplate: form.confirmPromptTemplate.trim() || undefined,
    errorRecoveryRules: rulePayloads,
    responseExtractPath: form.responseExtractPath.trim() || undefined,
    replyMode: form.replyMode,
    answerPrompt: form.answerPrompt.trim() || undefined,
    directReplyTemplate: form.directReplyTemplate.trim() || undefined,
    enabled: form.enabled,
    slots: slotPayloads,
    workflowSteps: stepPayloads
  }

  submitting.value = true
  try {
    if (editingId.value === null) {
      await createTemplate(payload)
    } else {
      await updateTemplate(editingId.value, payload)
    }
    Message.success(t('common.saveSuccess'))
    emit('update:visible', false)
    emit('saved')
    return true
  } catch (error) {
    const base = formatErrorMessage(error, t, t('common.serviceUnavailable'))
    const detail =
      error instanceof RequestError && error.traceId
        ? `${base} (${t('common.traceIdLabel')}: ${error.traceId})`
        : base
    Message.error(detail)
    return false
  } finally {
    submitting.value = false
  }
}
</script>

<style scoped>
.preset-bar {
  margin-bottom: 14px;
  padding: 10px 12px;
  border-radius: 6px;
  background-color: var(--color-fill-2);
}

.preset-label {
  margin-bottom: 8px;
  font-size: 12px;
  color: var(--color-text-2);
}

.slot-toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 12px;
}

.slot-card {
  margin-bottom: 12px;
  padding: 12px;
  border: 1px solid var(--color-border-2);
  border-radius: 6px;
  background-color: var(--color-fill-1);
}

.slot-card-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 10px;
}

.mini-label {
  margin-bottom: 4px;
  font-size: 12px;
  color: var(--color-text-2);
}

.step-hint {
  margin-top: 2px;
  font-size: 12px;
  color: var(--color-text-3);
}

.step-flow-bar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  margin-bottom: 12px;
  padding: 8px 10px;
  border-radius: 6px;
  background-color: var(--color-fill-2);
}

.step-flow-arrow {
  color: var(--color-text-3);
  font-weight: 600;
}

.widget-config-box {
  margin-top: 10px;
  padding: 10px;
  border-radius: 6px;
  border: 1px dashed var(--color-border-3);
  background-color: var(--color-bg-2);
}

.widget-config-title {
  margin-bottom: 8px;
  font-size: 12px;
  font-weight: 600;
  color: rgb(var(--primary-6));
}
</style>
