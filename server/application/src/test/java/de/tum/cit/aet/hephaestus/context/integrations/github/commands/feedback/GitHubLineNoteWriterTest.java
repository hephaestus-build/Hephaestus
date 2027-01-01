package de.tum.cit.aet.hephaestus.context.integrations.github.commands.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.context.commands.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.context.commands.scm.feedback.ScmCommentFormatter;
import de.tum.cit.aet.hephaestus.context.commands.scm.feedback.ScmCommentTargetResolver;
import de.tum.cit.aet.hephaestus.context.commands.scm.feedback.ScmFeedbackFixtures;
import de.tum.cit.aet.hephaestus.context.commands.spi.CommentAnchor;
import de.tum.cit.aet.hephaestus.context.commands.spi.CommentBatch;
import de.tum.cit.aet.hephaestus.context.commands.spi.CommentTarget;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyDisposition;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyNotSentReason;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyReceipt;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyUpdateKind;
import de.tum.cit.aet.hephaestus.context.commands.spi.InlineComment;
import de.tum.cit.aet.hephaestus.context.commands.spi.LiveHead;
import de.tum.cit.aet.hephaestus.context.commands.spi.SummaryComment;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.contract.RateLimitSnapshot;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.conformance.InlineFeedbackContract;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubCalls;
import de.tum.cit.aet.hephaestus.platform.telemetry.logging.LogCapture;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.FeedbackTestMarkers;
import de.tum.cit.aet.hephaestus.testconfig.GraphQlResponses;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedGraphQlClient;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.graphql.GraphQlRequest;
import org.springframework.graphql.client.ClientGraphQlRequest;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.ClientResponseField;
import org.springframework.graphql.client.GraphQlClient;
import org.springframework.graphql.client.GraphQlTransportException;
import org.springframework.graphql.client.HttpGraphQlClient;
import reactor.core.publisher.Mono;

public class GitHubLineNoteWriterTest extends BaseUnitTest implements InlineFeedbackContract {

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    @Override
    public Scenario inlineScenario(ScmCommentTargetResolver targets) {
        return new Scenario(
                new GitHubLineNoteWriter(gitHub, resolver, guard, targets, ScmFeedbackFixtures.formatter()),
                TARGET,
                publication(),
                "owner/repo",
                "https://github.com",
                threads::size);
    }

    private static final String COMMIT = "b".repeat(40);
    private static final String MARKER = FeedbackTestMarkers.marker("summary", "summary");
    private static final CommentTarget TARGET = ScmFeedbackFixtures.target(
            new WorkspaceConnectionRef(IntegrationKind.GITHUB, 1L, null, 1L), "owner/repo#42", COMMIT);
    private final GitHubCalls gitHub = mock(GitHubCalls.class);
    private final GitHubCalls.Access access = mock(GitHubCalls.Access.class);
    private final GitHubPrNodeIdResolver resolver = mock(GitHubPrNodeIdResolver.class);
    private final OutboundEgressGuard guard = mock(OutboundEgressGuard.class);
    private final List<String> writes = new ArrayList<>();
    private final List<Map<String, Object>> reviews = new ArrayList<>();
    private final List<Map<String, Object>> threads = new ArrayList<>();
    private boolean loseSubmit;
    private @Nullable String providerHead = COMMIT;
    private boolean failDelete;

    /** GitHub answers no call while this is set. */
    private boolean limited;

    private int failThread;
    private int createdThreads;
    private int createdReviews;
    private GitHubLineNoteWriter writer;

    @BeforeEach
    void setUp() {
        writer = new GitHubLineNoteWriter(
                gitHub, resolver, guard, ScmFeedbackFixtures.resolver(), ScmFeedbackFixtures.formatter());
        var client = mock(HttpGraphQlClient.class);
        lenient()
                .when(gitHub.ofWorkspace(eq(1L), eq(1L), any(ConnectionPurpose.class)))
                .thenReturn(access);
        lenient().when(gitHub.ofWorkspace(1L, 1L)).thenReturn(access);
        lenient().when(access.graphQl(any())).thenReturn(client);
        lenient().when(access.graphQl(any(), any())).thenReturn(client);
        lenient().when(resolver.resolve(access, "owner", "repo", 42)).thenReturn("PR_42");
        lenient().when(client.documentName(anyString())).thenAnswer(call -> {
            String document = call.getArgument(0);
            var variables = new HashMap<String, Object>();
            var request = mock(GraphQlClient.RequestSpec.class);
            when(request.variable(anyString(), any())).thenAnswer(set -> {
                variables.put(set.getArgument(0), set.getArgument(1));
                return request;
            });
            when(request.execute()).thenAnswer(execute -> {
                try {
                    return Mono.just(answer(document, variables));
                } catch (RuntimeException failure) {
                    return Mono.error(failure);
                }
            });
            return request;
        });
    }

