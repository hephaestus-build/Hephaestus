package de.tum.cit.aet.hephaestus.work.scm.gitlab.pipeline;

import static org.assertj.core.api.Assertions.assertThat;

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
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.CheckState;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.pipeline.dto.GitLabPipelineEventDTO;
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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class GitLabPipelineEventHandlerIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private List<ProviderEventProof> deliveryProofs;

    @Autowired
    private ConnectionSettings routeSettings;

    @Autowired
    private GitLabProjectAdmission routeAdmissionReads;

    private Workspace savedWorkspace;

    private static final String PIPELINE_SHA = "bcbb5ec396a2c0f828686f14fac9b80b780504f2";

    @Autowired
    private GitLabPipelineEventHandler handler;

    @Autowired
    private PullRequestRepository pullRequestRepository;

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
    private TransactionTemplate transactionTemplate;

    private IdentityProvider provider;
    private Repository repository;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        provider = gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, "https://gitlab.lrz.de")
                .orElseGet(() -> gitProviderRepository.save(
                        new IdentityProvider(IdentityProviderType.GITLAB, "https://gitlab.lrz.de")));
        Organization org = new Organization();
        org.setNativeId(1L);
        org.setLogin("hephaestustest");
        org.setCreatedAt(Instant.now());
        org.setUpdatedAt(Instant.now());
        org.setName("HephaestusTest");
        org.setAvatarUrl("");
        org.setHtmlUrl("https://gitlab.lrz.de/hephaestustest");
        org.setProviderId(Objects.requireNonNull(provider.getId()));
        org = organizationRepository.save(org);
        repository = new Repository();
        repository.setNativeId(246765L);
        repository.setName("demo-repository");
        repository.setNameWithOwner("hephaestustest/demo-repository");
        repository.setHtmlUrl("https://gitlab.lrz.de/hephaestustest/demo-repository");
        repository.setVisibility(Repository.Visibility.PRIVATE);
        repository.setDefaultBranch("main");
        repository.setCreatedAt(Instant.now());
        repository.setUpdatedAt(Instant.now());
        repository.setPushedAt(Instant.now());
        repository.setOrganization(org);
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
        repository = repositoryRepository.save(repository);
        Workspace workspace = new Workspace();
        workspace.setWorkspaceSlug("hephaestus-test-gitlab");
        workspace.setDisplayName("HephaestusTest GitLab");
        workspace.resume();
        workspace.setPublicActivityEnabled(true);
        workspace.setAccountLogin("hephaestustest");
        workspace.setAccountType(AccountType.ORG);
        workspace = workspaceRepository.save(workspace);
        savedWorkspace = workspace;
        var connection = new Connection(
                workspace.getId(), IntegrationKind.GITLAB, new GitLabConfig(provider.getServerUrl(), 42L, null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connections.saveAndFlush(connection);
        WorkspaceTestFixtures.linkOrganization(workspace, org.getId());
        var monitor = new RepositoryToMonitor();
        monitor.setWorkspaceId(workspace.getId());
        monitor.setConnectionId(WorkspaceTestFixtures.sourceId(workspace.getId()));
        monitor.setNameWithOwner(repository.getNameWithOwner());
        monitor.setNativeId(repository.getNativeId());
        monitors.saveAndFlush(monitor);
    }

    @Test
    void shouldReturnTheEventKey() {
        assertThat(handler.eventName()).isEqualTo("pipeline");
    }

    @Test
    void shouldRecordTheFailedPipelineOnTheMergeRequestItNames() throws Exception {
        PullRequest mr = persistMergeRequest(11);

        handleOnRoute(load("pipeline"));

        PullRequest checked = pullRequestRepository.findById(mr.getId()).orElseThrow();
        assertThat(checked.getHeadCheckState()).isEqualTo(CheckState.FAILURE);
        assertThat(checked.getHeadCheckSha()).isEqualTo(PIPELINE_SHA);
    }

    @ParameterizedTest
    @CsvSource({"failed, success, FAILURE", "success, failed, SUCCESS"})
    void shouldKeepTheLaterPipelineStatusWhenAnEarlierHookIsProcessedAfterIt(
            String later, String earlier, CheckState kept) throws Exception {
        PullRequest mr = persistMergeRequest(11);
        Instant laterAt = Instant.parse("2026-09-30T10:00:05.000001Z");

        receive(pipeline(later), laterAt);
        receive(pipeline(earlier), laterAt.minusSeconds(4));

        PullRequest checked = pullRequestRepository.findById(mr.getId()).orElseThrow();
        assertThat(checked.getHeadCheckState()).isEqualTo(kept);
        assertThat(checked.getHeadCheckObservedAt()).isEqualTo(laterAt);
    }

    @Test
    void shouldRecordAPipelineThatPassesOnARetryAfterItFailed() throws Exception {
        PullRequest mr = persistMergeRequest(11);
        Instant failedAt = Instant.parse("2026-09-30T10:00:00Z");

        receive(pipeline("failed"), failedAt);
        receive(pipeline("success"), failedAt.plusSeconds(30));

        assertThat(pullRequestRepository.findById(mr.getId()).orElseThrow().getHeadCheckState())
                .isEqualTo(CheckState.SUCCESS);
    }

    @Test
    void shouldIgnoreAPipelineForAnEarlierMergeRequestWithTheSameNumberAndHead() throws IOException {
        PullRequest current = persistMergeRequest(11);
        GitLabPipelineEventDTO event = pipeline("failed");
        receive(
                new GitLabPipelineEventDTO(
                        event.objectKind(),
                        event.project(),
                        event.objectAttributes(),
                        new GitLabPipelineEventDTO.MergeRequestRef(343217L, 11)),
                Instant.now());
        assertThat(pullRequestRepository.findById(current.getId()).orElseThrow().getHeadCheckState())
                .isNull();
    }

    private void receive(GitLabPipelineEventDTO event, Instant arrivedAt) {
        transactionTemplate.executeWithoutResult(status -> handleOnRoute(event, arrivedAt));
    }

    /** The recorded pipeline webhook with {@code status}. */
    private GitLabPipelineEventDTO pipeline(String status) throws IOException {
        ObjectNode payload = (ObjectNode) objectMapper.readTree(
                new ClassPathResource("gitlab/pipeline.json").getContentAsString(StandardCharsets.UTF_8));
        ((ObjectNode) payload.get("object_attributes")).put("status", status);
        return objectMapper.treeToValue(payload, GitLabPipelineEventDTO.class);
    }

    private PullRequest persistMergeRequest(int iid) {
        PullRequest pr = new PullRequest();
        pr.setNativeId(343218L);
        pr.setNumber(iid);
        pr.setTitle("Add fixture feature");
        pr.setState(PullRequest.State.OPEN);
        pr.setRepository(repository);
        pr.setHeadRefOid(PIPELINE_SHA);
        pr.setCreatedAt(Instant.now());
        pr.setUpdatedAt(Instant.now());
        pr.setProviderId(Objects.requireNonNull(provider.getId()));
        return pullRequestRepository.save(pr);
    }

    private GitLabPipelineEventDTO load(String fixture) throws IOException {
        String json = new ClassPathResource("gitlab/" + fixture + ".json").getContentAsString(StandardCharsets.UTF_8);
        return objectMapper.readValue(json, GitLabPipelineEventDTO.class);
    }

    /** Delivers {@code event} on the connection route of the fixture workspace, as admission would. */
    private <T> @Nullable T onRoute(Object event, Supplier<@Nullable T> handling) {
        return new GitLabRouteTestFixtures.Deliveries(
                        connections,
                        routeSettings,
                        routeAdmissionReads,
                        objectMapper,
                        transactionTemplate,
                        "https://gitlab.lrz.de",
                        deliveryProofs)
                .call(savedWorkspace, repository, event, handling);
    }

    private void handleOnRoute(GitLabPipelineEventDTO event) {
        onRoute(event, () -> {
            handle(handler, event);
            return null;
        });
    }

    private void handleOnRoute(GitLabPipelineEventDTO event, Instant arrivedAt) {
        onRoute(event, () -> {
            transactionTemplate.executeWithoutResult(status -> handler.handle(event, arrivedAt));
            return null;
        });
    }
}
