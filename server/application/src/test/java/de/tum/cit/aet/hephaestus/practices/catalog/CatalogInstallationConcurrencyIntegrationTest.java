package de.tum.cit.aet.hephaestus.practices.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.practices.CatalogOriginPresenter;
import de.tum.cit.aet.hephaestus.practices.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.PracticeCatalogInstallationManager;
import de.tum.cit.aet.hephaestus.practices.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.PracticeGroupRepository;
import de.tum.cit.aet.hephaestus.practices.PracticeGroupService;
import de.tum.cit.aet.hephaestus.practices.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.PracticeReviewDigest;
import de.tum.cit.aet.hephaestus.practices.PracticeService;
import de.tum.cit.aet.hephaestus.practices.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.SourceContractPins;
import de.tum.cit.aet.hephaestus.practices.curated.BundledPracticeCatalog.BundledEntry;
import de.tum.cit.aet.hephaestus.practices.curated.BundledPracticeCatalogLoader;
import de.tum.cit.aet.hephaestus.practices.dto.CatalogPracticeUpdateDTO;
import de.tum.cit.aet.hephaestus.practices.model.Practice;
import de.tum.cit.aet.hephaestus.practices.model.PracticeGroup;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceCommands;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.json.JsonMapper;

@ResourceLock(InstanceCatalog.LOCK)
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
    WorkspaceRepository workspaces;

    @Autowired
    JdbcTemplate jdbc;

    @AfterEach
    void resetTheCatalog() {
        InstanceCatalog.reset(jdbc);
    }

    /**
     * The other tests create their workspaces from a small catalog. This one copies all that the release ships, on an
     * instance that changed nothing in it.
     */
    @Test
    void shouldGiveAWorkspaceEveryPracticeAndGroupThatTheReleaseShips(
            @Autowired @Qualifier("bundledPracticeCatalogLoader") BundledPracticeCatalogLoader shipped,
            @Autowired PracticeReviewDigest digest,
            @Autowired SourceContractPins pins,
            @Autowired JsonMapper mapper,
            @Autowired CatalogLock lock,
            @Autowired WorkspaceQueries workspaceQueries,
            @Autowired WorkspaceCommands workspaceCommands,
            @Autowired PracticeGroupService groupService,
            @Autowired PracticeGroupRepository groups,
            @Autowired PracticeService practiceService) {
        var owner = persistUser("install-release-owner");
        var workspace = createWorkspace("catalog-release", "Release", "install-release", AccountType.ORG, owner);
        var release = new PracticeCatalogInstallationManager(
                new CatalogService(mock(CatalogEntryRepository.class), shipped, digest, pins, mapper),
                lock,
                workspaceQueries,
                workspaceCommands,
                groupService,
                groups,
                practiceService,
                practices);

        transactions.executeWithoutResult(ignored -> release.install(workspace.getId()));

        assertThat(practices.findByWorkspaceId(workspace.getId()))
                .extracting(Practice::getSlug)
                .containsExactlyInAnyOrderElementsOf(shipped.catalog().practices().stream()
                        .map(BundledEntry::slug)
                        .toList());
        assertThat(groups.findByWorkspaceIdOrderByPositionAscNameAsc(workspace.getId()))
                .extracting(PracticeGroup::getSlug)
                .containsExactlyInAnyOrderElementsOf(shipped.catalog().groups().stream()
                        .map(BundledEntry::slug)
                        .toList());
    }

    @Test
    void shouldKeepTheFirstInstallReceiptWhenTheInstallationIsRequestedAgain() {
        var owner = persistUser("install-owner");
        var workspace = createWorkspace("catalog-install", "Install", "install-org", AccountType.ORG, owner);
        installer.install(workspace.getId());
        var first = workspaces.findById(workspace.getId()).orElseThrow().getPracticeCatalogInstalledAt();
        assertThat(first).isNotNull();
        List<Long> ids = practices.findByWorkspaceId(workspace.getId()).stream()
                .map(Practice::getId)
                .toList();
        assertThat(ids).isNotEmpty();
        installer.install(workspace.getId());
        assertThat(workspaces.findById(workspace.getId()).orElseThrow().getPracticeCatalogInstalledAt())
                .isEqualTo(first);
        assertThat(practices.findByWorkspaceId(workspace.getId()))
                .extracting(Practice::getId)
                .containsExactlyInAnyOrderElementsOf(ids);
    }

    @Test
    void shouldInstallTheCommittedDefinitionWhenACatalogWriteIsInProgress() throws Exception {
        var owner = persistUser("install-race-owner");
        var workspace = createWorkspace("catalog-race", "Install race", "install-race-org", AccountType.ORG, owner);
        assertThat(workspace.getPracticeCatalogInstalledAt()).isNull();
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
        var writer = CompletableFuture.runAsync(
                () -> transactions.executeWithoutResult(ignored -> {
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
                }),
                Thread::startVirtualThread);
        CompletableFuture<Void> installing = null;
        try {
            assertThat(writeReady.await(10, TimeUnit.SECONDS)).isTrue();
            installing = CompletableFuture.runAsync(
                    () -> transactions.executeWithoutResult(ignored -> {
                        installerPid.set(
                                Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)));
                        installerStarted.countDown();
                        installer.install(workspace.getId());
                    }),
                    Thread::startVirtualThread);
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
        assertThat(workspaces.findById(workspace.getId()).orElseThrow().getPracticeCatalogInstalledAt())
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
