# ADR 0053: A workspace address is a presentation origin, and sign-in stays on the apex

**Status:** Superseded by [0155](0155-one-app-origin-and-a-workspace-host-serves-only-the-public-page.md)
**Date:** 2026-10-09
**Authors:** Felix T.J. Dietrich
**Builds on:** [ADR 0017](0017-replace-keycloak-with-spring-native-auth.md) (cookie session),
[ADR 0048](0048-installed-clients-sign-in-with-a-pkce-handoff.md) (sign-in handoff)
**Amended by:** [ADR 0091](0091-the-signed-helm-chart-is-the-only-supported-deployment-and-one-host-runs-it-on-k3s.md)

## Context

A workspace lives at `/w/<slug>` on the instance host.
Open-source projects want their own address, such as `artemis.hephaestus.build`.
They also want the [public activity page](0052-activity-sorts-by-contributions-and-can-be-public.md) at the root of that address.

Sign-in and the session are on the apex host.
The session is an ES256 JWT in `__Host-` cookies (ADR 0017).
A `__Host-` cookie has no `Domain` attribute, so the browser sends it only to the host that set it [1].
GitLab and Outline accept only exact redirect URIs.
OAuth security guidance requires exact redirect matching [2].
Before this decision, the OAuth redirect URI used `{baseUrl}`, which follows the `Host` header.

`<slug>.hephaestus.build` and `hephaestus.build` are different origins but the same site [3].
A site is the registrable domain, which the Public Suffix List defines [4].
Thus, a credentialed request from a workspace host to the apex sends the apex cookies.
The server must allow the origin with `Access-Control-Allow-Credentials: true` [5].

## Decision drivers

- One sign-in, one session, and unchanged `__Host-` cookies.
- One exact callback for each provider. The GitHub App's optional subdomain wildcard [6] stays off.
- Tenancy stays a server and SQL rule. A host name never grants access.
- Nobody can probe which workspaces exist.
- One instance switch turns the feature on and off.
- A self-hosted instance changes nothing until its operator turns the feature on.

## Considered options

1. **Paths only.** Rejected. A project gets no own address, and the public page cannot be at a root.
2. **A host for the public page only.** The workspace host shows only the public activity page, and members use `/w/<slug>`. It needs no credentialed CORS and no CSRF token endpoint. Rejected. A workspace then has two addresses, and a private workspace gets none.
3. **A domain cookie (`Domain=hephaestus.build`) for every subdomain.** Rejected. It drops the `__Host-` prefix. Every subdomain, also docs and previews, then receives the session cookie. Any subdomain can also set a cookie for all others.
4. **A sign-in broker for each host.** Each workspace host runs its own sign-in and session, for example through the ADR 0048 handoff. Rejected. It adds a session for each host and a sign-out that must reach every host. It also adds a CSRF state and a callback path for each host.
5. **A custom domain for each workspace, such as `contributors.example.org`.** Rejected for now. It is a different site, so the browser treats the apex cookies as third-party cookies. It also needs a certificate for each domain.
6. **The workspace host is a presentation origin. Sign-in and the API stay on the apex.** Chosen.

How the workspace hosts get TLS:

1. **A CDN proxy, such as Cloudflare, in front of the workspace hosts.** Rejected. The proxy is a new processor. It also serves the web app that calls the API. Thus, it must be trusted with that code.
2. **One certificate for each workspace host, through HTTP-01.** Rejected. Each certificate goes into the public Certificate Transparency logs [7], so the logs show which workspaces exist.
3. **One wildcard certificate through the DNS-01 challenge [8], with a DNS-only wildcard record.** Chosen.

## Decision

Option 6 for the address, and option 3 for TLS.

- When the instance switch is on, `<slug>.<base domain>` is the main workspace address.
  `/w/<slug>` sends a 308 redirect to it.
  The redirect does not depend on whether the slug exists.
  When the switch is off, `/w/<slug>` is the only address.
- A workspace host serves only the web app. It has no `/api`.
  The web app calls `https://<apex>/api` with credentials.
- Sign-in stays on the apex.
  The OAuth redirect URI is pinned to the apex, with one exact callback for each provider.
- CORS allows an HTTPS origin that is one label under the base domain, with an anchored match.
  The label must not be a reserved name.
  The check does not look up the slug, so a CORS response does not show which workspaces exist.
  The response allows credentials and sends `Vary: Origin`.
- A workspace host cannot read the apex CSRF cookie.
  Thus, an endpoint returns the raw CSRF token.
  The web app loads it once per page load, and sign-in and sign-out end in a new page load.
  After a CSRF refusal, the web app loads the token again and retries once.
- `ReturnToValidator` stays relative-only.
- A slug is a valid DNS label in ASCII: letters, digits and inner hyphens, with no `--`.
  Reserved names include `www`, `api`, `docs`, `admin`, `auth`, `login`, `mail`, `status`, `staging`, `preview`, `pr<digits>`, and the RFC 2142 mailbox names.
  A used slug is never given to another workspace.
  A rename redirects through the slug history.
- Each origin keeps its own browser state: the theme and the admin **View as user** session.
  The theme changed with the amendment of 2026-10-26 below.
  The Slack connect flow carries its return slug in the signed OAuth state.
- The base domain must not be on the Public Suffix List.
  If it is, the workspace host and the apex are different sites.
  The browser then does not send the session cookie.
- Only Hephaestus serves hosts under the base domain.
  Each other host under it must be a reserved name, because CORS trusts every other label.
- A DNS-only wildcard record sends every workspace host to the same origin as the apex.
  Traefik gets a `Let's Encrypt` wildcard certificate through the DNS-01 challenge.
  The DNS API token is a secret, scoped to the one zone.
  hephaestus.build uses Cloudflare only as its DNS provider, so Cloudflare carries no request.
  Self-hosters use the same path with their own DNS provider.
