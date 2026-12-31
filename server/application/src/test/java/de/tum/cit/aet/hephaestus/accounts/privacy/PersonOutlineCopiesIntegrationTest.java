package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PendingAnswerRedactions;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelectionIncomplete;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Server;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.mentor.basis.SourceKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationBasis;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationContextPathBuilder;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntry;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryDraft;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryRepository;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLedgerFixtures;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnClaims;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnContextStore;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnService;
import de.tum.cit.aet.hephaestus.reviews.groupdetail.ProductItemDirectoryQuery;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ErasureFixtures;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceRequest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollection;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineTestFixtures;
import de.tum.cit.aet.hephaestus.work.integrations.outline.sync.OutlineMirrorRetentionService;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.resource.VisibilityClass;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

@TestPropertySource(
        properties = {
            "hephaestus.integration.outline.enabled=true",
            "hephaestus.integration.outline.allowed-origins=https://outline-instance.example.test,https://other-outline-instance.example.test"
        })
class PersonOutlineCopiesIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ExportRunner exportRunner;

    @Autowired
    private ApplicationContext beans;

    private static final String COPIED_WORDS = "Outline collaborator canary";
    private static final String ARCHIVE = "outline_docs.json";

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private PersonDataService service;

    @Autowired
    private PendingAnswerRedactions pendingAnswers;

    @Autowired
    private EntityManager entities;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private OutlineDocumentRepository documents;

    @Autowired
    private Outline outlineSources;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private MembershipRepository memberships;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConversationService conversations;

    @Autowired
    private ConversationEntryService conversationEntries;

    @Autowired
    private ConversationEntryRepository entries;

    private static final String ORIGIN = "https://outline-instance.example.test";
    private static final String OTHER_ORIGIN = "https://other-outline-instance.example.test";
    private static final String TEAM_ONE = "team-one";
    private static final String TEAM_TWO = "team-two";

    @Autowired
    private ConversationTurnService turns;

    @Autowired
    private ConversationTurnClaims claims;

    @Autowired
    private ConversationContextPathBuilder paths;

    @Autowired
    private ProductItemDirectoryQuery itemDirectory;

    @Autowired
    private OutlineCollectionRepository collections;

    private final Map<Long, Long> directoryReaders = new HashMap<>();

    @Autowired
    private ConversationTurnContextStore context;

    @Autowired
    private OutlineMirrorRetentionService retention;

    /** How a fixture turn's copy of its document is known: not at all, by instance and team, or by its basis. */
    private enum Copies {
        NONE,
        CONTEXT,
        EDGE
    }

    private enum Target {
        DOCUMENT,
        TOOL_RESULT,
        ANSWER,
        CONVERSATION_COPY,
        ITEM_DIRECTORY
    }

    private enum Key {
        INSTANCE,
        TEAM
    }

    private record Cell(Target target, Key key, boolean clearsSecondTeam) {}

    static Stream<Cell> stateTable() {
        return Stream.of(Target.values())
                .flatMap(target -> Stream.of(new Cell(target, Key.INSTANCE, true), new Cell(target, Key.TEAM, false)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("stateTable")
    void outlineErasureStateTable(Cell cell) {
        var fixture = fixture(true);
        if (cell.target() == Target.ITEM_DIRECTORY) {
            for (var example : List.of(fixture.first(), fixture.second(), fixture.control())) {
                addDirectoryReader(example, fixture.subject());
            }
        }
        UUID request = admit(fixture, cell.key());

        for (var document : expectedErasure(fixture, cell)) {
            // The document is the team's: a running erasure does not hide it.
            if (cell.target() == Target.DOCUMENT) assertReadable(document);
            if (cell.target() == Target.ITEM_DIRECTORY) assertDirectoryReferenceUnavailable(document);
        }
        assertThat(service.get(request).request().getState()).isEqualTo(PersonDataRequest.State.ERASING);

        service.run(request);

        for (var document : expectedErasure(fixture, cell)) assertErased(cell.target(), document);
        assertPreserved(cell.target(), fixture.control());
        if (!cell.clearsSecondTeam()) assertPreserved(cell.target(), fixture.second());
        assertThat(service.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
    }

    private static List<Example> expectedErasure(Fixture fixture, Cell cell) {
        return cell.clearsSecondTeam() ? List.of(fixture.first(), fixture.second()) : List.of(fixture.first());
    }

    /** #5278 F2: a later answer whose basis read an erased copy goes with it; the other team's copy stays. */
    @Test
    void shouldEraseALaterAnswerThatReadAnErasedOutlineCopy() {
        var fixture = fixture(true);
        UUID laterAnswer = laterAnswer(fixture.first());

        UUID request = admit(fixture, Key.TEAM);
        service.run(request);

        assertThat(service.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertCopy(fixture.first(), fixture.first().answer(), true);
        assertCopy(fixture.first(), laterAnswer, true);
        assertCopy(fixture.control(), fixture.control().answer(), false);
    }

    /**
     * #5668: while an Outline erasure is stopped, a new account export leaves out the answer of a turn that received a
     * frozen source in its context, as the last step will redact it. The control turn read another instance and stays.
     */
    @Test
    void shouldLeaveOutOfANewExportTheAnswerOfATurnThatReadAFrozenOutlineSource() {
        var fixture = fixture(true);
        UUID request = admit(fixture, Key.TEAM);
        var transactions = new TransactionTemplate(transactionManager);
        transactions.executeWithoutResult(
                status -> Objects.requireNonNull(entities.find(PersonDataRequest.class, request))
                        .fail("TEST"));
        long colleague = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT c.account_id FROM conversation_entry e JOIN conversation c ON c.id=e.conversation_id WHERE e.id=?",
                Long.class,
                fixture.first().answer()));

        var pending = Objects.requireNonNull(transactions.execute(status -> pendingAnswers.pendingAmong(
                colleague, List.of(fixture.first().answer(), fixture.control().answer()))));

        assertThat(pending).containsExactly(fixture.first().answer());
    }

    /**
     * #5668 with #5257: while the erasure runs, a new account export leaves out exactly the answers that its attempt seed
     * then redacts: an answer of an attempt that opened a file with the person's document, and the later answer that read
     * it. Another team's attempt and the control stay in both. So does an attempt that opened the same file with another
     * document, for its own owner's export: only the document decides, not the owner or the file. If the two sets
     * differed, the export would show words the erasure removes, or hide words it keeps.
     */
    @Test
    void shouldLeaveOutOfANewExportExactlyTheAnswersThatTheErasureRedactsForTheAttemptsThatReadTheDocuments() {
        var fixture = fixture(Copies.EDGE);
        UUID laterAnswer = laterAnswer(fixture.first());
        List<UUID> answers = List.of(
                fixture.first().answer(),
                laterAnswer,
                fixture.second().answer(),
                fixture.control().answer());
        long colleague = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT c.account_id FROM conversation_entry e JOIN conversation c ON c.id=e.conversation_id WHERE e.id=?",
                Long.class,
                fixture.first().answer()));
        var other = otherDocumentInTheSameTeam(fixture);
        UUID request = admit(fixture, Key.TEAM);

        var pending = Objects.requireNonNull(new TransactionTemplate(transactionManager)
                .execute(status -> pendingAnswers.pendingAmong(colleague, answers)));
        var otherPending = Objects.requireNonNull(new TransactionTemplate(transactionManager)
                .execute(status -> pendingAnswers.pendingAmong(other.owner(), List.of(other.answer()))));
        service.run(request);

        assertThat(service.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        var redacted = answers.stream()
                .filter(answer -> Boolean.TRUE.equals(jdbc.queryForObject(
                        "SELECT redacted_at IS NOT NULL FROM conversation_entry WHERE id=?", Boolean.class, answer)))
                .toList();
        assertThat(redacted).containsExactlyInAnyOrder(fixture.first().answer(), laterAnswer);
        assertThat(pending).containsExactlyInAnyOrderElementsOf(redacted);
        assertThat(otherPending)
                .as("an attempt that read another document, for its owner")
                .isEmpty();
        assertCopy(fixture.first(), other.answer(), false);
    }

    private record OwnedAnswer(long owner, UUID answer) {}

    /**
     * Another member of the first example's workspace asks about a document of the same Outline team that the person
     * did not write. The attempt binds it to the same archive file and opens it.
     */
    private OwnedAnswer otherDocumentInTheSameTeam(Fixture fixture) {
        var first = fixture.first();
        long workspaceId = first.document().getWorkspaceId();
        var workspace = workspaces.findById(workspaceId).orElseThrow();
        var connection =
                connections.findById(first.document().getConnectionId()).orElseThrow();
        long member = reader(workspace, fixture.provider(), Copies.EDGE, 0L);
        var document = new OutlineDocument();
        document.setWorkspaceId(workspaceId);
        document.setConnectionId(connection.getId());
        document.setDocumentId(UUID.randomUUID().toString());
        document.setCollectionId(UUID.randomUUID().toString());
        document.setTitle(COPIED_WORDS);
        document.setBodyMarkdown(COPIED_WORDS);
        document.setCollaboratorSubjects(List.of());
        documents.saveAndFlush(document);
        long itemId = Objects.requireNonNull(
                jdbc.queryForObject("""
                WITH added AS (
                    INSERT INTO item (workspace_id,kind,source_id,source_tool) VALUES (?,'docs.document',?,'OUTLINE')
                    RETURNING id,workspace_id,source_tool)
                INSERT INTO item_connection(item_id,workspace_id,connection_id,source_tool)
                SELECT id,workspace_id,?,source_tool FROM added RETURNING item_id
                """, Long.class, workspaceId, document.getId(), connection.getId()));
        return new OwnedAnswer(
                member,
                copyInConversation(document, connection, member, itemId, Copies.EDGE)
                        .answer());
    }

    @Test
    void outlineContextAcceptsArraysAndSqlNull() {
        var example = fixture(true).first();
        String update = "UPDATE conversation_turn SET outline_context=CAST(? AS jsonb) WHERE workspace_id=? AND id=?";
        long workspaceId = example.document().getWorkspaceId();
        UUID turnId = example.turnId();

        for (String invalid : List.of("{}", "null")) {
            assertThatThrownBy(() -> jdbc.update(update, invalid, workspaceId, turnId))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("ck_conversation_turn_outline_context_array");
        }
        assertThat(jdbc.update(update, "[]", workspaceId, turnId)).isOne();
        assertThat(jdbc.update(update, null, workspaceId, turnId)).isOne();
    }

    @Test
    void oldOutlineWritersCannotCreateAnUnselectableConnectionOrProvider() {
        var fixture = fixture(true);
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO connection (workspace_id,kind,state,credentials_associated_data,provider_team_id,server_url,config,created_at,updated_at,version)
                VALUES (?, 'OUTLINE','ACTIVE','late-team','late-team','https://outline-instance.example.test/','{"mode":"OUTLINE"}',now(),now(),0)
                """, fixture.first().document().getWorkspaceId()))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_connection_origin");
        assertThatThrownBy(() -> jdbc.update(
                        "INSERT INTO identity_provider(type,server_url,created_at) VALUES ('OUTLINE',?,now())",
                        "https://late-outline.example.test/"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_outline_identity_origin");
    }

    /**
     * A selection that misses the person's Outline documents, as one frozen before they matched the person, stops with
     * its own code. Resume rebuilds the scope and the selection, and the erasure then completes (#5258).
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aSelectionThatMissesOutlineDocumentsStopsUntilAnAdministratorResumesIt(boolean resume) {
        // The turns record their Outline context: copies without one are #5237's case, not this one.
        var fixture = fixture(true);
        UUID request = admit(fixture, Key.INSTANCE);
        jdbc.update("""
                UPDATE person_data_request SET
                    scope_json=jsonb_set(scope_json::jsonb,'{outlineDocumentIds}','[]'::jsonb)::text,
                    selections_json=(SELECT jsonb_object_agg(key, '{"rows":[]}'::jsonb)
                        FROM jsonb_each(selections_json::jsonb))::text
                WHERE id=?
                """, request);
        ErasureFixtures.pastTheOpenWrites(jdbc, request);
        service.run(request);
        var stopped = service.get(request).request();
        assertThat(stopped.getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(stopped.getFailureCode()).isEqualTo(PersonDataSelectionIncomplete.FAILURE_CODE);
        if (resume) {
            service.requestErasure(request, fixture.admin(), true, false);
            service.run(request);
        }
        assertThat(service.get(request).request().getState())
                .isEqualTo(resume ? PersonDataRequest.State.COMPLETE : PersonDataRequest.State.FAILED);
        var document = documents.findById(fixture.first().document().getId()).orElseThrow();
        // The erasure takes the person off the document and keeps the team's words. The person is its collaborator.
        assertThat(document.getBodyMarkdown()).isEqualTo(COPIED_WORDS);
        if (resume) assertThat(document.getCollaboratorSubjects()).isNullOrEmpty();
        else assertThat(document.getCollaboratorSubjects()).containsExactly(fixture.subject());
    }

    @Test
    void anEmptyDocumentSelectionCannotCompleteEvenWithTheRightScope() {
        var fixture = fixture(true);
        UUID request = admit(fixture, Key.INSTANCE);
        jdbc.update("""
                UPDATE person_data_request SET selections_json=jsonb_set(
                    selections_json::jsonb,'{outline_document}','{"rows":[]}'::jsonb)::text WHERE id=?
                """, request);
        ErasureFixtures.pastTheOpenWrites(jdbc, request);
        service.run(request);
        var stopped = service.get(request).request();
        assertThat(stopped.getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(stopped.getFailureCode()).isEqualTo(PersonDataSelectionIncomplete.FAILURE_CODE);
        assertCopy(fixture.first(), fixture.first().answer(), false);
    }

    /** A turn that names no Outline source of the person and bound none of their documents keeps its copies. */
    @Test
    void shouldKeepTheCopiesOfATurnThatNamesNoSourceOfThePerson() {
        var fixture = fixture(true);
        jdbc.update(
                "UPDATE conversation_turn SET outline_context=NULL WHERE id=? AND workspace_id=?",
                fixture.control().turnId(),
                fixture.control().document().getWorkspaceId());
        UUID request = admit(fixture, Key.INSTANCE);
        service.run(request);
        assertThat(service.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertCopy(fixture.first(), fixture.first().toolResult(), true);
        assertCopy(fixture.control(), fixture.control().toolResult(), false);
    }

    /**
     * #5277 P1 (#5257): the erasure selects the attempts whose basis bound one of the person's documents. Another
     * attempt of the same instance, which read a document of another team, keeps its copies.
     */
    @Test
    void shouldEraseOnlyTheAttemptsThatReadThePersonsDocuments() {
        var fixture = fixture(Copies.EDGE);

        UUID request = admit(fixture, Key.TEAM);
        service.run(request);

        assertThat(service.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertCopy(fixture.first(), fixture.first().toolResult(), true);
        assertCopy(fixture.first(), fixture.first().answer(), true);
        assertCopy(fixture.second(), fixture.second().answer(), false);
        assertCopy(fixture.control(), fixture.control().answer(), false);
    }

    /**
     * #5277 P2 (#5544): an attempt's entries that an earlier erasure already redacted still lead to the later answers
     * that read them.
     */
    @Test
    void shouldEraseALaterAnswerThatReadAnAlreadyErasedEntryOfAReadingAttempt() {
        var fixture = fixture(Copies.EDGE);
        UUID laterAnswer = laterAnswer(fixture.first());
        jdbc.update(
                "UPDATE conversation_entry SET redacted_at=now() WHERE id IN (?,?)",
                fixture.first().toolResult(),
                fixture.first().answer());

        UUID request = admit(fixture, Key.TEAM);
        service.run(request);

        assertThat(service.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertCopy(fixture.first(), laterAnswer, true);
        assertCopy(fixture.control(), fixture.control().answer(), false);
    }

    /**
     * #5277 P3 (#5237): a tombstone clears the document's person keys and erases the attempts that read it. The person's
     * erasure then needs no key of that document and completes.
     */
    @Test
    void shouldCompleteAfterATombstoneClearedTheDocumentsPersonKeys() {
        var fixture = fixture(Copies.EDGE);
        tombstone(fixture.first().document());

        UUID request = admit(fixture, Key.TEAM);
        service.run(request);

        assertThat(service.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertCopy(fixture.first(), fixture.first().answer(), true);
        assertCopy(fixture.control(), fixture.control().answer(), false);
    }

    /**
     * #5277 P4 (#5237): a turn from before documents were bound to their basis names only its instance and team. After a
     * tombstone cleared the document's person keys, the person's Outline identity still selects it.
     */
    @Test
    void shouldSelectAnEarlierTurnByThePersonsIdentityAfterATombstone() {
        var fixture = fixture(true);
        tombstone(fixture.first().document());
        assertCopy(fixture.first(), fixture.first().answer(), false);

        UUID request = admit(fixture, Key.TEAM);
        service.run(request);

        assertThat(service.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertCopy(fixture.first(), fixture.first().toolResult(), true);
        assertCopy(fixture.first(), fixture.first().answer(), true);
        assertCopy(fixture.second(), fixture.second().answer(), false);
        assertCopy(fixture.control(), fixture.control().answer(), false);
    }

    /** The same user of the team counts at each Outline server, and no turn could read a server connected later. */
    @Test
    void shouldCompleteWhenAnotherOutlineServerIsConnectedAfterTheSelection() {
        var fixture = fixture(true);
        UUID request = admit(fixture, Key.TEAM);
        // From here the erasure keeps its selection.
        ErasureFixtures.pastTheOpenWrites(jdbc, request);
        providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.OUTLINE, "https://later-outline.example.test"));

        service.run(request);

        assertThat(service.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertCopy(fixture.first(), fixture.first().toolResult(), true);
        assertCopy(fixture.first(), fixture.first().answer(), true);
        assertCopy(fixture.second(), fixture.second().answer(), false);
        assertCopy(fixture.control(), fixture.control().answer(), false);
    }

    /** A selection that lacks a source which a turn names would leave that turn's copies, so it stops until a Resume. */
    @Test
    void shouldStopUntilAResumeWhenTheSelectionLacksASourceThatATurnNames() {
        var fixture = fixture(true);
        UUID request = admit(fixture, Key.TEAM);
        String rows = "{" + ConversationEntryRepository.COPIES_PERSON_DATA_STORE + ",rows}";
        jdbc.update("""
                UPDATE person_data_request SET selections_json = jsonb_set(selections_json::jsonb, ?::text[],
                    (SELECT jsonb_agg(jsonb_set(row_key, '{columns,outline_sources}', '"[]"'))
                       FROM jsonb_array_elements(selections_json::jsonb #> ?::text[]) row_key))::text
                WHERE id = ?
                """, rows, rows, request);
        ErasureFixtures.pastTheOpenWrites(jdbc, request);

        service.run(request);

        var stopped = service.get(request).request();
        assertThat(stopped.getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(stopped.getFailureCode()).isEqualTo(PersonDataSelectionIncomplete.FAILURE_CODE);
        assertCopy(fixture.first(), fixture.first().answer(), false);

        service.requestErasure(request, fixture.admin(), true, false);
        service.run(request);

        assertThat(service.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertCopy(fixture.first(), fixture.first().answer(), true);
        assertCopy(fixture.control(), fixture.control().answer(), false);
    }

    /**
     * The workspace of the person's documents is selected before any turn there read one. A turn that binds a document
     * between the preview and the request's start is erased, and the erasure does not stop for it.
     */
    @Test
    void shouldEraseATurnThatBindsThePersonsDocumentAfterThePreview() {
        var fixture = fixture(Copies.NONE);
        var identity = new PersonIdentity(fixture.provider(), fixture.subject(), TEAM_ONE);
        UUID request = service.preview(fixture.admin(), null, List.of(identity))
                .request()
                .getId();
        var first = fixture.first();
        var connection =
                connections.findById(first.document().getConnectionId()).orElseThrow();
        var late = copyInConversation(first.document(), connection, accountOf(first), first.itemId(), Copies.EDGE);

        service.requestErasure(request, fixture.admin(), true, false);
        service.run(request);

        assertThat(service.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertCopy(first, late.toolResult(), true);
        assertCopy(first, late.answer(), true);
        assertCopy(fixture.control(), fixture.control().answer(), false);
    }

    private long accountOf(Example example) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT account_id FROM conversation_turn WHERE id=? AND workspace_id=?",
                Long.class,
                example.turnId(),
                example.document().getWorkspaceId()));
    }

    private void tombstone(OutlineDocument document) {
        var grant = outlineSources
                .access(document.getWorkspaceId(), document.getConnectionId())
                .orElseThrow();
        assertThat(retention.tombstone(
                        grant, document.getDocumentId(), Instant.now(), null, null, EventSteps.untracked()))
                .isTrue();
    }

    /** A later turn of the same conversation, whose basis reads the example's answer, and the answer it stores. */
    private UUID laterAnswer(Example example) {
        long workspaceId = example.document().getWorkspaceId();
        var conversation = entries.findByIdAndWorkspaceId(example.answer(), workspaceId)
                .orElseThrow()
                .getConversationId();
        turns.submit(
                workspaceId,
                conversation,
                new ConversationTurnService.Question(
                        ConversationTurn.Surface.APP,
                        "What did it say?",
                        UUID.randomUUID().toString(),
                        null,
                        null));
        var later = claims.claimNext().orElseThrow();
        paths.forTurn(workspaceId, later.getId(), ZoneOffset.UTC);
        turns.end(
                workspaceId,
                later.getId(),
                later.getAttempt(),
                Objects.requireNonNull(later.getRunId()),
                new ConversationTurnService.Ending(
                        ConversationTurn.Status.DONE,
                        List.of(ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), COPIED_WORDS)),
                        null));
        return entries.findByWorkspaceIdAndTurnIdAndKind(workspaceId, later.getId(), ConversationEntry.Kind.ANSWER)
                .orElseThrow()
                .getId();
    }

    private void assertErased(Target target, Example example) {
        switch (target) {
            case DOCUMENT -> {
                // The person's name goes; the team's words stay readable.
                var erased = documents.findById(example.document().getId()).orElseThrow();
                assertThat(erased.getBodyMarkdown()).isEqualTo(COPIED_WORDS);
                assertThat(erased.getTitle()).isEqualTo(COPIED_WORDS);
                assertThat(erased.getCreatedBySubject()).isNull();
                assertThat(erased.getUpdatedBySubject()).isNull();
                assertThat(erased.getCollaboratorSubjects()).isNullOrEmpty();
                assertReadable(example);
            }
            case ITEM_DIRECTORY -> assertDirectoryReferenceUnavailable(example);
            case TOOL_RESULT -> assertCopy(example, example.toolResult(), true);
            case ANSWER -> assertCopy(example, example.answer(), true);
            case CONVERSATION_COPY -> assertCopy(example, example.quote(), true);
        }
    }

    private void assertPreserved(Target target, Example example) {
        switch (target) {
            case DOCUMENT ->
                assertThat(documents.findByWorkspaceIdAndIdForProjection(
                                example.document().getWorkspaceId(),
                                source(example.document()),
                                example.document().getId()))
                        .hasValueSatisfying(document ->
                                assertThat(document.getBodyMarkdown()).isEqualTo(COPIED_WORDS));
            case ITEM_DIRECTORY -> assertDirectoryReferenceUnavailable(example);
            case TOOL_RESULT -> assertCopy(example, example.toolResult(), false);
            case ANSWER -> assertCopy(example, example.answer(), false);
            case CONVERSATION_COPY -> assertCopy(example, example.quote(), false);
        }
    }

    private Server source(OutlineDocument document) {
        return outlineSources
                .recorded(document.getWorkspaceId(), document.getConnectionId())
                .filter(Server::active)
                .orElseThrow();
    }

    private void assertReadable(Example example) {
        var document = example.document();
        assertThat(documents.findByWorkspaceIdAndIdForProjection(
                        document.getWorkspaceId(), source(document), document.getId()))
                .hasValueSatisfying(found -> assertThat(found.getBodyMarkdown()).isEqualTo(COPIED_WORDS));
        assertThat(documents.searchByRelevance(document.getWorkspaceId(), source(document), "canary", 10))
                .extracting(OutlineDocument::getId)
                .contains(document.getId());
    }

    /** The linked collaborator and the collection permission do not prove current team membership. */
    private void addDirectoryReader(Example example, String subject) {
        var document = example.document();
        var server = source(document);
        var workspace = workspaces.findById(document.getWorkspaceId()).orElseThrow();
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.OUTLINE, Objects.requireNonNull(server.origin()))
                .orElseThrow();
        var colleague = UUID.randomUUID().toString();
        directoryReaders.put(
                workspace.getId(),
                linkedReader(workspace, Objects.requireNonNull(provider.getId()), server.providerTeamId(), colleague));
        var collection = new OutlineCollection();
        collection.setWorkspaceId(workspace.getId());
        collection.setConnectionId(server.connectionId());
        collection.setCollectionId(document.getCollectionId());
        var saved = collections.saveAndFlush(collection);
        saved.recordTeamAccess(saved.selection(), collections.databaseNow(), "read");
        collections.saveAndFlush(saved);
        assertThat(saved.getReaders().getVisibilityClass()).isEqualTo(VisibilityClass.PROVIDER_TEAM);
        document.setCollaboratorSubjects(List.of(subject, colleague));
        documents.saveAndFlush(document);
    }

    private void assertDirectoryReferenceUnavailable(Example example) {
        var workspace = workspaces.findById(example.document().getWorkspaceId()).orElseThrow();
        WorkspaceRequest.run(
                Objects.requireNonNull(directoryReaders.get(workspace.getId())),
                workspace,
                Membership.WorkspaceRole.MEMBER,
                () -> {
                    var found = itemDirectory.list(workspace.getId(), "docs.document", Pageable.unpaged()).stream()
                            .filter(item -> item.id().equals(Long.toString(example.itemId())))
                            .findFirst()
                            .orElseThrow();
                    assertThat(found.reference()).isEqualTo(ProviderReference.UNAVAILABLE);
                });
    }

    private void assertCopy(Example example, UUID id, boolean erased) {
        var entry = entries.findByIdAndWorkspaceId(id, example.document().getWorkspaceId())
                .orElseThrow();
        assertThat(entry.isRedacted()).isEqualTo(erased);
        var payload = entry.getPayload();
        if (erased) {
            assertThat(entry.getText()).isEmpty();
            assertThat(entry.getSearchText()).isEmpty();
            assertThat(String.valueOf(entry.getPayload())).doesNotContain(COPIED_WORDS);
        } else if (payload != null
                && "read".equals(payload.path("message").path("toolName").asString(""))) {
            // A stored context-tool result holds its note, never the words it read (ADR 0154).
            assertThat(String.valueOf(entry.getPayload())).contains("[read an earlier path, read at ");
        } else {
            assertThat(String.valueOf(entry.getPayload())).contains(COPIED_WORDS);
        }
    }

    private UUID admit(Fixture fixture, Key key) {
        var identity = new PersonIdentity(fixture.provider(), fixture.subject(), key == Key.TEAM ? TEAM_ONE : null);
        UUID request = service.preview(fixture.admin(), null, List.of(identity))
                .request()
                .getId();
        service.requestErasure(request, fixture.admin(), true, false);
        return request;
    }

    private record Fixture(long provider, String subject, long admin, Example first, Example second, Example control) {}

    private record Example(
            OutlineDocument document, long itemId, UUID turnId, UUID toolResult, UUID answer, UUID quote) {}

    private Fixture fixture(boolean withCopies) {
        return fixture(withCopies ? Copies.CONTEXT : Copies.NONE);
    }

    private Fixture fixture(Copies copies) {
        databaseTestUtils.cleanDatabase();
        var provider = providers.saveAndFlush(new IdentityProvider(IdentityProviderType.OUTLINE, ORIGIN));
        var otherProvider = providers.saveAndFlush(new IdentityProvider(IdentityProviderType.OUTLINE, OTHER_ORIGIN));
        var admin = new Account("Administrator");
        admin.setAppRole(Account.AppRole.APP_ADMIN);
        long adminId = Objects.requireNonNull(accounts.saveAndFlush(admin).getId());
        var colleague = accounts.saveAndFlush(new Account("Colleague"));
        var link = new Identity();
        link.setAccount(colleague);
        long otherProviderId = Objects.requireNonNull(otherProvider.getId());
        link.setProviderId(otherProviderId);
        link.setProviderUserKey(UUID.randomUUID().toString());
        link.setProviderTeamId("team-control");
        identities.saveAndFlush(link);
        long colleagueId = Objects.requireNonNull(colleague.getId());
        String subject = UUID.randomUUID().toString();
        // Each example has a workspace of its own.
        var first = workspaceOf(colleagueId);
        var second = workspaceOf(colleagueId);
        var control = workspaceOf(colleagueId);

        return new Fixture(
                Objects.requireNonNull(provider.getId()),
                subject,
                adminId,
                example(first, ORIGIN + "/", TEAM_ONE, subject, colleagueId, copies),
                example(
                        second,
                        ORIGIN,
                        TEAM_TWO,
                        subject,
                        reader(second, otherProviderId, copies, colleagueId),
                        copies),
                example(
                        control,
                        OTHER_ORIGIN,
                        "team-control",
                        subject,
                        reader(control, otherProviderId, copies, colleagueId),
                        copies));
    }

    private Workspace workspaceOf(long memberId) {
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("outline-" + UUID.randomUUID()));
        var membership = new Membership();
        membership.setWorkspace(workspace);
        membership.setId(new Membership.Id(workspace.getId(), memberId));
        memberships.saveAndFlush(membership);
        return workspace;
    }

    /** A colleague of its own, with an identity: the person-data write fence admits no account without one. */
    private long reader(Workspace workspace, long provider, Copies copies, long colleagueId) {
        if (copies != Copies.EDGE) return colleagueId;
        return linkedReader(
                workspace, provider, "team-control", UUID.randomUUID().toString());
    }

    private long linkedReader(Workspace workspace, long provider, String team, String subject) {
        var reader = accounts.saveAndFlush(new Account("Reader"));
        var link = new Identity();
        link.setAccount(reader);
        link.setProviderId(provider);
        link.setProviderUserKey(subject);
        link.setProviderTeamId(team);
        identities.saveAndFlush(link);
        long accountId = Objects.requireNonNull(reader.getId());
        var membership = new Membership();
        membership.setWorkspace(workspace);
        membership.setId(new Membership.Id(workspace.getId(), accountId));
        memberships.saveAndFlush(membership);
        return accountId;
    }

    private Example example(
            Workspace workspace, String url, String team, String subject, long accountId, Copies copies) {
        var connection = new Connection(workspace.getId(), IntegrationKind.OUTLINE, new OutlineConfig(url, team));

        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connection = connections.saveAndFlush(connection);
        var document = new OutlineDocument();
        document.setWorkspaceId(workspace.getId());
        document.setConnectionId(connection.getId());
        document.setDocumentId(UUID.randomUUID().toString());
        document.setCollectionId(UUID.randomUUID().toString());
        document.setTitle(COPIED_WORDS);
        document.setBodyMarkdown(COPIED_WORDS);
        if (team.equals(TEAM_TWO)) {
            document.setCreatedBySubject(subject);
            document.setUpdatedBySubject(subject);
        }
        document.setCollaboratorSubjects(List.of(subject));
        documents.saveAndFlush(document);
        long itemId = Objects.requireNonNull(
                jdbc.queryForObject("""
                WITH added AS (
                    INSERT INTO item (workspace_id,kind,source_id,source_tool) VALUES (?,'docs.document',?,'OUTLINE')
                    RETURNING id,workspace_id,source_tool)
                INSERT INTO item_connection(item_id,workspace_id,connection_id,source_tool)
                SELECT id,workspace_id,?,source_tool FROM added RETURNING item_id
                """, Long.class, workspace.getId(), document.getId(), connection.getId()));
        return copyInConversation(document, connection, accountId, itemId, copies);
    }

    private Example copyInConversation(
            OutlineDocument document, Connection connection, long accountId, long itemId, Copies copies) {
        long workspaceId = document.getWorkspaceId();
        if (copies == Copies.EDGE) OutlineTestFixtures.listed(beans, connection, accountId, document);
        var conversation = conversations.findOrCreateMain(workspaceId, accountId);
        turns.submit(
                workspaceId,
                conversation.getId(),
                new ConversationTurnService.Question(
                        ConversationTurn.Surface.APP,
                        "Read the document",
                        UUID.randomUUID().toString(),
                        null,
                        null));
        var turn = claims.claimNext().orElseThrow();
        UUID run = Objects.requireNonNull(turn.getRunId());
        if (copies == Copies.CONTEXT) {
            // A turn from before documents were bound to their basis names the instance and team it could read.
            jdbc.update(
                    "UPDATE conversation_turn SET outline_context = jsonb_build_array(jsonb_build_object("
                            + "'origin', CAST(? AS text), 'team', CAST(? AS text))) WHERE id = ?",
                    Objects.requireNonNull(connection.getOrigin()),
                    Objects.requireNonNull(connection.getProviderAccountId()),
                    turn.getId());
        }
        var tool = ConversationLedgerFixtures.toolResult(
                ConversationLedgerFixtures.piId(), "copy", "read", COPIED_WORDS, false);
        var reply = ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), COPIED_WORDS);
        List<JsonNode> ending = List.of(tool, reply);
        if (copies == Copies.EDGE) {
            // The handoff binds the archive's document, and the attempt opens the archive file.
            paths.forTurn(workspaceId, turn.getId(), ZoneOffset.UTC);
            new TransactionTemplate(transactionManager)
                    .executeWithoutResult(status -> assertThat(context.bindSources(
                                    workspaceId,
                                    turn.getId(),
                                    List.of(new ConversationBasis.Source(
                                            SourceKind.OUTLINE_DOCUMENT, document.getId(), ARCHIVE))))
                            .isTrue());
            var call = ConversationLedgerFixtures.toolCall(
                    ConversationLedgerFixtures.piId(),
                    "copy",
                    "read",
                    JsonNodeFactory.instance.objectNode().put("path", "context/" + ARCHIVE));
            ending = List.of(call, tool, reply);
        }
        turns.end(
                workspaceId,
                turn.getId(),
                turn.getAttempt(),
                run,
                new ConversationTurnService.Ending(ConversationTurn.Status.DONE, ending, null));
        UUID result = entries.findByWorkspaceIdAndTurnIdAndKind(
                        workspaceId, turn.getId(), ConversationEntry.Kind.TOOL_RESULT)
                .orElseThrow()
                .getId();
        UUID answer = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM conversation_entry WHERE workspace_id=? AND turn_id=? AND kind='ANSWER' AND text=?",
                UUID.class,
                workspaceId,
                turn.getId(),
                COPIED_WORDS));
        var quoteText = JsonNodeFactory.instance
                .objectNode()
                .put("entryId", answer.toString())
                .put("excerpt", COPIED_WORDS);
        var quote = conversationEntries.append(
                workspaceId,
                conversation.getId(),
                new ConversationEntryDraft(
                        ConversationEntry.Kind.TOOL_RESULT,
                        ConversationEntry.Surface.APP,
                        "",
                        ConversationLedgerFixtures.toolResult(
                                ConversationLedgerFixtures.piId(),
                                "quote",
                                "search_conversation",
                                quoteText.toString(),
                                false),
                        null,
                        null,
                        null));
        return new Example(document, itemId, turn.getId(), result, answer, quote.getId());
    }

    @Test
    void exactEditorAndCollaboratorKeysTakeThePersonOffWithoutExportingOtherProfiles() {
        databaseTestUtils.cleanDatabase();
        var provider = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.OUTLINE, "https://outline-copy.example.test"));
        var admin = new Account("Administrator");
        admin.setAppRole(Account.AppRole.APP_ADMIN);
        long adminId = Objects.requireNonNull(accounts.saveAndFlush(admin).getId());
        String target = "00000000-0000-4000-8000-000000000042";
        String other = "00000000-0000-4000-8000-000000000084";
        var rows = new SchemaRowSeeder(jdbc);
        rows.insert(
                "workspace",
                Map.of(
                        "id",
                        995701L,
                        "slug",
                        "outline-copies",
                        "display_name",
                        "Outline copies",
                        "account_login",
                        "outline-copies",
                        "status",
                        "ACTIVE",
                        "account_type",
                        "ORG"));
        rows.insert(
                "connection",
                Map.of(
                        "id",
                        995702L,
                        "workspace_id",
                        995701L,
                        "kind",
                        "OUTLINE",
                        "state",
                        "ACTIVE",
                        "origin",
                        "https://outline-copy.example.test",
                        "server_url",
                        "https://outline-copy.example.test",
                        "provider_team_id",
                        "outline-copy-team",
                        "config",
                        "{\"mode\":\"OUTLINE\"}"));
        for (int n = 0; n < 3; n++) {
            var fields = new HashMap<String, Object>();
            fields.put("id", 995703L + n);
            fields.put("workspace_id", 995701L);
            fields.put("connection_id", 995702L);
            fields.put("document_id", UUID.randomUUID().toString());
            fields.put("collection_id", UUID.randomUUID().toString());
            fields.put("created_by_subject", other);
            fields.put("created_by_name", "Other profile canary");
            fields.put("updated_by_subject", n == 0 ? target : other);
            fields.put("updated_by_name", n == 0 ? "Target editor" : "Other editor canary");
            fields.put(
                    "collaborator_subjects", n == 1 ? "[\"" + target + "\",\"" + other + "\"]" : "[\"" + other + "\"]");
            fields.put("title", n < 2 ? "Shared target work" : "Unrelated work");
            fields.put("body_markdown", n < 2 ? "Target copied body" : "Unrelated body canary");
            rows.insert("outline_document", fields);
        }
        var preview = service.preview(
                adminId, null, List.of(new PersonIdentity(Objects.requireNonNull(provider.getId()), target, null)));
        var export = PersonDataBundles.of(
                        exportRunner,
                        service,
                        transactionManager,
                        preview.request().getId())
                .path("stores");
        // A document that the person only edited or collaborated on is named without its title or body.
        assertThat(export.path("outline_document_editor").size()).isEqualTo(1);
        assertThat(export.path("outline_document_collaborator").size()).isEqualTo(1);
        assertThat(export.toString())
                .doesNotContain(
                        "Target copied body",
                        "Shared target work",
                        "Other profile canary",
                        "Other editor canary",
                        "Unrelated body canary");
        service.requestErasure(preview.request().getId(), adminId, true, false);
        service.run(preview.request().getId());
        assertThat(service.get(preview.request().getId()).request().getState())
                .isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM outline_document WHERE id IN (995703,995704) AND body_markdown='Target copied body' AND title='Shared target work' AND created_by_subject=?",
                        Long.class,
                        other))
                .isEqualTo(2L);
        assertThat(jdbc.queryForObject(
                        "SELECT updated_by_subject IS NULL FROM outline_document WHERE id=995703", Boolean.class))
                .isTrue();
        assertThat(jdbc.queryForObject(
                        "SELECT collaborator_subjects::text FROM outline_document WHERE id=995704", String.class))
                .isEqualTo("[\"" + other + "\"]");
        assertThat(jdbc.queryForObject("SELECT body_markdown FROM outline_document WHERE id=995705", String.class))
                .isEqualTo("Unrelated body canary");
        // The documents are the team's: Hephaestus still reads all three, now without the person.
        var source = outlineSources.active(995701L).getFirst();
        assertThat(documents.findForProjection(995701L, source, Pageable.unpaged()))
                .extracting(OutlineDocument::getId)
                .containsExactlyInAnyOrder(995703L, 995704L, 995705L);
        assertThat(documents.findByWorkspaceIdAndIdForProjection(995701L, source, 995703L))
                .hasValueSatisfying(
                        document -> assertThat(document.getUpdatedBySubject()).isNull());
        assertThat(documents.searchByRelevance(995701L, source, "body", 10))
                .extracting(OutlineDocument::getId)
                .containsExactlyInAnyOrder(995703L, 995704L, 995705L);
    }
}
