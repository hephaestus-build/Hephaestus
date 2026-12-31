package de.tum.cit.aet.hephaestus.work.conformance;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhookFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhooks;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventDispatch;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventHandlerResolver;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventProof;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventStore;
import de.tum.cit.aet.hephaestus.connections.inbox.StoredEventHandling;
import de.tum.cit.aet.hephaestus.connections.integrations.WebhookSet;
import de.tum.cit.aet.hephaestus.connections.integrations.WebhookSet.Hook;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubCalls;
import de.tum.cit.aet.hephaestus.connections.integrations.github.client.GitHubCallsFixture;
import de.tum.cit.aet.hephaestus.connections.integrations.github.webhook.GitHubWebhookProperties;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.connection.GitLabServers;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.webhook.GitLabProofFixture;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.webhook.GitLabWebhookSecretToken;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.webhook.GitLabWebhookSignatureVerifier;
import de.tum.cit.aet.hephaestus.connections.webhook.WebhookMetricNames;
import de.tum.cit.aet.hephaestus.testconfig.ApiWebTestClient;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.listing.GitHubRepositoryPagesFixture;
import de.tum.cit.aet.hephaestus.work.integrations.github.milestone.GitHubMilestoneProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.github.milestone.GitHubMilestoneSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabListReader;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.milestone.GitLabMilestoneProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.milestone.GitLabMilestoneSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabOrganizationLinkService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.scm.GraphQlResponseStubValidator.Vendor;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWritesFixture;
import de.tum.cit.aet.hephaestus.work.scm.domain.milestone.Milestone;
import de.tum.cit.aet.hephaestus.work.scm.domain.milestone.MilestoneRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmEventPayload;
import de.tum.cit.aet.hephaestus.work.spi.SyncResult;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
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
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.WebClient;

/** The same milestone through each code host's inbox and listing, including what the core saw between deliveries. */
class ScmAdapterReplayIntegrationTest extends BaseIntegrationTest {
    private static final String OWNER = "kit-group";
    private static final String PROJECT = OWNER + "/sample";

    @Autowired
    private GitLabServers gitLabServers;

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
    private TransactionTemplate transactions;

    @Autowired
    private ProviderEventStore inbox;

    @Autowired
    private ProviderEventHandlerResolver resolver;

    @Autowired
    private ProviderEventDispatch delivery;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private MeterRegistry meters;

