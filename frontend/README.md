# Pickup client

Use the root Compose stack for the packaged app. For independent development use Node 24 and run npm ci, then npm run dev. Vite forwards API requests to local auth, catalog, orders, inventory, payments and notifications processes on ports 8081 through 8086 respectively. Use npm run build for a TypeScript check and production assets. The active entry point is src/main.tsx.
