import { defineConfig } from "vite";

export default defineConfig({
  base: "./",
  build: {
    outDir: "../src/main/assets/epub-renderer",
    emptyOutDir: true,
    sourcemap: true,
  },
});
