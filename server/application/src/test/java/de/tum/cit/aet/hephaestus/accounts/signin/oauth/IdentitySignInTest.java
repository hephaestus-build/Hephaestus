package de.tum.cit.aet.hephaestus.accounts.signin.oauth;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import java.time.Instant;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

@Tag("unit")
class IdentitySignInTest {
    @ParameterizedTest
    @CsvSource({"false, false, true", "false, true, true", "true, false, false", "true, true, true"})
    void shouldRefuseSignInWithALinkOnlyProvider(boolean linkOnly, boolean linking, boolean allowed) {
        assertThat(IdentitySignIn.allowsIntent(linkOnly, linking)).isEqualTo(allowed);
    }

    @ParameterizedTest
    @CsvSource({"false,  , true", "false, 7, true", "false, 8, false", "true,  8, true"})
    void shouldCheckWhoCanUseAnExistingLink(boolean claimable, @Nullable Long target, boolean expected) {
        assertThat(IdentitySignIn.mayUseLink(7L, target, claimable)).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource({
        "ACTIVE, ALLOW",
        "BLOCKED, BLOCKED",
        "UNCLAIMED, SUPPRESSED",
        "DELETING, SUPPRESSED",
        "DELETED, SUPPRESSED",
        "unknown, SUPPRESSED",
        "'', SUPPRESSED"
    })
    void shouldRequireAnActiveAccountAfterLocking(String status, IdentitySignIn.Access expected) {
        assertThat(IdentitySignIn.lockedAccount(status)).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource({
        "ACTIVE,     , true",
        "ACTIVE,    7, true",
        "ACTIVE,    8, false",
        "UNCLAIMED,  , false",
        "UNCLAIMED, 7, false",
        "UNCLAIMED, 8, false"
    })
    void shouldKeepAnUndatedIdentityWithItsOwner(Account.Status status, @Nullable Long target, boolean accepted) {
        assertThat(IdentitySignIn.withoutCreationDate(7L, status, target)).isEqualTo(accepted);
    }

    @ParameterizedTest
    @CsvSource({"2026-05-01T00:00:00Z, true", "2026-06-01T00:05:00Z, true", "2026-06-01T00:05:00.000000001Z, false"})
    void shouldAllowForTheDifferenceBetweenClocks(Instant createdAt, boolean accepted) {
        assertThat(IdentitySignIn.matchesCreationDate(Instant.parse("2026-06-01T00:00:00Z"), createdAt))
                .isEqualTo(accepted);
    }
}
