package de.tum.cit.aet.hephaestus.work.scm.gitlab.milestone;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionSettings;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventProof;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.milestone.Milestone;
import de.tum.cit.aet.hephaestus.work.scm.domain.milestone.MilestoneRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.milestone.dto.GitLabMilestoneEventDTO;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabRouteTestFixtures;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@Tag("integration")
@DisplayName("GitLab Milestone Message Handler")
class GitLabMilestoneEventHandlerIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private List<ProviderEventProof> deliveryProofs;

    @Autowired
    private ConnectionSettings routeSettings;

    @Autowired
    private GitLabProjectAdmission routeAdmissionReads;

    @Autowired
    private TransactionTemplate routeTransactions;

    private Workspace savedWorkspace;

    // Fixture values from milestone.create.json
    private static final long NATIVE_MILESTONE_ID = 18066L;
    private static final int MILESTONE_IID = 2;
    private static final String FIXTURE_MILESTONE_TITLE = "v2.0.0";
    private static final String FIXTURE_MILESTONE_DESC = "Second major release";
    private static final String FIXTURE_DUE_DATE = "2026-06-01";
    private static final String FIXTURE_MILESTONE_HTML_URL =
            "https://gitlab.lrz.de/hephaestustest/demo-repository/-/milestones/2";

    // Repository/org setup
    private static final String FIXTURE_ORG_LOGIN = "hephaestustest";
    private static final String FIXTURE_REPO_FULL_NAME = "hephaestustest/demo-repository";

    @Autowired
    private GitLabMilestoneEventHandler handler;

    @Autowired
    private MilestoneRepository milestoneRepository;

    @Autowired
    private OrganizationRepository organizationRepository;

    @Autowired
    private RepositoryRepository repositoryRepository;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private IdentityProviderRepository gitProviderRepository;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private SharedEventRecorder eventListener;

    private Repository savedRepo;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        eventListener.clear();
        setupTestData();
    }

    // Event Type

    @Nested
    class EventTypeTest {

        @Test
        void returnsCorrectEventType() {
            assertThat(handler.eventName()).isEqualTo("milestone");
        }
    }

    // Basic Lifecycle

    @Nested
    class BasicLifecycleEvents {

        @Test
        void shouldPersistMilestoneOnCreateEvent() throws Exception {
            GitLabMilestoneEventDTO event = loadPayload("milestone.create");

            handleOnRoute(event);

            Milestone milestone = milestoneRepository
                    .findByNumberAndRepositoryId(MILESTONE_IID, savedRepo.getId())
                    .orElseThrow();

            assertThat(milestone.getNativeId()).isEqualTo(NATIVE_MILESTONE_ID);
            assertThat(milestone.getNumber()).isEqualTo(MILESTONE_IID);
            assertThat(milestone.getTitle()).isEqualTo(FIXTURE_MILESTONE_TITLE);
            assertThat(milestone.getDescription()).isEqualTo(FIXTURE_MILESTONE_DESC);
            assertThat(milestone.getState()).isEqualTo(Milestone.State.OPEN);
            assertThat(milestone.getDueOn()).isEqualTo(Instant.parse(FIXTURE_DUE_DATE + "T00:00:00Z"));
            assertThat(milestone.getHtmlUrl()).isEqualTo(FIXTURE_MILESTONE_HTML_URL);
            assertThat(milestone.getRepository().getId()).isEqualTo(savedRepo.getId());

            assertThat(eventListener.inRepository(ScmDomainEvent.MilestoneCreated.class, savedRepo.getId()))
                    .hasSize(1);
        }

        @Test
        void shouldCloseMilestoneOnCloseEvent() throws Exception {
            // Create first
            handleOnRoute(loadPayload("milestone.create"));
            eventListener.clear();

            // Close
            handleOnRoute(loadPayload("milestone.close"));

            Milestone milestone = milestoneRepository
                    .findByNumberAndRepositoryId(MILESTONE_IID, savedRepo.getId())
                    .orElse(null);
            assertThat(milestone).isNotNull();
            assertThat(milestone.getState()).isEqualTo(Milestone.State.CLOSED);
            assertThat(milestone.getClosedAt()).isNotNull();

            assertThat(eventListener.inRepository(ScmDomainEvent.MilestoneUpdated.class, savedRepo.getId()))
                    .hasSize(1);
        }

        @Test
        void shouldReopenMilestoneOnReopenEvent() throws Exception {
            // Create and close
            handleOnRoute(loadPayload("milestone.create"));
            handleOnRoute(loadPayload("milestone.close"));
            eventListener.clear();

            // Reopen
            handleOnRoute(loadPayload("milestone.reopen"));

            Milestone milestone = milestoneRepository
                    .findByNumberAndRepositoryId(MILESTONE_IID, savedRepo.getId())
                    .orElse(null);
            assertThat(milestone).isNotNull();
            assertThat(milestone.getState()).isEqualTo(Milestone.State.OPEN);
            assertThat(milestone.getClosedAt()).isNull();

            assertThat(eventListener.inRepository(ScmDomainEvent.MilestoneUpdated.class, savedRepo.getId()))
                    .hasSize(1);
        }
    }

    // Edge Cases

    @Nested
    class EdgeCases {

        @Test
        void shouldHandleMissingRepositoryGracefully() throws Exception {
            repositoryRepository.deleteAll();

            GitLabMilestoneEventDTO event = loadPayload("milestone.create");

            assertThatCode(() -> handleOnRoute(event)).doesNotThrowAnyException();
            assertThat(milestoneRepository.count()).isZero();
        }

        @Test
        @DisplayName("is idempotent — processing same event twice")
        void shouldBeIdempotent() throws Exception {
            GitLabMilestoneEventDTO event = loadPayload("milestone.create");

            handleOnRoute(event);
            long countAfterFirst = milestoneRepository.count();

            handleOnRoute(event);

            assertThat(milestoneRepository.count()).isEqualTo(countAfterFirst);
        }

        @Test
        void shouldHandleFullLifecycle() throws Exception {
            handleOnRoute(loadPayload("milestone.create"));
            assertThat(milestoneRepository
                            .findByNumberAndRepositoryId(MILESTONE_IID, savedRepo.getId())
                            .orElseThrow()
                            .getState())
                    .isEqualTo(Milestone.State.OPEN);

            handleOnRoute(loadPayload("milestone.close"));
            assertThat(milestoneRepository
                            .findByNumberAndRepositoryId(MILESTONE_IID, savedRepo.getId())
                            .orElseThrow()
                            .getState())
                    .isEqualTo(Milestone.State.CLOSED);

            handleOnRoute(loadPayload("milestone.reopen"));
            assertThat(milestoneRepository
                            .findByNumberAndRepositoryId(MILESTONE_IID, savedRepo.getId())
                            .orElseThrow()
                            .getState())
                    .isEqualTo(Milestone.State.OPEN);

            assertThat(milestoneRepository.count()).isEqualTo(1);
        }
    }

    // Helpers

    private GitLabMilestoneEventDTO loadPayload(String filename) throws IOException {
        ClassPathResource resource = new ClassPathResource("gitlab/" + filename + ".json");
        String json = resource.getContentAsString(StandardCharsets.UTF_8);
        return objectMapper.readValue(json, GitLabMilestoneEventDTO.class);
    }

    private void setupTestData() {
        IdentityProvider provider = gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, "https://gitlab.lrz.de")
                .orElseGet(() -> gitProviderRepository.save(
                        new IdentityProvider(IdentityProviderType.GITLAB, "https://gitlab.lrz.de")));

        Organization org = new Organization();
        org.setNativeId(1L);
        org.setLogin(FIXTURE_ORG_LOGIN);
        org.setCreatedAt(Instant.now());
        org.setUpdatedAt(Instant.now());
        org.setName("HephaestusTest");
        org.setAvatarUrl("");
        org.setHtmlUrl("https://gitlab.lrz.de/hephaestustest");
        org.setProviderId(Objects.requireNonNull(provider.getId()));
        org = organizationRepository.save(org);

        Repository repo = new Repository();
        repo.setNativeId(246765L);
        repo.setName("demo-repository");
        repo.setNameWithOwner(FIXTURE_REPO_FULL_NAME);
        repo.setHtmlUrl("https://gitlab.lrz.de/hephaestustest/demo-repository");
        repo.setVisibility(Repository.Visibility.PRIVATE);
        repo.setDefaultBranch("main");
        repo.setCreatedAt(Instant.now());
        repo.setUpdatedAt(Instant.now());
        repo.setPushedAt(Instant.now());
        repo.setOrganization(org);
        repo.setProviderId(Objects.requireNonNull(provider.getId()));
        savedRepo = repositoryRepository.save(repo);

        Workspace workspace = new Workspace();
        workspace.setWorkspaceSlug("hephaestus-test-gitlab");
        workspace.setDisplayName("HephaestusTest GitLab");
        workspace.resume();
        workspace.setPublicActivityEnabled(true);
        workspace.setAccountLogin(FIXTURE_ORG_LOGIN);
        workspace.setAccountType(AccountType.ORG);
        workspace = workspaceRepository.save(workspace);
        savedWorkspace = workspace;
        var connection = new Connection(
                workspace.getId(), IntegrationKind.GITLAB, new GitLabConfig(provider.getServerUrl(), 42L, null));
        ConnectionFixtures.confirmRoot(
                connection,
                new Connection.Root(42L, AccountType.ORG, Objects.requireNonNull(workspace.getAccountLogin()), null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connections.saveAndFlush(connection);
        WorkspaceTestFixtures.linkOrganization(workspace, org.getId());
        var monitor = new RepositoryToMonitor();
        monitor.setWorkspaceId(workspace.getId());
        WorkspaceTestFixtures.bindMonitor(monitor, WorkspaceTestFixtures.sourceId(workspace.getId()));
        monitor.setNameWithOwner(savedRepo.getNameWithOwner());
        monitor.setNativeId(savedRepo.getNativeId());
        monitors.saveAndFlush(monitor);
    }

    /** Delivers {@code event} on the connection route of the fixture workspace, as admission would. */
    private <T> @Nullable T onRoute(Object event, Supplier<@Nullable T> handling) {
        return new GitLabRouteTestFixtures.Deliveries(
                        connections,
                        routeSettings,
                        routeAdmissionReads,
                        objectMapper,
                        routeTransactions,
                        "https://gitlab.lrz.de",
                        deliveryProofs)
                .call(savedWorkspace, savedRepo, event, handling);
    }

    private void handleOnRoute(GitLabMilestoneEventDTO event) {
        onRoute(event, () -> {
            handle(handler, event);
            return null;
        });
    }
}