    @ParameterizedTest
    @CsvSource({"true, true, GONE", "false, true, GONE", "true, false, TRANSIENT", "false, false, TRANSIENT"})
    void shouldReportALineNoteGoneOnlyWhileItsPullRequestIsReadable(
            boolean error, boolean readable, CopyUpdateKind expected) {
        when(access.graphQl(any())).thenReturn(ScriptedGraphQlClient.of(request -> {
            if (request.document().equals("GetPullRequestNodeId"))
                return Mono.just(GraphQlResponses.of(
                        readable ? Map.of("repository", Map.of("pullRequest", Map.of("id", "PR_42"))) : Map.of(),
                        List.of()));
            assertThat(request.document()).contains("ReadPracticeCopy");
            return Mono.just(GraphQlResponses.of(
                    Map.of(),
                    error
                            ? List.of(GraphQlResponses.error(
                                    "Could not resolve to a node with the global id of 'PRRC_1'", "node"))
                            : List.of()));
        }));
        var reading = new GitHubLineNoteWriter(
                gitHub,
                new GitHubPrNodeIdResolver(),
                guard,
                ScmFeedbackFixtures.resolver(),
                ScmFeedbackFixtures.formatter());
        var copy = new CopyReceipt(UUID.randomUUID(), CopyDisposition.POSTED, "PRRC_1", null, true, null, "PRRT_1");

        assertThat(reading.retract(TARGET, List.of(copy)))
                .singleElement()
                .satisfies(update -> assertThat(update.kind()).isEqualTo(expected));
    }

    @ParameterizedTest
    @CsvSource({
        "PullRequestReviewComment, COMMENTED, PR_42, true, true, true",
        "PullRequestReview, COMMENTED, PR_42, true, true, true",
        "PullRequestReview, PENDING, PR_42, true, true, false",
        "PullRequestReview, COMMENTED, PR_7, true, true, false",
        "PullRequestReview, COMMENTED, PR_42, false, true, false",
        "PullRequestReview, COMMENTED, PR_42, true, false, false"
    })
    void shouldConfirmOnlyItsOwnEarlierCommentWithTheMarker(
            String type, String state, String pull, boolean own, boolean marked, boolean confirmed) {
        when(access.graphQl(any())).thenReturn(ScriptedGraphQlClient.of(request -> {
            if (request.document().equals("GetPullRequestNodeId"))
                return Mono.just(GraphQlResponses.of(
                        Map.of("repository", Map.of("pullRequest", Map.of("id", "PR_42"))), List.of()));
            assertThat(request.document()).contains("ReadPracticeCopy");
            var node = Map.of(
                    "__typename",
                    type,
                    "id",
                    "NODE_1",
                    "state",
                    state,
                    "viewerDidAuthor",
                    own,
                    "body",
                    marked ? "Earlier words\n" + MARKER : "Earlier words",
                    "pullRequest",
                    Map.of("id", pull));
            return Mono.just(GraphQlResponses.of(Map.of("node", node), List.of()));
        }));
        var reading = new GitHubLineNoteWriter(
                gitHub,
                new GitHubPrNodeIdResolver(),
                guard,
                ScmFeedbackFixtures.resolver(),
                ScmFeedbackFixtures.formatter());
        var address = new CopyReceipt(UUID.randomUUID(), CopyDisposition.POSTED, "NODE_1", null, true, null, null);

        assertThat(reading.confirmEarlierComment(TARGET, address, MARKER)).isEqualTo(confirmed ? address : null);
        verify(guard, never()).requireDeliveryAllowed(anyString());
    }

    @ParameterizedTest
    @CsvSource({"I_3, true", "I_7, false"})
    void shouldConfirmAnEarlierIssueCommentOnlyOnItsIssue(String issue, boolean confirmed) {
        when(access.graphQl(any())).thenReturn(ScriptedGraphQlClient.of(request -> {
            if (request.document().equals("GetIssueNodeId"))
                return Mono.just(GraphQlResponses.of(
                        Map.of("repository", Map.of("issue", Map.of("id", "I_3"))), List.of()));
            assertThat(request.document()).contains("ReadPracticeCopy");
            var node = Map.of(
                    "__typename",
                    "IssueComment",
                    "id",
                    "IC_1",
                    "viewerDidAuthor",
                    true,
                    "body",
                    "Earlier words\n" + MARKER,
                    "issue",
                    Map.of("id", issue));
            return Mono.just(GraphQlResponses.of(Map.of("node", node), List.of()));
        }));
        var reading = new GitHubLineNoteWriter(
                gitHub,
                new GitHubPrNodeIdResolver(),
                guard,
                ScmFeedbackFixtures.resolver(),
                ScmFeedbackFixtures.formatter());
        var target = ScmFeedbackFixtures.target(TARGET.integration(), "owner/repo/issues/3", null);
        var address = new CopyReceipt(UUID.randomUUID(), CopyDisposition.POSTED, "IC_1", null, true, null, null);

        assertThat(reading.confirmEarlierComment(target, address, MARKER)).isEqualTo(confirmed ? address : null);
    }

