import {
  IconApps,
  IconCloud,
  IconHistory,
  IconMessage,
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
          redirect: { name: 'chat' }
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
      redirect: { name: 'chat' }
    }
  ]
})
