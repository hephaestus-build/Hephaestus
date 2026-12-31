package de.tum.cit.aet.hephaestus.reviews.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.reviews.adapter.PracticesPrivacyRepository.ErasedOfItem;
import de.tum.cit.aet.hephaestus.reviews.adapter.PracticesPrivacyRepository.LockedReview;
import de.tum.cit.aet.hephaestus.reviews.contract.ResultsErased;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewTermination;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackErasure;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultErasureCause;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Reviews locks the results in id order, then the mentor erases the feedback that cites them, then Reviews deletes the
 * results: the order that composition takes them in.
 */
@Tag("unit")
class DerivedResultEraserOrderTest {
    private static final long WORKSPACE = 7L;

    private final PracticesPrivacyRepository rows = mock(PracticesPrivacyRepository.class);
    private final FeedbackErasure erasure = mock(FeedbackErasure.class);
    private final ResultRepository results = mock(ResultRepository.class);
    private final ConversationContextLocks context = mock(ConversationContextLocks.class);
    private final ReviewTermination termination = mock(ReviewTermination.class);
    private final EndedVersionRepository reviews = mock(EndedVersionRepository.class);
    private final ItemIndexService items = mock(ItemIndexService.class);
    private final List<Object> events = new ArrayList<>();
    private final DerivedResultEraser eraser = new DerivedResultEraser(
            rows, Optional.empty(), termination, reviews, erasure, results, context, items, events::add);

    @Test
    void shouldNeverExpandAnEmptyImportToAllSavedTrialsOrReviews() {
        var source = new WorkspaceConnectionRef(IntegrationKind.OUTLINE, WORKSPACE, null, 27L);
        eraser.erase(WORKSPACE, ErasedWork.imports(source));
        verify(items).imports(source);
        verify(rows).lockReviews(WORKSPACE, "%", false, new Long[0], null, null);
        verify(rows).eraseCases(WORKSPACE, null, new Long[0]);
        verify(rows).resultIds(WORKSPACE, "%", false, new Long[0], null);
    }

    @Test
    void shouldExpireOnlyTheSavedTrialsAndResultsOfTheImportedDocument() {
        var source = new WorkspaceConnectionRef(IntegrationKind.OUTLINE, WORKSPACE, null, 27L);
        var local = List.of(101L);
        when(items.documentImports(source, local)).thenReturn(List.of(56L));
        eraser.expire(WORKSPACE, ErasedWork.documents(source, local));
        verify(rows).lockReviews(WORKSPACE, "docs.document", false, new Long[] {56L}, null, null);
        verify(rows).eraseCases(WORKSPACE, "docs.document", new Long[] {56L});
        verify(rows).resultIds(WORKSPACE, "docs.document", false, new Long[] {56L}, null);
    }

    @Test
    void shouldEraseTheFeedbackBetweenTheResultLocksAndTheResultDelete() {
        var ids = List.of(UUID.randomUUID(), UUID.randomUUID());
        var selected = ids.toArray(UUID[]::new);
        var problems = List.of(UUID.randomUUID());
        var item = mock(ErasedOfItem.class);
        when(item.getItemId()).thenReturn(41L);
        when(item.getSince()).thenReturn(Instant.EPOCH);
        when(rows.itemsOf(WORKSPACE, selected)).thenReturn(List.of(item));
        when(rows.lockSightedProblems(WORKSPACE, selected)).thenReturn(problems);
        var sighted = new FeedbackErasure.Sighted(List.of(41L), problems);
        when(erasure.eraseBasedOn(WORKSPACE, ids, sighted, ResultErasureCause.WITHDRAWAL))
                .thenReturn(3);
        when(rows.deleteResults(WORKSPACE, selected)).thenReturn(2);

        assertThat(eraser.erase(WORKSPACE, ids, ResultErasureCause.WITHDRAWAL)).isEqualTo(5);

        var order = inOrder(context, results, erasure, rows);
        order.verify(context).requireExcluded(WORKSPACE);
        order.verify(results).lockInIdOrder(WORKSPACE, selected);
        order.verify(rows).lockSightedProblems(WORKSPACE, selected);
        order.verify(erasure).eraseBasedOn(WORKSPACE, ids, sighted, ResultErasureCause.WITHDRAWAL);
        order.verify(results).keepReplaced(WORKSPACE, selected);
        order.verify(rows).deleteResults(WORKSPACE, selected);
    }

    /** A result stored before the review locks is selected after them, and none is stored later. */
    @Test
    void shouldStopTheOpenReviewsOfTheWorkBeforeItSelectsTheResults() {
        var open = review("RUNNING");
        var ended = review("COMPLETE");
        var work = ErasedWork.DOCUMENTS;
        when(rows.lockReviews(WORKSPACE, "docs.%", true, new Long[0], null, null))
                .thenReturn(List.of(open, ended));

        eraser.erase(WORKSPACE, work);

        var order = inOrder(context, rows, termination, reviews);
        order.verify(context).requireExcluded(WORKSPACE);
        order.verify(rows).lockReviews(WORKSPACE, "docs.%", true, new Long[0], null, null);
        order.verify(termination).cancel(WORKSPACE, open.getId());
        order.verify(rows).resultIds(WORKSPACE, "docs.%", true, new Long[0], null);
        order.verify(reviews).clearTrialReports(WORKSPACE, new UUID[] {open.getId(), ended.getId()});
        verifyNoMoreInteractions(termination, items);
    }