    @Test
    void shouldRemoveBothSubmittedNotesEvenWhenOneWasAlreadyDeleted() {
        var sent = writer.postPackage(TARGET, publication(), (ids, done) -> true);
        var notes = sent.receipts().stream()
                .filter(copy -> copy.threadRef() != null)
                .toList();
        assertThat(notes).hasSize(2);
        assertThat(threads).hasSize(2);
        threads.removeFirst();
        var client = ScriptedGraphQlClient.of(request -> {
            if (request.document().equals("GetPullRequestNodeId"))
                return Mono.just(GraphQlResponses.of(
                        Map.of("repository", Map.of("pullRequest", Map.of("id", "PR_42"))), List.of()));
            String id = request.text("id");
            if (request.document().contains("ReadPracticeCopy")) {
                for (var thread : threads) {
                    var note = comment(thread);
                    if (id.equals(note.get("id"))) {
                        note.put("__typename", "PullRequestReviewComment");
                        return ScriptedGraphQlClient.respond(Map.of("node", note));
                    }
                }
                return ScriptedGraphQlClient.respond(Map.of());
            }
            assertThat(request.document()).contains("deletePullRequestReviewComment");
            assertThat(threads.removeIf(thread -> id.equals(comment(thread).get("id"))))
                    .isTrue();
            return ScriptedGraphQlClient.respond(Map.of());
        });
        when(access.graphQl(any())).thenReturn(client);
        when(access.graphQl(any(), any())).thenReturn(client);
        var removing = new GitHubLineNoteWriter(
                gitHub,
                new GitHubPrNodeIdResolver(),
                guard,
                ScmFeedbackFixtures.resolver(),
                ScmFeedbackFixtures.formatter());

        assertThat(removing.delete(TARGET, notes)).hasSize(2).allMatch(update -> update.kind() == CopyUpdateKind.GONE);
        assertThat(threads).isEmpty();
        assertThat(reviews).hasSize(1);
    }

    @Test
    void shouldSubmitSummaryLineAndFileCopiesInOneNotifyingReview() {
        var publication = publication();
        var result = writer.postPackage(TARGET, publication, (ids, done) -> true);
        assertThat(result.receipts()).hasSize(3).allMatch(CopyReceipt::acknowledged);
        assertThat(writes)
                .containsExactly(
                        "AddPullRequestReviewWithThreads",
                        "AddFeedbackReviewThread",
                        "AddFeedbackReviewThread",
                        "SubmitFeedbackReview");
        assertThat(reviews).singleElement().satisfies(review -> {
            assertThat(review.get("state")).isEqualTo("COMMENTED");
            assertThat(review.get("body"))
                    .isEqualTo(ScmFeedbackFixtures.formatter()
                            .footer(TARGET.item())
                            .summary(Objects.requireNonNull(publication.summary())));
        });
        assertThat(threads).extracting(thread -> thread.get("subjectType")).containsExactly("LINE", "FILE");
        assertThat(threads).allSatisfy(thread -> {
            var comment = comment(thread);
            assertThat(String.valueOf(comment.get("body")))
                    .contains(
                            "This feedback is AI-generated and can be inaccurate.",
                            "Answer or disagree",
                            "settings#practice-feedback",
                            "<!-- hephaestus:v1 lane=")
                    .doesNotContain("Feedback for @everyone");
        });
    }

    @Test
    void shouldLinkTheCommandFromTheOneReviewEvenWhenSubmissionLosesItsAnswer() {
        var target = new CommentTarget(TARGET.item(), TARGET.integration(), TARGET.version(), 87L, TARGET.place());
        var publication = publication();
        loseSubmit = true;

        assertThat(writer.postPackage(target, publication, (ids, done) -> true).receipts())
                .allMatch(CopyReceipt::unconfirmed);
        // A withdrawal can reach the retry before the lost receipt does.
        assertThat(writer.postPackage(target, publication, (ids, done) -> false).receipts())
                .extracting(CopyReceipt::notSentReason)
                .containsOnly(CopyNotSentReason.FENCE_REFUSED);
        assertThat(writer.findPosted(target, publication)).hasSize(3).allMatch(CopyReceipt::acknowledged);
        assertThat(writer.postPackage(target, publication, (ids, done) -> true).receipts())
                .allMatch(CopyReceipt::acknowledged);

        assertThat(reviews)
                .singleElement()
                .satisfies(review -> assertThat(review.get("body"))
                        .isEqualTo(
                                "In reply to [the review request](https://github.com/owner/repo/pull/42#issuecomment-87)\n\n"
                                        + ScmFeedbackFixtures.formatter()
                                                .footer(target.item())
                                                .summary(Objects.requireNonNull(publication.summary()))));
        assertThat(writes.stream().filter("SubmitFeedbackReview"::equals)).hasSize(1);
        assertThat(threads).extracting(thread -> thread.get("subjectType")).containsExactly("LINE", "FILE");
    }

    @Test
    void shouldPostCodeAndPunctuationAsWrittenWhenALineNoteHoldsMarkdown() {
        var publication = new CommentBatch(
                null,
                List.of(
                        note("mention", 8, "Ask @alice"),
                        note("code", 9, "`deactivateUser` returns `false` here; log it, @alice.")));

        writer.postPackage(TARGET, publication, (ids, done) -> true);

        assertThat(reviews)
                .singleElement()
                .satisfies(review ->
                        assertThat(review.get("body")).isEqualTo(FeedbackTestMarkers.marker("mention", "package")));
        assertThat(threads)
                .extracting(thread -> comment(thread).get("body"))
                .containsExactly(
                        delivered("Ask `@alice`", "mention"),
                        delivered("`deactivateUser` returns `false` here; log it, `@alice`.", "code"));
    }

