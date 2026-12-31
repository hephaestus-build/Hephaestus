{{/*
A name of at most .max characters. A name that fits is used as it is. A longer name keeps its first
characters and ends with 8 characters of the SHA-256 of the whole name, so two long names that
differ only at the end stay different, and the same input always gives the same name.
Called with (dict "name" <name> "max" <limit>).
*/}}
{{- define "hephaestus.boundedName" -}}
{{- if le (len .name) (int .max) -}}
{{- .name -}}
{{- else -}}
{{- printf "%s-%s" (trunc (int (sub .max 9)) .name | trimSuffix "-") (sha256sum .name | trunc 8) -}}
{{- end -}}
{{- end -}}

{{/*
Object names: "<release>-<component>", so two releases in one namespace never collide. Every object
reference, selector and setting that names an object reads this helper. The limit is 52: the
StatefulSet controller labels each revision with the StatefulSet name, a dash and a hash of up to
10 characters, and a label value has at most 63. The same limit keeps the first pod's name
("<name>-0") and its statefulset.kubernetes.io/pod-name label within 63, and every Service name
within the 63 of a DNS label. The app.kubernetes.io/instance label keeps the full release name.
*/}}
{{- define "hephaestus.name" -}}
{{- include "hephaestus.boundedName" (dict "name" (printf "%s-%s" .root.Release.Name .component) "max" 52) -}}
{{- end -}}

{{/*
The PriorityClass of a tier: one that priority.yaml creates, or the operator's. A created
PriorityClass is cluster-wide, so its name carries the release's namespace as well as its name.
*/}}
{{- define "hephaestus.priorityClass" -}}
{{- if .root.Values.priorityClasses.create -}}
{{- include "hephaestus.boundedName" (dict "name" (printf "%s-%s-%s" .root.Release.Namespace .root.Release.Name .tier) "max" 63) -}}
{{- else -}}
{{- get .root.Values.priorityClasses .tier -}}
{{- end -}}
{{- end -}}

{{- define "hephaestus.selectorLabels" -}}
app.kubernetes.io/name: hephaestus
app.kubernetes.io/instance: {{ .root.Release.Name }}
app.kubernetes.io/component: {{ .component }}
{{- end -}}

{{/*
The labels of a Pod template: no release version and no chart version, so that an upgrade restarts
only the Pods whose own specification changed, not PostgreSQL on every release.
*/}}
{{- define "hephaestus.podLabels" -}}
{{ include "hephaestus.selectorLabels" . }}
app.kubernetes.io/managed-by: {{ .root.Release.Service }}
app.kubernetes.io/part-of: hephaestus
{{- end -}}

{{- define "hephaestus.labels" -}}
{{ include "hephaestus.selectorLabels" . }}
app.kubernetes.io/managed-by: {{ .root.Release.Service }}
app.kubernetes.io/part-of: hephaestus
app.kubernetes.io/version: {{ .root.Values.release.version | quote }}
helm.sh/chart: {{ printf "%s-%s" .root.Chart.Name .root.Chart.Version | replace "+" "_" | quote }}
{{- end -}}

{{/*
Restricted Pod Security Standard. The pod and container halves are applied to every workload the
chart runs; nothing in values can widen them.
*/}}
{{- define "hephaestus.podSecurityContext" -}}
runAsNonRoot: true
runAsUser: {{ .user }}
runAsGroup: {{ .group }}
fsGroup: {{ .group }}
fsGroupChangePolicy: OnRootMismatch
seccompProfile:
  type: RuntimeDefault
{{- end -}}

{{- define "hephaestus.containerSecurityContext" -}}
allowPrivilegeEscalation: false
readOnlyRootFilesystem: true
privileged: false
capabilities:
  drop:
    - ALL
{{- end -}}

{{- define "hephaestus.image" -}}
{{- index .root.Values.images .name -}}
{{- end -}}

{{/* One environment variable read from the release Secret. */}}
{{- define "hephaestus.secretEnv" -}}
- name: {{ .env }}
  valueFrom:
    secretKeyRef:
      name: {{ .root.Values.secret.name }}
      key: {{ .key | default .env }}
      {{- if .optional }}
      optional: true
      {{- end }}
{{- end -}}

{{/*
PostgreSQL TLS: one existing Secret in the release namespace. The roles that connect mount only its
ca.crt; the bundled server mounts only its tls.crt and tls.key. No role receives the private key of
another, and the chart creates no certificate, key or CA.
*/}}
{{- define "hephaestus.postgresqlTlsSecret" -}}
{{- required "postgresql.tls.existingSecret is required: name the Secret with the PostgreSQL CA (ca.crt) and, for the bundled server, its certificate and key (tls.crt, tls.key)" .Values.postgresql.tls.existingSecret -}}
{{- end -}}

{{- define "hephaestus.postgresqlCaDirectory" -}}
/etc/hephaestus/postgresql-ca
{{- end -}}

{{/* The CA volume and its mount, for each role that connects to PostgreSQL. */}}
{{- define "hephaestus.postgresqlCaVolume" -}}
- name: postgresql-ca
  secret:
    secretName: {{ include "hephaestus.postgresqlTlsSecret" . }}
    items:
      - key: ca.crt
        path: ca.crt
    defaultMode: 292 # 0444
{{- end -}}

{{- define "hephaestus.postgresqlCaMount" -}}
- name: postgresql-ca
  mountPath: {{ include "hephaestus.postgresqlCaDirectory" . }}
  readOnly: true
{{- end -}}

{{/*
A private CA for Git providers. The buildpack's launcher adds this file to the
JVM truststore at start, so sign-in, API calls and Git fetches all trust it, and the public CAs stay trusted.
*/}}
{{- define "hephaestus.privateCaFile" -}}
/etc/hephaestus/private-ca/ca.crt
{{- end -}}

{{- define "hephaestus.privateCaEnv" -}}
{{- if .Values.config.privateCa.existingSecret }}
- name: SSL_CERT_FILE
  value: {{ include "hephaestus.privateCaFile" . | quote }}
{{- end }}
{{- end -}}

{{- define "hephaestus.privateCaVolume" -}}
{{- if .Values.config.privateCa.existingSecret }}
- name: private-ca
  secret:
    secretName: {{ .Values.config.privateCa.existingSecret }}
    items:
      - key: {{ .Values.config.privateCa.key }}
        path: ca.crt
    defaultMode: 292 # 0444
{{- end }}
{{- end -}}

{{- define "hephaestus.privateCaMount" -}}
{{- if .Values.config.privateCa.existingSecret }}
- name: private-ca
  mountPath: /etc/hephaestus/private-ca
  readOnly: true
{{- end }}
{{- end -}}

{{/*
Every role verifies the server's certificate and name. The bundled server is dialled at its Service
name in the release namespace, so its certificate must name exactly that host.
*/}}
{{- define "hephaestus.databaseHost" -}}
{{- if .Values.postgresql.bundled -}}
{{- printf "%s.%s.svc" (include "hephaestus.name" (dict "root" . "component" "postgresql")) .Release.Namespace -}}
{{- else -}}
{{- required "postgresql.external.host is required when postgresql.bundled is false" .Values.postgresql.external.host -}}
{{- end -}}
{{- end -}}

