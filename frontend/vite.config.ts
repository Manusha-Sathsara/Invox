import { defineConfig } from 'vite'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import tailwindcss from '@tailwindcss/vite'
import react from '@vitejs/plugin-react'

const __dirname = path.dirname(fileURLToPath(import.meta.url))

export default defineConfig({
  plugins: [react(), tailwindcss()],
  resolve: {
    alias: {
      '@': path.resolve(__dirname, './src'),
    },
  },
  build: {
    rollupOptions: {
      output: {
        manualChunks: {
          vendor: ['react', 'react-dom', 'react-router'],
          motion: ['motion'],
          charts: ['recharts'],
          asgardeo: ['@asgardeo/react'],
        },
      },
    },
  },
  server: {
    port: 5173,
    proxy: {
      '/api-gateway': {
        target: 'https://localhost:8243',
        changeOrigin: true,
        secure: false,
        rewrite: (p) => p.replace(/^\/api-gateway/, ''),
      },
    },
  },
})