    @Test
    void shouldWarnOnceWhenDraftCreationFailsAndThePendingReviewIsDiscarded() {
        failThread = 2;
        var publication = publication();
        try (var logs = new LogCapture(GitHubLineNoteWriter.class)) {
            assertThat(writer.postPackage(TARGET, publication, (ids, done) -> true))
                    .isEqualTo(publication.notSent(CopyNotSentReason.DRAFTS_DISCARDED));
            assertThat(logs.messagesAtLeast(Level.WARN)).containsExactly("Feedback package was not sent");
        }
        assertThat(reviews).isEmpty();
    }

    @Test
    void shouldAdoptTheSamePendingReviewWhenItCouldNotBeDeletedAfterPartialDraftFailure() {
        failThread = 2;
        failDelete = true;
        var first = writer.postPackage(TARGET, publication(), (ids, done) -> true);
        assertThat(first.receipts()).noneMatch(CopyReceipt::acknowledged).allMatch(CopyReceipt::unconfirmed);
        assertThat(writes).doesNotContain("SubmitFeedbackReview");
        failThread = 0;
        failDelete = false;
        var retried = writer.postPackage(TARGET, publication(), (ids, done) -> true);
        assertThat(retried.receipts()).allMatch(CopyReceipt::acknowledged);
        assertThat(reviews).hasSize(1);
        assertThat(threads).hasSize(2);
        assertThat(writes.stream().filter("SubmitFeedbackReview"::equals)).hasSize(1);
    }

    @Test
    void shouldReadBackAnAmbiguousSubmissionWithoutAnotherNotification() {
        loseSubmit = true;
        var first = writer.postPackage(TARGET, publication(), (ids, done) -> true);
        assertThat(first.receipts()).noneMatch(CopyReceipt::acknowledged);
        clearInvocations(gitHub);
        assertThat(writer.findPosted(TARGET, publication())).hasSize(3).allMatch(CopyReceipt::acknowledged);
        // A suspended workspace has no access for its work, only for the read of a started write.
        verify(gitHub).ofWorkspace(1L, 1L, ConnectionPurpose.STARTED_WRITE);
        verify(gitHub, never()).ofWorkspace(1L, 1L, ConnectionPurpose.WORK);
        verify(gitHub, never()).ofWorkspace(1L, 1L);
        assertThat(writer.postPackage(TARGET, publication(), (ids, done) -> true)
                        .receipts())
                .hasSize(3)
                .allMatch(CopyReceipt::acknowledged);
        assertThat(writes.stream().filter("SubmitFeedbackReview"::equals)).hasSize(1);
    }

    @Test
    void shouldReadBackASubmissionPostedWithAnEarlierFooter() {
        writer.postPackage(TARGET, publication(), (ids, done) -> true);
        reviews.getFirst()
                .put("body", earlierFooter(String.valueOf(reviews.getFirst().get("body"))));
        for (var thread : threads) {
            var comment = new LinkedHashMap<String, Object>(comment(thread));
            comment.put("body", earlierFooter(String.valueOf(comment.get("body"))));
            thread.put("comments", Map.of("nodes", List.of(comment)));
        }

        assertThat(writer.findPosted(TARGET, publication())).hasSize(3).allMatch(CopyReceipt::acknowledged);
    }

    @Test
    void shouldFindEditAndEmptyTheTextsOfAnIntegrationAction() {
        String key = "act:v1:" + "a".repeat(40);
        String edit = DeliveryKeys.actionMarker("act:v1:" + "b".repeat(40));
        var texts = declared(key);
        assertThat(writer.postPackage(TARGET, texts, (ids, done) -> true).receipts())
                .hasSize(3)
                .allMatch(CopyReceipt::acknowledged);
        assertThat(writer.findPosted(TARGET, declared("act:v1:" + "c".repeat(40))))
                .isEmpty();
        var posted = Objects.requireNonNull(writer.findPosted(TARGET, texts));
        assertThat(posted).hasSize(3).allMatch(CopyReceipt::acknowledged);
        var editing = editingWriter();
        var footer = ScmFeedbackFixtures.formatter().footer(TARGET.item());

        for (var copy : posted)
            assertThat(editing.words(TARGET, copy).orElseThrow())
                    .containsOnlyOnce(ScmCommentFormatter.provenanceLine("a.b.c"));
        assertThat(editing.changeWords(
                        TARGET, posted, body -> footer.edited(body, "Other words.", false, edit, "d.e.f")))
                .hasSize(3)
                .allMatch(update -> update.kind() == CopyUpdateKind.EDITED);

        for (var copy : posted)
            assertThat(editing.words(TARGET, copy).orElseThrow())
                    .contains("Other words.", "key=" + key, edit, ScmCommentFormatter.provenanceLine("d.e.f"))
                    .doesNotContain("Close the stream.", "Two remarks.", "a.b.c");
        assertThat(writer.findPosted(TARGET, texts)).hasSize(3).allMatch(CopyReceipt::acknowledged);

        var summary = posted.stream()
                .filter(copy -> copy.copyId().equals(texts.copyIds().getFirst()))
                .toList();
        assertThat(editing.delete(TARGET, summary))
                .singleElement()
                .satisfies(update -> assertThat(update.kind()).isEqualTo(CopyUpdateKind.UNSUPPORTED));
        editing.changeWords(TARGET, summary, ScmCommentFormatter::withdrawnCopyBody);
        assertThat(String.valueOf(reviews.getFirst().get("body"))).doesNotContain("Other words.");
        assertThat(writer.postPackage(TARGET, texts, (ids, done) -> true).receipts())
                .allMatch(CopyReceipt::acknowledged);
        assertThat(writes.stream().filter("SubmitFeedbackReview"::equals)).hasSize(1);
    }

