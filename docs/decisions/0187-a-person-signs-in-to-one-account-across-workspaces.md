# ADR 0187: A person signs in to one account across workspaces

**Status:** Accepted
**Date:** 2026-12-15
**Authors:** Hephaestus maintainers

**Supersedes:** [ADR 0088](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0088-a-person-signs-in-through-an-instance-login-provider-and-is-one-account.md)

**Builds on:** [ADR 0056](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0056-one-practice-model-for-items-and-scans.md), [ADR 0096](0096-1-0-is-one-stopped-cutover-from-1-0-0-rc-1-and-keeps-nothing-for-0-x.md), [ADR 0202](0202-admins-see-what-hephaestus-does-and-only-a-conversation-with-the-mentor-is-private.md), [ADR 0200](0200-a-workspace-is-a-path-on-the-instance-host-and-has-no-host-of-its-own.md), [ADR 0186](0186-figma-signs-in-and-a-linked-members-consent-also-grants-the-read.md)

## Context

A person can use different providers in different workspaces. An email address can change hands.
A workspace can connect to a provider without trusting it to sign people in.
The instance must recognize the account and check its access separately for each workspace.

ADR 0088 spread these rules across its decision, two updates and later amendments.
This record keeps its rule numbers. [Auth architecture](../auth-architecture.md) describes the flows.
The [auth glossary](../auth-glossary.md) defines the terms.

## Decision drivers

- Keep one principal across workspaces and explicitly linked identities.
- Revoke a session on every replica without a separate identity service.
- Give reviewers a check for each grant of access.

## Considered options

