import {
  IconApps,
  IconBook,
  IconBranch,
  IconCloud,
  IconHistory,
  IconMessage,
  IconMindMapping,
  IconRobot
} from '@arco-design/web-vue/es/icon'
import type {} from '@baosys/common-ui/layout'
import { createRouter, createWebHashHistory } from 'vue-router'

const base = import.meta.env.BASE_URL
if (window.location.pathname.startsWith(base) && window.location.pathname !== base) {
  const path = window.location.pathname.slice(base.length)
  window.history.replaceState(
    window.history.state,
    '',
    `${base}#/${path}${window.location.search}${window.location.hash}`
  )
}

export const router = createRouter({
  history: createWebHashHistory(base),
  routes: [
    {
      path: '/',
      component: () => import('@/layouts/AiLayout.vue'),
      children: [
        {
          path: 'authorized-systems',
          name: 'authorized-systems',
          component: () => import('@/views/AuthorizedSystemsView.vue'),
          meta: { titleKey: 'user.authorizedSystems' }
        },
        {
          path: '',
          redirect: { name: 'overview' }
        },
        {
          path: 'overview',
          name: 'overview',
          component: () => import('@/views/overview/AiOverviewView.vue'),
          meta: {
            titleKey: 'menu.overview',
            menu: {
              icon: IconMindMapping,
              order: 1
            }
          }
        },
        {
          path: 'chat',
          name: 'chat',
          component: () => import('@/views/chat/ChatWorkbenchView.vue'),
          meta: {
            titleKey: 'menu.chat',
            requiredPermission: 'AI:chat:use',
            menu: {
              icon: IconMessage,
              order: 5
            }
          }
        },
        {
          path: 'models',
          name: 'models',
          component: () => import('@/views/model/ModelManagementView.vue'),
          meta: {
            titleKey: 'menu.models',
            requiredPermission: 'AI:model:list',
            menu: {
              icon: IconRobot,
              order: 10
            }
          }
        },
        {
          path: 'services',
          name: 'services',
          component: () => import('@/views/service/TargetServiceManagementView.vue'),
          meta: {
            titleKey: 'menu.services',
            requiredPermission: 'AI:service:list',
            menu: {
              icon: IconCloud,
              order: 20
            }
          }
        },
        {
          path: 'workflows',
          name: 'workflows',
          component: () => import('@/views/workflow/WorkflowListView.vue'),
          meta: {
            titleKey: 'menu.workflows',
            requiredPermission: 'AI:workflow:list',
            menu: {
              icon: IconBranch,
              order: 25
            }
          }
        },
        {
          path: 'workflows/:id/editor',
          name: 'workflow-editor',
          component: () => import('@/views/workflow/WorkflowEditorView.vue'),
          meta: {
            titleKey: 'workflow.editorTitle',
            requiredPermission: 'AI:workflow:list'
          }
        },
        {
          path: 'templates',
          name: 'templates',
          component: () => import('@/views/template/TemplateManagementView.vue'),
          meta: {
            titleKey: 'menu.templates',
            requiredPermission: 'AI:template:list',
            menu: {
              icon: IconApps,
              order: 30
            }
          }
        },
        {
          path: 'knowledge',
          name: 'knowledge',
          component: () => import('@/views/knowledge/KnowledgeBaseView.vue'),
          meta: {
            titleKey: 'menu.knowledge',
            requiredPermission: 'AI:kb:list',
            menu: {
              icon: IconBook,
              order: 35
            }
          }
        },
        {
          path: 'audits',
          name: 'audits',
          component: () => import('@/views/audit/AuditLogView.vue'),
          meta: {
            titleKey: 'menu.audits',
            requiredPermission: 'AI:audit:list',
            menu: {
              icon: IconHistory,
              order: 40
            }
          }
        }
      ]
    },
    {
      path: '/:pathMatch(.*)*',
      redirect: { name: 'overview' }
    }
  ]
})
