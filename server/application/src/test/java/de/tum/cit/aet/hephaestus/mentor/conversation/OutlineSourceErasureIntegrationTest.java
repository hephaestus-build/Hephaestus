package de.tum.cit.aet.hephaestus.mentor.conversation;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredCollectionErasures;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionErasures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.inbox.EventAttempt;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineAccess;
import de.tum.cit.aet.hephaestus.connections.provider.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.outline.sync.OutlineMirrorRetentionService;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import jakarta.persistence.EntityManager;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * #5277: an Outline document that loses its words takes back what the attempts that opened its archive file wrote, and
 * what derives from those ({@code ConversationSourceErasure}). Each case enters through the real path that erases the
 * document: the tombstone, the collection removal and the disconnect.
 */
@TestPropertySource(properties = "hephaestus.integration.outline.enabled=true")
class OutlineSourceErasureIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final String FILE = "inputs/context/outline_docs.json";
    private static final String TEAM = "team-docs";

    @Autowired
    private ConversationTurnClaims claims;

    @Autowired
    private ConversationService conversations;

    @Autowired
    private ConversationEntryRepository entryRepository;

    @Autowired
    private ConversationTurnService turns;

    @Autowired
    private ConversationTurnContextStore contextStore;

    @Autowired
    private ConversationTurnRepository turnRepository;

    @Autowired
    private ConversationContextPathBuilder paths;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private OutlineDocumentRepository documents;

    @Autowired
    private OutlineAccess outlineAccess;

    @Autowired
    private OutlineMirrorRetentionService retention;

    @Autowired
    private ConnectionErasures erasures;

    @Autowired
    private RestoredCollectionErasures recovery;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private JdbcTemplate jdbc;

    private Workspace workspace;
    private long ws;
    private Conversation main;
    private Connection connection;

    @BeforeEach
    void setUp() {
        User developer = persistUser("outline-reader");
        workspace = createWorkspace("outline-erasure", "Hephaestus", "outline-erasure-org", AccountType.ORG, developer);
        ws = workspace.getId();
        main = conversations.findOrCreateMain(ws, accountId(developer));
        var outlineConnection = new Connection(
                workspace.getId(), IntegrationKind.OUTLINE, new OutlineConfig("https://docs.example.test", TEAM));
        ConnectionFixtures.reachState(outlineConnection, ConnectionState.ACTIVE);
        connection = connections.saveAndFlush(outlineConnection);
    }

    /** O1: a tombstone erases the answer of the attempt that read the file, with a later answer that read it. */
    @Test
    void shouldEraseTheAnswersThatReadADocumentWhenItIsTombstoned() {
        OutlineDocument document = document("handbook");
        Answered read = answerReadingArchive(List.of(document), readCall(FILE), "The handbook says to pin versions.");
        UUID later = answer("And why?", "Because the handbook says so.");

        retention.tombstone(
                outlineAccess.require(ws), document.getDocumentId(), Instant.now(), null, null, EventAttempt.none());

        assertThat(redacted(read.answer(), read.toolResult(), later)).containsExactly(true, true, true);
        assertThat(redacted(read.question())).containsExactly(false);
    }

    /** O2: removing a collection erases exactly its locked documents' readers. */
    @Test
    void shouldEraseTheAnswersThatReadADocumentWhenItsCollectionIsRemoved() {
        OutlineDocument removed = document("removed");
        OutlineDocument kept = document("kept");
        // The kept answer comes first: a later turn's history holds every earlier answer, so it derives from them.
        Answered readKept = answerReadingArchive(List.of(kept), readCall(FILE), "From the kept collection.");
        Answered readRemoved = answerReadingArchive(List.of(removed), readCall(FILE), "From the removed collection.");

        assertThat(recovery.eraseAgain(ws, connection.getId(), removed.getCollectionId()))
                .isTrue();

        assertThat(redacted(readRemoved.answer(), readKept.answer())).containsExactly(true, false);
        assertThat(documents.existsById(removed.getId())).isFalse();
        assertThat(documents.existsById(kept.getId())).isTrue();
    }

    /** O3: a disconnect erases the readers of every document of the workspace. */
    @Test
    void shouldEraseTheAnswersThatReadADocumentWhenOutlineIsDisconnected() {
        OutlineDocument first = document("first");
        OutlineDocument second = document("second");
        Answered readFirst = answerReadingArchive(List.of(first), readCall(FILE), "From the first.");
        Answered readSecond = answerReadingArchive(List.of(second), readCall(FILE), "From the second.");

        transactions.executeWithoutResult(status ->
                erasures.erase(new WorkspaceConnectionRef(IntegrationKind.OUTLINE, ws, TEAM, connection.getId())));

        assertThat(redacted(readFirst.answer(), readSecond.answer())).containsExactly(true, true);
        assertThat(documents.existsById(first.getId())).isFalse();
    }

    /** O4: the archive held the document, but the attempt opened another file and ran no command. */
    @Test
    void shouldKeepTheAnswersOfAnAttemptThatDidNotOpenTheDocumentsFile() {
        OutlineDocument document = document("unopened");
        Answered other = answerReadingArchive(
                List.of(document), readCall("inputs/context/results_history.json"), "From your results.");

        retention.tombstone(
                outlineAccess.require(ws), document.getDocumentId(), Instant.now(), null, null, EventAttempt.none());

        assertThat(redacted(other.answer(), other.toolResult())).containsExactly(false, false);
    }

    /** O5: every call that could have shown the file counts. */
    @ParameterizedTest(name = "{0}")
    @ValueSource(
            strings = {
                "bash",
                "read ./inputs/context/outline_docs.json",
                "read /workspace/inputs/context/outline_docs.json",
                "read @inputs/context/outline_docs.json",
                "read outline_docs.json",
                "read file:///workspace/inputs/context/outline_docs.json",
                "read inputs/context/outline_docs.json/.",
                "read"
            })
    void shouldEraseTheAnswersOfEveryCallThatCouldHaveShownTheFile(String call) {
        OutlineDocument document = document("shown");
        String[] parts = call.split(" ", 2);
        ObjectNode arguments = JsonNodeFactory.instance.objectNode();
        if (parts[0].equals("bash")) arguments.put("command", "cat inputs/context/*.json");
        if (parts.length == 2) arguments.put("path", parts[1]);
        Answered read = answerReadingArchive(List.of(document), call(parts[0], arguments), "It said so.");

        retention.tombstone(
                outlineAccess.require(ws), document.getDocumentId(), Instant.now(), null, null, EventAttempt.none());

        assertThat(redacted(read.answer())).containsExactly(true);
    }

    /** #5257: an erasure of one document keeps the answers that read only another one of the same instance and team. */
    @Test
    void shouldKeepTheAnswersThatReadOnlyAnotherDocument() {
        OutlineDocument erased = document("erased");
        OutlineDocument other = document("other");
        Answered readOther = answerReadingArchive(List.of(other), readCall(FILE), "From the other document.");
        Answered readErased = answerReadingArchive(List.of(erased), readCall(FILE), "From the erased document.");

        retention.tombstone(
                outlineAccess.require(ws), erased.getDocumentId(), Instant.now(), null, null, EventAttempt.none());

        assertThat(redacted(readErased.answer(), readOther.answer(), readOther.toolResult()))
                .containsExactly(true, false, false);
    }

    /** The rows go with their turn, and a second tombstone of the same document finds nothing new. */
    @Test
    void shouldBindTheArchiveFileByItsNameOnce() {
        OutlineDocument document = document("bound");
        Answered read = answerReadingArchive(List.of(document, document), readCall(FILE), "Bound once.");

        assertThat(jdbc.queryForList(
                        "SELECT source_kind || ' ' || source_id || ' ' || via || ' ' || file FROM basis_source_edge"
                                + " WHERE workspace_id = ? AND turn_id = ?",
                        String.class,
                        ws,
                        read.turn()))
                .containsExactly("OUTLINE_DOCUMENT " + document.getId() + " ARCHIVE outline_docs.json");
    }

    /**
     * #5795: an attempt that bound a document which is tombstoned before its end stores nothing, also when its sandbox
     * was not revoked, as a stopped turn's.
     */
    @Test
    void shouldStoreNoWordsOfAnAttemptWhoseDocumentIsTombstonedBeforeItEnds() {
        OutlineDocument document = document("withdrawn");
        ConversationTurnService.Submission asked = ask("What does it say?");
        ConversationTurn turn = claims.claim(asked.turn());
        String prompt = paths.forTurn(ws, turn.getId(), BERLIN).prompt();
        transactions.executeWithoutResult(status -> assertThat(contextStore.bindSources(
                        ws,
                        turn.getId(),
                        List.of(new ConversationBasis.Source(
                                BasisSourceEdge.SourceKind.OUTLINE_DOCUMENT, document.getId(), FILE))))
                .isTrue());
        retention.tombstone(
                outlineAccess.require(ws), document.getDocumentId(), Instant.now(), null, null, EventAttempt.none());

        turns.end(
                ws,
                turn.getId(),
                turn.getAttempt(),
                Objects.requireNonNull(turn.getRunId()),
                new ConversationTurnService.Ending(
                        ConversationTurn.Status.DONE,
                        List.of(
                                ConversationLedgerFixtures.user(ConversationLedgerFixtures.piId(), prompt),
                                ConversationLedgerFixtures.answer(
                                        ConversationLedgerFixtures.piId(), "It said to pin versions.")),
                        null,
                        null));

        assertThat(ConversationLedgerFixtures.turnEntries(entityManager, ws, turn.getId()))
                .filteredOn(entry -> entry.getKind() == ConversationEntry.Kind.ANSWER)
                .allSatisfy(entry -> assertThat(entry.getText()).doesNotContain("pin versions"));
        assertThat(turnRepository.findById(turn.getId()).orElseThrow().getFailureCause())
                .isEqualTo(ConversationTurn.CONTEXT_CHANGED_CAUSE);
    }

    private record Answered(UUID turn, UUID question, UUID toolResult, UUID answer) {}

    private OutlineDocument document(String title) {
        var document = new OutlineDocument();
        document.setWorkspaceId(ws);
        document.setConnectionId(connection.getId());
        document.setDocumentId(UUID.randomUUID().toString());
        document.setCollectionId(UUID.randomUUID().toString());
        document.setTitle(title);
        document.setBodyMarkdown("The " + title + " document.");
        return documents.saveAndFlush(document);
    }

    private static ObjectNode readCall(String path) {
        return call("read", JsonNodeFactory.instance.objectNode().put("path", path));
    }

    private static ObjectNode call(String tool, ObjectNode arguments) {
        return ConversationLedgerFixtures.toolCall(ConversationLedgerFixtures.piId(), "call-1", tool, arguments);
    }

    /**
     * One turn whose archive holds these documents: the handoff binds them, the attempt makes the call, and its result
     * and answer are stored.
     */
    private Answered answerReadingArchive(List<OutlineDocument> archived, ObjectNode call, String answer) {
        ConversationTurnService.Submission asked = ask("What do the docs say?");
        ConversationTurn turn = claims.claim(asked.turn());
        String prompt = paths.forTurn(ws, turn.getId(), BERLIN).prompt();
        transactions.executeWithoutResult(status -> contextStore.bindSources(
                ws,
                turn.getId(),
                archived.stream()
                        .map(document -> new ConversationBasis.Source(
                                BasisSourceEdge.SourceKind.OUTLINE_DOCUMENT, document.getId(), FILE))
                        .toList()));
        JsonNode result = ConversationLedgerFixtures.toolResult(
                ConversationLedgerFixtures.piId(),
                "call-1",
                call.path("message").path("content").path(0).path("name").asString(),
                "The document's words.",
                false);
        UUID answerId = end(turn, prompt, List.of(call, result), answer);
        UUID toolResult = entryRepository
                .findByWorkspaceIdAndTurnIdAndKind(ws, turn.getId(), ConversationEntry.Kind.TOOL_RESULT)
                .orElseThrow()
                .getId();
        return new Answered(turn.getId(), asked.question().getId(), toolResult, answerId);
    }

    /** One turn that reads only its path, and the answer it stores. */
    private UUID answer(String question, String answer) {
        ConversationTurn turn = claims.claim(ask(question).turn());
        return end(turn, paths.forTurn(ws, turn.getId(), BERLIN).prompt(), List.of(), answer);
    }

    private ConversationTurnService.Submission ask(String text) {
        return turns.submit(
                ws,
                main.getId(),
                new ConversationTurnService.Question(
                        ConversationTurn.Surface.APP, text, UUID.randomUUID().toString(), null, null));
    }

    private UUID end(ConversationTurn turn, String prompt, List<JsonNode> toolEntries, String answer) {
        List<JsonNode> appended = new ArrayList<>();
        appended.add(ConversationLedgerFixtures.user(ConversationLedgerFixtures.piId(), prompt));
        appended.addAll(toolEntries);
        appended.add(ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), answer));
        turns.end(
                ws,
                turn.getId(),
                turn.getAttempt(),
                Objects.requireNonNull(turn.getRunId()),
                new ConversationTurnService.Ending(ConversationTurn.Status.DONE, appended, null, null));
        return ConversationLedgerFixtures.turnEntries(entityManager, ws, turn.getId()).stream()
                .filter(entry -> entry.getKind() == ConversationEntry.Kind.ANSWER)
                .filter(entry -> entry.getText().equals(answer))
                .map(ConversationEntry::getId)
                .reduce((first, second) -> second)
                .orElseThrow();
    }

    private List<Boolean> redacted(UUID... ids) {
        List<Boolean> states = new ArrayList<>();
        for (UUID id : ids) {
            states.add(Objects.requireNonNull(jdbc.queryForObject(
                    "SELECT redacted_at IS NOT NULL FROM conversation_entry WHERE id = ?", Boolean.class, id)));
        }
        return states;
    }
}
