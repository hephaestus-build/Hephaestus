package de.tum.cit.aet.hephaestus.mentor.conversation.host;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.mentor.context.providers.conversation.DeliveredFeedbackContentSource;
import de.tum.cit.aet.hephaestus.mentor.conversation.Conversation;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLedgerFixtures;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationSearch;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnService;
import de.tum.cit.aet.hephaestus.mentor.conversation.sandbox.TurnAttempt;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationTurnStarts;
import de.tum.cit.aet.hephaestus.mentor.feedback.ShownConversationAnswers;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.SlackThreadTestSupport;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.domain.SlackPersonalContextGrant;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.preferences.SlackPersonalContextService;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.preferences.SlackUserPreferencesService;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.PracticeModelTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * A Slack turn cannot read the person's saved goal, app questions, answers, summaries or words shown through {@code show_feedback}, even
 * with a personal context grant (ADR 0123 decision 4 and ADR 0161 decision 4). This covers the full context,
 * archived and on-demand documents, and {@code search_conversation}.
 */
class SlackTurnReadsNoAppEntryIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final AtomicLong TEAMS = new AtomicLong(System.nanoTime() % 1_000_000);

    private static final String CANARY = "app-only-canary-7f3c";

    @Autowired
    private ApplicationContext beans;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PracticeModelTestFixtures practiceRows;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private MeterRegistry metrics;

    @Autowired
    private ConversationService conversations;

    @Autowired
    private ConversationTurnService turns;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private SlackPersonalContextService personalContext;

    @Autowired
    private SlackUserPreferencesService slackPreferences;

    private final Set<String> seededResources = new LinkedHashSet<>();

    @ParameterizedTest(name = "personal context granted: {0}")
    @ValueSource(booleans = {false, true})
    void shouldKeepEveryAppEntryOutOfASlackTurn(boolean granted) throws IOException {
        Developer developer = slackDeveloper(granted);
        Workspace workspace = developer.workspace();
        long account = developer.account();
        Conversation main = developer.main();

        var support = new SlackThreadTestSupport(
                        jdbc,
                        connections
                                .findByProviderAccount(workspace.getId(), IntegrationKind.SLACK, developer.team())
                                .orElseThrow()
                                .getId())
                .readableFeedbackSupport(practiceRows, workspace, developer.team(), account, "Clear tradeoff.");
        var piece = practiceRows.feedback(
                support, FeedbackDestination.CONVERSATION, FeedbackState.DELIVERED, "Explain the tradeoff.");
        String shown = "The app showed " + CANARY;
        new ShownConversationAnswers(jdbc, transactions, owners).show(piece, shown);
        String detail = DeliveredFeedbackContentSource.resourceOf(piece.getId());
        seededResources.add(detail);

        String goal = "Explain earlier " + CANARY;
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "INSERT INTO personal_goal(account_id, goal_id, words, revision, workspace_id, workspace_revision)"
                                + " VALUES (?, ?, ?, 1, ?, 1)",
                        account,
                        UUID.randomUUID(),
                        goal,
                        workspace.getId());

        // In the app: a compaction, a question and its answer, and a thread on the question.
        ConversationTurnService.Submission asked = ask(workspace, main, "In the app: " + CANARY + " question");
        ConversationTurn app = start(workspace, main);
        String question = ConversationLedgerFixtures.piId();
        end(
                app,
                ConversationLedgerFixtures.compaction(
                        ConversationLedgerFixtures.piId(), "Summary of " + CANARY, question),
                ConversationLedgerFixtures.user(question, "In the app: " + CANARY + " question"),
                ConversationLedgerFixtures.answer(
                        ConversationLedgerFixtures.piId(),
                        "Answer about " + CANARY + ". How would you write that to Noor now?"));
        Conversation thread =
                conversations.openThread(workspace.getId(), asked.question().getId());
        ask(workspace, thread, "Thread on " + CANARY);
        ConversationTurn inThread = start(workspace, thread);
        end(
                inThread,
                ConversationLedgerFixtures.user(ConversationLedgerFixtures.piId(), "Thread on " + CANARY),
                ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "Thread answer " + CANARY));

        // Then a direct message in Slack, which lands in the same main conversation.
        askInSlack(developer, main, "9.0", "What should I do next?");
        ConversationTurn slack = start(workspace, main);
        assertThat(slack.getSurface()).isEqualTo(ConversationTurn.Surface.SLACK);
        ConversationTurnContexts contexts = ConversationTurnFixtures.contexts(beans);
        String slackInput = modelInput(contexts, attempt(slack, account));

        assertThat(slackInput).doesNotContain(CANARY);
        assertThat(mapper.readTree(slackInput).path("context").path("situation").asString())
                .contains("This is the first message of the conversation here.")
                .doesNotContain("You asked for their next try.")
                .contains("The conversation has no threads here.");

        end(
                slack,
                ConversationLedgerFixtures.user(ConversationLedgerFixtures.piId(), "What should I do next?"),
                ConversationLedgerFixtures.answer(
                        ConversationLedgerFixtures.piId(), "How would you write that to Noor now?"));
        ask(workspace, main, "What feedback did you show me?");
        ConversationTurn followUp = start(workspace, main);
        assertThat(followUp.getSurface()).isEqualTo(ConversationTurn.Surface.APP);
        String appInput = modelInput(contexts, attempt(followUp, account));
        assertThat(appInput).contains(shown).contains(goal);
        var control = mapper.readTree(appInput);
        assertThat(control.path("context").path("situation").asString()).contains("You asked for their next try.");
        assertThat(control.path("files")
                        .path(DeliveredFeedbackContentSource.OUTPUT_KEY)
                        .asString())
                .contains(shown);
        assertThat(control.path("fetched").path(detail).asString()).contains(shown);
    }

    /**
     * A thread on a Slack message that the app also used: the app asked in the thread and in the main conversation
     * after it. The Slack reply in the thread sees none of it: not when the thread opened, and not the app's newer
     * messages in the main conversation.
     */
    @Test
    void shouldKeepAppActivityOutOfASlackThread() throws IOException {
        Developer developer = slackDeveloper(false);
        Workspace workspace = developer.workspace();
        Conversation main = developer.main();
        ConversationTurnService.Submission slackQuestion = askInSlack(developer, main, "1.0", "Slack question");
        end(
                start(workspace, main),
                ConversationLedgerFixtures.user(ConversationLedgerFixtures.piId(), "Slack question"),
                ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "Slack answer"));
        Conversation thread = conversations.openThread(
                workspace.getId(), slackQuestion.question().getId());
        ask(workspace, thread, "App thread " + CANARY);
        end(
                start(workspace, thread),
                ConversationLedgerFixtures.user(ConversationLedgerFixtures.piId(), "App thread " + CANARY),
                ConversationLedgerFixtures.answer(
                        ConversationLedgerFixtures.piId(),
                        "App thread answer " + CANARY + ". How would you write that to Noor now?"));
        ask(workspace, main, "App main " + CANARY);
        end(
                start(workspace, main),
                ConversationLedgerFixtures.user(ConversationLedgerFixtures.piId(), "App main " + CANARY),
                ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "App main answer " + CANARY));

        askInSlack(developer, thread, "2.0", "Slack reply");
        ConversationTurn slack = start(workspace, thread);
        assertThat(slack.getSurface()).isEqualTo(ConversationTurn.Surface.SLACK);
        String input = modelInput(ConversationTurnFixtures.contexts(beans), attempt(slack, developer.account()));

        assertThat(input).doesNotContain(CANARY);
        assertThat(mapper.readTree(input).path("context").path("situation").asString())
                .doesNotContain("The thread opened")
                .contains("This is a thread on the message from")
                .as("only the Slack answer is newer in the main conversation")
                .contains("The main conversation has 1 newer message,")
                .contains("before this message")
                .doesNotContain("You asked for their next try.");
    }

    /** The person often sends the same try again after a failed turn, so the request for it must outlast that turn. */
    @Test
    void shouldAwaitTheNextTryUntilAnAnswerFollowsIt() throws IOException {
        Developer developer = slackDeveloper(false);
        Workspace workspace = developer.workspace();
        Conversation main = developer.main();
        String request = "You asked for their next try.";
        var contexts = ConversationTurnFixtures.contexts(beans);
        ask(workspace, main, "I want to write this to Noor.");
        end(
                start(workspace, main),
                ConversationLedgerFixtures.user(ConversationLedgerFixtures.piId(), "I want to write this to Noor."),
                ConversationLedgerFixtures.answer(
                        ConversationLedgerFixtures.piId(),
                        "The reason is missing. How would you write that to Noor now?"));

        ask(workspace, main, "The deploy is red. Can you look?");
        ConversationTurn failing = start(workspace, main);
        assertThat(contexts.context(attempt(failing, developer.account()))
                        .context()
                        .situation())
                .contains(request);
        turns.end(
                workspace.getId(),
                failing.getId(),
                failing.getAttempt(),
                Objects.requireNonNull(failing.getRunId()),
                new ConversationTurnService.Ending(ConversationTurn.Status.FAILED, List.of(), "Try again."));

        ask(workspace, main, "The deploy is red. Can you look?");
        ConversationTurn stopped = start(workspace, main);
        turns.end(
                workspace.getId(),
                stopped.getId(),
                stopped.getAttempt(),
                Objects.requireNonNull(stopped.getRunId()),
                new ConversationTurnService.Ending(
                        ConversationTurn.Status.STOPPED,
                        List.of(
                                ConversationLedgerFixtures.user(
                                        ConversationLedgerFixtures.piId(), "The deploy is red. Can you look?"),
                                ConversationLedgerFixtures.toolCall(
                                        ConversationLedgerFixtures.piId(), "call-1", "read", mapper.createObjectNode()),
                                ConversationLedgerFixtures.toolResult(
                                        ConversationLedgerFixtures.piId(), "call-1", "read", "Nothing.", false)),
                        null));

        ask(workspace, main, "The deploy is red. Can you look?");
        ConversationTurn again = start(workspace, main);
        assertThat(contexts.context(attempt(again, developer.account()))
                        .context()
                        .situation())
                .contains(request);
        end(
                again,
                ConversationLedgerFixtures.user(ConversationLedgerFixtures.piId(), "The deploy is red. Can you look?"),
                ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "Now Noor knows what is red."));

        ask(workspace, main, "Thanks!");
        ConversationTurn last = start(workspace, main);
        assertThat(contexts.context(attempt(last, developer.account()))
                        .context()
                        .situation())
                .doesNotContain(request);
    }

    /** The words of a link are an answer too, and no entry of such a turn has a text. */
    @Test
    void shouldEndTheRequestForANextTryWhenTheAnswerIsOnlyALink() throws IOException {
        Developer developer = slackDeveloper(false);
        Workspace workspace = developer.workspace();
        Conversation main = developer.main();
        ask(workspace, main, "I want to write this to Noor.");
        end(
                start(workspace, main),
                ConversationLedgerFixtures.user(ConversationLedgerFixtures.piId(), "I want to write this to Noor."),
                ConversationLedgerFixtures.answer(
                        ConversationLedgerFixtures.piId(),
                        "The reason is missing. How would you write that to Noor now?"));
        ask(workspace, main, "What did my last review say about tests?");
        end(
                start(workspace, main),
                ConversationLedgerFixtures.user(
                        ConversationLedgerFixtures.piId(), "What did my last review say about tests?"),
                ConversationLedgerFixtures.toolCall(
                        ConversationLedgerFixtures.piId(),
                        "call-1",
                        "link_result",
                        mapper.createObjectNode()
                                .put("resultId", UUID.randomUUID().toString())
                                .put("text", "The retry has no test.")),
                ConversationLedgerFixtures.toolResult(
                        ConversationLedgerFixtures.piId(), "call-1", "link_result", "Shown.", false));

        ask(workspace, main, "Can you look at the next one?");

        assertThat(ConversationTurnFixtures.contexts(beans)
                        .context(attempt(start(workspace, main), developer.account()))
                        .context()
                        .situation())
                .doesNotContain("You asked for their next try.");
    }

    /** Only a turn whose own path starts with a summary misses the words of older messages. */
    @Test
    void shouldTellATurnToSearchOnlyWhenASummaryStandsForItsOlderMessages() throws IOException {
        Developer developer = slackDeveloper(false);
        Workspace workspace = developer.workspace();
        Conversation main = developer.main();
        String rule = "You see only a summary of their older messages";
        var contexts = ConversationTurnFixtures.contexts(beans);
        String kept = ConversationLedgerFixtures.piId();
        ask(workspace, main, "Do I retry the invoice call?");
        end(
                start(workspace, main),
                ConversationLedgerFixtures.user(kept, "Do I retry the invoice call?"),
                ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "No."));

        ask(workspace, main, "And the reads?");
        ConversationTurn compacting = start(workspace, main);
        assertThat(contexts.context(attempt(compacting, developer.account()))
                        .context()
                        .situation())
                .doesNotContain(rule);
        end(
                compacting,
                ConversationLedgerFixtures.compaction(
                        ConversationLedgerFixtures.piId(), "They asked about retries.", kept),
                ConversationLedgerFixtures.user(ConversationLedgerFixtures.piId(), "And the reads?"),
                ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "Yes."));

        askInSlack(developer, main, "9.0", "What should I do next?");
        ConversationTurn slack = start(workspace, main);
        assertThat(contexts.context(attempt(slack, developer.account()))
                        .context()
                        .situation())
                .doesNotContain(rule);
        end(
                slack,
                ConversationLedgerFixtures.user(ConversationLedgerFixtures.piId(), "What should I do next?"),
                ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "The reads."));

        ask(workspace, main, "What did I say about the invoice?");
        assertThat(contexts.context(attempt(start(workspace, main), developer.account()))
                        .context()
                        .situation())
                .contains(rule);
    }

    private String modelInput(ConversationTurnContexts contexts, TurnAttempt attempt) throws IOException {
        var context = contexts.context(attempt).context();
        var files = new LinkedHashMap<String, String>();
        // A turn can request a known detail path even when the list does not advertise it.
        var resources = new LinkedHashSet<>(seededResources);
        byte[] archive = Base64.getDecoder().decode(context.documents());
        try (var tar = new TarArchiveInputStream(new ByteArrayInputStream(archive))) {
            for (var entry = tar.getNextEntry(); entry != null; entry = tar.getNextEntry()) {
                if (!entry.isFile()) continue;
                String file = new String(tar.readAllBytes(), StandardCharsets.UTF_8);
                files.put(entry.getName(), file);
                if (entry.getName().endsWith(".json")) {
                    for (var resource : mapper.readTree(file).findValues("resource")) {
                        resources.add(resource.asString());
                    }
                }
            }
        }
        var fetched = new LinkedHashMap<String, String>();
        for (String path : resources) {
            contexts.document(attempt, path).ifPresent(item -> fetched.put(path, item.document()));
        }
        var hits = contexts.search(
                attempt,
                new ConversationSearch.SearchQuery(CANARY, ConversationSearch.SearchScope.ALL, null, null, 50));
        return mapper.writeValueAsString(Map.of("context", context, "files", files, "fetched", fetched, "hits", hits));
    }

    private record Developer(Workspace workspace, long account, String team, Conversation main) {}

    private Developer slackDeveloper(boolean granted) {
        User owner = persistUser("slack-canary-owner-" + System.nanoTime());
        Workspace workspace =
                createWorkspace("slack-canary-" + System.nanoTime(), "Canary", "canary-org", AccountType.ORG, owner);
        long account = Objects.requireNonNull(
                accountRepository.saveAndFlush(new Account("Slack developer")).getId());
        workspaceMembershipService.createMembership(workspace, account, Membership.WorkspaceRole.MEMBER);
        String team = "TCANARY" + TEAMS.incrementAndGet();
        connectSlack(workspace, account, team);
        if (granted) {
            personalContext.grant(
                    workspace.getId(),
                    account,
                    SlackPersonalContextGrant.TERMS_VERSION,
                    slackPreferences.listForAccount(account).workspaces().stream()
                            .filter(entry -> entry.slackTeamId().equals(team))
                            .findFirst()
                            .orElseThrow()
                            .bindingRevision());
        }
        return new Developer(workspace, account, team, conversations.findOrCreateMain(workspace.getId(), account));
    }

    private ConversationTurnService.Submission askInSlack(
            Developer developer, Conversation conversation, String ts, String text) {
        return turns.submit(
                developer.workspace().getId(),
                conversation.getId(),
                new ConversationTurnService.Question(
                        ConversationTurn.Surface.SLACK, text, "slack:" + developer.team() + ":D1:" + ts, ts, null));
    }

    private static TurnAttempt attempt(ConversationTurn turn, long account) {
        return new TurnAttempt(
                turn.getId(),
                turn.getWorkspaceId(),
                account,
                turn.getConversationId(),
                turn.getAttempt(),
                Objects.requireNonNull(turn.getRunId()));
    }

    private ConversationTurnService.Submission ask(Workspace workspace, Conversation conversation, String text) {
        return turns.submit(
                workspace.getId(),
                conversation.getId(),
                new ConversationTurnService.Question(
                        ConversationTurn.Surface.APP, text, UUID.randomUUID().toString(), null, null));
    }

    private ConversationTurn start(Workspace workspace, Conversation conversation) {
        return ConversationTurnStarts.start(
                        beans,
                        ConversationTurnStarts.admitting(beans, metrics),
                        workspace.getId(),
                        conversation.getId())
                .orElseThrow()
                .turn();
    }

    private void end(ConversationTurn turn, JsonNode... appended) {
        turns.end(
                turn.getWorkspaceId(),
                turn.getId(),
                turn.getAttempt(),
                Objects.requireNonNull(turn.getRunId()),
                new ConversationTurnService.Ending(ConversationTurn.Status.DONE, List.of(appended), null));
    }

    /** Connects Slack to the workspace and links the developer's Slack account, as a verified direct message needs. */
    private void connectSlack(Workspace workspace, long account, String team) {
        var slack = new Connection(
                workspace.getId(), IntegrationKind.SLACK, new SlackConfig(team, "UHEPHAESTUS", null, "Slack", null));
        ConnectionFixtures.reachState(slack, ConnectionState.ACTIVE);
        connections.saveAndFlush(slack);
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.SLACK, "https://slack.com")
                .orElseGet(() ->
                        providers.saveAndFlush(new IdentityProvider(IdentityProviderType.SLACK, "https://slack.com")));
        var identity = new Identity();
        identity.setAccount(accountRepository.findById(account).orElseThrow());
        identity.setProviderId(Objects.requireNonNull(provider.getId()));
        identity.setProviderTeamId(team);
        identity.setProviderUserKey("UDEVELOPER");
        identities.saveAndFlush(identity);
    }
}
