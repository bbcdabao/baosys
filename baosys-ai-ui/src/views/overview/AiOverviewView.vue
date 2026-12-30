<template>
  <PageContainer>
    <PageHeader :description="t('overview.subtitle')">
      <template #actions>
        <a-space>
          <a-button
            :loading="loading"
            @click="loadSummary"
          >
            {{ t('common.refresh') }}
          </a-button>
          <a-button
            v-if="can('AI:chat:use')"
            type="primary"
            @click="navigate('chat', 'AI:chat:use')"
          >
            {{ t('overview.enterChat') }}
          </a-button>
        </a-space>
      </template>
    </PageHeader>

    <!-- 第一段：4 步自助上手进度条 -->
    <PageCard
      :bordered="false"
      class="guide-card"
    >
      <div class="guide-header">
        <div class="guide-title-row">
          <span
            class="guide-dot"
            :class="{ 'guide-dot--done': allCoreReady }"
          />
          <span class="guide-title">
            {{ allCoreReady ? t('overview.guideAllReadyTitle') : t('overview.guideTitle') }}
          </span>
          <a-tag
            size="small"
            :color="allCoreReady ? 'green' : 'arcoblue'"
          >
            {{
              t('overview.guideProgress', { done: completedStepCount, total: guideSteps.length })
            }}
          </a-tag>
        </div>
        <span class="guide-tip">{{ t('overview.guideTip') }}</span>
      </div>

      <div class="guide-steps-grid">
        <button
          v-for="step in guideSteps"
          :key="step.key"
          type="button"
          class="guide-step-btn"
          :class="{
            'guide-step-btn--next': step.isNext,
            'guide-step-btn--done': step.done,
            'guide-step-btn--locked': !step.allowed
          }"
          :disabled="!step.allowed"
          @click="navigate(step.routeName, step.permission)"
        >
          <span
            class="step-badge"
            :class="{
              'step-badge--done': step.done,
              'step-badge--next': step.isNext
            }"
          >
            {{ step.done ? '✓' : step.order }}
          </span>
          <div class="step-text">
            <div class="step-title">{{ step.title }}</div>
            <div class="step-sub">{{ step.subtitle }}</div>
          </div>
        </button>
      </div>
    </PageCard>

    <!-- 第二段：居中对称的智能体核心架构导航画布 -->
    <PageCard
      :bordered="false"
      class="canvas-card"
    >
      <!-- 场景探索条 -->
      <div class="track-toolbar">
        <div class="track-buttons">
          <span class="track-label">{{ t('overview.trackLabel') }}</span>
          <button
            v-for="opt in trackOptions"
            :key="opt.key"
            type="button"
            class="track-pill"
            :class="{ 'track-pill--active': activeTrack === opt.key }"
            @click="activeTrack = opt.key"
          >
            {{ opt.label }}
          </button>
        </div>
        <div class="track-caption">{{ currentTrackCaption }}</div>
      </div>

      <div class="arch-stage">
        <!-- 顶层核心：AI 大脑（AI 模型中心） -->
        <div
          class="arch-card brain-card"
          :class="cardClasses('models', 'AI:model:list')"
          @click="navigate('models', 'AI:model:list')"
        >
          <div class="brain-icon-wrap">
            <svg
              class="brain-svg"
              viewBox="0 0 64 64"
              fill="none"
            >
              <circle
                cx="32"
                cy="32"
                r="27"
                stroke="currentColor"
                stroke-width="1.3"
                class="brain-aura"
              />
              <path
                d="M31 15C25 14 19 18 19 24C15.5 25.5 14 29.5 15.5 33.5C13.8 36.8 15 41.5 18.8 43.2C19.8 47.2 24.2 49.5 28.5 48.2C30 47.8 31 46.5 31 45V15Z"
                stroke="currentColor"
                stroke-width="2"
                stroke-linecap="round"
                stroke-linejoin="round"
              />
              <path
                d="M33 15C39 14 45 18 45 24C48.5 25.5 50 29.5 48.5 33.5C50.2 36.8 49 41.5 45.2 43.2C44.2 47.2 39.8 49.5 35.5 48.2C34 47.8 33 46.5 33 45V15Z"
                stroke="currentColor"
                stroke-width="2"
                stroke-linecap="round"
                stroke-linejoin="round"
              />
              <path
                d="M23 24C25.5 24 27 26 27 28.5M20 34C23 34 25 36 25 38.5M41 24C38.5 24 37 26 37 28.5M44 34C41 34 39 36 39 38.5"
                stroke="currentColor"
                stroke-width="1.8"
                stroke-linecap="round"
              />
              <circle
                cx="24"
                cy="29"
                r="2.2"
                fill="currentColor"
              />
              <circle
                cx="40"
                cy="29"
                r="2.2"
                fill="currentColor"
              />
              <circle
                cx="26"
                cy="40"
                r="2.2"
                fill="currentColor"
              />
              <circle
                cx="38"
                cy="40"
                r="2.2"
                fill="currentColor"
              />
            </svg>
          </div>

          <div class="brain-body">
            <div class="card-top-row">
              <div class="card-title-group">
                <a-tag
                  size="small"
                  color="arcoblue"
                >
                  {{ t('overview.brainTag') }}
                </a-tag>
                <h2 class="brain-title">{{ t('menu.models') }}</h2>
              </div>
              <a-tag
                size="small"
                :color="modelStatusBadge.color"
              >
                {{ modelStatusBadge.text }}
              </a-tag>
            </div>

            <p class="card-desc">{{ t('overview.brainDesc') }}</p>

            <div class="brain-footer">
              <div class="brain-chips">
                <span
                  v-if="summary.defaultLlmName"
                  class="meta-chip"
                >
                  {{ t('overview.primaryLlmLabel') }}: <strong>{{ summary.defaultLlmName }}</strong>
                </span>
                <span
                  v-if="summary.fastLlmName"
                  class="meta-chip"
                >
                  {{ t('overview.fastLlmLabel') }}: <strong>{{ summary.fastLlmName }}</strong>
                </span>
                <span
                  v-if="summary.hasVoiceModels"
                  class="meta-chip"
                >
                  {{ t('overview.voiceReadyChip') }}
                </span>
                <span
                  v-if="!summary.defaultLlmName && can('AI:model:list')"
                  class="meta-chip"
                >
                  {{ t('overview.modelHintChip') }}
                </span>
              </div>
              <span class="card-link">
                {{ can('AI:model:list') ? t('overview.goConfigure') : t('overview.noPermission') }}
              </span>
            </div>
          </div>
        </div>

        <!-- 连线：大脑 -> 意图分流 -->
        <svg
          class="v-connector"
          width="240"
          height="32"
          viewBox="0 0 240 32"
        >
          <line
            x1="120"
            y1="0"
            x2="120"
            y2="24"
            class="edge-stroke edge-stroke--primary flow-line"
          />
          <polygon
            points="115,22 125,22 120,30"
            class="edge-arrow edge-arrow--primary"
          />
          <text
            x="132"
            y="18"
            class="edge-label"
          >
            {{ t('overview.edgeUnderstand') }}
          </text>
        </svg>

        <!-- 中间枢纽：意图识别与智能分流 -->
        <div
          class="intent-hub"
          :class="{ 'node-highlight': activeTrack !== 'all' }"
        >
          <svg
            class="intent-diamond"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            stroke-width="2"
          >
            <polygon points="12 2 22 12 12 22 2 12 12 2" />
            <circle
              cx="12"
              cy="12"
              r="2.5"
              fill="currentColor"
            />
          </svg>
          <span class="intent-title">{{ t('overview.intentTitle') }}</span>
          <span class="intent-sub">{{ t('overview.intentSub') }}</span>
        </div>

        <!-- 宽屏三路分流连线 SVG -->
        <div class="branch-connectors">
          <svg
            viewBox="0 0 900 54"
            class="branch-svg"
          >
            <path
              d="M450,0 L450,20 L142,20 L142,46"
              fill="none"
              class="edge-stroke edge-stroke--direct flow-line-calm"
              :class="{ 'edge-dimmed': !isEdgeActive('direct') }"
            />
            <polygon
              points="137,44 147,44 142,52"
              class="edge-arrow edge-arrow--direct"
              :class="{ 'edge-dimmed': !isEdgeActive('direct') }"
            />

            <path
              d="M450,0 L450,46"
              fill="none"
              class="edge-stroke edge-stroke--rag flow-line-calm"
              :class="{ 'edge-dimmed': !isEdgeActive('rag') }"
            />
            <polygon
              points="445,44 455,44 450,52"
              class="edge-arrow edge-arrow--rag"
              :class="{ 'edge-dimmed': !isEdgeActive('rag') }"
            />

            <path
              d="M450,0 L450,20 L758,20 L758,46"
              fill="none"
              class="edge-stroke edge-stroke--primary flow-line"
              :class="{ 'edge-dimmed': !isEdgeActive('action') }"
            />
            <polygon
              points="753,44 763,44 758,52"
              class="edge-arrow edge-arrow--primary"
              :class="{ 'edge-dimmed': !isEdgeActive('action') }"
            />

            <text
              x="156"
              y="15"
              class="edge-label"
            >
              {{ t('overview.branchDirect') }}
            </text>
            <text
              x="462"
              y="34"
              class="edge-label"
            >
              {{ t('overview.branchRag') }}
            </text>
            <text
              x="640"
              y="15"
              class="edge-label edge-label--primary"
            >
              {{ t('overview.branchAction') }}
            </text>
          </svg>
        </div>

        <!-- 三大核心航道 -->
        <div class="lanes-grid">
          <!-- 航道 1：直接对话 -->
          <div class="lane-col">
            <div
              class="arch-card lane-card"
              :class="cardClasses('direct', 'AI:chat:use')"
              @click="navigate('chat', 'AI:chat:use')"
            >
              <div class="card-top-row">
                <a-tag
                  size="small"
                  color="cyan"
                >
                  {{ t('overview.lane1Tag') }}
                </a-tag>
                <a-tag
                  size="small"
                  :color="summary.hasDefaultLlm ? 'green' : 'gray'"
                >
                  {{
                    summary.hasDefaultLlm ? t('overview.readyToChat') : t('overview.needModelFirst')
                  }}
                </a-tag>
              </div>

              <div class="card-head">
                <div class="node-icon node-icon--cyan">
                  <icon-message />
                </div>
                <div>
                  <h3 class="node-title">{{ t('menu.chat') }}</h3>
                  <div class="node-sub">{{ t('overview.lane1Sub') }}</div>
                </div>
              </div>

              <p class="card-desc">{{ t('overview.lane1Desc') }}</p>

              <div class="card-foot">
                <span class="foot-hint">{{ t('overview.lane1Foot') }}</span>
                <span class="card-link">
                  {{ can('AI:chat:use') ? t('overview.goTry') : t('overview.noPermission') }}
                </span>
              </div>
            </div>
          </div>

          <!-- 航道 2：企业知识库 (RAG) -->
          <div class="lane-col">
            <div
              class="arch-card lane-card"
              :class="cardClasses('knowledge', 'AI:kb:list')"
              @click="navigate('knowledge', 'AI:kb:list')"
            >
              <div class="card-top-row">
                <a-tag
                  size="small"
                  color="green"
                >
                  {{ t('overview.lane2Tag') }}
                </a-tag>
                <a-tag
                  size="small"
                  :color="kbStatusBadge.color"
                >
                  {{ kbStatusBadge.text }}
                </a-tag>
              </div>

              <div class="card-head">
                <div class="node-icon node-icon--green">
                  <icon-book />
                </div>
                <div>
                  <h3 class="node-title">{{ t('menu.knowledge') }}</h3>
                  <div class="node-sub">{{ t('overview.lane2Sub') }}</div>
                </div>
              </div>

              <p class="card-desc">{{ t('overview.lane2Desc') }}</p>

              <div class="card-foot">
                <span class="foot-hint">{{ t('overview.lane2Foot') }}</span>
                <span class="card-link">
                  {{ can('AI:kb:list') ? t('overview.goManage') : t('overview.noPermission') }}
                </span>
              </div>
            </div>
          </div>

          <!-- 航道 3：业务编排 -> 接口模板 -> AI 出站配置 -->
          <div class="lane-col lane-col--stack">
            <!-- 3.1 可视化工作流编排 -->
            <div
              class="arch-card lane-card lane-card--primary"
              :class="cardClasses('workflows', 'AI:workflow:list')"
              @click="navigate('workflows', 'AI:workflow:list')"
            >
              <div class="card-top-row">
                <a-tag
                  size="small"
                  color="arcoblue"
                >
                  {{ t('overview.lane3Tag') }}
                </a-tag>
                <a-tag
                  size="small"
                  :color="workflowStatusBadge.color"
                >
                  {{ workflowStatusBadge.text }}
                </a-tag>
              </div>

              <div class="card-head">
                <div class="node-icon node-icon--primary">
                  <icon-branch />
                </div>
                <div>
                  <h3 class="node-title">{{ t('menu.workflows') }}</h3>
                  <div class="node-sub">{{ t('overview.workflowSub') }}</div>
                </div>
              </div>

              <p class="card-desc">{{ t('overview.workflowDesc') }}</p>

              <div class="card-foot">
                <span class="foot-hint">{{ t('overview.workflowFoot') }}</span>
                <span class="card-link">
                  {{
                    can('AI:workflow:list')
                      ? t('overview.goOrchestrate')
                      : t('overview.noPermission')
                  }}
                </span>
              </div>
            </div>

            <!-- 连线：工作流 -> 接口模板 -->
            <svg
              class="v-connector v-connector--compact"
              width="220"
              height="28"
              viewBox="0 0 220 28"
            >
              <line
                x1="110"
                y1="0"
                x2="110"
                y2="21"
                class="edge-stroke edge-stroke--primary flow-line"
                :class="{ 'edge-dimmed': !isEdgeActive('action') }"
              />
              <polygon
                points="105,19 115,19 110,26"
                class="edge-arrow edge-arrow--primary"
                :class="{ 'edge-dimmed': !isEdgeActive('action') }"
              />
              <text
                x="122"
                y="16"
                class="edge-label"
              >
                {{ t('overview.edgeWfToTpl') }}
              </text>
            </svg>

            <!-- 3.2 接口模板管理 -->
            <div
              class="arch-card lane-card"
              :class="cardClasses('templates', 'AI:template:list')"
              @click="navigate('templates', 'AI:template:list')"
            >
              <div class="card-top-row">
                <a-tag
                  size="small"
                  color="purple"
                >
                  {{ t('overview.templateTag') }}
                </a-tag>
                <a-tag
                  size="small"
                  :color="templateStatusBadge.color"
                >
                  {{ templateStatusBadge.text }}
                </a-tag>
              </div>

              <div class="card-head">
                <div class="node-icon node-icon--purple">
                  <icon-apps />
                </div>
                <div>
                  <h3 class="node-title">{{ t('menu.templates') }}</h3>
                  <div class="node-sub">{{ t('overview.templateSub') }}</div>
                </div>
              </div>

              <p class="card-desc">{{ t('overview.templateDesc') }}</p>

              <div class="card-foot">
                <span class="foot-hint">{{ t('overview.templateFoot') }}</span>
                <span class="card-link">
                  {{
                    can('AI:template:list') ? t('overview.goConfigure') : t('overview.noPermission')
                  }}
                </span>
              </div>
            </div>

            <!-- 连线：接口模板 -> AI 出站配置 -->
            <svg
              class="v-connector v-connector--compact"
              width="220"
              height="28"
              viewBox="0 0 220 28"
            >
              <line
                x1="110"
                y1="0"
                x2="110"
                y2="21"
                class="edge-stroke edge-stroke--primary flow-line"
                :class="{ 'edge-dimmed': !isEdgeActive('action') }"
              />
              <polygon
                points="105,19 115,19 110,26"
                class="edge-arrow edge-arrow--primary"
                :class="{ 'edge-dimmed': !isEdgeActive('action') }"
              />
              <text
                x="122"
                y="16"
                class="edge-label"
              >
                {{ t('overview.edgeTplToSvc') }}
              </text>
            </svg>

            <!-- 3.3 AI 出站配置 -->
            <div
              class="arch-card lane-card"
              :class="cardClasses('services', 'AI:service:list')"
              @click="navigate('services', 'AI:service:list')"
            >
              <div class="card-top-row">
                <a-tag
                  size="small"
                  color="orangered"
                >
                  {{ t('overview.serviceTag') }}
                </a-tag>
                <a-tag
                  size="small"
                  :color="serviceStatusBadge.color"
                >
                  {{ serviceStatusBadge.text }}
                </a-tag>
              </div>

              <div class="card-head">
                <div class="node-icon node-icon--orange">
                  <icon-cloud />
                </div>
                <div>
                  <h3 class="node-title">{{ t('menu.services') }}</h3>
                  <div class="node-sub">{{ t('overview.serviceSub') }}</div>
                </div>
              </div>

              <p class="card-desc">{{ t('overview.serviceDesc') }}</p>

              <div class="card-foot">
                <span class="foot-hint">{{ serviceRouteHint }}</span>
                <span class="card-link">
                  {{
                    can('AI:service:list') ? t('overview.goConfigure') : t('overview.noPermission')
                  }}
                </span>
              </div>
            </div>

            <!-- 底层目标系统落点 -->
            <svg
              class="v-connector v-connector--tail"
              width="120"
              height="20"
              viewBox="0 0 120 20"
            >
              <line
                x1="60"
                y1="0"
                x2="60"
                y2="14"
                class="edge-stroke edge-stroke--muted"
                stroke-dasharray="3 3"
              />
              <polygon
                points="56,13 64,13 60,19"
                class="edge-arrow edge-arrow--muted"
              />
            </svg>
            <div class="downstream-box">
              {{ t('overview.downstreamTarget') }}
            </div>
          </div>
        </div>
      </div>
    </PageCard>
  </PageContainer>
