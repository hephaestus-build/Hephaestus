package de.tum.cit.aet.hephaestus.platform.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class SigningSecretsTest extends BaseUnitTest {

    private static final Instant NOW = Instant.parse("2027-01-10T12:00:00Z");

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " ", "tomorrow", "2027-01-12", "2027-01-24T12:00:01Z", "2099-01-01T00:00:00Z"})
    @DisplayName("a previous secret without a near end time stops the start, and the message says what to set")
    void shouldRefuseAPreviousSecretWithoutANearEndTime(@Nullable String until) {
        assertThatThrownBy(() -> secrets("previous", until))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("set KEY_UNTIL to a UTC time at most 14 days ahead")
                .hasMessageContaining("or remove KEY")
                .hasMessageNotContaining("previous");
    }

    @Test
    void shouldAcceptThePreviousSecretWhenItsEndIsAtTheMaximum() {
        assertThat(secrets("previous", NOW.plus(Duration.ofDays(14)).toString()).accepted())
                .containsExactly(
                        "current".getBytes(StandardCharsets.UTF_8), "previous".getBytes(StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("a server that restarts after the end time starts, and refuses the previous secret")
    void shouldStartWithoutThePreviousSecretWhenItsEndHasPassed() {
        assertThat(secrets("previous", NOW.toString()).accepted())
                .containsExactly("current".getBytes(StandardCharsets.UTF_8));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " ", "\t"})
    void shouldNeedNoEndTimeWhenThereIsNoPreviousSecret(@Nullable String blank) {
        assertThat(secrets(blank, null).accepted()).containsExactly("current".getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void shouldRefuseAPreviousSecretThatEqualsTheCurrentOne() {
        assertThatThrownBy(() -> secrets("current", NOW.toString()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("KEY must differ from the current secret");
    }

    private static SigningSecrets secrets(@Nullable String previous, @Nullable String until) {
        return new SigningSecrets("KEY", "current", previous, until, Clock.fixed(NOW, ZoneOffset.UTC));
    }
}
