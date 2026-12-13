package de.tum.cit.aet.hephaestus.integration.scm.gitlab.milestone;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import de.tum.cit.aet.hephaestus.observability.LogCapture;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;

class GitLabMilestoneProcessorTest extends BaseUnitTest {

    @Test
    void shouldLogTheStartOfADateWhenAVeryLongOneDoesNotParse() {
        try (var logs = new LogCapture(GitLabMilestoneProcessor.class)) {
            assertThat(GitLabMilestoneProcessor.parseDateToInstant("2026-" + "9".repeat(100_000)))
                    .isNull();

            assertThat(logs.messagesAtLeast(Level.WARN))
                    .singleElement()
                    .satisfies(message -> {
                        assertThat(message).startsWith("Could not parse date: value=2026-999");
                        assertThat(message).hasSizeLessThan(200);
                    });
        }
    }
}
