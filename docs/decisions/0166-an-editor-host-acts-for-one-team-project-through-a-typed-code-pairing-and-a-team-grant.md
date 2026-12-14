# ADR 0166: An editor host acts for one team project through a typed-code pairing and a team grant

**Status:** Superseded by [0175](0175-an-editor-host-pairs-in-one-click-the-member-approves-the-request-by-its-id-and-picks-the-code-the-host-shows.md)
**Date:** 2026-11-27
**Authors:** Felix T.J. Dietrich

**Amends:** [ADR 0048](0048-installed-clients-sign-in-with-a-pkce-handoff.md)

**Builds on:** [ADR 0165](0165-a-team-reviews-immutable-submitted-versions-within-its-own-scope.md), [ADR 0088](0088-a-person-signs-in-through-an-instance-login-provider-and-is-one-account.md)

**Relates to:** [ADR 0110](0110-a-workspace-admins-mcp-client-configures-practices-through-the-workspace-mcp-endpoint.md)

## Context

A team member works in an editor: FigJam, Figma Design, and later the Apollon editor.
The editor plugin (the host) must request a team review and show its status (ADR 0165).
A host has no redirect address, so the handoff of ADR 0048 does not fit it.
A plugin runs in an iframe whose origin is `null`, and it must not hold the member's account credentials.
Each host must not get its own sign-in.

## Decision drivers

- One mechanism for every host.
- A host can act only for one team project, and only while the member is a current member of that team.
- The member's account session never leaves the browser.
- A stolen host credential gives little and expires soon.
- Every path that ends access ends the host's access too.

## Considered options

1. **A new kind of installed-client session (ADR 0048).** It would reuse the revocation of account sessions, but it would act as the account in every workspace. A team-scoped credential would then depend on a route check, not on its own store. Rejected.
2. **The device authorization grant (RFC 8628) as a second flow of an authorization server.** It is a standard. But the authorization server of ADR 0110 serves MCP clients with a redirect and a workspace grant only, and ADR 0088 rule 2 keeps a general one out. The device grant would add a token family that no other client needs. We take its typed-code design, not the server.
3. **A token that the member copies into the plugin.** It skips the browser sign-in, it can be long-lived, and it is copied by hand. Rejected, as in ADR 0048 option 3.
4. **A typed-code pairing that issues a team grant in its own store (chosen).**

## Decision

1. **Two credentials, kept apart.**
   - The **account session** (ADR 0048 and ADR 0088) only approves a pairing. It never reaches the host.
   - The **team grant** is its own credential in its own store. It is not an account client session, and it has no `client_session` row.
   - The host API refuses every account session, cookie or bearer. Every other route refuses a team grant.
2. **Pairing.**
   - The host creates a pairing request with an S256 code challenge and its host kind. The request lives 5 minutes.
   - The server returns a pairing id and an 8-character user code from an alphabet without look-alike characters.
   - The host shows the code and opens `/pair`. The address carries no code.
3. **Approval.**
   - The member signs in in the browser and types the code. The page never prefills it.
   - The page shows the host kind and the request time. The member picks one team project of which they are a current member, then approves or refuses.
   - Approval is a cookie request with the CSRF token. A code is approved at most once.
4. **Grant.**
   - The host redeems the approved request once, with its code verifier. The pairing request ends there.
   - In the same transaction that issues the grant, the server checks again that the account is active and a current member of the team and of the workspace.
   - The grant binds one account, one workspace and one team project. It allows submit, read the team's own reviews, and end itself.
   - The grant lives 60 minutes. It has no refresh. The host keeps it in memory only: never in plugin storage, the file, a widget or a model.
5. **Every call rechecks the account and the team.** Each host API request checks that the grant is active, that the account is active, and that it is a current member of the team and of the workspace. A failed membership check answers like an unknown team: 404. An ended grant or an account that is not active answers 401.
6. **Revocation.** A grant ends when:
   - the member revokes it in Settings, which lists the active grants;
   - the member signs out everywhere;
   - an instance admin blocks the account;
   - the account is erased, or it leaves the team or the workspace;
   - the host disconnects it.

   The same events, except a disconnect, refuse a pairing request of that account that is `PENDING` or `APPROVED`. A grant can thus never be issued after the event.
   The grant store has no link to account sessions, so each of these events is wired to the grant store and tested on its own.
7. **Cross-origin rule.** The host API is one path prefix, `/api/host/v1/`. Pairing creation and redemption are under it too, and need no credential.
   - Its CORS rule allows any origin, also `null`, without credentials.
   - It accepts a credential only as `Authorization: Bearer`. A request that carries the session cookie is refused.
   - The origin proves nothing. The approval page `/pair` is part of the web app and uses the account session.
