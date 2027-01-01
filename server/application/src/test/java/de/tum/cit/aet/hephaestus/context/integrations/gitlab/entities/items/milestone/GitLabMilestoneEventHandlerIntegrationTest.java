package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.milestone;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionSettings;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.milestone.dto.GitLabMilestoneEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProject;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabRouteTestFixtures;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventProof;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.testconfig.AcrossWorkspaces;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ServiceWorkspace;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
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
class GitLabMilestoneEventHandlerIntegrationTest extends BaseIntegrationTest implements ServiceWorkspace {
    @Override
    public long serviceWorkspaceId() {
        return savedWorkspace.getId();
    }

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

    // Project/org setup
    private static final String FIXTURE_ORG_LOGIN = "hephaestustest";
    private static final String FIXTURE_REPO_FULL_NAME = "hephaestustest/demo-repository";

    @Autowired
    private GitLabMilestoneEventHandler handler;

    @Autowired
    private GitLabMilestoneRepository milestoneRepository;

    @Autowired
    private ProjectRepository repositoryRepository;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private IdentityProviderRepository gitProviderRepository;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectedProjectRepository monitors;

    @Autowired
    private ObjectMapper objectMapper;

    private Project savedRepo;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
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

            GitLabMilestone milestone = milestoneRepository
                    .findByProject_IdAndIid(savedRepo.getId(), MILESTONE_IID)
                    .orElseThrow();

            assertThat(milestone.getNativeId()).isEqualTo(NATIVE_MILESTONE_ID);
            assertThat(milestone.getIid()).isEqualTo(MILESTONE_IID);
            assertThat(milestone.getTitle()).isEqualTo(FIXTURE_MILESTONE_TITLE);
            assertThat(milestone.getDescription()).isEqualTo(FIXTURE_MILESTONE_DESC);
            assertThat(milestone.getState()).isEqualTo(GitLabMilestone.State.ACTIVE);
            assertThat(milestone.getDueOn()).isEqualTo(Instant.parse(FIXTURE_DUE_DATE + "T00:00:00Z"));
            assertThat(milestone.getWebUrl()).isEqualTo(FIXTURE_MILESTONE_HTML_URL);
            assertThat(Objects.requireNonNull(milestone.getProject()).getId()).isEqualTo(savedRepo.getId());
        }

        @Test
        void shouldCloseMilestoneOnCloseEvent() throws Exception {
            // Create first
            handleOnRoute(loadPayload("milestone.create"));

            // Close
            handleOnRoute(loadPayload("milestone.close"));

            GitLabMilestone milestone = milestoneRepository
                    .findByProject_IdAndIid(savedRepo.getId(), MILESTONE_IID)
                    .orElse(null);
            assertThat(milestone).isNotNull();
            assertThat(milestone.getState()).isEqualTo(GitLabMilestone.State.CLOSED);
        }

        @Test
        void shouldReopenMilestoneOnReopenEvent() throws Exception {
            // Create and close
            handleOnRoute(loadPayload("milestone.create"));
            handleOnRoute(loadPayload("milestone.close"));

            // Reopen
            handleOnRoute(loadPayload("milestone.reopen"));

            GitLabMilestone milestone = milestoneRepository
                    .findByProject_IdAndIid(savedRepo.getId(), MILESTONE_IID)
                    .orElse(null);
            assertThat(milestone).isNotNull();
            assertThat(milestone.getState()).isEqualTo(GitLabMilestone.State.ACTIVE);
        }
    }

    // Edge Cases

    @Nested
    class EdgeCases {

        @Test
        void shouldHandleMissingRepositoryGracefully() throws Exception {
            AcrossWorkspaces.deleteAll(repositoryRepository);

            GitLabMilestoneEventDTO event = loadPayload("milestone.create");

            assertThatCode(() -> handleOnRoute(event)).doesNotThrowAnyException();
            assertThat(AcrossWorkspaces.count(milestoneRepository)).isZero();
        }

        @Test
        @DisplayName("is idempotent — processing same event twice")
        void shouldBeIdempotent() throws Exception {
            GitLabMilestoneEventDTO event = loadPayload("milestone.create");

            handleOnRoute(event);
            long countAfterFirst = AcrossWorkspaces.count(milestoneRepository);

            handleOnRoute(event);

            assertThat(AcrossWorkspaces.count(milestoneRepository)).isEqualTo(countAfterFirst);
        }

        @Test
        void shouldHandleFullLifecycle() throws Exception {
            handleOnRoute(loadPayload("milestone.create"));
            assertThat(milestoneRepository
                            .findByProject_IdAndIid(savedRepo.getId(), MILESTONE_IID)
                            .orElseThrow()
                            .getState())
                    .isEqualTo(GitLabMilestone.State.ACTIVE);

            handleOnRoute(loadPayload("milestone.close"));
            assertThat(milestoneRepository
                            .findByProject_IdAndIid(savedRepo.getId(), MILESTONE_IID)
                            .orElseThrow()
                            .getState())
                    .isEqualTo(GitLabMilestone.State.CLOSED);

            handleOnRoute(loadPayload("milestone.reopen"));
            assertThat(milestoneRepository
                            .findByProject_IdAndIid(savedRepo.getId(), MILESTONE_IID)
                            .orElseThrow()
                            .getState())
                    .isEqualTo(GitLabMilestone.State.ACTIVE);

            assertThat(AcrossWorkspaces.count(milestoneRepository)).isEqualTo(1);
        }
    }

    // Helpers

    private GitLabMilestoneEventDTO loadPayload(String filename) throws IOException {
        ClassPathResource resource = new ClassPathResource("integrations/gitlab/" + filename + ".json");
        String json = resource.getContentAsString(StandardCharsets.UTF_8);
        return objectMapper.readValue(json, GitLabMilestoneEventDTO.class);
    }

    private void setupTestData() {
        IdentityProvider provider = gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, "https://gitlab.lrz.de")
                .orElseGet(() -> gitProviderRepository.save(
                        new IdentityProvider(IdentityProviderType.GITLAB, "https://gitlab.lrz.de")));

        Project repo = new Project();
        repo.setNativeId(246765L);
        repo.setName("demo-repository");
        repo.setPathWithNamespace(FIXTURE_REPO_FULL_NAME);
        repo.setWebUrl("https://gitlab.lrz.de/hephaestustest/demo-repository");
        repo.setDefaultBranch("main");
        repo.setCreatedAt(Instant.now());
        repo.setUpdatedAt(Instant.now());
        repo.setServerId(Objects.requireNonNull(provider.getId()));
        savedRepo = repositoryRepository.save(repo);

        Workspace workspace = new Workspace();
        workspace.setWorkspaceSlug("hephaestus-test-gitlab");
        workspace.setDisplayName("HephaestusTest GitLab");
        workspace.resume();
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
        var monitor = new ConnectedProject();
        monitor.setWorkspaceId(workspace.getId());
        monitor.setConnectionId(WorkspaceTestFixtures.sourceId(workspace.getId()));
        monitor.setServerId(savedRepo.getServerId());
        monitor.setPathWithNamespace(savedRepo.getPathWithNamespace());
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
