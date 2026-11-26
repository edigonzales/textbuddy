import { readFileSync } from "node:fs";
import { homedir } from "node:os";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const root = dirname(fileURLToPath(import.meta.url));

export default ({ command }) => ({
  root,
  cacheDir: resolve(root, "../../../build/rrb-word-vite-cache"),
  resolve: { alias: { jszip: resolve(root, "../../../frontend/node_modules/jszip") } },
  optimizeDeps: { include: ["jszip"] },
  server: command === "serve" ? {
    host: "localhost",
    port: 3000,
    strictPort: true,
    https: {
      cert: readFileSync(process.env.RRB_WORD_CERT ?? resolve(homedir(), ".office-addin-dev-certs/localhost.crt")),
      key: readFileSync(process.env.RRB_WORD_KEY ?? resolve(homedir(), ".office-addin-dev-certs/localhost.key")),
    },
    fs: { allow: [root, resolve(root, "../cases.tsv")] },
  } : undefined,
  build: { outDir: resolve(root, "../../../build/rrb-word-addin"), emptyOutDir: true },
});
