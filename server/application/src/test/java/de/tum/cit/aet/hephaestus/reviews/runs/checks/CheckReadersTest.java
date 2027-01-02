package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.assertj.core.api.Assertions.entry;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.contract.OpenableItems;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.OpenableItems.Opening;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.RegisteredItemLabels;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.runs.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.OpenEvidence.Snapshot;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CheckReadersTest extends BaseUnitTest {
    private static final long WORKSPACE = 1;
    private static final long READER = 2;
    private static final long COLLEAGUE = 3;
    private static final long WORK = 41;
    private static final long QUOTED = 42;

    private final CheckReaderRepository checks = mock(CheckReaderRepository.class);
    private final OpenableItems work = mock(OpenableItems.class);
    private final ProductItemQuery items = mock(ProductItemQuery.class);
    private final RegisteredItemLabels labels = mock(RegisteredItemLabels.class);
    private final Set<Long> open = new HashSet<>();
    private Supplier<Set<Long>> stillOpen = () -> open;
    private final CheckReaders readers = new CheckReaders(checks, work, items, labels, new Snapshot());

    @BeforeEach
    void theToolsAnswerForTheReader() {
        when(work.open(eq(WORKSPACE), eq(READER), anyCollection())).thenAnswer(call -> {
            Collection<Long> asked = call.getArgument(2);
            var opened = asked.stream().filter(open::contains).collect(Collectors.toSet());
            return new Opened(opened, stillOpen);
        });
    }

    @Test
    void shouldShowAResultAboutTheWorkToAMemberWhoMayOpenTheWork() {
        var check = stored(null);
        open.add(WORK);
        assertThat(title(check)).isEqualTo("shown");
    }

    @Test
    void shouldAnswerAsForAnUnknownResultWhenTheMemberMayNotOpenTheWork() {
        var closed = stored(null);
        var unknown = UUID.randomUUID();
        when(checks.find(WORKSPACE, unknown, READER)).thenReturn(Optional.empty());
        var refusal = catchThrowableOfType(
                EntityNotFoundException.class,
                () -> readers.read(WORKSPACE, READER, unknown, (check, quotes) -> "shown"));
        assertThatThrownBy(() -> title(closed))
                .isInstanceOf(EntityNotFoundException.class)
                .hasMessage(refusal.getMessage());
    }

    @Test
    void shouldRefuseAResultAboutAColleagueAlsoWhenTheWorkIsOpen() {
        var check = stored(COLLEAGUE);
        open.add(WORK);
        assertThatThrownBy(() -> title(check)).isInstanceOf(EntityNotFoundException.class);
    }

    @Test
    void shouldShowAPersonTheirResultWithoutItsQuotesWhenTheirAccessEnded() {
        var check = stored(READER);
        assertThat(quote(check, QUOTED)).isEqualTo("hidden");
        open.add(QUOTED);
        assertThat(quote(check, QUOTED)).isEqualTo("quoted");
    }

    @Test
    void shouldAskNoToolForAnOwnResultWithoutQuotes() {
        assertThat(title(stored(READER))).isEqualTo("shown");
        verify(work, never()).open(anyLong(), anyLong(), argThat(asked -> !asked.isEmpty()));
    }

    @Test
    void shouldAskForTheQuotedWorkApartFromTheReviewedWork() {
        var check = stored(null);
        open.add(WORK);
        assertThat(quote(check, QUOTED)).isEqualTo("hidden");
        open.add(QUOTED);
        assertThat(quote(check, QUOTED)).isEqualTo("quoted");
    }

    @Test
    void aSecondImportCannotOpenAQuoteOrKeepItOpenWhenTheFirstCloses() {
        var check = stored(null);
        open.add(WORK);
        when(work.through(WORKSPACE, READER, 7L, List.of(WORK)))
                .thenReturn(new Opened(Set.of(WORK), () -> stillOpen.get()));
        when(work.through(WORKSPACE, READER, 8L, List.of(WORK))).thenReturn(new Opened(Set.of(), Set::of));
        var linked = new HashSet<>(Set.of(WORK));
        when(work.through(WORKSPACE, READER, 9L, List.of(WORK))).thenReturn(new Opened(Set.of(WORK), () -> linked));
        Supplier<List<Boolean>> quotes = () -> readers.read(
                WORKSPACE,
                READER,
                check.getId(),
                (found, access) -> List.of(
                        access.mayQuote(WORK, 7L),
                        access.mayQuote(WORK, 8L),
                        access.mayQuote(WORK, 9L),
                        access.mayQuote(null, 7L)));
        assertThat(quotes.get()).containsExactly(true, false, true, false);
        linked.clear();
        assertThat(quotes.get()).containsExactly(true, false, false, false);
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
        var own = check(READER, 7);
        var aboutWork = check(null, WORK);
        var closed = check(null, 9);
        when(checks.findNewestOnItems(eq(WORKSPACE), any(), eq(READER)))
                .thenReturn(List.of(own, aboutWork, check(COLLEAGUE, WORK), closed));
        open.add(WORK);
        assertThat(readers.onItems(WORKSPACE, READER, List.of(7L, WORK, 9L)))
                .hasSize(2)
                .containsEntry(7L, List.of(own))
                .containsEntry(WORK, List.of(aboutWork));
        assertThat(readers.onItems(WORKSPACE, READER, List.of())).isEmpty();
    }

    @Test
    void shouldReadTheAddressesOfAllQuotedWorkAtOnceAndLeaveOutWhatHasNone() {
        var refs = Stream.of(WORK, QUOTED)
                .collect(Collectors.toMap(
                        Function.identity(),
                        id -> new ItemRef(WORKSPACE, id, new ItemKind(ItemKind.GITHUB_ISSUE), null)));
        when(items.findAll(WORKSPACE, List.of(WORK, QUOTED, 9L))).thenReturn(refs);
        when(labels.labels(WORKSPACE, refs.values()))
                .thenReturn(Map.of(
                        WORK, label(WORK, "https://tool.test/41"),
                        QUOTED, label(QUOTED, null)));
        assertThat(readers.<Map<Long, String>>withQuotes(
                        WORKSPACE, READER, quotes -> quotes.links(List.of(WORK, QUOTED, 9L))))
                .containsExactly(entry(WORK, "https://tool.test/41"));
        verify(labels).labels(anyLong(), anyCollection());
    }

    private static ItemLabel label(long item, @Nullable String url) {
        return new ItemLabel(item, "#" + item, "Work", "Issue", null, null, url, null);
    }

    private String title(ReviewCheck check) {
        return readers.read(WORKSPACE, READER, check.getId(), (found, quotes) -> "shown");
    }

    private String quote(ReviewCheck check, @Nullable Long item) {
        return readers.read(
                WORKSPACE, READER, check.getId(), (found, quotes) -> quotes.mayOpen(item) ? "quoted" : "hidden");
    }

    private ReviewCheck stored(@Nullable Long about) {
        var check = check(about, WORK);
        when(checks.find(WORKSPACE, check.getId(), READER)).thenReturn(Optional.of(check));
        return check;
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

    private static ReviewCheck check(@Nullable Long about, long item) {
        return ReviewCheck.builder()
                .id(UUID.randomUUID())
                .workspaceId(WORKSPACE)
                .itemId(item)
                .aboutAccountId(about)
                .build();
    }
}
