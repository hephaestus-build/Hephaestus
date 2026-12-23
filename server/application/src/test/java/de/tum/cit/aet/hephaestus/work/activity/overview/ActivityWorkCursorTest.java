package de.tum.cit.aet.hephaestus.work.activity.overview;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class ActivityWorkCursorTest extends BaseUnitTest {

    private static final Instant TIME = Instant.parse("2026-11-03T10:15:30.123456Z");

    @Test
    void shouldReadBackThePositionItWrote() {
        var cursor = new ActivityWorkCursor(TIME, TIME.minusSeconds(60), "PULL_REQUEST:7");

        assertThat(ActivityWorkCursor.decode(cursor.encode())).isEqualTo(cursor);
    }

    @Test
    void shouldReadBackTheLastMomentThatARequestCanNameAsItsEnd() {
        var end = Instant.parse("9999-12-31T23:59:59.999Z");

        assertThat(ActivityWorkCursor.decode(new ActivityWorkCursor(end, TIME, "a").encode())
                        .to())
                .isEqualTo(end);
    }

    @Test
    void shouldRefuseATimeThatTheDatabaseCannotHold() {
        for (var cursor : new ActivityWorkCursor[] {
            new ActivityWorkCursor(TIME, Instant.MAX, "a"), new ActivityWorkCursor(Instant.MIN, TIME, "a")
        }) {
            assertThatThrownBy(() -> ActivityWorkCursor.decode(cursor.encode()))
                    .isInstanceOfSatisfying(
                            ResponseStatusException.class,
                            e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        }
    }
}