{{- define "hephaestus.databasePort" -}}
{{- if .Values.postgresql.bundled -}}5432{{- else -}}{{ int .Values.postgresql.external.port }}{{- end -}}
{{- end -}}

{{/*
Each database purpose has its own login (docs/admin/helm-chart.mdx § Database roles). When the release Secret
exists, a missing key fails the render. Without a cluster, as in `helm template`, the kubelet refuses a Pod whose
key is missing.
*/}}
{{- define "hephaestus.databaseSecretCheck" -}}
{{- $secret := lookup "v1" "Secret" .Release.Namespace .Values.secret.name -}}
{{- if $secret -}}
{{- $data := $secret.data | default dict -}}
{{- $required := list "DATABASE_OWNER_PASSWORD" "DATABASE_APP_PASSWORD" -}}
{{- if .Values.postgresql.bundled -}}
{{- $required = concat (list "DATABASE_ADMIN_USERNAME" "DATABASE_ADMIN_PASSWORD") $required -}}
{{- end -}}
{{- if .Values.postgresql.backup.enabled -}}
{{- $required = append $required "DATABASE_BACKUP_REPORTER_PASSWORD" -}}
{{- end -}}
{{- range $required -}}
{{- if not (hasKey $data .) -}}
{{- fail (printf "the Secret %s needs the key %s: see docs/admin/helm-chart.mdx § Database roles" $.Values.secret.name .) -}}
{{- end -}}
{{- end -}}
{{- end -}}
{{- end -}}

{{/*
The keys of the release Secret with a new name, as the old name and the new one. hephaestus-keys.sh copies the values,
and scripts/hephaestus-keys.test.ts compares the lists.
*/}}
{{- define "hephaestus.renamedKeys" -}}
GH_APP_CLIENT_SECRET: GITHUB_APP_CLIENT_SECRET
GH_APP_PRIVATE_KEY: GITHUB_APP_PRIVATE_KEY
WEBHOOK_SECRET: GITHUB_WEBHOOK_SECRET
WEBHOOK_PREVIOUS_SECRET: GITHUB_WEBHOOK_SECRET_PREVIOUS
WEBHOOK_PREVIOUS_SECRET_UNTIL: GITHUB_WEBHOOK_SECRET_PREVIOUS_UNTIL
WEBHOOK_ROUTING_SECRET: HEPHAESTUS_CONNECTIONS_WEBHOOK_SIGNING_KEY
WEBHOOK_ROUTING_PREVIOUS_SECRET: HEPHAESTUS_CONNECTIONS_WEBHOOK_SIGNING_KEY_PREVIOUS
HEPHAESTUS_INTEGRATION_OAUTH_STATE_SECRET: HEPHAESTUS_CONNECTIONS_OAUTH_STATE_KEY
GH_AUTH_TOKEN: GITHUB_CONTRIBUTORS_TOKEN
HEPHAESTUS_INTEGRATION_SLACK_CLIENT_SECRET: SLACK_CLIENT_SECRET
HEPHAESTUS_INTEGRATION_SLACK_SIGNING_SECRET: SLACK_SIGNING_SECRET
HEPHAESTUS_INTEGRATION_SLACK_PREVIOUS_SIGNING_SECRET: SLACK_SIGNING_SECRET_PREVIOUS
HEPHAESTUS_INTEGRATION_SLACK_PREVIOUS_SIGNING_SECRET_UNTIL: SLACK_SIGNING_SECRET_PREVIOUS_UNTIL
{{- end -}}

{{/*
An upgrade must not start a server without a value that the Secret has only under its old name. Without a cluster, as
in `helm template`, the server makes this check itself: it gets the old keys as well (hephaestus.env.renamedKeys).
*/}}
{{- define "hephaestus.renamedKeyCheck" -}}
{{- $secret := lookup "v1" "Secret" .Release.Namespace .Values.secret.name -}}
{{- if $secret -}}
{{- $data := $secret.data | default dict -}}
{{- range $old, $new := include "hephaestus.renamedKeys" . | fromYaml -}}
{{- if and (hasKey $data $old) (ne (get $data $old) (get $data $new)) -}}
{{- fail (printf "the Secret %s has a value under %s that %s does not have. Run sh hephaestus-keys.sh --namespace %s --secret %s --rename-keys of this release, and then upgrade again" $.Values.secret.name $old $new $.Release.Namespace $.Values.secret.name) -}}
{{- end -}}
{{- end -}}
{{- end -}}
{{- end -}}

{{/* The old keys, so that the server can refuse a Secret in which one differs from its new name. */}}
{{- define "hephaestus.env.renamedKeys" -}}
{{- range $old, $new := include "hephaestus.renamedKeys" . | fromYaml }}
{{ include "hephaestus.secretEnv" (dict "root" $ "env" $old "optional" true) }}
{{- end }}
{{- end -}}

{{- define "hephaestus.databaseUrl" -}}
{{- printf "postgresql://%s:%s/%s?sslmode=verify-full&sslrootcert=%s/ca.crt" (include "hephaestus.databaseHost" .) (include "hephaestus.databasePort" .) .Values.postgresql.database (include "hephaestus.postgresqlCaDirectory" .) -}}
{{- end -}}



{{/*
Downward-API pod address. The management listener (9090) binds to it: reachable for probes and the metrics scraper, never through a
Service or the Gateway.
*/}}
{{- define "hephaestus.env.pod" -}}
- name: POD_IP
  valueFrom:
    fieldRef:
      fieldPath: status.podIP
- name: MANAGEMENT_SERVER_ADDRESS
  value: $(POD_IP)
{{- end -}}

{{/*
The release that the verified release lock names, for every container of the application image. The image is
promoted without a rebuild, so the JAR cannot know its release: each log record, span and metric of the
container names this version, commit and environment.
*/}}
{{- define "hephaestus.env.releaseIdentity" -}}
- name: APP_VERSION
  value: {{ trimPrefix "v" .Values.release.version | quote }}
- name: HEPHAESTUS_RELEASE_COMMIT
  value: {{ .Values.release.commit | quote }}
- name: DEPLOYMENT_ENVIRONMENT
  value: {{ .Values.deploymentEnvironment | quote }}
{{- end -}}

{{/* What the verified release lock says this container runs, reported under `release` in /actuator/info. */}}
{{- define "hephaestus.env.release" -}}
{{ include "hephaestus.env.releaseIdentity" . }}
- name: HEPHAESTUS_IMAGE_SERVER
  value: {{ include "hephaestus.image" (dict "root" . "name" "server") | quote }}
- name: TRACING_SAMPLING_PROBABILITY
  value: {{ .Values.config.tracing.samplingProbability | quote }}
- name: TRACING_OTLP_ENABLED
  value: {{ .Values.config.tracing.otlpEnabled | quote }}
- name: TRACING_OTLP_ENDPOINT
  value: {{ .Values.config.tracing.otlpEndpoint | quote }}
{{- end -}}

