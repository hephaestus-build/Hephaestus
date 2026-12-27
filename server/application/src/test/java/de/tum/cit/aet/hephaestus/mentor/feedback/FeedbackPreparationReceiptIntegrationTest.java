package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustodyQuery;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyInput;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.OnWorkCopyDeadline;
import de.tum.cit.aet.hephaestus.mentor.composer.FeedbackPackageFixtures;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnRunRows;
import de.tum.cit.aet.hephaestus.mentor.feedback.decision.FeedbackContentDigest;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.PracticePageFeedbackRouter;
import de.tum.cit.aet.hephaestus.mentor.feedback.page.PracticePageFeedbackService;
import de.tum.cit.aet.hephaestus.mentor.feedback.page.dto.PracticePageFeedbackDTO;
import de.tum.cit.aet.hephaestus.mentor.feedback.response.FeedbackResponse;
import de.tum.cit.aet.hephaestus.mentor.feedback.text.ComposedFeedback;
import de.tum.cit.aet.hephaestus.mentor.handler.FeedbackDraftBuilder;
import de.tum.cit.aet.hephaestus.mentor.handler.composition.FeedbackPackage;
import de.tum.cit.aet.hephaestus.mentor.provenance.ProvenanceRecord;
import de.tum.cit.aet.hephaestus.mentor.provenance.ProvenanceVerifier;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackBasisInput;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheck;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheckFacts;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheckStage;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackClosedBy;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCompositionTrace;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStore.PageAnswerWindow;
import de.tum.cit.aet.hephaestus.mentor.spi.OnWorkFeedback;
import de.tum.cit.aet.hephaestus.mentor.spi.PreparedFeedback;
import de.tum.cit.aet.hephaestus.mentor.spi.PreparedPackage;
import de.tum.cit.aet.hephaestus.mentor.spi.PrivateFeedbackProgress;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.time.TimeRangeFilterParams;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.composer.CompositionStop;
import de.tum.cit.aet.hephaestus.reviews.feedback.dto.FeedbackResponseDTO;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobInput;
import de.tum.cit.aet.hephaestus.reviews.model.Problem;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.profile.OverviewWindow;
import de.tum.cit.aet.hephaestus.reviews.profile.ProfileChangeQuery;
import de.tum.cit.aet.hephaestus.reviews.result.ProblemQueryFilter;
import de.tum.cit.aet.hephaestus.reviews.result.ResultClaimWriter;
import de.tum.cit.aet.hephaestus.reviews.result.ResultFeedback;
import de.tum.cit.aet.hephaestus.reviews.result.ResultMarkService;
import de.tum.cit.aet.hephaestus.reviews.result.ResultQueryFilter;
import de.tum.cit.aet.hephaestus.reviews.result.ResultVisibilityPolicy;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewDetailQueryService;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewFilterParams;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewOverviewController;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewSummaryQueryService;
import de.tum.cit.aet.hephaestus.reviews.review.TeamReviewRows;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.ReviewLineageFilterParams;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.ReviewLineageService;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.ReviewResultQueryService;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.AnsweredProblems;
import de.tum.cit.aet.hephaestus.reviews.spi.CapturedTextProbe;
import de.tum.cit.aet.hephaestus.reviews.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.spi.DeveloperPracticeStandings;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.LineageKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ProfileChangeType;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEndReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultSort;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewListSort;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.SpiedClock;
import de.tum.cit.aet.hephaestus.work.api.ItemRefDTO;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.registry.RegisteredItemLabels;
import de.tum.cit.aet.hephaestus.work.spi.ItemErasure;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

class FeedbackPreparationReceiptIntegrationTest extends AbstractFeedbackDeliveryIntegrationTest {
    @Autowired
    private FeedbackCopiedIdentities copiedIdentities;

    @Autowired
    FeedbackContentDigest digests;

    @Autowired
    ReviewRepository reviews;

    @Autowired
    PracticePageFeedbackService page;

    @Autowired
    ProvenanceVerifier provenance;

    @Autowired
    FeedbackPreparationStore preparations;

    @Autowired
    FeedbackReadService staffReads;

    @Autowired
    AccountRepository accounts;

    @Autowired
    ItemRepository items;

    @Autowired
    PracticeRepository practices;

    @Autowired
    ReviewIntegrationData reviewData;

    @Autowired
    ReviewAdmissionData admissions;

    @Autowired
    ResultClaimWriter claims;

    @Autowired
    List<ItemErasure> modules;

    @Autowired
    MeetingTransactions meetings;

    @Autowired
    AnsweredProblems answeredProblems;

    @Autowired
    FeedbackResponseService responseWriter;

    @Autowired
    PrometheusMeterRegistry prometheus;

    @Autowired
    ReviewOverviewController overview;

    @Autowired
    ProfileChangeQuery profileChanges;

    private Set<UUID> permittedForDelivery = Set.of();

    @Autowired
    PreviousPracticePageFeedback previousCard;

    @Autowired
    DeveloperPracticeStandings standings;

    @Autowired
    PracticeVersionService practiceVersions;

    @Autowired
    ResultMarkService markWriter;

    @Autowired
    ReviewResultQueryService resultReads;

    @Autowired
    ResultFeedback resultFeedback;

    @Autowired
    ReviewSummaryQueryService reviewReads;

    @Autowired
    ReviewDetailQueryService reviewDetails;

    @Autowired
    ReviewLineageService lineage;

    @TestBean(methodName = SpiedClock.SYSTEM_TIME)
    Clock clock;

    @MockitoSpyBean
    HistoryCustodyQuery historyCustody;

    @Autowired
    OnWorkFeedback onWork;

    @MockitoBean
    CurrentDeveloperLookup currentDeveloper;

    @MockitoBean
    ResultVisibilityPolicy resultVisibility;

    @MockitoBean
    PracticePageFeedbackRouter pageRouter;

    // This fixture's item has no mirrored work behind it, so the real labels are empty, which is also this
    // mock's default. Only the label mapping test below names one.
    @MockitoBean
    RegisteredItemLabels itemLabels;

    @BeforeEach
    void readAsOne() {
        when(resultVisibility.asOneRead(anyLong(), any()))
                .thenAnswer(i -> i.<Supplier<?>>getArgument(1).get());
    }

    private @Nullable Instant publicReviewAt() {
        var found = PostgreSQLTestContainer.ownerJdbc()
                .queryForList(
                        "SELECT public_review_at FROM composition_record WHERE workspace_id = ? AND review_id = ?"
                                + " AND public_review_at IS NOT NULL",
                        Timestamp.class,
                        workspace.getId(),
                        reviewId);
        return found.isEmpty() ? null : found.getFirst().toInstant();
    }

