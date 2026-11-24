import vue from '@vitejs/plugin-vue'
import { defineConfig } from 'vite'

// https://vite.dev/config/
export default defineConfig({
  plugins: [vue()],
  server: {
    proxy: {
      // 开发期把 /api 请求转发到本地 Spring Boot
      // 前端代码中始终使用相对路径 /api/...，不写死后端地址
      // 后续 Electron 打包时由内置代理或同源服务接管
      '/api': {
        target: 'http://localhost:8080',
        changeOrigin: true,
      },
    },
  },
})