{{/* The system keys can open stored values while a rotation runs. The migration Job reads them too. */}}
{{- define "hephaestus.env.systemKeys" -}}
{{ include "hephaestus.secretEnv" (dict "root" . "env" "HEPHAESTUS_SECURITY_ENCRYPTION_KEY") }}
{{ include "hephaestus.secretEnv" (dict "root" . "env" "HEPHAESTUS_SECURITY_PRIOR_ENCRYPTION_KEY" "optional" true) }}
{{- end -}}

{{/* The application roles use the same stored-secret keys. */}}
{{- define "hephaestus.env.encryptionKeys" -}}
{{ include "hephaestus.env.systemKeys" . }}
{{ include "hephaestus.secretEnv" (dict "root" . "env" "HEPHAESTUS_SECURITY_CREDENTIAL_ENCRYPTION_KEY") }}
- name: HEPHAESTUS_SECURITY_CREDENTIAL_ENCRYPTION_KEY_VERSION
  value: {{ .Values.config.credentialKey.version | int | quote }}
{{ include "hephaestus.secretEnv" (dict "root" . "env" "HEPHAESTUS_SECURITY_PRIOR_CREDENTIAL_ENCRYPTION_KEY" "optional" true) }}
- name: HEPHAESTUS_SECURITY_PRIOR_CREDENTIAL_ENCRYPTION_KEY_VERSION
  value: {{ .Values.config.credentialKey.priorVersion | quote }}
{{- end -}}

{{/* Settings every application role reads. */}}
{{- define "hephaestus.env.shared" -}}
- name: APPLICATION_HOST_URL
  value: {{ printf "https://%s" .Values.host | quote }}
- name: HEPHAESTUS_TRUSTED_PROXIES
  value: {{ .Values.trustedProxies | quote }}
{{- /* Outline and Slack switches. */}}
- name: OUTLINE_ENABLED
  value: {{ .Values.config.outline.enabled | quote }}
- name: OUTLINE_ALLOWED_ORIGINS
  value: {{ .Values.config.outline.allowedOrigins | join "," | quote }}
- name: SLACK_ENABLED
  value: {{ .Values.config.slack.enabled | quote }}
{{- end -}}

{{/* The server reads the database and what it seals. */}}
{{- define "hephaestus.env.storedData" -}}
- name: DATABASE_URL
  value: {{ include "hephaestus.databaseUrl" . | quote }}
- name: DATABASE_USERNAME
  value: hephaestus_app
{{ include "hephaestus.secretEnv" (dict "root" . "env" "DATABASE_PASSWORD" "key" "DATABASE_APP_PASSWORD") }}
{{ include "hephaestus.env.encryptionKeys" . }}
- name: HEPHAESTUS_SECURITY_CREDENTIAL_ROTATION_ENABLED
  value: {{ .Values.config.credentialKey.rotationEnabled | quote }}
- name: HEPHAESTUS_SECURITY_ENCRYPTION_ROTATION_ENABLED
  value: {{ .Values.config.systemKey.rotationEnabled | quote }}
{{- end -}}

{{/*
The server verifies webhook deliveries and signs the state of integration connections in progress. Every key is
optional for the kubelet, because the server refuses to start without a required one and names it. The kubelet would
stop a Pod before the server can say that the Secret has old names.
*/}}
{{- define "hephaestus.env.ingestion" -}}
{{ include "hephaestus.secretEnv" (dict "root" . "env" "GITHUB_WEBHOOK_SECRET" "optional" true) }}
{{ include "hephaestus.secretEnv" (dict "root" . "env" "GITHUB_WEBHOOK_SECRET_PREVIOUS" "optional" true) }}
{{ include "hephaestus.secretEnv" (dict "root" . "env" "GITHUB_WEBHOOK_SECRET_PREVIOUS_UNTIL" "optional" true) }}
{{ include "hephaestus.secretEnv" (dict "root" . "env" "HEPHAESTUS_CONNECTIONS_WEBHOOK_SIGNING_KEY" "optional" true) }}
{{ include "hephaestus.secretEnv" (dict "root" . "env" "HEPHAESTUS_CONNECTIONS_WEBHOOK_SIGNING_KEY_PREVIOUS" "optional" true) }}
{{ include "hephaestus.secretEnv" (dict "root" . "env" "HEPHAESTUS_CONNECTIONS_OAUTH_STATE_KEY" "optional" true) }}
{{ include "hephaestus.secretEnv" (dict "root" . "env" "SLACK_SIGNING_SECRET" "optional" true) }}
{{ include "hephaestus.secretEnv" (dict "root" . "env" "SLACK_SIGNING_SECRET_PREVIOUS" "optional" true) }}
{{ include "hephaestus.secretEnv" (dict "root" . "env" "SLACK_SIGNING_SECRET_PREVIOUS_UNTIL" "optional" true) }}
{{- include "hephaestus.env.renamedKeys" . }}
{{- end -}}

{{/* The server reaches the SCM. */}}
{{- define "hephaestus.env.scm" -}}
# JGit writes its own configuration (jgit/config and its lock) under XDG_CONFIG_HOME, which defaults to
# $HOME/.config on the read-only root: a repository preparation then fails. /tmp is an emptyDir.
- name: XDG_CONFIG_HOME
  value: /tmp/.config
- name: XDG_CACHE_HOME
  value: /tmp/.cache
- name: GITHUB_APP_ID
  value: {{ .Values.config.github.appId | int | quote }}
{{ include "hephaestus.secretEnv" (dict "root" . "env" "GITHUB_APP_PRIVATE_KEY" "optional" true) }}
{{ include "hephaestus.secretEnv" (dict "root" . "env" "GITHUB_CONTRIBUTORS_TOKEN" "optional" true) }}
- name: GIT_CHECKOUT_ENABLED
  value: "true"
- name: GITLAB_ENABLED
  value: {{ .Values.config.gitlab.enabled | quote }}
- name: GITLAB_DEFAULT_SERVER_URL
  value: {{ .Values.config.gitlab.oauthBaseUrl | quote }}
{{- $servers := list }}
{{- range .Values.config.gitlab.servers }}{{ $servers = append $servers .baseUrl }}{{ end }}
- name: GITLAB_FURTHER_SERVER_URLS
  value: {{ $servers | join "," | quote }}
- name: HEPHAESTUS_FABRIC_ROOT
  value: /data/git-repos
{{- end -}}

{{/*
A pause before the container stops, so that the Gateway and the Service stop sending it requests
first. The kubelet runs it; the image needs no shell.
*/}}
{{- define "hephaestus.preStop" -}}
lifecycle:
  preStop:
    sleep:
      seconds: 5
{{- end -}}

