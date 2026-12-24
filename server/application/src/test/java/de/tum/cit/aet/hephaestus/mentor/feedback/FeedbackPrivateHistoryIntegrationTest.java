package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyRecorder;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonEvidenceErasure;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.aimodels.config.WorkspaceModelAssignmentRepository;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackDecisionAction;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnRunRows;
import de.tum.cit.aet.hephaestus.mentor.feedback.decision.FeedbackDecision;
import de.tum.cit.aet.hephaestus.mentor.feedback.decision.FeedbackDecisionRepository;
import de.tum.cit.aet.hephaestus.mentor.handler.CompositionAdmissions;
import de.tum.cit.aet.hephaestus.mentor.proxy.dto.AdmissionResponseDTO;
import de.tum.cit.aet.hephaestus.mentor.proxy.dto.PracticePageSupportDTO;
import de.tum.cit.aet.hephaestus.mentor.proxy.dto.PrivateFeedbackHistoryDTO;
import de.tum.cit.aet.hephaestus.mentor.spi.ConversationDecision;
import de.tum.cit.aet.hephaestus.mentor.spi.ConversationEligibility;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.mentor.spi.PracticePageDecision;
import de.tum.cit.aet.hephaestus.mentor.spi.PrivateFeedbackHistory;
import de.tum.cit.aet.hephaestus.practices.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceReceipts.CopyUnavailableException;
import de.tum.cit.aet.hephaestus.reviews.context.JobEvidenceFiles;
import de.tum.cit.aet.hephaestus.reviews.handler.RetainedFeedbackTestData;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.PreparedJobInputs;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEndReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultStore;
import de.tum.cit.aet.hephaestus.testconfig.AdmittedReviewJobFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ItemFixtures;
import de.tum.cit.aet.hephaestus.testconfig.ReviewHistoryStartRows;
import de.tum.cit.aet.hephaestus.work.context.PreparedEvidence;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.item.Item;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemSourceAccess;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.workspaces.PracticeModelTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackDestination;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.apache.commons.io.FileUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class FeedbackPrivateHistoryIntegrationTest extends BaseIntegrationTest {
    @MockitoSpyBean
    ProductItemQuery productItems;

    private static final Path FABRIC_ROOT = temporaryDirectory();
    private static final String ADMISSION_DIGEST = "a".repeat(64);
    private static final String ITEM_VERSION = "history-work-v1";
    private final Set<Long> unavailableItems = new HashSet<>();

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private PracticeModelTestFixtures fixtures;

    @Autowired
    private PracticeVersionService practiceVersions;

    @Autowired
    private CompositionAdmissions compositionAdmissions;

    @Autowired
    private ReviewAdmissionData admissionData;

    @Autowired
    private ResultStore resultStore;

    @Autowired
    private ResultRepository results;

    @Autowired
    private ItemRepository items;

    @Autowired
    private FeedbackCopyRepository copies;

    @Autowired
    private FeedbackRepository feedbacks;

    @Autowired
    private FeedbackBasisRepository bases;

    @Autowired
    private LlmConnectionRepository connections;

    @Autowired
    private LlmModelRepository models;

    @Autowired
    private LlmModelResolver resolver;

    @Autowired
    private WorkspaceModelAssignmentRepository bindings;

    @Autowired
    private JobEvidenceFiles files;

    @Autowired
    private ReviewJobRepository jobs;

    @Autowired
    private PersonDataCopyRecorder recorder;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private FeedbackSupersession supersession;

    @Autowired
    private PersonEvidenceErasure evidenceErasure;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private FeedbackDecisionRepository decisions;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper mapper;

    // The native provider is outside this proof; authorization, history selection and copy custody stay real.
    @MockitoBean
    private ScmItemSourceAccess sourceAccess;

    @MockitoBean(name = "scmItemService", enforceOverride = true)
    private ScmItemService source;

    @MockitoSpyBean
    private FeedbackHistoryQueryService historyQuery;

    private ReviewIntegrationData.Scenario scenario;
    private IdentityProvider provider;

    @DynamicPropertySource
    static void evidenceStore(DynamicPropertyRegistry registry) {
        registry.add("hephaestus.fabric.root", FABRIC_ROOT::toString);
    }

    @AfterAll
    static void removeEvidenceStore() throws IOException {
        FileUtils.deleteDirectory(FABRIC_ROOT.toFile());
    }

    @BeforeEach
    void setUpHistory() {
        databaseTestUtils.cleanDatabase();
        unavailableItems.clear();
        when(sourceAccess.kinds()).thenReturn(Set.of(new ItemKind("scm.pull_request")));
        when(sourceAccess.permits(any(), any()))
                .thenAnswer(call ->
                        !unavailableItems.contains(call.<ItemRef>getArgument(0).itemId()));
        when(source.supports(any()))
                .thenAnswer(call -> call.<ItemRef>getArgument(0).kind().equals(new ItemKind("scm.pull_request")));
        when(source.pin(any(), isNull()))
                .thenAnswer(call -> ItemFixtures.snapshot(call.getArgument(0), Map.of())
                        .version(new ItemVersion(ITEM_VERSION, null))
                        .build());
        doReturn(new ProductItemQuery.FingerprintRead(
                        Map.of(new SourceKind("scm.pull-request.core"), "a".repeat(64)), null))
                .when(productItems)
                .read(any(), any(), any(), isNull());
        scenario = data.scenario();
        jdbc.update(
                "UPDATE practice SET feedback_mode='AUTOMATIC' WHERE workspace_id=? AND id=?",
                scenario.workspace().getId(),
                scenario.practice().getId());
        // A note waits only for a person whom Hephaestus can answer.
        jdbc.update(
                "UPDATE account SET ai_choice='CLOUD', ai_choice_at=now() WHERE id=?",
                scenario.account().getId());
        AdmittedReviewJobFixtures.snapshot(scenario.workspace(), connections, models, bindings, resolver, mapper);
        AdmittedReviewJobFixtures.conversationBinding(scenario.workspace(), connections, models, bindings);
        provider = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://private-history.example"));
    }

    @Test
    void shouldReturnPrivateWitnessAndQueuedTargetOnlyAfterIndexingTheirActualCopies() {
        var delivered = historical(
                scenario,
                FeedbackDestination.CONVERSATION,
                FeedbackState.DELIVERED,
                "Actual earlier conversation words.",
                "101");
        var queued = historical(
                scenario, FeedbackDestination.CONVERSATION, FeedbackState.READY, "An earlier queued concern.", "102");
        var closedPage = historical(
                scenario,
                FeedbackDestination.PRACTICE_PAGE,
                FeedbackState.DELIVERED,
                "A recent card on a closed page route.",
                "103");
        var sibling = data.scenario();
        var foreign = historical(
                sibling,
                FeedbackDestination.PRACTICE_PAGE,
                FeedbackState.DELIVERED,
                "Another workspace's private card.",
                "201");
        var otherDeveloper = new ReviewIntegrationData.Scenario(
                scenario.workspace(), data.member(scenario.workspace().getId()), scenario.practice(), scenario.item());
        var other = historical(
                otherDeveloper,
                FeedbackDestination.CONVERSATION,
                FeedbackState.READY,
                "Another developer's queued concern.",
                "202");
        var onWork = historical(
                scenario,
                FeedbackDestination.ON_WORK,
                FeedbackState.DELIVERED,
                "Public words are not a private-delivery witness.",
                "203");
        try (var captured = admittedResult(scenario, Instant.now(), "999")) {
            var current = captured.job();
            assertThat(captured.inputs().filesOnDisk()).containsKey("context/history-fixture.txt");
            assertThat(copiedJobs(current)).isEmpty();
            var response = compositionAdmissions.admittedResponse(current);
            assertThat(response.admissionDigest()).isEqualTo(ADMISSION_DIGEST);
            assertThat(response.attempt()).isZero();
            assertThat(response.admitted()).hasSize(1);
            assertConversationOpen(response);
            assertPageClosed(response);
            var history = Objects.requireNonNull(response.privateHistory());
            assertThat(history.coverage().omittedWithoutCopyAuthority()).isZero();
            assertThat(history.delivered()).singleElement().satisfies(row -> {
                assertThat(row.id()).isEqualTo(delivered.feedback().getId());
                assertThat(row.destination()).isEqualTo(FeedbackDestination.CONVERSATION);
                assertThat(row.bodyRole()).isEqualTo(PrivateFeedbackHistoryDTO.BodyRole.CONVERSATION_NOTES);
                assertThat(row.body()).isEqualTo("Actual earlier conversation words.");
                assertThat(row.recordedClaimCurrentness()).isEqualTo(Currentness.CURRENT);
                assertThat(row.basedOn()).singleElement().satisfies(basis -> {
                    assertThat(basis.resultId()).isEqualTo(delivered.result().getId());
                    assertThat(basis.practiceSlug())
                            .isEqualTo(scenario.practice().getSlug());
                    assertThat(basis.outcome()).isEqualTo(ResultOutcome.NOT_MET);
                });
            });
            assertThat(history.queued()).singleElement().satisfies(row -> {
                assertThat(row.feedbackId()).isEqualTo(queued.feedback().getId());
                assertThat(row.threadKey()).isEqualTo(queued.feedback().getId().toString());
                assertThat(row.destination()).isEqualTo(FeedbackDestination.CONVERSATION);
                assertThat(row.practiceSlug()).isEqualTo(scenario.practice().getSlug());
                assertThat(row.bodyRole()).isEqualTo(PrivateFeedbackHistoryDTO.BodyRole.CONVERSATION_NOTES);
                assertThat(row.body()).isEqualTo("An earlier queued concern.");
            });
            assertThat(copiedJobs(current))
                    .containsExactlyInAnyOrder(
                            delivered.job().getId().toString(),
                            queued.job().getId().toString());
            assertThat(copiedSubjects(current)).containsExactlyInAnyOrder("999", "101", "102");
            assertThat(copiedJobs(current))
                    .doesNotContain(
                            closedPage.job().getId().toString(),
                            foreign.job().getId().toString(),
                            other.job().getId().toString(),
                            onWork.job().getId().toString());
            assertThat(receipt(current).path("dependencies").asString()).isEqualTo("COMPLETE");
        }
    }

    /**
     * A review reads no feedback of a review from before the start, so its receipt does not name that review's people.
     * The queued piece stays a target that a new piece can replace, without its words, and an erasure of one of those
     * people still finds the earlier review's job and not the later one.
     */
    @Test
    void shouldNotNameThePeopleOfAReviewFromBeforeTheHistoryStart() {
        var delivered = historical(
                scenario, FeedbackDestination.CONVERSATION, FeedbackState.DELIVERED, "Words from before.", "111");
        var queued = historical(
                scenario, FeedbackDestination.CONVERSATION, FeedbackState.READY, "Notes from before.", "112");
        ReviewHistoryStartRows.set(jdbc, Instant.now());
        var after = historical(
                scenario, FeedbackDestination.CONVERSATION, FeedbackState.DELIVERED, "Words from after.", "113");
        try (var captured = admittedResult(scenario, Instant.now(), "999")) {
            var current = captured.job();
            var response = compositionAdmissions.admittedResponse(current);

            assertConversationOpen(response);
            var history = Objects.requireNonNull(response.privateHistory());
            assertThat(history.delivered())
                    .extracting(PrivateFeedbackHistoryDTO.Delivered::id)
                    .containsExactly(after.feedback().getId());
            assertThat(history.queued()).singleElement().satisfies(row -> {
                assertThat(row.feedbackId()).isEqualTo(queued.feedback().getId());
                assertThat(row.threadKey()).isEqualTo(queued.feedback().getId().toString());
                assertThat(row.practiceSlug()).isEqualTo(scenario.practice().getSlug());
                assertThat(row.body()).isNull();
            });
            assertThat(supersession.canReplaceConversation(
                            current.getWorkspaceId(),
                            queued.feedback().getId(),
                            Objects.requireNonNull(scenario.account().getId()),
                            scenario.practice().getId()))
                    .isTrue();
            assertThat(copiedSubjects(current)).containsExactlyInAnyOrder("999", "113");
            assertThat(copiedJobs(current)).containsExactly(after.job().getId().toString());
            assertThat(receipt(current).path("dependencies").asString()).isEqualTo("COMPLETE");
            assertThat(jobsContaining("111")).containsExactly(delivered.job().getId());
            assertThat(jobsContaining("112")).containsExactly(queued.job().getId());
        }
    }

    /**
     * Hephaestus may answer from feedback and advice of a review from before the start, and the answer that shows newer
     * feedback can repeat words from them. The newer feedback's record does not name the person whose words they are. So
     * a later review reads the feedback's prepared words and none of the answer's, and an erasure of that person has
     * nothing to find there.
     */
    @Test
    void shouldReadNoWordsThatAnAnswerRepeatsFromAReviewFromBeforeTheHistoryStart() {
        var repeated = "Rename the rollback step, wrote the maintainer.";
        var before = historical(scenario, FeedbackDestination.CONVERSATION, FeedbackState.DELIVERED, repeated, "111");
        ReviewHistoryStartRows.set(jdbc, Instant.now());
        var after = historical(
                scenario,
                FeedbackDestination.CONVERSATION,
                FeedbackState.DELIVERED,
                "Words from after.",
                "113",
                "As I told you before: " + repeated);
        answerRead(after.feedback(), before);
        assertThat(jdbc.queryForObject(
                        "SELECT payload::text FROM conversation_entry WHERE id=?",
                        String.class,
                        answerOf(after.feedback())))
                .as("the answer that showed the newer feedback")
                .contains(repeated);
        try (var captured = admittedResult(scenario, Instant.now(), "999")) {
            var current = captured.job();
            var response = compositionAdmissions.admittedResponse(current);

            assertConversationOpen(response);
            assertThat(Objects.requireNonNull(response.privateHistory()).delivered())
                    .singleElement()
                    .satisfies(row -> {
                        assertThat(row.id()).isEqualTo(after.feedback().getId());
                        assertThat(row.body()).isEqualTo("Words from after.");
                    });
            assertThat(mapper.writeValueAsString(response))
                    .as("all that the later review reads")
                    .doesNotContain(repeated);
            assertThat(copiedSubjects(current)).containsExactlyInAnyOrder("999", "113");
            assertThat(copiedJobs(current)).containsExactly(after.job().getId().toString());
            assertThat(jobsContaining("111")).containsExactly(before.job().getId());
        }
    }

    @Test
    void shouldRefreshWithdrawalAndLostSourceAccessWithoutReturningTheirWords() {
        var delivered = historical(
                scenario,
                FeedbackDestination.CONVERSATION,
                FeedbackState.DELIVERED,
                "Words that will be withdrawn.",
                "301");
        var queued = historical(
                scenario,
                FeedbackDestination.CONVERSATION,
                FeedbackState.READY,
                "Notes whose source access will be lost.",
                "302");
        try (var captured = admittedResult(scenario, Instant.now(), "999")) {
            var current = captured.job();
            assertThat(captured.inputs().filesOnDisk()).containsKey("context/history-fixture.txt");
            var firstResponse = compositionAdmissions.admittedResponse(current);
            assertConversationOpen(firstResponse);
            var first = Objects.requireNonNull(firstResponse.privateHistory());
            assertThat(first.delivered())
                    .singleElement()
                    .extracting(PrivateFeedbackHistoryDTO.Delivered::body)
                    .isEqualTo("Words that will be withdrawn.");
            assertThat(first.queued())
                    .singleElement()
                    .extracting(PrivateFeedbackHistoryDTO.Queued::feedbackId)
                    .isEqualTo(queued.feedback().getId());
            decisions.saveAndFlush(FeedbackDecision.builder()
                    .id(UUID.randomUUID())
                    .workspaceId(scenario.workspace().getId())
                    .feedbackId(delivered.feedback().getId())
                    .actorAccountId(scenario.account().getId())
                    .action(FeedbackDecisionAction.WITHDRAW)
                    .reason("The earlier wording is wrong.")
                    .decidedAt(Instant.now())
                    .build());

            var withdrawn = Objects.requireNonNull(
                    compositionAdmissions.admittedResponse(current).privateHistory());
            assertThat(withdrawn.delivered()).singleElement().satisfies(row -> {
                assertThat(row.id()).isEqualTo(delivered.feedback().getId());
                assertThat(row.withdrawn()).isTrue();
                assertThat(row.body()).isNull();
                assertThat(row.bodyRole()).isNull();
            });
            unavailableItems.add(delivered.result().getItemId());
            unavailableItems.add(queued.result().getItemId());
            var refusedResponse = compositionAdmissions.admittedResponse(current);
            assertConversationOpen(refusedResponse);
            var refused = Objects.requireNonNull(refusedResponse.privateHistory());
            assertThat(refused.delivered()).isEmpty();
            assertThat(refused.queued()).isEmpty();
            assertThat(refused.coverage().omittedWithoutCopyAuthority()).isEqualTo(2);
            assertThat(copiedJobs(current))
                    .containsExactlyInAnyOrder(
                            delivered.job().getId().toString(),
                            queued.job().getId().toString());
            assertThat(receipt(current).path("dependencies").asString()).isEqualTo("COMPLETE");
        }
    }

    @Test
    void shouldRefuseTheHistoryResponseWhenTheCurrentAttemptsCopyWasRevoked() {
        historical(
                scenario,
                FeedbackDestination.CONVERSATION,
                FeedbackState.DELIVERED,
                "Authorized historical words.",
                "401");
        try (var captured = admittedResult(scenario, Instant.now(), "999")) {
            var current = captured.job();
            assertThat(captured.inputs().filesOnDisk()).containsKey("context/history-fixture.txt");
            var response = compositionAdmissions.admittedResponse(current);
            assertConversationOpen(response);
            assertThat(Objects.requireNonNull(response.privateHistory()).delivered())
                    .hasSize(1);
            jdbc.update(
                    "UPDATE person_evidence_copy SET state='ERASED' WHERE workspace_id=? AND job_id=?",
                    current.getWorkspaceId(),
                    current.getId());
            String before = receipt(current).toString();
            assertThatThrownBy(() -> compositionAdmissions.admittedResponse(current))
                    .isInstanceOf(CopyUnavailableException.class);
            assertThat(jdbc.queryForObject(
                            "SELECT state FROM person_evidence_copy WHERE workspace_id=? AND job_id=?",
                            String.class,
                            current.getWorkspaceId(),
                            current.getId()))
                    .isEqualTo("ERASED");
            assertThat(receipt(current).toString()).isEqualTo(before);
        }
    }

    @Test
    void shouldRetainShownConversationFeedbackWhenTheRealResultWriterReplacesItsClaim() {
        Result original;
        ReviewJob originalJob;
        try (var captured = admittedResult(scenario, Instant.now().minusSeconds(600), "501")) {
            assertThat(captured.inputs().filesOnDisk()).containsKey("context/history-fixture.txt");
            original = captured.result();
            originalJob = captured.job();
        }
        var shown = fixtures.feedback(
                original,
                FeedbackDestination.CONVERSATION,
                FeedbackState.DELIVERED,
                "Notes that Hephaestus put in its own words.");
        postedConversation(shown, "The words actually delivered in conversation.");
        try (var captured = admittedResult(scenario, Instant.now(), "999")) {
            assertThat(captured.inputs().filesOnDisk()).containsKey("context/history-fixture.txt");
            var current = captured.job();
            var replacement = captured.result();
            var old = results.findByIdAndWorkspaceId(original.getId(), original.getWorkspaceId())
                    .orElseThrow();
            assertThat(old.getEndReason()).isEqualTo(ResultEndReason.REPLACED);
            assertThat(old.getEndedAt()).isNotNull();
            assertThat(replacement.getId()).isNotEqualTo(original.getId());
            assertThat(replacement.getEndedAt()).isNull();
            var response = compositionAdmissions.admittedResponse(current);
            assertConversationOpen(response);
            assertThat(response.admitted())
                    .singleElement()
                    .satisfies(row -> assertThat(row.resultId()).isEqualTo(replacement.getId()));
            var history = Objects.requireNonNull(response.privateHistory());
            assertThat(history.delivered()).singleElement().satisfies(row -> {
                assertThat(row.id()).isEqualTo(shown.getId());
                assertThat(row.recordedClaimCurrentness()).isEqualTo(Currentness.STALE);
                assertThat(row.bodyRole()).isEqualTo(PrivateFeedbackHistoryDTO.BodyRole.CONVERSATION_NOTES);
                assertThat(row.body())
                        .isEqualTo(shown.getBody())
                        .isNotEqualTo("The words actually delivered in conversation.");
                assertThat(row.basedOn())
                        .singleElement()
                        .satisfies(basis -> assertThat(basis.resultId()).isEqualTo(original.getId()));
            });
            assertThat(history.queued()).isEmpty();
            assertThat(copiedJobs(current)).containsExactly(originalJob.getId().toString());
            assertThat(copiedSubjects(current)).containsExactlyInAnyOrder("999", "501");
            assertThat(receipt(current).path("dependencies").asString()).isEqualTo("COMPLETE");
            assertThat(results.findByIdAndWorkspaceId(original.getId(), original.getWorkspaceId())
                            .orElseThrow()
                            .getEndReason())
                    .isEqualTo(ResultEndReason.REPLACED);
        }
    }

    @Test
    void shouldNotReadOrIndexPrivateHistoryWhenNoPrivateRouteIsPermitted() {
        historical(
                scenario,
                FeedbackDestination.CONVERSATION,
                FeedbackState.DELIVERED,
                "Historical words for a route that is now closed.",
                "601");
        historical(
                scenario,
                FeedbackDestination.CONVERSATION,
                FeedbackState.READY,
                "Queued notes for a route that is now closed.",
                "602");
        try (var captured = admittedResult(scenario, Instant.now(), "999")) {
            var current = captured.job();
            assertThat(captured.inputs().filesOnDisk()).containsKey("context/history-fixture.txt");
            jdbc.update(
                    "UPDATE practice SET feedback_mode='OFF' WHERE workspace_id=? AND id=?",
                    scenario.workspace().getId(),
                    scenario.practice().getId());
            var before = receipt(current).toString();
            clearInvocations(historyQuery);
            var response = compositionAdmissions.admittedResponse(current);
            assertThat(Objects.requireNonNull(response.conversationEligibility())
                            .results())
                    .singleElement()
                    .satisfies(row -> assertThat(row.decision()).isEqualTo(ConversationDecision.FEEDBACK_OFF));
            var page = (PracticePageSupportDTO.Complete) Objects.requireNonNull(response.practicePageSupport());
            assertThat(page.practices())
                    .singleElement()
                    .satisfies(row -> assertThat(row.decision()).isEqualTo(PracticePageDecision.FEEDBACK_OFF));
            assertThat(response.privateHistory()).isNull();
            verifyNoInteractions(historyQuery);
            assertThat(copiedJobs(current)).isEmpty();
            assertThat(copiedSubjects(current)).containsExactly("999");
            assertThat(receipt(current).toString()).isEqualTo(before);
        }
    }

    @Test
    void shouldKeepConversationOpenWhenTheResultWasAlreadyConfirmedOnTheWork() {
        var privateWords = "Words Hephaestus said in an earlier conversation.";
        var privateWitness =
                historical(scenario, FeedbackDestination.CONVERSATION, FeedbackState.DELIVERED, privateWords, "701");
        try (var captured = admittedResult(scenario, Instant.now(), "999")) {
            var current = captured.job();
            var result = captured.result();
            long workspaceId = scenario.workspace().getId();
            long developerId = Objects.requireNonNull(scenario.account().getId());
            assertThat(captured.inputs().filesOnDisk()).containsKey("context/history-fixture.txt");
            assertThat(result.getOutcome()).isEqualTo(ResultOutcome.NOT_MET);
            assertThat(result.getDeveloperId()).isEqualTo(developerId);

            var publicWords = "The summary posted on the work about this result.";
            var onWork = fixtures.feedback(result, FeedbackDestination.ON_WORK, FeedbackState.DELIVERED, publicWords);
            copies.saveAndFlush(RetainedFeedbackTestData.posted(
                    onWork,
                    FeedbackCopyKind.SUMMARY,
                    0,
                    "note-confirmed-on-work",
                    "https://private-history.example/merge_requests/1#note_1"));

            assertThat(feedbacks.findByIdAndWorkspaceId(onWork.getId(), workspaceId))
                    .as("the public feedback this result's developer received on the work")
                    .hasValueSatisfying(row -> {
                        assertThat(row.getDestination()).isEqualTo(FeedbackDestination.ON_WORK);
                        assertThat(row.getState()).isEqualTo(FeedbackState.DELIVERED);
                        assertThat(row.getDeveloperId()).isEqualTo(developerId);
                        assertThat(row.getBody()).isEqualTo(publicWords);
                        assertThat(row.getDeliveredAt()).isNotNull();
                    });
            assertThat(bases.findByWorkspaceIdAndFeedbackIdOrderByOrdinalAscIdAsc(workspaceId, onWork.getId()))
                    .as("the public feedback rests on this result")
                    .singleElement()
                    .satisfies(basis -> {
                        assertThat(basis.getResultId()).isEqualTo(result.getId());
                        assertThat(basis.getDeveloperId()).isEqualTo(developerId);
                    });
            assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspaceId, onWork.getId()))
                    .as("its summary was posted on the work")
                    .singleElement()
                    .satisfies(copy -> {
                        assertThat(copy.getKind()).isEqualTo(FeedbackCopyKind.SUMMARY);
                        assertThat(copy.getState()).isEqualTo(FeedbackCopyState.POSTED);
                        assertThat(copy.getPostedAt()).isNotNull();
                        assertThat(copy.getExternalRef()).isEqualTo("note-confirmed-on-work");
                        assertThat(copy.getBody())
                                .as("a summary copy keeps no words; they are the feedback's")
                                .isNull();
                    });

            var response = compositionAdmissions.admittedResponse(current);

            // A posted public summary is not a reason to close the private conversation route.
            assertConversationOpen(response);
            var history = Objects.requireNonNull(response.privateHistory());
            assertThat(history.delivered())
                    .as("the private witness is delivery history; the public words on the work are not")
                    .singleElement()
                    .satisfies(row -> {
                        assertThat(row.id())
                                .isEqualTo(privateWitness.feedback().getId())
                                .isNotEqualTo(onWork.getId());
                        assertThat(row.destination()).isEqualTo(FeedbackDestination.CONVERSATION);
                        assertThat(row.body()).isEqualTo(privateWords).isNotEqualTo(publicWords);
                    });
            assertThat(history.queued())
                    .as("public feedback is never a queued private replacement target")
                    .extracting(PrivateFeedbackHistoryDTO.Queued::feedbackId)
                    .doesNotContain(onWork.getId());
        }
    }

    /**
     * Two routes, each with its own practice, read each practice only on the destination routed to it. The authorization
     * and the custody of the rows are real.
     */
    @Test
    void shouldReadEachOfTwoPracticesOnlyOnTheDestinationRoutedToIt() {
        long workspaceId = scenario.workspace().getId();
        var practice = practiceVersions.create(new PracticeVersionService.NewPractice(
                workspaceId,
                "history-second-" + UUID.randomUUID().toString().substring(0, 8),
                scenario.item().getKind(),
                DefinitionTestFixtures.definition(),
                null,
                0,
                scenario.account().getId()));
        jdbc.update(
                "UPDATE practice SET feedback_mode='AUTOMATIC' WHERE workspace_id=? AND id=?",
                workspaceId,
                practice.getId());
        var second =
                new ReviewIntegrationData.Scenario(scenario.workspace(), scenario.account(), practice, scenario.item());
        var said = historical(
                scenario, FeedbackDestination.CONVERSATION, FeedbackState.DELIVERED, "Words on the first one.", "801");
        var card = historical(
                second, FeedbackDestination.PRACTICE_PAGE, FeedbackState.DELIVERED, "A card on the second one.", "802");
        historical(
                second, FeedbackDestination.CONVERSATION, FeedbackState.DELIVERED, "Words on the second one.", "803");
        historical(
                scenario,
                FeedbackDestination.PRACTICE_PAGE,
                FeedbackState.DELIVERED,
                "A card on the first one.",
                "804");

        var read = historyQuery
                .forPrivateComposition(
                        workspaceId,
                        UUID.randomUUID(),
                        Objects.requireNonNull(scenario.account().getId()),
                        List.of(
                                new PrivateFeedbackHistory.Route(
                                        Objects.requireNonNull(
                                                scenario.practice().getId()),
                                        FeedbackDestination.CONVERSATION),
                                new PrivateFeedbackHistory.Route(
                                        Objects.requireNonNull(second.practice().getId()),
                                        FeedbackDestination.PRACTICE_PAGE)),
                        10)
                .orElseThrow();

        assertThat(read.withoutCopyAuthority()).isZero();
        assertThat(read.entries())
                .extracting(
                        entry -> entry.feedback().feedbackId(),
                        entry -> entry.basedOn().stream()
                                .map(PrivateFeedbackHistory.Basis::resultId)
                                .toList(),
                        entry -> entry.basedOn().stream()
                                .map(PrivateFeedbackHistory.Basis::practiceSlug)
                                .toList())
                .containsExactlyInAnyOrder(
                        tuple(
                                said.feedback().getId(),
                                List.of(said.result().getId()),
                                List.of(scenario.practice().getSlug())),
                        tuple(
                                card.feedback().getId(),
                                List.of(card.result().getId()),
                                List.of(second.practice().getSlug())));
    }

    private Historical historical(
            ReviewIntegrationData.Scenario about,
            FeedbackDestination destination,
            FeedbackState state,
            String body,
            String subject) {
        return historical(about, destination, state, body, subject, "The answer's own words for this feedback.");
    }

    /** @param answer the words of the Hephaestus answer that showed delivered conversation feedback */
    private Historical historical(
            ReviewIntegrationData.Scenario about,
            FeedbackDestination destination,
            FeedbackState state,
            String body,
            String subject,
            String answer) {
        try (var captured = admittedResult(anotherItem(about), Instant.now().minusSeconds(600), subject)) {
            assertThat(captured.inputs().filesOnDisk()).containsKey("context/history-fixture.txt");
            var result = captured.result();
            var feedback = fixtures.feedback(result, destination, state, body);
            if (destination == FeedbackDestination.CONVERSATION && state == FeedbackState.DELIVERED)
                postedConversation(feedback, answer);
            assertThat(receipt(captured.job()).path("dependencies").asString()).isEqualTo("COMPLETE");
            return new Historical(result, feedback, captured.job());
        }
    }

    private CapturedResult admittedResult(ReviewIntegrationData.Scenario about, Instant orderedAt, String subject) {
        var pending = admissionData.pending(about, orderedAt, about.account().getId(), ITEM_VERSION);
        var job = ownedPending(pending);
        var inputs = capture(job, subject);
        try {
            var result = admitResult(pending);
            jdbc.update(
                    "UPDATE review_job SET admission_attempt=0,admission_digest=? WHERE workspace_id=? AND id=?",
                    ADMISSION_DIGEST,
                    job.getWorkspaceId(),
                    job.getId());
            return new CapturedResult(result, jobs.findById(job.getId()).orElseThrow(), inputs);
        } catch (RuntimeException | Error failure) {
            inputs.close();
            throw failure;
        }
    }

    private ReviewIntegrationData.Scenario anotherItem(ReviewIntegrationData.Scenario about) {
        var item = new Item();
        item.setWorkspaceId(about.workspace().getId());
        item.setKind(about.item().getKind());
        item.setSourceId(ThreadLocalRandom.current().nextLong(1000000000000L, Long.MAX_VALUE));
        item.setCreatedAt(Instant.now().minusSeconds(3600));
        return new ReviewIntegrationData.Scenario(
                about.workspace(), about.account(), about.practice(), items.saveAndFlush(item));
    }

    /** The pending job runs under the lease its run holds. */
    private ReviewJob ownedPending(ReviewAdmissionData.Pending pending) {
        return jobs.findById(pending.jobId()).orElseThrow();
    }

    private Result admitResult(ReviewAdmissionData.Pending pending) {
        var receipt = resultStore.admit(
                pending.review().getWorkspaceId(),
                pending.review().getId(),
                pending.jobId(),
                0,
                List.of(admissionData.candidate(pending, ResultOutcome.NOT_MET)));
        assertThat(receipt.withheldItems()).isEmpty();
        assertThat(receipt.resultIds()).hasSize(1);
        return results.findByIdAndWorkspaceId(
                        receipt.resultIds().getFirst(), pending.review().getWorkspaceId())
                .orElseThrow();
    }

    /** The developer's one conversation, which holds every answer that showed them feedback. */
    private UUID mainConversation(Feedback feedback) {
        var existing = jdbc.queryForList(
                "SELECT id FROM conversation WHERE workspace_id=? AND account_id=?",
                UUID.class,
                feedback.getWorkspaceId(),
                feedback.getDeveloperId());
        if (!existing.isEmpty()) return existing.getFirst();
        var created = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO conversation(id,workspace_id,account_id,created_at,last_activity_at)"
                        + " VALUES (?,?,?,now(),now())",
                created,
                feedback.getWorkspaceId(),
                feedback.getDeveloperId());
        return created;
    }

    /** A completed Hephaestus answer that showed {@code words} through {@code show_feedback}, and its posted copy. */
    private void postedConversation(Feedback feedback, String words) {
        var conversation = mainConversation(feedback);
        int seq = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT COALESCE(max(seq),0)+1 FROM conversation_entry WHERE workspace_id=? AND conversation_id=?",
                Integer.class,
                feedback.getWorkspaceId(),
                conversation));
        var turn = UUID.randomUUID();
        var answer = UUID.randomUUID();
        var callId = "call-" + feedback.getId();
        UUID run = UUID.randomUUID();
        jdbc.update(ConversationTurnRunRows.insert(run, feedback.getWorkspaceId(), conversation, "DONE", 1));
        jdbc.update(
                "INSERT INTO conversation_turn(id,workspace_id,conversation_id,account_id,request_id,status,surface,"
                        + "attempt,run_id,created_at,finished_at) VALUES (?,?,?,?,?,'DONE','APP',1,?,now(),now())",
                turn,
                feedback.getWorkspaceId(),
                conversation,
                feedback.getDeveloperId(),
                turn.toString(),
                run);
        var call = Map.of(
                "type",
                "toolCall",
                "id",
                callId,
                "name",
                "show_feedback",
                "arguments",
                Map.of("feedbackId", feedback.getId().toString(), "text", words));
        jdbc.update(
                "INSERT INTO conversation_entry(id,workspace_id,conversation_id,account_id,seq,turn_id,kind,surface,"
                        + "text,payload,created_at) VALUES (?,?,?,?,?,?,'ANSWER','APP','',?::jsonb,now())",
                answer,
                feedback.getWorkspaceId(),
                conversation,
                feedback.getDeveloperId(),
                seq,
                turn,
                mapper.writeValueAsString(Map.of("message", Map.of("role", "assistant", "content", List.of(call)))));
        jdbc.update(
                "INSERT INTO conversation_entry(id,workspace_id,conversation_id,account_id,seq,turn_id,kind,surface,"
                        + "text,payload,created_at) VALUES (?,?,?,?,?,?,'TOOL_RESULT','APP','',?::jsonb,now())",
                UUID.randomUUID(),
                feedback.getWorkspaceId(),
                conversation,
                feedback.getDeveloperId(),
                seq + 1,
                turn,
                mapper.writeValueAsString(Map.of(
                        "message",
                        Map.of(
                                "role",
                                "toolResult",
                                "toolCallId",
                                callId,
                                "toolName",
                                "show_feedback",
                                "isError",
                                false))));
        var id = FeedbackIds.copy(feedback.getId(), FeedbackCopyKind.CHAT_TURN, 0);
        var at = Objects.requireNonNull(feedback.getDeliveredAt());
        copies.saveAndFlush(FeedbackCopy.builder()
                .id(id)
                .workspaceId(feedback.getWorkspaceId())
                .feedbackId(feedback.getId())
                .kind(FeedbackCopyKind.CHAT_TURN)
                .position(0)
                .state(FeedbackCopyState.POSTED)
                .writeKey(id.toString())
                .writeStartedAt(at)
                .postedAt(at)
                .conversationTurnId(turn)
                .conversationEntryId(answer)
                .createdAt(at)
                .build());
    }

    /** The answer that showed {@code shown} read the answer that showed {@code source}, and advice from its result. */
    private void answerRead(Feedback shown, Historical source) {
        var workspaceId = shown.getWorkspaceId();
        var account = shown.getDeveloperId();
        var basis = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO basis_edge (basis_id, source_id, source_kind, source_revision, workspace_id)"
                        + " VALUES (?, ?, 'ENTRY', 0, ?)",
                basis,
                answerOf(source.feedback()),
                workspaceId);
        var advice = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO practice_advice (id, workspace_id, person_account_id, practice_id, state, version, created_at)
                VALUES (?, ?, ?, ?, 'CURRENT', 0, now())
                """, advice, workspaceId, account, scenario.practice().getId());
        var revision = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO practice_advice_revision
                    (id, workspace_id, person_account_id, advice_id, number, text, review_id, cited_count, source_count,
                     written_at)
                VALUES (?, ?, ?, ?, 1, 'Name the rollback.', ?, 1, 1, now())
                """, revision, workspaceId, account, advice, source.result().getReviewId());
        jdbc.update(
                """
                INSERT INTO practice_advice_source (id, workspace_id, person_account_id, revision_id, result_id, cited,
                                                    ordinal)
                VALUES (?, ?, ?, ?, ?, true, 0)
                """,
                UUID.randomUUID(),
                workspaceId,
                account,
                revision,
                source.result().getId());
        jdbc.update(
                "INSERT INTO basis_advice_edge (basis_id, revision_id, workspace_id) VALUES (?, ?, ?)",
                basis,
                revision,
                workspaceId);
        assertThat(jdbc.update(
                        "UPDATE conversation_entry SET basis_id=? WHERE workspace_id=? AND id=?",
                        basis,
                        workspaceId,
                        answerOf(shown)))
                .isOne();
    }

    private UUID answerOf(Feedback shown) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT conversation_entry_id FROM feedback_copy WHERE workspace_id=? AND feedback_id=?",
                UUID.class,
                shown.getWorkspaceId(),
                shown.getId()));
    }

    private static void assertConversationOpen(AdmissionResponseDTO response) {
        var conversation = Objects.requireNonNull(response.conversationEligibility());
        assertThat(conversation.state()).isEqualTo(ConversationEligibility.State.COMPLETE);
        assertThat(conversation.results()).singleElement().satisfies(row -> {
            assertThat(row.decision())
                    .as("Conversation refusal: %s", row.stopReason())
                    .isEqualTo(ConversationDecision.ADMIT);
            assertThat(row.stopReason()).isNull();
        });
    }

    private static void assertPageClosed(AdmissionResponseDTO response) {
        assertThat(response.practicePageSupport()).isInstanceOf(PracticePageSupportDTO.Complete.class);
        var page = (PracticePageSupportDTO.Complete) Objects.requireNonNull(response.practicePageSupport());
        assertThat(page.practices())
                .singleElement()
                .satisfies(row -> assertThat(row.decision()).isNotEqualTo(PracticePageDecision.ADMIT));
    }

    private PreparedJobInputs capture(ReviewJob job, String subject) {
        files.beginPersonCapture(job);
        recorder.recordIdentity(new PersonCopyIdentity("GITLAB", provider.getServerUrl(), subject, null));
        return files.prepare(
                job,
                new PreparedEvidence(
                        Map.of(
                                "context/history-fixture.txt",
                                "Retained evidence for the history-custody test.".getBytes(StandardCharsets.UTF_8)),
                        null),
                null);
    }

    private JsonNode receipt(ReviewJob job) {
        return mapper.readTree(Objects.requireNonNull(jdbc.queryForObject(
                "SELECT payload::text FROM person_evidence_copy WHERE workspace_id=? AND job_id=?",
                String.class,
                job.getWorkspaceId(),
                job.getId())));
    }

    /** The jobs that an erasure of the person finds. */
    private Set<UUID> jobsContaining(String subject) {
        var person = new PersonScope(
                null, List.of(new PersonIdentity(Objects.requireNonNull(provider.getId()), subject, null)), List.of());
        return Objects.requireNonNull(transactions.execute(status -> evidenceErasure.jobsContaining(person)));
    }

    private List<String> copiedJobs(ReviewJob job) {
        var copied = new ArrayList<String>();
        receipt(job).path("copiedJobs").forEach(value -> copied.add(value.asString()));
        return copied;
    }

    private List<String> copiedSubjects(ReviewJob job) {
        var copied = new ArrayList<String>();
        receipt(job)
                .path("identities")
                .forEach(value -> copied.add(value.path("subject").asString()));
        return copied;
    }

    private static Path temporaryDirectory() {
        try {
            return Files.createTempDirectory("private-feedback-history-");
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private record CapturedResult(Result result, ReviewJob job, PreparedJobInputs inputs) implements AutoCloseable {
        @Override
        public void close() {
            inputs.close();
        }
    }

    private record Historical(Result result, Feedback feedback, ReviewJob job) {}
}
