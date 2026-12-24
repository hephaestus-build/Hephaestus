# ADR 0169: An MCP client drafts a mentoring plan under its own scopes, and only the browser publishes it

**Status:** Superseded by [0196](0196-a-mentoring-plan-is-shared-and-hephaestus-writes-first-only-after-the-persons-yes.md)
**Date:** 2026-11-29
**Authors:** Felix T.J. Dietrich

**Amends:** [ADR 0110](0110-a-workspace-admins-mcp-client-configures-practices-through-the-workspace-mcp-endpoint.md) (decisions 6 and 7: the scopes listed and the consent page that narrows them; decision 14: the scopes; and the scope checks that today require `practices:read` on every call)

**Builds on:** [ADR 0168](0168-a-mentoring-plan-is-an-optional-intent-with-immutable-versions-that-an-admin-publishes-and-assigns-explicitly.md) (plans, authorities, preview digest), [ADR 0083](0083-each-purpose-uses-one-governed-model-and-every-call-is-counted.md) (purposes and purses), [ADR 0118](0118-a-workspace-keeps-its-practices-in-one-repository-and-a-trial-reviews-a-draft-practice-without-an-observation.md) (a trial records no observation and is reported apart), [ADR 0148](0148-actions-need-an-approval-bound-to-a-digest-and-1-0-reserves-only-their-names.md), [ADR 0160](0160-a-sealed-review-hands-off-to-the-mentor.md) (runs with effects held)

**Relates to:** [ADR 0166](0166-an-editor-host-acts-for-one-team-project-through-a-typed-code-pairing-and-a-team-grant.md) (a team grant reaches no route outside the host API)

## Context

An editor of a mentoring plan (ADR 0168 decision 1) wants an MCP client, such as Claude Code, to help.
The client should read templates and plans, edit the draft, validate it, preview an assignment and Next up, and rehearse the teaching on synthetic data.
It must never publish, assign or reassign.
Everything that it does, the web app does too, through the same handlers.

ADR 0110 has two scopes, `practices:read` and `practices:write` (`McpScope`).
Three places check them today:

- `McpGrantGuard` requires `practices:read` on every call;
- `McpWriteScopeFilter` reads the JSON-RPC body and requires `practices:write` for a write tool;
- `McpServerConfiguration` checks `tool.writes()` against `McpCallGrant.writes`, with the flags `savesNothing` and `needsWriteScope` on `@McpToolFor`.

A request that names no scope gets `practices:read`.
The 401 challenge names no scope, so a standard client asks for every scope in `scopes_supported`, and the consent page approves all of them or none.
Thus, a client cannot hold plan access without practice access, and every practice grant would reach a new tool.

ADR 0110 decision 15 keeps every tool away from a handler that needs a recent sign-in.
ADR 0168 decision 19 puts every confirmation behind such a handler.

## Decision drivers

- **One endpoint, one grant model, one runtime, one editor model.**
- **Parity.** A tool calls the handler that the web app calls. The tool layer adds no rule and drops no rule.
- **Least privilege by tool family.** A grant reaches only the tools that its scopes name.
- **No unattended effect.** Confirmations need the editor in the browser, bound to the exact preview.
- **No private data in a URL.** A selector, an id of a person or a scope, or any person data never goes into a URL, a query string or browser history.
- **Least data.** Configuration and synthetic data only.
- **Spending is explicit.** Only a separately granted scope can start a metered model run.

## Considered options

1. **Plan tools under `practices:write`.** Every practice grant gains plan access without consent. Rejected.
2. **A second MCP endpoint for plans.** A second resource, consent and revocation path. Rejected.
3. **A publish tool under a passkey-backed grant.** The proof is from consent time, up to 90 days earlier. The editor is not present at the publication. Rejected.
4. **A confirmation link that carries the selector and the digest.** The scope selection and the digest land in browser history and in logs. Rejected.
5. **Separate plan scopes, a guard that checks each tool's scope, and a server-owned handoff on a config-only route (chosen).**

## Decision

### Scopes and the guard

1\. **The same endpoint gains three plan scopes.** `POST /api/workspaces/{slug}/mcp`, the same `mcp_client_grant`, consent page and revocation (ADR 0110 decisions 1–17).

