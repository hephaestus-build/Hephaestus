package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyRecorder;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.agentruns.context.HistoryCopy;
import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.aimodels.config.ConfigSnapshot;
import de.tum.cit.aet.hephaestus.aimodels.config.FrozenModel;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.delivery.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.delivery.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.delivery.scm.feedback.PostedText;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackDecisionAction;
import de.tum.cit.aet.hephaestus.mentor.basis.PrivateSources;
import de.tum.cit.aet.hephaestus.mentor.feedback.EarlierDecisions;
import de.tum.cit.aet.hephaestus.mentor.feedback.page.PracticePageFeedbackService;
import de.tum.cit.aet.hephaestus.mentor.feedback.page.dto.PracticePageCardDTO;
import de.tum.cit.aet.hephaestus.mentor.feedback.page.dto.PracticePageFeedbackDTO;
import de.tum.cit.aet.hephaestus.mentor.feedback.text.ComposedFeedback;
import de.tum.cit.aet.hephaestus.mentor.handler.CompositionAdmissions;
import de.tum.cit.aet.hephaestus.mentor.handler.composition.FeedbackPackage;
import de.tum.cit.aet.hephaestus.mentor.proxy.dto.AdmissionResponseDTO;
import de.tum.cit.aet.hephaestus.mentor.proxy.dto.PracticePageSupportDTO;
import de.tum.cit.aet.hephaestus.mentor.settings.FeedbackSettingsFixtures;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCompositionTrace;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorSourceEvidence;
import de.tum.cit.aet.hephaestus.mentor.spi.ModelCatalog;
import de.tum.cit.aet.hephaestus.mentor.spi.OnWorkFeedback;
import de.tum.cit.aet.hephaestus.mentor.spi.PracticePageCompositions;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewModelCalls;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewRouteAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.RouteAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.mentor.spi.WorkPlaceCompositions;
import de.tum.cit.aet.hephaestus.operations.settings.InstanceSettingsService;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.practices.practice.settings.PracticeSettingsFixtures;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceFolderPersonDataCatalog;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.context.JobEvidenceFiles;
import de.tum.cit.aet.hephaestus.reviews.handler.EvidenceSnapshotFixtures;
import de.tum.cit.aet.hephaestus.reviews.handler.FeedbackProducerProperties;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.PreparedJobInputs;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.AdmissionRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.SealResultsRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewSettingsFixtures;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewTermination;
import de.tum.cit.aet.hephaestus.reviews.review.admission.RuntimeNonResultDTO;
import de.tum.cit.aet.hephaestus.reviews.review.admission.SubmittedResultDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCompletion;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamAiReviewCheck;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedCommentThreads;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedGitHub;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.context.PreparedEvidence;
import de.tum.cit.aet.hephaestus.work.item.Item;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.assertj.core.api.SoftAssertions;
import org.awaitility.Awaitility;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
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
    private static final String METADATA = "context/metadata.json";
    private static final String QUOTE = "The export handler now catches the failure and returns without its cause.";
    private static final String SUMMARY = "Keep the failure cause when the export handler gives up.";
    private static final String MODEL = "scripted-model";
    // Feedback on the work that differs from the finding's own summary, so a prompt that carries it can be told apart.
    private static final String WORK_NOTE = "The export error loses its cause; return the error with its cause.";
    // The time a prompt read the public history, and its answer cutoff: both differ from one read to the next.
    private static final Pattern READ_TIME =
            Pattern.compile("(readAt\\W{1,6}|as read at |answerCutoff=)\\d{4}-\\d{2}-\\d{2}T[\\d:.]+Z");

    @Autowired
    private PracticePageFeedbackService practicePage;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private PersonDataService personData;

    @Autowired
    private AttemptCopyReceipts receipts;

    @Autowired
    private AccountRepository accounts;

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
    private CompositionAdmissions compositionAdmissions;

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
    private WorkspaceLocks workspaceLocks;

    @Autowired
    private MentorAttemptRepository attemptRows;

    @Autowired
    private MentorReviewSignals signals;

    @Autowired
    private ReviewEndings endings;

    @Autowired
    private ReviewTermination terminations;

    @Autowired
    private ExhaustedClaims exhausted;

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
    private PracticePageCompositions pages;

    @Autowired
    private PersonDataCopyFence copies;

    @Autowired
    private Removals removals;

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

    /** The model's next answer to the practice page's prompt: by default it calls no tool, so the page gets nothing. */
    private Function<PracticePageCompositions.Prompt, ReviewModelCalls.Answer> pageModel =
            prompt -> new ReviewModelCalls.Answer.NoCall();

    /** What happens between the check of the page's answer and the commit. */
    private Runnable afterPageCheck = () -> {};

    private MentorReviewRunner runner;
    private boolean silencedBefore;

    @BeforeEach
    void setUp() {
        // A new instance starts silenced, and so does the test database; these tests assert what is posted.
        silencedBefore = settings.get().isSilentModeEngaged();
        silence(false);
        // The route port stands for the workspace's practice review model, which MentorReviewRoutesTest covers.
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
                reviewRows, placeRows, authority, routes, onWork, teamAi, mock(TeamSealCommit.class), pages);
        var store = new MentorAttempts(
                attemptRows,
                copies,
                workspaceLocks,
                removals,
                owners,
                mock(MentorAuthorization.class),
                mock(MentorSourceEvidence.class),
                List.of(rules),
                signals,
                exhausted,
                endings);
        // The runner holds no transaction: each step of the attempt store runs in its own, as the server's bean does.
        var proxy = new ProxyFactory(store);
        proxy.setProxyTargetClass(true);
        TransactionManager manager = transactionManager;
        proxy.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        ReviewModelCalls calls = call -> {
            asked.add(call);
            return switch (call.prompt() instanceof CorrectionPrompt again ? again.first() : call.prompt()) {
                case WorkPlaceCompositions.Prompt work -> model.apply(work);
                case PracticePageCompositions.Prompt page -> pageModel.apply(page);
                default -> throw new AssertionError("An unknown prompt " + call.prompt());
            };
        };
        runner = new MentorReviewRunner(
                (MentorAttempts) proxy.getProxy(),
                places,
                intake,
                transactions,
                workPlaces,
                new ReviewSessions(calls, checkedPages()),
                onWork,
                new MentorReviewProperties(true),
                meters,
                mock(MentorTeamAttempts.class),
                mock(TeamReviewWork.class),
                mock(TeamQuestionWork.class));
    }

    /** The server's own page sessions, with {@link #afterPageCheck} after each check. */
    private PracticePageCompositions checkedPages() {
        return new PracticePageCompositions() {
            @Override
            public Optional<Session> prompt(SealedReviewRef review, long accountId) {
                return pages.prompt(review, accountId);
            }

            @Override
            public WorkPlaceCompositions.Check call(
                    SealedReviewRef review, long accountId, Prompt prompt, String tool, String arguments) {
                var checked = pages.call(review, accountId, prompt, tool, arguments);
                afterPageCheck.run();
                return checked;
            }

            @Override
            public boolean vouches(SealedReviewRef review) {
                return pages.vouches(review);
            }

            @Override
            public boolean maySend(SealedReviewRef review, long accountId) {
                return pages.maySend(review, accountId);
            }
        };
    }

    @AfterEach
    void restore() {
        try {
            // Cases that end at erasure can still have deliveries in the shared queue.
            drain();
        } finally {
            producers.setAllowMentorBeforeAdviceErasure(false);
            producers.setMentorWorkspaceIds(Set.of());
            silence(silencedBefore);
        }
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
     * The records of what Hephaestus said follow one review from its end to the mentor's: open while the mentor still
     * writes, then why it wrote nothing. The records of a server that stops in between stay open until a later pass.
     */
    @Test
    void shouldKeepTheRecordsOpenFromTheEndOfTheReviewUntilTheMentorSaidNothing() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC, ReviewOrigin.REQUEST)) {
            stage(review, request(review, metCandidate()));
            sealForTheMentor(review);
            assertThat(records(review)).isEmpty();

            end(review);
            assertThat(records(review)).containsExactly("PERSON OPEN", "WORK OPEN");
            assertThat(intake.admit(review.developerId(), 20)).isOne();
            assertThat(records(review)).containsExactly("PERSON OPEN", "WORK OPEN");
            runner.run(review.developerId());

            assertThat(requests(review)).containsExactly("ANSWERED REVIEWED NOTHING_TO_SAY");
            assertThat(records(review)).containsExactly("PERSON SILENT NOTHING_TO_SAY", "WORK SILENT NO_FEEDBACK");
        }
    }

    /** The mentor's two texts are stored after the end, and each replaces its open record. */
    @Test
    void shouldRecordTheFeedbackThatTheMentorStoresAfterTheEnd() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC, ReviewOrigin.REQUEST)) {
            stage(review, request(review, notMetCandidate(SUMMARY)));
            sealForTheMentor(review);
            end(review);
            assertThat(records(review)).containsExactly("PERSON OPEN", "WORK OPEN");
            assertThat(intake.admit(review.developerId(), 20)).isOne();
            model = this::raise;
            pageModel = this::withholdThePage;

            assertThat(runner.run(review.developerId())).isOne();

            assertThat(feedback(review))
                    .extracting(Feedback::destination)
                    .containsExactlyInAnyOrder("ON_WORK", "PRACTICE_PAGE");
            // A withheld text is a text: its own row says why nobody got it.
            assertThat(records(review)).containsExactly("PERSON FEEDBACK", "WORK FEEDBACK");
        }
    }

    /** The producer that writes while the review runs has finished when the review ends. */
    @Test
    void shouldRecordTheFeedbackThatWasStoredBeforeTheEnd() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC, ReviewOrigin.REQUEST)) {
            legacyDraft(review);
            assertThat(records(review)).containsExactly("WORK FEEDBACK");

            end(review);

            assertThat(records(review)).containsExactly("PERSON SILENT NO_FEEDBACK", "WORK FEEDBACK");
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
                            List.of(new RuntimeNonResultDTO(review.practiceSlug(), ReviewStopReason.EXECUTION_FAILED)),
                            null));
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
            assertThat(asked).allSatisfy(call -> {
                assertThat(call.scope()).isEqualTo(new ReviewScope.Personal(review.developerId()));
                assertThat(call.review().reviewId()).isEqualTo(review.reviewId());
                assertThat(call.review().admissionDigest()).isEqualTo(admitted.admissionDigest());
            });
            assertThat(workCalls()).hasSize(2);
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
                            "SELECT copy_id || ' ' || state || ' ' || external_ref FROM comment_placement"
                                    + " WHERE workspace_id = ? AND owner_id = ?",
                            String.class,
                            review.workspaceId(),
                            delivered))
                    .containsExactly(FeedbackIds.copy(delivered, FeedbackCopyKind.SUMMARY, 0) + " POSTED "
                            + posted.getFirst().id());

            assertThat(runner.run(review.developerId())).as("a later pass").isZero();
            drain();
            assertThat(posts(review)).as("a later send").hasSize(1);
            assertThat(feedback(review)).hasSize(1);
            assertThat(workCalls()).hasSize(2);
        }
    }

    /**
     * GitHub publishes the comment and its answer never arrives. The send never submits a second time: it reads the
     * pull request back, finds the comment, and settles on it.
     */
    @Test
    void shouldFindItsOwnCommentWhenGitHubsAnswerToTheSubmissionIsLost() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC, ReviewOrigin.REQUEST)) {
            sealedWithAFinding(review);
            model = this::raise;
            assertThat(intake.admit(review.developerId(), 20)).isOne();
            assertThat(runner.run(review.developerId())).isOne();
            UUID raised = FeedbackIds.onWork(review.workspaceId(), review.reviewId(), review.developerId());
            github.loseNextAnswer("SubmitFeedbackReview", review.repository(), review.pullRequestNumber());

            drain();

            assertThat(posts(review)).as("GitHub published the comment").hasSize(1);
            assertThat(owner.queryForList(
                            "SELECT state FROM feedback WHERE review_id = ? AND destination = 'ON_WORK'",
                            String.class,
                            review.reviewId()))
                    .containsExactly("UNCONFIRMED");
            assertThat(copy(review, raised)).isEqualTo("WRITE_STARTED null");

            String lane = ActionTestSupport.laneOf(jdbc, review.workspaceId(), "feedback:" + raised + ":")
                    .orElseThrow();
            ActionTestSupport.due(jdbc, lane);
            ActionTestSupport.runLane(executor, jdbc, lane);

            assertThat(posts(review)).as("no second submission").hasSize(1);
            assertThat(copy(review, raised))
                    .isEqualTo("POSTED " + posts(review).getFirst().id());
            assertThat(feedback(review)).singleElement().satisfies(row -> {
                assertThat(row.state()).isEqualTo("DELIVERED");
                assertThat(row.stopReason()).isNull();
            });
            assertThat(workCalls()).as("a lost answer costs no model call").hasSize(1);
        }
    }

    /**
     * One comment through its life on GitHub, written by the Mentor alone. The author pushes a new version, and the
     * Mentor corrects its own comment in place; the author then withdraws that feedback and restores it. The pull
     * request keeps the one comment, and each step changes its text.
     */
    @Test
    void shouldKeepOneCommentThroughANewVersionAWithdrawalAndARestore() {
        try (var first = claimedReview(FeedbackMode.AUTOMATIC, ReviewOrigin.REQUEST)) {
            sealedWithAFinding(first);
            model = this::raise;
            assertThat(intake.admit(first.developerId(), 20)).isOne();
            assertThat(runner.run(first.developerId())).isOne();
            drain();
            UUID earlier = FeedbackIds.onWork(first.workspaceId(), first.reviewId(), first.developerId());
            assertThat(posts(first))
                    .singleElement()
                    .satisfies(comment -> assertThat(comment.body()).contains(PostedText.of(SUMMARY)));
            String comment = posts(first).getFirst().id();

            push(first, "c".repeat(40));
            try (var second = again(first)) {
                assertThat(second.itemVersion()).isNotEqualTo(first.itemVersion());
                sealedWithAFinding(second);
                model = prompt -> correct(prompt, earlier, WORK_NOTE);
                assertThat(intake.admit(second.developerId(), 20)).isOne();
                assertThat(runner.run(second.developerId())).isOne();
                assertThat(requests(second)).containsExactly("ANSWERED REVIEWED SUBMITTED");
                drain();

                UUID latest = FeedbackIds.onWork(second.workspaceId(), second.reviewId(), second.developerId());
                assertOnlyComment(second, comment, WORK_NOTE, SUMMARY);
                assertThat(copy(second, latest)).isEqualTo("POSTED " + comment);
                assertThat(feedback(first))
                        .singleElement()
                        .satisfies(row -> assertThat(row.state()).isEqualTo("REPLACED"));

                decide(second, latest, FeedbackDecisionAction.WITHDRAW);
                assertOnlyComment(second, comment, "This feedback was withdrawn.", WORK_NOTE);
                assertThat(copy(second, latest)).isEqualTo("RETRACTED " + comment);

                decide(second, latest, FeedbackDecisionAction.RESTORE);
                assertOnlyComment(second, comment, WORK_NOTE, "This feedback was withdrawn.");
                assertThat(copy(second, latest)).isEqualTo("POSTED " + comment);
                assertThat(workCalls()).as("one work call for each version").hasSize(2);
            }
        }
    }

    /** The author pushes: GitHub shows the new head, and the webhook told this server. */
    private void push(ClaimedReview review, String head) {
        github.head(review.repository(), review.pullRequestNumber(), head);
        assertThat(owner.update(
                        "UPDATE issue SET head_ref_oid = ? WHERE id = ?",
                        head,
                        review.item().sourceId()))
                .isOne();
    }

    /** The author's own decision about feedback on the work in an earlier release, and the send that it queued. */
    private void decide(ClaimedReview review, UUID feedback, FeedbackDecisionAction action) {
        EarlierDecisions.decide(context, review.workspaceId(), feedback, review.developerId(), action);
        drain();
    }

    private void assertOnlyComment(ClaimedReview review, String id, String shown, String gone) {
        assertThat(posts(review)).singleElement().satisfies(comment -> {
            assertThat(comment.id()).isEqualTo(id);
            assertThat(comment.body()).contains(PostedText.of(shown)).doesNotContain(PostedText.of(gone));
        });
    }

    /** The state and the provider reference of the feedback's one copy. */
    private @Nullable String copy(ClaimedReview review, UUID feedback) {
        return owner.queryForObject(
                "SELECT state || ' ' || coalesce(external_ref, 'null') FROM comment_placement"
                        + " WHERE workspace_id = ? AND owner_id = ?",
                String.class,
                review.workspaceId(),
                feedback);
    }

    /**
     * ADR 0160 item 6: after the work place's call, the Mentor decides the author's practice page in a second call,
     * from the author's own results. A withholding answer stores the page's decision as withheld feedback with its
     * result basis, and records the advice outcome. One piece of work makes no pattern, so the page's own reason,
     * {@code UNCORROBORATED}, stands. The work place's session reads none of it: apart from the time it read the public
     * history, its prompt is the same before the page has feedback and after, and the feedback on the work is the same
     * text.
     */
    @Test
    void shouldDecideTheAuthorsPracticePageApartFromTheWorkPlace() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC, ReviewOrigin.REQUEST)) {
            var admitted = sealedWithAFinding(review);
            var ref = new SealedReviewRef(
                    review.workspaceId(), review.reviewId(), review.identity().jobId(), admitted.admissionDigest());
            var before =
                    (WorkPlaceCompositions.Session.Open) workPlaces.prompt(ref).orElseThrow();
            assertThat(intake.admit(review.developerId(), 20)).isOne();

            model = prompt -> raise(prompt, WORK_NOTE);
            pageModel = this::withholdThePage;
            assertThat(runner.run(review.developerId())).isOne();

            assertThat(records(review)).containsExactly("PERSON FEEDBACK", "WORK FEEDBACK");
            assertThat(asked).hasSize(2);
            assertThat(readTimeless(asked.getFirst().prompt())).isEqualTo(readTimeless(before.prompt()));
            var page = (PracticePageCompositions.Prompt) asked.getLast().prompt();
            assertThat(asked.getLast().scope()).isEqualTo(new ReviewScope.Personal(review.developerId()));
            assertThat(List.of(page.system(), page.input(), page.toolParameters()))
                    .noneMatch(part -> part.contains(WORK_NOTE));
            assertThat(owner.queryForList(
                            "SELECT work_outcome || ' ' || advice_outcome || ' ' || contact_outcome FROM mentor_request"
                                    + " WHERE review_id = ?",
                            String.class,
                            review.reviewId()))
                    .containsExactly("SUBMITTED NOTHING_TO_SAY NO_CHECK_IN");
            var stored = feedback(review);
            assertThat(stored)
                    .filteredOn(row -> row.destination().equals("PRACTICE_PAGE"))
                    .singleElement()
                    .satisfies(row -> {
                        assertThat(row.state()).isEqualTo("WITHHELD");
                        assertThat(row.stopReason()).isEqualTo("UNCORROBORATED");
                        assertThat(row.developer()).isEqualTo(review.developerId());
                        assertThat(row.body()).isNull();
                        assertThat(owner.queryForList(
                                        "SELECT result_id FROM text_source WHERE workspace_id = ? AND feedback_id = ?",
                                        UUID.class,
                                        review.workspaceId(),
                                        row.id()))
                                .containsExactlyInAnyOrderElementsOf(notMetResults(review));
                    });
            assertThat(stored)
                    .filteredOn(row -> row.destination().equals("ON_WORK"))
                    .singleElement()
                    .extracting(Feedback::body)
                    .isEqualTo(WORK_NOTE);

            assertThat(workPlaces.prompt(ref).map(MentorReviewJourneyIntegrationTest::readTimeless))
                    .as("the work place's session once the page has feedback")
                    .contains(readTimeless(before));
        }
    }

    /**
     * A card that the page's support does not admit is refused by the check: the page gets nothing, its outcome says
     * why, and the feedback on the work is still submitted.
     */
    @Test
    void shouldRefuseACardThatThePagesSupportDoesNotAdmitAndKeepTheWorkFeedback() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC, ReviewOrigin.REQUEST)) {
            sealedWithAFinding(review);
            assertThat(intake.admit(review.developerId(), 20)).isOne();

            model = this::raise;
            pageModel = prompt -> pageAnswer(prompt, "NEW");
            assertThat(runner.run(review.developerId())).isOne();

            assertThat(owner.queryForList(
                            "SELECT work_outcome || ' ' || advice_outcome FROM mentor_request WHERE review_id = ?",
                            String.class,
                            review.reviewId()))
                    .containsExactly("SUBMITTED CHECK_REFUSED");
            assertThat(feedback(review)).extracting(Feedback::destination).containsExactly("ON_WORK");
        }
    }

    /**
     * An erasure that froze the author's result after the page's prompt read it: the check reads the results again under
     * the copy fence and refuses the answer, so nothing of the frozen result reaches the page and the attempt still
     * commits.
     */
    @Test
    void shouldRefuseThePageAnswerWhenAnErasureFrozeItsResultAfterThePrompt() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC, ReviewOrigin.REQUEST)) {
            sealedWithAFinding(review);
            assertThat(intake.admit(review.developerId(), 20)).isOne();
            UUID erasure = UUID.randomUUID();
            model = this::raise;
            pageModel = prompt -> {
                owner.update(
                        "INSERT INTO person_data_request(id, state, created_at, expires_at, version, selections_json,"
                                + " counts_json, completed_json)"
                                + " SELECT ?, 'ERASING', now(), now() + interval '1 day', 0, jsonb_build_object('result',"
                                + " jsonb_build_object('rows', jsonb_agg(jsonb_build_object('columns',"
                                + " jsonb_build_object('id', r.id, 'workspace_id', r.workspace_id)))))::text, '{}', '{}'"
                                + " FROM result r WHERE r.review_id = ?",
                        erasure,
                        review.reviewId());
                return withholdThePage(prompt);
            };
            try {
                assertThat(runner.run(review.developerId())).isOne();
            } finally {
                owner.update("DELETE FROM person_data_request WHERE id = ?", erasure);
            }

            assertThat(owner.queryForList(
                            "SELECT advice_outcome FROM mentor_request WHERE review_id = ?",
                            String.class,
                            review.reviewId()))
                    .containsExactly("CHECK_REFUSED");
            assertThat(feedback(review)).extracting(Feedback::destination).doesNotContain("PRACTICE_PAGE");
        }
    }

    /**
     * A person whose words the review copied is erased after the page's answer passed its check: the commit finds the
     * receipt no longer vouches, so it stores no page feedback, and the attempt ends with that reason. The feedback for
     * the work was stored before, so the request is answered by it.
     */
    @Test
    void shouldStoreNoPageFeedbackWhenAPersonOnTheReceiptIsErasedBeforeTheCommit() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC, ReviewOrigin.REQUEST)) {
            sealedWithAFinding(review);
            assertThat(intake.admit(review.developerId(), 20)).isOne();
            model = this::raise;
            pageModel = this::withholdThePage;
            afterPageCheck = () -> assertThat(owner.update(
                            "UPDATE person_evidence_copy SET state = 'ERASED', payload = '{}'::jsonb WHERE job_id = ?",
                            review.identity().jobId()))
                    .isPositive();

            assertThat(runner.run(review.developerId())).isOne();

            assertThat(requests(review)).containsExactly("ANSWERED REVIEWED SUBMITTED");
            assertThat(owner.queryForList(
                            "SELECT r.advice_outcome || ' ' || a.end_reason FROM mentor_request r"
                                    + " JOIN mentor_attempt a ON a.request_id = r.id WHERE r.review_id = ?",
                            String.class,
                            review.reviewId()))
                    .containsExactly("NOT_RUN BASIS_CHANGED");
            assertThat(feedback(review)).extracting(Feedback::destination).containsExactly("ON_WORK");
        }
    }

    /**
     * An error while the author's page is decided leaves the stored feedback for the work exactly as it was. The claim
     * after it asks for the page alone.
     */
    @Test
    void shouldKeepTheStoredWorkFeedbackAndAskOnlyForThePageAfterAnErrorOnThePage() {
        try (var review = claimedReview(FeedbackMode.AUTOMATIC, ReviewOrigin.REQUEST)) {
            sealedWithAFinding(review);
            assertThat(intake.admit(review.developerId(), 20)).isOne();
            model = prompt -> raise(prompt, WORK_NOTE);
            pageModel = this::withholdThePage;
            afterPageCheck = () -> {
                throw new IllegalStateException("the page failed");
            };

            assertThatIllegalStateException().isThrownBy(() -> runner.run(review.developerId()));

            var stored = workFeedback(review);
            assertThat(stored).singleElement().asString().contains(WORK_NOTE);
            assertThat(owner.queryForList(
                            "SELECT state || ' ' || work_outcome FROM mentor_request WHERE review_id = ?",
                            String.class,
                            review.reviewId()))
                    .containsExactly("RUNNING SUBMITTED");
            afterPageCheck = () -> {};
            assertThat(owner.update(
                            "UPDATE mentor_attempt SET leased_until = clock_timestamp() - interval '1 second'"
                                    + " WHERE request_id = (SELECT id FROM mentor_request WHERE review_id = ?)",
                            review.reviewId()))
                    .isOne();

            assertThat(runner.run(review.developerId())).isOne();

            assertThat(asked)
                    .extracting(call -> call.prompt() instanceof WorkPlaceCompositions.Prompt)
                    .containsExactly(true, false, false);
            assertThat(workFeedback(review)).isEqualTo(stored);
            assertThat(requests(review)).containsExactly("ANSWERED REVIEWED SUBMITTED");
            assertThat(feedback(review))
                    .extracting(Feedback::destination)
                    .containsExactlyInAnyOrder("ON_WORK", "PRACTICE_PAGE");
        }
    }

    /** The review's whole feedback rows for the work, each as text. */
    private List<@Nullable String> workFeedback(ClaimedReview review) {
        return owner.queryForList(
                "SELECT to_jsonb(f)::text FROM feedback f WHERE f.review_id = ? AND f.destination = 'ON_WORK' ORDER BY f.id",
                String.class,
                review.reviewId());
    }

    /**
     * A card whose parts each fit but whose stored text would not is refused by the check, not by the commit, so the
     * feedback on the work is still submitted.
     */
    @Test
    void shouldRefuseACardThatIsTooLongAsOneTextAndKeepTheWorkFeedback() {
        try (var earlier = claimedReview(FeedbackMode.AUTOMATIC, ReviewOrigin.REQUEST)) {
            // The earlier piece of work makes the pattern that the page's support admits.
            stage(earlier, request(earlier, notMetCandidate(SUMMARY)));
            seal(earlier);
            close(earlier);
            try (var review = anotherPullRequest(earlier)) {
                sealedWithAFinding(review);
                assertThat(intake.admit(review.developerId(), 20)).isOne();

                model = this::raise;
                pageModel = prompt -> pageAnswer(prompt, "NEW", "b".repeat(7000), "n".repeat(1500));
                assertThat(runner.run(review.developerId())).isOne();

                assertThat(owner.queryForList(
                                "SELECT work_outcome || ' ' || advice_outcome FROM mentor_request WHERE review_id = ?",
                                String.class,
                                review.reviewId()))
                        .containsExactly("SUBMITTED CHECK_REFUSED");
                assertThat(feedback(review)).extracting(Feedback::destination).containsExactly("ON_WORK");
            }
        }
    }

    @Test
    void shouldAnswerWhenWorkCopiesAreOffAndThePageCallFails() {
        try (var earlier = claimedReview(FeedbackMode.AUTOMATIC, ReviewOrigin.REQUEST)) {
            stage(earlier, request(earlier, notMetCandidate(SUMMARY)));
            seal(earlier);
            close(earlier);
            try (var review = anotherPullRequest(earlier)) {
                PracticeSettingsFixtures.workCopyOff(review.workspaceId());
                sealedWithAFinding(review);
                var seeds = new MentorReviewFixture(owner, review.developerId(), review.workspaceId());
                seeds.requestedByComment(review.reviewId());
                assertThat(intake.admit(review.developerId(), 20)).isOne();

                pageModel = prompt -> new ReviewModelCalls.Answer.Refused("STATUS_413", true);
                assertThat(runner.run(review.developerId())).isOne();

                assertThat(asked)
                        .singleElement()
                        .extracting(ReviewModelCalls.Call::prompt)
                        .isInstanceOf(PracticePageCompositions.Prompt.class);
                assertThat(records(review)).containsExactly("PERSON SILENT NOT_WRITTEN", "WORK SILENT NO_FEEDBACK");
                Awaitility.await().atMost(Duration.ofSeconds(30)).until(() -> seeds.commentAnswers() == 1);
                assertThat(owner.queryForList("""
                        SELECT payload->>'text' FROM agent_action
                        WHERE workspace_id = ? AND kind = 'REVIEW_COMMAND_REPLY'
                        """, String.class, review.workspaceId()))
                        .containsExactly("Hephaestus reviewed this pull request and has no comment to post here.");
            }
        }
    }

    /**
     * A workspace that keeps the copy on the work off seals no work-place handoff, so the work stays silent. The author's
     * practice page is still decided from the author's own results, and only the page's call is made. An earlier piece
     * of work makes the pattern that the page admits, so the Mentor's withholding is the page's reason.
     */
    @Test
    void shouldDecideTheAuthorsPracticePageWhenTheWorkspaceKeepsTheWorkCopyOff() {
        try (var earlier = claimedReview(FeedbackMode.AUTOMATIC, ReviewOrigin.REQUEST)) {
            // The earlier piece of work: sealed before the mentor took the workspace, so it has no request of its own.
            stage(earlier, request(earlier, notMetCandidate(SUMMARY)));
            seal(earlier);
            close(earlier);
            try (var review = anotherPullRequest(earlier)) {
                PracticeSettingsFixtures.workCopyOff(review.workspaceId());
                sealedWithAFinding(review);
                assertThat(handoffs(review)).isZero();
                assertThat(intake.admit(review.developerId(), 20)).isOne();

                model = this::raise;
                pageModel = this::withholdThePage;
                assertThat(runner.run(review.developerId())).isOne();

                assertThat(asked)
                        .singleElement()
                        .extracting(ReviewModelCalls.Call::prompt)
                        .isInstanceOf(PracticePageCompositions.Prompt.class);
                // The work's outcome names the setting that keeps the work silent. The page's outcome (advice_outcome)
                // says that the page's one decision was a withholding, which its row records with no body.
                assertThat(owner.queryForList(
                                "SELECT 'work=' || work_outcome || ' page=' || advice_outcome FROM mentor_request"
                                        + " WHERE review_id = ?",
                                String.class,
                                review.reviewId()))
                        .containsExactly("work=NOT_ENABLED page=NOTHING_TO_SAY");
                assertThat(feedback(review)).singleElement().satisfies(row -> {
                    assertThat(row.destination()).isEqualTo("PRACTICE_PAGE");
                    assertThat(row.state()).isEqualTo("WITHHELD");
                    assertThat(row.stopReason()).isEqualTo("COMPOSER_WITHHELD");
                    assertThat(row.body()).isNull();
                    assertThat(row.developer()).isEqualTo(review.developerId());
                });
                drain();
                assertThat(posts(review)).isEmpty();
            }
        }
    }

    /**
     * The regression this guards: a workspace that keeps the copy on the work off must still give the author written
     * practice-page feedback. An earlier piece of work by the same author makes the pattern that a card needs; the page
     * call writes a card, the work stays silent, and the author reads the card on the practice page.
     */
    @Test
    void shouldWriteTheAuthorsPracticePageCardWhenTheWorkspaceKeepsTheWorkCopyOff() {
        try (var earlier = claimedReview(FeedbackMode.AUTOMATIC, ReviewOrigin.REQUEST)) {
            // The earlier piece of work: sealed before the mentor took the workspace, so it has no request of its own.
            stage(earlier, request(earlier, notMetCandidate(SUMMARY)));
            seal(earlier);
            close(earlier);
            try (var review = anotherPullRequest(earlier)) {
                PracticeSettingsFixtures.workCopyOff(review.workspaceId());
                sealedWithAFinding(review);
                assertThat(handoffs(review)).isZero();
                assertThat(intake.admit(review.developerId(), 20)).isOne();

                model = this::raise;
                pageModel = prompt -> pageAnswer(prompt, "NEW");
                assertThat(runner.run(review.developerId())).isOne();

                assertThat(asked)
                        .singleElement()
                        .extracting(ReviewModelCalls.Call::prompt)
                        .isInstanceOf(PracticePageCompositions.Prompt.class);
                assertThat(owner.queryForList(
                                "SELECT 'work=' || work_outcome || ' page=' || advice_outcome FROM mentor_request"
                                        + " WHERE review_id = ?",
                                String.class,
                                review.reviewId()))
                        .containsExactly("work=NOT_ENABLED page=SUBMITTED");
                var stored = feedback(review);
                assertThat(stored).singleElement().satisfies(row -> {
                    assertThat(row.destination()).isEqualTo("PRACTICE_PAGE");
                    assertThat(row.state()).isIn("READY", "DELIVERED");
                    assertThat(row.body()).isNotBlank();
                    assertThat(row.developer()).isEqualTo(review.developerId());
                });
                var card = stored.getFirst();
                assertThat(ownPracticePage(review))
                        .filteredOn(read -> read.id().equals(card.id()))
                        .singleElement()
                        .isInstanceOfSatisfying(PracticePageFeedbackDTO.class, read -> {
                            assertThat(read.headline()).isEqualTo("A pattern");
                            assertThat(read.body()).isEqualTo("A pattern across your work.");
                            assertThat(read.nextStep()).isEqualTo("Try one thing next time.");
                        });
                drain();
                assertThat(posts(review)).isEmpty();
            }
        }
    }

    /**
     * The mentor starts three hours after the seal, as after a pause. The comment on the work is given up with its own
     * reason, and the author still reads the feedback on the practice page.
     */
    @Test
    void shouldWriteTheAuthorsPracticePageCardAfterTheCopyDeadlinePassed() {
        try (var earlier = claimedReview(FeedbackMode.AUTOMATIC, ReviewOrigin.REQUEST)) {
            // The earlier piece of work makes the pattern that the page admits.
            stage(earlier, request(earlier, notMetCandidate(SUMMARY)));
            seal(earlier);
            close(earlier);
            try (var review = anotherPullRequest(earlier)) {
                sealedWithAFinding(review);
                assertThat(handoffs(review)).isOne();
                sealedThreeHoursAgo(review);
                assertThat(intake.admit(review.developerId(), 20)).isOne();

                model = this::raise;
                pageModel = prompt -> pageAnswer(prompt, "NEW");
                assertThat(runner.run(review.developerId())).isOne();

                assertThat(asked)
                        .singleElement()
                        .extracting(ReviewModelCalls.Call::prompt)
                        .isInstanceOf(PracticePageCompositions.Prompt.class);
                assertThat(owner.queryForList(
                                "SELECT 'work=' || work_outcome || ' page=' || advice_outcome FROM mentor_request"
                                        + " WHERE review_id = ?",
                                String.class,
                                review.reviewId()))
                        .containsExactly("work=HANDOFF_EXPIRED page=SUBMITTED");
                assertThat(records(review)).containsExactly("PERSON FEEDBACK", "WORK SILENT NO_FEEDBACK");
                var card = feedback(review).getFirst();
                assertThat(feedback(review)).extracting(Feedback::destination).containsExactly("PRACTICE_PAGE");
                assertThat(ownPracticePage(review)).anyMatch(read -> read.id().equals(card.id()));
                drain();
                assertThat(posts(review)).isEmpty();
            }
        }
    }

    /**
     * Moves the seal, its event and its work-place handoff three hours back. No role of the server may change a sealed
     * review, so the administrator writes without triggers.
     */
    private void sealedThreeHoursAgo(ClaimedReview review) {
        var administrator = PostgreSQLTestContainer.administrator();
        var session = new JdbcTemplate(new DriverManagerDataSource(
                administrator.jdbcUrl(), administrator.username(), administrator.password()));
        String schema = jdbc.queryForObject("SELECT current_schema()", String.class);
        new TransactionTemplate(new DataSourceTransactionManager(Objects.requireNonNull(session.getDataSource())))
                .executeWithoutResult(status -> {
                    session.execute("SET LOCAL session_replication_role = replica");
                    session.execute("SET LOCAL search_path TO " + schema);
                    for (String back : List.of(
                            "UPDATE review SET sealed_at = sealed_at - interval '3 hours' WHERE id = ?",
                            "UPDATE mentor_event SET occurred_at = occurred_at - interval '3 hours'"
                                    + " WHERE review_id = ?",
                            "UPDATE work_place_handoff SET expires_at = expires_at - interval '3 hours'"
                                    + " WHERE review_id = ?"))
                        assertThat(session.update(back, review.reviewId())).isPositive();
                });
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

            if (change.equals("paused")) FeedbackSettingsFixtures.pause(review.workspaceId());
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
     * sources before the work state, so today it records WORK_CHANGED. The reason this case owes is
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
                assertThat(row.stopReason()).isIn("ITEM_CLOSED", "WORK_CHANGED");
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

    @ParameterizedTest
    @CsvSource({"false,true,true", "true,true,false", "false,false,false", "false,,false"})
    void shouldKeepThePrivateCardWhenItsReadClearsThePerson(
            boolean firstStillInWindow, @Nullable Boolean complete, boolean kept) {
        var person = commenter();
        alsoCopied = List.of(person.identity());
        try (var first = claimedReview(FeedbackMode.AUTOMATIC, ReviewOrigin.REQUEST)) {
            alsoCopied = List.of();
            var firstResult = finding(first).admitted().getFirst().resultId();
            close(first);
            try (var second = anotherPullRequest(first)) {
                var secondComment = legacyDraft(second);
                close(second);
                assertThat(receiptNames(second, person)).isTrue();
                if (!firstStillInWindow) endResult(first, firstResult);
                try (var third = anotherPullRequest(second)) {
                    var admitted = finding(third);
                    var comment = publicPiece(third, admitted);
                    var read = pageRead(admitted, comment);
                    assertThat(read.results().contains(firstResult)).isEqualTo(firstStillInWindow);
                    if (!Boolean.TRUE.equals(complete)) {
                        receipts.indexLateRead(
                                third.identity(),
                                () -> "read",
                                value -> new AttemptCopyReceipts.LateCopies(List.of(
                                        new HistoryCopy(true, List.of(person.identity()), List.of(), List.of()))));
                    }
                    var card = card(
                            third,
                            admitted,
                            complete == null ? null : new PrivateSources(read.results(), read.feedback(), complete));
                    close(third);
                    if (complete != null) {
                        assertThat(owner.queryForList(
                                        "SELECT source_id FROM text_source WHERE composed_id = ? AND source_kind = 'FEEDBACK'",
                                        String.class,
                                        card))
                                .contains(comment.toString());
                    }
                    erase(person, Erasure.BY_AN_ADMINISTRATOR);
                    assertThat(feedback(second)).extracting(Feedback::id).containsExactly(secondComment);
                    assertThat(feedback(third))
                            .extracting(Feedback::id)
                            .containsExactlyInAnyOrderElementsOf(kept ? List.of(comment, card) : List.of(comment));
                }
            }
        }
    }

    @Test
    void shouldKeepThePeopleOfACitedResultJobWhenThePrivateReadIsIncomplete() {
        var person = commenter();
        try (var first = claimedReview(FeedbackMode.AUTOMATIC, ReviewOrigin.REQUEST)) {
            var earlier = finding(first).admitted().getFirst().resultId();
            // The read comes after the seal, so only the job receipt names the person.
            receipts.indexLateRead(
                    first.identity(),
                    () -> "read",
                    value -> new AttemptCopyReceipts.LateCopies(
                            List.of(new HistoryCopy(true, List.of(person.identity()), List.of(), List.of()))));
            close(first);
            try (var second = anotherPullRequest(first)) {
                var admitted = finding(second);
                var current = admitted.admitted().getFirst();
                var cited = List.of(current.resultId(), earlier);
                var support = List.of(
                        new FeedbackCompositionTrace.Support(
                                current.resultId(),
                                current.problems().getFirst().id()),
                        new FeedbackCompositionTrace.Support(earlier, null));
                var piece = new ComposedFeedback(
                        FeedbackDestination.PRACTICE_PAGE,
                        cited,
                        null,
                        List.of(),
                        null,
                        new FeedbackCompositionTrace(
                                List.of(new FeedbackCompositionTrace.CopySupport(FeedbackCopyKind.SUMMARY, 0, support)),
                                List.of(),
                                null,
                                current.resultId()),
                        new ComposedFeedback.Page("Keep the cause", SUMMARY, "Pass the cause to the next handler."));
                var read = new PrivateSources(Set.of(current.resultId()), Set.of(), false);
                var card = compositionAdmissions
                        .publishPackage(
                                second.identity(), new FeedbackPackage(cited, List.of(piece), false, null, null, read))
                        .pieces()
                        .getFirst()
                        .feedbackId();
                close(second);
                assertThat(receiptNames(first, person)).isTrue();
                assertThat(receiptNames(second, person)).isFalse();
                assertThat(feedback(second)).extracting(Feedback::id).containsExactly(card);
                assertThat(owner.queryForList(
                                "SELECT subject FROM feedback_copied_identity WHERE feedback_id = ?",
                                String.class,
                                card))
                        .contains(person.identity().subject());

                erase(person, Erasure.BY_AN_ADMINISTRATOR);

                assertThat(resultsLeft(first)).isOne();
                assertThat(feedback(second)).isEmpty();
            }
        }
    }

    @Test
    void shouldEraseBothPracticesOfTheSameCallWhenOneReadThePerson() {
        var person = commenter();
        alsoCopied = List.of(person.identity());
        try (var first = claimedReview(FeedbackMode.AUTOMATIC, ReviewOrigin.REQUEST)) {
            alsoCopied = List.of();
            var result = finding(first).admitted().getFirst().resultId();
            close(first);
            try (var second = anotherPullRequest(first)) {
                var sibling = versions.create(new PracticeVersionService.NewPractice(
                        second.workspaceId(),
                        "another-practice",
                        second.pending().scenario().item().getKind(),
                        DefinitionTestFixtures.definition(),
                        null,
                        1,
                        second.developerId()));
                jdbc.update(
                        "UPDATE practice SET feedback_mode = 'AUTOMATIC' WHERE workspace_id = ? AND id = ?",
                        second.workspaceId(),
                        sibling.getId());
                twoFindings(second, sibling);
                close(second);
                try (var third = anotherPullRequest(second)) {
                    var admitted = twoFindings(third, sibling);
                    var read = pageRead(admitted, null);
                    assertThat(read.results())
                            .containsAll(admitted.admitted().stream()
                                    .map(row -> row.resultId())
                                    .toList());
                    assertThat(read.results()).contains(result);
                    compositionAdmissions.publishPackage(
                            third.identity(), pagePackage(admitted).withSources(read));
                    close(third);
                    assertThat(feedback(third))
                            .hasSize(2)
                            .allSatisfy(row -> assertThat(row.body()).isNotBlank());
                    assertThat(owner.queryForList(
                                    "SELECT b.feedback_id FROM text_source b JOIN feedback f ON f.id=b.feedback_id WHERE f.review_id=? AND b.result_id=?",
                                    UUID.class,
                                    third.reviewId(),
                                    result))
                            .hasSize(1);
                    erase(person, Erasure.BY_AN_ADMINISTRATOR);
                    assertThat(feedback(third)).isEmpty();
                }
            }
        }
    }

    private AdmissionResponseDTO twoFindings(ClaimedReview review, Practice sibling) {
        admissions.assigned(review.pending(), sibling);
        assertThat(jdbc.update(
                        "UPDATE review_practice SET capture_decision=CAST(? AS jsonb) WHERE workspace_id=? AND review_id=? AND practice_id=?",
                        data.capturedSources(review.pending().scenario()).toString(),
                        review.workspaceId(),
                        review.reviewId(),
                        sibling.getId()))
                .isOne();
        var primary = request(review, notMetCandidate(SUMMARY));
        stage(review, primary);
        var main = primary.results().getFirst();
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
                                notMetCandidate("Cover the failure branch in the test."),
                                List.of())),
                        List.of(),
                        null));
        var admitted = seal(review);
        assertThat(admitted.admitted()).hasSize(2);
        return admitted;
    }

    @Test
    void shouldCarryThePeopleOfAPreviousCardAcrossTwoMoreCalls() {
        var person = commenter();
        alsoCopied = List.of(person.identity());
        try (var first = claimedReview(FeedbackMode.AUTOMATIC, ReviewOrigin.REQUEST)) {
            alsoCopied = List.of();
            var result = finding(first).admitted().getFirst().resultId();
            close(first);
            try (var second = anotherPullRequest(first)) {
                var admitted = finding(second);
                var one = card(second, admitted, pageRead(admitted, null));
                close(second);
                endResult(first, result);
                earlierCard(one, 45);
                try (var third = anotherPullRequest(second)) {
                    var next = finding(third);
                    var two = card(
                            third, next, new PrivateSources(pageRead(next, null).results(), Set.of(one), true));
                    close(third);
                    earlierCard(two, 20);
                    try (var fourth = anotherPullRequest(third)) {
                        var last = finding(fourth);
                        var three = card(
                                fourth,
                                last,
                                new PrivateSources(pageRead(last, null).results(), Set.of(two), true));
                        close(fourth);
                        assertThat(owner.queryForList(
                                        "SELECT feedback_id FROM feedback_copied_identity WHERE subject = ? AND feedback_id IN (?,?,?)",
                                        UUID.class,
                                        person.identity().subject(),
                                        one,
                                        two,
                                        three))
                                .contains(one, two, three);
                        assertThat(owner.queryForList(
                                        "SELECT feedback_id FROM text_source WHERE result_id = ?", UUID.class, result))
                                .containsExactly(one);
                        erase(person, Erasure.BY_AN_ADMINISTRATOR);
                        assertThat(List.of(second, third, fourth).stream().map(this::feedbackLeft))
                                .containsOnly(0);
                    }
                }
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"mark", "erase", "empty"})
    void shouldCheckAnEarlierResultAtPublication(String change) {
        var person = commenter();
        alsoCopied = List.of(person.identity());
        try (var first = claimedReview(FeedbackMode.AUTOMATIC, ReviewOrigin.REQUEST)) {
            alsoCopied = List.of();
            var result = finding(first).admitted().getFirst().resultId();
            close(first);
            if (change.equals("empty")) {
                transactions.executeWithoutResult(status -> {
                    jdbc.execute("SET LOCAL session_replication_role=replica");
                    assertThat(jdbc.update("UPDATE result SET evidence_version=0 WHERE id=?", result))
                            .isOne();
                });
            }
            // The page still has two other items to corroborate the pattern after it loses the first one.
            try (var support = anotherPullRequest(first)) {
                finding(support);
                close(support);
                try (var second = anotherPullRequest(support)) {
                    var next = finding(second);
                    var window = pageRead(next, null);
                    // Page support selects only captured results. Supply a separate historical read of a migrated row.
                    var read = change.equals("empty")
                            ? window.union(new PrivateSources(
                                    Set.copyOf(jdbc.queryForList(
                                            "SELECT id FROM result WHERE workspace_id=? AND id=? AND evidence_version=0 AND summary IS NOT NULL",
                                            UUID.class,
                                            first.workspaceId(),
                                            result)),
                                    Set.of(),
                                    true))
                            : window;
                    assertThat(read.results()).contains(result);
                    if (change.equals("erase")) erase(person, Erasure.BY_AN_ADMINISTRATOR);
                    else if (change.equals("empty")) {
                        assertThat(jdbc.update("""
                            UPDATE result SET summary='Erased text',explanation=NULL,example=NULL,coverage=NULL,
                                evidence=CASE WHEN source_kinds IS NULL THEN CAST('{"citations":[{}]}' AS jsonb) END
                            WHERE id=?
                            """, result)).isOne();
                    } else
                        jdbc.update(
                                "INSERT INTO result_mark(id,workspace_id,result_id,kind,reason,created_at) VALUES(gen_random_uuid(),?,?,'INCORRECT','This observation is wrong.',now())",
                                first.workspaceId(),
                                result);
                    var refusal = assertThatThrownBy(() -> compositionAdmissions.publishPackage(
                            second.identity(), pagePackage(next).withSources(read)));
                    if (change.equals("erase")) {
                        // Erasure cancels the job whose receipt names the person before the result hold.
                        refusal.isInstanceOf(ResultAdmissionService.StaleAttemptException.class);
                        assertThat(resultsLeft(first)).isZero();
                    } else
                        refusal.isInstanceOf(ResponseStatusException.class)
                                .hasMessageContaining("A source of this composition");
                    assertThat(feedback(second)).isEmpty();
                }
            }
        }
    }

    private void endResult(ClaimedReview review, UUID result) {
        owner.update(
                "UPDATE result SET ended_at=recorded_at,end_reason='REPLACED' WHERE workspace_id=? AND id=?",
                review.workspaceId(),
                result);
    }

    private void earlierCard(UUID card, int days) {
        owner.update("UPDATE feedback SET created_at=now()-? * interval '1 day' WHERE id=?", days, card);
    }

    private AdmissionResponseDTO finding(ClaimedReview review) {
        stage(review, request(review, notMetCandidate(SUMMARY)));
        return seal(review);
    }

    private PrivateSources pageRead(AdmissionResponseDTO admitted, @Nullable UUID comment) {
        var support = (PracticePageSupportDTO.Complete) Objects.requireNonNull(admitted.practicePageSupport());
        var results = support.practices().stream()
                .flatMap(practice -> practice.occurrences().stream())
                .map(PracticePageSupportDTO.SupportOccurrenceDTO::resultId)
                .collect(Collectors.toSet());
        assertThat(results).contains(admitted.admitted().getFirst().resultId());
        return new PrivateSources(results, comment == null ? Set.of() : Set.of(comment), true);
    }

    private UUID card(ClaimedReview review, AdmissionResponseDTO admitted, @Nullable PrivateSources read) {
        var id = compositionAdmissions
                .publishPackage(review.identity(), pagePackage(admitted).withSources(read))
                .pieces()
                .getFirst()
                .feedbackId();
        assertThat(feedback(review))
                .filteredOn(row -> row.id().equals(id))
                .singleElement()
                .satisfies(row -> assertThat(row.body()).isNotBlank());
        return id;
    }

    private static FeedbackPackage pagePackage(AdmissionResponseDTO admitted) {
        return new FeedbackPackage(
                admitted.admitted().stream().map(result -> result.resultId()).toList(),
                admitted.admitted().stream()
                        .map(result -> new ComposedFeedback(
                                FeedbackDestination.PRACTICE_PAGE,
                                List.of(result.resultId()),
                                null,
                                List.of(),
                                null,
                                new FeedbackCompositionTrace(
                                        List.of(new FeedbackCompositionTrace.CopySupport(
                                                FeedbackCopyKind.SUMMARY,
                                                0,
                                                List.of(new FeedbackCompositionTrace.Support(
                                                        result.resultId(),
                                                        result.problems()
                                                                .getFirst()
                                                                .id())))),
                                        List.of(),
                                        null,
                                        result.resultId()),
                                result.practiceSlug().equals("another-practice")
                                        ? new ComposedFeedback.Page(
                                                "Cover failures",
                                                "Cover the failure branch in the test.",
                                                "Check what the caller receives.")
                                        : new ComposedFeedback.Page(
                                                "Keep the cause", SUMMARY, "Pass the cause to the next handler.")))
                        .toList(),
                false,
                null,
                null,
                null);
    }

    /** A LEGACY piece of feedback: sealed while the gate is closed, then composed by its own run. */
    private UUID legacyDraft(ClaimedReview review) {
        return publicPiece(review, finding(review));
    }

    private UUID publicPiece(ClaimedReview review, AdmissionResponseDTO admitted) {
        assertThat(producer(review)).containsExactly("LEGACY", "GATE_CLOSED", "LEGACY");
        var context =
                compositionAdmissions.publicFeedbackHistory(review.identity()).publicationContext();
        return compositionAdmissions
                .publishPackage(review.identity(), legacyComposition(admitted, context))
                .pieces()
                .getFirst()
                .feedbackId();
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
                            List.of(),
                            null));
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

            var prompt = workCalls().getFirst();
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
        MENTOR_WORK_CALL,
        MENTOR_PRACTICE_PAGE_CALL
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
        "MENTOR_PRACTICE_PAGE_CALL, BY_AN_ADMINISTRATOR",
        "NONE, BY_THE_PERSON",
        "LEGACY_COMPOSITION, BY_THE_PERSON",
        "MENTOR_WORK_CALL, BY_THE_PERSON",
        "MENTOR_PRACTICE_PAGE_CALL, BY_THE_PERSON"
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
                    if (reader == Reader.MENTOR_PRACTICE_PAGE_CALL)
                        assertThat(asked)
                                .extracting(ReviewModelCalls.Call::prompt)
                                .hasSize(3)
                                .hasOnlyElementsOfType(PracticePageCompositions.Prompt.class);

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
     * The next review of the same work copies nothing of the earlier result, so its result and its feedback do not name
     * the person. The feedback of both later reviews stays: its own record names the people that its call read, as when
     * the receipts are kept.
     */
    @Test
    void shouldKeepTheFeedbackOfARepeatedReviewThatCopiedNothingOfThePerson() {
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
                            .containsExactly(0, 1, 1);
                    assertThat(reviews.stream().map(this::resultsLeft).toList())
                            .as("results left of the three reviews")
                            .containsExactly(0, 1, 1);
                }
            }
        }
    }

    /** The erasure keeps the result and removes its job's receipt. The next review still stores its own. */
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

    /** The earlier review's job and receipt expired. The next review still stores its own. */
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
        if (reader == Reader.MENTOR_PRACTICE_PAGE_CALL) {
            // Without the copy on the work, the mentor decides only the practice page. Each claimed review turns it on.
            PracticeSettingsFixtures.workCopyOff(review.workspaceId());
            pageModel = this::withholdThePage;
        }
        stage(review, request(review, notMetCandidate(SUMMARY)));
        if (reader == Reader.LEGACY_COMPOSITION) seal(review);
        else sealForTheMentor(review);
        close(review);
        if (reader == Reader.NONE || reader == Reader.LEGACY_COMPOSITION) return;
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
        PracticeSettingsFixtures.automaticWithWorkCopy(workspace.getId());
        ReviewSettingsFixtures.row(PostgreSQLTestContainer.ownerJdbc(), workspace.getId());
        FeedbackSettingsFixtures.pauses(workspace.getId(), 0);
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
        var connection = new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubPatConfig(null));
        connection.setCredentials(new BearerToken("journey-token-" + installation, null), credentials);
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connections.saveAndFlush(connection);
        var now = Instant.now();
        var repository = new Repository();
        repository.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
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
        pull.setProviderId(Objects.requireNonNull(provider.getId()));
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
                origin, scenario, provider, authorNativeId, repository.getNameWithOwner(), number, pullItem, item);
    }

    /** Another running review of the same work. */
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
                earlier.item());
    }

    /** A running review of the work, whose capture copies the work. */
    private ClaimedReview running(
            ReviewOrigin origin,
            ReviewIntegrationData.Scenario scenario,
            IdentityProvider provider,
            long authorNativeId,
            String repository,
            int number,
            Item pullItem,
            ItemRef item) {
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
        // The composer knows the reviewed work by this file's URL: earlier feedback on the same URL can be edited.
        byte[] metadata = mapper.writeValueAsBytes(mapper.createObjectNode()
                .put("pr_url", "https://github.com/" + repository + "/pull/" + number)
                .put("pr_number", number)
                .put("repository_full_name", repository));
        files.beginPersonCapture(job);
        recorder.recordIdentity(
                new PersonCopyIdentity("GITHUB", provider.getServerUrl(), Long.toString(authorNativeId), null));
        alsoCopied.forEach(recorder::recordIdentity);
        var captured = capture(record, metadata);
        var capturedFiles = new TreeMap<String, byte[]>();
        capturedFiles.put(RECORD, record);
        capturedFiles.put(METADATA, metadata);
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

    /** What the worker's capture recorded: the pull request record, citable as one text, and its metadata. */
    private ObjectNode capture(byte[] record, byte[] metadata) {
        String sha256 = ProvenanceDigest.sha256Hex(record);
        var capture = EvidenceSnapshotFixtures.snapshot(mapper);
        var source = EvidenceSnapshotFixtures.availableSource(capture, "scm.pull-request.core", null);
        EvidenceSnapshotFixtures.file(capture, source, RECORD, sha256).put("bytes", record.length);
        EvidenceSnapshotFixtures.file(capture, source, METADATA, ProvenanceDigest.sha256Hex(metadata))
                .put("mediaType", "application/json")
                .put("bytes", metadata.length);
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
                List.of(),
                null);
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
        return compositionAdmissions.admit(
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

    /** The review ends as the completion pass ends it, so everything that its end writes is written. */
    private void end(ClaimedReview review) {
        RuntimeJobTestData.updateJobs(
                jdbc,
                "UPDATE review_job SET status = 'COMPLETED', processing_status = 'DONE', completed_at = now()"
                        + " WHERE workspace_id = ? AND id = ?",
                review.workspaceId(),
                review.identity().jobId());
        var now = Instant.now();
        transactions.executeWithoutResult(status -> terminations.complete(
                review.workspaceId(), review.reviewId(), new ReviewCompletion(ReviewStatus.COMPLETE, null, now, now)));
    }

    /** What the review left as records of the mentor's feedback: the audience, the state and the reason. */
    private List<@Nullable String> records(ClaimedReview review) {
        return owner.queryForList(
                "SELECT concat_ws(' ', audience, state, reason) FROM review_feedback WHERE review_id = ? ORDER BY audience",
                String.class,
                review.reviewId());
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
        return raise(prompt, SUMMARY);
    }

    /** The model raises every NOT_MET result in one summary with this body. */
    private ReviewModelCalls.Answer raise(WorkPlaceCompositions.Prompt prompt, String body) {
        var answer = decided(prompt, "RAISE");
        var resultIds = resultIds(prompt);
        var summary = answer.putObject("summary");
        var basedOn = summary.putArray("basedOn");
        resultIds.forEach(basedOn::add);
        summary.put("body", body);
        return new ReviewModelCalls.Answer.Called(answer.toString(), MODEL);
    }

    /** The model raises every NOT_MET result by correcting the comment of {@code target}, which the prompt offers. */
    private ReviewModelCalls.Answer correct(WorkPlaceCompositions.Prompt prompt, UUID target, String body) {
        var offered = new ArrayList<String>();
        mapper.readTree(prompt.toolParameters())
                .path("properties")
                .path("editOf")
                .path("enum")
                .forEach(id -> offered.add(id.asString()));
        assertThat(offered).containsExactly(target.toString());
        var raised = (ReviewModelCalls.Answer.Called) raise(prompt, body);
        var answer = (ObjectNode) mapper.readTree(raised.arguments());
        answer.put("editOf", target.toString());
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
                context,
                null,
                null);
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

    /** The prompt without the times it read the public history, which differ from one read to the next. */
    private static String readTimeless(Object prompt) {
        return READ_TIME.matcher(prompt.toString()).replaceAll("$1<read time>");
    }

    /** The model withholds each practice of the page, based on all of that practice's results. */
    private ReviewModelCalls.Answer withholdThePage(PracticePageCompositions.Prompt prompt) {
        return pageAnswer(prompt, "WITHHOLD");
    }

    /** One decision per practice of the page, with the given action, based on that practice's results. */
    private ReviewModelCalls.Answer pageAnswer(PracticePageCompositions.Prompt prompt, String action) {
        return pageAnswer(prompt, action, "A pattern across your work.", "Try one thing next time.");
    }

    private ReviewModelCalls.Answer pageAnswer(
            PracticePageCompositions.Prompt prompt, String action, String body, String nextStep) {
        var answer = mapper.createObjectNode();
        var cards = answer.putArray("cards");
        var input = mapper.readTree(prompt.input());
        mapper.readTree(prompt.toolParameters())
                .path("properties")
                .path("cards")
                .path("items")
                .path("properties")
                .path("practiceSlug")
                .path("enum")
                .forEach(slug -> {
                    var card = cards.addObject()
                            .put("practiceSlug", slug.asString())
                            .put("action", action)
                            .put("title", "A pattern")
                            .put("body", body)
                            .put("nextStep", nextStep);
                    var basedOn = card.putArray("basedOn");
                    input.path("results").forEach(result -> {
                        if (result.path("practiceSlug").asString("").equals(slug.asString()))
                            basedOn.add(result.path("resultId").asString(""));
                    });
                });
        return new ReviewModelCalls.Answer.Called(answer.toString(), MODEL);
    }

    /** The review's results that did not meet their practice. */
    private List<@Nullable UUID> notMetResults(ClaimedReview review) {
        return owner.queryForList(
                "SELECT id FROM result WHERE workspace_id = ? AND review_id = ? AND outcome = 'NOT_MET'",
                UUID.class,
                review.workspaceId(),
                review.reviewId());
    }

    /** The work place's prompts that the runner asked, in order. */
    private List<WorkPlaceCompositions.Prompt> workCalls() {
        return asked.stream()
                .map(ReviewModelCalls.Call::prompt)
                .filter(WorkPlaceCompositions.Prompt.class::isInstance)
                .map(WorkPlaceCompositions.Prompt.class::cast)
                .toList();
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

    /** The author's practice page as the author reads it: the endpoint's read, as the signed-in author. */
    private List<PracticePageCardDTO> ownPracticePage(ClaimedReview review) {
        var jwt = Jwt.withTokenValue("journey")
                .header("alg", "none")
                .subject(Long.toString(review.developerId()))
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
        try {
            return practicePage.getOwnPracticePageFeedback(review.workspaceId());
        } finally {
            SecurityContextHolder.clearContext();
        }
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
