import { createPinia } from 'pinia'
import { createApp } from 'vue'
import { applyTheme } from '@baosys/common-ui/preferences'
import '@baosys/common-ui/main.css'
import { i18n } from '@/i18n'
import { router } from '@/router'
import App from './App.vue'

const app = createApp(App)
app.use(createPinia())
applyTheme()
app.use(i18n)
app.use(router)
app.mount('#app')
