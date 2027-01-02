package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations;
import de.tum.cit.aet.hephaestus.context.entities.items.item.ItemRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.DiscussionEntries;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.OpenWork;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedSources;
import de.tum.cit.aet.hephaestus.context.evidence.WorkTools;
import de.tum.cit.aet.hephaestus.context.evidence.capture.CapturedReferences;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocument;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.evaluation.cases.Expectations;
import de.tum.cit.aet.hephaestus.evaluation.runs.dto.ItemTestResultDTO;
import de.tum.cit.aet.hephaestus.evaluation.runs.dto.TrialOutcomeDTO;
import de.tum.cit.aet.hephaestus.learning.LearningEntries;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextFilter;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonActFixture;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.telemetry.logging.RequestCorrelationFilter;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.web.ApiPath;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.TrialReviews.DetailWithheldReason;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.TrialFinished;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PublishedCriteria;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.testconfig.SlackThreadTestSupport;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import jakarta.servlet.Filter;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.test.web.servlet.client.MockMvcWebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * An admin tests a practice on work that no pull request holds: first on the live work, then two versions on one saved
 * copy of it. The sandbox and the providers run as test doubles.
 */
@Tag("integration")
class PracticeTestOnAnyWorkIntegrationTest extends PracticeTrialFixtures {
    private static final String WORDS = "We return cups to the shelf.";
    private static final String THREAD_TS = "1700000000.000001";
    private static final String REPLY_TS = "1700000001.000001";

    private enum Kind {
        THREAD("slack.thread"),
        DOCUMENT("outline.document");

        private final String item;

        Kind(String item) {
            this.item = item;
        }

        ItemKind item() {
            return new ItemKind(item);
        }
    }

    private record Tried(
            long workspace, String slug, long admin, ItemRef item, LearningEntries.Entry practice, long workflow) {}

    @Autowired
    private WebTestClient client;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private PublishedCriteria criteria;

    @Autowired
    private LearningEntries learning;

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
    private SavedCases cases;

    @Autowired
    private CaseRetention retention;

    @Autowired
    private ReviewRequestTransactions transactions;

    /** Whether the admin can open the work in its tool. The tests of each tool prove the answer itself. */
    @Autowired
    private OpenWork openWork;

    /** The access check of each tool has its own tests. Here a test says what the check answers. */
    @Autowired
    private SourceOperations sources;

    /** A saved case also keeps the whole work. The tests of the work tools prove that copy, so here it only names
     * the messages that it read. */
    @MockitoSpyBean
    private WorkTools tools;

    @BeforeEach
    void openEveryWork() {
        doAnswer(call -> {
                    PinnedSources.Access access = call.getArgument(0);
                    jdbc.queryForList(
                                    "SELECT id FROM slack.message WHERE workspace_id=?",
                                    Long.class,
                                    access.workspaceId())
                            .forEach(id -> CapturedReferences.include(DiscussionEntries.Kind.MESSAGE, id));
                    return null;
                })
                .when(tools)
                .saveCase(any(), any(), anyLong(), any());
        doReturn(true).when(opens()).opens(anyLong(), any(), anyLong());
        when(sources.permits(any(), any(), any(), any())).thenReturn(true);
        when(sources.captureCase(any(), any(), any()))
                .thenAnswer(call -> Optional.of(copy(call.getArgument(0), call.getArgument(2))));
    }

