package de.tum.cit.aet.hephaestus.reviews.agent.context.providers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.context.HistoryCopies;
import de.tum.cit.aet.hephaestus.agentruns.context.HistoryCopy;
import de.tum.cit.aet.hephaestus.agentruns.practices.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.agentruns.practices.spi.HistoryCustodyQuery;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.reviews.agent.handler.RuntimeReviewTestData;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultHistoryEntry;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultHistoryQuery;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ReviewHistoryContentSourceTest extends BaseUnitTest {
    @Test
    void shouldAskForTheFrozenAssignmentAndCopyOnlyVouchedHistory() {
        var results = mock(ResultHistoryQuery.class);
        var copies = mock(HistoryCopies.class);
        var custody = mock(HistoryCustodyQuery.class);
        var assignment = RuntimeReviewTestData.assignment(5L, null);
        var vouched = mock(ResultHistoryEntry.class);
        var unknown = mock(ResultHistoryEntry.class);
        UUID kept = UUID.randomUUID();
        UUID erased = UUID.randomUUID();
        UUID expired = UUID.randomUUID();
        var person = new PersonCopyIdentity("GITHUB", "https://github.com", "42", null);
        // Only the job whose receipt still vouches passes: the next result then names its later reads' people too.
        var actual = new HistoryCopy(true, List.of(person), List.of(20L), List.of(kept));
        var incomplete = new HistoryCopy(false, List.of(), List.of(), List.of());
        when(results.forAssignment(1, assignment.id(), 20)).thenReturn(List.of(vouched, unknown));
        when(vouched.copyAuthorityComplete()).thenReturn(true);
        when(vouched.copiedIdentities()).thenReturn(List.of(person));
        when(vouched.repositoryIds()).thenReturn(List.of(20L));
        when(vouched.sourceJobIds()).thenReturn(List.of(kept, erased, expired));
        when(custody.findEach(1, List.of(kept, erased, expired)))
                .thenReturn(Map.of(
                        kept, new HistoryCustody(true, false, List.of(), List.of(), List.of(kept)),
                        erased, new HistoryCustody(false, true, List.of(), List.of(), List.of(erased))));
        when(copies.record(actual)).thenReturn(true);
        var source = new ReviewHistoryContentSource(results, copies, custody);
        assertThat(source.previousResults(assignment)).containsExactly(vouched);
        verify(copies).record(actual);
        verify(copies).record(incomplete);
    }
}
