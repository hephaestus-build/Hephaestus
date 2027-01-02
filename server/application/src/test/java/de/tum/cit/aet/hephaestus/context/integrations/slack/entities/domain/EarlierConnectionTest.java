package de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackTs;
import java.time.Instant;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("unit")
class EarlierConnectionTest {
    private static final Instant ACTIVATED = Instant.parse("2026-12-23T08:00:00Z");

    @ParameterizedTest
    @CsvSource({"-6, true", "-4, false", "1, false"})
    void shouldAllowForTheDifferenceOfTheClocksWhenAMessageIsDatedBeforeTheActivation(long seconds, boolean earlier) {
        assertThat(EarlierConnection.owns(SlackTs.ofInstant(ACTIVATED.plusSeconds(seconds)), ACTIVATED))
                .isEqualTo(earlier);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "now"})
    void shouldRefuseAMessageWhenItsTimeIsMissingOrMalformed(@Nullable String ts) {
        assertThat(EarlierConnection.owns(ts, ACTIVATED)).isTrue();
    }
}