| Scope | Admits | Implies |
| --- | --- | --- |
| `plans:preview` | the plan read and preview tools | nothing |
| `plans:draft` | the draft tools | `plans:preview` |
| `plans:rehearse` | the metered rehearsal tools | `plans:preview` |
| `practices:read` | the ADR 0110 read tools, unchanged | nothing |
| `practices:write` | the ADR 0110 write and trial tools, unchanged | `practices:read` |

No scope implies a scope of the other family. `plans:draft` does not imply `plans:rehearse`. The protected resource metadata lists all five.

2\. **Each tool declares exactly one scope, and every check compares it.**

- `@McpToolFor` declares the tool's scope. It replaces `savesNothing` and `needsWriteScope`.
- `McpCallGrant` carries the grant's scope set instead of `writes`.
- `McpGrantGuard`, `McpWriteScopeFilter` and the tool-level check in `McpServerConfiguration` each compare the called tool's scope with that set. No check requires `practices:read` on every call.
- `initialize`, `ping` and `tools/list` need only an active grant. `tools/list` lists only the tools that the grant's scopes admit.
- Plan scopes are listed in the metadata and accepted only while `hephaestus.mentoring-plans.enabled` is on. The guard change itself ships under `hephaestus.mcp.enabled`, because it changes every tool.

2a\. **The consent page narrows the scopes.**

- The page lists each requested scope with its own checkbox and its plain-word text. The grant and the token's `scope` hold only the approved scopes, and the token response names them (RFC 6749 § 3.3).
- When a request names any plan scope, the page selects only `plans:preview` at first. The editor selects any other scope by hand.
- A request that names only practice scopes keeps today's page, with the requested scopes selected.

3\. **Five rules separate the families.**

- **R1.** **A fresh client connects with plan scopes only.** A standard client that asks for every scope in `scopes_supported` gets a grant with only `plans:preview` when the editor keeps the first selection (decision 2a). A request with `scope=plans:preview` gets the same. The default of `practices:read` applies only to a request that names no scope.
- **R2.** **A practice grant cannot use plan tools.** It gets 403 `insufficient_scope` naming the tool's plan scope. No existing grant gains a scope.
- **R3.** **A plan-only grant cannot use the ADR 0110 tools,** including `list_reviews`, `get_review`, `list_members`, `get_review_settings` and `list_repositories`, and every other tool of that ADR. It gets 403 naming the practice scope.
- **R4.** **Preview cannot draft or spend.** A `plans:preview` grant gets 403 with `plans:draft` on a draft tool and with `plans:rehearse` on a rehearsal tool. A refusal writes no row, counts no use and calls no model.
- **R5.** **Step-up is explicit and independent.** A 403 names one scope. A step-up is a new authorization, and it creates a new grant with the scopes that the editor approves on the page. The earlier grant stays until it is revoked or lapses, and its open handoffs stay with it. Consent to one plan scope adds no other scope. The proof runs in one supported real client (Claude Code). If the client does not step up from the challenge, the documented path is a new authorization that names the wider scope, and the proof records which path worked.

4\. **Authority and tenancy stay as decided.** Every plan tool requires the workspace admin role of a real membership (ADR 0110 decisions 8, 10, 11 and 15), which is the editor authority of ADR 0168. A grant reaches one workspace. A demoted admin's next call is refused. A team grant of ADR 0166 reaches no plan route.

5\. **A grant never carries audience authority.** No tool returns a real person's Next up, links or decisions, and no tool records a link, a decision or "Not my project". The audience and the confirmer act only in the web app as themselves.

### Tools

6\. **Each tool maps to one handler of ADR 0168 (`@McpToolFor`).**

| Tool | Scope | Saves | Reverse |
| --- | --- | --- | --- |
| `list_plan_templates`, `get_plan_template` | `plans:preview` | nothing | read |
| `list_plans`, `get_plan` (current version, draft, `expectedDraftVersion`, version numbers and times) | `plans:preview` | nothing | read |
| `list_plan_practice_choices` (slug, name, kind, current version id) | `plans:preview` | nothing | read |
| `export_plan`, `check_plan_files` | `plans:preview` | nothing | read |
| `preview_plan_assignment` (ADR 0168 decisions 16–17) | `plans:draft` | nothing | read |
| `preview_next_up` on a fixture timeline (decision 10) | `plans:preview` | nothing | read |
| `prepare_plan_publication` (decision 8) | `plans:draft` | one handoff row | `cancel_plan_publication` |
| `cancel_plan_publication` | `plans:draft` | ends the handoff | none needed |
| `start_plan_from_template`, `save_plan_draft`, `import_plan_file` | `plans:draft` | the draft | `save_plan_draft` with the earlier files, or `remove_plan_draft` |
| `remove_plan_draft` | `plans:draft` | removes the draft | `save_plan_draft` with the same files |
| `start_plan_rehearsal`, `get_plan_rehearsal` | `plans:rehearse` | a rehearsal run | none needed: it changes no configuration and expires |