{{/*
Probes read the management listener's health groups, the same groups that /livez and /readyz serve
on the application port. Only the management port is reachable for probes on every role.
The kubelet runs no readiness probe until the startup probe passes, so short periods let a started
server take traffic within seconds. The startup probe keeps the budget of .startupSeconds.
The kubelet waits for each check to end before the next, so a check that times out stretches the
period to its timeout. A timeout equal to the period keeps the budget for a server that accepts
connections but does not answer.
A restart helps only a dead or hung server. It cannot speed up a slow disk, and it ends the work in
flight, such as an agent run. Thus the liveness probe waits for four failures, thirty seconds apart.
A stall of the disk that lasts a minute restarts nothing. Readiness still reacts within seconds.
*/}}
{{- define "hephaestus.probes" -}}
{{- $startupPeriod := 2 }}
startupProbe:
  httpGet:
    path: /actuator/health/liveness
    port: management
  periodSeconds: {{ $startupPeriod }}
  timeoutSeconds: {{ $startupPeriod }}
  failureThreshold: {{ div .startupSeconds $startupPeriod }}
livenessProbe:
  httpGet:
    path: /actuator/health/liveness
    port: management
  periodSeconds: 30
  timeoutSeconds: 10
  failureThreshold: 4
readinessProbe:
  httpGet:
    path: /actuator/health/readiness
    port: management
  periodSeconds: 5
  timeoutSeconds: 5
  failureThreshold: 3
{{- end -}}

{{/* A NetworkPolicy peer: pods with these labels in this namespace. */}}
{{- define "hephaestus.peer" -}}
- namespaceSelector:
    matchLabels:
      kubernetes.io/metadata.name: {{ .namespace }}
  podSelector: {{ dict "matchLabels" (.podLabels | default dict) | toJson }}
{{- end -}}

{{- define "hephaestus.componentPeer" -}}
- podSelector:
    matchLabels:
      {{- include "hephaestus.selectorLabels" . | nindent 6 }}
{{- end -}}

{{/* NetworkPolicy rules that several components share. Each is called with the root context. */}}
{{- define "hephaestus.policy.databaseEgress" -}}
{{- if .Values.postgresql.bundled -}}
- to:
    {{- include "hephaestus.componentPeer" (dict "root" . "component" "postgresql") | nindent 4 }}
  ports:
    - port: 5432
      protocol: TCP
{{- else -}}
- to:
    - ipBlock:
        cidr: {{ .Values.postgresql.external.cidr }}
  ports:
    - port: {{ .Values.postgresql.external.port }}
      protocol: TCP
{{- end -}}
{{- end -}}



{{/* OTLP traces to an in-cluster collector, on the port that the endpoint names. */}}
{{- define "hephaestus.policy.traceEgress" -}}
{{- $collector := .Values.networkPolicy.traceCollector -}}
{{- if and $collector.namespace (not $collector.podLabels) -}}
{{- fail "networkPolicy.traceCollector.podLabels needs at least one label: a namespace alone would admit every pod in it." -}}
{{- end -}}
{{- if and $collector.namespace .Values.config.tracing.otlpEnabled -}}
{{- $endpoint := urlParse .Values.config.tracing.otlpEndpoint -}}
{{- $port := regexFind ":[0-9]+$" $endpoint.host | trimPrefix ":" | default (ternary "443" "80" (eq $endpoint.scheme "https")) | atoi -}}
{{- if or (lt $port 1) (gt $port 65535) -}}
{{- fail "config.tracing.otlpEndpoint names a port outside 1-65535." -}}
{{- end -}}
- to:
    {{- include "hephaestus.peer" $collector | nindent 4 }}
  ports:
    - port: {{ $port }}
      protocol: TCP
{{- end -}}
{{- end -}}

{{/* Model calls go out from the server: the connection test and the LLM proxy. */}}
{{- define "hephaestus.env.modelEgress" -}}
- name: HEPHAESTUS_LLM_EGRESS_PRIVATE_HOSTS
  value: {{ join "," .Values.config.llmPrivateHosts | quote }}
- name: HEPHAESTUS_LLM_EGRESS_PRIVATE_HOSTS_ALLOW_HTTP
  value: {{ .Values.config.llmPrivateHostsAllowHttp | quote }}
- name: HEPHAESTUS_SCM_EGRESS_PRIVATE_HOSTS
  value: {{ join "," .Values.config.scmPrivateHosts | quote }}
{{- end -}}

{{/* Model endpoints and Git providers on a private network outside the cluster, which externalEgress leaves out. */}}
{{- define "hephaestus.policy.modelEgress" -}}
{{- include "hephaestus.policy.endpoints" .Values.networkPolicy.modelEndpoints }}
{{- with .Values.networkPolicy.modelGatewayPorts }}
# A model endpoint that this cluster's own Gateway serves: its public address translates to the
# Gateway Pods, a private address that the external egress rule leaves out.
- to:
    {{- include "hephaestus.peer" $.Values.networkPolicy.gateway | nindent 8 }}
  ports:
    {{- range . }}
    - port: {{ . }}
      protocol: TCP
    {{- end }}
{{- end }}
{{- end -}}

{{- define "hephaestus.policy.endpoints" -}}
{{- range . }}
- to:
    - ipBlock:
        cidr: {{ .cidr }}
  ports:
    {{- range .ports }}
    - port: {{ . }}
      protocol: TCP
    {{- end }}
{{- end }}
{{- end -}}

{{/* HTTPS to the internet: Git providers, OAuth, AI providers. Private ranges stay excluded. */}}
{{- define "hephaestus.policy.externalEgress" -}}
- to:
    - ipBlock:
        cidr: {{ .Values.networkPolicy.externalEgress.cidr }}
        {{- with .Values.networkPolicy.externalEgress.except }}
        except:
          {{- toYaml . | nindent 10 }}
        {{- end }}
  ports:
    - port: 443
      protocol: TCP
{{- end -}}

{{/* The scraper's way in, on the named port of the metrics: management for the roles, metrics for the exporter. */}}
{{- define "hephaestus.policy.metricsIngress" -}}
{{- $root := .root -}}
{{- if and $root.Values.networkPolicy.metrics.namespace (not $root.Values.networkPolicy.metrics.podLabels) -}}
{{- fail "networkPolicy.metrics.podLabels needs at least one label: a namespace alone would admit every pod in it." -}}
{{- end -}}
{{- if $root.Values.networkPolicy.metrics.namespace }}
- from:
    {{- include "hephaestus.peer" $root.Values.networkPolicy.metrics | nindent 4 }}
  ports:
    - port: {{ .port }}
      protocol: TCP
{{- end }}
{{- if $root.Values.observability.stack.enabled }}
- from:
    {{- include "hephaestus.componentPeer" (dict "root" $root "component" "victoria-metrics") | nindent 4 }}
  ports:
    - port: {{ .port }}
      protocol: TCP
{{- end -}}
{{- end -}}

