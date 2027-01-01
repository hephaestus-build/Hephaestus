package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.milestone;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import de.tum.cit.aet.hephaestus.platform.telemetry.logging.LogCapture;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;

class GitLabMilestoneProcessorTest extends BaseUnitTest {

    @Test
    void shouldLogOnlyTheLengthOfADueDateWhenItDoesNotParse() {
        String value = "2026-01-01 https://bot:synthetic-secret@git.example.test/";

        try (var logs = new LogCapture(GitLabMilestoneProcessor.class)) {
            assertThat(GitLabMilestoneProcessor.startOfDay(value)).isNull();

            assertThat(logs.messagesAtLeast(Level.WARN))
                    .containsExactly("Could not parse milestone due date: length=" + value.length());
        }
    }
}