- `preview_plan_assignment` returns configuration identifiers of people, so it needs `plans:draft`. The consent text of `plans:draft` says that it lists members (account id, provider login, role) and their repositories, as ADR 0110 decision 7 does for `practices:read`.
- `save_plan_draft` and `import_plan_file` follow the basis rules of ADR 0168 decision 8.
- A save that omits a withheld field (decision 9) keeps that field. A client removes it only by naming its field key for removal. The reverse of a save restores only the fields that the client saw.
- The three confirmations of a draft (ADR 0168 decision 7) are the editor's own acts in the web app. A client can fill the fields only.

7\. **Never a tool:** publish, assign, reassign, unassign, withdraw, reinstate, restore, bind, unbind, exceptions, recipients, links, decisions, a real scope's Next up, receipts with their editor, and the config history. Adding one needs a new ADR.

### Handoff to the browser

8\. **A prepared publication is a short-lived, server-owned handoff that only the editor's browser can apply.**

- `prepare_plan_publication` stores one `plan_publication_handoff` row: the workspace, the plan, the act, the selector as the client sent it, the grant, and the grant's account. The act is one of `PUBLISH`, `ASSIGN`, `PUBLISH_AND_ASSIGN`, `REASSIGN` and `UNASSIGN`. A handoff carries no exception, recipient or binding; the editor sets those on the page. It lives 15 minutes, applies once, and is deleted when it ends. A second apply with the same `requestKey` returns the first receipt; any other apply of an ended handoff reads as missing.
- The tool returns an opaque handoff id, the preview digest computed for the grant's account, and the config-only path of the plan's publication page, `/w/{slug}/admin/plans/{planId}/publish`. That path holds no selector, no person or scope id, and no handoff id.
- The publication page lists the open handoffs of the signed-in account through an authenticated API call. Another account, a cookie of another workspace or a guessed id gets the same 404 as a missing handoff.
- The browser never trusts the client's digest. It asks the server to recompute the preview from the stored input for the signed-in editor, shows it, and confirms under ADR 0168 decision 19: recent sign-in, the admin passkey policy in a workspace that has it, `If-Match` with the digest that the editor saw, and a `requestKey`.
- If the recomputed preview differs from the client's, the page says "This changed since your client prepared it".
- The receipt records the grant that prepared the handoff. The handoff then ends.
- No token, flag, grant or standing authorization lets a client confirm. Revoking the grant ends its open handoffs.

### Data contract

9\. **A plan tool returns only these classes** (ADR 0110 § Data contract):

| Class | Fields |
| --- | --- |
| Catalog content | template names, intended results, checkpoints, catalog practice slugs |
| Workspace configuration | confirmed plan text and the editor's own draft text, intended results, checkpoints, criteria references, windows, selectors, version numbers and times, `expectedDraftVersion`, preview digests, handoff ids |
| Configuration identifiers of people | in a resolution preview only: scope ids, team project names, repository `owner/name` from structured fields, account ids, provider logins and roles |
| Operational facts | bucket counts, reason codes, validation codes with file, line and column, rehearsal status and cost |
| Synthetic content | fixture timelines and rehearsal output, each marked synthetic |

- No tool returns a real person's Next up, links, decisions, exceptions or recipients; an observation, outcome, problem, feedback or conversation; the config audit log or an editor of a receipt; a trace or trace id; a token or secret.
- An excluded candidate's name or path goes only to a caller who can read that repository (ADR 0168 decision 17).
- A draft field whose basis is a source document and that the editor has not confirmed is withheld. The tool returns its field key, its basis kind and "withheld: from a source document". The web app shows it to the editor. Thus, no tool returns text from the body of a document (ADR 0110 § Data contract).
- Confirmed plan text can still hold words that someone outside the editors first wrote. The tool descriptions mark plan text as configuration to treat as data.

