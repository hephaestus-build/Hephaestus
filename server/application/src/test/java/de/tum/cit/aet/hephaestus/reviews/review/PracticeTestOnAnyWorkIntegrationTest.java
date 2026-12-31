package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonActFixture;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.calibration.review.PracticeTrialService;
import de.tum.cit.aet.hephaestus.calibration.review.dto.TrialDTO;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemService;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.mentor.adapter.privacy.PracticesPersonDataCatalog;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationContextFence;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.SlackThreadTestSupport;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.events.SlackParticipantConsentService;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.events.SlackPersonErasureService;
import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.version.ReviewOn;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceFolderPersonDataCatalog;
import de.tum.cit.aet.hephaestus.reviews.answers.ReviewInputFiles;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepFixtures;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepView;
import de.tum.cit.aet.hephaestus.reviews.trace.ReviewStepsService;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewCallDTO.ContentState;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.fabric.FabricLayout;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.work.spi.OpenWork;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer.WaitReason;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.util.FileSystemUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * An admin tests a practice on work that no pull request holds: first on the live work, then two versions on one saved
 * copy of it. The sandbox and the providers are the doubles of {@link ScanEndToEndFixtures}.
 */
@Tag("integration")
class PracticeTestOnAnyWorkIntegrationTest extends ScanEndToEndFixtures {
    private static final String WORDS = "We return cups to the shelf.";
    private static final String THREAD_TS = "1700000000.000001";
    private static final String REPLY_TS = "1700000001.000001";

    private enum Kind {
        THREAD("chat.thread"),
        DOCUMENT("docs.document"),
        REPOSITORY("scm.repository");

        private final String item;

        Kind(String item) {
            this.item = item;
        }

        ItemKind item() {
            return new ItemKind(item);
        }
    }

    private record Tried(long workspace, String slug, long admin, ItemRef item, Practice practice) {}

    @Autowired
    private AgentRuntimeTestSupport runtime;

    @Autowired
    private WebTestClient client;

    @Autowired
    private ItemIndexService items;

    @Autowired
    private PracticeVersionService versions;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private OutlineDocumentRepository documents;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private TrialComparisons comparisons;

    @Autowired
    private SavedCases cases;

    @Autowired
    private CaseRetention retention;

    @Autowired
    private ReviewRequestTransactions transactions;

    @Autowired
    private ReviewPermission permission;

    /** Whether the admin can open the work in its tool. The tests of each tool prove the answer itself. */
    @Autowired
    private OpenWork openWork;

    @BeforeEach
    void openEveryWork() {
        doReturn(true).when(opens()).opens(anyLong(), any(), anyLong());
    }

    private OpenWork opens() {
        return AopTestUtils.getUltimateTargetObject(openWork);
    }

    private static final String EXPECTED = "/workspaces/{slug}/practice-trials/cases/{id}/expected";

    private WebTestClient.ResponseSpec putExpected(Tried tried, UUID id, long admin, Map<String, String> body) {
        return client.put()
                .uri(EXPECTED, tried.slug(), id)
                .headers(h -> h.setBearerAuth("mock-jwt-user-sub-" + admin))
                .bodyValue(body)
                .exchange();
    }

    private SavedCaseDTO setExpected(Tried tried, UUID id, ResultOutcome outcome) {
        return Objects.requireNonNull(putExpected(tried, id, tried.admin(), Map.of("outcome", outcome.name()))
                .expectStatus()
                .isOk()
                .expectBody(SavedCaseDTO.class)
                .returnResult()
                .getResponseBody());
    }

    @Test
    void shouldKeepTheOriginalTimeUntilTheOwnerChangesOrClearsTheAnswer() throws Exception {
        var tried = tried(Kind.DOCUMENT);
        var saved = save(tried);
        assertThat(saved.expected()).isNull();
        var id = saved.caseRef();
        var first =
                Objects.requireNonNull(setExpected(tried, id, ResultOutcome.MET).expected());
        assertThat(first.outcome()).isEqualTo(ResultOutcome.MET);
        assertThat(first.setByAccountId()).isEqualTo(tried.admin());
        assertThat(first.setAt()).isAfterOrEqualTo(saved.capturedAt());
        assertThat(setExpected(tried, id, ResultOutcome.MET).expected()).isEqualTo(first);
        var changed = Objects.requireNonNull(
                setExpected(tried, id, ResultOutcome.NOT_MET).expected());
        assertThat(changed.outcome()).isEqualTo(ResultOutcome.NOT_MET);
        assertThat(changed.setAt()).isAfter(first.setAt());
        var act = PersonActFixture.self(tried.admin());
        assertThat(cases.list(act, tried.workspace(), null, 10).content())
                .extracting(SavedCaseDTO::expected)
                .containsExactly(changed);
        client.delete()
                .uri(EXPECTED, tried.slug(), id)
                .headers(h -> h.setBearerAuth("mock-jwt-user-sub-" + tried.admin()))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.expected")
                .hasJsonPath()
                .jsonPath("$.expected")
                .isEmpty();
        assertThat(cases.list(act, tried.workspace(), null, 10)
                        .content()
                        .getFirst()
                        .expected())
                .isNull();
    }

