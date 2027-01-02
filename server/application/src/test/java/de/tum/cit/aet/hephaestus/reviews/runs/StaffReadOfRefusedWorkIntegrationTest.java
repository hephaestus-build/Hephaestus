package de.tum.cit.aet.hephaestus.reviews.runs;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.ConnectedRepositoryFixtures.connectedRepository;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.ai.models.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelRepository;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelResolver;
import de.tum.cit.aet.hephaestus.ai.models.config.WorkspaceModelAssignmentRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemEventService;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.FoundBy;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventInput;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.Issue;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMessage;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThread;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackThreadRemoval;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewStarts;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.AdmittedReviewJobFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.ObjectMapper;

/**
 * What an admin reads of the same work for each AI choice of the person who wrote it: the facts, the trace with its
 * event, and the answer to a request for a review. A comparison is of the whole answer, the status and the body.
 * {@code DocumentItemSourceIntegrationTest} compares the answers of a document's source, because this application has
 * no Outline.
 */
class StaffReadOfRefusedWorkIntegrationTest extends BaseIntegrationTest {
    @BeforeEach
    void startReviews(@Autowired ReviewStarts reviewStarts) {
        when(reviewStarts.enabled()).thenReturn(true);
        channels = fixtureSql.asWorkspaceCaller(channels);
        threads = fixtureSql.asWorkspaceCaller(threads);
        messages = fixtureSql.asWorkspaceCaller(messages);
    }

    @Autowired
    ReviewIntegrationData data;

    @Autowired
    WebTestClient http;

    @Autowired
    @FixtureSql.Rows
    JdbcTemplate jdbc;

    @Autowired
    ConnectionRepository connections;

    @Autowired
    AccountRepository accounts;

    @Autowired
    IdentityRepository identities;

    @Autowired
    IdentityProviderRepository providers;

    @Autowired
    MembershipService memberships;

    @Autowired
    SlackThreadRepository threads;

    @Autowired
    SlackMessageRepository messages;

    @Autowired
    SlackMonitoredChannelRepository channels;

    @Autowired
    LlmConnectionRepository llmConnections;

    @Autowired
    LlmModelRepository llmModels;

    @Autowired
    LlmModelResolver llmModelResolver;

    @Autowired
    WorkspaceModelAssignmentRepository modelAssignments;

    @Autowired
    ObjectMapper mapper;

    @Autowired
    ProviderUserRepository users;

    @Autowired
    RepositoryRepository repositories;

    @Autowired
    PullRequestRepository pulls;

    @Autowired
    ConnectedRepositoryRepository monitors;

    @Autowired
    ItemEventService events;

    @Autowired
    ProductItemQuery productItems;

    private record Written(Scenario scenario, long itemId, long writer) {}

    private enum Given {
        NOTHING_CHOSEN,
        IN_HOUSE_ONLY,
        CLOUD,
        NO_AI,
        BLOCKED,
        NOT_LINKED,
        DISCONNECTED
    }

    @ParameterizedTest
    @CsvSource({"true", "false"})
    void shouldAnswerTheSameFactsOfAThreadWhateverTheWriterChose(boolean words) {
        var expected = facts(thread(Given.NOTHING_CHOSEN, words));

        assertThat(expected).startsWith("200 OK");
        for (var given : List.of(Given.IN_HOUSE_ONLY, Given.CLOUD, Given.NO_AI, Given.BLOCKED))
            assertThat(facts(thread(given, words))).as("%s", given).isEqualTo(expected);
    }

    @Test
    void shouldAnswerTheSameFactsOfAPullRequestWhateverTheAuthorChose() {
        var expected = facts(pullRequest(Given.NOTHING_CHOSEN));

        assertThat(expected).startsWith("200 OK");
        for (var given : List.of(Given.IN_HOUSE_ONLY, Given.CLOUD, Given.NO_AI, Given.BLOCKED))
            assertThat(facts(pullRequest(given))).as("%s", given).isEqualTo(expected);
    }