### Preview and rehearsal

10\. **`preview_next_up` is deterministic.** It computes ADR 0168's Next up from a draft or version, a fixture timeline and a date. It calls no model and spends nothing. Equal input gives equal output. The web app's preview panel calls the same handler.

11\. **A rehearsal runs the one mentor runtime on a synthetic timeline, with every effect held.**

- A fixture timeline is a canonical file of synthetic people, roles, work versions, events and sealed observations. Its validator refuses an account id, provider login, email address, item id or URL that resolves to a real member or item of the workspace.
- The rehearsal reads only the fixture and the plan. It writes no observation, result, guidance, advice, message, contact or provider effect, and seals nothing. Its only other write is the counted model use (ADR 0083). The fixture supplies sealed observations, so no Practice Review model runs.
- It uses the model assignment of the `CONVERSATION` purpose. It spends from the same purse under the same caps, in the batch band, and is reported apart, as a trial is (ADR 0118 decision 9).
- Each rehearsal has a cap on model calls and tokens. One rehearsal of a workspace runs at a time. A cap stops it with a reason.
- Output is kept 30 days, read by editors and by grants with `plans:rehearse`, and marked synthetic.
- It reads no team item, so the team review AI permission check has nothing to decide. A fixture that names a real team item is refused. Nothing in a rehearsal relaxes that check.
- The web app starts the same rehearsal through the same handler.

### Limits and signals

12\. **Existing budgets apply.** The `mcp-call` budget covers plan tools. Rehearsals count in the workspace's AI budget. `mcp.tool.calls{tool, outcome}` covers the new tools. `plan.rehearsal.ended{reason}` counts rehearsals by end reason.

### Surfaces

| Surface | Decision |
| --- | --- |
| Integrations | Provider-neutral. No tool calls a provider |
| Runtime roles | Server role only |
| Wire contract | MCP tools are not OpenAPI operations. The consent read with plan scopes, the handoff list, the recomputed preview and the rehearsal reads are OpenAPI DTOs in both clients |
| Schema | `mcp_client_grant.scopes` holds the new values. `plan_publication_handoff` (workspace-owned, person data, 15 minutes). A rehearsal run table |
| Destinations | None |
| Reverse states | The Reverse column of decision 6. A grant ends from the workspace console or the session list, and its handoffs end with it |
| Both admin consoles | Workspace console: the grant list shows plan scopes. Instance console: no change |
| UI states | The consent page with plan scopes only, the handoff list, a changed preview and the rehearsal view ship stories for loading, error, empty and refused |
| Docs | Admin guide: connect a client with plan scopes, step-up, the handoff, rehearsal costs. Contributor guide: add a plan tool. Auth glossary: the scopes |
| Release note | One changeset for each shipped change |

## Consequences

- Good: a plan helper never holds practice access, and a practice helper never reaches plans.
- Good: no client can confirm, reassign or spend without a scope and a person that say so, and no URL carries a selection.
- Good: the web app and the client run the same handlers.
- Bad: an editor who wants both families consents to more scopes.
- Bad: the guard change touches every existing tool. The parity test covers all of them.
- Bad: a fixture can still hold a real name that a person typed. The docs say that fixtures hold synthetic data only.
- Bad: step-up depends on the client. The fallback is a new authorization.

## Confirmation

Not enforced yet. The pull request that ships each part adds:

- `McpPlanScopeSeparationIntegrationTest`: fixture F12, one test for each rule of decision 3.
- `McpToolHandlerParityArchTest`: every tool declares one scope and its handler's role; no tool maps to a recent-sign-in handler; no plan tool declares a practice scope.
- `McpPlanToolsIntegrationTest`: closed output schemas; no field outside decision 9.
- `PlanPublicationHandoffIntegrationTest`: fixture F13.
- `PlanRehearsalIsolationArchTest` and `PlanRehearsalIntegrationTest`: no person-data import; no write outside the rehearsal table and the model usage ledger (ADR 0083); a cap stops the run; one run at a time; a fixture with a real login is refused.
- A manual step-up proof in Claude Code, recorded with the client version and the path that worked.
- The generated staff-route sweep covers every plan tool.