    @Test
    void shouldResolveSourcesOnceInsideTheFenceAndKeepThePersonForBothSelections() {
        var work = ErasedWork.of(new ItemKind("chat.thread"), List.of(32L, 33L)).about(15L, null);
        var indexed = new ItemIndexService.Source("chat.thread", 32L);
        var sources = List.of(indexed, new ItemIndexService.Source("chat.thread", 33L));
        when(items.idsOfSources(WORKSPACE, sources)).thenReturn(Map.of(41L, indexed));

        eraser.erase(WORKSPACE, work);

        var order = inOrder(context, items, rows);
        order.verify(context).requireExcluded(WORKSPACE);
        order.verify(items).idsOfSources(WORKSPACE, sources);
        order.verify(rows).lockReviews(WORKSPACE, "chat.thread", false, new Long[] {41L}, 15L, null);
        order.verify(rows).resultIds(WORKSPACE, "chat.thread", false, new Long[] {41L}, 15L);
        verifyNoMoreInteractions(items);
    }

    private static LockedReview review(String status) {
        var id = UUID.randomUUID();
        return new LockedReview() {
            @Override
            public UUID getId() {
                return id;
            }

            @Override
            public String getStatus() {
                return status;
            }
        };
    }

    /** A Mentor and the session of the item can repeat what they read, and no row shows that. */
    @Test
    void shouldTellTheSessionsOfTheErasedResultsUnlessRetentionErases() {
        var ids = List.of(UUID.randomUUID());
        var since = Instant.parse("2026-01-02T00:00:00Z");
        var item = mock(ErasedOfItem.class);
        when(item.getItemId()).thenReturn(41L);
        when(item.getSince()).thenReturn(since);
        var later = mock(ErasedOfItem.class);
        when(later.getItemId()).thenReturn(40L);
        when(later.getSince()).thenReturn(since.plusSeconds(1));
        when(rows.itemsOf(WORKSPACE, ids.toArray(UUID[]::new))).thenReturn(List.of(later, item));

        eraser.erase(WORKSPACE, ids, ResultErasureCause.RETENTION);
        assertThat(events).isEmpty();

        eraser.erase(WORKSPACE, ids, ResultErasureCause.WITHDRAWAL);
        assertThat(events).singleElement().isInstanceOfSatisfying(ResultsErased.class, event -> {
            assertThat(event.workspaceId()).isEqualTo(WORKSPACE);
            assertThat(event.items()).isEqualTo(Set.of(41L, 40L));
            assertThat(event.since()).isEqualTo(since);
        });
    }

    /** A session names what it read of a result by the work of the result. */
    @Test
    void shouldTellTheSessionsOfOtherWorkWhoseResultQuotesAnErasedItem() {
        var source = new WorkspaceConnectionRef(IntegrationKind.OUTLINE, WORKSPACE, null, 27L);
        var since = Instant.parse("2026-01-02T00:00:00Z");
        var quoting = mock(ErasedOfItem.class);
        when(quoting.getItemId()).thenReturn(41L);
        when(quoting.getSince()).thenReturn(since);
        when(items.imports(source)).thenReturn(List.of(56L));
        when(rows.quoting(WORKSPACE, new Long[] {56L})).thenReturn(List.of(quoting));

        eraser.erase(WORKSPACE, ErasedWork.imports(source));

        assertThat(events).singleElement().isInstanceOfSatisfying(ResultsErased.class, event -> {
            assertThat(event.items()).isEqualTo(Set.of(41L));
            assertThat(event.since()).isEqualTo(since);
        });
        var order = inOrder(rows);
        order.verify(rows).quoting(WORKSPACE, new Long[] {56L});
        order.verify(rows).endQuotesOf(WORKSPACE, new Long[] {56L});
    }

    @Test
    void shouldLeaveTheConversationFenceToTheCallerWhenRetentionErases() {
        var ids = List.of(UUID.randomUUID());

        eraser.erase(WORKSPACE, ids, ResultErasureCause.RETENTION);

        verify(context, never()).requireExcluded(WORKSPACE);
        verify(erasure).eraseBasedOn(eq(WORKSPACE), eq(ids), any(), eq(ResultErasureCause.RETENTION));
    }

    @Test
    void shouldTouchNothingWithoutResults() {
        assertThat(eraser.erase(WORKSPACE, List.of(), ResultErasureCause.WITHDRAWAL))
                .isZero();

        verify(erasure, never()).eraseBasedOn(anyLong(), any(), any(), any());
        verify(rows, never()).deleteResults(anyLong(), any());
    }
}