    /** Facts that nobody may read here stay unknown, also when the writer allows AI. */
    @ParameterizedTest
    @CsvSource({"CLOUD", "NO_AI"})
    void shouldFindNoFactsOfAThreadThatIsGoneOrNoLongerConnected(Given choice) {
        var removed = thread(choice, true);
        jdbc.update("UPDATE slack.message SET deleted_at=now() WHERE workspace_id=?", workspace(removed));
        assertThat(facts(removed)).as("removed").startsWith("404");

        var disconnected = thread(choice, true);
        arrange(Given.DISCONNECTED, disconnected);
        assertThat(facts(disconnected)).as("disconnected").startsWith("404");

        var paused = thread(choice, true);
        jdbc.update("UPDATE slack.channel SET consent_state='PAUSED' WHERE workspace_id=?", workspace(paused));
        assertThat(facts(paused)).as("a paused channel").startsWith("404");
    }

    /** An admin tells work whose writer refuses from work whose connection is gone (ADR 0202 rule 1). */
    @UnboundEntryPoint
    @Test
    void shouldGiveTheReasonWhyAnEventStartedNoReview() {
        assertThat(traceAfterAnEvent(Given.DISCONNECTED)).contains("\"reason\":\"ITEM_NOT_VISIBLE\"");
        assertThat(traceAfterAnEvent(Given.NO_AI)).contains("\"reason\":\"CONSENT_WITHHELD\"");
    }

    @Test
    void shouldRefuseARequestForRefusedWorkLikeOneForDisconnectedWork() {
        var expected = request(thread(Given.DISCONNECTED, true));

        assertThat(expected).startsWith("422");
        assertThat(request(thread(Given.NO_AI, true))).isEqualTo(expected);
    }

    /** Words that a restore left out come back with the next history read, whatever their writer chose. */
    @Test
    void shouldAnswerARequestForAThreadWithoutItsWordsAlikeWhateverTheWriterChose() {
        var expected = request(thread(Given.CLOUD, false));

        assertThat(expected).startsWith("503");
        assertThat(request(thread(Given.NO_AI, false))).isEqualTo(expected);
    }

    /** A pull request stays readable, so a refusing author reads as one whose account nobody linked. */
    @Test
    void shouldShowAPullRequestWhoseAuthorRefusesLikeOneWhoseAuthorIsNotLinked() {
        var refused = pullRequest(Given.NO_AI);
        var unlinked = pullRequest(Given.NOT_LINKED);

        assertThat(request(refused)).isEqualTo(request(unlinked));
        assertThat(trace(refused)).isEqualTo(trace(unlinked));
    }

    private String facts(Written written) {
        return answer(written, get(written, "/practices/items/" + written.itemId() + "/facts"));
    }

    private String traceAfterAnEvent(Given given) {
        var written = fixtureSql.first().bind().call(() -> {
            var work = thread(Given.NOTHING_CHOSEN, true);
            long workspace = workspace(work);
            String version = OrganizationJobs.workspace(workspace)
                    .call(() -> productItems
                            .pin(productItems.require(workspace, work.itemId()), null)
                            .version()
                            .value());
            arrange(given, work);
            events.record(new ItemEventInput(
                    workspace,
                    work.itemId(),
                    EventType.SETTLED,
                    version,
                    Instant.now().minus(Duration.ofHours(2)),
                    FoundBy.WEBHOOK,
                    null,
                    null));
            return work;
        });
        return trace(written);
    }

    private static long workspace(Written written) {
        return Objects.requireNonNull(written.scenario().workspace().getId());
    }

