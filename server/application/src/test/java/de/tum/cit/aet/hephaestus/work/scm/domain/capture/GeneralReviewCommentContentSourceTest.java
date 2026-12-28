package de.tum.cit.aet.hephaestus.work.scm.domain.capture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.SourceAbsenceReason;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCompleteness;
import de.tum.cit.aet.hephaestus.work.evidence.SourceContentState;
import de.tum.cit.aet.hephaestus.work.evidence.capture.LeftOutWords;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.DeliveredPullRequestCommentLookup;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.springframework.dao.DataAccessResourceFailureException;
import tools.jackson.core.exc.StreamWriteException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class GeneralReviewCommentContentSourceTest extends BaseUnitTest {

    private static final String FILE_KEY = "context/general_comments.json";
    private static final Long PR_ID = 456L;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Mock
    private IssueCommentRepository issueCommentRepository;

    @Mock
    private PullRequestRepository pullRequestRepository;

    @Mock
    private DeliveredPullRequestCommentLookup deliveredCommentLookup;

    private GeneralReviewCommentContentSource provider;

    @BeforeEach
    void setUp() {
        var pull = new PullRequest();
        pull.setDiscussionReadWhole(true);
        lenient()
                .when(deliveredCommentLookup.findForPullRequest(anyLong(), anyLong(), eq(ScmItemEvents.PULL_REQUEST)))
                .thenReturn(new DeliveredPullRequestCommentLookup.CommentIds(Set.of(), Set.of(), Set.of()));
        lenient().when(pullRequestRepository.findById(PR_ID)).thenReturn(Optional.of(pull));
        provider = new GeneralReviewCommentContentSource(
                objectMapper, issueCommentRepository, pullRequestRepository, deliveredCommentLookup);
        lenient()
                .when(issueCommentRepository.findRecentByIssueIdWithAuthor(any(), any()))
                .thenReturn(List.of());
    }

    private ObjectNode metadataWithPr() {
        ObjectNode metadata = objectMapper.createObjectNode();
        metadata.put("repository_id", 123L);
        metadata.put("pull_request_id", PR_ID);
        return metadata;
    }

    private ScmCaptureContext request(ObjectNode metadata) {
        return ScmCaptureFixtures.context(metadata, 99L, false);
    }

    private IssueComment comment(@Nullable String login, String body, @Nullable Instant createdAt) {
        IssueComment c = new IssueComment();
        c.setBody(body);
        if (login != null) {
            User u = new User();
            u.setLogin(login);
            c.setAuthor(u);
        }
        c.setCreatedAt(createdAt);
        return c;
    }

    @Test
    void shouldExcludeRecordedMarkerlessFeedbackWithoutDroppingOtherReviewers() throws Exception {
        String advice = "Explain how to try the timer.";
        IssueComment own = comment("provider-bot", advice, Instant.parse("2025-06-01T09:00:00Z"));
        own.setNativeId(81L);
        IssueComment human = comment("reviewer", advice, Instant.parse("2025-06-01T10:00:00Z"));
        human.setNativeId(82L);
        IssueComment unknownId = comment("other-reviewer", advice, Instant.parse("2025-06-01T11:00:00Z"));
        when(deliveredCommentLookup.findForPullRequest(99L, PR_ID, ScmItemEvents.PULL_REQUEST))
                .thenReturn(new DeliveredPullRequestCommentLookup.CommentIds(Set.of(81L), Set.of(82L), Set.of()));
        when(issueCommentRepository.findRecentByIssueIdWithAuthor(any(), any()))
                .thenReturn(List.of(own, human, unknownId));

        var capture = provider.capture(request(metadataWithPr()), provider.sourceKinds());
        JsonNode comments = objectMapper.readTree(capture.files().get(FILE_KEY)).path("comments");

        assertThat(comments).hasSize(2);
        assertThat(comments.get(0).path("nativeId").asLong()).isEqualTo(82L);
        assertThat(comments.get(1).path("author").asString()).isEqualTo("other-reviewer");
        assertThat(capture.contentStates())
                .containsEntry(GeneralReviewCommentContentSource.KIND, SourceContentState.NON_EMPTY);
    }

    @Test
    void shouldFlagAnUnmatchedCopyInAnotherWorkspaceWithoutDiscardingIt() throws Exception {
        IssueComment copy =
                comment("reviewer", "Advice <!-- hephaestus-diff-note -->", Instant.parse("2025-06-01T09:00:00Z"));
        copy.setNativeId(81L);
        when(issueCommentRepository.findRecentByIssueIdWithAuthor(any(), any())).thenReturn(List.of(copy));
        when(deliveredCommentLookup.findForPullRequest(100L, PR_ID, ScmItemEvents.PULL_REQUEST))
                .thenReturn(new DeliveredPullRequestCommentLookup.CommentIds(Set.of(81L), Set.of(), Set.of()));
        var other = provider.capture(request(metadataWithPr()), provider.sourceKinds());
        var retained = objectMapper.readTree(other.files().get(FILE_KEY)).path("comments");
        assertThat(retained).hasSize(1);
        assertThat(retained.get(0).path("body").asString()).isEqualTo(copy.getBody());
        assertThat(retained.get(0).path("quotesHephaestusMarker").asBoolean()).isTrue();
        var owner = provider.capture(ScmCaptureFixtures.context(metadataWithPr(), 100L, false), provider.sourceKinds());
        assertThat(objectMapper.readTree(owner.files().get(FILE_KEY)).path("comments"))
                .isEmpty();
    }

    @Test
    void shouldKeepCompleteEmptyCaptureWhenOnlyRecordedMarkerlessFeedbackExists() throws Exception {
        IssueComment own =
                comment("provider-bot", "Explain how to try the timer.", Instant.parse("2025-06-01T09:00:00Z"));
        own.setNativeId(81L);
        when(deliveredCommentLookup.findForPullRequest(99L, PR_ID, ScmItemEvents.PULL_REQUEST))
                .thenReturn(new DeliveredPullRequestCommentLookup.CommentIds(Set.of(81L), Set.of(), Set.of()));
        when(issueCommentRepository.findRecentByIssueIdWithAuthor(any(), any())).thenReturn(List.of(own));

        var capture = provider.capture(request(metadataWithPr()), provider.sourceKinds());

        assertThat(objectMapper.readTree(capture.files().get(FILE_KEY)).path("comments"))
                .isEmpty();
        assertThat(capture.completeness())
                .containsEntry(GeneralReviewCommentContentSource.KIND, SourceCompleteness.COMPLETE);
        assertThat(capture.contentStates())
                .containsEntry(GeneralReviewCommentContentSource.KIND, SourceContentState.EMPTY);
    }

    @Test
    void shouldLeaveOutARefusingCommentersWordsAndNameAndKeepTheOtherComment() throws Exception {
        IssueComment refused = comment("refusing", "The timer is wrong.", Instant.parse("2025-06-01T09:00:00Z"));
        Objects.requireNonNull(refused.getAuthor()).setId(22L);
        IssueComment kept = comment("reviewer", "Explain the timer.", Instant.parse("2025-06-01T10:00:00Z"));
        when(issueCommentRepository.findRecentByIssueIdWithAuthor(any(), any())).thenReturn(List.of(refused, kept));

        var capture =
                provider.capture(ScmCaptureFixtures.leavingOut(request(metadataWithPr()), 22L), provider.sourceKinds());

        JsonNode comments = objectMapper.readTree(capture.files().get(FILE_KEY)).path("comments");
        assertThat(comments.get(0).path("body").asString()).isEqualTo(LeftOutWords.MARKER);
        assertThat(comments.get(0).propertyNames()).containsExactly("body");
        assertThat(comments.get(1).path("author").asString()).isEqualTo("reviewer");
        assertThat(capture.files().values())
                .allSatisfy(file -> assertThat(new String(file, StandardCharsets.UTF_8))
                        .doesNotContain("refusing", "The timer is wrong."));
        assertThat(capture.completeness())
                .containsEntry(GeneralReviewCommentContentSource.KIND, SourceCompleteness.PARTIAL);
        assertThat(capture.captureLimitations())
                .containsEntry(GeneralReviewCommentContentSource.KIND, List.of(LeftOutWords.LIMITATION));
    }

    @Test
    void shouldOmitAReviewCommandBeforeLeavingOutItsAuthorsWords() throws Exception {
        var command = comment("refusing", " /Hephaestus REVIEW ", Instant.parse("2025-06-01T09:00:00Z"));
        Objects.requireNonNull(command.getAuthor()).setId(22L);
        when(issueCommentRepository.findRecentByIssueIdWithAuthor(any(), any())).thenReturn(List.of(command));

        var captured =
                provider.capture(ScmCaptureFixtures.leavingOut(request(metadataWithPr()), 22L), provider.sourceKinds());

        assertThat(objectMapper.readTree(captured.files().get(FILE_KEY)).path("comments"))
                .isEmpty();
        assertThat(captured.completeness())
                .containsEntry(GeneralReviewCommentContentSource.KIND, SourceCompleteness.COMPLETE);
    }

    @Test
    void contribute_noComments_stagesAnEmptyCommentList() throws Exception {
        var captured = provider.capture(request(metadataWithPr()), provider.sourceKinds());

        assertThat(captured.files()).containsKey(FILE_KEY);
        var out = objectMapper.readTree(captured.files().get(FILE_KEY));
        assertThat(out.propertyNames()).containsExactlyInAnyOrder("comments", "truncated");
        assertThat(out.get("comments")).isEmpty();
        assertThat(captured.contentStates()).containsValue(SourceContentState.EMPTY);
    }

    @Test
    void shouldMarkACommentBotWhenTheAdapterStoredItsAuthorAsOne() throws Exception {
        IssueComment automated =
                comment("group_12_bot_9f3a", "Pipeline passed.", Instant.parse("2025-06-01T10:00:00Z"));
        automated.getAuthor().setType(User.Type.BOT);
        when(issueCommentRepository.findRecentByIssueIdWithAuthor(any(), any()))
                .thenReturn(List.of(
                        automated, comment("reviewer-a", "Looks right.", Instant.parse("2025-06-01T11:00:00Z"))));

        Map<String, byte[]> files = new HashMap<>();
        files.putAll(provider.capture(request(metadataWithPr()), provider.sourceKinds())
                .files());

        JsonNode comments = objectMapper.readTree(files.get(FILE_KEY)).get("comments");
        assertThat(comments.get(0).get("bot").asBoolean()).isTrue();
        assertThat(comments.get(1).has("bot")).isFalse();
    }

    @Test
    void contribute_generalDiscussion_emittedWithAuthorAndBody() throws Exception {
        IssueComment recorded = comment(
                "reviewer-a",
                "I think this is always going to pass since confidence is always >= 0.3",
                Instant.parse("2025-06-01T10:00:00Z"));
        recorded.setNativeId(81L);
        recorded.getAuthor().setNativeId(82L);
        recorded.setUpdatedAt(Instant.parse("2025-06-01T10:30:00Z"));
        when(issueCommentRepository.findRecentByIssueIdWithAuthor(any(), any()))
                .thenReturn(List.of(
                        recorded,
                        comment(
                                "author-x",
                                "added confidence scoring to address this",
                                Instant.parse("2025-06-01T11:00:00Z"))));

        Map<String, byte[]> files = new HashMap<>();
        files.putAll(provider.capture(request(metadataWithPr()), provider.sourceKinds())
                .files());

        assertThat(files).containsKey(FILE_KEY);
        JsonNode out = objectMapper.readTree(files.get(FILE_KEY));
        assertThat(out.get("comments")).hasSize(2);
        JsonNode first = out.get("comments").get(0);
        assertThat(first.get("author").asString()).isEqualTo("reviewer-a");
        assertThat(first.get("body").asString()).contains("confidence");
        assertThat(first.get("createdAt").asString()).isEqualTo("2025-06-01T10:00:00Z");
        assertThat(first.path("nativeId").asLong()).isEqualTo(81L);
        assertThat(first.path("authorId").asLong()).isEqualTo(82L);
        assertThat(first.path("updatedAt").asString()).isEqualTo("2025-06-01T10:30:00Z");
    }

    @Test
    void contribute_excludesHephaestusOwnComments() throws Exception {
        var posted = comment(
                "bot",
                "<!-- hephaestus:practice-review:abc --> 2 issues to fix before merging",
                Instant.parse("2025-06-01T09:00:00Z"));
        posted.setNativeId(83L);
        when(deliveredCommentLookup.findForPullRequest(99L, PR_ID, ScmItemEvents.PULL_REQUEST))
                .thenReturn(new DeliveredPullRequestCommentLookup.CommentIds(Set.of(83L), Set.of(), Set.of()));
        when(issueCommentRepository.findRecentByIssueIdWithAuthor(any(), any()))
                .thenReturn(List.of(
                        posted,
                        comment(
                                "reviewer-b",
                                "Nit: split persistence out so each unit is testable",
                                Instant.parse("2025-06-01T10:00:00Z"))));

        Map<String, byte[]> files = new HashMap<>();
        files.putAll(provider.capture(request(metadataWithPr()), provider.sourceKinds())
                .files());

        JsonNode out = objectMapper.readTree(files.get(FILE_KEY));
        assertThat(out.get("comments")).hasSize(1);
        assertThat(out.get("comments").get(0).get("author").asString()).isEqualTo("reviewer-b");
    }

    @Test
    void contribute_emptyDiscussion_stagesAnEmptyCommentList() {
        when(issueCommentRepository.findRecentByIssueIdWithAuthor(any(), any()))
                .thenReturn(List.of(comment(
                        "bot",
                        "<!-- hephaestus:practice-review:abc --> summary",
                        Instant.parse("2025-06-01T09:00:00Z"))));

        Map<String, byte[]> files = new HashMap<>();
        files.putAll(provider.capture(request(metadataWithPr()), provider.sourceKinds())
                .files());

        // Still staged holding nothing: reviewer-craft's empty-context abstention must come from
        // the empty
        // list, not from the file being absent.
        assertThat(files).containsKey(FILE_KEY);
    }

    /** Stored comments that Hephaestus cannot write as a record read the same on every attempt: no retry passes. */
    @Test
    void shouldRefuseCommentsThatCannotBeWrittenAsAnInvalidStoredRecord() {
        var failing = spy(objectMapper);
        doThrow(StreamWriteException.class).when(failing).createArrayNode();
        var source = new GeneralReviewCommentContentSource(
                failing, issueCommentRepository, pullRequestRepository, deliveredCommentLookup);

        assertThatThrownBy(() -> source.capture(request(metadataWithPr()), source.sourceKinds()))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.STORED_RECORD_INVALID));
    }

    @Test
    void shouldPropagateDatabaseFailureWithoutCallingItACaptureRefusal() {
        var failure = new DataAccessResourceFailureException("Database unavailable");
        when(issueCommentRepository.findRecentByIssueIdWithAuthor(any(), any())).thenThrow(failure);

        Map<String, byte[]> files = new HashMap<>();
        assertThatThrownBy(() -> files.putAll(provider.capture(request(metadataWithPr()), provider.sourceKinds())
                        .files()))
                .isSameAs(failure);
        assertThat(files).doesNotContainKey(FILE_KEY);
    }

    @Test
    void shouldKeepAllGeneralCommentsAboveTheFormerCaptureLimit() throws Exception {
        int total = 10_000 + 5;
        List<IssueComment> comments = new ArrayList<>();
        Instant base = Instant.parse("2025-06-01T00:00:00Z");
        for (int i = 0; i < total; i++) {
            comments.add(comment("reviewer-" + i, "comment-" + i, base.plusSeconds(i)));
        }
        Collections.reverse(comments);
        when(issueCommentRepository.findRecentByIssueIdWithAuthor(any(), any())).thenReturn(comments);

        Map<String, byte[]> files = new HashMap<>();
        files.putAll(provider.capture(request(metadataWithPr()), provider.sourceKinds())
                .files());

        JsonNode out = objectMapper.readTree(files.get(FILE_KEY));
        assertThat(out.get("truncated").asBoolean()).isFalse();
        JsonNode bodies = out.get("comments");
        assertThat(bodies).hasSize(total);
        assertThat(bodies.get(0).get("body").asString()).isEqualTo("comment-0");
        assertThat(bodies.get(bodies.size() - 1).get("body").asString()).isEqualTo("comment-" + (total - 1));
    }

    @Test
    void contribute_underCap_flagsNotTruncated() throws Exception {
        when(issueCommentRepository.findRecentByIssueIdWithAuthor(any(), any()))
                .thenReturn(List.of(comment("reviewer-a", "looks good", Instant.parse("2025-06-01T10:00:00Z"))));

        Map<String, byte[]> files = new HashMap<>();
        files.putAll(provider.capture(request(metadataWithPr()), provider.sourceKinds())
                .files());

        JsonNode out = objectMapper.readTree(files.get(FILE_KEY));
        assertThat(out.get("truncated").asBoolean()).isFalse();
    }

    @Test
    void contribute_nullAuthor_omitsAuthorKey() throws Exception {
        when(issueCommentRepository.findRecentByIssueIdWithAuthor(any(), any()))
                .thenReturn(List.of(comment(null, "anonymous note", Instant.parse("2025-06-01T10:00:00Z"))));

        Map<String, byte[]> files = new HashMap<>();
        files.putAll(provider.capture(request(metadataWithPr()), provider.sourceKinds())
                .files());

        JsonNode first =
                objectMapper.readTree(files.get(FILE_KEY)).get("comments").get(0);
        // login()==null → the author key is omitted entirely, never serialised as JSON null.
        assertThat(first.has("author")).isFalse();
        assertThat(first.get("body").asString()).isEqualTo("anonymous note");
    }

    @Test
    void contribute_nullCreatedAt_omitsCreatedAtKey() throws Exception {
        when(issueCommentRepository.findRecentByIssueIdWithAuthor(any(), any()))
                .thenReturn(List.of(comment("reviewer-a", "no timestamp", null)));

        Map<String, byte[]> files = new HashMap<>();
        files.putAll(provider.capture(request(metadataWithPr()), provider.sourceKinds())
                .files());

        JsonNode first =
                objectMapper.readTree(files.get(FILE_KEY)).get("comments").get(0);
        assertThat(first.has("createdAt")).isFalse();
        assertThat(first.get("author").asString()).isEqualTo("reviewer-a");
    }

    @Test
    void contribute_blankBody_isSkipped() throws Exception {
        when(issueCommentRepository.findRecentByIssueIdWithAuthor(any(), any()))
                .thenReturn(List.of(
                        comment("reviewer-a", "   ", Instant.parse("2025-06-01T09:00:00Z")),
                        comment("reviewer-b", "real feedback", Instant.parse("2025-06-01T10:00:00Z"))));

        Map<String, byte[]> files = new HashMap<>();
        files.putAll(provider.capture(request(metadataWithPr()), provider.sourceKinds())
                .files());

        JsonNode out = objectMapper.readTree(files.get(FILE_KEY));
        assertThat(out.get("comments")).hasSize(1);
        assertThat(out.get("comments").get(0).get("author").asString()).isEqualTo("reviewer-b");
    }

    @ParameterizedTest
    @ValueSource(strings = {"<!-- hephaestus-diff-note -->", "<!-- hephaestus-request-answer -->"})
    void shouldKeepAQuotedFeedbackOrStatusMarkerWithoutADeliveryReceipt(String marker) throws Exception {
        when(issueCommentRepository.findRecentByIssueIdWithAuthor(any(), any()))
                .thenReturn(List.of(
                        comment(
                                "group_328643_bot_1",
                                "**`App/WeatherViewModel.swift:13`**\n\n"
                                        + "Add result support so the view refreshes.\n"
                                        + marker + "\n"
                                        + "<!-- hephaestus-diff-note-ck=abc -->",
                                Instant.parse("2025-06-01T09:00:00Z")),
                        comment(
                                "reviewer-a",
                                "could you resolve the merge conflicts",
                                Instant.parse("2025-06-01T10:00:00Z"))));

        Map<String, byte[]> files = new HashMap<>();
        files.putAll(provider.capture(request(metadataWithPr()), provider.sourceKinds())
                .files());

        JsonNode out = objectMapper.readTree(files.get(FILE_KEY));
        assertThat(out.get("comments")).hasSize(2);
        assertThat(out.get("comments").get(0).get("author").asString()).isEqualTo("group_328643_bot_1");
        assertThat(out.path("comments").get(0).path("quotesHephaestusMarker").asBoolean())
                .isTrue();
        assertThat(out.path("comments").get(1).has("quotesHephaestusMarker")).isFalse();
        assertThat(out.get("comments").get(1).get("author").asString()).isEqualTo("reviewer-a");
    }

    @Test
    void shouldRefuseUnavailableDiscussionAndAllowItWhenTheParentReturns() {
        when(pullRequestRepository.findById(PR_ID)).thenReturn(Optional.empty());
        var captured = provider.capture(request(metadataWithPr()), provider.sourceKinds());
        assertThat(captured.files()).isEmpty();
        assertThat(captured.stateOverrides())
                .containsValue(new SourceCaptureState.Unavailable(SourceAbsenceReason.NOT_FOUND));
        verifyNoInteractions(issueCommentRepository);
        when(pullRequestRepository.findById(PR_ID)).thenReturn(Optional.of(new PullRequest()));
        var restored = provider.capture(request(metadataWithPr()), provider.sourceKinds());
        assertThat(restored.stateOverrides()).isEmpty();
        assertThat(restored.files()).isNotEmpty();
    }
}
