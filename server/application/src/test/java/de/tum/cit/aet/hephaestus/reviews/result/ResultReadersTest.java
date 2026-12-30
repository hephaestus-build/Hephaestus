package de.tum.cit.aet.hephaestus.reviews.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.OpenEvidence.Snapshot;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.contract.OpenableItems;
import de.tum.cit.aet.hephaestus.work.contract.OpenableItems.Opening;
import de.tum.cit.aet.hephaestus.work.registry.RegisteredItemLabels;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ResultReadersTest extends BaseUnitTest {
    private static final long WORKSPACE = 1;
    private static final long READER = 2;
    private static final long COLLEAGUE = 3;
    private static final long WORK = 41;
    private static final long QUOTED = 42;

    private final ResultReaderRepository results = mock(ResultReaderRepository.class);
    private final OpenableItems work = mock(OpenableItems.class);
    private final ProductItemQuery items = mock(ProductItemQuery.class);
    private final Set<Long> open = new HashSet<>();
    private Supplier<Set<Long>> stillOpen = () -> open;
    private final ResultReaders readers =
            new ResultReaders(results, work, items, mock(RegisteredItemLabels.class), new Snapshot());

    @BeforeEach
    void theToolsAnswerForTheReader() {
        when(work.open(eq(WORKSPACE), eq(READER), anyCollection())).thenAnswer(call -> {
            Collection<Long> asked = call.getArgument(2);
            var opened = asked.stream().filter(open::contains).collect(Collectors.toSet());
            return new Opened(opened, stillOpen);
        });
        when(items.find(anyLong(), anyLong())).thenReturn(Optional.empty());
    }

    @Test
    void shouldShowAResultAboutTheWorkToAMemberWhoMayOpenTheWork() {
        var result = stored(null);
        open.add(WORK);
        assertThat(title(result)).isEqualTo("shown");
    }

    @Test
    void shouldAnswerAsForAnUnknownResultWhenTheMemberMayNotOpenTheWork() {
        var closed = stored(null);
        var unknown = UUID.randomUUID();
        when(results.find(WORKSPACE, unknown, READER)).thenReturn(Optional.empty());
        var refusal = catchThrowableOfType(
                EntityNotFoundException.class,
                () -> readers.read(WORKSPACE, READER, unknown, (result, quotes) -> "shown"));
        assertThatThrownBy(() -> title(closed))
                .isInstanceOf(EntityNotFoundException.class)
                .hasMessage(refusal.getMessage());
    }

    @Test
    void shouldRefuseAResultAboutAColleagueAlsoWhenTheWorkIsOpen() {
        var result = stored(COLLEAGUE);
        open.add(WORK);
        assertThatThrownBy(() -> title(result)).isInstanceOf(EntityNotFoundException.class);
    }

    @Test
    void shouldShowAPersonTheirResultWithoutItsQuotesWhenTheirAccessEnded() {
        var result = stored(READER);
        assertThat(quote(result, QUOTED)).isEqualTo("hidden");
        open.add(QUOTED);
        assertThat(quote(result, QUOTED)).isEqualTo("quoted");
    }

    @Test
    void shouldAskNoToolForAnOwnResultWithoutQuotes() {
        assertThat(title(stored(READER))).isEqualTo("shown");
        verify(work, never()).open(anyLong(), anyLong(), argThat(asked -> !asked.isEmpty()));
    }

    @Test
    void shouldAskForTheQuotedWorkApartFromTheReviewedWork() {
        var result = stored(null);
        open.add(WORK);
        assertThat(quote(result, QUOTED)).isEqualTo("hidden");
        open.add(QUOTED);
        assertThat(quote(result, QUOTED)).isEqualTo("quoted");
    }

    @Test
    void shouldHideAQuoteThatNamesNoItem() {
        open.add(WORK);
        assertThat(quote(stored(null), null)).isEqualTo("hidden");
    }

    @Test
    void shouldRefuseWhatClosedWhileItWasRead() {
        var aboutWork = stored(null);
        var own = stored(READER);
        open.addAll(Set.of(WORK, QUOTED));
        stillOpen = Set::of;
        assertThatThrownBy(() -> title(aboutWork)).isInstanceOf(EntityNotFoundException.class);
        assertThat(quote(own, QUOTED)).isEqualTo("hidden");
    }

    @Test
    void shouldLeaveTheResultsOfColleaguesAndOfClosedWorkOutOfAList() {
        var own = result(READER, 7);
        var aboutWork = result(null, WORK);
        var closed = result(null, 9);
        when(results.findNewestOnItems(eq(WORKSPACE), any(), eq(READER)))
                .thenReturn(List.of(own, aboutWork, result(COLLEAGUE, WORK), closed));
        open.add(WORK);
        assertThat(readers.onItems(WORKSPACE, READER, List.of(7L, WORK, 9L)))
                .hasSize(2)
                .containsEntry(7L, List.of(own))
                .containsEntry(WORK, List.of(aboutWork));
        assertThat(readers.onItems(WORKSPACE, READER, List.of())).isEmpty();
    }

    private String title(Result result) {
        return readers.read(WORKSPACE, READER, result.getId(), (found, quotes) -> "shown");
    }

    private String quote(Result result, @Nullable Long item) {
        return readers.read(
                WORKSPACE, READER, result.getId(), (found, quotes) -> quotes.mayOpen(item) ? "quoted" : "hidden");
    }

    private Result stored(@Nullable Long about) {
        var result = result(about, WORK);
        when(results.find(WORKSPACE, result.getId(), READER)).thenReturn(Optional.of(result));
        return result;
    }

    private record Opened(Set<Long> items, Supplier<Set<Long>> stillOpen) implements Opening {
        @Override
        public Map<Long, String> revisions() {
            return Map.of();
        }

        @Override
        public Set<Long> recheck() {
            return items.stream().filter(stillOpen.get()::contains).collect(Collectors.toSet());
        }
    }

    private static Result result(@Nullable Long about, long item) {
        return Result.builder()
                .id(UUID.randomUUID())
                .workspaceId(WORKSPACE)
                .itemId(item)
                .aboutAccountId(about)
                .build();
    }
}
