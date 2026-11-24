import { ref } from 'vue'

// 搜索页当前档位阈值，Agent 搜索工具共用：Search.vue 写入，发消息时读取
export const textSearchThreshold = ref(0.39)
