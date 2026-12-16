package de.tum.cit.aet.hephaestus.agent.conversation.host;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.agent.conversation.sandbox.TurnAttempt;
import de.tum.cit.aet.hephaestus.agent.conversation.turn.ConversationTurnStarts;
import de.tum.cit.aet.hephaestus.conversation.Conversation;
import de.tum.cit.aet.hephaestus.conversation.ConversationEntryService;
import de.tum.cit.aet.hephaestus.conversation.ConversationLedgerFixtures;
import de.tum.cit.aet.hephaestus.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.conversation.ConversationTurnService;
import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.core.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.core.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.integration.core.connection.Connection;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProvider;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.integration.slack.domain.SlackPersonalContextGrant;
import de.tum.cit.aet.hephaestus.integration.slack.preferences.SlackPersonalContextService;
import de.tum.cit.aet.hephaestus.workspace.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspace.AccountType;
import de.tum.cit.aet.hephaestus.workspace.Membership;
import de.tum.cit.aet.hephaestus.workspace.Workspace;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;

/**
 * ADR 0123 decision 4: a Slack turn reads only what Slack may show. What the developer said in the app, what Hephaestus
 * answered there, and a summary written over it never reach a Slack turn: not its path, prompt, situation or documents,
 * and not a {@code search_conversation} answer. The personal context grant of ADR 0161 does not change that.
 */
@TestPropertySource(
        properties = {
            "hephaestus.integration.slack.enabled=true",
            "hephaestus.integration.slack.signing-secret=test-signing-secret",
        })
class SlackTurnReadsNoAppEntryIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final AtomicLong TEAMS = new AtomicLong(System.nanoTime() % 1_000_000);

    /** A string that appears only in entries the app shows. */
    private static final String CANARY = "app-only-canary-7f3c";

    @Autowired
    private ApplicationContext beans;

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

    @ParameterizedTest(name = "personal context granted: {0}")
    @ValueSource(booleans = {false, true})
    void shouldKeepEveryAppEntryOutOfASlackTurn(boolean granted) {
        Developer developer = slackDeveloper(granted);
        Workspace workspace = developer.workspace();
        long account = developer.account();
        String team = developer.team();
        Conversation main = developer.main();

        // In the app: a question and its answer, with a compaction that summarizes them, and a thread on the question.
        ConversationTurnService.Submission asked = ask(workspace, main, "In the app: " + CANARY + " question");
        ConversationTurn app = start(workspace, main);
        String question = ConversationLedgerFixtures.piId();
        end(
                app,
                ConversationLedgerFixtures.user(question, "In the app: " + CANARY + " question"),
                ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "Answer about " + CANARY),
                ConversationLedgerFixtures.compaction(
                        ConversationLedgerFixtures.piId(), "Summary of " + CANARY, question));
        Conversation thread =
                conversations.openThread(workspace.getId(), asked.question().getId());
        ask(workspace, thread, "Thread on " + CANARY);
        ConversationTurn inThread = start(workspace, thread);
        end(
                inThread,
                ConversationLedgerFixtures.user(ConversationLedgerFixtures.piId(), "Thread on " + CANARY),
                ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "Thread answer " + CANARY));

        // Then a direct message in Slack, which lands in the same main conversation.
        turns.submit(
                workspace.getId(),
                main.getId(),
                new ConversationTurnService.Question(
                        ConversationTurn.Surface.SLACK,
                        "What should I do next?",
                        "slack:" + team + ":D1:9.0",
                        "9.0",
                        null));
        ConversationTurn slack = start(workspace, main);
        assertThat(slack.getSurface()).isEqualTo(ConversationTurn.Surface.SLACK);
        TurnAttempt attempt = attempt(slack, account);
        ConversationTurnContexts contexts = ConversationTurnFixtures.contexts(beans);

        ConversationTurnContexts.Context context = contexts.context(attempt).context();
        List<ConversationTurnContexts.SearchHit> hits = contexts.search(
                attempt,
                new ConversationEntryService.SearchQuery(
                        CANARY, ConversationEntryService.SearchScope.ALL, null, null, 50));

        assertThat(context.entries())
                .as("the path")
                .allSatisfy(entry -> assertThat(entry.toString()).doesNotContain(CANARY));
        assertThat(context.prompt()).as("the prompt").doesNotContain(CANARY);
        assertThat(context.situation())
                .as("the situation")
                .doesNotContain(CANARY)
                .contains("This is the first message of the conversation here.")
                .contains("The conversation has no threads here.");
        assertThat(new String(Base64.getDecoder().decode(context.documents()), StandardCharsets.UTF_8))
                .as("the documents")
                .doesNotContain(CANARY);
        assertThat(hits).as("search_conversation").isEmpty();
    }

    /**
     * A thread on a Slack message that the app also used: the app asked in the thread and in the main conversation
     * after it. The Slack reply in the thread sees none of it: not when the thread opened, and not the app's newer
     * messages in the main conversation.
     */
    @Test
    void shouldKeepAppActivityOutOfASlackThread() {
        Developer developer = slackDeveloper(false);
        Workspace workspace = developer.workspace();
        Conversation main = developer.main();
        ConversationTurnService.Submission slackQuestion = askInSlack(developer, main, "1.0", "Slack question");
        end(
                start(workspace, main),
                ConversationLedgerFixtures.user(ConversationLedgerFixtures.piId(), "Slack question"),
                ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "Slack answer"));
        Conversation thread =
                conversations.openThread(workspace.getId(), slackQuestion.question().getId());
        ask(workspace, thread, "App thread " + CANARY);
        end(
                start(workspace, thread),
                ConversationLedgerFixtures.user(ConversationLedgerFixtures.piId(), "App thread " + CANARY),
                ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "App thread answer " + CANARY));
        ask(workspace, main, "App main " + CANARY);
        end(
                start(workspace, main),
                ConversationLedgerFixtures.user(ConversationLedgerFixtures.piId(), "App main " + CANARY),
                ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "App main answer " + CANARY));

        askInSlack(developer, thread, "2.0", "Slack reply");
        ConversationTurn slack = start(workspace, thread);
        assertThat(slack.getSurface()).isEqualTo(ConversationTurn.Surface.SLACK);
        ConversationTurnContexts.Context context = ConversationTurnFixtures.contexts(beans)
                .context(attempt(slack, developer.account()))
                .context();

        assertThat(context.entries())
                .as("the path")
                .allSatisfy(entry -> assertThat(entry.toString()).doesNotContain(CANARY));
        assertThat(context.situation())
                .as("the situation")
                .doesNotContain(CANARY)
                .doesNotContain("The thread opened")
                .contains("This is a thread on the message from")
                .as("only the Slack answer is newer in the main conversation")
                .contains("The main conversation has 1 newer message,")
                .contains("before this message");
        assertThat(new String(Base64.getDecoder().decode(context.documents()), StandardCharsets.UTF_8))
                .as("the documents")
                .doesNotContain(CANARY);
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
            personalContext.grant(workspace.getId(), account, SlackPersonalContextGrant.TERMS_VERSION);
        }
        return new Developer(workspace, account, team, conversations.findOrCreateMain(workspace.getId(), account));
    }

    private ConversationTurnService.Submission askInSlack(
            Developer developer, Conversation conversation, String ts, String text) {
        return turns.submit(
                developer.workspace().getId(),
                conversation.getId(),
                new ConversationTurnService.Question(
                        ConversationTurn.Surface.SLACK,
                        text,
                        "slack:" + developer.team() + ":D1:" + ts,
                        ts,
                        null));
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
                new ConversationTurnService.Ending(ConversationTurn.Status.DONE, List.of(appended), null, null));
    }

    /** Connects Slack to the workspace and links the developer's Slack account, as a verified direct message needs. */
    private void connectSlack(Workspace workspace, long account, String team) {
        var slack = new Connection(
                workspace,
                IntegrationKind.SLACK,
                team,
                new ConnectionConfig.SlackConfig(team, "UHEPHAESTUS", null, "Slack", null, Set.of()));
        ConnectionFixtures.reachState(slack, IntegrationState.ACTIVE);
        connections.saveAndFlush(slack);
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.SLACK, "https://slack.com")
                .orElseGet(() ->
                        providers.saveAndFlush(new IdentityProvider(IdentityProviderType.SLACK, "https://slack.com")));
        var identity = new Identity();
        identity.setAccount(accountRepository.findById(account).orElseThrow());
        identity.setProviderId(Objects.requireNonNull(provider.getId()));
        identity.setTeamKey(team);
        identity.setProviderUserKey("UDEVELOPER");
        identities.saveAndFlush(identity);
    }
}