{{/* The journal can share the backup bucket. It always has a separate credential. */}}
{{- define "hephaestus.privacyJournal.storage" -}}
{{- $journal := .Values.privacyJournal -}}
{{- $storage := dict "bucket" $journal.bucket "endpoint" $journal.endpoint "region" $journal.region
    "port" $journal.port "uriStyle" $journal.uriStyle "cidr" $journal.cidr "privateCa" $journal.privateCa -}}
{{- if and $journal.bucket (eq (include "hephaestus.backupReadOnly" .) "true") -}}
{{- fail "postgresql.backup.readOnly keeps the privacy journal of a restore drill in its database: clear privacyJournal.bucket, which can be the journal of the installation that you restored (docs/admin/backup-restore.mdx § Isolated restore drill)" -}}
{{- end -}}
{{- if and (not $journal.bucket) (eq (include "hephaestus.backupWrites" .) "true") -}}
  {{- $backup := .Values.postgresql.backup.s3 -}}
  {{- $privateCa := $journal.privateCa -}}
  {{- if and (not $privateCa) $backup.privateCa -}}
    {{- $privateCa = include "hephaestus.postgresqlTlsSecret" . -}}
  {{- end -}}
  {{- $storage = dict "bucket" $backup.bucket "endpoint" $backup.endpoint "region" $backup.region
      "port" $backup.port "uriStyle" $backup.uriStyle "cidr" $backup.cidr "privateCa" $privateCa -}}
{{- end -}}
{{- toJson $storage -}}
{{- end -}}

{{/*
The data directory of the bundled cluster's major, where the image keeps it (docker/postgres/postgres-major.sh).
The image selects the major from the volume at each start. pgBackRest needs the directory before that, so backups
need postgresql.majorVersion.
*/}}
{{- define "hephaestus.postgresqlDataDirectory" -}}
{{- $major := .Values.postgresql.majorVersion -}}
{{- if not $major -}}
{{- fail "postgresql.backup.enabled needs postgresql.majorVersion, the PostgreSQL major of the bundled cluster: pgBackRest reads that major's data directory (docs/admin/upgrade.mdx § Upgrade the bundled PostgreSQL to 19)" -}}
{{- end -}}
{{- printf "/var/lib/postgresql/%d/docker" (int $major) -}}
{{- end -}}

{{/* The pgBackRest repository, as deploy/postgresql/pgbackrest.conf has it, on the configured bucket. */}}
{{- define "hephaestus.backup.repository" -}}
{{- $s3 := .Values.postgresql.backup.s3 -}}
repo1-type=s3
repo1-path=/hephaestus
repo1-s3-bucket={{ $s3.bucket }}
repo1-s3-endpoint={{ $s3.endpoint }}
repo1-s3-region={{ $s3.region }}
repo1-s3-uri-style={{ $s3.uriStyle }}
repo1-storage-port={{ $s3.port | int }}
{{- if $s3.privateCa }}
repo1-storage-ca-file=/etc/hephaestus/s3-ca/s3-ca.crt
{{- end }}
repo1-cipher-type=aes-256-cbc
repo1-retention-full={{ .Values.postgresql.backup.retentionFull | int }}
log-level-console=info
log-level-file=off
lock-path=/tmp/pgbackrest
{{- end -}}

{{/* The repository's credentials, from the release Secret. */}}
{{- define "hephaestus.backup.env" -}}
{{ include "hephaestus.secretEnv" (dict "root" . "env" "PGBACKREST_REPO1_S3_KEY" "key" "BACKUP_S3_KEY") }}
{{ include "hephaestus.secretEnv" (dict "root" . "env" "PGBACKREST_REPO1_S3_KEY_SECRET" "key" "BACKUP_S3_KEY_SECRET") }}
{{ include "hephaestus.secretEnv" (dict "root" . "env" "PGBACKREST_REPO1_CIPHER_PASS" "key" "BACKUP_CIPHER_PASS") }}
{{- end -}}

{{/* The repository, from PostgreSQL's Pod and the backup Jobs. */}}
{{- define "hephaestus.policy.backupEgress" -}}
{{- $s3 := .Values.postgresql.backup.s3 -}}
{{- if $s3.cidr -}}
- to:
    - ipBlock:
        cidr: {{ $s3.cidr }}
  ports:
    - port: {{ $s3.port }}
      protocol: TCP
{{- else -}}
- to:
    - ipBlock:
        cidr: {{ .Values.networkPolicy.externalEgress.cidr }}
        {{- with .Values.networkPolicy.externalEgress.except }}
        except:
          {{- toYaml . | nindent 10 }}
        {{- end }}
  ports:
    - port: {{ $s3.port }}
      protocol: TCP
{{- end }}
{{- end -}}

{{/* The CA of a private S3 endpoint, for each Pod that reaches the repository. */}}
{{- define "hephaestus.backup.caMount" -}}
{{- if .Values.postgresql.backup.s3.privateCa }}
- name: s3-ca
  mountPath: /etc/hephaestus/s3-ca
  readOnly: true
{{- end }}
{{- end -}}

{{- define "hephaestus.backup.caVolume" -}}
{{- if .Values.postgresql.backup.s3.privateCa }}
- name: s3-ca
  secret:
    secretName: {{ include "hephaestus.postgresqlTlsSecret" . }}
    items:
      - key: s3-ca.crt
        path: s3-ca.crt
    defaultMode: 292 # 0444
{{- end }}
{{- end -}}

{{/*
The Pod of one backup Job: the pgBackRest client of the release's PostgreSQL image, with postgresql.backup.resources
or the given resources. A backup waits for room. Services can preempt it.
*/}}
{{- define "hephaestus.backup.pod" -}}
{{- $root := .root -}}
metadata:
  labels:
    {{- include "hephaestus.labels" (dict "root" $root "component" "postgresql-backup") | nindent 4 }}
