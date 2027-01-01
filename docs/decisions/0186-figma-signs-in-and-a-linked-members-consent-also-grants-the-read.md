# ADR 0186: Figma signs in, and a linked member's consent also grants the read

**Status:** Superseded by [0207](0207-figma-connects-to-a-workspace.md)

**Date:** 2026-12-15
**Authors:** Felix T.J. Dietrich
**Accepted by:** the coordinator, on 2026-12-15, after an Opus review and an adversarial Sonnet review

**Amends:** [ADR 0175](0175-an-editor-host-pairs-in-one-click-the-member-approves-the-request-by-its-id-and-picks-the-code-the-host-shows.md)

**Builds on:** [ADR 0185](0185-hephaestus-reads-a-figma-version-with-the-members-own-grant-at-the-members-request.md)

**Amended by:** [ADR 0185, update of 2026-12-22](0185-hephaestus-reads-a-figma-version-with-the-members-own-grant-at-the-members-request.md#update--2026-12-22-rules-2-and-3-no-figma-connection) (rules 2 and 5: a workspace setting replaces the Figma connection)

**Relates to:** [ADR 0187](0187-a-person-signs-in-to-one-account-across-workspaces.md) rules 1 and 4 include Figma sign-in and identity links.

## Context

A member who connects the Figma plugin pairs it in a browser (ADR 0175). There they sign in to Hephaestus through their organization's sign-in, GitHub or GitLab.
Many Figma users have no Hephaestus session in that browser, so each first pairing on a device starts with that sign-in.
Under ADR 0185, the member already links a Figma identity, through a link-only consent that also stores the member grant.
That identity cannot sign in, so it cannot shorten the pairing.

ADR 0088 rule 1, with its update of 2026-11-27, lets GitHub, GitLab and OpenID Connect providers sign in. Slack and Outline only link.
ADR 0175 declined "Figma OAuth, or a new identity provider", because each adds a sign-in that is not the Hephaestus account.
Figma's OAuth is OAuth 2.0. `GET /v1/me` returns the user's `id`, `handle`, `img_url` and `email`. Figma issues no OpenID Connect ID token, so the generic OIDC provider cannot serve it.

## Decision drivers

- A member with a linked Figma identity pairs a new device without another sign-in.
- No new phishing or takeover path. The code pick of ADR 0175 stays.
- Email never resolves an account (ADR 0088 rule 4). A link is an explicit act of a signed-in account.
- No extra service for self-hosters.

## Considered options

1. **Keep Figma link-only, as ADR 0185 has it.** Every first pairing on a device needs the other sign-in.
2. **Figma signs in on the pairing page only.** The same identity would sign in on one page and not on another.
3. **Keycloak brokering with Figma upstream.** Hephaestus has no Keycloak (ADR 0088 rule 2), and Figma is not an OIDC provider. The read also needs the Figma refresh token in Hephaestus, so a broker would be a second owner of that token. Rejected.
4. **Skip the code pick when the plugin's Figma user matches the browser's.** `figma.currentUser` is unsigned, and any client can send any id. Rejected.
5. **Keep the consent of an unlinked Figma user while the person signs in another way, and link it after.** The held identity would follow the pairing request or the browser, and another person could link it to their account. Rejected.
6. **Figma signs in like GitHub and GitLab (chosen).**

## Decision

1. **`FIGMA` is a login provider type that signs in.**
   - An instance has at most one `FIGMA` login provider. Its base URL is fixed to Figma's, so one person never splits into two identities.
   - The identity key is `(provider_id, Figma user id, '')`. Figma calls the id a unique stable id of the user, so it needs no tenant part.
   - The handle is the display name only. The admin bootstrap list matches a Figma identity by its subject, never by its handle, because anyone can change a handle.
   - Hephaestus keeps neither the email nor the image.
2. **Only the instance's Figma login provider signs in.** A workspace's own Figma app (ADR 0185 rule 3) never signs anyone in. Its consent only grants the read to an account that is already signed in and holds the same Figma identity, or links it in that act.
3. **A first Figma sign-in creates an account only when the operator allows it.**
   - The setting belongs to the Figma login provider, and it is off by default.
   - When it is off, the refusal comes before any account or identity is written. A refused sign-in leaves no `account` row and no `identity` row.
   - Hephaestus creates no unclaimed account or identity from Figma data. A Figma user who saved a version, but has no link, is not a person in Hephaestus. So no claim can go around the setting.
   - A Figma-only account behaves like a GitLab-only account: a later sign-in through another, unlinked provider creates a second account.
4. **A link is always an explicit act of the signed-in account, in the same browser** (ADR 0088 rules 4 and 14).
   - The person presses **Link Figma account** in User settings, or on the pairing page after they signed in. This starts a link-mode consent, bound to that browser's sealed authorization request and to that account, with a recent sign-in.
   - The confirmation shows the Figma handle.
   - A sign-in consent that finds no linked identity, while the setting is off, keeps nothing. It drops the tokens and asks the person to sign in another way and then link.
5. **A consent and its results commit as one unit.**
   - A sign-in consent signs the person in. A link-mode consent links the identity.
   - Either one stores or renews the member grant for that app, but only when the account belongs to a workspace with an active Figma connection. Otherwise Hephaestus reads `/v1/me` and keeps no token.
   - The identity, the grant and the session are written in one transaction. If any part fails, nothing is written, and the person sees "We could not finish with Figma. Try again. If it keeps failing, contact your instance operator."
   - A refused consent writes nothing.
6. **The pairing page offers Continue with Figma first, and keeps every other sign-in.** A person with a linked Figma identity signs in at once. People whom a private Figma app does not reach sign in another way. The code pick of ADR 0175 then approves the host, and nothing else. It never confirms a link.
7. **The plugin may send `figma.currentUser.id` only as a hint.** The pairing page may warn a signed-in person when the hint differs from their linked identity. The plugin needs no credential to send the hint, so the hint is never proof, and a missing warning means nothing.
8. **Every sign-in page that lists login providers lists Figma**, including the browser extension's sign-in (ADR 0048).
9. **Reverse states.**
   - Unlinking the Figma identity deletes its grants and ends its waiting import requests and opt-ins (ADR 0185).
   - A Figma identity counts as a sign-in identity, so the last sign-in identity of an account cannot be unlinked.
   - Erasure deletes the identity and every grant.

### What changes in the amended ADRs

- **ADR 0088, rule 1.** Figma joins GitHub, GitLab and OIDC as a provider that signs in. Unlike them, it creates an account only when its operator setting allows it.
- **ADR 0175, "Already priced and declined".** The entry "Figma OAuth, or a new identity provider" no longer holds for Figma OAuth. Its reason was a sign-in outside the Hephaestus account. A Figma sign-in is now one of the account's identities, under ADR 0088 rules 3 and 4. The code pick, the `FIGMA_PLUGIN` session and its refresh do not change.

ADR 0175 lists this change in its `**Amended by:**` line. ADR 0088 keeps the same record in its history.

## Consequences

- Good: a member with a linked Figma identity pairs a new device with two presses and no other sign-in.
- Bad: a person who has no link yet consents twice the first time: once to find that there is no link, and once in link mode after the other sign-in. Figma may skip the second consent screen when it remembers the first one.
- Bad: a member of a workspace with its own Figma app consents once more, for that app.
- Bad: the security of a Figma account now guards a Hephaestus sign-in, as GitHub's does.
- Bad: the login provider gains a setting that the others do not have.
- ADR 0088 already had two update blocks. ADR 0187 incorporates this change in rules 1 and 4.

## Confirmation

- A sign-in test: a person with a linked Figma identity signs in. With the setting off, an unlinked one leaves no `account` row and no `identity` row. With it on, it creates one account.
- A link test: a link needs a signed-in account, a recent sign-in, and a link-mode consent in the same browser. A consent from another browser, or one bound only to a pairing request, links nothing.
- A test that the identity, the grant and the session commit together, and that a failure or a refused consent writes nothing.
- A test that no grant is stored for an account without a workspace that has an active Figma connection.
- A test that a workspace app's consent signs nobody in, and refuses a Figma identity that another account holds.
- A test that two accounts never share a Figma user id, and that an instance cannot have two `FIGMA` providers.
- A test that the admin bootstrap list matches a Figma identity by subject, never by handle.
- A test that the code pick approves only the host, and that a pairing approval creates no link.
- A test that the mismatch warning shows only to a signed-in person.
- `HostPairingIntegrationTest` keeps the code pick that this decision retains (ADR 0175 rules 2, 3 and 8).
- Check the server dependency lockfile for Keycloak libraries (option 3). No check finds an external broker behind an OpenID Connect provider. Review finds it.
- Reverse-state tests: unlinking deletes the grants; the last sign-in identity cannot be unlinked when it is a Figma identity; erasure removes the identity and every grant.

## Revisit trigger

- Figma offers OpenID Connect, or a signed identity for plugins.
- A second login provider needs the account creation setting.

## Sources

- [Figma OAuth apps](https://developers.figma.com/docs/rest-api/oauth-apps/): the OAuth 2.0 flow, scopes and who can use an app.
- [Figma users types](https://developers.figma.com/docs/rest-api/users-types/): the id is a "unique stable id", and the email is present only on `/v1/me`.
- [RFC 8628 § 5.4](https://www.rfc-editor.org/rfc/rfc8628#section-5.4): remote phishing in cross-device flows, the reason why the code pick stays.
