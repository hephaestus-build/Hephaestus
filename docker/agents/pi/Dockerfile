# syntax=docker/dockerfile:1.28@sha256:bb22d9815c728170f72750f4e5b0d672e06176142e1d602c7e66c050100b7e5b
# renovate: datasource=node-version depName=node
ARG NODE_VERSION=24.22.3
FROM ghcr.io/pnpm/pnpm:12.18.0@sha256:41c39d1c734b0a810669c07587888aa7dbe9ef9b4c8e98b346b3654f7b269b6d AS dependencies
ARG NODE_VERSION
WORKDIR /opt/pi-sdk
RUN pnpm runtime set node ${NODE_VERSION} -g
COPY pi/package.json pi/pnpm-lock.yaml pi/pnpm-workspace.yaml ./
COPY pi/patches/ ./patches/
RUN pnpm install --prod --frozen-lockfile --ignore-scripts

WORKDIR /opt/practice-scripts
COPY practice-scripts/package.json practice-scripts/pnpm-lock.yaml practice-scripts/pnpm-workspace.yaml ./
RUN pnpm install --prod --frozen-lockfile --ignore-scripts

# The gateway runs as JavaScript, so no sandbox process loads Node's TypeScript loader for it.
FROM dependencies AS gateway
WORKDIR /opt/pi-sdk
RUN pnpm install --frozen-lockfile --ignore-scripts
COPY pi/tsconfig.build.json ./
# The entrypoint of a sandbox from a SandboxTemplate: its driver, the run kinds that it drives, and the review kind's
# programs.
COPY --from=agent-runtime driver.ts driver-kinds.ts driver-isolation.ts sandbox-paths.ts review-measure.ts \
    gateway-capabilities.ts gateway-init.ts gateway-run.ts \
    review-composer.ts review-composer-gateway.ts review-composer-model.ts draft-report.ts ./
COPY --from=agent-runtime turn.ts conversation-host-protocol.ts context-folder.ts pi-agent-sandbox.ts pi-session.ts pi-diagnostics.ts \
    pi-diagnostics.json pi-error-text.ts pi-provider.ts pi-text.ts gateway-connection.ts ./
RUN pnpm exec tsc -p tsconfig.build.json

COPY practice-scripts/package.json practice-scripts/child.ts practice-scripts/build.ts practice-scripts/tsconfig.build.json /opt/practice-scripts/
COPY practice-scripts/lib/ /opt/practice-scripts/lib/
COPY practice-scripts/kits/ /opt/practice-scripts/kits/
RUN pnpm exec node /opt/practice-scripts/build.ts /opt/pi-sdk/node_modules/typescript/bin/tsc