spec:
  restartPolicy: Never
  automountServiceAccountToken: false
  priorityClassName: {{ include "hephaestus.priorityClass" (dict "root" .root "tier" "backups") }}
  enableServiceLinks: false
  securityContext:
    {{- include "hephaestus.podSecurityContext" (dict "user" 999 "group" 999) | nindent 4 }}
  containers:
    - name: pgbackrest
      image: {{ include "hephaestus.image" (dict "root" $root "name" "postgres") | quote }}
      imagePullPolicy: IfNotPresent
      command: ["sh", "-c", {{ .command | quote }}]
      env:
        - name: PGBACKREST_CONFIG
          value: /etc/pgbackrest/client.conf
        {{- include "hephaestus.backup.env" $root | nindent 8 }}
        {{- if .reportsHorizon }}
        - name: PGHOST
          value: {{ include "hephaestus.databaseHost" $root | quote }}
        - name: PGPORT
          value: {{ include "hephaestus.databasePort" $root | quote }}
        - name: PGDATABASE
          value: {{ $root.Values.postgresql.database | quote }}
        - name: PGUSER
          value: hephaestus_backup_reporter
        - name: PGSSLMODE
          value: verify-full
        - name: PGSSLROOTCERT
          value: {{ printf "%s/ca.crt" (include "hephaestus.postgresqlCaDirectory" $root) | quote }}
        - name: PGCONNECT_TIMEOUT
          value: "5"
        {{- include "hephaestus.secretEnv" (dict "root" $root "env" "PGPASSWORD" "key" "DATABASE_BACKUP_REPORTER_PASSWORD") | nindent 8 }}
        {{- end }}
      resources:
        {{- toYaml (.resources | default $root.Values.postgresql.backup.resources) | nindent 8 }}
      securityContext:
        {{- include "hephaestus.containerSecurityContext" $root | nindent 8 }}
      volumeMounts:
        - name: config
          mountPath: /etc/pgbackrest/client.conf
          subPath: client.conf
          readOnly: true
        {{- if .reportsHorizon }}
        - name: config
          mountPath: /etc/pgbackrest/backup-publish-horizon.sh
          subPath: backup-publish-horizon.sh
          readOnly: true
        - name: config
          mountPath: /etc/pgbackrest/backup-oldest-point.pl
          subPath: backup-oldest-point.pl
          readOnly: true
        {{- include "hephaestus.postgresqlCaMount" $root | nindent 8 }}
        {{- end }}
        - name: tls
          mountPath: /etc/pgbackrest/tls
          readOnly: true
        - name: tmp
          mountPath: /tmp
        {{- include "hephaestus.backup.caMount" $root | nindent 8 }}
  volumes:
    {{- include "hephaestus.backup.caVolume" $root | nindent 4 }}
    {{- if .reportsHorizon }}
    {{- include "hephaestus.postgresqlCaVolume" $root | nindent 4 }}
    {{- end }}
    - name: config
      configMap:
        name: {{ include "hephaestus.name" (dict "root" $root "component" "postgresql-backup") }}
    # The backup client certificate. The key belongs to root and the fsGroup 999.
    - name: tls
      secret:
        secretName: {{ required "postgresql.backup.clientTlsSecret is required with backups" $root.Values.postgresql.backup.clientTlsSecret }}
        items:
          - key: ca.crt
            path: ca.crt
          - key: tls.crt
            path: backup.crt
          - key: tls.key
            path: backup.key
        defaultMode: 288 # 0440
    - name: tmp
      emptyDir:
        sizeLimit: 1Gi
{{- end -}}

{{/*
"true" while a restore runs: the database roles and PostgreSQL stop, and the restore Job owns the
PostgreSQL volume.
*/}}
{{- define "hephaestus.restoring" -}}
{{- and .Values.postgresql.bundled .Values.postgresql.backup.enabled .Values.postgresql.backup.restore.enabled -}}
{{- end -}}

{{/*
"true" when the release only reads the backup repository: an isolated restore drill on a clone. The clone has the
source's system identifier, and the repository path and stanza are fixed, so anything that it wrote would land in
the source's backups.
*/}}
{{- define "hephaestus.backupReadOnly" -}}
{{- $backup := .Values.postgresql.backup -}}
{{- and .Values.postgresql.bundled $backup.enabled (eq (toString $backup.readOnly) "true") -}}
{{- end -}}

{{/* "true" when the release writes to the backup repository: the WAL archive, the stanza and the scheduled backups. */}}
{{- define "hephaestus.backupWrites" -}}
{{- and .Values.postgresql.bundled .Values.postgresql.backup.enabled (ne (include "hephaestus.backupReadOnly" .) "true") -}}
{{- end -}}

{{/* A memory quantity in MiB. The chart's sizes are whole Mi or Gi, so any other unit is refused rather than guessed. */}}
{{- define "hephaestus.memoryMi" -}}
{{- $value := .value | toString -}}
{{- if regexMatch "^[1-9][0-9]*Gi$" $value -}}{{- mul (trimSuffix "Gi" $value | int) 1024 -}}
{{- else if regexMatch "^[1-9][0-9]*Mi$" $value -}}{{- trimSuffix "Mi" $value | int -}}
{{- else -}}{{- fail (printf "%s must be a whole number of Mi or Gi" .name) -}}
{{- end -}}
{{- end -}}

{{/*
The size limit of one snapshot in bytes. See server.gitCache.snapshotLimit.
*/}}
{{- define "hephaestus.gitSnapshotBytes" -}}
{{- mul (include "hephaestus.memoryMi" (dict "value" .Values.server.gitCache.snapshotLimit "name" "server.gitCache.snapshotLimit") | int64) 1048576 -}}
{{- end -}}

{{/* A repository snapshot in use is one that mirror eviction cannot remove. */}}
{{- define "hephaestus.gitCacheBytes" -}}
{{- $volume := mul (include "hephaestus.memoryMi" (dict "value" .Values.server.gitCache.sizeLimit "name" "server.gitCache.sizeLimit") | int64) 1048576 -}}
{{- $snapshot := include "hephaestus.gitSnapshotBytes" . | int64 -}}
{{- $budget := sub $volume $snapshot -}}
{{- if lt $budget 1073741824 -}}
{{- fail "server.gitCache.sizeLimit must leave at least 1Gi for Git mirrors beside server.gitCache.snapshotLimit" -}}
{{- end -}}
{{- $budget -}}
{{- end -}}

{{/* Convert a Kubernetes quantity to the requested unit. */}}
{{- define "hephaestus.quantityUnits" -}}
{{- $value := toString .value -}}
{{- $amount := regexFind "^[0-9]+([.][0-9]+)?" $value -}}
{{- $suffix := trimPrefix $amount $value -}}
{{- $scales := dict "" 1 "m" 0.001 "k" 1000 "M" 1000000 "G" 1000000000 "T" 1000000000000 "P" 1000000000000000 "E" 1000000000000000000 "Ki" 1024 "Mi" 1048576 "Gi" 1073741824 "Ti" 1099511627776 "Pi" 1125899906842624 "Ei" 1152921504606846976 -}}
{{- $units := divf (mulf $amount (get $scales $suffix)) .unit -}}
{{- if .roundDown -}}{{- $units | floor | int64 -}}{{- else -}}{{- $units | ceil | int64 -}}{{- end -}}
{{- end -}}

{{/* A database role's replica count: its own, or 0 while a restore runs. */}}
{{- define "hephaestus.replicas" -}}
{{- if eq (include "hephaestus.restoring" .root) "true" -}}0{{- else -}}{{ .replicas }}{{- end -}}
{{- end -}}

{{/* PostgreSQL's side of pgBackRest: its configuration, the database user, the repository's credentials. */}}
{{- define "hephaestus.backup.serverEnv" -}}
- name: PGBACKREST_CONFIG
  value: /etc/pgbackrest/server.conf
- name: PGBACKREST_PG1_USER
  valueFrom:
    secretKeyRef:
      name: {{ .Values.secret.name }}
      key: DATABASE_ADMIN_USERNAME
{{ include "hephaestus.backup.env" . }}
{{- end -}}

{{/* Native Spring properties override profile defaults for this role only. */}}
{{- define "hephaestus.env.databasePool" -}}
{{- if gt (int .minimumIdle) (int .maximumPoolSize) -}}
{{- fail "databasePool.minimumIdle must not exceed maximumPoolSize" -}}
{{- end -}}
- name: SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE
  value: {{ .maximumPoolSize | quote }}
- name: SPRING_DATASOURCE_HIKARI_MINIMUM_IDLE
  value: {{ .minimumIdle | quote }}
{{- end -}}

