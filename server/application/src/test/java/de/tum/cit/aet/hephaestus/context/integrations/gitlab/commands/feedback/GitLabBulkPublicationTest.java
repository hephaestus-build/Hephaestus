package de.tum.cit.aet.hephaestus.context.integrations.gitlab.commands.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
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
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyForm;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyNotSentReason;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyReceipt;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyUpdateKind;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackDeliveryException;
import de.tum.cit.aet.hephaestus.context.commands.spi.InlineComment;
import de.tum.cit.aet.hephaestus.context.commands.spi.LiveHead;
import de.tum.cit.aet.hephaestus.context.commands.spi.SummaryComment;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectedWorkspaces;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredCredentials;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.conformance.InlineFeedbackContract;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.ReplacedGitLabConnection;
import de.tum.cit.aet.hephaestus.platform.telemetry.logging.LogCapture;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.FeedbackTestMarkers;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedCommentThreads;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedGraphQlClient;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.graphql.GraphQlRequest;
import org.springframework.graphql.client.GraphQlTransportException;
import reactor.core.publisher.Mono;

public class GitLabBulkPublicationTest extends BaseUnitTest implements InlineFeedbackContract {

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public Scenario inlineScenario(ScmCommentTargetResolver targets) {
        return new Scenario(
                writerFor(targets),
                TARGET,
                publication(),
                "group/project",
                "https://gitlab.example",
                () -> provider.threads()
                        .on(ScriptedGitLabNotes.mergeRequest(42))
                        .size());
    }

    private static final String DRAFTS = "/api/v4/projects/group%2Fproject/merge_requests/42/draft_notes";
    private static final String MARKER = FeedbackTestMarkers.marker("summary", "summary");
    private static final CommentTarget TARGET = ScmFeedbackFixtures.target(
            new WorkspaceConnectionRef(IntegrationKind.GITLAB, 1L, null, 5L), "group/project!42", "c".repeat(40));
    private static final CommentTarget COMMAND =
            new CommentTarget(TARGET.item(), TARGET.integration(), TARGET.version(), 87L, TARGET.place());
    private final OutboundEgressGuard guard = mock(OutboundEgressGuard.class);
    private final ScriptedGitLabNotes provider = new ScriptedGitLabNotes(guard);
    private final GitLabDiffVersionReader versions = mock(GitLabDiffVersionReader.class);
    private GitLabLineNoteWriter writer;

    private GitLabLineNoteWriter writerFor(ScmCommentTargetResolver targets) {
        return writerFor(targets, GitLabCallsFixture.connected(1L, "https://gitlab.example", "test-token"));
    }

    private GitLabLineNoteWriter writerFor(ScmCommentTargetResolver targets, StoredCredentials connections) {
        return writerFor(targets, GitLabCallsFixture.answeredBy(connections, provider::exchange));
    }

    private GitLabLineNoteWriter writerFor(ScmCommentTargetResolver targets, GitLabCalls gitlab) {
        return new GitLabLineNoteWriter(
                GitLabCallsFixture.withGraphQlOf(provider.graphQl(), gitlab),
                new GitLabNotesApi(guard),
                guard,
                targets,
                versions,
                ScmFeedbackFixtures.formatter());
    }

    @BeforeEach
    void setUp() {
        writer = writerFor(ScmFeedbackFixtures.resolver());
        lenient().when(versions.read(eq(1L), any(), any(), any(), any())).thenReturn(GitLabDiffPositionsTest.VERSION);
    }

    @Test
    void shouldRemovePublishedNotesEvenWhenOneWasAlreadyDeleted() {
        var sent = writer.postPackage(TARGET, publication(), (ids, done) -> true);
        String parent = ScriptedGitLabNotes.mergeRequest(42);
        var notes = provider.threads().on(parent);
        assertThat(notes).hasSize(3);
        provider.threads().delete(parent, notes.getFirst().id());

        assertThat(writer.delete(TARGET, sent.receipts()))
                .hasSize(3)
                .allMatch(update -> update.kind() == CopyUpdateKind.GONE);
        assertThat(provider.threads().on(parent)).isEmpty();
        assertThat(provider.bulkPublications()).isOne();
    }

