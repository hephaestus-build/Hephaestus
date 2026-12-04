# ADR 0175: An editor host pairs in one click: the member approves the request by its id and picks the code the host shows

**Status:** Accepted
**Date:** 2026-12-03
**Authors:** Felix T.J. Dietrich

**Supersedes:** [ADR 0166](0166-an-editor-host-acts-for-one-team-project-through-a-typed-code-pairing-and-a-team-grant.md)

**Amends:** [ADR 0048](0048-installed-clients-sign-in-with-a-pkce-handoff.md)

**Builds on:** [ADR 0048](0048-installed-clients-sign-in-with-a-pkce-handoff.md), [ADR 0088](0088-a-person-signs-in-through-an-instance-login-provider-and-is-one-account.md), [ADR 0103](0103-the-public-api-grows-only-by-addition-and-every-client-tolerates-what-it-does-not-know.md), [ADR 0165](0165-a-team-reviews-immutable-submitted-versions-within-its-own-scope.md)

**Relates to:** [ADR 0110](0110-a-workspace-admins-mcp-client-configures-practices-through-the-workspace-mcp-endpoint.md)

## Context

A team member works in an editor: FigJam, Figma Design, and later the Apollon editor.
The editor plugin (the host) must request a team review and show its status (ADR 0165).
A host has no redirect address, so the handoff of ADR 0048 does not fit it.
A plugin runs in an iframe whose origin is `null`, and it must not hold the member's account credentials.
Each host must not get its own sign-in.

ADR 0166 paired a host by a code that the person typed into a page.
A Figma plugin can open the system browser with `figma.openExternal`, so the host can open the request itself.
That fired the revisit trigger of ADR 0166: "a host gains a system browser flow."
Typing a code on the normal path then costs a step that adds no protection.

## Decision drivers

- One mechanism for every host.
- A host can act only for one team project, and only while the member is a current member of that team.
- The member's account session never leaves the browser.
- A person who did not start a pairing cannot approve one by one click.
- A stolen host credential gives little and expires soon.
- Every path that ends access ends the host's access too.

## Considered options

1. **A new kind of installed-client session (ADR 0048).** It would act as the account in every workspace. A team-scoped credential would then depend on a route check. Rejected in ADR 0166.
2. **The device authorization grant (RFC 8628) as a second flow of an authorization server.** It adds a token family that no other client needs. We take its page design, not the server. Rejected in ADR 0166.
3. **A typed code on the normal path (ADR 0166).** It costs a typing step every hour, now that the host can open the page with the request id.
4. **The request id in the link and a confirm button.** People approve a yes-or-no prompt without a comparison, so a sent link gets approved (see Sources).
5. **The request id in the link, and the person picks the host's code from three (chosen).** It costs one tap. A person who started no pairing has no code to match.

## Decision

1. **Two credentials, kept apart.**
   - The **account session** (ADR 0048 and ADR 0088) only approves or refuses a pairing. It never reaches the host.
   - The **team grant** is its own credential in its own store. It is not an account client session, and it has no `client_session` row.
   - The host API refuses every account session, cookie or bearer. Every other route refuses a team grant.
2. **Pairing.**
   - The host creates a pairing request with an S256 code challenge and its host kind. The request lives 5 minutes.
   - The server returns a pairing id and an 8-character user code from an alphabet without look-alike characters.
   - The server also keeps two other codes from that alphabet, drawn at random, for the approval page.
   - The host shows its code and opens `/pair?request=<pairing id>` in the person's browser.
   - The pairing id names the request. It is not a credential: only the host's code verifier redeems it.
   - No address carries a code, a verifier or a grant.
3. **Approval.**
   - The page uses the browser's Hephaestus session. A person who is signed out signs in and comes back to the same request.
   - The page shows the host kind, the request time, the person's current team projects, and three codes in random order.
   - The three codes are the host's code and the two others. The person picks the team project and the code that their host shows. They do not type it.
   - A wrong pick refuses the request, so a request allows exactly one pick. It also counts against the person's attempt limit.
   - A person who picks a code at random has a one-in-three chance to approve another person's request.
     The grant covers only the team project that this person picks. The host names that project beside every submit.
   - Anyone with a session and the request link can refuse the request without a code.
     The host needs a new pairing to connect.
   - Approval and refusal use the person's session. A browser request carries the CSRF token.
     A request is approved at most once.