    private static CommentBatch declared(String key) {
        return new CommentBatch(
                new SummaryComment(
                        ScmFeedbackFixtures.copyId("summary"),
                        "Two remarks.",
                        key + ":summary",
                        DeliveryKeys.actionMarker(key, "summary"),
                        null,
                        "a.b.c"),
                List.of(declared(key, "n0", 8), declared(key, "n1", null)));
    }

    private static InlineComment declared(String key, String part, @Nullable Integer line) {
        return new InlineComment(
                ScmFeedbackFixtures.copyId(part),
                new CommentAnchor("src/App.java", null, line, line == null ? null : CommentAnchor.Side.NEW),
                "Close the stream.",
                key + ":" + part,
                DeliveryKeys.actionMarker(key, part),
                "a.b.c");
    }

    /** Reads and writes the texts of this test by their node id, as GitHub does. */
    private GitHubLineNoteWriter editingWriter() {
        var client = ScriptedGraphQlClient.of(request -> {
            if (request.document().equals("GetPullRequestNodeId"))
                return Mono.just(GraphQlResponses.of(
                        Map.of("repository", Map.of("pullRequest", Map.of("id", "PR_42"))), List.of()));
            if (!request.document().equals("UpdateFeedbackReview")
                    && !request.document().contains("$id:ID!"))
                return Mono.just(answer(request.document(), new HashMap<>(request.variables())));
            String id = request.text("id");
            var review = reviews.stream()
                    .filter(candidate -> id.equals(candidate.get("id")))
                    .findFirst();
            var text = review.orElseGet(() -> threads.stream()
                    .map(GitHubLineNoteWriterTest::comment)
                    .filter(candidate -> id.equals(candidate.get("id")))
                    .findFirst()
                    .orElseThrow());
            if (request.document().contains("ReadPracticeCopy")) {
                var node = new HashMap<String, Object>(text);
                node.put("__typename", review.isPresent() ? "PullRequestReview" : "PullRequestReviewComment");
                node.put("pullRequest", Map.of("id", "PR_42"));
                return ScriptedGraphQlClient.respond(Map.of("node", node));
            }
            text.put("body", request.text("body"));
            if (review.isPresent()) {
                assertThat(request.document()).isEqualTo("UpdateFeedbackReview");
                return ScriptedGraphQlClient.respond(Map.of("updatePullRequestReview.pullRequestReview.id", id));
            }
            assertThat(request.document()).contains("CorrectPracticeLine");
            return ScriptedGraphQlClient.respond(
                    Map.of("updatePullRequestReviewComment.pullRequestReviewComment.id", id));
        });
        when(access.graphQl(any())).thenReturn(client);
        when(access.graphQl(any(), any())).thenReturn(client);
        return new GitHubLineNoteWriter(
                gitHub,
                new GitHubPrNodeIdResolver(),
                guard,
                ScmFeedbackFixtures.resolver(),
                ScmFeedbackFixtures.formatter());
    }

    private static String earlierFooter(String body) {
        String earlier = body.replaceAll("<sub>[^\\n]*</sub>", "<sub>An earlier footer.</sub>");
        assertThat(earlier).isNotEqualTo(body);
        return earlier;
    }

    @Test
    void shouldRefuseAnotherPendingReviewWithoutChangingIt() {
        reviews.add(review("PRR_9", "Unrelated draft"));
        var publication = publication();
        assertThat(writer.postPackage(TARGET, publication, (ids, done) -> true))
                .isEqualTo(publication.notSent(CopyNotSentReason.REVIEW_CONFLICT));
        assertThat(writes).isEmpty();
        assertThat(reviews.getFirst().get("body")).isEqualTo("Unrelated draft");
    }

    @Test
    void shouldExplainExistingNotesWithoutAMatchingReview() {
        var publication = publication();
        writer.postPackage(TARGET, publication, (ids, done) -> true);
        assertThat(threads).isNotEmpty();
        reviews.clear();
        writes.clear();

        assertThat(writer.postPackage(TARGET, publication, (ids, done) -> true))
                .isEqualTo(publication.notSent(CopyNotSentReason.PENDING_REVIEW_MISSING));
        assertThat(writes).isEmpty();
    }

    @Test
    void shouldRefuseForeignTextAddedToItsPendingReview() {
        failThread = 2;
        failDelete = true;
        writer.postPackage(TARGET, publication(), (ids, done) -> true);
        var foreign = new LinkedHashMap<String, Object>(threads.getFirst());
        var comment = new LinkedHashMap<String, Object>(comment(foreign));
        comment.put("body", "Someone else's draft text");
        foreign.put("comments", Map.of("nodes", List.of(comment)));
        threads.add(foreign);
        failThread = 0;
        writer.postPackage(TARGET, publication(), (ids, done) -> true);
        assertThat(writes).doesNotContain("SubmitFeedbackReview");
    }

