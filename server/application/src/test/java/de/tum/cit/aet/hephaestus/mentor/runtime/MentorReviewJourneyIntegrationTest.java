package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.agent.adapter.EvidenceFolderPersonDataCatalog;
import de.tum.cit.aet.hephaestus.agent.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.agent.config.ConfigSnapshot;
import de.tum.cit.aet.hephaestus.agent.config.FrozenModel;
import de.tum.cit.aet.hephaestus.agent.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.agent.context.HistoryCopy;
import de.tum.cit.aet.hephaestus.agent.context.JobEvidenceFiles;
import de.tum.cit.aet.hephaestus.agent.context.PreparedEvidence;
import de.tum.cit.aet.hephaestus.agent.context.providers.ReviewHistoryContentSource;
import de.tum.cit.aet.hephaestus.agent.handler.EvidenceSnapshotFixtures;
import de.tum.cit.aet.hephaestus.agent.handler.FeedbackProducerProperties;
import de.tum.cit.aet.hephaestus.agent.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.agent.handler.composition.FeedbackPackage;
import de.tum.cit.aet.hephaestus.agent.handler.spi.PreparedJobInputs;
import de.tum.cit.aet.hephaestus.agent.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.agent.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.agent.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.agent.proxy.dto.AdmissionRequestDTO;
import de.tum.cit.aet.hephaestus.agent.proxy.dto.AdmissionResponseDTO;
import de.tum.cit.aet.hephaestus.agent.proxy.dto.SealResultsRequestDTO;
import de.tum.cit.aet.hephaestus.agent.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.agent.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.core.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.core.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.core.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.core.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.core.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.core.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.core.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.core.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataCopyRecorder;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.core.settings.InstanceSettingsService;
import de.tum.cit.aet.hephaestus.integration.core.connection.Connection;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.integration.core.connection.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProvider;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.integration.core.item.Item;
import de.tum.cit.aet.hephaestus.integration.core.item.ItemRepository;
import de.tum.cit.aet.hephaestus.integration.core.spi.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemRef;
import de.tum.cit.aet.hephaestus.integration.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.integration.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.integration.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.integration.scm.feedback.PostedText;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorSourceEvidence;
import de.tum.cit.aet.hephaestus.mentor.spi.ModelCatalog;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewModelCalls;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewRouteAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.RouteAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.mentor.spi.WorkPlaceCompositions;
import de.tum.cit.aet.hephaestus.practices.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.feedback.decision.FeedbackContentDigest;
import de.tum.cit.aet.hephaestus.practices.feedback.decision.FeedbackDecisionService;
import de.tum.cit.aet.hephaestus.practices.feedback.text.ComposedFeedback;
import de.tum.cit.aet.hephaestus.practices.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.practices.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.practices.review.admission.RuntimeNonResultDTO;
import de.tum.cit.aet.hephaestus.practices.review.admission.SubmittedResultDTO;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCompositionTrace;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDecisionAction;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDecisionInput;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.spi.OnWorkFeedback;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.practices.spi.TeamAiReviewCheck;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedCommentThreads;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedGitHub;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspace.spi.DataHandlingTier;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Function;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * A person's review of their own pull request, followed from the exact revision and practice version to the copy on
 * the work (#5411, Mentor cutover proof row C2, personal rows). The capture, the admission, the seal and its producer
 * pin, the Mentor's intake, its attempt store, its review rules, the work-place check, feedback preparation, the gate
 * and the send are the application's own. Only three things are scripted: GitHub's transport, the model's answer and
 * the review's model route.
 *
 * <p>Team reviews have their own journey ({@code TeamReviewJourneyIntegrationTest}). A team review never reads a
 * person's AI choice, so the two journeys share no fixture.
 */
class MentorReviewJourneyIntegrationTest extends BaseIntegrationTest {
    private static final String RECORD = "context/pull-request.md";
    private static final String QUOTE = "The export handler now catches the failure and returns without its cause.";
    private static final String SUMMARY = "Keep the failure cause when the export handler gives up.";
    private static final String MODEL = "scripted-model";

    @Autowired
    private PersonDataService personData;

    @Autowired
    private AttemptCopyReceipts receipts;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private ReviewJobAssignments assignments;

    @Autowired
    private ReviewHistoryContentSource history;

    @Autowired
    private EvidenceFolderPersonDataCatalog evidenceReceipts;

    /** People besides the author whose words the next captures copy, such as a reviewer who commented. */
    private List<PersonCopyIdentity> alsoCopied = List.of();

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ReviewAdmissionData admissions;

    @Autowired
    private PracticeVersionService versions;

    @Autowired
    private ResultAdmissionService admission;

    @Autowired
    private JobEvidenceFiles files;

    @Autowired
    private PersonDataCopyRecorder recorder;

    @Autowired
    private ReviewJobRepository jobs;

    @Autowired
    private ScmItemService itemSource;

    @Autowired
    private ItemRepository items;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private UserRepository users;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private CredentialBundleConverter credentials;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private PullRequestRepository pullRequests;

    @Autowired
    private ScriptedGitHub github;

    @Autowired
    private ActionExecutor executor;

    @Autowired
    private FeedbackDecisionService decisions;

    @Autowired
    private FeedbackContentDigest digests;

    @Autowired
    private InstanceSettingsService settings;

    @Autowired
    private FeedbackProducerProperties producers;

    @Autowired
    private MentorReviewIntakePass intake;

    @Autowired
    private MentorAttempts attempts;

    @Autowired
    private MentorTeamAttempts teamAttempts;

    @Autowired
    private MentorAttemptRepository attemptRows;

    @Autowired
    private MentorReviewSignals signals;

    @Autowired
    private MentorReviewRepository reviewRows;

    @Autowired
    private MentorWorkPlaceRepository placeRows;

    @Autowired
    private MentorWorkPlaceAttempts places;

    @Autowired
    private ReviewAuthority authority;

    @Autowired
    private TeamAiReviewCheck teamAi;

    @Autowired
    private OnWorkFeedback onWork;

    @Autowired
    private WorkPlaceCompositions workPlaces;

    @Autowired
    private PersonDataCopyFence copies;

    @Autowired
    private PersonDataWriteFence fence;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private MeterRegistry meters;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private JsonMapper mapper;

    /** The table owner, which row-level security does not limit: the journey reads every mentor row it wrote. */
    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    /** Each model call that the runner made, in order. */
    private final List<ReviewModelCalls.Call> asked = new ArrayList<>();

    /** The model's next answer to the work place's prompt. */
    private Function<WorkPlaceCompositions.Prompt, ReviewModelCalls.Answer> model = prompt -> {
        throw new AssertionError("The model was not expected to be called");
    };

    private MentorReviewRunner runner;
    private boolean silencedBefore;

    @BeforeEach
    void setUp() {
        // A new instance starts silenced, and so does the test database; these tests assert what is posted.
        silencedBefore = settings.get().isSilentModeEngaged();
        silence(false);
        // The route port stands for the workspace's practice review model, which MentorReviewRouteAdapterTest covers.
        ReviewRouteAdmission routes = new ReviewRouteAdmission() {
            @Override
            public RouteAdmission admitReview(ReviewScope scope, SealedReviewRef review) {
                return new RouteAdmission.Admitted(
                        FrozenRoute.workspace(review.workspaceId(), ModelCatalog.WORKSPACE, 11L, 12L));
            }

            @Override
            public boolean routes(ReviewScope scope, SealedReviewRef review, FrozenRoute frozen) {
                return true;
            }
        };
        var rules = new ReviewKindRules(
                reviewRows, placeRows, authority, routes, onWork, teamAi, mock(TeamSealCommit.class));
        var store = new MentorAttempts(
                attemptRows,
                copies,
                fence,
                owners,
                mock(MentorAuthorization.class),
                mock(MentorSourceEvidence.class),
                List.of(rules),
                signals);
        // The runner holds no transaction: each step of the attempt store runs in its own, as the server's bean does.
        var proxy = new ProxyFactory(store);
        proxy.setProxyTargetClass(true);
        TransactionManager manager = transactionManager;
        proxy.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        ReviewModelCalls calls = call -> {
            asked.add(call);
            return model.apply((WorkPlaceCompositions.Prompt) call.prompt());
        };
        runner = new MentorReviewRunner(
                (MentorAttempts) proxy.getProxy(),
                places,
                intake,
                transactions,
                workPlaces,
                calls,
                onWork,
                new MentorReviewProperties(true),
                meters,
                mock(MentorTeamAttempts.class),
                mock(TeamReviewWork.class),
                mock(TeamQuestionWork.class));
    }

    @AfterEach
    void restore() {
        producers.setAllowMentorBeforeAdviceErasure(false);
        producers.setMentorWorkspaceIds(Set.of());
        silence(silencedBefore);
    }

    /**
     * Case 1: a review that finds nothing to improve sends the author nothing. The Mentor makes no model call and
     * records its work outcome. The seal writes no work-place handoff without a NOT_MET result, so the outcome is
     * NOTHING_TO_SAY, never HANDOFF_EXPIRED: no handoff existed to expire.
     */
    @Test
    void shouldSendNothingForAnObviousPassAndRecordTheMentorsOutcome() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC, ReviewOrigin.REQUEST)) {
            stage(review, request(review, metCandidate()));
            sealForTheMentor(review);
            close(review);

            assertThat(resultOutcomes(review)).containsExactly("MET");
            assertThat(producer(review)).containsExactly("MENTOR", "OWNER_BOUND", "MENTOR");
            assertThat(handoffs(review)).isZero();
            assertThat(intake.admit(review.developerId(), 20)).isOne();
            runner.run(review.developerId());

            assertThat(asked).isEmpty();
            assertThat(requests(review)).containsExactly("ANSWERED REVIEWED NOTHING_TO_SAY");
            assertThat(feedback(review)).isEmpty();
            drain();
            assertThat(posts(review)).isEmpty();
        }
    }

    /**
     * Case 2: a practice whose run could not complete makes no result and no claim about the work. Its reason stays on
     * the review item, apart from a pass, and the Mentor never records a finding or a pass for it. The completion pass
     * closes such a review as partial with {@code EXECUTION_INCOMPLETE}, so the Mentor records REVIEW_PARTIAL.
     */
    @Test
    void shouldKeepACheckThatCouldNotRunApartFromAPassAndSendNothing() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC, ReviewOrigin.REQUEST)) {
            stage(
                    review,
                    new AdmissionRequestDTO(
                            3,
                            review.reviewId(),
                            review.identity().jobId(),
                            review.identity().attempt(),
                            List.of(),
                            List.of(new RuntimeNonResultDTO(
                                    review.practiceSlug(), ReviewStopReason.EXECUTION_FAILED))));
            sealForTheMentor(review);
            close(review, ReviewStatus.PARTIAL, ReviewStopReason.EXECUTION_INCOMPLETE);

            assertThat(reviewItems(review)).containsExactly("WITHHELD EXECUTION_FAILED");
            assertThat(resultOutcomes(review)).isEmpty();
            intake.admit(review.developerId(), 20);
            runner.run(review.developerId());

            assertThat(asked).isEmpty();
            assertThat(requests(review)).containsExactly("ANSWERED REVIEWED REVIEW_PARTIAL");
            assertThat(feedback(review)).isEmpty();
            drain();
            assertThat(posts(review)).isEmpty();
        }
    }

    /**
     * Case 3: a finding that the Mentor raises reaches its author once, on the reviewed pull request and nowhere else.
     * The first model call fails for a passing reason and commits nothing. The retry commits once, and the feedback and
     * its copy keep the ADR 0151 write identity, so every later pass and send writes nothing new.
     */
    @Test
    void shouldDeliverARaisedFindingOnceToItsAuthorOnTheReviewedWork() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC, ReviewOrigin.REQUEST)) {
            var admitted = sealedWithAFinding(review);
            assertThat(resultOutcomes(review)).containsExactly("NOT_MET");
            assertThat(producer(review)).containsExactly("MENTOR", "OWNER_BOUND", "MENTOR");
            assertThat(handoffs(review)).isOne();
            assertThat(events(review)).containsExactly("REVIEW_SEALED PENDING");

            assertThat(intake.admit(review.developerId(), 20)).isOne();
            assertThat(intake.admit(review.developerId(), 20))
                    .as("the same seal again")
                    .isZero();
            assertThat(events(review)).containsExactly("REVIEW_SEALED OPENED");

            model = prompt -> new ReviewModelCalls.Answer.Refused("STATUS_503", false);
            assertThat(runner.run(review.developerId())).isZero();
            assertThat(requests(review)).containsExactly("RUNNING null null");
            assertThat(feedback(review)).isEmpty();

            lapse(review);
            model = this::raise;
            assertThat(runner.run(review.developerId())).isOne();
            assertThat(asked).hasSize(2).allSatisfy(call -> {
                assertThat(call.scope()).isEqualTo(new ReviewScope.Personal(review.developerId()));
                assertThat(call.review().reviewId()).isEqualTo(review.reviewId());
                assertThat(call.review().admissionDigest()).isEqualTo(admitted.admissionDigest());
            });
            assertThat(requests(review)).containsExactly("ANSWERED REVIEWED SUBMITTED");

            drain();
            UUID delivered = FeedbackIds.onWork(review.workspaceId(), review.reviewId(), review.developerId());
            assertThat(feedback(review))
                    .containsExactly(new Feedback(
                            delivered,
                            "ON_WORK",
                            "DELIVERED",
                            null,
                            review.developerId(),
                            review.item().itemId(),
                            SUMMARY));
            var posted = posts(review);
            assertThat(posted)
                    .singleElement()
                    .satisfies(comment -> assertThat(comment.body()).contains(PostedText.of(SUMMARY)));
            assertThat(owner.queryForList(
                            "SELECT id || ' ' || state || ' ' || external_ref FROM feedback_copy"
                                    + " WHERE workspace_id = ? AND feedback_id = ?",
                            String.class,
                            review.workspaceId(),
                            delivered))
                    .containsExactly(FeedbackIds.copy(delivered, FeedbackCopyKind.SUMMARY, 0) + " POSTED "
                            + posted.getFirst().id());

            assertThat(runner.run(review.developerId())).as("a later pass").isZero();
            drain();
            assertThat(posts(review)).as("a later send").hasSize(1);
            assertThat(feedback(review)).hasSize(1);
            assertThat(asked).hasSize(2);
        }
    }

    /**
     * Case 3b: an attempt stages a NOT_MET result and is lost before its seal. The next attempt finds every practice
     * ended, so it seals what the lost attempt staged without a new capture, as {@code ReviewAttemptPreparation}
     * completes it without execution. The staged finding still reaches its author: the seal writes the work place,
     * its prompt reads and is vouched for under the lost attempt's capture, and the Mentor's answer is checked and
     * delivered on the work.
     */
    @Test
    void shouldComposeAWorkPlaceReviewThatAReSealAdmittedWithoutANewCapture() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC, ReviewOrigin.REQUEST)) {
            stage(review, request(review, notMetCandidate(SUMMARY)));
            var job = jobs.findById(review.identity().jobId()).orElseThrow();
            int resealing = RuntimeJobTestData.retry(jdbc, job);
            assertThat(resealing).as("the attempt after the lost one").isOne();
            var identity = new ResultAdmissionService.AdmissionIdentity(
                    job.getId(), review.workspaceId(), resealing, job.getRunId());
            openTheGate(review);
            boolean tookStaged;
            try {
                tookStaged = admission.sealUnmeasured(
                        identity, SealResultsRequestDTO.ofServer(review.reviewId(), job.getId(), resealing));
            } finally {
                producers.setAllowMentorBeforeAdviceErasure(false);
                producers.setMentorWorkspaceIds(Set.of());
            }
            close(review);
            var sealed = jobs.findById(job.getId()).orElseThrow();
            assertThat(tookStaged)
                    .as("the seal admits the lost attempt's staged result")
                    .isTrue();
            assertThat(resultOutcomes(review)).containsExactly("NOT_MET");
            assertThat(sealed.getAdmissionAttempt()).isEqualTo(resealing);
            var ref = new SealedReviewRef(
                    review.workspaceId(),
                    review.reviewId(),
                    job.getId(),
                    Objects.requireNonNull(sealed.getAdmissionDigest()));

            var soft = new SoftAssertions();
            soft.assertThat(producer(review)).as("producer").containsExactly("MENTOR", "OWNER_BOUND", "MENTOR");
            soft.assertThat(owner.queryForObject(
                            "SELECT count(*) FROM review_composition_basis WHERE job_id = ?",
                            Integer.class,
                            job.getId()))
                    .as("the seal keeps the composition inputs")
                    .isOne();
            soft.assertThat(handoffs(review))
                    .as("the seal writes the work place's handoff")
                    .isOne();
            soft.assertThat(workPlaces.prompt(ref))
                    .as("the work place's prompt")
                    .isPresent();
            soft.assertThat(workPlaces.vouches(ref))
                    .as("the captured inputs still vouch for a prompt")
                    .isTrue();
            soft.assertThat(intake.admit(review.developerId(), 20)).as("intake").isOne();
            model = this::raise;
            runner.run(review.developerId());
            soft.assertThat(requests(review)).as("the Mentor's request").containsExactly("ANSWERED REVIEWED SUBMITTED");
            drain();
            soft.assertThat(feedback(review))
                    .as("the author's feedback")
                    .extracting(Feedback::body)
                    .containsExactly(SUMMARY);
            soft.assertAll();
        }
    }

    /**
     * Case 4: the Mentor withholds a finding below its bar. The withheld feedback stays inspectable with its reason,
     * and nothing reaches the work. Defer: later. The runner records a response or a silence with its reason, never a
     * defer or a check-in.
     */
    @Test
    void shouldKeepASuppressedFindingInspectableAndSendNothing() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC, ReviewOrigin.REQUEST)) {
            sealedWithAFinding(review);
            assertThat(intake.admit(review.developerId(), 20)).isOne();

            model = this::belowTheBar;
            assertThat(runner.run(review.developerId())).isOne();

            assertThat(requests(review)).containsExactly("ANSWERED REVIEWED NOTHING_TO_SAY");
            assertThat(owner.queryForObject(
                            "SELECT contact_outcome FROM mentor_request WHERE review_id = ?",
                            String.class,
                            review.reviewId()))
                    .isEqualTo("NO_CHECK_IN");
            // A defer outcome added later must come with its own case here.
            assertThat(Arrays.stream(ReviewOutcome.values()).map(Enum::name))
                    .noneMatch(name -> name.contains("DEFER") || name.contains("LATER"));
            assertThat(feedback(review)).isNotEmpty().allSatisfy(row -> {
                assertThat(row.state()).isEqualTo("WITHHELD");
                assertThat(row.stopReason()).isEqualTo("COMPOSER_WITHHELD");
                assertThat(row.developer()).isEqualTo(review.developerId());
            });
            drain();
            assertThat(posts(review)).isEmpty();
        }
    }

    /**
     * Case 5, before the Mentor responds: an author who withdrew consent or left the workspace stops the attempt before
     * the model call. The request fails with its reason, and no feedback exists.
     */
    @ParameterizedTest
    @ValueSource(strings = {"consent", "membership"})
    void shouldNotCallTheModelForAnAuthorWhoseAccessWasRevokedAfterTheSeal(String revoked) {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC, ReviewOrigin.REQUEST)) {
            sealedWithAFinding(review);
            assertThat(intake.admit(review.developerId(), 20)).isOne();

            revoke(review, revoked);
            model = this::raise;
            runner.run(review.developerId());

            assertThat(asked).isEmpty();
            assertThat(requests(review))
                    .containsExactly("FAILED "
                            + (revoked.equals("consent") ? "CONSENT_CHANGED" : "OWNER_UNAVAILABLE")
                            + " NOT_RUN");
            assertThat(feedback(review)).isEmpty();
            drain();
            assertThat(posts(review)).isEmpty();
        }
    }

    /**
     * Case 5, after the Mentor responded: a revoked author or a paused workspace stops the send. The feedback is
     * withheld with the gate's reason, and nothing reaches the work.
     */
    @ParameterizedTest
    @ValueSource(strings = {"consent", "membership", "paused"})
    void shouldWithholdTheResponseWhenAccessIsRevokedOrDeliveryPausedBeforeTheSend(String change) {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC, ReviewOrigin.REQUEST)) {
            sealedWithAFinding(review);
            assertThat(intake.admit(review.developerId(), 20)).isOne();
            model = this::raise;
            assertThat(runner.run(review.developerId())).isOne();
            assertThat(requests(review)).containsExactly("ANSWERED REVIEWED SUBMITTED");

            if (change.equals("paused"))
                jdbc.update(
                        "UPDATE workspace SET practice_delivery_status = 'PAUSED' WHERE id = ?", review.workspaceId());
            else revoke(review, change);
            drain();

            assertThat(feedback(review)).singleElement().satisfies(row -> {
                assertThat(row.state()).isEqualTo("WITHHELD");
                assertThat(row.stopReason())
                        .isEqualTo(
                                switch (change) {
                                    case "consent" -> "NO_AI";
                                    case "membership" -> "OUTSIDE_CURRENT_SCOPE";
                                    default -> "WORKSPACE_DELIVERY_PAUSED";
                                });
            });
            assertThat(posts(review)).isEmpty();
        }
    }

    /**
     * Case 5, a pull request closed after the Mentor responded: the send withholds the feedback, and nothing reaches
     * the work. The cited pull request record holds the state, so closing makes that source stale. The gate checks
     * sources before the work state, so today it records REVIEWED_VERSION_CHANGED. The reason this case owes is
     * ITEM_CLOSED.
     */
    @Test
    void shouldWithholdTheResponseWhenThePullRequestClosesBeforeTheSend() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC, ReviewOrigin.REQUEST)) {
            sealedWithAFinding(review);
            assertThat(intake.admit(review.developerId(), 20)).isOne();
            model = this::raise;
            assertThat(runner.run(review.developerId())).isOne();
            assertThat(requests(review)).containsExactly("ANSWERED REVIEWED SUBMITTED");

            jdbc.update(
                    "UPDATE issue SET state = 'CLOSED' WHERE id = (SELECT source_id FROM item WHERE id = ?)",
                    review.item().itemId());
            drain();

            assertThat(feedback(review)).singleElement().satisfies(row -> {
                assertThat(row.state()).isEqualTo("WITHHELD");
                assertThat(row.stopReason()).isIn("ITEM_CLOSED", "REVIEWED_VERSION_CHANGED");
            });
            assertThat(posts(review)).isEmpty();
        }
    }

    /**
     * Case 6: an admin's practice trial is a product action, not feedback for a learner. Its seal picks no producer.
     * The job keeps its column default and has no reason. The seal writes no Mentor event, so no Mentor request and no
     * feedback exist.
     */
    @Test
    void shouldGiveAnAdminTrialNoMentorEventAndNoFeedback() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC, ReviewOrigin.TRIAL)) {
            stage(review, request(review, notMetCandidate(SUMMARY)));
            sealForTheMentor(review);

            assertThat(reviewItems(review)).containsExactly("TRIED null");
            assertThat(resultOutcomes(review)).isEmpty();
            assertThat(producer(review)).hasSize(3).containsOnlyNulls();
            assertThat(handoffs(review)).isZero();
            assertThat(events(review)).isEmpty();
            assertThat(intake.admit(review.developerId(), 20)).isZero();
            runner.run(review.developerId());

            assertThat(asked).isEmpty();
            assertThat(requests(review)).isEmpty();
            assertThat(feedback(review)).isEmpty();
            drain();
            assertThat(posts(review)).isEmpty();
        }
    }

    /**
     * Case 7a: an Approve first draft that still waits for approval when the gate opens posts nothing. Its Results
     * and its feedback rows stay, and the Mentor gets no event for it. ADR 0121, amendment of 2026-12-06, item 4, also
     * closes it with its own stop reason. That stop reason is not in the code yet, so this test does not assert the
     * draft's state.
     */
    @Test
    void shouldPostNothingForAnApproveFirstDraftThatStillWaitsWhenTheGateOpens() {
        try (var review = claimedReview(FeedbackMode.APPROVE_FIRST, ReviewOrigin.REQUEST)) {
            UUID draft = legacyDraft(review);
            drain();
            assertThat(posts(review)).as("waiting for approval").isEmpty();

            openTheGate(review);
            drain();
            drain();

            assertThat(posts(review)).isEmpty();
            assertThat(resultOutcomes(review)).containsExactly("NOT_MET");
            assertThat(feedback(review))
                    .extracting(Feedback::id)
                    .as("the draft and its private feedback stay")
                    .contains(draft);
            assertThat(feedback(review)).noneMatch(row -> row.state().equals("DELIVERED"));
            assertThat(producer(review)).containsExactly("LEGACY", "GATE_CLOSED", "LEGACY");
            assertThat(events(review)).isEmpty();
            assertThat(intake.admit(review.developerId(), 20)).isZero();
            assertThat(requests(review)).isEmpty();
        }
    }

    /**
     * Case 7b: a write that an approval started before the gate opens keeps its receipt and its readback after it. The
     * flip writes it no second time, and the Mentor gets no event for it.
     */
    @Test
    void shouldKeepTheReceiptAndReadbackOfAWriteThatStartedBeforeTheGateOpens() {
        try (var review = claimedReview(FeedbackMode.APPROVE_FIRST, ReviewOrigin.REQUEST)) {
            UUID draft = legacyDraft(review);
            drain();
            decisions.decide(
                    review.workspaceId(),
                    draft,
                    review.developerId(),
                    new FeedbackDecisionInput(
                            FeedbackDecisionAction.APPROVE, null, null, digests.current(review.workspaceId(), draft)));
            drain();
            drain();
            var posted = posts(review);
            assertThat(posted)
                    .singleElement()
                    .satisfies(comment -> assertThat(comment.body()).contains(PostedText.of(SUMMARY)));
            var receipt = receipt(review, draft);
            assertThat(receipt)
                    .containsExactly(FeedbackIds.copy(draft, FeedbackCopyKind.SUMMARY, 0) + " POSTED "
                            + posted.getFirst().id());
            var readback = readback(review, draft);
            assertThat(readback).as("the send read its copy back").isNotNull();

            openTheGate(review);
            drain();
            drain();

            assertThat(posts(review)).as("no second write").isEqualTo(posted);
            assertThat(receipt(review, draft)).isEqualTo(receipt);
            assertThat(readback(review, draft)).isEqualTo(readback);
            assertThat(feedback(review))
                    .singleElement()
                    .satisfies(row -> assertThat(row.state()).isEqualTo("DELIVERED"));
            assertThat(producer(review)).containsExactly("LEGACY", "GATE_CLOSED", "LEGACY");
            assertThat(events(review)).isEmpty();
            assertThat(intake.admit(review.developerId(), 20)).isZero();
            assertThat(requests(review)).isEmpty();
        }
    }

    /**
     * The switch of the review pass alone moves no individual's review: with the pass on and the producer gate closed,
     * the review stays LEGACY, its own run's feedback reaches the work once, and the Mentor gets no event, opens no
     * request and calls no model.
     */
    @Test
    void shouldKeepAnIndividualsReviewOnLegacyWhileTheReviewPassIsOnAndTheGateIsClosed() {
        var on = new MentorReviewPass(
                new MentorReviewProperties(true), intake, attempts, teamAttempts, places, new SimpleMeterRegistry());
        try (var review = claimedReview(FeedbackMode.AUTOMATIC, ReviewOrigin.REQUEST)) {
            UUID feedbackId = legacyDraft(review);
            close(review);

            on.run();
            assertThat(runner.run(review.developerId())).isZero();
            drain();
            on.run();
            drain();

            assertThat(producer(review)).containsExactly("LEGACY", "GATE_CLOSED", "LEGACY");
            assertThat(posts(review))
                    .singleElement()
                    .satisfies(comment -> assertThat(comment.body()).contains(PostedText.of(SUMMARY)));
            assertThat(feedback(review)).singleElement().satisfies(row -> {
                assertThat(row.id()).isEqualTo(feedbackId);
                assertThat(row.state()).isEqualTo("DELIVERED");
            });
            assertThat(events(review)).isEmpty();
            assertThat(requests(review)).isEmpty();
            assertThat(asked).isEmpty();
        }
    }

    /** A LEGACY piece of feedback: sealed while the gate is closed, then composed by its own run. */
    private UUID legacyDraft(ClaimedReview review) {
        stage(review, request(review, notMetCandidate(SUMMARY)));
        var admitted = seal(review);
        assertThat(producer(review)).containsExactly("LEGACY", "GATE_CLOSED", "LEGACY");
        var context = admission.publicFeedbackHistory(review.identity()).publicationContext();
        return admission
                .publishPackage(review.identity(), legacyComposition(admitted, context))
                .pieces()
                .getFirst()
                .feedbackId();
    }

    private List<@Nullable String> receipt(ClaimedReview review, UUID feedbackId) {
        return owner.queryForList(
                "SELECT id || ' ' || state || ' ' || external_ref FROM feedback_copy"
                        + " WHERE workspace_id = ? AND feedback_id = ?",
                String.class,
                review.workspaceId(),
                feedbackId);
    }

    /** The provider readback that the send recorded, with the time it read. */
    private @Nullable String readback(ClaimedReview review, UUID feedbackId) {
        return owner.queryForObject(
                "SELECT CASE WHEN jsonb_typeof(composition->'readback') = 'array'"
                        + " THEN (composition->'readback')::text || ' ' || (composition->>'readAt') END"
                        + " FROM feedback WHERE workspace_id = ? AND id = ?",
                String.class,
                review.workspaceId(),
                feedbackId);
    }

    /**
     * Case 8: a withheld source never reaches the delivered text. A sibling practice's result is withheld at the seal,
     * and a private history file is in the staged inputs. Neither reaches the model's prompt, the feedback or the post.
     */
    @Test
    void shouldKeepAWithheldSourceOutOfThePromptAndTheDeliveredText() {
        String withheldText = "SIBLING-WITHHELD-CANARY";
        String privateText = "PRIVATE-HISTORY-CANARY";
        try (var review = claimedReview(FeedbackMode.AUTOMATIC, ReviewOrigin.REQUEST)) {
            var scenario = review.pending().scenario();
            var sibling = versions.create(new PracticeVersionService.NewPractice(
                    scenario.workspace().getId(),
                    "withheld-sibling",
                    scenario.item().getKind(),
                    DefinitionTestFixtures.definition(),
                    null,
                    1,
                    review.developerId()));
            admissions.assigned(review.pending(), sibling);
            stage(review, request(review, notMetCandidate(SUMMARY)));
            var main = request(review, notMetCandidate(SUMMARY)).results().getFirst();
            stage(
                    review,
                    new AdmissionRequestDTO(
                            3,
                            review.reviewId(),
                            review.identity().jobId(),
                            review.identity().attempt(),
                            List.of(new SubmittedResultDTO(
                                    sibling.getSlug(),
                                    main.itemId(),
                                    main.itemVersion(),
                                    notMetCandidate(withheldText),
                                    List.of())),
                            List.of()));
            // The sibling's captured evidence expired before the seal, so the seal withholds its result.
            jdbc.update(
                    "UPDATE review_item SET staged_payload = jsonb_set(staged_payload, '{evidence,expiresAt}',"
                            + " to_jsonb(CAST(? AS text)))"
                            + " WHERE workspace_id = ? AND review_id = ? AND practice_id = ?",
                    Instant.now().minusSeconds(1).toString(),
                    review.workspaceId(),
                    review.reviewId(),
                    sibling.getId());
            assertThat(jdbc.update(
                            "UPDATE review_composition_basis SET payload = jsonb_set(payload,"
                                    + " '{files,inputs/history/canary.md}', to_jsonb(?::text))"
                                    + " WHERE workspace_id = ? AND job_id = ?",
                            Base64.getEncoder().encodeToString(privateText.getBytes(StandardCharsets.UTF_8)),
                            review.workspaceId(),
                            review.identity().jobId()))
                    .isOne();
            var admitted = sealForTheMentor(review);
            assertThat(admitted.withheld())
                    .singleElement()
                    .satisfies(withheld -> assertThat(withheld.reason()).isEqualTo("COPY_AUTHORITY_UNAVAILABLE"));
            close(review);
            assertThat(intake.admit(review.developerId(), 20)).isOne();

            model = this::raise;
            assertThat(runner.run(review.developerId())).isOne();
            drain();

            var prompt = (WorkPlaceCompositions.Prompt) asked.getFirst().prompt();
            for (String text : List.of(withheldText, privateText))
                assertThat(List.of(prompt.system(), prompt.input(), prompt.toolParameters(), prompt.publicHistory()))
                        .as(text)
                        .noneMatch(part -> part.contains(text));
            assertThat(feedback(review)).singleElement().satisfies(row -> {
                assertThat(row.state()).isEqualTo("DELIVERED");
                assertThat(row.body()).isEqualTo(SUMMARY);
            });
            assertThat(posts(review))
                    .singleElement()
                    .satisfies(comment -> assertThat(comment.body()).doesNotContain(withheldText, privateText));
        }
    }

    /** One feedback row of the review, as its delivery recorded it. */
    private record Feedback(
            UUID id,
            String destination,
            String state,
            @Nullable String stopReason,
            long developer,
            @Nullable Long item,
            @Nullable String body) {}

    /** Which run follows the seal of each review, and so reads the author's earlier results. */
    private enum Reader {
        NONE,
        LEGACY_COMPOSITION,
        MENTOR_WORK_CALL
    }

    /** Who starts the erasure: an administrator for the person, or the person, who deletes their own account. */
    private enum Erasure {
        BY_AN_ADMINISTRATOR,
        BY_THE_PERSON
    }

    /**
     * Three reviews of one author, each of another pull request. A second person's words are in the first pull request
     * only. When that person is erased, the first review's result and feedback go, and the author keeps those of the two
     * others: neither copied the person's words. The mentor's feedback names the people that its own call read.
     */
    @ParameterizedTest
    @CsvSource({
        "NONE, BY_AN_ADMINISTRATOR",
        "LEGACY_COMPOSITION, BY_AN_ADMINISTRATOR",
        "MENTOR_WORK_CALL, BY_AN_ADMINISTRATOR",
        "NONE, BY_THE_PERSON",
        "LEGACY_COMPOSITION, BY_THE_PERSON",
        "MENTOR_WORK_CALL, BY_THE_PERSON"
    })
    void shouldKeepTheLaterResultsWhenAPersonWhomOnlyTheFirstReviewCopiedIsErased(Reader reader, Erasure erasure) {
        var commenter = commenter();
        model = this::raise;
        alsoCopied = List.of(commenter.identity());
        try (var first = claimedReview(FeedbackMode.AUTOMATIC, ReviewOrigin.REQUEST)) {
            alsoCopied = List.of();
            reviewedBy(reader, first);
            try (var second = anotherPullRequest(first)) {
                reviewedBy(reader, second);
                try (var third = anotherPullRequest(second)) {
                    reviewedBy(reader, third);
                    var reviews = List.of(first, second, third);
                    if (reader != Reader.NONE)
                        assertThat(reviews.stream().map(review -> receiptNames(review, commenter)))
                                .as("the later read puts the person on each job's receipt")
                                .containsOnly(true);

                    erase(commenter, erasure);

                    assertThat(reviews.stream().map(this::resultsLeft).toList())
                            .as("results left of the three reviews")
                            .containsExactly(0, 1, 1);
                    if (reader == Reader.MENTOR_WORK_CALL)
                        assertThat(reviews.stream().map(this::feedbackLeft).toList())
                                .as("feedback left of the three reviews")
                                .containsExactly(0, 1, 1);
                }
            }
        }
    }

    /**
     * The read after the seal puts the person on the job's receipt, and the receipt expires long before the feedback.
     * The next review of the same work takes the person over from the receipt, so a later erasure still finds its
     * feedback and its result: their records now name the person. The second review's feedback stays: its own record
     * names the people that its call read, as when the receipts are kept.
     */
    @Test
    void shouldDeleteTheFeedbackOfRepeatedReviewsAfterTheirReceiptsExpired() {
        var commenter = commenter();
        model = this::raise;
        alsoCopied = List.of(commenter.identity());
        try (var first = claimedReview(FeedbackMode.AUTOMATIC, ReviewOrigin.REQUEST)) {
            alsoCopied = List.of();
            reviewedBy(Reader.MENTOR_WORK_CALL, first);
            try (var second = anotherPullRequest(first)) {
                reviewedBy(Reader.MENTOR_WORK_CALL, second);
                try (var repeated = again(second)) {
                    reviewedBy(Reader.MENTOR_WORK_CALL, repeated);
                    var reviews = List.of(first, second, repeated);
                    assertThat(reviews.stream().map(this::feedbackLeft)).containsExactly(1, 1, 1);
                    reviews.forEach(this::expire);
                    assertThat(reviews.stream().map(review -> receiptNames(review, commenter)))
                            .as("the receipts expired")
                            .containsOnly(false);

                    erase(commenter, Erasure.BY_AN_ADMINISTRATOR);

                    assertThat(reviews.stream().map(this::feedbackLeft).toList())
                            .as("feedback left of the three reviews")
                            .containsExactly(0, 1, 0);
                    assertThat(reviews.stream().map(this::resultsLeft).toList())
                            .as("results left of the three reviews")
                            .containsExactly(0, 1, 0);
                }
            }
        }
    }

    /** The erasure keeps the result and removes its job's receipt. The next review still reads and stores its own. */
    @Test
    void shouldReviewTheSameWorkAgainAfterAnErasureKeptItsEarlierResult() {
        var commenter = commenter();
        model = this::raise;
        alsoCopied = List.of(commenter.identity());
        try (var first = claimedReview(FeedbackMode.AUTOMATIC, ReviewOrigin.REQUEST)) {
            alsoCopied = List.of();
            reviewedBy(Reader.MENTOR_WORK_CALL, first);
            try (var second = anotherPullRequest(first)) {
                reviewedBy(Reader.MENTOR_WORK_CALL, second);
                erase(commenter, Erasure.BY_AN_ADMINISTRATOR);
                assertThat(resultsLeft(second)).isOne();

                try (var repeated = again(second)) {
                    reviewedBy(Reader.NONE, repeated);

                    assertThat(resultsLeft(repeated)).isOne();
                    assertThat(receiptNames(repeated, commenter)).isFalse();
                }
            }
        }
    }

    /** The earlier review's job and receipt expired. The next review still reads the earlier result and stores its own. */
    @Test
    void shouldReviewTheSameWorkAgainAfterTheEarlierReceiptExpired() {
        try (var first = claimedReview(FeedbackMode.AUTOMATIC, ReviewOrigin.REQUEST)) {
            reviewedBy(Reader.NONE, first);
            expire(first);

            try (var repeated = again(first)) {
                reviewedBy(Reader.NONE, repeated);

                assertThat(resultsLeft(repeated)).isOne();
            }
        }
    }

    /**
     * A read that ends before the admission can still reach the result's words. The result's own copy record then names
     * the people of that read, so their erasure deletes the result.
     */
    @Test
    void shouldDeleteAResultWhenItsRunReadThePersonsWordsBeforeTheAdmission() {
        var commenter = commenter();
        try (var review = claimedReview(FeedbackMode.AUTOMATIC, ReviewOrigin.REQUEST)) {
            stage(review, request(review, notMetCandidate(SUMMARY)));
            receipts.indexLateRead(
                    review.identity(),
                    () -> "read",
                    read -> new AttemptCopyReceipts.LateCopies(
                            List.of(new HistoryCopy(true, List.of(commenter.identity()), List.of(), List.of()))));
            seal(review);
            close(review);
            assertThat(resultsLeft(review)).isOne();

            erase(commenter, Erasure.BY_AN_ADMINISTRATOR);

            assertThat(resultsLeft(review)).isZero();
        }
    }

    /** A person who wrote on a pull request and has an account. */
    private record Commenter(long accountId, PersonCopyIdentity identity) {}

    private Commenter commenter() {
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(
                        () -> providers.save(new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        long nativeId = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
        users.save(TestUserFactory.createUser(nativeId, "commenter-" + nativeId, provider));
        var account = accounts.saveAndFlush(new Account("Commenter on the first pull request"));
        var link = new Identity();
        link.setAccount(account);
        link.setProviderId(Objects.requireNonNull(provider.getId()));
        link.setProviderUserKey(Long.toString(nativeId));
        identities.saveAndFlush(link);
        return new Commenter(
                Objects.requireNonNull(account.getId()),
                new PersonCopyIdentity("GITHUB", provider.getServerUrl(), Long.toString(nativeId), null));
    }

    /** The job row goes after its retention period, and then its receipt. */
    private void expire(ClaimedReview review) {
        owner.update("DELETE FROM review_job WHERE id = ?", review.identity().jobId());
        evidenceReceipts.retireReceiptsOfDeletedJobs(500);
    }

    private void erase(Commenter person, Erasure erasure) {
        if (erasure == Erasure.BY_THE_PERSON) {
            personData.eraseForAccount(person.accountId());
            return;
        }
        var administrator = new Account("Erasure administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        UUID request = personData
                .preview(administratorId, person.accountId(), List.of())
                .request()
                .getId();
        personData.requestErasure(request, administratorId, true, false);
        personData.run(request);
        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
    }

    private void reviewedBy(Reader reader, ClaimedReview review) {
        stage(review, request(review, notMetCandidate(SUMMARY)));
        if (reader == Reader.LEGACY_COMPOSITION) seal(review);
        else sealForTheMentor(review);
        close(review);
        if (reader != Reader.MENTOR_WORK_CALL) return;
        assertThat(intake.admit(review.developerId(), 20)).isOne();
        assertThat(runner.run(review.developerId())).isOne();
    }

    private @Nullable Integer resultsLeft(ClaimedReview review) {
        return owner.queryForObject(
                "SELECT count(*)::int FROM result WHERE review_id = ?", Integer.class, review.reviewId());
    }

    private @Nullable Integer feedbackLeft(ClaimedReview review) {
        return owner.queryForObject(
                "SELECT count(*)::int FROM feedback WHERE review_id = ?", Integer.class, review.reviewId());
    }

    private @Nullable Boolean receiptNames(ClaimedReview review, Commenter person) {
        return owner.queryForObject(
                """
                SELECT EXISTS (SELECT 1 FROM person_evidence_copy c, jsonb_array_elements(c.payload->'identities') i
                    WHERE c.job_id = ? AND i->>'subject' = ?)
                """, Boolean.class, review.identity().jobId(), person.identity().subject());
    }

    /** A claimed review of one pull request revision, its job attempt and its captured evidence. */
    private record ClaimedReview(
            ReviewIntegrationData.Scenario scenario,
            ResultAdmissionService.AdmissionIdentity identity,
            UUID reviewId,
            String practiceSlug,
            ItemRef item,
            String itemVersion,
            long developerId,
            String repository,
            int pullRequestNumber,
            PreparedJobInputs inputs,
            ReviewAdmissionData.Pending pending)
            implements AutoCloseable {
        long workspaceId() {
            return identity.workspaceId();
        }

        @Override
        public void close() {
            inputs.close();
        }
    }

    /**
     * A running review of one revision of a pull request by an author who may have a Mentor: active, consenting, a
     * visible member with practice feedback on, and linked to the pull request's author.
     */
    private ClaimedReview claimedReview(FeedbackMode mode, ReviewOrigin origin) {
        return claimedReview(mode, origin, null);
    }

    /** A running review of another pull request by the same author, in the earlier review's workspace and repository. */
    private ClaimedReview anotherPullRequest(ClaimedReview earlier) {
        return claimedReview(FeedbackMode.AUTOMATIC, ReviewOrigin.REQUEST, earlier);
    }

    private ClaimedReview claimedReview(FeedbackMode mode, ReviewOrigin origin, @Nullable ClaimedReview earlier) {
        var scenario = earlier == null ? data.scenario(DefinitionTestFixtures.definition()) : earlier.scenario();
        var workspace = scenario.workspace();
        // A practice override cannot turn on a copy on the work that the workspace keeps off.
        jdbc.update(
                "UPDATE workspace SET practice_default_feedback_mode = 'AUTOMATIC', work_copy_enabled = true WHERE id = ?",
                workspace.getId());
        jdbc.update(
                "UPDATE practice SET feedback_mode = ? WHERE workspace_id = ? AND id = ?",
                mode.name(),
                workspace.getId(),
                scenario.practice().getId());
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(
                        () -> providers.save(new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        if (earlier != null) {
            Long earlierPull = Objects.requireNonNull(earlier.item().sourceId());
            Long authorId = owner.queryForObject("SELECT author_id FROM issue WHERE id = ?", Long.class, earlierPull);
            Long repositoryId =
                    owner.queryForObject("SELECT repository_id FROM issue WHERE id = ?", Long.class, earlierPull);
            var author = users.findById(Objects.requireNonNull(authorId)).orElseThrow();
            var repository =
                    repositories.findById(Objects.requireNonNull(repositoryId)).orElseThrow();
            return pulled(
                    origin,
                    scenario,
                    provider,
                    author,
                    Objects.requireNonNull(author.getNativeId()),
                    repository,
                    Objects.requireNonNull(earlier.item().parentId()),
                    earlier.pullRequestNumber() + 1);
        }
        long authorNativeId = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
        var author = users.save(TestUserFactory.createUser(authorNativeId, "author-" + authorNativeId, provider));
        var identity = new Identity();
        identity.setAccount(scenario.account());
        identity.setProviderId(Objects.requireNonNull(provider.getId()));
        identity.setProviderUserKey(Long.toString(authorNativeId));
        identities.saveAndFlush(identity);
        long installation = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
        // A token connection: the provider reads its stored token instead of minting one from GitHub.
        var connection = new Connection(
                workspace,
                IntegrationKind.GITHUB,
                null,
                new ConnectionConfig.GitHubPatConfig("mentor-journey", null, Set.of()));
        connection.setCredentials(new BearerToken("journey-token-" + installation, null), credentials);
        ConnectionFixtures.reachState(connection, IntegrationState.ACTIVE);
        connections.saveAndFlush(connection);
        var now = Instant.now();
        var repository = new Repository();
        repository.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        repository.setProvider(provider);
        repository.setName("work-" + installation);
        repository.setNameWithOwner("mentor-journey/work-" + installation);
        repository.setHtmlUrl("https://github.com/" + repository.getNameWithOwner());
        repository.setDefaultBranch("main");
        repository.setVisibility(Repository.Visibility.PUBLIC);
        repository.setPushedAt(now);
        repository.setCreatedAt(now);
        repository.setUpdatedAt(now);
        repository = repositories.saveAndFlush(repository);
        monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(
                workspace, repository.getNameWithOwner(), repository.getNativeId()));
        var parent = new Item();
        parent.setWorkspaceId(workspace.getId());
        parent.setKind(ScmItemEvents.REPOSITORY);
        parent.setSourceId(repository.getId());
        parent.setCreatedAt(now);
        parent = items.saveAndFlush(parent);
        return pulled(
                origin,
                scenario,
                provider,
                author,
                authorNativeId,
                repository,
                Objects.requireNonNull(parent.getId()),
                17);
    }

    /** The pull request, its item and its running review, for an author whose workspace and repository exist. */
    private ClaimedReview pulled(
            ReviewOrigin origin,
            ReviewIntegrationData.Scenario scenario,
            IdentityProvider provider,
            User author,
            long authorNativeId,
            Repository repository,
            long parentId,
            int number) {
        var workspace = scenario.workspace();
        var now = Instant.now();
        var pull = new PullRequest();
        pull.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        pull.setProvider(provider);
        pull.setRepository(repository);
        pull.setNumber(number);
        pull.setTitle("Retry the invoice export");
        pull.setBody(QUOTE);
        pull.setState(Issue.State.OPEN);
        pull.setAuthor(author);
        pull.setHtmlUrl(repository.getHtmlUrl() + "/pull/" + number);
        pull.setCreatedAt(now);
        pull.setUpdatedAt(now);
        pull.setHeadRefOid("a".repeat(40));
        pull.setBaseRefOid("b".repeat(40));
        pull.setHeadRefName("export-retry");
        pull.setBaseRefName("main");
        pull = pullRequests.saveAndFlush(pull);
        github.head(repository.getNameWithOwner(), pull.getNumber(), pull.getHeadRefOid());
        var pullItem = new Item();
        pullItem.setWorkspaceId(workspace.getId());
        pullItem.setKind(ScmItemEvents.PULL_REQUEST);
        pullItem.setParentId(parentId);
        pullItem.setSourceId(pull.getId());
        pullItem.setCreatedAt(now);
        pullItem = items.saveAndFlush(pullItem);
        var item = new ItemRef(
                workspace.getId(),
                pullItem.getId(),
                pullItem.getKind(),
                pullItem.getSourceId(),
                pullItem.getParentId(),
                null);
        return running(
                origin, scenario, provider, authorNativeId, repository.getNameWithOwner(), number, pullItem, item, 0);
    }

    /** Another running review of the same work, which reads the earlier review's result as each review does. */
    private ClaimedReview again(ClaimedReview earlier) {
        Long authorNativeId = owner.queryForObject(
                "SELECT u.native_id FROM issue i JOIN \"user\" u ON u.id = i.author_id WHERE i.id = ?",
                Long.class,
                Objects.requireNonNull(earlier.item().sourceId()));
        return running(
                ReviewOrigin.REQUEST,
                earlier.scenario(),
                providers
                        .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                        .orElseThrow(),
                Objects.requireNonNull(authorNativeId),
                earlier.repository(),
                earlier.pullRequestNumber(),
                items.findById(earlier.item().itemId()).orElseThrow(),
                earlier.item(),
                1);
    }

    /** A running review of the work, whose capture copies the work and the {@code previous} results about it. */
    private ClaimedReview running(
            ReviewOrigin origin,
            ReviewIntegrationData.Scenario scenario,
            IdentityProvider provider,
            long authorNativeId,
            String repository,
            int number,
            Item pullItem,
            ItemRef item,
            int previous) {
        var workspace = scenario.workspace();
        var now = Instant.now();
        var reviewed = new ReviewIntegrationData.Scenario(workspace, scenario.account(), scenario.practice(), pullItem);
        var version = itemSource.currentVersion(item).orElseThrow();
        long developerId = Objects.requireNonNull(scenario.account().getId());
        var pending = admissions.pending(reviewed, now, developerId, version.value(), origin);
        // A producer-aware server writes no pin before the first seal; the seal chooses it.
        jdbc.update(
                "UPDATE review SET base_version = ?, feedback_producer = NULL WHERE workspace_id = ? AND id = ?",
                version.baseVersion(),
                workspace.getId(),
                pending.review().getId());
        jdbc.update(
                "UPDATE account SET status = 'ACTIVE', ai_choice = 'CLOUD', ai_choice_at = now(),"
                        + " feedback_delivery_enabled = true WHERE id = ?",
                developerId);
        jdbc.update(
                "UPDATE membership SET hidden = false, left_at = NULL WHERE workspace_id = ? AND account_id = ?",
                workspace.getId(),
                developerId);
        var job = jobs.findById(pending.jobId()).orElseThrow();
        byte[] record = ("# Retry the invoice export\n\n" + QUOTE + "\n").getBytes(StandardCharsets.UTF_8);
        files.beginPersonCapture(job);
        recorder.recordIdentity(
                new PersonCopyIdentity("GITHUB", provider.getServerUrl(), Long.toString(authorNativeId), null));
        alsoCopied.forEach(recorder::recordIdentity);
        assertThat(assignments.load(job).stream().flatMap(assignment -> history.previousResults(assignment).stream()))
                .as("results of earlier reviews of the same work")
                .hasSize(previous);
        var captured = capture(record);
        var capturedFiles = new TreeMap<String, byte[]>();
        capturedFiles.put(RECORD, record);
        capturedFiles.put(SandboxLayout.MANIFEST_PATH, mapper.writeValueAsBytes(captured.path("manifest")));
        var inputs = files.prepare(job, new PreparedEvidence(capturedFiles, null), null);
        job.setCapture(captured);
        job.setConfigSnapshot(new ConfigSnapshot(
                        ConfigSnapshot.SCHEMA_VERSION,
                        new FrozenModel(
                                LlmApiProtocol.OPENAI_COMPLETIONS,
                                "https://model.example",
                                "journey-model",
                                null,
                                null,
                                null,
                                null,
                                DataHandlingTier.UNDECLARED,
                                null,
                                null,
                                false),
                        200_000,
                        4_000,
                        600)
                .toJson(mapper));
        jobs.saveAndFlush(job);
        return new ClaimedReview(
                scenario,
                new ResultAdmissionService.AdmissionIdentity(job.getId(), workspace.getId(), 0, job.getRunId()),
                pending.review().getId(),
                scenario.practice().getSlug(),
                item,
                version.value(),
                developerId,
                repository,
                number,
                inputs,
                pending);
    }

    /** What the worker's capture recorded: the pull request record, staged and citable as one text. */
    private ObjectNode capture(byte[] record) {
        String sha256 = ProvenanceDigest.sha256Hex(record);
        var capture = EvidenceSnapshotFixtures.snapshot(mapper);
        var source = EvidenceSnapshotFixtures.availableSource(capture, "scm.pull-request.core", null);
        EvidenceSnapshotFixtures.file(capture, source, RECORD, sha256).put("bytes", record.length);
        capture.withObject("manifest")
                .withArray("citableTexts")
                .addObject()
                .put("source", "scm.pull-request.core")
                .put("path", RECORD)
                .put("side", "NEW")
                .putNull("commit")
                .put("stagedPath", RECORD)
                .put("sha256", sha256);
        return capture;
    }

    private AdmissionRequestDTO request(ClaimedReview review, JsonNode candidate) {
        return new AdmissionRequestDTO(
                3,
                review.reviewId(),
                review.identity().jobId(),
                review.identity().attempt(),
                List.of(new SubmittedResultDTO(
                        review.practiceSlug(),
                        Long.toString(review.item().itemId()),
                        review.itemVersion(),
                        candidate,
                        List.of())),
                List.of());
    }

    /** One problem that the pull request's own record shows, at the quoted line. */
    private JsonNode notMetCandidate(String summary) {
        return mapper.readTree("""
            {"outcome":"NOT_MET","summary":"%s",
             "explanation":"The pull request says its new export handler returns without the failure cause, so an operator cannot trace a failed export.",
             "citations":[],
             "problems":[{"key":"failure-cause-dropped","severity":"MAJOR","summary":"The failure cause is dropped",
               "explanation":"The new handler catches the export failure and returns without it.",
               "citations":[{"sourceKind":"scm.pull-request.core","sourcePath":"%s","path":"%s",
                 "startLine":3,"endLine":3,"quote":"%s"}],
               "basis":{"type":"introduced","head":0,"explanation":"This pull request adds the handler."},
               "nextStep":"Rethrow the failure with its cause, or record the export as failed."}],
             "evidence":{},
             "coverage":{"source":"host","reads":1,"truncatedReads":0,"failedReads":0,"receipts":[],"complete":true}}
            """.formatted(summary, RECORD, RECORD, QUOTE));
    }

    private JsonNode metCandidate() {
        return mapper.readTree("""
            {"outcome":"MET","summary":"The export handler keeps its failure cause",
             "explanation":"The pull request record shows the handler and its failure path.",
             "citations":[{"sourceKind":"scm.pull-request.core","sourcePath":"%s","path":"%s",
               "startLine":3,"endLine":3,"quote":"%s"}],
             "evidence":{},
             "coverage":{"source":"host","reads":1,"truncatedReads":0,"failedReads":0,"receipts":[],"complete":true}}
            """.formatted(RECORD, RECORD, QUOTE));
    }

    private void stage(ClaimedReview review, AdmissionRequestDTO request) {
        admission.stage(review.identity(), request);
    }

    /** The seal, with the gate open for the author's workspace, as the release that opens it configures it. */
    private AdmissionResponseDTO sealForTheMentor(ClaimedReview review) {
        openTheGate(review);
        try {
            return seal(review);
        } finally {
            producers.setAllowMentorBeforeAdviceErasure(false);
            producers.setMentorWorkspaceIds(Set.of());
        }
    }

    private void openTheGate(ClaimedReview review) {
        producers.setAllowMentorBeforeAdviceErasure(true);
        producers.setMentorWorkspaceIds(Set.of(review.workspaceId()));
    }

    private AdmissionResponseDTO seal(ClaimedReview review) {
        return admission.admit(
                review.identity(),
                new SealResultsRequestDTO(
                        3,
                        review.reviewId(),
                        review.identity().jobId(),
                        review.identity().attempt()),
                () -> {});
    }

    /** A review whose one NOT_MET result the Mentor may answer: sealed for the Mentor, then closed. */
    private AdmissionResponseDTO sealedWithAFinding(ClaimedReview review) {
        stage(review, request(review, notMetCandidate(SUMMARY)));
        var admitted = sealForTheMentor(review);
        close(review);
        return admitted;
    }

    /**
     * The job ends and the review closes, as the completion pass closes it after a seal. The Mentor prepares feedback
     * only for a closed review.
     */
    private void close(ClaimedReview review) {
        close(review, ReviewStatus.COMPLETE, null);
    }

    /** A partial, failed or cancelled review carries its stop reason ({@code ck_review_reason}). */
    private void close(ClaimedReview review, ReviewStatus status, @Nullable ReviewStopReason stop) {
        RuntimeJobTestData.updateJobs(
                jdbc,
                "UPDATE review_job SET status = 'COMPLETED', completed_at = now() WHERE workspace_id = ? AND id = ?",
                review.workspaceId(),
                review.identity().jobId());
        jdbc.update(
                "UPDATE review SET status = ?, stop_reason = ?, completed_at = now() WHERE workspace_id = ? AND id = ?",
                status.name(),
                stop == null ? null : stop.name(),
                review.workspaceId(),
                review.reviewId());
    }

    /** The model raises every NOT_MET result in one summary on the work. */
    private ReviewModelCalls.Answer raise(WorkPlaceCompositions.Prompt prompt) {
        var answer = decided(prompt, "RAISE");
        var resultIds = resultIds(prompt);
        var summary = answer.putObject("summary");
        var basedOn = summary.putArray("basedOn");
        resultIds.forEach(basedOn::add);
        summary.put("body", SUMMARY);
        return new ReviewModelCalls.Answer.Called(answer.toString(), MODEL);
    }

    /** The model withholds every NOT_MET result as below its bar, and writes no text. */
    private ReviewModelCalls.Answer belowTheBar(WorkPlaceCompositions.Prompt prompt) {
        var answer = decided(prompt, "BELOW_BAR");
        answer.putNull("summary");
        return new ReviewModelCalls.Answer.Called(answer.toString(), MODEL);
    }

    private ObjectNode decided(WorkPlaceCompositions.Prompt prompt, String disposition) {
        var answer = mapper.createObjectNode();
        var chosen = answer.putArray("decisions");
        for (String resultId : resultIds(prompt))
            chosen.addObject().put("resultId", resultId).put("disposition", disposition);
        answer.putArray("inline");
        return answer;
    }

    /** The NOT_MET results that the prompt's tool asks a decision for. */
    private List<String> resultIds(WorkPlaceCompositions.Prompt prompt) {
        var ids = new ArrayList<String>();
        mapper.readTree(prompt.toolParameters())
                .path("properties")
                .path("decisions")
                .path("items")
                .path("properties")
                .path("resultId")
                .path("enum")
                .forEach(id -> ids.add(id.asString()));
        assertThat(ids).isNotEmpty();
        return ids;
    }

    /** One summary on the work, composed by the LEGACY composer from the sealed result. */
    private static FeedbackPackage legacyComposition(AdmissionResponseDTO admitted, @Nullable String context) {
        var result = admitted.admitted().getFirst();
        var support = List.of(new FeedbackCompositionTrace.Support(
                result.resultId(), result.problems().getFirst().id()));
        return new FeedbackPackage(
                List.of(result.resultId()),
                List.of(new ComposedFeedback(
                        FeedbackDestination.ON_WORK,
                        List.of(result.resultId()),
                        SUMMARY,
                        List.of(),
                        null,
                        new FeedbackCompositionTrace(
                                List.of(new FeedbackCompositionTrace.CopySupport(FeedbackCopyKind.SUMMARY, 0, support)),
                                List.of(),
                                null,
                                result.resultId()),
                        null)),
                true,
                context);
    }

    /** The author withdraws consent to AI, or leaves the workspace. */
    private void revoke(ClaimedReview review, String revoked) {
        if (revoked.equals("consent"))
            jdbc.update("UPDATE account SET ai_choice = 'NO_AI' WHERE id = ?", review.developerId());
        else
            jdbc.update(
                    "UPDATE membership SET left_at = now() WHERE workspace_id = ? AND account_id = ?",
                    review.workspaceId(),
                    review.developerId());
    }

    /** The lease of the review's attempt lapses, as it does when its holder stops. */
    private void lapse(ClaimedReview review) {
        owner.update(
                "UPDATE mentor_attempt SET leased_until = now() - interval '1 second'"
                        + " WHERE request_id IN (SELECT id FROM mentor_request WHERE review_id = ?)",
                review.reviewId());
    }

    private void drain() {
        ActionTestSupport.drain(executor, jdbc);
    }

    /** The job's producer and reason, then the review's pin. */
    private List<@Nullable String> producer(ClaimedReview review) {
        var job = owner.queryForMap(
                "SELECT feedback_producer, feedback_producer_reason FROM review_job WHERE id = ?",
                review.identity().jobId());
        var pin = owner.queryForObject(
                "SELECT feedback_producer FROM review WHERE id = ?", String.class, review.reviewId());
        var values = new ArrayList<@Nullable String>();
        values.add((String) job.get("feedback_producer"));
        values.add((String) job.get("feedback_producer_reason"));
        values.add(pin);
        return values;
    }

    private List<@Nullable String> resultOutcomes(ClaimedReview review) {
        return owner.queryForList(
                "SELECT outcome FROM result WHERE workspace_id = ? AND review_id = ?",
                String.class,
                review.workspaceId(),
                review.reviewId());
    }

    private List<@Nullable String> reviewItems(ClaimedReview review) {
        return owner.queryForList(
                "SELECT state || ' ' || coalesce(reason, 'null') FROM review_item WHERE review_id = ?",
                String.class,
                review.reviewId());
    }

    private int handoffs(ClaimedReview review) {
        return Objects.requireNonNull(owner.queryForObject(
                "SELECT count(*) FROM work_place_handoff WHERE review_id = ? AND producer = 'COMPOSER'",
                Integer.class,
                review.reviewId()));
    }

    private List<@Nullable String> events(ClaimedReview review) {
        return owner.queryForList(
                "SELECT kind || ' ' || disposition FROM mentor_event WHERE review_id = ?",
                String.class,
                review.reviewId());
    }

    /** Each Mentor request of the review: its state, end reason and work outcome. */
    private List<@Nullable String> requests(ClaimedReview review) {
        return owner.queryForList(
                "SELECT state || ' ' || coalesce(end_reason, 'null') || ' ' || coalesce(work_outcome, 'null')"
                        + " FROM mentor_request WHERE review_id = ?",
                String.class,
                review.reviewId());
    }

    private List<Feedback> feedback(ClaimedReview review) {
        return owner.query(
                "SELECT id, destination, state, stop_reason, person_account_id, item_id, body FROM feedback"
                        + " WHERE workspace_id = ? AND review_id = ? ORDER BY created_at, id",
                (row, index) -> new Feedback(
                        row.getObject("id", UUID.class),
                        row.getString("destination"),
                        row.getString("state"),
                        row.getString("stop_reason"),
                        row.getLong("person_account_id"),
                        row.getObject("item_id", Long.class),
                        row.getString("body")),
                review.workspaceId(),
                review.reviewId());
    }

    private List<ScriptedCommentThreads.Comment> posts(ClaimedReview review) {
        return github.threads().on(ScriptedGitHub.pullRequest(review.repository(), review.pullRequestNumber()));
    }

    private void silence(boolean engaged) {
        var current = settings.get();
        if (current.isSilentModeEngaged() != engaged)
            settings.updateSilentMode(
                    engaged,
                    engaged ? "restored after the Mentor review journey" : null,
                    null,
                    EntityTagPrecondition.parse("\"" + current.getVersion() + "\""));
    }
}
