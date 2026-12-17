package de.tum.cit.aet.hephaestus.practices.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The commands that need the composer's new words refuse until MB-5006 and write nothing (CARD-COMMANDS § 6). */
class CardCommandNotYetAvailableIntegrationTest extends AbstractCardCommandIntegrationTest {

    @ParameterizedTest
    @ValueSource(strings = {"REQUEST_NEW_COPY", "EXCLUDE_PROBLEM", "INCLUDE_PROBLEM"})
    void shouldRefuseACommandThatIsNotYetAvailableAndWriteNothing(String command) {
        var page = posted();
        bind(feedback.findById(page).orElseThrow(), supportingResult);
        var card = card(page);
        var problems = card.path("problems");
        assertThat(problems.isEmpty()).isFalse();
        UUID problemId = command.equals("REQUEST_NEW_COPY")
                ? null
                : UUID.fromString(problems.get(0).path("problemId").asString());
        long writes = writes();

        assertThat(rejected(send(page, UUID.randomUUID(), card.path("revision").asString(), command, problemId)))
                .isEqualTo("card-command.rejected.not-yet-available");

        assertThat(writes()).isEqualTo(writes);
        assertThat(card(page).path("revision")).isEqualTo(card.path("revision"));
    }
}