    @Test
    void shouldDeleteItsPendingReviewSoTheNextPackageDeliversWhenTheFenceRefusesBeforeSubmission() {
        var refused = writer.postPackage(TARGET, publication(), (ids, done) -> threads.size() < 2);
        assertThat(writes).doesNotContain("SubmitFeedbackReview").contains("DeleteFeedbackReview");
        assertThat(reviews).isEmpty();
        assertThat(threads).isEmpty();
        assertThat(refused.receipts()).hasSize(3).noneMatch(CopyReceipt::unconfirmed);
        assertThat(refused.receipts())
                .extracting(CopyReceipt::notSentReason)
                .containsOnly(CopyNotSentReason.DRAFTS_DISCARDED);

        var next = writer.postPackage(TARGET, otherPublication(), (ids, done) -> true);
        assertThat(next.receipts()).hasSize(3).allMatch(CopyReceipt::acknowledged);
        assertThat(writes.stream().filter("SubmitFeedbackReview"::equals)).hasSize(1);
        assertThat(reviews)
                .singleElement()
                .satisfies(review -> assertThat(review.get("body")).asString().contains(OTHER_MARKER));
    }

    @Test
    void shouldStayUnconfirmedWhenItsPendingReviewCannotBeDeletedAfterARefusal() {
        failDelete = true;
        var refused = writer.postPackage(TARGET, publication(), (ids, done) -> threads.size() < 2);
        assertThat(refused.receipts()).hasSize(3).allMatch(CopyReceipt::unconfirmed);
        assertThat(writes).endsWith("DeleteFeedbackReview").doesNotContain("SubmitFeedbackReview");
        assertThat(reviews.getFirst().get("state")).isEqualTo("PENDING");
    }

    @Test
    void shouldRecoverAfterTheRateLimitStopsPrivateDraftCreation() {
        failThread = 2;
        writer.postPackage(TARGET, publication(), (ids, done) -> true);
        limited = true;
        var before = List.copyOf(writes);
        var publication = publication();
        try (var logs = new LogCapture(GitHubLineNoteWriter.class)) {
            assertThat(writer.postPackage(TARGET, publication, (ids, done) -> true))
                    .isEqualTo(publication.notSent(CopyNotSentReason.RATE_LIMITED));
            assertThat(logs.events("feedback.package.not_sent"))
                    .singleElement()
                    .satisfies(event -> assertThat(event)
                            .containsEntry("integration.kind", "GITHUB")
                            .containsEntry("feedback.reason", "RATE_LIMITED")
                            .containsEntry("workspace.id", "1")
                            .containsEntry(
                                    "item.id", Long.toString(TARGET.item().itemId())));
            assertThat(logs.messagesAtLeast(Level.WARN)).isEmpty();
        }
        assertThat(writes).isEqualTo(before);
        limited = false;
        failThread = 0;
        assertThat(writer.postPackage(TARGET, publication(), (ids, done) -> true)
                        .receipts())
                .allMatch(CopyReceipt::acknowledged);
        assertThat(writes.stream().filter("SubmitFeedbackReview"::equals)).hasSize(1);
    }

    @Test
    void shouldFindTheCopyAndNeverPublishAgainAfterTheSubmittedBodyIsEdited() {
        writer.postPackage(TARGET, publication(), (ids, done) -> true);
        reviews.getFirst().put("body", "Edited\n" + MARKER);
        var before = List.copyOf(writes);
        assertThat(writer.findPosted(TARGET, publication())).hasSize(3).allMatch(CopyReceipt::acknowledged);
        writer.postPackage(TARGET, publication(), (ids, done) -> true);
        assertThat(writes).isEqualTo(before);
    }

    @Test
    void shouldFindACopyWhoseWordsAnEarlierReleaseEscapedOtherwise() {
        writer.postPackage(TARGET, publication(), (ids, done) -> true);
        var review = reviews.getFirst();
        review.put("body", "Review summary\\.\n" + review.get("body"));
        threads.forEach(thread -> comment(thread)
                .put("body", "Feedback for \\@everyone\\.\n" + comment(thread).get("body")));
        assertThat(writer.findPosted(TARGET, publication())).hasSize(3).allMatch(CopyReceipt::acknowledged);
    }

    @Test
    void shouldLeaveNotesUnknownNotAbsentWhenASubmittedReviewCarriesThemWithoutThePackageMarker() {
        writer.postPackage(TARGET, publication(), (ids, done) -> true);
        reviews.getFirst().put("body", "");
        assertThat(writer.findPosted(TARGET, publication()))
                .allMatch(receipt -> !receipt.acknowledged() && Boolean.TRUE.equals(receipt.writeMayHaveStarted()))
                .extracting(CopyReceipt::copyId)
                .containsExactlyInAnyOrderElementsOf(publication().notes().stream()
                        .map(InlineComment::copyId)
                        .toList());
    }

    @Test
    void shouldDeleteTheLeftoverPendingReviewBeforeProvingAbsence() {
        failThread = 2;
        failDelete = true;
        writer.postPackage(TARGET, publication(), (ids, done) -> true);
        assertThat(reviews.getFirst().get("state")).isEqualTo("PENDING");
        assertThat(writer.findPosted(TARGET, publication())).isNull();

        failDelete = false;
        assertThat(writer.findPosted(TARGET, publication())).isEmpty();
        assertThat(reviews).isEmpty();
        assertThat(threads).isEmpty();
    }

