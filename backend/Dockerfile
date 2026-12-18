# Build from the repo root so the catalog asset is in context:
#   docker build -f backend/Dockerfile -t twinkletrim-backend .
FROM node:22-slim AS build
WORKDIR /app
COPY backend/package.json backend/package-lock.json backend/tsconfig.json ./
RUN npm ci
COPY backend/src ./src
RUN npm run build && npm prune --omit=dev

FROM node:22-slim
WORKDIR /app
ENV NODE_ENV=production
COPY --from=build /app/node_modules ./node_modules
COPY --from=build /app/dist ./dist
COPY backend/package.json ./
COPY app/src/main/assets/decor_catalog.json ./catalog/decor_catalog.json
USER node
CMD ["node", "dist/server.js"]
