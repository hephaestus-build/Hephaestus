package de.tum.cit.aet.hephaestus.mentor.runtime;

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
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyRecorder;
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
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.mentor.basis.PrivateSources;
import de.tum.cit.aet.hephaestus.mentor.feedback.text.ComposedFeedback;
import de.tum.cit.aet.hephaestus.mentor.handler.CompositionAdmissions;
import de.tum.cit.aet.hephaestus.mentor.handler.composition.FeedbackPackage;
import de.tum.cit.aet.hephaestus.mentor.proxy.dto.AdmissionResponseDTO;
import de.tum.cit.aet.hephaestus.mentor.proxy.dto.PracticePageSupportDTO;
import de.tum.cit.aet.hephaestus.mentor.settings.FeedbackSettingsFixtures;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCompositionTrace;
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
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.PreparedJobInputs;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.job.RuntimeJobTestData;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.AdmissionRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.SealResultsRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewSettingsFixtures;
import de.tum.cit.aet.hephaestus.reviews.review.admission.SubmittedResultDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedGitHub;
import de.tum.cit.aet.hephaestus.testconfig.SilentModeRows;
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
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Erasure follows the people whose words each review copied before it sealed its results. */
class ReviewResultErasureIntegrationTest extends BaseIntegrationTest {
    private static final String RECORD = "context/pull-request.md";
    private static final String METADATA = "context/metadata.json";
    private static final String QUOTE = "The export handler now catches the failure and returns without its cause.";
    private static final String SUMMARY = "Keep the failure cause when the export handler gives up.";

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
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private JsonMapper mapper;

    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();
    private boolean silencedBefore;

    @BeforeEach
    void setUp() {
        silencedBefore = SilentModeRows.isOn(jdbc);
        silence(false);
    }

    @AfterEach
    void restore() {
        try {
            // Cases that end at erasure can still have deliveries in the shared queue.
            ActionTestSupport.drain(executor, jdbc);
        } finally {
            silence(silencedBefore);
        }
    }

    private enum Reader {
        NONE,
        COMPOSITION
    }

    /** Who starts the erasure: an administrator for the person, or the person, who deletes their own account. */
    private enum Erasure {
        BY_AN_ADMINISTRATOR,
        BY_THE_PERSON
    }

    /**
     * Three reviews of one author, each of another pull request. A second person's words are in the first pull request
     * only. When that person is erased, the first review's result goes, and the author keeps the results of the two
     * others: neither copied the person's words.
     */
    @ParameterizedTest
    @CsvSource({
        "NONE, BY_AN_ADMINISTRATOR",
        "COMPOSITION, BY_AN_ADMINISTRATOR",
        "NONE, BY_THE_PERSON",
        "COMPOSITION, BY_THE_PERSON"
    })
    void shouldKeepTheLaterResultsWhenAPersonWhomOnlyTheFirstReviewCopiedIsErased(Reader reader, Erasure erasure) {
        var commenter = commenter();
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
                    assertThat(reviews.stream().map(this::resultsLeft)).containsExactly(0, 1, 1);
                }
            }
        }
    }

    @Test
    void shouldReviewTheSameWorkAgainAfterAnErasureKeptItsEarlierResult() {
        var commenter = commenter();
        alsoCopied = List.of(commenter.identity());
        try (var first = claimedReview(FeedbackMode.AUTOMATIC, ReviewOrigin.REQUEST)) {
            alsoCopied = List.of();
            reviewedBy(Reader.COMPOSITION, first);
            try (var second = anotherPullRequest(first)) {
                reviewedBy(Reader.COMPOSITION, second);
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
                var secondComment = publicPiece(second, finding(second));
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
                                List.of(),
                                null)),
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

    /** A piece of feedback for the reviewed work, as the composition run publishes it. */
    private UUID publicPiece(ClaimedReview review, AdmissionResponseDTO admitted) {
        var context =
                compositionAdmissions.publicFeedbackHistory(review.identity()).publicationContext();
        return compositionAdmissions
                .publishPackage(review.identity(), legacyComposition(admitted, context))
                .pieces()
                .getFirst()
                .feedbackId();
    }

    /** One summary on the work, composed from the sealed result. */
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

    /** One feedback row of the review. */
    private record Feedback(
            UUID id,
            String destination,
            String state,
            @Nullable String stopReason,
            long developer,
            @Nullable Long item,
            @Nullable String body) {}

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
        if (reader == Reader.COMPOSITION) seal(review);
        else {
            var _ = admission.seal(review.identity(), sealRequest(review));
        }
        close(review);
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
                        List.of(),
                        null)),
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

    private void stage(ClaimedReview review, AdmissionRequestDTO request) {
        admission.stage(review.identity(), request);
    }

    private AdmissionResponseDTO seal(ClaimedReview review) {
        return compositionAdmissions.admit(review.identity(), sealRequest(review), () -> {});
    }

    private SealResultsRequestDTO sealRequest(ClaimedReview review) {
        return new SealResultsRequestDTO(
                3,
                review.reviewId(),
                review.identity().jobId(),
                review.identity().attempt());
    }

    private void close(ClaimedReview review) {
        close(review, ReviewStatus.COMPLETE, null);
    }

    private void close(ClaimedReview review, ReviewStatus status, @Nullable ReviewStopReason stop) {
        var _ = RuntimeJobTestData.updateJobs(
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

    private void silence(boolean engaged) {
        SilentModeRows.set(jdbc, engaged);
    }
}
