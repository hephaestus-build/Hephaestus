package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.reviews.checks.QuoteAccess;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckEvidence;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckExample;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.OpenQuestion;
import de.tum.cit.aet.hephaestus.reviews.findings.CheckProofMapper;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class QuotedEvidenceTest extends BaseUnitTest {
    private static final long OPEN = 41;
    private static final long CLOSED = 42;

    private final CheckRepository checks = mock(CheckRepository.class);
    private final CheckProofMapper proofs = mock(CheckProofMapper.class);
    private final QuotedEvidence quoted = new QuotedEvidence(checks, proofs, new JsonMapper());

    @Test
    void shouldLeaveOutAndCountEachQuoteThatThePersonCannotOpenNow() {
        var own = ReviewCheck.builder().id(UUID.randomUUID()).aboutAccountId(2L).build();
        var evidence = new CheckEvidence(
                List.of(quote("open words", OPEN), quote("closed words", CLOSED), quote("unknown words", null)),
                null,
                null,
                List.of(new OpenQuestion("Is it on purpose?", null, quote("closed question words", CLOSED))));
        var example = new CheckExample(quote("closed example words", CLOSED), "Like this");
        when(checks.findShownIn(1, List.of(own.getId()))).thenReturn(List.of(own));
        when(proofs.quotes(eq(1L), eq(List.of(own))))
                .thenReturn(Map.of(own.getId(), new CheckProofMapper.Quotes(evidence, example, Map.of(), true)));

        var shown = Objects.requireNonNull(
                quoted.of(1, 2, List.of(own.getId()), new Opens(OPEN)).get(own.getId()));

        assertThat(shown.evidence().path("citations"))
                .singleElement()
                .satisfies(citation ->
                        assertThat(citation.path("quote").asString()).isEqualTo("open words"));
        assertThat(shown.evidence().at("/openQuestions/0/openQuestion").asString())
                .isEqualTo("Is it on purpose?");
        assertThat(shown.evidence().path("hiddenQuotes").asInt()).isEqualTo(4);
        assertThat(shown.example()).isNull();
        assertThat(shown.evidence().toString()).doesNotContain("closed", "unknown");
    }

    @Test
    void shouldReadNoQuotesOfAResultThatIsNotAboutTheReader() {
        var ofColleague =
                ReviewCheck.builder().id(UUID.randomUUID()).aboutAccountId(3L).build();
        var ofWork = ReviewCheck.builder().id(UUID.randomUUID()).build();
        when(checks.findShownIn(eq(1L), anyCollection())).thenReturn(List.of(ofColleague, ofWork));
        when(proofs.quotes(1, List.of())).thenReturn(Map.of());

        assertThat(quoted.of(1, 2, List.of(ofColleague.getId(), ofWork.getId()), new Opens(OPEN)))
                .isEmpty();
    }

    private record Opens(long item) implements QuoteAccess {
        @Override
        public boolean mayOpen(@Nullable Long itemId) {
            return itemId != null && itemId == item;
        }

        @Override
        public boolean mayQuote(@Nullable Long itemId, @Nullable Long connectionId) {
            return false;
        }

        @Override
        public Map<Long, String> links(Collection<Long> items) {
            return Map.of();
        }
    }

    private static EvidenceCitation quote(String words, @Nullable Long itemId) {
        return new EvidenceCitation(
                new SourceKind("test.source"),
                "file",
                "file",
                null,
                null,
                1,
                1,
                words,
                null,
                null,
                null,
                null,
                null,
                itemId,
                null);
    }
}