    @Test
    void shouldRefuseInvalidAnswersAndIncompleteRows() throws Exception {
        var tried = tried(Kind.DOCUMENT);
        var id = save(tried).caseRef();
        for (var body :
                List.of(Map.<String, String>of(), Map.of("outcome", "UNKNOWN"), Map.of("outcome", "A".repeat(4096)))) {
            putExpected(tried, id, tried.admin(), body)
                    .expectStatus()
                    .isBadRequest()
                    .expectBody(Void.class);
        }
        var owner = PostgreSQLTestContainer.ownerJdbc();
        assertThatThrownBy(() -> owner.update("UPDATE calibration_capture SET expected_outcome='MET' WHERE id=?", id))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_calibration_capture_expected");
        assertThatThrownBy(() -> owner.update("UPDATE calibration_capture SET expected_at=now() WHERE id=?", id))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_calibration_capture_expected");
        setExpected(tried, id, ResultOutcome.DOES_NOT_APPLY);
        var expected =
                Objects.requireNonNull(cases.list(PersonActFixture.self(tried.admin()), tried.workspace(), null, 10)
                        .content()
                        .getFirst()
                        .expected());
        assertThat(expected.setByAccountId()).isEqualTo(tried.admin());
        assertThat(expected.outcome()).isEqualTo(ResultOutcome.DOES_NOT_APPLY);
    }

    @Test
    void shouldRefuseAnotherAdminAndRemoveTheAnswerAtExpiry(@Autowired WorkspaceRepository workspaces)
            throws Exception {
        var tried = tried(Kind.DOCUMENT);
        var id = save(tried).caseRef();
        var other = persistUser("other-" + System.nanoTime());
        ensureMembership(workspaces.findById(tried.workspace()).orElseThrow(), other, Membership.WorkspaceRole.ADMIN);
        long admin = claimed(accountId(other));
        var answer = Map.of("outcome", "MET");
        putExpected(tried, id, admin, answer).expectStatus().isNotFound().expectBody(Void.class);
        setExpected(tried, id, ResultOutcome.COULD_NOT_DETERMINE);
        var owner = PostgreSQLTestContainer.ownerJdbc();
        owner.update("""
                UPDATE calibration_capture SET captured_at=now()-interval '31 days',expires_at=now()-interval '1 day'
                WHERE id=?
                """, id);
        putExpected(tried, id, tried.admin(), answer)
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        client.delete()
                .uri(EXPECTED, tried.slug(), id)
                .headers(h -> h.setBearerAuth("mock-jwt-user-sub-" + tried.admin()))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        assertThat(storedCases(tried)).isOne();
        purge();
        assertThat(storedCases(tried)).isZero();
    }

    @Test
    void shouldExportAndEraseTheAnswerWithItsOwner(
            @Autowired EvidenceFolderPersonDataCatalog captures, @Autowired OwnerScope owners) throws Exception {
        var tried = tried(Kind.DOCUMENT);
        var id = save(tried).caseRef();
        setExpected(tried, id, ResultOutcome.NOT_MET);
        var person = new PersonScope(tried.admin(), List.of(), List.of());
        var store = store(captures, "calibration_capture");
        transactions.run(() -> {
            owners.fromPrincipal(PersonActFixture.self(tried.admin()));
            var selection = store.select(person);
            assertThat(store.export(selection, person)).singleElement().satisfies(row -> {
                assertThat(row.path("expected_outcome").asString()).isEqualTo("NOT_MET");
                assertThat(row.path("expected_at").isString()).isTrue();
            });
            assertThat(store.erase(selection, person)).isOne();
        });
        assertThat(storedCases(tried)).isZero();
    }

    @Test
    void shouldSendTheSameInputsWithAndWithoutAnExpectedAnswer(@Autowired JsonMapper mapper) throws Exception {
        var tried = tried(Kind.DOCUMENT);
        var id = save(tried).caseRef();
        var act = PersonActFixture.self(tried.admin());
        String version = Objects.requireNonNull(
                        tried.practice().getCurrentVersion().getId())
                .toString();
        var request = new ComparisonRequestDTO(id, List.of(version));
        var before = comparisons.start(act, tried.workspace(), UUID.randomUUID(), request);
        var original = inputsOf(before.reviewIds().getFirst(), mapper);
        var answer = setExpected(tried, id, ResultOutcome.NOT_MET);
        var after = comparisons.start(act, tried.workspace(), UUID.randomUUID(), request);
        var repeated = inputsOf(after.reviewIds().getFirst(), mapper);
        assertThat(repeated.keySet()).isEqualTo(original.keySet());
        original.forEach(
                (path, bytes) -> assertThat(repeated.get(path)).as(path).isEqualTo(bytes));
        assertThat(comparisons
                        .report(act, tried.workspace(), after.comparisonId())
                        .saved()
                        .expected())
                .isEqualTo(Objects.requireNonNull(answer.expected()));
    }

