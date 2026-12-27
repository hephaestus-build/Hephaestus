package de.tum.cit.aet.hephaestus.delivery.scm.gitlab.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.delivery.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.delivery.scm.feedback.ScmCommentTargetResolver;
import de.tum.cit.aet.hephaestus.delivery.scm.feedback.ScmFeedbackFixtures;
import de.tum.cit.aet.hephaestus.delivery.spi.CommentAnchor;
import de.tum.cit.aet.hephaestus.delivery.spi.CommentBatch;
import de.tum.cit.aet.hephaestus.delivery.spi.CopyForm;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.InlineComment;
import de.tum.cit.aet.hephaestus.mentor.feedback.AbstractFeedbackDeliveryIntegrationTest;
import de.tum.cit.aet.hephaestus.mentor.feedback.CommentSides;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackProviderReadback;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.FeedbackOwnCopyEditor;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.FeedbackReadbackMeters;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.FeedbackSendService;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.FeedbackTargetResolver;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.PostedCopyCorrector;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.platform.egress.SilentModeQuery;
import de.tum.cit.aet.hephaestus.reviews.review.FeedbackReviews;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.testconfig.ItemFixtures;
import de.tum.cit.aet.hephaestus.work.contract.Evidence;
import de.tum.cit.aet.hephaestus.work.contract.WorkItems;
import de.tum.cit.aet.hephaestus.work.registry.ItemSourceRegistry;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.work.spi.ItemSource;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import reactor.core.publisher.Mono;

class GitLabLineNoteWriterIntegrationTest extends AbstractFeedbackDeliveryIntegrationTest {
    enum MergeRequestCase {
        COMMAND,
        DELETED_COMMAND,
        INTERNAL_COMMAND,
        OPEN,
        REJECTED_POSITION,
        MERGED_WITHOUT_BRANCH,
        OPEN_WITHOUT_BRANCH
    }

