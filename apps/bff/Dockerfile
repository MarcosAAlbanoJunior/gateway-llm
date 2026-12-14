# BFF e web numa imagem só (ADR-0013): constrói o web e o serve pelo BFF. Node 26 (ADR-0002).
# Contexto do build: a raiz do repo (npm workspaces, um lockfile).
FROM node:26-alpine AS build
WORKDIR /repo
COPY package.json package-lock.json ./
COPY apps/web/package.json apps/web/
COPY apps/bff/package.json apps/bff/
RUN npm ci
COPY apps/web/ apps/web/
RUN npm run build -w apps/web

FROM node:26-alpine
ENV NODE_ENV=production
WORKDIR /repo
COPY package.json package-lock.json ./
COPY apps/web/package.json apps/web/
COPY apps/bff/package.json apps/bff/
RUN npm ci --omit=dev -w apps/bff && npm cache clean --force
COPY apps/bff/src/ apps/bff/src/
COPY --from=build /repo/apps/web/dist/ apps/web/dist/
USER node
ENV BFF_HOST=0.0.0.0 PORT=3000
EXPOSE 3000
CMD ["node", "apps/bff/src/server.ts"]
