package de.tum.cit.aet.hephaestus.mentor.contact;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.TestErasure;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ErasureFixtures;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The store of a person's contact settings: one row per account, the owner policy and the person erasure. Nothing in
 * production writes the row yet, so the test writes it as the bound owner.
 */
class MentorContactSettingsStoreIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private AccountRepository accounts;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private ApplicationContext beans;

    @Test
    void shouldRefuseASecondRowForOneAccount() {
        long owner = signup();
        save(owner, owner, "OFTEN");

        assertThatThrownBy(() -> save(owner, owner, "SOMETIMES"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("mentor_contact_settingspk");
        assertThat(as(owner, () -> initiative(owner))).containsExactly("OFTEN");
    }

    @Test
    void shouldKeepAnEmptySettingAndRefuseAnUnknownValue() {
        long owner = signup();
        save(owner, owner, null);

        assertThat(as(owner, () -> initiative(owner)))
                .as("an empty setting follows the default")
                .containsExactly((String) null);
        long other = signup();
        assertThatThrownBy(() -> save(other, other, "ALWAYS"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_mentor_contact_settings_initiative");
    }

    @Test
    void shouldShowAForeignOwnerNoRow() {
        long owner = signup();
        long other = signup();
        save(owner, owner, "OFTEN");

        as(other, () -> {
            assertThat(initiative(owner)).isEmpty();
            assertThat(jdbc.update("UPDATE mentor_contact_settings SET paused = true WHERE account_id = ?", owner))
                    .isZero();
            assertThat(jdbc.update("DELETE FROM mentor_contact_settings WHERE account_id = ?", owner))
                    .isZero();
            return true;
        });
        assertThat(initiative(owner)).as("an unbound transaction reads nothing").isEmpty();
        assertThat(as(owner, () -> initiative(owner))).containsExactly("OFTEN");
        // PostgreSQL reports a policy refusal as SQLState 42501; its message is on the cause, not on Spring's wrapper.
        assertThatThrownBy(() -> save(other, signup(), "OFTEN"))
                .as("the owner policy refuses a row of another account")
                .rootCause()
                .hasMessageContaining("row-level security");
    }

    @Test
    void shouldLeaveNoRowAfterThePersonErasure() {
        long owner = signup();
        long other = signup();
        save(owner, owner, "OFTEN");
        save(other, other, "ONLY_WHEN_AGREED");

        ErasureFixtures.eraseAccount(
                TestErasure.of(beans).only("mentor_contact_settings").build(), owner);

        assertThat(as(owner, () -> initiative(owner))).isEmpty();
        assertThat(as(other, () -> initiative(other))).containsExactly("ONLY_WHEN_AGREED");
    }

    /** Writes the settings of {@code account} in a transaction bound to {@code bound}. */
    private void save(long bound, long account, @Nullable String initiative) {
        as(bound, () -> jdbc.update("""
                INSERT INTO mentor_contact_settings(account_id, initiative, preferred_route, paused, revision, created_at,
                    updated_at)
                VALUES (?, ?, NULL, NULL, 1, now(), now())
                """, account, initiative));
    }

    private List<@Nullable String> initiative(long account) {
        return jdbc.queryForList(
                "SELECT initiative FROM mentor_contact_settings WHERE account_id = ?", String.class, account);
    }

    private <T> T as(long account, Supplier<T> work) {
        return Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> {
            owners.ofJob(account);
            return work.get();
        }));
    }

    private long signup() {
        return Objects.requireNonNull(
                accounts.save(new Account("Contact settings owner")).getId());
    }
}