    @Test
    void shouldRefuseReadbackForAChangedSideOrCommit() {
        writer.postPackage(TARGET, publication(), (ids, done) -> true);
        threads.getFirst().put("diffSide", "LEFT");
        var found = writer.findPosted(TARGET, publication());
        assertThat(found).isNotNull().hasSize(3);
        assertThat(Objects.requireNonNull(found).get(1).acknowledged()).isFalse();
        reviews.getFirst().put("commit", Map.of("oid", "c".repeat(40)));
        assertThat(writer.findPosted(TARGET, publication())).isNull();
    }

    @Test
    void shouldReadThePullRequestHeadFromGitHubNotFromThisServer() {
        assertThat(writer.liveHead(TARGET)).isEqualTo(LiveHead.CURRENT);

        providerHead = "c".repeat(40);
        assertThat(writer.liveHead(TARGET)).isEqualTo(LiveHead.MOVED);

        providerHead = null;
        assertThat(writer.liveHead(TARGET)).isEqualTo(LiveHead.READ_FAILED);
        assertThat(writes).isEmpty();
    }

    @Test
    void shouldSayThatALimitStopsTheHeadReadAndTheReadback() {
        limited = true;

        assertThat(writer.liveHead(TARGET)).isEqualTo(LiveHead.RATE_LIMITED);
        assertThat(writer.findPosted(TARGET, publication())).isNull();
    }

    private static Optional<RateLimitSnapshot> left(int calls) {
        return Optional.of(new RateLimitSnapshot(5000, calls, null, Instant.EPOCH, null));
    }

    @Test
    void shouldSendFeedbackWhileGitHubStillAnswersAlsoWithFewCallsLeft() {
        when(gitHub.limitOf(1L, 1L)).thenReturn(left(publication().notes().size() + 6));

        assertThat(writer.liveHead(TARGET)).isEqualTo(LiveHead.CURRENT);
        assertThat(writer.postPackage(TARGET, publication(), (ids, done) -> true)
                        .receipts())
                .allMatch(CopyReceipt::acknowledged);
    }

    @Test
    void shouldWaitWithoutAWriteWhenGitHubLimitsTheReadOfThePullRequest() {
        when(resolver.resolve(access, "owner", "repo", 42))
                .thenThrow(new GraphQlTransportException(
                        "limited", new ProviderReply.ThrottleException(Instant.EPOCH), mock(GraphQlRequest.class)));
        var publication = publication();
        var fenced = new AtomicInteger();

        assertThat(writer.postPackage(TARGET, publication, (ids, done) -> fenced.incrementAndGet() > 0))
                .isEqualTo(publication.notSent(CopyNotSentReason.RATE_LIMITED));

        assertThat(writes).isEmpty();
        assertThat(fenced).as("no write of the package started").hasValue(0);
    }

    @Test
    void shouldWaitWithoutAWriteWhenTheReadsBeforeItSpendTheLastOfTheBudget() {
        var publication = publication();
        when(gitHub.limitOf(1L, 1L)).thenReturn(left(publication.notes().size() + 5));
        var fenced = new AtomicInteger();

        assertThat(writer.postPackage(TARGET, publication, (ids, done) -> fenced.incrementAndGet() > 0))
                .isEqualTo(publication.notSent(CopyNotSentReason.RATE_LIMITED));

        assertThat(writes).isEmpty();
        assertThat(fenced).as("no write of the package started").hasValue(0);
    }

    @Test
    void shouldCreateNothingWhenTheInitialFenceRefuses() {
        writer.postPackage(TARGET, publication(), (ids, done) -> false);
        assertThat(writes).isEmpty();
    }

    private static final String OTHER_MARKER = FeedbackTestMarkers.marker("other-summary", "summary");

    /** The package of a later review on the same pull request. */
    private CommentBatch otherPublication() {
        return new CommentBatch(
                new SummaryComment(
                        UUID.nameUUIDFromBytes("other-summary".getBytes(StandardCharsets.UTF_8)),
                        "A later review summary.",
                        "other-summary",
                        OTHER_MARKER),
                List.of(note("other-line", 9), note("other-file", null)));
    }

    private CommentBatch publication() {
        return new CommentBatch(
                new SummaryComment(
                        UUID.nameUUIDFromBytes("summary".getBytes(StandardCharsets.UTF_8)),
                        "Review summary.",
                        "summary",
                        MARKER),
                List.of(note("line", 8), note("file", null)));
    }

    private static InlineComment note(String key, @Nullable Integer line) {
        return note(key, line, "Feedback for @everyone.");
    }

    private static InlineComment note(String key, @Nullable Integer line, String body) {
        return ScmFeedbackFixtures.workNote(
                new CommentAnchor("src/App.java", line, line, CommentAnchor.Side.NEW), body, key);
    }

    private static String delivered(String text, String key) {
        return text + "\n\n" + ScmCommentFormatter.DISCLOSURE + "\n"
                + "<sub>This feedback is AI-generated and can be inaccurate. Answer or disagree in"
                + " [Hephaestus](https://hephaestus.example/w/team/feedback/"
                + TARGET.item().itemId() + ").</sub>\n"
                + "<sub>[Why you see this and how to stop"
                + " it](https://hephaestus.example/settings#practice-feedback)</sub>\n\n"
                + FeedbackTestMarkers.marker(key, "line-1");
    }