    private Map<String, byte[]> inputsOf(UUID trial, JsonMapper mapper) {
        var received = new AtomicReference<Map<String, byte[]>>();
        sandbox.observeWorkspace(received::set);
        assertTried(trial);
        var inputs = new TreeMap<>(Objects.requireNonNull(received.get()));
        var review = mapper.readValue(Objects.requireNonNull(inputs.get(ReviewInputFiles.FILE)), ObjectNode.class);
        assertThat(review.path("trial").asBoolean()).isTrue();
        assertThat(review.path("practices").size()).isOne();
        assertThat(review.path("workflows").isEmpty()).isFalse();
        // Each attempt gets its own deadline.
        assertThat(review.path("deadline").isIntegralNumber()).isTrue();
        review.remove("deadline");
        inputs.put(ReviewInputFiles.FILE, mapper.writeValueAsBytes(review));
        return inputs;
    }

    private UUID start(Tried tried) {
        return Objects.requireNonNull(client.post()
                        .uri("/workspaces/{slug}/practice-trials", tried.slug())
                        .headers(h -> h.setBearerAuth("mock-jwt-user-sub-" + tried.admin()))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .bodyValue(target(tried))
                        .exchange()
                        .expectStatus()
                        .isAccepted()
                        .expectBody(TrialDTO.class)
                        .returnResult()
                        .getResponseBody())
                .id();
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void shouldTestAPracticeOnTheWorkAndCompareItsVersionsOnOneSavedCopy(Kind kind, @Autowired FabricLayout layout)
            throws Exception {
        var tried = tried(kind);

        assertTried(start(tried));

        var saved = save(tried);
        var mirror = layout.root()
                .resolve("mirrors")
                .resolve(Long.toString(tried.workspace()))
                .resolve(tried.item().sourceId() + ".git");
        if (kind == Kind.REPOSITORY)
            assertThat(FileSystemUtils.deleteRecursively(mirror)).isTrue();
        var act = PersonActFixture.self(tried.admin());
        assertThat(cases.list(act, tried.workspace(), null, 10).content())
                .extracting(SavedCaseDTO::caseRef)
                .containsExactly(saved.caseRef());
        if (kind == Kind.REPOSITORY) assertThat(mirror).doesNotExist();
        var second = versions.append(
                tried.practice(),
                DefinitionTestFixtures.withCriteria(
                        runtime.currentDefinition(tried.workspace(), tried.practice()), "Name each decision."),
                tried.admin());
        var started = comparisons.start(
                act,
                tried.workspace(),
                UUID.randomUUID(),
                new ComparisonRequestDTO(
                        saved.caseRef(),
                        List.of(
                                Objects.requireNonNull(tried.practice()
                                                .getCurrentVersion()
                                                .getId())
                                        .toString(),
                                Objects.requireNonNull(second.getId()).toString())));
        assertThat(started.reviewIds()).hasSize(2);
        for (var compared : started.reviewIds()) assertTried(compared);
        if (kind == Kind.REPOSITORY) assertThat(mirror).isDirectory();
        assertThat(comparisons
                        .report(act, tried.workspace(), started.comparisonId())
                        .models())
                .containsOnlyKeys(started.reviewIds());

        endAccess(kind, tried);
        assertThat(cases.list(act, tried.workspace(), null, 10).content()).isEmpty();
        if (kind == Kind.THREAD) {
            purge();
            assertThat(storedCases(tried)).isOne();
            jdbc.update(
                    "UPDATE slack_monitored_channel SET consent_state='ACTIVE' WHERE workspace_id=?",
                    tried.workspace());
            assertThat(cases.list(act, tried.workspace(), null, 10).content())
                    .extracting(SavedCaseDTO::caseRef)
                    .containsExactly(saved.caseRef());
            jdbc.update(
                    "UPDATE slack_monitored_channel SET consent_state='REVOKED' WHERE workspace_id=?",
                    tried.workspace());
            purge();
            assertThat(storedCases(tried)).isZero();
        }
    }

    private AgentRunRef run(Tried tried, UUID trial) {
        return new AgentRunRef(
                Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT run_id FROM review_job WHERE workspace_id=? AND review_id=?",
                        UUID.class,
                        tried.workspace(),
                        trial)),
                tried.workspace());
    }

    @Test
    void shouldWithholdTheAnswerAndWaitBeforeAnotherCallWhenTheChannelPauses() throws Exception {
        var tried = tried(Kind.THREAD);
        var trial = start(tried);
        var next = new AtomicReference<ReviewPermission.Decision>();
        runtime.settleWith(trial, () -> {
            endAccess(Kind.THREAD, tried);
            next.set(transactions.write(() -> permission.askHeld(run(tried, trial))));
        });
        assertThat(next.get()).isEqualTo(new ReviewPermission.Later(WaitReason.PAUSED));
        assertThat(jdbc.queryForMap("SELECT status,stop_reason FROM review WHERE id=?", trial))
                .containsEntry("status", "CANCELLED")
                .containsEntry("stop_reason", "AUTHORITY_CHANGED");
        assertThat(jdbc.queryForMap("SELECT state,reason FROM review_item WHERE review_id=?", trial))
                .containsEntry("state", "WITHHELD")
                .containsEntry("reason", "NOT_RUN");
        assertThat(hasReport(trial)).isFalse();
    }

    @Test
    void shouldEndAnOpenTrialAndItsCaseWhenTheRepositoryLeavesTheWorkspace() throws Exception {
        var tried = tried(Kind.REPOSITORY);
        save(tried);
        var trial = start(tried);
        assertThat(jdbc.update("DELETE FROM repository_to_monitor WHERE workspace_id=?", tried.workspace()))
                .isOne();
        assertThat(permission.ask(run(tried, trial)))
                .isEqualTo(new ReviewPermission.Never(ReviewPermission.Why.GONE, null));
        runtime.settle(trial);
        assertThat(jdbc.queryForObject("SELECT status FROM review WHERE id=?", String.class, trial))
                .isEqualTo("CANCELLED");
        assertThat(hasReport(trial)).isFalse();
        purge();
        assertThat(storedCases(tried)).isZero();
        assertThat(refusal(tried)).contains("work-unreadable.item-not-visible");
    }

    private TrialDTO read(Tried tried, UUID trial) {
        return Objects.requireNonNull(client.get()
                .uri("/workspaces/{slug}/practice-trials/{id}", tried.slug(), trial)
                .headers(h -> h.setBearerAuth("mock-jwt-user-sub-" + tried.admin()))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(TrialDTO.class)
                .returnResult()
                .getResponseBody());
    }

    /** A call without a request still acts as the signed-in admin. */
    private static <T> T asAdmin(Tried tried, Supplier<T> call) {
        var token = Jwt.withTokenValue("test")
                .header("alg", "ES256")
                .subject(Long.toString(tried.admin()))
                .jti(UUID.randomUUID().toString())
                .build();
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new JwtAuthenticationToken(token));
        SecurityContextHolder.setContext(context);
        try {
            return call.get();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private void assertDetailWithheld(Tried tried, TrialDTO before, PracticeTrialService trials) {
        var current = read(tried, before.id());
        assertThat(current.outcomeRemoved()).isFalse();
        var outcome = Objects.requireNonNull(current.outcome());
        assertThat(outcome.outcome())
                .isEqualTo(Objects.requireNonNull(before.outcome()).outcome());
        assertThat(outcome.summary()).isEmpty();
        assertThat(outcome.explanation()).isEmpty();
        assertThat(outcome.citations()).isEmpty();
        assertThat(outcome.problems()).isEmpty();
        assertThat(outcome.notRead()).isNull();
        assertThat(asAdmin(
                        tried,
                        () -> trials.forClient(tried.workspace(), before, tried.admin())
                                .mayReadDetail()))
                .isFalse();
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void shouldShowOnlyTheOutcomeToAnAdminWhoCannotOpenTheWorkAnyMore(
            Kind kind, @Autowired PracticeTrialService trials, @Autowired ReviewStepsService steps) throws Exception {
        var tried = tried(kind);
        var trial = start(tried);
        assertTried(trial);
        long ws = tried.workspace();
        var job = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM review_job WHERE workspace_id=? AND review_id=?", UUID.class, ws, trial));
        var step = ReviewStepFixtures.store(
                ws, job, "read", ReviewStepView.State.SUCCEEDED, "{\"answer\":\"%s\"}".formatted(WORDS));
        assertThat(Objects.requireNonNull(asAdmin(tried, () -> steps.one(ws, trial, step, tried.admin())))
                        .call()
                        .contentState())
                .isEqualTo(ContentState.KEPT);
        var saved = save(tried);
        var before = read(tried, trial);
        assertThat(Objects.requireNonNull(before.outcome()).summary()).isNotEmpty();
        // Slack and Outline do not confirm the reader here, so only the repository has a title and a link to hide.
        if (kind == Kind.REPOSITORY) assertThat(saved.reference()).isNotEqualTo(ProviderReference.UNAVAILABLE);

        doReturn(false)
                .when(opens())
                .opens(eq(tried.workspace()), any(), eq(tried.item().itemId()));

        assertDetailWithheld(tried, before, trials);
        // A step of the trial quotes the work, so it closes with the work.
        var closed = Objects.requireNonNull(asAdmin(tried, () -> steps.one(ws, trial, step, tried.admin())));
        assertThat(closed.call().contentState()).isEqualTo(ContentState.HIDDEN);
        assertThat(closed.answer()).isNull();
        // The case stays for tests, without the words and the address of the work.
        assertThat(cases.list(PersonActFixture.self(tried.admin()), tried.workspace(), null, 10)
                        .content())
                .containsExactly(saved.withoutWork());
        for (var path : List.of("", "/cases"))
            client.post()
                    .uri("/workspaces/{slug}/practice-trials" + path, tried.slug())
                    .headers(h -> h.setBearerAuth("mock-jwt-user-sub-" + tried.admin()))
                    .header("Idempotency-Key", UUID.randomUUID().toString())
                    .bodyValue(path.isEmpty() ? target(tried) : Map.of("trial", target(tried)))
                    .exchange()
                    .expectStatus()
                    .isNotFound()
                    .expectBody(Void.class);
    }

    @Test
    void shouldHideDetailsUntilTheChannelAndItsConnectionAreAvailable(
            @Autowired ConnectionProblemService problems, @Autowired PracticeTrialService trials) throws Exception {
        var tried = tried(Kind.THREAD);
        var trial = start(tried);
        assertTried(trial);
        var before = read(tried, trial);
        assertThat(Objects.requireNonNull(before.outcome()).citations()).isNotEmpty();

        endAccess(Kind.THREAD, tried);
        assertDetailWithheld(tried, before, trials);
        long ws = tried.workspace();
        jdbc.update("UPDATE slack_monitored_channel SET consent_state='ACTIVE' WHERE workspace_id=?", ws);
        assertThat(read(tried, trial)).isEqualTo(before);

        long connection = Objects.requireNonNull(
                jdbc.queryForObject("SELECT id FROM connection WHERE workspace_id=? AND kind='SLACK'", Long.class, ws));
        problems.report(connection, ws, ConnectionProblemType.CREDENTIAL_REFUSED, false);
        assertDetailWithheld(tried, before, trials);
        problems.report(connection, ws, ConnectionProblemType.CREDENTIAL_REFUSED, true);
        assertThat(read(tried, trial)).isEqualTo(before);
    }

    @Test
    void shouldWithholdACopiedAuthorsWordsWhileOptOutWaitsForTheFence(
            @Autowired SlackParticipantConsentService consent,
            @Autowired ConversationContextFence fence,
            @Autowired ReviewStepsService steps,
            @Autowired PracticeTrialService trials)
            throws Exception {
        var tried = tried(Kind.THREAD);
        long ws = tried.workspace();
        jdbc.update(
                "UPDATE slack_message SET author_slack_user_id='U2',author_account_id=NULL WHERE workspace_id=? AND slack_ts=?",
                ws,
                THREAD_TS);
        var trial = start(tried);
        assertTried(trial);
        var before = read(tried, trial);
        assertThat(Objects.requireNonNull(before.outcome()).citations()).isNotEmpty();
        var job = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM review_job WHERE workspace_id=? AND review_id=?", UUID.class, ws, trial));
        var step = ReviewStepFixtures.store(
                ws, job, "read", ReviewStepView.State.SUCCEEDED, "{\"answer\":\"%s\"}".formatted(WORDS));
        assertThat(Objects.requireNonNull(asAdmin(tried, () -> steps.one(ws, trial, step, tried.admin()))
                                .answer())
                        .asString())
                .isEqualTo(WORDS);
        var team = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT slack_team_id FROM slack_monitored_channel WHERE workspace_id=?", String.class, ws));
        var running = start(tried);
        var next = new AtomicReference<ReviewPermission.Decision>();
        var held = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var holder = CompletableFuture.runAsync(() -> transactions.run(() -> {
            fence.exclude(List.of(ws));
            held.countDown();
            try {
                assertThat(release.await(50, TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(interrupted);
            }
        }));
        try {
            assertThat(held.await(10, TimeUnit.SECONDS)).isTrue();
            var now = Instant.now();
            runtime.settleWith(running, () -> {
                assertThat(consent.recordChannelMessageOptOut(ws, team, List.of("U2"), null, now))
                        .containsExactly("U2");
                next.set(transactions.write(() -> permission.askHeld(run(tried, running))));
            });
            assertThat(next.get()).isEqualTo(new ReviewPermission.Never(ReviewPermission.Why.GONE, null));
            assertThat(hasReport(running)).isFalse();
            assertThat(jdbc.queryForObject("SELECT state FROM review_item WHERE review_id=?", String.class, running))
                    .isEqualTo("WITHHELD");
            assertThat(hasReport(trial)).isTrue();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM slack_message WHERE workspace_id=?", Long.class, ws))
                    .isOne();
            assertDetailWithheld(tried, before, trials);
            var hidden = asAdmin(tried, () -> steps.one(ws, trial, step, tried.admin()));
            assertThat(hidden.call().contentState()).isEqualTo(ContentState.HIDDEN);
            assertThat(hidden.answer()).isNull();
            assertThat(consent.recordChannelMessageOptIn(ws, team, "U2", now.plusSeconds(1)))
                    .isTrue();
            assertDetailWithheld(tried, before, trials);
        } finally {
            release.countDown();
            holder.get(10, TimeUnit.SECONDS);
        }
    }

    private boolean hasReport(UUID trial) {
        return Boolean.TRUE.equals(
                jdbc.queryForObject("SELECT report IS NOT NULL FROM review WHERE id=?", Boolean.class, trial));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldStopAndClearTrialsThatCopiedAnotherParticipantEvenWithoutAnAccount(
            boolean deferred, @Autowired SlackPersonErasureService erasure) throws Exception {
        var tried = tried(Kind.THREAD);
        long ws = tried.workspace();
        jdbc.update(
                "UPDATE slack_message SET author_slack_user_id='U2',author_account_id=NULL WHERE workspace_id=? AND slack_ts=?",
                ws,
                REPLY_TS);
        var complete = start(tried);
        assertTried(complete);
        assertThat(hasReport(complete)).isTrue();
        var open = start(tried);
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.SLACK, "https://slack.com")
                .orElseThrow();
        var team = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT slack_team_id FROM slack_monitored_channel WHERE workspace_id=?", String.class, ws));
        var identity = new PersonIdentity(Objects.requireNonNull(provider.getId()), "U2", team);
        sandbox.crashAfterNextStage(ignored -> {
            if (deferred) {
                transactions.run(() -> erasure.onOptOutResultErasure(
                        new SlackPersonErasureService.OptOutResultErasure(ws, null, identity)));
            } else erasure.erasePerson(ws, team, null, "U2");
            assertThat(hasReport(complete)).isFalse();
        });
        runtime.settle(open);
        assertThat(jdbc.queryForObject("SELECT status FROM review WHERE id=?", String.class, open))
                .isEqualTo("CANCELLED");
        assertThat(hasReport(open)).isFalse();
    }

    @Test
    void shouldExportAndEraseCopiesForAContributorOfTheRepository(
            @Autowired EvidenceFolderPersonDataCatalog captures, @Autowired PracticesPersonDataCatalog practices)
            throws Exception {
        var tried = tried(Kind.REPOSITORY);
        long contributor = Objects.requireNonNull(
                persistUser("contributor-" + System.nanoTime()).getId());
        new SchemaRowSeeder(jdbc)
                .insert(
                        "git_commit",
                        Map.of(
                                "repository_id",
                                Objects.requireNonNull(tried.item().sourceId()),
                                "sha",
                                "a".repeat(40),
                                "author_id",
                                contributor,
                                "message",
                                "Return the cups"));
        var person = new PersonScope(null, List.of(), List.of(contributor));
        save(tried);
        var trial = start(tried);
        assertTried(trial);
        var reports = store(practices, "trial");
        var casesOfPerson = store(captures, "calibration_capture");
        transactions.run(() -> assertThat(casesOfPerson.erase(casesOfPerson.select(person), person))
                .isOne());
        assertThat(storedCases(tried)).isZero();
        transactions.run(() -> {
            var selected = reports.select(person);
            assertThat(reports.export(selected, person)).singleElement().satisfies(row -> {
                assertThat(row.path("id").asString()).isEqualTo(trial.toString());
                assertThat(row.has("report")).isFalse();
            });
            assertThat(reports.erase(selected, person)).isOne();
        });
        assertThat(hasReport(trial)).isFalse();
    }

    private static PersonDataCatalog.Store store(PersonDataCatalog catalog, String name) {
        return catalog.contributors().stream()
                .filter(c -> c.store().equals(name))
                .map(PersonDataCatalog.Store.class::cast)
                .findFirst()
                .orElseThrow();
    }

    /** An edit keeps the message, as for a comment on a pull request. */
    @ParameterizedTest
    @ValueSource(strings = {"", "A reply"})
    void shouldEndTheSavedThreadWhenAMessageIsDeletedAndNotWhenItIsEdited(String original) throws Exception {
        var tried = tried(Kind.THREAD);
        jdbc.update(
                "UPDATE slack_message SET text=? WHERE workspace_id=? AND slack_ts=?",
                original,
                tried.workspace(),
                REPLY_TS);
        save(tried);
        jdbc.update(
                "UPDATE slack_message SET text='  ', edited_at=now() WHERE workspace_id=? AND slack_ts=?",
                tried.workspace(),
                REPLY_TS);
        purge();
        assertThat(storedCases(tried)).isOne();

        jdbc.update(
                "UPDATE slack_message SET text=NULL, deleted_at=now() WHERE workspace_id=? AND slack_ts=?",
                tried.workspace(),
                REPLY_TS);
        assertThat(cases.list(PersonActFixture.self(tried.admin()), tried.workspace(), null, 10)
                        .content())
                .isEmpty();
        purge();
        assertThat(storedCases(tried)).isZero();
    }

    /** Only a scan runs such a practice, on each file that it lists. */
    @Test
    void shouldRefuseToTestAPracticeForFilesOnTheWholeRepositoryOrOnOneFile() throws Exception {
        var upstream = upstream(Map.of("src/Main.java", WORDS + "\n"));
        var workspace = upstream.workspace();
        long admin = claimed(accountId(upstream.admin()));
        var files = practice(workspace, "clear-files", List.of("src/**"), List.of());
        var file = items.upsert(new ItemRegistration(
                workspace.getId(),
                new ItemKind("scm.file"),
                null,
                upstream.repository().itemId(),
                "src/Main.java"));
        assertThat(refusal(new Tried(
                        workspace.getId(), workspace.getWorkspaceSlug(), admin, upstream.repository(), files)))
                .contains("trial.refused.other-kind");
        assertThat(refusal(new Tried(workspace.getId(), workspace.getWorkspaceSlug(), admin, file, files)))
                .contains("review.refused.trial-kind-unreadable");
    }

    private String refusal(Tried tried) {
        return Objects.requireNonNull(client.post()
                        .uri("/workspaces/{slug}/practice-trials", tried.slug())
                        .headers(h -> h.setBearerAuth("mock-jwt-user-sub-" + tried.admin()))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .bodyValue(target(tried))
                        .exchange()
                        .expectStatus()
                        .isEqualTo(422)
                        .expectBody(JsonNode.class)
                        .returnResult()
                        .getResponseBody())
                .toString();
    }

    private void assertTried(UUID trial) {
        runtime.settle(trial);
        assertThat(jdbc.queryForMap("SELECT status, stop_reason FROM review WHERE id=?", trial))
                .containsEntry("status", "COMPLETE")
                .containsEntry("stop_reason", null);
        assertThat(jdbc.queryForObject("SELECT state FROM review_item WHERE review_id=?", String.class, trial))
                .isEqualTo("TRIED");
    }

    private static Map<String, String> target(Tried tried) {
        return Map.of(
                "practiceSlug",
                tried.practice().getSlug(),
                "itemId",
                Long.toString(tried.item().itemId()));
    }

    private SavedCaseDTO save(Tried tried) {
        return Objects.requireNonNull(client.post()
                .uri("/workspaces/{slug}/practice-trials/cases", tried.slug())
                .headers(h -> h.setBearerAuth("mock-jwt-user-sub-" + tried.admin()))
                .bodyValue(Map.of("trial", target(tried)))
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(SavedCaseDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private void purge() {
        ScheduledLocks.free(jdbc, CaseRetention.class, "purge");
        retention.purge();
    }

    private long storedCases(Tried tried) {
        return Objects.requireNonNull(PostgreSQLTestContainer.ownerJdbc()
                .queryForObject(
                        "SELECT count(*) FROM calibration_capture WHERE workspace_id=?",
                        Long.class,
                        tried.workspace()));
    }

    private Tried tried(Kind kind) throws Exception {
        var upstream = upstream(Map.of("src/Main.java", WORDS + "\n"));
        var workspace = upstream.workspace();
        long admin = claimed(accountId(upstream.admin()));
        var item = switch (kind) {
            case THREAD -> thread(workspace);
            case DOCUMENT -> document(workspace);
            case REPOSITORY -> upstream.repository();
        };
        var base = DefinitionTestFixtures.definition(kind.item(), "Name the decision", "Name the decision.", null);
        var definition = base.about() != null
                ? base
                : new PracticeDefinition(
                        base.name(),
                        new ReviewOn(List.of(), Map.of()),
                        null,
                        null,
                        base.reads(),
                        base.reviewedBy(),
                        base.criteria(),
                        null,
                        null,
                        false,
                        base.guidance());
        var practice = versions.create(new PracticeVersionService.NewPractice(
                workspace.getId(), "decision", kind.item(), definition, null, 0, null));
        if (kind == Kind.REPOSITORY) {
            sandbox.judgeFiles((slug, path) -> ReviewSandboxStub.Judgement.met());
            sandbox.judgeRepository(slug -> ReviewSandboxStub.Judgement.notMet("No file names the decision"));
        } else sandbox.quote(WORDS);
        return new Tried(workspace.getId(), workspace.getWorkspaceSlug(), admin, item, practice);
    }

    /** What hides the work: the consent of the channel, the connection, or the access to the repository. */
    private void endAccess(Kind kind, Tried tried) {
        switch (kind) {
            case THREAD ->
                jdbc.update(
                        "UPDATE slack_monitored_channel SET consent_state='PAUSED' WHERE workspace_id=?",
                        tried.workspace());
            case DOCUMENT ->
                jdbc.update(
                        "UPDATE connection SET state='DISCONNECTED' WHERE workspace_id=? AND kind='OUTLINE'",
                        tried.workspace());
            case REPOSITORY ->
                jdbc.update(
                        "UPDATE repository_to_monitor SET repository_visibility_confirmed_at=NULL,"
                                + " public_observation_at=NULL WHERE workspace_id=?",
                        tried.workspace());
        }
    }

    private long claimed(long id) {
        var account = accounts.findById(id).orElseThrow();
        account.claim();
        accounts.saveAndFlush(account);
        return id;
    }

    private ItemRef thread(Workspace workspace) {
        long id = workspace.getId();
        String team = team();
        var connection = new Connection(id, IntegrationKind.SLACK, new SlackConfig(team, null, null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connections.saveAndFlush(connection);
        long author = author(workspace, IdentityProviderType.SLACK, "https://slack.com", team, "U1");
        var slack = new SlackThreadTestSupport(jdbc, connection.getId());
        slack.seedChannel(id, team, "C1", "ACTIVE");
        slack.seedThread(id, "C1", THREAD_TS, REPLY_TS, 2, "{" + author + "}");
        slack.seedMessage(id, team, "C1", THREAD_TS, THREAD_TS, WORDS);
        slack.seedMessage(id, team, "C1", REPLY_TS, THREAD_TS, "Then we wash them.");
        jdbc.update("UPDATE slack_message SET author_account_id=? WHERE workspace_id=?", author, id);
        long thread = Objects.requireNonNull(
                jdbc.queryForObject("SELECT id FROM slack_thread WHERE workspace_id=?", Long.class, id));
        return items.importRoot(new ItemRegistration(id, Kind.THREAD.item(), thread, null, null), connection.getId());
    }

    private ItemRef document(Workspace workspace) {
        String team = team();
        var connection = new Connection(workspace.getId(), IntegrationKind.OUTLINE, new OutlineConfig(OUTLINE, team));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connection = connections.saveAndFlush(connection);
        author(workspace, IdentityProviderType.OUTLINE, OUTLINE, team, "creator");
        var document = new OutlineDocument();
        document.setWorkspaceId(workspace.getId());
        document.setConnectionId(connection.getId());
        document.setDocumentId("document");
        document.setSlug("document");
        document.setTitle("Cups");
        document.setCollectionId("collection");
        document.setBodyMarkdown(WORDS);
        document.setContentHash("cups");
        document.setCreatedBySubject("creator");
        document.setCreatedByName("Creator");
        document = documents.saveAndFlush(document);
        return items.importRoot(
                new ItemRegistration(workspace.getId(), Kind.DOCUMENT.item(), document.getId(), null, null),
                connection.getId());
    }

    private void link(Account account, IdentityProvider provider, String subject, @Nullable String team) {
        var identity = new Identity();
        identity.setAccount(account);
        identity.setProviderId(Objects.requireNonNull(provider.getId()));
        identity.setProviderUserKey(subject);
        if (team != null) identity.setProviderTeamId(team);
        identity.setLinkedVia(Identity.LinkedVia.ROSTER);
        identities.saveAndFlush(identity);
    }

    private static String team() {
        return "T" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
    }

    private long author(Workspace workspace, IdentityProviderType type, String server, String team, String subject) {
        var provider = providers
                .findByTypeAndServerUrl(type, server)
                .orElseGet(() -> providers.save(new IdentityProvider(type, server)));
        var account = accounts.save(new Account("Author " + UUID.randomUUID()));
        link(account, provider, subject, team);
        // A review covers only a member who has an account at the workspace's repository host.
        link(account, ensureGitHubProvider(), team, null);
        long id = Objects.requireNonNull(account.getId());
        memberships.createMembership(workspace, id, Membership.WorkspaceRole.MEMBER);
        return id;
    }
}
