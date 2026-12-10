import react from "@vitejs/plugin-react";
import { fileURLToPath, URL } from "node:url";
import { defineConfig, loadEnv } from "vite";
import { SECURITY_HEADERS } from "./security-headers";

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), "");
  // The dashboard and the API share one origin, so the HttpOnly refresh cookie stays same-site.
  // In development Vite forwards /api; in production nginx does (see nginx.conf.template).
  const proxy = { "/api": { target: env.API_PROXY_TARGET || "http://localhost:8080", changeOrigin: false } };
  return {
    plugins: [react()],
    resolve: {
      alias: { "@": fileURLToPath(new URL("./src", import.meta.url)) },
    },
    server: { port: 5173, strictPort: true, proxy },
    preview: { port: 4173, strictPort: true, proxy, headers: SECURITY_HEADERS },
  };
});
