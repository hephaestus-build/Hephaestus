package de.tum.cit.aet.hephaestus.accounts.core.auth.oauth;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.core.auth.provider.LoginProvider.ProviderType;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import org.springframework.security.oauth2.core.user.OAuth2User;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Pins the email-verification trust model: an email is VERIFIED only on explicit IdP attestation
 * (OIDC {@code email_verified==true}, GitHub's injected {@code email_verified} attribute or GitLab's
 * {@code confirmed_at}).
 */
class VerifiedEmailResolverTest extends BaseUnitTest {

    private final VerifiedEmailResolver resolver = new VerifiedEmailResolver();

    private static OAuth2User oauth2User(Map<String, Object> attrs) {
        return new DefaultOAuth2User(List.of(new SimpleGrantedAuthority("ROLE_USER")), attrs, "id");
    }

    private static OAuth2User oidcUser(Map<String, Object> claims) {
        OidcIdToken idToken = OidcIdToken.withTokenValue("tok")
                .subject("sub-1")
                .claims(c -> c.putAll(claims))
                .build();
        return new DefaultOidcUser(List.of(new SimpleGrantedAuthority("ROLE_USER")), idToken);
    }

    @Test
    void oidc_emailVerifiedTrue_returnsVerified() {
        OAuth2User user = oidcUser(Map.of("sub", "sub-1", "email", "a@b.de", "email_verified", true));

        VerifiedEmailResolver.ResolvedEmail r = resolver.resolve(ProviderType.OIDC, user);

        assertThat(r.email()).isEqualTo("a@b.de");
        assertThat(r.verified()).isTrue();
    }

    @Test
    void oidc_emailVerifiedFalse_returnsUnverified() {
        OAuth2User user = oidcUser(Map.of("sub", "sub-1", "email", "a@b.de", "email_verified", false));

        assertThat(resolver.resolve(ProviderType.OIDC, user).verified()).isFalse();
    }

    @Test
    void oidc_emailVerifiedAbsent_returnsUnverified() {
        OAuth2User user = oidcUser(Map.of("sub", "sub-1", "email", "a@b.de"));

        assertThat(resolver.resolve(ProviderType.OIDC, user).verified()).isFalse();
    }

    @Test
    void github_injectedVerifiedAttribute_returnsVerified() {
        OAuth2User user = oauth2User(Map.of("id", 7, "email", "p@x.de", "email_verified", true));

        VerifiedEmailResolver.ResolvedEmail r = resolver.resolve(ProviderType.GITHUB, user);

        assertThat(r.email()).isEqualTo("p@x.de");
        assertThat(r.verified()).isTrue();
    }

    @Test
    void github_plainEmailNoVerifiedAttr_returnsUnverified() {
        OAuth2User user = oauth2User(Map.of("id", 7, "email", "p@x.de"));

        assertThat(resolver.resolve(ProviderType.GITHUB, user).verified()).isFalse();
    }

    @Test
    void nullEmail_neverVerified() {
        OAuth2User user = oauth2User(Map.of("id", 7, "email_verified", true));

        VerifiedEmailResolver.ResolvedEmail r = resolver.resolve(ProviderType.GITHUB, user);
        assertThat(r.email()).isNull();
        assertThat(r.verified()).isFalse();
    }

    @Test
    void shouldTrustTheAddressOfAGitLabUserWithAConfirmationDate() {
        OAuth2User user = oauth2User(Map.of("id", 7, "email", "p@x.de", "confirmed_at", "2026-01-02T03:04:05.678Z"));

        assertThat(resolver.resolve(ProviderType.GITLAB, user))
                .isEqualTo(new VerifiedEmailResolver.ResolvedEmail("p@x.de", true));
    }

    @Test
    void shouldNotTrustTheAddressOfAGitLabUserWithoutAConfirmationDate() {
        OAuth2User user = oauth2User(Map.of("id", 7, "email", "p@x.de"));

        assertThat(resolver.resolve(ProviderType.GITLAB, user))
                .isEqualTo(new VerifiedEmailResolver.ResolvedEmail("p@x.de", false));
    }

    /** GitLab always sends the field, and it is null for a person who is not confirmed. */
    @Test
    void shouldNotTrustTheAddressOfAGitLabUserWhoseConfirmationDateIsNull() {
        OAuth2User user = oauth2User(JsonMapper.shared().readValue("""
                        {"id": 7, "email": "p@x.de", "confirmed_at": null}""", new TypeReference<Map<String, Object>>() {}));

        assertThat(user.getAttributes()).containsKey("confirmed_at");
        assertThat(resolver.resolve(ProviderType.GITLAB, user))
                .isEqualTo(new VerifiedEmailResolver.ResolvedEmail("p@x.de", false));
    }

    @Test
    void shouldIgnoreTheAddressThatGitLabInventsForAPersonWithoutOne() {
        OAuth2User user = oauth2User(Map.of(
                "id", 7, "email", "temp-email-for-oauth-ada@gitlab.localhost", "confirmed_at", "2026-01-02T03:04:05Z"));

        assertThat(resolver.resolve(ProviderType.GITLAB, user))
                .isEqualTo(new VerifiedEmailResolver.ResolvedEmail(null, false));
    }

    @Test
    void shouldReadAConfirmationDateFromGitLabOnly() {
        OAuth2User user = oauth2User(Map.of("id", 7, "email", "p@x.de", "confirmed_at", "2026-01-02T03:04:05Z"));

        assertThat(resolver.resolve(ProviderType.GITHUB, user).verified()).isFalse();
    }
}
