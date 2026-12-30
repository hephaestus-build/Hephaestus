# Auth architecture

Authentication components and request flow. [The auth glossary](auth-glossary.md) defines the domain
and token claims; [ADR 0187](https://github.com/hephaestus-build/Hephaestus/blob/main/docs/decisions/0187-a-person-signs-in-to-one-account-across-workspaces.md) records the
architecture decision.

## Request flow

```mermaid
sequenceDiagram
    accTitle: Browser sign-in and authenticated requests
    accDescr: The server completes an OAuth exchange, resolves the account by provider and subject, records an issued token, and checks that token against PostgreSQL on subsequent requests.
    participant Browser
    participant Server as Hephaestus server
    participant Provider as GitHub or GitLab
    participant Database as PostgreSQL
    Browser->>Server: Begin sign-in with a configured provider
    Server-->>Browser: Seal login intent and OAuth state in cookies, then redirect
    Browser->>Provider: Authorize with state and PKCE
    Provider-->>Browser: Redirect with authorization code
    Browser->>Server: OAuth callback
    Server->>Provider: Exchange code and load provider identity
    Server->>Database: Resolve or provision account by provider and subject
    Server->>Database: Record issued JWT for revocation
    Server-->>Browser: Set access cookie and redirect to validated return path
    Browser->>Server: Authenticated request with cookie
    Server->>Server: Verify JWT signature and deadlines
    Server->>Database: Check token remains active
    Server-->>Browser: Response subject to authorization and CSRF policy
```

Each registration has its own callback path. Before the code exchange, Spring consumes the sealed authorization request.
The repository returns it only when the callback path exactly matches the path in the saved redirect URI.
This check applies to sign-in and linking ([RFC 9700 § 4.4.2.2](https://www.rfc-editor.org/rfc/rfc9700.html#section-4.4.2.2)).

Identity linking uses the same OAuth exchange. The sealed intent binds the link to the signed-in account.
An anonymous request cannot create a link. Slack and Outline support linking only.
For OpenID Connect sign-in, Hephaestus checks the ID token against the issuer's discovered keys.
The full issuer and subject identify the account ([ADR 0187, rule 4](decisions/0187-a-person-signs-in-to-one-account-across-workspaces.md#decision)).

Each [`identity`](./auth-glossary.md) row keys an account to one provider user by
`(provider_id, provider_user_key, provider_team_id)`. Roster sync creates an unclaimed account for each new
provider user, and sign-in claims it.
For GitHub and GitLab, every sign-in and link first passes the
[check of the provider account](./admin/instance-admin.mdx#check-of-the-provider-account), before it writes anything.
`AccountProvisioningService` owns the check. It first locks the identity's key until its transaction ends, so that no
roster sync or other sign-in can store or claim the identity in between. When a sign-in or a link stores the identity
itself, `linked_at` is the later of the server's time and the provider's date. Slack identity resolution and account erasure use
this key rather than comparing login names.

A SQL statement of another module reads `person_view`, a view that Accounts owns.
For a key, the view says what public pages show, whether AI may read the person's text, and whether anything new may be recorded.
It holds no name, email address or login, no status of an account and no kind of a restriction.
A key can have several rows, and one row that refuses is sufficient. A key without a row has no answer.
A link that the person removed can still have a row. A statement that needs the current link must ask for it.
An erasure at an Outline server without a team counts at every team. A statement that asks what may be recorded about an Outline identity must also ask for the key without a team.
A statement that needs the display name, status or a choice of an account reads `account_view`, which also belongs to Accounts.
It has one row for each account, with the status, whether the person refuses AI, and whether they let Hephaestus post feedback on their work. The display name is empty while the account is in erasure and after erasure. Each statement has its own rule about the status.
A statement that needs the type or the address of a provider reads `identity_provider_view`. The address is the stored one, not a normalized one.
A statement that needs the provider accounts that an account has linked now reads `standing_link_view`.
A link that the person removed is not in `standing_link_view`, so an erasure or an export must never read it. Accounts owns both views.
Workspaces publishes `member_view` for the member search and activity pages.
The member search includes people who joined and left. It omits contributors who never joined.
Activity also needs the visibility choice for those contributors.
A current membership in any workspace counts when a person has not answered the public activity question.
The view grants no access. Each workspace checks access before it lists people.

An active link to a claimed account prevents another account from linking the same identity.
After a disconnect, a person can link that identity to another account with fresh provider proof.
The new link replaces the disabled row in one transaction. A person data request then finds one owner
for this key. Account records stay with each account. Provider records still use the provider identity.
The audit events stay with the original account and lose the reference to the old row.
Slack replies, edits and votes use the current account. A signed Slack deletion identifies the original
question or thread reply by workspace, team, DM channel and message timestamp. It redacts that message
even if the account now uses another DM or Slack omits the author. If Slack names an author, the
author must agree with any remaining account binding for that DM.

### Browser sign-in with a passkey

`POST /auth/passkey/options` starts a challenge without an account or a list of credentials.
The server binds the challenge to a random HttpOnly cookie and a separate sign-in purpose.
Tabs share the cookie for five minutes after the latest request for a challenge. Each challenge expires independently.
`POST /auth/passkey` consumes the challenge before Spring Security verifies the assertion.
The credential and user handle must identify the same active account. The authenticator must verify the user.
The account must still have a link to a provider that permits sign-in.

The server issues a new browser session and checks the return path as for provider sign-in.
It sets `auth_time`, so it counts as a recent sign-in. It does not set `passkey_time` or `passkey_credential`.
A passkey policy or personal protection can still require separate confirmation.

## Key properties

- **No HTTP sessions.** Revocation state lives in PostgreSQL. The browser holds one `__Host-HEPHAESTUS_AT`
  cookie carrying an ES256 JWT;
  [session deadlines](./admin/configuration-readiness.mdx#session-deadlines) define
  its lifetime. OAuth-flow state rides AES-GCM cookies, not a
  session — so login works across pods without sticky sessions.
- **Application-issued tokens.** After federating to the upstream IdP, Hephaestus issues its own JWT. Claim
  shape combines standard JWT/OIDC claims with Hephaestus claims, defined in
  [the auth glossary](./auth-glossary.md#jwt-claim-shape) and emitted by `HephaestusJwtIssuer`. The public signing keys are published at `/.well-known/jwks.json`; there is
  no full OIDC discovery document.
- **Two kinds of session, one revocation store.** The web app holds a cookie session; installed
  clients hold a bearer [client session](#installed-clients). Both are rows in `issued_jwt`.
- **Database-backed revocation.** Every issued JWT has a `jti` row in `issued_jwt`. Logout /
  refresh / sign-out-everywhere / account-delete set `revoked_at`; `RevocationAwareJwtDecoder`
  re-checks `issued_jwt(jti)` on every request, so revocation takes effect on every pod within
  DB visibility lag. The cache is a *negative* cache (REVOKED verdicts only) that merely sheds
  replay load; no cross-pod cache invalidation is needed.
- **Provider account lookup is `(provider, subject)`, never email.** This is the structural defence
  against the nOAuth (Descope 2023) account-takeover class. `IdentityRepository` has no
  `findByEmail`.
- **Login providers are instance-scoped.**
  A sign-in option — GitHub, GitLab.com, or a self-hosted GitLab — is a row in the instance
  `login_provider` table (`accounts.auth.provider`), **one per SCM instance** (`UNIQUE(type, base_url)`),
  env-seeded on first boot and managed at runtime by an instance admin. The client secret is sealed
  by `SystemSecrets` (AES-256-GCM, bound to its row, ADR 0104). This is **authentication** only; a workspace's SCM
  data source is a separate per-workspace `Connection` + group token/PAT. ADR 0017 records why the
  two are separate.
- **Nobody reads as another account.** A person's conversation with the Mentor is private (ADR 0202). See
  [private content](./contributor/instance-admin.mdx#private-content).
- **GDPR.** `auth_event` is an append-only, monthly RANGE-partitioned (self-managed in-app by
  `pg_partman`, 12-month retention; see ADR 0018)
  audit log. Account deletion purges the account as soon as the deletion commits: the purge keeps an
  account tombstone, deletes the personal and authentication child rows explicitly, and
  pseudonymizes the git-provider mirror (Art. 17(3) — preserves activity-graph integrity on
  other users' work).

## Installed clients

An *installed client* — the Chrome extension, later a mobile app — cannot hold the web app's cookie,
so it signs in to a session of its own. [ADR 0048](decisions/0048-installed-clients-sign-in-with-a-pkce-handoff.md)
records the decision and the options it rejected; `accounts.auth.clientsession` implements it.

```mermaid
sequenceDiagram
    accTitle: Installed-client sign-in and refresh
    accDescr: The extension starts the normal login with a PKCE challenge, the server completes the provider sign-in, hands a one-minute single-use code to the registered redirect, and exchanges it for a client session whose refresh secret rotates on every use.
    participant Extension as Extension worker
    participant Chrome as Chrome sign-in window
    participant Server as Hephaestus server
    participant Provider as GitHub or GitLab
    participant Database as PostgreSQL
    Extension->>Chrome: launchWebAuthFlow(/auth/login?mode=client, client_id, redirect_uri, S256 challenge, state)
    Chrome->>Server: GET /auth/login
    Server->>Server: Check client id and exact redirect in InstalledClientRegistry
    Server-->>Chrome: Seal client intent in the login-intent cookie, redirect to provider
    Chrome->>Provider: Authorize
    Provider-->>Chrome: Redirect to the server's own OAuth callback
    Chrome->>Server: OAuth callback
    Server->>Database: Resolve account, store hashed handoff (60 s, single use)
    Server-->>Chrome: Redirect to https://<id>.chromiumapp.org/callback?code&state
    Chrome-->>Extension: Callback URL
    Extension->>Server: POST /auth/client/token {clientId, redirectUri, code, codeVerifier}
    Server->>Database: Consume handoff, then verify PKCE
    Server->>Database: Create client_session, record issued JWT with refresh hash
    Server-->>Extension: Access token, refresh secret, session deadline (no-store)
    Extension->>Server: POST /auth/client/refresh {refreshToken}
    Server->>Database: Lock account, then session, then rotate or revoke on reuse
    Server-->>Extension: New tokens, or 401
```

- **One door.** `GET /auth/login` with `mode=client` is the web login with extra, sealed parameters,
  so the provider callback and login providers are shared. An unknown client id or redirect ends on a
  server error page, never a redirect. `GET /auth/dev-login/client` exists only with dev login.
- **Exact redirects from one list.** `InstalledClientRegistry` reads
  `hephaestus.auth.browser-extension-ids`; each id yields one redirect,
  `https://<id>.chromiumapp.org/callback`, and one CORS origin, `chrome-extension://<id>`. An id is a
  routing restriction, not an attestation: ids and their public keys are public.
- **Handoff.** `client_sign_in_handoff` stores only the code's hash, expires after 60 seconds and is
  consumed atomically before the PKCE check, so a wrong verifier burns it. The exchange must present the
  same client id and redirect URI.
- **Session and lineage.** `client_session.id` is the JWT's `sid`. `issued_jwt` rows carry
  `session_id` and a unique `refresh_token_hash` for as long as the session exists, so any refresh
  secret, JTI or logout secret the session ever issued resolves the family.
- **Strict rotation.** Only the current refresh secret renews. Presenting an earlier one revokes the
  session (`REFRESH_REUSE`) and records an auth event; there is no grace window, except for an editor
  host (below). Copying a secret is detected only when a stale one is presented.
- **Lock order account → session → issued_jwt.** Every issuance takes `account FOR SHARE` and
  re-checks the account is active; refresh, logout and single-session revoke then lock the session.
  `SessionRevocation` takes `account FOR UPDATE` before ending client sessions and bulk-revoking issued
  JWTs, so an account-wide revocation cannot race a refresh into a surviving token.
- **Boundaries.** The client endpoints are exact `POST` matchers, CSRF-exempt only without the auth
  cookie, refuse requests that carry it, bound their bodies by pattern and answer `no-store`. The cookie
  `/auth/refresh` refuses `sid` tokens; `/auth/logout` with a `sid` bearer ends the client session.
- **Visible and revocable.** The session list shows a client session once, as its client kind, with its
  `session_id`. A sign-out by that id ends the session and every token of its family. Cleanup removes expired handoffs and
  sessions past their deadline or revoked for a day, with their token rows.

### Editor hosts

An editor host, such as the Figma plugin, has no redirect and no browser of its own. It pairs
([ADR 0175](decisions/0175-an-editor-host-pairs-in-one-click-the-member-approves-the-request-by-its-id-and-picks-the-code-the-host-shows.md)):
the host creates a pairing request, the member approves it in the web app by picking the code the host
shows, and the host redeems it with its PKCE verifier for a client session of kind `FIGMA_PLUGIN`.

- **Own audience and scopes.** The token has the web audience with the suffix `-host`, a `scope` claim
  fixed by the kind (`InstalledClientKind`, `HostScope`) and no roles. Only the host chain
  (`/api/host/` and `/api/workspaces/{workspaceSlug}/host/`) decodes it, and that chain accepts no other
  kind. Each host route that requires a token checks one scope. Both the token and the current client
  kind must grant it. The REST decoder refuses a host token by its `scope` claim.
- **No admin rights.** The host principal is an `AccountPrincipal`: it names the account for membership
  checks. It is not the app session's JWT, so it never counts as an instance admin.
- **Workspace in the path.** `/api/workspaces/{workspaceSlug}/host/…` serves the board reviews of a team workspace,
  with `practices`, `previews`, `submissions`, `reviews`, `boards/{boardKey}/reviews` and
  `boards/{boardKey}/reviews/{reviewId}`. Each call checks the session, the account, that the workspace is active,
  and the current membership (`HostSessionAuthenticator`). A failed check or an old slug answers 404, an ended
  session 401. `GET /api/host/workspaces` lists the account's workspaces. Each current member who gives the key of a
  board reads its reviews, also the reviews that another member asked for.
- **Delete of captured work.** `DELETE /api/host/captures/{sourceKey}` names no workspace, so it also works after the
  member left. It checks the session and the account, and needs the submission scope. It answers 204 for the caller's
  copies, for an unknown key and for a key with only other members' copies.
- **Grace of 60 seconds.** The secret that the last refresh replaced answers `200` with an access token
  only: no new refresh secret, no rotation. That token's `issued_jwt` row has no refresh hash, and the
  next rotation revokes it. `auth.client_session.rotation_grace` counts each such answer. After the grace,
  and for any older secret, reuse ends the session. The other kinds have no grace.
- **Lifetime.** The idle deadline `session_expires_at` moves to 30 days after each refresh and never
  passes 90 days after `auth_time`.
- **Redemption lock order.** Account share lock (without waiting), then the pairing row, then the new
  session; the pairing is deleted in the same transaction.

## MCP clients

An *MCP client*, such as Claude Code, is a third-party program that calls the workspace MCP endpoint for a
workspace admin. [ADR 0110](decisions/0110-a-workspace-admins-mcp-client-configures-practices-through-the-workspace-mcp-endpoint.md)
records the decision; `accounts.auth.mcp` implements the authorization server, and `accounts.mcp` the endpoint.

- **One revocation store.** An approved client gets a `client_session` of the kind `MCP_CLIENT`. Its code is a
  `client_sign_in_handoff` row, and its tokens are `issued_jwt` rows, so every revocation path above ends it.
- **The grant binds the workspace.** The workspace-owned `mcp_client_grant` row holds the workspace, the literal
  resource URI, the scopes and an explicit status. Every MCP request checks that its session holds an active
  grant for the endpoint and for the workspace that the slug names now.
- **Clients register by metadata document.** The `client_id` is the HTTPS URL of a client ID metadata document,
  fetched through the connect-time SSRF guard for every authorization request. Redirects match it exactly,
  except that a listed loopback redirect matches with any port.
- **Consent in the web app.** The authorization endpoint only redirects. The web app's `/mcp/authorize` page signs
  the account in and shows the request; approval and refusal are cookie requests with the CSRF token. Approval
  holds the account's issuance lock and re-checks the approving token, so it cannot outlive "sign out everywhere".
- **A passkey confirms consent where the policy asks for one.** In a workspace where the admin passkey policy
  requires a passkey of the account, the consent page runs the passkey step-up first. The browser token then
  carries `passkey_time` and `passkey_credential`, and the approval requires that proof within the step-up window.
  The grant records the time and the credential id, and each call under it satisfies the workspace admin
  requirement while it lives.
- **A grant lapses only when unused.** Every MCP client session lasts 90 days, and each refresh moves that
  deadline, so a grant lives until it is revoked, its refresh secret is reused, or it goes unused for 90 days. It
  does not end with the web session that approved it. A grant's proof never satisfies the
  instance-admin requirement or a pending passkey recovery.
- **Token shape.** An MCP token's `aud` is the workspace endpoint alone, it carries `scope` and no `roles`, and the
  MCP chain decodes it with the revocation-aware decoder and the MCP audience rule. The REST API refuses it, and
  the MCP endpoint refuses web-app tokens and the session cookie.

## Browser session coordination

Renewal and logout use the browser's
[Web Locks API](https://developer.mozilla.org/en-US/docs/Web/API/Web_Locks_API) to serialize requests
and responses that replace the shared session cookie. Generated SDK operations own HTTP requests;
TanStack Query mutation options retain their lifecycle and error handling. A tab waits at most five
seconds for the lock, so a closed or stalled tab cannot block another tab's renewal. If the wait
expires, or the browser has no Web Locks (outside a secure context), the request runs without a lock.
The rotation contract below makes two renewals at once safe, so the lock only reduces duplicate
requests. It also defines when responses from different origins, which cannot share a browser lock,
can share a successor.
A renewal that the server refuses can be late: another tab or workspace address renewed first. The
client signs the reader out only when a fresh identity read (`GET /user`) is refused as well.

The tabs share the session cookie. Each tab keeps its own query and mutation caches.
`useSessionKeepAlive` binds the tab to its first signed-in account and checks the identity after renewal.
The shared identity query compares the returned account ID before it publishes a result.
For the same account the tab keeps its data and unsaved edits.
For a different account the tab unmounts the app, clears both caches and reloads the page.
Unmounting discards local drafts and removes their navigation guards before the reload.
If the server refuses the identity after renewal, the tab performs the same cleanup and opens sign-in.
An outage alone does not end the session.

### Rotation contract

A renewal (`POST /auth/refresh`) issues a successor token. It does not revoke the presented token.
The successor row records the presented token in `issued_jwt.predecessor_jti`. The issuer records
`issued_at` and the JWT `iat` from the same injected clock read.
A reload or a navigation can cut the renewal response before the browser stores the new cookie.
The browser then still holds a valid token, so the session continues.
[Auth.js issue 8897](https://github.com/nextauthjs/next-auth/issues/8897) shows this cookie-response hazard.

- **The predecessor ends first at its own expiry or at the successor's first use.**
  `AccessTokenAdmission` admits the successor. In the same transaction, it revokes the predecessor
  with reason `ROTATE` and sets `issued_jwt.used_at`. The predecessor link stays in place so a
  logout that was admitted before first use can still revoke the chain.
  Refresh and first use lock the account, then the predecessor, then the successor.
  Concurrent refreshes therefore leave one unused successor.
- **The predecessor returns within 30 seconds of its first renewal.** The renewal
  re-signs that same successor. Its JTI, expiry, and `issued_jwt` row stay the same. `auth_event` records
  `TOKEN_REFRESH` with the details `{"reason":"SUCCESSOR_REISSUED"}`. The earliest `issued_at` of all
  its successors anchors the window, including revoked successors. Reissue is idempotent within this
  first window: concurrent refreshes from any origin set equivalent cookies, in any response order.
- **The first renewal window has closed, or the unused successor has expired.** The renewal revokes it with
  reason `SUPERSEDED`, issues a new successor, and records `TOKEN_REFRESH` with the details
  `{"reason":"SUCCESSOR_UNUSED_REPLACED"}`. A later renewal thus removes a successor that another
  holder pre-fetched. Replacement does not restart the window: every later renewal replaces the
  current unused successor. The first window covers concurrent responses and does not extend either
  token's expiry. A partial unique index permits one unrevoked successor per account and predecessor.
- **The predecessor returns after its successor was used.** The server answers 401.
  A renewal attempt records `JWT_REVOKED` `FAILURE` with the reason `browser_token_reuse` and logs
  a warning without the token. Other requests record `rotated_token_presented`, without a reuse warning.
- **A superseded successor returns.** A renewal attempt records `JWT_REVOKED` `FAILURE` with the
  reason `browser_token_reuse` and logs a warning. Other requests record `superseded_token_presented`,
  without a reuse warning. These refusal reasons use separate audit keys.
- **Any other revoked browser token** records `revoked_token_presented`, with the revocation reason
  in the details. The revoked-verdict cache dedupes these events: each server instance records one
  event for each token and refusal reason for each cache entry (up to 15 minutes). Eviction or a restart permits a new
  event. Expired and unknown tokens add no event. Installed-client tokens record their reuse
  through their refresh secret, so the decoder records none for them. A late request and a later renewal
  replay use separate deduplication keys, so the first cannot hide the second.
- **Logout and passkey step-up** revoke the browser chain through
  `revokeBrowserSession`. The account write lock stops issuance and first use while revocation follows
  the retained predecessor links. This also ends successors that were used before logout took the lock. Step-up records `PASSKEY_STEP_UP`; an inactive account
  records `ACCOUNT_INACTIVE`. They do not raise a rotation-reuse warning.
- **Every token of one browser sign-in carries the same `issued_jwt.browser_session_id`.** A new
  sign-in takes its own JTI, and a successor takes its predecessor's id. A `BEFORE INSERT` trigger
  (`trg_issued_jwt_browser_session`) is its only writer, so no insert can leave it out. The id outlives the daily cleanup of the chain's first token, which ends the predecessor
  walk. Installed-client tokens leave it null and keep `session_id`.
- **The session list names each session by an id that does not change while its tokens rotate:**
  `session_id` for an installed client, and `browser_session_id` for a browser. It shows one browser once
  while its successor is unused. A single-session sign-out (`DELETE /user/sessions/{sessionId}`) takes that
  id. For a browser, one statement revokes every token of that account with that id, under the same account
  write lock, and the privacy journal records target `BROWSER_SESSION`. An id that is not one of the
  account's sessions is the uniform 404.
- **A renewal that loses the race to the successor's first use** neither issues nor clears a cookie.
  The browser already holds the successor.

A queued renewal reads the last completed renewal's identifier after it takes the lock. If another
renewal completed while this caller waited, it shares that result. An identity read never counts as a
renewal. A later caller can renew again without waiting for an arbitrary renewal window.
The server cannot distinguish two holders of a valid bearer cookie. The predecessor remains usable
only until its own expiry or its successor's first use; this does not add a grace period after either
boundary. Installed-client refresh-secret rotation keeps its separate reuse contract.

### Late refusals

A request that left with the predecessor can arrive after the successor's first use and get a 401.
The web app does not renew for such a late refusal:

1. Only a successful renewal starts the shared recovery cooldown of 10 seconds. All tabs of one
   origin share it through `localStorage`. Identity checks are throttled within each tab separately;
   they never suppress keep-alive renewal. A 401 during the recovery cooldown changes nothing.
2. After the cooldown, a 401 first reads `GET /user`. If the identity holds, the web app refetches
   its queries and does not renew.
3. Only a refused identity read leads to a renewal. A refused renewal leads to sign-in.

Only an authentication refusal triggers sign-in. Network and server failures preserve the page;
revocation-store failures deny access as server errors. Failed mutations are not automatically
replayed. Logout navigates away only after success or confirmation that the session is already
unauthenticated; otherwise the existing notification surface offers a retryable error.

[Spring Security's `csrf.spa()`](https://docs.spring.io/spring-security/reference/servlet/exploits/csrf.html#csrf-integration-javascript-spa)
handles SPA CSRF tokens. Cookie-authenticated mutations require CSRF protection, including requests
with an Authorization header; pure bearer requests are exempt. The final filter uses this policy
explicitly because Spring's resource-server exemption also matches cookie-resolved tokens.
Authenticating an existing JWT preserves the CSRF cookie rather than treating each request as a
new sign-in.

Public login-provider discovery ignores credentials so revoked cookies cannot block sign-in.
Locally invalid cookies are ignored without a clearing response that could erase a newer sign-in;
protected endpoints still reject the resulting unauthenticated request.

## Module boundaries

`accounts.auth` owns accounts, login-provider configuration, OAuth exchange, token issuance and
revocation. Spring Security owns the OAuth and resource-server protocols. The browser uses the
generated API client rather than a second authentication transport.

Login client registrations are built from the instance-scoped `login_provider` store. Integration
adapters must not reach into `accounts.auth.provider`: they resolve the associated provider record
through `GitProviderRegistry`, an auth SPI. A login provider grants authentication; it does not
supply a workspace's integration credentials.

Workspace, SCM integration and notification modules consume auth read interfaces and events;
auth does not depend on their implementations. HTTP-wide enforcement belongs to `platform.security`,
outside individual provider adapters.