    private static SourceOperations.Snapshot copy(SourceOperations.Access access, String revision) {
        var now = Instant.now();
        return new SourceOperations.Snapshot(
                revision,
                now,
                now.plusSeconds(60),
                List.of("origin/item"),
                List.of(access.accountId()),
                List.of(new SourceOperations.Section("record", "complete", List.of(), List.of())),
                "proof");
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void shouldSayWhyACaseIsNotSavedWhenItsToolDoesNotConfirmTheAccess(Kind kind) throws Exception {
        var tried = tried(kind);
        doReturn(Optional.empty()).when(sources).captureCase(any(), any(), any());

        post(tried)
                .expectStatus()
                .isEqualTo(422)
                .expectBody()
                .jsonPath("$.label.code")
                .isEqualTo("review.refused.case-work-unreadable");
        assertThat(storedCases(tried)).isZero();
    }

    @Test
    void shouldKeepNoCopyOfACaseThatIsNotStored() throws Exception {
        var tried = tried(Kind.THREAD);
        doAnswer(call -> {
                    endAccess(Kind.THREAD, tried);
                    return Optional.of(copy(call.getArgument(0), call.getArgument(2)));
                })
                .when(sources)
                .captureCase(any(), any(), any());

        post(tried).expectStatus().isEqualTo(409).expectBody(Void.class);
        assertThat(storedCases(tried)).isZero();
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForList(
                                "SELECT state FROM artifact WHERE workspace_id=?", String.class, tried.workspace()))
                .containsExactly("deleted");
    }

    @Autowired
    private Expectations expectations;

    private OpenWork opens() {
        return AopTestUtils.getUltimateTargetObject(openWork);
    }

    @Test
    void shouldPurgeAnExpiredCase() throws Exception {
        var tried = tried(Kind.DOCUMENT);
        var id = save(tried).caseRef();
        var owner = PostgreSQLTestContainer.ownerJdbc();
        owner.update("""
                UPDATE evaluation_case SET captured_at=now()-interval '25 months'
                WHERE id=?
                """, id);
        assertThat(storedCases(tried)).isOne();
        purge();
        assertThat(storedCases(tried)).isZero();
    }

    /** The setting adopts a workflow by its trials on these cases, so a case of someone else must not count. */
    @Test
    void shouldRefuseACaseOfAnotherWorkspaceOrAdminForAnAdoptionLikeAnUnknownOne(
            @Autowired WorkspaceRepository workspaces, @Autowired WebApplicationContext application) throws Exception {
        // Compare all application headers without the HTTP connector's clock. Reuse the same browser cookie.
        var browser = MockMvcWebTestClient.bindToApplicationContext(application)
                .filters(
                        application.getBean(RequestCorrelationFilter.class),
                        application.getBean("springSecurityFilterChain", Filter.class),
                        application.getBean(WorkspaceContextFilter.class))
                .configureClient()
                .baseUrl("http://localhost" + ApiPath.PREFIX)
                .defaultCookie("__Host-XSRF-TOKEN", UUID.randomUUID().toString())
                .build();
        var here = tried(Kind.DOCUMENT);
        var elsewhere = tried(Kind.DOCUMENT);
        var user = persistUser("both-" + System.nanoTime());
        for (var tried : List.of(here, elsewhere))
            ensureMembership(
                    workspaces.findById(tried.workspace()).orElseThrow(), user, Membership.WorkspaceRole.ADMIN);
        long admin = claimed(accountId(user));
        var local = as(admin, here);
        var own = caseForAdoption(local);
        var refusal = refusedAdoption(browser, local, new ChosenCase(UUID.randomUUID(), own.expectationVersion()));

        assertThat(refusedAdoption(browser, local, caseForAdoption(as(admin, elsewhere))))
                .as("their own case, but of another workspace")
                .isEqualTo(refusal);
        assertThat(refusedAdoption(browser, local, caseForAdoption(here)))
                .as("the case of another admin of this workspace")
                .isEqualTo(refusal);
        assertThat(adoptionRows(elsewhere)).isEmpty();

        adoptBy(browser, local, own, 0)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.setting.cases[0].id")
                .isEqualTo(own.id().toString());
        assertThat(adoptionRows(here)).containsExactlyInAnyOrder("head", "decision");
    }

    private static final String WORKFLOW = "adopted-by-trials";

    /** A saved case, as the adoption setting names it. */
    private record ChosenCase(UUID id, String expectationVersion) {}