Keep Spring Security `oauth2Login` and issue a signed session token with a revocation record in PostgreSQL.
This keeps the browser and installed-client flows. It costs a database read on each request.
The [alternatives](#already-priced-and-declined) still have the costs that ADR 0088 identified.

## Decision

1. **Sign-in uses instance login providers.** One `login_provider` row identifies each `(type, base_url)`.
   The permitted sign-in providers are GitHub, GitLab, OpenID Connect (OIDC) and Figma.
   Slack and Outline can only link to a signed-in account. A workspace `Connection` supplies data and cannot sign anyone in.

   - **OIDC.** An organization can use its own issuer. The issuer includes the path and cannot change on a saved provider.
     Apply the SCM endpoint policy to the issuer. Use the egress guard for discovery, token exchange and key retrieval. Follow no redirects.
     Verify the ID token with the discovered keys and RS256, ES256 or PS256. Require `iss` to match the saved issuer.
     Check `aud`, `azp`, `exp`, `iat` and the nonce. Take claims from that token alone. Do not call UserInfo.
     For a rolling upgrade, the release before the first OIDC writer must read OIDC rows without using them for sign-in.
   - **Figma.** An instance can have one Figma login provider at Figma's fixed URL.
     A workspace app can grant a read to a signed-in account that holds or explicitly links the same Figma identity.
     That app cannot sign anyone in.
     Only the instance app signs people in. A first sign-in creates an account only if the operator sets `config.figma.allowAccountCreation` to `true`. The default is `false`.
     Refusal writes no account or identity. Figma data cannot create an unclaimed account.
     [ADR 0186](0186-figma-signs-in-and-a-linked-members-consent-also-grants-the-read.md) owns consent, grants and pairing.

   Enforced by: `AuthBeginControllerLinkTest#shouldRejectLoginModeWhenTheProviderIsLinkOnly`, `HephaestusAuthSuccessHandlerTest#linkOnlyProviderLoginRedirectsToAuthErrorWithoutCookie`, `LoginProviderServiceTest#deleteRefusesTheLastSignInProviderEvenWhenALinkOnlyProviderRemains` and `uq_login_provider_type_base_url`.
   `OidcSignInIntegrationTest` and `LoginProviderServiceTest#shouldRenameAnOidcProviderWithoutTouchingItsIssuer` cover OIDC.
   Enforced by: `LoginProviderClientRegistrationRepositoryTest#shouldOfferOnlyTheEnabledInstanceFigmaAppForSignIn` and
   `AccountProvisioningIntegrationTest#shouldRefuseAnUnknownFigmaSubjectWithoutCreatingAnything`, `#shouldRejectAWorkspaceAppCallbackEvenWithTheSameSubject` and `#shouldSignInTheLinkedAccountOnlyWhileTheInstanceAppIsEnabled`.

2. **Hephaestus issues its own session tokens.** It runs neither Keycloak nor Spring Authorization Server.
   It publishes keys at `/.well-known/jwks.json` and has no OIDC discovery document of its own.
   Review the dependency lockfile for Keycloak and Spring Authorization Server.
3. **The principal is the account.** The `sub` of a Hephaestus token is the account ID.
   Roster sync can create an unclaimed account. Sign-in claims it through its exact identity ([ADR 0056](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0056-one-practice-model-for-items-and-scans.md)).
   Enforced by: `OidcSignInIntegrationTest#shouldCreateOneAccountKeyedOnTheIssuerAndSubjectAndFindItOnTheNextSignIn`.
4. **Only a provider identity resolves an account.** Each enabled `identity` key `(provider_id, provider_user_key, team_key)` is unique.
   Email and `email_verified` are contact data. A person must sign in recently and explicitly link each additional identity.
   An unlinked sign-in can create a separate account. Refuse a link if another claimed account already holds the identity.

   - OIDC uses `(provider_id, sub, '')`. Issuers on different paths of one host are separate. A tenant claim cannot split an issuer.
     Only `registration:subject` can match the OIDC bootstrap admin list. A username can change.
   - **Figma.** Use `(provider_id, Figma user ID, '')`. Only the subject can match the bootstrap list. The handle is for display only.
     Discard the email and image. A link needs a separate link consent in the same browser. Pairing approval cannot link an identity.
     A disconnected identity needs an explicit link before it can sign in again.
     Enforced by: `AccountProvisioningIntegrationTest#shouldLinkOnlyTheStableFigmaSubjectToTheAuthenticatedAccount` and `#shouldCreateOnlyWithPermissionAndBootstrapBySubjectAlone`.

   Enforced by: `uk_identity_provider_key`, `AccountProvisioningIntegrationTest#twoIdentitiesSharingOneEmailResolveToSeparateAccounts` and `AuthBeginControllerLinkTest#link_withStaleSignIn_asksToConfirmAccessAndWritesNoIntent`.
   `AccountRepository.findByPrimaryEmail` serves development sign-in. The `prod` profile refuses it (`DevLoginServiceTest#enabledUnderProd_failsClosedAtConstruction`).
   Review checks new callers. No ArchUnit rule bans email lookups.
   `AccountErasureIntegrationTest#shouldExportAndEraseAnOidcAccountWithoutTouchingTheSameSubjectAtAnotherIssuerOnTheHost` checks the issuer boundary.

5. **The browser uses one access cookie.** `__Host-HEPHAESTUS_AT` holds an ES256 JWT and has `HttpOnly`, `Secure` and `SameSite=Lax`.
   On routes that use `CookieBearerTokenResolver` to identify the caller, a nonblank access cookie takes precedence over the bearer header. The resolver ignores a cookie that the stale cookie filter rejected.
   There is no HTTP session. A cookie request that changes state requires the CSRF token. See [session deadlines](../admin/configuration-readiness.mdx#session-deadlines).
   Enforced by: `CookieBearerTokenResolverTest#resolve_cookieAndHeader_returnsCookieToken`, `CookieAuthenticationIntegrationTest#shouldRejectCookieAuthenticatedMutationWhenCsrfTokenIsMissing`, `CsrfProtectionIntegrationTest` and `AuthPropertiesTest#shouldRejectTheHostPrefixWhenCookiesAreInsecure`.
6. **Every issued token has an `issued_jwt` row.** The decoder checks `jti` on every request.
   It refuses access if PostgreSQL cannot answer or if the token carries `act`. The [rotation contract](../auth-architecture.md#rotation-contract) governs renewal.
   Enforced by: `RevocationAwareJwtDecoderTest#rejectsRevokedJti`, `#failsClosedWhenRevocationStoreErrors`, `#shouldRejectADelegatedTokenWhenItsSignatureIsStillValid` and `#rejectsAlgNoneToken`.
7. **`HephaestusJwtIssuer` follows the [claim table](../auth-glossary.md#jwt-claim-shape).** Only `core.auth.jwt` reads the raw token value.
   Not enforced. Review checks each claim against the table and each use of `Jwt.getTokenValue()`.
8. **A browser has one pending authorization request.** A new sign-in replaces it.
   The AES-GCM sealed `__Host-OAUTH_STATE` cookie holds the request and its PKCE verifier for 10 minutes.
   Use S256 for the challenge. Production refuses to start without the sealing key.
   Enforced by: `CookieOAuth2AuthorizationRequestRepositoryTest#rejectsTamperedCiphertext`, `AuthSecurityConfigTest#pkceResolverEmitsCodeChallengeForConfidentialGithubClient` and `#blankKeyInProdFailsClosed`.
9. **Installed clients have their own revocable sessions.** Clients with a redirect use the [PKCE handoff](0048-installed-clients-sign-in-with-a-pkce-handoff.md).
   Editor hosts without a redirect use [pairing](0175-an-editor-host-pairs-in-one-click-the-member-approves-the-request-by-its-id-and-picks-the-code-the-host-shows.md).
   Enforced by: `ClientSessionIntegrationTest` and `HostClientSessionIntegrationTest`.
10. **The signed-in app and API use the instance host.** The workspace address is `/w/<slug>` there.
    An optional workspace host redirects each `GET` or `HEAD` request to the instance host with HTTP 308. Other methods return HTTP 404.
    This includes a redirect for `/`. [ADR 0155](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0155-one-app-origin-and-a-workspace-host-serves-only-the-public-page.md#amendment-of-2026-11-30-only-a-read-moves-and-the-public-page-follows) reserves the signed-out public page for a later change.
    Enforced by: `WebAppIntegrationTest#shouldGrantAHostUnderTheInstanceHostNoCrossOriginAccess`.
11. **Membership belongs to the account.** `membership_pkey (account_id, workspace_id)` has a foreign key to `account`.
    A member needs no linked identity. Read the role from the database on each request.
    An instance admin without membership enters with audited `ADMIN` access and cannot become `OWNER` through that access.
    Enforced by: `WorkspaceContextFilterIntegrationTest#shouldAdmitMemberWhenSignedInAccountHasNoLinkedIdentity`, `#instanceSuperAdminWithoutMembershipIsElevatedToAdmin` and `PasskeyLifecycleIntegrationTest#shouldRequireInstanceElevationProofWithoutGrantingWorkspaceOwnership`.
12. **Membership requires an explicit grant.** A visit or first sign-in grants no membership, even in an empty workspace.
    Enforced by: `WorkspaceContextFilterIntegrationTest#autoSeedDisabledDoesNotGrantAdminToFirstVisitorOfEmptyMembershipWorkspace`.
13. **Admin access uses local passkeys.** Production requires one by default for instance administration.
    A workspace owner can require one for workspace administration. Each challenge has a single-use PostgreSQL row.
    [Recovery](../admin/passkeys.mdx) replaces credentials and grants no admin access.
    Enforced by: `PasskeyLifecycleIntegrationTest#shouldDenyOAuthOnlyInstanceAdminWhileKeepingEnrollmentAvailable`, `#shouldConsumeEnrollmentChallengeEvenWhenCredentialIsInvalid`, `#shouldRestrictRecoveryAndConsumeCodesOnce` and `AdminPasskeyScopeArchitectureTest`.
14. **Sensitive actions require a recent sign-in.** The [gate](../contributor/instance-admin.mdx#recent-sign-in-gate) applies to high-risk instance administration, identity links and changes that grant or remove workspace ownership.
    An owner may lower their own role without it. The gate also covers workspace deletion and changes to where a workspace edits its practices.
    Ending another session requires a recent sign-in. Signing out of the current session does not.
    The window is `hephaestus.auth.step-up-max-age`. A stale sign-in returns HTTP 403 with `step_up_required`.
    Enforced by: `RecentSignInByDefaultArchTest` and `StepUpGateIntegrationTest#aStaleAdminIsAskedToConfirmAccessAndTheRoleIsUnchanged`.
    `StepUpGateIntegrationTest#shouldAskAStaleSessionToConfirmAccessBeforeItSignsOutEveryOtherSession` checks session revocation.
15. **The last active instance admin stays.** Nobody can demote themselves or the last active admin. Demotion revokes that account's sessions.
    Enforced by: `AccountAdminRoleIntegrationTest#shouldKeepTheLastActiveAdminWhenTwoAdminsActOnEachOther`, `#cannotRevokeYourOwnAdminEvenWhenAnotherAdminExists` and `AccountServiceTest#demotingAnotherAdminSucceedsWhileMoreAdminsRemain`.
16. **Nobody acts as another account.** Admins cannot use a read-only view to open another person's private pages.
    Enforced by: rule 6, `StaffRoutesReturnNoPrivateContentTest` and `StepUpGateIntegrationTest#shouldRefuseARequestThatStillCarriesTheRemovedUserViewHeaders`.
17. **Deleting an account starts full person erasure.** After a recent sign-in, deletion revokes all sessions and sets `DELETING`.
    Erasure starts when the deletion commits ([ADR 0096](0096-1-0-is-one-stopped-cutover-from-1-0-0-rc-1-and-keeps-nothing-for-0-x.md)).
    `AccountPurger` removes results, feedback, memberships and identities through `PersonDataService.eraseForAccount`.
    The account row remains as a `DELETED` tombstone. Nobody can undo deletion.
    Enforced by: `StepUpGateIntegrationTest#aStaleSessionCannotDeleteItsOwnAccount`, `AccountServiceTest#softDeleteMarksDeletingRevokesAllSessionsAndAuditsAccountDeleted`,
    `AccountHardDeleteSweeperIntegrationTest#shouldPurgeAnAccountAsSoonAsItsOwnerDeletesIt`, `#sweepNow_deletingAccount_purgesChildrenClearsPiiAndFlipsToDeleted` and `AccountErasureIntegrationTest#shouldEraseAccountChoicesAndDerivedProofBeforeMembershipWhenTheAccountDeletesItself`.
18. **Partition the `auth_event` log** as [ADR 0018](0018-pg-partman-for-auth-event-partitioning.md) specifies.
    Enforced by: `ProductionSchemaContractIntegrationTest#shouldRecreateTheNewestAuthEventPartitionWhenMaintenanceRuns`.

## Consequences

- People can keep one account when they change workspaces. They must link another sign-in method before using it to reach the same account.
- Each provider that can sign in protects access to that account. A shared email address grants no access.
- Every replica sees a revocation as soon as the database makes it visible. A database outage blocks access.
- We maintain signing keys and token rotation. The signed cookie has no encryption. Its claims remain readable.
  `SameSite=Lax` permits cookies on some cross-site navigations. The stricter cookie recommendation below remains an open gap.
- Browser sessions have no separate idle timeout. By default an access token lasts 24 hours and renewal stops at seven days.
- One browser passkey verification covers ordinary protected admin reads until `adminMaxAge` expires. Sensitive operations use the shorter recent verification window. Turning silent mode on does not: it uses `adminMaxAge`.
- A deletion can remain pending until an operator confirms removal of feedback copies on a provider.

## Confirmation

`OidcSignInIntegrationTest` checks provider identity, token validation and explicit linking.
`WorkspaceContextFilterIntegrationTest` checks workspace access independently of sign-in.
The rules above name the other checks. Review covers dependency changes, email lookups and raw token use.

`AccountProvisioningIntegrationTest#shouldRollBackTheIdentityTouchWhenSessionIssuanceFails` checks the transaction for Figma sign-in.
`AccountUnlinkIdentityIntegrationTest#figmaShowsTheLinkDateAndCannotBeDisconnectedAsTheLastSignIn` checks the last sign-in method.
[ADR 0186](0186-figma-signs-in-and-a-linked-members-consent-also-grants-the-read.md#confirmation) also requires checks for member grants and plugin pairing.

## Revisit trigger

Reconsider server-side sessions if the browser needs more state or the claims must be confidential.
Reconsider the issuer if third parties need to sign in through Hephaestus.
Reconsider identity resolution if an upstream provider cannot supply a stable subject.

## Sources

- [OpenID Connect Core § 5.7](https://openid.net/specs/openid-connect-core-1_0.html#ClaimStability) defines the stable issuer and subject pair in rule 4.
- [Figma user types](https://developers.figma.com/docs/rest-api/users-types/) specify a stable user ID for the Figma identity in rule 4.
- [RFC 10017 § 6.1.3.2](https://www.rfc-editor.org/rfc/rfc10017.html#section-6.1.3.2) requires secure, HttpOnly cookies and recommends `SameSite=Strict`. Rule 5 retains the existing `Lax` setting.

## Already priced and declined

- [A smaller Keycloak deployment](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0088-a-person-signs-in-through-an-instance-login-provider-and-is-one-account.md#considered-options) still needs a realm and a second user model.
- [Spring Authorization Server](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0088-a-person-signs-in-through-an-instance-login-provider-and-is-one-account.md#considered-options) adds endpoints and still needs a browser cookie.
- [Spring Session JDBC with an opaque cookie](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0088-a-person-signs-in-through-an-instance-login-provider-and-is-one-account.md#considered-options) requires a rewrite of the installed-client flow and session tests.
- [ADR 0186](0186-figma-signs-in-and-a-linked-members-consent-also-grants-the-read.md#considered-options) explains why Figma sign-in applies beyond pairing and why the code choice stays.
- [ADR 0088's earlier decisions](https://github.com/hephaestus-build/Hephaestus/blob/98725d8322e5a28e0f53a53ece1312fec810f5c2/docs/decisions/0088-a-person-signs-in-through-an-instance-login-provider-and-is-one-account.md#already-priced-and-declined) record the other alternatives, including workspace sign-in, membership keyed on a code host user and impersonation.

## Update — 2026-12-24: rule 10, a workspace has no host of its own

[ADR 0200](0200-a-workspace-is-a-path-on-the-instance-host-and-has-no-host-of-its-own.md) supersedes ADR 0155.
Rule 10 now reads: the signed-in app and API use the instance host, and the workspace address is `/w/<slug>` there.
No workspace host exists, so nothing redirects from one.
The reason is in ADR 0200: the host only repeated an address that the workspace already has.

## Update — 2026-12-29: rules 1 and 4, sign-in with a passkey

A discoverable passkey can identify an existing account in the browser.
This lets the person sign in without a round trip to a provider.
The account must still have an active link to a provider that permits sign-in.
A passkey cannot create an account, claim a provider identity or grant workspace access.
[Auth architecture](../auth-architecture.md#browser-sign-in-with-a-passkey) describes the separate confirmation for protected actions.
