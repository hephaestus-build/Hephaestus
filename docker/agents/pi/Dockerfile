# syntax=docker/dockerfile:1.28@sha256:bb22d9815c728170f72750f4e5b0d672e06176142e1d602c7e66c050100b7e5b
# renovate: datasource=node-version depName=node
ARG NODE_VERSION=26.15.1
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
COPY --from=agent-runtime driver.ts driver-kinds.ts driver-isolation.ts sandbox-paths.ts review-kind.ts review-server.ts review-agent.ts \
    review-tools.ts pi-model-failure.ts pi-model-call.ts pi-tool-validation.ts \
    gateway-capabilities.ts gateway-init.ts \
    review-composer.ts review-composer-gateway.ts review-composer-model.ts draft-report.ts ./
COPY --from=agent-runtime turn.ts conversation-host-protocol.ts context-folder.ts pi-agent-sandbox.ts pi-session.ts \
    pi-error-text.ts pi-provider.ts pi-text.ts gateway-connection.ts ./
RUN pnpm exec tsc -p tsconfig.build.json

COPY practice-scripts/package.json practice-scripts/child.ts practice-scripts/build.ts practice-scripts/tsconfig.build.json /opt/practice-scripts/
COPY practice-scripts/lib/ /opt/practice-scripts/lib/
COPY practice-scripts/kits/ /opt/practice-scripts/kits/
COPY practice-scripts/host/ /opt/practice-scripts/host/
RUN pnpm exec node /opt/practice-scripts/build.ts /opt/pi-sdk/node_modules/typescript/bin/tsc
# The host uses the compiler API to check the author's files before a trial.
RUN cp -LR /opt/pi-sdk/node_modules/typescript /opt/workflow-typescript

# Debian 13: its fd (>= 8.7) takes the `--no-require-git` Pi's find tool passes outside a repository.
FROM node:${NODE_VERSION}-trixie-slim@sha256:a74d637856659a6f5bb7e8e815a0c9c0be1901711ae0d0279c1e8a53e8d0c27e AS os-packages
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
COPY --from=gateway /opt/workflow-typescript /opt/practice-scripts/node_modules/typescript
COPY --from=gateway /opt/practice-scripts/dist/ /opt/practice-scripts/

# The driver and the workflow host use the same contract instance.
RUN mkdir -p /opt/pi-sdk/work/practice-scripts && \
    ln -s /opt/practice-scripts/host /opt/pi-sdk/work/practice-scripts/host && \
    ln -s /opt/practice-scripts/node_modules/zod /opt/pi-sdk/node_modules/zod && \
    node --input-type=module -e 'import pkg from "/opt/practice-scripts/package.json" with { type: "json" }; const host = await import("/opt/practice-scripts/host/review.js"); if (pkg.name !== "@hephaestus/workflow" || typeof host.runReview !== "function") process.exit(1)'

RUN git config --system core.hooksPath /nonexistent && \
    git config --system core.fsmonitor false && \
    git config --system safe.directory /workspace/inputs/sources/scm/repo && \
    # The tools run as another user than the one that filled the workspace.
    git config --system --add safe.directory '/workspace/repos/*'

ENV HOME=/home/agent
ENV XDG_CONFIG_HOME=/home/agent/.local/config
ENV PI_OFFLINE=1
ENV GIT_PAGER=cat
# A captured repository must not start programs through its Git configuration.
ENV GIT_TERMINAL_PROMPT=0 \
    GIT_ATTR_NOSYSTEM=1 \
    GIT_CONFIG_COUNT=11 \
    GIT_CONFIG_KEY_0=core.hooksPath GIT_CONFIG_VALUE_0="/nonexistent" \
    GIT_CONFIG_KEY_1=core.fsmonitor GIT_CONFIG_VALUE_1="false" \
    GIT_CONFIG_KEY_2=core.sshCommand GIT_CONFIG_VALUE_2="" \
    GIT_CONFIG_KEY_3=core.askPass GIT_CONFIG_VALUE_3="" \
    GIT_CONFIG_KEY_4=core.editor GIT_CONFIG_VALUE_4="" \
    GIT_CONFIG_KEY_5=core.pager GIT_CONFIG_VALUE_5="cat" \
    GIT_CONFIG_KEY_6=core.gitProxy GIT_CONFIG_VALUE_6="" \
    GIT_CONFIG_KEY_7=sequence.editor GIT_CONFIG_VALUE_7="" \
    GIT_CONFIG_KEY_8=credential.helper GIT_CONFIG_VALUE_8="" \
    GIT_CONFIG_KEY_9=diff.external GIT_CONFIG_VALUE_9="" \
    GIT_CONFIG_KEY_10=protocol.ext.allow GIT_CONFIG_VALUE_10="never"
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

# A base image can carry a package manager in a folder that /usr/local/bin only links to, so the check
# below reads the filesystem rather than the PATH.
RUN rm -rf /usr/local/lib/node_modules/npm /usr/local/bin/npm /usr/local/bin/npx && \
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
ARG REVIEW_ENGINE=development
ENV HEPHAESTUS_REVIEW_ENGINE=${REVIEW_ENGINE}

# A SandboxTemplate's container runs the image's entrypoint; every other user of the image names its own command.
RUN node --input-type=module -e 'await import("/opt/pi-sdk/driver.js")'
COPY --chmod=0555 pi/sandbox-entry.sh /opt/pi-sdk/sandbox-entry.sh
ENTRYPOINT ["/opt/pi-sdk/sandbox-entry.sh"]

LABEL hephaestus.agent.runtime-contract=21
LABEL hephaestus.agent.node-version=${NODE_VERSION}
LABEL hephaestus.agent.pi-version=${PI_VERSION}

USER 1000:1000
WORKDIR /workspace
