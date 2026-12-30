package de.tum.cit.aet.hephaestus.mentor.conversation.host;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.spy;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptKeyFixtures;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptSigningKey;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptTokenIssuer;
import de.tum.cit.aet.hephaestus.agentruns.attempt.SandboxJwt;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRun;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunsFixtures;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxKind;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxes;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.SandboxOwnerFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.mentor.basis.SourceKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.Conversation;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationBasis;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationContextPathBuilder;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLedgerFixtures;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnClaims;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnContextStore;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnService;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.ConversationAccess;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.ConversationTurnAccess;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationTurnCompletion;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationTurnStarts;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.TurnRunsAdapter;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPeopleFixtures;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineTestFixtures;
import de.tum.cit.aet.hephaestus.work.integrations.outline.sync.OutlineMirrorRetentionService;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.PracticeModelTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.ErrorResponseException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * #5277: the {@code GET …/context} handoff binds each Outline document of the documents archive to the attempt's basis
 * before the archive leaves, with the file that holds its words or its title. A tombstone that commits during the build
 * refuses the handoff.
 */
@TestPropertySource(
        properties = {
            "hephaestus.integration.outline.enabled=true",
            "hephaestus.integration.outline.allowed-origins=https://wiki.example.com,https://docs.example.com"
        })
class TurnContextOutlineSourceIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String TEAM = "team-docs";
    private static final String SERVER = "https://wiki.example.com";

    @Autowired
    private ApplicationContext beans;

    @Autowired
    private AgentRuns runs;

    @Autowired
    private ConversationTurnAccess turnAccess;

    @Autowired
    private ConversationTurnService turns;

    @Autowired
    private ConversationTurnClaims claims;

    @Autowired
    private ConversationTurnContextStore contextStore;

    @Autowired
    private ConversationContextPathBuilder paths;

    @Autowired
    private ConversationService conversations;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionLifecycle lifecycle;

    @Autowired
    private List<ConnectionStrategy> strategies;

    @Autowired
    private OutlineDocumentRepository documents;

    @Autowired
    private Outline outlineAccess;

    @Autowired
    private OutlineMirrorRetentionService retention;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PracticeModelTestFixtures reviews;

    @Autowired
    private MeterRegistry meters;

    private AgentSandboxes sandboxes;
    private ConversationTurns held;
    private Workspace workspace;
    private Conversation conversation;
    private Connection connection;

    @BeforeEach
    void prepare() {
        String suffix = UUID.randomUUID().toString();
        var developer = persistUser("outline-ctx-" + suffix);
        workspace = createWorkspace("outline-ctx-" + suffix, "Outline", "outline-org", AccountType.ORG, developer);
        conversation = conversations.findOrCreateMain(workspace.getId(), accountId(developer));
        var outline = new Connection(workspace.getId(), IntegrationKind.OUTLINE, new OutlineConfig(SERVER, TEAM));

        ConnectionFixtures.reachState(outline, ConnectionState.ACTIVE);
        connection = connections.saveAndFlush(outline);
        sandboxes = SandboxOwnerFixtures.owner(
                beans,
                new AttemptTokenIssuer(AttemptKeyFixtures.keyring(AttemptSigningKey.generate())),
                AgentRunsFixtures.withoutTurnCap(beans));
        held = new ConversationTurns(
                turnAccess,
                beans.getBean(ConversationAccess.class),
                beans.getBean(Removals.class),
                beans.getBean(PersonDataCopyFence.class),
                runs,
                turns,
                sandboxes,
                transactions);
    }

    /** The served context's archive holds the document, and the attempt's basis names it with its file. */
    @Test
    void shouldBindTheArchivesOutlineDocumentWhenTheContextIsServed() {
        OutlineDocument document = document("Release guide");
        ConversationTurn turn = ask("How do we release?");
        SandboxRun run = claim(kind(ConversationTurnFixtures.contexts(beans)));

        kind(ConversationTurnFixtures.contexts(beans)).context(run);

        assertThat(sources(turn.getId()))
                .containsExactly("OUTLINE_DOCUMENT " + document.getId() + " ARCHIVE outline_docs.json");
    }

    /** The review attempts hold the title of a reviewed document, and the attempt's basis names it with that file too. */
    @Test
    void shouldBindAReviewedDocumentOfTheReviewAttemptsWhenTheContextIsServed() {
        OutlineDocument document = document("Release guide");
        review(document);
        ConversationTurn turn = ask("How do we release?");
        TurnSandboxRunKind kind = kind(ConversationTurnFixtures.contexts(beans));

        kind.context(claim(kind));

        assertThat(sources(turn.getId()))
                .contains("OUTLINE_DOCUMENT " + document.getId() + " ARCHIVE review_attempts.json");
    }

    /**
     * A tombstone that commits after the build read the document and before the handoff binds it: the bind finds the
     * document gone and answers 503, so the loop asks again and the archive never leaves. No sandbox is revoked.
     */
    @Test
    void shouldRefuseTheContextWhenItsDocumentIsTombstonedDuringTheBuild() {
        OutlineDocument document = document("Release guide");
        ConversationTurn turn = ask("How do we release?");
        var contexts = spy(ConversationTurnFixtures.contexts(beans));
        doAnswer(call -> {
                    Object built = call.callRealMethod();
                    retention.tombstone(
                            outlineAccess
                                    .access(workspace.getId(), connection.getId())
                                    .orElseThrow(),
                            document.getDocumentId(),
                            Instant.now(),
                            null,
                            null,
                            EventSteps.untracked());
                    return built;
                })
                .when(contexts)
                .context(any());
        TurnSandboxRunKind kind = kind(contexts);
        SandboxRun run = claim(kind);

        assertThatThrownBy(() -> kind.context(run))
                .isInstanceOfSatisfying(
                        ErrorResponseException.class,
                        refused -> assertThat(refused.getStatusCode().value()).isEqualTo(503));
        assertThat(sources(turn.getId())).isEmpty();
        assertThat(sandboxState(run)).isNotEqualTo("DELETING");
    }

    /**
     * #5795: a tombstone revokes the sandbox of the turn that read the document, and leaves another account's turn
     * running.
     */
    @Test
    void shouldRevokeOnlyTheTurnThatReadTheDocumentWhenItIsTombstoned() {
        OutlineDocument document = document("Release guide");
        TurnSandboxRunKind kind = kind(ConversationTurnFixtures.contexts(beans));
        ask(conversation, "How do we release?");
        SandboxRun reader = claim(kind, conversation);
        kind.context(reader);
        User colleague =
                persistUser("outline-mate-" + UUID.randomUUID().toString().substring(0, 8));
        ensureMembership(workspace, colleague, Membership.WorkspaceRole.MEMBER);
        Conversation other = conversations.findOrCreateMain(workspace.getId(), accountId(colleague));
        ask(other, "What is due today?");
        SandboxRun bystander = claim(kind, other);

        retention.tombstone(
                outlineAccess.access(workspace.getId(), connection.getId()).orElseThrow(),
                document.getDocumentId(),
                Instant.now(),
                null,
                null,
                EventSteps.untracked());

        assertThat(sandboxState(reader)).isEqualTo("DELETING");
        assertThat(sandboxState(bystander)).isNotEqualTo("DELETING");
    }

    /**
     * #5795: a sync pass that tombstones three documents in a row never stops a turn that read none of them, also while
     * it revokes the reader of the first.
     */
    @Test
    void shouldKeepAnUnrelatedTurnRunningThroughThreeTombstonesInOnePass() {
        List<OutlineDocument> removed = List.of(document("First"), document("Second"), document("Third"));
        TurnSandboxRunKind kind = kind(ConversationTurnFixtures.contexts(beans));
        ask(conversation, "How do we release?");
        SandboxRun reader = claim(kind, conversation);
        kind.context(reader);
        Conversation other = colleagueConversation();
        ask(other, "What is due today?");
        SandboxRun bystander = claim(kind, other);

        for (OutlineDocument document : removed)
            retention.tombstone(
                    outlineAccess.access(workspace.getId(), connection.getId()).orElseThrow(),
                    document.getDocumentId(),
                    Instant.now(),
                    null,
                    null,
                    EventSteps.untracked());

        assertThat(sandboxState(reader)).isEqualTo("DELETING");
        assertThat(sandboxState(bystander)).isNotEqualTo("DELETING");
    }

    /**
     * #5795 N11: an earlier attempt of the account wrote an answer from the document, and a later turn of the account
     * runs without binding it. The erasure redacts the answer and revokes the account's conversations, so the later
     * turn, whose history may hold that answer, stops too. Another account's turn runs on.
     */
    @Test
    void shouldRevokeTheAccountWhoseAnswerDerivedFromAnErasedDocument() {
        OutlineDocument document = document("Release guide");
        ConversationTurn first = claims.claim(ask("How do we release?"));
        String prompt =
                paths.forTurn(workspace.getId(), first.getId(), ZoneOffset.UTC).prompt();
        transactions.executeWithoutResult(status -> assertThat(contextStore.bindSources(
                        workspace.getId(),
                        first.getId(),
                        List.of(new ConversationBasis.Source(
                                SourceKind.OUTLINE_DOCUMENT, document.getId(), "inputs/context/outline_docs.json"))))
                .isTrue());
        turns.end(
                workspace.getId(),
                first.getId(),
                first.getAttempt(),
                Objects.requireNonNull(first.getRunId()),
                new ConversationTurnService.Ending(
                        ConversationTurn.Status.DONE,
                        List.of(
                                ConversationLedgerFixtures.user(ConversationLedgerFixtures.piId(), prompt),
                                ConversationLedgerFixtures.toolCall(
                                        ConversationLedgerFixtures.piId(),
                                        "call-1",
                                        "read",
                                        JsonNodeFactory.instance
                                                .objectNode()
                                                .put("path", "inputs/context/outline_docs.json")),
                                ConversationLedgerFixtures.toolResult(
                                        ConversationLedgerFixtures.piId(), "call-1", "read", "Tag it.", false),
                                ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), "Tag it.")),
                        null));
        TurnSandboxRunKind kind = kind(ConversationTurnFixtures.contexts(beans));
        ask("And then?");
        SandboxRun later = claim(kind, conversation);
        Conversation other = colleagueConversation();
        ask(other, "What is due today?");
        SandboxRun bystander = claim(kind, other);

        retention.tombstone(
                outlineAccess.access(workspace.getId(), connection.getId()).orElseThrow(),
                document.getDocumentId(),
                Instant.now(),
                null,
                null,
                EventSteps.untracked());

        assertThat(sandboxState(later)).isEqualTo("DELETING");
        assertThat(sandboxState(bystander)).isNotEqualTo("DELETING");
    }

    /**
     * The Mentor erases the answers before Work deletes the documents, and it does not look again. So from the end of the
     * connection no attempt may read a document that is still stored.
     */
    @Test
    void shouldLetNoTurnReadAStoredDocumentOnceTheConnectionEnded() {
        OutlineDocument document = document("Release guide");
        review(document);
        TurnSandboxRunKind kind = kind(ConversationTurnFixtures.contexts(beans));
        Conversation other = colleagueConversation();
        var shared = document("Release checklist", other.getAccountId());
        ConversationTurn before = ask(other, "How do we release?");
        SandboxRun earlier = claim(kind, other);
        kind.context(earlier);
        assertThat(sources(before.getId()))
                .contains("OUTLINE_DOCUMENT " + shared.getId() + " ARCHIVE outline_docs.json");

        lifecycle.disconnect(
                connections.findById(connection.getId()).orElseThrow(),
                new Cause("DISCONNECT", "SYSTEM", "test", UUID.randomUUID().toString(), null),
                strategies.stream()
                        .filter(strategy -> IntegrationKind.OUTLINE.equals(strategy.kind()))
                        .findFirst()
                        .orElseThrow());
        ConversationTurn later = ask("How do we release?");
        kind.context(claim(kind));

        assertThat(documents.existsById(document.getId())).isTrue();
        assertThat(sandboxState(earlier)).isEqualTo("DELETING");
        assertThat(sources(later.getId()))
                .noneMatch(source -> Objects.requireNonNull(source).startsWith("OUTLINE_DOCUMENT"));
    }

    private void review(OutlineDocument document) {
        var work = reviews.work(
                workspace,
                "on-document",
                "docs.document",
                document.getId(),
                ReviewAudience.PERSONAL,
                connection.getId());
        reviews.result(work, conversation.getAccountId(), "The guide names each step.");
        // The review names whose work it read, so the attempts list it for this person.
        ReviewPeopleFixtures.author(jdbc, work.review().getId(), conversation.getAccountId());
    }

    private Conversation colleagueConversation() {
        User colleague =
                persistUser("outline-mate-" + UUID.randomUUID().toString().substring(0, 8));
        ensureMembership(workspace, colleague, Membership.WorkspaceRole.MEMBER);
        return conversations.findOrCreateMain(workspace.getId(), accountId(colleague));
    }

    private @Nullable String sandboxState(SandboxRun run) {
        return jdbc.queryForObject(
                "SELECT state FROM agent_sandbox WHERE id = ?",
                String.class,
                run.sandbox().id());
    }

    private TurnSandboxRunKind kind(ConversationTurnContexts contexts) {
        return new TurnSandboxRunKind(
                ConversationTurnStarts.admitting(beans, meters),
                beans.getBean(TurnRunsAdapter.class),
                runs,
                held,
                contexts,
                turnAccess,
                turns,
                beans.getBean(ConversationTurnCompletion.class),
                beans.getBean(ObjectMapper.class),
                meters);
    }

    private OutlineDocument document(String title) {
        return document(title, conversation.getAccountId());
    }

    private OutlineDocument document(String title, long reader) {
        var document = new OutlineDocument();
        document.setWorkspaceId(workspace.getId());
        document.setConnectionId(connection.getId());
        document.setDocumentId(UUID.randomUUID().toString());
        document.setCollectionId(UUID.randomUUID().toString());
        document.setTitle(title);
        document.setBodyMarkdown("Tag the release, then publish it.");
        return OutlineTestFixtures.listed(beans, connection, reader, document);
    }

    private ConversationTurn ask(String question) {
        return ask(conversation, question);
    }

    private ConversationTurn ask(Conversation in, String question) {
        return turns.submit(
                        workspace.getId(),
                        in.getId(),
                        new ConversationTurnService.Question(
                                ConversationTurn.Surface.APP,
                                question,
                                UUID.randomUUID().toString(),
                                null,
                                null))
                .turn();
    }

    private SandboxRun claim(TurnSandboxRunKind kind) {
        return claim(kind, conversation);
    }

    private SandboxRun claim(TurnSandboxRunKind kind, Conversation in) {
        var ensured =
                sandboxes.ensure(workspace.getId(), TurnRunsAdapter.subject(in.getId()), AgentSandboxKind.CONVERSATION);
        var sandbox = sandboxes
                .authenticate(
                        new SandboxJwt(
                                ensured.id(),
                                workspace.getId(),
                                ensured.subjectKey(),
                                "test",
                                Instant.now().plusSeconds(300)),
                        "127.0.0.1")
                .sandbox()
                .orElseThrow();
        var lease = sandboxes
                .lease(
                        sandbox,
                        Set.of(AgentRunKind.TURN),
                        () -> kind.beforeWrite(sandbox),
                        claimed -> kind.claimed(sandbox, claimed))
                .orElseThrow();
        return new SandboxRun(sandbox, lease.fence(), lease.kind(), lease.attempt());
    }

    private List<@Nullable String> sources(UUID turnId) {
        return jdbc.queryForList(
                "SELECT source_kind || ' ' || source_id || ' ' || via || ' ' || file FROM text_source"
                        + " WHERE workspace_id = ? AND turn_id = ?",
                String.class,
                workspace.getId(),
                turnId);
    }
}