8. **Limits.** Pairing creation, code entry and grant redemption are rate-limited. Code entry also has an attempt limit for each account. The approval page receives only the typed code, so a wrong code matches no pairing request and counts against the account.
9. **Person data.** The pairing and grant store holds person data. It follows the rolling release rule: table and deleters in one release, erasure registration in the next, the first writer after that.
10. **ADR 0048 is amended only for installed clients without a redirect.** Such a client pairs by typed code and gets a team grant under this decision. Installed clients with a redirect keep ADR 0048 unchanged.

### Pairing states

| State | Event | Next state |
| --- | --- | --- |
| `PENDING` | the member types the right code and approves one team | `APPROVED` |
| `PENDING` | the member refuses | `REFUSED` |
| `PENDING` | the host tries to redeem | unchanged; the answer says that approval is pending |
| `PENDING` or `APPROVED` | 5 minutes pass | `EXPIRED` |
| `PENDING` or `APPROVED` | a revocation event of rule 6 for the account | `REFUSED`; nothing is issued |
| `APPROVED` | at redemption, the account is not active or not a current member of the team | `REFUSED`; nothing is issued |
| `APPROVED` | the host redeems with the right verifier | `REDEEMED`, and one grant is issued |
| `APPROVED` | the host presents a wrong verifier | `REFUSED`; nothing is issued |
| `REDEEMED`, `REFUSED` or `EXPIRED` | any further approval or redemption | unchanged; refused |

### Threats

| Threat | Control |
| --- | --- |
| An attacker sends a victim their own pairing request (RFC 8628 § 5.4) | The code is typed, never prefilled. The page shows the host kind and the time. The request lives 5 minutes. The grant reaches one team project only |
| Code guessing | 8 characters, an attempt limit for each account, and a rate limit |
| A host iframe has origin `null` | A separate CORS rule for the host API: any origin, no credentials, bearer only, and the session cookie is refused |
| Token theft | Memory only, 60 minutes, one team project, membership rechecked at every call |
| One credential used as the other | Separate stores and separate checks, with a refusal test in each direction |

## Consequences

- Good: every host, now and later, pairs the same way. A host never holds an account credential.
- Good: a stolen grant reads one team project for at most 60 minutes, and only while the member stays in the team.
- Bad: a member pairs again every hour. The host keeps no refresh secret, so a closed plugin also needs a new pairing.
- Bad: the grant store does not inherit the revocation of account sessions. Each ending event is wired and tested separately.
- Bad: one more person-data store, so the first writer ships two releases after the table.

## Confirmation

The implementation pull requests add these tests. Until then, review against this ADR catches a change.

- A pairing state table test: one test for each row of the table above.
- A grant authority test: an outsider, a removed member, an expired grant and a revoked grant read nothing, and a grant for team project A reads nothing of team project B.
- A credential separation test: the host API refuses an account session as a cookie and as a bearer, and a route outside the host API refuses a team grant.
- A revocation test for each event in rule 6, both for an issued grant and for a pairing request that is approved but not yet redeemed.
- The erasure inventory test covers the pairing and grant store.

## Revisit trigger

- A host gains a redirect address or a system browser flow.
- A host must act for more than one team project, or for longer than one working session.
- A third party builds a host for Hephaestus.

## Sources

- IETF, [RFC 8628](https://www.rfc-editor.org/rfc/rfc8628.html) § 5.1 and § 5.4: a user code must resist guessing, and a remote attacker can send a victim a code. This gives the typed code, the attempt limit and the approval page content. We do not run an authorization server for it.
- IETF, [RFC 7636](https://www.rfc-editor.org/rfc/rfc7636.html): the code verifier binds the redemption to the host that created the request.

## Update — 2026-11-30: a new person-data store takes a stopped upgrade

Decision 9 no longer applies its rolling release rule.
The maintainer replaced that rule for a new person-data store with a short stopped upgrade.
The release that adds the store ships a `#### 🔴 Stop every role` fragment.
Reason: 1.0 ships as soon as possible, with no backward compatibility.
The rolling rule needed an erasure that waits for a newer replica, and [#5819](https://github.com/hephaestus-build/Hephaestus/pull/5819) removed that wait.
[A new person-data store](../contributor/database-migration.mdx#a-new-person-data-store) owns the procedure.

## Update — 2026-12-02: the host API prefix has no version segment

Rule 7 named the prefix `/api/host/v1/`. It is `/api/host/`. [ADR 0103](0103-the-public-api-grows-only-by-addition-and-every-client-tolerates-what-it-does-not-know.md) keeps one version axis and rejected a path version, so a `v1` segment would contradict it. The rename costs nothing before the first host route ships. The host routes stay `internal` in the operation registry until a 1.0 caller is named for them.

## Update — 2026-12-09: the team grant no longer exists

The team grant of this ADR, with its table, its store and its Settings section, is gone.
A paired editor host holds a client session of ADR 0048 instead: one person on one install, for every team project of the person.
[ADR 0175](0175-an-editor-host-pairs-in-one-click-the-member-approves-the-request-by-its-id-and-picks-the-code-the-host-shows.md) states the rules in its update of this date.
Reason: a grant for one team project and one hour made a person pair again for each project and each hour.
