package de.tum.cit.aet.hephaestus.organizations.workspaces;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class PersonalSpaceErasureScopeIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private OwnerScope owners;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PersonalSpaceErasureScope personalSpaces;

    @Test
    void shouldEnterOnlyThePersonalSpaceOfTheErasedPersonAndReturnToThePerson() {
        long account = account();
        long other = account();
        long own = fixtureSql.read(rows -> PersonalSpaceFixtures.insert(rows, account));
        long foreign = fixtureSql.read(rows -> PersonalSpaceFixtures.insert(rows, other));
        long team = fixtureSql.read(rows -> Objects.requireNonNull(rows.queryForObject(
                "INSERT INTO workspace (display_name, slug, status, created_at)"
                        + " VALUES ('Team', 'erasure-scope', 'ACTIVE', now()) RETURNING id",
                Long.class)));
        startErasure(account);
        startErasure(other);
        String person = "SELECT current_setting('hephaestus.owner_person')";
        String slack = "SELECT slack_user_id FROM public.current_owner_slack_users()";
        var transaction = new TransactionTemplate(transactions);
        transaction.executeWithoutResult(status -> {
            owners.ofPerson(account, List.of(new PersonIdentity(1, "U1", "T1")));
            String bound = jdbc.queryForObject(person, String.class);
            personalSpaces.inErasedPersonalSpace(account, own, () -> {
                owners.ofWorkspaceJob(own);
                assertThat(jdbc.queryForObject("SELECT required_workspace()", Long.class))
                        .isEqualTo(own);
                assertThat(jdbc.queryForList(slack, String.class)).isEmpty();
            });
            assertThat(jdbc.queryForObject(person, String.class)).isEqualTo(bound);
            assertThat(jdbc.queryForList(slack, String.class)).containsExactly("U1");
            assertThatThrownBy(() -> owners.ofWorkspaceJob(own)).isInstanceOf(IllegalStateException.class);
            refuse(account, foreign);
            refuse(other, foreign);
            refuse(account, team);
        });
        transaction.executeWithoutResult(status -> {
            owners.ofPerson(null, List.of(new PersonIdentity(1, "identity-without-an-account", null)));
            refuse(account, own);
        });
        transaction.executeWithoutResult(status -> {
            owners.ofBoardJob(own, 15);
            refuse(account, own);
        });
        transaction.executeWithoutResult(status -> {
            owners.ofJob(other);
            refuse(account, own);
        });
    }

    @Test
    void shouldRequireTheDeletingOwnerEvenWithoutABoundPerson() {
        long account = account();
        long other = account();
        long space = fixtureSql.read(rows -> PersonalSpaceFixtures.insert(rows, account));
        startErasure(other);
        var transaction = new TransactionTemplate(transactions);
        transaction.executeWithoutResult(status -> refuse(account, space));
        startErasure(account);
        assertThatThrownBy(() -> personalSpaces.inErasedPersonalSpace(account, space, () -> {}))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("transaction");
        transaction.executeWithoutResult(status -> {
            refuse(other, space);
            personalSpaces.inErasedPersonalSpace(account, space, () -> owners.ofWorkspaceJob(space));
        });
        fixtureSql.write(rows -> rows.update("UPDATE account SET status='DELETED' WHERE id=?", account));
        transaction.executeWithoutResult(
                status -> personalSpaces.inErasedPersonalSpace(account, space, () -> owners.ofWorkspaceJob(space)));
    }

    private long account() {
        return fixtureSql.read(rows -> Objects.requireNonNull(rows.queryForObject(
                "INSERT INTO account (display_name, status) VALUES ('Owner of a space', 'ACTIVE') RETURNING id",
                Long.class)));
    }

    private void startErasure(long account) {
        fixtureSql.write(
                rows -> rows.update("UPDATE account SET status='DELETING',deleted_at=now() WHERE id=?", account));
    }

    private void refuse(long account, long space) {
        assertThatThrownBy(() -> personalSpaces.inErasedPersonalSpace(account, space, () -> {
                    throw new AssertionError("Entered a refused space");
                }))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("personal space");
    }
}
