package de.tum.cit.aet.hephaestus.work.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionSettings;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhookFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhooks;
import de.tum.cit.aet.hephaestus.connections.inbox.OwnInbox;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventDispatch;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventHandlerResolver;
import de.tum.cit.aet.hephaestus.connections.inbox.StoredEventHandling;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet.Hook;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubCalls;
import de.tum.cit.aet.hephaestus.connections.provider.github.client.GitHubCallsFixture;
import de.tum.cit.aet.hephaestus.connections.provider.github.webhook.GitHubWebhookProperties;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabInstance;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabWebhookRoute;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabWebhookSecretToken;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabWebhookSignatureVerifier;
import de.tum.cit.aet.hephaestus.connections.webhook.WebhookMetricNames;
import de.tum.cit.aet.hephaestus.testconfig.ApiWebTestClient;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.GraphQlResponseStubValidator.Vendor;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWritesFixture;
import de.tum.cit.aet.hephaestus.work.scm.domain.milestone.Milestone;
import de.tum.cit.aet.hephaestus.work.scm.domain.milestone.MilestoneRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmEventPayload;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlSyncCoordinator;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubSyncProperties;
import de.tum.cit.aet.hephaestus.work.scm.github.milestone.GitHubMilestoneProcessor;
import de.tum.cit.aet.hephaestus.work.scm.github.milestone.GitHubMilestoneSyncService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.milestone.GitLabMilestoneProcessor;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.milestone.GitLabMilestoneSyncService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabOrganizationLinkService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabRouteTestFixtures;
import de.tum.cit.aet.hephaestus.work.spi.SyncResult;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.WebClient;
import tools.jackson.databind.ObjectMapper;

/** The same milestone through each code host's inbox and listing, including what the core saw between deliveries. */
@ResourceLock(OwnInbox.GITHUB_WEBHOOKS)
@ResourceLock(OwnInbox.GITLAB_WEBHOOKS)
class ScmAdapterReplayIntegrationTest extends BaseIntegrationTest {
    private static final String OWNER = "kit-group";
    private static final String PROJECT = OWNER + "/sample";

    @Autowired
    private GitLabInstance gitLabInstance;

    @Autowired
    private GitLabSyncProperties gitLabProperties;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private MilestoneRepository milestones;

    @Autowired
    private SharedEventRecorder events;

    @Autowired
    private WebTestClient http;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ProviderEventHandlerResolver resolver;

    @Autowired
    private ProviderEventDispatch delivery;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private MeterRegistry meters;

    @ParameterizedTest
    @EnumSource(
            value = IntegrationKind.class,
            names = {"GITHUB", "GITLAB"})
    void shouldReplayMilestonesWhenHooksArriveLateOrGoMissing(IntegrationKind provider) throws Exception {
        try (var inbox = new OwnInbox(context)) {
            new Scenario(provider, inbox).run();
        }
    }

    private record Admission(int http, int queued) {}

    private record Item(int number, String title, String state) {
        static Item from(ScmEventPayload.MilestoneData data) {
            return new Item(data.number(), data.title(), data.state().name());
        }
    }

    private record Observation(Object result, List<?> events, List<Item> stored) {}

    private final class Scenario {
        private final IntegrationKind kind;
        private final OwnInbox inbox;
        private final AdapterReplay replay;
        private final Workspace workspace;
        private final Repository repository;

        Scenario(IntegrationKind providerKind, OwnInbox inbox) throws IOException {
            kind = providerKind;
            this.inbox = inbox;
            replay = new AdapterReplay(kind, "milestones");
            boolean github = kind == IntegrationKind.GITHUB;
            IdentityProvider provider = github
                    ? IdentityProviderFixtures.gitHub(providers)
                    : IdentityProviderFixtures.provider(
                            providers, IdentityProviderType.GITLAB, gitLabInstance.defaultServerUrl());
            workspace = github
                    ? WorkspaceTestFixtures.persistInstallationWorkspace(
                            workspaces, connections, WorkspaceTestFixtures.installationWorkspace(701, OWNER), 701)
                    : WorkspaceTestFixtures.persistGitLabWorkspace(
                            workspaces,
                            connections,
                            WorkspaceTestFixtures.gitLabPatWorkspace(OWNER),
                            gitLabInstance.defaultServerUrl());
            inbox.ownWorkspace(workspace.getId());
            var project = new Repository();
            project.setProviderId(Objects.requireNonNull(provider.getId()));
            project.setNativeId(702L);
            project.setName("sample");
            project.setNameWithOwner(PROJECT);
            project.setHtmlUrl(provider.getServerUrl() + "/" + PROJECT);
            project.setPushedAt(Instant.parse("2026-01-01T00:00:00Z"));
            project.setVisibility(Repository.Visibility.PRIVATE);
            repository = repositories.saveAndFlush(project);
            context.getBean(RepositoryToMonitorRepository.class)
                    .saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(workspace, PROJECT, project.getNativeId()));
        }

