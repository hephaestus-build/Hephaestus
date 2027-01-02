package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.reviews.checks.QuoteAccess;
import de.tum.cit.aet.hephaestus.reviews.checks.model.CheckFacts;
import de.tum.cit.aet.hephaestus.reviews.evidence.EvidenceRepository;
import de.tum.cit.aet.hephaestus.reviews.evidence.model.Evidence;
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
    private static final String TEXT = """
            Close the reader in `load()`.

            ```java
            var reader = open(path);
            ```

            > We never close it.

            You wrote “never close it” about the reader. The line var reader = open(path); leaks.

                indented(code);

            Keep the rest.""";

    private final CheckFactsQuery checks = mock(CheckFactsQuery.class);
    private final EvidenceRepository evidence = mock(EvidenceRepository.class);
    private final QuotesInText quotes = new QuotesInText(checks, evidence);
    private final UUID open = UUID.randomUUID();
    private final UUID closed = UUID.randomUUID();

    @BeforeEach
    void aResultOnOpenWorkAndOneThatAlsoQuotesClosedWork() {
        var facts = List.of(facts(open), facts(closed));
        when(checks.facts(anyLong(), anyCollection())).thenReturn(facts);
        when(evidence.findByWorkspaceIdAndCheckIdInOrderByCheckIdAscOrdinalAsc(anyLong(), anyCollection()))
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

                You wrote %1$s about the reader. The line %1$s leaks.

                %1$s

                Keep the rest.""".formatted(QuotesInText.HIDDEN));
    }

    /** A text can shorten, extend or change what it quotes. */
    @Test
    void shouldHideEachShortQuoteThatNoOpenSourceContainsWhenOneSourceIsClosed() {
        var text = "As in `load()`, “We never…” and \"we never close it!\" speak of `userId`.";
        var hidden = "As in `load()`, %1$s and %1$s speak of %1$s.".formatted(QuotesInText.HIDDEN);
        assertThat(shown(text, open)).isEqualTo(text);
        assertThat(shown(text, open, closed)).isEqualTo(hidden);
        // The second check is gone, so nobody knows its sources.
        assertThat(shown(text, open, UUID.randomUUID())).isEqualTo(hidden);
        assertThat(shown("Rename `load()`.")).isEqualTo("Rename %s.".formatted(QuotesInText.HIDDEN));
    }

    private String shown(String text, UUID... from) {
        return Objects.requireNonNull(quotes.of(1, Map.of("text", List.of(from)), new OnlyOpen())
                        .get("text"))
                .shown(text);
    }

    private static CheckFacts facts(UUID id) {
        CheckFacts facts = mock();
        when(facts.id()).thenReturn(id);
        when(facts.itemId()).thenReturn(OPEN);
        return facts;
    }

    private static Evidence quote(UUID check, long item, @Nullable String words) {
        return Evidence.builder()
                .id(UUID.randomUUID())
                .checkId(check)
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
        public Map<Long, String> links(Collection<Long> items) {
            return Map.of();
        }
    }
}
