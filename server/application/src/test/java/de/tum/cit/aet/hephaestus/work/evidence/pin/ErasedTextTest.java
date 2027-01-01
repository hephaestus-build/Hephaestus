package de.tum.cit.aet.hephaestus.work.evidence.pin;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class ErasedTextTest {
    @Test
    void findsOriginalAndEditedSentencesInQuotesAndWrappedMarkdown() {
        var matcher = new ErasedText(List.of("Fran García", "fran-g", "me", "fran@example.org"));
        matcher.collect("Thanks. Please retry the failed job. Good idea!");
        matcher.collect("Please cancel the pending job.");
        assertThat(matcher.apply("As Fran García put it, “Please retry the failed job.”"))
                .isEqualTo("As [erased] put it, “[erased].”");
        assertThat(matcher.apply("> Please retry\n> the failed job.\n\nAsk @fran-g."))
                .isEqualTo("> [erased].\n\nAsk [erased].");
        assertThat(matcher.apply("Please cancel the pending job. Write to fran@example.org or @me"))
                .isEqualTo("[erased]. Write to [erased] or [erased]");
        assertThat(matcher.apply("Thanks. Good idea! Tell me if the job is pending. frank and fran-green"))
                .isEqualTo("Thanks. Good idea! Tell me if the job is pending. frank and fran-green");
    }

    @Test
    void readsOnlyAnExactSentenceAndDoesNotInterpretPatterns() {
        var matcher = new ErasedText(List.of("a.b+c", "Alex Müller"));
        matcher.collect("This should be fixed now.");
        String text = matcher.apply("Alex Mu\u0308ller: this should be tested now. axbbc, a.b+c");
        assertThat(text).isEqualTo("[erased]: this should be tested now. axbbc, [erased]");
        assertThat(matcher.apply(text)).isEqualTo(text);
    }
}
