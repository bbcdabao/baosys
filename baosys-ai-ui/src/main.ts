import { Message, Modal } from '@arco-design/web-vue'
import '@arco-design/web-vue/es/message/style/css.js'
import '@arco-design/web-vue/es/modal/style/css.js'
import { createPinia } from 'pinia'
import { createApp } from 'vue'
import { applyTheme } from '@baosys/common-ui/preferences'
import '@baosys/common-ui/main.css'
import '@/styles/table.css'
import { i18n } from '@/i18n'
import { router } from '@/router'
import App from './App.vue'

const app = createApp(App)
Message._context = app._context
Modal._context = app._context
app.use(createPinia())
applyTheme()
app.use(i18n)
app.use(router)
app.mount('#app')