        void run() throws Exception {
            webhook("invalid", "created", false, 401, false);
            webhook("created", "created", true, 202, true);
            assertThat(stored()).containsExactly(new Item(1, "Initial", "OPEN"));
            webhook("duplicate", "created", true, 202, false);
            webhook("renamed", "renamed", true, 202, true);
            webhook("late", "late", true, 202, true);
            double before = unhandled();
            webhook("unknown", "unknown", true, 202, false);
            assertThat(unhandled()).isEqualTo(before + 1);
            assertThat(stored()).containsExactly(new Item(1, "Renamed", "OPEN"));

            boolean github = kind == IntegrationKind.GITHUB;
            var pages = github
                    ? new GraphQlReplay(replay, Vendor.GITHUB, "GetRepositoryMilestones", "repository")
                    : new GraphQlReplay(replay, Vendor.GITLAB, "GetProjectMilestones", "project");
            Supplier<Object> sync = github ? githubListing(pages) : gitlabListing(pages);

            // The client knows the wait, so the sync waits and asks once more.
            pages.serve("throttled", "throttled");
            Object throttled = sync.get();
            pages.verifyRequests("<start>", "<start>");
            assertThat(stored()).containsExactly(new Item(1, "Renamed", "OPEN"));
            assertThat(throttled)
                    .as("Expected failure #6397 on GitHub: HTTP 429 loses the throttle result")
                    .isEqualTo(github ? 0 : SyncResult.abortedRateLimit(0));
            observe("throttled", throttled);

            pages.serve("truncated");
            Object truncated = sync.get();
            pages.verifyRequests("<start>");
            assertThat(stored()).containsExactly(new Item(1, "Renamed", "OPEN"));
            observe("truncated", truncated);

            pages.serve("first", "last");
            Object recovered = sync.get();
            pages.verifyRequests("<start>", "page-two");
            assertThat(stored()).containsExactly(new Item(1, "Renamed", "OPEN"), new Item(2, "Missed", "CLOSED"));
            observe("recovered", recovered);
            replay.verify();
        }

        private double unhandled() {
            return meters
                    .find(WebhookMetricNames.UNHANDLED)
                    .tag("provider", kind.name().toLowerCase(Locale.ROOT))
                    .counters()
                    .stream()
                    .mapToDouble(counter -> counter.count())
                    .sum();
        }

        /** The hooks of the connection. The replay registers no hook, so the first delivery stores one. */
        private WebhookSet hooks(long connectionId) {
            var hooks = context.getBean(ConnectionWebhooks.class);
            if (hooks.find(workspace.getId(), connectionId).hooks().isEmpty()) {
                ConnectionWebhookFixtures.store(
                        context.getBean(TransactionTemplate.class),
                        connections,
                        hooks,
                        workspace.getId(),
                        connectionId,
                        ConnectionWebhookFixtures.groupHook(702L, null));
            }
            return hooks.find(workspace.getId(), connectionId);
        }

