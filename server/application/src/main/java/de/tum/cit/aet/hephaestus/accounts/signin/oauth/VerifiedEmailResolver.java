package de.tum.cit.aet.hephaestus.accounts.signin.oauth;

import de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProvider.ProviderType;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.stereotype.Component;

/**
 * Derives the {@code (email, verified)} pair for a federated login, following Keycloak's "trust email"
 * brokering model: an email is marked VERIFIED only when the IdP explicitly attests it. Never used to
 * resolve an account (nOAuth defence) — only to populate {@code Account.primaryEmail} /
 * {@code primaryEmailVerifiedAt} for contact.
 *
 * <ul>
 *   <li><b>GitHub</b>: the {@code /user} email is unreliable, so the trusted signal is the
 *       {@code primary && verified} entry surfaced by {@link GitHubEmailOAuth2UserService} into the
 *       {@code email} + {@code email_verified} attributes.</li>
 *   <li><b>GitLab</b>: {@code /api/v4/user} reports the primary {@code email} and its {@code confirmed_at}. An
 *       instance that asks for no confirmation also sets that date, and Hephaestus trusts the instance. The
 *       address that GitLab invents for a person without one is no address.</li>
 *   <li><b>OpenID Connect</b>: the ID token's {@code email_verified} claim.</li>
 * </ul>
 *
 * @see <a href="https://openid.net/specs/openid-connect-core-1_0.html">OIDC Core §5.1</a>
 * @see <a href="https://docs.github.com/en/rest/users/emails">GitHub /user/emails</a>
 * @see <a href="https://docs.gitlab.com/api/users/">GitLab users API</a>
 */
@ConditionalOnServerRole
@Component
public class VerifiedEmailResolver {

    /** GitLab's {@code User#temp_oauth_email?}: the start of an address that it invents and confirms itself. */
    private static final String GITLAB_INVENTED_EMAIL = "temp-email-for-oauth";

    /** {@code email} may be null; {@code verified} is true only on explicit IdP attestation of a non-blank email. */
    public record ResolvedEmail(@Nullable String email, boolean verified) {}

    public ResolvedEmail resolve(ProviderType provider, OAuth2User principal) {
        String email = stringAttr(principal, "email");
        if (email == null) return new ResolvedEmail(null, false);
        if (!provider.datesEmailConfirmation()) return new ResolvedEmail(email, emailVerified(principal));
        if (email.startsWith(GITLAB_INVENTED_EMAIL)) return new ResolvedEmail(null, false);
        return new ResolvedEmail(email, stringAttr(principal, "confirmed_at") != null);
    }

    /**
     * True only when the IdP attests verification: OIDC ID-token {@code email_verified == true}, or the
     * GitHub user service's injected {@code email_verified == true} attribute. Absent/false ⇒ unverified.
     */
    private static boolean emailVerified(OAuth2User principal) {
        if (principal instanceof OidcUser oidc) {
            Boolean claim = oidc.getEmailVerified();
            if (claim != null) {
                return claim;
            }
        }
        Object attr = principal.getAttributes().get("email_verified");
        if (attr instanceof Boolean b) {
            return b;
        }
        return attr instanceof String s && Boolean.parseBoolean(s);
    }

    @Nullable
    private static String stringAttr(OAuth2User principal, String key) {
        Map<String, Object> attrs = principal.getAttributes();
        return (attrs.get(key) instanceof String s && !s.isBlank()) ? s : null;
    }
}