</template>

<script setup lang="ts">
import {
  IconApps,
  IconBook,
  IconBranch,
  IconCloud,
  IconMessage
} from '@arco-design/web-vue/es/icon'
import { computed, onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { useRouter } from 'vue-router'
import { PageCard, PageContainer, PageHeader } from '@baosys/common-ui/components'
import { listKnowledgeBases } from '@/api/knowledge'
import { listModels } from '@/api/model'
import { listTargetServices } from '@/api/targetService'
import { listTemplates } from '@/api/template'
import { listWorkflows } from '@/api/workflow'
import { useLatestRequest } from '@/composables/useLatestRequest'
import { useAuthStore } from '@/store/auth'
import type { ModelProvider } from '@/types/model'

type TrackKey = 'all' | 'direct' | 'rag' | 'action'
type CardKey = 'models' | 'direct' | 'knowledge' | 'workflows' | 'templates' | 'services'

const { t } = useI18n()
const router = useRouter()
const auth = useAuthStore()
const latest = useLatestRequest()

const loading = ref(false)
const activeTrack = ref<TrackKey>('all')

const summary = reactive({
  enabledModelCount: 0,
  hasDefaultLlm: false,
  defaultLlmName: '',
  fastLlmName: '',
  hasVoiceModels: false,
  enabledServiceCount: 0,
  staticServiceCount: 0,
  discoveryServiceCount: 0,
  templateCount: 0,
  workflowCount: 0,
  publishedWorkflowCount: 0,
  kbCount: 0,
  kbDocCount: 0
})

const can = (permission: string): boolean =>
  auth.currentUser?.permissions.includes(permission) === true

const trackOptions = computed<Array<{ key: TrackKey; label: string }>>(() => [
  { key: 'all', label: t('overview.trackAll') },
  { key: 'direct', label: t('overview.trackDirect') },
  { key: 'rag', label: t('overview.trackRag') },
  { key: 'action', label: t('overview.trackAction') }
])

const currentTrackCaption = computed(() => {
  switch (activeTrack.value) {
    case 'direct':
      return t('overview.trackDirectCaption')
    case 'rag':
      return t('overview.trackRagCaption')
    case 'action':
      return t('overview.trackActionCaption')
    default:
      return t('overview.trackAllCaption')
  }
})

const trackActiveCards: Record<TrackKey, CardKey[]> = {
  all: ['models', 'direct', 'knowledge', 'workflows', 'templates', 'services'],
  direct: ['models', 'direct'],
  rag: ['models', 'knowledge'],
  action: ['models', 'workflows', 'templates', 'services']
}

const isEdgeActive = (edgeGroup: 'direct' | 'rag' | 'action'): boolean =>
  activeTrack.value === 'all' || activeTrack.value === edgeGroup

const cardClasses = (card: CardKey, permission: string): Record<string, boolean> => {
  const allowed = can(permission)
  const inTrack = trackActiveCards[activeTrack.value].includes(card)
  return {
    'arch-card--locked': !allowed,
    'node-dimmed': activeTrack.value !== 'all' && !inTrack,
    'node-highlight': activeTrack.value !== 'all' && inTrack
  }
}

const guideSteps = computed(() => {
  const raw = [
    {
      key: 'models',
      order: 1,
      title: t('overview.step1Title'),
      done: summary.hasDefaultLlm,
      readySub: t('overview.step1Done', { count: summary.enabledModelCount }),
      todoSub: t('overview.step1Todo'),
      routeName: 'models',
      permission: 'AI:model:list'
    },
    {
      key: 'services',
      order: 2,
      title: t('overview.step2Title'),
      done: summary.enabledServiceCount > 0,
      readySub: t('overview.step2Done', { count: summary.enabledServiceCount }),
      todoSub: t('overview.step2Todo'),
      routeName: 'services',
      permission: 'AI:service:list'
    },
    {
      key: 'templates',
      order: 3,
      title: t('overview.step3Title'),
      done: summary.templateCount > 0,
      readySub: t('overview.step3Done', { count: summary.templateCount }),
      todoSub: t('overview.step3Todo'),
      routeName: 'templates',
      permission: 'AI:template:list'
    },
    {
      key: 'workflows',
      order: 4,
      title: t('overview.step4Title'),
      done: summary.publishedWorkflowCount > 0,
      readySub: t('overview.step4Done', { count: summary.publishedWorkflowCount }),
      todoSub: t('overview.step4Todo'),
      routeName: 'workflows',
      permission: 'AI:workflow:list'
    }
  ]

  let foundNext = false
  return raw.map((item) => {
    const allowed = can(item.permission)
    const isNext = !item.done && allowed && !foundNext
    if (isNext) foundNext = true
    const subtitle = !allowed
      ? t('overview.managedByAdmin')
      : item.done
        ? item.readySub
        : isNext
          ? t('overview.nextStepHint')
          : item.todoSub
    return {
      ...item,
      allowed,
      isNext,
      subtitle
    }
  })
})

const completedStepCount = computed(() => guideSteps.value.filter((s) => s.done).length)
const allCoreReady = computed(() => completedStepCount.value === guideSteps.value.length)

const modelStatusBadge = computed(() => {
  if (!can('AI:model:list')) return { color: 'gray', text: t('overview.noPermission') }
  if (summary.hasDefaultLlm) {
    return {
      color: 'green',
      text: t('overview.modelsOnline', { count: summary.enabledModelCount })
    }
  }
  return { color: 'orange', text: t('overview.modelsTodo') }
})

const kbStatusBadge = computed(() => {
  if (!can('AI:kb:list')) return { color: 'gray', text: t('overview.noPermission') }
  if (summary.kbCount > 0) {
    return {
      color: 'green',
      text: t('overview.kbStats', { kbs: summary.kbCount, docs: summary.kbDocCount })
    }
  }
  return { color: 'gray', text: t('overview.kbOptional') }
})

const workflowStatusBadge = computed(() => {
  if (!can('AI:workflow:list')) return { color: 'gray', text: t('overview.noPermission') }
  if (summary.publishedWorkflowCount > 0) {
    return {
      color: 'green',
      text: t('overview.workflowsPublished', { count: summary.publishedWorkflowCount })
    }
  }
  return { color: 'orange', text: t('overview.workflowsTodo') }
})

const templateStatusBadge = computed(() => {
  if (!can('AI:template:list')) return { color: 'gray', text: t('overview.noPermission') }
  if (summary.templateCount > 0) {
    return {
      color: 'green',
      text: t('overview.templatesReady', { count: summary.templateCount })
    }
  }
  return { color: 'orange', text: t('overview.templatesTodo') }
})

const serviceStatusBadge = computed(() => {
  if (!can('AI:service:list')) return { color: 'gray', text: t('overview.noPermission') }
  if (summary.enabledServiceCount > 0) {
    return {
      color: 'green',
      text: t('overview.servicesOnline', { count: summary.enabledServiceCount })
    }
  }
  return { color: 'orange', text: t('overview.servicesTodo') }
})

const serviceRouteHint = computed(() => {
  if (summary.staticServiceCount > 0 || summary.discoveryServiceCount > 0) {
    return t('overview.serviceRouteBreakdown', {
      staticCount: summary.staticServiceCount,
      discoveryCount: summary.discoveryServiceCount
    })
  }
  return t('overview.serviceFoot')
})

const detectFastModelName = (llms: ModelProvider[], primaryId?: number): string => {
  const candidates = llms.filter((m) => m.id !== primaryId)
  const explicit = candidates.find((m) => {
    const caps = m.capabilities || {}
    const params = m.defaultParams || {}
    return (
      caps.fastModel === true ||
      caps.fast === true ||
      String(caps.role || '').toUpperCase() === 'FAST' ||
      params.fastModel === true
    )
  })
  if (explicit) return explicit.modelName
  const byName = candidates.find((m) =>
    /(turbo|flash|mini|lite|fast|haiku|nano)/i.test(`${m.modelName} ${m.providerCode}`)
  )
  return byName ? byName.modelName : ''
}

const loadSummary = async (): Promise<void> => {
  const reqId = latest.begin()
  loading.value = true
  try {
    const tasks: Array<Promise<void>> = []

    if (can('AI:model:list')) {
      tasks.push(
        listModels({ enabled: true, page: 0, size: 100 }).then((res) => {
          if (!latest.isCurrent(reqId)) return
          const enabledItems = res.items || []
          const llms = enabledItems.filter((m) => m.modelType === 'LLM')
          const defaultLlm = llms.find((m) => m.isDefault) || llms[0]
          summary.enabledModelCount = res.total
          summary.hasDefaultLlm = Boolean(defaultLlm)
          summary.defaultLlmName = defaultLlm?.modelName || ''
          summary.fastLlmName = detectFastModelName(llms, defaultLlm?.id)
          summary.hasVoiceModels = enabledItems.some(
            (m) => m.modelType === 'ASR' || m.modelType === 'TTS'
          )
        })
      )
    }

    if (can('AI:service:list')) {
      tasks.push(
        listTargetServices({ enabled: true, page: 0, size: 100 }).then((res) => {
          if (!latest.isCurrent(reqId)) return
          const enabledItems = res.items || []
          summary.enabledServiceCount = res.total
          summary.staticServiceCount = enabledItems.filter(
            (s) => (s.routeMode || 'STATIC_URL') === 'STATIC_URL'
          ).length
          summary.discoveryServiceCount = enabledItems.filter(
            (s) => s.routeMode === 'SERVICE_DISCOVERY'
          ).length
        })
      )
    }

    if (can('AI:template:list')) {
      tasks.push(
        listTemplates({ enabled: true, page: 0, size: 1 }).then((res) => {
          if (!latest.isCurrent(reqId)) return
          summary.templateCount = res.total
        })
      )
    }

    if (can('AI:workflow:list')) {
      tasks.push(
        listWorkflows().then((res) => {
          if (!latest.isCurrent(reqId)) return
          const items = res || []
          summary.workflowCount = items.length
          summary.publishedWorkflowCount = items.filter(
            (w) => typeof w.publishedVersion === 'number' && w.publishedVersion > 0
          ).length
        })
      )
    }

    if (can('AI:kb:list')) {
      tasks.push(
        listKnowledgeBases().then((res) => {
          if (!latest.isCurrent(reqId)) return
          const items = (res || []).filter((kb) => kb.enabled)
          summary.kbCount = items.length
          summary.kbDocCount = items.reduce((acc, kb) => acc + (kb.documentCount || 0), 0)
        })
      )
    }

    await Promise.allSettled(tasks)
  } finally {
    if (latest.isCurrent(reqId)) loading.value = false
  }
}

const navigate = (routeName: string, permission: string): void => {
  if (!can(permission)) return
  void router.push({ name: routeName })
}

onMounted(() => {
  void loadSummary()
})
</script>

<style scoped>
@keyframes flowDash {
  to {
    stroke-dashoffset: -24;
  }
}

@keyframes softPulse {
  0%,
  100% {
    opacity: 0.3;
    transform: scale(0.97);
  }
  50% {
    opacity: 0.72;
    transform: scale(1.03);
  }
}

.guide-card {
  margin-bottom: 16px;
}

.guide-header {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 12px;
}

.guide-title-row {
  display: flex;
  align-items: center;
  gap: 8px;
}

.guide-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: rgb(var(--primary-6));
}

