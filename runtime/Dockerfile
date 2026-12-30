# syntax=docker/dockerfile:1.28@sha256:bb22d9815c728170f72750f4e5b0d672e06176142e1d602c7e66c050100b7e5b
# renovate: datasource=node-version depName=node
ARG NODE_VERSION=26.15.1
FROM ghcr.io/pnpm/pnpm:12.18.0@sha256:41c39d1c734b0a810669c07587888aa7dbe9ef9b4c8e98b346b3654f7b269b6d AS build
ARG NODE_VERSION
WORKDIR /app
RUN pnpm runtime set node ${NODE_VERSION} -g
COPY package.json pnpm-lock.yaml pnpm-workspace.yaml ./
COPY patches patches
COPY docker/agents/pi/patches docker/agents/pi/patches
COPY runtime/package.json runtime/package.json
RUN pnpm --filter @hephaestus/workflow install --ignore-scripts --frozen-lockfile
COPY runtime/src runtime/src
COPY runtime/*.capnp runtime/build.ts runtime/
WORKDIR /app/runtime
RUN pnpm exec node build.ts && \
    pnpm exec node -e "require('node:fs').copyFileSync(require('workerd').default, '/app/workerd')"

FROM node:${NODE_VERSION}-trixie-slim@sha256:a74d637856659a6f5bb7e8e815a0c9c0be1901711ae0d0279c1e8a53e8d0c27e AS os-packages
RUN apt-get update -o APT::Update::Error-Mode=any -qq && apt-get upgrade -y -qq && \
    rm -rf /var/lib/apt/lists/*

FROM os-packages AS runtime
ARG NODE_VERSION
RUN test "$(node --version)" = "v${NODE_VERSION}" && \
    rm -rf /usr/local/lib/node_modules/npm /usr/local/bin/npm /usr/local/bin/npx
WORKDIR /app
# The workerd bucket client loads system roots. The slim image has only Node's bundled roots.
RUN mkdir -p /etc/ssl/certs && \
    node -e "require('node:fs').writeFileSync('/etc/ssl/certs/ca-certificates.crt', require('node:tls').rootCertificates.join('\n') + '\n')"
COPY --from=build /app/workerd /usr/local/bin/workerd
COPY --from=build /app/runtime/dist dist
COPY runtime/supervisor.ts ./
RUN test -x /usr/bin/prlimit && workerd --version && node dist/converter/convert.mjs --check-release
USER 1000:1000
ENTRYPOINT ["/usr/local/bin/workerd","serve","--experimental","-I","dist"]
CMD ["dist/engine.capnp"]
