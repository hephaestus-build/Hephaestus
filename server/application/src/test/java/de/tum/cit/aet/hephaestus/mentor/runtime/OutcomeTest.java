package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** An answer that PostgreSQL cannot store is refused before the commit, so it never spends the request's attempts. */
@Tag("unit")
class OutcomeTest {

    @ParameterizedTest
    @ValueSource(strings = {" ", "Use a\u0000guard clause.", "Use a \uD800 guard clause."})
    void shouldRefuseAnAnswerThatCannotBeStored(String text) {
        assertThatThrownBy(() -> new Outcome.Answered(null, text)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldRefuseAnAnswerOverTheCap() {
        String longest = "a".repeat(Outcome.Answered.MAX_TEXT);

        assertThat(new Outcome.Answered(null, longest).text()).isEqualTo(longest);
        assertThatThrownBy(() -> new Outcome.Answered(null, longest + "a"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageNotContaining(longest);
    }
}
