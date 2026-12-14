package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

/** The mentor's review runner is on unless an operator pauses it (ADR 0160, amendment of 2026-12-14). */
@Tag("unit")
class MentorReviewPropertiesTest {
    @Test
    void shouldRunTheMentorWhenNoPropertyIsSet() {
        assertThat(bind(Map.of()).enabled()).isTrue();
    }

    @Test
    void shouldPauseTheMentorWhenAnOperatorTurnsItOff() {
        assertThat(bind(Map.of("hephaestus.mentor.review.enabled", "false")).enabled())
                .isFalse();
    }

    private static MentorReviewProperties bind(Map<String, String> properties) {
        return new Binder(new MapConfigurationPropertySource(properties))
                .bindOrCreate("hephaestus.mentor.review", MentorReviewProperties.class);
    }
}
