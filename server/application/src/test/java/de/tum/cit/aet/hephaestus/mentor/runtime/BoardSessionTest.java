package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.aimodels.runtime.SessionCallbacks.Binding;
import de.tum.cit.aet.hephaestus.mentor.board.BoardFeedbackStore;
import de.tum.cit.aet.hephaestus.mentor.board.BoardPost;
import de.tum.cit.aet.hephaestus.reviews.spi.AcceptedResultAccess;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.BoardFeedbackPort;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEvidence;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.Results;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewedBoards;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

@Tag("unit")
class BoardSessionTest {
    private final UUID review = UUID.randomUUID();
    private final UUID result = UUID.randomUUID();
    private final UUID version = UUID.randomUUID();
    private final Binding binding = new Binding(7, "mentor:4", 4, 1, "BOARD", review, result);
    private final WorkspaceLocks workspaces = mock(WorkspaceLocks.class);
    private final ReviewSnapshotQuery reviews = mock(ReviewSnapshotQuery.class);
    private final ReviewedBoards boards = mock(ReviewedBoards.class);
    private final Results results = mock(Results.class);
    private final SealedReviewReads reads = mock(SealedReviewReads.class);
    private final BoardFeedbackCommit policy = mock(BoardFeedbackCommit.class);
    private final RunModelRoutes routes = mock(RunModelRoutes.class);
    private final BoardFeedbackStore store = mock(BoardFeedbackStore.class);
    private final BoardFeedbackPort feedback = mock(BoardFeedbackPort.class);
    private final BoardSession session = new BoardSession(
            mock(PersonDataCopyFence.class),
            workspaces,
            mock(OwnerScope.class),
            reviews,
            boards,
            mock(AcceptedResultAccess.class),
            results,
            reads,
            policy,
            routes,
            store,
            feedback);

    @BeforeEach
    void allow() {
        when(workspaces.holdActive(7)).thenReturn(true);
        var item = new ItemRef(7, 9, new ItemKind(ItemKind.CAPTURED_BOARD), 13L, null, null);
        when(reviews.audienceFacts(7, review))
                .thenReturn(Optional.of(
                        new ReviewSnapshotQuery.AudienceFacts(ReviewKind.ITEM, ReviewOrigin.REQUEST, item)));
        when(boards.hold(7, 13)).thenReturn(true);
        var candidate = new ResultCandidate(
                5,
                6,
                9,
                version.toString(),
                null,
                ResultOutcome.MET,
                "Summary",
                "Explanation",
                new ResultEvidence(List.of(), null, null, List.of()),
                null,
                null,
                List.of());
        when(reads.forBoard(7, 13, review))
                .thenReturn(List.of(new SealedReviewReads.SealedBoardResult(
                        new AdmittedResultSnapshot(result, candidate, List.of()),
                        "Practice",
                        version,
                        Instant.EPOCH,
                        Map.of())));
        when(results.holdForBoard(7, List.of(version), List.of(result), List.of()))
                .thenReturn(Map.of(result, new Results.Held.Stands()));
        when(policy.allows(7, review, Set.of(5L))).thenReturn(true);
    }

    private ObjectNode request() {
        var body = JsonNodeFactory.instance.objectNode();
        var action = body.putObject("action")
                .put("review", review.toString())
                .put("result", result.toString())
                .put("decision", "3")
                .put("text", "Feedback");
        action.putObject("destination").put("kind", "app").put("id", "board:" + review);
        action.putObject("cause")
                .put("source", "review")
                .put("id", result + "/4")
                .put("at", Instant.EPOCH.toString());
        return body;
    }

    @Test
    void shouldConfirmOnlyTheSamePostOnReplay() {
        var post = UUID.randomUUID();
        when(store.write(any())).thenReturn(post);
        var body = request();
        var first = session.invoke(binding, "deliver", body);
        assertThat(first.path("nativeId").asString()).isEqualTo(post.toString());
        var written = ArgumentCaptor.forClass(BoardPost.class);
        verify(store).write(written.capture());
        var decision = written.getValue().requestId();
        when(store.recorded(7, 13, review))
                .thenReturn(Optional.of(new BoardFeedbackStore.Recorded(post, decision, "Feedback")));
        assertThat(session.invoke(binding, "deliver", body)).isEqualTo(first);
        var later = request();
        later.withObject("/action").put("decision", "4");
        assertThat(session.invoke(binding, "deliver", later).path("state").asString())
                .isEqualTo("refused");
        body.withObject("/action").put("text", "Changed");
        assertThat(session.invoke(binding, "deliver", body).path("state").asString())
                .isEqualTo("refused");
        verify(store).write(any());
        verify(feedback).delivered(7, review);
        assertThat(written.getValue().sources())
                .containsExactly(
                        new BoardPost.Source(BoardPost.Kind.VERSION, version, false),
                        new BoardPost.Source(BoardPost.Kind.RESULT, result, true));
    }

    @Test
    void shouldRefuseAReplacedVersionBeforeDisclosurePurchaseOrWrite() {
        when(boards.endedVersions(7, 13, List.of(version))).thenReturn(Set.of(version));
        var context = JsonNodeFactory.instance
                .objectNode()
                .put("op", "result")
                .put("review", review.toString())
                .put("id", result.toString());
        assertThatThrownBy(() -> session.invoke(binding, "context", context)).isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> session.pay(binding, "dispatch", route -> context))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> session.invoke(binding, "deliver", request())).isInstanceOf(SecurityException.class);
        verifyNoInteractions(routes, feedback, store);
    }

    @Test
    void shouldKeepTheQuietReasonOutOfTheBoardPost() {
        var body = request();
        var action = body.withObject("/action");
        action.remove("text");
        action.put("quiet", true).put("reason", "No change");
        var reply = session.invoke(binding, "deliver", body);
        assertThat(reply.path("nativeId").asString()).isEqualTo("quiet:3");
        verify(feedback).withheld(eq(7L), eq(review), any());
        verify(store).recorded(7, 13, review);
        verifyNoMoreInteractions(store);
    }

    @Test
    void shouldRejectAnotherDestinationOrAnExtraChannel() {
        var body = request();
        body.withObject("/action/destination").put("id", "board:" + UUID.randomUUID());
        assertThatThrownBy(() -> session.invoke(binding, "deliver", body)).isInstanceOf(SecurityException.class);
        var other = request();
        other.withObject("/action/destination").put("channel", "different room");
        assertThatThrownBy(() -> session.invoke(binding, "deliver", other)).isInstanceOf(SecurityException.class);
        verifyNoInteractions(feedback, store);
    }
}