    private static Tried as(long admin, Tried tried) {
        return new Tried(tried.workspace(), tried.slug(), admin, tried.item(), tried.practice(), tried.workflow());
    }

    private ChosenCase caseForAdoption(Tried tried) {
        var id = save(tried).caseRef();
        var key = new Expectations.Key(id, tried.practice().id(), null, null);
        long version = tried.practice().versionId();
        var saved = expectations.write(
                tried.workspace(),
                tried.admin(),
                key,
                new Expectations.Answer(version, CheckOutcome.MET, "The decision is clear.", 0));
        return new ChosenCase(
                id, Objects.requireNonNull(saved.current()).changedAt().toString());
    }

    @Test
    void shouldPauseAutomaticAdoptionUntilTheAdminReplacesTheChangedCase(
            @Autowired ApplicationEventPublisher events, @Autowired TransactionTemplate transaction) throws Exception {
        var tried = tried(Kind.DOCUMENT);
        var chosen = caseForAdoption(tried);
        adoptBy(client, tried, chosen, 0)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.setting.revision")
                .isEqualTo(1);
        var before = Objects.requireNonNull(expectations
                        .ofCases(tried.workspace(), List.of(chosen.id()))
                        .get(chosen.id()))
                .getFirst();
        var changed = expectations.write(
                tried.workspace(),
                tried.admin(),
                before.key(),
                new Expectations.Answer(
                        before.decidedAtVersionId(),
                        CheckOutcome.NOT_MET,
                        "The reason is missing.",
                        before.revision()));
        assertThat(changed.saved()).isTrue();
        var revised = new ChosenCase(
                chosen.id(),
                Objects.requireNonNull(changed.current()).changedAt().toString());

        OrganizationJobs.workspace(tried.workspace())
                .run(() -> transaction.executeWithoutResult(status -> events.publishEvent(
                        new TrialFinished(tried.workspace(), tried.admin(), UUID.randomUUID(), WORKFLOW))));

        await().untilAsserted(() -> assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForList("""
                SELECT setting->>'paused' FROM workflow_decision
                WHERE workspace_id=? AND workflow_key=? AND revision=2 AND admin_id IS NULL AND adoption IS NULL
                """, String.class, tried.workspace(), WORKFLOW))
                .containsExactly("CASE_UNAVAILABLE_OR_CHANGED"));
        adoptBy(client, tried, revised, 2).expectStatus().isBadRequest();
        var replacement = caseForAdoption(tried);
        adoptBy(client, tried, replacement, 2)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.setting.revision")
                .isEqualTo(3)
                .jsonPath("$.setting.cases[0].id")
                .isEqualTo(replacement.id().toString())
                .jsonPath("$.paused")
                .doesNotExist();
    }

    @Test
    void shouldAnswerAStaleChangeOfAWorkflowWithAConflictAndStoreNothing() throws Exception {
        var tried = tried(Kind.DOCUMENT);
        Map<String, Map<String, Object>> stale = Map.of(
                "edit",
                Map.of("draftRevision", 7, "op", "write", "files", Map.of("workflow.ts", "x"), "practices", Map.of()),
                "setting",
                Map.of("revision", 7, "mode", "manual", "cases", List.of(), "requireRepair", false),
                "adopt",
                Map.of("expectedSetting", 7, "version", "1", "runs", List.of(), "practices", Map.of()));
        stale.forEach((action, change) -> {
            var body = new HashMap<>(change);
            body.put("workflow", WORKFLOW);
            client.post()
                    .uri("/workspaces/{slug}/calibration/" + action, tried.slug())
                    .headers(h -> h.setBearerAuth("mock-jwt-user-sub-" + tried.admin()))
                    .bodyValue(body)
                    .exchange()
                    .expectStatus()
                    .isEqualTo(HttpStatus.CONFLICT);
        });
        assertThat(adoptionRows(tried)).doesNotContain("decision");
    }

    private WebTestClient.ResponseSpec adoptBy(WebTestClient browser, Tried tried, ChosenCase saved, long revision) {
        return browser.post()
                .uri("/workspaces/{slug}/calibration/setting", tried.slug())
                .headers(h -> h.setBearerAuth("mock-jwt-user-sub-" + tried.admin()))
                .bodyValue(Map.of(
                        "workflow",
                        WORKFLOW,
                        "revision",
                        revision,
                        "mode",
                        "automatic",
                        "cases",
                        List.of(saved),
                        "requireRepair",
                        false,
                        "maxCostUsd",
                        1))
                .exchange();
    }

    private record Refusal(HttpHeaders headers, ObjectNode body) {}

    private Refusal refusedAdoption(WebTestClient browser, Tried tried, ChosenCase saved) {
        var check = adoptBy(browser, tried, saved, 0)
                .expectStatus()
                .isNotFound()
                .expectBody(ObjectNode.class)
                .returnResult();
        var body = Objects.requireNonNull(check.getResponseBody());
        var headers = HttpHeaders.copyOf(check.getResponseHeaders());
        String trace = body.path("requestId").asString("");
        assertThat(trace).isNotBlank();
        assertThat(headers.get("X-Request-Id")).containsExactly(trace);
        headers.remove("X-Request-Id");
        body.remove("requestId");
        assertThat(adoptionRows(tried)).isEmpty();
        return new Refusal(headers, body);
    }

    private List<@Nullable String> adoptionRows(Tried tried) {
        return PostgreSQLTestContainer.ownerJdbc()
                .queryForList("""
                        SELECT 'head' FROM workflow_head WHERE workspace_id=? AND workflow_key=?
                        UNION ALL
                        SELECT 'decision' FROM workflow_decision WHERE workspace_id=? AND workflow_key=?
                        """, String.class, tried.workspace(), WORKFLOW, tried.workspace(), WORKFLOW);
    }

    @Test
    void shouldExportAndEraseTheCaseWithItsOwner(
            @Autowired List<PersonDataCatalog> catalogs, @Autowired OwnerScope owners) throws Exception {
        var tried = tried(Kind.DOCUMENT);
        var id = caseForAdoption(tried).id();
        var person = new PersonScope(tried.admin(), List.of(), List.of());
        var store = store(catalogs, "evaluation_case");
        transactions.run(() -> {
            owners.fromPrincipal(PersonActFixture.self(tried.admin()));
            var selection = store.select(person);
            assertThat(store.export(selection, person)).singleElement().satisfies(row -> {
                assertThat(row.path("id").asString()).isEqualTo(id.toString());
                var answer = row.path("expectations").path(0);
                assertThat(answer.path("expected").asString()).isEqualTo("MET");
                assertThat(answer.path("why").asString()).isEqualTo("The decision is clear.");
                assertThat(answer.propertyNames()).containsExactlyInAnyOrder("practiceVersionId", "expected", "why");
            });
            assertThat(store.erase(selection, person)).isOne();
        });
        assertThat(storedCases(tried)).isZero();
    }

    private static PersonDataCatalog.Store store(List<PersonDataCatalog> catalogs, String name) {
        return catalogs.stream()
                .flatMap(catalog -> catalog.contributors().stream())
                .filter(c -> c.store().equals(name))
                .map(PersonDataCatalog.Store.class::cast)
                .findFirst()
                .orElseThrow();
    }

    @Test
    void shouldCancelOnlyAnOwnedTrialWhileItsSavedThreadIsAvailable(@Autowired WorkspaceRepository workspaces)
            throws Exception {
        var tried = tried(Kind.THREAD);
        var saved = caseForAdoption(tried);
        client.post()
                .uri("/workspaces/{slug}/calibration/tests", tried.slug())
                .headers(h -> h.setBearerAuth("mock-jwt-user-sub-" + tried.admin()))
                .bodyValue(Map.of(
                        "workflow",
                        "check-decision",
                        "version",
                        Long.toString(tried.workflow()),
                        "cases",
                        List.of(saved.id()),
                        "requestKey",
                        UUID.randomUUID()))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.refused")
                .isEmpty();
        var trial = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM review WHERE workspace_id=? AND saved_case_id=? AND requested_by_id=?",
                UUID.class,
                tried.workspace(),
                saved.id(),
                tried.admin()));
        var other = persistUser("other-" + System.nanoTime());
        ensureMembership(workspaces.findById(tried.workspace()).orElseThrow(), other, Membership.WorkspaceRole.ADMIN);
        cancel(as(claimed(accountId(other)), tried), trial).expectStatus().isNotFound();
        // A running test keeps its case available even after the original capture would expire.
        assertThat(PostgreSQLTestContainer.ownerJdbc().update("""
                        UPDATE evaluation_case SET captured_at=now()-interval '25 months'
                        WHERE workspace_id=? AND account_id=?
                        """, tried.workspace(), tried.admin()))
                .isOne();
        purge();
        assertThat(storedCases(tried)).isOne();
        endAccess(Kind.THREAD, tried);
        cancel(tried, trial).expectStatus().isNotFound();
        var requested = "SELECT cancel_requested FROM review WHERE workspace_id=? AND id=?";
        assertThat(jdbc.queryForObject(requested, Boolean.class, tried.workspace(), trial))
                .isFalse();

        jdbc.update("UPDATE slack.channel SET consent_state='ACTIVE' WHERE workspace_id=?", tried.workspace());
        cancel(tried, trial).expectStatus().isNoContent();
        assertThat(jdbc.queryForObject(requested, Boolean.class, tried.workspace(), trial))
                .isTrue();
    }

    private WebTestClient.ResponseSpec cancel(Tried tried, UUID trial) {
        return client.post()
                .uri("/workspaces/{slug}/practices/reviews/{review}/cancel", tried.slug(), trial)
                .headers(h -> h.setBearerAuth("mock-jwt-user-sub-" + tried.admin()))
                .exchange();
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void shouldHideASavedCopyWhileItsWorkIsNotReadableAndDeleteItWhenConsentEnds(Kind kind) throws Exception {
        var tried = tried(kind);

        var saved = save(tried);
        var act = PersonActFixture.self(tried.admin());
        assertThat(inWorkspace(tried, () -> cases.list(act, tried.workspace(), null, 10))
                        .content())
                .extracting(SavedCaseDTO::caseRef)
                .containsExactly(saved.caseRef());
        endAccess(kind, tried);
        assertThat(inWorkspace(tried, () -> cases.list(act, tried.workspace(), null, 10))
                        .content())
                .isEmpty();
        if (kind == Kind.THREAD) {
            purge();
            assertThat(storedCases(tried)).isOne();
            jdbc.update("UPDATE slack.channel SET consent_state='ACTIVE' WHERE workspace_id=?", tried.workspace());
            assertThat(inWorkspace(tried, () -> cases.list(act, tried.workspace(), null, 10))
                            .content())
                    .extracting(SavedCaseDTO::caseRef)
                    .containsExactly(saved.caseRef());
            jdbc.update("UPDATE slack.channel SET consent_state='REVOKED' WHERE workspace_id=?", tried.workspace());
            purge();
            assertThat(storedCases(tried)).isZero();
        }
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void shouldKeepASavedCaseWithoutItsWorkForAnAdminWhoCannotOpenTheWorkAnyMore(
            Kind kind, @Autowired OpenCases openCases) throws Exception {
        var tried = tried(kind);
        var saved = save(tried);
        var act = PersonActFixture.self(tried.admin());
        var ids = List.of(saved.caseRef(), UUID.randomUUID());
        assertThat(inWorkspace(tried, () -> openCases.among(act, tried.workspace(), ids)))
                .containsExactly(saved.caseRef());

        doReturn(false)
                .when(opens())
                .opens(eq(tried.workspace()), any(), eq(tried.item().itemId()));

        assertThat(inWorkspace(tried, () -> openCases.among(act, tried.workspace(), ids)))
                .isEmpty();
        assertThat(inWorkspace(tried, () -> cases.list(act, tried.workspace(), null, 10))
                        .content())
                .containsExactly(saved.withoutWork());
        for (var path : List.of("/calibration/tests", "/calibration/test-cases"))
            client.post()
                    .uri("/workspaces/{slug}" + path, tried.slug())
                    .headers(h -> h.setBearerAuth("mock-jwt-user-sub-" + tried.admin()))
                    .bodyValue(
                            path.equals("/calibration/tests")
                                    ? Map.of(
                                            "workflow",
                                            "check-decision",
                                            "version",
                                            Long.toString(tried.workflow()),
                                            "item",
                                            target(tried),
                                            "cases",
                                            List.of(),
                                            "requestKey",
                                            UUID.randomUUID())
                                    : Map.of("trial", target(tried)))
                    .exchange()
                    .expectStatus()
                    .isNotFound()
                    .expectBody(Void.class);
    }

    /** The words of the work leave with the access, and what the version found stays. */
    @ParameterizedTest
    @EnumSource(Kind.class)
    void shouldShowOnlyTheOutcomeOfATrialToAnAdminWhoCannotOpenTheWorkAnyMore(
            Kind kind,
            @Autowired ReviewAdmissionData admissions,
            @Autowired WorkspaceRepository workspaces,
            @Autowired ItemRepository rows)
            throws Exception {
        var tried = tried(kind);
        var scenario = new ReviewIntegrationData.Scenario(
                workspaces.findById(tried.workspace()).orElseThrow(),
                accounts.findById(tried.admin()).orElseThrow(),
                tried.practice(),
                OrganizationJobs.workspace(tried.item().workspaceId())
                        .call(() -> rows.findById(tried.item().itemId()))
                        .orElseThrow());
        var trial = endedTrial(admissions, scenario, kind);
        var open = Objects.requireNonNull(outcome(tried, trial));
        assertThat(open.summary()).isNotEmpty();
        assertThat(open.problems()).isNotEmpty();
        assertThat(open.citations()).isNotEmpty();

        doReturn(false)
                .when(opens())
                .opens(eq(tried.workspace()), any(), eq(tried.item().itemId()));

        assertThat(outcome(tried, trial))
                .isEqualTo(new TrialOutcomeDTO(
                        CheckOutcome.NOT_MET,
                        "",
                        "",
                        List.of(),
                        List.of(),
                        null,
                        DetailWithheldReason.ACCESS_REQUIRED));
    }

    private UUID endedTrial(ReviewAdmissionData admissions, ReviewIntegrationData.Scenario scenario, Kind kind) {
        var pending = admissions.pending(
                scenario, Instant.now(), null, "item-version-" + UUID.randomUUID(), ReviewOrigin.TRIAL);
        UUID id = pending.review().getId();
        long workspace = scenario.workspace().getId();
        var report = TrialReports.withProblem(
                scenario, Objects.requireNonNull(pending.review().getItemVersion()));
        jdbc.update("UPDATE review_item SET state='TRIED' WHERE workspace_id=? AND review_id=?", workspace, id);
        jdbc.update("""
                UPDATE review SET status='COMPLETE',admitted_at=now(),completed_at=now(),report=CAST(? AS jsonb)
                WHERE workspace_id=? AND id=?
                """, mapper.writeValueAsString(report), workspace, id);
        // A trial of a thread is shown only while its record names whose messages it copied.
        if (kind == Kind.THREAD) assertThat(jdbc.update("""
                            INSERT INTO review_item_copied_identity
                                (workspace_id,review_id,practice_id,item_id,provider_type,server_id,subject,team_id,
                                 only_named)
                            SELECT i.workspace_id,i.review_id,i.practice_id,i.item_id,'SLACK',c.server_id,
                                   m.author_slack_user_id,m.slack_team_id,false
                            FROM review_item i JOIN slack.message m ON m.workspace_id=i.workspace_id AND m.slack_ts=?
                            JOIN connection c ON c.workspace_id=m.workspace_id AND c.id=m.connection_id
                            WHERE i.review_id=?
                            """, THREAD_TS, id)).isOne();
        return id;
    }

    private @Nullable TrialOutcomeDTO outcome(Tried tried, UUID trial) {
        return Objects.requireNonNull(client.get()
                        .uri("/workspaces/{slug}/calibration/tests/{id}", tried.slug(), trial)
                        .headers(h -> h.setBearerAuth("mock-jwt-user-sub-" + tried.admin()))
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectBody(ItemTestResultDTO.class)
                        .returnResult()
                        .getResponseBody())
                .outcome();
    }

    /** Every call of a running trial asks this, so a paused channel ends its model calls and its answer. */
    @ParameterizedTest
    @EnumSource(Kind.class)
    void shouldEndTheReadsOfARunningTrialWhenItsWorkIsNotReadable(Kind kind, @Autowired SavedTrialInputs trials)
            throws Exception {
        var tried = tried(kind);
        var trial = Review.builder()
                .id(UUID.randomUUID())
                .workspaceId(tried.workspace())
                .itemId(tried.item().itemId())
                .itemKind(kind.item().value())
                .kind(ReviewKind.TRIAL)
                .status(ReviewStatus.RUNNING)
                .requestedById(tried.admin())
                .createdAt(Instant.now())
                .build();
        assertThat(available(trials, trial)).isTrue();

        endAccess(kind, tried);

        assertThat(available(trials, trial)).isFalse();
    }

    /** A request comes in its workspace. */
    private static <T> T inWorkspace(Tried tried, Supplier<T> call) {
        return OrganizationJobs.workspace(tried.workspace()).call(call::get);
    }

    private static boolean available(SavedTrialInputs trials, Review trial) {
        return OrganizationJobs.workspace(trial.getWorkspaceId()).call(() -> trials.available(trial));
    }

    /** An edit keeps the message, as for a comment on a pull request. */
    @ParameterizedTest
    @ValueSource(strings = {"", "A reply"})
    void shouldEndTheSavedThreadWhenAMessageIsDeletedAndNotWhenItIsEdited(String original) throws Exception {
        var tried = tried(Kind.THREAD);
        jdbc.update(
                "UPDATE slack.message SET text=? WHERE workspace_id=? AND slack_ts=?",
                original,
                tried.workspace(),
                REPLY_TS);
        save(tried);
        jdbc.update(
                "UPDATE slack.message SET text='  ', edited_at=now() WHERE workspace_id=? AND slack_ts=?",
                tried.workspace(),
                REPLY_TS);
        purge();
        assertThat(storedCases(tried)).isOne();

        jdbc.update(
                "UPDATE slack.message SET text=NULL, deleted_at=now() WHERE workspace_id=? AND slack_ts=?",
                tried.workspace(),
                REPLY_TS);
        assertThat(inWorkspace(
                                tried,
                                () -> cases.list(PersonActFixture.self(tried.admin()), tried.workspace(), null, 10))
                        .content())
                .isEmpty();
        purge();
        assertThat(storedCases(tried)).isZero();
    }

    private static Map<String, String> target(Tried tried) {
        return Map.of(
                "practiceSlug",
                tried.practice().key(),
                "itemId",
                Long.toString(tried.item().itemId()));
    }

    private WebTestClient.ResponseSpec post(Tried tried) {
        return client.post()
                .uri("/workspaces/{slug}/calibration/test-cases", tried.slug())
                .headers(h -> h.setBearerAuth("mock-jwt-user-sub-" + tried.admin()))
                .bodyValue(Map.of("trial", target(tried)))
                .exchange();
    }

    private SavedCaseDTO save(Tried tried) {
        var saved = Objects.requireNonNull(post(tried)
                .expectStatus()
                .isCreated()
                .expectBody(ObjectNode.class)
                .returnResult()
                .getResponseBody());
        UUID id = UUID.fromString(saved.path("id").asString());
        return inWorkspace(tried, () -> cases.list(PersonActFixture.self(tried.admin()), tried.workspace(), null, 10))
                .content()
                .stream()
                .filter(row -> row.caseRef().equals(id))
                .findFirst()
                .orElseThrow();
    }

    private void purge() {
        ScheduledLocks.free(jdbc, AopUtils.getTargetClass(retention), "purge");
        retention.purge();
    }

    private long storedCases(Tried tried) {
        return Objects.requireNonNull(PostgreSQLTestContainer.ownerJdbc()
                .queryForObject(
                        "SELECT count(*) FROM evaluation_case WHERE workspace_id=?", Long.class, tried.workspace()));
    }

    private Tried tried(Kind kind) throws Exception {
        var trial = trialWorkspace();
        var workspace = trial.workspace();
        long admin = claimed(accountId(trial.admin()));
        var item = switch (kind) {
            case THREAD -> thread(workspace);
            case DOCUMENT -> document(workspace);
        };
        long id = workspace.getId();
        long entry = criteria.practice(id, "decision", "Name the decision", "Name the decision.");
        var workflow = criteria.use(
                id,
                PublishedCriteria.InUse.builder()
                        .workflow("check-decision")
                        .item(kind == Kind.THREAD ? "thread" : "document")
                        .basis("decision")
                        .build());
        var practice = OrganizationJobs.workspace(id)
                .call(() -> learning.withIds(id, List.of(entry)).getFirst());
        return new Tried(workspace.getId(), workspace.getWorkspaceSlug(), admin, item, practice, workflow.version());
    }

    /** What hides the work: the consent of the channel or the connection. */
    private void endAccess(Kind kind, Tried tried) {
        switch (kind) {
            case THREAD ->
                jdbc.update("UPDATE slack.channel SET consent_state='PAUSED' WHERE workspace_id=?", tried.workspace());
            case DOCUMENT ->
                jdbc.update(
                        "UPDATE connection SET state='DISCONNECTED' WHERE workspace_id=? AND kind='OUTLINE'",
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
        var connection = ConnectionFixtures.slack(id, new SlackConfig(team, null, null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connections.saveAndFlush(connection);
        long author = author(workspace, IdentityProviderType.SLACK, "https://slack.com", team, "U1");
        var slack = new SlackThreadTestSupport(jdbc, connection.getId());
        slack.seedChannel(id, team, "C1", "ACTIVE");
        var thread = slack.seedThread(id, "C1", THREAD_TS, REPLY_TS, 2, "{" + author + "}");
        slack.seedMessage(id, team, "C1", THREAD_TS, THREAD_TS, WORDS);
        slack.seedMessage(id, team, "C1", REPLY_TS, THREAD_TS, "Then we wash them.");
        jdbc.update("UPDATE slack.message SET author_account_id=? WHERE workspace_id=?", author, id);
        return thread;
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
        var item = WorkFixtures.supply(
                workspace.getId(), connection.getId(), Kind.DOCUMENT.item(), document.getDocumentId(), null);
        document.setItemId(item.itemId());
        OrganizationJobs.workspace(workspace.getId()).run(() -> documents.saveAndFlush(document));
        return item;
    }

    private void link(Account account, IdentityProvider provider, String subject, @Nullable String team) {
        var identity = new Identity();
        identity.setAccount(account);
        identity.setServerId(Objects.requireNonNull(provider.getId()));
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
