package de.tum.cit.aet.hephaestus.mentor.feedback.thread;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataBundles;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.StillMatchingErasure;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.delivery.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.delivery.action.ActionResult;
import de.tum.cit.aet.hephaestus.delivery.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreBarrier;
import de.tum.cit.aet.hephaestus.delivery.action.thread.ThreadMessageAdapter;
import de.tum.cit.aet.hephaestus.delivery.action.thread.ThreadMessages;
import de.tum.cit.aet.hephaestus.delivery.adapter.ActionPersonDataCatalog;
import de.tum.cit.aet.hephaestus.delivery.contract.MessageOwner;
import de.tum.cit.aet.hephaestus.delivery.contract.Messages;
import de.tum.cit.aet.hephaestus.delivery.spi.CommentTarget;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.ThreadChange;
import de.tum.cit.aet.hephaestus.delivery.spi.ThreadResolutionWriter;
import de.tum.cit.aet.hephaestus.mentor.adapter.FeedbackThreadStateRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackBasisRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopy;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackVisibilityService;
import de.tum.cit.aet.hephaestus.mentor.feedback.TextSource;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.FeedbackTargetResolver;
import de.tum.cit.aet.hephaestus.mentor.feedback.metrics.FeedbackMetrics;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.result.Standing;
import de.tum.cit.aet.hephaestus.reviews.result.ThreadEvidence;
import de.tum.cit.aet.hephaestus.reviews.review.AbstractResultAdmissionIntegrationTest;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.TeamReviewRows;
import de.tum.cit.aet.hephaestus.reviews.review.report.ProblemComparison;
import de.tum.cit.aet.hephaestus.reviews.spi.CapturedTextProbe;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationProof;
import de.tum.cit.aet.hephaestus.reviews.spi.CitationVerificationStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.HostCoverage;
import de.tum.cit.aet.hephaestus.reviews.spi.IntroducedBasis;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ProcessingStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkChanged;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.Severity;
import de.tum.cit.aet.hephaestus.testconfig.FeedbackTestMarkers;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ReviewHistoryStartRows;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.contract.Evidence;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.work.spi.ReviewThreadChangedEvent;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * A thread on the work follows the problems its note cites: the seal's problem lineage resolves it when all of them are
 * No longer present and reopens it when one comes back, and a person's change hands it to people for good.
 */
class FeedbackThreadResolutionIntegrationTest extends AbstractResultAdmissionIntegrationTest {
    private static final String CHANGED = "changed();";
    private static final String OTHER = "other();";
    private static final String PERSON = "999";

    @Autowired
    ReviewIntegrationData data;

    @Autowired
    ReviewAdmissionData admissions;

    @Autowired
    ResultStore store;

    @Autowired
    ResultRepository results;

    @Autowired
    FeedbackRepository feedback;

    @Autowired
    FeedbackCopyRepository copies;

    @Autowired
    FeedbackBasisRepository basis;

    @Autowired
    FeedbackThreadResolutionRepository resolutions;

    @Autowired
    FeedbackVisibilityService visibility;

    @Autowired
    FeedbackThreadResolver resolver;

    @Autowired
    FeedbackThreadEvidence threadEvidence;

    @Autowired
    FeedbackThreadStateRepository threadStates;

    @Autowired
    PlatformTransactionManager transactionManager;

    // The steps of this test answer permission and the data hold from mocks. The seal keeps the real authorization,
    // and the scenario's account has no provider identity, which the real fence needs; the send's tests cover it.
    private final EvidenceAuthorization evidence = mock(EvidenceAuthorization.class);
    private final Removals removals = mock(Removals.class);

    @Autowired
    ActionExecutor executor;

    @Autowired
    RestoreBarrier barrier;

    @Autowired
    ApplicationContext context;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    JdbcClient jdbcClient;

    @Autowired
    ThreadEvidence lineage;

    @Autowired
    ObjectMapper mapper;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    ApplicationEventPublisher events;

    @Autowired
    AccountRepository accounts;

    @Autowired
    IdentityProviderRepository identityProviders;

    @Autowired
    ActionPersonDataCatalog personData;

    @Autowired
    WorkspaceLifecycleService lifecycle;

    @Autowired
    ThreadMessages messages;

    @Autowired
    ItemIndexService items;

    @Autowired
    MeetingTransactions meetings;

    @Autowired
    PersonDataService erasure;

    @Autowired
    Removals realRemovals;

    /** Where the work is when the write starts. */
    private static final CommentTarget.Place NOW =
            new CommentTarget.Place("https://example.test", "octo/renamed#1", 42L, null, null);

