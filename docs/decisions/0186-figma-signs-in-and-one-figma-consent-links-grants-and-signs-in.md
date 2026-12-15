# ADR 0186: Figma signs in, and one Figma consent links the identity, grants the read and signs the person in

**Status:** Proposed
**Date:** 2026-12-15
**Authors:** Felix T.J. Dietrich

**Amends:** [ADR 0088](0088-a-person-signs-in-through-an-instance-login-provider-and-is-one-account.md)

**Builds on:** [ADR 0175](0175-an-editor-host-pairs-in-one-click-the-member-approves-the-request-by-its-id-and-picks-the-code-the-host-shows.md), [ADR 0185](0185-hephaestus-reads-a-figma-version-with-the-members-own-grant-at-the-members-request.md)

## Context

A member who connects the Figma plugin pairs it in a browser (ADR 0175). There they sign in to Hephaestus through their organization's sign-in, GitHub or GitLab.
Many Figma users have no Hephaestus session in that browser.
For the server read, they then consent to Figma a second time (ADR 0185).
Hephaestus also never learns which Figma user a member is, so it cannot recognize a version that the member saved.

ADR 0088 rule 1, with its update of 2026-11-27, lets GitHub, GitLab and OpenID Connect providers sign in. Slack and Outline only link.
Figma's OAuth is OAuth 2.0. `GET /v1/me` returns the user's `id`, `handle`, `img_url` and `email`. Figma issues no OpenID Connect ID token, so the generic OIDC provider cannot serve it.

## Decision drivers

- One consent for each person and Figma app, never two.
- No new phishing path. The code pick of ADR 0175 stays.
- Email never resolves an account (ADR 0088 rule 4).
- No extra service for self-hosters.

## Considered options

1. **Keep Figma link-only, as ADR 0185 has it.** Every first pairing needs another sign-in, and the read needs a second consent.
2. **Figma signs in on the pairing page only.** It is safe, but the same identity then signs in on one page and not on another.
3. **Keycloak brokering with Figma upstream.** Hephaestus has no Keycloak (ADR 0088 rule 2), and Figma is not an OIDC provider. The read also needs the Figma refresh token in Hephaestus, so a broker would be a second owner of that token. Rejected.
4. **Skip the code pick when the plugin's Figma user matches the browser's.** `figma.currentUser` is unsigned, and any client can send any id. Rejected.
5. **Figma signs in like GitHub and GitLab (chosen).**

## Decision

1. **`FIGMA` is a login provider type that signs in.** The identity key is `(provider_id, Figma user id, '')`. Figma calls the id a unique stable id of the user, so it needs no tenant part. The handle is the display name. Hephaestus keeps neither the email nor the image.
2. **A first Figma sign-in creates an account only when the operator allows it.** The setting belongs to the Figma login provider and is off by default. When it is off, an unlinked Figma user is asked to sign in another way and then to link. A Figma-only account behaves like a GitLab-only account: a later sign-in through another, unlinked provider creates a second account.
3. **Linking** to an existing account follows ADR 0088 rules 4 and 14: User settings, Connected accounts, with a recent sign-in.
4. **One consent, three results.** The consent asks for the read scopes of ADR 0185. It links the identity, stores the member grant for that app, and signs the person in. A refused consent creates neither the identity nor the grant.
5. **The pairing page offers Continue with Figma first.** A linked identity signs in at once. An unlinked identity signs in another way. Then the code pick of ADR 0175 also confirms the new link.
6. **ADR 0175 does not change.** The code pick at each pairing, the `FIGMA_PLUGIN` session and its refresh stay as decided.
7. **The plugin may send `figma.currentUser.id` only for two things:** to preselect, and to warn when it differs from the linked identity. It is never proof.

### What changes in ADR 0088

- **Rule 1.** Figma joins GitHub, GitLab and OIDC as a provider that signs in. Unlike them, it creates an account only when its operator setting allows it.

ADR 0088 carries this ADR in its `**Amended by:**` line. This section is the one record of the change, because an update block would be ADR 0088's third.

## Consequences

- Good: a linked member pairs a new device with two presses, and the read needs no second consent.
- Good: a version that a member saves and names by hand maps to that member through the identity.
- Bad: the security of a Figma account now guards a Hephaestus sign-in, as GitHub's does.
- Bad: the login provider gains a setting that the others do not have.

## Confirmation

- A sign-in test: a linked Figma identity signs in. An unlinked one creates an account only when the setting allows it, and otherwise creates nothing.
- A test that one consent creates the identity row and the member grant, and that a refused consent creates neither.
- A test that two accounts never share a Figma user id, and that a link needs a recent sign-in.
- The existing ADR 0175 tests for the code pick.
- An erasure test: the identity and every grant go.

## Revisit trigger

- Figma offers OpenID Connect, or a signed identity for plugins.
- A second login provider needs the account creation setting.

## Sources

- [Figma OAuth apps](https://developers.figma.com/docs/rest-api/oauth-apps/): the OAuth 2.0 flow, scopes and who can use an app.
- [Figma users types](https://developers.figma.com/docs/rest-api/users-types/): the id is a "unique stable id", and the email is present only on `/v1/me`.
- [RFC 8628 § 5.4](https://www.rfc-editor.org/rfc/rfc8628#section-5.4): remote phishing in cross-device flows, the reason why the code pick stays.
