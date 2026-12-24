import react from "@vitejs/plugin-react";
import { defineConfig } from "vitest/config";

export default defineConfig({
  plugins: [react()],
  server: { host: "127.0.0.1", port: 5180, strictPort: true, proxy: { "/api": "http://127.0.0.1:8010" } },
  worker: { format: "es" },
  build: { chunkSizeWarningLimit: 1500 },
  test: { environment: "jsdom", testTimeout: 15000 },
});