- The browser extension maps a pasted workspace host URL to the apex.

## Consequences

- A project gets its own address, and the public page is at its root.
- Sign-in, the session and the provider configuration do not change.
- The credentialed CORS allowlist and the raw CSRF token endpoint are a new attack surface.
  A wildcard DNS record sends every label to Hephaestus, so every allowed origin is a Hephaestus host.
  A host that another service runs must become a reserved name first.
- All workspace hosts are the same site as the apex.
  Thus, `SameSite` gives no protection between them, and the CSRF token stays necessary.
- No new processor receives request data. All hosts end TLS at the instance's own Traefik.
- The DNS API token can change the records of its zone.
  A leak of the token lets an attacker issue certificates for the zone or redirect it.
  Thus, the token stays scoped to the one zone and is stored as a secret.
- The certificate logs show only the wildcard, never a workspace slug.
- A reader answers no cookie choice on a workspace host, because the web app sets no optional cookie.
- The decision is reversible.
  Turn off the instance switch, and `/w/<slug>` is the address again.
  No schema or stored data depends on the host.
  If central sign-in stops working, the ADR 0048 handoff can give a workspace host its own session.
  That needs no new auth system.

## Confirmation

`WorkspaceSubdomainCorsTest` fails when CORS allows an origin that is not one unreserved label under the base domain, or reveals a workspace.
`WorkspaceSubdomainAuthIntegrationTest` fails when the path redirect or the raw CSRF token flow breaks on a workspace host.
`WorkspaceSubdomainPropertiesTest` and `WorkspaceSubdomainDatabaseTest` fail on a bad base domain or a reused slug.
`k3s-platform.test.ts` fails when the workspace wildcard certificate does not use DNS-01.

## Revisit trigger

- A browser stops sending same-site cookies on a credentialed cross-origin request.
- The base domain must go on the Public Suffix List.
- A workspace asks for a custom domain.
- A workspace host needs its own session, for example for a separate sign-in provider.

## Amendment of 2026-10-26: one theme across hosts

The decision kept the theme in each origin's own storage.
Thus, a person who switched from one workspace address to another, or to the docs site, saw the theme change.
Felix asked that the light or dark choice follow the person across these hosts.

[ADR 0155](0155-one-app-origin-and-a-workspace-host-serves-only-the-public-page.md#amendment-of-2026-12-02-the-theme-cookie-is-host-only) later made the cookie host-only. This text records the decision of that time.

The theme is now one preference on the registrable domain:

- The `hephaestus-theme` cookie holds `light`, `dark` or `system`. The default is `system`.
- The cookie is not `HttpOnly`, because a script reads it before the first paint. It has `SameSite=Lax`, `Path=/` and a lifetime of one year.
- The web app sets `Domain=` to the workspace base domain when workspace subdomains are on. Otherwise the cookie stays on its host.
- The docs site sets `Domain=hephaestus.build` only on `docs.hephaestus.build`.
- A reader accepts only the three known values.
  Every host under the base domain can set the cookie, so a sibling host can change only the theme.

The admin **View as user** session stays with each origin.
The auth cookies stay host-only, with the `__Host-` prefix.

A host-only cookie and a `Domain=` cookie can have the same name.
The browser then lists the older one first, and every reader takes the first valid value.
Thus, the web app expires its host-only twin when it writes the shared cookie.
One case stays: an apex with workspace subdomains off keeps its own cookie.
The docs site writes the shared cookie, and that apex keeps its own choice.

## Amendment of 2026-11-10: the API answers a non-member as it answers an unknown workspace

The address, the certificate, the redirect and CORS kept the driver "Nobody can probe which workspaces exist".
The API did not: `/api/workspaces/<slug>/…` answered 404 for an unknown slug and 403 for a signed-in account without membership.

A signed-in account that is not a member now gets the same 404 and the same problem body as for an unknown workspace.
GitHub does the same for a private repository ([GitHub REST troubleshooting](https://docs.github.com/en/rest/using-the-rest-api/troubleshooting-the-rest-api)).
It answers 404 "to avoid confirming the existence of private repositories".
GitLab answers 404 when the user is not authorized ([GitLab REST troubleshooting](https://docs.gitlab.com/api/rest/troubleshooting/)).

A signed-out request still gets 401, before the workspace is looked up, so it learns nothing either.
A member who lacks the role for an action still gets 403, because the member already knows the workspace.
Creating a workspace still says that a slug is taken, as GitHub does for an organization name.

## Sources

1. MDN, *Set-Cookie*, cookie prefixes and the `Domain` attribute: <https://developer.mozilla.org/en-US/docs/Web/HTTP/Reference/Headers/Set-Cookie>
2. RFC 9700, *Best Current Practice for OAuth 2.0 Security*, section 2.1: <https://www.rfc-editor.org/rfc/rfc9700#section-2.1>
3. MDN, *Site*: <https://developer.mozilla.org/en-US/docs/Glossary/Site>
4. Public Suffix List, *Learn more*: <https://publicsuffix.org/learn/>
5. MDN, *Access-Control-Allow-Credentials*: <https://developer.mozilla.org/en-US/docs/Web/HTTP/Reference/Headers/Access-Control-Allow-Credentials>
6. GitHub Docs, *About the user authorization callback URL*: <https://docs.github.com/en/apps/creating-github-apps/registering-a-github-app/about-the-user-authorization-callback-url>
7. MDN, *Certificate Transparency*: <https://developer.mozilla.org/en-US/docs/Web/Security/Defenses/Certificate_Transparency>
8. `Let's Encrypt`, *Challenge Types*: <https://letsencrypt.org/docs/challenge-types/>
