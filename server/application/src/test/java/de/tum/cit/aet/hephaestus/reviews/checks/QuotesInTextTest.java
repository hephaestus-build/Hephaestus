package de.tum.cit.aet.hephaestus.reviews.checks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.reviews.checks.FindingQuotesRepository.Read;
import de.tum.cit.aet.hephaestus.reviews.checks.FindingQuotesRepository.Source;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Collection;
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
    private static final long CONNECTION = 7;
    private static final String TEXT = """
            Close the reader in `load()`.

            ```java
            var reader = open(path);
            ```

            > We never close it.

            You wrote “never close it” about the reader. The line var reader = open(path); leaks.

                indented(code);

            Keep the rest.""";

    private final FindingQuotesRepository findings = mock(FindingQuotesRepository.class);
    private final QuotesInText quotes = new QuotesInText(findings);
    private final UUID open = UUID.randomUUID();
    private final UUID closed = UUID.randomUUID();

    @BeforeEach
    void aFindingOnOpenWorkAndOneThatAlsoQuotesClosedWork() {
        when(findings.sources(anyLong(), anyCollection()))
                .thenReturn(Map.of(
                        open,
                        List.of(about(open), quote(open, OPEN, CONNECTION, "load()")),
                        closed,
                        List.of(
                                about(closed),
                                quote(closed, CLOSED, CONNECTION, "var reader = open(path);\n}"),
                                quote(closed, CLOSED, CONNECTION, "We never close it."))));
    }

    private static Source about(UUID version) {
        return new Source(version, OPEN, false, null, null, false);
    }

    private static Source quote(UUID version, long item, @Nullable Long connection, String words) {
        return new Source(version, item, true, connection, words, false);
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

                You wrote %1$s about the reader. The line %1$s leaks.

                %1$s

                Keep the rest.""".formatted(QuotesInText.HIDDEN));
    }

    /** A text can shorten, extend or change what it quotes. */
    private static final String SHORT =
            "As in `load()`, “We never…” and \"we never close it!\" speak of `reader`, `read` and `userId`.";

    @Test
    void shouldHideEachShortQuoteThatRepeatsAClosedSource() {
        assertThat(shown(SHORT, open)).isEqualTo(SHORT);
        assertThat(shown(SHORT, open, closed))
                .isEqualTo("As in `load()`, %1$s and %1$s speak of %1$s, `read` and `userId`."
                        .formatted(QuotesInText.HIDDEN));
    }

    @Test
    void shouldHideEachShortQuoteThatNoOpenSourceContainsWhenNobodyKnowsTheClosedWords() {
        var hidden = "As in `load()`, %1$s and %1$s speak of %1$s, %1$s and %1$s.".formatted(QuotesInText.HIDDEN);
        // The second Finding is gone, so nobody knows its sources.
        assertThat(shown(SHORT, open, UUID.randomUUID())).isEqualTo(hidden);
        assertThat(shown("Rename `load()`.")).isEqualTo("Rename %s.".formatted(QuotesInText.HIDDEN));

        // The words of one source went with its connection.
        sources(about(open), quote(open, OPEN, CONNECTION, "load()"), new Source(open, CLOSED, true, null, null, true));
        assertThat(shown(SHORT, open)).isEqualTo(hidden);

        // The reader can no longer open the work that the text is about.
        sources(new Source(open, CLOSED, false, null, null, false), quote(open, OPEN, CONNECTION, "load()"));
        assertThat(shown(SHORT, open)).isEqualTo(hidden);
    }

    /** Another answer quoted the name from the reviewed work, which this reader can open. */
    @Test
    void shouldKeepANameThatIsAlsoInTheReviewedWork() {
        var text = "`reader` leaks as in “never close it”.";
        when(findings.quoted(anyLong(), anyCollection()))
                .thenReturn(Map.of(
                        OPEN,
                        List.of(
                                new Read(OPEN, CONNECTION, "reader.read();"),
                                new Read(OPEN, CONNECTION + 1, "We never close it."))));
        assertThat(shown(text, closed)).isEqualTo("`reader` leaks as in %s.".formatted(QuotesInText.HIDDEN));
    }

    private void sources(Source... all) {
        when(findings.sources(anyLong(), anyCollection())).thenReturn(Map.of(open, List.of(all)));
    }

    /** The reader may open the work, but no longer through the connection that read these words. */
    @Test
    void shouldHideTheWordsOfOpenWorkThatAnotherOrAnEndedConnectionRead() {
        assertThat(readThrough(CONNECTION)).isEqualTo("Rename `load()`.");
        assertThat(readThrough(CONNECTION + 1)).isEqualTo("Rename %s.".formatted(QuotesInText.HIDDEN));
        assertThat(readThrough(null)).isEqualTo("Rename %s.".formatted(QuotesInText.HIDDEN));
    }

    private String readThrough(@Nullable Long connection) {
        when(findings.sources(anyLong(), anyCollection()))
                .thenReturn(Map.of(open, List.of(about(open), quote(open, OPEN, connection, "load()"))));
        return shown("Rename `load()`.", open);
    }

    private String shown(String text, UUID... from) {
        return Objects.requireNonNull(quotes.of(1, Map.of("text", List.of(from)), new OnlyOpen())
                        .get("text"))
                .shown(text);
    }

    private record OnlyOpen() implements QuoteAccess {
        @Override
        public boolean mayOpen(@Nullable Long itemId) {
            return itemId != null && itemId == OPEN;
        }

        @Override
        public boolean mayQuote(@Nullable Long itemId, @Nullable Long connectionId) {
            return mayOpen(itemId) && connectionId != null && connectionId == CONNECTION;
        }

        @Override
        public Map<Long, String> links(Collection<Long> items) {
            return Map.of();
        }
    }
}