    private final ActiveConnections sources = mock(ActiveConnections.class);
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final Threads provider = new Threads();
    private final FeedbackTargetResolver targets = mock(FeedbackTargetResolver.class);
    private CommentTarget target;
    private ReviewIntegrationData.Scenario scenario;
    private long developer;
    private ThreadMessageAdapter adapter;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        developer = Objects.requireNonNull(scenario.account().getId());
        when(custody.find(anyLong(), anyList()))
                .thenAnswer(call -> new HistoryCustody(true, false, List.of(), List.of(), call.getArgument(1)));
        when(removals.holdForAccount(anyLong(), eq(Removals.AccountWrite.CONTENT)))
                .thenReturn(true);
        when(evidence.permitsAll(anyLong(), anyCollection(), any()))
                .thenAnswer(call -> call.<Collection<ResultFacts>>getArgument(1).stream()
                        .map(facts -> facts.id())
                        .collect(Collectors.toSet()));
        target = new CommentTarget(
                new ItemRef(
                        scenario.workspace().getId(),
                        scenario.item().getId(),
                        new ItemKind("scm.pull_request"),
                        42L,
                        null,
                        null),
                new WorkspaceConnectionRef(
                        IntegrationKind.GITHUB, scenario.workspace().getId(), "https://example.test", 1L),
                new ItemVersion("v1", null));
        when(targets.resolveExisting(any())).thenAnswer(call -> target.at(NOW));
        var work = mock(Evidence.class);
        when(work.place(scenario.workspace().getId(), scenario.item().getId(), "v1", null))
                .thenAnswer(call -> Optional.of(new Evidence.Place(
                        target.integration().kind().name(),
                        NOW.serverUrl(),
                        NOW.subject(),
                        NOW.nativeId(),
                        null,
                        null)));
        // A proxy applies the steps' own transaction boundaries, as the bean's proxy does.
        var proxy = new ProxyFactory(new FeedbackThreadSteps(
                items,
                messages,
                resolutions,
                copies,
                feedback,
                new FeedbackThreadPermission(resolutions, lineage, visibility, basis, evidence, threadEvidence),
                removals,
                threadStates,
                new FeedbackThreadMeters(registry),
                Clock.systemUTC()));
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(new TransactionInterceptor(
                (TransactionManager) transactionManager, new AnnotationTransactionAttributeSource()));
        when(sources.findActive(anyLong(), any()))
                .thenAnswer(call -> Optional.of(
                        connection(1L, NOW.serverUrl(), target.integration().providerAccountId())));
        adapter = new ThreadMessageAdapter(
                messages,
                new FeedbackThreadResolutionService((FeedbackThreadSteps) proxy.getProxy(), targets, work),
                List.of(provider),
                sources,
                mapper);
    }

    @Test
    void shouldResolveAThreadWhenItsProblemIsNoLongerPresentAndReopenItWhenTheProblemComesBack() {
        var first = sealed("v1", 30, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        String thread = note(first, problems(first));

        sealed("v2", 20, ResultOutcome.MET, c -> withProblems(c, List.of()), cited -> CapturedTextProbe.Presence.GONE);
        var resolving = resolution(thread);
        assertThat(resolving.isResolved()).isTrue();
        assertThat(resolving.getState()).isEqualTo(FeedbackThreadResolutionState.PENDING);
        assertThat(run(resolving)).containsInstanceOf(ActionResult.Done.class);
        assertThat(provider.threads).containsEntry(thread, true);
        assertThat(provider.place).isEqualTo(NOW.subject());
        var resolved = resolution(thread);
        assertThat(resolved.getState()).isEqualTo(FeedbackThreadResolutionState.DONE);
        assertThat(resolved.getActor()).isEqualTo(Threads.BOT);
        // GitHub reopens when the problem comes back, so the resolved note keeps standing as advice.
        assertThat(copies.findClosedAsFixed(scenario.workspace().getId(), List.of(copyOf(thread))))
                .isEmpty();

        // The thread event that the resolve causes names the bot: it is Hephaestus's own, so people keep nothing.
        changed(thread, true, Threads.BOT);
        assertThat(humanControlled(thread)).isFalse();

        // The problem is back: the next review finds it again as New.
        sealed("v3", 10, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        var reopening = resolution(thread);
        assertThat(reopening.isResolved()).isFalse();
        assertThat(reopening.getState()).isEqualTo(FeedbackThreadResolutionState.PENDING);
        assertThat(run(reopening)).containsInstanceOf(ActionResult.Done.class);
        assertThat(provider.threads).containsEntry(thread, false);
        assertThat(provider.changes).containsExactly(thread, thread);
    }

    /** With a personal token the actor is a person. Their data request finds it also after they removed the link. */
    @Test
    void shouldExportAndClearTheActorOfARemovedLinkAndOfNobodyElse() {
        var first = sealed("v1", 30, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        String thread = note(first, problems(first));
        sealed("v2", 20, ResultOutcome.MET, c -> withProblems(c, List.of()), cited -> CapturedTextProbe.Presence.GONE);
        assertThat(run(resolution(thread))).containsInstanceOf(ActionResult.Done.class);
        long tokenOwner = linked(IdentityProviderType.GITHUB, Threads.BOT);
        long sameKeyOnGitLab = linked(IdentityProviderType.GITLAB, Threads.BOT);
        long otherKey = linked(IdentityProviderType.GITHUB, PERSON);
        jdbc.update("UPDATE identity SET disabled_at = now() WHERE account_id = ?", tokenOwner);
        var actors = personData.contributors().stream()
                .filter(store -> store.store().equals("feedback_thread_resolution_actor"))
                .findFirst()
                .orElseThrow();

        assertThat(eraseActors(actors, sameKeyOnGitLab)).isZero();
        assertThat(eraseActors(actors, otherKey)).isZero();
        assertThat(resolution(thread).getActor()).isEqualTo(Threads.BOT);

        var scope = new PersonScope(tokenOwner, List.of(), List.of());
        assertThat(PersonDataBundles.records(actors, actors.select(scope), scope))
                .singleElement()
                .satisfies(row -> assertThat(row.path("actor").asString()).isEqualTo(Threads.BOT));
        var frozen = actors.select(scope);
        var matching = (StillMatchingErasure) actors;
        assertThat(matching.reapplyOnRetry()).isTrue();
        jdbc.update(
                "UPDATE thread_message SET actor=? WHERE workspace_id=? AND id=?",
                PERSON,
                scenario.workspace().getId(),
                resolution(thread).getId());
        assertThat(transactions.<Long>execute(status -> matching.eraseStillMatching(frozen, scope)))
                .isEqualTo(0L);
        assertThat(resolution(thread).getActor()).isEqualTo(PERSON);
        jdbc.update(
                "UPDATE thread_message SET actor=? WHERE workspace_id=? AND id=?",
                Threads.BOT,
                scenario.workspace().getId(),
                resolution(thread).getId());
        assertThat(transactions.<Long>execute(status -> matching.eraseStillMatching(frozen, scope)))
                .isEqualTo(1L);
        assertThat(resolution(thread).getActor()).isNull();
        assertThat(resolution(thread).isResolved()).isTrue();
    }

    private long eraseActors(PersonDataContributor actors, long account) {
        var scope = new PersonScope(account, List.of(), List.of());
        return Objects.requireNonNull(transactions.execute(status -> actors.erase(actors.select(scope), scope)));
    }

    /** A new account with one link, at a provider address of its own. */
    private long linked(IdentityProviderType type, String key) {
        long account =
                Objects.requireNonNull(accounts.save(new Account("Token owner")).getId());
        var at =
                identityProviders.saveAndFlush(new IdentityProvider(type, "https://" + UUID.randomUUID() + ".example"));
        jdbc.update("""
                INSERT INTO identity(account_id,provider_id,provider_user_key,linked_at,linked_via)
                VALUES (?,?,?,now(),'MANUAL')
                """, account, at.getId(), key);
        return account;
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldOrderAThreadWriteAndAccountErasure(boolean erasureFirst) {
        var first = sealed("a1", 30, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        String thread = note(first, problems(first));
        sealed("a2", 20, ResultOutcome.MET, c -> withProblems(c, List.of()), cited -> CapturedTextProbe.Presence.GONE);
        var pending = resolution(thread);
        var providerRow = identityProviders.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITHUB, "https://" + UUID.randomUUID() + ".example"));
        jdbc.update(
                "INSERT INTO identity(account_id,provider_id,provider_user_key,linked_at,linked_via)"
                        + " VALUES (?,?,?,now(),'MANUAL')",
                developer,
                providerRow.getId(),
                PERSON);
        when(removals.holdForAccount(developer, Removals.AccountWrite.CONTENT)).thenAnswer(call -> {
            assertThat(jdbc.queryForObject("""
                            SELECT count(*) FROM pg_locks WHERE pid=pg_backend_pid()
                            AND relation IN ('feedback_thread_resolution'::regclass,'thread_message'::regclass)
                            AND mode='RowShareLock'
                            """, Long.class))
                    .as("no thread lock before the person")
                    .isZero();
            return realRemovals.holdForAccount(developer, Removals.AccountWrite.CONTENT);
        });
        var remove = Tx.stopping(
                () -> {
                    var request = transactions.execute(status -> erasure.admitAccountErasure(developer));
                    return Objects.requireNonNull(request);
                },
                "SELECT status FROM account WHERE id=? FOR NO KEY UPDATE");
        var write = Tx.stopping(() -> run(pending), "FROM account WHERE id=? FOR SHARE");
        var outcome = erasureFirst
                ? meetings.meet(remove, Tx.running(write.work()))
                : meetings.meet(write, Tx.running(remove.work()));
        assertThat(outcome.secondWaited()).isTrue();
        assertThat(provider.changes).hasSize(erasureFirst ? 0 : 1);
    }

    private static ActiveConnection connection(long id, String serverUrl, @Nullable String providerAccountId) {
        return ActiveConnectionFixtures.withProviderAccountId(
                ActiveConnectionFixtures.gitHubToken(id, serverUrl), providerAccountId);
    }

    @Test
    void shouldEraseThePairedMessageWhenTheWorkspaceGoes() {
        var first = sealed("w1", 30, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        String thread = note(first, problems(first));
        sealed("w2", 20, ResultOutcome.MET, c -> withProblems(c, List.of()), cited -> CapturedTextProbe.Presence.GONE);
        var pending = resolution(thread);
        long workspace = scenario.workspace().getId();
        // A restore can bring back a workspace with a pending action. Run the entire workspace purge.
        assertThat(lifecycle.purgeAgain(workspace)).isTrue();
        for (String table : List.of("thread_message", "feedback_thread_resolution")) {
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM " + table + " WHERE workspace_id=? AND id=?",
                            Long.class,
                            workspace,
                            pending.getId()))
                    .as(table)
                    .isZero();
        }
    }

    @ParameterizedTest
    @CsvSource({"true,true", "false,false", "false,true"})
    void shouldChangeAnUpgradedDoneThreadOnlyWhenTheNextDecisionDiffers(boolean resolved, boolean confirmed) {
        var first = sealed("u1", 30, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        String thread = note(first, problems(first));
        sealed("u2", 20, ResultOutcome.MET, c -> withProblems(c, List.of()), cited -> CapturedTextProbe.Presence.GONE);
        assertThat(run(resolution(thread))).containsInstanceOf(ActionResult.Done.class);
        long workspace = scenario.workspace().getId();
        var old = resolution(thread);
        if (!resolved && confirmed) jdbc.update("""
                UPDATE thread_message SET wanted=false,seen=false,resolve_written=false
                WHERE workspace_id=? AND id=?
                """, workspace, old.getId());
        if (!confirmed) jdbc.update("""
                UPDATE thread_message SET wanted=NULL,seen=NULL,actor=NULL,resolve_written=false
                WHERE workspace_id=? AND id=?
                """, workspace, old.getId());
        transactions.executeWithoutResult(status -> {
            var row = resolutions.lockById(old.getId(), workspace).orElseThrow();
            assertThat(messages.want(workspace, row.getId(), developer, resolved, false))
                    .isEqualTo(Messages.Threads.Change.UNCHANGED);
            assertThat(messages.want(workspace, row.getId(), developer, !resolved, false))
                    .isEqualTo(Messages.Threads.Change.NEW);
            assertThat(messages.want(workspace, row.getId(), developer, !resolved, false))
                    .isEqualTo(Messages.Threads.Change.WAITING);
        });
        assertThat(resolution(thread).getGeneration()).isEqualTo(old.getGeneration() + 1);
        assertThat(resolution(thread).isResolved()).isEqualTo(!resolved);
    }

    @ParameterizedTest
    @CsvSource({"false,false", "false,true", "true,false"})
    void shouldPlanAgainWhenAnotherRevisionOwnsTheSamePendingChange(boolean earlierWrite, boolean shortLease) {
        var first = sealed("m1", 30, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        String thread = note(first, problems(first));
        sealed("m2", 20, ResultOutcome.MET, c -> withProblems(c, List.of()), cited -> CapturedTextProbe.Presence.GONE);
        long workspace = scenario.workspace().getId();
        var pending = resolution(thread);
        var original = copies.findByIdAndWorkspaceId(copyOf(thread), workspace).orElseThrow();
        String lane = "feedback-thread:" + pending.getId();
        if (earlierWrite) {
            provider.loseAnswer = true;
            assertThat(run(pending)).containsInstanceOf(ActionResult.Reread.class);
            provider.reads.clear();
            provider.writtenCopies.clear();
        }
        var before = resolution(thread);
        provider.duringActor = () -> {
            var replacement =
                    postNote(first, problems(first), thread, Objects.requireNonNull(original.getExternalRef()));
            transactions.executeWithoutResult(status -> {
                var row = resolutions.lockById(pending.getId(), workspace).orElseThrow();
                assertThat(messages.want(workspace, row.getId(), developer, true, false))
                        .isEqualTo(Messages.Threads.Change.WAITING);
                row.follow(replacement, Instant.now());
            });
            if (shortLease) shortenLease(workspace, lane);
        };

        if (shortLease) {
            assertThat(run(pending)).containsInstanceOf(ActionResult.Abandoned.class);
            ActionTestSupport.expireLease(jdbc, lane);
        } else {
            assertThat(run(pending)).containsInstanceOf(ActionResult.Defer.class);
        }
        assertThat(resolution(thread)).isEqualTo(before);
        assertThat(jdbc.queryForObject("""
                SELECT write_started_at IS NOT NULL FROM agent_action
                WHERE workspace_id=? AND lane_key=? AND ended_at IS NULL
                """, Boolean.class, workspace, lane)).isEqualTo(earlierWrite);
        assertThat(provider.writtenCopies).isEmpty();
        var current =
                resolutions.findByIdAndWorkspaceId(pending.getId(), workspace).orElseThrow();
        assertThat(current.getCopyId()).isNotEqualTo(original.getId());
        assertThat(run(pending)).containsInstanceOf(ActionResult.Done.class);
        assertThat(provider.writtenCopies).containsExactly(current.getCopyId());
        assertThat(provider.reads).containsExactly(thread);
        assertThat(provider.changes).containsExactly(thread);
    }

    @ParameterizedTest
    @ValueSource(strings = {"connection", "server", "account"})
    void shouldRetryBeforeTheFenceWhenTheConnectionNoLongerMatches(String mismatch) {
        var first = sealed("c1", 30, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        String thread = note(first, problems(first));
        sealed("c2", 20, ResultOutcome.MET, c -> withProblems(c, List.of()), cited -> CapturedTextProbe.Presence.GONE);
        var now = switch (mismatch) {
            case "connection" ->
                connection(2L, NOW.serverUrl(), target.integration().providerAccountId());
            case "server" ->
                connection(1L, "https://other.test", target.integration().providerAccountId());
            case "account" -> connection(1L, NOW.serverUrl(), "another account");
            default -> throw new AssertionError(mismatch);
        };
        when(sources.findActive(anyLong(), any())).thenReturn(Optional.of(now));
        var pending = resolution(thread);
        assertThat(run(pending)).containsInstanceOf(ActionResult.Retry.class);
        assertThat(resolution(thread)).isEqualTo(pending);
        assertThat(provider.writtenCopies).isEmpty();
    }

    @Test
    void shouldReadAgainWithoutWritingWhenTheConnectionChangesAfterTheFence() {
        var first = sealed("c1", 30, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        String thread = note(first, problems(first));
        sealed("c2", 20, ResultOutcome.MET, c -> withProblems(c, List.of()), cited -> CapturedTextProbe.Presence.GONE);
        when(sources.findActive(anyLong(), any()))
                .thenReturn(
                        Optional.of(connection(
                                1L, NOW.serverUrl(), target.integration().providerAccountId())),
                        Optional.of(connection(
                                2L, NOW.serverUrl(), target.integration().providerAccountId())));
        assertThat(run(resolution(thread))).containsInstanceOf(ActionResult.Reread.class);
        assertThat(resolution(thread).getActor()).isEqualTo(Threads.BOT);
        assertThat(resolution(thread).getState()).isEqualTo(FeedbackThreadResolutionState.PENDING);
        assertThat(provider.writtenCopies).isEmpty();
    }

    @Test
    void shouldRefreshThePlaceWithoutPinningTheWorkAgainAfterTheFence() {
        var first = sealed("f1", 30, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        String thread = note(first, problems(first));
        sealed("f2", 20, ResultOutcome.MET, c -> withProblems(c, List.of()), cited -> CapturedTextProbe.Presence.GONE);
        when(targets.resolveExisting(any()))
                .thenReturn(
                        target.at(new CommentTarget.Place(NOW.serverUrl(), "octo/old#1", NOW.nativeId(), null, null)))
                .thenThrow(new IllegalStateException("The source cannot pin the work again"));
        assertThat(run(resolution(thread))).containsInstanceOf(ActionResult.Done.class);
        assertThat(provider.place).isEqualTo(NOW.subject());
        assertThat(provider.changes).containsExactly(thread);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldAbandonAShortLeaseAndKeepAnyEarlierWriteForReadback(boolean earlierWrite) {
        var first = sealed("l1", 30, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        String thread = note(first, problems(first));
        sealed("l2", 20, ResultOutcome.MET, c -> withProblems(c, List.of()), cited -> CapturedTextProbe.Presence.GONE);
        var pending = resolution(thread);
        long workspace = scenario.workspace().getId();
        String lane = "feedback-thread:" + pending.getId();
        if (earlierWrite) {
            provider.loseAnswer = true;
            assertThat(run(pending)).containsInstanceOf(ActionResult.Reread.class);
        }
        provider.duringActor = () -> shortenLease(workspace, lane);

        assertThat(run(pending)).containsInstanceOf(ActionResult.Abandoned.class);
        assertThat(resolution(thread).getState()).isEqualTo(FeedbackThreadResolutionState.PENDING);
        assertThat(jdbc.queryForObject("""
                SELECT write_started_at IS NOT NULL FROM agent_action
                WHERE workspace_id=? AND lane_key=? AND state='EXECUTING'
                """, Boolean.class, workspace, lane)).isEqualTo(earlierWrite);
        assertThat(provider.changes).hasSize(earlierWrite ? 1 : 0);

        ActionTestSupport.expireLease(jdbc, lane);
        assertThat(run(pending)).containsInstanceOf(ActionResult.Done.class);
        assertThat(provider.changes).containsExactly(thread);
    }

    private void shortenLease(long workspace, String lane) {
        assertThat(jdbc.update("""
                UPDATE agent_action SET leased_until=clock_timestamp()+interval '20 seconds'
                WHERE workspace_id=? AND lane_key=? AND state='EXECUTING'
                """, workspace, lane)).isOne();
    }

    @Test
    void shouldCountOnlyTheCommittedRefusalAfterAShortLease() {
        var first = sealed("s1", 30, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        String thread = note(first, problems(first));
        sealed("s2", 20, ResultOutcome.MET, c -> withProblems(c, List.of()), cited -> CapturedTextProbe.Presence.GONE);
        long workspace = scenario.workspace().getId();
        var pending = resolution(thread);
        String lane = "feedback-thread:" + pending.getId();
        var stops = registry.counter(
                FeedbackMetrics.FEEDBACK_THREAD_CHANGES, "direction", "resolve", "outcome", "person_suppressed");
        when(removals.holdForAccount(developer, Removals.AccountWrite.CONTENT)).thenReturn(false);
        provider.duringActor = () -> shortenLease(workspace, lane);

        assertThat(run(pending)).containsInstanceOf(ActionResult.Abandoned.class);
        assertThat(resolution(thread)).isEqualTo(pending);
        assertThat(stops.count()).isZero();

        ActionTestSupport.expireLease(jdbc, lane);
        assertThat(run(pending)).containsInstanceOf(ActionResult.Cancelled.class);
        assertThat(resolution(thread).getStopReason()).isEqualTo(FeedbackThreadStopReason.PERSON_SUPPRESSED);
        assertThat(stops.count()).isEqualTo(1);
        assertThat(provider.writtenCopies).isEmpty();
    }

    @Test
    void shouldReadBackAWriteWhoseAnswerWasLost() {
        var first = sealed("c1", 30, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        String thread = note(first, problems(first));
        sealed("c2", 20, ResultOutcome.MET, c -> withProblems(c, List.of()), cited -> CapturedTextProbe.Presence.GONE);
        provider.loseAnswer = true;
        assertThat(run(resolution(thread))).containsInstanceOf(ActionResult.Reread.class);
        assertThat(resolution(thread).getState()).isEqualTo(FeedbackThreadResolutionState.PENDING);
        provider.reads.clear();
        assertThat(run(resolution(thread))).containsInstanceOf(ActionResult.Done.class);
        assertThat(provider.reads).containsExactly(thread);
        assertThat(provider.changes).containsExactly(thread);
    }

    /** The start limits what a review reads, not which note it closes. */
    @Test
    void shouldResolveAThreadOfAReviewFromBeforeTheHistoryStart() {
        var first = sealed("v1", 30, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        String thread = note(first, problems(first));
        ReviewHistoryStartRows.set(jdbc, Instant.now());

        sealed("v2", 20, ResultOutcome.MET, c -> withProblems(c, List.of()), cited -> CapturedTextProbe.Presence.GONE);

        var resolving = resolution(thread);
        assertThat(resolving.isResolved()).isTrue();
        assertThat(run(resolving)).containsInstanceOf(ActionResult.Done.class);
        assertThat(provider.threads).containsEntry(thread, true);
    }

    @Test
    void shouldResolveANoteThatCitesTwoProblemsOnlyWhenBothAreNoLongerPresent() {
        var first = sealed(
                "m1",
                30,
                ResultOutcome.NOT_MET,
                c -> withProblems(c, List.of(problem(0, "problem-1", CHANGED), problem(1, "problem-2", OTHER))),
                CapturedTextProbe.NONE);
        String thread = note(first, problems(first));

        // One problem is gone, the other is still there: the thread stays open.
        sealed(
                "m2",
                20,
                ResultOutcome.NOT_MET,
                c -> withProblems(c, List.of(problem(0, "problem-2", OTHER))),
                cited -> cited.quote().equals(CHANGED)
                        ? CapturedTextProbe.Presence.GONE
                        : CapturedTextProbe.Presence.PRESENT);
        assertThat(resolutions.findAll()).noneMatch(row -> row.getThreadRef().equals(thread));

        // The second one is gone too. The first stays gone, as no later review found it again.
        sealed("m3", 10, ResultOutcome.MET, c -> withProblems(c, List.of()), cited -> CapturedTextProbe.Presence.GONE);
        var resolving = resolution(thread);
        assertThat(resolving.isResolved()).isTrue();
        assertThat(run(resolving)).containsInstanceOf(ActionResult.Done.class);
        assertThat(provider.threads).containsEntry(thread, true);
    }

    @Test
    void shouldHandAThreadToPeopleWhenAPersonResolvesItWhileHephaestusStillWaitsAndNeverReopenIt() {
        var first = sealed("r1", 30, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        String thread = note(first, problems(first));
        sealed("r2", 20, ResultOutcome.MET, c -> withProblems(c, List.of()), cited -> CapturedTextProbe.Presence.GONE);
        var pending = resolution(thread);
        assertThat(pending.getState()).isEqualTo(FeedbackThreadResolutionState.PENDING);

        // A person resolves the thread before Hephaestus's action runs.
        changed(thread, true, PERSON);
        assertThat(humanControlled(thread)).isTrue();
        assertThat(resolution(thread).getStopReason()).isEqualTo(FeedbackThreadStopReason.HUMAN_CONTROLLED);

        assertThat(run(pending)).containsInstanceOf(ActionResult.Cancelled.class);
        assertThat(provider.changes).isEmpty();

        // The problem comes back, but the person owns the thread now.
        sealed("r3", 10, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        assertThat(resolution(thread).getStopReason()).isEqualTo(FeedbackThreadStopReason.HUMAN_CONTROLLED);
        assertThat(provider.changes).isEmpty();
    }

    @Test
    void shouldTakeTheThreadEventOfItsOwnWriteAsItsOwnEvenWhenItArrivesBeforeTheWriteIsConfirmed() {
        var first = sealed("o1", 30, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        String thread = note(first, problems(first));
        sealed("o2", 20, ResultOutcome.MET, c -> withProblems(c, List.of()), cited -> CapturedTextProbe.Presence.GONE);
        provider.during = () -> changed(thread, true, Threads.BOT);

        assertThat(run(resolution(thread))).containsInstanceOf(ActionResult.Done.class);
        assertThat(humanControlled(thread)).isFalse();
        assertThat(resolution(thread).getState()).isEqualTo(FeedbackThreadResolutionState.DONE);
    }

    @Test
    void shouldTakeAThreadEventWithoutAnActorAsAPersons() {
        var first = sealed("n1", 30, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        String thread = note(first, problems(first));
        sealed("n2", 20, ResultOutcome.MET, c -> withProblems(c, List.of()), cited -> CapturedTextProbe.Presence.GONE);
        assertThat(run(resolution(thread))).containsInstanceOf(ActionResult.Done.class);

        changed(thread, true, null);

        assertThat(humanControlled(thread)).isTrue();
        assertThat(resolution(thread).getStopReason()).isEqualTo(FeedbackThreadStopReason.HUMAN_CONTROLLED);
    }

    @Test
    void shouldResolveAThreadAfterATransientReadFailure() {
        var first = sealed("p1", 30, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        String thread = note(first, problems(first));
        sealed("p2", 20, ResultOutcome.MET, c -> withProblems(c, List.of()), cited -> CapturedTextProbe.Presence.GONE);
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE comment_placement SET seen='UNKNOWN', readback='TRANSIENT' WHERE workspace_id=? AND copy_id=?",
                        scenario.workspace().getId(),
                        copyOf(thread));

        assertThat(run(resolution(thread))).containsInstanceOf(ActionResult.Done.class);
        assertThat(provider.changes).containsExactly(thread);
    }

    @Test
    void shouldNotResolveAThreadWhoseEvidenceNoLongerPermitsDelivery() {
        var first = sealed("p1", 30, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        String thread = note(first, problems(first));
        sealed("p2", 20, ResultOutcome.MET, c -> withProblems(c, List.of()), cited -> CapturedTextProbe.Presence.GONE);
        when(evidence.permitsAll(anyLong(), anyCollection(), any())).thenReturn(Set.of());

        assertThat(run(resolution(thread))).containsInstanceOf(ActionResult.Cancelled.class);
        assertThat(resolution(thread).getStopReason()).isEqualTo(FeedbackThreadStopReason.NOT_PERMITTED);
        assertThat(provider.changes).isEmpty();
    }

    /** The note itself does not rest on the proof, so the check must ask about the proof too. */
    @Test
    void shouldNotResolveAThreadWhenOnlyTheProofIsNotPermitted() {
        var first = sealed("r1", 30, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        String thread = note(first, problems(first));
        var proof = sealed(
                "r2", 20, ResultOutcome.MET, c -> withProblems(c, List.of()), cited -> CapturedTextProbe.Presence.GONE);
        when(evidence.permitsAll(anyLong(), anyCollection(), any()))
                .thenAnswer(call -> call.<Collection<ResultFacts>>getArgument(1).stream()
                        .map(ResultFacts::id)
                        .filter(id -> !id.equals(proof))
                        .collect(Collectors.toSet()));

        assertThat(run(resolution(thread))).containsInstanceOf(ActionResult.Cancelled.class);
        assertThat(resolution(thread).getStopReason()).isEqualTo(FeedbackThreadStopReason.NOT_PERMITTED);
        assertThat(provider.changes).isEmpty();
    }

    @Test
    void shouldNotResolveAThreadWhereAPersonRepliedAfterTheNote() {
        var first = sealed("q1", 30, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        String thread = note(first, problems(first));
        sealed("q2", 20, ResultOutcome.MET, c -> withProblems(c, List.of()), cited -> CapturedTextProbe.Presence.GONE);
        provider.replied.add(thread);

        assertThat(run(resolution(thread))).containsInstanceOf(ActionResult.Cancelled.class);
        assertThat(resolution(thread).getStopReason()).isEqualTo(FeedbackThreadStopReason.REPLIED);
        assertThat(provider.changes).isEmpty();
    }

    @Test
    void shouldResolveAThreadOfAnotherAccountOnceThatAccountIsBack() {
        var first = sealed("v1", 30, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        String thread = note(first, problems(first));
        sealed("v2", 20, ResultOutcome.MET, c -> withProblems(c, List.of()), cited -> CapturedTextProbe.Presence.GONE);
        provider.otherAccount.add(thread);

        assertThat(run(resolution(thread))).containsInstanceOf(ActionResult.Failed.class);
        assertThat(resolution(thread).getStopReason()).isEqualTo(FeedbackThreadStopReason.WRITTEN_BY_ANOTHER_ACCOUNT);
        assertThat(provider.changes).isEmpty();

        provider.otherAccount.remove(thread);
        // Two reviews in a row without a problem record no lineage, so the second decides nothing. A new problem does.
        sealed(
                "v3",
                10,
                ResultOutcome.NOT_MET,
                c -> withProblems(c, List.of(problem(0, "problem-2", OTHER))),
                CapturedTextProbe.NONE);
        assertThat(run(resolution(thread))).containsInstanceOf(ActionResult.Done.class);
        assertThat(provider.changes).containsExactly(thread);
    }

    @Test
    void shouldLeaveAnOpenThreadAsItIsWhenTheProblemComesBackBeforeItsResolveRan() {
        var first = sealed("u1", 30, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        String thread = note(first, problems(first));
        sealed("u2", 20, ResultOutcome.MET, c -> withProblems(c, List.of()), cited -> CapturedTextProbe.Presence.GONE);
        provider.threads.put(thread, false);

        sealed("u3", 10, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);

        assertThat(run(resolution(thread))).containsInstanceOf(ActionResult.Done.class);
        assertThat(resolution(thread).isResolved()).isFalse();
        assertThat(resolution(thread).getState()).isEqualTo(FeedbackThreadResolutionState.DONE);
        assertThat(run(resolution(thread))).isEmpty();
        assertThat(provider.changes).isEmpty();
    }

    /** The provider decides: its thread is resolved, whatever the row records about a write. */
    @ParameterizedTest(name = "a check confirmed the resolve: {0}, resolved by {1}")
    @CsvSource({"false,HEPHAESTUS", "true,HEPHAESTUS", "false,PERSON", "true,PERSON", "false,GITLAB", "true,GITLAB"})
    void shouldReopenOnlyItsOwnResolvedThreadWhenTheProblemComesBack(boolean confirmed, String resolver) {
        boolean gitLab = resolver.equals("GITLAB");
        if (gitLab) {
            target = new CommentTarget(
                    target.item(),
                    new WorkspaceConnectionRef(
                            IntegrationKind.GITLAB, scenario.workspace().getId(), "https://gitlab.example.com", 1L),
                    target.version());
            provider.kind = IntegrationKind.GITLAB;
        }
        var first = sealed("q1", 30, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        String thread = note(first, problems(first));
        sealed("q2", 20, ResultOutcome.MET, c -> withProblems(c, List.of()), cited -> CapturedTextProbe.Presence.GONE);
        provider.threads.put(thread, true);
        if (resolver.equals("PERSON")) provider.taken.add(thread);
        if (confirmed) {
            ActionTestSupport.raiseBarrier(context, adapter);
            var checks = ActionTestSupport.restoreChecksWith(context, adapter);
            checks.runDue();
            checks.runDue();
            assertThat(barrier.isUp()).isFalse();
            assertThat(resolution(thread).getState()).isEqualTo(FeedbackThreadResolutionState.DONE);
        }

        sealed("q3", 10, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        run(resolution(thread));

        boolean own = resolver.equals("HEPHAESTUS");
        assertThat(provider.threads).containsEntry(thread, !own);
        assertThat(provider.changes).hasSize(own ? 1 : 0);
        assertThat(humanControlled(thread)).isEqualTo(resolver.equals("PERSON"));
        assertThat(run(resolution(thread))).isEmpty();
    }

    @ParameterizedTest(name = "replaced by a newer ask: {0}, or its note is gone")
    @ValueSource(booleans = {true, false})
    void shouldLiftTheRestoreBarrierWhenAnAskHasNothingLeftToWrite(boolean replaced) {
        var first = sealed("r1", 40, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        String thread = note(first, problems(first));
        sealed("r2", 30, ResultOutcome.MET, c -> withProblems(c, List.of()), cited -> CapturedTextProbe.Presence.GONE);
        String lane = "feedback-thread:" + resolution(thread).getId();
        ActionTestSupport.raiseBarrier(context, adapter);
        if (replaced) {
            // The problem is back and gone again, so the thread has a newer ask that waits behind the first.
            sealed("r3", 20, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
            sealed(
                    "r4",
                    10,
                    ResultOutcome.MET,
                    c -> withProblems(c, List.of()),
                    cited -> CapturedTextProbe.Presence.GONE);
        } else {
            jdbc.update(
                    "UPDATE comment_placement SET state='RETRACTED',seen='GONE',wanted='GONE' WHERE workspace_id=? AND copy_id=?",
                    scenario.workspace().getId(),
                    copyOf(thread));
        }

        var checks = ActionTestSupport.restoreChecksWith(context, adapter);
        checks.runDue();
        checks.runDue();

        assertThat(jdbc.queryForList(
                        "SELECT restore_outcome FROM agent_action WHERE lane_key = ? ORDER BY id LIMIT 1",
                        String.class,
                        lane))
                .containsExactly("ABSENT");
        assertThat(barrier.isUp()).isFalse();
        assertThat(run(resolution(thread))).containsInstanceOf(ActionResult.Cancelled.class);
        assertThat(provider.changes).isEmpty();
        if (replaced) {
            assertThat(run(resolution(thread))).containsInstanceOf(ActionResult.Done.class);
            assertThat(provider.changes).containsExactly(thread);
        }
        assertThat(run(resolution(thread))).isEmpty();
    }

    @Test
    void shouldHandAThreadToPeopleWhenItFindsItResolvedByAPersonWithoutAnEvent() {
        var first = sealed("t1", 30, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        String thread = note(first, problems(first));
        sealed("t2", 20, ResultOutcome.MET, c -> withProblems(c, List.of()), cited -> CapturedTextProbe.Presence.GONE);
        provider.taken.add(thread);

        assertThat(run(resolution(thread))).containsInstanceOf(ActionResult.Cancelled.class);

        assertThat(resolution(thread).getStopReason()).isEqualTo(FeedbackThreadStopReason.HUMAN_CONTROLLED);
        assertThat(humanControlled(thread)).isTrue();
    }

    @Test
    void shouldResolveAndReopenAThreadAcrossModels() {
        var first = sealed("m1", 30, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        String thread = note(first, problems(first));

        sealed(
                "m2",
                20,
                ResultOutcome.MET,
                c -> withProblems(withOtherModel(c), List.of()),
                cited -> CapturedTextProbe.Presence.GONE);
        assertThat(run(resolution(thread))).containsInstanceOf(ActionResult.Done.class);
        assertThat(provider.threads).containsEntry(thread, true);

        // The first model finds the problem again.
        sealed("m3", 10, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        assertThat(run(resolution(thread))).containsInstanceOf(ActionResult.Done.class);
        assertThat(provider.threads).containsEntry(thread, false);
    }

    /**
     * The model chooses the key, so the second review can use it for another text. When that text goes, the text that
     * the thread cites is still there.
     */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldLeaveAThreadOpenWhileTheTextItCitesIsStillThereUnderAReusedKey(boolean acrossModels) {
        var first = sealed(
                "o1",
                30,
                ResultOutcome.NOT_MET,
                c -> withProblems(c, List.of(problem(0, "problem-1", "first();"))),
                CapturedTextProbe.NONE);
        String thread = note(first, problems(first));
        var reused = sealed(
                "o2",
                20,
                ResultOutcome.NOT_MET,
                c -> withProblems(acrossModels ? withOtherModel(c) : c, List.of(problem(0, "problem-1", "second();"))),
                CapturedTextProbe.NONE);
        String threadOfReused = note(reused, problems(reused));

        sealed(
                "o3",
                10,
                ResultOutcome.MET,
                c -> withProblems(acrossModels ? withOtherModel(c) : c, List.of()),
                cited -> cited.quote().equals("first();")
                        ? CapturedTextProbe.Presence.PRESENT
                        : CapturedTextProbe.Presence.GONE);

        assertThat(resolutions.findAll())
                .noneMatch(row -> List.of(thread, threadOfReused).contains(row.getThreadRef()));
        assertThat(provider.changes).isEmpty();

        // A later review finds the problem again, and the next one proves that both texts are gone.
        sealed(
                "o4",
                5,
                ResultOutcome.NOT_MET,
                c -> withProblems(c, List.of(problem(0, "problem-1", "second();"))),
                CapturedTextProbe.NONE);
        sealed("o5", 2, ResultOutcome.MET, c -> withProblems(c, List.of()), cited -> CapturedTextProbe.Presence.GONE);
        assertThat(resolution(threadOfReused).isResolved()).isTrue();
    }

    /** The mark can be removed later, and then the text that the first review quoted counts again. */
    @Test
    void shouldLeaveAThreadOpenWhileATextOfAResultMarkedIncorrectIsStillThere() {
        var first = sealed(
                "s1",
                30,
                ResultOutcome.NOT_MET,
                c -> withProblems(c, List.of(problem(0, "problem-1", "first();"))),
                CapturedTextProbe.NONE);
        store.mark(scenario.workspace().getId(), first, ResultMarkKind.INCORRECT, developer, "Wrong");
        var second = sealed(
                "s2",
                20,
                ResultOutcome.NOT_MET,
                c -> withProblems(c, List.of(problem(0, "problem-1", "second();"))),
                CapturedTextProbe.NONE);
        String thread = note(second, problems(second));

        sealed(
                "s3",
                10,
                ResultOutcome.MET,
                c -> withProblems(c, List.of()),
                cited -> cited.quote().equals("first();")
                        ? CapturedTextProbe.Presence.PRESENT
                        : CapturedTextProbe.Presence.GONE);

        assertThat(resolutions.findAll()).noneMatch(row -> row.getThreadRef().equals(thread));
        assertThat(provider.changes).isEmpty();
    }

    /** Another model that finds nothing closes nothing, whether the text is still there or it did not read all of it. */
    @ParameterizedTest
    @CsvSource({"PRESENT,true", "UNKNOWN,true", "GONE,false"})
    void shouldLeaveAThreadOpenWhenAnotherModelFindsNothingWithoutCompleteProof(
            CapturedTextProbe.Presence quotedText, boolean readWhole) {
        var first = sealed("n1", 30, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        String thread = note(first, problems(first));

        sealed(
                "n2",
                20,
                ResultOutcome.MET,
                c -> withProblems(readWhole ? withOtherModel(c) : readInPart(withOtherModel(c)), List.of()),
                cited -> quotedText);

        assertThat(resolutions.findAll()).noneMatch(row -> row.getThreadRef().equals(thread));
        assertThat(provider.changes).isEmpty();
    }

    @Test
    void shouldReopenAResolvedThreadWhenAPersonMarksItsProofIncorrect() {
        var first = sealed("k1", 30, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        String thread = note(first, problems(first));
        var proof = sealed(
                "k2", 20, ResultOutcome.MET, c -> withProblems(c, List.of()), cited -> CapturedTextProbe.Presence.GONE);
        assertThat(run(resolution(thread))).containsInstanceOf(ActionResult.Done.class);
        // A readback of the resolved thread does not read Hephaestus's own resolve as a person's.
        assertThat(copies.findResolvedByHephaestus(scenario.workspace().getId(), List.of(copyOf(thread))))
                .containsExactly(copyOf(thread));

        store.mark(scenario.workspace().getId(), proof, ResultMarkKind.INCORRECT, developer, "The fix is not there.");

        var reopening = resolution(thread);
        assertThat(reopening.isResolved()).isFalse();
        assertThat(run(reopening)).containsInstanceOf(ActionResult.Done.class);
        assertThat(provider.threads).containsEntry(thread, false);
    }

    @Test
    void shouldIgnoreALateMarkAfterItsRemovalEvenWhenTheProofNoLongerChains() {
        long ws = scenario.workspace().getId();
        var first = sealed("late1", 30, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        String thread = note(first, problems(first));
        var proof = sealed(
                "late2",
                20,
                ResultOutcome.MET,
                c -> withProblems(c, List.of()),
                cited -> CapturedTextProbe.Presence.GONE);
        assertThat(run(resolution(thread))).containsInstanceOf(ActionResult.Done.class);
        var mark = store.mark(ws, proof, ResultMarkKind.INCORRECT, developer, "The fix is not there.");
        var added = new ResultMarkChanged(mark, ws, proof, ResultMarkKind.INCORRECT, false, Instant.now());
        var removed = new ResultMarkChanged(mark, ws, proof, ResultMarkKind.INCORRECT, true, Instant.now());
        resolver.marked(added);
        assertThat(resolution(thread).isResolved()).isFalse();
        assertThat(store.removeMark(ws, mark, developer, "Checked the fix")).isTrue();
        resolver.marked(removed);
        var restored = resolution(thread);
        assertThat(restored.isResolved()).isTrue();

        // Without current proof the existing resolution stays, unless the proof really has an incorrect mark.
        jdbc.update("UPDATE result SET ended_at = recorded_at, end_reason = 'REPLACED' WHERE id = ?", proof);
        resolver.marked(added);
        resolver.marked(added);
        assertThat(resolution(thread).getGeneration()).isEqualTo(restored.getGeneration());
        assertThat(resolution(thread).isResolved()).isTrue();
    }

    @Test
    void shouldNotReopenAThreadWhenAPersonMarksTheResultItsNoteRestsOnIncorrect() {
        // An earlier result makes the note's own result write lineage that names its problem.
        sealed("w0", 40, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        var first = sealed("w1", 30, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        String thread = note(first, problems(first));
        sealed("w2", 20, ResultOutcome.MET, c -> withProblems(c, List.of()), cited -> CapturedTextProbe.Presence.GONE);
        assertThat(run(resolution(thread))).containsInstanceOf(ActionResult.Done.class);
        int generation = resolution(thread).getGeneration();

        // The note is wrong, so it is retracted. Its thread must not tell the developer that the problem is back.
        store.mark(
                scenario.workspace().getId(), first, ResultMarkKind.INCORRECT, developer, "This was never a problem.");

        assertThat(resolution(thread).getGeneration()).isEqualTo(generation);
        assertThat(resolution(thread).isResolved()).isTrue();
        assertThat(provider.threads).containsEntry(thread, true);
    }

    @Test
    void shouldKeepAGitLabThreadResolvedWhenItsProblemComesBack() {
        target = new CommentTarget(
                target.item(),
                new WorkspaceConnectionRef(
                        IntegrationKind.GITLAB, scenario.workspace().getId(), "https://gitlab.example.com", 1L),
                target.version());
        provider.kind = IntegrationKind.GITLAB;
        var first = sealed("g1", 30, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        String thread = note(first, problems(first));
        sealed("g2", 20, ResultOutcome.MET, c -> withProblems(c, List.of()), cited -> CapturedTextProbe.Presence.GONE);
        assertThat(run(resolution(thread))).containsInstanceOf(ActionResult.Done.class);
        assertThat(resolution(thread).getProvider()).isEqualTo(IntegrationKind.GITLAB);
        int generation = resolution(thread).getGeneration();

        // GitLab cannot tell Hephaestus's own reopen from a person's, so Hephaestus does not reopen there.
        sealed("g3", 10, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);

        var kept = resolution(thread);
        assertThat(kept.isResolved()).isTrue();
        assertThat(kept.getState()).isEqualTo(FeedbackThreadResolutionState.DONE);
        assertThat(kept.getGeneration()).isEqualTo(generation);
        assertThat(run(kept)).isEmpty();
        assertThat(provider.changes).containsExactly(thread);
        // The note stays closed as fixed: a readback does not read it as a person's, and the history that the next
        // review on the work reads no longer offers it as advice, so the problem is raised again in a new note.
        assertThat(copies.findResolvedByHephaestus(scenario.workspace().getId(), List.of(copyOf(thread))))
                .containsExactly(copyOf(thread));
        assertThat(copies.findClosedAsFixed(scenario.workspace().getId(), List.of(copyOf(thread))))
                .containsExactly(copyOf(thread));
    }

    @Test
    void shouldStillReopenAThreadWhoseResolveReachedTheProviderAfterTheAsksFlippedTwice() {
        var first = sealed("f1", 50, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        String thread = note(first, problems(first));
        sealed("f2", 40, ResultOutcome.MET, c -> withProblems(c, List.of()), cited -> CapturedTextProbe.Presence.GONE);
        assertThat(run(resolution(thread))).containsInstanceOf(ActionResult.Done.class);

        // Back, gone, back again, before any of these asks ran: the resolve that reached the provider still stands.
        sealed("f3", 30, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        sealed("f4", 20, ResultOutcome.MET, c -> withProblems(c, List.of()), cited -> CapturedTextProbe.Presence.GONE);
        sealed("f5", 10, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);

        var reopening = resolution(thread);
        assertThat(reopening.isResolved()).isFalse();
        assertThat(reopening.getState()).isEqualTo(FeedbackThreadResolutionState.PENDING);
        assertThat(run(reopening)).containsInstanceOf(ActionResult.Done.class);
        assertThat(provider.threads).containsEntry(thread, false);
    }

    @Test
    void shouldNotWriteWhenDeliveryPermissionEndsWhileTheAccountIsAsked() {
        var first = sealed("e1", 30, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        String thread = note(first, problems(first));
        sealed("e2", 20, ResultOutcome.MET, c -> withProblems(c, List.of()), cited -> CapturedTextProbe.Presence.GONE);
        // The plan finds the evidence permitted; the check just before the write no longer does.
        var checks = new AtomicInteger();
        when(evidence.permitsAll(anyLong(), anyCollection(), any()))
                .thenAnswer(call -> checks.getAndIncrement() == 0
                        ? call.<Collection<ResultFacts>>getArgument(1).stream()
                                .map(facts -> facts.id())
                                .collect(Collectors.toSet())
                        : Set.of());

        assertThat(run(resolution(thread))).containsInstanceOf(ActionResult.Cancelled.class);
        assertThat(resolution(thread).getStopReason()).isEqualTo(FeedbackThreadStopReason.NOT_PERMITTED);
        assertThat(provider.changes).isEmpty();
    }

    @Test
    void shouldNotLandADeferredGitLabResolveAfterTheProblemComesBack() {
        target = new CommentTarget(
                target.item(),
                new WorkspaceConnectionRef(
                        IntegrationKind.GITLAB, scenario.workspace().getId(), "https://gitlab.example.com", 1L),
                target.version());
        provider.kind = IntegrationKind.GITLAB;
        var first = sealed("h1", 30, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        String thread = note(first, problems(first));
        sealed("h2", 20, ResultOutcome.MET, c -> withProblems(c, List.of()), cited -> CapturedTextProbe.Presence.GONE);
        provider.deferred.add(thread);
        assertThat(run(resolution(thread))).containsInstanceOf(ActionResult.NotWritten.class);

        // The problem is back while the resolve waits: on GitLab, Hephaestus cannot reopen, so the resolve must go.
        sealed("h3", 10, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);

        var withdrawn = resolution(thread);
        assertThat(withdrawn.getState()).isEqualTo(FeedbackThreadResolutionState.STOPPED);
        assertThat(withdrawn.getStopReason()).isEqualTo(FeedbackThreadStopReason.WITHDRAWN);
        // The waiting action is cancelled, or, as one whose write may have started, it finds its ask superseded.
        assertThat(run(withdrawn))
                .satisfiesAnyOf(
                        result -> assertThat(result).isEmpty(),
                        result -> assertThat(result).containsInstanceOf(ActionResult.Cancelled.class));
        assertThat(provider.changes).isEmpty();
        // The resolve began, so it may stand: the note no longer holds the returning problem back.
        assertThat(copies.findClosedAsFixed(scenario.workspace().getId(), List.of(copyOf(thread))))
                .containsExactly(copyOf(thread));

        // A person reopens the thread after the stop: it is theirs, and its note says the problem again.
        changed(thread, false, "7");

        assertThat(humanControlled(thread)).isTrue();
        assertThat(copies.findClosedAsFixed(scenario.workspace().getId(), List.of(copyOf(thread))))
                .isEmpty();
    }

    @Test
    void shouldNeverLetATeamsResultResolveOrReopenAThreadOfAReviewWithoutThatTeam() {
        UUID team = team();
        sealed(team, "v1", 60, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        sealed("v2", 55, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        // The cited result finds the problem unchanged against v2, so a lineage row names its problem.
        var cited = sealed("v3", 50, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        String thread = note(cited, problems(cited));

        // The team's next review proves the problem gone against the team's own earlier result.
        var teams = sealed(
                team,
                "v4",
                40,
                ResultOutcome.MET,
                c -> withProblems(c, List.of()),
                gone -> CapturedTextProbe.Presence.GONE);
        assertThat(lineage.namesAny(scenario.workspace().getId(), teams, problems(cited)))
                .isFalse();
        // The standing of the cited problem still rests on the cited result: the team's lineage does not decide it.
        assertThat(lineage.standing(scenario.workspace().getId(), problems(cited)))
                .extracting(Standing::resultId)
                .containsExactly(cited);
        assertThat(resolutions.findAll()).noneMatch(row -> row.getThreadRef().equals(thread));

        // A review without the team proves it gone against the cited result: that resolves the thread.
        var own = sealed(
                "v5", 20, ResultOutcome.MET, c -> withProblems(c, List.of()), gone -> CapturedTextProbe.Presence.GONE);
        assertThat(lineage.namesAny(scenario.workspace().getId(), own, problems(cited)))
                .isTrue();
        assertThat(run(resolution(thread))).containsInstanceOf(ActionResult.Done.class);
        assertThat(provider.threads).containsEntry(thread, true);

        // The team finds the problem again: the thread stays resolved.
        sealed(team, "v6", 10, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        assertThat(resolution(thread).isResolved()).isTrue();
        assertThat(resolution(thread).getState()).isEqualTo(FeedbackThreadResolutionState.DONE);
        assertThat(provider.changes).containsExactly(thread);
    }

    @Test
    void shouldNeverLetAResultWithoutTheTeamResolveOrReopenATeamsThread() {
        UUID team = team();
        sealed("v1", 60, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        sealed(team, "v2", 55, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        // The cited result finds the problem unchanged against the team's v2, so a lineage row names its problem.
        var cited = sealed(team, "v3", 50, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        String thread = note(cited, problems(cited));

        // A review without the team proves the problem gone against its own earlier result.
        var others = sealed(
                "v4", 40, ResultOutcome.MET, c -> withProblems(c, List.of()), gone -> CapturedTextProbe.Presence.GONE);
        assertThat(lineage.namesAny(scenario.workspace().getId(), others, problems(cited)))
                .isFalse();
        assertThat(resolutions.findAll()).noneMatch(row -> row.getThreadRef().equals(thread));

        // The team's next review proves it gone against the cited result: that resolves the team's thread.
        var own = sealed(
                team,
                "v5",
                20,
                ResultOutcome.MET,
                c -> withProblems(c, List.of()),
                gone -> CapturedTextProbe.Presence.GONE);
        assertThat(lineage.namesAny(scenario.workspace().getId(), own, problems(cited)))
                .isTrue();
        assertThat(run(resolution(thread))).containsInstanceOf(ActionResult.Done.class);
        assertThat(provider.threads).containsEntry(thread, true);

        // A review without the team finds the problem again: the team's thread stays resolved.
        sealed("v6", 10, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        assertThat(resolution(thread).isResolved()).isTrue();
        assertThat(resolution(thread).getState()).isEqualTo(FeedbackThreadResolutionState.DONE);
        assertThat(provider.changes).containsExactly(thread);
    }

    @Test
    void shouldWithdrawAResolveWhenTheProofNoLongerChainsToTheCitedResult() {
        long workspaceId = scenario.workspace().getId();
        var first = sealed("x1", 30, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        String thread = note(first, problems(first));
        var proof = sealed(
                "x2", 20, ResultOutcome.MET, c -> withProblems(c, List.of()), cited -> CapturedTextProbe.Presence.GONE);
        var pending = resolution(thread);
        assertThat(pending.isResolved()).isTrue();
        assertThat(lineage.standing(workspaceId, problems(first)))
                .extracting(Standing::resultId, Standing::comparison, Standing::unchained)
                .containsExactly(tuple(proof, "ABSENT", false));

        // The proof now reads as ended when it was written, so its lineage no longer chains to the cited problem: the
        // problem has no proven standing, and the resolve that waits must not land.
        jdbc.update("UPDATE result SET ended_at = recorded_at, end_reason = 'REPLACED' WHERE id = ?", proof);
        assertThat(lineage.standing(workspaceId, problems(first)))
                .extracting(Standing::resultId, Standing::unchained)
                .containsExactly(tuple(proof, true));

        assertThat(run(pending)).containsInstanceOf(ActionResult.Cancelled.class);
        assertThat(resolution(thread).getStopReason()).isEqualTo(FeedbackThreadStopReason.WITHDRAWN);
        assertThat(provider.changes).isEmpty();
    }

    @Test
    void shouldNotTakeAResultTheNoteRestsOnAsProofAndReadNoEvidenceFromAnotherWorkspace() {
        long workspaceId = scenario.workspace().getId();
        long otherWorkspaceId = data.inAnotherWorkspace(scenario).workspace().getId();
        var first = sealed("y1", 30, ResultOutcome.NOT_MET, c -> c, CapturedTextProbe.NONE);
        String thread = note(first, problems(first));
        var proof = sealed(
                "y2", 20, ResultOutcome.MET, c -> withProblems(c, List.of()), cited -> CapturedTextProbe.Presence.GONE);
        var copy = copies.findById(copyOf(thread)).orElseThrow();
        UUID feedbackId = copy.getFeedbackId();
        UUID reviewId = results.findById(first).orElseThrow().getReviewId();
        var cited = threadEvidence.cited(workspaceId, reviewId, feedbackId, copy.getPosition());
        assertThat(cited).containsExactlyElementsOf(problems(first));
        assertThat(threadEvidence.proved(workspaceId, proof, feedbackId, cited)).isTrue();

        // Once the note also rests on the proof, the proof is already cited and proves nothing about the repair.
        basis.saveAndFlush(TextSource.builder()
                .id(FeedbackIds.basis(feedbackId, proof, null))
                .workspaceId(workspaceId)
                .feedbackId(feedbackId)
                .resultId(proof)
                .developerId(developer)
                .ordinal(cited.size())
                .build());
        assertThat(lineage.basis(workspaceId, feedbackId))
                .extracting(ResultFacts::id)
                .containsExactlyInAnyOrder(first, proof);
        assertThat(threadEvidence.proved(workspaceId, proof, feedbackId, cited)).isFalse();

        // Real ids read in another workspace read as missing.
        assertThat(lineage.owner(workspaceId, proof))
                .contains(new ThreadEvidence.Owner(developer, scenario.item().getId()));
        assertThat(lineage.owner(otherWorkspaceId, proof)).isEmpty();
        assertThat(lineage.basis(otherWorkspaceId, feedbackId)).isEmpty();
        assertThat(lineage.deciding(workspaceId, List.of(first, proof)))
                .extracting(ResultFacts::id)
                .containsExactlyInAnyOrder(first, proof);
        assertThat(lineage.deciding(otherWorkspaceId, List.of(first, proof))).isEmpty();
        assertThat(lineage.namesAny(otherWorkspaceId, proof, cited)).isFalse();
        assertThat(lineage.standing(otherWorkspaceId, cited)).isEmpty();
        assertThat(threadEvidence.cited(otherWorkspaceId, reviewId, feedbackId, copy.getPosition()))
                .isEmpty();
    }

    /** A team of the developer, in a workspace whose team mentor is on: without it, no team review admits a result. */
    private UUID team() {
        jdbc.update(
                "UPDATE workspace SET team_mentor_enabled = true WHERE id = ?",
                scenario.workspace().getId());
        return new TeamReviewRows(jdbcClient).team(scenario.workspace().getId(), developer);
    }

    private UUID sealed(
            String version,
            int minutesAgo,
            ResultOutcome outcome,
            UnaryOperator<ResultCandidate> shaped,
            CapturedTextProbe probe) {
        return sealed(null, version, minutesAgo, outcome, shaped, probe);
    }

    /** A result of a review that {@code team} reads, or of a review without a team when it is null. */
    private UUID sealed(
            @Nullable UUID team,
            String version,
            int minutesAgo,
            ResultOutcome outcome,
            UnaryOperator<ResultCandidate> shaped,
            CapturedTextProbe probe) {
        var pending =
                admissions.pending(scenario, Instant.now().minus(Duration.ofMinutes(minutesAgo)), developer, version);
        if (team != null) new TeamReviewRows(jdbcClient).readBy(pending.review().getId(), team);
        admissions.running(pending, 1);
        when(runtime.activeJobIds(
                        pending.review().getWorkspaceId(), pending.review().getId()))
                .thenReturn(Set.of(pending.jobId()));
        when(runtime.unsettledJobIds(
                        pending.review().getWorkspaceId(), pending.review().getId()))
                .thenReturn(Set.of());
        when(runtime.runtime(pending.review().getWorkspaceId(), pending.review().getId()))
                .thenReturn(Optional.of(new ReviewRuntimeSnapshot(List.of(new ReviewJobSnapshot(
                        pending.jobId(),
                        ReviewJobStatus.RUNNING,
                        1,
                        ProcessingStatus.PENDING,
                        Instant.now(),
                        Instant.now(),
                        null,
                        null,
                        null,
                        "test-trace")))));
        var candidate = shaped.apply(admissions.candidate(pending, outcome));
        return store.admit(
                        pending.review().getWorkspaceId(),
                        pending.review().getId(),
                        pending.jobId(),
                        1,
                        List.of(candidate),
                        probe)
                .resultIds()
                .getFirst();
    }

    /** The same candidate, of a review that another model measures. */
    private ResultCandidate withOtherModel(ResultCandidate c) {
        assertThat(jdbc.update("""
                        UPDATE review_practice SET method = method || (
                          SELECT jsonb_build_object('models', m.models, 'modelDigest', review_model_digest(m.models))
                          FROM (SELECT jsonb_set(method->'models', '{0,model,providerModelId}', '"other-model"')
                            AS models) m)
                        WHERE review_id = (SELECT id FROM review WHERE item_version = ?)
                        """, c.itemVersion())).isOne();
        return c;
    }

    /** The same candidate, of a review that did not read the work whole. */
    private static ResultCandidate readInPart(ResultCandidate c) {
        var host = (HostCoverage) c.coverage();
        return new ResultCandidate(
                c.practiceId(),
                c.practiceVersionId(),
                c.itemId(),
                c.itemVersion(),
                c.developerId(),
                c.outcome(),
                c.summary(),
                c.explanation(),
                c.evidence(),
                c.example(),
                new HostCoverage(
                        false,
                        host.omitted(),
                        host.reads(),
                        host.truncatedReads(),
                        host.failedReads(),
                        host.receipts()),
                c.problems());
    }

    private static ResultCandidate withProblems(ResultCandidate c, List<ProblemCandidate> problems) {
        return new ResultCandidate(
                c.practiceId(),
                c.practiceVersionId(),
                c.itemId(),
                c.itemVersion(),
                c.developerId(),
                c.outcome(),
                c.summary(),
                c.explanation(),
                c.evidence(),
                c.example(),
                c.coverage(),
                problems);
    }

    private static ProblemCandidate problem(int position, String key, String quote) {
        var digest = ProblemComparison.sha256(quote);
        return new ProblemCandidate(
                position,
                key,
                Severity.MAJOR,
                "Check " + key,
                "The captured change introduces " + key + ".",
                List.of(new EvidenceCitation(
                        new SourceKind("scm.pull-request.diff"),
                        "inputs/sources/scm/diff.patch",
                        "src/Main.java",
                        CitationSide.NEW,
                        "commit-1",
                        1,
                        1,
                        quote,
                        new CitationProof(CitationVerificationStatus.VERIFIED, digest, digest),
                        null)),
                new IntroducedBasis(0, "The problem is introduced here."),
                "Correct " + key + ".");
    }

    private List<UUID> problems(UUID result) {
        return jdbc.query(
                "SELECT id FROM problem WHERE result_id = ? ORDER BY position",
                (row, index) -> Objects.requireNonNull(row.getObject(1, UUID.class)),
                result);
    }

    /** Posts a delivered note on the work whose composition cites {@code problems}, and returns its thread. */
    private String note(UUID resultId, List<UUID> problems) {
        String thread = "PRRT_" + UUID.randomUUID();
        postNote(resultId, problems, thread, "PRRC_" + UUID.randomUUID());
        return thread;
    }

    private UUID postNote(UUID resultId, List<UUID> problems, String thread, String externalRef) {
        Result result = results.findById(resultId).orElseThrow();
        long workspaceId = scenario.workspace().getId();
        var now = Instant.now();
        var row = feedback.saveAndFlush(Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspaceId)
                .reviewId(result.getReviewId())
                .itemKind(scenario.item().getKind().value())
                .itemId(scenario.item().getId())
                .developerId(developer)
                .destination(FeedbackDestination.ON_WORK)
                .state(FeedbackState.DELIVERED)
                .createdAt(now)
                .deliveredAt(now)
                .build());
        for (int index = 0; index < problems.size(); index++)
            basis.saveAndFlush(TextSource.builder()
                    .id(FeedbackIds.basis(row.getId(), resultId, problems.get(index)))
                    .workspaceId(workspaceId)
                    .feedbackId(row.getId())
                    .resultId(resultId)
                    .problemId(problems.get(index))
                    .developerId(developer)
                    .ordinal(index)
                    .build());
        UUID copyId = FeedbackIds.copy(row.getId(), FeedbackCopyKind.LINE_NOTE, 0);
        copies.saveAndFlush(FeedbackCopy.builder()
                .id(copyId)
                .workspaceId(workspaceId)
                .feedbackId(row.getId())
                .kind(FeedbackCopyKind.LINE_NOTE)
                .position(0)
                .body("Check the changed branch.")
                .path("src/Main.java")
                .startLine(1)
                .endLine(1)
                .side(CitationSide.NEW)
                .state(FeedbackCopyState.POSTED)
                .writeKey(copyId.toString())
                .writeMarker(FeedbackTestMarkers.copyMarker(copyId))
                .writeStartedAt(now)
                .postedAt(now)
                .externalRef(externalRef)
                .threadRef(thread)
                .createdAt(now)
                .build());
        var support = new ArrayList<Map<String, Object>>();
        for (UUID problem : problems) support.add(Map.of("resultId", resultId, "problemId", problem));
        String trace = mapper.writeValueAsString(Map.of(
                "copies",
                List.of(Map.of("kind", "LINE_NOTE", "position", 0, "basedOn", support)),
                "withheld",
                List.of()));
        jdbc.update("""
                UPDATE review SET checks = jsonb_set(checks, '{feedbackComposition}',
                  COALESCE(checks->'feedbackComposition', '{}'::jsonb) || jsonb_build_object(?::text, ?::jsonb))
                WHERE id = ?
                """, row.getId().toString(), trace, result.getReviewId());
        return copyId;
    }

    private UUID copyOf(String thread) {
        return Objects.requireNonNull(PostgreSQLTestContainer.ownerJdbc()
                .queryForObject("SELECT copy_id FROM comment_placement WHERE thread_ref = ?", UUID.class, thread));
    }

    private enum FeedbackThreadResolutionState {
        PENDING,
        DONE,
        STOPPED
    }

    private record Resolution(
            UUID getId,
            boolean isResolved,
            int getGeneration,
            @Nullable String getActor,
            @Nullable IntegrationKind getProvider,
            @Nullable FeedbackThreadStopReason getStopReason,
            FeedbackThreadResolutionState getState) {}

    private Resolution resolution(String thread) {
        return Objects.requireNonNull(jdbc.queryForObject(
                """
                SELECT t.id,m.wanted,m.generation,m.actor,m.provider,t.stop_reason,
                    CASE WHEN t.stop_reason IS NOT NULL THEN 'STOPPED'
                         WHEN m.wanted IS DISTINCT FROM m.seen THEN 'PENDING' ELSE 'DONE' END AS state
                FROM feedback_thread_resolution t JOIN thread_message m USING (workspace_id,id)
                WHERE t.workspace_id=? AND t.thread_ref=?
                """,
                (rs, i) -> new Resolution(
                        Objects.requireNonNull(rs.getObject(1, UUID.class)),
                        rs.getBoolean(2),
                        rs.getInt(3),
                        rs.getString(4),
                        Optional.ofNullable(rs.getString(5))
                                .map(IntegrationKind::valueOf)
                                .orElse(null),
                        Optional.ofNullable(rs.getString(6))
                                .map(FeedbackThreadStopReason::valueOf)
                                .orElse(null),
                        FeedbackThreadResolutionState.valueOf(Objects.requireNonNull(rs.getString(7)))),
                scenario.workspace().getId(),
                thread));
    }

    private Optional<ActionResult> run(Resolution row) {
        String lane = "feedback-thread:" + row.getId();
        ActionTestSupport.due(jdbc, lane);
        return ActionTestSupport.runLane(executor, jdbc, lane, adapter);
    }

    private void changed(String thread, boolean resolved, @Nullable String actor) {
        transactions.executeWithoutResult(status -> events.publishEvent(new ReviewThreadChangedEvent(
                scenario.workspace().getId(), scenario.item().getId(), thread, resolved, actor)));
    }

    private boolean humanControlled(String thread) {
        return Boolean.TRUE.equals(PostgreSQLTestContainer.ownerJdbc().queryForObject("""
                SELECT bool_or(f.composition->>'humanControlled' = 'true') FROM feedback f
                JOIN comment_placement c ON c.owner_id = f.id AND c.workspace_id = f.workspace_id
                WHERE c.thread_ref = ?
                """, Boolean.class, thread));
    }

    /** A provider that holds each thread's state, writing as its bot. */
    private static final class Threads implements ThreadResolutionWriter {
        static final String BOT = "4242";

        final Map<String, Boolean> threads = new HashMap<>();
        final List<String> changes = new ArrayList<>();
        final List<UUID> writtenCopies = new ArrayList<>();
        final List<String> reads = new ArrayList<>();

        /** Threads where a person replied after the owned note. */
        final Set<String> replied = new HashSet<>();

        /** Threads whose next change Silent Mode holds back once. */
        final Set<String> deferred = new HashSet<>();

        /** Threads that another account resolved, or nobody the provider names, with no event that told Hephaestus. */
        final Set<String> taken = new HashSet<>();

        /** Threads whose note another account than the current one wrote. */
        final Set<String> otherAccount = new HashSet<>();

        @Nullable
        Runnable duringActor;

        @Nullable
        Runnable during;

        @Nullable
        String place;

        boolean loseAnswer;
        IntegrationKind kind = IntegrationKind.GITHUB;

        @Override
        public IntegrationKind kind() {
            return kind;
        }

        @Override
        public String actor(MessageOwner.ThreadPlace target) {
            var hook = duringActor;
            duringActor = null;
            if (hook != null) hook.run();
            return BOT;
        }

        @Override
        public ThreadChange resolveThread(
                MessageOwner.ThreadPlace target, MessageOwner.Address copy, boolean resolved, String actor) {
            writtenCopies.add(copy.copyId());
            place = target.subject();
            var hook = during;
            during = null;
            if (hook != null) hook.run();
            String thread = Objects.requireNonNull(copy.threadRef());
            if (deferred.remove(thread))
                return ThreadChange.of(copy.copyId(), ThreadChange.Outcome.DEFERRED, "Silent Mode holds the change");
            if (otherAccount.contains(thread))
                return ThreadChange.of(
                        copy.copyId(), ThreadChange.Outcome.WRITTEN_BY_ANOTHER_ACCOUNT, "Another account wrote it");
            if (taken.contains(thread))
                return ThreadChange.of(copy.copyId(), ThreadChange.Outcome.TAKEN, "A person resolved it");
            if (resolved && replied.contains(thread))
                return ThreadChange.of(copy.copyId(), ThreadChange.Outcome.REPLIED, "A person replied");
            if (!Objects.equals(readResolved(target, copy), resolved)) {
                threads.put(thread, resolved);
                changes.add(thread);
                if (loseAnswer) {
                    loseAnswer = false;
                    return ThreadChange.of(copy.copyId(), ThreadChange.Outcome.TRANSIENT, "Lost the answer");
                }
            }
            return ThreadChange.done(copy.copyId());
        }

        @Override
        public @Nullable Boolean readResolved(MessageOwner.ThreadPlace target, MessageOwner.Address copy) {
            reads.add(copy.threadRef());
            return threads.get(copy.threadRef());
        }

        // GitLab cannot tell Hephaestus's own reopen from a person's, as its adapter declares.
        @Override
        public boolean reopensThreads() {
            return kind != IntegrationKind.GITLAB;
        }
    }
}