    @ParameterizedTest
    @EnumSource(MergeRequestCase.class)
    void shouldPublishTheCompleteCheckedPackageOrRecordWhyItStopped(MergeRequestCase scenario) {
        String base = "a".repeat(40);
        String head = "c".repeat(40);
        String start = "b".repeat(40);
        boolean command = switch (scenario) {
            case COMMAND, DELETED_COMMAND, INTERNAL_COMMAND -> true;
            default -> false;
        };
        var reviewed = ScmVersion.pullRequest(base, head, "Test", null);
        var checks = mapper.createObjectNode();
        if (command)
            checks.putObject("commentAnswer")
                    .put("kind", "GITLAB")
                    .put("commentId", 87L)
                    .put("address", "gid://gitlab/MergeRequest/42 gid://gitlab/Discussion/d87");
        jdbc.update(
                "UPDATE review SET item_version = ?, base_version = ?, checks = checks || CAST(? AS jsonb)"
                        + " WHERE workspace_id = ? AND id = ?",
                reviewed.value(),
                base,
                checks.toString(),
                workspace.getId(),
                reviewId);
        var source = mock(ItemSource.class);
        when(source.supports(any())).thenReturn(true);
        when(source.pin(any(), any()))
                .thenAnswer(call -> ItemFixtures.snapshot(call.getArgument(0), Map.of())
                        .version(call.getArgument(1))
                        .integration(new WorkspaceConnectionRef(IntegrationKind.GITLAB, workspace.getId(), null, 1L))
                        .build());
        var place = new Evidence.Place(
                IntegrationKind.GITLAB.name(), "https://gitlab.example.test", "group/project!42", 42L, base, head);
        doReturn(Optional.of(place)).when(workEvidence).place(workspace.getId(), itemId, reviewed.value(), base);
        var resolution = new FeedbackTargetResolver(
                context.getBean(WorkItems.class),
                context.getBean(FeedbackReviews.class),
                new ItemSourceRegistry(List.of(source)),
                workEvidence);
        assertThat(context.getBean(ReviewSnapshotQuery.class).requestedByComment(workspace.getId(), reviewId, itemId))
                .isEqualTo(command);
        prepare(true);
        target = resolution.resolve(current());
        var guard = mock(OutboundEgressGuard.class);
        var targets = mock(ScmCommentTargetResolver.class);
        when(targets.subject(target, IntegrationKind.GITLAB)).thenReturn("group/project!42");
        when(targets.nativeId(target, IntegrationKind.GITLAB)).thenReturn(42L);
        var gitlab = new ScriptedGitLabNotes(guard, targets);
        String mr = ScriptedGitLabNotes.mergeRequest(42);
        gitlab.threads().publish(mr, "gid://gitlab/Note/87", "/hephaestus review");
        if (scenario == MergeRequestCase.DELETED_COMMAND) gitlab.threads().delete(mr, "gid://gitlab/Note/87");
        if (scenario == MergeRequestCase.INTERNAL_COMMAND) gitlab.internal("gid://gitlab/Note/87");
        gitlab.rejectPositions(scenario == MergeRequestCase.REJECTED_POSITION);
        gitlab.head(42, head);
        if (scenario == MergeRequestCase.MERGED_WITHOUT_BRANCH) gitlab.merge(42);
        if (scenario == MergeRequestCase.MERGED_WITHOUT_BRANCH || scenario == MergeRequestCase.OPEN_WITHOUT_BRANCH)
            gitlab.deleteBranch(42);
        var reads = new AtomicInteger();
        var connections =
                GitLabCallsFixture.connected(workspace.getId(), "https://gitlab.example.test", "synthetic-token");
        // The writer reads the diff versions through the connection of its package.
        var calls = GitLabCallsFixture.answeredBy(connections, request -> {
            if (!request.url().getPath().contains("/versions")) return gitlab.exchange(request);
            assertThat(request.url().getRawPath()).contains("group%2Fproject/merge_requests/42/versions");
            String version = "{\"id\":1,\"state\":\"collected\",\"base_commit_sha\":\"" + base
                    + "\",\"head_commit_sha\":\"" + head
                    + "\",\"start_commit_sha\":\"" + start
                    + "\",\"diffs\":[{\"old_path\":\"src/A.java\",\"new_path\":\"src/Renamed.java\",\"renamed_file\":true,\"diff\":\"@@ -10,3 +10,3 @@\\n context\\n-old\\n+new\\n last\\n\"}]}";
            reads.incrementAndGet();
            return Mono.just(ClientResponse.create(HttpStatus.OK)
                    .header("Content-Type", "application/json")
                    .body(
                            request.url().getPath().endsWith("/1")
                                    ? version
                                    : "[{\"id\":2,\"base_commit_sha\":\"" + base + "\",\"head_commit_sha\":\""
                                            + "d".repeat(40) + "\",\"start_commit_sha\":\"" + start + "\"},"
                                            + version
                                            + "]")
                    .build());
        });
        var writer = new GitLabLineNoteWriter(
                GitLabCallsFixture.withGraphQlOf(gitlab.graphQl(), calls),
                new GitLabNotesApi(guard),
                guard,
                targets,
                new GitLabDiffVersionReader(),
                ScmFeedbackFixtures.formatter());
        var corrector = new PostedCopyCorrector(
                copies, visibility, List.of(gitlab.channel()), List.of(writer), corrections, resolution);
        sender = sender(new FeedbackSendService(
                transactions,
                resolution,
                List.of(writer),
                corrector,
                new FeedbackReadbackMeters(new SimpleMeterRegistry()),
                mock(FeedbackProviderReadback.class),
                mock(FeedbackOwnCopyEditor.class),
                gate,
                mock(SilentModeQuery.class),
                Clock.systemUTC()));
        sender.send(workspace.getId(), feedbackId);
        if (scenario == MergeRequestCase.OPEN_WITHOUT_BRANCH) {
            assertThat(current().getState()).isEqualTo(FeedbackState.WITHHELD);
            assertThat(current().getStopReason()).isEqualTo(FeedbackStopReason.SOURCE_BRANCH_MISSING);
            assertThat(children()).hasSize(2).allSatisfy(copy -> {
                assertThat(copy.getState()).isEqualTo(FeedbackCopyState.WITHHELD);
                assertThat(copy.getStopReason()).isEqualTo(FeedbackStopReason.SOURCE_BRANCH_MISSING);
                assertThat(copy.getWriteStartedAt()).isNull();
            });
            assertThat(gitlab.bulkPublications()).isZero();
            assertThat(reads.get()).isZero();
            return;
        }
        if (scenario == MergeRequestCase.REJECTED_POSITION) {
            assertThat(current().getState()).isEqualTo(FeedbackState.DELIVERED);
            assertThat(children().get(1).getKind()).isEqualTo(FeedbackCopyKind.FILE_NOTE);
            assertThat(gitlab.threads().on(ScriptedGitLabNotes.mergeRequest(42)))
                    .hasSize(3)
                    .anySatisfy(
                            comment -> assertThat(comment.body()).contains("/-/blob/" + base + "/src/A.java#L10-12"));
            assertThat(gitlab.bulkPublications()).isOne();
            return;
        }
        assertThat(current().getState()).isEqualTo(FeedbackState.DELIVERED);
        assertThat(gitlab.bulkPublications()).isEqualTo(1);
        var copy = children().get(1);
        assertThat(copy.getKind()).isEqualTo(FeedbackCopyKind.LINE_NOTE);
        assertThat(copy.getWriteStartedAt()).isNotNull();
        assertThat(reads.get()).isEqualTo(2);
        String writeMarker = Objects.requireNonNull(copy.getWriteMarker());
        var marker = DeliveryKeys.workMarkerOf(writeMarker).orElseThrow();
        var note = new InlineComment(
                copy.getId(),
                new CommentAnchor(
                        Objects.requireNonNull(copy.getPath()),
                        copy.getStartLine(),
                        copy.getEndLine(),
                        CommentSides.forComment(copy.getSide())),
                Objects.requireNonNull(copy.getBody()),
                marker.key() + ":" + marker.part(),
                writeMarker);
        assertThat(writer.findPosted(target, new CommentBatch(null, List.of(note))))
                .singleElement()
                .satisfies(receipt -> {
                    assertThat(receipt.externalRef()).isEqualTo(copy.getExternalRef());
                    assertThat(receipt.actualKind()).isEqualTo(CopyForm.LINE_NOTE);
                });
        var summary = children().getFirst();
        assertThat(summary.getKind()).isEqualTo(FeedbackCopyKind.SUMMARY);
        assertThat(summary.getState()).isEqualTo(FeedbackCopyState.POSTED);
        assertThat(copy.getState()).isEqualTo(FeedbackCopyState.POSTED);
        assertThat(summary.getThreadRef())
                .isEqualTo(scenario == MergeRequestCase.COMMAND ? "gid://gitlab/Discussion/d87" : null);
        assertThat(DeliveryKeys.workMarkerOf(Objects.requireNonNull(summary.getWriteMarker()))
                        .orElseThrow()
                        .key())
                .isEqualTo(marker.key());
        assertThat(gitlab.threads().on(mr))
                .hasSize(scenario == MergeRequestCase.DELETED_COMMAND ? 2 : 3)
                .filteredOn(comment -> comment.body().contains(Objects.requireNonNull(summary.getWriteMarker())))
                .singleElement()
                .satisfies(comment -> {
                    assertThat(comment.body()).contains("Add a focused regression test.");
                    assertThat(comment.id()).isEqualTo(summary.getExternalRef());
                    assertThat(gitlab.isInternal(comment.id()))
                            .isEqualTo(scenario == MergeRequestCase.INTERNAL_COMMAND);
                    if (scenario == MergeRequestCase.COMMAND)
                        assertThat(gitlab.discussionOf(comment.id())).isEqualTo("d87");
                    else assertThat(gitlab.discussionOf(comment.id())).isNotEqualTo("d87");
                });
        assertThat(gitlab.isInternal(Objects.requireNonNull(copy.getExternalRef())))
                .isFalse();
        assertThat(gitlab.discussionOf(Objects.requireNonNull(copy.getExternalRef())))
                .isNotEqualTo("d87");
        // The old-side range 10-12 is one native range thread.
        assertThat(copy.getExternalRef()).startsWith("gid://gitlab/DiffNote/");
        assertThat(gitlab.threads().on(ScriptedGitLabNotes.mergeRequest(42)))
                .filteredOn(comment -> comment.id().equals(copy.getExternalRef()))
                .singleElement()
                .satisfies(comment -> assertThat(comment.body()).contains(GitLabLineNoteWriter.RANGE_PLACEMENT));
    }
}