    @Test
    void shouldFindEditAndRemoveTheTextsOfAnIntegrationAction() {
        String key = "act:v1:" + "a".repeat(40);
        String edit = DeliveryKeys.actionMarker("act:v1:" + "b".repeat(40));
        var texts = declared(key);
        writer.postPackage(TARGET, texts, (ids, done) -> true);
        assertThat(writer.findPosted(TARGET, declared("act:v1:" + "c".repeat(40))))
                .isEmpty();
        var posted = Objects.requireNonNull(writer.findPosted(TARGET, texts));
        assertThat(posted).hasSize(3).allMatch(CopyReceipt::acknowledged);
        var footer = ScmFeedbackFixtures.formatter().footer(TARGET.item());

        for (var copy : posted)
            assertThat(writer.words(TARGET, copy).orElseThrow())
                    .containsOnlyOnce(ScmCommentFormatter.provenanceLine("a.b.c"));
        assertThat(writer.changeWords(
                        TARGET, posted, body -> footer.edited(body, "Other words.", false, edit, "d.e.f")))
                .hasSize(3)
                .allMatch(update -> update.kind() == CopyUpdateKind.EDITED);

        for (var copy : posted)
            assertThat(writer.words(TARGET, copy).orElseThrow())
                    .contains("Other words.", "key=" + key, edit, ScmCommentFormatter.provenanceLine("d.e.f"))
                    .doesNotContain("Close the stream.", "Two remarks.", "a.b.c");
        assertThat(writer.findPosted(TARGET, texts)).hasSize(3).allMatch(CopyReceipt::acknowledged);
        assertThat(writer.delete(TARGET, posted)).allMatch(update -> update.kind() == CopyUpdateKind.GONE);
        assertThat(writer.words(TARGET, posted.getFirst())).isEmpty();
        assertThat(provider.bulkPublications()).isOne();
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
                List.of(
                        declared(key, "n0", new CommentAnchor("new.java", null, 21, CommentAnchor.Side.NEW)),
                        declared(key, "n1", new CommentAnchor("new.java", null, null, null))));
    }

    private static InlineComment declared(String key, String part, CommentAnchor anchor) {
        return new InlineComment(
                ScmFeedbackFixtures.copyId(part),
                anchor,
                "Close the stream.",
                key + ":" + part,
                DeliveryKeys.actionMarker(key, part),
                "a.b.c");
    }

    @Test
    void shouldPublishTheSummaryAndAllDraftNotesWithOneBulkNotification() {
        var publication = publication();
        var result = writer.postPackage(TARGET, publication, (ids, done) -> true);
        assertThat(result.receipts()).hasSize(3).allMatch(CopyReceipt::acknowledged);
        assertThat(provider.bulkPublications()).isEqualTo(1);
        assertThat(provider.pendingDrafts()).isZero();
        assertThat(provider.threads().on(ScriptedGitLabNotes.mergeRequest(42)))
                .hasSize(3)
                .allSatisfy(note -> assertThat(note.body())
                        .contains(
                                "This feedback is AI-generated and can be inaccurate.",
                                "Answer or disagree",
                                "settings#practice-feedback",
                                "<!-- hephaestus:v1 lane="));
        assertThat(provider.threads().on(ScriptedGitLabNotes.mergeRequest(42)))
                .anySatisfy(note -> assertThat(note.body())
                        .isEqualTo(ScmFeedbackFixtures.formatter()
                                .footer(TARGET.item())
                                .summary(Objects.requireNonNull(publication.summary()))));
    }

    @Test
    void shouldSendNothingToAConnectionThatReplacedTheOneOfThePackage() {
        var connection = new ReplacedGitLabConnection(1L);
        var replaced = writerFor(ScmFeedbackFixtures.resolver(), connection.credentials());
        var fenced = new AtomicInteger();

        var original = ScmFeedbackFixtures.target(
                new WorkspaceConnectionRef(IntegrationKind.GITLAB, 1L, null, 1L), "group/project!42", "c".repeat(40));
        var result = replaced.postPackage(original, publication(), (ids, done) -> fenced.incrementAndGet() > 0);

        assertThat(result.receipts()).hasSize(3).noneMatch(CopyReceipt::acknowledged);
        assertThat(provider.calls()).isEmpty();
        assertThat(fenced).hasValue(0);
    }

    @Test
    void shouldWaitWithoutAWriteWhenGitLabLimitsAReadBeforeTheFirstWrite() {
        provider.limit("/notes");
        var publication = publication();
        var fenced = new AtomicInteger();

        assertThat(writer.postPackage(TARGET, publication, (ids, done) -> fenced.incrementAndGet() > 0))
                .isEqualTo(publication.notSent(CopyNotSentReason.RATE_LIMITED));

        assertThat(provider.posts()).isEmpty();
        assertThat(fenced).hasValue(0);
    }

    @Test
    void shouldWaitWhenGitLabLimitsTheReadOfTheDiffVersion() {
        when(versions.read(eq(1L), any(), any(), any(), any()))
                .thenThrow(new FeedbackDeliveryException(
                        "GitLab diff versions could not be read", new ProviderReply.ThrottleException(Instant.EPOCH)));
        var publication = publication();

        assertThat(writer.postPackage(TARGET, publication, (ids, done) -> true))
                .isEqualTo(publication.notSent(CopyNotSentReason.RATE_LIMITED));
        assertThat(provider.posts()).isEmpty();
    }

    @Test
    void shouldReportAnUnavailableTargetWithoutAnActiveGitLabConnection() {
        var writer = writerFor(ScmFeedbackFixtures.resolver(), new ConnectedWorkspaces());
        var publication = publication();

        assertThat(writer.postPackage(TARGET, publication, (ids, done) -> true))
                .isEqualTo(publication.notSent(CopyNotSentReason.TARGET_UNAVAILABLE));
        assertThat(writer.findPosted(TARGET, publication)).isNull();
        assertThat(provider.calls()).isEmpty();
    }

    @Test
    void shouldStageTheReplyWithTheNotesAndRecoverTheSameSummaryAfterALostPublication() {
        var mr = ScriptedGitLabNotes.mergeRequest(42);
        provider.threads().publish(mr, "gid://gitlab/Note/87", "/hephaestus review");
        provider.losePublish(true);
        var publication = publication();

        assertThat(writer.postPackage(COMMAND, publication, (ids, done) -> true).receipts())
                .allMatch(CopyReceipt::unconfirmed);
        var found = writer.findPosted(COMMAND, publication);
        assertThat(found).hasSize(3).allMatch(CopyReceipt::acknowledged);
        assertThat(writer.postPackage(COMMAND, publication, (ids, done) -> true).receipts())
                .containsExactlyElementsOf(Objects.requireNonNull(found));
        assertThat(provider.bulkPublications()).isOne();
        assertThat(provider.threads().on(mr))
                .hasSize(4)
                .filteredOn(note -> note.body().contains(MARKER))
                .singleElement()
                .satisfies(note -> {
                    assertThat(provider.discussionOf(note.id())).isEqualTo("d87");
                    assertThat(note.body()).endsWith(MARKER);
                });
        assertThat(found)
                .filteredOn(copy -> copy.copyId().equals(ScmFeedbackFixtures.copyId("summary")))
                .singleElement()
                .satisfies(copy -> {
                    assertThat(copy.threadRef()).isEqualTo("gid://gitlab/Discussion/d87");
                    assertThat(copy.externalRef()).startsWith("gid://gitlab/DiscussionNote/");
                });
    }

    @Test
    void shouldPublishAtTopLevelWhenTheCommandIsMissingFromTheReviewedMergeRequest() {
        provider.threads().publish(ScriptedGitLabNotes.mergeRequest(41), "gid://gitlab/Note/87", "/hephaestus review");
        assertTopLevelSummary(false);
        assertThat(provider.threads().on(ScriptedGitLabNotes.mergeRequest(41))).hasSize(1);
    }

    @Test
    void shouldPublishOnlyTheSummaryAsInternalWhenTheCommandIsInternal() {
        var mr = ScriptedGitLabNotes.mergeRequest(42);
        provider.threads().publish(mr, "gid://gitlab/Note/87", "/hephaestus review");
        provider.internal("gid://gitlab/Note/87");

        assertTopLevelSummary(true);
    }

    private void assertTopLevelSummary(boolean internal) {
        var summary = Objects.requireNonNull(publication().summary());
        var line = note("line", new CommentAnchor("new.java", null, 21, CommentAnchor.Side.NEW), "Check the result.");
        var publication = new CommentBatch(summary, List.of(line));
        var receipts =
                writer.postPackage(COMMAND, publication, (ids, done) -> true).receipts();

        assertThat(receipts)
                .allMatch(CopyReceipt::acknowledged)
                .satisfiesExactly(
                        copy -> {
                            assertThat(copy.copyId()).isEqualTo(line.copyId());
                            assertThat(copy.actualKind()).isEqualTo(CopyForm.LINE_NOTE);
                            assertThat(provider.isInternal(Objects.requireNonNull(copy.externalRef())))
                                    .isFalse();
                        },
                        copy -> {
                            assertThat(copy.copyId()).isEqualTo(summary.copyId());
                            assertThat(copy.externalRef()).startsWith("gid://gitlab/Note/");
                            assertThat(copy.threadRef()).isNull();
                            assertThat(provider.isInternal(Objects.requireNonNull(copy.externalRef())))
                                    .isEqualTo(internal);
                        });
        assertThat(writer.findPosted(COMMAND, publication)).containsExactlyElementsOf(receipts);
        var body = ScmFeedbackFixtures.formatter().footer(COMMAND.item()).summary(summary);
        var position =
                Objects.requireNonNull(GitLabDiffPositions.build(GitLabDiffPositionsTest.VERSION, line.anchor()));
        var fields = Map.of("note", delivered("Check the result.", "line"), "position", position.request());
        var summaryFields = internal ? Map.of("note", body, "internal", true) : Map.of("note", body);
        assertThat(provider.posts())
                .satisfiesExactly(
                        draft -> {
                            assertThat(draft.path()).isEqualTo(DRAFTS);
                            assertThat(draft.json()).isEqualTo(fields);
                        },
                        bulk -> {
                            assertThat(bulk.path()).isEqualTo(DRAFTS + "/bulk_publish");
                            assertThat(bulk.json()).isEqualTo(summaryFields);
                        });
        assertThat(provider.pendingDrafts()).isZero();
    }

    @Test
    void shouldRejectAPublicSummaryWhenTheCommandIsInternal() {
        var mr = ScriptedGitLabNotes.mergeRequest(42);
        provider.threads().publish(mr, "gid://gitlab/Note/87", "/hephaestus review");
        provider.internal("gid://gitlab/Note/87");
        var summary = Objects.requireNonNull(publication().summary());
        var body = ScmFeedbackFixtures.formatter().footer(COMMAND.item()).summary(summary);
        provider.threads().publish(mr, "gid://gitlab/Note/88", body);

        assertNoPublication(CopyNotSentReason.REVIEW_CONFLICT);
    }

    @Test
    void shouldStopBeforeStagingWhenTheCommandVisibilityIsMissing() {
        provider.threads().publish(ScriptedGitLabNotes.mergeRequest(42), "gid://gitlab/Note/87", "/hephaestus review");
        provider.omitVisibility("gid://gitlab/Note/87");
        assertNoPublication(CopyNotSentReason.COMMAND_INVALID);
    }

    @Test
    void shouldStopBeforeStagingWhenTheCommandMatchesTwiceInOneDiscussion() {
        var mr = ScriptedGitLabNotes.mergeRequest(42);
        provider.threads().publish(mr, "gid://gitlab/Note/87", "/hephaestus review");
        provider.threads().publish(mr, "gid://gitlab/DiscussionNote/87", "/hephaestus review");
        provider.internal("gid://gitlab/Note/87");
        assertNoPublication(CopyNotSentReason.COMMAND_AMBIGUOUS);
    }

    @Test
    void shouldReportAnIncompleteDiscussionReadOnceForTheWholePackage() {
        provider.threads().failLookups(true);
        try (var logs = new LogCapture(GitLabLineNoteWriter.class)) {
            assertNoPublication(CopyNotSentReason.DISCUSSION_READ_INCOMPLETE);
            assertThat(logs.events("feedback.package.not_sent"))
                    .singleElement()
                    .satisfies(event -> assertThat(event)
                            .containsEntry("integration.kind", "GITLAB")
                            .containsEntry("feedback.reason", "DISCUSSION_READ_INCOMPLETE")
                            .containsEntry("workspace.id", "1")
                            .containsEntry(
                                    "item.id", Long.toString(COMMAND.item().itemId())));
            assertThat(logs.messagesAtLeast(Level.WARN)).containsExactly("Feedback package was not sent");
        }
    }

    @Test
    void shouldExplainAnUnavailableDiffBeforeCreatingDrafts() {
        when(versions.read(eq(1L), any(), any(), any(), any()))
                .thenThrow(new FeedbackDeliveryException("No matching diff"));
        var publication = publication();
        assertThat(writer.postPackage(TARGET, publication, (ids, done) -> true))
                .isEqualTo(publication.notSent(CopyNotSentReason.DIFF_VERSION_UNAVAILABLE));
        assertThat(provider.posts()).isEmpty();
    }

    @Test
    void shouldExplainAMissingSideForALineNote() {
        var publication = new CommentBatch(null, List.of(note("line", new CommentAnchor("new.java", null, 21, null))));
        assertThat(writer.postPackage(TARGET, publication, (ids, done) -> true))
                .isEqualTo(publication.notSent(CopyNotSentReason.ANCHOR_SIDE_MISSING));
        assertThat(provider.posts()).isEmpty();
    }

    @Test
    void shouldExplainAnOldSideNoteWithoutABaseRevision() {
        var target = ScmFeedbackFixtures.target(TARGET.integration(), "group/project!42", null);
        var publication = new CommentBatch(
                null, List.of(note("old", new CommentAnchor("old.java", null, null, CommentAnchor.Side.OLD))));
        assertThat(writer.postPackage(target, publication, (ids, done) -> true))
                .isEqualTo(publication.notSent(CopyNotSentReason.ANCHOR_VERSION_MISSING));
        assertThat(provider.posts()).isEmpty();
    }

    private void assertNoPublication(CopyNotSentReason reason) {
        var publication = publication();
        assertThat(writer.postPackage(COMMAND, publication, (ids, done) -> true))
                .isEqualTo(publication.notSent(reason));
        assertThat(writer.findPosted(COMMAND, publication)).isNull();
        assertThat(provider.posts()).isEmpty();
        assertThat(provider.pendingDrafts()).isZero();
        assertThat(provider.bulkPublications()).isZero();
    }

    @Test
    void shouldConfirmTheReplyAndNotesWhenTheCommandIsDeletedAfterALostPublishResponse() {
        var mr = ScriptedGitLabNotes.mergeRequest(42);
        provider.threads().publish(mr, "gid://gitlab/Note/87", "/hephaestus review");
        provider.losePublish(true);
        var publication = publication();
        assertThat(writer.postPackage(COMMAND, publication, (ids, done) -> true))
                .isEqualTo(publication.attempted());
        provider.threads().delete(mr, "gid://gitlab/Note/87");

        var found = Objects.requireNonNull(writer.findPosted(COMMAND, publication));
        assertThat(found)
                .allMatch(CopyReceipt::acknowledged)
                .extracting(CopyReceipt::copyId)
                .containsExactlyInAnyOrderElementsOf(publication.copyIds());
        assertThat(found)
                .filteredOn(copy -> copy.copyId().equals(ScmFeedbackFixtures.copyId("summary")))
                .singleElement()
                .satisfies(copy -> {
                    assertThat(copy.threadRef()).isNull();
                    assertThat(copy.externalRef()).startsWith("gid://gitlab/Note/");
                });
        assertThat(writer.postPackage(COMMAND, publication, (ids, done) -> true).receipts())
                .containsExactlyElementsOf(found);
        assertThat(provider.threads().on(mr))
                .hasSize(3)
                .filteredOn(note -> note.body().endsWith(MARKER))
                .singleElement()
                .satisfies(note -> assertThat(provider.discussionOf(note.id())).isEqualTo("d87"));
        assertThat(provider.posts())
                .extracting(ScriptedGitLabRest.Call::path)
                .containsExactly(DRAFTS, DRAFTS, DRAFTS, DRAFTS + "/bulk_publish");
        var body = ScmFeedbackFixtures.formatter()
                .footer(COMMAND.item())
                .summary(Objects.requireNonNull(publication.summary()));
        assertThat(provider.posts().get(2).json()).isEqualTo(Map.of("in_reply_to_discussion_id", "d87", "note", body));
        assertThat(provider.posts().getLast().json()).isEmpty();
        assertThat(provider.pendingDrafts()).isZero();
        assertThat(provider.bulkPublications()).isOne();
    }

    @Test
    void shouldDeleteALostSummaryDraftAndNeverAdoptItForAnotherDiscussion() {
        var mr = ScriptedGitLabNotes.mergeRequest(42);
        provider.threads().publish(mr, "gid://gitlab/Note/87", "/hephaestus review");
        provider.threads().publish(mr, "gid://gitlab/Note/88", "/hephaestus review");
        var other = new CommentTarget(TARGET.item(), TARGET.integration(), TARGET.version(), 88L, TARGET.place());
        var summaryOnly = new CommentBatch(publication().summary(), List.of());
        provider.loseDraftAnswer(1);
        writer.postPackage(COMMAND, summaryOnly, (ids, done) -> true);
        assertThat(provider.pendingDrafts()).isOne();
        writer.postPackage(other, summaryOnly, (ids, done) -> true);
        assertThat(provider.bulkPublications()).isZero();

        assertThat(writer.findPosted(COMMAND, summaryOnly)).isEmpty();
        assertThat(provider.pendingDrafts()).isZero();
        assertThat(writer.postPackage(COMMAND, summaryOnly, (ids, done) -> true).receipts())
                .singleElement()
                .satisfies(copy -> assertThat(copy.threadRef()).isEqualTo("gid://gitlab/Discussion/d87"));
        assertThat(writer.findPosted(other, summaryOnly)).isNull();
        assertThat(provider.bulkPublications()).isOne();
    }

    @Test
    void shouldPostCodeAndPunctuationAsWrittenWhenANoteHoldsMarkdown() {
        var line = new CommentAnchor("new.java", null, 21, CommentAnchor.Side.NEW);
        var publication = new CommentBatch(
                null,
                List.of(
                        note("mention", line, "Ask @alice"),
                        note("code", line, "`deactivateUser` returns `false` here; log it, @alice.")));

        writer.postPackage(TARGET, publication, (ids, done) -> true);

        assertThat(provider.threads().on(ScriptedGitLabNotes.mergeRequest(42)))
                .extracting(ScriptedCommentThreads.Comment::body)
                .containsExactly(
                        delivered("Ask `@alice`", "mention"),
                        delivered("`deactivateUser` returns `false` here; log it, `@alice`.", "code"));
    }

    @Test
    void shouldDeleteItsPartialDraftsWithoutPostingAPartialReview() {
        provider.failDraft(2);
        var first = writer.postPackage(TARGET, publication(), (ids, done) -> true);
        assertThat(first.receipts()).hasSize(3).noneMatch(CopyReceipt::unconfirmed);
        assertThat(first.receipts())
                .extracting(CopyReceipt::notSentReason)
                .containsOnly(CopyNotSentReason.DRAFTS_DISCARDED);
        assertThat(provider.pendingDrafts()).isZero();
        assertThat(provider.threads().on(ScriptedGitLabNotes.mergeRequest(42))).isEmpty();
        assertThat(provider.bulkPublications()).isZero();
    }

    @ParameterizedTest
    @ValueSource(ints = {408, 504})
    void shouldKeepTheDraftsForReadbackWhenAProxyAnswersADraftCreationWithATimeout(int status) {
        provider.proxyAnswersDraft(2, status);
        var first = writer.postPackage(TARGET, publication(), (ids, done) -> true);
        assertThat(first.receipts()).hasSize(3).allMatch(CopyReceipt::unconfirmed);
        assertThat(provider.pendingDrafts()).isEqualTo(2);
        assertThat(provider.bulkPublications()).isZero();
    }

    @Test
    void shouldKeepTheDraftsForReadbackWhenADraftCreationLostItsAnswer() {
        provider.loseDraftAnswer(2);
        var first = writer.postPackage(TARGET, publication(), (ids, done) -> true);
        assertThat(first.receipts()).hasSize(3).allMatch(CopyReceipt::unconfirmed);
        assertThat(provider.pendingDrafts()).isEqualTo(2);
        assertThat(provider.bulkPublications()).isZero();

        assertThat(writer.findPosted(TARGET, publication())).isEmpty();
        assertThat(provider.pendingDrafts()).isZero();
    }

    @Test
    void shouldAdoptPartialDraftsThatCouldNotBeDeletedOnRetryWithoutPostingAPartialReview() {
        provider.failDraft(2);
        provider.failDelete(true);
        var first = writer.postPackage(TARGET, publication(), (ids, done) -> true);
        assertThat(first.receipts()).noneMatch(CopyReceipt::acknowledged).allMatch(CopyReceipt::unconfirmed);
        assertThat(provider.pendingDrafts()).isEqualTo(1);
        assertThat(provider.threads().on(ScriptedGitLabNotes.mergeRequest(42))).isEmpty();
        assertThat(provider.bulkPublications()).isZero();
        provider.failDraft(0);
        provider.failDelete(false);
        // A new client knows of no limit, as after the wait.
        writer = writerFor(ScmFeedbackFixtures.resolver());
        assertThat(writer.postPackage(TARGET, publication(), (ids, done) -> true)
                        .receipts())
                .hasSize(3)
                .allMatch(CopyReceipt::acknowledged);
        assertThat(provider.bulkPublications()).isEqualTo(1);
        assertThat(provider.threads().on(ScriptedGitLabNotes.mergeRequest(42))).hasSize(3);
    }

    @Test
    void shouldReadBackThePackageAfterALostBulkPublishResponseWithoutPublishingTwice() {
        provider.losePublish(true);
        assertThat(writer.postPackage(TARGET, publication(), (ids, done) -> true)
                        .receipts())
                .noneMatch(CopyReceipt::acknowledged);
        // A withdrawal can reach the retry before the lost receipt does.
        assertThat(writer.postPackage(TARGET, publication(), (ids, done) -> false)
                        .receipts())
                .extracting(CopyReceipt::notSentReason)
                .containsOnly(CopyNotSentReason.FENCE_REFUSED);
        assertThat(writer.findPosted(TARGET, publication())).hasSize(3).allMatch(CopyReceipt::acknowledged);
        assertThat(writer.postPackage(TARGET, publication(), (ids, done) -> true)
                        .receipts())
                .hasSize(3)
                .allMatch(CopyReceipt::acknowledged);
        assertThat(provider.bulkPublications()).isEqualTo(1);
        assertThat(provider.threads().on(ScriptedGitLabNotes.mergeRequest(42)))
                .extracting(ScriptedCommentThreads.Comment::id)
                .hasSize(3)
                .doesNotHaveDuplicates();
    }

    @Test
    void shouldRefuseUnrelatedDraftNotesWithoutPublishingOrDeletingThem() {
        provider.foreignDraft();
        var publication = publication();
        assertThat(writer.postPackage(TARGET, publication, (ids, done) -> true))
                .isEqualTo(publication.notSent(CopyNotSentReason.DRAFT_CONFLICT));
        assertThat(provider.pendingDrafts()).isEqualTo(1);
        assertThat(provider.bulkPublications()).isZero();
        assertThat(provider.threads().on(ScriptedGitLabNotes.mergeRequest(42))).isEmpty();
    }

    @Test
    void shouldReportTheFenceRefusalWhenATopLevelSummaryHasNoDraftToDiscard() {
        var summaryOnly = new CommentBatch(publication().summary(), List.of());
        assertThat(writer.postPackage(TARGET, summaryOnly, (ids, done) -> !ids.isEmpty()))
                .isEqualTo(summaryOnly.notSent(CopyNotSentReason.FENCE_REFUSED));
        assertThat(provider.posts()).isEmpty();
    }

    @Test
    void shouldReportTheFenceRefusalWhenTheSummaryOfAMissingCommandHasNoDraftToDiscard() {
        var summaryOnly = new CommentBatch(publication().summary(), List.of());
        assertThat(writer.postPackage(COMMAND, summaryOnly, (ids, done) -> !ids.isEmpty()))
                .isEqualTo(summaryOnly.notSent(CopyNotSentReason.FENCE_REFUSED));
        assertThat(provider.posts()).isEmpty();
    }

    @Test
    void shouldDeleteItsDraftsSoTheNextPackageDeliversWhenTheFenceIsRevokedAfterCreatingThem() {
        var refused = writer.postPackage(TARGET, publication(), (ids, done) -> provider.pendingDrafts() < 2);
        assertThat(refused.receipts()).hasSize(3).noneMatch(CopyReceipt::unconfirmed);
        assertThat(refused.receipts())
                .extracting(CopyReceipt::notSentReason)
                .containsOnly(CopyNotSentReason.DRAFTS_DISCARDED);
        assertThat(provider.pendingDrafts()).isZero();
        assertThat(provider.bulkPublications()).isZero();
        assertThat(provider.threads().on(ScriptedGitLabNotes.mergeRequest(42))).isEmpty();

        var next = writer.postPackage(TARGET, otherPublication(), (ids, done) -> true);
        assertThat(next.receipts()).hasSize(3).allMatch(CopyReceipt::acknowledged);
        assertThat(provider.bulkPublications()).isEqualTo(1);
        assertThat(provider.threads().on(ScriptedGitLabNotes.mergeRequest(42)))
                .hasSize(3)
                .allSatisfy(note -> assertThat(note.body())
                        .containsAnyOf(
                                FeedbackTestMarkers.marker("other-summary", "summary"),
                                FeedbackTestMarkers.marker("other-line", "line-1"),
                                FeedbackTestMarkers.marker("other-file", "file-1")));
    }

    @Test
    void shouldStayUnconfirmedWhenItsDraftsCannotBeDeletedAfterTheFenceIsRevoked() {
        provider.failDelete(true);
        var refused = writer.postPackage(TARGET, publication(), (ids, done) -> provider.pendingDrafts() < 2);
        assertThat(refused.receipts()).hasSize(3).allMatch(CopyReceipt::unconfirmed);
        assertThat(provider.pendingDrafts()).isEqualTo(2);
        assertThat(provider.bulkPublications()).isZero();
    }

    @Test
    void shouldLeaveAPersonsDraftThatQuotesTheMarkersWhenItDeletesTheLeftover() {
        provider.failDelete(true);
        writer.postPackage(TARGET, publication(), (ids, done) -> provider.pendingDrafts() < 2);
        provider.failDelete(false);
        provider.personDraft(
                "See this note:\n" + FeedbackTestMarkers.marker("line", "line-1") + "\nI disagree with it.");

        assertThat(writer.findPosted(TARGET, publication())).isEmpty();
        assertThat(provider.pendingDrafts()).isEqualTo(1);
    }

    @Test
    void shouldReadEveryDraftOnceWhenGitLabAnswersMoreThanOnePageOfThem() {
        provider.failDelete(true);
        writer.postPackage(TARGET, publication(), (ids, done) -> provider.pendingDrafts() < 2);
        provider.failDelete(false);
        for (int draft = 0; draft < 120; draft++) provider.personDraft("A person's draft " + draft);

        assertThat(writer.findPosted(TARGET, publication())).isEmpty();
        assertThat(provider.pendingDrafts()).isEqualTo(120);
    }

    @Test
    void shouldFindAPublicationThatLandsWhileReadbackDeletesTheDrafts() {
        provider.failDelete(true);
        writer.postPackage(TARGET, publication(), (ids, done) -> provider.pendingDrafts() < 2);
        provider.failDelete(false);
        provider.publishOnNextDraftRead();

        var found = writer.findPosted(TARGET, publication());

        assertThat(provider.bulkPublications()).isEqualTo(1);
        assertThat(found)
                .extracting(CopyReceipt::copyId)
                .containsExactlyInAnyOrderElementsOf(publication().notes().stream()
                        .map(InlineComment::copyId)
                        .toList());
        assertThat(found).allMatch(CopyReceipt::acknowledged);
    }

    @Test
    void shouldDeleteTheLeftoverDraftsBeforeProvingAbsence() {
        provider.failDelete(true);
        writer.postPackage(TARGET, publication(), (ids, done) -> provider.pendingDrafts() < 2);
        assertThat(writer.findPosted(TARGET, publication())).isNull();

        provider.failDelete(false);
        assertThat(writer.findPosted(TARGET, publication())).isEmpty();
        assertThat(provider.pendingDrafts()).isZero();
    }

    @Test
    void shouldRecoverAfterA429WithoutDuplicatingDraftsOrNotifications() {
        provider.failDraft(2);
        writer.postPackage(TARGET, publication(), (ids, done) -> true);
        assertThat(provider.pendingDrafts()).isZero();
        long drafts = draftsAsked();
        assertThatItWaits(publication());
        assertThat(draftsAsked())
                .as("GitLab gets no draft before the wait is over")
                .isEqualTo(drafts);
        assertThat(provider.pendingDrafts()).isZero();
        assertThat(provider.bulkPublications()).isZero();
        provider.failDraft(0);
        // A new client knows of no limit, as after the wait.
        writer = writerFor(ScmFeedbackFixtures.resolver());
        writer.postPackage(TARGET, publication(), (ids, done) -> true);
        assertThat(provider.bulkPublications()).isEqualTo(1);
        assertThat(provider.threads().on(ScriptedGitLabNotes.mergeRequest(42))).hasSize(3);
    }

    @Test
    void shouldCreateNoDraftWhileGitLabLimitsTheBulkPublication() {
        provider.limitPublish(true);
        assertThat(writer.postPackage(TARGET, publication(), (ids, done) -> true)
                        .receipts())
                .allMatch(CopyReceipt::unconfirmed);
        assertThat(writer.findPosted(TARGET, publication())).isEmpty();
        long drafts = draftsAsked();

        assertThatItWaits(otherPublication());

        assertThat(draftsAsked()).isEqualTo(drafts);
        assertThat(provider.pendingDrafts()).isZero();
    }

    @Test
    void shouldWaitWithoutADraftWhenTheReadsBeforeItLeaveTooFewCallsForThePackage() {
        // The package has two drafts, and six calls more submit and read it.
        writer = writerWithCallsLeft(600, 7);
        assertThatItWaits(publication());
        assertThat(draftsAsked()).isZero();

        writer = writerWithCallsLeft(600, 8);
        assertThat(writer.postPackage(TARGET, publication(), (ids, done) -> true)
                        .receipts())
                .hasSize(3)
                .allMatch(CopyReceipt::acknowledged);
    }

    /** An operator can set a limit below what one package needs. No later window has more calls left. */
    @Test
    void shouldNotWaitWhenTheWholeLimitIsSmallerThanThePackageNeeds() {
        writer = writerWithCallsLeft(7, 5);

        assertThat(writer.postPackage(TARGET, publication(), (ids, done) -> true)
                        .receipts())
                .hasSize(3)
                .allMatch(CopyReceipt::acknowledged);
    }

    private GitLabLineNoteWriter writerWithCallsLeft(int limit, int left) {
        long reset = Instant.now().plusSeconds(60).getEpochSecond();
        return writerFor(
                ScmFeedbackFixtures.resolver(),
                GitLabCallsFixture.answeredBy(
                        1L,
                        "https://gitlab.example",
                        "test-token",
                        request -> provider.exchange(request)
                                .map(answer -> answer.mutate()
                                        .header("RateLimit-Limit", String.valueOf(limit))
                                        .header("RateLimit-Remaining", String.valueOf(left))
                                        .header("RateLimit-Reset", String.valueOf(reset))
                                        .build())));
    }

    private void assertThatItWaits(CommentBatch publication) {
        var fenced = new AtomicInteger();
        assertThat(writer.postPackage(TARGET, publication, (ids, done) -> fenced.incrementAndGet() > 0))
                .isEqualTo(publication.notSent(CopyNotSentReason.RATE_LIMITED));
        assertThat(fenced).as("no write of the package started").hasValue(0);
    }

    private long draftsAsked() {
        return provider.posts().stream()
                .filter(call -> call.path().endsWith("/draft_notes"))
                .count();
    }

    @Test
    void shouldReadTheMergeRequestHeadFromGitLabNotFromThisServer() {
        provider.head(42, "c".repeat(40));
        assertThat(writer.liveHead(TARGET)).isEqualTo(LiveHead.CURRENT);

        provider.head(42, "d".repeat(40));
        assertThat(writer.liveHead(TARGET)).isEqualTo(LiveHead.MOVED);

        provider.head(42, null);
        assertThat(writer.liveHead(TARGET)).isEqualTo(LiveHead.READ_FAILED);
    }

    @Test
    void shouldReportAnotherMergeRequestThatGitLabGaveTheReviewedNumber() {
        provider.head(42, "c".repeat(40));
        provider.mergeRequestId(42, 4242);

        assertThat(writer.liveHead(TARGET)).isEqualTo(LiveHead.REPLACED);
    }

    @Test
    void shouldWaitWhenGitLabAnswersTheMergeRequestWithoutItsGlobalId() {
        provider.head(42, "c".repeat(40));
        provider.withholdMergeRequestId(42, true);

        assertThat(writer.liveHead(TARGET)).isEqualTo(LiveHead.READ_FAILED);
    }

    @Test
    void shouldSeeAPushOnTheSourceBranchBeforeGitLabRefreshesTheMergeRequest() {
        provider.head(42, "c".repeat(40));
        provider.branchHead(42, "d".repeat(40));
        assertThat(writer.liveHead(TARGET)).isEqualTo(LiveHead.MOVED);
    }

    @Test
    void shouldAcceptTheReviewedHeadOfAMergedRequestAfterSourceBranchDeletion() {
        provider.head(42, "c".repeat(40));
        provider.merge(42);
        provider.deleteBranch(42);

        assertThat(writer.liveHead(TARGET)).isEqualTo(LiveHead.CURRENT);
    }

    @Test
    void shouldReportTheMissingSourceBranchOfAnOpenRequest() {
        provider.head(42, "c".repeat(40));
        provider.deleteBranch(42);

        assertThat(writer.liveHead(TARGET)).isEqualTo(LiveHead.SOURCE_BRANCH_MISSING);
    }

    @Test
    void shouldAcceptTheReviewedHeadWhenMergeAndBranchDeletionHappenDuringTheCheck() {
        provider.head(42, "c".repeat(40));
        provider.mergeAndDeleteOnBranchRead(42);

        assertThat(writer.liveHead(TARGET)).isEqualTo(LiveHead.CURRENT);
    }

    @Test
    void shouldReportAMergedRequestWithADifferentDiffHeadAsMoved() {
        provider.head(42, "d".repeat(40));
        provider.merge(42);
        provider.deleteBranch(42);

        assertThat(writer.liveHead(TARGET)).isEqualTo(LiveHead.MOVED);
    }

    @Test
    void shouldKeepTheOpenRequestHeadUnknownWhenTheSourceRepositoryIsUnreadable() {
        provider.head(42, "c".repeat(40));
        provider.hideSourceRepository(42);

        assertThat(writer.liveHead(TARGET)).isEqualTo(LiveHead.READ_FAILED);
    }

    @Test
    void shouldWaitForTheHeadWhenGitLabLimitsItsRead() {
        when(provider.graphQl().graphQl(any()))
                .thenReturn(ScriptedGraphQlClient.of(request -> Mono.error(new GraphQlTransportException(
                        "limited", new ProviderReply.ThrottleException(Instant.EPOCH), mock(GraphQlRequest.class)))));

        assertThat(writer.liveHead(TARGET)).isEqualTo(LiveHead.RATE_LIMITED);
    }

    @Test
    void shouldKeepTheOtherLineInPlaceWhenOneAnchorIsOutsideTheDiff() {
        var retained = note("retained", new CommentAnchor("new.java", null, 21, CommentAnchor.Side.NEW));
        var absent = note("absent", new CommentAnchor("old.java", 78, 80, CommentAnchor.Side.OLD));
        var publication = new CommentBatch(null, List.of(absent, retained));
        var result = writer.postPackage(TARGET, publication, (ids, done) -> true);
        assertThat(result.receipts())
                .extracting(CopyReceipt::actualKind)
                .containsExactly(CopyForm.FILE_NOTE, CopyForm.LINE_NOTE);
        assertThat(result.receipts().getFirst().disposition()).isEqualTo(CopyDisposition.FELL_BACK);
        assertThat(provider.threads().on(ScriptedGitLabNotes.mergeRequest(42)))
                .anySatisfy(comment ->
                        assertThat(comment.body()).contains("/-/blob/" + "a".repeat(40) + "/old.java#L78-80"));
        assertThat(provider.bulkPublications()).isOne();
    }

    @Test
    void shouldStageTheLinkedNoteAfterAnExplicitPositionRefusalAndPublishOnce() {
        provider.rejectPositions(true);
        var publication = publication();
        var result = writer.postPackage(TARGET, publication, (ids, done) -> true);
        assertThat(result.receipts()).hasSize(3).allMatch(CopyReceipt::acknowledged);
        assertThat(result.receipts())
                .filteredOn(receipt -> receipt.disposition() == CopyDisposition.FELL_BACK)
                .singleElement()
                .satisfies(receipt -> assertThat(receipt.actualKind()).isEqualTo(CopyForm.FILE_NOTE));
        assertThat(provider.threads().on(ScriptedGitLabNotes.mergeRequest(42)))
                .anySatisfy(
                        comment -> assertThat(comment.body()).contains("/-/blob/" + "c".repeat(40) + "/new.java#L21"));
        assertThat(writer.findPosted(TARGET, publication)).hasSize(3).allMatch(CopyReceipt::acknowledged);
        assertThat(provider.bulkPublications()).isOne();
        assertThat(provider.pendingDrafts()).isZero();
    }

    @Test
    void shouldAdoptOnlyTheExactLinkedDraftAfterItLostItsAnswer() {
        provider.rejectPositions(true);
        provider.loseDraftAnswer(2);
        var publication = publication();
        var first = writer.postPackage(TARGET, publication, (ids, done) -> true);
        assertThat(first.receipts()).allMatch(CopyReceipt::unconfirmed);
        assertThat(provider.pendingDrafts()).isOne();
        assertThat(provider.bulkPublications()).isZero();

        var retry = writer.postPackage(TARGET, publication, (ids, done) -> true);
        assertThat(retry.receipts()).hasSize(3).allMatch(CopyReceipt::acknowledged);
        assertThat(provider.pendingDrafts()).isZero();
        assertThat(provider.bulkPublications()).isOne();
        assertThat(provider.threads().on(ScriptedGitLabNotes.mergeRequest(42))).hasSize(3);
    }

    @Test
    void shouldRespectARevokedFenceBeforeTheAlternativeDraft() {
        provider.rejectPositions(true);
        var checks = new AtomicInteger();
        var publication = publication();
        assertThat(writer.postPackage(TARGET, publication, (ids, done) -> checks.incrementAndGet() < 3))
                .isEqualTo(publication.notSent(CopyNotSentReason.DRAFTS_DISCARDED));
        assertThat(checks.get()).isEqualTo(3);
        assertThat(provider.bulkPublications()).isZero();
        assertThat(provider.pendingDrafts()).isZero();
    }

    @Test
    void shouldNotChangePlacementOnRateLimit() {
        provider.failDraft(1);
        writer.postPackage(TARGET, publication(), (ids, done) -> true);
        assertThat(provider.bulkPublications()).isZero();
        assertThat(provider.threads().on(ScriptedGitLabNotes.mergeRequest(42))).isEmpty();
    }

    /** The package of a later review on the same merge request. */
    private static CommentBatch otherPublication() {
        return new CommentBatch(
                new SummaryComment(
                        ScmFeedbackFixtures.copyId("other-summary"),
                        "A later review summary.",
                        "other-summary",
                        FeedbackTestMarkers.marker("other-summary", "summary")),
                List.of(
                        note("other-line", new CommentAnchor("new.java", null, 21, CommentAnchor.Side.NEW)),
                        note("other-file", new CommentAnchor("new.java", null, null, CommentAnchor.Side.NEW))));
    }

    private static CommentBatch publication() {
        return new CommentBatch(
                new SummaryComment(ScmFeedbackFixtures.copyId("summary"), "Review summary.", "summary", MARKER),
                List.of(
                        note("line", new CommentAnchor("new.java", null, 21, CommentAnchor.Side.NEW)),
                        note("file", new CommentAnchor("new.java", null, null, CommentAnchor.Side.NEW))));
    }

    private static InlineComment note(String key, CommentAnchor anchor) {
        return note(key, anchor, "Feedback for @everyone.");
    }

    private static InlineComment note(String key, CommentAnchor anchor, String body) {
        return ScmFeedbackFixtures.workNote(anchor, body, key);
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
}
