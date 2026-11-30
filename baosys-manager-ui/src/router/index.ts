import {
  IconUserGroup,
  IconUser,
  IconDesktop,
  IconSettings,
  IconTool
} from '@arco-design/web-vue/es/icon'
import type {} from '@baosys/common-ui/layout'
import { createRouter, createWebHashHistory } from 'vue-router'

// 兼容服务端、其他子系统及书签中的旧 History 地址，保留查询参数和页内锚点。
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
      path: '/sign-out',
      name: 'sign-out',
      component: () => import('@/views/login/SignOutView.vue'),
      meta: { public: true, titleKey: 'signOut.title' }
    },
    {
      path: '/login',
      name: 'login',
      component: () => import('@/views/login/LoginView.vue'),
      meta: { public: true, titleKey: 'login.title' }
    },
    {
      path: '/',
      component: () => import('@/layouts/AdminLayout.vue'),
      children: [
        {
          path: 'authorized-systems',
          name: 'authorized-systems',
          component: () => import('@/views/system/AuthorizedSystemsView.vue'),
          meta: { titleKey: 'user.authorizedSystems' }
        },
        {
          path: '',
          redirect: { name: 'user-management' }
        },
        {
          path: 'users-management',
          name: 'user-management',
          component: () => import('@/views/user/UserManagementView.vue'),
          meta: {
            menuTitleKey: 'menu.user',
            titleKey: 'menu.userManagement',
            menu: {
              icon: IconUser,
              order: 10,
              group: { key: 'user', titleKey: 'menu.user', icon: IconUserGroup }
            },
            requiredPermission: 'MGR:user:list'
          }
        },
        {
          path: 'login-sessions',
          name: 'login-management',
          component: () => import('@/views/user/LoginManagementView.vue'),
          meta: {
            menuTitleKey: 'menu.user',
            titleKey: 'menu.loginManagement',
            menu: {
              icon: IconDesktop,
              order: 20,
              group: { key: 'user', titleKey: 'menu.user', icon: IconUserGroup }
            },
            requiredPermission: 'MGR:user:session:list'
          }
        },
        {
          path: 'system-config',
          name: 'system-config',
          component: () => import('@/views/system/SystemConfigView.vue'),
          meta: {
            menuTitleKey: 'menu.system',
            titleKey: 'menu.systemConfig',
            menu: {
              icon: IconTool,
              order: 30,
              group: { key: 'system', titleKey: 'menu.system', icon: IconSettings }
            },
            requiredPermission: 'MGR'
          }
        }
      ]
    },
    {
      path: '/:pathMatch(.*)*',
      redirect: { name: 'user-management' }
    }
  ]
})

// AdminLayout gates protected children until identity and route permissions are confirmed.
// Keeping the target route mounted gives initial restoration failures a visible retry boundary.