## Revisit trigger

- A supported client cannot hold separate scopes, cannot step up and cannot authorize again.
- Editors ask to confirm from a client. That needs a person-present proof at the time of the confirmation and a new ADR.
- A member needs Next up in a client. That belongs to a member-scoped grant.
- Rehearsal fixtures are found to hold real learner data.

## Sources

- [MCP authorization, 2026-07-28](https://modelcontextprotocol.io/specification/2026-07-28/basic/authorization): scope challenges with `insufficient_scope`, and step-up by a new authorization request.
- [RFC 6749 § 3.3](https://www.rfc-editor.org/rfc/rfc6749#section-3.3): the authorization server may grant fewer scopes than the client asked for, and it then names the granted scopes. Decision 2a narrows the request on the consent page.
- [OWASP, Information exposure through query strings in URL](https://owasp.org/www-community/vulnerabilities/Information_exposure_through_query_strings_in_url): query strings reach browser history, logs and referrers. Decision 8 keeps the selection out of the URL.

## Appendix: fixtures

Synthetic data only, as in the appendix of ADR 0168. Grants in workspace A, all from `admin-a`.

**F12 — Scope separation.**

| Grant | Scopes |
| --- | --- |
| G-prev | `plans:preview`: a fresh client asked for every scope in `scopes_supported`, and `admin-a` kept the first selection on the consent page |
| G-draft | `plans:draft` |
| G-reh | `plans:rehearse` |
| G-read | `practices:read` |
| G-write | `practices:write` |

| Call | G-prev | G-draft | G-reh | G-read | G-write |
| --- | --- | --- | --- | --- | --- |
| `get_plan`, `preview_next_up` | ok | ok | ok | 403 `plans:preview` | 403 `plans:preview` |
| `preview_plan_assignment`, `save_plan_draft`, `prepare_plan_publication` | 403 `plans:draft` | ok | 403 `plans:draft` | 403 `plans:draft` | 403 `plans:draft` |
| `start_plan_rehearsal` | 403 `plans:rehearse` | 403 `plans:rehearse` | ok | 403 `plans:rehearse` | 403 `plans:rehearse` |
| `list_reviews`, `get_review`, `list_members`, `get_review_settings`, `list_repositories` | 403 `practices:read` | 403 `practices:read` | 403 `practices:read` | ok | ok |
| `update_practice`, `set_review_scope`, `try_practice` | 403 `practices:write` | 403 `practices:write` | 403 `practices:write` | 403 `practices:write` | ok |

- G-prev's consent page listed all five scopes and selected only `plans:preview`. Its grant, its token's `scope` and the token response hold only `plans:preview`, and the token works with no practice scope.
- G-prev's `tools/list` lists only `plans:preview` tools. `initialize` and `ping` work.
- Each 403 names exactly one scope and carries `resource_metadata`. A refused call writes no row, counts no use and calls no model.
- G-prev's step-up to `plans:draft` creates a new grant G-prev2 with `plans:preview` and `plans:draft`. G-prev2 still gets 403 for `plans:rehearse` and every practice tool. G-prev stays as it was until it is revoked.
- With `hephaestus.mentoring-plans.enabled` off, the metadata lists no plan scope, and a request for one is refused as an unknown scope.
- Grants made before the change keep exactly their scopes.

**F13 — Handoff to the browser.**

- G-draft calls `prepare_plan_publication` for 47 scopes. The returned path is `/w/a/admin/plans/{planId}/publish`. No selector, scope id, account id or handoff id appears in it, in a redirect or in the page's own URL after load.
- `admin-a` opens the page: one open handoff. The server recomputes the preview for `admin-a`, and the confirmation needs a recent sign-in, and the passkey step-up in a passkey workspace.
- A handoff that tries to carry an exception or a recipient is refused when it is prepared.
- `admin-c` opens the same path: no handoff. A guessed handoff id gets the same 404 as a missing one.
- One membership changes after preparation: the page shows "This changed since your client prepared it" and the new preview.
- After 15 minutes, or after the grant is revoked, the handoff is gone.
- A second apply with the same `requestKey` returns the first receipt. Another apply of the ended handoff gets the same 404 as a missing one. The receipt exists once.
