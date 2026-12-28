# ADR 0175: An editor host pairs in one click: the member approves the request by its id and picks the code the host shows

**Status:** Accepted
**Date:** 2026-12-03
**Authors:** Felix T.J. Dietrich

**Supersedes:** [ADR 0166](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0166-an-editor-host-acts-for-one-team-project-through-a-typed-code-pairing-and-a-team-grant.md)

**Amends:** [ADR 0048](0048-installed-clients-sign-in-with-a-pkce-handoff.md)

**Amended by:** [ADR 0186](0186-figma-signs-in-and-a-linked-members-consent-also-grants-the-read.md) (Figma signs in; the code pick stays). The [update of 2026-12-24](#update--2026-12-24-a-host-session-also-serves-a-workspace-without-a-team) adds routes without a team.

**Builds on:** [ADR 0048](0048-installed-clients-sign-in-with-a-pkce-handoff.md), [ADR 0187](0187-a-person-signs-in-to-one-account-across-workspaces.md), [ADR 0103](0103-the-public-api-grows-only-by-addition-and-every-client-tolerates-what-it-does-not-know.md), [ADR 0165](0165-a-team-reviews-immutable-submitted-versions-within-its-own-scope.md)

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
- `HostPairingRateLimitIntegrationTest` covers the limits of rule 8 over HTTP.
- The update of 2026-12-09 names the tests of the credential, its store and its person data.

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

- A new kind of installed-client session: [ADR 0166](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0166-an-editor-host-acts-for-one-team-project-through-a-typed-code-pairing-and-a-team-grant.md), option 1.
- The device authorization grant as a second flow of an authorization server: [ADR 0166](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0166-an-editor-host-acts-for-one-team-project-through-a-typed-code-pairing-and-a-team-grant.md), option 2.
- A token that the member copies into the plugin: [ADR 0166](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0166-an-editor-host-acts-for-one-team-project-through-a-typed-code-pairing-and-a-team-grant.md), option 3.
- A typed code first, on the normal path: [ADR 0166](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0166-an-editor-host-acts-for-one-team-project-through-a-typed-code-pairing-and-a-team-grant.md). It costs a typing step every hour and protects no better than the pick.
- A confirm button instead of the pick: a sent link gets approved without a comparison (see Sources).
- Figma `currentUser` as the identity, Figma OAuth, or a new identity provider. Each adds a sign-in that is not the Hephaestus account (ADR 0088).
- A credential in a URL. An address leaks through history, logs and referrers.
- A typed-code recovery route in January. It can return as its own pull request when a person needs it.

## Update — 2026-12-09: a host's grant is an installed-client session

Decision rules 1 and 3 to 10 change.
The reason is a decision of the maintainers.
A one-hour grant for one team project made a person pair again every hour, and one pairing for each team project.
A host now holds a client session of ADR 0048, as the extension does.

1. **One credential kind for the host.** A redeemed pairing opens a client session of a new kind, `FIGMA_PLUGIN`.
   FigJam and Figma Design are one kind. Apollon gets its own kind later.
   The session belongs to one person on one install, and it covers every team project of the person.
   It carries a device label that the host sent when it asked to pair. Settings lists the session with that label.
   The `host_grant` table, its store and its Settings section no longer exist. The earlier text of rule 1 about a separate grant store no longer applies.
2. **The credentials stay apart.** The host token has its own audience and a `scope` claim, and it has no roles.
   Only the host chain decodes that audience, and it accepts only a session of an editor-host kind. Every other route, and the MCP endpoint, refuses a host token. The host API refuses an account session, a browser-extension session and an MCP token.
   A host request never has instance-admin rights.
3. **The team is in the path, under its workspace.** A route that names a team is `/api/workspaces/{workspaceSlug}/host/teams/{teamId}/…`.
   Every other route of a workspace is under that workspace too. `GET /api/host/teams` lists the person's team projects across workspaces.
   Pairing, refresh and logout also stay under `/api/host/`. Thus, decision rule 7 now names two prefixes.
   The host chain serves both, with one CORS rule and the same refusal of the session cookie.
   The approval picks no team. The pairing keeps no team and no workspace. The approval page shows only the host kind, the device label, the time and three codes.
4. **Rule 5 holds at every call, with the session as the credential.** Each call checks that the session is live and that the account is active.
   It also checks that the workspace is active and that the account is a current member of the team and its workspace.
   A failed workspace or membership check answers 404, like an unknown team.
   So does a slug that is not the current slug of the team's workspace. A host path never redirects an old slug. An ended session or an account that is not active answers 401.
   A person who leaves a team cuts that team at once. The session lives on for the person's other teams.
5. **Scopes are fixed by kind, in code.** The host session may submit work, read the person's own and the team's feedback, and talk with the mentor.
   It has no admin scope. Settings shows the scopes beside the session.
6. **Rotation.** The refresh secret rotates at every refresh, as ADR 0048 decides. Reuse of a rotated secret ends the session.
   An editor host has one exception. Figma runs one plugin instance for each open file, and the instances share storage without a lock.
   For 60 seconds, the secret that the last refresh replaced answers `200` with a new access token only.
   The session row records that secret at each rotation, under the session lock. The order of timestamps never picks it.
   That answer has no refresh secret and rotates nothing. The host keeps the newest secret that it has in storage.
   After 60 seconds, and for any older secret, reuse ends the session. The server counts each answer inside the grace, by client kind.
   A holder of the replaced secret can therefore get access tokens inside those 60 seconds. Such a token works until the next rotation or until it expires, at most one access-token lifetime (24 hours by default).
   The extension and MCP clients keep a grace of zero, so their behavior does not change.
7. **Lifetime.** A host session lapses 30 days after its last refresh, and it ends 90 days after pairing. The access token keeps the store's lifetime.
   Revocation is checked at every request, so the token lifetime is not a bound on authority.
   A host that gets `401` on any call refreshes first. It pairs again only when the refresh answers `401`.
   Thus, the end of an access token does not make a person pair again.
8. **Revocation.** The member's revoke in Settings, signing out everywhere, a block, an erasure and an admin's revoke all end the host session through the client-session store.
   The same events refuse the person's `APPROVED` pairing requests. Leaving a team does not end the session. It cuts that team (rule 4 of this update).
9. **Redemption.** The server holds the account's share lock first and then the pairing row.
   It opens the session and deletes the pairing in one transaction. A sign-out, a block or an erasure of the account therefore commits before the session exists, or ends it.
10. **Limits.** Redemption, refresh and logout of a host share one limit for each IPv4 address or IPv6 /64.
    This limit is apart from the one of the other installed clients, and it fails closed.
    Its default lets several hosts behind one address poll every 5 seconds.
11. **Person data.** The session store already holds installed-client sessions. Its export and erasure now include the device label.
    The `host_pairing` store keeps its own entry. The migration drops `host_grant` and removes its store.
    No release had a pairing route, so no release wrote a `host_grant` row. Release candidates did register the store, though.
    An erasure from such a release names the store, and the new server does not register it.
    The migration removes the store from every open erasure request, as the Outline content store went. A failed erasure can stay open for ever, so the upgrade never waits for one.
12. **The transparency notice gates host calls too.** A host session of an account that has not completed the current notice
    gets `428`, as the app does, on every route except pairing, refresh and logout. Those three name no session of the account.
13. **The approval names the account that the page showed.** The approve and refuse bodies carry a required `expectedAccountId`.
    Another tab can sign in as another account after the page rendered, and the request then carries that account's cookie.
    The server compares the id with the signed-in account first. A mismatch answers `409` `account-changed`, counts no attempt and changes nothing.

The option "A new kind of installed-client session", which [ADR 0166](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0166-an-editor-host-acts-for-one-team-project-through-a-typed-code-pairing-and-a-team-grant.md) declined as option 1, is now chosen.
Its cost was a second sign-in route for clients without a redirect. The pairing is that route, and it opens the same session store.

### Confirmation of this update

- `HostPairingIntegrationTest` covers the pairing state table, the approval and the redemption, one test for each row of the case table.
  Two tests of rule 13 send another account's id with an approval and with a refusal.
- `HostClientSessionIntegrationTest` covers the credential separation in both directions and rule 5 at every call.
  Two of its cases are `shouldFailEveryHostCallAtOnceWhenTheSessionIsRevoked` and `shouldCutAccessToALeftTeamAtOnceAndKeepTheOthers`.
- `ConsentSignInBootstrapIntegrationTest.shouldGateAHostSessionOnTheNoticeExceptAtPairingRefreshAndLogout` and `ConsentGateInterceptorTest.shouldAllowOnlyTheHostPairingRefreshAndLogoutBeforeConsent` cover rule 12: `428` on a team route, and no gate at pairing, refresh and logout.
- `HostSessionRotationIntegrationTest` covers rotation, the grace, concurrent refresh and both lifetimes.
  Its grace-order tests give two rotations tied and reversed timestamps: the older secret ends the session, and the recorded previous secret gets an access token. `ClientSessionIntegrationTest` proves that the extension keeps a grace of zero.
- `ClientHostSessionsTest` proves that a failure of the session store is not an ended session.
  `WorkspaceHostTeamControllerTest.shouldAnswerAnUnknownTeamWhenTheTeamWentAwayAfterTheCheck` proves that a team that goes during a call answers like an unknown team.
- `WorkspaceContextFilterHostTest` proves that a renamed, suspended or left workspace answers the unknown-team `404` and never a redirect.
- `HostClientSessionIntegrationTest.shouldRefuseAnApprovedPairingRequestWhenTheMemberSignsOneEditorOutInTheSettings` covers rule 8 for the Settings revoke.
- `HostSessionStoreIntegrationTest` covers the schema after the change, the export and the erasure.
- `HostPairingRateLimitIntegrationTest` covers the limits over HTTP.

## Update — 2026-12-16: each host route that takes a token requires one scope

This replaces rule 5 of the 2026-12-09 update. The client kind fixes the scopes that Settings shows.
The Figma plugin can submit work and read personal and team feedback.
No host route uses a conversation permission, so the approval page and Settings omit it.
A host route for conversation would need a new decision.

The token and the current client kind must both grant the scope that the route requires.
An older token can still carry a retired scope. The server ignores that scope.
Team selection, previews, submissions and review requests require the submission scope.
The team lists the status of the latest review so the person can choose work.
Only the review read returns observations. It requires the feedback scope.
HEAD follows GET. Pairing, redemption, refresh and logout require no host access token.

## Update — 2026-12-23: a migration test goes with the upgrade floor

`HostGrantRemovalMigrationTest` was removed with the upgrade floor of 1.0.0-rc.31.
It covered only the one-time removal of `host_grant`. No other decision or confirmation changes.

## Update — 2026-12-24: a host session also serves a workspace without a team

This update changes rules 3 and 5 of the update of 2026-12-09, and one sentence of the update of 2026-12-16.
A member can now ask for a private review of their own captured work (ADR 0165, amendment of 2026-12-24).

- **A route can name a workspace and no team.** The routes are `/api/workspaces/{workspaceSlug}/host/practices`, `previews`, `submissions`, `reviews`, `reviews/{reviewId}` and `latest-review`.
  `GET /api/host/workspaces` lists the member's workspaces.
- **One route names neither.** `DELETE /api/host/captures/{sourceKey}` deletes the member's own captured work. It requires the submission scope.
  A member who left the workspace can still use it. It answers 204 also for an unknown key and for another member's key.
- **The session does not change.** It keeps its scopes, its lifetime and its limits, and a session from an earlier pairing can call the new routes.
  The lists, previews, submissions and review requests require the submission scope. The two review reads require the feedback scope.
- **Each call on a workspace checks the same things without the team.** The session is live, the account is active, the workspace is active, and the account is a current member.
  A failed workspace or membership check answers 404 with `unknown-workspace`. The team routes keep `unknown-team`.
- **A private review answers its member only.** The review of another member and an unknown review get the same answer.
  The latest review of a source key answers no review in both cases.
- **The approval page names both ways.** It says who can see work that the member sends for a team, and who can see work that they send for a private review.

`HostBoardReviewControllerIntegrationTest` covers these rules. The tests of the team routes stay unchanged.

## Update — 2026-12-28: no team projects

Team projects are removed ([#7602](https://github.com/hephaestus-build/Hephaestus/issues/7602)).
A host session serves the team workspaces of its account. It has no team grant and no team project.
