package de.tum.cit.aet.hephaestus.mentor.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredCollectionErasures;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredDisconnects;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionDataErasure;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionDataKeptException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionDataSweeper;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionDetailDTO;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionErasures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Removal;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Resource;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.quillroom.QuillroomConnection;
import de.tum.cit.aet.hephaestus.mentor.basis.SourceKind;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineTestFixtures;
import de.tum.cit.aet.hephaestus.work.integrations.outline.sync.OutlineMirrorRetentionService;
import de.tum.cit.aet.hephaestus.work.integrations.outline.sync.OutlineMirrorWriter;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.ItemErasure;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.PracticeModelTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * #5277: an Outline document that loses its words takes back what the attempts that opened its archive file wrote, and
 * what derives from those ({@code ConversationSourceErasure}). Each case erases the document on a real path: the
 * tombstone, the collection removal or the disconnect. Three cases ask the modules directly.
 */
@TestPropertySource(
        properties = {
            "hephaestus.integration.outline.enabled=true",
            "hephaestus.integration.outline.allowed-origins=https://wiki.example.com,https://docs.example.com"
        })
class OutlineSourceErasureIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final String FILE = "inputs/context/outline_docs.json";
    private static final String TEAM = "team-docs";
    private static final String BLOCK = "test_block_outline_erasure";

    @Autowired
    private PracticeModelTestFixtures modelFixtures;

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
    private ApplicationContext beans;

    @Autowired
    private OutlineMirrorWriter mirror;

    @Autowired
    private Outline outlineAccess;

    @Autowired
    private OutlineMirrorRetentionService retention;

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private RestoredCollectionErasures recovery;

    @Autowired
    private RestoredDisconnects disconnects;

    @Autowired
    private List<ItemErasure> modules;

    @Autowired
    private ConnectionLifecycle lifecycle;

    @Autowired
    private ConnectionErasures erasures;

    @Autowired
    private ConnectionDataSweeper sweeper;

    @Autowired
    private List<ConnectionDataErasure> owners;

    @Autowired
    private List<ConnectionStrategy> strategies;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private JdbcTemplate jdbc;

    // A fixture changes the schema as its owner: the application role cannot.
    private final JdbcTemplate schemaOwner = PostgreSQLTestContainer.ownerJdbc();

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
                workspace.getId(), IntegrationKind.OUTLINE, new OutlineConfig("https://docs.example.com", TEAM));
        ConnectionFixtures.reachState(outlineConnection, ConnectionState.ACTIVE);
        connection = connections.saveAndFlush(outlineConnection);
    }

    /** O1: a tombstone erases the answer of the attempt that read the file, with a later answer that read it. */
    @Test
    void shouldEraseTheAnswersThatReadADocumentWhenItIsTombstoned() {
        OutlineDocument document = document("handbook");
        Answered read = answerReadingArchive(List.of(document), readCall(FILE), "The handbook says to pin versions.");
        UUID later = answer("And why?", "Because the handbook says so.");
        Result result = resultOn(document);

        retention.tombstone(
                outlineAccess.access(ws, connection.getId()).orElseThrow(),
                document.getDocumentId(),
                Instant.now(),
                null,
                null,
                EventSteps.untracked());

        assertThat(redacted(read.answer(), read.toolResult(), later)).containsExactly(true, true, true);
        assertThat(redacted(read.question())).containsExactly(false);
        // A later sync can bring the document back, so the result on it stays (ADR 0094).
        assertThat(exists(result)).isTrue();
    }

    /** O1a: the document comes back in its row. What was erased stays erased, and a removal finds the row again. */
    @Test
    void shouldEraseWhatRestsOnADeletedDocumentThatCameBackWhenItsCollectionIsRemoved() {
        OutlineDocument document = document("back");
        Answered before = answerReadingArchive(List.of(document), readCall(FILE), "Before it was deleted.");
        Result result = resultOn(document);
        tombstone(document);

        OutlineDocument back = comesBack(document);

        assertThat(back.getId()).isEqualTo(document.getId());
        assertThat(redacted(before.answer())).containsExactly(true);
        assertThat(exists(result)).isTrue();
        Answered after = answerReadingArchive(List.of(back), readCall(FILE), "After it came back.");
        assertThat(recovery.eraseAgain(ws, connection.getId(), back.getCollectionId()))
                .isTrue();
        assertThat(redacted(after.answer())).containsExactly(true);
        assertThat(exists(result)).isFalse();
    }

    /** O1b: the empty row was pruned first, so the document comes back as a new row. */
    @Test
    void shouldEraseTheAnswersThatReadTheNewRowOfADocumentThatCameBackAfterItsRowWasPruned() {
        OutlineDocument document = document("pruned");
        Answered before = answerReadingArchive(List.of(document), readCall(FILE), "Before it was deleted.");
        Result result = resultOn(document);
        tombstone(document);
        assertThat(mirror.dropStaleTombstones(
                        outlineAccess.access(ws, connection.getId()).orElseThrow(),
                        Instant.now().plusSeconds(60),
                        EventSteps.untracked()))
                .isOne();
        assertThat(exists(result)).isTrue();

        OutlineDocument back = comesBack(document);

        assertThat(back.getId()).isNotEqualTo(document.getId());
        assertThat(redacted(before.answer())).containsExactly(true);
        Answered after = answerReadingArchive(List.of(back), readCall(FILE), "After it came back.");
        assertThat(redacted(after.answer())).containsExactly(false);
        assertThat(recovery.eraseAgain(ws, connection.getId(), back.getCollectionId()))
                .isTrue();
        assertThat(redacted(after.answer())).containsExactly(true);
    }

    /** O1c: a first sync stores documents before any of them is an item, and an answer can already read them. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldEraseTheAnswersThatReadADocumentWithoutAnItem(boolean removed) {
        OutlineDocument document = document("without-item");
        Answered read = answerReadingArchive(List.of(document), readCall(FILE), "From the first sync.");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM item WHERE workspace_id = ? AND source_id = ?",
                        Long.class,
                        ws,
                        document.getId()))
                .isZero();

        if (removed)
            assertThat(recovery.eraseAgain(ws, connection.getId(), document.getCollectionId()))
                    .isTrue();
        else tombstone(document);

        assertThat(redacted(read.answer(), read.toolResult())).containsExactly(true, true);
    }

    /** O1d: Outline reports that it deleted the document or its collection, while the workspace is suspended. */
    @ParameterizedTest
    @EnumSource(
            value = Resource.class,
            names = {"DOCUMENT", "COLLECTION"})
    void shouldEraseTheAnswersThatReadADocumentWhenOutlineReportsItsDeletionToASuspendedWorkspace(Resource type) {
        OutlineDocument document = document("reported");
        OutlineDocument other = document("not-reported");
        // The kept answer comes first: a later turn's history holds every earlier answer, so it derives from them.
        Answered kept = answerReadingArchive(List.of(other), readCall(FILE), "From the other document.");
        Answered read = answerReadingArchive(List.of(document), readCall(FILE), "From the reported document.");
        Result result = resultOn(document);
        var source = outlineAccess
                .access(ws, connection.getId())
                .orElseThrow()
                .grant()
                .connection();
        jdbc.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", ws);

        String id = type == Resource.DOCUMENT ? document.getDocumentId() : document.getCollectionId();
        retention.applyDeletion(new Removal(source, type, id, Instant.now()), EventSteps.untracked());

        assertThat(redacted(read.answer(), kept.answer())).containsExactly(true, false);
        assertThat(exists(result)).isTrue();
    }

    private void tombstone(OutlineDocument document) {
        assertThat(retention.tombstone(
                        outlineAccess.access(ws, connection.getId()).orElseThrow(),
                        document.getDocumentId(),
                        Instant.now(),
                        null,
                        null,
                        EventSteps.untracked()))
                .isTrue();
    }

    /** A later sync finds the document again and writes it as any other. */
    private OutlineDocument comesBack(OutlineDocument document) {
        var written = Objects.requireNonNull(mirror.upsertDocument(
                outlineAccess.access(ws, connection.getId()).orElseThrow(),
                document.getDocumentId(),
                Instant.now(),
                row -> {
                    row.setCollectionId(document.getCollectionId());
                    row.setBodyMarkdown("The words are back.");
                    row.setDeletedAt(null);
                },
                EventSteps.untracked()));
        return OutlineTestFixtures.listed(
                beans,
                connection,
                main.getAccountId(),
                documents.findById(written.id()).orElseThrow());
    }

    /** O2: removing a collection erases exactly its locked documents' readers. */
    @Test
    void shouldEraseTheAnswersThatReadADocumentWhenItsCollectionIsRemoved() {
        OutlineDocument removed = document("removed");
        OutlineDocument kept = document("kept");
        // The kept answer comes first: a later turn's history holds every earlier answer, so it derives from them.
        Answered readKept = answerReadingArchive(List.of(kept), readCall(FILE), "From the kept collection.");
        Answered readRemoved = answerReadingArchive(List.of(removed), readCall(FILE), "From the removed collection.");
        Result onRemoved = resultOn(removed);
        Result onKept = resultOn(kept);

        assertThat(recovery.eraseAgain(ws, connection.getId(), removed.getCollectionId()))
                .isTrue();

        assertThat(redacted(readRemoved.answer(), readKept.answer())).containsExactly(true, false);
        assertThat(documents.existsById(removed.getId())).isFalse();
        assertThat(documents.existsById(kept.getId())).isTrue();
        assertThat(exists(onRemoved)).isFalse();
        assertThat(exists(onKept)).isTrue();
    }

    /** O2a: the answers go last. If they cannot go, the document and its results stay for the next try. */
    @Test
    void shouldKeepTheDocumentAndItsResultsWhenTheAnswersCannotBeErased() throws Exception {
        OutlineDocument document = document("held");
        Answered read = answerReadingArchive(List.of(document), readCall(FILE), "From the held document.");
        Result result = resultOn(document);

        refusedWhileTheConversationIsHeld(
                () -> recovery.eraseAgain(ws, connection.getId(), document.getCollectionId()));

        assertThat(documents.existsById(document.getId())).isTrue();
        assertThat(exists(result)).isTrue();
        assertThat(redacted(read.answer())).containsExactly(false);

        assertThat(recovery.eraseAgain(ws, connection.getId(), document.getCollectionId()))
                .isTrue();

        assertThat(documents.existsById(document.getId())).isFalse();
        assertThat(exists(result)).isFalse();
        assertThat(redacted(read.answer())).containsExactly(true);
    }

    /** Runs {@code erasure} in a transaction that fails, because another one holds the rows of the conversation. */
    private void refusedWhileTheConversationIsHeld(Runnable erasure) throws Exception {
        var held = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var threads = Executors.newSingleThreadExecutor()) {
            var reader = threads.submit(() -> transactions.executeWithoutResult(status -> {
                jdbc.queryForList("SELECT id FROM conversation WHERE id = ? FOR UPDATE", main.getId());
                held.countDown();
                await(release);
            }));
            try {
                await(held);
                assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
                            jdbc.execute("SET LOCAL lock_timeout = '300ms'");
                            erasure.run();
                        }))
                        .isInstanceOf(PessimisticLockingFailureException.class);
            } finally {
                release.countDown();
            }
            reader.get(10, TimeUnit.SECONDS);
        }
    }

    /** O2b: the modules are asked again for a document whose row is gone. */
    @Test
    void shouldChangeNothingWhenTheSameDocumentsAreErasedAgain() {
        OutlineDocument document = document("twice");
        OutlineDocument other = document("other-twice");
        Answered kept = answerReadingArchive(List.of(other), readCall(FILE), "From the other document.");
        Answered read = answerReadingArchive(List.of(document), readCall(FILE), "From the erased document.");
        assertThat(recovery.eraseAgain(ws, connection.getId(), document.getCollectionId()))
                .isTrue();

        transactions.executeWithoutResult(status -> modules.forEach(module ->
                module.eraseDocuments(connection.toRef(), List.of(document.getId()), ItemErasure.Reason.REMOVED_HERE)));

        assertThat(redacted(read.answer(), kept.answer())).containsExactly(true, false);
        assertThat(redacted(read.question(), kept.question())).containsExactly(false, false);
        assertThat(documents.existsById(other.getId())).isTrue();
    }

    /** An answer that read an item that is now too old has its own retention. */
    @Test
    void shouldKeepTheAnswersThatReadADocumentThatIsTooOld() {
        OutlineDocument document = document("too-old");
        Answered read = answerReadingArchive(List.of(document), readCall(FILE), "From the old document.");
        Result result = resultOn(document);

        transactions.executeWithoutResult(status -> modules.forEach(module ->
                module.eraseDocuments(connection.toRef(), List.of(document.getId()), ItemErasure.Reason.TOO_OLD)));

        assertThat(redacted(read.answer(), read.toolResult())).containsExactly(false, false);
        assertThat(exists(result)).isFalse();
    }

    /** A silent skip would keep the words of the items. */
    @Test
    void shouldRefuseAKindOfItemWhoseReadersTheMentorCannotFind() {
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> modules.forEach(module ->
                        module.erase(ws, new ItemKind("other.item"), List.of(1L), ItemErasure.Reason.REMOVED_HERE))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /** O3: an admin disconnects Outline. The documents go, and every answer that read one of them loses its words. */
    @Test
    @WithAdminUser
    void shouldEraseTheAnswersThatReadADocumentWhenAnAdminDisconnectsOutline() {
        ensureAdminMembership(workspace);
        OutlineDocument first = document("first");
        OutlineDocument second = document("second");
        Answered readFirst = answerReadingArchive(List.of(first), readCall(FILE), "From the first.");
        Answered readSecond = answerReadingArchive(List.of(second), readCall(FILE), "From the second.");
        assertThat(texts(readFirst.answer(), readSecond.answer()))
                .containsExactly("From the first.", "From the second.");

        webTestClient
                .delete()
                .uri("/workspaces/{slug}/connections/{id}", workspace.getWorkspaceSlug(), connection.getId())
                .headers(TestAuthUtils.withCurrentUser())
                .header(HttpHeaders.IF_MATCH, etag())
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        assertThat(texts(readFirst.answer(), readSecond.answer())).containsExactly("", "");
        assertThat(documents.existsById(first.getId())).isFalse();
        assertThat(documents.existsById(second.getId())).isFalse();
    }

    private String etag() {
        var read = webTestClient
                .get()
                .uri("/workspaces/{slug}/connections/{id}", workspace.getWorkspaceSlug(), connection.getId())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(ConnectionDetailDTO.class)
                .returnResult();
        return Objects.requireNonNull(read.getResponseBody()).etag();
    }

    private List<String> texts(UUID... entries) {
        return Arrays.stream(entries)
                .map(id -> Objects.requireNonNull(
                        jdbc.queryForObject("SELECT text FROM conversation_entry WHERE id = ?", String.class, id)))
                .toList();
    }

    /** O3a: a repeated disconnect after a restore erases as it ends. If the answers cannot go, it ends nothing. */
    @Test
    void shouldKeepTheConnectionWhenTheAnswersCannotBeErased() throws Exception {
        OutlineDocument document = document("held-disconnect");
        Answered read = answerReadingArchive(List.of(document), readCall(FILE), "From the held document.");

        refusedWhileTheConversationIsHeld(() -> disconnects.disconnectAgain(ws, connection.getId()));

        assertThat(state()).isEqualTo(ConnectionState.ACTIVE);
        assertThat(documents.existsById(document.getId())).isTrue();
        assertThat(redacted(read.answer())).containsExactly(false);

        assertThat(disconnects.disconnectAgain(ws, connection.getId())).isTrue();

        assertThat(state()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(documents.existsById(document.getId())).isFalse();
        assertThat(redacted(read.answer())).containsExactly(true);
    }

    /**
     * O3b: The Mentor and Work each commit their own part. If Work cannot delete the documents, the answers stay erased,
     * and the stored date starts the next pass.
     */
    @Test
    void shouldKeepTheAnswersErasedAndFinishLaterWhenTheDocumentsCannotBeDeleted() {
        OutlineDocument document = document("stopped-disconnect");
        Answered read = answerReadingArchive(List.of(document), readCall(FILE), "From the document.");
        Result result = resultOn(document);
        schemaOwner.execute("CREATE FUNCTION " + BLOCK
                + "() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'erasure blocked'; END $$");
        schemaOwner.execute(
                "CREATE TRIGGER " + BLOCK + " BEFORE DELETE ON outline_document FOR EACH ROW WHEN (OLD.workspace_id = "
                        + ws + ") EXECUTE FUNCTION " + BLOCK + "()");
        try {
            assertThatThrownBy(this::disconnect).hasStackTraceContaining("erasure blocked");
        } finally {
            schemaOwner.execute("DROP FUNCTION " + BLOCK + "() CASCADE");
        }

        assertThat(exists(result)).isFalse();
        assertThat(redacted(read.answer(), read.toolResult())).containsExactly(true, true);
        assertThat(documents.existsById(document.getId())).isTrue();
        assertThat(reloaded().getState()).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(reloaded().getEraseAfter()).isNotNull();
        assertThatThrownBy(() -> ConnectionFixtures.connect(lifecycle, reloaded()))
                .isInstanceOf(ConnectionDataKeptException.class);

        sweeper.sweepNow();

        assertThat(redacted(read.answer(), read.toolResult())).containsExactly(true, true);
        assertThat(documents.existsById(document.getId())).isFalse();
        assertThat(reloaded().getEraseAfter()).isNull();
    }

    /** Reviews takes the reviews and the results, which come before the conversation rows in the lock order. */
    @Test
    void shouldAskReviewsBeforeTheMentorWhenOutlineEnds() {
        assertThat(owners)
                .filteredOn(owner ->
                        owner.covers(IntegrationKind.OUTLINE) && owner.rows() == ConnectionDataErasure.Rows.DERIVED)
                .extracting(owner -> AopUtils.getTargetClass(owner).getSimpleName())
                .containsExactly("ConnectionResultErasure", "OutlineAnswerErasure", "SourceDependencyErasure");
    }

    private void disconnect() {
        ConnectionFixtures.disconnect(
                lifecycle,
                erasures,
                reloaded(),
                new Cause("DISCONNECT", "SYSTEM", "test", UUID.randomUUID().toString(), null),
                strategies.stream()
                        .filter(strategy -> IntegrationKind.OUTLINE.equals(strategy.kind()))
                        .findFirst()
                        .orElseThrow());
    }

    private Connection reloaded() {
        return connections.findById(connection.getId()).orElseThrow();
    }

    private ConnectionState state() {
        return reloaded().getState();
    }

    /** O4: the archive held the document, but the attempt opened another file and ran no command. */
    @Test
    void shouldKeepTheAnswersOfAnAttemptThatDidNotOpenTheDocumentsFile() {
        OutlineDocument document = document("unopened");
        Answered other = answerReadingArchive(
                List.of(document), readCall("inputs/context/results_history.json"), "From your results.");

        retention.tombstone(
                outlineAccess.access(ws, connection.getId()).orElseThrow(),
                document.getDocumentId(),
                Instant.now(),
                null,
                null,
                EventSteps.untracked());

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
                outlineAccess.access(ws, connection.getId()).orElseThrow(),
                document.getDocumentId(),
                Instant.now(),
                null,
                null,
                EventSteps.untracked());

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
                outlineAccess.access(ws, connection.getId()).orElseThrow(),
                erased.getDocumentId(),
                Instant.now(),
                null,
                null,
                EventSteps.untracked());

        assertThat(redacted(readErased.answer(), readOther.answer(), readOther.toolResult()))
                .containsExactly(true, false, false);
    }

    @Autowired
    private ItemIndexService index;

    @Test
    void shouldEraseTheWithdrawnToolsContributionWithoutErasingTheSameNumberOnOutline() {
        var wiki = document("Plan");
        index.importRoot(
                new ItemRegistration(ws, DocumentEvents.DOCUMENT, wiki.getId(), null, null), connection.getId());
        var peer = answerReadingArchive(List.of(wiki), readCall(FILE), "Published.");
        var mixed = answerReadingArchive(List.of(wiki), readCall(FILE), "Published and draft.");

        // Restore the second source of an existing answer. A withdrawn adapter cannot admit a new read.
        long id = Objects.requireNonNull(schemaOwner.queryForObject(
                """
                INSERT INTO connection (workspace_id, kind, credentials_associated_data, state, origin, server_url, config)
                VALUES (?, ?, ?, 'DISCONNECTED', ?, ?, '{"mode":"QUILLROOM"}') RETURNING id
                """,
                Long.class,
                ws,
                QuillroomConnection.KIND.name(),
                UUID.randomUUID().toString(),
                QuillroomConnection.SERVER,
                QuillroomConnection.SERVER));
        var source = new WorkspaceConnectionRef(QuillroomConnection.KIND, ws, null, id);
        long item = Objects.requireNonNull(schemaOwner.queryForObject(
                """
                WITH added AS (
                    INSERT INTO item (workspace_id, kind, source_id, source_tool)
                    VALUES (?, ?, ?, ?) RETURNING id, workspace_id, source_tool)
                INSERT INTO item_connection(item_id,workspace_id,connection_id,source_tool)
                SELECT id, workspace_id, ?, source_tool FROM added RETURNING item_id
                """,
                Long.class,
                ws,
                DocumentEvents.DOCUMENT.value(),
                wiki.getId(),
                source.kind().name(),
                id));
        assertThat(schemaOwner.update("""
                INSERT INTO text_source (workspace_id, basis_id, turn_id, source_kind, read_id, via, file)
                SELECT workspace_id, basis_id, turn_id, 'DOCUMENT_ITEM', ?, via, file
                  FROM text_source
                 WHERE workspace_id = ? AND turn_id = ? AND source_kind = 'OUTLINE_DOCUMENT'
                """, Long.toString(item), ws, mixed.turn()))
                .isEqualTo(1);
        for (int attempt = 0; attempt < 2; attempt++)
            transactions.executeWithoutResult(status -> modules.forEach(
                    module -> module.eraseDocuments(source, List.of(wiki.getId()), ItemErasure.Reason.REMOVED_HERE)));
        assertThat(redacted(peer.answer(), peer.toolResult(), mixed.answer(), mixed.toolResult()))
                .containsExactly(false, false, true, true);
        tombstone(wiki);
        assertThat(redacted(peer.answer())).containsExactly(true);
    }

    /** The rows go with their turn, and a second tombstone of the same document finds nothing new. */
    @Test
    void shouldBindTheArchiveFileByItsNameOnce() {
        OutlineDocument document = document("bound");
        Answered read = answerReadingArchive(List.of(document, document), readCall(FILE), "Bound once.");

        assertThat(jdbc.queryForList(
                        "SELECT source_kind || ' ' || source_id || ' ' || via || ' ' || file FROM text_source"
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
                        List.of(new ConversationBasis.Source(SourceKind.OUTLINE_DOCUMENT, document.getId(), FILE))))
                .isTrue());
        retention.tombstone(
                outlineAccess.access(ws, connection.getId()).orElseThrow(),
                document.getDocumentId(),
                Instant.now(),
                null,
                null,
                EventSteps.untracked());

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
        return OutlineTestFixtures.listed(beans, connection, main.getAccountId(), document);
    }

    private Result resultOn(OutlineDocument document) {
        var work = modelFixtures.work(
                workspace,
                "on-" + document.getId(),
                "docs.document",
                document.getId(),
                ReviewAudience.PERSONAL,
                connection.getId());
        return modelFixtures.result(work, main.getAccountId(), "Pin the versions");
    }

    private boolean exists(Result result) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM result WHERE id = ?)", Boolean.class, result.getId()));
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(15, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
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
        return answerFromSources(
                archived.stream()
                        .map(document ->
                                new ConversationBasis.Source(SourceKind.OUTLINE_DOCUMENT, document.getId(), FILE))
                        .toList(),
                call,
                answer);
    }

    private Answered answerFromSources(List<ConversationBasis.Source> sources, ObjectNode call, String answer) {
        ConversationTurnService.Submission asked = ask("What do the docs say?");
        ConversationTurn turn = claims.claim(asked.turn());
        String prompt = paths.forTurn(ws, turn.getId(), BERLIN).prompt();
        transactions.executeWithoutResult(status ->
                assertThat(contextStore.bindSources(ws, turn.getId(), sources)).isTrue());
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
                new ConversationTurnService.Ending(ConversationTurn.Status.DONE, appended, null));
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