4. **Grant.**
   - The host redeems the approved request once, with its code verifier. The pairing request ends there. A wrong verifier on an approved request refuses it.
   - In the transaction that issues the grant, the server checks again that the account and the workspace are active.
   - It also checks again that the account is a current member of the team and of the workspace.
   - The grant binds one account, one workspace and one team project. It allows submit, read the team's own reviews, and end itself.
   - The answer names the account, the team project and the workspace. The host shows them beside every submit, with a way to disconnect.
   - The grant lives 60 minutes. It has no refresh.
   - The host may keep the grant in host-local storage for the person and the host (in Figma, `figma.clientStorage`) until it expires.
   - The host deletes the grant on disconnect, when the grant is refused, and when the team is unknown. It never keeps it in the file, a widget or a model.
5. **Every call rechecks the account and the team.** Each host API request checks that the grant is active and that the account is active.
   It also checks that the account is a current member of the team and of the workspace.
   A failed membership check answers like an unknown team: 404. An ended grant or an account that is not active answers 401.
6. **Revocation.** A grant ends when:
   - the member revokes it in Settings, which lists the active grants;
   - the member signs out everywhere;
   - an instance admin blocks the account;
   - the account is erased, or it leaves the team or the workspace;
   - the host disconnects it.

   The same events, except a disconnect, refuse only `APPROVED` requests of that account.
   A `PENDING` request names no account. The host cannot redeem a request that these events refuse.
   The grant store has no link to account sessions, so each of these events is wired to the grant store and tested on its own.
7. **Cross-origin rule.** The host API is one path prefix, `/api/host/`, without a version segment (ADR 0103 keeps one version axis).
   Pairing creation and redemption are under it too, and need no credential.
   The host routes stay `internal` in the operation registry until a 1.0 caller is named for them.
   - Its CORS rule allows any origin, also `null`, without credentials.
   - It accepts a credential only as `Authorization: Bearer`. A request that carries the session cookie is refused.
   - The origin proves nothing. The approval page `/pair` is part of the web app and uses the account session.
8. **Limits.** Pairing creation, the request page, approval, refusal and grant redemption are rate-limited. Each limit fails closed.
   Each person also has an attempt limit. A pick spends an attempt before the server checks it. A wrong pick also ends the request.