        private void webhook(String step, String name, boolean valid, int expectedStatus, boolean queued)
                throws Exception {
            var request = replay.webhook(name);
            byte[] body = request.body().toString().getBytes(StandardCharsets.UTF_8);
            var post = http.post();
            WebTestClient.RequestBodySpec signed;
            if (kind == IntegrationKind.GITHUB) {
                var mac = Mac.getInstance("HmacSHA256");
                var secret = Objects.requireNonNull(
                        context.getBean(GitHubWebhookProperties.class).webhookSecret());
                mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
                String signature = HexFormat.of().formatHex(mac.doFinal(valid ? body : new byte[0]));
                signed = post.uri(ApiWebTestClient.root(context, "/webhooks/github"))
                        .header("X-Hub-Signature-256", "sha256=" + signature);
            } else {
                long id = Objects.requireNonNull(connections
                        .findActive(workspace.getId(), kind)
                        .orElseThrow()
                        .getId());
                WebhookSet held = hooks(id);
                var route = context.getBean(GitLabWebhookSecretToken.class)
                        .issue(new GitLabWebhookRoute(
                                id,
                                workspace.getId(),
                                gitLabInstance.defaultServerUrl(),
                                42L,
                                Objects.requireNonNull(held.registration()),
                                held.single().map(Hook::id).orElseThrow(),
                                null));
                signed = post.uri(ApiWebTestClient.root(
                                context,
                                GitLabWebhookSignatureVerifier.PATH_PREFIX + id + "/" + route.keyId() + "/"
                                        + route.routeId()))
                        .header("X-Gitlab-Instance", gitLabInstance.defaultServerUrl())
                        .header("X-Gitlab-Token", valid ? route.token() : "invalid");
            }
            int status = signed.contentType(MediaType.APPLICATION_JSON)
                    .headers(headers -> request.headers().forEach(headers::set))
                    .bodyValue(body)
                    .exchange()
                    .returnResult(Void.class)
                    .getStatus()
                    .value();
            assertThat(status).as(step).isEqualTo(expectedStatus);
            var pending = jdbc.queryForList(
                    "SELECT id FROM provider_event WHERE workspace_id = ? AND state = 'QUEUED'",
                    Long.class,
                    workspace.getId());
            assertThat(pending).as(step).hasSize(queued ? 1 : 0);
            if (queued) {
                var claimed = StoredEventHandling.claim(inbox.store(), resolver, Duration.ofMinutes(1))
                        .orElseThrow();
                assertThat(claimed.id()).isEqualTo(pending.getFirst());
                var event = claimed.event();
                assertThat(event.payload()).containsExactly(body);
                var handler = resolver.dispatch(event.subject()).orElseThrow();
                // The route fixture supplies GitLab's project confirmation without a live provider call.
                StoredEventHandling.dispatch(delivery, claimed, handler, (attempt, handle) -> {
                    if (kind == IntegrationKind.GITLAB) {
                        new GitLabRouteTestFixtures.Deliveries(
                                        connections,
                                        context.getBean(ConnectionSettings.class),
                                        context.getBean(GitLabProjectAdmission.class),
                                        mapper,
                                        transactions,
                                        gitLabInstance.defaultServerUrl())
                                .handle(workspace, repository, request.body(), handle);
                    } else {
                        handle.run();
                    }
                });
                assertThat(inbox.store().complete(claimed.id(), claimed.leaseEpoch()))
                        .isTrue();
            }
            observe(step, new Admission(status, pending.size()));
        }

        private Supplier<Object> githubListing(GraphQlReplay pages) {
            long scope = workspace.getId();
            var clients = mock(GitHubGraphQlClientProvider.class);
            when(clients.forScope(eq(scope), any()))
                    .thenReturn(pages.client(GitHubCallsFixture.ofToken(context.getBean(GitHubCalls.class), "test")
                            .graphQl(Duration.ofSeconds(30))));
            when(clients.getRateLimitRemaining(scope)).thenReturn(5000);
            var service = new GitHubMilestoneSyncService(
                    milestones,
                    repositories,
                    clients,
                    context.getBean(GitHubMilestoneProcessor.class),
                    context.getBean(GitHubSyncProperties.class),
                    context.getBean(GitHubExceptionClassifier.class),
                    context.getBean(GitHubGraphQlSyncCoordinator.class),
                    SourceWritesFixture.over(transactions));
            return () -> service.syncMilestonesForRepository(scope, repository.getId());
        }

        private Supplier<Object> gitlabListing(GraphQlReplay pages) {
            long scope = workspace.getId();
            var gitlab = GitLabCallsFixture.over(
                    GitLabCallsFixture.connected(scope, "https://adapter.example.test", "synthetic-token"),
                    () -> context.getBean(WebClient.Builder.class).exchangeFunction(pages.replies()));
            var clients = new GitLabGraphQlClientProvider(gitlab) {
                @Override
                public HttpGraphQlClient forScope(Long workspaceId, Duration longest) {
                    return pages.recorded(super.forScope(workspaceId, longest));
                }
            };
            var service = new GitLabMilestoneSyncService(
                    clients,
                    context.getBean(GitLabGraphQlResponseHandler.class),
                    context.getBean(GitLabMilestoneProcessor.class),
                    milestones,
                    gitLabProperties,
                    context.getBean(GitLabProjectAdmission.class),
                    context.getBean(GitLabOrganizationLinkService.class));
            return () -> service.syncMilestonesForRepository(scope, repository);
        }

        private List<Item> stored() {
            return milestones.findAllByRepository_Id(repository.getId()).stream()
                    .sorted(Comparator.comparingInt(Milestone::getNumber))
                    .map(row -> new Item(
                            row.getNumber(), row.getTitle(), row.getState().name()))
                    .toList();
        }

        private void observe(String step, Object result) {
            var changes = events.inRepository(ScmDomainEvent.MilestoneEvent.class, repository.getId()).stream()
                    .map(event -> switch (event) {
                        case ScmDomainEvent.MilestoneCreated created ->
                            Map.of("created", Item.from(created.milestone()));
                        case ScmDomainEvent.MilestoneUpdated updated ->
                            Map.of("updated", Item.from(updated.milestone()));
                        case ScmDomainEvent.MilestoneDeleted deleted -> Map.of("deleted", deleted.title());
                    })
                    .toList();
            replay.observe(step, new Observation(result, changes, stored()));
            events.clear();
        }
    }
}
