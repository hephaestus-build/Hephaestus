package de.tum.cit.aet.hephaestus.context.entities.items.conformance;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import java.util.Set;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Hephaestus removes its copy of an item when the tool no longer lists it. Only a complete list proves that. Each
 * adapter that keeps copies runs this against its own sweep and its own provider script.
 */
public interface ListingContract {
    IntegrationKind kind();

    /** How the tool answers after a first part of the list arrived. */
    enum Answer {
        /** The rest of the list, without the item. */
        COMPLETE,
        /** An answer that shows that a part of the list is missing. */
        INCOMPLETE,
        /** No answer before the deadline. */
        SLOW,
        /** A refusal because of the rate limit. */
        LIMITED
    }

    /** The one stored copy that the tool no longer lists. */
    String unlistedCopy();

    /**
     * Runs the sweep over {@link #unlistedCopy()} and at least one copy that the tool lists in the first part.
     *
     * @return every copy that the sweep removed, also when it stopped later
     */
    Set<String> removedCopies(Answer answer);

    @ParameterizedTest
    @EnumSource(Answer.class)
    default void shouldRemoveAnUnlistedCopyOnlyWhenTheListIsComplete(Answer answer) {
        assertThat(removedCopies(answer)).isEqualTo(answer == Answer.COMPLETE ? Set.of(unlistedCopy()) : Set.of());
    }
}
