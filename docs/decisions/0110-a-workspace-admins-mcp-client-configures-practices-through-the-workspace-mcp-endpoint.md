# ADR 0110: A workspace admin's MCP client configures practices through the workspace MCP endpoint

**Status:** Accepted
**Date:** 2026-11-15
**Authors:** Hephaestus maintainers

**Amended by:** [ADR 0118](0118-a-workspace-keeps-its-practices-in-one-repository-and-a-trial-reviews-a-draft-practice-without-an-observation.md) (trial output, and practices that a repository writes; its [amendment of 2026-12-09](0118-a-workspace-keeps-its-practices-in-one-repository-and-a-trial-reviews-a-draft-practice-without-an-observation.md#amendment-of-2026-12-09-a-trial-runs-on-one-item-or-on-one-case): the full output of a case trial, and its [amendment of 2026-12-15](0118-a-workspace-keeps-its-practices-in-one-repository-and-a-trial-reviews-a-draft-practice-without-an-observation.md#amendment-of-2026-12-15-an-mcp-client-proposes-changes-to-review-criteria) on practice creation and proposed edits), [ADR 0196](0196-a-program-is-shared-and-hephaestus-writes-first-only-after-the-persons-yes.md) (plan scopes, and a guard that checks each tool's own scope), [ADR 0172](0172-an-admins-mcp-client-reads-how-hephaestus-performs-in-aggregate-and-explains-one-review-only-with-consent.md) (workspace aggregates, and a consented explanation of one review), [ADR 0199](0199-practices-are-edited-in-hephaestus-and-no-repository-edits-them.md) (no practice text comes from a repository, and its two tools are gone)

**Builds on:** [ADR 0048](0048-installed-clients-sign-in-with-a-pkce-handoff.md) (client sessions, and its revisit trigger: a third-party client), [ADR 0081](0081-one-server-role-and-sandboxes-that-reach-only-the-server.md) (one server role), [ADR 0084](0084-every-statement-on-workspace-data-binds-its-workspace.md) (tenancy), [ADR 0072](0072-few-dependencies-owned-slivers-kept-foundations.md) (dependencies), [ADR 0103](0103-the-public-api-grows-only-by-addition-and-every-client-tolerates-what-it-does-not-know.md) (contract growth)

## Context

Workspace admins configure practices in the web app: they add practices from the catalog, customize and reset them, set feedback modes, choose the repositories and people that Hephaestus reviews, pause feedback, and request reviews.
Admins now ask to do this work from an MCP client, for example Claude Code, that acts for them.
The [Model Context Protocol](https://modelcontextprotocol.io/specification/2026-07-28/basic/authorization) defines how such a client calls tools on a server over HTTP, and how the server authorizes it with OAuth 2.1.

In this ADR, an **MCP client** is the external program that calls the tools.
It is not an agent: the product vocabulary reserves that word for the sandboxed runtime (`AGENTS.md` § Product vocabulary).

Four constraints set the shape:

1. **The client is third-party.** ADR 0048 serves first-party installed clients through a PKCE handoff. Its revisit trigger names this case: a third-party client needs consent and registration.
2. **The client is a model with tools.** Whatever a tool returns enters the context of a language model. Text that a developer wrote, such as a pull request title or an Outline document title, can carry instructions to that model. Feedback, observations, source code and conversation content are about named people. None of it is needed to configure a workspace.
3. **Every rule that the HTTP API enforces must hold on the new path.** Role checks sit on controller methods (`@RequireAtLeastWorkspaceAdmin`), not on application services. The admin passkey policy hangs off the same annotation (`AdminPasskeyAuthorizationConfiguration`). Audit rows are written by the services, inside their transactions, with the actor taken from the security context (`ConfigAuditRecorder`). Tenancy is enforced in SQL (ADR 0084).
4. **Instance-admin elevation is break-glass.** `WorkspaceContextFilter` elevates any token whose `roles` claim holds `app_admin`, and `@workspaceSecure.isAdmin()` counts that elevation.

The HTTP surface that an admin uses today, all of it on `@WorkspaceScopedController` classes:

| Area                    | Controller                                                                                                       | Operations                                                                                                                                                                            | Role                        | Audit                                                                    |
| ----------------------- | ---------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | --------------------------- | ------------------------------------------------------------------------ |
| Workspace practices     | `PracticeCatalogController`, `PracticeFeedbackModeController`, `PracticeGroupPlacementController` (`/practices`) | list, get, create, update (`expectedVersionId`), delete (409 with review history), versions, feedback mode, group, reset (`catalog-customization`), script needs                      | admin                       | `CONFIG_AUDIT` `PRACTICE_DEFINITION`, `PRACTICE_USAGE`                   |
| Practice groups         | `PracticeGroupController` (`/practice-groups`)                                                                   | CRUD, feedback mode, reorder, reset                                                                                                                                                   | admin                       | `PRACTICE_GROUP`                                                         |
| Catalog adoption        | `CatalogAdoptionController` (`/practice-catalog/adoption`)                                                       | list, preview, adopt practice, adopt group                                                                                                                                            | admin                       | `PRACTICE_DEFINITION`                                                    |
| Catalog updates         | `PracticeReleaseController` (`/practices/releases`)                                                              | list, get, preview, accept, decline                                                                                                                                                   | admin                       | `PRACTICE_DEFINITION`                                                    |
| Review settings         | `ReviewSettingsController` (`/admin/review-settings`)                                                            | get, scope preview, update (`If-Match`): review scope, generated paths                                                                                                                | admin                       | `PRACTICE_REVIEW_SETTINGS`                                               |
| Practice settings       | `PracticeSettingsController` (`/practice-settings`)                                                              | get, update (`If-Match`): default feedback mode and its switch for the copy on the work (*[Update — 2026-12-25](#update--2026-12-25-the-default-feedback-mode-has-its-own-settings)*) | admin                       | `PRACTICE_REVIEW_SETTINGS`                                               |
| Mentoring settings      | `MentoringSettingsController` (`/mentoring-settings`)                                                            | get, update: shared and private conversations (*[Update — 2027-01-01](#update--2027-01-01-two-switches-for-conversations-replace-the-pause)*)                                         | read: member, update: admin | `MENTORING_SETTINGS`                                                     |
| Items                   | `ItemController` (`/practices/items`)                                                                            | list (the review scope editor reads repositories here)                                                                                                                                | admin                       | none                                                                     |
| Reviews                 | `ReviewRequestController`, `ReviewSummaryController`, `ReviewOverviewController`                                 | request (member), list, get, queue, cancel                                                                                                                                            | admin, request: member      | request and cancel: `@AuditExempt`, the review row records the requester |
| Members                 | `MembershipController` (`/members`)                                                                              | list, assign role, hide, remove                                                                                                                                                       | admin for writes            | `WORKSPACE_ROLE`                                                         |
| Catalog include/exclude | `CatalogAdminController` (`/admin/practice-catalog`)                                                             | status, override, reset                                                                                                                                                               | instance admin              | `CATALOG_PRACTICE`                                                       |

Observations, problems, marks, feedback, scan reports, traces and conversations have their own controllers. They carry evidence and feedback about developers.

## Decision drivers

- **One path for each fact.** A tool calls the application service that the HTTP handler calls. It adds no second way to change a practice.
- **Every action has its reverse** (`AGENTS.md` § Hit every surface).
- **A tool does what its name says, or it refuses and says why.** It never maps a request to a different effect.
- **Least data.** A tool returns what configuration needs and nothing about a developer's work.
- **No second revocation authority.** Signing out everywhere, suspension, deletion and a revoke end an MCP client's access in the same transaction as every other session (ADR 0048 driver 2).
- **A framework feature over a hand-rolled one, when it fits; a few owned lines over a package for a sliver** (ADR 0072).
- **Standard clients connect with no setup at the provider.** An admin adds one URL to the client.

## Considered options

### Protocol implementation

1\. **Spring AI MCP server Boot starter** (`spring-ai-starter-mcp-server-webmvc`). Spring AI 2.0 targets Spring Boot 4.0 and 4.1. The starter brings auto-configuration, annotation scanning (`@McpTool`) and Spring AI's model modules, which we do not use. It infers tool schemas from Java types, so the data contract would follow a refactor silently. Rejected.

2\. **MCP Java SDK with Spring AI's WebMVC transport** (`io.modelcontextprotocol.sdk:mcp-core` and `mcp-json-jackson3` 2.1.0, `org.springframework.ai:mcp-spring-webmvc` 2.0.2). The SDK is the protocol's reference implementation for Java. Its servlet transport for WebMVC moved to Spring AI in 2.0. It already validates `Origin` and `Host` (`DefaultServerTransportSecurityValidator`). New packages: these three and `com.networknt:json-schema-validator`; `reactor-core` and Jackson 3 are already on the classpath. Chosen.

3\. **Own JSON-RPC over HTTP.** The protocol changes with each revision (2025-06-18, 2025-11-25, 2026-07-28), so owned code would chase a moving specification. Rejected (ADR 0072 § When to own code instead).

4\. **`spring-ai-community/mcp-security`.** Community-driven, marked work in progress, "not officially endorsed yet by Spring AI or the MCP project". No RFC 9728 metadata, no client ID metadata documents. Rejected.

### Authorization server

5\. **Spring Security's authorization server with its own stores.** Since Spring Security 7 it is part of Spring Security. With its default stores it keeps a second client, authorization and consent store and a second token record beside `issued_jwt`. ADR 0048 option 1 rejected it for exactly that. Rejected.

6\. **Spring Security's authorization server behind Hephaestus's stores.** A spike against the `spring-security-oauth2-authorization-server` 7.1.1 sources found that the module supplies the endpoints' parameter handling but none of the parts that this case needs. It has no client ID metadata documents. It reads `resource` only in `OAuth2TokenExchangeAuthenticationConverter`, not for the authorization code grant. It neither emits nor advertises `iss` in the authorization response. `OAuth2AuthorizationCodeRequestAuthenticationValidator` lets the port vary only for IP loopback literals, not `localhost`. Those are owned code in either option. Its `OAuth2AuthorizationService` contract would also have to carry ADR 0048's strict refresh rotation: a finder that detects reuse must end the session as a side effect, and the access and refresh tokens are generated separately while `issued_jwt` stores them in one row. Rejected after the spike. Its pending consent needs no HTTP session, so statelessness was not the reason.

7\. **Standard OAuth endpoints over the ADR 0048 client session.** Hephaestus serves the authorization endpoint, the token endpoint and the server metadata itself. `ClientSessionService` keeps doing what it does for the extension: it consumes the code before the PKCE check, rotates strictly, ends the session on reuse, and keeps the lock order account → session → `issued_jwt`. The owned parts are the endpoints' request validation and error responses (RFC 6749 § 4.1.2.1, § 5.2), the metadata document resolver, and the consent flow. Chosen.

8\. **Personal access tokens.** Long-lived, copied by hand, not standard for MCP clients, rejected by ADR 0048 option 3. Rejected.

### Where the endpoint lives

9\. **One endpoint `/api/mcp`, with a workspace argument on each tool.** One token reaches every workspace of the account, and each tool resolves and checks the workspace by hand. Rejected.

10\. **One endpoint for each workspace, `/api/workspaces/{slug}/mcp`.** The resource indicator names the workspace endpoint, `WorkspaceContextFilter` resolves the slug and answers a non-member with 404, and each request checks that its grant belongs to the resolved workspace (decision 10). Chosen.

11\. **A separate role or container.** ADR 0081 keeps one server role. Rejected.

## Decision

### Endpoint and protocol

1\. **The workspace MCP endpoint is `POST /api/workspaces/{slug}/mcp` on the instance host.** It speaks MCP Streamable HTTP in stateless mode: each request stands alone, no MCP session exists, and any replica can answer. It serves the protocol revision that the SDK implements (2025-11-25 for SDK 2.x); authorization follows the 2026-07-28 text, which is HTTP-level and compatible. The server sends no request to the client. A workspace address (ADR 0053) does not serve it. A renamed slug gets no redirect on this path: the old path answers 404, and the client authorizes again for the new one. The endpoint accepts a browser request only from the instance's own origin, as the MCP transport requires against DNS rebinding. Thus, no MCP client's origin gets CORS. The endpoint's chain and the discovery chain for `/.well-known/oauth-*` send none. The authorization and token endpoints sit on the main chain, which answers CORS only for the operator's configured web-app origins and the registered browser extension; an MCP client is never in that registry. A browser page on another origin could read discovery with CORS and still never call a tool. The supported clients, such as Claude Code, are not browser pages and need no CORS.

2\. **The server is an explicit bean on the server role.** `McpStatelessSyncServer`, the WebMVC stateless transport with `DefaultServerTransportSecurityValidator` (allowed origin: the instance origin), no Spring AI auto-configuration and no annotation scanning. Tool handlers run on the request thread (`immediateExecution`), so the security context and the workspace context hold.

3\. **Each tool has a hand-written input and output JSON Schema.** The output schema is the data contract of § Data contract. Input records are validated with Bean Validation before the service call, as `@Valid` does over HTTP. A unit test fails when an output record and its schema disagree.

4\. **An instance property turns the endpoint on.** `hephaestus.mcp.enabled` is `false` by default. When it is false, the endpoint, the metadata documents and the authorization endpoints answer 404. The endpoint ships in whichever release contains it. It does not block 1.0, and 1.0 does not block it.

5\. **The tool set grows by addition** after its first release, with the rules of ADR 0103 applied to tool names, input fields and output fields.

### Authorization

6\. **Hephaestus is the authorization server, with standard endpoints over the client session of ADR 0048** (option 7).

- **Server metadata** at `/.well-known/oauth-authorization-server` (RFC 8414). The issuer is `hephaestus.auth.issuer`. It lists `response_types_supported: ["code"]`, `grant_types_supported: ["authorization_code", "refresh_token"]`, `code_challenge_methods_supported: ["S256"]`, `token_endpoint_auth_methods_supported: ["none"]`, `client_id_metadata_document_supported: true`, `authorization_response_iss_parameter_supported: true` and the two scopes. It has no registration endpoint: dynamic registration is deprecated in the specification.
- **Protected resource metadata** for each workspace endpoint (RFC 9728) at `/.well-known/oauth-protected-resource/api/workspaces/{slug}/mcp`, with the issuer and `scopes_supported: ["practices:read", "practices:write"]`. The 401 challenge names no scope, so a client asks for the scopes it needs from this list, and the consent page shows each one. Every 401 and every 403 carries `WWW-Authenticate: Bearer resource_metadata="…"`.
- **Clients register only by client ID metadata document.** A `client_id` is an HTTPS URL with a path and no userinfo, fragment or dot segment (CIMD § 3). The fetch runs through `SsrfGuardedResolverGroup`, which checks every resolved address at connect time and thus stops DNS rebinding, without `PrivateHostAllowlist`. It follows no redirect, reads at most 5 KB, and runs only for a signed-in account under the sign-in rate limit. The document is fetched for every authorization request and never cached, so every check runs on what the client publishes now. The document's `client_id` must equal the URL, and its `token_endpoint_auth_method` must be `none`. `client_name` is cut to 80 characters, and `logo_uri` is never rendered.
- **Redirects match the document.** A document lists only HTTPS redirects and loopback HTTP redirects (OAuth 2.1 § 2.3.1); any other scheme makes the whole document invalid. A redirect must equal one in the document, except that a listed loopback redirect (`http://127.0.0.1`, `http://[::1]` or `http://localhost`) matches with any port when scheme, host and path are equal (RFC 8252 § 7.3). A document that lists no loopback redirect gets no loopback match.
- **PKCE `S256` is required.** A wrong verifier burns the code. The authorization response carries `iss` (RFC 9207), errors included.
- **The `resource` parameter is required** on the authorization and token requests. It must be the workspace endpoint of this issuer that the grant names. The access token's `aud` is exactly that URI.
- **The authorization request is checked in a fixed order.** (1) The form of `client_id`. (2) Sign-in, which returns only through a relative path. (3) The metadata document and the redirect. Until step 3 passes, every failure ends on an error page and never redirects (RFC 9700 § 4.11). (4) `response_type`, the S256 challenge, `resource` (`invalid_target`) and `scope` (`invalid_scope`); these failures redirect with `error`, `state` and `iss`. A resource that names a workspace where the account has no membership gives the same `invalid_target` as an unknown one. `prompt=none` answers `consent_required`.
- **The token endpoint answers as RFC 6749 § 5.2 says,** with `Cache-Control: no-store`. Every code failure is the same `invalid_grant`, so it reveals nothing about which check failed. A `resource` other than the grant's is `invalid_target`; another grant type is `unsupported_grant_type`. A refresh presents the session's `client_id` (OAuth 2.1 § 4.3.1).

7\. **Consent is asked for every authorization.** The authorization endpoint stores a pending `mcp_client_grant` row (decision 8) bound to the signed-in account, single use, valid ten minutes. It sends the browser to the web app's consent page with the row's id. An account that is not signed in signs in first. The page shows the client's host (from the `client_id` URL) above the client's own name, the redirect host, a warning when the redirect is loopback only, the workspace, and the scopes in plain words: `practices:read` also lists members (provider login and role) and review status. The page says what the client can never read. Approval (`PUT …/approval`) and refusal (`DELETE`) are cookie-authenticated requests with the CSRF token. Approval grants access, so it requires a recent sign-in (`@RequiresRecentSignIn`) within the instance's recent sign-in window, 5 minutes by default. The recent sign-in gate owns that window for every action; MCP adds no setting of its own. A stale session confirms access on the page and returns to the same request. Refusal and a console disconnect only take access away, so they are exempt. An approval that the account cannot give answers 409, and the page shows why. The page sets `frame-ancestors 'none'`. Approval and refusal each record an `auth_event` with the client id, the workspace and the scopes.

8\. **Who can approve.** Only an account with a real ADMIN or OWNER membership of the workspace. Elevation does not count. *Replaced by [Update — 2026-11-17](#update--2026-11-17-a-passkey-confirms-consent-in-a-passkey-workspace):* ~~If the admin passkey policy would require a passkey for this account in this workspace, consent is refused and names that reason: an MCP client cannot hold a passkey proof, and the policy gains no exception.~~ Consent asks the policy's own predicate, extracted from `PasskeyAssurancePolicy`, and does not restate it. That predicate also refuses an account whose passkey recovery is pending. *Replaced by [Update — 2026-11-25](#update--2026-11-25-an-instance-admin-connects-a-client-to-a-workspace-that-they-administer):* ~~It also refuses an instance admin with a real membership when the instance requires passkeys for instance admins.~~ If the policy turns on later, each call that it refuses returns its reason.

9\. **The grant is a workspace-owned row, the code is a handoff, and the tokens belong to a client session.** The table `mcp_client_grant` carries a NOT NULL `workspace_id` from its first migration, the account, the client id and the client name as fetched, the redirect, the literal resource URI, the scopes, the client's `state`, the linked `client_session` (nullable, `sfk_`), and an explicit status: `PENDING` (awaiting consent), `APPROVED` (code issued), `ACTIVE` (code exchanged), `REFUSED`, `REVOKED`, `EXPIRED`. The code has one home, `client_sign_in_handoff`, as for the extension. Approval takes `lockForIssuance`, then re-checks that the approving cookie token is still active (as `AuthSessionService.refresh` does), and only then writes the handoff with the kind `MCP_CLIENT`, the URL `client_id`, the redirect, the challenge and the grant id. Account-wide revocation therefore burns an approved code before it is exchanged, and an approval that raced the revocation writes nothing. The exchange keeps `ClientSessionService`'s order (consume the code, then check), but resolves an `MCP_CLIENT` code's client and redirect from its grant instead of `InstalledClientRegistry`. It locks the grant's session, if any, and the grant before it consumes the code, as a console revoke does. A used code that comes back ends its grant and the session it issued (OAuth 2.1 § 4.1.2). Only the MCP token endpoint redeems an `MCP_CLIENT` code. The exchange refuses unless the grant is `APPROVED`, creates a `client_session` of the kind `MCP_CLIENT` ~~with the usual absolute deadline~~ (replaced by the update of 2026-11-17: it lapses after 90 days without a refresh), and links the grant. `client_session` stays an account-scoped table and gains only that kind. The lock order is account → session → grant → code, on every path. A revoke or a returning code that finds a session linked only after it took the grant lock does not lock that session, which would invert the order. It revokes the grant. Every MCP call and every refresh requires an active grant, so the session's tokens stop working at once, and its row ends at its deadline. A revoke from the workspace console locks the grant's session and then the grant, and ends that session; revoking an `APPROVED` grant burns its handoff. A revoked grant ends its session, and an ended session revokes its grant, in one transaction. Account-wide revocation also marks the account's grants `REVOKED`, so the console never lists a grant whose session is gone. A grant stores the literal resource URI, so a refresh after a slug rename fails and the client authorizes again. Grants keep their row for 12 months after they end, so the config history can still name the client. Purging the account deletes its grants and ends their sessions.

10\. **Every request to the endpoint checks its grant.** The MCP chain accepts only `Authorization: Bearer` and ignores the session cookie. The token's `aud` must be the endpoint of the request. Its `sid` must name a live `MCP_CLIENT` session whose `ACTIVE` grant has `workspace_id` equal to the resolved `WorkspaceContext`. The scopes come from the grant, never from the token alone. Revocation is the same indexed `issued_jwt` lookup as on every other route.

11\. **The session kind shapes the token.** For an `MCP_CLIENT` session, `HephaestusJwtIssuer` sets `aud` to the grant's resource alone, read from the grant under the session lock, and sets no `roles` claim, on the exchange and on every refresh. The MCP chain refuses a token that carries `roles`. Elevation therefore cannot happen on this path, and `@workspaceSecure.isAdmin()` means a real membership. The REST API refuses MCP tokens, because `RevocationAwareJwtDecoder` requires `hephaestus-spa` in `aud`.

12\. **Refresh is bound to the grant.** An `MCP_CLIENT` session refreshes only at the MCP token endpoint, and an extension session only at `/auth/client/refresh`. A refresh that names a `resource` or a scope beyond the grant fails (RFC 8707 § 2.2). Rotation stays strict, as in ADR 0048.

13\. **No token passes through.** A tool calls application services in the server. It never forwards the MCP token, and it never reads or uses a provider token, an LLM key or another secret.

14\. **Scopes.** `practices:read` admits the read tools. `practices:write` admits the write tools and implies `practices:read`. A call of a write tool under a grant without `practices:write` gets HTTP 403 with `error="insufficient_scope"`, `scope="practices:write"` and `resource_metadata` before the tool runs, so the client can ask the admin for the scope again (step-up).

15\. **Each tool declares the HTTP handler it stands for (`@McpToolFor`), and an ArchUnit test compares them.** Every tool requires at least the workspace admin role, because only an admin can connect a client and a grant outlives a demotion. A tool's handler may require at most that role, so the tool is never weaker than its handler. The test resolves the effective authorization as `AdminPasskeyAuthorizationConfiguration.scope` resolves it: on the method, then on the class. A tool never maps to an operation that needs `@RequiresRecentSignIn` or the instance-admin role. Roles are checked on every call, so a demotion, a removal or a suspension takes effect on the next call.

### Tools

Every tool runs under the workspace of its endpoint and maps to one existing service operation.
"Reverse" names the tool that undoes it.

**Read tools** (`practices:read`, workspace admin):

| Tool                                           | Maps to                                                                     | Returns                                                                                                                                                                                                                                                                                                                                                                                                                  |
| ---------------------------------------------- | --------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| `list_practices`                               | `PracticeCatalogController.list`                                            | each workspace practice: slug, name, kind, group slug, position, version number and id, reviewed by, feedback mode (override, effective, source), catalog state and locally edited fields, in pages of 40 (*[Update — 2026-11-30](#update--2026-11-30-a-list-tool-fits-a-clients-tool-output)*)                                                                                                                          |
| `get_practice`                                 | `PracticeCatalogController.get`                                             | one practice with its full definition and the `expectedVersionId` for an update. Also the test state and the workflow of that version (*[Update — 2026-12-27](#update--2026-12-27-a-client-publishes-and-uses-a-practice-version)*)                                                                                                                                                                                      |
| `list_practice_versions`                       | `PracticeCatalogController.history`                                         | the versions that a practice used, in pages of 20: id, number, name, time, if the check changed, state, test state, the caller's own trial id, the workflow kind, and the key and version of its package (*[Update — 2026-12-27](#update--2026-12-27-a-client-publishes-and-uses-a-practice-version)*)                                                                                                                   |
| `list_practice_groups`                         | `PracticeGroupController.list`                                              | slug, name, position, feedback mode                                                                                                                                                                                                                                                                                                                                                                                      |
| `list_catalog_practices`                       | `CatalogAdoptionController.list`                                            | slug, name, kind, ~~why it matters,~~ group, availability, reviewed by. `preview_catalog_practice` returns the text (*[Update — 2026-11-30](#update--2026-11-30-a-list-tool-fits-a-clients-tool-output)*)                                                                                                                                                                                                                |
| `preview_catalog_practice`                     | `CatalogAdoptionController.preview`                                         | the catalog definition that adoption would copy, and the `previewEtag` that adoption names                                                                                                                                                                                                                                                                                                                               |
| `preview_catalog_group`                        | `CatalogAdoptionController.previewGroup`                                    | each practice of the catalog group with its availability, the action for each, and the `previewEtag`                                                                                                                                                                                                                                                                                                                     |
| `preview_practice_reset`                       | `PracticeReleaseController.get`                                             | the catalog definition that a reset restores, the workflow package and file paths that change, and the `resetEtag` that the reset names                                                                                                                                                                                                                                                                                  |
| `export_practice`                              | `PracticeFileController.download`                                           | the practice's current version as the files of its folder ([practice files](/user/practice-files))                                                                                                                                                                                                                                                                                                                       |
| `check_practice_files`                         | `PracticeFileController.check`                                              | for a folder that the client sends, whether it is valid, its name, kind and group, and each problem's file, line, column, code and message. It saves nothing and calls no model                                                                                                                                                                                                                                          |
| `get_review_settings`                          | `ReviewSettingsController.get`                                              | review scope (modes, repository ids and branches, account ids), scope counts, `etag`                                                                                                                                                                                                                                                                                                                                     |
| `get_practice_settings`                        | `PracticeSettingsController.getPracticeSettings`                            | default feedback mode, the workspace's own value or null, whether the default lets a copy appear on the work, `etag` (*[Update — 2026-12-25](#update--2026-12-25-the-default-feedback-mode-has-its-own-settings)*)                                                                                                                                                                                                       |
| `get_mentoring_settings`                       | `MentoringSettingsController`                                               | shared and private conversations, and whether the organization has Mentoring off (*[Update — 2027-01-01](#update--2027-01-01-two-switches-for-conversations-replace-the-pause)*)                                                                                                                                                                                                                                         |
| `list_repositories`                            | `ItemController.list` for repository items                                  | repository item id, provider, `owner/name` built from the structured fields, removed at                                                                                                                                                                                                                                                                                                                                  |
| `list_members`                                 | `MembershipController.listMembers`                                          | account id, provider login, role, review selected, in pages of 50 (*[Update — 2026-11-30](#update--2026-11-30-a-list-tool-fits-a-clients-tool-output)*)                                                                                                                                                                                                                                                                  |
| `check_practice_setup` (with the review tools) | review settings, practice definitions and the model assignments for reviews | for each practice, its [setup gaps](../contributor/practice-feedback-language.mdx#practices): no model assigned for a slot and tier, reviewed by people or nobody, an empty review scope (these stop reviews); feedback mode Off, delivery paused (these stop feedback) (not built yet, see *[Update — 2026-12-09](#update--2026-12-09-a-client-lists-drafts-and-puts-one-in-use)*)                                      |
| `list_reviews`                                 | `ReviewSummaryController.list`                                              | review id, kind, origin, status, created and completed times, stop reason code, item reference, and ~~for each practice: slug, status, reason code~~ the count of practices for each status. It takes the handler's filters (*[Update — 2026-11-30](#update--2026-11-30-a-list-tool-fits-a-clients-tool-output)*)                                                                                                        |
| `get_review`                                   | `ReviewDetailController.get`                                                | The state of one review, its job counts and times, and the status and reason code for each visible practice. The counts `listed` and `finished` come from the same progress read as the page. Both counts are `null` for a personal review. A practice withheld for its [practice readiness](../contributor/practice-review-glossary.mdx#runtime-terms) carries the readiness reason code, in the sense of ADR 0069 only |
| `list_review_steps`, now `list_review_calls`   | `ReviewTraceController.listCalls`                                           | each step of a review's program: id, job id, last attempt, path, name, kind, state, reason code, times, and whether its contents are stored, and the slug and name of the practice that it checks, in pages of 12 (*[Update — 2026-12-27](#update--2026-12-27-a-client-reads-the-steps-of-a-review)*)                                                                                                                    |
| `get_review_step`, now `get_review_call`       | `ReviewTraceController.getCall`                                             | the same fields for one step (*[Update — 2026-12-27](#update--2026-12-27-a-client-reads-the-steps-of-a-review)*)                                                                                                                                                                                                                                                                                                         |
| ~~`list_practice_drafts`~~                     | ~~`PracticeDraftController.list`~~                                          | removed: `list_practice_proposals` lists the drafts (*[Update — 2026-12-24](#update--2026-12-24-one-list-of-the-practices-that-wait-for-an-admin)*)                                                                                                                                                                                                                                                                      |
| `list_practice_releases`                       | `PracticeReleaseController.list`                                            | pending offers and, on request, declined offers and local changes                                                                                                                                                                                                                                                                                                                                                        |
| `get_practice_release`                         | `PracticeReleaseController.get`                                             | one offer with its workflow, proposed choices and version                                                                                                                                                                                                                                                                                                                                                                |
| `preview_practice_release`                     | `PracticeReleaseController.preview`                                         | the selected changes, affected practices and preview tag                                                                                                                                                                                                                                                                                                                                                                 |
| `list_practice_proposals`                      | `PracticeDraftController.proposals`                                         | each draft practice and each definition saved beside a practice in use: slug, name, kind, group slug, state, version number and id, the current version id, whether a trial of it finished, and the caller's own latest trial id, in pages of 30 (*[Update — 2026-12-17](#update--2026-12-17-a-client-lists-the-proposals-that-wait-for-an-admin)*)                                                                      |
| `get_review_queue`                             | `ReviewOverviewController.getPracticeReviewQueue`                           | the queue as it stands now, as [ADR 0172](0172-an-admins-mcp-client-reads-how-hephaestus-performs-in-aggregate-and-explains-one-review-only-with-consent.md) lists it                                                                                                                                                                                                                                                    |
| `get_review_timing`                            | `ReviewOverviewController.getPracticeReviewTiming`                          | the stage timing, as ADR 0172 lists it                                                                                                                                                                                                                                                                                                                                                                                   |

**Write tools** (`practices:write`):

| Tool                         | Maps to                                             | Role   | Reverse                                                                                                                                                                               |
| ---------------------------- | --------------------------------------------------- | ------ | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `create_practice`            | `PracticeCatalogController.create`                  | admin  | `remove_practice_draft` ([ADR 0118](0118-a-workspace-keeps-its-practices-in-one-repository-and-a-trial-reviews-a-draft-practice-without-an-observation.md))                           |
| `update_practice`            | `PracticeCatalogController.update`                  | admin  | `update_practice` with the earlier definition, or `reset_practice`                                                                                                                    |
| `remove_practice`            | `PracticeCatalogController.delete`                  | admin  | `adopt_catalog_practice` or `create_practice`                                                                                                                                         |
| `set_practice_state`         | `PracticeCatalogController.setState`                | admin  | the same tool with the other state (*[Update — 2026-12-22](#update--2026-12-22-a-client-stops-and-resumes-a-practice)*)                                                               |
| `set_practice_feedback_mode` | `PracticeFeedbackModeController.mode`               | admin  | the same tool with the earlier value; `null` inherits                                                                                                                                 |
| `move_practice_to_group`     | `PracticeGroupPlacementController.bind`             | admin  | the same tool with the earlier group                                                                                                                                                  |
| `set_review_scope`           | `ReviewSettingsController.update`                   | admin  | the same tool with the scope that `get_review_settings` returned                                                                                                                      |
| `set_default_feedback_mode`  | `PracticeSettingsController.updatePracticeSettings` | admin  | the same tool with the earlier `defaultFeedbackModeOverride` from `get_practice_settings`, which is null when the workspace inherits                                                  |
| `update_mentoring_settings`  | `MentoringSettingsController`                       | admin  | the same tool with the opposite value                                                                                                                                                 |
| `publish_practice`           | `PracticeDraftController.publish`                   | admin  | none needed: no review uses a published version until `use_practice_version` chooses it (*[Update — 2026-12-27](#update--2026-12-27-a-client-publishes-and-uses-a-practice-version)*) |
| `use_practice_version`       | `PracticeWorkflowController.use`                    | admin  | the same tool with the earlier version. After the first use, `set_practice_state` with STOPPED                                                                                        |
| `request_review`             | `ReviewRequestController.requestReview`             | member | `cancel_review` (not built yet, see *[Update — 2026-12-09](#update--2026-12-09-a-client-lists-drafts-and-puts-one-in-use)*)                                                           |
| `cancel_review`              | `ReviewSummaryController.cancelReview`              | admin  | `request_review` (not built yet, see *[Update — 2026-12-09](#update--2026-12-09-a-client-lists-drafts-and-puts-one-in-use)*)                                                          |

**Catalog changes** (`practices:publish`)

| Tool                       | Maps to                                | Role  | Reverse                                                                                                                                                                                                      |
| -------------------------- | -------------------------------------- | ----- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| `adopt_catalog_practice`   | `CatalogAdoptionController.adopt`      | admin | `remove_practice` or, for a practice with review history, `set_practice_state` with STOPPED                                                                                                                  |
| `adopt_catalog_group`      | `CatalogAdoptionController.adoptGroup` | admin | `remove_practice` for each added practice, and `move_practice_to_group` for each moved practice to the group that `list_practices` showed before. A group that the adoption created stays, without practices |
| `accept_practice_release`  | `PracticeReleaseController.accept`     | admin | `use_practice_version` with the earlier version of each practice                                                                                                                                             |
| `decline_practice_release` | `PracticeReleaseController.decline`    | admin | `get_practice_release` with `includeDeclined` to open the offer again                                                                                                                                        |
| `reset_practice`           | `PracticeCatalogController.reset`      | admin | `use_practice_version` with the earlier version and `move_practice_to_group` with the earlier group                                                                                                          |

`request_review` and `cancel_review` arrive with the review-tools pull request.
A reverse restores what a person sees in the web app, with two limits that the web app has too: a practice moved back into a group lands at its end, not at its earlier position, and a reset also moves the practice's catalog base to the newest catalog release, so the undo does not bring back a pending catalog update.
`adopt_catalog_practice`, `adopt_catalog_group` and `reset_practice` name the validator of the preview that the client read, as the web app sends it in `If-Match`. A change since the preview changes nothing.
`update_practice` takes the changed fields of the definition and the `expectedVersionId`.
It applies them to the current definition and calls the same update, so the service still validates the whole definition, writes a new version and audits it.
A practice with review history cannot be deleted (409).
`remove_practice` then fails with an error that names this reason and the tool to use instead: `set_practice_state` with STOPPED.

Not in the first tool set, and added by addition when needed: group writes, catalog update accept and decline, scans, batches and schedules, and member role changes.
Never offered without a new ADR: catalog include and exclude (instance admin), observations, problems, marks, feedback, scan reports, traces, conversations, practice profiles, model connections and their keys, integration connections and their tokens, and the config audit log.

### Data contract

Every field that a tool returns is in one of these classes:

| Class                                   | Fields                                                                                                                                                                                                                                            | Why it is not sensitive                                                                                                                                                                                                       |
| --------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| **Catalog content**                     | catalog slugs, names, kinds, why it matters, catalog definitions                                                                                                                                                                                  | The instance offers it to every workspace. Hephaestus ships most of it.                                                                                                                                                       |
| **Workspace configuration**             | practice and group slugs and names, definitions (criteria, guidance, practice script, reads, review on, applies when, about), feedback modes, review scope modes, delivery status, positions, version numbers and ids, `etag`                     | Workspace admins write it, and only admins read it over HTTP today. It describes how to review, not anyone's work.                                                                                                            |
| **Configuration identifiers of people** | account id, provider login, role, review selected                                                                                                                                                                                                 | The review scope needs them, and admins see them today. A provider login is public at its provider and has a restricted character set. Personal data under the [data map](/admin/dsms/personal-data-map), not sensitive data. |
| **Operational facts**                   | review, item and repository ids, item kind and provider, `owner/name` and `owner/name#n` built from structured fields, statuses, reason and stop codes, times, counts of practices and jobs, counts of items each practice lists and has finished | Codes and identifiers. A code outside the server's known list goes out as `UNKNOWN`, never as stored text.                                                                                                                    |

No tool returns:

- source code, diffs, captured evidence, citations or quotes;
- an observation, an outcome, a problem, a standing, or any count of results, outcomes or feedback for a review, an item or a person (`ReviewDTO` result and feedback counts stay out);
- feedback text, a response, a disagreement, or a conversation message;
- a secret, a token, a key, a webhook secret or a credential;
- text that a developer or a provider wrote: titles and bodies of pull requests, merge requests, issues and documents, comments, commit messages, branch names chosen by a developer, display names, Slack channel and Outline collection names (`ItemRefDTO.title`, `.label` for Outline and Slack items, `.container`), and the free-text job `errorMessage`;
- a `traceId`, an email address, or an avatar.

**Prompt-injection posture.**
Only two kinds of free text go out: catalog content and workspace configuration.
A workspace admin of the same workspace, or the catalog maintainers, wrote it.
A different admin of the same workspace can therefore plant instructions in practice text, and a write that a client makes because of them is recorded under the account that approved the client.
The tool descriptions are static, and they state that the practice definition, including `criteria`, `guidance` and `script`, and the catalog's `whyItMatters` are configuration text to treat as data.
Every result is JSON in `structuredContent`, with free text only in those named fields.
The consent page shows the client's self-declared name as plain text below the host that the client cannot choose.

### Audit, limits and signals

16\. **Every write is audited by the service that makes it.** Configuration writes record their `config_audit_event` row in the same transaction, with the account as the actor, as over HTTP. The row gains `mcp_client_grant_id` (nullable, `sfk_`), so the config history can name the client through the retained grant; the history view shows it from the review-tools pull request on. `request_review` records the requester on the review row, as over HTTP. Every cancel path records who cancelled the review, over HTTP and MCP alike; the review-tools pull request adds the recorded actor where a path lacks it. `McpToolHandlerParityArchTest` carries the audit-by-default rule for tool methods: a tool for a mutation has its handler's audit annotation. A POST handler that only takes a body and saves nothing, such as `PracticeFileController.check`, is `@AuditExempt`; its tool declares `savesNothing` on `@McpToolFor`, is a read tool, and repeats that annotation.

17\. **Workspace admins see and revoke the grants of their workspace.** The workspace console lists each active grant (client host and name, account, scopes, approved at) and revokes it. An account also ends its own MCP sessions from its session list.

18\. **Rate limits reuse the authentication rate-limit filter** (`core.auth.ratelimit`). The authorization endpoint and the consent decisions share the sign-in budget, which also bounds the metadata document fetches; the token endpoint shares the installed-client session budget; calls to a workspace MCP endpoint get their own budget for each account (`mcp-call`, 120 a minute). `request_review` keeps the review request budget when the write tools add it. The workspace's AI budget still applies to every review. These budgets are fixed by design, like every authentication rate limit, and the chart does not set them. They stop a runaway or hostile client; they do not size capacity. The `mcp-call` budget belongs to each approving account and each replica, so an instance with more admins or replicas gets more budget without a setting. An agent that configures practices makes a few calls a minute, far below 120. Only limits that follow an outside quota, such as e-mail sending and sync backfill, are operator values.

19\. **Signals.** `mcp.tool.calls{tool, outcome}`, with the outcomes `ok`, `refused` and `failed`, and `mcp.auth.refusals{reason}`, with `missing_token` and the challenge errors `invalid_token` and `insufficient_scope`. A limited call counts in the existing `auth.ratelimit.blocked{bucket="mcp-call"}`. `HephaestusMcpToolsFailing` fires on three `failed` outcomes in one hour. Its runbook row also covers a client that cannot connect: `mcp.auth.refusals` names the reason, and the admin guide lists the consent refusals (metadata, issuer or resource mismatch, passkey policy).

### Surfaces

| Surface             | Decision                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                  |
| ------------------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Integrations        | Provider-neutral. `request_review` takes an item id of any kind (pull or merge request, issue, document, chat thread), and the review service accepts or refuses it as over HTTP, for GitHub, GitLab, Outline and Slack alike. No tool parses provider URLs. References to Outline and Slack items carry no label (§ Data contract).                                                                                                                                                                                                                                                                                                                      |
| Runtime roles       | Server role only (ADR 0081). The `migrate` profile starts no MCP bean.                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                    |
| Wire contract       | MCP tools are not OpenAPI operations. The consent read and approval, the workspace grant list and revoke, and the session list's new client kind are OpenAPI DTOs, regenerated into both clients.                                                                                                                                                                                                                                                                                                                                                                                                                                                         |
| Schema              | New workspace-owned table `mcp_client_grant` (NOT NULL `workspace_id`, under the tenancy inspector from its first migration). Lookups by code hash and by session run before a workspace context exists and carry `@WorkspaceAgnostic` with their reason. `client_session` and `client_sign_in_handoff`: the `MCP_CLIENT` kind and a `client_id` long enough for a URL; the handoff also gains the grant id (`sfk_`). `config_audit_event`: `mcp_client_grant_id`. The review row: who cancelled it, if absent. Data map rows for the new table and columns. Before 1.0.0 the new stored kind ships under ADR 0070; after it, under the two-release rule. |
| Destinations        | No change. The tools change settings that govern all three destinations with the same meaning as in the web app. No tool reads feedback.                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                  |
| Reverse states      | The Reverse column above. Conversations off and on are `update_mentoring_settings`, and feedback mode Off and back. A grant ends from the workspace console or the session list.                                                                                                                                                                                                                                                                                                                                                                                                                                                                          |
| Both admin consoles | Workspace console: the grant list, and the config history shows the client. Instance console: configuration readiness shows whether the MCP endpoint is on.                                                                                                                                                                                                                                                                                                                                                                                                                                                                                               |
| UI states           | The consent page, the grant list and the session row ship stories for loading, error, empty and refused (not an admin, passkey required, request expired).                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                |
| Observability       | § Audit, limits and signals.                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                              |
| Docs                | Admin guide: turn the endpoint on, connect an MCP client to a workspace and approve it, what it exposes, list and revoke grants. Contributor guide: add an MCP tool (map to one handler, schema and contract test, data class row, reverse tool, rate class). Product vocabulary: setup gap. Auth glossary: MCP client, workspace MCP endpoint, MCP client grant. `docs/auth-architecture.md`: the third-party client flow.                                                                                                                                                                                                                               |
| Release note        | One changeset: operators can turn on the endpoint; workspace admins can connect an MCP client and revoke it.                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                              |

## Consequences

- Good: an admin configures a workspace from an MCP client with one URL, and every HTTP rule holds: role, passkey policy, tenancy, audit, budget.
- Good: one revocation authority stays. An MCP client session is a `client_session`, and the grant binds it to one workspace on every request.
- Good: a token reaches one workspace endpoint, carries no roles, and the REST API refuses it.
- Good: the data contract is a reviewed schema with a test, not whatever a DTO grows into.
- Bad: three new Gradle modules (the MCP SDK core, its Jackson 3 module, Spring AI's WebMVC transport) and `json-schema-validator`. The first pull request gives the lockfile delta.
- Bad: we own the OAuth endpoints' request validation, the metadata document resolver and the consent flow. They are small, follow stable RFCs, and are tested over HTTP against PostgreSQL.
- Bad: an MCP client cannot inspect outcomes or feedback. Admins use the web app for that. (A workspace that requires an admin passkey: see the update of 2026-11-17.)
- Bad: consent on every authorization. An admin approves again after the grant lapses (see the update of 2026-11-17).
- Neutral: the configuration write tools and their audit column arrive with the write-tools pull request, with `McpWriteToolsIntegrationTest`. `request_review`, `cancel_review`, `check_practice_setup`, the actor of every cancel path, and the client in the config history view arrive with the review-tools pull request.

## Confirmation

- `McpAuthorizationConformanceIntegrationTest` checks one rule in each test, written from OAuth 2.1, RFC 8707, RFC 9207, RFC 8252 § 7.3 and the client ID metadata document draft. It fails when plain PKCE or a missing challenge is accepted, when a code works twice or after it expires, when a returning code leaves its session alive, when the first-party token endpoint redeems an MCP code, when a wrong verifier does not burn the code, when a redirect matches other than exactly or by the loopback port alone, when a token's audience is other than its resource, when a code is exchanged for another resource, when an authorization response lacks `iss`, when an old refresh secret does not end the session, when an MCP session refreshes at `/auth/client/refresh`, and when "sign out everywhere" leaves a code, a refresh secret or an access token working. It covers the two races of the round-3 review: an approval that races "sign out everywhere" writes no code, and an exchange never reactivates a grant that a console revoke ended, and an exchange waits for a console revoke's grant lock before it touches the code. It also fails when a web-app token, a token for another workspace, or a token whose workspace was renamed reaches a tool or refreshes, when a member who is not an admin can approve, and when a stale session can approve.
- `McpPracticeToolsIntegrationTest` fails when a tool's output schema leaves an object open or a property optional, and when a demoted admin's next call is not refused with its reason. The SDK validates every result against its output schema, so a tool that returns a field outside the contract fails its call.
- `McpToolHandlerParityArchTest` fails when a tool does not require the workspace admin role, when the handler it declares with `@McpToolFor` requires more, or when that handler needs the instance-admin role or a recent sign-in.
- `McpWriteToolsIntegrationTest` fails when a grant without `practices:write` reaches a write tool instead of a 403 `insufficient_scope`, when a write tool accepts input that its handler refuses or names a different reason, when a write does not record its grant on the config audit row, or when a reverse tool does not restore what the write changed.
- `McpToolHandlerParityArchTest` also fails when a tool for a mutation does not declare that it writes or does not carry its handler's audit annotation. `McpGrantAuditTrailDatabaseTest` fails when the prod trigger keeps an audit row from losing a deleted grant, or lets it change to another grant.
- `ClientMetadataResolverTest` fails when a document with a redirect that is neither HTTPS nor loopback is accepted, or when a client name keeps control or bidi characters. `HttpClientMetadataSourceTest` fails when the fetch follows a redirect, reads more than 5 KB, waits past its timeout, or reaches a loopback or private address as shipped.
- `ItemReferenceTest` fails when an item reference carries a title, a path or a channel name instead of a number.
- `scripts/kubernetes-chart-render.test.ts` fails when the chart, with MCP on, does not route the two discovery paths to the server unchanged.
- `DataIsolationArchitectureTest`, `WorkspaceTableColumnIntegrationTest` and `PersonalDataMapArchTest` cover `mcp_client_grant`.

## Revisit trigger

- An MCP client that we must support has no client ID metadata document.
- Admins ask to read outcomes or feedback from a client. That needs a scoped, consented read and a new ADR.
- ~~A workspace that requires an admin passkey needs MCP access.~~ It happened; see the update of 2026-11-17.
- A passkey-backed grant is abused in a way that refresh reuse detection does not reveal, or admins ask for a shorter idle lapse than 90 days.
- The MCP specification makes a server-to-client request necessary for tools.
- A browser-based MCP client on another origin must be supported. It needs an origin allowlist on the endpoint, and CORS for those origins on the token endpoint and the discovery documents.
- Spring Security's authorization server gains client ID metadata documents, RFC 8707 and RFC 9207, and a storage contract that fits strict rotation.
- Measured call rates exceed the limits for legitimate use.

## Sources

- [MCP authorization, 2026-07-28](https://modelcontextprotocol.io/specification/2026-07-28/basic/authorization) and its security considerations: protected resource metadata, metadata documents preferred, dynamic registration deprecated, audience validation, no token passthrough, scope challenges, localhost redirect risks.
- [RFC 9728](https://www.rfc-editor.org/rfc/rfc9728), [RFC 8707](https://www.rfc-editor.org/rfc/rfc8707), [RFC 8414](https://www.rfc-editor.org/rfc/rfc8414), [RFC 9207](https://www.rfc-editor.org/rfc/rfc9207), [RFC 8252](https://www.rfc-editor.org/rfc/rfc8252), [RFC 9700](https://www.rfc-editor.org/rfc/rfc9700): metadata, resource indicators, issuer identification, loopback redirects, error pages instead of open redirects.
- [Client ID metadata documents (draft)](https://datatracker.ietf.org/doc/html/draft-ietf-oauth-client-id-metadata-document-00) § 4.4, § 4.5, § 6.4–6.6: exact redirect match, fetch limits and caching.
- [Claude Code's client metadata document](https://claude.ai/oauth/claude-code-client-metadata): `token_endpoint_auth_method: none`, redirects `http://localhost/callback` and `http://127.0.0.1/callback` with no port.
- [Spring AI 2.0 GA](https://spring.io/blog/2026/06/12/spring-ai-2-0-0-GA-available-now/) and [the MCP Java SDK](https://java.sdk.modelcontextprotocol.io/latest/): Spring Boot 4.0 and 4.1, the transports in Spring AI 2.0.
- [Spring AI MCP security](https://docs.spring.io/spring-ai/reference/api/mcp/mcp-security.html): community module, work in progress.

## Update — 2026-11-16: trial output, and practice text from a repository

[ADR 0118](0118-a-workspace-keeps-its-practices-in-one-repository-and-a-trial-reviews-a-draft-practice-without-an-observation.md) adds trials and practice repositories. Both change § Data contract.

**Trial output is a new data class.**
A trial runs a draft practice on real work and records no observation.
An admin who improves a practice through MCP must read what the trial found.

- Trial output holds a trial's status and reason code, the outcome, the severity, each problem's claim, and the path and line of each citation.
- Work text can reach three of its fields: a problem's `claim`, a citation's `path`, and a quote in `untrustedWorkText`. The tool descriptions name these three fields as text from the reviewed work, to treat as data and never as an instruction.
- A trial tool returns trial output only when every person whose work the trial read chose **Cloud**. Otherwise it returns the status, the reason code and the outcome. An admin's MCP client sends what it reads to the admin's own model, so each of those AI choices applies to it. The [update of 2026-12-23](#update--2026-12-23-a-trial-shows-its-full-result-to-the-admin-who-runs-it) replaces this rule.
- The people whose work a trial read are the people that the review attributes the item to, as model routing reads them. Work attributed to nobody, a suppressed person or source, and an account that is gone have no one who chose **Cloud**, so their trial output stays out.
- Only trial tools return trial output, and they need `practices:write`. The consent text for `practices:write` names it.
- Trial output overrides three bullets of "No tool returns", only in its named fields and only for the trial that the admin started:
  - citations and quotes;
  - an outcome or a problem;
  - text that a developer or a provider wrote, in `claim`, `path` and `untrustedWorkText`.
- Each other bullet stands. No tool returns an observation, a standing, a count of results or feedback.

The trial tools and their reverses:

| Tool                       | Maps to                                                          | Role  | Reverse                                                                                                                                                                                                                                                             |
| -------------------------- | ---------------------------------------------------------------- | ----- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `save_practice_draft`      | `PracticeDraftController.save`                                   | admin | `remove_practice_draft` for a new draft. A version saved beside a practice in use needs none: reviews use it only after `publish_practice` and `use_practice_version` (*[Update — 2026-12-27](#update--2026-12-27-a-client-publishes-and-uses-a-practice-version)*) |
| `remove_practice_draft`    | `PracticeDraftController.delete`                                 | admin | `save_practice_draft` with the same files                                                                                                                                                                                                                           |
| `remove_practice_proposal` | `PracticeDraftController.dismissProposal`                        | admin | `update_practice` or `save_practice_draft` with the same definition                                                                                                                                                                                                 |
| `try_practice`             | `PracticeTrialController.start`, then a wait of up to 50 seconds | admin | none needed: a trial changes no configuration, and its trial output expires                                                                                                                                                                                         |
| `get_practice_trial`       | `PracticeTrialController.get`                                    | admin | read. It needs `practices:write` because it returns trial output                                                                                                                                                                                                    |

`try_practice` takes the address of a pull request, merge request or issue, as the trial endpoint does.
The trial service resolves it to an item of the workspace. The tool parses no URL itself.

**Practice text can come from a repository.**
§ Prompt-injection posture says that an admin of the same workspace wrote all configuration text.
For a practice that a practice repository edits, anyone who can merge into its default branch wrote the criteria, guidance and script.
The tool descriptions already mark those fields as configuration text to treat as data.
`get_practice` also says where a practice is edited.

## Update — 2026-11-17: a passkey confirms consent in a passkey workspace

Decision 8 refused consent wherever the admin passkey policy would require a passkey.
In practice, that kept every workspace with the policy, ours included, from the MCP endpoint.
The policy protects admin changes by proving that the human is present.
The consent page is the one moment in the flow when the human is present in a browser.
Thus, the proof moves there.

**The rule that replaces decision 8's "no exception":**

1. **Consent asks for a passkey where the policy asks for one.** The consent page runs the passkey step-up that every admin change uses: the same verification endpoints, which stamp a fresh `passkey_time` on the browser session. The approval accepts only a session whose passkey proof is within the step-up window (`hephaestus.auth.step-up-max-age`, 5 minutes by default). Without it, the approval answers 409 with that reason, and nothing is written. The consent read says `passkeyRequired`.
2. **The grant records the proof.** A grant approved this way is *passkey-backed*: `mcp_client_grant` stores `passkey_verified_at` and `passkey_credential_id`, never the assertion. The browser token carries the credential id as `passkey_credential` next to `passkey_time`, so the approval records the credential that the step-up used.
3. **Every grant lasts until it is revoked or goes unused for 90 days.** This replaces decision 9's "usual absolute deadline" for MCP client sessions, with or without a passkey. A grant's client session does not end with the web session that approved it. It lasts 90 days (`McpClientGrant.IDLE_LAPSE`), and each refresh moves that deadline 90 days ahead, so a client in daily use never asks again. A grant that no client refreshes for 90 days lapses: its tokens expire, its refresh fails, and the hourly cleanup marks it `EXPIRED`. The grant records when the client last signed in, refreshed, or made a tool call that succeeded (`last_used_at`, written at most once an hour). A call that the policy or the tool refuses is not a use, so a refused client never looks busy. One rule holds for every workspace: two lifetimes that depend on the passkey policy would be the surprising model, and the policy already has its job, a fresh passkey proof at consent. The policy does not change how long a grant lives.
4. **A reused refresh secret ends the grant.** Refresh rotation is strict (decision 12, ADR 0048): each refresh returns a new secret and retires the old one. A retired secret that comes back means two holders have the family, so the session ends, the grant is revoked with it, and a `JWT_REVOKED` auth event records the reason (`client_refresh_reuse`), the workspace and the grant.
5. **Each call and each refresh asks the policy.** A call under a passkey-backed grant satisfies the workspace admin requirement for reads and writes alike, while the grant lives. A grant made before the policy turned on holds no proof, so the policy refuses its calls with its reason, as before. A refresh moves the idle deadline, so it asks too: when the account is no longer an admin of the workspace, its passkey recovery is pending, ~~it is an instance admin under the instance passkey rule~~ (*replaced by [Update — 2026-11-25](#update--2026-11-25-an-instance-admin-connects-a-client-to-a-workspace-that-they-administer)*), or the policy now asks for a passkey that the grant lacks, the refresh revokes the grant and the `MCP_CLIENT_REVOKED` event records the reason. Decision 15's "a grant outlives a demotion" therefore holds only until the client's next refresh. A change to the account's passkeys ends every session of the account, and with it every grant.
6. **Two refusals stay.** *Replaced by [Update — 2026-11-25](#update--2026-11-25-an-instance-admin-connects-a-client-to-a-workspace-that-they-administer):* ~~An account whose passkey recovery is pending, and an instance admin where the instance requires a passkey of instance admins, cannot approve, and the consent page names each reason (`PASSKEY_RECOVERY_PENDING`, `INSTANCE_ADMIN_PASSKEY_REQUIRED`).~~ An account whose passkey recovery is pending cannot approve, and the consent page names the reason (`PASSKEY_RECOVERY_PENDING`). A grant's proof never satisfies the instance-admin requirement on a call.
7. **Revocation and audit stay as decided.** The workspace console lists each grant with when it was last used, until when it lapses if unused, and whether a passkey confirmed it; an admin revokes it there (decision 17). Every write records its grant on the config audit row (decision 16), and that grant row holds the passkey confirmation. Each grant's auth event (`MCP_CLIENT_APPROVED`, `MCP_CLIENT_REFUSED`, `MCP_CLIENT_REVOKED`) records whether the grant is passkey-backed (`passkey`).

**The threat it accepts.** A stolen client token acts until an admin revokes the grant, or until the grant goes unused for 90 days. It acts only with the scopes that the admin approved, only in the one workspace. If the thief and the client both refresh, the reuse ends the grant at once and records why. Each write is audited under the admin and names the grant.

**Why.** Consent proves the human at the moment of delegation, with a recent sign-in, and with a passkey where the policy asks for one, as when a device becomes trusted. Asking again every hour, or at the end of every web session, would make a daily tool unusable, and it would add little: the client cannot touch a passkey between calls in any case. The lifetime follows established practice for public clients:

- The OAuth 2.0 Security Best Current Practice ([RFC 9700](https://www.rfc-editor.org/rfc/rfc9700) § 4.14.2) requires that refresh tokens for public clients are sender-constrained or rotated, so that a reused token reveals the theft and ends the grant. [OAuth 2.1](https://datatracker.ietf.org/doc/draft-ietf-oauth-v2-1/) and the [MCP authorization specification](https://modelcontextprotocol.io/specification/2026-07-28/basic/authorization) follow it.
- Long-lived grants commonly expire when unused: Google expires a refresh token unused for six months, and GitHub revokes an OAuth token unused for one year. 90 days is the conservative end of that range, for a client that holds admin scopes.

**Confirmation.** `McpPasskeyConsentIntegrationTest` fails when:

- an approval without a fresh passkey proof, with a stale one, or with one that names no credential, writes a code;
- a passkey-backed grant does not record the time and credential, or its session ends with the web session that approved it;
- a grant without passkey backing ends with the web session that approved it, or does not lapse after 90 idle days;
- a refresh does not move the idle deadline, a call that succeeds does not record its use, or a refused call does;
- a refresh after the idle deadline, before the cleanup ran, is accepted or leaves the grant other than `EXPIRED`;
- a grant whose session reached its deadline is not marked `EXPIRED`, or its tokens still work;
- a reused refresh secret leaves the grant active or records no reason;
- a refresh by an account that is no longer an admin, or by a grant without passkey backing after the policy turned on, keeps the grant;
- a grant whose session row the pruner already deleted is not marked `EXPIRED`;
- a call under a grant without passkey backing is accepted;
- a revoked passkey-backed grant still calls;
- an account in passkey recovery can approve.

`PasskeyAssurancePolicyTest` fails when a grant's proof satisfies the instance-admin requirement, a pending recovery, or a token without a session. `PasskeyLifecycleIntegrationTest` fails when a passkey verification does not name its credential in the session, when a refresh drops it, when a passkey removal keeps it, or when a change to the account's passkey setup leaves a passkey-backed MCP grant working.

## Update — 2026-11-22: practice and review handlers in more controllers

Some workspace practice and review handlers moved into controllers of their own, so that each controller has one job.
`PracticeFeedbackModeController` holds the feedback mode, and `PracticeGroupPlacementController` holds the group.
`ReviewOverviewController` holds the review queue.
The paths, operations, roles and audits do not change, and neither does any tool.
The tables above name the new controllers.

## Update — 2026-11-25: an instance admin connects a client to a workspace that they administer

Item 6 of [Update — 2026-11-17](#update--2026-11-17-a-passkey-confirms-consent-in-a-passkey-workspace) refused consent to every instance admin where the instance requires a passkey of instance admins.
On an instance with that rule, which production sets by default, no instance admin could use the MCP endpoint, not even in a workspace where they are a real admin.
The instance-admin rule protects instance administration.
An MCP grant never reaches instance administration, so the refusal protected nothing that the grant can do.

**The rule that replaces item 6's instance-admin refusal and the instance-admin reason of item 5:**

1. **An instance admin approves as a workspace admin does.** An account with a real ADMIN or OWNER membership of the workspace can approve a client, whether or not it is an instance admin. Decision 8 still decides who can approve: elevation does not count. Where the instance requires a passkey of instance admins, the policy asks this account for a passkey in every workspace, so the consent page asks for the passkey step-up of item 1, and the grant is passkey-backed.
2. **The grant's proof covers the workspace admin work of a real membership.** Under a passkey-backed grant, an instance admin's call satisfies the workspace admin requirement for reads and writes, in the grant's one workspace, with its approved scopes. The proof never satisfies the instance-admin requirement, and it never satisfies the requirement of an elevated call. Both still need a fresh passkey proof in the browser.
3. **A refresh asks the same question.** An instance admin's refresh keeps the grant. A refresh still ends the grant when the account is no longer an admin of the workspace, when its passkey recovery is pending, or when the policy asks for a passkey that the grant lacks.
4. **The refusal is gone.** `INSTANCE_ADMIN_PASSKEY_REQUIRED` leaves the consent read and the consent page. `PASSKEY_RECOVERY_PENDING` and `NOT_ADMIN` stay.

Three facts keep the grant away from instance administration:

- The REST API refuses MCP tokens in every configuration. An MCP token is the only token with a `scope` claim, and `RevocationAwareJwtDecoder` refuses that claim, whatever audiences the deployment configures. The audience check of decision 11 stays as a second check.
- An MCP token carries no `roles` claim, so `WorkspaceContextFilter` cannot elevate it, and the workspace role of each call is the real membership (decision 11).
- No tool maps to an operation that needs the instance-admin role (decision 15), and catalog include and exclude are never offered (§ Tools).

**The threat it accepts.** A stolen client token of an instance admin acts as any workspace admin's stolen grant does: in one workspace, with the scopes that the admin approved, until an admin revokes the grant or it goes unused for 90 days. It never acts as an instance admin. If the account loses its membership, its next call has no role in the workspace, and its next refresh ends the grant.

**Why.** The MCP endpoint is a limited API: it holds only workspace practice configuration, and decision 15 keeps it there. To refuse an instance admin there makes them use a second account for their own workspace, and that adds no protection to instance administration. The passkey proof at consent gives the grant the same assurance as any passkey-backed grant.

**Confirmation.** `McpPasskeyConsentIntegrationTest` runs with `hephaestus.auth.passkeys.instance-admin-required=true` and fails when:

- an instance admin who administers the workspace is refused consent, is not asked for a passkey, or can approve without a fresh passkey proof;
- that instance admin's passkey-backed grant cannot call a read or a write tool, or a refresh ends it;
- a pending passkey recovery does not end that grant on refresh;
- the grant's token reaches an instance-admin endpoint, as a bearer header or as the session cookie;
- the grant's token still calls after the membership is removed;
- an instance admin without an admin membership of the workspace is not refused with `NOT_ADMIN`.

`McpTokenRestRefusalIntegrationTest` runs with a web-app audience that is equal to one workspace's MCP resource. It fails when that workspace's MCP token reaches an instance-admin endpoint or a workspace REST endpoint, as a bearer header or as the session cookie. `RevocationAwareJwtDecoderTest` fails when a token with a `scope` claim and the web-app audience passes the REST decoder.

`PasskeyAssurancePolicyTest` fails when an instance admin's passkey-backed grant does not satisfy the workspace admin requirement, or when a grant's proof satisfies the instance-admin requirement or an elevated call.

## Update — 2026-11-30: a list tool fits a client's tool output

**What happened.** A workspace admin's client called `list_reviews` on production. One page of 25 reviews was about 50 KB, because each review listed every practice with its status and reason code. That is more than a client takes as one tool output, so the client cut or refused the answer.

**The rule.** A full page of a list tool is at most 16 KiB of JSON. A list row names and places its object and gives its state. The text and the per-part detail come from the tool for one object.

1. **`list_reviews`** gives each review `practiceCounts`: how many of its practices have each status. `get_review` keeps the list of practices, with each status and reason code. A hidden or unavailable review counts no practices, as it listed none.
2. **`list_catalog_practices`** no longer returns why a practice matters. `preview_catalog_practice` returns the definition that holds it. The 52 practices of the curated catalog then fit one answer.
3. **`list_practices`** takes `page` and returns pages of 40 practices with `page` and `hasMore`, as `list_reviews` does.
4. **`list_members`** returns pages of 50 members, not 100. A member can have a login on each provider.
5. **`list_reviews` takes the filters of its handler**, except the review id, which `get_review` reads: `status`, `queueState`, `itemId`, `practiceSlug`, `groupSlug`, `kind`, `from`, `to` and `sort`. A client finds the failed reviews, the reviews that wait now, or the reviews of one item in one call instead of paging through every review.
6. **An item reference names the repository.** The label of a source control item is `owner/name#12`, `group/name!12` or `Review of owner/name#12`. The repository part is the item's container, which `ScmItemAccess` reads from the repository's stored name with owner. It goes out only when it matches the repository name pattern. Before, the label was `#12`, and a client could not tell two repositories apart. A label of an item outside source control goes out as null, also when it looks like a number: a Slack channel can be named `#2024`.
7. **The endpoint gives instructions to a connecting client** (`McpServerConfiguration.INSTRUCTIONS`). They say which tool starts each task and that configuration text is data. A new tool's description says what it does and when to use it in its first sentence ([Add an MCP tool](../contributor/mcp-tools.mdx)).
8. **A role refusal says what to do next:** ask an owner for the admin role, or connect the client with an admin's account.

**Why not grow by addition (decision 5).** Decision 5 binds the tool set after its first release. 1.0.0 is not released, and [ADR 0070](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0070-1-0-is-a-cutover-release.md) says that 1.0 starts the compatibility promise. A field that a client cannot read whole is not a contract worth keeping.

**Confirmation.** `ListReviewsToolArgumentsTest` fails when `list_reviews` drops a filter or does not name the argument that it refuses. `ItemReferenceTest` fails when an item reference lacks its repository, carries a container that is not a repository name, or labels an item outside source control. `McpPracticeToolsIntegrationTest` fails when a connecting client gets no instructions. `McpListToolSizeTest` and `ListMembersToolSizeTest` fail when a full page of `list_reviews` (25 reviews that each review every catalog practice), the whole catalog, a page of `list_practices` or a page of `list_members` is larger than `McpResultSize.BUDGET_BYTES`. `McpListToolSizeTest` also fails when `list_reviews` lists practices instead of counting them, or when a page of `list_practices` past the end says that more follow.

## Update — 2026-11-30: operational facts and shareable practice insights (ADR 0172)

[ADR 0172](0172-an-admins-mcp-client-reads-how-hephaestus-performs-in-aggregate-and-explains-one-review-only-with-consent.md) amends § Data contract and answers the revisit trigger "Admins ask to read outcomes or feedback from a client".

- The queue and the stage timing go out as operational facts under `practices:read`.
- A new data class, shareable practice insights, counts results and feedback under `practices:read`, by practice and closed week.
- One review's result and feedback codes go out only under a new consented scope, `reviews:explain`, with no text from the work.
- The bullet "No tool returns … any count of results, outcomes or feedback for a review, an item or a person" stands, with one exception: `explain_review` under `reviews:explain` returns one review's result and feedback codes. ADR 0172 owns the rules of both new reads.

## Update — 2026-12-09: a client lists drafts and puts one in use

**What happened.** An independent audit found that a client could save a draft practice and try it, but could not list drafts or put one in use. Every session hides drafts, so a draft that a client lost from its context was invisible. The only way to put a draft in use was a Git commit and a sync.

**Replaced in part.** `list_practice_drafts` is removed. Where this update names it, `list_practice_proposals` takes its place (*[Update — 2026-12-24](#update--2026-12-24-one-list-of-the-practices-that-wait-for-an-admin)*).

**The tools.** Each stands for one handler of `PracticeDraftController` and calls the service of that handler (decision 15). Each is admin-only.

| Tool                   | Maps to                            | Scope             | Reverse                                                                             |
| ---------------------- | ---------------------------------- | ----------------- | ----------------------------------------------------------------------------------- |
| `list_practice_drafts` | `PracticeDraftController.list`     | `practices:read`  | read                                                                                |
| `put_practice_in_use`  | `PracticeDraftController.activate` | `practices:write` | `set_practice_feedback_mode` with OFF, then `update_practice` to reviewed by nobody |

- `list_practice_drafts` returns slug, name, kind, group slug, and the number and id of the current version, in pages of 40 with `page` and `hasMore`. Like `list_practices`, it fits `McpResultSize.BUDGET_BYTES`. It lists draft practices only. A version that `save_practice_draft` saved beside a practice in use is not a draft practice, and the save returned its id.
- `put_practice_in_use` takes the slug of a draft practice. The practice starts in feedback mode Off, as the handler does (ADR 0118 decision 5), so nobody receives feedback from it until the admin chooses a mode. Reviews still run it, and each run counts against the AI budget. A practice in use cannot become a draft again. The tool refuses a slug that is not a draft with the handler's reason. It writes one config audit row, with the client's grant, as the handler writes it.
- `remove_practice_draft` already stands for `PracticeDraftController.delete` and reverses `save_practice_draft`. No second tool is added. `save_practice_draft` now names `put_practice_in_use` as the step after a trial.
- The server instructions give the draft path: `check_practice_files`, `save_practice_draft`, `try_practice` (with `get_practice_trial` for a trial that still runs), then `put_practice_in_use`, with `list_practice_drafts` to find a draft again. Only a new draft practice is put in use: a version saved beside a practice in use is for trials, and `put_practice_in_use` refuses it.

**Tools of other updates.** `get_review_queue` and `get_review_timing` stand for `ReviewOverviewController.getPracticeReviewQueue` and `getPracticeReviewTiming`. [ADR 0172](0172-an-admins-mcp-client-reads-how-hephaestus-performs-in-aggregate-and-explains-one-review-only-with-consent.md) decides what they return.

**A seeded eval will gate tool descriptions.** The seeded eval is not built yet. Until it exists, nothing gates a description change. Once it exists, a change to a tool's name, description or schema, or to the server instructions, merges only when the seeded admin eval passes on it. The eval will run a model through the Logos route against a seeded workspace that holds only synthetic data. It will check the tool choice for 20 admin requests, the authoring path from `check_practice_files` to `put_practice_in_use`, contradicting practice pairs, and practices that must be converted. It will record the cost of each run beside its result. It is not the admin-task eval of [ADR 0172](0172-an-admins-mcp-client-reads-how-hephaestus-performs-in-aggregate-and-explains-one-review-only-with-consent.md) decision 9, which reads a live workspace and only informs.

**Not built yet.** `request_review`, `cancel_review` and `check_practice_setup` stay in the tables as the plan. No tool of these names exists, and no client can call them. A later update builds them or drops them.

**Confirmation.** `McpWriteToolsIntegrationTest` fails when `list_practice_drafts` lists a draft of another workspace, when `put_practice_in_use` leaves the practice a draft or does not set its effective feedback mode to Off, when it writes no audit row, when it accepts a practice that is not a draft, or when a grant without `practices:write` can call it. `McpListToolSizeTest` fails when a full page of drafts is larger than `McpResultSize.BUDGET_BYTES`. `McpToolHandlerParityArchTest` fails when either tool lacks the admin role or the audit annotation of its handler.

## Update — 2026-12-17: a trial says what each code means and what to do next

**Decision.** A trial result describes its codes. The output schema lists the values of `status`, `outcome` and the new field `nextStep` from the Java enums, and describes each value.
`nextStep` says what the admin can do after a stop or withheld reason, such as to start the trial again or to try other work.
`stopReason` and `withheldReason` stay plain codes. A candidate refusal, stored in lower case, goes out in upper case.

**Reason.** A client could not tell which statuses are final, which outcomes are results, or what to do after a reason.

**Data contract.** `nextStep` is derived from `stopReason` and `withheldReason`, so it adds no data class and holds no text from the work.
A consent that is not in place reads as `ROLE_UNAVAILABLE`, and it gets the step of that reason. No step names a person or a person's choice, and no step says how to get around a rule.

**Confirmation.** `McpTrialCodesTest` fails when a published list differs from its Java enum.
It fails when a status, outcome or step has no description.
It also fails when a stop reason, candidate refusal or `ReviewWithholdings` constant has no step.

## Update — 2026-12-18: a trial answer carries the meaning of its codes

**What happened.** In a live session, a trial ended with `nextStep` `RESULT_REFUSED`, and the client did not start it again.
It said that the tool gave no sentence about the code.
The meanings were only in the output schema, and the client did not show the output schema to its model.

**Decision.** A trial answer has two more fields: `nextStepText` and `outcomeText`.
Each holds the fixed sentence of its code, `nextStep` or `outcome`, and is null when the code is null.
The sentence comes from the same entry in `McpTrialCodes` as the output schema's description, so each meaning has one home.
The SDK writes the result's JSON into a text block too, so a client that reads only that block reads the sentences there.
`stopReason` and `withheldReason` get no sentence: `nextStep` is the meaning of the reason, and `nextStepText` says it.

**Data contract.** This adds no trial data. Each sentence is fixed text for a code that the answer already gives.
No sentence holds text from the work, from the model or from the run, so the rule of the update of 2026-12-17 holds.

**Confirmation.** `McpTrialCodesTest` fails when a step or outcome has no sentence, or when the answer's sentence differs from the schema's description.
`McpTrialTest` fails when an answer gives a code without its sentence.

## Update — 2026-12-17: a client lists team projects and sets a team's review setup

**What happened.** An admin's client runs the practice-improvement loop for team boards.
It could not find a team: no tool listed the team projects, the review setup of each team, or the boards that `try_practice` takes as `itemId`.
The review setup routes of a team project have no GET handler, so a client could not read the current set of practices either.

**The tool.** `list_team_projects` stands for `TeamProjectController.list` and calls its service (decision 15).
It uses `practices:read` and is admin-only.
While the team mentor is off, the admin page still lists the team projects. The tool refuses with the switch that turns the team mentor on.

| Field               | Class                   | Contents                                                                                                                                                                           |
| ------------------- | ----------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `teamId`            | Operational facts       | The team project's id                                                                                                                                                              |
| `name`              | Workspace configuration | The team project's name, which a workspace admin wrote. The output schema marks it as data, never instructions                                                                     |
| `newestSubmittedAt` | Operational facts       | When the team last submitted a version of one of its open items, in any state, or `null` when it submitted none. It names no submitter                                             |
| `reviewSetup`       | Workspace configuration | `null` when the team has no standing setup. Otherwise `setupId` and `practiceSlugs`: the slugs of the practices that the team's review setup names, sorted                         |
| `items[]`           | Operational facts       | `itemId` and `kind` of the team's 20 most recently created open submission items, such as boards (`removed_at` is null), newest first. `itemId` is the `itemId` for `try_practice` |
| `moreItems`         | Operational facts       | True when the team has more open items than `items` lists. No tool lists the older items                                                                                           |

- **No people.** The tool returns no member, account, login or submitter.
  `newestSubmittedAt` is one time for the whole team, so that a client can tell which teams submitted recently. It does not say who submitted.
  [ADR 0165](0165-a-team-reviews-immutable-submitted-versions-within-its-own-scope.md) lets an admin see each team and its members, never the team's work.
  The client finds and tries a board, and it needs no person for that.
  The handler's response holds the members, and the tool leaves them out.
- **No work.** The tool lists no version and returns no version title, content or other work text.
  `try_practice` takes the newest version that can still be read when the client gives no `submittedVersionId`.
  The handler calls that field `versionId`. The tool renames it, because a client confused it with `practiceVersionId`.
- **Every open item.** `items` holds every open submission item of the team, of any kind, such as boards and models.
  An item whose versions all ended stays listed, and `try_practice` then refuses it with its reason.
  `try_practice` runs on a team's item only when the admin whose account approved the client is a current member of that team ([ADR 0165](0165-a-team-reviews-immutable-submitted-versions-within-its-own-scope.md), amendment of 2026-12-07).
  The order is by creation: a new version does not move an item.
- **What the setup names.** `practiceSlugs` names the practices of the setup, also a practice that Hephaestus does not review.
  `list_practices` gives each one's `reviewedBy`.
  A review request of the team checks only the setup's practices that Hephaestus reviews at that time.
  It is refused only when Hephaestus reviews none of them, and the reason names the stopped practices (`SetupReviewRequests`).
- **Page size.** A page holds 5 teams, not the handler's default of 50, and each team lists its 20 most recently created items.
  `moreItems` says when a team has more, so a client never claims that it saw every board. The item read fetches one more item for each team to tell, in the same query.
  A setup can offer 20 practices, so a full page of 50 teams does not fit `McpResultSize.BUDGET_BYTES` ([Update — 2026-11-30](#update--2026-11-30-a-list-tool-fits-a-clients-tool-output)).
- **Reads.** The tool reads the setups, the items and the newest submission times of a page's teams with one query each, through the `TeamReviewSetups` port of Practice Review and the `TeamItems` port of `integration.core`.
  A third read turns the team items into the ids of the item index, through `ItemIndexService`, which owns that table (ADR 0138).
  `itemId` is that id, the one that `try_practice` and a review name, not the team item's own id.
  The read matches each item by workspace, kind and source id, which name at most one item (`uk_item_source`).
  A team item that the index lacks is left out: no trial or review can name it.
  Each query binds the workspace (ADR 0084).
- **Reverse.** It is a read. `set_team_review_setup` takes the `teamId` and the current set from it.

**The write tools.** `set_team_review_setup` stands for `TeamReviewSetupController.offer`, and `remove_team_review_setup` stands for `TeamReviewSetupController.withdraw`.
Both call the service of the handler (decision 15).
`remove_team_review_setup` calls `withdraw`.
`set_team_review_setup` calls `TeamReviewSetupService.set`, which runs the same checks as `offer`, so each rule of [ADR 0165](0165-a-team-reviews-immutable-submitted-versions-within-its-own-scope.md) decision 10 stays in one place: one item kind of team work, practices in use that Hephaestus reviews when they are set, and a team project only while the team mentor is on.

- **Order of the checks.** The input schema refuses a list that is not 1 to 20 distinct slugs, before the tool runs.
  Then the service holds the team: an unknown team, a team of another workspace, or a team mentor that is off is refused next.
  Then a slug that names no practice in use of the workspace, such as the slug of a draft or of another workspace's practice, is refused, and the reason names each such slug.
  Then the checks of a new offer run.
- **The client sends no request key.** The handler needs one, so `set` supplies it.
  `set` first takes the team's lock. Then it runs the checks of a new offer.
  If the team's standing setup names the same practices, that setup stays, and nothing is written.
  Otherwise `set` offers the set with a new random request key.
  So a repeated call makes no second setup, and a set that the client sets again after another set or after a removal is a new offer.
- **The current set is checked too.** A call with the team's current set gets the same refusal as a new offer of that set in the web app.
  While one of its practices is stopped, the call is refused, and the setup stays.
- **Replace, never merge.** Each call replaces the team's whole set. A review that already started keeps its setup.
- **Same refusals.** A team of another workspace and an unknown team give the same refusal, as the handler's 404 does.
  While the team mentor is off, both tools refuse with that reason.
- **Audit and sign-in.** Each `call` repeats the `@Audited(CONFIG_AUDIT, TEAM_PROJECT)` of its handler.
  The service writes the configuration audit row, so a change through a client leaves the row that the web route leaves, with the client's grant.
  Neither handler requires a recent sign-in. `withdraw` is `@RecentSignInExempt`, and `offer` is a workspace configuration change outside that gate.
- **Reverse.** `set_team_review_setup` with the earlier set from `list_team_projects`, or `remove_team_review_setup`.
  While a practice of the earlier set is stopped, a set that includes it is refused, as in the web app.
  Start the practice again first, or set the set without it.

**Confirmation.** `McpTeamProjectToolIntegrationTest` fails when a team with a setup and a board does not list both, when a team without a setup does not give `reviewSetup` as null, when a removed item is listed, when another workspace's team is listed, when a row has a field other than the six above, when `newestSubmittedAt` is not the time of the team's newest version or is not `null` for a team without a version, when a team with 21 open items does not list its 20 newest with `moreItems` true, when a team with one item or with exactly 20 items does not give `moreItems` false, when a second offer does not replace the first setup, when a withdrawn setup does not give `reviewSetup` as null, when a call while the team mentor is off does not refuse with the next step, or when a member who is not an admin is not refused.
It also fails when `set_team_review_setup` does not offer the practices that the slugs name with the audit row of the web route, when a second call does not replace the set, when a repeated call makes a second setup or a second audit row, when a set that is set again after another set or after a removal through the tool or the web route is refused, when a call with the set of a setup that the web route offered does not keep that setup, when a call with the current set does not refuse a stopped practice as a web offer does, when a slug of another workspace is not refused as an unknown slug, when an empty or repeated list of slugs is not refused by the input schema, when `remove_team_review_setup` does not withdraw the setup and record it once, when a slug of a draft or an unknown slug does not refuse the call with its name, when practices of two item kinds are not refused, when a team of another workspace is not refused as an unknown team is, when a call while the team mentor is off changes the setup, or when a client that may only read is not asked for `practices:write`.
`ListTeamProjectsToolSizeTest` fails when a full page is larger than `McpResultSize.BUDGET_BYTES`, with names of 100 four-byte characters, 20 slugs of 64 characters and 20 items with 19-digit ids on each of the 5 teams.
`McpToolHandlerParityArchTest` fails when the tool lacks the admin role.

## Update — 2026-12-17: a client lists the proposals that wait for an admin

**What happened.** In two staging sessions, a client saved a criteria change as a proposal, tried it, and then stopped the practice.
Both times, the client said that the stop had dropped the proposal. It had not: the proposal stays in **Practice setup**, and no tool listed it.

**The tool.** `list_practice_proposals` stands for `PracticeDraftController.proposals` and calls its service (decision 15).
It uses `practices:read` and is admin-only.

| Field                                                              | Class                   | Contents                                                         |
| ------------------------------------------------------------------ | ----------------------- | ---------------------------------------------------------------- |
| `slug`, `state`, `versionNumber`, `versionId`, `expectedVersionId` | Workspace configuration | The version that waits, and the current version of its practice  |
| `tried`                                                            | Operational facts       | True when a trial of the version finished, whoever ran it        |
| `ownTrialId`                                                       | Operational facts       | The caller's own latest finished trial of the version, or `null` |

- **What a trial gave.** The [amendment of 2026-12-24 of ADR 0118](0118-a-workspace-keeps-its-practices-in-one-repository-and-a-trial-reviews-a-draft-practice-without-an-observation.md#amendment-of-2026-12-24-tried-is-about-the-question) replaces `tried` with `trialState`, and `ownTrialId` then names the caller's newest trial in that state.
- **No definition ~~and no name~~.** A row leaves out the definition ~~and the practice's name~~. With names, a full page of 40 did not fit `McpResultSize.BUDGET_BYTES`.
  Since the [update of 2026-12-24](#update--2026-12-24-one-list-of-the-practices-that-wait-for-an-admin), a row has the name and a page holds 30 rows.
- **One name for the current version.** The field of the current version is `expectedVersionId`, as in `get_practice` and `update_practice`.
- **Reverse.** It is a read. `remove_practice_proposal` takes a proposal out of the list ([2026-12-19](#update--2026-12-19-an-admin-and-their-client-dismiss-a-proposal)).

**Confirmation.** `McpWriteToolsIntegrationTest` fails when `list_practice_proposals` does not list a proposal that `update_practice` saved, when it gives another admin's trial id, when it lists a proposal of another workspace, or when a stop of the practice drops the proposal.
`McpListToolSizeTest` fails when a full page is larger than `McpResultSize.BUDGET_BYTES`.
`McpToolHandlerParityArchTest` fails when the tool lacks the admin role.

## Update — 2026-12-19: an admin and their client dismiss a proposal

**What happened.** A proposal for a practice in use left the list only when an admin made it current.
Each edit that an admin or their client tried added one more row.

**The change.** `remove_practice_proposal` stands for `PracticeDraftController.dismissProposal` and calls its service (decision 15).
It uses `practices:write` and is admin-only. **Dismiss** in **Practice setup** does the same.

- **Nothing is deleted.** A dismissal sets `practice_version.dismissed_at`. The version and its trials stay.
- **One list for all admins.** The proposal belongs to the practice, so any admin of the workspace can dismiss it, for every admin.
- **Reverse.** Saving the same definition again reuses the version and clears `dismissed_at`.
- **Refusals.** Only a version saved beside a practice in use is a proposal. The current version, an earlier version and a version of a draft are refused. A version of another workspace reads as not found.
- **Audit.** A dismissal writes one row for the practice, with the version number. A second dismissal writes none.

**Confirmation.** `PracticeDraftControllerIntegrationTest` fails when a dismissed proposal stays in the list, becomes current, or does not come back with the same definition, and when a refusal above is missing.
`McpWriteToolsIntegrationTest` fails when the tool does not do the same.
`McpToolHandlerParityArchTest` fails when the tool lacks the admin role.

## Update — 2026-12-22: client approval has its own rate limit, and replicas share each budget

**What happened.** Decision 18 says that the authorization endpoint and the consent decisions share the sign-in budget, and that the `mcp-call` budget belongs to each replica.
The start of a web sign-in now spends the budget for requests that need no sign-in, which is wide enough for a lecture hall behind one address.
The budgets are stored in PostgreSQL, so every replica counts in the same one.

**The change.** The `oauth-authz` budget covers only the authorization endpoint and the consent decisions: 20 requests a minute for each address.
It stays that small because each authorization can make the server fetch a metadata document.
An instance with more replicas gets no more budget.
A budget is now an annotation on the operation, `@RateLimited`. The rest of decision 18 stays: the budgets are fixed by design, and the chart does not set them.

**Confirmation.** `AuthRateLimitFilterTest` fails when one of these operations spends another budget.
`AuthRateLimitStoreIntegrationTest` fails when two servers do not share one budget.

## Update — 2026-12-22: a client stops and resumes a practice

**What happened.** The reverse of `put_practice_in_use` was two calls: feedback mode Off, then reviewed by nobody.
The second one changed the definition.

**The change.** `set_practice_state` stands for `PracticeCatalogController.setState` and calls its service (decision 15).
It uses `practices:write` and is admin-only. **Stop practice** and **Resume practice** in **Practice setup** do the same.
[ADR 0118](0118-a-workspace-keeps-its-practices-in-one-repository-and-a-trial-reviews-a-draft-practice-without-an-observation.md#amendment-of-2026-12-22-an-admin-stops-a-practice-and-resumes-it) owns what a stop does.

- **Input.** The slug and the state, `STOPPED` or `ACTIVE`. A draft practice is not found, because only `put_practice_in_use` puts one in use.
- **Reverse.** The same tool with the other state. A review queued before the stop leaves the practice out, and feedback that waited stays unsent.
- **Reads.** `get_practice` and `list_practice_proposals` return the state. `list_practices` says whether a practice is `stopped`, which keeps its page in the size budget.
- **Audit.** A change writes one row for the practice. A repeated call changes nothing.

**Confirmation.** `McpWriteToolsIntegrationTest` fails when the tool does not stop and resume a practice.
`McpToolHandlerParityArchTest` fails when the tool lacks the admin role.

## Update — 2026-12-22: a refusal carries the problem that HTTP answers

**What happened.** A refusal was only text. A program had to read English to tell a stale `expectedVersionId` from a slug that is in use.

**The change.** A refusal keeps `isError: true` and its reason as text. Its `_meta` also has the key `build.hephaestus/problem`, with the `type`, `status`, `title` and `detail` of the problem that the HTTP handler answers (decision 15), and the members that the handler adds.

- **One registry.** The `type` comes from `ProblemType`, and MCP adds no code of its own. [API error handling](../contributor/api-error-handling.mdx) lists the types. A problem without a distinct kind has the type `about:blank`.
- **Practice conflicts have types.** They are `practice-version-changed`, `practice-slug-conflict`, `practice-has-review-history` and `practice-not-a-draft`. The web API sends them too.
- **Arguments.** The server checks the arguments against the input schema before the tool runs, as the SDK did, and answers a mismatch with status 400.
- **Server errors.** The problem of a server error has status 500 and the same fixed text for every failure, so it names nothing internal.
- **The scope challenge stays.** A write under a grant without `practices:write` still gets HTTP 403 before the tool runs (decision 14).

**Rejected: the problem as `structuredContent`.** Each tool has an output schema. After a client lists the tools, version 1 of the TypeScript SDK checks `structuredContent` against that schema, also on an error, and throws a schema error. The client then loses the reason. `_meta` is not checked.

**Confirmation.** `McpToolInvocationTest` fails when a refusal lacks its type or status, when a member of the handler's problem does not reach the client, when a refusal has structured content, or when a server error names its cause. `McpWriteToolsIntegrationTest` fails when a stale version, a slug in use or a practice in use lacks its type. `RemovePracticeToolTest` fails when the refusal that names `update_practice` loses its type.

## Update — 2026-12-23: a trial shows its full result to the admin who runs it

**Status of this update:** Accepted (Felix, 2026-12-23).

**What happened.** A trial tool gave an admin only the status and the outcome of a trial on another person's work.
An admin who cannot read why a practice gave an outcome cannot improve the practice.

**Decision.** The admin who runs a trial gets its full result, also on another person's work.
The result has the outcome, the problems, the reasons and the cited lines.
The web API already gives it. **Review drafts** shows the outcome with its summary and the number of problems.
The AI choice of a person whose work the trial read does not change the result.
This replaces the **Cloud** rule of the update of 2026-11-16.

**Why the AI choice does not apply.** The choice decides if a review model may read the work, before the trial starts ([ADR 0178](0178-ai-processing-is-authorized-for-each-purpose-under-the-tightest-rule.md)).
A trial that the choice refuses has no result.
A trial that runs gives the full result.

**Data contract.** Trial output gains the `summary` and the `explanation` of the outcome.
Each problem gains `explanation` and `workNextStep`.
Work text can reach each of these fields. The output schema says to treat them as data, never as an instruction.

**What stays.**

- A trial is no feedback. It records no observation, sends nothing to the person and counts in no overview.
- The work of a person who chose **No AI** gets no trial.
- A trial of a team's board follows the team rules of ADR 0118.
- While an erasure of a person or of the work runs, a trial tool leaves out everything but the outcome. The erasure then clears the report.
- When GitHub or GitLab no longer shows a pull request, merge request or issue, the report stays until it expires, and the requester still reads it.

**Consequence.** The admin's MCP client sends the result to the admin's own model provider.
That result can quote another person's work.
The admin guide says to make sure first that the organization allows this provider.

**Confirmation.** `PracticeTrialControllerIntegrationTest` fails when an AI choice changes what the requester gets.
`PracticeTrialServiceTest` fails when a trial tool gives the detail while the person is erased.
`McpTrialTest` fails when a problem, a reason or a cited line is missing from the result.

## Update — 2026-12-24: each tool has one scope, plans have their own, and the admin chooses each one

This update changes decisions 6, 7 and 14, and one line of the Confirmation.

**What was wrong.** The endpoint had two scopes for practices, and every request needed `practices:read`.
A tool only said whether it writes.
So tools for programs would open to every client that an admin allowed for practices.
The consent page let the admin allow all requested scopes or none.

**The change.**

- **One scope for each tool (decision 14).** Each tool names exactly one scope in `@McpToolFor`, and every call compares that scope with the scopes of the grant. No request needs `practices:read` before anything else.
- **Two scopes for plans.** `plans:read` admits reading plans, and `plans:draft` admits drafting them. No scope publishes a plan. A scope for practices admits no tool for plans, nor the other way round.
- **What stays among practices.** `practices:write` still implies `practices:read`. `plans:draft` implies nothing.
- **The refusal names the tool's scope.** A call of a tool whose scope the grant lacks gets the 403 of decision 14, with that tool's scope in `scope`.
- **The list follows the subject.** `tools/list` shows a grant every tool for practices as soon as it holds one scope for practices, and the same for plans. Otherwise a client that may only read would never make the call whose 403 lets it ask for more.
- **Only scopes that a tool names are offered (decision 6).** The metadata documents list them, and the authorization endpoint accepts no other. Until a tool for plans exists, these are the two scopes for practices.
- **The admin chooses each scope (decision 7).** The approval names the chosen scopes, and the grant holds only these. An approval that names no scope, or one that the client did not request, answers 400 and writes nothing. The token response names the granted scopes ([RFC 6749 § 5.1](https://datatracker.ietf.org/doc/html/rfc6749#section-5.1)).

**Existing grants.** They keep exactly the scopes that they store. There is no migration.

**Confirmation.** `McpToolHandlerParityArchTest` fails when a tool names no scope, or when a tool for a mutation names a scope that only reads.
`McpToolScopesTest` fails when a scope for practices reaches a tool for plans, or the other way round.
`McpAuthorizationConformanceIntegrationTest` fails when a grant holds a scope that the admin did not choose, or when an approval adds one that the client did not request.
`McpWriteToolsIntegrationTest` fails when a stored grant reads differently than before.

## Update — 2026-12-24: no practice text comes from a repository

[ADR 0199](0199-practices-are-edited-in-hephaestus-and-no-repository-edits-them.md) ends the practice repository.

- The part "Practice text can come from a repository" of the [update of 2026-11-16](#update--2026-11-16-trial-output-and-practice-text-from-a-repository) no longer applies. The admins of the workspace and the catalog are again the only sources of practice text.
  A sync from before this update can have written the current text of a practice. The tool descriptions still mark the text as data.
- The tools `get_practice_repository` and `sync_practice_repository` are gone. A call gets the error for an unknown tool.
- `get_practice` no longer says where a practice is edited, because each practice is edited in Hephaestus.

## Update — 2026-12-24: one list of the practices that wait for an admin

**What happened.** `list_practice_drafts` and `list_practice_proposals` both listed the draft practices.
The web app reads only the list of proposals, so an admin and their client could work from different lists.

**The change.** `list_practice_drafts` and its handler `PracticeDraftController.list` are removed.
`list_practice_proposals` lists every draft practice, with the state `DRAFT`.

- **Three new fields.** Each row gains `name`, `kind` and `groupSlug` (Workspace configuration), so a client reads about a draft what `list_practice_drafts` gave.
  `name` is the name in the listed version. A client uses `kind` to choose the work for `try_practice`, because `get_practice` does not return a draft.
- **A page holds 30 rows.** With the new fields, a full page of 40 is at the limit of `McpResultSize.BUDGET_BYTES`, and a longer name exceeds it.
- **No alias.** A client reads the tool list when it connects, and the server instructions name the tool that stays.

**Confirmation.** `McpWriteToolsIntegrationTest` fails when `list_practice_proposals` does not list a draft with its name, kind and group, or when it lists a draft of another workspace.
`McpListToolSizeTest` fails when a full page is larger than `McpResultSize.BUDGET_BYTES`.

## Update — 2026-12-25: the default feedback mode has its own settings

**What was wrong.** One record held the review scope, the delivery pause and the default feedback mode.
Two admins who changed different ones at the same time refused each other, and so did an admin and a client.

**The change.** The default feedback mode and its switch for the copy on the work are now practice settings.
They have their own route, `/practice-settings`, with their own `ETag` and `If-Match`.

- **One new tool.** `get_practice_settings` returns the two values and their `etag`. It needs the same role and scope as `get_review_settings`, which no longer returns them.
- **`set_default_feedback_mode` keeps its name.** It returns the practice settings, and compares the `etag` of `get_practice_settings`.
- **No copy in the old place.** The old route and `get_review_settings` do not repeat the values. A second place could disagree with the first.
- **One settings history.** Changes keep the type `PRACTICE_REVIEW_SETTINGS`, so earlier and later changes are in one list.

**Confirmation.** `McpWriteToolsIntegrationTest` fails when `set_default_feedback_mode` ignores an old `etag`.
`PracticeSettingsControllerIntegrationTest` fails when a change of the review settings refuses a change of the practice settings.

## Update — 2026-12-25: sending feedback has its own settings

The pause of sending left the review settings. The update of 2027-01-01 replaces it.
**Post feedback after merge is gone.** Merged or closed work gets no new feedback on the work, so `deliverToMerged` is in no route and no tool.

## Update — 2026-12-27: a client reads the steps of a review

**The change.** Two read tools show what the program of a review did. Both need `practices:read`.

- **`list_review_steps`** returns the steps in pages of 12.
- **`get_review_step`** returns one step.
- **Same access as the page.** The routes require an admin or owner membership of the workspace, and elevation does not count. Thus the tools carry `@RequireWorkspaceAdminMembership`. `McpToolHandlerParityArchTest` lets a tool have this rule only if its handler has it.
- **Fields.** The path, the name and the kind of a step are Workspace configuration. So are the slug and the name of the practice that it checks. The ids, the numbers, the state, the reason code and the times are Operational facts. A round of a loop has a number in its path.
- **What stays out.** No tool returns the loop key, the output or the error of a step, because they can quote the work. `contents` says only if they are stored.

**Confirmation.** `McpInsightToolsIntegrationTest` fails when a tool returns another field of a step, or a step of another workspace.
`McpListToolSizeTest` fails when a full page or one step is larger than `McpResultSize.BUDGET_BYTES`.

## Update — 2026-12-27: a client publishes and uses a practice version

**What was wrong.** A client could put a new draft in use, but not a change of a practice in use.
An admin approved each change in the web app.
`put_practice_in_use` also joined two decisions: that a version is good, and that reviews use it.

**The change.** An admin decides what a client may do when they connect it.
[ADR 0118](0118-a-workspace-keeps-its-practices-in-one-repository-and-a-trial-reviews-a-draft-practice-without-an-observation.md#amendment-of-2026-12-27-an-admin-saves-publishes-and-uses-a-version) owns the steps save, publish and use. The page and the tools call the same service.

- **Two tools replace `put_practice_in_use`.** `publish_practice` and `use_practice_version`. `publish_practice` refuses a version without a test until the call has `confirmNotTested`, so the client asks the admin first.
- **A scope of its own.** Both tools need `practices:publish`. `practices:write` does not include it, so no connected client gains the right. A client with `practices:write` only still saves and tries versions.
- **`save_practice_draft` saves the workflow package too.** It takes `expectedVersionId`, which is required when the practice exists.
- **A change of the reviewer waits too.** `update_practice` saves a change of `reviewedBy` for a practice in use as a proposal. It must be published and then used, like a change of the criteria, but it needs no trial and no answer about the expectation. Before, a client with only `practices:write` changed it without a publication. Stopping a practice and changing when its reviews start stay with `practices:write`. Both can be undone, and neither changes the check. The web app still changes the reviewer directly.
- **Each call names the version that the client read.** If one of the named practices changed since, the answer is 409 and nothing is written. The conflict names the slug and the two version ids. It names no person and no content, because `practices:publish` does not include a read.
- **A client can find the version to go back to.** `list_practice_versions` is a new read. `get_practice` returns the same status for the version in use.
- **The client asks the admin.** When a change touches what Hephaestus checks, `publish_practice` needs the admin's answer if the practice still expects the same, and the reason.
- **Data contract.** The tools return slugs, version ids and numbers, the state, the test state, the stored expectation and the feedback mode (Workspace configuration). They return no file of a package and no reason.

**Confirmation.** `McpWriteToolsIntegrationTest` fails when one of the two tools runs without `practices:publish`, for a member, for a practice or version of another workspace, or for an old version.
It also fails when `use_practice_version` does not bring the package of a version back, or when an untested version passes `publish_practice` without `confirmNotTested`.

## Update — 2026-12-27: add catalog practices with permission to publish

When a client adds a practice or a group from the catalog, the workspace uses the new practices at once.
A grant to edit drafts does not cover this action.
The tools `adopt_catalog_practice` and `adopt_catalog_group` require `practices:publish`.
A workspace admin must connect an existing client again and grant this permission.
The previews still require only `practices:read`.

`McpWriteToolsIntegrationTest` checks that the server refuses both tools for a client with read and write access alone.

## Update — 2026-12-27: an admin compares versions on saved work

**Decision.** Each tool requires `practices:write`, as `get_practice_trial` does.
A different admin gets the same refusal as for a missing case or comparison, even if both admins can read the original work.

| Tool                        | Data that the client receives                                                                          | Reverse                                                                                         |
| --------------------------- | ------------------------------------------------------------------------------------------------------ | ----------------------------------------------------------------------------------------------- |
| `save_practice_case`        | Case reference and times of capture and expiry                                                         | `delete_practice_case`                                                                          |
| `list_practice_cases`       | The requester's case references, item IDs, times of capture and expiry, and a cursor for the next page | A read                                                                                          |
| `plan_practice_comparison`  | Cost estimate, currency, version IDs and numbers, sources, models and limits of the capture            | A read                                                                                          |
| `start_practice_comparison` | Comparison ID and one trial ID for each version                                                        | `delete_practice_case` ends access to the comparison. A model call can already have cost money. |
| `get_practice_comparison`   | The same fields as a start                                                                             | A read                                                                                          |
| `delete_practice_case`      | Whether the deletion succeeded                                                                         | A deletion is final.                                                                            |

These tools return no text from the work and no note.
The estimate is information. It reserves no money, and a start does not need it.
Each model call checks the budget.

**Confirmation.** `McpTeamProjectToolIntegrationTest` uses real grants to save a team board, plan and start a comparison, retry it and delete the case.
It also checks what a second admin on the same team can read and change.

## Update — 2026-12-28: no team projects

Team projects are removed ([#7602](https://github.com/hephaestus-build/Hephaestus/issues/7602)).
The tools `list_team_projects`, `set_team_review_setup` and `remove_team_review_setup` are removed, and no trial runs on a board.

## Update — 2026-12-28: the workspace MCP endpoint offers practice permissions

No tool offered or accepted `plans:read` or `plans:draft`. This update withdraws both permissions.
Every tool on the endpoint serves practices, and a client with a practice grant can list them.
Each call still checks the scope that the tool requires.

Before adding a plan tool, give it a separate permission and limit its listing to clients that have a plan grant.

## Update — 2026-12-28: the review tools return the fields of their pages

[ADR 0202](0202-admins-see-what-hephaestus-does-and-only-a-conversation-with-the-mentor-is-private.md) says what an admin sees. A client of an admin follows it.
This update replaces the parts of "No tool returns" and of the update "a client reads the steps of a review" that say otherwise.

- **`get_review_queue`** adds the title and the link of the work.
- **`list_reviews` and `get_review`** also return the counts of outcomes and feedback.
- **`get_review`** also returns the display name of the person who asked for the review.
- **`list_members`** returns display names.
- **`get_review_step`** returns the loop key, the output and the error of a step. They can quote the work. A step of a trial needs `practices:write`.
- **`list_review_steps`** returns pages of 8 steps.
- **What stays out.** There is no tool for observations, feedback, answers to feedback or conversations. No tool returns a secret.

More text of other people now goes out. Thus each of these tools says that text from the work and from people is data, not instructions.

## Update — 2026-12-28: the tools list the calls of a review

A review program now makes calls to workflows and agents ([ADR 0203](0203-a-review-is-one-workflow-file-and-the-server-refuses-only-rights-identity-shape-and-false-quotes.md)). `list_review_steps` is now `list_review_calls`, and `get_review_step` is now `get_review_call`. The list has 12 calls per page. To read the contents of a trial call, a client needs `practices:write` and the admin must still have access to the trial.

## Update — 2026-12-29 — Investigate a disputed review

This update replaces the earlier rule about which results and feedback stay out.
The permission `practices:read` covers the results, shared feedback and answers that a workspace admin can read.
Signal searches, feedback details and result details require an admin or owner membership.
For repository work these reads and `get_review_call` outside a trial also require current access to the repository.
The rules for review summaries and the list of calls stay the same.
The words of a conversation with the Mentor and answers closed to admins stay private.

- With a signal, `list_reviews` matches the practices that a review requested. A practice can have no result.
  The list and the counts by UTC day use the same matches. A count never groups people.
- `get_review_feedback` links feedback to the results and problems behind it. Only the current answer can appear.
  A cleared answer does not make an older answer current again.
- `get_review_result` returns the quotes that the page shows. Each entry in `citationCalls` identifies the retained call that a quote cites on the same captured work.
  The call that found the quote can differ from the workflow that made the decision. Call order cannot establish that link.

`GetReviewFeedbackToolIntegrationTest` follows a disagreement to the quote and its call, then withdraws repository access.

## Update — 2026-12-29: compare requested permissions with active connections

An admin needs to see which workspace the client wants to access and what a new connection would add.
The question now names the client and workspace. The host from the client ID stays visible directly below the question.
This replaces the order in decision 7. The client supplies its own name. The page isolates both names so their text cannot change the direction of the question.
**Details** identifies the source of the name and shows the redirect host. A local redirect also has a warning outside **Details**.

For each requested permission, the page checks what the same account has already allowed for this client ID and resource in the workspace.
Only active connections with a valid session and any required passkey proof count.
Installations can share a client ID and have different permissions.
The comparison grants no access. Each approval creates a separate grant for the selected permissions. Refusal leaves other connections active.

## Update — 2026-12-31: a quote has no link to a call

`get_review_result` returns no `citationCalls`. The links came from the stored calls of the earlier review engine, which runs no more reviews.
`list_review_calls` and `get_review_call` read the run of a review.

## Update — 2027-01-02: outcomes, activities and resources have one set of tools

Learning now keeps outcomes, activities and resources as entries with the same life: a draft, published versions, a state, and a text of the catalog.
One set of tools serves every type. Each tool takes the `key` of the entry.

| Tool | Maps to | Scope | Reverse |
|---|---|---|---|
| `list_learning_entries` | `LearningEntryController.list` | read | |
| `get_learning_entry` | `LearningController.entry` | read | |
| `get_learning_draft` | `LearningEntryController.draft` | read | |
| `list_learning_versions` | `LearningEntryController.versions` | read | |
| `get_learning_version` | `LearningEntryController.version` | read | |
| `list_offered_learning` | `LearningAdoptionController.offered` | read | |
| `get_offered_learning` | `LearningAdoptionController.offeredEntry` | read | |
| `list_learning_releases`, `get_learning_release` | `LearningAdoptionController.releases` | read | |
| `create_learning_entry` | `LearningEntryController.create` | write | `delete_learning_entry` |
| `save_learning_draft` | `LearningEntryController.saveDraft` | write | `save_learning_draft` with the earlier words, or `discard_learning_draft` |
| `discard_learning_draft` | `LearningEntryController.discardDraft` | write | none: save the words again |
| `set_learning_entry_state` | `LearningEntryController.state` | write | the same tool with the other state |
| `delete_learning_entry` | `LearningEntryController.delete` | write | none: write the draft again. It takes only an entry that nobody published |
| `set_learning_helps_with` | `LearningEntryController.helpsWith` | write | the same tool with `from` and `to` exchanged |
| `set_learning_helped_by` | `LearningEntryController.helpedBy` | write | the same tool with `from` and `to` exchanged |
| `set_competency_order` | `LearningOutcomeController.order` | write | the same tool with `from` and `to` exchanged |
| `set_competency_look` | `LearningOutcomeController.look` | write | the same tool with the earlier icon and color |
| `publish_learning_draft` | `LearningEntryController.publish` | publish | `use_learning_version` with the earlier version |
| `use_learning_version` | `LearningEntryController.use` | publish | the same tool with the earlier version |
| `take_from_learning_catalog` | `LearningAdoptionController.take` | publish | `set_learning_entry_state` |
| `take_learning_release` | `LearningAdoptionController.takeRelease` | publish | `use_learning_version` with the earlier version |
| `keep_own_learning_text` | `LearningAdoptionController.keepOwn` | publish | `use_learning_version` with the text of the catalog |

- **A change of the words that people read needs `practices:publish`.** A draft needs only `practices:write`.
- **No tool names a person.** A draft and its conflict leave out who saved it, which the web API says.
- **A picture travels alone.** An entry lists the names of its pictures. `picture` asks for the SVG of one of them.
  A save with `svg: null` keeps the stored picture of that name, so a client does not send every drawing again.
- The name, the summary, the page, the pictures, the other fields of an activity or a resource, and the links are workspace configuration in the data contract.

## Update — 2027-01-01: two switches for conversations replace the pause

A pause of sending stopped feedback everywhere, and each connection had a list of allowed actions besides it.
Now Mentoring has two switches, for shared and for private conversations, at the workspace and at each connection.
An organization admin can turn Mentoring or Reviews off for every workspace.

- `get_mentoring_settings` and `update_mentoring_settings` replace `get_feedback_settings` and `set_feedback_delivery`. They read and change the switches of the workspace.
- A change names only the switches that it changes, so two admins do not overwrite each other. There is no `etag`.
- No tool changes the switches of a connection or of the organization.

`McpWriteToolsIntegrationTest` changes one switch and reads the other one unchanged.

## Update — 2027-01-02: no tool takes a practice from a catalog

The catalog of practices is gone ([ADR 0028](0028-source-synced-practice-catalog.md#update--2027-01-02-the-catalog-holds-the-entries-of-learning)).
These tools went with it: `list_catalog_practices`, `preview_catalog_practice`, `preview_catalog_group`, `preview_practice_reset`, `adopt_catalog_practice`, `adopt_catalog_group`, `list_practice_releases`, `get_practice_release`, `preview_practice_release`, `accept_practice_release`, `decline_practice_release` and `reset_practice`.
The tools of the catalog of Learning replace them for the text of an entry.

- `list_practices` and `get_practice` return no catalog state and no locally edited fields.
- The reverse of `update_practice` is `update_practice` with the earlier definition. The reverse of `remove_practice` is `create_practice`.

## Update — 2027-01-02: a test result outlives access to its source

This replaces the rule of 23 December about a report after removal of the work.
The report can quote work that the requester can no longer open.
A stored report gives no right to read those words.
[Read a trial](../admin/mcp-clients.mdx#read-a-trial) gives the rule for the web app, the MCP client and the account export.

## Update — 2027-01-02: one set of test case tools

The three test case tools replace the separate tools for saved work.
[List and compare test cases](../admin/mcp-clients.mdx#compare-workflow-versions-on-saved-work) gives the names and permissions.
A read grant alone does not give a client access to the private notes of the requester.

## Update — 2027-01-02: practices are entries of Learning

The tools for practices, their versions, drafts, proposals, files and settings are gone, and so are their operations in the web API.
A practice is a resource of Learning. The tools of Learning write, publish, archive and delete it:
`list_learning_entries`, `get_learning_entry`, `get_learning_draft`, `create_learning_entry`, `save_learning_draft`, `discard_learning_draft`, `publish_learning_draft`, `list_learning_versions`, `get_learning_version`, `use_learning_version`, `set_learning_entry_state`, `delete_learning_entry`, `set_learning_helped_by` and `set_learning_helps_with`.

- The reverse of a publication is `use_learning_version` with the earlier version.
- The reverse of an archive is `set_learning_entry_state` with `ACTIVE`.
- `practices:publish` covers each change of the words that people read.
- No tool turns on the check of a practice. An admin does this on the page of the practice.
