import react from '@vitejs/plugin-react'
import { defineConfig } from 'vitest/config'

// 개발 서버(5173)가 /api 요청을 백엔드(8080)로 대신 전달한다(프록시).
// 브라우저 입장에서는 화면과 API가 같은 주소(localhost:5173)라서 CORS 설정이 필요 없다.
export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    proxy: {
      '/api': 'http://localhost:8080',
    },
  },
  test: {
    environment: 'node',
    include: ['src/**/*.test.ts'],
  },
})