    private String request(Written written) {
        return answer(
                written,
                http.post()
                        .uri(root(written) + "/practices/review-requests")
                        .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(written.scenario())))
                        .contentType(MediaType.APPLICATION_JSON)
                        .bodyValue(Map.of("itemId", Long.toString(written.itemId())))
                        .exchange());
    }

    private String trace(Written written) {
        var response = get(written, "/evaluation/traces/items/" + written.itemId());
        response.expectStatus().isOk();
        return answer(written, response);
    }

    private WebTestClient.ResponseSpec get(Written written, String path) {
        return http.get()
                .uri(root(written) + path)
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(written.scenario())))
                .exchange();
    }

    private static String root(Written written) {
        return "/workspaces/" + written.scenario().workspace().getWorkspaceSlug();
    }

    /** The whole answer, without what is new for each row: its IDs, its version, its practice and its times. */
    private static String answer(Written written, WebTestClient.ResponseSpec response) {
        var result = response.expectBody(String.class).returnResult();
        return (result.getStatus() + " " + result.getResponseBody())
                .replace("\"" + written.itemId() + "\"", "\"ITEM\"")
                .replace(written.scenario().practice().key(), "PRACTICE")
                .replaceAll("\"parentId\":\"[0-9]+\"", "\"parentId\":\"PARENT\"")
                .replaceAll("[0-9a-f]{8}-[0-9a-f-]{27}", "UUID")
                .replaceAll("\"requestId\":\"[0-9a-f]+\"", "\"requestId\":\"ID\"")
                .replaceAll("\"itemVersion\":\"[0-9a-f]+\"", "\"itemVersion\":\"VERSION\"")
                .replaceAll("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9:.]+Z", "TIME");
    }

    /** Every row belongs to the workspace or the person of this case: other tests share the database. */
    private void arrange(Given given, Written written) {
        switch (given) {
            case NOTHING_CHOSEN -> {}
            case IN_HOUSE_ONLY, CLOUD, NO_AI ->
                jdbc.update(
                        "UPDATE account SET ai_choice=?,ai_choice_at=now() WHERE id=?", given.name(), written.writer());
            case BLOCKED -> jdbc.update("UPDATE account SET status='BLOCKED' WHERE id=?", written.writer());
            case NOT_LINKED -> jdbc.update("DELETE FROM identity WHERE account_id=?", written.writer());
            case DISCONNECTED ->
                jdbc.update("UPDATE connection SET state='DISCONNECTED' WHERE workspace_id=?", workspace(written));
        }
    }

    private Written pullRequest(Given given) {
        long number = ThreadLocalRandom.current().nextLong(1_000_000_000L, Long.MAX_VALUE / 2);
        var scenario = scenario(new ItemKind(ItemKind.GITHUB_PULL_REQUEST));
        long workspace = scenario.workspace().getId();
        var connection = new Connection(workspace, IntegrationKind.GITHUB, new GitHubAppConfig(number, null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connections.saveAndFlush(connection);
        long provider = provider(IdentityProviderType.GITHUB, "https://github.com");
        long writer = human(scenario, provider, "", Long.toString(number));
        var author = new ProviderUser();
        author.setServerId(provider);
        author.setNativeId(number);
        author.setLogin("writer-" + number);
        author.setType(ProviderUser.Type.USER);
        author.setHtmlUrl("");
        author.setAvatarUrl("");
        author = users.saveAndFlush(author);
        var repository = new Repository();
        repository.setServerId(provider);
        repository.setNativeId(number);
        repository.setName("work");
        repository.setNameWithOwner(scenario.workspace().getWorkspaceSlug() + "/work");
        repository.setVisibility(Repository.Visibility.PUBLIC);
        repository.setCreatedAt(Instant.now());
        repository.setUpdatedAt(Instant.now());
        repository = repositories.saveAndFlush(repository);
        var monitor = monitors.saveAndFlush(
                connectedRepository(scenario.workspace(), repository.getNameWithOwner(), repository.getNativeId()));
        var pull = new PullRequest();
        pull.setServerId(provider);
        pull.setNativeId(number);
        pull.setRepository(repository);
        pull.setAuthor(author);
        pull.setNumber(7);
        pull.setTitle("Work");
        pull.setState(Issue.State.OPEN);
        pull.setCreatedAt(Instant.now());
        pull.setUpdatedAt(Instant.now());
        pull.setBaseRefName("main");
        pull.setBaseRefOid("b".repeat(40));
        pull.setHeadRefName("topic");
        pull.setHeadRefOid("a".repeat(40));
        pull = pulls.saveAndFlush(pull);
        var parent = WorkFixtures.supply(
                workspace,
                monitor.getConnectionId(),
                new ItemKind(ItemKind.GITHUB_REPOSITORY),
                Long.toString(repository.getNativeId()),
                null);
        var item = WorkFixtures.supply(
                workspace,
                monitor.getConnectionId(),
                new ItemKind(ItemKind.GITHUB_PULL_REQUEST),
                Long.toString(Objects.requireNonNull(pull.getNativeId())),
                parent.itemId());
        var written = new Written(scenario, item.itemId(), writer);
        arrange(given, written);
        return written;
    }

    private Written thread(Given given, boolean words) {
        var scenario = scenario(ThreadEvents.THREAD);
        long workspace = scenario.workspace().getId();
        // The scenario connected Slack for its own thread, and a workspace has one Slack connection.
        var connection = connections.findByWorkspaceId(workspace).stream()
                .filter(stored -> stored.getKind().equals(IntegrationKind.SLACK))
                .findFirst()
                .orElseThrow();
        String team = Objects.requireNonNull(connection.getProviderAccountId());
        var channel = new SlackMonitoredChannel();
        channel.setWorkspaceId(workspace);
        channel.setServerId(WorkFixtures.slackServer(workspace));
        channel.setSlackTeamId(team);
        channel.setConnectionId(connection.getId());
        channel.setSlackChannelId("C1");
        channel.setConsentState(SlackMonitoredChannel.ConsentState.ACTIVE);
        channels.saveAndFlush(channel);
        long writer = human(scenario, provider(IdentityProviderType.SLACK, "https://slack.com"), team, "U1");
        var thread = new SlackThread();
        thread.setSlackTeamId(team);
        thread.setConnectionId(connection.getId());
        thread.setWorkspaceId(workspace);
        thread.setSlackChannelId("C1");
        thread.setSlackThreadTs("1700000000.000000");
        thread.setLastTs("1700000000.000000");
        thread.setMessageCount(1);
        thread.setParticipantAccountIds(new long[] {writer});
        var item = WorkFixtures.supply(
                workspace,
                connection.getId(),
                ThreadEvents.THREAD,
                SlackThreadRemoval.place(team, thread.getSlackChannelId(), thread.getSlackThreadTs()),
                null);
        thread.setItemId(item.itemId());
        threads.saveAndFlush(thread);
        var message = new SlackMessage();
        message.setWorkspaceId(workspace);
        message.setSlackTeamId(team);
        message.setConnectionId(connection.getId());
        message.setSlackChannelId("C1");
        message.setSlackTs("1700000000.000000");
        message.setSlackThreadTs("1700000000.000000");
        message.setAuthorSlackUserId("U1");
        message.setAuthorAccountId(writer);
        message.setText(words ? "First turn" : null);
        messages.saveAndFlush(message);
        var written = new Written(scenario, item.itemId(), writer);
        arrange(given, written);
        return written;
    }

    private Scenario scenario(ItemKind kind) {
        var scenario = data.scenario(kind);
        AdmittedReviewJobFixtures.snapshot(
                scenario.workspace(), llmConnections, llmModels, modelAssignments, llmModelResolver, mapper);
        return scenario;
    }

    private long provider(IdentityProviderType type, String url) {
        return Objects.requireNonNull(providers
                .findByTypeAndServerUrl(type, url)
                .orElseGet(() -> providers.saveAndFlush(new IdentityProvider(type, url)))
                .getId());
    }

    private long human(Scenario scenario, long provider, String team, String subject) {
        var account = accounts.saveAndFlush(new Account("Human " + subject));
        var identity = new Identity();
        identity.setAccount(account);
        identity.setServerId(provider);
        identity.setProviderUserKey(subject);
        identity.setProviderTeamId(team);
        identity.setLinkedVia(Identity.LinkedVia.ROSTER);
        identities.saveAndFlush(identity);
        long id = Objects.requireNonNull(account.getId());
        memberships.createMembership(scenario.workspace(), id, WorkspaceRole.MEMBER);
        return id;
    }
}
