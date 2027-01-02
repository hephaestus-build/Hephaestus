package de.tum.cit.aet.hephaestus.platform.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class TimeUuidCursorTest extends BaseUnitTest {
    private static final String ID = "00000000-0000-4000-8000-000000000001";

    @Test
    void shouldReadBackThePositionItWroteAndNoCursorAsTheFirstPage() {
        var cursor = new TimeUuidCursor(Instant.parse("2026-11-03T10:15:30.123456Z"), UUID.fromString(ID));

        assertThat(TimeUuidCursor.decode(cursor.encode())).isEqualTo(cursor);
        assertThat(TimeUuidCursor.decode(null)).isNull();
    }

    @Test
    void shouldStartBeforeEveryPositionThatAClientCanSendWhenNoCursorIsGiven() {
        var start = TimeUuidCursor.newestFirst(null);

        assertThat(TimeUuidCursor.decode(start.encode())).isEqualTo(start);
        assertThat(start.id()).hasToString("ffffffff-ffff-ffff-ffff-ffffffffffff");
        assertThat(TimeUuidCursor.OLDEST.id()).hasToString("00000000-0000-0000-0000-000000000000");
        assertThatThrownBy(() -> TimeUuidCursor.decode(encoded(start.at().plusSeconds(1) + "|" + ID)))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void shouldRefuseACursorItDidNotWrite() {
        for (String cursor : new String[] {
            "not base64 !",
            encoded("no separator"),
            encoded("yesterday|" + ID),
            encoded("2026-11-03T10:15:30Z|many"),
            encoded("+1000000000-12-31T23:59:59Z|" + ID)
        }) {
            assertThatThrownBy(() -> TimeUuidCursor.decode(cursor))
                    .isInstanceOfSatisfying(
                            ResponseStatusException.class,
                            e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        }
    }

    private static String encoded(String text) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }
}