    @ParameterizedTest
    @ValueSource(strings = {"GITHUB", "GITLAB"})
    void shouldReplayMilestonesWhenHooksArriveLateOrGoMissing(IntegrationKind provider) throws Exception {
        new Scenario(provider).run();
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
        private final AdapterReplay replay;
        private final Workspace workspace;
        // GitLab reads its project as a stored row. GitHub has its own tables.
        private final @Nullable Repository project;
        private final long repositoryId;

        Scenario(IntegrationKind providerKind) throws IOException {
            kind = providerKind;
            replay = new AdapterReplay(kind, "milestones");
            databaseTestUtils.cleanDatabase();
            boolean github = IntegrationKind.GITHUB.equals(kind);
            IdentityProvider provider = github
                    ? IdentityProviderFixtures.gitHub(providers)
                    : providers.saveAndFlush(
                            new IdentityProvider(IdentityProviderType.GITLAB, gitLabServers.require(null)));
            workspace = github
                    ? WorkspaceTestFixtures.persistInstallationWorkspace(
                            workspaces, connections, WorkspaceTestFixtures.installationWorkspace(701, OWNER), 701)
                    : WorkspaceTestFixtures.persistGitLabWorkspace(
                            workspaces,
                            connections,
                            WorkspaceTestFixtures.gitLabPatWorkspace(OWNER),
                            gitLabServers.require(null));
            if (github) {
                var row = new de.tum.cit.aet.hephaestus.work.integrations.github.repository.Repository();
                row.setProviderId(Objects.requireNonNull(provider.getId()));
                row.setNativeId(702L);
                row.setName("sample");
                row.setNameWithOwner(PROJECT);
                row.setHtmlUrl(provider.getServerUrl() + "/" + PROJECT);
                row.setVisibility(
                        de.tum.cit.aet.hephaestus.work.integrations.github.repository.Repository.Visibility.PRIVATE);
                project = null;
                repositoryId = context.getBean(
                                de.tum.cit.aet.hephaestus.work.integrations.github.repository.RepositoryRepository
                                        .class)
                        .saveAndFlush(row)
                        .getId();
            } else {
                var row = new Repository();
                row.setProviderId(Objects.requireNonNull(provider.getId()));
                row.setNativeId(702L);
                row.setName("sample");
                row.setNameWithOwner(PROJECT);
                row.setHtmlUrl(provider.getServerUrl() + "/" + PROJECT);
                row.setPushedAt(Instant.parse("2026-01-01T00:00:00Z"));
                row.setVisibility(Repository.Visibility.PRIVATE);
                project = repositories.saveAndFlush(row);
                repositoryId = project.getId();
            }
            context.getBean(RepositoryToMonitorRepository.class)
                    .saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(workspace, PROJECT, 702L));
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

            boolean github = IntegrationKind.GITHUB.equals(kind);
            var pages = github
                    ? new GraphQlReplay(replay, Vendor.GITHUB, "GetRepositoryMilestones", "repository")
                    : new GraphQlReplay(replay, Vendor.GITLAB, "GetProjectMilestones", "project");
            Supplier<Object> sync = github ? githubListing(pages) : gitlabListing(pages);

            // The client knows the wait, so the sync waits and asks once more.
            pages.serve("throttled", "throttled");
            Object throttled = sync.get();
            pages.verifyRequests("<start>", "<start>");
            assertThat(stored()).containsExactly(new Item(1, "Renamed", "OPEN"));
            assertThat(throttled).isEqualTo(SyncResult.abortedRateLimit(0));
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
            if (IntegrationKind.GITHUB.equals(kind)) {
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
                        .issue(GitLabProofFixture.route(
                                id,
                                workspace.getId(),
                                gitLabServers.require(null),
                                42L,
                                Objects.requireNonNull(held.registration()),
                                held.single().map(Hook::id).orElseThrow()));
                signed = post.uri(ApiWebTestClient.root(
                                context,
                                GitLabWebhookSignatureVerifier.PATH_PREFIX + id + "/" + route.keyId() + "/"
                                        + route.routeId()))
                        .header("X-Gitlab-Instance", gitLabServers.require(null))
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
                var claimed = StoredEventHandling.claim(inbox, resolver, Duration.ofMinutes(1))
                        .orElseThrow();
                assertThat(claimed.id()).isEqualTo(pending.getFirst());
                var event = claimed.event();
                assertThat(event.payload()).containsExactly(body);
                var handler = resolver.dispatch(event.subject()).orElseThrow();
                var proof = context.getBeansOfType(ProviderEventProof.class).values().stream()
                        .filter(candidate -> candidate.owns(event.subject()))
                        .findFirst()
                        .orElse(null);
                var reference = proof == null ? null : proof.prove(claimed.workspaceId(), event);
                StoredEventHandling.dispatch(delivery, claimed, handler, reference);
                assertThat(inbox.complete(claimed.id(), claimed.leaseEpoch())).isTrue();
            }
            observe(step, new Admission(status, pending.size()));
        }

        private Supplier<Object> githubListing(GraphQlReplay pages) {
            long scope = workspace.getId();
            var client = pages.client(GitHubCallsFixture.ofToken(context.getBean(GitHubCalls.class), "test")
                    .graphQl(Duration.ofSeconds(30)));
            var service = new GitHubMilestoneSyncService(
                    context.getBean(
                            de.tum.cit.aet.hephaestus.work.integrations.github.repository.RepositoryRepository.class),
                    GitHubRepositoryPagesFixture.over(context, client),
                    context.getBean(GitHubMilestoneProcessor.class),
                    SourceWritesFixture.over(transactions),
                    context.getBean(
                            de.tum.cit.aet.hephaestus.work.integrations.github.milestone.MilestoneRepository.class));
            return () -> service.syncMilestonesForRepository(scope, repositoryId);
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
                    new GitLabListReader(
                            clients, context.getBean(GitLabGraphQlResponseHandler.class), gitLabProperties),
                    context.getBean(GitLabMilestoneProcessor.class),
                    milestones,
                    context.getBean(GitLabProjectAdmission.class),
                    context.getBean(GitLabOrganizationLinkService.class));
            return () -> service.syncMilestonesForRepository(scope, Objects.requireNonNull(project));
        }

        private List<Item> stored() {
            if (project == null) {
                return context
                        .getBean(de.tum.cit.aet.hephaestus.work.integrations.github.milestone.MilestoneRepository.class)
                        .findAllByRepository_Id(repositoryId)
                        .stream()
                        .map(row -> new Item(
                                row.getNumber(), row.getTitle(), row.getState().name()))
                        .sorted(Comparator.comparingInt(Item::number))
                        .toList();
            }
            return milestones.findAllByRepository_Id(repositoryId).stream()
                    .sorted(Comparator.comparingInt(Milestone::getNumber))
                    .map(row -> new Item(
                            row.getNumber(), row.getTitle(), row.getState().name()))
                    .toList();
        }

        private void observe(String step, Object result) {
            var changes = events.inRepository(ScmDomainEvent.MilestoneEvent.class, repositoryId).stream()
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
