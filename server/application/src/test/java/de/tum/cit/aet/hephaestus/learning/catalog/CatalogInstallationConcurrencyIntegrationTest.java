package de.tum.cit.aet.hephaestus.learning.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.learning.catalog.dto.CatalogPracticeUpdateDTO;
import de.tum.cit.aet.hephaestus.learning.practice.CatalogOriginPresenter;
import de.tum.cit.aet.hephaestus.learning.practice.Practice;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeRepository;
import de.tum.cit.aet.hephaestus.learning.practice.settings.PracticeSettingsFixtures;
import de.tum.cit.aet.hephaestus.learning.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.learning.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.PersonalSpaceFixtures;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceCreatedEvent;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionOperations;

class CatalogInstallationConcurrencyIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    CatalogService catalog;

    @Autowired
    CatalogCustomizationService customization;

    @Autowired
    CatalogOriginPresenter presenter;

    @Autowired
    PracticeVersionService versions;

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

    @Test
    void shouldInstallTheCommittedDefinitionWhenACatalogWriteIsInProgress() throws Exception {
        var owner = persistUser("install-race-owner");
        var workspace = createWorkspace("catalog-race", "Install race", "install-race-org", AccountType.ORG, owner);
        assertThat(PracticeSettingsFixtures.catalogInstallations(workspace.getId()))
                .containsOnlyNulls();
        var current = catalog.effectiveCatalog().practices().stream()
                .filter(entry -> entry.shipped() != null)
                .findFirst()
                .orElseThrow();
        var definition = current.effective().definition();
        var updated = new PracticeDefinition(
                definition.name(),
                definition.reviewOn(),
                definition.appliesWhen(),
                definition.about(),
                definition.reads(),
                definition.reviewedBy(),
                "Committed catalog criteria",
                definition.script(),
                definition.commentAtPlace(),
                definition.guidance());
        var writeReady = new CountDownLatch(1);
        var allowCommit = new CountDownLatch(1);
        var installerStarted = new CountDownLatch(1);
        var writerPid = new AtomicInteger();
        var installerPid = new AtomicInteger();
        var writer =
                CompletableFuture.runAsync(OrganizationJobs.capture(() -> transactions.executeWithoutResult(ignored -> {
                    customization.updatePractice(
                            current.slug(),
                            new CatalogPracticeUpdateDTO(
                                    current.effective().kind().value(),
                                    current.effective().groupSlug(),
                                    DefinitionTestFixtures.authoring(updated),
                                    current.position()),
                            EntityTagPrecondition.parse(EntityTagPrecondition.format(current.etag())));
                    writerPid.set(
                            Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)));
                    writeReady.countDown();
                    awaitCommit(allowCommit);
                })));
        CompletableFuture<Void> installing = null;
        try {
            assertThat(writeReady.await(10, TimeUnit.SECONDS)).isTrue();
            installing = CompletableFuture.runAsync(OrganizationJobs.capture(() ->
                    transactions.executeWithoutResult(ignored -> {
                        installerPid.set(
                                Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)));
                        installerStarted.countDown();
                        installer.install(workspace.getId());
                    })));
            assertThat(installerStarted.await(10, TimeUnit.SECONDS)).isTrue();
            Awaitility.await()
                    .atMost(Duration.ofSeconds(10))
                    .untilAsserted(() -> assertThat(jdbc.queryForObject(
                                    "SELECT ? = ANY(pg_blocking_pids(?))",
                                    Boolean.class,
                                    writerPid.get(),
                                    installerPid.get()))
                            .isTrue());
        } finally {
            allowCommit.countDown();
            writer.get(10, TimeUnit.SECONDS);
            if (installing != null) installing.get(10, TimeUnit.SECONDS);
        }
        var installed = practices
                .findByWorkspaceIdAndSlug(workspace.getId(), current.slug())
                .orElseThrow();
        assertThat(versions.definitionOf(installed.getCurrentVersion()).criteria())
                .isEqualTo("Committed catalog criteria");
        assertThat(PracticeSettingsFixtures.catalogInstallations(workspace.getId()))
                .singleElement()
                .isNotNull();
        assertThat(presenter.history(installed)).hasSize(1);
    }

    private static void awaitCommit(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS))
                throw new IllegalStateException("Timed out waiting for catalog commit");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for catalog commit", exception);
        }
    }
}