.guide-dot--done {
  background: rgb(var(--success-6));
}

.guide-title {
  font-size: 14px;
  font-weight: 600;
  color: var(--color-text-1);
}

.guide-tip {
  font-size: 12px;
  color: var(--color-text-3);
}

.guide-steps-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 10px;
}

.guide-step-btn {
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
  padding: 10px 12px;
  border-radius: 10px;
  border: 1px solid var(--color-border-2);
  background: var(--color-fill-1);
  text-align: left;
  cursor: pointer;
  transition:
    border-color 0.18s ease,
    transform 0.18s ease,
    background-color 0.18s ease;
}

.guide-step-btn:hover:not(:disabled) {
  border-color: rgb(var(--primary-6));
  background: var(--color-bg-2);
  transform: translateY(-1px);
}

.guide-step-btn--next {
  border-color: rgb(var(--primary-6));
  background: var(--color-bg-2);
}

.guide-step-btn--locked {
  opacity: 0.6;
  cursor: not-allowed;
}

.step-badge {
  width: 24px;
  height: 24px;
  border-radius: 50%;
  flex-shrink: 0;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  font-size: 12px;
  font-weight: 700;
  background: var(--color-bg-2);
  border: 1px solid var(--color-border-3);
  color: var(--color-text-2);
}

