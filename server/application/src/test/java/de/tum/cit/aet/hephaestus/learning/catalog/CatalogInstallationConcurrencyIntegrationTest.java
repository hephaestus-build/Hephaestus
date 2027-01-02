package de.tum.cit.aet.hephaestus.learning.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.learning.practice.Practice;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeRepository;
import de.tum.cit.aet.hephaestus.learning.practice.settings.PracticeSettingsFixtures;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.PersonalSpaceFixtures;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceCreatedEvent;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionOperations;

class CatalogInstallationConcurrencyIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    TransactionOperations transactions;

    @Autowired
    PracticeCatalogInstallationManager installer;

    @Autowired
    PracticeRepository practices;

    @Autowired
    ApplicationEventPublisher events;

    @Autowired
    @FixtureSql.Rows
    JdbcTemplate jdbc;

    @Autowired
    MeetingTransactions meetings;

    @Test
    void shouldKeepTheFirstInstallReceiptWhenTheInstallationIsRequestedAgain() {
        var owner = persistUser("install-owner");
        var workspace = createWorkspace("catalog-install", "Install", "install-org", AccountType.ORG, owner);
        installer.install(workspace.getId());
        var first = PracticeSettingsFixtures.catalogInstallations(workspace.getId());
        assertThat(first).singleElement().isNotNull();
        List<Long> ids = practices.findByWorkspaceId(workspace.getId()).stream()
                .map(Practice::getId)
                .toList();
        assertThat(ids).isNotEmpty();
        installer.install(workspace.getId());
        assertThat(PracticeSettingsFixtures.catalogInstallations(workspace.getId()))
                .isEqualTo(first);
        assertThat(practices.findByWorkspaceId(workspace.getId()))
                .extracting(Practice::getId)
                .containsExactlyInAnyOrderElementsOf(ids);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldInstallWithoutTurningOnCopiesForAnExistingWorkspace(boolean missingSettings) {
        var owner = persistUser("no-copy-owner");
        String slug = missingSettings ? "missing-settings" : "no-copy";
        var workspace = createWorkspace(slug, "No copy", slug, AccountType.ORG, owner);
        assertThat(PracticeSettingsFixtures.catalogInstallations(workspace.getId()))
                .containsOnlyNulls();
        if (missingSettings) {
            PostgreSQLTestContainer.ownerJdbc()
                    .update("DELETE FROM practice_settings WHERE workspace_id = ?", workspace.getId());
        }

        installer.install(workspace.getId());

        assertThat(PracticeSettingsFixtures.catalogInstallations(workspace.getId()))
                .singleElement()
                .isNotNull();
        assertWorkCopyOff(workspace.getId());
        assertThat(practices.findByWorkspaceId(workspace.getId())).isNotEmpty();
    }

    @Test
    void shouldInstallOneCopyWhenTwoInstallationsMeet() {
        var owner = persistUser("two-installs-owner");
        var workspace = createWorkspace("two-installs", "Two installs", "two-installs-org", AccountType.ORG, owner);

        var met = meetings.meet(
                Tx.stopping(() -> installedPractices(workspace.getId()), "INSERT INTO practice("),
                Tx.running(() -> installedPractices(workspace.getId())));

        assertThat(met.secondWaited()).isTrue();
        assertThat(met.first()).isNotEmpty();
        assertThat(met.second()).as("the second finds the copy of the first").isEqualTo(met.first());
        assertThat(PracticeSettingsFixtures.catalogInstallations(workspace.getId()))
                .singleElement()
                .isNotNull();
    }

    private List<Long> installedPractices(long workspaceId) {
        installer.install(workspaceId);
        return practices.findByWorkspaceId(workspaceId).stream()
                .map(Practice::getId)
                .sorted()
                .toList();
    }

    /** Hephaestus creates no personal space yet. Its creator gets the row in the same way: with the event. */
    @Test
    void shouldGiveAPersonalSpaceItsRowBeforeTheCommitOfItsCreation() {
        long ownerId = Objects.requireNonNull(persistAccount("Personal owner").getId());

        long space = Objects.requireNonNull(transactions.execute(status -> {
            long created = PersonalSpaceFixtures.insertWithoutSettings(jdbc, ownerId);
            events.publishEvent(new WorkspaceCreatedEvent(created));
            return created;
        }));

        assertThat(PracticeSettingsFixtures.catalogInstallations(space))
                .singleElement()
                .isNotNull();
        assertWorkCopyOff(space);
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForList(
                                "SELECT version, review_scope_repositories, review_scope_people FROM review_settings WHERE workspace_id = ?",
                                space))
                .containsExactly(
                        Map.of("version", 0L, "review_scope_repositories", "ALL", "review_scope_people", "ALL"));
    }

    private static void assertWorkCopyOff(long workspaceId) {
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForMap(
                                "SELECT default_feedback_mode, work_copy_enabled FROM practice_settings WHERE workspace_id = ?",
                                workspaceId))
                .containsEntry("default_feedback_mode", null)
                .containsEntry("work_copy_enabled", false);
    }
}