# Debian 13: its fd (>= 8.7) takes the `--no-require-git` Pi's find tool passes outside a repository.
FROM node:${NODE_VERSION}-trixie-slim@sha256:4d00acb4bcc42c454c4eb801526f7ad7f772ea3bd4fd168c5cc2e384abcbb9d4 AS os-packages
RUN apt-get update -o APT::Update::Error-Mode=any -qq && apt-get upgrade -y -qq && \
    apt-get install -y --no-install-recommends bash git ripgrep fd-find findutils jq ca-certificates grep coreutils util-linux tar && \
    rm -rf /var/lib/apt/lists/*

FROM os-packages AS runtime
ARG NODE_VERSION
RUN test "$(node --version)" = "v${NODE_VERSION}"

RUN groupmod --new-name agent node && \
    usermod --login agent --home /home/agent --move-home --shell /bin/bash node

# renovate: datasource=npm depName=@earendil-works/pi-coding-agent
ARG PI_VERSION=1.6.0
COPY --from=dependencies /opt/pi-sdk /opt/pi-sdk
RUN test -d /opt/pi-sdk/node_modules/@earendil-works/pi-coding-agent \
      || (echo "Pi SDK not found at /opt/pi-sdk/node_modules" >&2; exit 1) && \
    mkdir -p /workspace && chown 0:0 /workspace && chmod 1777 /workspace

COPY pi/runner-path-check.ts /tmp/abi-check/
RUN ln -sf /opt/pi-sdk/node_modules /tmp/abi-check/node_modules && \
    mkdir -p /tmp/abi-check/work/nested /tmp/abi-check/agent /tmp/abi-check/home && \
    printf 'SENTINEL-ORCHESTRATOR\n' > /tmp/abi-check/agent/AGENTS.md && \
    printf '{}\n' > /tmp/abi-check/agent/settings.json && \
    printf 'DECOY\n' > /tmp/abi-check/work/AGENTS.md && \
    HOME=/tmp/abi-check/home GATE_TOKEN=gate node /tmp/abi-check/runner-path-check.ts && \
    rm -rf /tmp/abi-check

COPY --from=dependencies /opt/practice-scripts/node_modules /opt/practice-scripts/node_modules
COPY --from=gateway /opt/practice-scripts/dist/ /opt/practice-scripts/

# The runner imports the practice script host through a link the runtime creates before Node starts
# (`PracticeRunnerProfile.setupCommands`): `/workspace/work/practice-scripts/lib` → `/opt/practice-scripts/lib`.
# Resolving it here, as /workspace/.run-pi.js does, proves the toolkit and its own dependencies load beside the
# Pi SDK, and that a program's process starts under the permissions the host gives it.
COPY practice-scripts/host-check.ts /tmp/host-check/practice-scripts/host-check.js
RUN mkdir -p /tmp/host-check/practice-scripts/practices && \
    printf '{"type":"module"}\n' > /tmp/host-check/package.json && \
    ln -s /opt/pi-sdk/node_modules /tmp/host-check/node_modules && \
    ln -sfn /opt/practice-scripts/lib /tmp/host-check/practice-scripts/lib && \
    ln -sfn /opt/practice-scripts/kits /tmp/host-check/practice-scripts/kits && \
    node --no-experimental-strip-types /tmp/host-check/practice-scripts/host-check.js && \
    rm -rf /tmp/host-check

RUN git config --system core.hooksPath /nonexistent && \
    git config --system core.fsmonitor false && \
    git config --system safe.directory /workspace/inputs/sources/scm/repo && \
    # The tools run as another user than the one that filled the workspace.
    git config --system --add safe.directory '/workspace/repos/*'

ENV HOME=/home/agent
ENV XDG_CONFIG_HOME=/home/agent/.local/config
ENV PI_OFFLINE=1
ENV GIT_PAGER=cat
ENV GIT_TERMINAL_PROMPT=0
ENV GIT_OPTIONAL_LOCKS=0
ENV LANG=C.UTF-8

COPY pi/native-tools-check.ts /opt/pi-sdk/native-tools-check.ts
RUN mkdir -p /workspace/inputs/sources/scm/repo/.hidden && \
    printf 'searchable\n' > /workspace/inputs/sources/scm/repo/tracked.txt && \
    printf '.hidden/\n' > /workspace/inputs/sources/scm/repo/.gitignore && \
    head -c 3145728 /dev/zero | tr '\000' x > /workspace/inputs/sources/scm/repo/.hidden/large.txt && \
    printf 'SENTINEL\n' >> /workspace/inputs/sources/scm/repo/.hidden/large.txt && \
    git -C /workspace/inputs/sources/scm/repo init -q && \
    git -C /workspace/inputs/sources/scm/repo add . && \
    git -C /workspace/inputs/sources/scm/repo add -f .hidden/large.txt && \
    git -C /workspace/inputs/sources/scm/repo -c user.name=fixture -c user.email=fixture@example.invalid commit -qm captured && \
    chmod -R a-w /workspace/inputs/sources/scm/repo && \
    mkdir -p /home/agent/.local/tmp /workspace/work && \
    chown -R 1000:1000 /home/agent/.local /workspace/work && \
    setpriv --reuid=1000 --regid=1000 --init-groups node --max-old-space-size=256 \
      /opt/pi-sdk/native-tools-check.ts && \
    rm -rf /workspace/inputs /workspace/work /opt/pi-sdk/native-tools-check.ts /home/agent/.local

# The base image installs Yarn as a tree under /opt that /usr/local/bin only links to, so removing
# the links alone leaves a runnable package manager behind — which is why the check below reads the
# filesystem rather than the PATH.
RUN rm -rf /usr/local/lib/node_modules/npm /usr/local/lib/node_modules/corepack /opt/yarn-* \
        /usr/local/bin/npm /usr/local/bin/npx /usr/local/bin/corepack \
        /usr/local/bin/yarn /usr/local/bin/yarnpkg /usr/local/bin/pnpm /usr/local/bin/pnpx && \
    set -eu; \
    node --version; \
    found=$(find / -xdev -path /proc -prune -o -path /sys -prune -o \
        \( -name npm -o -name npx -o -name corepack -o -name yarn -o -name yarnpkg -o -name pnpm -o -name pnpx \) -print); \
    if [ -n "$found" ]; then \
        echo "FATAL: this image must carry no package manager, and ships:" >&2; \
        echo "$found" >&2; \
        exit 1; \
    fi

COPY --from=gateway /opt/pi-sdk/dist/ /opt/pi-sdk/

# A SandboxTemplate's container runs the image's entrypoint; every other user of the image names its own command.
RUN node --input-type=module -e 'await import("/opt/pi-sdk/driver.js")'
COPY --chmod=0555 pi/sandbox-entry.sh /opt/pi-sdk/sandbox-entry.sh
ENTRYPOINT ["/opt/pi-sdk/sandbox-entry.sh"]

LABEL hephaestus.agent.runtime-contract=20
LABEL hephaestus.agent.node-version=${NODE_VERSION}
LABEL hephaestus.agent.pi-version=${PI_VERSION}

USER 1000:1000
WORKDIR /workspace
