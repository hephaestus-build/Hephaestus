package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pipeline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionSettings;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.HeadPipelineDetails;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabWebhookContextResolver;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pipeline.dto.GitLabPipelineEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProject;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectVisibility;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabMergeRequestFacts;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabMergeRequestHead;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabTestReport;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabRouteTestFixtures;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventProof;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ServiceWorkspace;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class GitLabPipelineEventHandlerIntegrationTest extends BaseIntegrationTest implements ServiceWorkspace {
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

    private Workspace savedWorkspace;

    private static final String PIPELINE_SHA = "bcbb5ec396a2c0f828686f14fac9b80b780504f2";

    @Autowired
    private GitLabWebhookContextResolver contextResolver;

    private final GitLabCalls gitlab = mock(GitLabCalls.class);
    private GitLabPipelineEventHandler handler;

    @Autowired
    private MergeRequestRepository pullRequestRepository;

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

    @Autowired
    private TransactionTemplate transactionTemplate;

    private IdentityProvider provider;
    private Project repository;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        handler = new GitLabPipelineEventHandler(gitlab, contextResolver, pullRequestRepository, transactionTemplate);
        provider = gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, "https://gitlab.lrz.de")
                .orElseGet(() -> gitProviderRepository.save(
                        new IdentityProvider(IdentityProviderType.GITLAB, "https://gitlab.lrz.de")));
        repository = new Project();
        repository.setNativeId(246765L);
        repository.setName("demo-repository");
        repository.setPathWithNamespace("hephaestustest/demo-repository");
        repository.setWebUrl("https://gitlab.lrz.de/hephaestustest/demo-repository");
        repository.setVisibility(ProjectVisibility.PRIVATE);
        repository.setDefaultBranch("main");
        repository.setCreatedAt(Instant.now());
        repository.setUpdatedAt(Instant.now());
        repository.setServerId(Objects.requireNonNull(provider.getId()));
        repository = repositoryRepository.save(repository);
        Workspace workspace = new Workspace();
        workspace.setWorkspaceSlug("hephaestus-test-gitlab");
        workspace.setDisplayName("HephaestusTest GitLab");
        workspace.resume();
        workspace.setAccountLogin("hephaestustest");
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
        monitor.setServerId(repository.getServerId());
        monitor.setPathWithNamespace(repository.getPathWithNamespace());
        monitor.setNativeId(repository.getNativeId());
        monitors.saveAndFlush(monitor);
    }

    @Test
    void shouldReturnTheEventKey() {
        assertThat(handler.eventName()).isEqualTo("pipeline");
    }

    private void selected(long id, String status) {
        var access = mock(GitLabCalls.Access.class);
        when(gitlab.ofWorkspace(eq(savedWorkspace.getId()), any(ConnectionFencingToken.class)))
                .thenReturn(access);
        when(access.serverUrl()).thenReturn("https://gitlab.lrz.de");
        var job = new GitLabMergeRequestFacts.Job(
                101,
                "Build package",
                "build",
                status,
                null,
                null,
                new GitLabMergeRequestFacts.PipelineRef(id, 246765L, PIPELINE_SHA));
        when(access.<List<GitLabMergeRequestFacts.Job>>read(
                        any(),
                        ArgumentMatchers.<ParameterizedTypeReference<List<GitLabMergeRequestFacts.Job>>>any(),
                        eq("/projects/{project}/pipelines/{pipeline}/jobs?per_page={limit}"),
                        eq(246765L),
                        eq(id),
                        eq(20)))
                .thenReturn(ResponseEntity.ok(List.of(job)));
        int failed = "failed".equals(status) ? 1 : 0;
        var summary = new GitLabTestReport.Summary(
                Map.of("count", 4, "success", 3 - failed, "failed", failed, "skipped", 1, "error", 0),
                List.of(Map.of(
                        "name",
                        "unit",
                        "total_count",
                        4,
                        "success_count",
                        3 - failed,
                        "failed_count",
                        failed,
                        "skipped_count",
                        1,
                        "error_count",
                        0)));
        when(access.read(
                        any(),
                        eq(GitLabTestReport.Summary.class),
                        eq("/projects/{project}/pipelines/{pipeline}/test_report_summary?per_page={limit}"),
                        eq(246765L),
                        eq(id),
                        eq(20)))
                .thenReturn(ResponseEntity.ok(summary));
        var run = new GitLabMergeRequestHead.Pipeline(id, 246765L, PIPELINE_SHA, status, "feature", null);
        when(access.read(
                        any(),
                        eq(GitLabMergeRequestHead.class),
                        eq("/projects/{project}/merge_requests/{iid}"),
                        eq(246765L),
                        eq(11)))
                .thenReturn(ResponseEntity.ok(
                        new GitLabMergeRequestHead(343218L, 11, 246765L, PIPELINE_SHA, run, null, null)));
    }

    @Test
    void delayedHookUsesTheSelectedPipelinesCurrentStatusAfterRetry() throws IOException {
        MergeRequest mr = persistMergeRequest(11);
        selected(31, "failed");
        receive(pipeline("success"));
        var checked = pullRequestRepository.findById(mr.getId()).orElseThrow();
        assertThat(checked.getHeadPipelineStatus()).isEqualTo("failed");
        assertThat(checked.getHeadPipelineSha()).isEqualTo(PIPELINE_SHA);
        var jobs = headPipeline(checked);
        assertThat(jobs.path()).isEqualTo("/hephaestustest/demo-repository/-/pipelines/31");
        assertThat(jobs.jobs()).singleElement().satisfies(job -> {
            assertThat(job.path()).isEqualTo("/hephaestustest/demo-repository/-/jobs/101");
            assertThat(job.status()).isEqualTo("FAILED");
        });
        var report = Objects.requireNonNull(jobs.testReport());
        assertThat(report.counts().failed()).isOne();
        assertThat(report.suites())
                .singleElement()
                .satisfies(suite -> assertThat(suite.name()).isEqualTo("unit"));
        selected(31, "success");
        receive(pipeline("failed"));
        var retried = pullRequestRepository.findById(mr.getId()).orElseThrow();
        assertThat(retried.getHeadPipelineStatus()).isEqualTo("success");
        var latest = headPipeline(retried);
        assertThat(Objects.requireNonNull(latest.testReport()).counts().failed())
                .isZero();
    }

    @Test
    void ignoresBranchAndSupersededPipelinesOnTheSameCommit() throws IOException {
        MergeRequest mr = persistMergeRequest(11);
        var event = pipeline("failed");
        selected(32, "success");
        receive(event);
        receive(new GitLabPipelineEventDTO(event.objectKind(), event.project(), event.objectAttributes(), null));
        assertThat(pullRequestRepository.findById(mr.getId()).orElseThrow().getHeadPipelineStatus())
                .isNull();
    }

    @Test
    void shouldIgnoreAPipelineForAnEarlierMergeRequestWithTheSameNumberAndHead() throws IOException {
        MergeRequest current = persistMergeRequest(11);
        GitLabPipelineEventDTO event = pipeline("failed");
        selected(31, "failed");
        receive(new GitLabPipelineEventDTO(
                event.objectKind(),
                event.project(),
                event.objectAttributes(),
                new GitLabPipelineEventDTO.MergeRequestRef(343217L, 11)));
        assertThat(pullRequestRepository.findById(current.getId()).orElseThrow().getHeadPipelineStatus())
                .isNull();
    }

    private void receive(GitLabPipelineEventDTO event) {
        onRoute(event, () -> {
            handler.handle(event, EventSteps.untracked());
            return null;
        });
    }

    /** The recorded pipeline webhook with {@code status}. */
    private GitLabPipelineEventDTO pipeline(String status) throws IOException {
        ObjectNode payload = (ObjectNode) objectMapper.readTree(
                new ClassPathResource("integrations/gitlab/pipeline.json").getContentAsString(StandardCharsets.UTF_8));
        ((ObjectNode) payload.get("object_attributes")).put("status", status);
        return objectMapper.treeToValue(payload, GitLabPipelineEventDTO.class);
    }

    private HeadPipelineDetails headPipeline(MergeRequest change) {
        return Objects.requireNonNull(pullRequestRepository
                .findHeadPipeline(savedWorkspace.getId(), change.getId())
                .orElseThrow()
                .details());
    }

    private MergeRequest persistMergeRequest(int iid) {
        MergeRequest pr = new MergeRequest();
        pr.setNativeId(343218L);
        pr.setIid(iid);
        pr.setTitle("Add fixture feature");
        pr.setState(MergeRequest.State.OPENED);
        pr.setProject(repository);
        pr.setHeadSha(PIPELINE_SHA);
        pr.setCreatedAt(Instant.now());
        pr.setUpdatedAt(Instant.now());
        pr.setServerId(Objects.requireNonNull(provider.getId()));
        var saved = pullRequestRepository.save(pr);
        StoredWorkFixtures.selected(savedWorkspace.getId(), saved.getId());
        return saved;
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
}
