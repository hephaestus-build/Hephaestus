package de.tum.cit.aet.hephaestus.accounts.signin.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.sessions.auth.AuthProperties;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Arrays;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/**
 * Pins {@code hephaestus.auth.bootstrap-admins} matching: by stable subject ({@code provider:1234567})
 * and by git login ({@code provider:@username}, case-insensitive), fail-closed on empty/null, and
 * malformed entries dropped (not booted on, not matched).
 */
class AdminBootstrapPolicyTest extends BaseUnitTest {

    private static AdminBootstrapPolicy policy(String @Nullable ... entries) {
        AuthProperties props = mock(AuthProperties.class);
        when(props.bootstrapAdmins()).thenReturn(entries == null ? null : Arrays.asList(entries));
        return new AdminBootstrapPolicy(props);
    }

    private static boolean promote(
            AdminBootstrapPolicy policy,
            @Nullable String registration,
            @Nullable String subject,
            @Nullable String login) {
        return new OrganizationContext(1, "first.example", true)
                .bind()
                .call(() -> policy.shouldPromote(registration, subject, login));
    }

    @Test
    void shouldRefuseMatchingSubjectsOutsideTheFirstOrganization() {
        var policy = policy("github:1234567");
        assertThat(policy.shouldPromote("github", "1234567", null)).isFalse();
        new OrganizationContext(2, "second.example", false)
                .bind()
                .run(() -> assertThat(policy.shouldPromote("github", "1234567", null))
                        .isFalse());
    }

    @Test
    void matchesByStableSubject() {
        AdminBootstrapPolicy p = policy("github:1234567", "gitlab-lrz:42");
        assertThat(promote(p, "github", "1234567", "octocat")).isTrue();
        assertThat(promote(p, "gitlab-lrz", "42", null)).isTrue();
    }

    @Test
    void matchesByUsernameCaseInsensitive() {
        AdminBootstrapPolicy p = policy("gitlab-lrz:@m.mustermann", "github:@Octocat");
        assertThat(promote(p, "gitlab-lrz", "999", "m.mustermann")).isTrue();
        assertThat(promote(p, "github", "888", "octocat")).isTrue(); // listed @Octocat, login octocat
        assertThat(promote(p, "github", "888", "OCTOCAT")).isTrue();
    }

    @Test
    void usernameEntryDoesNotMatchASubjectAndViceVersa() {
        AdminBootstrapPolicy p = policy("github:@octocat");
        // The literal "octocat" must not be matched as a subject, and the @ form must not match a
        // different login.
        assertThat(promote(p, "github", "octocat", "someone-else")).isFalse();
        assertThat(promote(p, "github", "123", "mona")).isFalse();
    }

    @Test
    void rejectsNonListedOrCrossProvider() {
        AdminBootstrapPolicy p = policy("github:1234567", "gitlab-lrz:@jdoe");
        assertThat(promote(p, "github", "9999999", "x")).isFalse(); // different subject
        assertThat(promote(p, "gitlab-lrz", "1234567", "x")).isFalse(); // right subject, wrong provider
        assertThat(promote(p, "github", "1", "jdoe")).isFalse(); // username listed only for gitlab-lrz
    }

    @Test
    void emptyOrNullAllowlistNeverPromotes_andNotConfigured() {
        assertThat(policy().isConfigured()).isFalse();
        assertThat(promote(policy(), "github", "1", "x")).isFalse();
        assertThat(promote(policy((String[]) null), "github", "1", "x")).isFalse();
    }

    @Test
    void nullRegistrationIsFalse() {
        AdminBootstrapPolicy p = policy("github:@octocat");
        assertThat(promote(p, null, "1", "octocat")).isFalse();
        assertThat(p.isConfigured()).isTrue();
    }

    @Test
    void trimsWhitespaceAndIgnoresMalformedEntries() {
        AdminBootstrapPolicy p = policy("  github:@octocat  ", "", "noColon", "github:", ":42", "gitlab-lrz:@");
        assertThat(promote(p, "github", "1", "octocat")).isTrue(); // trimmed entry still matches
        assertThat(promote(p, "github", "", null)).isFalse(); // "github:" dropped
        assertThat(promote(p, "", "42", null)).isFalse(); // ":42" dropped
        assertThat(promote(p, "gitlab-lrz", "9", "")).isFalse(); // "gitlab-lrz:@" (blank handle) dropped
    }

    @Test
    void subjectWithColonsKeepsEverythingAfterFirstColon() {
        AdminBootstrapPolicy p = policy("custom:urn:weird:99");
        assertThat(promote(p, "custom", "urn:weird:99", null)).isTrue();
    }
}
