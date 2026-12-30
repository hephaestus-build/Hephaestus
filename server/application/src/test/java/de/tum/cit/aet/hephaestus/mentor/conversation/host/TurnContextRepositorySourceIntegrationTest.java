package de.tum.cit.aet.hephaestus.mentor.conversation.host;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptKeyFixtures;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptSigningKey;
import de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptTokenIssuer;
import de.tum.cit.aet.hephaestus.agentruns.attempt.SandboxJwt;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRun;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunAuthority;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunLease;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunsFixtures;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxKind;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxes;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.SandboxOwnerFixtures;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.TestSandboxes;
import de.tum.cit.aet.hephaestus.mentor.basis.SourceKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.Conversation;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationBasis;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationContextPathBuilder;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLedgerFixtures;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnService;
import de.tum.cit.aet.hephaestus.mentor.conversation.sandbox.TurnContextLoads;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.ConversationAccess;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.ConversationTurnAccess;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationTurnCompletion;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationTurnStarts;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.TurnRunsAdapter;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * #5277: a fetched document binds the repositories whose words it holds, and a load binds its repository at its commit,
 * each in the handoff that answers the call. That handoff marks the sandbox, which then serves no later run. Nothing
 * erases these rows on a repository's removal yet.
 */
class TurnContextRepositorySourceIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String ISSUE = "inputs/context/issue/4711.json";

    @Autowired
    private ApplicationContext beans;

    @Autowired
    private AgentRuns runs;

    @Autowired
    private ConversationTurnAccess turnAccess;

    @Autowired
    private ConversationTurnService turns;

    @Autowired
    private ConversationService conversations;

    @Autowired
    private ConversationBasis basis;

    @Autowired
    private ConversationContextPathBuilder paths;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private MeterRegistry meters;

    private TestSandboxes sandboxes;
    private ConversationTurns held;
    private Workspace workspace;
    private Conversation conversation;

    @BeforeEach
    void prepare() {
        String suffix = UUID.randomUUID().toString();
        var developer = persistUser("repo-ctx-" + suffix);
        workspace = createWorkspace("repo-ctx-" + suffix, "Repositories", "repo-org", AccountType.ORG, developer);
        conversation = conversations.findOrCreateMain(workspace.getId(), accountId(developer));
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

    /** The issue's repository and the repository of a related item both get a row, and the sandbox is marked. */
    @Test
    void shouldBindEveryRepositoryOfAFetchedDocumentAndMarkTheSandbox() {
        ConversationTurn turn = ask("What blocks my issue?");
        var contexts = fetching(Set.of(11L, 12L));
        SandboxRun run = claim(kind(contexts));

        controller(contexts).document(run, new TurnContextController.LoadRequest(ISSUE));

        assertThat(sources(turn.getId()))
                .containsExactlyInAnyOrder("REPOSITORY 11 FETCH  null", "REPOSITORY 12 FETCH  null");
        assertThat(carriesSource(run)).isTrue();
    }

    /** A document that holds no repository's words, such as a refused read, binds nothing and keeps the sandbox warm. */
    @Test
    void shouldNeitherBindNorMarkAFetchedDocumentThatHoldsNoRepository() {
        ConversationTurn turn = ask("What blocks my issue?");
        var contexts = fetching(Set.of());
        SandboxRun run = claim(kind(contexts));

        controller(contexts).document(run, new TurnContextController.LoadRequest(ISSUE));

        assertThat(sources(turn.getId())).isEmpty();
        assertThat(carriesSource(run)).isFalse();
    }

    /** What a fetched document names besides repositories binds too, each kind by its id, and marks no sandbox. */
    @Test
    void shouldBindTheWorkThatAFetchedDocumentNames() {
        ConversationTurn turn = ask("What did my last review say?");
        UUID result = UUID.randomUUID();
        UUID other = new UUID(result.getMostSignificantBits() ^ 1L, result.getLeastSignificantBits());
        UUID feedback = UUID.randomUUID();
        var contexts = fetching(List.of(
                new ConversationBasis.Source(SourceKind.PERSON, 41L, ISSUE),
                new ConversationBasis.Source(SourceKind.PERSON, 41L, ISSUE),
                new ConversationBasis.Source(SourceKind.CHAT_THREAD, 42L, ISSUE),
                ConversationBasis.Source.of(SourceKind.RESULT, result, ISSUE),
                ConversationBasis.Source.of(SourceKind.RESULT, other, ISSUE),
                ConversationBasis.Source.of(SourceKind.FEEDBACK, feedback, ISSUE)));
        SandboxRun run = claim(kind(contexts));

        controller(contexts).document(run, new TurnContextController.LoadRequest(ISSUE));

        assertThat(sources(turn.getId()))
                .containsExactlyInAnyOrder(
                        "PERSON 41 FETCH  null",
                        "CHAT_THREAD 42 FETCH  null",
                        "RESULT " + result + " FETCH  null",
                        "RESULT " + other + " FETCH  null",
                        "FEEDBACK " + feedback + " FETCH  null");
        assertThat(carriesSource(run)).isFalse();
    }

    /** The last handoff of a load binds the repository at the loaded commit; a second load keeps the first commit. */
    @Test
    void shouldBindALoadedRepositoryAtTheCommitOfItsFirstLoad() {
        ConversationTurn turn = ask("Explain the build.");
        var contexts = ConversationTurnFixtures.contexts(beans);
        SandboxRun run = claim(kind(contexts));

        held.write(run, false, true, attempt -> {
            contexts.bindLoad(attempt, 21L, "c0ffee0000000000000000000000000000000001");
            return Boolean.TRUE;
        });
        held.write(run, false, true, attempt -> {
            contexts.bindLoad(attempt, 21L, "c0ffee0000000000000000000000000000000002");
            return Boolean.TRUE;
        });

        assertThat(sources(turn.getId()))
                .containsExactly("REPOSITORY 21 LOAD  c0ffee0000000000000000000000000000000001");
        assertThat(carriesSource(run)).isTrue();
    }

    /**
     * Whatever the attempt's end, the sandbox that received a repository's content serves no later run: the next claim
     * takes it back, and the next turn waits for a new sandbox.
     */
    @ParameterizedTest
    @EnumSource(
            value = ConversationTurn.Status.class,
            names = {"DONE", "FAILED"})
    void shouldServeNoLaterRunInTheSandboxOfAFetchWhateverTheAttemptsEnd(ConversationTurn.Status end) {
        ConversationTurn turn = ask("What blocks my issue?");
        var contexts = fetching(Set.of(11L));
        TurnSandboxRunKind kind = kind(contexts);
        SandboxRun run = claim(kind);
        controller(contexts).document(run, new TurnContextController.LoadRequest(ISSUE));
        end(turn, run, end);
        ask("And now?");

        assertThat(lease(kind, run.sandbox())).isEmpty();

        assertThat(sandboxes.isLive(run.sandbox())).isFalse();
    }

    /**
     * A lost lease: the attempt never ends, and the driver pulls again from the same sandbox. The mark alone decides,
     * so the claim takes the sandbox back.
     */
    @Test
    void shouldServeNoLaterRunInTheSandboxOfAFetchWhoseAttemptNeverEnded() {
        ask("What blocks my issue?");
        var contexts = fetching(Set.of(11L));
        TurnSandboxRunKind kind = kind(contexts);
        SandboxRun run = claim(kind);
        controller(contexts).document(run, new TurnContextController.LoadRequest(ISSUE));

        assertThat(lease(kind, run.sandbox())).isEmpty();

        assertThat(sandboxes.isLive(run.sandbox())).isFalse();
    }

    /**
     * Two fetch handoffs of one attempt at once: each takes the sandbox row exclusively from the start, so neither waits
     * on the other's shared lock. Both bind their repositories, and the sandbox is marked.
     */
    @Test
    void shouldBindTwoParallelFetchesWithoutADeadlock() throws Exception {
        ConversationTurn turn = ask("What blocks my issues?");
        var contexts = fetching(Set.of(31L, 32L));
        SandboxRun run = claim(kind(contexts));
        var controller = controller(contexts);
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            List<Future<?>> fetches = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                fetches.add(pool.submit(() -> {
                    start.await();
                    return controller.document(run, new TurnContextController.LoadRequest(ISSUE));
                }));
            }
            start.countDown();
            for (Future<?> fetch : fetches) fetch.get(30, TimeUnit.SECONDS);
        }

        assertThat(sources(turn.getId()))
                .containsExactlyInAnyOrder("REPOSITORY 31 FETCH  null", "REPOSITORY 32 FETCH  null");
        assertThat(carriesSource(run)).isTrue();
    }

    /**
     * N1: these rows change no outcome yet. A basis whose repository is gone is not lost, so the attempt's end still
     * stores its answer; a later unit erases on the repository's removal.
     */
    @Test
    void shouldNotTreatABasisAsLostWhenItsBoundRepositoryIsGone() {
        ConversationTurn turn = ask("What blocks my issue?");
        var contexts = fetching(Set.of(Long.MAX_VALUE));
        SandboxRun run = claim(kind(contexts));
        controller(contexts).document(run, new TurnContextController.LoadRequest(ISSUE));
        UUID attemptBasis = Objects.requireNonNull(
                jdbc.queryForObject("SELECT basis_id FROM conversation_turn WHERE id = ?", UUID.class, turn.getId()));

        Boolean lost =
                transactions.execute(status -> basis.lostSource(workspace.getId(), turn.getAccountId(), attemptBasis));
        assertThat(lost).isFalse();
    }

    private ConversationTurnContexts fetching(Set<Long> repositories) {
        return fetching(repositories.stream()
                .map(id -> new ConversationBasis.Source(SourceKind.REPOSITORY, id, ISSUE))
                .toList());
    }

    private ConversationTurnContexts fetching(List<ConversationBasis.Source> sources) {
        var contexts = spy(ConversationTurnFixtures.contexts(beans));
        doReturn(Optional.of(new ConversationTurnContexts.Fetched("{\"issue\":{}}", sources)))
                .when(contexts)
                .document(any(), anyString());
        return contexts;
    }

    private TurnContextController controller(ConversationTurnContexts contexts) {
        return new TurnContextController(contexts, held, mock(TurnContextLoads.class), mock(AgentRunAuthority.class));
    }

    private void end(ConversationTurn turn, SandboxRun run, ConversationTurn.Status status) {
        var attempt = held.held(run, true);
        String prompt =
                paths.forTurn(workspace.getId(), turn.getId(), ZoneOffset.UTC).prompt();
        boolean done = status == ConversationTurn.Status.DONE;
        turns.end(
                workspace.getId(),
                turn.getId(),
                attempt.attempt(),
                attempt.runId(),
                new ConversationTurnService.Ending(
                        status,
                        done
                                ? List.of(
                                        ConversationLedgerFixtures.user(ConversationLedgerFixtures.piId(), prompt),
                                        ConversationLedgerFixtures.answer(
                                                ConversationLedgerFixtures.piId(), "Issue 12 blocks it."))
                                : List.of(),
                        done ? null : "host_error"));
    }

    private @Nullable Boolean carriesSource(SandboxRun run) {
        return jdbc.queryForObject(
                "SELECT carries_source FROM agent_sandbox WHERE id = ?",
                Boolean.class,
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

    private ConversationTurn ask(String question) {
        return turns.submit(
                        workspace.getId(),
                        conversation.getId(),
                        new ConversationTurnService.Question(
                                ConversationTurn.Surface.APP,
                                question,
                                UUID.randomUUID().toString(),
                                null,
                                null))
                .turn();
    }

    private SandboxRun claim(TurnSandboxRunKind kind) {
        var ensured = sandboxes.ensure(
                workspace.getId(), TurnRunsAdapter.subject(conversation.getId()), AgentSandboxKind.CONVERSATION);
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
        var lease = lease(kind, sandbox).orElseThrow();
        return new SandboxRun(sandbox, lease.fence(), lease.kind(), lease.attempt());
    }

    private Optional<AgentRunLease> lease(TurnSandboxRunKind kind, AgentSandboxes.LiveSandbox sandbox) {
        return sandboxes.lease(
                sandbox,
                Set.of(AgentRunKind.TURN),
                () -> kind.beforeWrite(sandbox),
                claimed -> kind.claimed(sandbox, claimed));
    }

    private List<@Nullable String> sources(UUID turnId) {
        return jdbc.queryForList(
                "SELECT source_kind || ' ' || source_id || ' ' || via || ' ' || file || ' '"
                        + " || COALESCE(source_revision, 'null') FROM text_source"
                        + " WHERE workspace_id = ? AND turn_id = ?",
                String.class,
                workspace.getId(),
                turnId);
    }
}
