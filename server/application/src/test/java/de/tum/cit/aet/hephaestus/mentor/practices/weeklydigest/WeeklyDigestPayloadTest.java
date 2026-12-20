package de.tum.cit.aet.hephaestus.mentor.practices.weeklydigest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.reviews.practices.spi.ProfileChangeType;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** What an existing weekly digest entry stores: its week, and which feedback and changes it held. */
class WeeklyDigestPayloadTest extends BaseUnitTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

    @Test
    void shouldRefuseAWeekWhenItDoesNotStartOnMonday() {
        assertThatThrownBy(() -> new WeeklyDigestWindow(LocalDate.parse("2026-10-06"), BERLIN))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldReadBackThePayloadAndNothingWhenItIsMalformed() {
        JsonMapper mapper = JsonMapper.builder().build();
        WeeklyDigestPayload payload = new WeeklyDigestPayload(
                new WeeklyDigestWindow(LocalDate.parse("2026-10-05"), BERLIN),
                List.of(UUID.randomUUID()),
                List.of(new WeeklyDigestChangeKey(ProfileChangeType.GROUP_MOVED, null, "reviews")));

        JsonNode stored = mapper.valueToTree(payload);

        assertThat(WeeklyDigestPayload.fromJson(stored, mapper)).contains(payload);
        assertThat(WeeklyDigestPayload.fromJson(
                        ((ObjectNode) stored.deepCopy())
                                .set(
                                        "window",
                                        mapper.createObjectNode()
                                                .put("weekStart", "2026-10-06")
                                                .put("zone", "Europe/Berlin")),
                        mapper))
                .isEmpty();
        assertThat(WeeklyDigestPayload.fromJson(null, mapper)).isEmpty();
    }
}
