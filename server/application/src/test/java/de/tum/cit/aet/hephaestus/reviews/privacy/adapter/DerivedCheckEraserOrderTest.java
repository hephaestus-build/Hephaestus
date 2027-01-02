package de.tum.cit.aet.hephaestus.reviews.privacy.adapter;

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

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections.EndedConnections;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.reviews.checks.CriterionChecks;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.ChecksErased;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckErasureCause;
import de.tum.cit.aet.hephaestus.reviews.privacy.adapter.PracticesPrivacyRepository.ErasedOfItem;
import de.tum.cit.aet.hephaestus.reviews.privacy.adapter.PracticesPrivacyRepository.LockedReview;
import de.tum.cit.aet.hephaestus.reviews.privacy.spi.FeedbackErasure;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewTermination;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Reviews locks the checks in id order, then the mentoring module erases the feedback that cites them, then Reviews deletes the
 * checks: the order that composition takes them in.
 */
@Tag("unit")
class DerivedCheckEraserOrderTest {
    private static final long WORKSPACE = 7L;

    private final PracticesPrivacyRepository rows = mock(PracticesPrivacyRepository.class);
    private final FeedbackErasure erasure = mock(FeedbackErasure.class);
    private final CheckRepository checks = mock(CheckRepository.class);
    private final ConversationContextLocks context = mock(ConversationContextLocks.class);
    private final ReviewTermination termination = mock(ReviewTermination.class);
    private final EndedVersionRepository reviews = mock(EndedVersionRepository.class);
    private final ItemIndexService items = mock(ItemIndexService.class);
    private final List<Object> events = new ArrayList<>();
    private final DerivedCheckEraser eraser = new DerivedCheckEraser(
            rows,
            Optional.empty(),
            termination,
            reviews,
            erasure,
            checks,
            context,
            items,
            events::add,
            mock(CriterionChecks.class));

    @Test
    void shouldEraseOnlyConnectedFigmaFilesWhenTheWorkspaceAlsoHasSubmittedBoards() {
        var source = new WorkspaceConnectionRef(IntegrationKind.FIGMA, WORKSPACE, null, 27L);
        var disconnect = new ConnectionCheckErasure(eraser, mock(EndedConnections.class));
        when(items.imports(source)).thenReturn(List.of(56L));
        assertThat(disconnect.covers(IntegrationKind.FIGMA)).isTrue();
        disconnect.erase(source);
        verify(rows).lockReviews(WORKSPACE, null, false, new Long[] {56L}, null, null);
        verify(rows).eraseCases(WORKSPACE, null, new Long[] {56L});
        verify(rows).checkIds(WORKSPACE, null, false, new Long[] {56L}, null);
    }

    @Test
    void shouldNeverExpandAnEmptyImportToAllSavedTrialsOrReviews() {
        var source = new WorkspaceConnectionRef(IntegrationKind.OUTLINE, WORKSPACE, null, 27L);
        eraser.erase(WORKSPACE, ErasedWork.imports(source));
        verify(items).imports(source);
        verify(rows).lockReviews(WORKSPACE, null, false, new Long[0], null, null);
        verify(rows).eraseCases(WORKSPACE, null, new Long[0]);
        verify(rows).checkIds(WORKSPACE, null, false, new Long[0], null);
    }

    @Test
    void shouldExpireOnlyTheSavedTrialsAndChecksOfTheImportedDocument() {
        var source = new WorkspaceConnectionRef(IntegrationKind.OUTLINE, WORKSPACE, null, 27L);
        var local = List.of(56L);
        eraser.expire(WORKSPACE, ErasedWork.documents(source, local));
        verify(rows).lockReviews(WORKSPACE, ItemKind.DOCUMENT, false, new Long[] {56L}, null, null);
        verify(rows).eraseCases(WORKSPACE, ItemKind.DOCUMENT, new Long[] {56L});
        verify(rows).checkIds(WORKSPACE, ItemKind.DOCUMENT, false, new Long[] {56L}, null);
    }