.step-badge--done {
  background: rgba(var(--success-6), 0.16);
  border-color: transparent;
  color: rgb(var(--success-6));
}

.step-badge--next {
  background: rgb(var(--primary-6));
  border-color: transparent;
  color: #fff;
}

.step-text {
  min-width: 0;
}

.step-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--color-text-1);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.step-sub {
  font-size: 12px;
  color: var(--color-text-3);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.track-toolbar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding-bottom: 16px;
  margin-bottom: 22px;
  border-bottom: 1px solid var(--color-border-2);
}

.track-buttons {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}

.track-label {
  font-size: 12px;
  font-weight: 500;
  color: var(--color-text-3);
}

.track-pill {
  padding: 5px 12px;
  border-radius: 999px;
  border: 1px solid var(--color-border-2);
  background: var(--color-fill-1);
  color: var(--color-text-2);
  font-size: 12px;
  cursor: pointer;
  transition: all 0.16s ease;
}

.track-pill:hover {
  border-color: rgb(var(--primary-6));
  color: rgb(var(--primary-6));
}

.track-pill--active {
  border-color: rgb(var(--primary-6));
  background: rgba(var(--primary-6), 0.12);
  color: rgb(var(--primary-6));
  font-weight: 600;
}

.track-caption {
  font-size: 12px;
  color: var(--color-text-2);
}

