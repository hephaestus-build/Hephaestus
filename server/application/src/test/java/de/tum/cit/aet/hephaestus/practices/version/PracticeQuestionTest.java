package de.tum.cit.aet.hephaestus.practices.version;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

class PracticeQuestionTest extends BaseUnitTest {
    private static final String ASK = "Does the description name the change?";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** Each of these is a character that the runtime's {@code trim} removes from the quote of a question. */
    @ParameterizedTest
    @ValueSource(
            strings = {" ", "\t", "\n", "\r\n", "\u00a0", "\u2007", "\u202f", "\u2028", "\u3000", "\ufeff", " \u00a0 "})
    void shouldHoldTheTextWithoutTheSpaceAroundIt(String space) {
        assertThat(new PracticeQuestion("names-change", space + ASK + space).text())
                .isEqualTo(ASK);
    }

    @Test
    void shouldKeepTheSpaceInsideTheText() {
        assertThat(new PracticeQuestion("names-change", "Does  it\u00a0name the change?").text())
                .isEqualTo("Does  it\u00a0name the change?");
    }

    @Test
    void shouldReadAStoredQuestionWithoutItsSpaceAndSaveItWithoutIt() {
        var read = JSON.readValue("{\"key\":\"names-change\",\"text\":\" " + ASK + " \"}", PracticeQuestion.class);

        assertThat(read).isEqualTo(new PracticeQuestion("names-change", ASK));
        assertThat(JSON.valueToTree(read).path("text").asString()).isEqualTo(ASK);
    }
}
