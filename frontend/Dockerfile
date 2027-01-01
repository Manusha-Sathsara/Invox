# Multi-stage non-root Nginx SPA image for Invox React frontend.
# Build from ./frontend:
#   docker build -f frontend/Dockerfile frontend

FROM node:26-alpine AS builder
WORKDIR /app

COPY package.json package-lock.json ./
RUN npm ci

COPY . .

ARG VITE_ASGARDEO_BASE_URL=https://api.asgardeo.io/t/invox
ARG VITE_ASGARDEO_CLIENT_ID=ngkzdr_MqLyTWSyjV6kh4xyB29wa
ARG VITE_ASGARDEO_SIGN_IN_REDIRECT_URL=http://localhost:5173/callback
ARG VITE_ASGARDEO_SIGN_OUT_REDIRECT_URL=http://localhost:5173
ARG VITE_ASGARDEO_SCOPES=openid,profile,email
ARG VITE_API_BASE_URL=http://localhost:8280

ENV VITE_ASGARDEO_BASE_URL=${VITE_ASGARDEO_BASE_URL} \
    VITE_ASGARDEO_CLIENT_ID=${VITE_ASGARDEO_CLIENT_ID} \
    VITE_ASGARDEO_SIGN_IN_REDIRECT_URL=${VITE_ASGARDEO_SIGN_IN_REDIRECT_URL} \
    VITE_ASGARDEO_SIGN_OUT_REDIRECT_URL=${VITE_ASGARDEO_SIGN_OUT_REDIRECT_URL} \
    VITE_ASGARDEO_SCOPES=${VITE_ASGARDEO_SCOPES} \
    VITE_API_BASE_URL=${VITE_API_BASE_URL}

RUN npm run build

# ---------------------------------------------------------------------------
# Runtime stage: unprivileged Nginx (UID 101), read-only rootfs ready (/tmp writable)
# ---------------------------------------------------------------------------
FROM nginxinc/nginx-unprivileged:1.27-alpine AS runtime

COPY --chown=101:101 nginx.conf /etc/nginx/nginx.conf
COPY --from=builder --chown=101:101 /app/dist /usr/share/nginx/html

EXPOSE 8080
USER 101:101

HEALTHCHECK --interval=15s --timeout=3s --start-period=10s --retries=3 \
  CMD wget -q --spider http://127.0.0.1:8080/healthz || exit 1

CMD ["nginx", "-g", "daemon off;"]
