import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const root = dirname(fileURLToPath(import.meta.url));

export default {
  root,
  build: {
    outDir: resolve(root, "../../../build/rrb-euro-office"),
    emptyOutDir: true,
    // Euro-Office loads a local classic script and serializes the editor command as source.
    minify: false,
    lib: { entry: resolve(root, "panel.ts"), name: "Textbuddy", formats: ["iife"], fileName: () => "panel.js" },
  },
};