{{/* A rollout can retain every old server in its drain beside every replacement, beyond maxSurge. */}}
{{- define "hephaestus.serverRolloutInstances" -}}
{{- mul 2 (int .Values.server.replicas) -}}
{{- end -}}

{{/*
Keep room for four syncs, four HTTP requests and startup. The automatic size
reserves another 27 slots for capture and callbacks. An explicit profile size
preserves the connection limit of its previous PostgreSQL cluster.
*/}}
{{- define "hephaestus.databaseConnectionCapacity" -}}
{{- $inbox := int .Values.server.inboxClaimers -}}
{{- $required := add $inbox 8 4 1 -}}
{{- $servers := int (include "hephaestus.serverRolloutInstances" .) -}}
{{- $pool := add $required 27 -}}
{{- if ne (toString .Values.server.databasePool.maximumPoolSize) "auto" -}}
{{- $pool = int .Values.server.databasePool.maximumPoolSize -}}
{{- if lt $pool (int $required) -}}
{{- fail (printf "server.databasePool.maximumPoolSize=%d needs at least %d for %d inbox handlers and the server reserve" $pool (int $required) $inbox) -}}
{{- end -}}
{{- end -}}
{{- $pooled := mul $servers $pool -}}
{{- /* The conversation ledger and the evidence erasure each own one LISTEN connection.
Four more slots stay free: a lower max_connections stops the WAL replay of a backup from an older chart. */ -}}
{{- $listeners := mul 6 $servers -}}
{{- $migration := int .Values.migration.databasePool.maximumPoolSize -}}
{{- /* database-monitor.sql bounds the monitor role to two sessions across old and new exporters. */ -}}
{{- $exporter := 2 -}}
{{- $backup := 2 -}}
{{- /* Two overlapping PostgreSQL probes and one monitor/role setup session. Init waits precede their pool. */ -}}
{{- $maintenance := 3 -}}
{{- $reserved := 3 -}}
{{- $margin := 4 -}}
{{- $ordinary := add $pooled $listeners $migration $exporter $backup $maintenance -}}
{{- dict "servers" $servers "serverPool" $pool "serverPools" $pooled "listeners" $listeners
  "migration" $migration "exporter" $exporter "backup" $backup "maintenance" $maintenance
  "superuserReserved" $reserved "operatorMargin" $margin "ordinary" $ordinary
  "required" (add $ordinary $reserved $margin)
  "maximum" (max 120 (mul 20 (divf (add $ordinary $reserved $margin) 20 | ceil | int))) | toJson -}}
{{- end -}}

{{/* An explicit max_connections must preserve reserved slots and the operator margin after all clients. */}}
{{- define "hephaestus.databaseConnectionBudget" -}}
{{- if hasKey .Values.postgresql.parameters "max_connections" -}}
{{- $capacity := include "hephaestus.databaseConnectionCapacity" . | fromJson -}}
{{- if gt (int $capacity.required) (int .Values.postgresql.parameters.max_connections) -}}
{{- fail (printf "PostgreSQL max_connections needs at least %d: %d servers x pool %d=%d, LISTEN=%d, migration=%d, exporter=%d, backup=%d, probes/setup=%d, superuser reserved=%d, operator margin=%d"
  (int $capacity.required) (int $capacity.servers) (int $capacity.serverPool) (int $capacity.serverPools)
  (int $capacity.listeners) (int $capacity.migration) (int $capacity.exporter) (int $capacity.backup)
  (int $capacity.maintenance) (int $capacity.superuserReserved) (int $capacity.operatorMargin)) -}}
{{- end -}}
{{- end -}}
{{- end -}}

{{/* A PostgreSQL size parameter (kB, MB or GB, multiplier 1024) in MiB, rounded up. */}}
{{- define "hephaestus.postgresqlMi" -}}
{{- $value := required (printf "postgresql.parameters.%s is required: the chart sizes PostgreSQL's memory from it" .name) .value | toString -}}
{{- $amount := regexFind "^[0-9]+" $value | int64 -}}
{{- if hasSuffix "GB" $value -}}{{- mul $amount 1024 -}}
{{- else if hasSuffix "MB" $value -}}{{- $amount -}}
{{- else -}}{{- divf $amount 1024 | ceil | int64 -}}
{{- end -}}
{{- end -}}

{{/*
The bundled PostgreSQL's memory, as JSON in MiB: what it can use at once with every connection open, from its
parameters and max_connections. docs/admin/sizing.mdx § PostgreSQL memory documents the formula and the
measurement behind each constant, and a chart test holds the two together.
- Shared memory: PostgreSQL 18's shared_memory_size is shared_buffers, about 1/16 of it again for the buffer
  descriptors and WAL buffers, about 20 MiB of fixed tables, and 64 KiB for each connection slot.
- Each connection: the private memory that a server connection keeps, measured with jit=off, its page tables for
  shared memory (shared_buffers / 512 once it has touched all of it), and one sort or hash of
  work_mem x hash_mem_multiplier in flight. A parallel worker is a connection too.
- Maintenance: one maintenance_work_mem, such as the migration's CREATE INDEX, and every autovacuum worker's
  autovacuum_work_mem.
- Processes: the postmaster and the background processes, measured.
*/}}
{{- define "hephaestus.postgresqlMemory" -}}
{{- $parameters := .Values.postgresql.parameters -}}
{{- $connectionMi := 26 -}}
{{- $processesMi := 80 -}}
{{- $connections := int (include "hephaestus.databaseConnectionCapacity" . | fromJson).maximum -}}
{{- if hasKey $parameters "max_connections" -}}{{- $connections = int $parameters.max_connections -}}{{- end -}}
{{- $sharedBuffers := include "hephaestus.postgresqlMi" (dict "name" "shared_buffers" "value" $parameters.shared_buffers) | int64 -}}
{{- $workMem := include "hephaestus.postgresqlMi" (dict "name" "work_mem" "value" $parameters.work_mem) | int64 -}}
{{- $maintenance := include "hephaestus.postgresqlMi" (dict "name" "maintenance_work_mem" "value" $parameters.maintenance_work_mem) | int64 -}}
{{- $autovacuum := include "hephaestus.postgresqlMi" (dict "name" "autovacuum_work_mem" "value" $parameters.autovacuum_work_mem) | int64 -}}
{{- $workers := int (required "postgresql.parameters.autovacuum_max_workers is required: the chart sizes PostgreSQL's memory from it" $parameters.autovacuum_max_workers) -}}
{{- $hash := float64 (required "postgresql.parameters.hash_mem_multiplier is required: the chart sizes PostgreSQL's memory from it" $parameters.hash_mem_multiplier) -}}
{{- /* PostgreSQL's default max_parallel_workers, which the chart does not change, once any query may gather. */ -}}
{{- $parallel := 0 -}}
{{- if gt (int (default 0 $parameters.max_parallel_workers_per_gather)) 0 -}}{{- $parallel = 8 -}}{{- end -}}
{{- $shared := add $sharedBuffers (divf $sharedBuffers 16 | ceil | int64) 20 (divf $connections 16 | ceil | int64) -}}
{{- $perConnection := add $connectionMi (divf $sharedBuffers 512 | ceil | int64) (mulf $workMem $hash | ceil | int64) -}}
{{- $backends := mul (add $connections $parallel) $perConnection -}}
{{- $maintenanceTotal := add $maintenance (mul $workers $autovacuum) -}}
{{- $total := add $shared $backends $maintenanceTotal $processesMi -}}
{{- dict "connections" $connections "parallelWorkers" $parallel "sharedMi" $shared "perConnectionMi" $perConnection
  "connectionsMi" $backends "maintenanceMi" $maintenanceTotal "processesMi" $processesMi "requiredMi" $total
  "limitMi" $total | toJson -}}
{{- end -}}

