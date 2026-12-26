# ADR 0071: Every user-visible failure is observable, through one first-party pipeline

**Status:** Accepted
**Date:** 2026-10-31
**Authors:** Felix T.J. Dietrich
**Amended by:** [Amendment of 2026-12-06](#amendment-of-2026-12-06-a-quality-case-connects-a-report-to-a-fix) (accepted, Felix 12-05 call). [ADR 0197](0197-no-staff-route-returns-private-content-and-a-conversation-cannot-be-shared-with-an-admin.md) (no shared conversation).
**Relates to:** [ADR 0005](https://github.com/hephaestus-build/Hephaestus/blob/ba0c7a3512ac1186e672b2d13d1f5766b6876f4d/docs/decisions/0005-two-role-runtime-via-conditional-on-property.md) and [ADR 0008](https://github.com/hephaestus-build/Hephaestus/blob/ba0c7a3512ac1186e672b2d13d1f5766b6876f4d/docs/decisions/0008-webhook-runtime-role.md) (runtime roles), [ADR 0058](https://github.com/hephaestus-build/Hephaestus/blob/ba0c7a3512ac1186e672b2d13d1f5766b6876f4d/docs/decisions/0058-the-helm-chart-is-the-only-supported-deployment-from-1-0.md) (supported deployment).

## Context

The server writes ECS JSON logs with trace ids and exports Micrometer metrics.
It can also export OTLP traces.
The web app reports only page experience metrics (`POST /web-vitals`), and that is off by default.
A failure in the browser leaves no signal on the server.

Examples are a route that throws, a chunk that fails to load after a deploy, a request that never arrives, and a sign-out on reload.
An operator learns about such a failure only when a reader complains.
Then nothing joins the complaint to the server request that caused it.

Self-hosting is the Helm chart on Kubernetes only.
A small instance runs on one node with about 16 GiB of memory.
Each npm package that the web app ships adds to the supply chain.
Each kilobyte adds load time for each reader.

## Decision drivers

- A failure that a reader sees must be visible to the operator, with the stage that caused it.
- No content and no direct identifier leaves the browser.
- A self-hoster must not run, secure and upgrade a new service for this.
- The web app gets the fewest new packages and bytes.
- Signals go to the logs and metrics that the operator already collects, with no vendor format.

## Considered options

We measured the sizes on 2026-10-31 with esbuild 0.25 (ESM, minified, gzip -9, React external).

- **Sentry SDK with self-hosted Sentry.** `@sentry/browser` 11.10.0 with only the error integrations is 21.3 KB gzipped, with 7 packages.
  Self-hosted Sentry needs 4 cores, 16 GB of memory and 16 GB of swap ([requirements](https://develop.sentry.dev/self-hosted/)).
  It supports Docker Compose only.
  Rejected: it needs more than the whole node.
- **Sentry SDK with GlitchTip.** The SDK cost is the same.
  GlitchTip needs 256–512 MB and its own PostgreSQL, and it has a Helm chart ([install](https://glitchtip.com/documentation/install)).
  Rejected: each self-hoster gets a second database and upgrade path, and the SDK cost stays.
  Of the small options, it has the best issue UI.
- **Grafana Faro.** `@grafana/faro-web-sdk` 2.13 is 41.5 KB gzipped, also in an errors-only configuration.
  It has 12 packages, including a second copy of `web-vitals`.
  It needs Grafana Alloy's `faro.receiver` or an alpha Collector receiver.
  Rejected: the bytes and the new receiver.
- **OpenTelemetry browser SDK.** `sdk-trace-web` with `instrumentation-fetch` and the OTLP exporter is 23.7 KB gzipped for traces only, with 23 packages.
  OpenTelemetry calls browser instrumentation "experimental and mostly unspecified" ([JavaScript status](https://opentelemetry.io/docs/languages/js/)).
  Rejected for now. See the revisit trigger.
- **A first-party reporter (chosen).** It uses `web-vitals` for page experience, and our own code for browser faults.
  It sends with `fetch` and `keepalive` to the server role.
  The server writes each report as its own log event and metric.

## Decision

1. **The browser reports to the server, and the server writes each report as its own signals.**
   A browser fault becomes one structured log event and one counter with closed labels.
   The server stores no row.
   The report then goes to the logs and metrics that the operator already collects.
2. **One id joins a browser event to the server, when tracing is on.**
   With tracing on, the server returns its trace id as `X-Request-Id`.
   A browser fault that a request caused carries that id.
   The error view shows the id to the reader as a reference.
   With tracing off, the server returns no id, and the error view shows no reference. There is no second correlation mechanism.
   The browser sends no `traceparent`, so the server keeps its sampling decision ([OpenTelemetry samplers](https://opentelemetry.io/docs/specs/otel/trace/sdk/#parentbased)).
3. **Signals carry no content and no direct identifiers, and labels are closed sets.**
   A browser report has closed values only, with one exception: the trace id of a failed request.
   The server accepts only 32 lowercase hexadecimal characters for that id.
   It writes the id to the log record, never to a metric label.
   A report has no address, query string, error message, component stack, user agent, person id or workspace id.
   The server validates each other value against its closed set before it writes a log record.
4. **Source maps come from the build that is shipped, and are never served.**
   The web app build writes hidden source maps as a separate output of the same build.
   They are kept with the release, and contributors decode a stack offline.
   The image contains no map.
5. **Browser reporting is an operator's choice, off by default, with one switch for each purpose.**
   Whether a purpose needs consent depends on the jurisdiction and the configuration.
   CNIL exempts first-party audience measurement, including performance measurement and the detection of navigation problems, under conditions ([CNIL](https://www.cnil.fr/fr/cookies-solutions-pour-les-outils-de-mesure-daudience)).
   The German DSK makes no general statement for such measurement ([OH Digitale Dienste](https://www.datenschutzkonferenz-online.de/media/oh/OH_Digitale_Dienste.pdf), Rz. 87–89).
   Thus, an operator documents a legal basis for each purpose that they turn on.
6. **Observability is part of done.**
   A change ships its signal, its alert or service level objective, and its runbook row.
   It ships them as a component ships its stories.
   A gate checks each part that a machine can check.

When this ADR was accepted, main had only page experience metrics.
The browser fault reporter and the reference on error views came in later changes.

## Consequences

- The reporter is the web app's own code. If the entry script does not load, no report is sent.
  That failure shows only in the web server's access log and in the reader's complaint.
- The web app adds no runtime package for browser faults.
- An operator gets browser faults in the log store and the Prometheus that they already run.
- There is no issue UI with grouping, assignment or regression tracking. A log query and an alert replace it.
- We maintain the reporter: capture, deduplication and limits. Its scope stays the closed set of fault kinds.
- A readable stack needs the source maps of the release and a contributor's checkout. Operators read the closed fields.

## Confirmation

`BrowserFaultsControllerIntegrationTest` and `BrowserFaultRecorderTest` check the closed values, the trace id rule and the one log event and counter per fault.
`BrowserFaultsSwitchTest` and `WebVitalsSwitchTest` check that each purpose is off until the operator turns it on.
The *Server package* job of `cicd.yml` fails the build when a `.map` file appears in the web app's output.
`vp run test:alerts` (`scripts/check-alert-rules.ts`) fails when an alert has no runbook row or no rule test. Review catches the other parts of decision 6.

## Revisit when

- The OpenTelemetry browser SDK is stable and its errors and fetch instrumentation are near 10 KB gzipped.
- The Digital Omnibus changes the ePrivacy exemptions for security or for the controller's own measurement.
- Operators need an issue UI that a log query cannot replace.

## Update — 2026-11-11: no source maps

Decision 4 does not hold for 1.0. The release ships no source maps, hidden or served.
The webapp build emits none, and the *Server package* job fails the build if a `.map` file appears (ADR 0100).
[Release management](../contributor/release-management.mdx) § Browser source maps states this.

A browser fault carries the build commit as `browser.release`.
To decode its frames, a contributor rebuilds that tagged commit with source maps turned on.
Nothing checks that this rebuild matches the shipped scripts byte for byte.

We chose this because CI builds the image once, and the release promotes that one artifact.
Maps kept with the release need a second build output, a signed handoff from CI to the release, and their own contract tests.

`docs/admin/production-operations-runbook.mdx:711` still tells operators to decode frames with the release's source maps.
Follow-up ADR-4 in the 1.0 ledger corrects that line (PR #4105).

## Amendment of 2026-12-06: a quality case connects a report to a fix

**Status of this amendment:** Accepted (Felix, 12-05 call): quality work inside existing access.

This amendment extends decision 6 to reports and failures across clients and services.
It keeps the existing rules for telemetry. Use the existing process for product reports and issue review.

1. Record the stage and outcome for failures in sign-in, a host operation, a Practice Review, consideration or delivery.
   Record a policy decision to stay silent separately from a failure.
2. A product report or a flag on feedback can open a quality case.
   Give the case an owner and link the facts that the owner can read.
   Apply the existing access rules to each link.
3. Review reported cases and a representative sample of feedback that nobody flagged.
   A reaction records usefulness. Keep the case outcome separate from that response.
4. Use a synthetic example to reproduce the failure.
   A person cannot share a conversation for a case ([ADR 0197](0197-no-staff-route-returns-private-content-and-a-conversation-cannot-be-shared-with-an-admin.md)).
   Search across the reviews and evidence that the case owner may already read. No new read of private content exists for quality work. A scoped case review by an operator (ADR 0181, proposed) is deferred.
   Follow the policy for reuse of its material.
   Record the fix and the check that detects a repeat failure.
5. For a new failure, decision 6 requires a signal, an alert or a service level objective, and a runbook row.
   The signal names the stage and a reason from a fixed set.
   Metric labels carry only permitted values.

**Planned check.** Use fixtures for a failure in sign-in, a host refusal, a copy that policy withheld and a provider write with no confirmation.
Each fixture identifies its owner and the next step. The withheld copy stays out of delivery failure counts.