9. **Person data.** The pairing and grant store holds person data.
   A release that adds a new person-data store takes a short stopped upgrade, as [A new person-data store](../contributor/database-migration.mdx#a-new-person-data-store) describes.
10. **ADR 0048 is amended only for installed clients without a redirect.** Such a client pairs under this decision and gets a team grant. Installed clients with a redirect keep ADR 0048 unchanged.

### Pairing states

| State | Event | Next state |
| --- | --- | --- |
| `PENDING` | the member picks the right code and one team | `APPROVED` |
| `PENDING` | the member picks a wrong code | `REFUSED`; the request ends |
| `PENDING` | the member refuses | `REFUSED` |
| `PENDING` | the host tries to redeem | unchanged; the answer says that approval is pending |
| `PENDING` or `APPROVED` | 5 minutes pass | `EXPIRED` |
| `APPROVED` | a revocation event of rule 6 for the account | `REFUSED`; nothing is issued |
| `APPROVED` | at redemption, the account is not active or not a current member of the team | `REFUSED`; nothing is issued |
| `APPROVED` | the host redeems with the right verifier | `REDEEMED`, and one grant is issued |
| `APPROVED` | the host presents a wrong verifier | `REFUSED`; nothing is issued |
| `REDEEMED`, `REFUSED` or `EXPIRED` | any further approval or redemption | unchanged; refused |

### Threats

| Threat | Control |
| --- | --- |
| Someone sends a person their own pairing request, or its link (RFC 8628 § 5.4) | The person picks the code that their own host shows from three. A person who started no pairing has no code to match, and a wrong pick ends the request. The page shows the host kind and the time. The request lives 5 minutes. The grant reaches one team project only, and the host names that project and account beside every submit |
| A leaked request id lets another member approve it for their own team | One pick only, and a wrong pick ends the request. The host shows the account and team project beside every submit, with a way to disconnect |
| Code guessing | One pick per request, an attempt limit for each person, and a rate limit |
| A host iframe has origin `null` | A separate CORS rule for the host API: any origin, no credentials, bearer only, and the session cookie is refused |
| Token theft | Host-local storage for the person and the host, 60 minutes, one team project, membership rechecked at every call |
| One credential used as the other | Separate stores and separate checks, with a refusal test in each direction |

## Consequences

- Good: every host, now and later, pairs the same way. A host never holds an account credential.
- Good: the normal path is one tap on the page that the host opened.
- Good: a stolen grant reads one team project for at most 60 minutes, and only while the member stays in the team.
- Bad: a person pairs again every hour, because the grant has no refresh. A closed host keeps its grant until it expires, so pairing again happens at most once an hour.
- Bad: the store keeps the three codes readable for the 5 minutes of a request, so that the page can show them.
  A code is not a credential, because redemption needs the verifier. The request row and its codes are deleted at redemption, at refusal and at expiry.
- Bad: a person on another device has no request id. The page then tells them to start from their editor.
- Bad: the grant store does not inherit the revocation of account sessions. Each ending event is wired and tested separately.

## Confirmation

- `HostPairingIntegrationTest` covers the pairing state table, one test for each row. It also covers the request page. The three codes stay the same across reads, and a read spends no attempt. A wrong pick ends the request.
- `HostGrantAuthenticationIntegrationTest` covers grant authority and credential separation. An outsider, a removed member, an expired grant and a revoked grant read nothing. The host API refuses an account session, and a route outside it refuses a team grant. It also has a revocation test for each event in rule 6.
- `HostGrantStoreIntegrationTest` covers the store's checks, its cascades and the expiry sweep.
- `HostPairingRateLimitIntegrationTest` covers the limits of rule 8 over HTTP.
- `HostGrantPersonDataIntegrationTest` covers the pairing and grant store in the erasure inventory.

## Revisit trigger

- A host gains a return channel that only it can receive. Examples are a redirect to the host and a `window.opener` handshake for Apollon standalone. That channel could replace the code pick.
- A host must act for more than one team project, or for longer than one working session.
- A third party builds a host for Hephaestus.

## Sources

- IETF, [RFC 8628](https://www.rfc-editor.org/rfc/rfc8628.html) § 3.3.1, § 5.1 and § 5.4.
  § 3.3.1 shows a code next to a verification address. § 5.1 says that a user code must resist guessing.
  § 5.4 notes that a remote attacker can send a person a code. These shape the page, not a protocol.
  Hephaestus runs no authorization server and claims no RFC 8628 compliance.
- CISA, "Implementing Number Matching in Multi-Factor Authentication Applications" (October 2022), and Microsoft, "number matching in Authenticator notifications" (enforced in May 2023).
  People approve a yes-or-no prompt without a comparison. A value that the person must match stops that. This gives the code pick over a confirm button.
- IETF, [RFC 7636](https://www.rfc-editor.org/rfc/rfc7636.html): the code verifier binds the redemption to the host that created the request.

## Already priced and declined

- A new kind of installed-client session: [ADR 0166](0166-an-editor-host-acts-for-one-team-project-through-a-typed-code-pairing-and-a-team-grant.md), option 1.
- The device authorization grant as a second flow of an authorization server: [ADR 0166](0166-an-editor-host-acts-for-one-team-project-through-a-typed-code-pairing-and-a-team-grant.md), option 2.
- A token that the member copies into the plugin: [ADR 0166](0166-an-editor-host-acts-for-one-team-project-through-a-typed-code-pairing-and-a-team-grant.md), option 3.
- A typed code first, on the normal path: [ADR 0166](0166-an-editor-host-acts-for-one-team-project-through-a-typed-code-pairing-and-a-team-grant.md). It costs a typing step every hour and protects no better than the pick.
- A confirm button instead of the pick: a sent link gets approved without a comparison (see Sources).
- Figma `currentUser` as the identity, Figma OAuth, or a new identity provider. Each adds a sign-in that is not the Hephaestus account (ADR 0088).
- A credential in a URL. An address leaks through history, logs and referrers.
- A typed-code recovery route in January. It can return as its own pull request when a person needs it.
