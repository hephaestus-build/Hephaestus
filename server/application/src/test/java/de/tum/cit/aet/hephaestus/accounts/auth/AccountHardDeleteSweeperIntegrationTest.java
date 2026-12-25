package de.tum.cit.aet.hephaestus.accounts.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountFeature;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountFeatureRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.IssuedJwt;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.IssuedJwtRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The hourly sweep, which erases every deleting account of the instance. {@code AccountErasureIntegrationTest} asks what
 * the erasure of one account does and that a deletion starts it.
 */
class AccountHardDeleteSweeperIntegrationTest extends BaseIntegrationTest {

    private static final String TOMBSTONE_DISPLAY_NAME = "deleted-account";

    @Autowired
    private AccountHardDeleteSweeper sweeper;

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private AccountFeatureRepository accountFeatureRepository;

    @Autowired
    private IdentityRepository identityRepository;

    @Autowired
    private IssuedJwtRepository issuedJwtRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private IdentityProviderRepository providers;

    /** The same clock the sweeper reads — fixtures are positioned relative to it. */
    @Autowired
    private Clock clock;

    @BeforeEach
    void cleanState() {
        databaseTestUtils.cleanDatabase();
    }

    @Test
    void shouldPurgeADeletingAccountOnceAndNeverSelectItsTombstoneAgain() {
        Account account = newAccount("Ada Lovelace", "ada@example.com");
        account.setTimeZone("Europe/Berlin");
        Long id = persistedId(accountRepository.save(account).getId());
        seedChildRows(id);
        markDeleting(id, clock.instant());

        assertThat(childRowCounts(id))
                .as("precondition: all four child tables seeded")
                .containsExactly(1, 1, 1, 1);

        // Act
        int purged = sweeper.sweepNow();

        // Assert: return count + every observable side effect.
        assertThat(purged).as("exactly one deleting account was purged").isEqualTo(1);

        Account tombstone = accountRepository.findById(id).orElseThrow();
        assertThat(tombstone.getStatus())
                .as("status flipped to terminal DELETED")
                .isEqualTo(Account.Status.DELETED);
        assertThat(tombstone.getDisplayName()).as("display_name tombstoned").isEqualTo(TOMBSTONE_DISPLAY_NAME);
        assertThat(tombstone.getPrimaryEmail()).as("primary_email PII cleared").isNull();
        assertThat(tombstone.getPrimaryEmailVerifiedAt())
                .as("email-verified PII cleared")
                .isNull();
        assertThat(tombstone.getTimeZone()).as("time zone cleared").isNull();

        assertThat(childRowCounts(id))
                .as("all personal/auth child rows are gone (account_feature, identity,"
                        + " issued_jwt, account_export)")
                .containsExactly(0, 0, 0, 0);

        assertThat(sweeper.sweepNow())
                .as("re-running the sweep over a DELETED tombstone is a no-op")
                .isZero();
        Account unchanged = accountRepository.findById(id).orElseThrow();
        assertThat(unchanged.getStatus()).isEqualTo(Account.Status.DELETED);
        assertThat(unchanged.getDisplayName()).isEqualTo(TOMBSTONE_DISPLAY_NAME);
        assertThat(childRowCounts(id)).containsExactly(0, 0, 0, 0);
    }

    private IdentityProvider provider() {
        return providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> providers.saveAndFlush(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
    }

    /** Persists a real ACTIVE account via the production repository. */
    private Account newAccount(String displayName, String email) {
        Account account = new Account(displayName);
        account.setPrimaryEmail(email);
        account.setPrimaryEmailVerifiedAt(clock.instant());
        return accountRepository.save(account);
    }

    /** Persists one row in each child table that the sweeper purges, using real owned entities. */
    private void seedChildRows(Long accountId) {
        accountFeatureRepository.save(new AccountFeature(accountId, "notification_access"));

        Identity link = new Identity();
        link.setAccount(accountRepository.findById(accountId).orElseThrow());
        link.setProviderId(persistedId(provider().getId()));
        link.setProviderUserKey(Long.toString(100_000L + accountId));
        identityRepository.save(link);

        IssuedJwt jwt = new IssuedJwt(
                UUID.randomUUID(), accountId, clock.instant(), clock.instant().plus(Duration.ofHours(1)));
        issuedJwtRepository.save(jwt);

        PostgreSQLTestContainer.ownerJdbc().update("INSERT INTO account_export(account_id) VALUES (?)", accountId);
    }

    /**
     * Drives the account into the DELETING state with a chosen {@code deleted_at}. Mirrors what
     * {@code AccountService.softDelete} writes (status + deleted_at), but with explicit timing so
     * the fixture can sit either side of the cooldown cutoff deterministically.
     */
    private void markDeleting(Long accountId, Instant deletedAt) {
        Account account = accountRepository.findById(accountId).orElseThrow();
        account.startDeletion(deletedAt);
        accountRepository.save(account);
    }

    // Read JDBC deletion results from the database rather than the persistence context.
    private List<Integer> childRowCounts(Long accountId) {
        return List.of(
                count("account_feature", accountId),
                count("identity", accountId),
                count("issued_jwt", accountId),
                Objects.requireNonNull(PostgreSQLTestContainer.ownerJdbc()
                        .queryForObject(
                                "SELECT count(*) FROM account_export WHERE account_id = ?", Integer.class, accountId)));
    }

    private int count(String table, Long accountId) {
        Integer n = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM " + table + " WHERE account_id = ?", Integer.class, accountId);
        return n == null ? 0 : n;
    }

    private static long persistedId(@Nullable Long id) {
        assertNotNull(id);
        return id;
    }
}
