package de.tum.cit.aet.hephaestus.reviews.job;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/**
 * The error a failed attempt records names why it stopped, from the files the sandbox uploaded and the server's own
 * records, as the sandbox's log is not collected.
 */
class ReviewAttemptTerminalErrorTest extends BaseUnitTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void shouldDescribeTheServersErrorOfThisAttemptOnly() {
        var capture = mapper.createObjectNode();
        capture.putObject("serverError")
                .put("attempt", 2)
                .put("request", "SAVE")
                .put("kind", "DATABASE");

        assertThat(AttemptServerErrors.describe(capture, 2))
                .isEqualTo("The server answered the review's results with its own error when it saved a result: a"
                        + " database operation failed.");
        assertThat(AttemptServerErrors.describe(capture, 3))
                .as("an earlier attempt's error")
                .isNull();
        capture.putObject("serverError")
                .put("attempt", 2)
                .put("request", "SAVE")
                .put("kind", "INVENTED");
        assertThat(AttemptServerErrors.describe(capture, 2)).isNull();
        assertThat(AttemptServerErrors.describe(null, 2)).isNull();
    }
}