.arch-stage {
  display: flex;
  flex-direction: column;
  align-items: center;
}

.arch-card {
  border-radius: 14px;
  border: 1px solid var(--color-border-2);
  background: var(--color-fill-1);
  cursor: pointer;
  transition:
    transform 0.18s ease,
    border-color 0.18s ease,
    box-shadow 0.18s ease,
    opacity 0.2s ease;
}

.arch-card:hover:not(.arch-card--locked) {
  transform: translateY(-2px);
  border-color: rgb(var(--primary-6));
  box-shadow: 0 10px 24px -14px rgba(var(--primary-6), 0.45);
}

.arch-card--locked {
  cursor: not-allowed;
  opacity: 0.65;
}

.node-dimmed {
  opacity: 0.32;
}

.node-highlight {
  border-color: rgb(var(--primary-6)) !important;
  box-shadow:
    0 0 0 2px rgba(var(--primary-6), 0.28),
    0 12px 26px -14px rgba(var(--primary-6), 0.48);
}

.brain-card {
  width: 100%;
  max-width: 660px;
  padding: 20px;
  border-width: 2px;
  border-color: rgba(var(--primary-6), 0.45);
  display: flex;
  align-items: center;
  gap: 18px;
}

.brain-icon-wrap {
  width: 68px;
  height: 68px;
  border-radius: 16px;
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  background: rgba(var(--primary-6), 0.12);
  color: rgb(var(--primary-6));
}

