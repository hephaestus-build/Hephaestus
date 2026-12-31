package de.tum.cit.aet.hephaestus.work.scm.domain.capture;

import static de.tum.cit.aet.hephaestus.work.scm.SharedStoredWorkFixtures.holds;
import static de.tum.cit.aet.hephaestus.work.scm.SharedStoredWorkFixtures.over;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.agentruns.runtime.ProvenanceDigest;
import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.practices.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.reviews.context.JobFolderIndexBuilder;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.context.PreparedEvidence;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCompleteness;
import de.tum.cit.aet.hephaestus.work.evidence.SourceContentState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.capture.LeftOutWords;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewthread.PullRequestReviewThread;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewthread.PullRequestReviewThreadRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.DeliveredPullRequestCommentLookup;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.core.exc.StreamWriteException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class ReviewThreadContentSourceTest extends BaseUnitTest {

    private static final String FILE_KEY = "context/review_threads.json";
    private static final Long PR_ID = 456L;
    private static final long GITHUB = 1L;
    private static final long GITLAB = 2L;

    private final ObjectMapper objectMapper = new ObjectMapper();

    private final AtomicLong ids = new AtomicLong(1000);

    @Mock
    private PullRequestRepository pullRequestRepository;

    @Mock
    private PullRequestReviewThreadRepository threadRepository;

    @Mock
    private PullRequestReviewRepository reviewRepository;

    @Mock
    private DeliveredPullRequestCommentLookup deliveredComments;

    @Mock
    private IdentityProviderLookup providerLookup;

    private ReviewThreadContentSource provider;

    @BeforeEach
    void setUp() {
        var pull = new PullRequest();
        pull.setDiscussionReadWhole(true);
        provider = new ReviewThreadContentSource(
                objectMapper,
                over(pullRequestRepository, threadRepository, reviewRepository, providerLookup),
                deliveredComments);
        lenient()
                .when(deliveredComments.findForPullRequest(anyLong(), anyLong(), any()))
                .thenReturn(new DeliveredPullRequestCommentLookup.CommentIds(Set.of(), Set.of(), Set.of()));
        holds(pullRequestRepository, PR_ID, pull);
        for (var type : List.of(IdentityProviderType.GITHUB, IdentityProviderType.GITLAB)) {
            long id = type == IdentityProviderType.GITHUB ? GITHUB : GITLAB;
            lenient()
                    .when(providerLookup.findById(id))
                    .thenReturn(Optional.of(new IdentityProviderLookup.Provider(id, type, "https://scm.example")));
        }
        lenient()
                .when(threadRepository.findRecentIdsByPullRequestId(any(), any()))
                .thenReturn(List.of());
        lenient()
                .when(reviewRepository.findRecentByPullRequestIdWithAuthor(any(), anyBoolean(), any(), any()))
                .thenReturn(List.of());
    }

    private ObjectNode metadataWithPr() {
        ObjectNode metadata = objectMapper.createObjectNode();
        metadata.put("repository_id", 123L);
        metadata.put("pull_request_id", PR_ID);
        return metadata;
    }

    private ScmCaptureContext request(ObjectNode metadata) {
        return ScmCaptureFixtures.context(metadata, 1L, false);
    }

    private User user(String login) {
        User u = new User();
        u.setLogin(login);
        return u;
    }

    private PullRequestReview review(PullRequestReview.State state, String author, Instant submittedAt) {
        PullRequestReview r = new PullRequestReview();
        r.setId(ids.incrementAndGet());
        r.setNativeId(r.getId());
        r.setProviderId(GITHUB);
        r.setPullRequest(pull());
        r.setState(state);
        r.setAuthor(user(author));
        r.setSubmittedAt(submittedAt);
        return r;
    }

    private PullRequestReviewThread thread(
            PullRequestReviewThread.State state, String path, Integer line, @Nullable User resolvedBy) {
        PullRequestReviewThread t = new PullRequestReviewThread();
        t.setState(state);
        t.setPath(path);
        t.setLine(line);
        t.setResolvedBy(resolvedBy);
        t.setComments(Set.of(comment("reviewer", "Check this line.")));
        return t;
    }

    private static PullRequest pull() {
        var pull = new PullRequest();
        pull.setId(PR_ID);
        return pull;
    }

    private PullRequestReviewComment comment(@Nullable String login, String body) {
        var c = new PullRequestReviewComment();
        c.setNativeId(ids.incrementAndGet());
        c.setProviderId(GITHUB);
        c.setBody(body);
        c.setReview(review(PullRequestReview.State.COMMENTED, "reviewer", Instant.EPOCH));
        if (login != null) {
            c.setAuthor(user(login));
        }
        return c;
    }

    private void stubThreads(List<PullRequestReviewThread> threads) {
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < threads.size(); i++) {
            long id = i + 1L;
            ReflectionTestUtils.setField(threads.get(i), "id", id);
            ids.add(id);
        }
        List<Long> boundedIds = ids;
        when(threadRepository.findRecentIdsByPullRequestId(any(), any())).thenReturn(boundedIds);
        when(threadRepository.findAllByIdWithResolvedBy(any())).thenAnswer(invocation -> {
            List<Long> requested = invocation.getArgument(0);
            return threads.stream()
                    .filter(thread -> requested.contains(thread.getId()))
                    .toList();
        });
    }

    @Test
    void capturedReviewerIdentityRequiresBothOriginalReviewAndSubject() throws Exception {
        var target = review(PullRequestReview.State.COMMENTED, "reviewer", Instant.parse("2025-06-01T12:00:00Z"));
        ReflectionTestUtils.setField(target, "id", 31L);
        var author = Objects.requireNonNull(target.getAuthor());
        ReflectionTestUtils.setField(author, "id", 32L);
        author.setNativeId(33L);
        when(reviewRepository.findRecentByPullRequestIdWithAuthor(any(), anyBoolean(), any(), any()))
                .thenReturn(List.of(target));
        var metadata = metadataWithPr();
        metadata.put("subject_role", "REVIEWER");
        metadata.put("review_id", 31L);
        metadata.put("about_user_id", 32L);
        JsonNode matched = objectMapper.readTree(provider.capture(request(metadata), provider.sourceKinds())
                .files()
                .get(FILE_KEY));
        assertThat(matched.path("reviewRecipient").path("authorId").asLong()).isEqualTo(33L);
        assertThat(matched.path("reviewRecipient").path("author").asString()).isEqualTo("reviewer");
        assertThat(matched.path("reviewDecisions")).isEmpty();
        metadata.put("about_user_id", 99L);
        JsonNode wrongSubject = objectMapper.readTree(provider.capture(request(metadata), provider.sourceKinds())
                .files()
                .get(FILE_KEY));
        assertThat(wrongSubject.has("reviewRecipient")).isFalse();
        metadata.put("about_user_id", 32L);
        metadata.put("review_id", 99L);
        JsonNode wrongReview = objectMapper.readTree(provider.capture(request(metadata), provider.sourceKinds())
                .files()
                .get(FILE_KEY));
        assertThat(wrongReview.has("reviewRecipient")).isFalse();
        metadata.put("review_id", 31L);
        metadata.remove("subject_role");
        JsonNode authorReview = objectMapper.readTree(provider.capture(request(metadata), provider.sourceKinds())
                .files()
                .get(FILE_KEY));
        assertThat(authorReview.has("reviewRecipient")).isFalse();
    }

    @Test
    void shouldReportAPartialCaptureWhenTheDiscussionWasNotReadWhole() {
        holds(pullRequestRepository, PR_ID, new PullRequest());

        var contribution = provider.capture(request(metadataWithPr()), Set.of(ReviewThreadContentSource.KIND));

        assertThat(contribution.completeness())
                .containsEntry(ReviewThreadContentSource.KIND, SourceCompleteness.PARTIAL);
        assertThat(contribution.captureLimitations().get(ReviewThreadContentSource.KIND))
                .containsExactly(ScmCapturedWork.DISCUSSION_NOT_READ_WHOLE);
    }

    /** Stored threads that Hephaestus cannot write as a record read the same on every attempt: no retry passes. */
    @Test
    void shouldRefuseThreadsThatCannotBeWrittenAsAnInvalidStoredRecord() {
        var failing = spy(objectMapper);
        doThrow(StreamWriteException.class).when(failing).createArrayNode();
        var source = new ReviewThreadContentSource(
                failing,
                over(pullRequestRepository, threadRepository, reviewRepository, providerLookup),
                deliveredComments);

        assertThatThrownBy(() -> source.capture(request(metadataWithPr()), Set.of(ReviewThreadContentSource.KIND)))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.STORED_RECORD_INVALID));
    }

    @Test
    void shouldReportAWholeCaptureAfterAWholeProviderRead() {
        var contribution = provider.capture(request(metadataWithPr()), Set.of(ReviewThreadContentSource.KIND));

        assertThat(contribution.completeness())
                .containsEntry(ReviewThreadContentSource.KIND, SourceCompleteness.COMPLETE);
    }

    @Test
    void shouldNameTheReviewerAndTheirDecisionForEachBundledReviewerPractice() {
        String words = "Please cover the empty list before merging.";
        var target =
                review(PullRequestReview.State.CHANGES_REQUESTED, "reviewer", Instant.parse("2025-06-01T12:00:00Z"));
        target.setBody(words);
        ReflectionTestUtils.setField(target, "id", 31L);
        var author = Objects.requireNonNull(target.getAuthor());
        ReflectionTestUtils.setField(author, "id", 32L);
        author.setNativeId(33L);
        when(reviewRepository.findRecentByPullRequestIdWithAuthor(any(), anyBoolean(), any(), any()))
                .thenReturn(List.of(target));
        var metadata = metadataWithPr();
        metadata.put("subject_role", "REVIEWER");
        metadata.put("review_id", 31L);
        metadata.put("about_user_id", 32L);
        var reviewItem = request(metadata);

        var reviewerPractices = ScmCaptureFixtures.bundledPractices().values().stream()
                .filter(practice -> practice.definition().about() == AboutRole.REVIEWER)
                .toList();
        var mapper = JsonMapper.builder().build();
        var exporter = new JobFolderIndexBuilder(new ClasspathSourceCatalogRegistry(mapper), mapper, Clock.systemUTC());
        assertThat(provider.sourceKinds()).containsExactly(ReviewThreadContentSource.KIND);

        assertThat(reviewerPractices).hasSize(3).allSatisfy(practice -> {
            assertThat(practice.kind()).isEqualTo(reviewItem.pinned().item().kind());
            var reads = practice.definition().reads().sources();
            assertThat(reads).anySatisfy(read -> {
                assertThat(read.source()).isEqualTo(ReviewThreadContentSource.KIND);
                assertThat(read.need()).isEqualTo(ReadNeed.COMPLETE);
            });
            var selected = reads.stream().map(read -> read.source()).collect(Collectors.toSet());
            JsonNode threads = objectMapper.readTree(
                    provider.capture(reviewItem, selected).files().get(FILE_KEY));
            assertThat(threads.path("reviewRecipient").path("author").asString())
                    .isEqualTo("reviewer");
            assertThat(threads.path("reviewRecipient").path("authorId").asLong())
                    .isEqualTo(33L);
            assertThat(threads.path("reviewDecisions")).singleElement().satisfies(decision -> {
                assertThat(decision.path("author").asString()).isEqualTo("reviewer");
                assertThat(decision.path("state").asString()).isEqualTo("CHANGES_REQUESTED");
                assertThat(decision.path("body").asString()).isEqualTo(target.getBody());
            });

            try (var prepared = exporter.build(
                    reviewItem.pinned().item().kind(),
                    Map.of(
                            ReviewThreadContentSource.KIND,
                            provider.capture(reviewItem, Set.of(ReviewThreadContentSource.KIND))))) {
                JsonNode exported =
                        mapper.readTree(Objects.requireNonNull(prepared.files().get(FILE_KEY)));
                assertThat(exported.path("reviewRecipient").path("author").asString())
                        .isEqualTo("reviewer");
                assertThat(exported.path("reviewRecipient").path("authorId").asLong())
                        .isEqualTo(33L);
                assertThat(exported.path("reviewDecisions")).singleElement().satisfies(decision -> {
                    assertThat(decision.path("author").asString()).isEqualTo("reviewer");
                    assertThat(decision.path("state").asString()).isEqualTo("CHANGES_REQUESTED");
                });
                assertExported(
                        mapper,
                        prepared,
                        reviewItem.pinned().item().kind(),
                        ReviewThreadContentSource.KIND,
                        FILE_KEY,
                        FILE_KEY + "#/reviewDecisions/0/body",
                        words);
            }
        });
    }

    /** Reads the exported manifest back and binds one source's file and quoted words to their staged bytes. */
    private static void assertExported(
            JsonMapper mapper,
            PreparedEvidence prepared,
            ItemKind item,
            SourceKind source,
            String file,
            String citation,
            String words) {
        JsonNode manifest =
                mapper.readTree(Objects.requireNonNull(prepared.files().get(SandboxLayout.MANIFEST_PATH)));
        assertThat(manifest.path("itemKind").asString()).isEqualTo(item.value());
        assertThat(manifest.path("sources")).singleElement().satisfies(captured -> {
            assertThat(captured.path("kind").asString()).isEqualTo(source.value());
            assertThat(captured.path("state").path("availability").asString()).isEqualTo("AVAILABLE");
            assertThat(captured.path("state").path("completeness").asString()).isEqualTo("COMPLETE");
            assertThat(captured.path("state").path("content").asString()).isEqualTo("NON_EMPTY");
        });
        byte[] exported = Objects.requireNonNull(prepared.files().get(file));
        assertThat(manifest.path("files")).anySatisfy(entry -> {
            assertThat(entry.path("kind").asString()).isEqualTo(source.value());
            assertThat(entry.path("file").path("path").asString()).isEqualTo(file);
            assertThat(entry.path("file").path("sha256").asString()).isEqualTo(ProvenanceDigest.sha256Hex(exported));
        });
        assertThat(manifest.path("citableTexts")).anySatisfy(text -> {
            assertThat(text.path("source").asString()).isEqualTo(source.value());
            assertThat(text.path("path").asString()).isEqualTo(citation);
            String staged = text.path("stagedPath").asString();
            assertThat(prepared.files()).containsKey(staged);
            byte[] quoted = Objects.requireNonNull(prepared.files().get(staged));
            assertThat(new String(quoted, StandardCharsets.UTF_8)).isEqualTo(words);
            assertThat(text.path("sha256").asString()).isEqualTo(ProvenanceDigest.sha256Hex(quoted));
        });
    }

    @Test
    void shouldOmitAnOpenThreadWhenAllItsCommentsWereDeleted() throws Exception {
        var empty = thread(PullRequestReviewThread.State.UNRESOLVED, "README.md", 1, null);
        empty.setComments(Set.of());
        stubThreads(List.of(empty));

        var captured = provider.capture(request(metadataWithPr()), provider.sourceKinds());

        assertThat(objectMapper.readTree(captured.files().get(FILE_KEY)).get("threads"))
                .isEmpty();
        assertThat(captured.contentStates()).containsEntry(ReviewThreadContentSource.KIND, SourceContentState.EMPTY);
    }

    @Test
    void shouldKeepOnlyThreadsWithDiscussionWhenReviewCommandsArePresent() throws Exception {
        var commandOnly = thread(PullRequestReviewThread.State.UNRESOLVED, "README.md", 1, null);
        var answer = comment(null, "Already running.");
        answer.setNativeId(89L);
        commandOnly.setComments(Set.of(comment("reviewer", "/hephaestus review"), answer));
        var anotherAnswer = comment(null, "Nothing to post.");
        anotherAnswer.setNativeId(90L);
        when(deliveredComments.findForPullRequest(1L, PR_ID, ScmItemEvents.PULL_REQUEST))
                .thenReturn(new DeliveredPullRequestCommentLookup.CommentIds(
                        Set.of(), Set.of(89L, 90L), Set.of(), Set.of()));
        var withDiscussion = thread(PullRequestReviewThread.State.UNRESOLVED, "README.md", 2, null);
        withDiscussion.setComments(Set.of(
                comment("reviewer", "/hephaestus review"),
                comment("reviewer", "/hephaestus review please"),
                anotherAnswer));
        stubThreads(List.of(commandOnly, withDiscussion));

        var captured = provider.capture(request(metadataWithPr()), provider.sourceKinds());

        var threads = objectMapper.readTree(captured.files().get(FILE_KEY)).path("threads");
        assertThat(threads).hasSize(1);
        assertThat(threads.get(0).path("line").asInt()).isEqualTo(2);
    }

    @Test
    void contribute_noThreadsNoReviews_writesCanonicalEmptyState() throws Exception {
        var captured = provider.capture(request(metadataWithPr()), provider.sourceKinds());

        JsonNode out = objectMapper.readTree(captured.files().get(FILE_KEY));
        assertThat(out.propertyNames())
                .containsExactlyInAnyOrder("threads", "reviewDecisions", "decisionHistoryComplete", "truncated");
        assertThat(out.get("decisionHistoryComplete").asBoolean())
                .as("current decisions are no history, however whole the list is")
                .isFalse();
        assertThat(out.get("threads")).isEmpty();
        assertThat(out.get("reviewDecisions")).isEmpty();
        assertThat(out.get("truncated").asBoolean()).isFalse();
        assertThat(captured.contentStates()).containsValue(SourceContentState.EMPTY);
        assertThat(captured.completeness()).containsValue(SourceCompleteness.COMPLETE);
    }

    @Test
    void shouldLeaveHephaestusOwnPostedReviewOutOfTheDecisions() throws Exception {
        PullRequestReview posted =
                review(PullRequestReview.State.COMMENTED, "hephaestus", Instant.parse("2025-06-01T10:00:00Z"));
        posted.setNativeId(87L);
        posted.setBody("Edited feedback without a marker.");
        when(deliveredComments.findForPullRequest(1L, PR_ID, ScmItemEvents.PULL_REQUEST))
                .thenReturn(new DeliveredPullRequestCommentLookup.CommentIds(Set.of(), Set.of(), Set.of(87L)));
        when(reviewRepository.findRecentByPullRequestIdWithAuthor(any(), anyBoolean(), any(), any()))
                .thenReturn(List.of(posted));

        var files = provider.capture(request(metadataWithPr()), provider.sourceKinds())
                .files();

        assertThat(objectMapper.readTree(files.get(FILE_KEY)).path("reviewDecisions"))
                .isEmpty();
    }

    @Test
    void shouldKeepAMarkerQuotedInAHumanReviewWhenNoDeliveryReceiptNamesIt() throws Exception {
        var human = review(PullRequestReview.State.COMMENTED, "reviewer", Instant.parse("2025-06-01T10:00:00Z"));
        human.setNativeId(89L);
        human.setBody("The comment contains <!-- hephaestus-diff-note --> as an example.");
        when(reviewRepository.findRecentByPullRequestIdWithAuthor(any(), anyBoolean(), any(), any()))
                .thenReturn(List.of(human));
        var captured = provider.capture(request(metadataWithPr()), provider.sourceKinds());
        var decisions = objectMapper.readTree(captured.files().get(FILE_KEY)).path("reviewDecisions");
        assertThat(decisions).hasSize(1);
        assertThat(decisions.get(0).path("body").asString()).isEqualTo(human.getBody());
        assertThat(decisions.get(0).path("quotesHephaestusMarker").asBoolean()).isTrue();
    }

    @Test
    void shouldIdentifyOnlyAKnownApprovalWhenTheProviderReportsADismissal() {
        var submitted = Instant.parse("2025-06-01T10:00:00Z");
        var recorded = review(PullRequestReview.State.DISMISSED, "reviewer", submitted);
        recorded.setUpdatedAt(submitted.plusSeconds(60));
        when(reviewRepository.findRecentByPullRequestIdWithAuthor(any(), anyBoolean(), any(), any()))
                .thenReturn(List.of(recorded));

        var github = provider.capture(request(metadataWithPr()), provider.sourceKinds());
        recorded.setProviderId(GITLAB);
        var gitlab = provider.capture(
                ScmCaptureFixtures.context(metadataWithPr(), 1L, false, IntegrationKind.GITLAB),
                provider.sourceKinds());
        assertThat(objectMapper
                        .readTree(github.files().get(FILE_KEY))
                        .at("/reviewDecisions/0/state")
                        .asString())
                .isEqualTo("DISMISSED");
        var decision = objectMapper.readTree(gitlab.files().get(FILE_KEY)).at("/reviewDecisions/0");
        assertThat(decision.path("state").asString()).isEqualTo("APPROVED");
        assertThat(decision.path("dismissed").asBoolean()).isTrue();
        assertThat(decision.path("submittedAt").asString()).isEqualTo(submitted.toString());
        assertThat(decision.has("dismissedAt")).isFalse();
    }

    @Test
    void contribute_changesRequestedReview_emittedAsRawDecisionRow() throws Exception {
        PullRequestReview recorded =
                review(PullRequestReview.State.CHANGES_REQUESTED, "reviewer-a", Instant.parse("2025-06-01T10:00:00Z"));
        recorded.setNativeId(71L);
        Objects.requireNonNull(recorded.getAuthor()).setNativeId(72L);
        recorded.setCommitId("original-reviewed-head");
        recorded.setUpdatedAt(Instant.parse("2025-06-01T10:30:00Z"));
        when(reviewRepository.findRecentByPullRequestIdWithAuthor(any(), anyBoolean(), any(), any()))
                .thenReturn(List.of(recorded));

        Map<String, byte[]> files = new HashMap<>();
        files.putAll(provider.capture(request(metadataWithPr()), provider.sourceKinds())
                .files());

        assertThat(files).containsKey(FILE_KEY);
        JsonNode out = objectMapper.readTree(files.get(FILE_KEY));
        JsonNode decision = out.get("reviewDecisions").get(0);
        assertThat(decision.propertyNames())
                .containsExactlyInAnyOrder(
                        "state", "author", "submittedAt", "nativeId", "authorId", "commitId", "updatedAt");
        assertThat(decision.path("nativeId").asLong()).isEqualTo(71L);
        assertThat(decision.path("authorId").asLong()).isEqualTo(72L);
        assertThat(decision.path("commitId").asString()).isEqualTo("original-reviewed-head");
        assertThat(decision.path("updatedAt").asString()).isEqualTo("2025-06-01T10:30:00Z");
        assertThat(decision.get("state").asString()).isEqualTo("CHANGES_REQUESTED");
        assertThat(decision.get("author").asString()).isEqualTo("reviewer-a");
        // submittedAt is emitted raw so the agent (not this connector) can compute supersession.
        assertThat(decision.get("submittedAt").asString()).isEqualTo("2025-06-01T10:00:00Z");
    }

    @Test
    void shouldNameNobodyOnARefusingReviewersDecisionThatHasNoBody() throws Exception {
        PullRequestReview refused =
                review(PullRequestReview.State.APPROVED, "refusing", Instant.parse("2025-06-01T10:00:00Z"));
        Objects.requireNonNull(refused.getAuthor()).setId(22L);
        when(reviewRepository.findRecentByPullRequestIdWithAuthor(any(), anyBoolean(), any(), any()))
                .thenReturn(List.of(refused));

        var captured =
                provider.capture(ScmCaptureFixtures.leavingOut(request(metadataWithPr()), 22L), provider.sourceKinds());

        JsonNode decision = objectMapper
                .readTree(captured.files().get(FILE_KEY))
                .path("reviewDecisions")
                .get(0);
        assertThat(decision.propertyNames()).containsExactly("state");
        // Who approved and when are left out, so no result may say that an approval came too late or never came.
        assertThat(captured.completeness()).containsEntry(ReviewThreadContentSource.KIND, SourceCompleteness.PARTIAL);
        assertThat(captured.captureLimitations())
                .containsEntry(ReviewThreadContentSource.KIND, List.of(LeftOutWords.LIMITATION));
    }

    @Test
    void shouldKeepARefusingReviewersDecisionWithoutTheirWordsAndName() throws Exception {
        PullRequestReview refused =
                review(PullRequestReview.State.CHANGES_REQUESTED, "refusing", Instant.parse("2025-06-01T10:00:00Z"));
        refused.setBody("The retry loses the cause.");
        Objects.requireNonNull(refused.getAuthor()).setId(22L);
        when(reviewRepository.findRecentByPullRequestIdWithAuthor(any(), anyBoolean(), any(), any()))
                .thenReturn(List.of(refused));

        var captured =
                provider.capture(ScmCaptureFixtures.leavingOut(request(metadataWithPr()), 22L), provider.sourceKinds());

        JsonNode decision = objectMapper
                .readTree(captured.files().get(FILE_KEY))
                .path("reviewDecisions")
                .get(0);
        assertThat(decision.path("state").asString()).isEqualTo("CHANGES_REQUESTED");
        assertThat(decision.path("body").asString()).isEqualTo(LeftOutWords.MARKER);
        assertThat(decision.propertyNames()).containsExactlyInAnyOrder("state", "body");
        assertThat(captured.completeness()).containsEntry(ReviewThreadContentSource.KIND, SourceCompleteness.PARTIAL);
        assertThat(captured.captureLimitations())
                .containsEntry(ReviewThreadContentSource.KIND, List.of(LeftOutWords.LIMITATION));
    }

    @Test
    void contribute_changesRequestedThenApproved_emitsBothRowsWithTimestamps() throws Exception {
        when(reviewRepository.findRecentByPullRequestIdWithAuthor(any(), anyBoolean(), any(), any()))
                .thenReturn(List.of(
                        review(
                                PullRequestReview.State.CHANGES_REQUESTED,
                                "reviewer-a",
                                Instant.parse("2025-06-01T10:00:00Z")),
                        review(PullRequestReview.State.APPROVED, "reviewer-a", Instant.parse("2025-06-01T12:00:00Z"))));

        Map<String, byte[]> files = new HashMap<>();
        files.putAll(provider.capture(request(metadataWithPr()), provider.sourceKinds())
                .files());

        JsonNode out = objectMapper.readTree(files.get(FILE_KEY));
        JsonNode decisions = out.get("reviewDecisions");
        assertThat(decisions).hasSize(2);
        assertThat(decisions.get(0).get("submittedAt").asString()).isEqualTo("2025-06-01T10:00:00Z");
        assertThat(decisions.get(1).get("state").asString()).isEqualTo("APPROVED");
        assertThat(decisions.get(1).get("submittedAt").asString()).isEqualTo("2025-06-01T12:00:00Z");
        // ELT contract: this connector must NOT pre-compute the supersession result — no derived
        // aggregate,
        // no per-row "effective"/"superseded" flag. Raw rows only; the agent judges.
        assertThat(out.has("changesRequestedUnaddressed")).isFalse();
        assertThat(decisions.get(0).has("superseded")).isFalse();
    }

    /** An erased reviewer's GitLab approval has no author: it is no one's decision, so the capture lists none (#6209). */
    @Test
    void shouldLeaveAnErasedReviewersGitLabApprovalOutOfTheDecisions() throws Exception {
        PullRequestReview erased =
                review(PullRequestReview.State.APPROVED, "gone", Instant.parse("2025-06-01T10:00:00Z"));
        erased.setId(41L);
        erased.setAuthor(null);
        PullRequestReview live =
                review(PullRequestReview.State.APPROVED, "reviewer-a", Instant.parse("2025-06-01T11:00:00Z"));
        live.setId(42L);
        when(reviewRepository.findRecentByPullRequestIdWithAuthor(any(), anyBoolean(), any(), any()))
                .thenReturn(List.of(erased, live));
        when(providerLookup.findIdsByType(IdentityProviderType.GITLAB)).thenReturn(List.of(7L));
        when(reviewRepository.findAuthorlessIds(List.of(41L), List.of(7L))).thenReturn(List.of(41L));

        Map<String, byte[]> files = new HashMap<>();
        files.putAll(provider.capture(request(metadataWithPr()), provider.sourceKinds())
                .files());

        JsonNode decisions = objectMapper.readTree(files.get(FILE_KEY)).get("reviewDecisions");
        assertThat(decisions)
                .singleElement()
                .satisfies(decision ->
                        assertThat(decision.path("author").asString()).isEqualTo("reviewer-a"));
    }

    @Test
    void shouldMarkADecisionBotWhenTheAdapterStoredItsAuthorAsOne() throws Exception {
        User token = user("project_7_bot_a1b2");
        token.setType(User.Type.BOT);
        PullRequestReview automated =
                review(PullRequestReview.State.APPROVED, "replaced", Instant.parse("2025-06-01T10:00:00Z"));
        automated.setAuthor(token);
        when(reviewRepository.findRecentByPullRequestIdWithAuthor(any(), anyBoolean(), any(), any()))
                .thenReturn(List.of(
                        review(PullRequestReview.State.APPROVED, "reviewer-a", Instant.parse("2025-06-01T11:00:00Z")),
                        automated));

        Map<String, byte[]> files = new HashMap<>();
        files.putAll(provider.capture(request(metadataWithPr()), provider.sourceKinds())
                .files());

        JsonNode decisions = objectMapper.readTree(files.get(FILE_KEY)).get("reviewDecisions");
        assertThat(decisions.get(0).get("bot").asBoolean()).isTrue();
        assertThat(decisions.get(1).has("bot")).isFalse();
    }

    @Test
    void shouldLeaveOutACommentedReviewWithNoBodyAndKeepOneThatSaysSomething() throws Exception {
        PullRequestReview batch =
                review(PullRequestReview.State.COMMENTED, "reviewer-a", Instant.parse("2025-06-01T10:00:00Z"));
        batch.setBody("");
        PullRequestReview synthetic =
                review(PullRequestReview.State.COMMENTED, "reviewer-b", Instant.parse("2025-06-01T11:00:00Z"));
        PullRequestReview worded =
                review(PullRequestReview.State.COMMENTED, "reviewer-c", Instant.parse("2025-06-01T12:00:00Z"));
        worded.setBody("Looks right overall; two questions inline.");
        PullRequestReview approval =
                review(PullRequestReview.State.APPROVED, "reviewer-a", Instant.parse("2025-06-01T13:00:00Z"));
        approval.setBody("LGTM, thanks for the tests.");
        when(reviewRepository.findRecentByPullRequestIdWithAuthor(any(), anyBoolean(), any(), any()))
                .thenReturn(List.of(approval, worded, synthetic, batch));

        Map<String, byte[]> files = new HashMap<>();
        files.putAll(provider.capture(request(metadataWithPr()), provider.sourceKinds())
                .files());

        JsonNode decisions = objectMapper.readTree(files.get(FILE_KEY)).get("reviewDecisions");
        assertThat(decisions).hasSize(2);
        assertThat(decisions.get(0).get("author").asString()).isEqualTo("reviewer-c");
        assertThat(decisions.get(0).get("body").asString()).isEqualTo("Looks right overall; two questions inline.");
        assertThat(decisions.get(1).get("state").asString()).isEqualTo("APPROVED");
        assertThat(decisions.get(1).get("body").asString()).isEqualTo("LGTM, thanks for the tests.");
    }

    @Test
    void contribute_hephaestusOwnThread_excludedFromThreads() throws Exception {
        // The provider mirror can lack the root relation; the receipt still identifies the delivered note.
        PullRequestReviewThread botThread = thread(PullRequestReviewThread.State.UNRESOLVED, "src/Foo.swift", 10, null);
        var posted = comment(null, "Edited note without a marker.");
        posted.setNativeId(88L);
        botThread.setComments(Set.of(posted));
        when(deliveredComments.findForPullRequest(1L, PR_ID, ScmItemEvents.PULL_REQUEST))
                .thenReturn(new DeliveredPullRequestCommentLookup.CommentIds(Set.of(), Set.of(88L), Set.of()));

        PullRequestReviewThread humanThread =
                thread(PullRequestReviewThread.State.UNRESOLVED, "src/Bar.swift", 5, null);
        humanThread.setComments(Set.of(comment("reviewer-a", "Quoted <!-- hephaestus-diff-note --> in my review.")));

        stubThreads(List.of(botThread, humanThread));

        Map<String, byte[]> files = new HashMap<>();
        files.putAll(provider.capture(request(metadataWithPr()), provider.sourceKinds())
                .files());

        JsonNode out = objectMapper.readTree(files.get(FILE_KEY));

        assertThat(out.get("threads")).hasSize(1);
        List<String> paths = new ArrayList<>();
        out.get("threads").forEach(node -> paths.add(node.get("path").asString()));
        assertThat(paths).containsExactly("src/Bar.swift").doesNotContain("src/Foo.swift");
    }

    @Test
    void shouldDateAThreadWhenTheProviderRecordedWhenItWasOpenedAndResolved() throws Exception {
        PullRequestReviewThread dated =
                thread(PullRequestReviewThread.State.RESOLVED, "src/Foo.swift", 12, user("reviewer-b"));
        dated.setCreatedAt(Instant.parse("2025-06-01T10:00:00Z"));
        dated.setResolvedAt(Instant.parse("2025-06-02T08:00:00Z"));
        stubThreads(List.of(dated, thread(PullRequestReviewThread.State.UNRESOLVED, "src/Bar.swift", 5, null)));

        Map<String, byte[]> files = new HashMap<>();
        files.putAll(provider.capture(request(metadataWithPr()), provider.sourceKinds())
                .files());

        JsonNode threads = objectMapper.readTree(files.get(FILE_KEY)).get("threads");
        assertThat(threads.get(0).get("createdAt").asString()).isEqualTo("2025-06-01T10:00:00Z");
        assertThat(threads.get(0).get("resolvedAt").asString()).isEqualTo("2025-06-02T08:00:00Z");
        assertThat(threads.get(1).has("createdAt")).isFalse();
        assertThat(threads.get(1).has("resolvedAt")).isFalse();
    }

    @Test
    void contribute_pendingReview_excludedFromDecisions() throws Exception {
        // A PENDING review is an unsubmitted draft ("only visible to the author") with no
        // submittedAt — it
        // must never reach the agent as a real decision, else it fabricates an outstanding-CHANGES
        // signal.
        when(reviewRepository.findRecentByPullRequestIdWithAuthor(any(), anyBoolean(), any(), any()))
                .thenReturn(List.of(
                        review(
                                PullRequestReview.State.PENDING,
                                "drafting-reviewer",
                                Instant.parse("2025-05-01T12:00:00Z")),
                        review(PullRequestReview.State.APPROVED, "reviewer-a", Instant.parse("2025-06-01T12:00:00Z"))));

        Map<String, byte[]> files = new HashMap<>();
        files.putAll(provider.capture(request(metadataWithPr()), provider.sourceKinds())
                .files());

        JsonNode out = objectMapper.readTree(files.get(FILE_KEY));
        JsonNode decisions = out.get("reviewDecisions");
        assertThat(decisions).hasSize(1);
        assertThat(decisions.get(0).get("state").asString()).isEqualTo("APPROVED");
    }

    @Test
    void contribute_unknownReview_excludedFromDecisions() throws Exception {
        // UNKNOWN is the unmapped forward-compat fallback — not a genuine submitted decision.
        when(reviewRepository.findRecentByPullRequestIdWithAuthor(any(), anyBoolean(), any(), any()))
                .thenReturn(List.of(
                        review(PullRequestReview.State.UNKNOWN, "reviewer-x", Instant.parse("2025-05-01T12:00:00Z"))));

        var captured = provider.capture(request(metadataWithPr()), provider.sourceKinds());

        JsonNode out = objectMapper.readTree(captured.files().get(FILE_KEY));
        assertThat(out.get("reviewDecisions")).isEmpty();
        assertThat(captured.contentStates()).containsValue(SourceContentState.EMPTY);
    }

    @Test
    void shouldPropagateProgrammingFailuresWithoutRecordingCaptureRefusals() {
        var failure = new NullPointerException("Invalid review mapping");
        when(reviewRepository.findRecentByPullRequestIdWithAuthor(any(), anyBoolean(), any(), any()))
                .thenThrow(failure);

        Map<String, byte[]> files = new HashMap<>();
        assertThatExceptionOfType(NullPointerException.class)
                .isThrownBy(() -> files.putAll(provider.capture(request(metadataWithPr()), provider.sourceKinds())
                        .files()))
                .isSameAs(failure);
        assertThat(files).doesNotContainKey(FILE_KEY);
    }
}
