package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertAll;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PendingAnswerRedactions;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelectionIncomplete;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.inbox.EventAttempt;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineAccess;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineSource;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineSources;
import de.tum.cit.aet.hephaestus.connections.provider.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.mentor.conversation.BasisSourceEdge;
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
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.outline.sync.OutlineMirrorRetentionService;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

class PersonOutlineCopiesIntegrationTest extends BaseIntegrationTest {
    private static final String COPIED_WORDS = "Outline collaborator canary";
    private static final String ARCHIVE = "outline_docs.json";

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private ApplicationContext beans;

    /** The stores of an Outline document and of a conversation that read one. */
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
    private OutlineSources outlineSources;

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

    // Each case has teams of its own, so a preview by team does not select a turn that another case left.
    private final String teamOne = Unique.name("team-one");
    private final String teamTwo = Unique.name("team-two");

    @Autowired
    private ConversationTurnService turns;

    @Autowired
    private ConversationTurnClaims claims;

    @Autowired
    private ConversationContextPathBuilder paths;

    @Autowired
    private ProductItemDirectoryQuery itemDirectory;

    @Autowired
    private ConversationTurnContextStore context;

    @Autowired
    private OutlineAccess outlineAccess;

    @Autowired
    private OutlineMirrorRetentionService retention;

    @BeforeEach
    void eraseOnlyOutlineDocumentsAndConversations() {
        service = TestErasure.of(beans)
                .only(
                        "outline_document",
                        "outline_document_editor",
                        "outline_document_collaborator",
                        "conversation_entry",
                        "conversation_turn",
                        "conversation",
                        ConversationEntryRepository.COPIES_PERSON_DATA_STORE)
                .build();
    }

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

