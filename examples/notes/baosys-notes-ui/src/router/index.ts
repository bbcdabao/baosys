import { IconFile } from '@arco-design/web-vue/es/icon'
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
      component: () => import('@/layouts/DemoLayout.vue'),
      children: [
        {
          path: 'authorized-systems',
          name: 'authorized-systems',
          component: () => import('@/views/AuthorizedSystemsView.vue'),
          meta: { titleKey: 'user.authorizedSystems' }
        },
        {
          path: '',
          redirect: { name: 'notes' }
        },
        {
          path: 'notes',
          name: 'notes',
          component: () => import('@/views/NotesView.vue'),
          meta: {
            titleKey: 'menu.notes',
            requiredPermission: 'DEMO:note:list',
            menu: {
              icon: IconFile,
              order: 10
            }
          }
        }
      ]
    },
    {
      path: '/:pathMatch(.*)*',
      redirect: { name: 'notes' }
    }
  ]
})
