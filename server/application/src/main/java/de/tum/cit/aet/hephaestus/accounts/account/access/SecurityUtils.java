package de.tum.cit.aet.hephaestus.accounts.account.access;

import de.tum.cit.aet.hephaestus.accounts.account.principal.AccountPrincipal;
import java.util.List;
import java.util.Optional;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Utility class for Spring Security.
 */
public final class SecurityUtils {

    /**
     * The instance-admin authority string minted by {@code JwtPrincipalFactory} for
     * {@code Account.AppRole.APP_ADMIN} accounts and gated on here by {@link #isSuperAdmin()}. It is a
     * security contract shared between that producer and this consumer — keep the two in agreement.
     */
    public static final String APP_ADMIN_AUTHORITY = "app_admin";

    public static final String ORGANIZATION_ADMIN_AUTHORITY = "organization_admin";

    private SecurityUtils() {}

    /**
     * Native account id, independent of the sign-in provider: the JWT subject of an app session, or the account of an
     * {@link AccountPrincipal}.
     */
    public static Optional<Long> getCurrentAccountId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null) {
            return Optional.empty();
        }
        if (authentication.getPrincipal() instanceof AccountPrincipal account) {
            return Optional.of(account.accountId());
        }
        if (!(authentication.getPrincipal() instanceof Jwt jwt)) {
            return Optional.empty();
        }
        String subject = jwt.getSubject();
        if (subject == null || subject.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(Long.parseLong(subject.trim()));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    public static boolean isSuperAdmin() {
        return hasRole(APP_ADMIN_AUTHORITY);
    }

    public static boolean isOrganizationAdmin() {
        return hasRole(ORGANIZATION_ADMIN_AUTHORITY);
    }

    private static boolean hasRole(String role) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof Jwt jwt)) {
            return false;
        }

        // Flat `roles` claim on the Hephaestus-issued JWT (ADR 0017).
        var rolesObj = jwt.getClaims().get("roles");
        return rolesObj instanceof List<?> roles && roles.contains(role);
    }
}
