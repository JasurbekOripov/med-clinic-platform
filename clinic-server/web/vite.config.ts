/// <reference types="vitest/config" />
import { fileURLToPath, URL } from "node:url";
import tailwindcss from "@tailwindcss/vite";
import react from "@vitejs/plugin-react";
import { defineConfig } from "vite";

/** Build time in Tashkent ("2026-12-02 14:05"), shown in the app so it is obvious which version a PC is running. */
const BUILD = new Date(Date.now() + 5 * 3600_000).toISOString().slice(0, 16).replace("T", " ");

export default defineConfig({
  plugins: [react(), tailwindcss()],
  define: { __APP_BUILD__: JSON.stringify(BUILD) },
  resolve: {
    alias: {
      "@medclinic/web-ui": fileURLToPath(new URL("../../libs/web-ui/src", import.meta.url)),
      "@": fileURLToPath(new URL("./src", import.meta.url)),
    },
    // One React instance even though shared sources live outside this package.
    dedupe: ["react", "react-dom", "i18next", "react-i18next", "@tanstack/react-query"],
  },
  server: {
    port: 5174,
    // Same-origin in development: cookies (session, CSRF) work exactly as in production.
    proxy: {
      "/api": "http://localhost:8081",
      "/actuator": "http://localhost:8081",
    },
  },
  build: {
    outDir: "dist",
    sourcemap: false,
    rollupOptions: {
      output: {
        // Stable vendor chunk: framework code is cached across console releases.
        manualChunks: {
          react: ["react", "react-dom", "react-router"],
          data: ["@tanstack/react-query", "react-hook-form", "i18next", "react-i18next"],
          ui: ["@radix-ui/react-dialog", "@radix-ui/react-slot", "lucide-react", "sonner"],
        },
      },
    },
  },
  test: {
    environment: "jsdom",
    globals: true,
    setupFiles: ["./src/test/setup.ts"],
    css: false,
  },
});
