import { fileURLToPath, URL } from 'node:url'
import vue from '@vitejs/plugin-vue'
import Components from 'unplugin-vue-components/vite'
import { ArcoResolver } from 'unplugin-vue-components/resolvers'
import { defineConfig } from 'vite'

export default defineConfig({
  optimizeDeps: {
    include: [
      '@baosys/common-ui/request',
      '@baosys/common-ui/authCoordinator',
      // Auto-imported styles escape the initial scan; bundle them before a live session starts.
      '@arco-design/web-vue/es/**/style/css.js'
    ]
  },
  base: '/baosys-notes/',
  plugins: [
    vue(),
    Components({
      dts: false,
      resolvers: [
        ArcoResolver({
          importStyle: 'css',
          resolveIcons: true
        })
      ]
    })
  ],
  resolve: {
    alias: {
      '@': fileURLToPath(new URL('./src', import.meta.url))
    }
  },
  server: {
    port: 5174,
    proxy: {
      '/api/baosys-notes': { target: 'http://localhost:8081', changeOrigin: true },
      '/api/baosys-ai': { target: 'http://localhost:8082', changeOrigin: true },
      '/api/baosys-manager': { target: 'http://localhost:8080', changeOrigin: true }
    }
  },
  build: {
    outDir: 'dist',
    sourcemap: false,
    emptyOutDir: true
  }
})
