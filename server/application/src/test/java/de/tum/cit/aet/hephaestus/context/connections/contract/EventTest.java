package de.tum.cit.aet.hephaestus.context.connections.contract;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class EventTest extends BaseUnitTest {

    @Test
    void shouldKeepTheProvedConnectionOpaque() {
        assertThat(Event.Connection.class.getMethods()).isEmpty();
        var reference = new Event.Connection() {
            @Override
            public String toString() {
                return "private-proof";
            }
        };
        var event = new Event("gitlab", "note", 1L, Instant.EPOCH, "private-content", reference, null);
        assertThat(event.connection()).isSameAs(reference);
        assertThat(new EventAdmission.Answer.Later("private-content").toString())
                .doesNotContain("private-content");
        assertThat(event).hasToString("Event[tool=gitlab, name=note, workspaceId=1, receivedAt=1970-01-01T00:00:00Z]");
    }
}