    private Map<String, Object> review(String id, String body) {
        var review = new LinkedHashMap<String, Object>();
        review.put("id", id);
        review.put("body", body);
        review.put("state", "PENDING");
        review.put("viewerDidAuthor", true);
        review.put("url", "https://github.com/owner/repo/pull/42#pullrequestreview-1");
        review.put("commit", Map.of("oid", COMMIT));
        return review;
    }

    /** GitHub submits or deletes only a pending review. */
    private Map<String, Object> pending(@Nullable Object id) {
        return reviews.stream()
                .filter(review -> Objects.equals(review.get("id"), id) && "PENDING".equals(review.get("state")))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No pending review " + id));
    }

    @SuppressWarnings("unchecked") // The fake holds only the GraphQL maps it created.
    private static Map<String, Object> comment(Map<String, Object> thread) {
        var comments = (Map<String, Object>) Objects.requireNonNull(thread.get("comments"));
        return ((List<Map<String, Object>>) Objects.requireNonNull(comments.get("nodes"))).getFirst();
    }

    private ClientGraphQlResponse answer(String document, Map<String, Object> variables) {
        if (limited)
            throw new GraphQlTransportException(
                    new ProviderReply.ThrottleException(Instant.now().plusSeconds(60)),
                    mock(ClientGraphQlRequest.class));
        var fields = new HashMap<String, Object>();
        switch (document) {
            case "GetFeedbackReviews" -> {
                for (var review : reviews)
                    review.put(
                            "comments",
                            Map.of(
                                    "nodes",
                                    threads.stream()
                                            .filter(thread -> Objects.equals(thread.get("review"), review.get("id")))
                                            .map(GitHubLineNoteWriterTest::comment)
                                            .toList(),
                                    "pageInfo",
                                    Map.of("hasNextPage", false)));
                fields.put(
                        "repository.pullRequest.reviews",
                        Map.of("nodes", reviews, "pageInfo", Map.of("hasNextPage", false)));
            }
            case "GetFeedbackPullRequestHead" -> {
                if (providerHead == null) throw new IllegalStateException("GitHub did not answer");
                fields.put("repository.pullRequest.headRefOid", providerHead);
            }
            case "GetPullRequestReviewThreads" ->
                fields.put(
                        "repository.pullRequest.reviewThreads",
                        Map.of("nodes", threads, "pageInfo", Map.of("hasNextPage", false)));
            case "AddPullRequestReviewWithThreads" -> {
                writes.add(document);
                assertThat(variables).doesNotContainKey("event");
                String id = "PRR_" + ++createdReviews;
                reviews.add(review(id, (String) Objects.requireNonNull(variables.get("body"))));
                fields.put("addPullRequestReview.pullRequestReview.id", id);
                fields.put("addPullRequestReview.pullRequestReview.state", "PENDING");
            }
            case "AddFeedbackReviewThread" -> {
                writes.add(document);
                createdThreads++;
                if (createdThreads == failThread) throw new IllegalStateException("Draft creation failed");
                @SuppressWarnings("unchecked")
                var input = (Map<String, Object>) Objects.requireNonNull(variables.get("input"));
                var comment = new LinkedHashMap<String, Object>();
                comment.put("id", "PRRC_" + createdThreads);
                comment.put("body", input.get("body"));
                comment.put("viewerDidAuthor", true);
                comment.put("path", input.get("path"));
                comment.put("originalLine", input.get("line"));
                comment.put("originalStartLine", input.get("startLine"));
                comment.put("originalCommit", Map.of("oid", COMMIT));
                var thread = new LinkedHashMap<String, Object>();
                thread.put("id", "PRRT_" + createdThreads);
                thread.put("review", input.get("pullRequestReviewId"));
                thread.put("subjectType", input.get("subjectType"));
                thread.put("diffSide", input.get("side"));
                thread.put("startDiffSide", input.get("startSide"));
                thread.put("comments", Map.of("nodes", List.of(comment)));
                threads.add(thread);
                fields.put("addPullRequestReviewThread.thread.id", thread.get("id"));
            }
            case "SubmitFeedbackReview" -> {
                writes.add(document);
                var review = pending(variables.get("reviewId"));
                review.put("state", "COMMENTED");
                if (loseSubmit) throw new IllegalStateException("Response lost after submission");
                fields.put("submitPullRequestReview.pullRequestReview.id", review.get("id"));
            }
            case "DeleteFeedbackReview" -> {
                writes.add(document);
                if (failDelete) throw new IllegalStateException("Deletion was not confirmed");
                var review = pending(variables.get("reviewId"));
                reviews.remove(review);
                threads.removeIf(thread -> Objects.equals(thread.get("review"), review.get("id")));
                fields.put("deletePullRequestReview.pullRequestReview.id", review.get("id"));
            }
            default -> throw new IllegalArgumentException(document);
        }
        return response(fields);
    }

    private static ClientGraphQlResponse response(Map<String, Object> fields) {
        var response = mock(ClientGraphQlResponse.class);
        lenient().when(response.getErrors()).thenReturn(List.of());
        lenient().when(response.field(anyString())).thenAnswer(call -> {
            var field = mock(ClientResponseField.class);
            lenient().when(field.getValue()).thenReturn(fields.get(call.getArgument(0)));
            return field;
        });
        return response;
    }
}
