package de.tum.cit.aet.hephaestus.reviews.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.reviews.model.Evidence;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class QuotesInTextTest extends BaseUnitTest {
    private static final long OPEN = 41;
    private static final long CLOSED = 42;
    private static final String TEXT = """
            Close the reader in `load()`.

            ```java
            var reader = open(path);
            ```

            > We never close it.

            You wrote “never close it” about `openQuietly`. The line var reader = open(path); leaks.

                indented(code);

            Keep the rest.""";

    private final ResultFactsQuery results = mock(ResultFactsQuery.class);
    private final EvidenceRepository evidence = mock(EvidenceRepository.class);
    private final QuotesInText quotes = new QuotesInText(results, evidence);
    private final UUID open = UUID.randomUUID();
    private final UUID closed = UUID.randomUUID();

    @BeforeEach
    void aResultOnOpenWorkAndOneThatAlsoQuotesClosedWork() {
        var facts = List.of(facts(open), facts(closed));
        when(results.facts(anyLong(), anyCollection())).thenReturn(facts);
        when(evidence.findByWorkspaceIdAndResultIdInOrderByResultIdAscOrdinalAsc(anyLong(), anyCollection()))
                .thenReturn(List.of(
                        quote(open, OPEN, "load()"),
                        quote(closed, CLOSED, "var reader = open(path);\n}"),
                        quote(closed, CLOSED, "We never close it.")));
    }

    @Test
    void shouldKeepATextWhoseSourcesAreAllOpen() {
        assertThat(shown(TEXT, open)).isEqualTo(TEXT);
    }

    @Test
    void shouldHideEachQuoteAndKeepTheProseWhenOneSourceIsClosed() {
        assertThat(shown(TEXT, open, closed)).isEqualTo("""
                Close the reader in `load()`.

                %1$s

                %1$s

                You wrote %1$s about `openQuietly`. The line %1$s leaks.

                %1$s

                Keep the rest.""".formatted(QuotesInText.HIDDEN));
    }

    /** A cleared quote and a result that is gone cannot say which words are theirs. */
    @Test
    void shouldHideAlsoEachShortQuoteWhenTheWordsOfAClosedSourceAreNotKnown() {
        var text = "Rename `userId` as you said: \"it is short\".";
        var hidden = "Rename %1$s as you said: %1$s.".formatted(QuotesInText.HIDDEN);
        assertThat(shown(text, open, closed)).isEqualTo(text);
        assertThat(shown(text, open, UUID.randomUUID())).isEqualTo(hidden);
        assertThat(shown(text)).isEqualTo(hidden);
        when(evidence.findByWorkspaceIdAndResultIdInOrderByResultIdAscOrdinalAsc(anyLong(), anyCollection()))
                .thenReturn(List.of(quote(closed, CLOSED, null)));
        assertThat(shown(text, closed)).isEqualTo(hidden);
    }

    private String shown(String text, UUID... from) {
        return Objects.requireNonNull(quotes.of(1, Map.of("text", List.of(from)), new OnlyOpen())
                        .get("text"))
                .shown(text);
    }

    private static ResultFacts facts(UUID id) {
        ResultFacts facts = mock();
        when(facts.id()).thenReturn(id);
        when(facts.itemId()).thenReturn(OPEN);
        return facts;
    }

    private static Evidence quote(UUID result, long item, @Nullable String words) {
        return Evidence.builder()
                .id(UUID.randomUUID())
                .resultId(result)
                .itemId(item)
                .quote(words)
                .build();
    }

    private record OnlyOpen() implements QuoteAccess {
        @Override
        public boolean mayOpen(@Nullable Long itemId) {
            return itemId != null && itemId == OPEN;
        }

        @Override
        public @Nullable String link(@Nullable Long itemId) {
            return null;
        }
    }
}
