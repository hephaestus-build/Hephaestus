package de.tum.cit.aet.hephaestus.mentoring.conversation;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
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

/** What the ledger stores of a turn that ends, and what an erasure leaves of it. */
class ConversationStoredTurnIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private ConversationTurnClaims claims;

    @Autowired
    private ConversationService conversations;

    @Autowired
    private ConversationEntryRepository entryRepository;

    @Autowired
    private ConversationRedaction redaction;

    @Autowired
    private ConversationTurnService turns;

    private Workspace workspace;
    private Conversation main;

    @BeforeEach
    void setUpLedger() {
        User developer = persistUser("ask-path-developer");
        workspace = createWorkspace("ask-path", "Hephaestus", "ask-org", AccountType.ORG, developer);
        main = conversations.findOrCreateMain(workspace.getId(), accountId(developer));
    }

    private ConversationTurnService.Submission ask(Conversation conversation, String text) {
        return turns.submit(
                workspace.getId(),
                conversation.getId(),
                new ConversationTurnService.Question(
                        ConversationTurn.Surface.APP, text, UUID.randomUUID().toString(), null, null));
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

    /** ADR 0154: whatever an agent of any release sends, the ledger holds the note, not the output. */
    @Test
    void shouldStoreTheNoteOfAContextToolResultWhenTheAgentSentItsOutput() {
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
                        null));

        ConversationEntry stored = entryRepository
                .findByWorkspaceIdAndTurnIdAndKindOrderBySeqAsc(
                        workspace.getId(), turn.getId(), ConversationEntry.Kind.TOOL_RESULT)
                .getFirst();
        JsonNode payload = Objects.requireNonNull(stored.getPayload());
        assertThat(payload.toString()).doesNotContain("Alex is on leave").contains(READ_NOTE);
        assertThat(payload.path("message").has("details")).isFalse();
        assertThat(stored.getText()).doesNotContain("Alex is on leave");
    }

    /** ADR 0154: a summary that the attempt wrote after its question can quote the output that the ledger does not hold. */
    @Test
    void shouldStoreNoSummaryThatTheTurnWroteAfterItsQuestion() {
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
                        null));

        assertThat(entryRepository.findAll())
                .filteredOn(entry -> turn.getId().equals(entry.getTurnId()))
                .extracting(ConversationEntry::getKind)
                .doesNotContain(ConversationEntry.Kind.SUMMARY);
        assertThat(entryRepository.findAll())
                .filteredOn(entry -> turn.getId().equals(entry.getTurnId()))
                .noneMatch(entry -> String.valueOf(entry.getPayload()).contains("Alex is on leave"));
    }

    /** A thinking block as Pi stores it in an assistant message. */
    private static ObjectNode reasoning(String text) {
        return JsonNodeFactory.instance.objectNode().put("type", "thinking").put("thinking", text);
    }

    private static final String READ_NOTE =
            "[read team/alex.md, read at Thu 2026-10-08 07:00 UTC. This result is from an"
                    + " earlier turn and may be out of date; read it again for current data.]";
}
