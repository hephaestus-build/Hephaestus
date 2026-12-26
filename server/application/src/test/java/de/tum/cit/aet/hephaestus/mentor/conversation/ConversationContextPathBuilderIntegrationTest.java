package de.tum.cit.aet.hephaestus.mentor.conversation;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

class ConversationContextPathBuilderIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private ConversationTurnClaims claims;

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

    @Autowired
    private ConversationService conversations;

    @Autowired
    private ConversationEntryService entries;

    @Autowired
    private ConversationSearch searches;

    @Autowired
    private ConversationEntryRepository entryRepository;

    @Autowired
    private ConversationRedaction redaction;

    @Autowired
    private ConversationTurnService turns;

    @Autowired
    private ConversationContextPathBuilder paths;

    @Autowired
    private ConversationSituation situations;

    @Autowired
    private ConnectionRepository connections;

    private Workspace workspace;
    private Conversation main;

    @BeforeEach
    void setUpLedger() {
        User developer = persistUser("ask-path-developer");
        workspace = createWorkspace("ask-path", "Hephaestus", "ask-org", AccountType.ORG, developer);
        main = conversations.findOrCreateMain(workspace.getId(), accountId(developer));
    }

    /** Runs one turn to its end: the host's user entry, then {@code answers}, ended as {@code outcome}. */
    private ConversationTurn run(
            ConversationTurnService.Submission submission, ConversationTurn.Status outcome, String... answers) {
        return end(claim(submission), outcome, answers);
    }

    private ConversationTurn claim(ConversationTurnService.Submission submission) {
        ConversationTurn turn = claims.claimNext().orElseThrow();
        assertThat(turn.getId()).isEqualTo(submission.turn().getId());
        return turn;
    }

    private ConversationTurn end(ConversationTurn turn, ConversationTurn.Status outcome, String... answers) {
        List<JsonNode> appended = new ArrayList<>();
        appended.add(ConversationLedgerFixtures.user(
                ConversationLedgerFixtures.piId(),
                paths.forTurn(workspace.getId(), turn.getId(), BERLIN).prompt()));
        for (String answer : answers) {
            appended.add(ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), answer));
        }
        turns.end(
                turn.getWorkspaceId(),
                turn.getId(),
                turn.getAttempt(),
                Objects.requireNonNull(turn.getRunId()),
                new ConversationTurnService.Ending(outcome, appended, null, null));
        return turn;
    }

    private ConversationTurnService.Submission ask(Conversation conversation, String text) {
        return turns.submit(
                workspace.getId(),
                conversation.getId(),
                new ConversationTurnService.Question(
                        ConversationTurn.Surface.APP, text, UUID.randomUUID().toString(), null, null));
    }

    private int slackMessages;

    private ConversationTurnService.Submission askInSlack(String text) {
        String ts = ++slackMessages + ".0";
        return turns.submit(
                workspace.getId(),
                main.getId(),
                new ConversationTurnService.Question(
                        ConversationTurn.Surface.SLACK, text, "slack:T:D:" + ts, ts, null));
    }

    /** The path a host is seeded with for the next question of the main conversation. */
    private List<ObjectNode> mainPath() {
        return paths.forTurn(workspace.getId(), nextTurn().getId(), BERLIN).entries();
    }

    private ConversationTurn nextTurn() {
        return claim(ask(main, "Next question"));
    }

    private static List<String> texts(List<ObjectNode> path) {
        return path.stream()
                .map(ConversationContextPathBuilderIntegrationTest::text)
                .toList();
    }

    private static String text(JsonNode entry) {
        if (entry.path("type").asString("").equals("compaction")) {
            return "summary:" + entry.path("summary").asString();
        }
        JsonNode content = entry.path("message").path("content");
        if (content.isString()) {
            return content.asString();
        }
        StringBuilder text = new StringBuilder();
        for (JsonNode block : content) {
            text.append(block.path("text").asString(""));
        }
        return text.toString();
    }

    @Test
    void shouldPlaceAFollowUpAfterTheAnswerItWaitedForWhenItWasAskedDuringTheTurn() {
        ConversationTurnService.Submission first = ask(main, "First");
        ConversationTurnService.Submission followUp = ask(main, "Follow-up");
        run(first, ConversationTurn.Status.DONE, "First answer");
        run(followUp, ConversationTurn.Status.DONE, "Second answer");

        List<String> path = texts(mainPath());

        assertThat(path).hasSize(4);
        assertThat(path.get(0)).endsWith(" First");
        assertThat(path.get(1)).isEqualTo("First answer");
        assertThat(path.get(2)).endsWith(" Follow-up");
        assertThat(path.get(3)).isEqualTo("Second answer");
    }

    @Test
    void shouldLinkEveryEntryToTheOneBeforeItAndRenderTheSameBytesWhenBuiltTwice() {
        run(ask(main, "Question"), ConversationTurn.Status.DONE, "Answer");

        ConversationTurn next = nextTurn();
        List<ObjectNode> path =
                paths.forTurn(workspace.getId(), next.getId(), BERLIN).entries();

        assertThat(path.getFirst().path("parentId").isNull()).isTrue();
        assertThat(path.get(1).path("parentId").asString())
                .isEqualTo(path.getFirst().path("id").asString());
        assertThat(paths.forTurn(workspace.getId(), next.getId(), BERLIN)
                        .entries()
                        .toString())
                .isEqualTo(path.toString());
    }

    @Test
    void shouldPrefixAQuestionWithItsTimeZoneAndSurfaceWhenTheHostSeedsIt() {
        ConversationTurnService.Submission submission = turns.submit(
                workspace.getId(),
                main.getId(),
                new ConversationTurnService.Question(
                        ConversationTurn.Surface.SLACK, "From Slack", "slack:T:D:9.0", "9.0", null));
        ConversationTurn turn = claims.claimNext().orElseThrow();

        ConversationContextPathBuilder.TurnContext context = paths.forTurn(workspace.getId(), turn.getId(), BERLIN);

        assertThat(context.sessionId()).isEqualTo(main.getId());
        assertThat(context.entries()).isEmpty();
        assertThat(context.questionEntryId()).isEqualTo(submission.question().getId());
        assertThat(context.prompt())
                .matches("\\[\\w{3} \\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2} Europe/Berlin · Slack] From Slack");
    }

    @Test
    void shouldStartAtTheFirstKeptEntryWhenASummaryReplacedEarlierEntries() {
        run(ask(main, "Old question"), ConversationTurn.Status.DONE, "Old answer");
        ConversationTurnService.Submission kept = ask(main, "Kept question");
        ConversationTurn turn = run(kept, ConversationTurn.Status.DONE, "Kept answer");
        ConversationEntry keptQuestion =
                entries.require(workspace.getId(), kept.question().getId());
        entries.append(
                workspace.getId(),
                main.getId(),
                summary("Old talk", ConversationLedgerFixtures.piIdOf(keptQuestion), turn.getId()));

        List<String> path = texts(mainPath());

        assertThat(path).hasSize(3);
        assertThat(path.get(0)).endsWith(" Kept question");
        assertThat(path.get(1)).isEqualTo("Kept answer");
        assertThat(path.get(2)).isEqualTo("summary:Old talk");
    }

    @Test
    void shouldStartAnAppTurnFromTheAppSummaryAndNotFromASlackOne() {
        run(ask(main, "App question"), ConversationTurn.Status.DONE, "App answer");
        ConversationTurnService.Submission inSlack = askInSlack("Slack question");
        ConversationTurn slackTurn = run(inSlack, ConversationTurn.Status.DONE, "Slack answer");
        entries.append(
                workspace.getId(),
                main.getId(),
                summary(
                        "Slack talk",
                        ConversationLedgerFixtures.piIdOf(entries.require(
                                workspace.getId(), inSlack.question().getId())),
                        slackTurn.getId(),
                        ConversationEntry.Surface.SLACK));

        List<String> path = texts(mainPath());

        assertThat(path).hasSize(4).noneMatch(text -> text.startsWith("summary:"));
        assertThat(path.get(0)).endsWith(" App question");
        assertThat(path.get(1)).isEqualTo("App answer");
    }

    @Test
    void shouldWithholdSlackAndEarlierAnswersFromTheModelWhileTheDataOfARemovedAppWaits() {
        run(ask(main, "Early app question"), ConversationTurn.Status.DONE, "Early app answer");
        run(askInSlack("Slack question"), ConversationTurn.Status.DONE, "Slack answer");
        var running = claim(ask(main, "Running app question"));
        var slack = new Connection(workspace.getId(), IntegrationKind.SLACK, new SlackConfig("T", null, null));
        ConnectionFixtures.removeAndKeepData(slack, Instant.now().plus(Duration.ofDays(7)));
        slack = connections.saveAndFlush(slack);
        end(running, ConversationTurn.Status.DONE, "Running app answer");
        run(ask(main, "Later app question"), ConversationTurn.Status.DONE, "Later app answer");

        var turn = nextTurn();
        var path = texts(paths.forTurn(workspace.getId(), turn.getId(), BERLIN).entries());

        assertThat(path).hasSize(4);
        assertThat(path.get(0)).endsWith(" Early app question");
        assertThat(path.get(1)).endsWith(" Running app question");
        assertThat(path.get(2)).endsWith(" Later app question");
        assertThat(path.get(3)).isEqualTo("Later app answer");
        assertThat(found(turn, "slack")).isEmpty();
        assertThat(found(turn, "early")).containsExactly("Early app question");
        assertThat(found(turn, "running"))
                .containsExactly("Running app question", "Later app question", "Later app answer");

        ConnectionFixtures.reachState(slack, ConnectionState.ACTIVE);
        connections.saveAndFlush(slack);

        assertThat(texts(paths.forTurn(workspace.getId(), turn.getId(), BERLIN).entries()))
                .hasSize(8)
                .contains("Early app answer", "Slack answer", "Running app answer");
        assertThat(found(turn, "slack"))
                .contains("Early app answer", "Slack question", "Slack answer", "Running app answer");
    }

    @Test
    void shouldQuoteNoEarlierAnswerAndCountNoSlackMessageWhileTheDataOfARemovedAppWaits() {
        var early = run(ask(main, "Early app question"), ConversationTurn.Status.DONE, "Early app answer");
        UUID answer = entryRepository
                .findByWorkspaceIdAndTurnIdAndKindOrderBySeqAsc(
                        workspace.getId(), early.getId(), ConversationEntry.Kind.ANSWER)
                .getLast()
                .getId();
        var thread = conversations.openThread(workspace.getId(), answer);
        run(askInSlack("Slack question"), ConversationTurn.Status.DONE, "Slack answer");
        var inThread = claim(ask(thread, "Why?"));
        assertThat(situation(inThread)).contains("Early app answer", "The main conversation has 2 newer messages");

        var slack = new Connection(workspace.getId(), IntegrationKind.SLACK, new SlackConfig("T", null, null));
        ConnectionFixtures.removeAndKeepData(slack, Instant.now().plus(Duration.ofDays(7)));
        connections.saveAndFlush(slack);

        assertThat(situation(inThread))
                .contains("(its words are not available)", "The main conversation has no newer message.")
                .doesNotContain("Early app answer");
        end(inThread, ConversationTurn.Status.DONE, "Thread answer");
        assertThat(situation(nextTurn()))
                .contains("- On a message whose words are not available: ")
                .doesNotContain("Early app answer");
    }

    private String situation(ConversationTurn turn) {
        return situations.render(workspace.getId(), turn.getId(), BERLIN);
    }

    private List<String> found(ConversationTurn turn, String words) {
        return searches
                .searchForTurn(
                        workspace.getId(),
                        turn.getId(),
                        new ConversationSearch.SearchQuery(words, ConversationSearch.SearchScope.MAIN, null, null, 10))
                .stream()
                .map(ConversationSearch.SearchHit::excerpt)
                .toList();
    }

    @Test
    void shouldStartASlackTurnFromTheSlackSummaryAndLeaveEveryAppEntryOut() {
        ConversationTurnService.Submission old = askInSlack("Old Slack question");
        run(old, ConversationTurn.Status.DONE, "Old Slack answer");
        run(ask(main, "App question"), ConversationTurn.Status.DONE, "App answer");
        ConversationTurnService.Submission kept = askInSlack("Kept Slack question");
        ConversationTurn keptTurn = run(kept, ConversationTurn.Status.DONE, "Kept Slack answer");
        entries.append(
                workspace.getId(),
                main.getId(),
                summary(
                        "Slack talk",
                        ConversationLedgerFixtures.piIdOf(entries.require(
                                workspace.getId(), kept.question().getId())),
                        keptTurn.getId(),
                        ConversationEntry.Surface.SLACK));
        ConversationTurn appTurn = run(ask(main, "Later app question"), ConversationTurn.Status.DONE, "Later answer");
        entries.append(
                workspace.getId(),
                main.getId(),
                summary(
                        "App talk",
                        ConversationLedgerFixtures.piIdOf(entries.require(
                                workspace.getId(), old.question().getId())),
                        appTurn.getId(),
                        ConversationEntry.Surface.APP));
        askInSlack("Next Slack question");
        ConversationTurn next = claims.claimNext().orElseThrow();

        ConversationContextPathBuilder.TurnContext context = paths.forTurn(workspace.getId(), next.getId(), BERLIN);

        assertThat(texts(context.entries()))
                .hasSize(3)
                .noneMatch(text -> text.contains("app") || text.contains("App") || text.contains("Old"));
        assertThat(texts(context.entries()).get(0)).endsWith(" Kept Slack question");
        assertThat(texts(context.entries()).get(2)).isEqualTo("summary:Slack talk");
    }

    @Test
    void shouldFallBackToSourceMessagesWhenRemovalInvalidatesTheSummary() {
        run(ask(main, "Old question"), ConversationTurn.Status.DONE, "Old answer");
        ConversationTurnService.Submission kept = ask(main, "Kept question");
        ConversationTurn turn = run(kept, ConversationTurn.Status.DONE, "Kept answer");
        ConversationEntry keptQuestion =
                entries.require(workspace.getId(), kept.question().getId());
        entries.append(
                workspace.getId(),
                main.getId(),
                summary("Old talk", ConversationLedgerFixtures.piIdOf(keptQuestion), turn.getId()));

        entries.deleteMessage(workspace.getId(), keptQuestion.getId());

        // The coarse history fence (#5279) withholds every earlier model output after the delete.
        assertThat(texts(mainPath())).singleElement().asString().endsWith(" Old question");
    }

    @Test
    void shouldAnswerInAnEarlierDigestThreadWithoutReadingItsParent() {
        var parent =
                entries.append(workspace.getId(), main.getId(), ConversationLedgerFixtures.serverMessage("weekly"));
        var thread = conversations.openThread(workspace.getId(), parent.getId());
        var turn = claim(ask(thread, "How do I follow up?"));
        var context = paths.forTurn(workspace.getId(), turn.getId(), BERLIN);
        assertThat(context.prompt()).endsWith(" How do I follow up?");
        assertThat(texts(context.entries())).noneMatch(text -> text.contains(parent.getText()));
        assertThat(situation(turn)).doesNotContain(parent.getText());
        assertThat(found(turn, parent.getText())).isEmpty();
        end(turn, ConversationTurn.Status.DONE, "You can ask about one result.");
        assertThat(entryRepository.findByWorkspaceIdAndTurnIdAndKindOrderBySeqAsc(
                        workspace.getId(), turn.getId(), ConversationEntry.Kind.ANSWER))
                .extracting(ConversationEntry::getText)
                .containsExactly("You can ask about one result.");
    }

    @Test
    void shouldUseTheSummaryAtOrBeforeItsParentWhenAThreadIsBuilt() {
        run(ask(main, "Old question"), ConversationTurn.Status.DONE, "Old answer");
        ConversationTurnService.Submission parentQuestion = ask(main, "Parent question");
        run(parentQuestion, ConversationTurn.Status.DONE, "Parent answer");
        Conversation thread = conversations.openThread(
                workspace.getId(), parentQuestion.question().getId());
        // A later summary of the main conversation, written after the thread's parent.
        ConversationTurnService.Submission later = ask(main, "Later question");
        ConversationTurn laterTurn = run(later, ConversationTurn.Status.DONE, "Later answer");
        ConversationEntry laterQuestion =
                entries.require(workspace.getId(), later.question().getId());
        entries.append(
                workspace.getId(),
                main.getId(),
                summary("Main so far", ConversationLedgerFixtures.piIdOf(laterQuestion), laterTurn.getId()));
        ConversationTurnService.Submission inThread = ask(thread, "Thread question");
        ConversationTurn threadTurn = claims.claimNext().orElseThrow();

        ConversationContextPathBuilder.TurnContext context =
                paths.forTurn(workspace.getId(), threadTurn.getId(), BERLIN);

        assertThat(context.sessionId()).isEqualTo(thread.getId());
        assertThat(texts(context.entries()))
                .hasSize(3)
                .noneMatch(text -> text.contains("Later") || text.contains("Main so far"));
        assertThat(texts(context.entries()).getLast()).endsWith(" Parent question");
        assertThat(context.prompt()).endsWith(" Thread question");
        assertThat(context.questionEntryId()).isEqualTo(inThread.question().getId());
    }

    @Test
    void shouldMarkAStoppedAnswerAndTheQuestionOfAFailedTurnWhenTheyAreInThePath() {
        run(ask(main, "Stop me"), ConversationTurn.Status.STOPPED, "Half an answer");
        run(ask(main, "Fail me"), ConversationTurn.Status.FAILED, "Lost answer");

        List<String> path = texts(mainPath());

        assertThat(path).hasSize(3);
        assertThat(path.get(1)).isEqualTo("Half an answer" + ConversationContextPathBuilder.STOPPED_MARKER);
        assertThat(path.get(2))
                .endsWith(" Fail me\n\n" + ConversationContextPathBuilder.FAILED_MARKER)
                .doesNotContain("Lost answer");
    }

    @Test
    void shouldKeepEveryToolCallWithItsResultWhenAStopSkippedCallsThatPiRecordedAsAborted() {
        ask(main, "Look it up");
        ConversationTurn turn = claims.claimNext().orElseThrow();
        ObjectNode calls = ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "Let me look.");
        ArrayNode content = (ArrayNode) calls.path("message").path("content");
        for (String callId : List.of("call-1", "call-2")) {
            content.addObject()
                    .put("type", "toolCall")
                    .put("id", callId)
                    .put("name", "search_conversation")
                    .putObject("arguments")
                    .put("query", "rollback");
        }
        ((ObjectNode) calls.path("message")).put("stopReason", "toolUse");
        turns.end(
                turn.getWorkspaceId(),
                turn.getId(),
                turn.getAttempt(),
                Objects.requireNonNull(turn.getRunId()),
                new ConversationTurnService.Ending(
                        ConversationTurn.Status.STOPPED,
                        List.of(
                                calls,
                                ConversationLedgerFixtures.toolResult(
                                        ConversationLedgerFixtures.piId(),
                                        "call-1",
                                        "search_conversation",
                                        "One message.",
                                        false),
                                // Pi answers each call that a stop skipped.
                                ConversationLedgerFixtures.toolResult(
                                        ConversationLedgerFixtures.piId(),
                                        "call-2",
                                        "search_conversation",
                                        "Operation aborted",
                                        true)),
                        null,
                        null));

        List<ObjectNode> path = mainPath();

        assertThat(path).hasSize(4);
        List<String> called = new ArrayList<>();
        for (JsonNode block : path.get(1).path("message").path("content")) {
            if (block.path("type").asString("").equals("toolCall")) {
                called.add(block.path("id").asString());
            }
        }
        assertThat(called).containsExactly("call-1", "call-2");
        assertThat(text(path.get(1))).isEqualTo("Let me look." + ConversationContextPathBuilder.STOPPED_MARKER);
        assertThat(path.subList(2, 4))
                .extracting(entry -> entry.path("message").path("toolCallId").asString())
                .containsExactly("call-1", "call-2");
    }

    @Test
    void shouldLeaveTheModelsReasoningOutOfEveryEarlierTurnWhenTheNextTurnIsSeeded() {
        ask(main, "Look it up");
        ConversationTurn turn = claims.claimNext().orElseThrow();
        ObjectNode step = ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "Let me look.");
        ArrayNode stepContent = (ArrayNode) step.path("message").path("content");
        stepContent.insert(0, reasoning("The step's reasoning."));
        stepContent
                .addObject()
                .put("type", "toolCall")
                .put("id", "call-1")
                .put("name", "search_conversation")
                .putObject("arguments")
                .put("query", "rollback");
        ((ObjectNode) step.path("message")).put("stopReason", "toolUse");
        ObjectNode onlyReasoning = ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "unused");
        ArrayNode onlyReasoningContent =
                (ArrayNode) onlyReasoning.path("message").path("content");
        onlyReasoningContent.removeAll();
        onlyReasoningContent.add(reasoning("Reasoning with no words after it."));
        ObjectNode answer = ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "Found it.");
        ((ArrayNode) answer.path("message").path("content"))
                .insert(0, reasoning("The answer's reasoning.").put("thinkingSignature", "a-signature"));
        turns.end(
                turn.getWorkspaceId(),
                turn.getId(),
                turn.getAttempt(),
                Objects.requireNonNull(turn.getRunId()),
                new ConversationTurnService.Ending(
                        ConversationTurn.Status.DONE,
                        List.of(
                                step,
                                ConversationLedgerFixtures.toolResult(
                                        ConversationLedgerFixtures.piId(),
                                        "call-1",
                                        "search_conversation",
                                        "One message.",
                                        false),
                                onlyReasoning,
                                answer),
                        null,
                        null));

        List<ObjectNode> path = mainPath();

        assertThat(path.toString())
                .doesNotContain("The step's reasoning.")
                .doesNotContain("Reasoning with no words after it.")
                .doesNotContain("The answer's reasoning.")
                .doesNotContain("a-signature");
        assertThat(texts(path.subList(1, path.size()))).containsExactly("Let me look.", "One message.", "Found it.");
        assertThat(path.get(1).path("message").path("content"))
                .extracting(block -> block.path("type").asString())
                .containsExactly("text", "toolCall");
        for (int i = 1; i < path.size(); i++) {
            assertThat(path.get(i).path("parentId").asString())
                    .isEqualTo(path.get(i - 1).path("id").asString());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"redact", "redactWithReaders", "eraseCopiesOf"})
    void shouldEraseTheStoredReasoningOfTheConversationWhenARedactionOrAnEditErasesWords(String erasure) {
        ask(main, "Look it up");
        ConversationTurn turn = claims.claimNext().orElseThrow();
        ObjectNode step = ConversationLedgerFixtures.toolCall(
                ConversationLedgerFixtures.piId(),
                "call-1",
                "fetch_context",
                JsonNodeFactory.instance.objectNode().put("path", "user.json"));
        ArrayNode stepContent = (ArrayNode) step.path("message").path("content");
        stepContent.insert(0, reasoning("Before the read."));
        ((ObjectNode) stepContent.get(stepContent.size() - 1)).put("thoughtSignature", "sealed-reasoning");
        ObjectNode answer = ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "Done.");
        ((ArrayNode) answer.path("message").path("content")).insert(0, reasoning("The result says: erased words."));
        turns.end(
                turn.getWorkspaceId(),
                turn.getId(),
                turn.getAttempt(),
                Objects.requireNonNull(turn.getRunId()),
                new ConversationTurnService.Ending(
                        ConversationTurn.Status.DONE,
                        List.of(
                                step,
                                ConversationLedgerFixtures.toolResult(
                                        ConversationLedgerFixtures.piId(),
                                        "call-1",
                                        "fetch_context",
                                        "erased words",
                                        false),
                                answer),
                        null,
                        null));
        UUID toolResult = entryRepository
                .findByWorkspaceIdAndTurnIdAndKindOrderBySeqAsc(
                        workspace.getId(), turn.getId(), ConversationEntry.Kind.TOOL_RESULT)
                .getFirst()
                .getId();

        switch (erasure) {
            case "redact" -> redaction.redact(List.of(toolResult));
            case "redactWithReaders" -> redaction.redactWithReaders(List.of(toolResult));
            default -> redaction.eraseCopiesOf(List.of(toolResult));
        }

        List<ConversationEntry> stored = entryRepository.findAll().stream()
                .filter(entry -> entry.getConversationId().equals(main.getId()))
                .toList();
        assertThat(stored)
                .extracting(entry -> String.valueOf(entry.getPayload()))
                .noneMatch(payload -> payload.contains("The result says")
                        || payload.contains("Before the read.")
                        || payload.contains("\"thinking\"")
                        || payload.contains("sealed-reasoning"));
        assertThat(entryRepository
                        .findByWorkspaceIdAndTurnIdAndKindOrderBySeqAsc(
                                workspace.getId(), turn.getId(), ConversationEntry.Kind.ANSWER)
                        .getLast()
                        .getText())
                .isEqualTo("Done.");
    }

    @Test
    void shouldLeaveTheProviderItemIdsOfTheRemovedReasoningOutOfThePath() {
        ask(main, "Look it up");
        ConversationTurn turn = claims.claimNext().orElseThrow();
        ObjectNode step = ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "Let me look.");
        ArrayNode stepContent = (ArrayNode) step.path("message").path("content");
        stepContent.insert(0, reasoning("The step's reasoning.").put("thinkingSignature", "{\"id\":\"rs_step\"}"));
        ((ObjectNode) stepContent.get(1))
                .put("textSignature", "{\"v\":1,\"id\":\"msg_step\",\"phase\":\"commentary\"}");
        stepContent
                .addObject()
                .put("type", "toolCall")
                .put("id", "call_1|fc_step")
                .put("name", "search_conversation")
                .put("thoughtSignature", "a-thought")
                .putObject("arguments")
                .put("query", "rollback");
        ((ObjectNode) step.path("message")).put("stopReason", "toolUse");
        ObjectNode answer = ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "Found it.");
        ArrayNode answerContent = (ArrayNode) answer.path("message").path("content");
        answerContent.insert(
                0, reasoning("The answer's reasoning.").put("thinkingSignature", "{\"id\":\"rs_answer\"}"));
        ((ObjectNode) answerContent.get(1)).put("textSignature", "msg_answer");
        turns.end(
                turn.getWorkspaceId(),
                turn.getId(),
                turn.getAttempt(),
                Objects.requireNonNull(turn.getRunId()),
                new ConversationTurnService.Ending(
                        ConversationTurn.Status.DONE,
                        List.of(
                                step,
                                ConversationLedgerFixtures.toolResult(
                                        ConversationLedgerFixtures.piId(),
                                        "call_1|fc_step",
                                        "search_conversation",
                                        "One message.",
                                        false),
                                answer),
                        null,
                        null));

        List<ObjectNode> path = mainPath();

        assertThat(path.toString())
                .doesNotContain("rs_step")
                .doesNotContain("rs_answer")
                .doesNotContain("fc_step")
                .doesNotContain("msg_step")
                .doesNotContain("msg_answer")
                .doesNotContain("a-thought");
        JsonNode stepBlocks = path.get(1).path("message").path("content");
        assertThat(stepBlocks.get(0).path("textSignature").asString())
                .isEqualTo("{\"v\":1,\"id\":\"\",\"phase\":\"commentary\"}");
        assertThat(stepBlocks.get(1).path("id").asString()).isEqualTo("call_1");
        assertThat(path.get(2).path("message").path("toolCallId").asString()).isEqualTo("call_1");
        assertThat(path.get(3).path("message").path("content").get(0).has("textSignature"))
                .isFalse();
        assertThat(texts(path.subList(1, path.size()))).containsExactly("Let me look.", "One message.", "Found it.");
    }

    @Test
    void shouldMarkTheQuestionWhenTheDeveloperStoppedATurnBeforeItRan() {
        ConversationTurnService.Submission submission = ask(main, "Never mind");
        turns.stop(workspace.getId(), submission.turn().getId());

        List<String> path = texts(mainPath());

        assertThat(path)
                .singleElement()
                .asString()
                .endsWith(" Never mind\n\n" + ConversationContextPathBuilder.STOPPED_MARKER);
    }

    @Test
    void shouldOmitADeletedQuestionButKeepAnErasedToolResultAsASkeletonWhenEntriesAreRedacted() {
        ConversationTurnService.Submission submission = ask(main, "Secret question");
        ConversationTurn turn = claims.claimNext().orElseThrow();
        turns.end(
                turn.getWorkspaceId(),
                turn.getId(),
                turn.getAttempt(),
                Objects.requireNonNull(turn.getRunId()),
                new ConversationTurnService.Ending(
                        ConversationTurn.Status.DONE,
                        List.of(
                                ConversationLedgerFixtures.toolCall(
                                        ConversationLedgerFixtures.piId(),
                                        "call-1",
                                        "fetch_context",
                                        JsonNodeFactory.instance.objectNode().put("path", "user.json")),
                                ConversationLedgerFixtures.toolResult(
                                        ConversationLedgerFixtures.piId(),
                                        "call-1",
                                        "fetch_context",
                                        "colleague data",
                                        false)),
                        null,
                        null));
        ConversationEntry toolResult = entryRepository
                .findByWorkspaceIdAndTurnIdAndKindOrderBySeqAsc(
                        workspace.getId(), turn.getId(), ConversationEntry.Kind.TOOL_RESULT)
                .getFirst();

        redaction.redact(List.of(toolResult.getId(), submission.question().getId()));

        List<ObjectNode> path = mainPath();
        assertThat(path).hasSize(2);
        assertThat(path.toString()).doesNotContain("Secret question", "colleague data");
        assertThat(path.get(1).path("message").path("toolCallId").asString()).isEqualTo("call-1");
        assertThat(text(path.get(1))).isEqualTo(ConversationRedaction.ERASED);
    }

    /** ADR 0154: whatever an agent of any release sends, the ledger and the next path hold the note, not the output. */
    @Test
    void shouldStoreAndReplayTheNoteOfAContextToolResultWhenTheAgentSentItsOutput() {
        ask(main, "Who reviews this?");
        ConversationTurn turn = claims.claimNext().orElseThrow();
        ObjectNode result = ConversationLedgerFixtures.toolResult(
                ConversationLedgerFixtures.piId(), "read-1", "read", "Alex is on leave until May.", false);
        ((ObjectNode) result.path("message"))
                .set("details", JsonNodeFactory.instance.objectNode().put("truncation", "Alex is on leave until May."));
        turns.end(
                turn.getWorkspaceId(),
                turn.getId(),
                turn.getAttempt(),
                Objects.requireNonNull(turn.getRunId()),
                new ConversationTurnService.Ending(
                        ConversationTurn.Status.DONE,
                        List.of(
                                ConversationLedgerFixtures.user(ConversationLedgerFixtures.piId(), "rendered prompt"),
                                ConversationLedgerFixtures.toolCall(
                                        ConversationLedgerFixtures.piId(),
                                        "read-1",
                                        "read",
                                        JsonNodeFactory.instance.objectNode().put("path", "team/alex.md")),
                                result,
                                ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "Sam does.")),
                        null,
                        null));

        ConversationEntry stored = entryRepository
                .findByWorkspaceIdAndTurnIdAndKindOrderBySeqAsc(
                        workspace.getId(), turn.getId(), ConversationEntry.Kind.TOOL_RESULT)
                .getFirst();
        JsonNode payload = Objects.requireNonNull(stored.getPayload());
        assertThat(payload.toString()).doesNotContain("Alex is on leave").contains(READ_NOTE);
        assertThat(payload.path("message").has("details")).isFalse();
        assertThat(stored.getText()).doesNotContain("Alex is on leave");
        List<ObjectNode> path = mainPath();
        assertThat(path.toString()).doesNotContain("Alex is on leave");
        assertThat(texts(path)).contains(READ_NOTE);
    }

    /** ADR 0154: a summary that the attempt wrote after its question can quote the output that the ledger does not hold. */
    @Test
    void shouldStartTheNextTurnFromTheQuestionWhenTheTurnSummarizedWhatItHadRead() {
        ask(main, "Who reviews this?");
        ConversationTurn turn = claims.claimNext().orElseThrow();
        String question = ConversationLedgerFixtures.piId();
        String call = ConversationLedgerFixtures.piId();
        turns.end(
                turn.getWorkspaceId(),
                turn.getId(),
                turn.getAttempt(),
                Objects.requireNonNull(turn.getRunId()),
                new ConversationTurnService.Ending(
                        ConversationTurn.Status.DONE,
                        List.of(
                                ConversationLedgerFixtures.user(question, "rendered prompt"),
                                ConversationLedgerFixtures.toolCall(
                                        call,
                                        "read-1",
                                        "read",
                                        JsonNodeFactory.instance.objectNode().put("path", "team/alex.md")),
                                ConversationLedgerFixtures.toolResult(
                                        ConversationLedgerFixtures.piId(),
                                        "read-1",
                                        "read",
                                        "Alex is on leave until May.",
                                        false),
                                ConversationLedgerFixtures.compaction(
                                        ConversationLedgerFixtures.piId(), "Alex is on leave until May.", call),
                                ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "Sam does.")),
                        null,
                        null));

        List<ObjectNode> path = mainPath();

        assertThat(texts(path)).containsExactly("rendered prompt", "", READ_NOTE, "Sam does.");
        assertThat(path.getFirst().path("id").asString()).isEqualTo(question);
        for (int i = 1; i < path.size(); i++) {
            assertThat(path.get(i).path("parentId").asString())
                    .isEqualTo(path.get(i - 1).path("id").asString());
        }
    }

    /** A row that a server stored before ADR 0154 holds the output; no model reads that output again. */
    @Test
    void shouldReplayAResultThatAnOlderServerStoredWithItsOutputAsItsNote() {
        ConversationTurn turn = run(ask(main, "Who reviews this?"), ConversationTurn.Status.DONE, "Let me look.");
        ObjectNode result = ConversationLedgerFixtures.toolResult(
                ConversationLedgerFixtures.piId(), "read-1", "read", "Alex is on leave until May.", false);
        entries.append(
                workspace.getId(),
                main.getId(),
                stored(
                        ConversationLedgerFixtures.toolCall(
                                ConversationLedgerFixtures.piId(),
                                "read-1",
                                "read",
                                JsonNodeFactory.instance.objectNode().put("path", "team/alex.md")),
                        turn.getId()));
        entries.append(workspace.getId(), main.getId(), stored(result, turn.getId()));
        ObjectNode edit = JsonNodeFactory.instance
                .objectNode()
                .put("type", "context_edit")
                .put("id", ConversationLedgerFixtures.piId())
                .put("parentId", "host-parent")
                .put("timestamp", "2026-10-08T07:00:00Z")
                .put("targetId", result.path("id").asString());
        edit.putObject("replacement")
                .putArray("content")
                .addObject()
                .put("type", "text")
                .put("text", "[read team/alex.md, an agent's own note]");
        entries.append(workspace.getId(), main.getId(), stored(edit, turn.getId()));

        List<ObjectNode> path = mainPath();

        assertThat(path.toString()).doesNotContain("Alex is on leave", "an agent's own note");
        assertThat(texts(path)).contains(READ_NOTE);
        assertThat(path)
                .filteredOn(entry -> entry.path("type").asString("").equals("context_edit"))
                .singleElement()
                .satisfies(rendered ->
                        assertThat(rendered.path("replacement").toString()).contains(READ_NOTE));
    }

    /** A thinking block as Pi stores it in an assistant message. */
    private static ObjectNode reasoning(String text) {
        return JsonNodeFactory.instance.objectNode().put("type", "thinking").put("thinking", text);
    }

    private static final String READ_NOTE =
            "[read team/alex.md, read at Thu 2026-10-08 07:00 UTC. This result is from an"
                    + " earlier turn and may be out of date; read it again for current data.]";

    /** A row as a server before ADR 0154 stored it: the Pi entry as the agent sent it. */
    private static ConversationEntryDraft stored(ObjectNode piEntry, UUID turnId) {
        return new ConversationEntryDraft(
                        ConversationPiEntries.kind(piEntry),
                        ConversationEntry.Surface.APP,
                        ConversationPiEntries.text(piEntry),
                        piEntry,
                        turnId,
                        null,
                        null)
                .withBasis(UUID.randomUUID());
    }

    /** A summary that a turn's attempt wrote, with a basis that read nothing. */
    private static ConversationEntryDraft summary(String text, String firstKeptEntryId, UUID turnId) {
        return summary(text, firstKeptEntryId, turnId, ConversationEntry.Surface.APP);
    }

    /** A summary that an attempt of a turn on this surface wrote, with a basis that read nothing. */
    private static ConversationEntryDraft summary(
            String text, String firstKeptEntryId, UUID turnId, ConversationEntry.Surface surface) {
        return new ConversationEntryDraft(
                        ConversationEntry.Kind.SUMMARY,
                        surface,
                        text,
                        ConversationLedgerFixtures.compaction(
                                ConversationLedgerFixtures.piId(), text, firstKeptEntryId),
                        turnId,
                        null,
                        null)
                .withBasis(UUID.randomUUID());
    }
}
