# ADR 0200: A workspace is a path on the instance host and has no host of its own

**Status:** Accepted
**Date:** 2026-12-24
**Authors:** Hephaestus maintainers

**Supersedes:** [ADR 0155](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0155-one-app-origin-and-a-workspace-host-serves-only-the-public-page.md)

**Builds on:** [ADR 0096](0096-1-0-is-one-stopped-cutover-from-1-0-0-rc-1-and-keeps-nothing-for-0-x.md) (1.0 keeps nothing for an earlier form), [ADR 0131](0131-a-person-has-one-conversation-in-each-workspace-and-its-answers-stream.md) (one page shows several workspaces)

**Relates to:** [ADR 0091](0091-the-signed-helm-chart-is-the-only-supported-deployment-and-one-host-runs-it-on-k3s.md) (the certificate), [ADR 0093](0093-members-see-activity-a-workspace-can-publish-its-public-work-and-private-practice-feedback-has-one-reader.md) (the public activity page), [ADR 0187](0187-a-person-signs-in-to-one-account-across-workspaces.md) (rule 10)

## Context

ADR 0155 moved the signed-in app to one origin.
It kept an optional host name for each workspace, so that a project has a public address of its own.
The host was to serve the signed-out public page.

That page never moved to the host.
Until now, a workspace host only redirects to `/w/<slug>` on the instance host.
The address that it leads to works without it.

The redirect has a price.
An operator needs a wildcard DNS record, a DNS-01 issuer with a DNS API credential, and a wildcard certificate.
The server has a filter that runs before Spring Security, and the chart has a second route.
The installer has two more options, and each of them has rules, tests and documentation.

## Decision drivers

- A workspace has one address.
- An operator needs one DNS record and one certificate.
- One origin holds the signed-in app, as ADR 0155 decided.
- 1.0 keeps no form that only an earlier release used (ADR 0096).

## Considered options

1. **Keep the redirect as an option.** Old links keep working without work for the operator.
   Every release then carries the filter, the route and the certificate path.
   They serve an address that repeats another one.
2. **Finish ADR 0155 and serve the public page on the host.** A project gets a public address of its own.
   A public workspace then has two addresses, and the wildcard certificate stays.
3. **Remove the workspace hosts (chosen).** A workspace is `/w/<slug>` for members and for the public.
   An operator who used the hosts can keep a redirect at the Gateway or at a proxy.

## Decision

1. **One origin.** The signed-in web app, the public pages and the API run on the instance host.
   A workspace switch is a route change, with no page load.
2. **One address.** A workspace is `/w/<slug>` on the instance host, also for its public activity page.
   No setting gives a workspace a host name.
   The chart renders one `HTTPRoute`, for `host`, and the server has no rule for another host.
3. **Rendered links use the path.** Provider comments, Slack messages and email link to `<instance>/w/<slug>/…`.
   A link that a model writes may point to the instance host.
   It may also point to a host of an active connection of the workspace (`LinkHosts`).
4. **The slug rules stay.** A slug has 3 to 51 lowercase ASCII letters, digits and single hyphens.
   It starts and ends with a letter or a digit.
   The reserved names stay reserved.
   A renamed workspace keeps its old slug, which redirects its signed-in members to the new one.
   A used slug never names another workspace.
5. **The theme cookie is host-only.** The web app writes `hephaestus-theme` without `Domain`, so only the instance host receives it.
   The docs site keeps its own choice in the browser's local storage.
6. **A non-member gets the answer of an unknown workspace.** A signed-in account that is not a member gets the same `404` and problem body as for an unknown workspace.
   A signed-out request gets `401` before the lookup, except for a read that is public.
   A member who lacks the role for an action gets `403`.
   Creating a workspace still says that a slug is taken.

## Consequences

- Good: a workspace has one address, and an instance needs no wildcard record, wildcard certificate or DNS credential.
- Good: no filter reads the host name of a request to answer it before Spring Security.
- Bad: a link to `<slug>.<host>` stops working on an instance that had the hosts on, until the operator adds a redirect.
- Bad: a project has no public address of its own.

## Confirmation

- `WebAppIntegrationTest` serves a workspace path on the instance host, and gives a host under it no cross-origin access.
- `scripts/kubernetes-chart-render-web.test.ts` checks that the chart renders one route, for the instance host only.
- `WorkspaceQueryServiceTest` checks the hosts that a link in model-written text may use.
- `WorkspaceSubdomainDatabaseTest` rejects a used slug for another workspace, also after a rename or a deletion.
- `use-workspace-switcher.test.tsx` checks that a workspace switch changes the route of the app.
- `WorkspaceSlugRenameIntegrationTest` redirects an old slug to the current one, and rejects a slug in another workspace's history.

## Revisit trigger

- A project asks for a domain of its own for its public page. That is a custom domain, not a host under the instance.
- A workspace needs its own data region or its own deployment. That is a separate instance.

## Sources

- Slack, [Formatting message text § Linking to channels](https://docs.slack.dev/messaging/formatting-message-text/): the web client has a workspace as a path on `app.slack.com`. It supports one origin and a path for each workspace.
- Linear, [Concepts § Workspace](https://linear.app/docs/conceptual-model): "Workspaces each have a unique URL in the style linear.app/example." One path is enough as the address of a workspace.

## Already priced and declined

- [ADR 0155](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0155-one-app-origin-and-a-workspace-host-serves-only-the-public-page.md#considered-options) option 1, the signed-in app on each host. Still declined: each workspace switch loads a new document.
- [ADR 0155](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0155-one-app-origin-and-a-workspace-host-serves-only-the-public-page.md#considered-options) option 2, no workspace hosts. This ADR now chooses it. The public page never used the host, so its reason to stay is gone.
- [ADR 0155](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0155-one-app-origin-and-a-workspace-host-serves-only-the-public-page.md#considered-options) option 3, a session for each host. Still declined: it adds a sign-in and a sign-out for each host.
- [ADR 0155](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0155-one-app-origin-and-a-workspace-host-serves-only-the-public-page.md#considered-options) option 4, a host that serves only the public page. Declined now, as option 2 above.
- [ADR 0155](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0155-one-app-origin-and-a-workspace-host-serves-only-the-public-page.md#already-priced-and-declined) lists the options of ADR 0053. They stay declined: a shared cookie, a sign-in broker, a custom domain and other certificate paths.
