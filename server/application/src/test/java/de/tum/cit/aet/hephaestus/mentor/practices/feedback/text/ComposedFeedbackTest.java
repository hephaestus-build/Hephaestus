package de.tum.cit.aet.hephaestus.mentor.practices.feedback.text;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ComposedFeedbackTest extends BaseUnitTest {
    @ParameterizedTest
    @CsvSource({"0,1,1", "256,1,1", "1,0,1", "1,8001,1", "1,1,0", "1,1,2001"})
    void shouldRefuseBlankOrOversizedCardFields(int title, int body, int nextStep) {
        assertThatThrownBy(() -> new ComposedFeedback.Page("t".repeat(title), "b".repeat(body), "s".repeat(nextStep)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("bounded title, body and next step");
    }

    @ParameterizedTest
    @CsvSource({"-1,1", "0,0", "0,2001"})
    void shouldRefuseInvalidCitationPositionsAndUnusableNotes(int citationIndex, int length) {
        assertThatThrownBy(() -> new ComposedFeedback.Note(UUID.randomUUID(), citationIndex, "n".repeat(length)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("A line note needs a citation");
    }
}
