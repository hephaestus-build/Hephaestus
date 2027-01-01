package de.tum.cit.aet.hephaestus.accounts.sessions.jwt;

import java.util.Set;

/**
 * The data {@link HephaestusJwtIssuer} bakes into a Hephaestus access token. Built by
 * {@link JwtPrincipalFactory} from the locked account status and role.
 *
 * @param accountId Hephaestus account id → {@code sub}
 * @param roles     instance roles ({@code "app_admin"} for an instance admin) → {@code roles}, read by the authority converter and every
 *                  {@code @PreAuthorize(hasAuthority(...))}
 */
public record JwtPrincipal(Long accountId, Set<String> roles) {}