{{/*
The bundled PostgreSQL's resources: memory `auto` takes the derived size, and the request follows the limit. An
explicit limit below the derived size fails, with its parts, and so does a request above the limit.
*/}}
{{- define "hephaestus.postgresqlResources" -}}
{{- $memory := include "hephaestus.postgresqlMemory" . | fromJson -}}
{{- $resources := deepCopy .Values.postgresql.resources -}}
{{- $limit := toString $resources.limits.memory -}}
{{- if eq $limit "auto" -}}
{{- $limit = printf "%dMi" (int64 $memory.limitMi) -}}
{{- else if lt (include "hephaestus.quantityUnits" (dict "value" $limit "unit" 1048576 "roundDown" true) | int64) (int64 $memory.requiredMi) -}}
{{- fail (printf "postgresql.resources.limits.memory (%s) needs at least %dMi: shared memory=%dMi, %d connections x %dMi=%dMi, maintenance=%dMi, processes=%dMi (docs/admin/sizing.mdx § PostgreSQL memory). Set it to auto, or lower max_connections, shared_buffers or work_mem."
  $limit (int64 $memory.requiredMi) (int64 $memory.sharedMi) (add (int $memory.connections) (int $memory.parallelWorkers)) (int64 $memory.perConnectionMi)
  (int64 $memory.connectionsMi) (int64 $memory.maintenanceMi) (int64 $memory.processesMi)) -}}
{{- end -}}
{{- $_ := set $resources.limits "memory" $limit -}}
{{- if eq (toString $resources.requests.memory) "auto" -}}
{{- $_ := set $resources.requests "memory" $limit -}}
{{- else if gt (include "hephaestus.quantityUnits" (dict "value" $resources.requests.memory "unit" 1) | int64) (include "hephaestus.quantityUnits" (dict "value" $limit "unit" 1) | int64) -}}
{{- fail (printf "postgresql.resources.requests.memory (%s) is above the memory limit (%s)" (toString $resources.requests.memory) $limit) -}}
{{- end -}}
{{- toYaml $resources -}}
{{- end -}}

{{/* The ConfigMap of files/database-*: the migration Job and the monitor Job run them from this directory. */}}
{{- define "hephaestus.databaseSetupDirectory" -}}/etc/hephaestus/database{{- end -}}

{{- define "hephaestus.databaseSetupMount" -}}
- name: database-setup
  mountPath: {{ include "hephaestus.databaseSetupDirectory" . }}
  readOnly: true
{{- end -}}

{{- define "hephaestus.databaseSetupVolume" -}}
- name: database-setup
  configMap:
    name: {{ include "hephaestus.name" (dict "root" . "component" "database-setup") }}
{{- end -}}

{{/*
"true" when the server reads the backup CronJobs of the bundled PostgreSQL, for the backup staleness alert. It then
needs the Kubernetes API, with only the Role of templates/postgresql-backup.yaml.
*/}}
{{- define "hephaestus.backupsRead" -}}
{{- include "hephaestus.backupWrites" . -}}
{{- end -}}

{{/*
Who backs up the database, for the server's database_backup_configured: SCHEDULED with the chart's backups, EXTERNAL
when the operator states another backup or runs the database outside the chart, NONE when nobody backs up the bundled
PostgreSQL.
*/}}
{{- define "hephaestus.backupCoverage" -}}
{{- if not .Values.postgresql.bundled -}}EXTERNAL
{{- else if eq (include "hephaestus.backupWrites" .) "true" -}}SCHEDULED
{{- else if .Values.postgresql.backup.externallyManaged -}}EXTERNAL
{{- else -}}NONE
{{- end -}}
{{- end -}}

{{/*
"true" when the server reaches the Kubernetes API: for the backup schedules, or, once the operator
states the API endpoint, for the revision of its rollout (docs/admin/instance-admin.mdx § Update checks).
*/}}
{{- define "hephaestus.kubernetesApiAccess" -}}
{{- or (eq (include "hephaestus.backupsRead" .) "true") (ne (toString .Values.networkPolicy.kubernetesApi.cidr) "") -}}
{{- end -}}

{{/*
The groups of files/hephaestus-alerts.yml that apply to this release, as a JSON list. The server reports the backup
age only when hephaestus.backupsRead gives it the backup CronJobs, so the group hephaestus-backups renders on the same
switch.
*/}}
{{- define "hephaestus.alertRuleGroups" -}}
{{- $groups := list -}}
{{- $backups := include "hephaestus.backupsRead" . -}}
{{- $exporter := .Values.postgresql.metrics.enabled -}}
{{- range (fromYaml (.Files.Get "files/hephaestus-alerts.yml")).groups -}}
{{- if and (or (ne .name "hephaestus-backups") (eq $backups "true")) (or (ne .name "hephaestus-postgresql-exporter") $exporter) -}}
{{- if eq .name "hephaestus-postgresql-exporter" -}}
{{- /* absent() keeps no labels of a series, so the release's own namespace scopes it: on a shared Prometheus,
another release's exporter cannot hide this one's, and the alert names the namespace. */ -}}
{{- range .rules -}}
{{- $_ := set . "expr" (replace "up{job=\"postgresql\"}" (printf "up{job=\"postgresql\",namespace=%q}" $.Release.Namespace) .expr) -}}
{{- end -}}
{{- end -}}
{{- $groups = append $groups . -}}
{{- end -}}
{{- end -}}
{{- toJson $groups -}}
{{- end -}}

{{/* The backup CronJobs of templates/postgresql-backup.yaml, as a list. */}}
{{- define "hephaestus.backupCronJobs" -}}
{{- $name := include "hephaestus.name" (dict "root" . "component" "postgresql-backup") -}}
{{- list (printf "%s-full" $name) (printf "%s-diff" $name) | toJson -}}
{{- end -}}

{{/*
Refuses to render the backups without the Kubernetes API endpoint that the network plugin sees: the
server reaches the API for both.
*/}}
{{- define "hephaestus.kubernetesApiCheck" -}}
{{- $api := .Values.networkPolicy.kubernetesApi }}
{{- $_ := required "networkPolicy.kubernetesApi.cidr is required for backups: state the API endpoint that the network plugin sees" $api.cidr }}
{{- if eq (int $api.port) 0 }}
{{- fail "networkPolicy.kubernetesApi.port is required for backups: state the API endpoint port that the network plugin sees" }}
{{- end }}
{{- end }}
