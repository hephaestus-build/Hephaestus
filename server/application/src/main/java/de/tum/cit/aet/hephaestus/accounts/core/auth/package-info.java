/**
 * Auth — Hephaestus-native authentication and identity.
 *
 * <p>Spring Security 7 native auth: {@code
 * oauth2Login} federates to upstream IdPs (the instance-scoped {@code login_provider} rows —
 * GitHub, GitLab.com, self-hosted GitLab — see {@link
 * de.tum.cit.aet.hephaestus.accounts.core.auth.provider.LoginProvider}); on success we mint our own
 * short-lived ES256 cookie-JWT via Spring's {@code NimbusJwtEncoder} + a DB-backed {@code
 * JWKSource}.
 *
 * <h2>Ubiquitous language</h2>
 *
 * <ul>
 *   <li><b>{@link de.tum.cit.aet.hephaestus.accounts.core.auth.domain.Account Account}</b> — the
 *       Hephaestus-native principal. One row per human, including unclaimed roster accounts. Holds
 *       {@code app_role}, contact email, preferences. <em>Not</em> the same as the git-provider
 *       actor mirror ({@code integration.scm.domain.user.User}).
 *   <li><b>{@link de.tum.cit.aet.hephaestus.accounts.core.auth.domain.Identity Identity}</b> — exact
 *       provider identity; includes {@code team_key} for team-scoped subjects. Active keys are
 *       unique on {@code (provider_id, provider_user_key, team_key)}. Lookup is <em>always</em> by
 *       {@code (provider, subject)}, never email (nOAuth defense). Provider mirrors resolve display
 *       data by the exact key.
 *   <li><b>{@link de.tum.cit.aet.hephaestus.core.auth.audit.AuthEvent AuthEvent}</b> — append-only
 *       authentication and privileged-access event. Monthly RANGE-partitioned on {@code
 *       occurred_at}, managed by pg_partman (maintain_auth_event_partitions via
 *       AuthEventPartitionMaintenance) with create-ahead and 12-month retention.
 * </ul>
 *
 * <h2>JWT format</h2>
 *
 * Claims: {@code iss}, {@code sub}, {@code aud}, {@code jti}, {@code iat}, {@code exp}, {@code roles}
 * (flat string array, Hephaestus-specific — read by the authority converter), and session deadlines. No
 * personal data: names come from the API. Signed ES256
 * with a DB-backed {@code JWKSource}; the public keys are published at {@code
 * /.well-known/jwks.json}. See {@code HephaestusJwtIssuer} for the authoritative shape.
 *
 * <h2>Module boundaries</h2>
 *
 * <ul>
 *   <li>Another module never uses {@code domain}. It uses the bean ports in {@code spi}, such as {@code
 *       AccountIdentityQuery}, {@code AccountPreferencesQuery} and {@code AccountMembershipQuery}.
 *   <li>This package does <em>not</em> depend on {@code workspaces} or on a provider adapter.
 *       Login {@code ClientRegistration}s are built from the {@code provider}
 *       store and exposed via the {@code IdentityProviderCatalog}/{@code GitProviderRegistry} SPI
 *       ports implemented in {@code integration.identity.connect}.
 *   <li>ArchUnit ({@code NoKeycloakImportTest}) forbids any {@code org.keycloak.*} import. {@code
 *       com.auth0:java-jwt} is intentionally retained (the attempt tokens of sandboxes + GitHub App
 *       token JWTs) and is NOT banned.
 * </ul>
 *
 * <p>See ADR 0017 for the full rationale.
 *
 * <p><b>Modulith:</b> this package is part of the {@code accounts} module. Another module reaches it only through a
 * named interface of that module, such as {@code accounts::auth-spi}.
 */
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.accounts.core.auth;
