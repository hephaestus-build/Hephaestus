package de.tum.cit.aet.hephaestus.learning.practice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.learning.spi.PracticeKind;
import de.tum.cit.aet.hephaestus.learning.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.WorkspacePurgeAdmission;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The purge deletes one workspace's practices, versions and groups in the purge's transaction. A practice names its
 * current version, and the database checks that reference only at commit.
 */
class PracticeWorkspacePurgeContributorIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final List<String> TABLES =
            List.of("practice_version_use", "practice_version", "practice", "practice_group");

    @Autowired
    PracticeWorkspacePurgeContributor purge;

    @Autowired
    WorkspacePurgeAdmission admission;

    @Autowired
    PracticeVersionService versions;

    @Autowired
    PracticeGroupRepository groups;

    @Autowired
    @FixtureSql.Rows
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate transactions;

    long mine;
    long other;

    @BeforeEach
    void setUpTwoWorkspaces() {
        mine = catalog("purged");
        other = catalog("kept");
    }

    @Test
    void shouldCommitWithoutTouchingAnotherWorkspace() {
        var before = counts(other);
        assertThat(counts(mine)).allMatch(count -> count > 0);

        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> purge.deleteWorkspaceData(mine)))
                .hasStackTraceContaining("lifecycle admission required");
        transactions.executeWithoutResult(status -> {
            admission.admitWorkspacePurge(mine);
            purge.deleteWorkspaceData(mine);
        });

        assertThat(counts(mine)).containsOnly(0L);
        assertThat(counts(other)).isEqualTo(before);
    }

    @Test
    void shouldRollBackEveryDeleteWhenThePurgeFailsLater() {
        var mineBefore = counts(mine);
        var otherBefore = counts(other);

        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
                    admission.admitWorkspacePurge(mine);
                    purge.deleteWorkspaceData(mine);
                    assertThat(counts(mine)).containsOnly(0L);
                    throw new IllegalStateException("a later purge step failed");
                }))
                .hasMessage("a later purge step failed");

        assertThat(counts(mine)).isEqualTo(mineBefore);
        assertThat(counts(other)).isEqualTo(otherBefore);
    }

    /** Deleting the versions before their practices relies on this; nothing defers it by hand. */
    @Test
    void shouldCheckTheCurrentVersionOfAPracticeAtCommit() {
        assertThat(jdbc.queryForObject(
                        "SELECT condeferrable AND condeferred FROM pg_constraint"
                                + " WHERE conname = 'sfk_practice_current_version'",
                        Boolean.class))
                .isTrue();
        assertThatThrownBy(() -> purge.deleteWorkspaceData(mine)).isInstanceOf(IllegalTransactionStateException.class);
    }

    /** A grouped practice with two versions, and a draft. */
    private long catalog(String suffix) {
        var owner = persistUser("purge-owner-" + suffix);
        var created = createWorkspace("purge-" + suffix, "Purge", "purge-org-" + suffix, AccountType.ORG, owner);
        long workspace = Objects.requireNonNull(created.getId());
        WorkFixtures.active(workspace, new ItemKind("github.pull_request"));
        var group = new PracticeGroup();
        group.setWorkspaceId(created.getId());
        group.setSlug("purge-group");
        group.setName("Purge group");
        groups.saveAndFlush(group);
        var practice = versions.create(new PracticeVersionService.NewPractice(
                workspace,
                "purge-practice",
                new PracticeKind("pull_request"),
                DefinitionTestFixtures.definition(),
                group.getId(),
                0,
                null));
        versions.append(
                practice,
                DefinitionTestFixtures.withCriteria(DefinitionTestFixtures.definition(), "Updated criteria."),
                null);
        versions.create(new PracticeVersionService.NewPractice(
                workspace,
                "purge-draft",
                new PracticeKind("pull_request"),
                DefinitionTestFixtures.definition(),
                null,
                1,
                null,
                PracticeState.DRAFT,
                false));
        return workspace;
    }

    private List<Long> counts(long workspace) {
        return TABLES.stream()
                .map(table -> Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT count(*) FROM " + table + " WHERE workspace_id = ?", Long.class, workspace)))
                .toList();
    }
}
