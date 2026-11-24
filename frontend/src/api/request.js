import axios from 'axios'

// baseURL 留空走相对路径 /api/...，开发期由 Vite 代理转发，Electron 下由同源服务接管
const request = axios.create({
  baseURL: '',
  timeout: 30000,
})

request.interceptors.response.use(
  (response) => response.data,
  (error) => Promise.reject(error)
)

export default request
