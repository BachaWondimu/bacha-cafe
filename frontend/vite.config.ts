import { defineConfig } from "vite";
export default defineConfig({
  server: {
    proxy: Object.fromEntries(
      [
        "auth",
        "products",
        "orders",
        "inventory",
        "payments",
        "notifications",
      ].map((s, i) => ["/api/v1/" + s, "http://localhost:" + (8081 + i)]),
    ),
  },
});