    @Test
    void shouldCheckTheWholePackageWithoutWritingFeedbackCopiesReceiptsOrSends() {
        var proposals = List.of(draft(true), conversation(developerId));
        var before = reviews.findById(reviewId).orElseThrow().getChecks().deepCopy();
        store.checkPackage(workspace.getId(), reviewId, proposals, null);
        for (var proposal : proposals) {
            assertThat(feedback.findById(proposal.id())).isEmpty();
            assertThat(sends.findById(proposal.id())).isEmpty();
            assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), proposal.id()))
                    .isEmpty();
        }
        assertThat(reviews.findById(reviewId).orElseThrow().getChecks()).isEqualTo(before);
        assertThat(provider.summaryCreates).isZero();
        assertThat(provider.noteCreates).isZero();
        var published = store.prepareAll(workspace.getId(), reviewId, proposals);
        assertThat(published.pieces()).hasSize(2);
    }

    @Test
    void shouldLeaveNoPartialDraftWhenACheckedPrivateDestinationContainsAnInvalidPiece() {
        var invalid = conversation(developerId + 1);
        assertThatThrownBy(() -> store.checkPackage(workspace.getId(), reviewId, List.of(draft(true), invalid), null))
                .isInstanceOf(RuntimeException.class);
        assertThat(feedback.findById(feedbackId)).isEmpty();
        assertThat(feedback.findById(invalid.id())).isEmpty();
        assertThat(sends.findById(feedbackId)).isEmpty();
        assertThat(children()).isEmpty();
    }

    @Test
    void shouldReturnOnePersistedPreparationTimeAndCanonicalOrderedPackageDigest() {
        var receipt = store.prepareAll(workspace.getId(), reviewId, List.of(draft(true), conversation(developerId)));
        var pieceDigests =
                receipt.pieces().stream().map(PreparedFeedback::packageDigest).toList();
        assertThat(receipt.pieces()).hasSize(2);
        assertThat(receipt.pieces())
                .allSatisfy(piece -> assertThat(piece.preparedAt()).isEqualTo(receipt.preparedAt()));
        assertThat(receipt.preparedAt()).isEqualTo(current().getCreatedAt());
        assertThat(receipt.packageDigest()).isEqualTo(digests.orderedPackageDigest(pieceDigests));
        assertThat(receipt.pieces().getFirst().packageDigest())
                .isEqualTo(digests.current(workspace.getId(), feedbackId));
        var reversed = store.prepareAll(workspace.getId(), reviewId, List.of(conversation(developerId), draft(true)));
        assertThat(reversed.packageDigest()).isNotEqualTo(receipt.packageDigest());
        assertThat(reversed.preparedAt()).isAfterOrEqualTo(receipt.preparedAt());
        assertThat(reversed.pieces())
                .allSatisfy(piece -> assertThat(piece.preparedAt()).isEqualTo(reversed.preparedAt()));
        assertThat(store.prepareAll(workspace.getId(), reviewId, List.of(conversation(developerId), draft(true))))
                .isEqualTo(reversed);
        assertThat(publicReviewAt()).isNull();
        assertThat(provider.summaryCreates).isZero();
        assertThat(provider.noteCreates).isZero();
    }

    @Test
    void shouldKeepTheOriginalToolWhenPreparationIsReplayedAfterTheSourceDisappears() {
        jdbc.update("""
                WITH tool AS (
                    INSERT INTO identity_provider(type,server_url) VALUES ('GITLAB','https://feedback-origin.example.test')
                    RETURNING id
                ), repo AS (
                    INSERT INTO repository(native_id,provider_id,name,name_with_owner,is_private,is_archived,is_disabled,
                        html_url,pushed_at,visibility)
                    SELECT 1,id,'repo','group/repo',false,false,false,'https://feedback-origin.example.test/group/repo',
                        now(),'PUBLIC' FROM tool RETURNING id,provider_id
                )
                INSERT INTO issue(id,issue_type,native_id,provider_id,repository_id,number,created_at,state,
                    comments_count,is_locked,is_merged,title,is_draft,additions,deletions,changed_files,commits,html_url)
                SELECT i.source_id,'PULL_REQUEST',7,r.provider_id,r.id,7,now(),'OPEN',0,false,false,'Work',false,
                    0,0,0,0,'https://feedback-origin.example.test/group/repo/-/merge_requests/7'
                FROM item i CROSS JOIN repo r WHERE i.workspace_id=? AND i.id=?
                """, workspace.getId(), itemId);
        var first = store.prepareAll(workspace.getId(), reviewId, List.of(draft(false)));
        assertThat(current().getItemKind()).isEqualTo("scm.pull_request");
        assertThat(current().getItemTool()).isEqualTo("GITLAB");

        assertThat(jdbc.update(
                        "DELETE FROM issue WHERE id=(SELECT source_id FROM item WHERE workspace_id=? AND id=?)",
                        workspace.getId(),
                        itemId))
                .isOne();
        assertThat(store.prepareAll(workspace.getId(), reviewId, List.of(draft(false))))
                .isEqualTo(first);
        assertThat(current().getItemTool()).isEqualTo("GITLAB");
    }

    @Test
    void shouldReturnTheSameRecordedReceiptOnReplayWithoutAnotherCopyOrSend() {
        var first = store.prepareAll(workspace.getId(), reviewId, List.of(draft(false)));
        var second = store.prepareAll(workspace.getId(), reviewId, List.of(draft(false)));
        assertThat(second).isEqualTo(first);
        assertThat(children()).hasSize(1);
        assertThat(sends.findById(feedbackId).orElseThrow().getAttempts()).isZero();
        assertThat(provider.summaryCreates).isZero();
    }

    @Test
    void shouldRefuseTheWholePackageWhenThePublicPieceAddressesAnotherItem() {
        var otherItem = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO item(workspace_id,kind,source_id,created_at) VALUES (?,'scm.pull_request',43,?) RETURNING id",
                Long.class,
                workspace.getId(),
                Timestamp.from(AT)));
        var chat = conversation(developerId);
        var pieces = List.of(chat, draft(false, otherItem));
        assertThatThrownBy(() -> store.prepareAll(workspace.getId(), reviewId, pieces))
                .hasMessageContaining("The feedback must address this review's item.");
        assertThat(feedback.findById(chat.id())).isEmpty();
        assertThat(feedback.findById(feedbackId)).isEmpty();
        assertThat(sends.findById(feedbackId)).isEmpty();
        assertThat(children()).isEmpty();
        assertThat(reviews.findById(reviewId)
                        .orElseThrow()
                        .getChecks()
                        .path("feedbackPreparationReceipts")
                        .isMissingNode())
                .isTrue();
    }

    @Test
    void shouldRollBackEveryPieceAndPreparationTimeWhenALaterPieceIsInvalid() {
        var invalid = conversation(developerId + 1);
        assertThatThrownBy(() -> store.prepareAll(workspace.getId(), reviewId, List.of(draft(false), invalid)))
                .isInstanceOf(RuntimeException.class);
        assertThat(feedback.findById(feedbackId)).isEmpty();
        assertThat(feedback.findById(invalid.id())).isEmpty();
        assertThat(sends.findById(feedbackId)).isEmpty();
        assertThat(children()).isEmpty();
        assertThat(publicReviewAt()).isNull();
        assertThat(reviews.findById(reviewId)
                        .orElseThrow()
                        .getChecks()
                        .path("feedbackPreparationReceipts")
                        .isMissingNode())
                .isTrue();
        assertThat(provider.summaryCreates).isZero();
    }

    @Test
    void shouldPrepareAnEmptyPackageWithARealRecordedTime() {
        var empty = store.prepareAll(workspace.getId(), reviewId, List.of());
        assertThat(empty.pieces()).isEmpty();
        assertThat(empty.packageDigest()).isEqualTo(digests.orderedPackageDigest(List.of()));
        var review = reviews.findById(reviewId).orElseThrow();
        assertThat(publicReviewAt()).isNull();
        assertThat(Instant.parse(review.getChecks()
                        .path("feedbackPreparationReceipts")
                        .path(empty.packageDigest())
                        .asString()))
                .isEqualTo(empty.preparedAt());
        assertThat(store.prepareAll(workspace.getId(), reviewId, List.of())).isEqualTo(empty);
    }

    @Test
    void shouldPreparePrivateFeedbackWithoutClaimingPublicCompletion() {
        var prepared = store.prepareAll(workspace.getId(), reviewId, List.of(conversation(developerId)));
        assertThat(prepared.pieces()).hasSize(1);
        assertThat(publicReviewAt()).isNull();
        assertThat(store.prepareAll(workspace.getId(), reviewId, List.of(conversation(developerId))))
                .isEqualTo(prepared);
    }

    @Test
    void shouldPersistTheExactBasisAndCopyBeforeQueueingThePreparedFeedback() {
        var proposal = draft(true);
        store.prepareAll(workspace.getId(), reviewId, List.of(proposal));
        assertThat(current().getChecks()).containsKeys(FeedbackCheckStage.COMPOSITION, FeedbackCheckStage.AUTOMATIC);
        assertThat(jdbc.queryForList(
                        "SELECT body FROM feedback WHERE workspace_id=? AND id=?",
                        String.class,
                        workspace.getId(),
                        feedbackId))
                .containsExactly("Add a focused regression test.");
        assertThat(jdbc.queryForList(
                        "SELECT result_id FROM text_source WHERE workspace_id=? AND" + " feedback_id=?",
                        UUID.class,
                        workspace.getId(),
                        feedbackId))
                .containsExactly(supportingResult.getId());
        assertThat(children())
                .extracting(copy -> copy.getId())
                .containsExactlyElementsOf(
                        proposal.copies().stream().map(FeedbackCopyInput::id).toList());
        assertThat(sends.findById(feedbackId))
                .hasValueSatisfying(send ->
                        assertThat(send.getAction() + "|" + send.getState()).isEqualTo("POST|PENDING"));
    }

    @Test
    void shouldQueueNoSummaryWriteWhenTheReviewedItemIsAnIssue() {
        reviewAnIssue();
        store.prepareAll(workspace.getId(), reviewId, List.of(draft(false)));
        assertThat(current().getState()).isNotEqualTo(FeedbackState.READY);
        assertThat(current().getStopReason()).isEqualTo(FeedbackStopReason.RECIPIENT_UNAVAILABLE);
        assertThat(sends.findById(feedbackId)).isEmpty();
        assertThat(children())
                .extracting(copy -> copy.getState())
                .doesNotContain(FeedbackCopyState.PLANNED, FeedbackCopyState.WRITE_STARTED, FeedbackCopyState.POSTED);
        assertThat(provider.summaryCreates).isZero();
    }

    /** An issue's review keeps its feedback on the practice page and in conversation, as a thread's review does. */
    @Test
    void shouldPrepareThePrivateFeedbackOfAnIssueReviewAndNoCopyOnTheIssue() {
        reviewAnIssue();
        when(pageRouter.supportsPattern(any(), anyList())).thenReturn(true);
        var job = new ReviewJob();
        job.setId(UUID.randomUUID());
        job.setWorkspaceId(workspace.getId());
        job.setReviewId(reviewId);
        job.setInput(new ReviewJobInput(itemId, List.of()));
        var composed = new ComposedFeedback(
                FeedbackDestination.PRACTICE_PAGE,
                List.of(supportingResult.getId()),
                null,
                List.of(),
                null,
                new FeedbackCompositionTrace(
                        List.of(new FeedbackCompositionTrace.CopySupport(
                                FeedbackCopyKind.SUMMARY, 0, support(supportingResult))),
                        List.of(),
                        null,
                        null),
                new ComposedFeedback.Page(
                        "Describe the failure",
                        "The issue does not say how the failure shows.",
                        "Add the steps that reproduce the failure."));
        var card = FeedbackDraftBuilder.build(
                        job,
                        new FeedbackPackage(
                                List.of(supportingResult.getId()), List.of(composed), false, null, null, null),
                        List.of(snapshot(supportingResult)),
                        Set.of(),
                        List.of(),
                        Map.of())
                .getFirst();
        var chat = conversation(developerId);

        store.prepareAll(workspace.getId(), reviewId, List.of(draft(false), chat));
        store.prepareAll(workspace.getId(), reviewId, List.of(card));

        var onPage = feedback.findById(card.id()).orElseThrow();
        assertThat(onPage.getDestination()).isEqualTo(FeedbackDestination.PRACTICE_PAGE);
        assertThat(onPage.getReviewId()).isEqualTo(reviewId);
        assertThat(onPage.getItemKind()).isNull();
        assertThat(onPage.getItemTool()).isNull();
        assertThat(onPage.getState()).isEqualTo(FeedbackState.READY);
        assertThat(onPage.getStopReason()).isNull();
        var inConversation = feedback.findById(chat.id()).orElseThrow();
        assertThat(inConversation.getDestination()).isEqualTo(FeedbackDestination.CONVERSATION);
        assertThat(inConversation.getItemId()).isEqualTo(itemId);
        assertThat(inConversation.getItemKind()).isEqualTo(itemKind);
        assertThat(inConversation.getState()).isEqualTo(FeedbackState.READY);
        assertThat(inConversation.getStopReason()).isNull();
        assertThat(current().getState()).isNotEqualTo(FeedbackState.READY);
        assertThat(current().getStopReason()).isEqualTo(FeedbackStopReason.RECIPIENT_UNAVAILABLE);
        assertThat(sends.findById(feedbackId)).isEmpty();
        assertThat(children())
                .extracting(copy -> copy.getState())
                .doesNotContain(FeedbackCopyState.PLANNED, FeedbackCopyState.WRITE_STARTED, FeedbackCopyState.POSTED);
        for (var piece : List.of(card.id(), chat.id()))
            assertThat(copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), piece))
                    .as("a private piece has no copy for the issue")
                    .extracting(copy -> copy.getKind())
                    .doesNotContain(FeedbackCopyKind.SUMMARY, FeedbackCopyKind.LINE_NOTE, FeedbackCopyKind.FILE_NOTE);
        assertThat(provider.summaryCreates).isZero();
        assertThat(provider.noteCreates).isZero();
    }

    /** An item's kind is immutable, so the issue is its own item with its own review. */
    private void reviewAnIssue() {
        itemKind = "scm.issue";
        createReviewOn(Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO item(workspace_id,kind,source_id,created_at) VALUES (?,'scm.issue',43,?) RETURNING id",
                Long.class,
                workspace.getId(),
                Timestamp.from(AT))));
        feedbackId = FeedbackIds.onWork(workspace.getId(), reviewId, developerId);
        supportingResult = negativeResult();
    }

    /** The stored words carry a record that this instance signed, which marks exactly those words (Art. 50(2)). */
    @Test
    void shouldSignTheWordsItPreparesWithARecordThatVerifies() {
        store.prepareAll(workspace.getId(), reviewId, List.of(draft(true)));

        String record = jdbc.queryForObject(
                "SELECT provenance FROM feedback WHERE workspace_id=? AND id=?",
                String.class,
                workspace.getId(),
                feedbackId);
        var verified = provenance.verify(Objects.requireNonNull(record)).orElseThrow();
        assertThat(verified.kind()).isEqualTo(ProvenanceRecord.Kind.FEEDBACK);
        assertThat(verified.marks("Add a focused regression test.")).isTrue();
        assertThat(verified.marks("Add an unfocused test.")).isFalse();
    }

    @Test
    void shouldRetainThePublicCompletionAndOtherChecksWhenRecordingPreparation() {
        var publicAt = AT.plusSeconds(60);
        jdbc.update(
                "UPDATE review SET checks=jsonb_build_object('retained',true) WHERE workspace_id=? AND id=?",
                workspace.getId(),
                reviewId);
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "INSERT INTO composition_record (id, workspace_id, review_id, public_review_at)"
                                + " VALUES (gen_random_uuid(), ?, ?, ?)",
                        workspace.getId(),
                        reviewId,
                        Timestamp.from(publicAt));
        var receipt = store.prepareAll(workspace.getId(), reviewId, List.of(draft(false)));
        var retained = reviews.findById(reviewId).orElseThrow();
        assertThat(publicReviewAt()).isEqualTo(publicAt);
        assertThat(retained.getChecks().path("retained").asBoolean()).isTrue();
        assertThat(Instant.parse(retained.getChecks()
                        .path("feedbackPreparationReceipts")
                        .path(receipt.packageDigest())
                        .asString()))
                .isEqualTo(receipt.preparedAt());
    }

    @Test
    void shouldPrepareTheCheckedPackageWhenAnAnswerArrivesAfterComposition() {
        var concerns = twoProblems();
        var draft = twoNotes(feedbackId, concerns);
        store.checkPackage(workspace.getId(), reviewId, List.of(draft), null);
        disagreeWith(concerns.getFirst());

        var receipt = store.prepareAll(workspace.getId(), reviewId, List.of(draft));

        assertThat(current().getState()).isEqualTo(FeedbackState.READY);
        assertThat(current().getStopReason()).isNull();
        assertThat(children())
                .extracting(FeedbackCopy::getBody, FeedbackCopy::getState)
                .containsExactly(
                        tuple("Independent note 0", FeedbackCopyState.PLANNED),
                        tuple("Independent note 1", FeedbackCopyState.PLANNED));
        assertThat(store.prepareAll(workspace.getId(), reviewId, List.of(draft)))
                .isEqualTo(receipt);
    }

    @ParameterizedTest
    @EnumSource(FeedbackDestination.class)
    void shouldReadNothingNewExactlyLikeTheComposersWithholdingOnTheSameFirstResult(FeedbackDestination destination) {
        when(pageRouter.supportsPattern(any(), anyList())).thenReturn(true);
        permitStaffBasis();
        doReturn(AT.plusSeconds(60)).when(clock).instant();
        UUID result = supportingResult.getId();
        var nothingNew = compositionDraft(FeedbackPackageFixtures.nothingNew(destination, result));
        var quiet = compositionDraft(FeedbackPackageFixtures.quiet(destination, result));
        assertThat(nothingNew.id()).isEqualTo(quiet.id());
        assertThat(nothingNew.basis()).containsExactlyElementsOf(quiet.basis());
        assertSameBytes(firstStaffRead(nothingNew), firstStaffRead(quiet));
    }

    @Test
    void shouldReadAClosedPracticeLikeAQuietPieceInTheSamePrivateBatch() {
        when(pageRouter.supportsPattern(any(), anyList())).thenReturn(true);
        var sibling = negativeResult();
        var snapshots = List.of(snapshot(supportingResult), snapshot(sibling));
        when(resultVisibility.permitsHistory(
                        eq(workspace.getId()), anyCollection(), eq(SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY)))
                .thenReturn(Set.of(supportingResult.getId(), sibling.getId()));
        for (var destination : List.of(FeedbackDestination.PRACTICE_PAGE, FeedbackDestination.CONVERSATION)) {
            UUID result = supportingResult.getId();
            UUID other = sibling.getId();
            var answered = compositionDrafts(
                    FeedbackPackageFixtures.mixedPrivateBatch(destination, result, other, true), snapshots);
            var quiet = compositionDrafts(
                    FeedbackPackageFixtures.mixedPrivateBatch(destination, result, other, false), snapshots);
            var at = AT.plusSeconds(60);
            assertThat(readBatch(answered, at)).containsExactlyElementsOf(readBatch(quiet, at));
        }
    }

    @Test
    void shouldGiveAllAnsweredConversationSiblingsTheQuietBatchTimestamp() throws IOException {
        var sibling = negativeResult();
        var snapshots = List.of(snapshot(supportingResult), snapshot(sibling));
        var ids = List.of(supportingResult.getId(), sibling.getId());
        var destination = FeedbackDestination.CONVERSATION;
        var packages = FeedbackPackageFixtures.closeConversation(ids, Set.copyOf(ids), null);
        assertThat(packages).hasSize(1);
        var answered = compositionDrafts(packages.getFirst(), snapshots);
        var quiet = compositionDrafts(FeedbackPackageFixtures.quietBatch(destination, ids), snapshots);
        var now = AT.plusSeconds(60);
        assertThat(readBatch(answered, now)).containsExactlyElementsOf(readBatch(quiet, now));
    }

    @Test
    void shouldReadBothConversationPracticesAsNotComposedAfterRefusalWithOrWithoutAnAnswer() throws IOException {
        var sibling = negativeResult();
        var snapshots = List.of(snapshot(supportingResult), snapshot(sibling));
        var ids = List.of(supportingResult.getId(), sibling.getId());
        var quiet = FeedbackPackageFixtures.closeConversation(ids, Set.of(), CompositionStop.MODEL_REFUSED);
        var answered =
                FeedbackPackageFixtures.closeConversation(ids, Set.of(ids.getFirst()), CompositionStop.MODEL_REFUSED);
        doReturn(AT.plusSeconds(60)).when(clock).instant();
        var first = refusedStaffReads(quiet, snapshots);
        var second = refusedStaffReads(answered, snapshots);
        assertThat(first).hasSize(2);
        assertThat(second).containsExactlyElementsOf(first);
    }

    @ParameterizedTest
    @CsvSource({
        "PRACTICE_PAGE, NO_DECISION, false",
        "PRACTICE_PAGE, NO_DECISION, true",
        "CONVERSATION, NO_DECISION, false",
        "CONVERSATION, NO_DECISION, true",
        "PRACTICE_PAGE, UNEXPECTED, false",
        "PRACTICE_PAGE, UNEXPECTED, true",
        "CONVERSATION, UNEXPECTED, false",
        "CONVERSATION, UNEXPECTED, true"
    })
    void shouldReadSilentOrUnconfirmedPrivateSessionsIdenticallyWithOrWithoutAnAnswer(
            FeedbackDestination destination, CompositionStop cause, boolean lastAttempt) throws IOException {
        var sibling = negativeResult();
        var snapshots = List.of(snapshot(supportingResult), snapshot(sibling));
        var ids = List.of(supportingResult.getId(), sibling.getId());
        when(resultVisibility.permitsHistory(
                        eq(workspace.getId()), anyCollection(), eq(SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY)))
                .thenReturn(Set.copyOf(ids));
        when(pageRouter.supportsPattern(any(), anyList())).thenReturn(true);
        var unanswered = FeedbackPackageFixtures.closePrivate(destination, ids, Set.of(), cause, lastAttempt);
        var answered =
                FeedbackPackageFixtures.closePrivate(destination, ids, Set.of(ids.getFirst()), cause, lastAttempt);

        assertThat(answered.handedOn()).isEqualTo(unanswered.handedOn());
        if (cause.passing() && !lastAttempt) {
            assertThat(answered.handedOn()).isEqualTo(cause);
            assertThat(unanswered.packages()).isEmpty();
            assertThat(answered.packages()).isEmpty();
        } else {
            assertThat(answered.handedOn()).isNull();
            doReturn(AT.plusSeconds(60)).when(clock).instant();
            var expected = refusedStaffReads(unanswered.packages(), snapshots);
            assertThat(expected).hasSize(2);
            assertThat(refusedStaffReads(answered.packages(), snapshots)).containsExactlyElementsOf(expected);
        }
    }

    private List<String> refusedStaffReads(List<FeedbackPackage> packages, List<AdmittedResultSnapshot> snapshots) {
        return packages.stream()
                .flatMap(batch -> compositionDrafts(batch, snapshots).stream())
                .map(draft -> Objects.requireNonNull(new TransactionTemplate(transactionManager).execute(tx -> {
                    store.prepareAll(workspace.getId(), reviewId, List.of(draft));
                    assertThat(current(draft.id()).getStopReason()).isEqualTo(FeedbackStopReason.NOT_COMPOSED);
                    tx.setRollbackOnly();
                    if (draft.destination() == FeedbackDestination.CONVERSATION) {
                        return conversationNotFound(draft.id());
                    }
                    return mapper.writeValueAsString(staffReads.detail(workspace.getId(), draft.id()));
                })))
                .toList();
    }

    @ParameterizedTest
    @EnumSource(
            value = FeedbackDestination.class,
            names = {"PRACTICE_PAGE", "CONVERSATION"})
    void shouldCheckAndPrepareAnAuthoredPieceWithThirtyServerDecisionsInOneBatch(FeedbackDestination destination) {
        var pending = IntStream.range(0, 30).mapToObj(index -> negativeResult()).toList();
        var snapshots = new ArrayList<>(pending.stream().map(this::snapshot).toList());
        snapshots.add(snapshot(supportingResult));
        var packageToPublish = FeedbackPackageFixtures.withPending(
                destination,
                supportingResult.getId(),
                pending.stream().map(Result::getId).toList());
        var allAuthored = FeedbackPackageFixtures.quietBatch(destination, packageToPublish.basisResultIds());
        var drafts = compositionDrafts(packageToPublish, snapshots);
        var ws = workspace.getId();
        assertThatThrownBy(() -> store.checkPackage(ws, reviewId, compositionDrafts(allAuthored, snapshots), null))
                .isInstanceOf(IllegalArgumentException.class);
        store.checkPackage(ws, reviewId, drafts, null);
        var receipt = store.prepareAll(ws, reviewId, drafts);
        assertThat(receipt.pieces()).hasSize(31);
        assertThat(drafts)
                .allSatisfy(
                        draft -> assertThat(current(draft.id()).getCreatedAt()).isEqualTo(receipt.preparedAt()));
        assertThat(store.prepareAll(ws, reviewId, drafts)).isEqualTo(receipt);
    }

    @Test
    void shouldRefuseTheCumulativeTraceAndReceiptAtCheckBeforeWritingOtherPieces() {
        var sibling = negativeResult();
        var proposal = FeedbackPackageFixtures.withPending(
                FeedbackDestination.CONVERSATION, supportingResult.getId(), List.of(sibling.getId()));
        var drafts = compositionDrafts(proposal, List.of(snapshot(supportingResult), snapshot(sibling)));
        var traceMap = mapper.createObjectNode();
        drafts.forEach(draft -> traceMap.set(draft.id().toString(), mapper.valueToTree(draft.composition())));
        var checks = mapper.createObjectNode().put("padding", "");
        var trial = checks.deepCopy();
        trial.set("feedbackComposition", traceMap);
        checks.put("padding", "x".repeat(65_536 - mapper.writeValueAsBytes(trial).length));
        long ws = workspace.getId();
        jdbc.update(
                "UPDATE review SET checks = ?::jsonb WHERE workspace_id = ? AND id = ?",
                checks.toString(),
                ws,
                reviewId);
        store.checkPackage(ws, reviewId, List.of(drafts.getFirst()), null);
        assertThatThrownBy(() -> store.checkPackage(ws, reviewId, drafts, null))
                .hasMessageContaining("review checks limit");
        assertThatThrownBy(() -> store.prepareAll(ws, reviewId, drafts)).hasMessageContaining("review checks limit");
        assertThat(feedback.findByWorkspaceIdAndReviewIdOrderByCreatedAtAscIdAsc(ws, reviewId))
                .isEmpty();
        assertThat(reviews.findByIdAndWorkspaceId(reviewId, ws).orElseThrow().getChecks())
                .isEqualTo(checks);
    }

    @Test
    void shouldApplyTheCumulativeByteCheckOnWorkAndDuringRepair() {
        var proposal =
                compositionDraft(FeedbackPackageFixtures.quiet(FeedbackDestination.ON_WORK, supportingResult.getId()));
        var checks = mapper.createObjectNode().put("padding", "");
        checks.put("padding", "x".repeat(65_536 - mapper.writeValueAsBytes(checks).length));
        long ws = workspace.getId();
        jdbc.update(
                "UPDATE review SET checks = ?::jsonb WHERE workspace_id = ? AND id = ?",
                checks.toString(),
                ws,
                reviewId);

        assertThatThrownBy(() -> store.checkPackage(ws, reviewId, List.of(proposal), null))
                .hasMessageContaining("review checks limit");
        assertThatThrownBy(() -> preparations.checkRepair(ws, reviewId, proposal))
                .hasMessageContaining("review checks limit");
        assertThat(feedback.findByWorkspaceIdAndReviewIdOrderByCreatedAtAscIdAsc(ws, reviewId))
                .isEmpty();
        assertThat(reviews.findByIdAndWorkspaceId(reviewId, ws).orElseThrow().getChecks())
                .isEqualTo(checks);
    }

    @Test
    void shouldScrapeOneResolutionSeriesAfterBothPrivateAnswersCommit() {
        var draft = compositionDraft(FeedbackPackageFixtures.raised(supportingResult.getId()));
        long ws = workspace.getId();
        store.prepareAll(ws, reviewId, List.of(draft));
        sender.send(ws, draft.id());
        var before = prometheus
                .get("practice.feedback.response")
                .tag("resolution", "other")
                .counter()
                .count();
        responseWriter.respond(ws, draft.id(), developerId, FeedbackResolution.DISAGREE, null, null);
        responseWriter.respond(ws, draft.id(), developerId, FeedbackResolution.DISAGREE, null, "More context.");
        responseWriter.respond(ws, draft.id(), developerId, FeedbackResolution.NOT_APPLICABLE, null, null);
        assertThat(prometheus
                        .get("practice.feedback.response")
                        .tag("resolution", "other")
                        .counter()
                        .count())
                .isEqualTo(before + 2);
        assertThat(prometheus.scrape().lines().filter(line -> line.startsWith("practice_feedback_response_total{")))
                .anyMatch(line -> line.contains("resolution=\"other\""))
                .noneMatch(line -> line.contains("disagree") || line.contains("not_applicable"));
    }

    private List<String> readBatch(List<FeedbackDraft> drafts, Instant at) {
        doReturn(at, at.plusSeconds(1), at.plusSeconds(2)).when(clock).instant();
        return Objects.requireNonNull(new TransactionTemplate(transactionManager).execute(tx -> {
            var receipt = store.prepareAll(workspace.getId(), reviewId, drafts);
            assertThat(receipt.pieces()).hasSize(2);
            var details = drafts.stream()
                    .map(draft -> {
                        if (draft.destination() == FeedbackDestination.CONVERSATION) {
                            assertThat(current(draft.id()).getCreatedAt()).isEqualTo(receipt.preparedAt());
                            return conversationNotFound(draft.id());
                        }
                        var row = staffReads.detail(workspace.getId(), draft.id());
                        assertThat(row.createdAt()).isEqualTo(receipt.preparedAt());
                        return mapper.writeValueAsString(row);
                    })
                    .toList();
            tx.setRollbackOnly();
            return details;
        }));
    }

    enum FirstRead {
        ALLOWED,
        INCORRECT_MARK,
        PERMISSION_LOST
    }

    @ParameterizedTest
    @EnumSource(FirstRead.class)
    void shouldKeepStaffReadsEqualWithAnAnsweredOccurrenceAtFirstRead(FirstRead firstRead) {
        var scenario = pageScenario();
        var answered = reviewData.result(
                reviewData.onOtherWork(scenario), ResultOutcome.NOT_MET, AT.plusSeconds(1), ReviewStatus.RUNNING);
        var remaining = reviewData.result(reviewData.onOtherWork(scenario), ResultOutcome.NOT_MET, AT.plusSeconds(2));
        var all = Set.of(supportingResult.getId(), answered.getId(), remaining.getId());
        long ws = workspace.getId();
        // The answered note goes to other work than the fixture's, so that work needs its own delivery target.
        workIs(answered.getItemId(), "github:123#" + answered.getItemId());
        var note = draftFor(answered, FeedbackPackageFixtures.raised(answered.getId()));
        store.prepareAll(ws, answered.getReviewId(), List.of(note));
        sender.send(ws, note.id());
        assertThat(current(note.id()).getState()).isEqualTo(FeedbackState.DELIVERED);
        var problem = problems.findByWorkspaceIdAndResultIdOrderByPositionAsc(ws, answered.getId())
                .getFirst()
                .getId();

        configureCardReads(AT.plusSeconds(60), all);
        var card = compositionDraft(FeedbackPackageFixtures.pageCard(supportingResult.getId()));
        var cutoff = Instant.now().plusSeconds(120);
        var before = cardStaffRead(card, new PageAnswerWindow(all), all, all, answered, problem, firstRead);

        responseWriter.respond(ws, note.id(), developerId, FeedbackResolution.DISAGREE, null, null);
        var excluded = answeredProblems.answered(ws, developerId, List.of(problem), cutoff, reviewId);
        assertThat(excluded).containsExactly(problem);
        var excludedResults = excluded.stream().map(ignored -> answered.getId()).collect(Collectors.toSet());
        var kept = all.stream().filter(id -> !excludedResults.contains(id)).collect(Collectors.toSet());
        assertSameBytes(
                cardStaffRead(card, new PageAnswerWindow(kept), all, kept, answered, problem, firstRead), before);
    }

    @Test
    void shouldCiteOnlySurvivingWorkInNewAndResolvedProfileChanges() {
        var scenario = pageScenario();
        var now = Instant.now().minusSeconds(5);
        var omitted = reviewData.result(reviewData.onOtherWork(scenario), ResultOutcome.NOT_MET, now.minusSeconds(2));
        var kept = reviewData.result(reviewData.onOtherWork(scenario), ResultOutcome.NOT_MET, now.minusSeconds(1));
        // The scenario's own work already holds the current supporting result of this practice and person.
        var newest =
                reviewData.result(reviewData.onOtherWork(scenario), ResultOutcome.NOT_MET, now, ReviewStatus.RUNNING);
        var all = Set.of(omitted.getId(), kept.getId(), newest.getId(), supportingResult.getId());
        var shown = Set.of(kept.getId(), newest.getId());
        long ws = workspace.getId();
        configureCardReads(now, all);
        when(resultVisibility.permitsStandingAt(eq(ws), anyCollection(), any())).thenReturn(all);
        var card = draftFor(newest, FeedbackPackageFixtures.pageCard(newest.getId()));
        store.prepareAll(ws, newest.getReviewId(), List.of(card), new PageAnswerWindow(shown));
        assertThat(ownCardIds()).contains(card.id());
        var closed = responseWriter.respond(ws, card.id(), developerId, FeedbackResolution.ADDRESSED, null, null);
        var window = new OverviewWindow(
                now.minusSeconds(20), Objects.requireNonNull(closed.createdAt()).plusSeconds(1));
        var changes = profileChanges.changes(ws, developerId, window).stream()
                .filter(row -> card.id().equals(row.feedbackId()))
                .toList();
        assertThat(changes)
                .extracting(change -> change.type())
                .containsExactlyInAnyOrder(ProfileChangeType.FEEDBACK_NEW, ProfileChangeType.FEEDBACK_RESOLVED);
        assertThat(changes)
                .allSatisfy(change -> assertThat(change.evidence())
                        .extracting(ItemRefDTO::id)
                        .containsExactlyInAnyOrder(
                                String.valueOf(newest.getItemId()), String.valueOf(kept.getItemId())));
    }

    @Test
    void shouldCloseTheCardOnlyOnTheOwnPageWhenTheDeveloperDisagreesAndOpenItAgainOnUndo() {
        var now = Instant.now().minusSeconds(5);
        var result = reviewData.result(
                reviewData.onOtherWork(pageScenario()), ResultOutcome.NOT_MET, now, ReviewStatus.RUNNING);
        var all = Set.of(result.getId(), supportingResult.getId());
        long ws = workspace.getId();
        configureCardReads(now, all);
        when(resultVisibility.permitsStandingAt(eq(ws), anyCollection(), any())).thenReturn(all);
        var card = draftFor(result, FeedbackPackageFixtures.pageCard(result.getId()));
        store.prepareAll(ws, result.getReviewId(), List.of(card), new PageAnswerWindow(all));
        assertThat(ownCardIds()).contains(card.id());
        int open =
                Objects.requireNonNull(page.countOpen(ws, Set.of(developerId)).get(developerId));
        var before = whatTheAnswerMustNotChange(result, card.id());

        var answer = responseWriter.respond(ws, card.id(), developerId, FeedbackResolution.DISAGREE, null, null);

        assertThat(cardOf(card.id()).closedBy()).isEqualTo(FeedbackClosedBy.DISAGREED);
        assertThat(cardOf(card.id()).closedAt()).isEqualTo(answer.createdAt());
        assertThat(page.countOpen(ws, Set.of(developerId))).containsEntry(developerId, open - 1);
        assertThat(whatTheAnswerMustNotChange(result, card.id())).isEqualTo(before);

        responseWriter.deleteResponse(WorkspaceContext.fromWorkspace(workspace, Set.of(), null), card.id());

        assertThat(cardOf(card.id()).closedBy()).isNull();
        assertThat(cardOf(card.id()).closedAt()).isNull();
        assertThat(page.countOpen(ws, Set.of(developerId))).containsEntry(developerId, open);
        assertThat(whatTheAnswerMustNotChange(result, card.id())).isEqualTo(before);
    }

    /** The stored result and feedback, the standings, the profile changes, and the card that the next review reads. */
    private List<Object> whatTheAnswerMustNotChange(Result result, UUID cardId) {
        long ws = workspace.getId();
        var until = Instant.now().plusSeconds(120);
        var practice = pageScenario().practice();
        var standing = standings.standings(ws, developerId);
        assertThat(standing).isNotEmpty();
        var previous = previousCard
                .find(ws, developerId, practice.getId(), practice.getStoppedAt(), until, until)
                .orElseThrow();
        assertThat(previous.id()).isEqualTo(cardId);
        assertThat(previous.isOpen()).isTrue();
        var changes = profileChanges.changes(ws, developerId, new OverviewWindow(AT, until));
        assertThat(changes).extracting(change -> change.feedbackId()).contains(cardId);
        return List.of(
                jdbc.queryForList("SELECT to_jsonb(r)::text FROM result r WHERE r.id=?", String.class, result.getId()),
                jdbc.queryForList("SELECT to_jsonb(f)::text FROM feedback f WHERE f.id=?", String.class, cardId),
                standing,
                previous,
                changes);
    }

    private PracticePageFeedbackDTO cardOf(UUID id) {
        return pageCards(workspace.getId()).stream()
                .filter(card -> card.id().equals(id))
                .findFirst()
                .orElseThrow();
    }

    /**
     * The mentor's card binds the earlier work that supports its pattern, and shows only what its composition read. Work
     * that the person had answered was not read, so it does not come back on the card.
     */
    @Test
    void shouldShowOnlyTheOccurrencesThatTheMentorReadOnItsCard() {
        var scenario = pageScenario();
        var now = Instant.now().minusSeconds(5);
        var unread = reviewData.result(reviewData.onOtherWork(scenario), ResultOutcome.NOT_MET, now.minusSeconds(2));
        var newest =
                reviewData.result(reviewData.onOtherWork(scenario), ResultOutcome.NOT_MET, now, ReviewStatus.RUNNING);
        long ws = workspace.getId();
        configureCardReads(now, Set.of(unread.getId(), newest.getId()));
        var card = draftFor(newest, FeedbackPackageFixtures.pageCard(newest.getId()));
        assertThat(Objects.requireNonNull(card.page()).occurrences()).isEmpty();
        jdbc.update(
                "UPDATE review SET feedback_producer = 'MENTOR', sealed_at = now(), status = 'COMPLETE',"
                        + " completed_at = now() WHERE id = ?",
                newest.getReviewId());

        inTransaction(() -> onWork.submit(ws, newest.getReviewId(), List.of(card)));

        var edges = basis.findByWorkspaceIdAndFeedbackIdOrderByOrdinalAscIdAsc(ws, card.id());
        assertThat(edges).extracting(TextSource::getResultId).contains(unread.getId());
        assertThat(current(card.id()).getComposition().path("omittedEvidenceOrdinals"))
                .extracting(JsonNode::asString)
                .containsExactlyElementsOf(edges.stream()
                        .filter(edge -> !edge.getResultId().equals(newest.getId()))
                        .map(edge -> Integer.toString(edge.getOrdinal()))
                        .toList());
    }

    /** How a result stops standing. */
    private enum Fall {
        MARK,
        END,
        DELETION
    }

    /** The result that falls: the one of the card's review, or an earlier one that the card cites or gains. */
    private enum Support {
        OWN,
        CITED,
        ADDED
    }

    private static Stream<Arguments> falls() {
        return Stream.of(
                Arguments.of(Fall.MARK, Support.OWN),
                Arguments.of(Fall.MARK, Support.CITED),
                Arguments.of(Fall.MARK, Support.ADDED),
                Arguments.of(Fall.END, Support.OWN),
                Arguments.of(Fall.END, Support.CITED),
                Arguments.of(Fall.END, Support.ADDED),
                Arguments.of(Fall.DELETION, Support.ADDED));
    }

    /**
     * The result falls in a transaction that is still open when the card is prepared. The card selected its support
     * before that, so only the hold can tell it. A mark also locks the review of its result. For the card's own result
     * the preparation waits there, before it selects, and then the selection leaves the result out.
     */
    @ParameterizedTest
    @MethodSource("falls")
    void shouldStoreNoReadyCardOnAResultThatFallsWhileTheCardIsPrepared(Fall fall, Support support) {
        var race = cardRace(fall, support);

        var outcome = meetings.meet(race.falling(), Tx.running(() -> refusalOf(race.card())));

        assertThat(outcome.secondWaited()).isTrue();
        if (fall == Fall.DELETION) {
            assertThat(outcome.second()).isPresent();
            assertThat(feedback.findById(race.card().id())).isEmpty();
            return;
        }
        assertThat(outcome.second()).isEmpty();
        assertThat(current(race.card().id()))
                .returns(FeedbackState.WITHHELD, Feedback::getState)
                .returns(
                        fall == Fall.END
                                ? FeedbackStopReason.REVIEWED_VERSION_CHANGED
                                : FeedbackStopReason.RESULT_MARKED_INCORRECT,
                        Feedback::getStopReason);
    }

    /**
     * The result fell before the card is prepared, so the selection leaves it out and the card may lack support without
     * it. The removal of the mark brings the card back.
     */
    @ParameterizedTest
    @CsvSource({"MARK,OWN,true", "MARK,CITED,false", "END,OWN,false", "END,CITED,true"})
    void shouldNameTheFallOfACitedResultThatTheSelectionLeavesOut(Fall fall, Support support, boolean corroborated) {
        long ws = workspace.getId();
        var race = cardRace(fall, support);
        when(pageRouter.supportsPattern(any(), anyList())).thenReturn(corroborated);
        var _ = race.falling().work().get();

        assertThat(refusalOf(race.card())).isEmpty();

        assertThat(current(race.card().id()))
                .returns(FeedbackState.WITHHELD, Feedback::getState)
                .returns(
                        fall == Fall.END
                                ? FeedbackStopReason.REVIEWED_VERSION_CHANGED
                                : FeedbackStopReason.RESULT_MARKED_INCORRECT,
                        Feedback::getStopReason);
        if (fall == Fall.END) return;
        var mark = jdbc.queryForObject(
                "SELECT id FROM result_mark WHERE workspace_id=? AND result_id=?", UUID.class, ws, race.result());
        markWriter.remove(ws, race.result(), Objects.requireNonNull(mark), developerId, "The claim is verified");
        assertThat(current(race.card().id()))
                .returns(FeedbackState.READY, Feedback::getState)
                .returns(null, Feedback::getStopReason);
    }

    /** The composer withheld the card, so it has no text that the removal of the mark could show. */
    @Test
    void shouldKeepACardThatTheComposerWithheldAwayFromThePageAfterItsMarkIsRemoved() {
        long ws = workspace.getId();
        var race = cardRace(Fall.MARK, Support.OWN);
        var own = results.findById(race.result()).orElseThrow();
        var quiet = draftFor(own, FeedbackPackageFixtures.quiet(FeedbackDestination.PRACTICE_PAGE, race.result()));
        var refusal = new FeedbackCheck(
                FeedbackCheckStage.COMPOSITION,
                false,
                FeedbackStopReason.RESULT_MARKED_INCORRECT,
                Instant.now(),
                new FeedbackCheckFacts(0, 0, true, true, true, true, true, true, true, false));
        doReturn(refusal).when(gate).evaluateComposition(any(), anyLong(), anyList(), any());
        var _ = race.falling().work().get();

        assertThat(refusalOf(quiet)).isEmpty();
        var mark = jdbc.queryForObject(
                "SELECT id FROM result_mark WHERE workspace_id=? AND result_id=?", UUID.class, ws, race.result());
        markWriter.remove(ws, race.result(), Objects.requireNonNull(mark), developerId, "The claim is verified");

        assertThat(current(quiet.id()))
                .returns(FeedbackState.WITHHELD, Feedback::getState)
                .returns(FeedbackStopReason.COMPOSER_WITHHELD, Feedback::getStopReason);
    }

    /** The card decided that each result stands, and has not committed. A fall now waits, so it meets the stored card. */
    @ParameterizedTest
    @MethodSource("falls")
    void shouldKeepEachResultStandingUntilTheCardThatRestsOnItIsStored(Fall fall, Support support) {
        var race = cardRace(fall, support);

        var outcome = meetings.meet(
                Tx.stopping(() -> refusalOf(race.card()), "update feedback f1_0 set checks="),
                Tx.running(race.falling().work()));

        assertThat(outcome.secondWaited()).isTrue();
        assertThat(outcome.first()).isEmpty();
        switch (fall) {
            case MARK ->
                assertThat(current(race.card().id()))
                        .returns(FeedbackState.WITHHELD, Feedback::getState)
                        .returns(FeedbackStopReason.RESULT_MARKED_INCORRECT, Feedback::getStopReason);
            case END -> {
                assertThat(current(race.card().id()).getState()).isEqualTo(FeedbackState.READY);
                assertThat(results.findById(race.result()).orElseThrow().getEndReason())
                        .isEqualTo(ResultEndReason.REPLACED);
            }
            case DELETION -> {
                assertThat(feedback.findById(race.card().id())).isEmpty();
                assertThat(results.findById(race.result())).isEmpty();
            }
        }
    }

    private record CardRace(FeedbackDraft card, UUID result, Tx<?> falling) {}

    private CardRace cardRace(Fall fall, Support support) {
        long ws = workspace.getId();
        // The clock stands still here, and PostgreSQL would round a finer time of a mark up, past its removal.
        var now = Instant.now().minusSeconds(5).truncatedTo(ChronoUnit.MICROS);
        var scenario = pageScenario();
        long thread = ThreadLocalRandom.current().nextLong(1_000_000_000_000L, Long.MAX_VALUE);
        // The erasure of one thread deletes the results of that thread alone, so the card's own review goes on.
        var earlierWork = fall == Fall.DELETION
                ? reviewData.onOtherWork(scenario, new ItemKind("chat.thread"), thread)
                : reviewData.onOtherWork(scenario);
        var earlier = reviewData.result(earlierWork, ResultOutcome.NOT_MET, now.minusSeconds(2));
        var ownWork = reviewData.onOtherWork(scenario);
        var own = reviewData.result(ownWork, ResultOutcome.NOT_MET, now, ReviewStatus.RUNNING);
        // The fixture's own result is of the same person and practice, so preparation adds it to the card too.
        configureCardReads(now, Set.of(supportingResult.getId(), earlier.getId(), own.getId()));
        var card = draftFor(own, FeedbackPackageFixtures.pageCard(own.getId()));
        if (support == Support.CITED) card = alsoCiting(card, earlier);

        var result = support == Support.OWN ? own : earlier;
        var work = support == Support.OWN ? ownWork : earlierWork;
        return new CardRace(
                card,
                result.getId(),
                switch (fall) {
                    case MARK ->
                        Tx.stopping(
                                () -> markWriter.create(
                                        ws,
                                        result.getId(),
                                        ResultMarkKind.INCORRECT,
                                        developerId,
                                        "The claim is incorrect"),
                                "insert into result_mark");
                    case END -> {
                        var newer = admissions.pending(work, Instant.now(), developerId);
                        yield Tx.stopping(
                                () -> inTransaction(() -> claims.write(
                                        ws,
                                        newer.review(),
                                        admissions.candidate(newer, ResultOutcome.NOT_MET),
                                        Instant.now(),
                                        CapturedTextProbe.NONE)),
                                "insert into result (");
                    }
                    case DELETION ->
                        Tx.stopping(
                                () -> inTransaction(() -> {
                                    modules.forEach(module -> module.erase(
                                            ws,
                                            new ItemKind("chat.thread"),
                                            List.of(thread),
                                            ItemErasure.Reason.REMOVED_HERE));
                                    return result.getId();
                                }),
                                "DELETE FROM result WHERE workspace_id=");
                });
    }

    /** The same card, whose composition also cites the earlier result. */
    private static FeedbackDraft alsoCiting(FeedbackDraft card, Result earlier) {
        var cited = new ArrayList<>(card.basis());
        cited.add(new FeedbackBasisInput(earlier.getId(), null, cited.size()));
        return new FeedbackDraft(
                card.id(),
                card.workspaceId(),
                card.reviewId(),
                card.itemId(),
                card.developerId(),
                card.destination(),
                card.state(),
                card.stopReason(),
                card.body(),
                cited,
                card.copies(),
                card.checks(),
                card.composition(),
                card.page(),
                card.model(),
                card.copiedPeople(),
                card.edit());
    }

    private Optional<RuntimeException> refusalOf(FeedbackDraft card) {
        try {
            store.prepareAll(workspace.getId(), card.reviewId(), List.of(card));
            return Optional.empty();
        } catch (RuntimeException refused) {
            return Optional.of(refused);
        }
    }

    /** A preparation that comes late or twice, around a mark that is set, removed and set again. */
    @Test
    void shouldLeaveNoReadyTextOnAMarkedResultHoweverOftenItIsPrepared() {
        long ws = workspace.getId();
        // A comment on the work reaches the decision on the held results. A conversation is refused before it.
        var piece = draft(false);
        var mark = markSupport();
        var receipt = store.prepareAll(ws, reviewId, List.of(piece));
        assertThat(current())
                .returns(FeedbackState.WITHHELD, Feedback::getState)
                .returns(FeedbackStopReason.RESULT_MARKED_INCORRECT, Feedback::getStopReason);

        markWriter.remove(ws, supportingResult.getId(), mark, developerId, "The claim is verified");
        assertThat(store.prepareAll(ws, reviewId, List.of(piece))).isEqualTo(receipt);
        assertThat(current().getState()).isEqualTo(FeedbackState.READY);

        markSupport();
        assertThat(store.prepareAll(ws, reviewId, List.of(piece))).isEqualTo(receipt);
        assertThat(current())
                .returns(FeedbackState.WITHHELD, Feedback::getState)
                .returns(FeedbackStopReason.RESULT_MARKED_INCORRECT, Feedback::getStopReason);
    }

    private UUID markSupport() {
        return markWriter
                .create(
                        workspace.getId(),
                        supportingResult.getId(),
                        ResultMarkKind.INCORRECT,
                        developerId,
                        "The claim is incorrect")
                .getId();
    }

    /** A mark between the composition and the preparation ends only the copies that rest on the marked result. */
    @Test
    void shouldPlanNoCopyOnAMarkedResultWhenAnotherCopyStands() {
        long ws = workspace.getId();
        var marked = negativeResult();
        var concerns = Stream.of(supportingResult, marked)
                .map(result -> problems.findByWorkspaceIdAndResultIdOrderByPositionAsc(ws, result.getId())
                        .getFirst())
                .toList();
        markIncorrect(marked.getId());

        store.prepareAll(ws, reviewId, List.of(twoNotes(feedbackId, concerns)));

        assertThat(current().getState()).isEqualTo(FeedbackState.READY);
        assertThat(children())
                .extracting(FeedbackCopy::getState, FeedbackCopy::getStopReason)
                .containsExactly(
                        tuple(FeedbackCopyState.PLANNED, null),
                        tuple(FeedbackCopyState.WITHHELD, FeedbackStopReason.RESULT_MARKED_INCORRECT));
    }

    private ReviewIntegrationData.Scenario pageScenario() {
        return new ReviewIntegrationData.Scenario(
                workspace,
                accounts.findById(developerId).orElseThrow(),
                practices
                        .findByIdAndWorkspaceId(supportingResult.getPracticeId(), workspace.getId())
                        .orElseThrow(),
                items.findById(itemId).orElseThrow());
    }

    private void configureCardReads(Instant now, Set<UUID> permitted) {
        doReturn(now).when(clock).instant();
        permittedForDelivery = permitted;
        when(pageRouter.supportsPattern(any(), anyList())).thenReturn(true);
        when(resultVisibility.permitsHistory(
                        eq(workspace.getId()), anyCollection(), eq(SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY)))
                .thenReturn(permitted);
        when(resultVisibility.permitsShown(
                        eq(workspace.getId()), anyList(), eq(SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY)))
                .thenAnswer(call -> permittedForDelivery);
        when(currentDeveloper.currentDeveloperId()).thenReturn(Optional.of(developerId));
        when(currentDeveloper.currentDeveloperIdElseThrow()).thenReturn(developerId);
        doAnswer(call -> {
                    Feedback row = call.getArgument(0);
                    boolean incorrect = basis.isIncorrect(row.getWorkspaceId(), row.getId());
                    boolean permittedNow = basis
                            .findByWorkspaceIdAndFeedbackIdOrderByOrdinalAscIdAsc(row.getWorkspaceId(), row.getId())
                            .stream()
                            .allMatch(edge -> permittedForDelivery.contains(edge.getResultId()));
                    var reason = incorrect
                            ? FeedbackStopReason.RESULT_MARKED_INCORRECT
                            : permittedNow ? null : FeedbackStopReason.EVIDENCE_NOT_PERMITTED;
                    return new FeedbackCheck(
                            call.getArgument(1),
                            reason == null,
                            reason,
                            now,
                            new FeedbackCheckFacts(0, 0, true, permittedNow, true, true, incorrect, true, true, false));
                })
                .when(gate)
                .evaluate(any(), any());
    }

    private FeedbackDraft draftFor(Result result, FeedbackPackage composition) {
        var job = new ReviewJob();
        job.setId(UUID.randomUUID());
        job.setWorkspaceId(workspace.getId());
        job.setReviewId(result.getReviewId());
        job.setInput(new ReviewJobInput(result.getItemId(), List.of()));
        return FeedbackDraftBuilder.build(job, composition, List.of(snapshot(result)), Set.of(), List.of(), Map.of())
                .getFirst();
    }

    private byte[] cardStaffRead(
            FeedbackDraft card,
            PageAnswerWindow window,
            Set<UUID> original,
            Set<UUID> delivered,
            Result occurrence,
            UUID problemId,
            FirstRead firstRead) {
        long ws = workspace.getId();
        return Objects.requireNonNull(new TransactionTemplate(transactionManager).execute(tx -> {
            var receipt = store.prepareAll(ws, reviewId, List.of(card), window);
            assertThat(basis.findByWorkspaceIdAndFeedbackIdOrderByOrdinalAscIdAsc(ws, card.id()))
                    .extracting(TextSource::getResultId)
                    .containsExactlyInAnyOrderElementsOf(original);
            assertThat(store.prepareAll(ws, reviewId, List.of(card), window)).isEqualTo(receipt);
            var reads = completeStaffRead(card, occurrence, problemId);
            if (firstRead == FirstRead.INCORRECT_MARK)
                markWriter.create(
                        ws, occurrence.getId(), ResultMarkKind.INCORRECT, developerId, "Check this observation.");
            if (firstRead == FirstRead.PERMISSION_LOST)
                permittedForDelivery = original.stream()
                        .filter(id -> !id.equals(occurrence.getId()))
                        .collect(Collectors.toSet());
            var shown = pageCards(ws).stream()
                    .filter(row -> row.id().equals(card.id()))
                    .findFirst();
            if (firstRead == FirstRead.INCORRECT_MARK) {
                assertThat(shown).isEmpty();
                assertThat(current(card.id()).getStopReason()).isEqualTo(FeedbackStopReason.RESULT_MARKED_INCORRECT);
                assertThat(current(card.id()).getDeliveredAt()).isNull();
            } else if (firstRead == FirstRead.PERMISSION_LOST) {
                assertThat(shown).isEmpty();
                assertThat(current(card.id()).getDeliveredAt()).isNull();
                assertThat(staffReads.reviewChecks(ws, card.reviewId(), developerId))
                        .anySatisfy(check ->
                                assertThat(check.reason()).isEqualTo(FeedbackStopReason.EVIDENCE_NOT_PERMITTED));
            } else {
                assertThat(shown.orElseThrow().evidence().stream().map(row -> row.resultId()))
                        .containsExactlyInAnyOrderElementsOf(delivered);
                assertThat(resultFeedback.own(ws, developerId, original).entrySet().stream()
                                .filter(own -> own.getValue().stream()
                                        .anyMatch(link -> link.id().equals(card.id())))
                                .map(Map.Entry::getKey))
                        .containsExactlyInAnyOrderElementsOf(delivered);
                assertThat(current(card.id()).getState()).isEqualTo(FeedbackState.DELIVERED);
            }
            permittedForDelivery = original;
            var afterFirstRead = feedbackAndCounts(card, occurrence);
            assertThatThrownBy(() -> resultReads.get(ws, occurrence.getId()))
                    .isInstanceOf(EntityNotFoundException.class);
            afterFirstRead.set(
                    "lineage",
                    mapper.valueToTree(lineage.graph(
                            ws,
                            new ReviewLineageFilterParams(LineageKind.FEEDBACK, null, null, null, null, card.id()),
                            developerId)));
            reads.set("afterFirstRead", afterFirstRead);
            tx.setRollbackOnly();
            return mapper.writeValueAsBytes(reads);
        }));
    }

    private ObjectNode completeStaffRead(FeedbackDraft card, Result occurrence, UUID problemId) {
        long ws = workspace.getId();
        assertThatThrownBy(() -> resultReads.get(ws, occurrence.getId())).isInstanceOf(EntityNotFoundException.class);
        assertThatThrownBy(() -> resultReads.problem(ws, problemId)).isInstanceOf(EntityNotFoundException.class);
        var graph = lineage.graph(
                ws,
                new ReviewLineageFilterParams(LineageKind.FEEDBACK, null, null, null, null, card.id()),
                developerId);
        assertThat(graph.edges()).noneMatch(edge -> edge.from().equals("result:" + occurrence.getId()));
        assertThat(graph.nodes())
                .extracting(node -> node.id())
                .contains("feedback:" + card.id())
                .doesNotContain("result:" + occurrence.getId(), "problem:" + problemId);

        var output = feedbackAndCounts(card, occurrence);
        output.set(
                "problems",
                mapper.valueToTree(resultReads
                        .listProblems(
                                ws,
                                ResultQueryFilter.ALL,
                                new ProblemQueryFilter(occurrence.getId(), null, null, false, ReviewListSort.NEWEST),
                                PageRequest.of(0, 20))
                        .getContent()));
        output.set("lineage", mapper.valueToTree(graph));
        // The fixture's developer is the workspace admin. Use the same reader for the tools and the direct reads.
        var previous = SecurityContextHolder.getContext();
        var reader = SecurityContextHolder.createEmptyContext();
        reader.setAuthentication(new JwtAuthenticationToken(Jwt.withTokenValue("token")
                .header("alg", "none")
                .subject(Long.toString(developerId))
                .build()));
        WorkspaceContextHolder.setContext(WorkspaceContext.fromWorkspace(workspace, Set.of(), null));
        try {
            SecurityContextHolder.setContext(reader);
            output.set(
                    "get_review",
                    mapper.valueToTree(callReviewTool(
                            "get_review", Map.of("reviewId", card.reviewId().toString()))));
            output.set("list_reviews", mapper.valueToTree(callReviewTool("list_reviews", Map.of())));
        } finally {
            SecurityContextHolder.setContext(previous);
            WorkspaceContextHolder.clearContext();
        }
        return output;
    }

    private ObjectNode feedbackAndCounts(FeedbackDraft card, Result occurrence) {
        long ws = workspace.getId();
        var result = resultReads
                .list(ws, ResultQueryFilter.ALL, ResultSort.NEWEST, PageRequest.of(0, 20))
                .getContent();
        var detail = staffReads.detail(ws, card.id());
        assertThat(detail.resultCount()).as("staff read no personal result").isZero();
        assertThat(detail.basis()).isEmpty();
        var filter = new FeedbackQueryFilter(
                card.reviewId(), null, null, null, null, null, null, null, null, null, null, null, null, null);
        var output = mapper.createObjectNode();
        output.set("feedback", mapper.valueToTree(detail));
        output.set(
                "feedbackList",
                mapper.valueToTree(
                        staffReads.list(ws, filter, PageRequest.of(0, 20)).getContent()));
        output.set("checks", mapper.valueToTree(staffReads.reviewChecks(ws, card.reviewId(), developerId)));
        var admin = AopTestUtils.<ReviewOverviewController>getUltimateTargetObject(overview);
        var workspaceContext = WorkspaceContext.fromWorkspace(workspace, Set.of(), null);
        var from = clock.instant().minus(Duration.ofDays(90));
        var to = clock.instant().plus(Duration.ofDays(1));
        var range = new TimeRangeFilterParams(from, to);
        output.set(
                "overview",
                mapper.valueToTree(admin.getPracticeReviewOverview(workspaceContext, range, false)
                        .getBody()));
        output.set(
                "timing",
                mapper.valueToTree(admin.getPracticeReviewTiming(workspaceContext, range, false)
                        .getBody()));
        output.set("resultList", mapper.valueToTree(result));
        output.set("review", mapper.valueToTree(reviewDetails.detailForRequester(ws, card.reviewId(), developerId)));
        output.set(
                "occurrenceReview",
                mapper.valueToTree(reviewDetails.detailForRequester(ws, occurrence.getReviewId(), developerId)));
        output.set(
                "reviewList",
                mapper.valueToTree(reviewReads
                        .list(
                                ws,
                                new ReviewFilterParams(
                                        null, null, null, null, null, null, null, null, ReviewListSort.NEWEST, null),
                                null,
                                developerId,
                                PageRequest.of(0, 20))
                        .getContent()));
        return output;
    }

    private Object callReviewTool(String name, Map<String, Object> arguments) {
        var tool = context.getBeansOfType(McpTool.class).values().stream()
                .filter(candidate -> candidate.definition().name().equals(name))
                .findFirst()
                .orElseThrow();
        return AopTestUtils.<McpTool>getUltimateTargetObject(tool).call(arguments);
    }

    @Test
    void shouldKeepTheSamePreviousCardReplacementAndWindowWhenTheDeveloperClosedIt() {
        long ws = workspace.getId();
        var fixture = pageScenario();
        var practice = practiceVersions.create(new PracticeVersionService.NewPractice(
                ws,
                "card-window",
                fixture.item().getKind(),
                DefinitionTestFixtures.definition(),
                null,
                2,
                developerId));
        practice.setFeedbackMode(FeedbackMode.AUTOMATIC);
        practices.saveAndFlush(practice);
        var scenario = new ReviewIntegrationData.Scenario(workspace, fixture.account(), practice, fixture.item());
        var now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        var priorAt = now.minus(Duration.ofDays(20));
        var prior = reviewData.result(
                reviewData.onOtherWork(scenario), ResultOutcome.NOT_MET, priorAt, ReviewStatus.RUNNING);
        configureCardReads(priorAt, Set.of(prior.getId()));
        var oldCard = draftFor(prior, FeedbackPackageFixtures.pageCard(prior.getId()));
        store.prepareAll(ws, prior.getReviewId(), List.of(oldCard));
        assertThat(ownCardIds()).contains(oldCard.id());

        var beforeAnswer =
                reviewData.result(reviewData.onOtherWork(scenario), ResultOutcome.NOT_MET, now.minusSeconds(30));
        var afterAnswer =
                reviewData.result(reviewData.onOtherWork(scenario), ResultOutcome.NOT_MET, now.plusSeconds(60));
        var newest = reviewData.result(scenario, ResultOutcome.NOT_MET, now.plusSeconds(61), ReviewStatus.RUNNING);
        var all = Set.of(prior.getId(), beforeAnswer.getId(), afterAnswer.getId(), newest.getId());
        var next = draftFor(newest, FeedbackPackageFixtures.pageCard(newest.getId()));
        var cutoff = now.plusSeconds(120);
        configureCardReads(cutoff, all);
        var first = readReplacement(oldCard, next, new PageAnswerWindow(all), beforeAnswer, false);
        var originalAnswer =
                responseWriter.respond(ws, oldCard.id(), developerId, FeedbackResolution.NOT_APPLICABLE, null, null);
        var previous = previousCard
                .find(ws, developerId, practice.getId(), practice.getStoppedAt(), cutoff, cutoff)
                .orElseThrow();
        assertThat(previous.isOpen()).isTrue();
        var delivered = List.of(beforeAnswer, afterAnswer, newest).stream()
                .filter(result -> result.getRecordedAt().isAfter(previous.deliveryEvidenceSince()))
                .map(Result::getId)
                .collect(Collectors.toSet());
        assertThat(delivered).containsExactlyInAnyOrder(afterAnswer.getId(), newest.getId());
        assertThat(leaves(readReplacement(oldCard, next, new PageAnswerWindow(delivered), beforeAnswer, true)))
                .containsExactlyInAnyOrderEntriesOf(leaves(first));
        var answeredAt = Objects.requireNonNull(originalAnswer.createdAt());
        configureCardReads(answeredAt.plus(1, ChronoUnit.MICROS), all);
        store.prepareAll(ws, next.reviewId(), List.of(next), new PageAnswerWindow(delivered));
        var edited = responseWriter.respond(
                ws, oldCard.id(), developerId, FeedbackResolution.NOT_APPLICABLE, null, "More context.");
        assertThat(edited.createdAt()).isAfter(current(next.id()).getCreatedAt());
        assertRetainedClosure(oldCard.id(), answeredAt, edited);
        var cleared =
                responseWriter.deleteResponse(WorkspaceContext.fromWorkspace(workspace, Set.of(), null), oldCard.id());
        assertRetainedClosure(oldCard.id(), answeredAt, cleared);
    }

    private void assertRetainedClosure(UUID cardId, Instant answeredAt, FeedbackResponseDTO currentResponse) {
        assertThat(pageCards(workspace.getId()).stream()
                        .filter(card -> card.id().equals(cardId)))
                .singleElement()
                .satisfies(card -> {
                    assertThat(card.closedBy()).isEqualTo(FeedbackClosedBy.DEVELOPER);
                    assertThat(card.closedAt()).isEqualTo(answeredAt);
                    assertThat(card.response()).isEqualTo(currentResponse);
                });
    }

    /** Each value of a staff read by its JSON pointer, so that a difference names its field. */
    private static Map<String, String> leaves(JsonNode read) {
        var leaves = new TreeMap<String, String>();
        leaves(read, "", leaves);
        return leaves;
    }

    private static void leaves(JsonNode node, String pointer, Map<String, String> leaves) {
        if (node.isObject() && !node.isEmpty())
            node.properties().forEach(field -> leaves(field.getValue(), pointer + "/" + field.getKey(), leaves));
        else if (node.isArray() && !node.isEmpty())
            for (int index = 0; index < node.size(); index++) leaves(node.get(index), pointer + "/" + index, leaves);
        else leaves.put(pointer, node.toString());
    }

    private JsonNode readReplacement(
            FeedbackDraft oldCard,
            FeedbackDraft next,
            PageAnswerWindow window,
            Result earlierEvidence,
            boolean answered) {
        long ws = workspace.getId();
        return Objects.requireNonNull(new TransactionTemplate(transactionManager).execute(tx -> {
            store.prepareAll(ws, next.reviewId(), List.of(next), window);
            assertThat(current(oldCard.id()).getState()).isEqualTo(FeedbackState.REPLACED);
            assertThat(current(next.id()).getReplacesId()).isEqualTo(oldCard.id());
            assertThat(basis.findByWorkspaceIdAndFeedbackIdOrderByOrdinalAscIdAsc(ws, next.id()))
                    .extracting(TextSource::getResultId)
                    .contains(earlierEvidence.getId());
            var cards = pageCards(ws);
            var evidence =
                    cards.stream()
                            .filter(card -> card.id().equals(next.id()))
                            .findFirst()
                            .orElseThrow()
                            .evidence()
                            .stream()
                            .map(row -> row.resultId())
                            .toList();
            if (answered) {
                assertThat(evidence).doesNotContain(earlierEvidence.getId());
                assertThat(cards.stream().filter(card -> card.id().equals(oldCard.id())))
                        .singleElement()
                        .satisfies(card -> assertThat(card.closedBy()).isEqualTo(FeedbackClosedBy.DEVELOPER));
            } else {
                assertThat(evidence).contains(earlierEvidence.getId());
            }
            UUID problem = problems.findByWorkspaceIdAndResultIdOrderByPositionAsc(ws, earlierEvidence.getId())
                    .getFirst()
                    .getId();
            var output = completeStaffRead(next, earlierEvidence, problem);
            output.set("priorCard", mapper.valueToTree(staffReads.detail(ws, oldCard.id())));
            tx.setRollbackOnly();
            return output;
        }));
    }

    @Test
    void shouldPrepareNothingNewWhenAPreviousCardAlreadyCoveredTheResultWithoutAnAnswer() throws IOException {
        var now = AT.plusSeconds(60);
        doReturn(now).when(clock).instant();
        UUID result = supportingResult.getId();
        UUID previous = preparedCard(cardFixture());
        assertThat(responses.findCurrent(workspace.getId(), previous)).isEmpty();
        var routing = store.compositionContext(workspace.getId(), reviewId, List.of(result), Set.of(), now);
        assertThat(routing.nothingNew()).containsEntry(FeedbackDestination.PRACTICE_PAGE, List.of(result));

        var draft = compositionDraft(FeedbackPackageFixtures.nothingNew(FeedbackDestination.PRACTICE_PAGE, result));
        store.prepareAll(workspace.getId(), reviewId, List.of(draft));
        assertThat(current(draft.id()).getStopReason()).isEqualTo(FeedbackStopReason.NOTHING_NEW);
    }

    @Test
    void shouldGiveStaffTheSameBytesWithNeitherAnswerAndWithEachPrivateAnswer() {
        permitStaffBasis();
        var draft = compositionDraft(FeedbackPackageFixtures.raised(supportingResult.getId()));
        store.prepareAll(workspace.getId(), reviewId, List.of(draft));
        sender.send(workspace.getId(), draft.id());
        assertThat(current(draft.id()).getState()).isEqualTo(FeedbackState.DELIVERED);
        var delivered = staffReads.detail(workspace.getId(), draft.id());
        assertThat(delivered.copies()).hasSize(1);
        var before = staffBytes(draft.id());
        for (var resolution : List.of(FeedbackResolution.DISAGREE, FeedbackResolution.NOT_APPLICABLE)) {
            responses.saveAndFlush(FeedbackResponse.builder()
                    .id(UUID.randomUUID())
                    .workspaceId(workspace.getId())
                    .feedbackId(draft.id())
                    .resolution(resolution)
                    .createdAt(Instant.now())
                    .build());
            assertSameBytes(staffBytes(draft.id()), before);
        }
    }

    @Test
    void shouldShowStaffNoCopyOfHistoricallyWithheldFeedback() {
        permitStaffBasis();
        var awaiting = compositionDraft(FeedbackPackageFixtures.raised(supportingResult.getId()));
        store.prepareAll(workspace.getId(), reviewId, List.of(awaiting));
        // Recreate a historical stop on the prepared rows.
        inTransaction(() -> {
            copies.withholdPlanned(workspace.getId(), awaiting.id(), FeedbackStopReason.REACTED_DISAGREE.name());
            return feedback.updateDelivery(
                    workspace.getId(),
                    awaiting.id(),
                    FeedbackState.WITHHELD,
                    FeedbackStopReason.REACTED_DISAGREE,
                    null);
        });
        var legacy = staffReads.detail(workspace.getId(), awaiting.id());
        assertThat(legacy.copies()).isEmpty();
    }

    private byte[] firstStaffRead(FeedbackDraft draft) {
        return Objects.requireNonNull(new TransactionTemplate(transactionManager).execute(tx -> {
            store.prepareAll(workspace.getId(), reviewId, List.of(draft));
            assertThat(current(draft.id()).getStopReason()).isEqualTo(draft.stopReason());
            tx.setRollbackOnly();
            if (draft.destination() == FeedbackDestination.CONVERSATION) {
                return mapper.writeValueAsBytes(conversationNotFound(draft.id()));
            }
            return staffBytes(draft.id());
        }));
    }

    /**
     * Asserts that two staff reads are the same bytes. Each array must decode to UTF-8 text and back without loss, so
     * equal text means equal bytes. A failure then prints both reads in full: AssertJ cuts the middle out of a long
     * array, and the difference is often there.
     */
    private static void assertSameBytes(byte[] actual, byte[] expected) {
        var actualText = new String(actual, StandardCharsets.UTF_8);
        var expectedText = new String(expected, StandardCharsets.UTF_8);
        assertThat(actualText.getBytes(StandardCharsets.UTF_8)).isEqualTo(actual);
        assertThat(expectedText.getBytes(StandardCharsets.UTF_8)).isEqualTo(expected);
        assertThat(actualText).isEqualTo(expectedText);
    }

    private String conversationNotFound(UUID id) {
        var refusal =
                catchThrowableOfType(EntityNotFoundException.class, () -> staffReads.detail(workspace.getId(), id));
        assertThat(refusal).isNotNull();
        var message = Objects.requireNonNull(refusal.getMessage());
        assertThatThrownBy(() -> staffReads.detail(workspace.getId(), UUID.randomUUID()))
                .isExactlyInstanceOf(EntityNotFoundException.class)
                .hasMessage(message);
        return message;
    }

    private byte[] staffBytes(UUID id) {
        var detail = mapper.<ObjectNode>valueToTree(staffReads.detail(workspace.getId(), id));
        detail.remove("id");
        detail.path("copies").forEach(copy -> ((ObjectNode) copy).remove("id"));
        return mapper.writeValueAsBytes(detail);
    }

    private void permitStaffBasis() {
        when(resultVisibility.permitsHistory(
                        eq(workspace.getId()), anyCollection(), eq(SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY)))
                .thenReturn(Set.of(supportingResult.getId()));
    }

    private FeedbackDraft compositionDraft(FeedbackPackage composition) {
        return compositionDrafts(composition, List.of(snapshot(supportingResult)))
                .getFirst();
    }

    private List<FeedbackDraft> compositionDrafts(FeedbackPackage composition, List<AdmittedResultSnapshot> admitted) {
        var job = new ReviewJob();
        job.setId(UUID.randomUUID());
        job.setWorkspaceId(workspace.getId());
        job.setReviewId(reviewId);
        job.setInput(new ReviewJobInput(itemId, List.of()));
        return FeedbackDraftBuilder.build(job, composition, admitted, Set.of(), List.of(), Map.of());
    }

    private Feedback current(UUID id) {
        return feedback.findByIdAndWorkspaceId(id, workspace.getId()).orElseThrow();
    }

    /**
     * The mentor's package for a review that its seal closed prepares as a running review's does, with the copy
     * deadline counted from the seal, and the same package replays its receipt (ADR 0160, RV3 V20 and V28).
     */
    @Test
    void shouldPrepareTheMentorsPackageForASealedReviewAndReplayItsReceipt() {
        sealForMentor("MENTOR");

        var first = inTransaction(() -> onWork.submit(workspace.getId(), reviewId, List.of(draft(false))));
        var replay = inTransaction(() -> onWork.submit(workspace.getId(), reviewId, List.of(draft(false))));

        assertThat(first.pieces()).extracting(PreparedFeedback::feedbackId).containsExactly(feedbackId);
        assertThat(replay).isEqualTo(first);
        assertThat(feedback.findById(feedbackId)).isPresent();
        assertThat(children()).hasSize(1);
    }

    /** The mentor also decides a work place's review, so its seal takes the same package (ADR 0160). */
    @Test
    void shouldPrepareThePackageWhenTheSealPinnedTheWorkPlace() {
        sealForMentor("WORK_PLACE");

        var prepared = inTransaction(() -> onWork.submit(workspace.getId(), reviewId, List.of(draft(false))));

        assertThat(prepared.pieces()).extracting(PreparedFeedback::feedbackId).containsExactly(feedbackId);
        assertThat(feedback.findById(feedbackId)).isPresent();
    }

    /** A review still running, or one whose seal chose another producer, takes no mentor package. */
    @Test
    void shouldRefuseTheMentorsPackageForAReviewThatItsSealDidNotCloseForTheMentor() {
        assertThat(refusal(() -> onWork.submit(workspace.getId(), reviewId, List.of(draft(false)))))
                .isEqualTo(OnWorkFeedback.Reason.NOT_SEALED);
        sealForMentor("LEGACY");
        assertThat(refusal(() -> onWork.submit(workspace.getId(), reviewId, List.of(draft(false)))))
                .isEqualTo(OnWorkFeedback.Reason.NOT_SEALED);
        assertThat(feedback.findById(feedbackId)).isEmpty();
    }

    /** Another package for the same feedback is refused by its reason, and the first one stays (V28). */
    @Test
    void shouldRefuseAnotherPackageForTheSameFeedback() {
        sealForMentor("MENTOR");
        inTransaction(() -> onWork.submit(workspace.getId(), reviewId, List.of(draft(false))));

        assertThat(refusal(() -> onWork.submit(workspace.getId(), reviewId, List.of(draft(true)))))
                .isEqualTo(OnWorkFeedback.Reason.OTHER_CONTENT);
        assertThat(children()).hasSize(1);
    }

    /**
     * RV3 V6 and follow-up 21: once a newer review of the same work has sealed with the same practice, the older
     * review's package is refused as superseded and nothing is stored. A newer review that is still running, one that was
     * cancelled, one of other practices, or one that only reused the result supersedes nothing.
     */
    @Test
    void shouldRefuseTheMentorsPackageOnceANewerReviewOfTheWorkHasSealed() {
        jdbc.update(
                "UPDATE review_item i SET state = 'JUDGED', result_id = (SELECT r.id FROM result r"
                        + " WHERE r.review_id = i.review_id AND r.practice_id = i.practice_id) WHERE i.review_id = ?",
                reviewId);
        sealForMentor("MENTOR");
        UUID newer = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO"
                        + " review(id,workspace_id,item_id,item_kind,kind,item_version,origin,status,ordered_at,created_at,version_kind,audience)"
                        + " VALUES (?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),'ITEM','v2','REQUEST','RUNNING',?,?,'ITEM_REVISION','PERSONAL')",
                newer,
                workspace.getId(),
                itemId,
                itemId,
                workspace.getId(),
                Timestamp.from(AT.plusSeconds(3600)),
                Timestamp.from(AT.plusSeconds(3600)));
        assertThat(rolledBack(() -> onWork.submit(workspace.getId(), reviewId, List.of(draft(false)))))
                .as("a newer review that is still running")
                .isNotNull();
        jdbc.update(
                "INSERT INTO"
                        + " review(id,workspace_id,item_id,item_kind,kind,item_version,origin,status,stop_reason,ordered_at,created_at,"
                        + "completed_at,sealed_at,version_kind,audience)"
                        + " VALUES (?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),'ITEM','v3','REQUEST','CANCELLED','CANCELLED_BY_ADMIN',?,?,now(),now(),"
                        + "'ITEM_REVISION','PERSONAL')",
                UUID.randomUUID(),
                workspace.getId(),
                itemId,
                itemId,
                workspace.getId(),
                Timestamp.from(AT.plusSeconds(7200)),
                Timestamp.from(AT.plusSeconds(7200)));
        assertThat(rolledBack(() -> onWork.submit(workspace.getId(), reviewId, List.of(draft(false)))))
                .as("a newer review that was cancelled")
                .isNotNull();

        jdbc.update(
                "UPDATE review SET sealed_at = now(), status = 'COMPLETE', completed_at = now() WHERE id = ?", newer);

        assertThat(rolledBack(() -> onWork.submit(workspace.getId(), reviewId, List.of(draft(false)))))
                .as("a newer review that did not measure this review's practice")
                .isNotNull();

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbc.update(
                    "INSERT INTO review_practice(review_id,practice_id,workspace_id,practice_version_id,status,method,"
                            + "capture_decision,level) SELECT ?,practice_id,workspace_id,practice_version_id,status,"
                            + "method,capture_decision,level FROM review_practice WHERE review_id = ?",
                    newer,
                    reviewId);
            jdbc.update(
                    "INSERT INTO review_item(review_id,practice_id,item_id,item_kind,item_path,workspace_id,item_version,state,result_id)"
                            + " SELECT ?,practice_id,item_id,item_kind,item_path,workspace_id,'v2','REUSED',result_id FROM review_item"
                            + " WHERE review_id = ? AND state = 'JUDGED'",
                    newer,
                    reviewId);
        });
        assertThat(rolledBack(() -> onWork.submit(workspace.getId(), reviewId, List.of(draft(false)))))
                .as("a newer review that reused this review's result and writes nothing about it")
                .isNotNull();

        judgeAgain(newer);

        assertThat(refusal(() -> onWork.submit(workspace.getId(), reviewId, List.of(draft(false)))))
                .isEqualTo(OnWorkFeedback.Reason.SUPERSEDED);
        assertThat(feedback.findById(feedbackId)).isEmpty();
    }

    /** The review measures the practice itself: its own result, now met, replaces the one that it reused. */
    private void judgeAgain(UUID review) {
        UUID judged = UUID.randomUUID();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbc.update(
                    "UPDATE result SET ended_at = recorded_at, end_reason = 'REPLACED' WHERE id = ?",
                    supportingResult.getId());
            jdbc.update("""
                    INSERT INTO result SELECT (jsonb_populate_record(NULL::result, to_jsonb(r) || jsonb_build_object(
                      'id', ?::uuid, 'review_id', ?::uuid, 'item_version', 'v2', 'outcome', 'MET', 'severity', NULL,
                      'ended_at', NULL, 'end_reason', NULL))).* FROM result r WHERE r.id = ?
                    """, judged, review, supportingResult.getId());
            jdbc.update(
                    "UPDATE review_item SET state = 'JUDGED', result_id = ? WHERE review_id = ? AND state = 'REUSED'",
                    judged,
                    review);
        });
    }

    /** Follow-up 20: a recipient whose processing is suppressed refuses the mentor's package by that reason. */
    @Test
    void shouldRefuseTheMentorsPackageForARecipientWhoseProcessingIsSuppressed() {
        sealForMentor("MENTOR");
        jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", developerId);

        assertThat(refusal(() -> onWork.submit(workspace.getId(), reviewId, List.of(draft(false)))))
                .isEqualTo(OnWorkFeedback.Reason.RECIPIENT_UNAVAILABLE);
        assertThat(feedback.findById(feedbackId)).isEmpty();
    }

    /**
     * C11 (design Round 2 point 5): an answer no longer refuses a prepared package. The mentor's work place leaves an
     * answered point out before it composes, and its check refuses a draft that cites one (see
     * WorkPlaceCompositionsAdapterTest), so preparation holds nothing back and stores no reacted stop reason.
     */
    @Test
    void shouldPrepareTheMentorsPackageWhoseNoteIsOnAnAnsweredProblem() {
        sealForMentor("MENTOR");
        var concerns = twoProblems();
        disagreeWith(concerns.getFirst());

        var receipt = inTransaction(
                () -> onWork.submit(workspace.getId(), reviewId, List.of(twoNotes(feedbackId, concerns))));

        assertThat(receipt.pieces()).extracting(PreparedFeedback::feedbackId).containsExactly(feedbackId);
        assertThat(current().getStopReason()).isNull();
        assertThat(children())
                .extracting(FeedbackCopy::getBody, FeedbackCopy::getState)
                .containsExactly(
                        tuple("Independent note 0", FeedbackCopyState.PLANNED),
                        tuple("Independent note 1", FeedbackCopyState.PLANNED));
    }

    /**
     * Follow-up 20: the copy deadline counts from the seal, so a mentor package prepared more than two hours after the
     * seal is accepted with a send whose deadline has already passed.
     */
    @Test
    void shouldAcceptALateMentorsPackageWithASendThatIsBornPastItsDeadline() {
        jdbc.update(
                "UPDATE review SET feedback_producer = 'MENTOR', sealed_at = now() - interval '3 hours',"
                        + " status = 'COMPLETE', completed_at = now() WHERE id = ?",
                reviewId);

        inTransaction(() -> onWork.submit(workspace.getId(), reviewId, List.of(draft(false))));

        assertThat(jdbc.queryForObject(
                        "SELECT a.expires_at = r.sealed_at + make_interval(secs => ?) AND a.expires_at < now()"
                                + " FROM agent_action a JOIN review r ON r.workspace_id = a.workspace_id"
                                + " WHERE starts_with(a.idempotency_key, ?) AND r.id = ?",
                        Boolean.class,
                        OnWorkCopyDeadline.AFTER_SEAL.toSeconds(),
                        "feedback:" + feedbackId + ":",
                        reviewId))
                .isTrue();
    }

    /**
     * Follow-up 20: a closed review with no seal time takes no mentor package; once its seal time is recorded, a partial
     * seal takes it.
     */
    @Test
    void shouldTakeThePackageOfAPartialSealAndRefuseAReviewWithNoSealTime() {
        jdbc.update(
                "UPDATE review SET feedback_producer = 'MENTOR', status = 'PARTIAL', stop_reason = 'EXECUTION_INCOMPLETE',"
                        + " completed_at = now() WHERE id = ?",
                reviewId);
        assertThat(refusal(() -> onWork.submit(workspace.getId(), reviewId, List.of(draft(false)))))
                .isEqualTo(OnWorkFeedback.Reason.NOT_SEALED);

        jdbc.update("UPDATE review SET sealed_at = now() WHERE id = ?", reviewId);

        assertThat(inTransaction(() -> onWork.submit(workspace.getId(), reviewId, List.of(draft(false))))
                        .pieces())
                .extracting(PreparedFeedback::feedbackId)
                .containsExactly(feedbackId);
    }

    /** The commit holds the review as preparation does, before its own rows; a review that is gone holds nothing. */
    @Test
    void shouldHoldTheReviewForTheMentorsCommitOnlyWhileItExists() {
        assertThat(inTransaction(() -> onWork.hold(workspace.getId(), reviewId)))
                .isTrue();
        assertThat(inTransaction(() -> onWork.hold(workspace.getId(), UUID.randomUUID())))
                .isFalse();
    }

    /** The review as a mentor seal leaves it: pinned to {@code producer}, sealed and complete. */
    private void sealForMentor(String producer) {
        jdbc.update(
                "UPDATE review SET feedback_producer = ?, sealed_at = now(), status = 'COMPLETE', completed_at = now()"
                        + " WHERE id = ?",
                producer,
                reviewId);
    }

    private <T> T inTransaction(Supplier<T> work) {
        return Objects.requireNonNull(new TransactionTemplate(transactionManager).execute(status -> work.get()));
    }

    /** The work in a transaction that is then rolled back, so it stores nothing. */
    private <T> T rolledBack(Supplier<T> work) {
        return Objects.requireNonNull(new TransactionTemplate(transactionManager).execute(status -> {
            T result = work.get();
            status.setRollbackOnly();
            return result;
        }));
    }

    private OnWorkFeedback.Reason refusal(Supplier<?> work) {
        var refused = catchThrowableOfType(OnWorkFeedback.Refused.class, () -> inTransaction(work));
        return Objects.requireNonNull(refused, "the package was not refused").reason();
    }

    /** Two problems of the supporting result with their own keys, so an answer to one does not reach the other. */
    private List<Problem> twoProblems() {
        var first = problems.findByWorkspaceIdAndResultIdInOrderByResultIdAscPositionAsc(
                        workspace.getId(), List.of(supportingResult.getId()))
                .getFirst();
        jdbc.update("UPDATE problem SET key='concern-a' WHERE id=?", first.getId());
        var second = problems.saveAndFlush(Problem.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspace.getId())
                .resultId(supportingResult.getId())
                .position(1)
                .key("concern-b")
                .severity(first.getSeverity())
                .summary("A separate concern")
                .explanation("This independent concern has its own support.")
                .citations(first.getCitations())
                .basis(first.getBasis())
                .build());
        return List.of(first, second);
    }

    /** The developer disagrees with an earlier delivered piece that cited these problems. */
    private void disagreeWith(Problem... answered) {
        var prior = piece(FeedbackDestination.ON_WORK, FeedbackState.DELIVERED, AT);
        for (int ordinal = 0; ordinal < answered.length; ordinal++)
            basis.saveAndFlush(TextSource.builder()
                    .id(FeedbackIds.basis(prior.getId(), supportingResult.getId(), answered[ordinal].getId()))
                    .workspaceId(workspace.getId())
                    .feedbackId(prior.getId())
                    .resultId(supportingResult.getId())
                    .problemId(answered[ordinal].getId())
                    .developerId(developerId)
                    .ordinal(ordinal)
                    .build());
        responses.saveAndFlush(FeedbackResponse.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspace.getId())
                .feedbackId(prior.getId())
                .resolution(FeedbackResolution.DISAGREE)
                .comment("This concern does not apply to the captured behavior.")
                .createdAt(AT)
                .build());
    }

    /** One line note on each problem, each traced to exactly its own problem. */
    private FeedbackDraft twoNotes(UUID id, List<Problem> concerns) {
        var trace = new FeedbackCompositionTrace(
                IntStream.range(0, 2)
                        .mapToObj(position -> new FeedbackCompositionTrace.CopySupport(
                                FeedbackCopyKind.LINE_NOTE,
                                position,
                                List.of(new FeedbackCompositionTrace.Support(
                                        concerns.get(position).getResultId(),
                                        concerns.get(position).getId()))))
                        .toList(),
                List.of(),
                null,
                null);
        var notes = IntStream.range(0, 2)
                .mapToObj(position -> {
                    UUID copyId = FeedbackIds.copy(id, FeedbackCopyKind.LINE_NOTE, position);
                    return new FeedbackCopyInput(
                            copyId,
                            FeedbackCopyKind.LINE_NOTE,
                            position,
                            "Independent note " + position,
                            "src/A.java",
                            10 + position,
                            10 + position,
                            CitationSide.NEW,
                            copyId.toString());
                })
                .toList();
        return new FeedbackDraft(
                id,
                workspace.getId(),
                reviewId,
                itemId,
                developerId,
                FeedbackDestination.ON_WORK,
                FeedbackState.READY,
                null,
                null,
                IntStream.range(0, 2)
                        .mapToObj(position -> new FeedbackBasisInput(
                                concerns.get(position).getResultId(),
                                concerns.get(position).getId(),
                                position))
                        .toList(),
                notes,
                Map.of(),
                trace,
                null);
    }

    @Test
    void shouldReplaceQueuedConversationFeedbackAndPreventItsSelection() {
        var previous = conversation(developerId);
        store.prepareAll(workspace.getId(), reviewId, List.of(previous));
        var next = conversationAboutThePractice(previous.id());
        UUID nextId = next.id();
        store.prepareAll(workspace.getId(), reviewId, List.of(next));
        assertThat(feedback.findById(previous.id()).orElseThrow().getState()).isEqualTo(FeedbackState.REPLACED);
        assertThat(feedback.findById(nextId).orElseThrow().getReplacesId()).isEqualTo(previous.id());
        assertThat(conversationClaims.claimConversationCopy(
                        workspace.getId(), developerId, previous.id(), runningTurn(developerId), 1))
                .isEmpty();
        var retained = reviews.findById(reviewId)
                .orElseThrow()
                .getChecks()
                .path("feedbackComposition")
                .path(nextId.toString());
        assertThat(retained.path("replacesId").asString())
                .isEqualTo(previous.id().toString());
        assertThat(store.prepareAll(workspace.getId(), reviewId, List.of(next)).pieces())
                .hasSize(1);
    }

    /**
     * The composer's page of the private history can end before an older queued piece, so it cannot name that piece. The
     * mentor's note after the seal never names one.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldReplaceTheQueuedConversationFeedbackOfAnEarlierReviewThatTheComposerDidNotName(boolean mentor) {
        UUID earlier = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO review SELECT (jsonb_populate_record(NULL::review, to_jsonb(v)
                  || jsonb_build_object('id', ?::text, 'ordered_at', v.ordered_at - interval '1 minute'))).*
                FROM review v WHERE v.id = ?
                """, earlier.toString(), reviewId);
        var rows = new TeamReviewRows(JdbcClient.create(jdbc));
        UUID queued = rows.feedback(earlier, supportingResult, "CONVERSATION", "READY", null, false);
        UUID ofAnotherPractice = rows.feedback(earlier, negativeResult(), "CONVERSATION", "READY", null, false);
        jdbc.update("UPDATE feedback SET created_at=created_at+interval '1 minute' WHERE id=?", ofAnotherPractice);
        var next = conversationAboutThePractice(null);

        if (mentor) sealForMentor("MENTOR");
        Supplier<PreparedPackage> prepare = () -> mentor
                ? inTransaction(() -> onWork.submit(workspace.getId(), reviewId, List.of(next)))
                : store.prepareAll(workspace.getId(), reviewId, List.of(next));

        var receipt = prepare.get();

        assertThat(feedback.findById(queued).orElseThrow().getState()).isEqualTo(FeedbackState.REPLACED);
        assertThat(feedback.findById(next.id()).orElseThrow())
                .returns(FeedbackState.READY, Feedback::getState)
                .returns(queued, Feedback::getReplacesId);
        assertThat(feedback.findById(ofAnotherPractice).orElseThrow().getState())
                .isEqualTo(FeedbackState.READY);
        assertThat(prepare.get()).isEqualTo(receipt);
    }

    @Test
    void shouldKeepTheQueuedPieceOfANewerReviewWhenAnEarlierReviewFinishesLate() {
        UUID later = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO review SELECT (jsonb_populate_record(NULL::review, to_jsonb(v)
                  || jsonb_build_object('id', ?::text,
                        'ordered_at', v.ordered_at + interval '1 minute',
                        'created_at', v.created_at - interval '1 minute'))).*
                FROM review v WHERE v.id = ?
                """, later.toString(), reviewId);
        var rows = new TeamReviewRows(JdbcClient.create(jdbc));
        UUID queued = rows.feedback(later, supportingResult, "CONVERSATION", "READY", null, false);
        var late = conversationAboutThePractice(null);

        store.prepareAll(workspace.getId(), reviewId, List.of(late));

        assertThat(feedback.findById(queued).orElseThrow().getState()).isEqualTo(FeedbackState.READY);
        assertThat(feedback.findById(late.id()).orElseThrow().getReplacesId()).isNull();
    }

    @Test
    void shouldKeepEachQueuedConversationPieceOfTheSameReview() {
        var first = conversation(developerId);
        var second = conversationAboutThePractice(null);

        store.prepareAll(workspace.getId(), reviewId, List.of(first, second));

        assertThat(feedback.findAllById(List.of(first.id(), second.id())))
                .hasSize(2)
                .allMatch(row -> row.getState() == FeedbackState.READY && row.getReplacesId() == null);
    }

    /** A conversation piece that names its primary result, and the queued piece it replaces when there is one. */
    private FeedbackDraft conversationAboutThePractice(@Nullable UUID replaces) {
        UUID id = UUID.randomUUID();
        UUID copyId = FeedbackIds.copy(id, FeedbackCopyKind.CHAT_TURN, 0);
        return new FeedbackDraft(
                id,
                workspace.getId(),
                reviewId,
                itemId,
                developerId,
                FeedbackDestination.CONVERSATION,
                FeedbackState.READY,
                null,
                "Discuss the token boundary.",
                List.of(new FeedbackBasisInput(supportingResult.getId(), null, 0)),
                List.of(new FeedbackCopyInput(
                        copyId, FeedbackCopyKind.CHAT_TURN, 0, null, null, null, null, null, copyId.toString())),
                Map.of(),
                new FeedbackCompositionTrace(
                        List.of(new FeedbackCompositionTrace.CopySupport(
                                FeedbackCopyKind.CHAT_TURN, 0, support(supportingResult))),
                        List.of(),
                        replaces,
                        supportingResult.getId()),
                null);
    }

    @Test
    void shouldReadEveryJobReceiptBeforeLockingTheRecipientWhenPreparingTwoPieces() {
        long ws = workspace.getId();
        var job = reviewData.job(supportingResult);
        jdbc.update("UPDATE review_item SET job_id=? WHERE workspace_id=? AND review_id=?", job, ws, reviewId);
        var duringReads = new WriteObservation();
        var afterPreparation = new WriteObservation();
        doAnswer(call -> {
                    var found = call.callRealMethod();
                    duringReads.observe();
                    return found;
                })
                .when(historyCustody)
                .findEach(ws, List.of(job));

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            store.prepareAll(ws, reviewId, List.of(draft(false), conversation(developerId)));
            afterPreparation.observe();
        });

        assertThat(duringReads.calls).isEqualTo(2);
        assertThat(duringReads.identities).isPositive();
        assertThat(duringReads.problems).containsExactly("a transaction is active", "a transaction is active");
        assertThat(afterPreparation.problems)
                .contains("a transaction is active", "the account row is locked", "an identity lock is held");
    }

    @Test
    void shouldRecordThePeopleOfEachPieceOfAPackageOnItsOwn() {
        var first = new PersonCopyIdentity("GITHUB", "https://github.com", "71", null);
        var second = new PersonCopyIdentity("SLACK", "https://slack.com", "U72", "T1");
        var onWork = draft(false).withCopiedPeople(List.of(first));
        var conversation = conversation(developerId).withCopiedPeople(List.of(second, second));

        store.prepareAll(workspace.getId(), reviewId, List.of(onWork, conversation));
        // A replay finds the stored pieces, so it changes no record.
        store.prepareAll(workspace.getId(), reviewId, List.of(onWork.withCopiedPeople(List.of()), conversation));

        assertThat(copiedIdentities.recorded(workspace.getId(), List.of(onWork.id(), conversation.id())))
                .isEqualTo(Map.of(onWork.id(), List.of(first), conversation.id(), List.of(second)));
        assertThat(feedback.findAllById(List.of(onWork.id(), conversation.id())))
                .hasSize(2)
                .allMatch(Feedback::isCopiedIdentitiesRecorded);
    }

    @Test
    void shouldTellNobodysWordsFromPeopleThatAreNotKnown() {
        var nobody = draft(false).withCopiedPeople(List.of());
        var unknown = conversation(developerId);

        store.prepareAll(workspace.getId(), reviewId, List.of(nobody, unknown));

        assertThat(copiedIdentities.recorded(workspace.getId(), List.of(nobody.id(), unknown.id())))
                .isEmpty();
        assertThat(feedback.findById(nobody.id()).orElseThrow().isCopiedIdentitiesRecorded())
                .isTrue();
        assertThat(feedback.findById(unknown.id()).orElseThrow().isCopiedIdentitiesRecorded())
                .isFalse();
    }

    @Test
    void shouldKeepAnAcceptedPublicPackageWhenAPrivatePackageIsRefused() {
        var publicReceipt = store.prepareAll(workspace.getId(), reviewId, List.of(draft(false)));
        assertThatThrownBy(() -> store.prepareAll(workspace.getId(), reviewId, List.of(conversation(developerId + 1))))
                .isInstanceOf(RuntimeException.class);
        assertThat(feedback.findById(feedbackId)).isPresent();
        assertThat(store.prepareAll(workspace.getId(), reviewId, List.of(draft(false))))
                .isEqualTo(publicReceipt);
    }

    @Test
    void shouldRetainQuietWitnessesBesideRaisedFeedbackAndRejectChangedDecisionsOnReplay() {
        var quiet = negativeResult();
        var original = draft(false);
        var exact = new FeedbackCompositionTrace(
                List.of(new FeedbackCompositionTrace.CopySupport(
                        FeedbackCopyKind.SUMMARY,
                        0,
                        List.of(new FeedbackCompositionTrace.Support(supportingResult.getId(), null)))),
                List.of(new FeedbackCompositionTrace.QuietDecision(
                        List.of(new FeedbackCompositionTrace.Support(quiet.getId(), null)),
                        "ALREADY_SAID",
                        List.of("github:review-comment:7"))),
                null,
                null);
        var proposal = new FeedbackDraft(
                original.id(),
                original.workspaceId(),
                original.reviewId(),
                original.itemId(),
                original.developerId(),
                original.destination(),
                original.state(),
                original.stopReason(),
                original.body(),
                original.basis(),
                original.copies(),
                original.checks(),
                exact,
                null);
        store.prepareAll(workspace.getId(), reviewId, List.of(proposal));
        var retained = reviews.findById(reviewId)
                .orElseThrow()
                .getChecks()
                .path("feedbackComposition")
                .path(proposal.id().toString());
        assertThat(retained.path("withheld")
                        .required(0)
                        .path("witnessIds")
                        .required(0)
                        .asString())
                .isEqualTo("github:review-comment:7");
        var changed = new FeedbackDraft(
                original.id(),
                original.workspaceId(),
                original.reviewId(),
                original.itemId(),
                original.developerId(),
                original.destination(),
                original.state(),
                original.stopReason(),
                original.body(),
                original.basis(),
                original.copies(),
                original.checks(),
                new FeedbackCompositionTrace(exact.copies(), List.of(), null, null),
                null);
        assertThatThrownBy(() -> store.prepareAll(workspace.getId(), reviewId, List.of(changed)))
                .isInstanceOf(RuntimeException.class);
        assertThat(feedback.findById(proposal.id()).orElseThrow().getState()).isEqualTo(FeedbackState.READY);
    }

    @Test
    void shouldProjectTheReportedCardFieldsThroughPreparationIntoThePracticePageDto() throws IOException {
        var fixture = cardFixture();
        UUID proposal = preparedCard(fixture);
        var card = pageCards(workspace.getId()).stream()
                .filter(row -> row.id().equals(proposal))
                .findFirst()
                .orElseThrow();
        assertThat(card.headline())
                .isEqualTo(fixture.path("reported").path("title").asString());
        assertThat(card.body()).isEqualTo(fixture.path("reported").path("body").asString());
        assertThat(card.nextStep())
                .isEqualTo(fixture.path("reported").path("nextStep").asString());
    }

    @Test
    void shouldHideAReadCardWhileItsPracticeIsOnRequestAndShowItAgainAfterTheSwitchBack() throws IOException {
        UUID card = preparedCard(cardFixture());
        assertThat(ownCardIds()).contains(card);
        assertThat(feedback.findById(card).orElseThrow().getDeliveredAt()).isNotNull();

        practiceFeedbackMode("ON_REQUEST");
        assertThat(ownCardIds()).doesNotContain(card);

        practiceFeedbackMode("AUTOMATIC");
        assertThat(ownCardIds()).contains(card);
    }

    private JsonNode cardFixture() throws IOException {
        try (var input = Objects.requireNonNull(getClass().getResourceAsStream("/agent/composer-card.json"))) {
            return mapper.readTree(new String(input.readAllBytes(), StandardCharsets.UTF_8)
                    .replace(
                            "30000000-0000-4000-8000-000000000001",
                            supportingResult.getId().toString()));
        }
    }

    /** Prepares the fixture's card for the developer and lets the developer read the page. */
    private UUID preparedCard(JsonNode fixture) {
        var composed = mapper.treeToValue(fixture.path("prepared"), ComposedFeedback.class);
        var job = new ReviewJob();
        job.setId(UUID.randomUUID());
        job.setWorkspaceId(workspace.getId());
        job.setReviewId(reviewId);
        job.setInput(new ReviewJobInput(itemId, List.of()));
        var proposal = FeedbackDraftBuilder.build(
                        job,
                        new FeedbackPackage(
                                List.copyOf(Set.of(supportingResult.getId())),
                                List.of(composed),
                                false,
                                null,
                                null,
                                null),
                        List.of(snapshot(supportingResult)),
                        Set.of(),
                        List.of(),
                        Map.of())
                .getFirst();
        // Pattern eligibility has separate coverage. This seam exercises preparation and the visible card fields.
        when(pageRouter.supportsPattern(any(), anyList())).thenReturn(true);
        store.prepareAll(workspace.getId(), reviewId, List.of(proposal));
        when(currentDeveloper.currentDeveloperId()).thenReturn(Optional.of(developerId));
        when(resultVisibility.permitsShown(
                        eq(workspace.getId()), anyList(), eq(SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY)))
                .thenReturn(Set.of(supportingResult.getId()));
        return proposal.id();
    }

    /** The cards of the person's practice page that show the words of their feedback. */
    private List<PracticePageFeedbackDTO> pageCards(long workspaceId) {
        return page.getOwnPracticePageFeedback(workspaceId).stream()
                .filter(PracticePageFeedbackDTO.class::isInstance)
                .map(PracticePageFeedbackDTO.class::cast)
                .toList();
    }

    private List<UUID> ownCardIds() {
        return pageCards(workspace.getId()).stream().map(row -> row.id()).toList();
    }

    private void practiceFeedbackMode(String mode) {
        jdbc.update(
                "UPDATE practice SET feedback_mode = ? WHERE workspace_id = ? AND id = ?",
                mode,
                workspace.getId(),
                supportingResult.getPracticeId());
    }

    @Test
    void shouldProjectWhatPreparedPrivatePiecesDecideAndTheRoomTheirComposedIntentUses() {
        when(pageRouter.supportsPattern(any(), anyList())).thenReturn(true);
        var named = supportingResult;
        var grouped = negativeResult();
        var carded = negativeResult();
        var job = new ReviewJob();
        job.setId(UUID.randomUUID());
        job.setWorkspaceId(workspace.getId());
        job.setReviewId(reviewId);
        job.setInput(new ReviewJobInput(itemId, List.of()));
        var admitted = List.of(snapshot(named), snapshot(grouped), snapshot(carded));
        // One conversation rests on two practices; a composer's page withholding and a card follow.
        var conversation = new ComposedFeedback(
                FeedbackDestination.CONVERSATION,
                List.of(named.getId(), grouped.getId()),
                "Discuss the shared failure handling.",
                List.of(),
                null,
                new FeedbackCompositionTrace(
                        List.of(new FeedbackCompositionTrace.CopySupport(
                                FeedbackCopyKind.CHAT_TURN, 0, support(named, grouped))),
                        List.of(),
                        null,
                        null),
                null);
        var withheld = new ComposedFeedback(
                FeedbackDestination.PRACTICE_PAGE,
                List.of(grouped.getId()),
                null,
                List.of(),
                FeedbackStopReason.COMPOSER_WITHHELD,
                new FeedbackCompositionTrace(
                        List.of(),
                        List.of(new FeedbackCompositionTrace.QuietDecision(support(grouped), "BELOW_BAR", List.of())),
                        null,
                        null),
                null);
        var card = new ComposedFeedback(
                FeedbackDestination.PRACTICE_PAGE,
                List.of(carded.getId()),
                null,
                List.of(),
                null,
                new FeedbackCompositionTrace(
                        List.of(new FeedbackCompositionTrace.CopySupport(FeedbackCopyKind.SUMMARY, 0, support(carded))),
                        List.of(),
                        null,
                        null),
                new ComposedFeedback.Page(
                        "Keep failure context",
                        "Failures lose their context across these changes.",
                        "Check that the context reaches the caller."));
        var drafts = FeedbackDraftBuilder.build(
                job,
                new FeedbackPackage(
                        List.of(named.getId(), grouped.getId(), carded.getId()),
                        List.of(conversation, withheld, card),
                        false,
                        null,
                        null,
                        null),
                admitted,
                Set.of(),
                List.of(),
                Map.of());
        for (var draft : drafts) store.prepareAll(workspace.getId(), reviewId, List.of(draft));
        // The server withholds the card after it was composed to be delivered; its room stays used.
        var cardId = drafts.getLast().id();
        store.withhold(feedback.findById(cardId).orElseThrow(), FeedbackStopReason.RESULT_MARKED_INCORRECT);
        assertThat(feedback.findById(cardId).orElseThrow().getState()).isEqualTo(FeedbackState.WITHHELD);
        var everything = List.of(named.getId(), grouped.getId(), carded.getId());

        var progress = store.privateProgress(workspace.getId(), reviewId, developerId, everything);
        assertThat(progress.decidedResultIds()).containsExactlyInAnyOrderElementsOf(everything);
        assertThat(progress.practicePageDeliveries()).isEqualTo(1);
        assertThat(progress.conversationDeliveries()).isEqualTo(1);

        // An exact replay changes nothing; a changed piece under the same identity is refused.
        store.prepareAll(workspace.getId(), reviewId, List.of(drafts.getFirst()));
        var changed = drafts.getFirst();
        assertThatThrownBy(() -> store.prepareAll(
                        workspace.getId(),
                        reviewId,
                        List.of(new FeedbackDraft(
                                changed.id(),
                                changed.workspaceId(),
                                changed.reviewId(),
                                changed.itemId(),
                                changed.developerId(),
                                changed.destination(),
                                changed.state(),
                                changed.stopReason(),
                                "Different words for the same piece.",
                                changed.basis(),
                                changed.copies(),
                                changed.checks(),
                                changed.composition(),
                                changed.page()))))
                .isInstanceOf(RuntimeException.class);
        assertThat(store.privateProgress(workspace.getId(), reviewId, developerId, everything))
                .isEqualTo(progress);

        // Only the admitted results asked about count, and only for this review's developer.
        var withoutCard = store.privateProgress(
                workspace.getId(), reviewId, developerId, List.of(named.getId(), grouped.getId()));
        assertThat(withoutCard.decidedResultIds()).containsExactlyInAnyOrder(named.getId(), grouped.getId());
        assertThat(withoutCard.practicePageDeliveries()).isZero();
        assertThat(withoutCard.conversationDeliveries()).isEqualTo(1);
        assertThat(store.privateProgress(workspace.getId(), reviewId, developerId + 1, everything))
                .isEqualTo(PrivateFeedbackProgress.NONE);
        assertThat(store.privateProgress(workspace.getId(), UUID.randomUUID(), developerId, everything))
                .isEqualTo(PrivateFeedbackProgress.NONE);
    }

    /**
     * Label mapping only: visibility, the current developer and pattern support are controlled as in the card
     * projection test above, so this proves what the page names the work, not who may read it.
     */
    @Test
    void shouldNameTheCardEvidenceByTheProvidersOwnLabelAndFallBackToTheKindsDisplayName() {
        when(pageRouter.supportsPattern(any(), anyList())).thenReturn(true);
        var job = new ReviewJob();
        job.setId(UUID.randomUUID());
        job.setWorkspaceId(workspace.getId());
        job.setReviewId(reviewId);
        job.setInput(new ReviewJobInput(itemId, List.of()));
        var composed = new ComposedFeedback(
                FeedbackDestination.PRACTICE_PAGE,
                List.of(supportingResult.getId()),
                null,
                List.of(),
                null,
                new FeedbackCompositionTrace(
                        List.of(new FeedbackCompositionTrace.CopySupport(
                                FeedbackCopyKind.SUMMARY, 0, support(supportingResult))),
                        List.of(),
                        null,
                        null),
                new ComposedFeedback.Page(
                        "Cover the failure case",
                        "The failure case has no test.",
                        "Add a test that reaches the failure case."));
        var draft = FeedbackDraftBuilder.build(
                        job,
                        new FeedbackPackage(
                                List.of(supportingResult.getId()), List.of(composed), false, null, null, null),
                        List.of(snapshot(supportingResult)),
                        Set.of(),
                        List.of(),
                        Map.of())
                .getFirst();
        store.prepareAll(workspace.getId(), reviewId, List.of(draft));
        when(currentDeveloper.currentDeveloperId()).thenReturn(Optional.of(developerId));
        when(resultVisibility.permitsShown(
                        eq(workspace.getId()), anyList(), eq(SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY)))
                .thenReturn(Set.of(supportingResult.getId()));

        // The provider's own name for the work, never the kind's noun shared by every pull request.
        String url = "https://github.com/ls1intum/hephaestus/pull/21";
        when(itemLabels.labels(eq(workspace.getId()), anyCollection()))
                .thenReturn(Map.of(
                        itemId,
                        new ItemLabel(
                                itemId,
                                "#21",
                                "Explain the change",
                                "pull request",
                                21,
                                "ls1intum/hephaestus",
                                url,
                                IntegrationKind.GITHUB)));
        var named = evidenceItem(draft.id());
        assertThat(named.label()).isEqualTo("#21");
        assertThat(named.title()).isEqualTo("Explain the change");
        assertThat(named.url()).isEqualTo(url);
        assertThat(named.provider()).isEqualTo(IntegrationKind.GITHUB);
        assertThat(named.removedAt()).isNull();

        // Removed work may keep its name while its address is gone; the removal stays on the reference.
        jdbc.update(
                "UPDATE item SET removed_at=? WHERE workspace_id=? AND id=?",
                Timestamp.from(AT.plusSeconds(60)),
                workspace.getId(),
                itemId);
        when(itemLabels.labels(eq(workspace.getId()), anyCollection()))
                .thenReturn(Map.of(
                        itemId,
                        new ItemLabel(
                                itemId,
                                "#21",
                                "Explain the change",
                                "pull request",
                                21,
                                "ls1intum/hephaestus",
                                null,
                                IntegrationKind.GITHUB)));
        var removed = evidenceItem(draft.id());
        assertThat(removed.label()).isEqualTo("#21");
        assertThat(removed.url()).isNull();
        assertThat(removed.removedAt()).isEqualTo(AT.plusSeconds(60));

        // With no label at all, the kind's human name stands in, and nothing about the provider is invented.
        when(itemLabels.labels(eq(workspace.getId()), anyCollection())).thenReturn(Map.of());
        var unnamed = evidenceItem(draft.id());
        assertThat(unnamed.label()).isEqualTo("Pull or merge request");
        assertThat(unnamed.kind()).isEqualTo("scm.pull_request");
        assertThat(unnamed.provider()).isNull();
        assertThat(unnamed.title()).isNull();
        assertThat(unnamed.url()).isNull();
    }

    private ItemRefDTO evidenceItem(UUID feedbackId) {
        var card = pageCards(workspace.getId()).stream()
                .filter(row -> row.id().equals(feedbackId))
                .findFirst()
                .orElseThrow();
        assertThat(card.evidence()).hasSize(1);
        return card.evidence().getFirst().item();
    }

    private AdmittedResultSnapshot snapshot(Result result) {
        return ReviewIntegrationData.admitted(result, developerId);
    }

    private static List<FeedbackCompositionTrace.Support> support(Result... results) {
        return Arrays.stream(results)
                .map(result -> new FeedbackCompositionTrace.Support(result.getId(), null))
                .toList();
    }

    /** A running first attempt of a Hephaestus turn in the developer's main conversation. */
    private UUID runningTurn(long developer) {
        UUID conversationId = UUID.randomUUID(), turnId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO conversation(id,workspace_id,account_id,created_at,last_activity_at)"
                        + " VALUES (?,?,?,now(),now())",
                conversationId,
                workspace.getId(),
                developer);
        UUID run = UUID.randomUUID();
        jdbc.update(ConversationTurnRunRows.insert(run, workspace.getId(), conversationId, "RUNNING", 1));
        jdbc.update(
                "INSERT INTO conversation_turn(id,workspace_id,conversation_id,account_id,request_id,status,surface,"
                        + "attempt,run_id,started_at,created_at) VALUES (?,?,?,?,?,'RUNNING','APP',1,?,now(),now())",
                turnId,
                workspace.getId(),
                conversationId,
                developer,
                turnId.toString(),
                run);
        return turnId;
    }

    private FeedbackDraft conversation(long developer) {
        UUID id = FeedbackIds.conversation(workspace.getId(), reviewId, developer, List.of(supportingResult.getId()));
        UUID copyId = FeedbackIds.copy(id, FeedbackCopyKind.CHAT_TURN, 0);
        return new FeedbackDraft(
                id,
                workspace.getId(),
                reviewId,
                itemId,
                developer,
                FeedbackDestination.CONVERSATION,
                FeedbackState.READY,
                null,
                "Discuss a focused regression test.",
                List.of(new FeedbackBasisInput(supportingResult.getId(), null, 0)),
                List.of(new FeedbackCopyInput(
                        copyId, FeedbackCopyKind.CHAT_TURN, 0, null, null, null, null, null, copyId.toString())),
                Map.of(),
                null,
                null);
    }
}
