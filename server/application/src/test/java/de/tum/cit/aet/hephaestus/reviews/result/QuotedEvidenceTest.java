package de.tum.cit.aet.hephaestus.reviews.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.spi.OpenQuestion;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEvidence;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultExample;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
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

    private final ResultRepository results = mock(ResultRepository.class);
    private final ResultProofMapper proofs = mock(ResultProofMapper.class);
    private final QuotedEvidence quoted = new QuotedEvidence(results, proofs, new JsonMapper());

    @Test
    void shouldLeaveOutAndCountEachQuoteThatThePersonCannotOpenNow() {
        var own = Result.builder().id(UUID.randomUUID()).aboutAccountId(2L).build();
        var evidence = new ResultEvidence(
                List.of(quote("open words", OPEN), quote("closed words", CLOSED), quote("unknown words", null)),
                null,
                null,
                List.of(new OpenQuestion("Is it on purpose?", null, quote("closed question words", CLOSED))));
        var example = new ResultExample(quote("closed example words", CLOSED), "Like this");
        when(results.findShownIn(1, List.of(own.getId()))).thenReturn(List.of(own));
        when(proofs.quotes(eq(1L), eq(List.of(own))))
                .thenReturn(Map.of(own.getId(), new ResultProofMapper.Quotes(evidence, example, Map.of(), true)));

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
                Result.builder().id(UUID.randomUUID()).aboutAccountId(3L).build();
        var ofWork = Result.builder().id(UUID.randomUUID()).build();
        when(results.findShownIn(eq(1L), anyCollection())).thenReturn(List.of(ofColleague, ofWork));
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
        public @Nullable String link(@Nullable Long itemId) {
            return null;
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
