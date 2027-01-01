package de.tum.cit.aet.hephaestus.context.evidence.pin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.TextErasure;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class ErasedTextTest {
    @Test
    void searchesOnlyWhereThisMarkParticipatedAndLeavesOtherNamesAndCaseAloneOnRetry() {
        var spaces = mock(Workspaces.class);
        when(spaces.allIds()).thenReturn(List.of(1L, 2L));
        var both = new HashMap<Long, String>();
        String original = "Mark, mark this ready. @mark @Mark other@mark.com @mark-two @mark.two. Read the red book.";
        both.put(1L, original);
        both.put(2L, original);
        var store = new TextErasure.Store() {
            @Override
            public Set<String> tables() {
                return Set.of("notes");
            }

            @Override
            public void collect(TextErasure.Request request, Consumer<String> words) {
                if (request.workspaceId() == 1) words.accept("Read the red book.");
            }

            @Override
            public long replace(TextErasure.Request request, UnaryOperator<String> redact) {
                assertThat(request.workspaceId()).isEqualTo(1);
                both.computeIfPresent(request.workspaceId(), (_, text) -> redact.apply(text));
                return 1;
            }
        };
        var service = new WorkspaceTextErasure(spaces, List.of(store));
        var request = UUID.randomUUID();
        var person = new PersonScope(3L, List.of(), List.of(), List.of("mark"));
        service.erase(request, person);
        service.erase(request, person);
        assertThat(both.get(1L))
                .isEqualTo("Mark, mark this ready. [erased] @Mark other@mark.com @mark-two @mark.two. [erased].");
        assertThat(both.get(2L)).isEqualTo(original);
    }

    @Test
    void findsOriginalAndEditedSentencesInQuotesAndWrappedMarkdown() {
        var matcher = new ErasedText(List.of("Fran García", "fran-g", "me", "fran@example.org"));
        matcher.collect("Thanks. Please retry the failed job. Good idea!");
        matcher.collect("Please cancel the pending job.");
        assertThat(matcher.apply("As Fran García put it, “Please retry the failed job.”"))
                .isEqualTo("As Fran García put it, “[erased].”");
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
        String text = matcher.apply("Alex Mu\u0308ller: this should be tested now. axbbc, @a.b+c");
        assertThat(text).isEqualTo("Alex Mu\u0308ller: this should be tested now. axbbc, [erased]");
        assertThat(matcher.apply(text)).isEqualTo(text);
    }
}