    @Test
    void shouldEraseTheFeedbackBetweenTheCheckLocksAndTheCheckDelete() {
        var ids = List.of(UUID.randomUUID(), UUID.randomUUID());
        var selected = ids.toArray(UUID[]::new);
        var problems = List.of(UUID.randomUUID());
        var item = mock(ErasedOfItem.class);
        when(item.getItemId()).thenReturn(41L);
        when(item.getSince()).thenReturn(Instant.EPOCH);
        when(rows.itemsOf(WORKSPACE, selected)).thenReturn(List.of(item));
        when(rows.lockSightedProblems(WORKSPACE, selected)).thenReturn(problems);
        var sighted = new FeedbackErasure.Sighted(List.of(41L), problems);
        when(erasure.eraseBasedOn(WORKSPACE, ids, sighted, CheckErasureCause.WITHDRAWAL))
                .thenReturn(3);
        when(rows.deleteChecks(WORKSPACE, selected)).thenReturn(2);

        assertThat(eraser.erase(WORKSPACE, ids, CheckErasureCause.WITHDRAWAL)).isEqualTo(5);

        var order = inOrder(context, checks, erasure, rows);
        order.verify(context).requireExcluded(WORKSPACE);
        order.verify(checks).lockInIdOrder(WORKSPACE, selected);
        order.verify(rows).lockSightedProblems(WORKSPACE, selected);
        order.verify(erasure).eraseBasedOn(WORKSPACE, ids, sighted, CheckErasureCause.WITHDRAWAL);
        order.verify(checks).keepReplaced(WORKSPACE, selected);
        order.verify(rows).deleteChecks(WORKSPACE, selected);
    }

    /** A check stored before the review locks is selected after them, and none is stored later. */
    @Test
    void shouldStopTheOpenReviewsOfTheWorkBeforeItSelectsTheChecks() {
        var open = review("RUNNING");
        var ended = review("COMPLETE");
        var work = new ErasedWork(ItemKind.DOCUMENT, null, null, null, null);
        when(rows.lockReviews(WORKSPACE, ItemKind.DOCUMENT, true, new Long[0], null, null))
                .thenReturn(List.of(open, ended));

        eraser.erase(WORKSPACE, work);

        var order = inOrder(context, rows, termination, reviews);
        order.verify(context).requireExcluded(WORKSPACE);
        order.verify(rows).lockReviews(WORKSPACE, ItemKind.DOCUMENT, true, new Long[0], null, null);
        order.verify(termination).cancel(WORKSPACE, open.getId());
        order.verify(rows).checkIds(WORKSPACE, ItemKind.DOCUMENT, true, new Long[0], null);
        order.verify(reviews).clearTrialReports(WORKSPACE, new UUID[] {open.getId(), ended.getId()});
        verifyNoMoreInteractions(termination, items);
    }

    @Test
    void shouldKeepTheSameItemsAndPersonForBothSelectionsInsideTheFence() {
        var work =
                ErasedWork.of(new ItemKind("slack.thread"), List.of(32L, 33L)).about(15L, null);

        eraser.erase(WORKSPACE, work);

        var order = inOrder(context, rows);
        order.verify(context).requireExcluded(WORKSPACE);
        order.verify(rows).lockReviews(WORKSPACE, "slack.thread", false, new Long[] {32L, 33L}, 15L, null);
        order.verify(rows).checkIds(WORKSPACE, "slack.thread", false, new Long[] {32L, 33L}, 15L);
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

    /** A personal session and the session of the item can repeat what they read, and no row shows that. */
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

        eraser.erase(WORKSPACE, ids, CheckErasureCause.RETENTION);
        assertThat(events).isEmpty();

        eraser.erase(WORKSPACE, ids, CheckErasureCause.WITHDRAWAL);
        assertThat(events).singleElement().isInstanceOfSatisfying(ChecksErased.class, event -> {
            assertThat(event.workspaceId()).isEqualTo(WORKSPACE);
            assertThat(event.items()).isEqualTo(Set.of(41L, 40L));
            assertThat(event.since()).isEqualTo(since);
        });
    }

    /** A session names what it read of a check by the work of the check. */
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

        assertThat(events).singleElement().isInstanceOfSatisfying(ChecksErased.class, event -> {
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

        eraser.erase(WORKSPACE, ids, CheckErasureCause.RETENTION);

        verify(context, never()).requireExcluded(WORKSPACE);
        verify(erasure).eraseBasedOn(eq(WORKSPACE), eq(ids), any(), eq(CheckErasureCause.RETENTION));
    }

    @Test
    void shouldTouchNothingWithoutChecks() {
        assertThat(eraser.erase(WORKSPACE, List.of(), CheckErasureCause.WITHDRAWAL))
                .isZero();

        verify(erasure, never()).eraseBasedOn(anyLong(), any(), any(), any());
        verify(rows, never()).deleteChecks(anyLong(), any());
    }
}
