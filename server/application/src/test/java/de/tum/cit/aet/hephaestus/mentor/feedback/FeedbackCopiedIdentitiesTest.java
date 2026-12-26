package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustodyQuery;
import de.tum.cit.aet.hephaestus.mentor.basis.PrivateSources;
import de.tum.cit.aet.hephaestus.reviews.review.CopyAssignment;
import de.tum.cit.aet.hephaestus.reviews.review.CopyAssignments;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultHistoryQuery;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

@Tag("unit")
class FeedbackCopiedIdentitiesTest {
    @Test
    void shouldRefuseFeedbackErasedWhileWaitingForItsReceipts() {
        var feedback = mock(FeedbackRepository.class);
        var custody = mock(HistoryCustodyQuery.class);
        var assignments = mock(CopyAssignments.class);
        var review = UUID.randomUUID();
        var job = UUID.randomUUID();
        when(assignments.own(1L, review)).thenReturn(List.of(new CopyAssignment(job, null)));
        var identities = new FeedbackCopiedIdentities(
                feedback,
                mock(FeedbackCopiedIdentityRepository.class),
                assignments,
                custody,
                mock(ResultHistoryQuery.class));
        var earlier = Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(1L)
                .developerId(2L)
                .build();
        var ids = Set.of(earlier.getId());
        var read = new PrivateSources(Set.of(), ids, true);
        when(feedback.findByWorkspaceIdAndIdIn(1L, ids)).thenReturn(List.of(earlier));
        when(feedback.lockAllByIdInAndWorkspaceId(ids, 1L)).thenReturn(List.of());

        assertThatThrownBy(() -> identities.privateCall(1L, review, 2L, read, Set.of()))
                .isInstanceOfSatisfying(ResponseStatusException.class, refusal -> {
                    assertThat(refusal.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(refusal.getReason()).isEqualTo("An earlier feedback text is no longer available.");
                });

        var order = inOrder(feedback, custody);
        order.verify(feedback).findByWorkspaceIdAndIdIn(1L, ids);
        order.verify(custody).findEach(1L, List.of(job));
        order.verify(feedback).lockAllByIdInAndWorkspaceId(ids, 1L);
    }
}