.brain-svg {
  width: 56px;
  height: 56px;
}

.brain-aura {
  transform-origin: center;
  animation: softPulse 3.2s ease-in-out infinite;
}

.brain-body {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.brain-title {
  margin: 0;
  font-size: 16px;
  font-weight: 700;
  color: var(--color-text-1);
}

.brain-footer {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding-top: 4px;
}

.brain-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.meta-chip {
  font-size: 12px;
  padding: 2px 8px;
  border-radius: 6px;
  background: var(--color-bg-2);
  border: 1px solid var(--color-border-2);
  color: var(--color-text-2);
}

.card-top-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.card-title-group {
  display: flex;
  align-items: center;
  gap: 8px;
}

.card-desc {
  margin: 0;
  font-size: 12px;
  line-height: 1.6;
  color: var(--color-text-2);
}

.card-link {
  font-size: 12px;
  font-weight: 600;
  color: rgb(var(--primary-6));
}

.arch-card--locked .card-link {
  color: var(--color-text-3);
  font-weight: 400;
}

.v-connector {
  overflow: visible;
  display: block;
}

.edge-stroke {
  stroke-width: 2;
  transition: opacity 0.2s ease;
}

.edge-stroke--primary {
  stroke: rgb(var(--primary-6));
}

.edge-stroke--direct {
  stroke: rgb(var(--cyan-6));
}

.edge-stroke--rag {
  stroke: rgb(var(--green-6));
}

.edge-stroke--muted {
  stroke: var(--color-text-4);
  stroke-width: 1.6;
}

.edge-arrow {
  transition: opacity 0.2s ease;
}

.edge-arrow--primary {
  fill: rgb(var(--primary-6));
}

.edge-arrow--direct {
  fill: rgb(var(--cyan-6));
}

.edge-arrow--rag {
  fill: rgb(var(--green-6));
}

.edge-arrow--muted {
  fill: var(--color-text-4);
}

.edge-dimmed {
  opacity: 0.16;
}

.flow-line {
  stroke-dasharray: 5 7;
  animation: flowDash 1.2s linear infinite;
}

.flow-line-calm {
  stroke-dasharray: 4 6;
  animation: flowDash 2.2s linear infinite;
}

.edge-label {
  font-size: 12px;
  fill: var(--color-text-3);
}

.edge-label--primary {
  fill: rgb(var(--primary-6));
  font-weight: 600;
}

.intent-hub {
  display: inline-flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: center;
  gap: 8px;
  padding: 9px 22px;
  border-radius: 999px;
  border: 1px dashed rgb(var(--primary-6));
  background: var(--color-fill-1);
  transition: box-shadow 0.2s ease;
}

.intent-diamond {
  width: 16px;
  height: 16px;
  color: rgb(var(--primary-6));
  flex-shrink: 0;
}

.intent-title {
  font-size: 13px;
  font-weight: 600;
  color: rgb(var(--primary-6));
}

.intent-sub {
  font-size: 12px;
  color: var(--color-text-3);
}

.branch-connectors {
  width: 100%;
  max-width: 960px;
}

.branch-svg {
  width: 100%;
  height: 54px;
  display: block;
  overflow: visible;
}

.lanes-grid {
  width: 100%;
  max-width: 960px;
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 20px;
  align-items: start;
}

.lane-col {
  display: flex;
  flex-direction: column;
  align-items: center;
}

.lane-card {
  width: 100%;
  padding: 16px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.lane-card--primary {
  border-width: 2px;
  border-color: rgba(var(--primary-6), 0.42);
}

.card-head {
  display: flex;
  align-items: center;
  gap: 10px;
}

.node-icon {
  width: 36px;
  height: 36px;
  border-radius: 10px;
  flex-shrink: 0;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  font-size: 18px;
}

.node-icon--cyan {
  background: rgba(var(--cyan-6), 0.14);
  color: rgb(var(--cyan-6));
}

.node-icon--green {
  background: rgba(var(--green-6), 0.14);
  color: rgb(var(--green-6));
}

.node-icon--primary {
  background: rgba(var(--primary-6), 0.14);
  color: rgb(var(--primary-6));
}

.node-icon--purple {
  background: rgba(var(--purple-6), 0.14);
  color: rgb(var(--purple-6));
}

.node-icon--orange {
  background: rgba(var(--orangered-6), 0.14);
  color: rgb(var(--orangered-6));
}

.node-title {
  margin: 0;
  font-size: 14px;
  font-weight: 700;
  color: var(--color-text-1);
}

.node-sub {
  font-size: 12px;
  color: var(--color-text-3);
}

.card-foot {
  padding-top: 8px;
  border-top: 1px solid var(--color-border-2);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.foot-hint {
  font-size: 12px;
  color: var(--color-text-3);
}

.downstream-box {
  width: 100%;
  padding: 9px 12px;
  border-radius: 10px;
  border: 1px dashed var(--color-border-3);
  background: var(--color-bg-2);
  text-align: center;
  font-size: 12px;
  color: var(--color-text-3);
}

@media (max-width: 960px) {
  .guide-steps-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .branch-connectors {
    display: none;
  }

  .lanes-grid {
    grid-template-columns: 1fr;
    margin-top: 16px;
  }
}

@media (max-width: 600px) {
  .guide-steps-grid {
    grid-template-columns: 1fr;
  }

  .brain-card {
    flex-direction: column;
    text-align: center;
  }

  .brain-footer,
  .brain-chips,
  .card-top-row {
    justify-content: center;
  }
}
</style>
