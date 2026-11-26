import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'

// https://vite.dev/config/
export default defineConfig({
  plugins: [react()],
  build: {
    // Шматок 3D-моделі з three.js (~600 kB, ~150 kB gzip) вантажиться лише при
    // відкритті 3D (lazy у App.jsx), тож стандартний поріг 500 kB тут хибна тривога.
    chunkSizeWarningLimit: 700,
  },
})