    /**
     * A key of the instance covers both teams of the person, a key of a team only that team. Each target names itself
     * when its rows are wrong. A later answer whose basis read an erased copy goes with it (#5278 F2).
     */
    @ParameterizedTest
    @EnumSource(Key.class)
    void outlineErasureStateTable(Key key) {
        var fixture = fixture(true);
        var erased = key == Key.INSTANCE ? List.of(fixture.first(), fixture.second()) : List.of(fixture.first());
        UUID laterAnswer = laterAnswer(fixture.first());
        UUID request = admit(fixture, key);

        for (var document : erased) {
            // The document is the team's: a running erasure does not hide it.
            assertReadable(document);
            assertDirectoryTitle(document, true);
        }
        assertThat(service.get(request).request().getState()).isEqualTo(PersonDataRequest.State.ERASING);

        ErasureFixtures.run(service, request);

        assertThat(service.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertAll(Stream.of(Target.values())
                .map(target -> () -> assertAll(
                        target.name(),
                        () -> erased.forEach(document -> assertErased(target, document)),
                        () -> assertPreserved(target, fixture.control()),
                        () -> {
                            if (key == Key.TEAM) assertPreserved(target, fixture.second());
                        })));
        assertCopy(fixture.first(), laterAnswer, true);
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
     * #5668 with #5257 and #5277 P1: while the erasure runs, a new account export leaves out exactly the answers that
     * its attempt seed then redacts: an answer of an attempt that opened a file with the person's document, and the later answer that read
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
        ErasureFixtures.run(service, request);

        assertThat(service.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        var redacted = answers.stream()
                .filter(answer -> Boolean.TRUE.equals(jdbc.queryForObject(
                        "SELECT redacted_at IS NOT NULL FROM conversation_entry WHERE id=?", Boolean.class, answer)))
                .toList();
        assertThat(redacted).containsExactlyInAnyOrder(fixture.first().answer(), laterAnswer);
        assertCopy(fixture.first(), fixture.first().toolResult(), true);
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
        long itemId = Objects.requireNonNull(jdbc.queryForObject("""
                INSERT INTO item (workspace_id,kind,source_id) VALUES (?,'docs.document',?) RETURNING id
                """, Long.class, workspaceId, document.getId()));
        return new OwnedAnswer(
                member,
                copyInConversation(document, connection, member, itemId, Copies.EDGE)
                        .answer());
    }

    @Test
    void theSchemaRefusesOutlineCopiesThatNoErasureCouldSelect() {
        var example = fixture(true).first();
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO connection (workspace_id,kind,state,credentials_associated_data,provider_team_id,server_url,config,created_at,updated_at,version)
                VALUES (?, 'OUTLINE','ACTIVE','late-team','late-team','https://outline-instance.example.test/','{"mode":"OUTLINE"}',now(),now(),0)
                """, example.document().getWorkspaceId()))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_connection_origin");
        assertThatThrownBy(() -> jdbc.update(
                        "INSERT INTO identity_provider(type,server_url,created_at) VALUES ('OUTLINE',?,now())",
                        "https://late-outline.example.test/"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_outline_identity_origin");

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

    /**
     * A selection that misses the person's Outline documents, as one frozen before they matched the person, stops with
     * its own code. Resume rebuilds the scope and the selection, and the erasure then completes (#5258).
     */
    @Test
    void aSelectionThatMissesOutlineDocumentsStopsUntilAnAdministratorResumesIt() {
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
        ErasureFixtures.run(service, request);
        var stopped = service.get(request).request();
        assertThat(stopped.getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(stopped.getFailureCode()).isEqualTo(PersonDataSelectionIncomplete.FAILURE_CODE);
        assertThat(documents
                        .findById(fixture.first().document().getId())
                        .orElseThrow()
                        .getCollaboratorSubjects())
                .as("the stopped pass changed nothing")
                .containsExactly(fixture.subject());

        service.requestErasure(request, fixture.admin(), true, false);
        ErasureFixtures.run(service, request);

        assertThat(service.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        var document = documents.findById(fixture.first().document().getId()).orElseThrow();
        // The erasure takes the person off the document and keeps the team's words. The person is its collaborator.
        assertThat(document.getBodyMarkdown()).isEqualTo(COPIED_WORDS);
        assertThat(document.getCollaboratorSubjects()).isNullOrEmpty();
    }

    @Test
    void anEmptyDocumentSelectionCannotCompleteEvenWithTheRightScope() {
        var fixture = fixture(true);
        UUID request = admit(fixture, Key.INSTANCE);
        jdbc.update("""
                UPDATE person_data_request SET selections_json=jsonb_set(
                    selections_json::jsonb,'{outline_document}','{"rows":[]}'::jsonb)::text WHERE id=?
                """, request);
        ErasureFixtures.run(service, request);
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
        ErasureFixtures.run(service, request);
        assertThat(service.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertCopy(fixture.first(), fixture.first().toolResult(), true);
        assertCopy(fixture.control(), fixture.control().toolResult(), false);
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
        ErasureFixtures.run(service, request);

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
        ErasureFixtures.run(service, request);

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
        ErasureFixtures.run(service, request);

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
        IdentityProviderFixtures.provider(
                providers, IdentityProviderType.OUTLINE, "https://" + Unique.name("later-outline") + ".example.test");

        ErasureFixtures.run(service, request);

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

        ErasureFixtures.run(service, request);

        var stopped = service.get(request).request();
        assertThat(stopped.getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(stopped.getFailureCode()).isEqualTo(PersonDataSelectionIncomplete.FAILURE_CODE);
        assertCopy(fixture.first(), fixture.first().answer(), false);

        service.requestErasure(request, fixture.admin(), true, false);
        ErasureFixtures.run(service, request);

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
        var identity = new PersonIdentity(fixture.provider(), fixture.subject(), teamOne);
        UUID request = service.preview(fixture.admin(), null, List.of(identity))
                .request()
                .getId();
        var first = fixture.first();
        var connection =
                connections.findById(first.document().getConnectionId()).orElseThrow();
        var late = copyInConversation(first.document(), connection, accountOf(first), first.itemId(), Copies.EDGE);

        service.requestErasure(request, fixture.admin(), true, false);
        ErasureFixtures.run(service, request);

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
        var grant = outlineAccess.require(document.getWorkspaceId());
        assertThat(retention.tombstone(grant, document.getDocumentId(), Instant.now(), null, null, EventAttempt.none()))
                .isTrue();
    }

    /** A later turn of the same conversation, whose basis reads the example's answer, and the answer it stores. */
    private UUID laterAnswer(Example example) {
        long workspaceId = example.document().getWorkspaceId();
        var conversation = entries.findByIdAndWorkspaceId(example.answer(), workspaceId)
                .orElseThrow()
                .getConversationId();
        var submitted = turns.submit(
                workspaceId,
                conversation,
                new ConversationTurnService.Question(
                        ConversationTurn.Surface.APP,
                        "What did it say?",
                        UUID.randomUUID().toString(),
                        null,
                        null));
        var later = claims.claim(submitted.turn());
        paths.forTurn(workspaceId, later.getId(), ZoneOffset.UTC);
        turns.end(
                workspaceId,
                later.getId(),
                later.getAttempt(),
                Objects.requireNonNull(later.getRunId()),
                new ConversationTurnService.Ending(
                        ConversationTurn.Status.DONE,
                        List.of(ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), COPIED_WORDS)),
                        null,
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
            case ITEM_DIRECTORY -> assertDirectoryTitle(example, true);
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
            case ITEM_DIRECTORY -> assertDirectoryTitle(example, true);
            case TOOL_RESULT -> assertCopy(example, example.toolResult(), false);
            case ANSWER -> assertCopy(example, example.answer(), false);
            case CONVERSATION_COPY -> assertCopy(example, example.quote(), false);
        }
    }

    private OutlineSource source(OutlineDocument document) {
        return outlineSources
                .find(document.getWorkspaceId(), document.getConnectionId())
                .filter(OutlineSource::active)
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

    private void assertDirectoryTitle(Example example, boolean visible) {
        var found =
                itemDirectory.list(example.document().getWorkspaceId(), "docs.document", Pageable.unpaged()).stream()
                        .filter(item -> item.id().equals(Long.toString(example.itemId())))
                        .findFirst()
                        .orElseThrow();
        assertThat(found.title()).isEqualTo(visible ? COPIED_WORDS : null);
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

    /**
     * Previews and approves the erasure. The same user of a team counts at each Outline server. So the approval refuses the
     * preview of a person whose team a turn names, when another test connected a server since. Only then this makes a new
     * preview, as the administrator does.
     */
    private UUID admit(Fixture fixture, Key key) {
        var identity = new PersonIdentity(fixture.provider(), fixture.subject(), key == Key.TEAM ? teamOne : null);
        while (true) {
            List<Long> servers = outlineServers();
            UUID request = service.preview(fixture.admin(), null, List.of(identity))
                    .request()
                    .getId();
            try {
                service.requestErasure(request, fixture.admin(), true, false);
            } catch (ResponseStatusException refused) {
                if (refused.getStatusCode() != HttpStatus.CONFLICT
                        || outlineServers().equals(servers)) throw refused;
                continue;
            }
            // Its rows are all there, so it does not wait for the open writes of other tests.
            ErasureFixtures.pastTheOpenWrites(jdbc, request);
            return request;
        }
    }

    private List<Long> outlineServers() {
        return jdbc.query(
                "SELECT id FROM identity_provider WHERE type='OUTLINE' ORDER BY id", (rs, row) -> rs.getLong(1));
    }

    private record Fixture(long provider, String subject, long admin, Example first, Example second, Example control) {}

    private record Example(
            OutlineDocument document, long itemId, UUID turnId, UUID toolResult, UUID answer, UUID quote) {}

    private Fixture fixture(boolean withCopies) {
        return fixture(withCopies ? Copies.CONTEXT : Copies.NONE);
    }

    private Fixture fixture(Copies copies) {
        var provider = IdentityProviderFixtures.provider(providers, IdentityProviderType.OUTLINE, ORIGIN);
        var otherProvider = IdentityProviderFixtures.provider(providers, IdentityProviderType.OUTLINE, OTHER_ORIGIN);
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
        // A workspace holds one Outline connection, so each example has a workspace of its own.
        var first = workspaceOf(colleagueId);
        var second = workspaceOf(colleagueId);
        var control = workspaceOf(colleagueId);

        return new Fixture(
                Objects.requireNonNull(provider.getId()),
                subject,
                adminId,
                example(first, ORIGIN + "/", teamOne, subject, colleagueId, copies),
                example(second, ORIGIN, teamTwo, subject, reader(second, otherProviderId, copies, colleagueId), copies),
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
        var reader = accounts.saveAndFlush(new Account("Reader"));
        var link = new Identity();
        link.setAccount(reader);
        link.setProviderId(provider);
        link.setProviderUserKey(UUID.randomUUID().toString());
        link.setProviderTeamId("team-control");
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
        if (team.equals(teamTwo)) {
            document.setCreatedBySubject(subject);
            document.setUpdatedBySubject(subject);
        }
        document.setCollaboratorSubjects(List.of(subject));
        documents.saveAndFlush(document);
        long itemId = Objects.requireNonNull(jdbc.queryForObject("""
                INSERT INTO item (workspace_id,kind,source_id) VALUES (?,'docs.document',?) RETURNING id
                """, Long.class, workspace.getId(), document.getId()));
        return copyInConversation(document, connection, accountId, itemId, copies);
    }

    private Example copyInConversation(
            OutlineDocument document, Connection connection, long accountId, long itemId, Copies copies) {
        long workspaceId = document.getWorkspaceId();
        var conversation = conversations.findOrCreateMain(workspaceId, accountId);
        var submitted = turns.submit(
                workspaceId,
                conversation.getId(),
                new ConversationTurnService.Question(
                        ConversationTurn.Surface.APP,
                        "Read the document",
                        UUID.randomUUID().toString(),
                        null,
                        null));
        var turn = claims.claim(submitted.turn());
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
                    .executeWithoutResult(status -> context.bindSources(
                            workspaceId,
                            turn.getId(),
                            List.of(new ConversationBasis.Source(
                                    BasisSourceEdge.SourceKind.OUTLINE_DOCUMENT, document.getId(), ARCHIVE))));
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
                new ConversationTurnService.Ending(ConversationTurn.Status.DONE, ending, null, null));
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
        var provider = IdentityProviderFixtures.provider(
                providers, IdentityProviderType.OUTLINE, "https://outline-copy.example.test");
        var admin = new Account("Administrator");
        admin.setAppRole(Account.AppRole.APP_ADMIN);
        long adminId = Objects.requireNonNull(accounts.saveAndFlush(admin).getId());
        String target = "00000000-0000-4000-8000-000000000042";
        String other = "00000000-0000-4000-8000-000000000084";
        long workspace = Unique.id();
        long connection = Unique.id();
        List<Long> ids = List.of(Unique.id(), Unique.id(), Unique.id());
        var rows = new SchemaRowSeeder(jdbc);
        rows.insert(
                "workspace",
                Map.of(
                        "id",
                        workspace,
                        "slug",
                        Unique.slug("outline-copies"),
                        "display_name",
                        "Outline copies",
                        "status",
                        "ACTIVE",
                        "account_type",
                        "ORG"));
        rows.insert(
                "connection",
                Map.of(
                        "id",
                        connection,
                        "workspace_id",
                        workspace,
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
            fields.put("id", ids.get(n));
            fields.put("workspace_id", workspace);
            fields.put("connection_id", connection);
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
                        service, transactionManager, preview.request().getId())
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
        ErasureFixtures.run(service, preview.request().getId());
        assertThat(service.get(preview.request().getId()).request().getState())
                .isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM outline_document WHERE id IN (?,?) AND body_markdown='Target copied body' AND title='Shared target work' AND created_by_subject=?",
                        Long.class,
                        ids.get(0),
                        ids.get(1),
                        other))
                .isEqualTo(2L);
        assertThat(jdbc.queryForObject(
                        "SELECT updated_by_subject IS NULL FROM outline_document WHERE id=?",
                        Boolean.class,
                        ids.get(0)))
                .isTrue();
        assertThat(jdbc.queryForObject(
                        "SELECT collaborator_subjects::text FROM outline_document WHERE id=?",
                        String.class,
                        ids.get(1)))
                .isEqualTo("[\"" + other + "\"]");
        assertThat(jdbc.queryForObject(
                        "SELECT body_markdown FROM outline_document WHERE id=?", String.class, ids.get(2)))
                .isEqualTo("Unrelated body canary");
        // The documents are the team's: Hephaestus still reads all three, now without the person.
        var source = outlineSources.findActive(workspace).getFirst();
        assertThat(documents.findForProjection(workspace, source, Pageable.unpaged()))
                .extracting(OutlineDocument::getId)
                .containsExactlyInAnyOrderElementsOf(ids);
        assertThat(documents.findByWorkspaceIdAndIdForProjection(workspace, source, ids.get(0)))
                .hasValueSatisfying(
                        document -> assertThat(document.getUpdatedBySubject()).isNull());
        assertThat(documents.searchByRelevance(workspace, source, "body", 10))
                .extracting(OutlineDocument::getId)
                .containsExactlyInAnyOrderElementsOf(ids);
    }
}
