package de.tum.cit.aet.hephaestus.work.conformance;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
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

    /**
     * Runs the sweep over copies of which the tool lists all but one.
     *
     * @return whether the sweep removed a copy
     */
    boolean removesTheUnlistedCopy(Answer answer);

    @ParameterizedTest
    @EnumSource(Answer.class)
    default void shouldRemoveAnUnlistedCopyOnlyWhenTheListIsComplete(Answer answer) {
        assertThat(removesTheUnlistedCopy(answer)).isEqualTo(answer == Answer.COMPLETE);
    }
}
