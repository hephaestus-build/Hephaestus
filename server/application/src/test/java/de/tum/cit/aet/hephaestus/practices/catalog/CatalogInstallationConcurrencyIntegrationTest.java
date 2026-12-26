package de.tum.cit.aet.hephaestus.practices.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.practices.CatalogOriginPresenter;
import de.tum.cit.aet.hephaestus.practices.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.PracticeCatalogInstallationManager;
import de.tum.cit.aet.hephaestus.practices.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.curated.BundledPracticeCatalogLoader;
import de.tum.cit.aet.hephaestus.practices.dto.CatalogPracticeUpdateDTO;
import de.tum.cit.aet.hephaestus.practices.model.Practice;
import de.tum.cit.aet.hephaestus.practices.settings.PracticeSettingsFixtures;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.PersonalSpaceFixtures;
import de.tum.cit.aet.hephaestus.workspaces.events.WorkspaceCreatedEvent;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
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
    JdbcTemplate jdbc;

    @Autowired
    MeetingTransactions meetings;

    /** The small catalog of the shared application. */
    @Autowired
    BundledPracticeCatalogLoader installed;

    @Autowired
    @Qualifier("bundledPracticeCatalogLoader")
    BundledPracticeCatalogLoader shipped;

    @Test
    void shouldInstallEveryPracticeThatTheReleaseShips() {
        var workspace = createWorkspace(
                "whole-catalog", "Whole catalog", "whole-catalog-org", AccountType.ORG, persistUser("whole-owner"));
        var small = installed.catalog();
        var whole = shipped.catalog();
        assertThat(whole.practices()).hasSizeGreaterThan(small.practices().size());
        // This class runs alone, so no other test asks for the catalog in the meantime.
        when(installed.catalog()).thenReturn(whole);
        try {
            installer.install(workspace.getId());
        } finally {
            when(installed.catalog()).thenReturn(small);
        }

        assertThat(practices.findByWorkspaceId(workspace.getId()))
                .extracting(Practice::getSlug)
                .containsExactlyInAnyOrderElementsOf(
                        whole.practices().stream().map(entry -> entry.slug()).toList());
    }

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

    /** The upgrade gave this workspace its row, and no copy of the catalog. */
    @Test
    void shouldInstallIntoTheStoredRowWhenTheWorkspaceNeverGotACopy() {
        var owner = persistUser("no-copy-owner");
        var workspace = createWorkspace("no-copy", "No copy", "no-copy-org", AccountType.ORG, owner);
        assertThat(PracticeSettingsFixtures.catalogInstallations(workspace.getId()))
                .containsOnlyNulls();

        installer.install(workspace.getId());

        assertThat(PracticeSettingsFixtures.catalogInstallations(workspace.getId()))
                .singleElement()
                .isNotNull();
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
                definition.scan(),
                definition.lineNotes(),
                definition.guidance(),
                null);
        var writeReady = new CountDownLatch(1);
        var allowCommit = new CountDownLatch(1);
        var installerStarted = new CountDownLatch(1);
        var writerPid = new AtomicInteger();
        var installerPid = new AtomicInteger();
        var writer = CompletableFuture.runAsync(() -> transactions.executeWithoutResult(ignored -> {
            customization.updatePractice(
                    current.slug(),
                    new CatalogPracticeUpdateDTO(
                            current.effective().kind().value(),
                            current.effective().groupSlug(),
                            DefinitionTestFixtures.authoring(updated),
                            current.position()),
                    EntityTagPrecondition.parse(EntityTagPrecondition.format(current.etag())));
            writerPid.set(Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)));
            writeReady.countDown();
            awaitCommit(allowCommit);
        }));
        CompletableFuture<Void> installing = null;
        try {
            assertThat(writeReady.await(10, TimeUnit.SECONDS)).isTrue();
            installing = CompletableFuture.runAsync(() -> transactions.executeWithoutResult(ignored -> {
                installerPid.set(Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)));
                installerStarted.countDown();
                installer.install(workspace.getId());
            }));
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
